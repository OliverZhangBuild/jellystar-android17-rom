#!/usr/bin/env python3
"""
Pack Unihertz Jelly Star Android 17 V11 system image (jellystar_a17_patched_v11.img/.simg)
from V10 with:
  1. Fixed /system/etc/init/charger.rc (init_gsi domain -> MTK DRM /dev/dri/card0)
  2. OnePlus-style 40-frame full-color dynamic offline charging animation + live % font
  3. Helio G99 / 8GB / UFS 2.2 / 480x854@60Hz / 2000mAh performance & battery tuning
"""
import argparse
import os
import re
import shutil
import subprocess

ap = argparse.ArgumentParser(description="Pack Unihertz Jelly Star Android 17 V11 system image")
ap.add_argument("--base", default="/home/oz/jellystar_work/build/jellystar_a17_patched_v10.img",
                help="Base Android 17 ext4 system .img to clone and patch")
ap.add_argument("--out-dir", default="/home/oz/jellystar_work/build",
                help="Output directory for jellystar_a17_patched_v11.img/.simg")
ap.add_argument("--patch-dir", default="/home/oz/jellystar_work/build/patched_files",
                help="Directory containing compiled overlays, ledbeltd.jar, charger assets")
ap.add_argument("--incremental", default="1793547718",
                help="Target ro.build.version.incremental value")
ARGS = ap.parse_args()

V10_IMG = ARGS.base
V11_IMG = os.path.join(ARGS.out_dir, "jellystar_a17_patched_v11.img")
V11_SIMG = os.path.join(ARGS.out_dir, "jellystar_a17_patched_v11.simg")
PATCH_DIR = ARGS.patch_dir
TARGET_INC = ARGS.incremental
DEBUGFS = "/usr/sbin/debugfs"
E2FSCK = "/usr/sbin/e2fsck"
IMG2SIMG = "/usr/bin/img2simg"

TMP_DIR = "/tmp/v11_pack"
if os.path.exists(TMP_DIR):
    shutil.rmtree(TMP_DIR)
os.makedirs(TMP_DIR, exist_ok=True)

selinux_file = os.path.join(TMP_DIR, "selinux_system_file.bin")
with open(selinux_file, "wb") as f:
    f.write(b"u:object_r:system_file:s0\x00")
assert os.path.getsize(selinux_file) == 26

print("1. Cloning v10.img -> v11.img...")
subprocess.check_call(["cp", "--reflink=auto", "-f", V10_IMG, V11_IMG])

print(f"2. Preparing V11 build.prop files (-> {TARGET_INC} + Helio G99 tuning)...")
V11_SYS_TUNING = """
# --- Jelly Star V11 (MT6789 Helio G99 / 8GB / 480x854@60Hz / 2000mAh) Tuning ---
persist.adb.notify=0
ro.charger.enable_suspend=true
dalvik.vm.boot-dex2oat-threads=8
dalvik.vm.dex2oat-threads=6
dalvik.vm.background-dex2oat-threads=4
dalvik.vm.restorecon-dex2oat-threads=4
ro.lmk.psi_partial_stall_ms=70
ro.lmk.psi_complete_stall_ms=250
ro.lmk.thrashing_limit=50
ro.lmk.thrashing_limit_decay=50
ro.lmk.swap_free_low_percentage=15
ro.lmk.downgrade_pressure=70
ro.surface_flinger.use_content_detection_for_refresh_rate=false
debug.sf.enable_layer_caching=0
debug.sf.enable_transaction_tracing=0
debug.sf.layer_history_trace=0
"""

bp_specs = [
    ("system/build.prop", os.path.join(TMP_DIR, "system_build.prop")),
    ("system/product/etc/build.prop", os.path.join(TMP_DIR, "product_build.prop")),
    ("system/system_ext/etc/build.prop", os.path.join(TMP_DIR, "system_ext_build.prop")),
]
for ext_path, loc_path in bp_specs:
    subprocess.check_call([DEBUGFS, "-R", f"dump {ext_path} {loc_path}", V10_IMG], stderr=subprocess.DEVNULL)
    txt = open(loc_path, "r", encoding="utf-8").read()
    m_inc = re.search(r"ro\.(?:system\.|product\.|system_ext\.)?build\.version\.incremental=([^\s]+)", txt)
    assert m_inc, f"Missing build.version.incremental in {ext_path}"
    orig_inc = m_inc.group(1)
    new_txt = txt.replace(orig_inc, TARGET_INC)
    if ext_path == "system/build.prop":
        new_txt = new_txt.replace("persist.traced.enable=1", "persist.traced.enable=0")
        if "Jelly Star V11" not in new_txt:
            new_txt = new_txt.rstrip() + "\n" + V11_SYS_TUNING
        elif "persist.adb.notify=0" not in new_txt:
            new_txt = new_txt.rstrip() + "\npersist.adb.notify=0\n"
    with open(loc_path, "w", encoding="utf-8") as f:
        f.write(new_txt)

mkdir_dirs = [
    "system/product/etc/res",
    "system/product/etc/res/values",
    "system/product/etc/res/values/charger",
    "system/product/etc/res/images",
    "system/product/etc/res/images/charger",
]

cmds = []
for d in mkdir_dirs:
    cmds.append(f"mkdir {d}")
    cmds.append(f"set_inode_field {d} mode 040755")
    cmds.append(f"set_inode_field {d} uid 0")
    cmds.append(f"set_inode_field {d} gid 0")
    cmds.append(f"ea_set -f {selinux_file} {d} security.selinux")

inject_specs = [
    (os.path.join(PATCH_DIR, "ledbeltd"), "system/system_ext/bin/ledbeltd", "0100755"),
    (os.path.join(PATCH_DIR, "ledbeltd.jar"), "system/system_ext/framework/ledbeltd.jar", "0100644"),
    (os.path.join(PATCH_DIR, "jellystar-ledbeltd.rc"), "system/system_ext/etc/init/jellystar-ledbeltd.rc", "0100644"),
    (os.path.join(PATCH_DIR, "JellyStarCarrierOverlay.apk"), "system/product/overlay/JellyStarCarrierOverlay.apk", "0100644"),
    (os.path.join(PATCH_DIR, "JellyStarFrameworkOverlay.apk"), "system/product/overlay/JellyStarFrameworkOverlay.apk", "0100644"),
    (os.path.join(PATCH_DIR, "Launcher3QuickStep.apk"), "system/system_ext/priv-app/Launcher3QuickStep/Launcher3QuickStep.apk", "0100644"),
    (os.path.join(PATCH_DIR, "NavigationBarMode3ButtonOverlay.apk"), "system/product/overlay/NavigationBarMode3Button/NavigationBarMode3ButtonOverlay.apk", "0100644"),
    (os.path.join(PATCH_DIR, "NavigationBarModeGesturalOverlay.apk"), "system/product/overlay/NavigationBarModeGestural/NavigationBarModeGesturalOverlay.apk", "0100644"),
    (os.path.join(PATCH_DIR, "charger.rc"), "system/etc/init/charger.rc", "0100644"),
    (os.path.join(PATCH_DIR, "jellystar-perf.rc"), "system/system_ext/etc/init/jellystar-perf.rc", "0100644"),
    (os.path.join(PATCH_DIR, "animation.txt"), "system/product/etc/res/values/charger/animation.txt", "0100644"),
    (os.path.join(PATCH_DIR, "prod_battery_scale.png"), "system/product/etc/res/images/charger/battery_scale.png", "0100644"),
    (os.path.join(PATCH_DIR, "prod_battery_fail.png"), "system/product/etc/res/images/charger/battery_fail.png", "0100644"),
    (os.path.join(PATCH_DIR, "prod_battery_fail.png"), "system/product/etc/res/images/charger/battery_overheat.png", "0100644"),
    (os.path.join(PATCH_DIR, "font_percent.png"), "system/product/etc/res/images/charger/font_percent.png", "0100644"),
    (os.path.join(PATCH_DIR, "battery_scale.png"), "system/etc/res/images/charger/battery_scale.png", "0100644"),
    (os.path.join(PATCH_DIR, "battery_fail.png"), "system/etc/res/images/charger/battery_fail.png", "0100644"),
    (os.path.join(TMP_DIR, "system_build.prop"), "system/build.prop", "0100600"),
    (os.path.join(TMP_DIR, "product_build.prop"), "system/product/etc/build.prop", "0100600"),
    (os.path.join(TMP_DIR, "system_ext_build.prop"), "system/system_ext/etc/build.prop", "0100600"),
]

for loc_path, ext_path, mode in inject_specs:
    assert os.path.exists(loc_path) and os.path.getsize(loc_path) > 0, f"Missing {loc_path}"
    cmds.append(f"rm {ext_path}")
    cmds.append(f"write {loc_path} {ext_path}")
    cmds.append(f"set_inode_field {ext_path} mode {mode}")
    cmds.append(f"set_inode_field {ext_path} uid 0")
    cmds.append(f"set_inode_field {ext_path} gid 0")
    cmds.append(f"ea_set -f {selinux_file} {ext_path} security.selinux")

cmd_file = os.path.join(TMP_DIR, "debugfs_cmds.txt")
with open(cmd_file, "w") as f:
    f.write("\n".join(cmds) + "\n")

print("3. Injecting V11 charger animation, perf rc, and build.props into v11.img via debugfs -w...")
subprocess.check_call([DEBUGFS, "-w", "-f", cmd_file, V11_IMG])

print("4. Verifying injected directories, files, sizes, and SELinux labels...")
for d in mkdir_dirs:
    st = subprocess.check_output([DEBUGFS, "-R", f"stat {d}", V11_IMG], text=True, stderr=subprocess.DEVNULL)
    assert 'security.selinux (26) = "u:object_r:system_file:s0\\000"' in st, f"SELinux mismatch on {d}"

for loc_path, ext_path, mode in inject_specs:
    st = subprocess.check_output([DEBUGFS, "-R", f"stat {ext_path}", V11_IMG], text=True, stderr=subprocess.DEVNULL)
    exp_sz = os.path.getsize(loc_path)
    assert f"Size: {exp_sz}" in st, f"Size mismatch for {ext_path}: expected {exp_sz}\n{st}"
    assert 'security.selinux (26) = "u:object_r:system_file:s0\\000"' in st, f"SELinux mismatch for {ext_path}"
    print(f"  OK: {ext_path} ({exp_sz} bytes, mode={mode[-4:]})")

print("5. Running e2fsck -fn on v11.img...")
subprocess.check_call([E2FSCK, "-fn", V11_IMG])

print("6. Converting v11.img -> v11.simg...")
if os.path.exists(V11_SIMG):
    os.remove(V11_SIMG)
subprocess.check_call([IMG2SIMG, V11_IMG, V11_SIMG])
print(f"ALL DONE! v11.img={os.path.getsize(V11_IMG)} bytes, v11.simg={os.path.getsize(V11_SIMG)} bytes")
