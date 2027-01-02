#!/usr/bin/env bash
# Builds "Мои иконки" without Gradle. Needs ANDROID_HOME and a key in ~/.android/debug.keystore.
set -euo pipefail
cd "$(dirname "$0")"
tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
platform=$(ls -d "$ANDROID_HOME"/platforms/android-3[4-9] | sort -V | tail -1)/android.jar
rm -rf out
mkdir -p out/res/drawable out/gen out/classes out/dex

cat > out/AndroidManifest.xml <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="kz.mylauncher.icons">
    <queries>
        <intent>
            <action android:name="android.intent.action.MAIN" />
            <category android:name="android.intent.category.LAUNCHER" />
        </intent>
        <package android:name="com.hihonor.android.thememanager" />
        <intent><action android:name="org.adw.launcher.THEMES" /></intent>
        <intent><action android:name="com.gau.go.launcherex.theme" /></intent>
    </queries>
    <application android:label="Мои иконки" android:icon="@drawable/app" android:allowBackup="false"
        android:theme="@android:style/Theme.DeviceDefault.DayNight">
        <activity android:name=".IconApp$Main" android:exported="true" android:launchMode="singleTask"
            android:configChanges="orientation|screenSize|smallestScreenSize|screenLayout|keyboardHidden">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
            <intent-filter android:label="В мои иконки">
                <action android:name="android.intent.action.SEND" />
                <action android:name="android.intent.action.SEND_MULTIPLE" />
                <category android:name="android.intent.category.DEFAULT" />
                <data android:mimeType="image/*" />
                <data android:mimeType="application/zip" />
            </intent-filter>
        </activity>
    </application>
</manifest>
XML
cat > out/res/drawable/app.xml <<'XML'
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/app_back" />
    <foreground android:drawable="@drawable/app_front" />
</adaptive-icon>
XML
cat > out/res/drawable/app_back.xml <<'XML'
<shape xmlns:android="http://schemas.android.com/apk/res/android"><solid android:color="#FF0F766E" /></shape>
XML
cat > out/res/drawable/app_front.xml <<'XML'
<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="108dp" android:height="108dp"
    android:viewportWidth="108" android:viewportHeight="108">
    <path android:fillColor="#FFFFFFFF" android:pathData="M34,34h18v18h-18z M56,56h18v18h-18z" />
    <path android:fillColor="#FFFBBF24" android:pathData="M65,34a9,9 0,1 1,-0.01 0z" />
    <path android:fillColor="#FF99F6E4" android:pathData="M43,56l9,18h-18z" />
</vector>
XML

"$tools/aapt2" compile --dir out/res -o out/res.zip
"$tools/aapt2" link -o out/base.apk -I "$platform" --manifest out/AndroidManifest.xml --java out/gen \
  --min-sdk-version 29 --target-sdk-version 34 --version-code "${GITHUB_RUN_NUMBER:-1}" \
  --version-name "1.${GITHUB_RUN_NUMBER:-0}" out/res.zip
javac --release 8 -Xlint:-options -encoding UTF-8 -cp "$platform" -d out/classes \
  IconApp.java $(find out/gen -name '*.java')
"$tools/d8" --release --min-api 29 --lib "$platform" --output out/dex $(find out/classes -name '*.class')
(cd out/dex && zip -q ../base.apk classes.dex)
"$tools/zipalign" -f 4 out/base.apk out/aligned.apk
"$tools/apksigner" sign --ks ~/.android/debug.keystore --ks-pass pass:android --out out/my-icons.apk out/aligned.apk
"$tools/aapt2" dump badging out/my-icons.apk | grep -E "^package|permission|launchable" || true
