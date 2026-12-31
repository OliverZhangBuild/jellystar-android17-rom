#!/usr/bin/env python3
"""
Build static framework-res RRO JellyStarFrameworkOverlay.apk for Unihertz Jelly Star:
  - Preserves V11 bugreport_status="" (clean Quick Settings footer with ADB/Dev Options on).
  - Adds V12 razor-snappy 60Hz activity/window transition timing (Compose/Lottie safe).
  - Adds V12 2000mAh Light/Quick Doze acceleration & instant 1-frame screen-on wake.
  - Adds V12 3.0-inch (480x854) dialog, toast & notification compactness (status bar untouched).
"""
import argparse
import os
from pathlib import Path
import shutil
import subprocess

REPO_ROOT = Path(__file__).resolve().parent.parent
SRC_DIR = REPO_ROOT / "overlays" / "JellyStarFrameworkOverlay"
DEFAULT_WORK_ROOT = "/home/oz/jellystar_work" if os.path.isdir("/home/oz/jellystar_work") else "."
WORK_ROOT = os.environ.get("WORK_DIR", DEFAULT_WORK_ROOT)
SDK_ROOT = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk"))

ap = argparse.ArgumentParser(description="Build JellyStarFrameworkOverlay.apk")
ap.add_argument("--out", default=None, help="Explicit output APK path")
ap.add_argument("--out-dir", default=os.environ.get("OUT_DIR"),
                help="Output directory for JellyStarFrameworkOverlay.apk")
ap.add_argument("--fw-res", default=os.environ.get("FW_RES_APK"),
                help="Path to target framework-res.apk")
ap.add_argument("--keystore", default=os.environ.get("KEYSTORE", os.path.join(WORK_ROOT, "lights_app/jellystar_lights.jks")))
ap.add_argument("--ks-alias", default=os.environ.get("KEY_ALIAS", "jellystar"))
ap.add_argument("--ks-pass", default=os.environ.get("KEYSTORE_PASS", "jellystar123"))
ARGS = ap.parse_args()

OUT_APK = ARGS.out or os.path.join(
    ARGS.out_dir or os.path.join(WORK_ROOT, "build/patched_files"),
    "JellyStarFrameworkOverlay.apk",
)
FW_RES_APK = ARGS.fw_res or (
    os.path.join(WORK_ROOT, "threebutton_overlay/framework-res.apk")
    if os.path.exists(os.path.join(WORK_ROOT, "threebutton_overlay/framework-res.apk"))
    else os.path.join(WORK_ROOT, "inspect/framework-res.apk")
)

AAPT2 = os.path.join(SDK_ROOT, "build-tools/36.0.0/aapt2")
ZIPALIGN = os.path.join(SDK_ROOT, "build-tools/36.0.0/zipalign")
JAVA = "/usr/lib/jvm/java-27-openjdk/bin/java"
APKSIGNER = os.path.join(SDK_ROOT, "build-tools/36.0.0/lib/apksigner.jar")

WORK = "/tmp/jellystar_build_framework_overlay"
if os.path.exists(WORK):
    shutil.rmtree(WORK)
shutil.copytree(SRC_DIR, WORK)
os.makedirs(os.path.dirname(os.path.abspath(OUT_APK)), exist_ok=True)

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
    "--ks", ARGS.keystore,
    "--ks-key-alias", ARGS.ks_alias,
    "--ks-pass", f"pass:{ARGS.ks_pass}",
    "--key-pass", f"pass:{ARGS.ks_pass}",
    "--out", OUT_APK,
    aligned_apk,
])
subprocess.check_call([JAVA, "-jar", APKSIGNER, "verify", OUT_APK])
print(f"Built JellyStarFrameworkOverlay.apk -> {OUT_APK} ({os.path.getsize(OUT_APK)} bytes)")
