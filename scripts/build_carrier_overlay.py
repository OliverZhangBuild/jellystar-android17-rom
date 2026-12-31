#!/usr/bin/env python3
"""
Build static SystemUI RRO JellyStarCarrierOverlay.apk for Unihertz Jelly Star:
  - Preserves 100% of V11 carrier label hides, gesture pill & virtual 3-button bar hides,
    and empty notification shade ("You're all caught up") trophy removal.
  - Adds V12 3.0-inch (480x854) Quick Settings & Notification shade safe dimen compactness.
"""
import argparse
import os
from pathlib import Path
import shutil
import subprocess

REPO_ROOT = Path(__file__).resolve().parent.parent
SRC_DIR = REPO_ROOT / "overlays" / "JellyStarCarrierOverlay"
DEFAULT_WORK_ROOT = "/home/oz/jellystar_work" if os.path.isdir("/home/oz/jellystar_work") else "."
WORK_ROOT = os.environ.get("WORK_DIR", DEFAULT_WORK_ROOT)
SDK_ROOT = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk"))

ap = argparse.ArgumentParser(description="Build JellyStarCarrierOverlay.apk")
ap.add_argument("--out", default=None, help="Explicit output APK path")
ap.add_argument("--out-dir", default=os.environ.get("OUT_DIR"),
                help="Output directory for JellyStarCarrierOverlay.apk")
ap.add_argument("--sysui-apk", default=os.environ.get("SYSUI_APK", os.path.join(WORK_ROOT, "inspect/SystemUI.apk")),
                help="Path to target SystemUI.apk")
ap.add_argument("--keystore", default=os.environ.get("KEYSTORE", os.path.join(WORK_ROOT, "lights_app/jellystar_lights.jks")))
ap.add_argument("--ks-alias", default=os.environ.get("KEY_ALIAS", "jellystar"))
ap.add_argument("--ks-pass", default=os.environ.get("KEYSTORE_PASS", "jellystar123"))
ARGS = ap.parse_args()

OUT_APK = ARGS.out or os.path.join(
    ARGS.out_dir or os.path.join(WORK_ROOT, "build/patched_files"),
    "JellyStarCarrierOverlay.apk",
)

AAPT2 = os.path.join(SDK_ROOT, "build-tools/36.0.0/aapt2")
ZIPALIGN = os.path.join(SDK_ROOT, "build-tools/36.0.0/zipalign")
JAVA = "/usr/lib/jvm/java-27-openjdk/bin/java"
APKSIGNER = os.path.join(SDK_ROOT, "build-tools/36.0.0/lib/apksigner.jar")
ANDROID_JAR = os.path.join(SDK_ROOT, "platforms/android-34/android.jar")

WORK = "/tmp/jellystar_build_carrier_overlay"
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
    "-I", ANDROID_JAR,
    "-I", ARGS.sysui_apk,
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
print(f"Built JellyStarCarrierOverlay.apk -> {OUT_APK} ({os.path.getsize(OUT_APK)} bytes)")
