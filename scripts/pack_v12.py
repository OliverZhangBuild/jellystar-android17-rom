#!/usr/bin/env python3
"""
Pack Unihertz Jelly Star Android 17 V12 system image (jellystar_a17_patched_v12.img/.simg)
from V11 (read-only clone) with:
  1. Surgical ext4 GSI debloating from hw_perf_spec.json (recursive debugfs rm + rmdir)
  2. Verified Android 17 + Helio G99 / 8GB / UFS 2.2 / 480x854@60Hz / 2000mAh build.prop & init tuning
  3. All 5 V12 3.0-inch UI/UX RRO overlays (Framework, Carrier, Settings, 3Button, Gestural)
  4. Optimized ledbeltd.jar (xyzrssd v1.5 zero-idle threads + pocket guard + configurable haptics)
     and JellyStarLights.apk + init/keylayout configs
"""
import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
from typing import Dict, List, Optional, Tuple

DEBUGFS = "/usr/sbin/debugfs"
E2FSCK = "/usr/sbin/e2fsck"
DUMPE2FS = "/usr/sbin/dumpe2fs"
IMG2SIMG = "/usr/bin/img2simg"

BASELINE_SYSTEM_PROPS: Dict[str, str] = {
    "persist.traced.enable": "0",
    "persist.adb.notify": "0",
    "persist.charging.notify": "0",
    "debug.hwui.app_memory_policy": "lowram",
    "ro.charger.enable_suspend": "true",
    "dalvik.vm.boot-dex2oat-threads": "8",
    "dalvik.vm.dex2oat-threads": "6",
    "dalvik.vm.background-dex2oat-threads": "4",
    "dalvik.vm.restore-dex2oat-threads": "4",
    "ro.lmk.psi_partial_stall_ms": "70",
    "ro.lmk.psi_complete_stall_ms": "250",
    "ro.lmk.thrashing_limit": "50",
    "ro.lmk.thrashing_limit_decay": "50",
    "ro.lmk.swap_free_low_percentage": "15",
    "ro.lmk.downgrade_pressure": "70",
    "ro.surface_flinger.use_content_detection_for_refresh_rate": "false",
    "debug.sf.enable_layer_caching": "0",
    "debug.sf.enable_transaction_tracing": "0",
    "debug.sf.layer_history_trace": "0",
}

REMOVED_SYSTEM_PROPS = {
    "dalvik.vm.restorecon-dex2oat-threads",
    "ro.surface_flinger.supports_background_blur",
}

PROTECTED_EXACT_PATHS = {
    "",
    "system",
    "product",
    "system_ext",
    "vendor",
    "apex",
    "bin",
    "etc",
    "init",
    "system/app",
    "system/priv-app",
    "system/product",
    "system/product/app",
    "system/product/priv-app",
    "system/product/overlay",
    "system/system_ext",
    "system/system_ext/app",
    "system/system_ext/priv-app",
    "system/build.prop",
    "system/product/etc/build.prop",
    "system/system_ext/etc/build.prop",
}

PROTECTED_SUBSTRINGS = (
    "SystemUI",
    "Launcher3QuickStep",
    "JellyStar",
    "Mako",
    "CameraLite",
    "TeleService",
    "TelephonyProvider",
    "MmsService",
    "CarrierConfig",
    "DocumentsUI",
    "DownloadProvider",
    "ExternalStorageProvider",
    "MediaProvider",
    "PackageInstaller",
    "PermissionController",
    "SettingsProvider",
    "NetworkStack",
    "WebView",
    "webview",
    "ledbeltd",
    "NavigationBarMode3Button",
    "NavigationBarModeGestural",
)


def parse_args() -> argparse.Namespace:
    ap = argparse.ArgumentParser(
        description="Pack Unihertz Jelly Star Android 17 V12 system image"
    )
    ap.add_argument(
        "--base",
        default="/home/oz/jellystar_work/build/jellystar_a17_patched_v11.img",
        help="Read-only base Android 17 ext4 system .img to clone and patch",
    )
    ap.add_argument(
        "--staging-dir",
        default="/home/oz/jellystar_work/build/v12_staging",
        help="Directory containing verified V12 artifacts and hw_perf_spec.json",
    )
    ap.add_argument(
        "--fallback-patch-dir",
        "--patch-dir",
        dest="fallback_patch_dir",
        default="/home/oz/jellystar_work/build/patched_files",
        help="Fallback directory for unchanged assets (charger PNGs, Launcher3QuickStep, ledbeltd wrapper)",
    )
    ap.add_argument(
        "--out-dir",
        default="/home/oz/jellystar_work/build",
        help="Output directory for jellystar_a17_patched_v12.img/.simg",
    )
    ap.add_argument(
        "--incremental",
        default="1793547813",
        help="Target ro.build.version.incremental value (default: 1793547813)",
    )
    ap.add_argument(
        "--hw-perf-spec",
        default=None,
        help="Optional explicit path to hw_perf_spec.json (defaults to <staging-dir>/hw_perf_spec.json)",
    )
    ap.add_argument(
        "--hw-daemon-spec",
        default=None,
        help="Optional explicit path to hw_daemon_spec.json (defaults to <staging-dir>/hw_daemon_spec.json)",
    )
    ap.add_argument(
        "--boot-charger-spec",
        default=None,
        help="Optional explicit path to boot_charger_spec.json (defaults to <staging-dir>/boot_charger_spec.json)",
    )
    ap.add_argument(
        "--allow-staging-fallback",
        action="store_true",
        help="Allow V12 staged items to fall back to --fallback-patch-dir when rebuilding onto a new base",
    )
    ap.add_argument(
        "--allow-missing-remove",
        action="store_true",
        help="Skip missing remove_paths entries instead of failing (useful when rebasing onto newer GSI)",
    )
    return ap.parse_args()


def debugfs_stat(img_path: str, ext_path: str) -> Optional[str]:
    res = subprocess.run(
        [DEBUGFS, "-R", f'stat "{ext_path}"', img_path],
        capture_output=True,
        text=True,
    )
    if "Inode:" not in res.stdout:
        return None
    return res.stdout


def get_fs_counters(img_path: str) -> Dict[str, int]:
    out = subprocess.check_output(
        [DUMPE2FS, "-h", img_path], text=True, stderr=subprocess.DEVNULL
    )
    counters: Dict[str, int] = {}
    for key in ("Block count", "Free blocks", "Block size", "Inode count", "Free inodes"):
        m = re.search(rf"^{re.escape(key)}:\s+(\d+)\s*$", out, flags=re.MULTILINE)
        if m:
            counters[key] = int(m.group(1))
    return counters


def normalize_ext_path(raw_path: str) -> str:
    rel = raw_path.strip().lstrip("/").rstrip("/")
    if rel.startswith("product/"):
        rel = "system/" + rel
    elif rel.startswith("system_ext/"):
        rel = "system/" + rel
    return rel


def assert_safe_removal_target(ext_path: str) -> None:
    if ext_path in PROTECTED_EXACT_PATHS:
        raise ValueError(f"Refusing to remove protected core path: {ext_path}")
    # Check exact Settings.apk / Settings dir without blocking unrelated treble overlays
    base = os.path.basename(ext_path)
    if base in ("Settings", "Settings.apk", "Bluetooth", "Bluetooth.apk", "NfcNci", "NfcNci.apk"):
        raise ValueError(f"Refusing to remove protected system app: {ext_path}")
    for token in PROTECTED_SUBSTRINGS:
        if token in ext_path:
            raise ValueError(
                f"Refusing to remove path matching protected token '{token}': {ext_path}"
            )


def collect_recursive_remove_cmds(
    img_path: str, ext_path: str
) -> Tuple[List[str], int, int, int]:
    """
    Recursively traverse `ext_path` in `img_path` via read-only debugfs `stat` and `ls -p`,
    returning (debugfs_cmds, logical_bytes, files_count, dirs_count).
    Emits `rm "<file>"` for regular files/symlinks and bottom-up `rmdir "<dir>"` for directories.
    """
    st = debugfs_stat(img_path, ext_path)
    if st is None:
        return [], 0, 0, 0

    cmds: List[str] = []
    logical_bytes = 0
    files_count = 0
    dirs_count = 0

    m_sz = re.search(r"Size:\s+(\d+)", st)
    entry_size = int(m_sz.group(1)) if m_sz else 0

    if "Type: directory" in st:
        ls_res = subprocess.run(
            [DEBUGFS, "-R", f'ls -p "{ext_path}"', img_path],
            capture_output=True,
            text=True,
            check=True,
        )
        for line in ls_res.stdout.splitlines():
            line = line.strip()
            if not (line.startswith("/") and line.endswith("/")):
                continue
            parts = line[1:-1].split("/")
            if len(parts) < 6:
                continue
            _ino, mode_oct, _uid, _gid, name, sz_str = (
                parts[0],
                parts[1],
                parts[2],
                parts[3],
                parts[4],
                parts[5],
            )
            if name in ("", ".", ".."):
                continue
            child_path = f"{ext_path}/{name}"
            mode_val = int(mode_oct, 8)
            is_dir = (mode_val & 0o170000) == 0o040000
            if is_dir:
                c_cmds, c_bytes, c_files, c_dirs = collect_recursive_remove_cmds(
                    img_path, child_path
                )
                cmds.extend(c_cmds)
                logical_bytes += c_bytes
                files_count += c_files
                dirs_count += c_dirs
            else:
                cmds.append(f'rm "{child_path}"')
                logical_bytes += int(sz_str) if sz_str.isdigit() else 0
                files_count += 1

        cmds.append(f'rmdir "{ext_path}"')
        logical_bytes += entry_size
        dirs_count += 1
    else:
        cmds.append(f'rm "{ext_path}"')
        logical_bytes += entry_size
        files_count += 1

    return cmds, logical_bytes, files_count, dirs_count


def bump_incremental_in_prop(txt: str, target_inc: str, ext_path: str) -> str:
    pattern = re.compile(
        r"^(ro\.(?:system\.|product\.|system_ext\.)?build\.version\.incremental)=([^\s]+)$",
        flags=re.MULTILINE,
    )
    matches = list(pattern.finditer(txt))
    assert matches, f"Missing ro.*build.version.incremental in {ext_path}"
    orig_values = {m.group(2) for m in matches}
    updated = pattern.sub(rf"\1={target_inc}", txt)
    for ov in orig_values:
        if ov and ov != target_inc:
            updated = updated.replace(ov, target_inc)
    return updated


def apply_props_cleanly(
    txt: str,
    props: Dict[str, str],
    section_banner: Optional[str] = None,
    drop_keys: Optional[set] = None,
) -> str:
    """
    Update existing uncommented `key=value` lines in-place (deduplicating any repeated lines)
    so Android `init` sees exact single definitions (critical for `ro.*` first-wins semantics),
    drop any obsolete/invalid keys in `drop_keys`, and append any brand-new keys under `section_banner`.
    """
    if section_banner:
        txt = re.sub(
            r"^# --- Jelly Star V\d+ .*?---\s*$",
            section_banner,
            txt,
            flags=re.MULTILINE,
        )

    lines = txt.splitlines()
    remaining = dict(props)
    seen_keys = set()
    out_lines: List[str] = []

    for line in lines:
        stripped = line.strip()
        if stripped and not stripped.startswith("#") and "=" in stripped:
            k = stripped.split("=", 1)[0].strip()
            if drop_keys and k in drop_keys:
                continue
            if k in props:
                if k not in seen_keys:
                    out_lines.append(f"{k}={props[k]}")
                    seen_keys.add(k)
                    remaining.pop(k, None)
                continue
        out_lines.append(line)

    if remaining:
        while out_lines and out_lines[-1] == "":
            out_lines.pop()
        if section_banner and section_banner not in out_lines:
            out_lines.append("")
            out_lines.append(section_banner)
        for k, v in remaining.items():
            out_lines.append(f"{k}={v}")

    return "\n".join(out_lines).rstrip() + "\n"


def resolve_artifact(
    filename: str,
    staging_dir: str,
    fallback_dir: str,
    require_staged: bool,
) -> Tuple[str, str]:
    staged_path = os.path.join(staging_dir, filename)
    if os.path.isfile(staged_path) and os.path.getsize(staged_path) > 0:
        return staged_path, "staging"
    if require_staged:
        raise FileNotFoundError(
            f"Required V12 staged artifact missing or empty: {staged_path}"
        )
    fallback_path = os.path.join(fallback_dir, filename)
    if os.path.isfile(fallback_path) and os.path.getsize(fallback_path) > 0:
        return fallback_path, "fallback"
    raise FileNotFoundError(
        f"Artifact '{filename}' not found in {staging_dir} or {fallback_dir}"
    )


def main() -> int:
    args = parse_args()

    base_img = os.path.abspath(args.base)
    out_dir = os.path.abspath(args.out_dir)
    staging_dir = os.path.abspath(args.staging_dir)
    fallback_dir = os.path.abspath(args.fallback_patch_dir)
    target_inc = args.incremental.strip()

    os.makedirs(out_dir, exist_ok=True)
    v12_img = os.path.join(out_dir, "jellystar_a17_patched_v12.img")
    v12_simg = os.path.join(out_dir, "jellystar_a17_patched_v12.simg")

    assert os.path.isfile(base_img), f"Base image not found: {base_img}"
    assert base_img != v12_img, "Refusing to overwrite --base image in-place!"
    assert os.path.basename(v12_img) not in (
        "jellystar_a17_patched_v10.img",
        "jellystar_a17_patched_v11.img",
    ), "NEVER overwrite v10.img or v11.img!"

    spec_path = (
        os.path.abspath(args.hw_perf_spec)
        if args.hw_perf_spec
        else os.path.join(staging_dir, "hw_perf_spec.json")
    )
    if not args.allow_staging_fallback:
        assert os.path.isfile(spec_path), f"Missing V12 hw_perf_spec.json: {spec_path}"

    hw_spec: Dict = {}
    if os.path.isfile(spec_path):
        with open(spec_path, "r", encoding="utf-8") as f:
            hw_spec = json.load(f)
        print(f"Loaded hw_perf_spec.json from {spec_path}")
    else:
        print(f"Warning: {spec_path} not found; proceeding with baseline V12 props only.")

    daemon_spec_path = (
        os.path.abspath(args.hw_daemon_spec)
        if args.hw_daemon_spec
        else os.path.join(staging_dir, "hw_daemon_spec.json")
    )
    daemon_spec: Dict = {}
    if os.path.isfile(daemon_spec_path):
        with open(daemon_spec_path, "r", encoding="utf-8") as f:
            daemon_spec = json.load(f)
        print(f"Loaded hw_daemon_spec.json from {daemon_spec_path}")

    boot_spec_path = (
        os.path.abspath(args.boot_charger_spec)
        if args.boot_charger_spec
        else os.path.join(staging_dir, "boot_charger_spec.json")
    )
    boot_spec: Dict = {}
    if os.path.isfile(boot_spec_path):
        with open(boot_spec_path, "r", encoding="utf-8") as f:
            boot_spec = json.load(f)
        print(f"Loaded boot_charger_spec.json from {boot_spec_path}")

    tmp_dir = "/tmp/v12_pack"
    if os.path.exists(tmp_dir):
        shutil.rmtree(tmp_dir)
    os.makedirs(tmp_dir, exist_ok=True)

    selinux_file = os.path.join(tmp_dir, "selinux_system_file.bin")
    with open(selinux_file, "wb") as f:
        f.write(b"u:object_r:system_file:s0\x00")
    assert os.path.getsize(selinux_file) == 26

    print(f"1. Cloning {base_img} -> {v12_img}...")
    subprocess.check_call(["cp", "--reflink=auto", "-f", base_img, v12_img])
    before_fs = get_fs_counters(v12_img)

    print(f"2. Preparing V12 build.prop files (-> incremental={target_inc})...")
    merged_sys_props = dict(BASELINE_SYSTEM_PROPS)
    for k, v in (hw_spec.get("build_props") or {}).items():
        merged_sys_props[str(k).strip()] = str(v).strip()

    # Enforce critical Jelly Star hardware/SELinux invariants
    assert (
        merged_sys_props.get("debug.sf.enable_layer_caching") == "0"
    ), "debug.sf.enable_layer_caching MUST remain 0 for MT6789 HWC!"
    assert (
        merged_sys_props.get("dalvik.vm.usap_pool_enabled", "false").lower() != "true"
    ), "dalvik.vm.usap_pool_enabled=true is forbidden (SELinux usap_pool_primary denial)!"
    assert merged_sys_props.get("persist.traced.enable") == "0"
    assert merged_sys_props.get("persist.adb.notify") == "0"

    product_props: Dict[str, str] = {"persist.sys.overlay.nightmode": "true"}
    for k, v in (hw_spec.get("product_build_props") or {}).items():
        product_props[str(k).strip()] = str(v).strip()

    system_ext_props: Dict[str, str] = {}
    for k, v in (hw_spec.get("system_ext_build_props") or {}).items():
        system_ext_props[str(k).strip()] = str(v).strip()

    v12_banner = (
        "# --- Jelly Star V12 (MT6789 Helio G99 / 8GB / 480x854@60Hz / 2000mAh) Tuning ---"
    )
    bp_specs = [
        ("system/build.prop", os.path.join(tmp_dir, "system_build.prop"), merged_sys_props, v12_banner),
        ("system/product/etc/build.prop", os.path.join(tmp_dir, "product_build.prop"), product_props, None),
        ("system/system_ext/etc/build.prop", os.path.join(tmp_dir, "system_ext_build.prop"), system_ext_props, None),
    ]
    for ext_path, loc_path, extra_props, banner in bp_specs:
        subprocess.check_call(
            [DEBUGFS, "-R", f'dump "{ext_path}" "{loc_path}"', base_img],
            stderr=subprocess.DEVNULL,
        )
        with open(loc_path, "r", encoding="utf-8") as f:
            txt = f.read()
        txt = bump_incremental_in_prop(txt, target_inc, ext_path)
        if extra_props or banner:
            drop = REMOVED_SYSTEM_PROPS if ext_path == "system/build.prop" else None
            txt = apply_props_cleanly(txt, extra_props, section_banner=banner, drop_keys=drop)
        with open(loc_path, "w", encoding="utf-8") as f:
            f.write(txt)

    cmds: List[str] = []

    # Step 3A: Surgical GSI debloat from hw_perf_spec.json + hw_daemon_spec.json + boot_charger_spec.json
    raw_remove_paths: List[str] = []
    raw_remove_paths.extend(hw_spec.get("remove_paths") or [])
    raw_remove_paths.extend(daemon_spec.get("remove_paths") or [])
    raw_remove_paths.extend(daemon_spec.get("remove_files") or [])
    raw_remove_paths.extend(boot_spec.get("remove_paths") or [])
    raw_remove_paths.extend(boot_spec.get("remove_files") or [])
    removed_targets: List[str] = []
    seen_removes = set()
    total_removed_bytes = 0
    total_removed_files = 0
    total_removed_dirs = 0

    if raw_remove_paths:
        print(f"3a. Planning surgical recursive removal of {len(raw_remove_paths)} target paths...")
    for raw_p in raw_remove_paths:
        ext_p = normalize_ext_path(raw_p)
        if not ext_p or ext_p in seen_removes:
            continue
        # Skip if an ancestor directory is already scheduled for removal
        if any(ext_p.startswith(prev + "/") for prev in seen_removes):
            continue
        assert_safe_removal_target(ext_p)
        st = debugfs_stat(v12_img, ext_p)
        if st is None:
            if args.allow_missing_remove:
                print(f"  [SKIP-MISSING] {ext_p}")
                continue
            raise FileNotFoundError(
                f"remove_paths entry does not exist in base image: {ext_p} (raw: {raw_p})"
            )
        r_cmds, r_bytes, r_files, r_dirs = collect_recursive_remove_cmds(v12_img, ext_p)
        cmds.extend(r_cmds)
        seen_removes.add(ext_p)
        removed_targets.append(ext_p)
        total_removed_bytes += r_bytes
        total_removed_files += r_files
        total_removed_dirs += r_dirs

    if removed_targets:
        print(
            f"  Queued {len(removed_targets)} debloat paths "
            f"({total_removed_files} files, {total_removed_dirs} dirs, "
            f"{total_removed_bytes / (1024 * 1024):.2f} MiB logical)."
        )

    # Also ensure stale preopted oat/ directories never conflict with updated APKs
    for stale_oat in (
        "system/system_ext/app/JellyStarLights/oat",
        "system/system_ext/priv-app/Launcher3QuickStep/oat",
    ):
        if stale_oat not in seen_removes and debugfs_stat(v12_img, stale_oat) is not None:
            oat_cmds, _, _, _ = collect_recursive_remove_cmds(v12_img, stale_oat)
            cmds.extend(oat_cmds)

    # Step 3B: Ensure required destination directories exist with 040755 + system_file SELinux label
    ensure_dirs = [
        "system/system_ext/app/JellyStarLights",
        "system/system_ext/quirks",
        "system/system_ext/quirks/keylayout",
        "system/product/overlay/NavigationBarMode3Button",
        "system/product/overlay/NavigationBarModeGestural",
        "system/product/etc/res",
        "system/product/etc/res/values",
        "system/product/etc/res/values/charger",
        "system/product/etc/res/images",
        "system/product/etc/res/images/charger",
    ]
    for d in ensure_dirs:
        if debugfs_stat(v12_img, d) is None:
            cmds.append(f'mkdir "{d}"')
        cmds.append(f'set_inode_field "{d}" mode 040755')
        cmds.append(f'set_inode_field "{d}" uid 0')
        cmds.append(f'set_inode_field "{d}" gid 0')
        cmds.append(f'ea_set -f "{selinux_file}" "{d}" security.selinux')

    # Step 3C: Resolve all V12 staged & fallback artifacts
    require_staged = not args.allow_staging_fallback
    artifact_plan = [
        # V12 staged track outputs (hw-daemon, yt-bridge, ui-smallscreen, hw-perf, boot-charger)
        ("ledbeltd.jar", "system/system_ext/framework/ledbeltd.jar", "0100644", require_staged),
        ("JellyStarLights.apk", "system/system_ext/app/JellyStarLights/JellyStarLights.apk", "0100644", require_staged),
        ("jellystar-ledbeltd.rc", "system/system_ext/etc/init/jellystar-ledbeltd.rc", "0100644", require_staged),
        ("unihertz-mtk-kpd.kl", "system/system_ext/quirks/keylayout/unihertz-mtk-kpd.kl", "0100644", require_staged),
        ("JellyStarFrameworkOverlay.apk", "system/product/overlay/JellyStarFrameworkOverlay.apk", "0100644", require_staged),
        ("JellyStarCarrierOverlay.apk", "system/product/overlay/JellyStarCarrierOverlay.apk", "0100644", require_staged),
        ("JellyStarSettingsOverlay.apk", "system/product/overlay/JellyStarSettingsOverlay.apk", "0100644", require_staged),
        ("NavigationBarMode3ButtonOverlay.apk", "system/product/overlay/NavigationBarMode3Button/NavigationBarMode3ButtonOverlay.apk", "0100644", require_staged),
        ("NavigationBarModeGesturalOverlay.apk", "system/product/overlay/NavigationBarModeGestural/NavigationBarModeGesturalOverlay.apk", "0100644", require_staged),
        ("jellystar-perf.rc", "system/system_ext/etc/init/jellystar-perf.rc", "0100644", require_staged),
        ("charger.rc", "system/etc/init/charger.rc", "0100644", require_staged),
        ("bootanimation.zip", "system/product/media/bootanimation.zip", "0100644", require_staged),
        ("bootanimation.zip", "system/media/bootanimation.zip", "0100644", require_staged),
        ("animation.txt", "system/product/etc/res/values/charger/animation.txt", "0100644", require_staged),
        ("prod_battery_scale.png", "system/product/etc/res/images/charger/battery_scale.png", "0100644", require_staged),
        ("prod_battery_fail.png", "system/product/etc/res/images/charger/battery_fail.png", "0100644", require_staged),
        ("prod_battery_fail.png", "system/product/etc/res/images/charger/battery_overheat.png", "0100644", require_staged),
        ("font_percent.png", "system/product/etc/res/images/charger/font_percent.png", "0100644", require_staged),
        ("battery_scale.png", "system/etc/res/images/charger/battery_scale.png", "0100644", require_staged),
        ("battery_fail.png", "system/etc/res/images/charger/battery_fail.png", "0100644", require_staged),
        # Unchanged V11/V12 fallback assets
        ("ledbeltd", "system/system_ext/bin/ledbeltd", "0100755", False),
        ("Launcher3QuickStep.apk", "system/system_ext/priv-app/Launcher3QuickStep/Launcher3QuickStep.apk", "0100644", require_staged),
    ]

    inject_specs: List[Tuple[str, str, str, str]] = []
    planned_ext_paths = set()
    for fname, ext_path, mode, req_st in artifact_plan:
        loc_path, origin = resolve_artifact(fname, staging_dir, fallback_dir, req_st)
        inject_specs.append((loc_path, ext_path, mode, origin))
        planned_ext_paths.add(ext_path)

    # Extra files from hw_daemon_spec.json & boot_charger_spec.json (with optional SHA-256 verification)
    extra_dirs_needed: List[str] = []
    spec_items: List[Tuple[str, Dict]] = []
    for item in daemon_spec.get("inject_files") or []:
        spec_items.append(("daemon-spec", item))
    for item in boot_spec.get("inject_files") or []:
        spec_items.append(("boot-spec", item))

    for spec_tag, item in spec_items:
        src_path = os.path.abspath(str(item["src"]))
        dst_path = normalize_ext_path(str(item["dst"]))
        mode = str(item.get("mode", "0100644"))
        exp_sha = item.get("sha256")
        if exp_sha and os.path.isfile(src_path):
            actual_sha = hashlib.sha256(open(src_path, "rb").read()).hexdigest()
            assert actual_sha == exp_sha, (
                f"SHA-256 mismatch for {src_path} ({spec_tag}): {actual_sha} != {exp_sha}"
            )
        if dst_path in planned_ext_paths:
            continue
        assert os.path.isfile(src_path) and os.path.getsize(src_path) > 0, (
            f"Missing extra staged file from {spec_tag}: {src_path}"
        )
        assert dst_path.startswith("system/"), f"Unsupported dst outside system/: {dst_path}"
        parts = dst_path.split("/")[:-1]
        for i in range(2, len(parts) + 1):
            d_cand = "/".join(parts[:i])
            if d_cand not in ensure_dirs and d_cand not in extra_dirs_needed:
                if debugfs_stat(v12_img, d_cand) is None:
                    extra_dirs_needed.append(d_cand)
        inject_specs.append((src_path, dst_path, mode, spec_tag))
        planned_ext_paths.add(dst_path)

    # Optional prebuilt AOT oat/arm64 artifacts for ledbeltd.jar (injected only when staged and matching ledbeltd.jar)
    for oat_rel in ("oat/arm64/ledbeltd.odex", "oat/arm64/ledbeltd.vdex"):
        oat_src = os.path.join(staging_dir, oat_rel)
        if os.path.isfile(oat_src) and os.path.getsize(oat_src) > 0:
            oat_dst = f"system/system_ext/framework/{oat_rel}"
            if oat_dst not in planned_ext_paths:
                parts = oat_dst.split("/")[:-1]
                for i in range(2, len(parts) + 1):
                    d_cand = "/".join(parts[:i])
                    if d_cand not in ensure_dirs and d_cand not in extra_dirs_needed:
                        if debugfs_stat(v12_img, d_cand) is None:
                            extra_dirs_needed.append(d_cand)
                inject_specs.append((oat_src, oat_dst, "0100644", "staging-aot"))
                planned_ext_paths.add(oat_dst)

    for d in extra_dirs_needed:
        cmds.append(f'mkdir "{d}"')
        cmds.append(f'set_inode_field "{d}" mode 040755')
        cmds.append(f'set_inode_field "{d}" uid 0')
        cmds.append(f'set_inode_field "{d}" gid 0')
        cmds.append(f'ea_set -f "{selinux_file}" "{d}" security.selinux')
        ensure_dirs.append(d)

    inject_specs.extend([
        (os.path.join(tmp_dir, "system_build.prop"), "system/build.prop", "0100600", "generated"),
        (os.path.join(tmp_dir, "product_build.prop"), "system/product/etc/build.prop", "0100600", "generated"),
        (os.path.join(tmp_dir, "system_ext_build.prop"), "system/system_ext/etc/build.prop", "0100600", "generated"),
    ])

    for loc_path, ext_path, mode, _origin in inject_specs:
        assert os.path.exists(loc_path) and os.path.getsize(loc_path) > 0, f"Missing {loc_path}"
        if debugfs_stat(v12_img, ext_path) is not None:
            cmds.append(f'rm "{ext_path}"')
        cmds.append(f'write "{loc_path}" "{ext_path}"')
        cmds.append(f'set_inode_field "{ext_path}" mode {mode}')
        cmds.append(f'set_inode_field "{ext_path}" uid 0')
        cmds.append(f'set_inode_field "{ext_path}" gid 0')
        cmds.append(f'ea_set -f "{selinux_file}" "{ext_path}" security.selinux')

    cmd_file = os.path.join(tmp_dir, "debugfs_cmds.txt")
    with open(cmd_file, "w", encoding="utf-8") as f:
        f.write("\n".join(cmds) + "\n")

    print(f"3b. Applying {len(cmds)} debugfs operations into {v12_img}...")
    subprocess.check_call([DEBUGFS, "-w", "-f", cmd_file, v12_img])

    print("4. Verifying removed paths, injected files, modes, sizes, and SELinux xattrs...")
    for rem_p in removed_targets:
        assert (
            debugfs_stat(v12_img, rem_p) is None
        ), f"Removed path still present in v12.img: {rem_p}"

    for d in ensure_dirs:
        st = debugfs_stat(v12_img, d)
        assert st is not None, f"Missing directory {d}"
        assert (
            'security.selinux (26) = "u:object_r:system_file:s0\\000"' in st
        ), f"SELinux mismatch on dir {d}:\n{st}"

    for loc_path, ext_path, mode, origin in inject_specs:
        st = debugfs_stat(v12_img, ext_path)
        assert st is not None, f"Injected file missing: {ext_path}"
        exp_sz = os.path.getsize(loc_path)
        assert f"Size: {exp_sz}" in st, f"Size mismatch for {ext_path}: expected {exp_sz}\n{st}"
        assert f"Mode:  {mode[-4:]}" in st, f"Mode mismatch for {ext_path}: expected {mode[-4:]}\n{st}"
        assert (
            'security.selinux (26) = "u:object_r:system_file:s0\\000"' in st
        ), f"SELinux mismatch for {ext_path}:\n{st}"
        print(f"  OK [{origin:9s}]: {ext_path} ({exp_sz} bytes, mode={mode[-4:]})")

    after_fs = get_fs_counters(v12_img)
    blk_sz = after_fs.get("Block size", 4096)
    freed_blocks = after_fs.get("Free blocks", 0) - before_fs.get("Free blocks", 0)
    freed_inodes = after_fs.get("Free inodes", 0) - before_fs.get("Free inodes", 0)
    freed_mib = (freed_blocks * blk_sz) / (1024 * 1024)
    free_total_mib = (after_fs.get("Free blocks", 0) * blk_sz) / (1024 * 1024)
    print(
        f"  Filesystem delta: +{freed_blocks} free 4K blocks ({freed_mib:+.2f} MiB net freed, "
        f"+{freed_inodes} free inodes; total free space = {free_total_mib:.2f} MiB)"
    )

    print("5. Running e2fsck -fn on v12.img...")
    subprocess.check_call([E2FSCK, "-fn", v12_img])

    print("6. Converting v12.img -> v12.simg...")
    if os.path.exists(v12_simg):
        os.remove(v12_simg)
    subprocess.check_call([IMG2SIMG, v12_img, v12_simg])

    with open(v12_simg, "rb") as f:
        magic = f.read(4)
    assert magic == b"\x3a\xff\x26\xed", f"Invalid Android sparse magic: {magic.hex()}"

    print(
        f"ALL DONE! v12.img={os.path.getsize(v12_img)} bytes, "
        f"v12.simg={os.path.getsize(v12_simg)} bytes (sparse magic={magic.hex()})"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
