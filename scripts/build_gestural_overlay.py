#!/usr/bin/env python3
"""
Build zero-bottom-inset NavigationBarModeGesturalOverlay.apk for Unihertz Jelly Star.
Zeros navigation_bar_height/landscape/width (0dp) so no app reserves wasted bottom space,
while keeping navigation_bar_gesture_height (32dp) and config_backGestureInset (30dp) intact.
"""
import os
import shutil
import subprocess

WORK = os.environ.get("WORK_DIR", ".") + "/gestural_overlay"
OUT_APK = os.environ.get("WORK_DIR", ".") + "/build/patched_files/NavigationBarModeGesturalOverlay.apk"
AAPT2 = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/build-tools/36.0.0/aapt2"
ZIPALIGN = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/build-tools/36.0.0/zipalign"
JAVA = "/usr/lib/jvm/java-27-openjdk/bin/java"
APKSIGNER = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/build-tools/36.0.0/lib/apksigner.jar"
FW_RES_APK = os.environ.get("WORK_DIR", ".") + "/threebutton_overlay/framework-res.apk"
KEYSTORE = os.environ.get("WORK_DIR", ".") + "/lights_app/release.jks"

if os.path.exists(WORK):
    shutil.rmtree(WORK)
os.makedirs(os.path.join(WORK, "res/values"), exist_ok=True)
os.makedirs(os.path.join(WORK, "res/values-land"), exist_ok=True)
os.makedirs(os.path.join(WORK, "res/values-sw600dp"), exist_ok=True)
os.makedirs(os.path.join(WORK, "res/xml"), exist_ok=True)

with open(os.path.join(WORK, "AndroidManifest.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="com.android.internal.systemui.navbar.gestural"
    android:versionCode="2"
    android:versionName="1.1">
    <uses-sdk android:minSdkVersion="31" android:targetSdkVersion="37" />
    <overlay
        android:targetPackage="android"
        android:resourcesMap="@xml/overlays"
        android:category="com.android.internal.navigation_bar_mode"
        android:priority="1" />
    <application
        android:label="@string/navigation_bar_mode_title"
        android:hasCode="false" />
</manifest>
""")

with open(os.path.join(WORK, "res/xml/overlays.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<overlay>
    <item target="bool/config_allowSeamlessRotationDespiteNavBarMoving" value="@bool/config_allowSeamlessRotationDespiteNavBarMoving" />
    <item target="bool/config_attachNavBarToAppDuringTransition" value="@bool/config_attachNavBarToAppDuringTransition" />
    <item target="bool/config_imeDrawsImeNavBar" value="@bool/config_imeDrawsImeNavBar" />
    <item target="bool/config_navBarAlwaysShowOnSideEdgeGesture" value="@bool/config_navBarAlwaysShowOnSideEdgeGesture" />
    <item target="bool/config_navBarCanMove" value="@bool/config_navBarCanMove" />
    <item target="bool/config_navBarNeedsScrim" value="@bool/config_navBarNeedsScrim" />
    <item target="bool/config_navBarTapThrough" value="@bool/config_navBarTapThrough" />
    <item target="dimen/config_backGestureInset" value="@dimen/config_backGestureInset" />
    <item target="dimen/navigation_bar_frame_height" value="@dimen/navigation_bar_frame_height" />
    <item target="dimen/navigation_bar_gesture_height" value="@dimen/navigation_bar_gesture_height" />
    <item target="dimen/navigation_bar_height" value="@dimen/navigation_bar_height" />
    <item target="dimen/navigation_bar_height_landscape" value="@dimen/navigation_bar_height_landscape" />
    <item target="dimen/navigation_bar_width" value="@dimen/navigation_bar_width" />
    <item target="integer/config_navBarInteractionMode" value="@integer/config_navBarInteractionMode" />
    <item target="integer/config_navBarOpacityMode" value="@integer/config_navBarOpacityMode" />
</overlay>
""")

with open(os.path.join(WORK, "res/values/values.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <bool name="config_allowSeamlessRotationDespiteNavBarMoving">true</bool>
    <bool name="config_attachNavBarToAppDuringTransition">true</bool>
    <bool name="config_imeDrawsImeNavBar">true</bool>
    <bool name="config_navBarAlwaysShowOnSideEdgeGesture">true</bool>
    <bool name="config_navBarCanMove">false</bool>
    <bool name="config_navBarNeedsScrim">false</bool>
    <bool name="config_navBarTapThrough">true</bool>
    <dimen name="config_backGestureInset">30dp</dimen>
    <dimen name="navigation_bar_frame_height">48dp</dimen>
    <dimen name="navigation_bar_gesture_height">32dp</dimen>
    <dimen name="navigation_bar_height">0dp</dimen>
    <dimen name="navigation_bar_height_landscape">0dp</dimen>
    <dimen name="navigation_bar_width">0dp</dimen>
    <integer name="config_navBarInteractionMode">2</integer>
    <integer name="config_navBarOpacityMode">2</integer>
    <string name="navigation_bar_mode_title" translatable="false">Gestural Navigation Bar</string>
</resources>
""")

with open(os.path.join(WORK, "res/values-land/values.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <dimen name="navigation_bar_gesture_height">32dp</dimen>
</resources>
""")

with open(os.path.join(WORK, "res/values-sw600dp/values.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <bool name="config_attachNavBarToAppDuringTransition">false</bool>
</resources>
""")

compiled_zip = os.path.join(WORK, "compiled.zip")
unaligned_apk = os.path.join(WORK, "unaligned.apk")
aligned_apk = os.path.join(WORK, "aligned.apk")

subprocess.check_call([AAPT2, "compile", "--dir", os.path.join(WORK, "res"), "-o", compiled_zip])
subprocess.check_call([
    AAPT2, "link",
    "--auto-add-overlay",
    "--package-id", "0x80",
    "-I", FW_RES_APK,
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
print("Built zero-inset NavigationBarModeGesturalOverlay.apk successfully:", os.path.getsize(OUT_APK), "bytes")
