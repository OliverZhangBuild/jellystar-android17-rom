#!/usr/bin/env python3
import os
import shutil
import subprocess

WORK = os.environ.get("WORK_DIR", ".") + "/settings_overlay"
OUT_APK = os.environ.get("WORK_DIR", ".") + "/build/patched_files/JellyStarSettingsOverlay.apk"
AAPT2 = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/build-tools/36.0.0/aapt2"
ZIPALIGN = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/build-tools/36.0.0/zipalign"
JAVA = "/usr/lib/jvm/java-27-openjdk/bin/java"
APKSIGNER = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/build-tools/36.0.0/lib/apksigner.jar"
ANDROID_JAR = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/platforms/android-34/android.jar"
KEYSTORE = os.environ.get("WORK_DIR", ".") + "/lights_app/release.jks"

if os.path.exists(WORK):
    shutil.rmtree(WORK)
os.makedirs(os.path.join(WORK, "res/values"), exist_ok=True)
for q in ["layout", "layout-v31", "layout-v33", "layout-v36"]:
    os.makedirs(os.path.join(WORK, "res", q), exist_ok=True)

with open(os.path.join(WORK, "AndroidManifest.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="com.jellystar.overlay.settings"
    android:versionCode="2"
    android:versionName="1.1">
    <uses-sdk android:minSdkVersion="31" android:targetSdkVersion="37" />
    <application android:hasCode="false" />
    <overlay
        android:targetPackage="com.android.settings"
        android:isStatic="true"
        android:priority="999" />
</manifest>
""")

with open(os.path.join(WORK, "res/values/values.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <item type="id" name="icon_frame" />
    <item type="id" name="text_frame" />
    <item type="id" name="alert_frame" />
    <item type="id" name="alert_unnumbered" />
    <item type="id" name="alert_numbered_frame" />
    <item type="id" name="alert_number_bg" />
    <item type="id" name="alert_number_fg" />

    <dimen name="homepage_preference_text_padding_start">16dp</dimen>
    <dimen name="homepage_preference_text_padding_start_expressive">16dp</dimen>

    <style name="ExpressivePreferenceIconFrameStyle">
        <item name="android:layout_width">0dp</item>
        <item name="android:layout_height">0dp</item>
        <item name="android:minWidth">0dp</item>
        <item name="android:minHeight">0dp</item>
        <item name="android:layout_marginStart">0dp</item>
        <item name="android:layout_marginEnd">0dp</item>
        <item name="android:paddingStart">0dp</item>
        <item name="android:paddingEnd">0dp</item>
        <item name="android:visibility">gone</item>
    </style>

    <style name="ExpressivePreferenceIconStyle">
        <item name="android:layout_width">0dp</item>
        <item name="android:layout_height">0dp</item>
        <item name="android:visibility">gone</item>
    </style>

    <style name="ExpressiveSelectorWithWidgetPreferenceIconStyle">
        <item name="android:layout_width">0dp</item>
        <item name="android:layout_height">0dp</item>
        <item name="android:visibility">gone</item>
    </style>

    <style name="ExpressivePreferenceTextFrameStyle">
        <item name="android:gravity">start|center_vertical</item>
        <item name="android:layout_width">0dp</item>
        <item name="android:layout_height">wrap_content</item>
        <item name="android:minHeight">40dp</item>
        <item name="android:layout_weight">1</item>
        <item name="android:paddingStart">16dp</item>
        <item name="android:paddingEnd">12dp</item>
        <item name="android:paddingTop">12dp</item>
        <item name="android:paddingBottom">12dp</item>
    </style>
</resources>
""")

ICON_FRAME_ZERO = """<?xml version="1.0" encoding="utf-8"?>
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:id="@id/icon_frame"
    android:layout_width="0dp"
    android:layout_height="0dp"
    android:minWidth="0dp"
    android:minHeight="0dp"
    android:padding="0dp"
    android:paddingStart="0dp"
    android:paddingEnd="0dp"
    android:layout_marginStart="0dp"
    android:layout_marginEnd="0dp"
    android:visibility="gone">
    <androidx.preference.internal.PreferenceImageView
        android:id="@android:id/icon"
        android:layout_width="0dp"
        android:layout_height="0dp"
        android:visibility="gone" />
</LinearLayout>
"""

HOMEPAGE_PREF_ZERO = """<?xml version="1.0" encoding="utf-8"?>
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:gravity="center_vertical"
    android:background="?android:attr/selectableItemBackground"
    android:clipToPadding="false"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:baselineAligned="false"
    android:minHeight="64dp"
    android:paddingStart="?android:attr/listPreferredItemPaddingStart"
    android:paddingEnd="?android:attr/listPreferredItemPaddingEnd">

    <LinearLayout
        android:id="@id/icon_frame"
        android:orientation="horizontal"
        android:layout_width="0dp"
        android:layout_height="0dp"
        android:minWidth="0dp"
        android:minHeight="0dp"
        android:paddingStart="0dp"
        android:paddingEnd="0dp"
        android:layout_marginEnd="0dp"
        android:visibility="gone">
        <androidx.preference.internal.PreferenceImageView
            android:id="@android:id/icon"
            android:layout_width="0dp"
            android:layout_height="0dp"
            android:visibility="gone" />
    </LinearLayout>

    <RelativeLayout
        android:id="@id/text_frame"
        android:paddingTop="14dp"
        android:paddingBottom="14dp"
        android:layout_width="0dp"
        android:layout_height="wrap_content"
        android:layout_weight="1"
        android:paddingStart="16dp"
        android:paddingEnd="16dp">
        <TextView
            android:textAppearance="?android:attr/textAppearanceListItem"
            android:ellipsize="end"
            android:layout_gravity="start"
            android:id="@android:id/title"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:singleLine="true"
            android:textAlignment="viewStart" />
        <TextView
            android:textAppearance="?android:attr/textAppearanceSmall"
            android:textColor="?android:attr/textColorSecondary"
            android:layout_gravity="start"
            android:id="@android:id/summary"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:maxLines="4"
            android:layout_below="@android:id/title"
            android:layout_alignStart="@android:id/title"
            android:textAlignment="viewStart" />
    </RelativeLayout>

    <FrameLayout
        android:layout_gravity="end|center_vertical"
        android:id="@id/alert_frame"
        android:visibility="gone"
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:minWidth="40dp"
        android:minHeight="40dp"
        android:layout_marginEnd="16dp">
        <ImageView
            android:layout_gravity="center"
            android:id="@id/alert_unnumbered"
            android:layout_width="16dp"
            android:layout_height="16dp"
            android:contentDescription="@null" />
        <FrameLayout
            android:layout_gravity="center"
            android:id="@id/alert_numbered_frame"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:minWidth="24dp"
            android:minHeight="24dp">
            <ImageView
                android:layout_gravity="center"
                android:id="@id/alert_number_bg"
                android:layout_width="match_parent"
                android:layout_height="match_parent"
                android:contentDescription="@null" />
            <TextView
                android:layout_gravity="center"
                android:id="@id/alert_number_fg"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content" />
        </FrameLayout>
    </FrameLayout>
</LinearLayout>
"""

CLASSIC_PREF_FRAME = """<?xml version="1.0" encoding="utf-8"?>
<RelativeLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:paddingTop="16dp"
    android:paddingBottom="16dp"
    android:paddingStart="12dp"
    android:paddingEnd="8dp"
    android:layout_width="0dp"
    android:layout_height="wrap_content"
    android:layout_weight="1">
    <TextView
        android:textAppearance="?android:attr/textAppearanceListItem"
        android:ellipsize="marquee"
        android:layout_gravity="start"
        android:id="@android:id/title"
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:maxLines="2"
        android:textAlignment="viewStart" />
    <TextView
        android:textAppearance="?android:attr/textAppearanceSmall"
        android:textColor="?android:attr/textColorSecondary"
        android:layout_gravity="start"
        android:id="@android:id/summary"
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:maxLines="10"
        android:layout_below="@android:id/title"
        android:layout_alignStart="@android:id/title"
        android:textAlignment="viewStart" />
</RelativeLayout>
"""

BULLET_SPACER_16DP = """<?xml version="1.0" encoding="utf-8"?>
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:id="@id/icon_frame"
    android:layout_width="16dp"
    android:layout_height="0dp"
    android:minWidth="16dp"
    android:minHeight="0dp"
    android:padding="0dp"
    android:visibility="invisible">
    <androidx.preference.internal.PreferenceImageView
        android:id="@android:id/icon"
        android:layout_width="0dp"
        android:layout_height="0dp"
        android:visibility="gone" />
</LinearLayout>
"""

icon_frame_names = [
    "settingslib_expressive_preference_icon_frame.xml",
    "settingslib_icon_frame.xml",
    "image_frame.xml",
    "card_preference_icon_frame.xml",
]

for q in ["layout", "layout-v31", "layout-v33", "layout-v36"]:
    for name in icon_frame_names:
        with open(os.path.join(WORK, "res", q, name), "w") as f:
            f.write(ICON_FRAME_ZERO)
    with open(os.path.join(WORK, "res", q, "settingslib_expressive_bullet_icon_frame.xml"), "w") as f:
        f.write(BULLET_SPACER_16DP)
    for hp in ["homepage_preference.xml", "homepage_preference_expressive.xml"]:
        with open(os.path.join(WORK, "res", q, hp), "w") as f:
            f.write(HOMEPAGE_PREF_ZERO)
    with open(os.path.join(WORK, "res", q, "settingslib_preference_frame.xml"), "w") as f:
        f.write(CLASSIC_PREF_FRAME)

compiled_zip = os.path.join(WORK, "compiled.zip")
unaligned_apk = os.path.join(WORK, "unaligned.apk")
aligned_apk = os.path.join(WORK, "aligned.apk")

subprocess.check_call([AAPT2, "compile", "--dir", os.path.join(WORK, "res"), "-o", compiled_zip])
subprocess.check_call([
    AAPT2, "link",
    "--auto-add-overlay",
    "-I", ANDROID_JAR,
    "--manifest", os.path.join(WORK, "AndroidManifest.xml"),
    "-R", compiled_zip,
    "-o", unaligned_apk,
])
subprocess.check_call([ZIPALIGN, "-f", "4", unaligned_apk, aligned_apk])
subprocess.check_call([
    JAVA, "-jar", APKSIGNER, "sign",
    "--ks", KEYSTORE,
    "--ks-key-alias", "jellystar",
    "--ks-pass", "pass:" + os.environ.get("KEYSTORE_PASS", "changeme"),
    "--key-pass", "pass:" + os.environ.get("KEYSTORE_PASS", "changeme"),
    "--out", OUT_APK,
    aligned_apk,
])
subprocess.check_call([JAVA, "-jar", APKSIGNER, "verify", OUT_APK])
print("Built JellyStarSettingsOverlay.apk v1.1 successfully:", os.path.getsize(OUT_APK), "bytes")
