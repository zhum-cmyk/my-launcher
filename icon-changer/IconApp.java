package kz.mylauncher.icons;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.content.res.Resources;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

/** Own icons for any app, packed as an icon theme that HONOR's own launcher applies. */
public class IconApp {
    static final int SIZE = 192;
    static final int MAX_FILE = 20 * 1024 * 1024;
    static final int MAX_ZIP_ENTRIES = 3000;

    static class App {
        String pkg;
        String cls;
        String label;
        ResolveInfo info;

        String key() {
            return pkg + "/" + cls;
        }
    }

    // ---------- Data ----------

    static List<App> loadApps(Context c) {
        PackageManager pm = c.getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<App> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ResolveInfo ri : pm.queryIntentActivities(main, 0)) {
            App a = new App();
            a.pkg = ri.activityInfo.packageName;
            a.cls = ri.activityInfo.name;
            a.label = String.valueOf(ri.loadLabel(pm));
            a.info = ri;
            if (!a.pkg.equals(c.getPackageName()) && seen.add(a.key())) out.add(a);
        }
        Collator order = Collator.getInstance();
        Collections.sort(out, (x, y) -> order.compare(x.label, y.label));
        return out;
    }

    static Intent launchIntent(String key) {
        int slash = key.indexOf('/');
        return new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(new ComponentName(key.substring(0, slash), key.substring(slash + 1)))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
    }

    static File dir(Context c, String name) {
        File d = new File(c.getFilesDir(), name);
        d.mkdirs();
        return d;
    }

    /** The custom icon of an app. No file means that the app keeps its own icon. */
    static File customFile(Context c, String key) {
        return new File(dir(c, "custom"), key.replace('/', '@') + ".png");
    }

    static List<File> library(Context c) {
        List<File> out = new ArrayList<>();
        File[] files = dir(c, "library").listFiles();
        if (files != null) Collections.addAll(out, files);
        out.removeIf(f -> !f.getName().endsWith(".png"));
        Collections.sort(out);
        return out;
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    static void savePng(Bitmap b, File f) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
        }
        if (!tmp.renameTo(f)) throw new IOException("rename failed");
    }

    // ---------- Pictures ----------

    static Bitmap draw(Drawable d, int size) {
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, size, size);
        d.draw(new Canvas(b));
        return b;
    }

    static Bitmap currentIcon(Context c, App a, int size) {
        File f = customFile(c, a.key());
        if (f.exists()) {
            Bitmap b = BitmapFactory.decodeFile(f.getPath());
            if (b != null) return Bitmap.createScaledBitmap(b, size, size, true);
        }
        return draw(a.info.loadIcon(c.getPackageManager()), size);
    }

    /** Fits any picture into a square without stretching it. */
    static Bitmap decodeSquare(byte[] data) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        int big = Math.max(o.outWidth, o.outHeight);
        if (big <= 0) return null;
        o = new BitmapFactory.Options();
        o.inSampleSize = Math.max(1, Integer.highestOneBit(Math.max(1, big / SIZE)));
        Bitmap src = BitmapFactory.decodeByteArray(data, 0, data.length, o);
        if (src == null) return null;
        float k = (float) SIZE / Math.max(src.getWidth(), src.getHeight());
        int w = Math.max(1, Math.round(src.getWidth() * k));
        int h = Math.max(1, Math.round(src.getHeight() * k));
        Bitmap out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        int x = (SIZE - w) / 2;
        int y = (SIZE - h) / 2;
        new Canvas(out).drawBitmap(src, null, new Rect(x, y, x + w, y + h), new Paint(Paint.FILTER_BITMAP_FLAG));
        return out;
    }

    static final String[] STYLES = {"Круглые", "Скруглённые", "Чёрно-белые", "Тёмные"};

    static Bitmap styled(Drawable d, int style) {
        int s = SIZE;
        boolean gray = style >= 2;
        boolean dark = style == 3;
        Bitmap art = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(art);
        c.drawColor(dark ? 0xFF1C1C1E : 0xFFFFFFFF);
        if (d instanceof AdaptiveIconDrawable) {
            // Adaptive layers are 1.5 times larger than the visible part.
            AdaptiveIconDrawable a = (AdaptiveIconDrawable) d;
            int m = s / 4;
            for (Drawable layer : new Drawable[] {dark ? null : a.getBackground(), a.getForeground()}) {
                if (layer == null) continue;
                layer.setBounds(-m, -m, s + m, s + m);
                layer.draw(c);
            }
        } else {
            int m = Math.round(s * 0.14f);
            d.setBounds(m, m, s - m, s - m);
            d.draw(c);
        }
        Bitmap out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        p.setShader(new BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        if (gray) {
            ColorMatrix cm = new ColorMatrix();
            cm.setSaturation(0);
            p.setColorFilter(new ColorMatrixColorFilter(cm));
        }
        float r = style == 0 ? s / 2f : s * 0.26f;
        new Canvas(out).drawRoundRect(0, 0, s, s, r, r, p);
        return out;
    }

    // ---------- Import and matching by name ----------

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) {
            if (out.size() + n > MAX_FILE) throw new IOException("file is too big");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    static boolean addToLibrary(Context c, String name, byte[] data) throws IOException {
        Bitmap b = decodeSquare(data);
        if (b == null) return false;
        String base = name.substring(name.replace('\\', '/').lastIndexOf('/') + 1);
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        base = base.replaceAll("[^\\p{L}\\p{N}._ -]", "_").trim();
        if (base.isEmpty() || base.startsWith(".")) base = "icon" + base;
        if (base.length() > 80) base = base.substring(0, 80);
        savePng(b, new File(dir(c, "library"), base + ".png"));
        return true;
    }

    static String fileName(Context c, Uri u) {
        try (Cursor q = c.getContentResolver().query(u, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (q != null && q.moveToFirst() && q.getString(0) != null) return q.getString(0);
        } catch (RuntimeException ignored) {
            // Some apps do not tell the name.
        }
        String last = u.getLastPathSegment();
        return last == null ? "icon" : last;
    }

    /** Takes pictures and ZIP archives with pictures. Returns how many icons were added. */
    static int importUri(Context c, Uri u) throws IOException {
        String name = fileName(c, u);
        String type = String.valueOf(c.getContentResolver().getType(u));
        int added = 0;
        try (InputStream in = c.getContentResolver().openInputStream(u)) {
            if (in == null) return 0;
            if (!type.contains("zip") && !name.toLowerCase(Locale.ROOT).endsWith(".zip")) {
                return addToLibrary(c, name, readAll(in)) ? 1 : 0;
            }
            ZipInputStream zip = new ZipInputStream(in);
            ZipEntry e;
            for (int i = 0; i < MAX_ZIP_ENTRIES && (e = zip.getNextEntry()) != null; i++) {
                String n = e.getName().toLowerCase(Locale.ROOT);
                boolean picture = n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".webp");
                if (!e.isDirectory() && picture && addToLibrary(c, e.getName(), readAll(zip))) added++;
            }
        }
        return added;
    }

    static String norm(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    /** 3: exact name or package, 2: last part of the package, 1: part of a name, 0: no match. */
    static int score(String file, String label, String pkg) {
        String f = norm(file);
        String l = norm(label);
        if (f.isEmpty()) return 0;
        if (f.equals(l) || f.equals(norm(pkg))) return 3;
        String[] parts = pkg.split("\\.");
        if (f.equals(norm(parts[parts.length - 1]))) return 2;
        if (f.length() >= 4 && l.length() >= 4 && (l.startsWith(f) || f.startsWith(l))) return 1;
        for (String part : parts) {
            if (f.length() >= 4 && !f.equals("android") && !f.equals("google") && f.equals(norm(part))) return 1;
        }
        return 0;
    }

    static Map<String, File> matchLibrary(Context c, List<App> apps) {
        Map<String, File> out = new HashMap<>();
        List<File> files = library(c);
        for (App a : apps) {
            int best = 0;
            for (File f : files) {
                String n = f.getName();
                int s = score(n.substring(0, n.length() - 4), a.label, a.pkg);
                if (s > best) {
                    best = s;
                    out.put(a.key(), f);
                }
            }
        }
        return out;
    }

    // ---------- Installed icon packs ----------

    static List<ResolveInfo> iconPacks(Context c) {
        List<ResolveInfo> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String action : new String[] {"org.adw.launcher.THEMES", "com.gau.go.launcherex.theme"}) {
            for (ResolveInfo ri : c.getPackageManager().queryIntentActivities(new Intent(action), 0)) {
                if (seen.add(ri.activityInfo.packageName)) out.add(ri);
            }
        }
        return out;
    }

    static Map<String, String> packMap(Resources res, String pack) throws Exception {
        Map<String, String> out = new HashMap<>();
        int id = res.getIdentifier("appfilter", "xml", pack);
        InputStream in = null;
        XmlPullParser x;
        if (id != 0) {
            x = res.getXml(id);
        } else {
            in = res.getAssets().open("appfilter.xml");
            x = XmlPullParserFactory.newInstance().newPullParser();
            x.setInput(in, null);
        }
        try {
            for (int t = x.getEventType(); t != XmlPullParser.END_DOCUMENT; t = x.next()) {
                if (t != XmlPullParser.START_TAG || !"item".equals(x.getName())) continue;
                String comp = x.getAttributeValue(null, "component");
                String drawable = x.getAttributeValue(null, "drawable");
                if (comp == null || drawable == null) continue;
                int a = comp.indexOf('{');
                int b = comp.indexOf('}');
                ComponentName cn = a >= 0 && b > a ? ComponentName.unflattenFromString(comp.substring(a + 1, b)) : null;
                if (cn != null) out.put(cn.getPackageName() + "/" + cn.getClassName(), drawable);
            }
        } finally {
            if (in != null) in.close();
        }
        return out;
    }

    // ---------- HONOR theme (.hnt) ----------

    static final String THEMES = "com.hihonor.android.thememanager";

    static void entry(ZipOutputStream z, String name, byte[] data, boolean stored) throws IOException {
        ZipEntry e = new ZipEntry(name);
        if (stored) {
            CRC32 crc = new CRC32();
            crc.update(data);
            e.setMethod(ZipEntry.STORED);
            e.setSize(data.length);
            e.setCompressedSize(data.length);
            e.setCrc(crc.getValue());
        }
        z.putNextEntry(e);
        z.write(data);
        z.closeEntry();
    }

    /** HONOR expects 192 px pictures with a small empty margin around the icon. */
    static Bitmap themeIcon(Bitmap src) {
        Bitmap out = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888);
        new Canvas(out).drawBitmap(src, null, new Rect(8, 8, 184, 184), new Paint(Paint.FILTER_BITMAP_FLAG));
        return out;
    }

    /**
     * A theme that holds nothing but icons, so wallpaper, fonts and the lock screen stay as they are.
     * Apps without a custom icon are left out and keep their own one. Returns the number of icons.
     */
    static int writeTheme(Context c, List<App> apps, String title, OutputStream target) throws IOException {
        ByteArrayOutputStream inner = new ByteArrayOutputStream();
        Bitmap preview = Bitmap.createBitmap(720, 1560, Bitmap.Config.ARGB_8888);
        Canvas screen = new Canvas(preview);
        screen.drawColor(0xFF334155);
        Set<String> done = new HashSet<>();
        try (ZipOutputStream z = new ZipOutputStream(inner)) {
            for (App a : apps) {
                File f = customFile(c, a.key());
                Bitmap b = f.exists() && !done.contains(a.pkg) ? BitmapFactory.decodeFile(f.getPath()) : null;
                if (b == null) continue;
                Bitmap icon = themeIcon(b);
                ByteArrayOutputStream png = new ByteArrayOutputStream();
                icon.compress(Bitmap.CompressFormat.PNG, 100, png);
                entry(z, a.pkg + ".png", png.toByteArray(), true);
                int n = done.size();
                if (n < 24) {
                    int x = 36 + n % 4 * 168;
                    int y = 180 + n / 4 * 200;
                    screen.drawBitmap(icon, null, new Rect(x, y, x + 144, y + 144), new Paint(Paint.FILTER_BITMAP_FLAG));
                }
                done.add(a.pkg);
            }
            if (done.isEmpty()) return 0;
        }
        ByteArrayOutputStream jpg = new ByteArrayOutputStream();
        preview.compress(Bitmap.CompressFormat.JPEG, 90, jpg);
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><HwTheme>\n<title>" + title + "</title>\n<title-cn>" + title
                + "</title-cn>\n<author>My Icons</author>\n<designer>My Icons</designer>\n<version>12</version>\n"
                + "<font>Default</font>\n<font-cn>Default</font-cn>\n</HwTheme>\n";
        try (ZipOutputStream z = new ZipOutputStream(target)) {
            // The Themes app skips files that have no folder entry.
            entry(z, "preview/", new byte[0], true);
            entry(z, "description.xml", xml.getBytes(StandardCharsets.UTF_8), false);
            for (String name : new String[] {"preview_icons_0", "icon_small", "cover", "preview_unlock_0"}) {
                entry(z, "preview/" + name + ".jpg", jpg.toByteArray(), false);
            }
            entry(z, "icons", inner.toByteArray(), true);
        }
        return done.size();
    }

    // ---------- Shortcuts, for a single app ----------

    static ShortcutInfo shortcut(Context c, App a) {
        return new ShortcutInfo.Builder(c, a.key())
                .setShortLabel(a.label)
                .setIcon(Icon.createWithBitmap(currentIcon(c, a, SIZE)))
                .setIntent(launchIntent(a.key()))
                .build();
    }

    /** Redraws shortcuts that are already on the home screen. */
    static void refreshShortcuts(Context c, List<App> apps) {
        ShortcutManager sm = c.getSystemService(ShortcutManager.class);
        Set<String> pinned = new HashSet<>();
        for (ShortcutInfo s : sm.getPinnedShortcuts()) pinned.add(s.getId());
        for (App a : apps) {
            if (pinned.contains(a.key())) sm.updateShortcuts(Collections.singletonList(shortcut(c, a)));
        }
    }

    // ---------- Screen ----------

    public static class Main extends Activity {
        private static final int REQ_LIBRARY = 1;
        private static final int REQ_ONE = 2;
        private static final int REQ_FOLDER = 3;

        private static final ExecutorService io = Executors.newSingleThreadExecutor();
        private static final ExecutorService images = Executors.newFixedThreadPool(2);
        private final Handler ui = new Handler(Looper.getMainLooper());
        private final LruCache<String, Bitmap> thumbs = new LruCache<>(600);
        private final Set<String> loading = new HashSet<>();
        private final List<App> all = new ArrayList<>();
        private final List<App> shown = new ArrayList<>();
        private String pendingKey;
        private EditText search;
        private TextView status;
        private final BaseAdapter adapter = new Rows();

        private int dp(float v) {
            return Math.round(v * getResources().getDisplayMetrics().density);
        }

        private Button button(String text, View.OnClickListener click) {
            Button b = new Button(this);
            b.setText(text);
            b.setAllCaps(false);
            b.setOnClickListener(click);
            return b;
        }

        private static LinearLayout.LayoutParams weight() {
            return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        }

        @Override
        protected void onCreate(Bundle state) {
            super.onCreate(state);
            if (state != null) pendingKey = state.getString("pendingKey");
            LinearLayout root = new LinearLayout(this);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(dp(16), dp(8), dp(16), 0);

            LinearLayout row = new LinearLayout(this);
            row.addView(button("Заменить все", v -> askReplaceAll()), weight());
            row.addView(button("Добавить иконки", v -> pickFiles()), weight());
            root.addView(row);
            LinearLayout row2 = new LinearLayout(this);
            row2.addView(button("Применить в Honor", v -> applyToHonor()), weight());
            row2.addView(button("Вернуть родные", v -> askRestore()), weight());
            root.addView(row2);

            search = new EditText(this);
            search.setHint("Поиск приложения");
            search.setSingleLine(true);
            search.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int a, int b, int c) {}

                @Override
                public void onTextChanged(CharSequence s, int a, int b, int c) {
                    filter();
                }

                @Override
                public void afterTextChanged(Editable s) {}
            });
            root.addView(search);
            status = new TextView(this);
            status.setPadding(dp(4), dp(4), dp(4), dp(8));
            root.addView(status);

            ListView list = new ListView(this);
            list.setDivider(null);
            list.setFastScrollEnabled(true);
            list.setAdapter(adapter);
            list.setOnItemClickListener((p, v, i, id) -> appMenu(shown.get(i)));
            root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
            setContentView(root);

            if (state == null) handleShare(getIntent());
        }

        @Override
        protected void onSaveInstanceState(Bundle out) {
            super.onSaveInstanceState(out);
            out.putString("pendingKey", pendingKey);
        }

        @Override
        protected void onNewIntent(Intent i) {
            super.onNewIntent(i);
            handleShare(i);
        }

        @Override
        protected void onResume() {
            super.onResume();
            reload();
        }

        private void reload() {
            io.execute(() -> {
                List<App> apps = loadApps(this);
                ui.post(() -> {
                    all.clear();
                    all.addAll(apps);
                    filter();
                });
            });
        }

        private void filter() {
            String q = search.getText().toString().trim().toLowerCase(Locale.getDefault());
            shown.clear();
            int custom = 0;
            for (App a : all) {
                if (customFile(this, a.key()).exists()) custom++;
                if (a.label.toLowerCase(Locale.getDefault()).contains(q)) shown.add(a);
            }
            status.setText("Приложений: " + all.size() + ", заменено иконок: " + custom);
            adapter.notifyDataSetChanged();
        }

        private void changed(String doneText, Runnable then) {
            List<App> apps = new ArrayList<>(all);
            io.execute(() -> {
                try {
                    refreshShortcuts(this, apps);
                } catch (RuntimeException ignored) {
                    // The launcher may refuse. The icons themselves are already saved.
                }
                ui.post(() -> {
                    if (isDestroyed()) return;
                    thumbs.evictAll();
                    filter();
                    if (doneText != null) toast(doneText);
                    if (then != null) then.run();
                });
            });
        }

        private void toast(String s) {
            Toast.makeText(this, s, Toast.LENGTH_LONG).show();
        }

        private AlertDialog.Builder dialog(String title) {
            return new AlertDialog.Builder(this).setTitle(title);
        }

        // One app.

        private void appMenu(App a) {
            List<String> names = new ArrayList<>();
            List<Runnable> actions = new ArrayList<>();
            names.add("Выбрать картинку из телефона");
            actions.add(() -> {
                pendingKey = a.key();
                open(REQ_ONE, false);
            });
            names.add("Выбрать из моих иконок");
            actions.add(() -> pickFromLibrary(a));
            for (int i = 0; i < STYLES.length; i++) {
                int style = i;
                names.add("Стиль: " + STYLES[i].toLowerCase(Locale.ROOT));
                actions.add(() -> applyStyle(Collections.singletonList(a), style, null));
            }
            names.add("Создать ярлык на главном экране");
            actions.add(() -> pin(a));
            names.add("Вернуть родную иконку");
            actions.add(() -> {
                customFile(this, a.key()).delete();
                changed("Родная иконка возвращена", null);
            });
            dialog(a.label).setItems(names.toArray(new String[0]), (d, i) -> actions.get(i).run()).show();
        }

        private void pickFromLibrary(App a) {
            List<File> files = library(this);
            if (files.isEmpty()) {
                toast("Здесь пока пусто. Нажми «Добавить иконки»");
                return;
            }
            GridView grid = new GridView(this);
            grid.setNumColumns(4);
            grid.setPadding(dp(12), dp(12), dp(12), dp(12));
            grid.setAdapter(new BaseAdapter() {
                @Override
                public int getCount() {
                    return files.size();
                }

                @Override
                public Object getItem(int i) {
                    return files.get(i);
                }

                @Override
                public long getItemId(int i) {
                    return i;
                }

                @Override
                public View getView(int i, View old, ViewGroup p) {
                    ImageView v = old instanceof ImageView ? (ImageView) old : new ImageView(Main.this);
                    v.setLayoutParams(new GridView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(72)));
                    v.setPadding(dp(8), dp(8), dp(8), dp(8));
                    String n = files.get(i).getName();
                    v.setContentDescription(n.substring(0, n.length() - 4));
                    v.setImageBitmap(BitmapFactory.decodeFile(files.get(i).getPath()));
                    return v;
                }
            });
            AlertDialog d = dialog("Мои иконки").setView(grid).setNegativeButton("Отмена", null).create();
            grid.setOnItemClickListener((p, v, i, id) -> {
                d.dismiss();
                applyFiles(Collections.singletonMap(a.key(), files.get(i)), null);
            });
            d.show();
        }

        // All apps at once.

        private void askReplaceAll() {
            if (all.isEmpty()) return;
            List<String> names = new ArrayList<>();
            List<Runnable> actions = new ArrayList<>();
            for (int i = 0; i < STYLES.length; i++) {
                int style = i;
                names.add(STYLES[i]);
                actions.add(() -> applyStyle(new ArrayList<>(all), style, this::askApply));
            }
            names.add("Моими иконками (по названию файла)");
            actions.add(this::applyMatches);
            for (ResolveInfo pack : iconPacks(this)) {
                names.add("Набор: " + pack.loadLabel(getPackageManager()));
                actions.add(() -> applyPack(pack.activityInfo.packageName));
            }
            dialog("Заменить все иконки").setItems(names.toArray(new String[0]), (d, i) -> actions.get(i).run()).show();
        }

        private void applyStyle(List<App> apps, int style, Runnable then) {
            status.setText("Меняю иконки…");
            io.execute(() -> {
                int n = 0;
                for (App a : apps) {
                    try {
                        savePng(styled(a.info.loadIcon(getPackageManager()), style), customFile(this, a.key()));
                        n++;
                    } catch (IOException | RuntimeException ignored) {
                        // Leave this app with the icon it has.
                    }
                }
                int count = n;
                ui.post(() -> changed("Заменено иконок: " + count, then));
            });
        }

        private void applyFiles(Map<String, File> icons, Runnable then) {
            io.execute(() -> {
                int n = 0;
                for (Map.Entry<String, File> e : icons.entrySet()) {
                    try {
                        Bitmap b = BitmapFactory.decodeFile(e.getValue().getPath());
                        if (b == null) continue;
                        savePng(b, customFile(this, e.getKey()));
                        n++;
                    } catch (IOException ignored) {
                        // Leave this app with the icon it has.
                    }
                }
                int count = n;
                ui.post(() -> changed("Заменено иконок: " + count, then));
            });
        }

        private void applyMatches() {
            List<App> apps = new ArrayList<>(all);
            io.execute(() -> {
                Map<String, File> m = matchLibrary(this, apps);
                ui.post(() -> {
                    if (isDestroyed()) return;
                    if (m.isEmpty()) {
                        dialog("Нет совпадений")
                                .setMessage("Добавь картинки и назови файлы как приложения, например telegram.png или "
                                        + "com.whatsapp.png. Можно одним ZIP-архивом.")
                                .setPositiveButton("Добавить иконки", (d, i) -> pickFiles())
                                .setNegativeButton("Закрыть", null)
                                .show();
                    } else {
                        applyFiles(m, this::askApply);
                    }
                });
            });
        }

        private void applyPack(String pack) {
            List<App> apps = new ArrayList<>(all);
            status.setText("Меняю иконки…");
            io.execute(() -> {
                int n = 0;
                try {
                    Resources res = getPackageManager().getResourcesForApplication(pack);
                    Map<String, String> map = packMap(res, pack);
                    for (App a : apps) {
                        String drawable = map.get(a.key());
                        int id = drawable == null ? 0 : res.getIdentifier(drawable, "drawable", pack);
                        if (id == 0) continue;
                        savePng(draw(res.getDrawable(id, null), SIZE), customFile(this, a.key()));
                        n++;
                    }
                } catch (Exception ignored) {
                    // A broken pack: keep what was applied.
                }
                int count = n;
                ui.post(() -> changed("Заменено иконок: " + count, count > 0 ? this::askApply : null));
            });
        }

        private void askRestore() {
            dialog("Вернуть родные иконки у всех приложений?")
                    .setMessage("Твои добавленные картинки останутся. Чтобы вернуть вид на главном экране, открой «Темы» → "
                            + "«Значки» и выбери стандартные.")
                    .setPositiveButton("Вернуть", (d, i) -> {
                        for (App a : all) customFile(this, a.key()).delete();
                        changed("Родные иконки возвращены", null);
                    })
                    .setNegativeButton("Отмена", null)
                    .show();
        }

        // HONOR launcher.

        private void askApply() {
            dialog("Иконки готовы")
                    .setMessage("Передать их лаунчеру Honor?")
                    .setPositiveButton("Применить в Honor", (d, i) -> applyToHonor())
                    .setNegativeButton("Позже", null)
                    .show();
        }

        private Uri folder() {
            String saved = prefs(this).getString("folder", null);
            if (saved == null) return null;
            for (UriPermission p : getContentResolver().getPersistedUriPermissions()) {
                if (p.isWritePermission() && p.getUri().toString().equals(saved)) return p.getUri();
            }
            return null;
        }

        private void applyToHonor() {
            boolean any = false;
            for (App a : all) any |= customFile(this, a.key()).exists();
            if (!any) {
                toast("Сначала замени хотя бы одну иконку");
                return;
            }
            Uri tree = folder();
            if (tree != null) {
                saveTheme(tree);
                return;
            }
            dialog("Один раз выбери папку тем")
                    .setMessage("Откроется папка Honor → Themes. Нажми «Использовать эту папку» и «Разрешить».\n\n"
                            + "Если открылось другое место, зайди в память телефона → Honor → Themes. Нет такой папки — создай.")
                    .setPositiveButton("Выбрать папку", (d, i) -> {
                        Uri start = DocumentsContract.buildDocumentUri(
                                "com.android.externalstorage.documents", "primary:Honor/Themes");
                        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                                .putExtra(DocumentsContract.EXTRA_INITIAL_URI, start), REQ_FOLDER);
                    })
                    .setNegativeButton("Отмена", null)
                    .show();
        }

        private void saveTheme(Uri tree) {
            List<App> apps = new ArrayList<>(all);
            status.setText("Собираю тему…");
            io.execute(() -> {
                // A new name every time: the Themes app remembers old files by name.
                int number = prefs(this).getInt("number", 0) + 1;
                String title = "My Icons " + number;
                int n = 0;
                String error = null;
                File tmp = new File(getCacheDir(), "theme.hnt");
                try {
                    try (OutputStream o = new FileOutputStream(tmp)) {
                        n = writeTheme(this, apps.isEmpty() ? loadApps(this) : apps, title, o);
                    }
                    Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
                    Uri doc = DocumentsContract.createDocument(
                            getContentResolver(), parent, "application/octet-stream", title + ".hnt");
                    if (doc == null) throw new IOException("no file");
                    try (InputStream in = new FileInputStream(tmp);
                            OutputStream o = getContentResolver().openOutputStream(doc)) {
                        byte[] buf = new byte[65536];
                        int k;
                        while ((k = in.read(buf)) > 0) o.write(buf, 0, k);
                    }
                    prefs(this).edit().putInt("number", number).apply();
                } catch (IOException | RuntimeException e) {
                    error = String.valueOf(e.getMessage());
                }
                tmp.delete();
                int count = n;
                String problem = error;
                ui.post(() -> {
                    if (isDestroyed()) return;
                    filter();
                    if (problem != null) {
                        prefs(this).edit().remove("folder").apply();
                        dialog("Не получилось сохранить тему").setMessage(problem + "\n\nВыбери папку ещё раз.")
                                .setPositiveButton("Понятно", null).show();
                        return;
                    }
                    dialog("Тема «" + title + "» готова")
                            .setMessage("Иконок в теме: " + count + ".\n\n1. Открой «Темы» → «Я» → «Мои загрузки» → «Значки».\n"
                                    + "2. Выбери «" + title + "» и нажми «Применить».\n\nЕсли темы нет в списке, перезагрузи телефон.")
                            .setPositiveButton("Открыть «Темы»", (d, i) -> openThemes())
                            .setNegativeButton("Закрыть", null)
                            .show();
                });
            });
        }

        private void openThemes() {
            List<Intent> ways = new ArrayList<>();
            // A clean start makes the Themes app look for new files.
            ways.add(new Intent().setClassName(THEMES, THEMES + ".PageActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            ways.add(getPackageManager().getLaunchIntentForPackage(THEMES));
            for (Intent i : ways) {
                try {
                    if (i != null) {
                        startActivity(i);
                        return;
                    }
                } catch (RuntimeException ignored) {
                    // Try the next way.
                }
            }
            toast("Открой «Темы» вручную: Настройки → Главный экран и стиль");
        }

        private void pin(App a) {
            ShortcutManager sm = getSystemService(ShortcutManager.class);
            try {
                if (sm.isRequestPinShortcutSupported() && sm.requestPinShortcut(shortcut(this, a), null)) return;
            } catch (RuntimeException ignored) {
                // Reported below.
            }
            toast("Главный экран не принял ярлык");
        }

        // Pictures from outside.

        private void pickFiles() {
            open(REQ_LIBRARY, true);
        }

        private void open(int request, boolean many) {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE);
            if (many) {
                i.setType("*/*");
                i.putExtra(Intent.EXTRA_MIME_TYPES,
                        new String[] {"image/*", "application/zip", "application/x-zip-compressed"});
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            } else {
                i.setType("image/*");
            }
            try {
                startActivityForResult(i, request);
            } catch (RuntimeException e) {
                toast("Не нашёл приложение для выбора файлов");
            }
        }

        @Override
        protected void onActivityResult(int request, int result, Intent data) {
            super.onActivityResult(request, result, data);
            if (result != RESULT_OK || data == null) return;
            List<Uri> uris = new ArrayList<>();
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            if (uris.isEmpty()) return;
            if (request == REQ_FOLDER) {
                Uri tree = uris.get(0);
                getContentResolver().takePersistableUriPermission(tree,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                prefs(this).edit().putString("folder", tree.toString()).apply();
                saveTheme(tree);
            } else if (request == REQ_LIBRARY) {
                importAll(uris);
            } else if (request == REQ_ONE && pendingKey != null) {
                String key = pendingKey;
                io.execute(() -> {
                    boolean ok = false;
                    try (InputStream in = getContentResolver().openInputStream(uris.get(0))) {
                        Bitmap b = in == null ? null : decodeSquare(readAll(in));
                        if (b != null) {
                            savePng(b, customFile(this, key));
                            ok = true;
                        }
                    } catch (IOException | RuntimeException ignored) {
                        // Reported below.
                    }
                    boolean good = ok;
                    ui.post(() -> changed(good ? "Иконка заменена" : "Не получилось прочитать картинку", null));
                });
            }
        }

        @SuppressWarnings("deprecation")
        private void handleShare(Intent i) {
            List<Uri> uris = new ArrayList<>();
            if (Intent.ACTION_SEND.equals(i.getAction())) {
                Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
                if (u != null) uris.add(u);
            } else if (Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())) {
                List<Uri> many = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (many != null) uris.addAll(many);
            }
            // Only content from other apps, never a path to our own files.
            uris.removeIf(u -> u == null || !"content".equals(u.getScheme()));
            if (!uris.isEmpty()) importAll(uris);
        }

        private void importAll(List<Uri> uris) {
            toast("Добавляю иконки…");
            io.execute(() -> {
                int n = 0;
                int bad = 0;
                for (Uri u : uris) {
                    try {
                        int k = importUri(this, u);
                        n += k;
                        if (k == 0) bad++;
                    } catch (IOException | RuntimeException e) {
                        bad++;
                    }
                }
                Map<String, File> m = matchLibrary(this, loadApps(this));
                int added = n;
                int failed = bad;
                ui.post(() -> {
                    if (isDestroyed()) return;
                    AlertDialog.Builder d = dialog("Добавлено иконок: " + added);
                    String text = failed > 0 ? "Не удалось прочитать файлов: " + failed + ".\n\n" : "";
                    if (m.isEmpty()) {
                        d.setMessage(text + "Теперь нажми на приложение и выбери «Выбрать из моих иконок».")
                                .setPositiveButton("Понятно", null);
                    } else {
                        d.setMessage(text + "По названию подошли приложениям: " + m.size() + ". Заменить их сейчас?")
                                .setPositiveButton("Заменить", (x, i) -> applyFiles(m, this::askApply))
                                .setNegativeButton("Не сейчас", null);
                    }
                    d.show();
                });
            });
        }

        private class Rows extends BaseAdapter {
            @Override
            public int getCount() {
                return shown.size();
            }

            @Override
            public Object getItem(int i) {
                return shown.get(i);
            }

            @Override
            public long getItemId(int i) {
                return i;
            }

            @Override
            public View getView(int i, View old, ViewGroup p) {
                LinearLayout row = (LinearLayout) old;
                if (row == null) {
                    row = new LinearLayout(Main.this);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(4), dp(8), dp(4), dp(8));
                    row.addView(new ImageView(Main.this), new LinearLayout.LayoutParams(dp(48), dp(48)));
                    TextView t = new TextView(Main.this);
                    t.setTextSize(16);
                    t.setPadding(dp(16), 0, 0, 0);
                    row.addView(t, weight());
                }
                App a = shown.get(i);
                ((TextView) row.getChildAt(1)).setText(a.label);
                Bitmap b = thumbs.get(a.key());
                ((ImageView) row.getChildAt(0)).setImageBitmap(b);
                if (b == null && loading.add(a.key())) {
                    images.execute(() -> {
                        Bitmap t = null;
                        try {
                            t = currentIcon(Main.this, a, 96);
                        } catch (RuntimeException ignored) {
                            // The row stays without a picture.
                        }
                        Bitmap ready = t;
                        ui.post(() -> {
                            loading.remove(a.key());
                            if (ready == null) return;
                            thumbs.put(a.key(), ready);
                            notifyDataSetChanged();
                        });
                    });
                }
                return row;
            }
        }
    }
}
