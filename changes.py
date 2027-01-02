"""Changes to the original Lawnchair. Run from the root of its source tree."""
import re
from pathlib import Path

APP = "lawnchair/src/app/lawnchair/"


def edit(path, *steps):
    """Each step is (old, new, how many times old must occur)."""
    p = Path(path)
    s = p.read_text(encoding="utf-8")
    for old, new, count in steps:
        assert s.count(old) == count, (path, old, s.count(old))
        s = s.replace(old, new)
    p.write_text(s, encoding="utf-8")


def cut(path, start, end, new):
    p = Path(path)
    s = p.read_text(encoding="utf-8")
    a = s.index(start)
    b = s.index(end, a)
    p.write_text(s[:a] + new + s[b:], encoding="utf-8")


# 1. No network, contacts, calls or files.
names = ["INTERNET", "READ_CONTACTS", "CALL_PHONE", "READ_EXTERNAL_STORAGE",
         "WRITE_EXTERNAL_STORAGE", "MANAGE_EXTERNAL_STORAGE", "READ_MEDIA_IMAGES",
         "READ_MEDIA_VIDEO", "READ_MEDIA_AUDIO", "READ_MEDIA_VISUAL_USER_SELECTED"]
block = "".join(f'    <uses-permission android:name="android.permission.{n}" tools:node="remove" />\n'
                for n in names)
edit("quickstep/AndroidManifest-launcher.xml",
     ("    <application\n", block + "\n    <application\n", 1))
edit("lawnchair/res/values/config.xml",
     ('config_default_live_information_enabled">true', 'config_default_live_information_enabled">false', 1),
     ('config_default_live_information_show_announcements">true',
      'config_default_live_information_show_announcements">false', 1))

# 2. Search crash: without INTERNET the HTTP library kills the app, so fail politely instead.
Path(APP + "util/OfflineHttp.kt").write_text('''package app.lawnchair.util

import java.io.IOException
import okhttp3.Interceptor
import okhttp3.OkHttpClient

/** Turns every request into an IOException, which all callers already handle. */
val offlineHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .addInterceptor(Interceptor { _ -> throw IOException("Network access is disabled in this build") })
        .build()
}
''', encoding="utf-8")
web = APP + "search/algorithms/engine/provider/web/"
json_import = "import app.lawnchair.util.kotlinxJson\n"
client_import = "import app.lawnchair.util.offlineHttpClient\n"
for path, count in [(APP + "bugreport/KatbinService.kt", 1),
                    (APP + "ui/preferences/data/liveinfo/LiveInformationRequest.kt", 1),
                    (APP + "ui/preferences/about/GithubService.kt", 1),
                    (web + "BuiltInWebSearchProviders.kt", 5)]:
    edit(path, ("Retrofit.Builder()", "Retrofit.Builder().client(offlineHttpClient)", count),
         (json_import, json_import + client_import, 1))
cached_import = "import app.lawnchair.preferences2.firstCached\n"
edit(web + "CustomWebSearchProvider.kt",
     ("import okhttp3.OkHttpClient\n", "", 1),
     ("= OkHttpClient()", "= offlineHttpClient", 1),
     (cached_import, cached_import + client_import, 1))
edit(APP + "ui/preferences/about/ContributorRow.kt", ("model = photoUrl,", "model = null,", 1))

# 3. All apps on the home screen: separate icons in alphabetical order, no folders.
Path(APP + "deck/AddAppsToHomeTask.kt").write_text('''package app.lawnchair.deck

import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherModel
import com.android.launcher3.LauncherSettings.Favorites.CONTAINER_DESKTOP
import com.android.launcher3.LauncherSettings.Favorites.ITEM_TYPE_APPLICATION
import com.android.launcher3.WorkspaceLayoutManager.FIRST_SCREEN_ID
import com.android.launcher3.model.AllAppsList
import com.android.launcher3.model.BgDataModel
import com.android.launcher3.model.ModelTaskController
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.util.GridOccupancy

/** Puts every app that is not on the home screen yet into the first free cell. */
class AddAppsToHomeTask(
    private val appsToAdd: List<AppInfo>,
    private val onComplete: () -> Unit,
) : LauncherModel.ModelUpdateTask {

    override fun execute(taskController: ModelTaskController, dataModel: BgDataModel, apps: AllAppsList) {
        try {
            addApps(taskController, dataModel)
        } finally {
            onComplete()
        }
    }

    private fun addApps(taskController: ModelTaskController, dataModel: BgDataModel) {
        val context = taskController.context
        val idp = InvariantDeviceProfile.INSTANCE.get(context)
        val columns = idp.numColumns
        val rows = idp.numRows
        val added = ArrayList<ItemInfo>()

        synchronized(dataModel) {
            val existing = dataModel.itemsIdMap.toList()
            val knownApps = existing
                .filter { it.itemType == ITEM_TYPE_APPLICATION }
                .mapNotNull { it.componentKey }
                .toMutableSet()

            val grids = LinkedHashMap<Int, GridOccupancy>()
            val firstGrid = GridOccupancy(columns, rows)
            if (PreferenceManager2.getInstance(context).enableSmartspace.firstCached()) {
                // The "at a glance" widget takes the first row of the first page.
                firstGrid.markCells(0, 0, columns, 1, true)
            }
            grids[FIRST_SCREEN_ID] = firstGrid

            val screens = dataModel.itemsIdMap.collectWorkspaceScreens(context)
            for (i in 0 until screens.size()) {
                grids.getOrPut(screens.get(i)) { GridOccupancy(columns, rows) }
            }
            existing.filter { it.container == CONTAINER_DESKTOP }.forEach { item ->
                grids.getOrPut(item.screenId) { GridOccupancy(columns, rows) }.markCells(item, true)
            }

            val writer = taskController.getModelWriter()
            val cell = IntArray(2)
            appsToAdd.forEach { app ->
                val key = app.componentKey ?: return@forEach
                if (!knownApps.add(key)) return@forEach
                val item = app.makeWorkspaceItem(context) ?: return@forEach

                var screenId = grids.entries.firstOrNull { it.value.findVacantCell(cell, 1, 1) }?.key
                if (screenId == null) {
                    screenId = grids.keys.max() + 1
                    grids[screenId] = GridOccupancy(columns, rows)
                    cell[0] = 0
                    cell[1] = 0
                }
                grids.getValue(screenId).markCells(cell[0], cell[1], 1, 1, true)
                writer.addItemToDatabase(item, CONTAINER_DESKTOP, screenId, cell[0], cell[1])
                added.add(item)
            }
        }

        if (added.isNotEmpty()) {
            taskController.scheduleCallbackTask { it.bindItemsAdded(added) }
        }
    }
}
''', encoding="utf-8")
deck = APP + "deck/LawndeckManager.kt"
cut(deck, "    private fun addAllAppsToWorkspace(", "    /**\n     * Adds a newly installed app",
    '''    private fun addAllAppsToWorkspace(
        onProgress: ((String) -> Unit)?,
        onComplete: () -> Unit,
    ) {
        val launcher = this.launcher
        val apps = launcher?.mAppsView?.appsStore?.apps?.mapNotNull { it as? AppInfo }.orEmpty()
        if (launcher == null || apps.isEmpty()) {
            onComplete()
            return
        }

        onProgress?.invoke("Добавляю приложения…")
        val collator = java.text.Collator.getInstance()
        val sorted = apps.sortedWith { a, b ->
            collator.compare(a.title?.toString().orEmpty(), b.title?.toString().orEmpty())
        }
        launcher.model.enqueueModelUpdateTask(AddAppsToHomeTask(sorted, onComplete))
    }

''')
cut(deck, "    private fun createFolderInfo(", "    private data class DatabaseFiles(", "")
edit(deck, ("import app.lawnchair.util.categorizeAppsWithSystemAndGoogle\n", "", 1))

# The setting is visible right away; swiping up opens the app search.
edit(APP + "preferences2/PreferenceManager2.kt",
     ('name = "show_deck_layout"),\n        defaultValue = false',
      'name = "show_deck_layout"),\n        defaultValue = true', 1))
edit(APP + "ui/preferences/components/HomeLayoutPreferences.kt",
     ("set(GestureHandlerConfig.NoOp)", "set(GestureHandlerConfig.OpenAppSearch)", 1))
edit(APP + "gestures/config/GestureHandlerOptions.kt",
     ("setOf(\n    GestureHandlerOption.OpenAppDrawer,\n    GestureHandlerOption.OpenAppSearch,\n)",
      "setOf<GestureHandlerOption>(\n    GestureHandlerOption.OpenAppDrawer,\n)", 1))
for p in Path("lawnchair/res").glob("values-ru*/strings.xml"):
    s = p.read_text(encoding="utf-8")
    s = re.sub(r'(name="home_lawn_deck_label_beta">)[^<]*', r"\1Все приложения на главном экране", s)
    p.write_text(s, encoding="utf-8")
