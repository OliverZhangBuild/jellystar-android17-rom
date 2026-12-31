#!/usr/bin/env python3
"""
Build static framework-res RRO JellyStarFrameworkOverlay.apk for Unihertz Jelly Star:
  - Overrides android:string/bugreport_status ("17 (CP2A.260605.016)") to "" so the
    Quick Settings footer stays clean while Developer Options & ADB remain enabled.
"""
import os
import shutil
import subprocess

WORK = "/home/oz/jellystar_work/framework_overlay"
OUT_APK = "/home/oz/jellystar_work/build/patched_files/JellyStarFrameworkOverlay.apk"
AAPT2 = "/home/oz/Android/Sdk/build-tools/36.0.0/aapt2"
ZIPALIGN = "/home/oz/Android/Sdk/build-tools/36.0.0/zipalign"
JAVA = "/usr/lib/jvm/java-27-openjdk/bin/java"
APKSIGNER = "/home/oz/Android/Sdk/build-tools/36.0.0/lib/apksigner.jar"
FW_RES_APK = "/home/oz/jellystar_work/threebutton_overlay/framework-res.apk"
KEYSTORE = "/home/oz/jellystar_work/lights_app/jellystar_lights.jks"

if os.path.exists(WORK):
    shutil.rmtree(WORK)
os.makedirs(os.path.join(WORK, "res/values"), exist_ok=True)
os.makedirs(os.path.join(WORK, "res/xml"), exist_ok=True)

with open(os.path.join(WORK, "AndroidManifest.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="com.jellystar.overlay.framework"
    android:versionCode="1"
    android:versionName="1.0">
    <uses-sdk android:minSdkVersion="31" android:targetSdkVersion="37" />
    <application android:hasCode="false" />
    <overlay
        android:targetPackage="android"
        android:resourcesMap="@xml/overlays"
        android:isStatic="true"
        android:priority="1000" />
</manifest>
""")

with open(os.path.join(WORK, "res/xml/overlays.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<overlay>
    <item target="string/bugreport_status" value="@string/bugreport_status" />
</overlay>
""")

with open(os.path.join(WORK, "res/values/values.xml"), "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="bugreport_status" translatable="false"></string>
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
    "--ks-pass", "pass:jellystar123",
    "--key-pass", "pass:jellystar123",
    "--out", OUT_APK,
    aligned_apk,
])
subprocess.check_call([JAVA, "-jar", APKSIGNER, "verify", OUT_APK])
print("Built JellyStarFrameworkOverlay.apk successfully:", os.path.getsize(OUT_APK), "bytes")
