# Unihertz Jelly Star — Android 17 Custom Optimized GSI (V11)

> 专为 **Unihertz Jelly Star (MT6789 / Helio G99 · 3.0" 480×854 · 8GB RAM · 256GB UFS 2.2 · 2000mAh)** 深度定制与极限调优的 **Android 17** 精简系统镜像与开源工具链。
>
> A deeply customized, hardware-tuned **Android 17** Device-Optimized GSI build & source toolkit for **Unihertz Jelly Star (MT6789 / Helio G99)** — built on top of PeterGSI (`CP2A.260605.016`), keeping full compatibility with stock vendor HALs and **100% non-destructive flashing (no `/data` wipe when upgrading from PeterGSI / earlier versions)**.

---

## Visual Preview / 视觉预览

| Android 17 Native Boot Animation (480×854 @ 30fps) | OnePlus-Style Dynamic Offline Charging (40-frame RGB + Live `%`) |
| :---: | :---: |
| <img src="assets/bootanim_preview.png" width="180" alt="Android 17 BootAnimation" /> | <img src="assets/v11_charger_preview.png" width="640" alt="V11 Dynamic Offline Charging" /> |

---

## Key Features / 核心特性

### 1. Hardware Integration / 真机硬件全适配
- **Transparent Back LED Belt + Flashlight (`apps/JellyStarLights`)**: Native RGB/warm/cool/green/blue LED belt control + clean standalone Flashlight app & Quick Settings tiles.
- **Programmable Side Button (`apps/ledbeltd` + `system/keylayout/unihertz-mtk-kpd.kl`)**: Single-click, double-click, and long-press mapping to **any installed app** or in-app shortcut/action (AI assistant, voice input, payment scanner, etc.) without stray camera events.
- **Built-in Localhost Xiaoyuzhou & YouTube Pure-Audio Podcast RSS Bridge (`apps/ledbeltd/XiaoyuzhouRssServer` v1.4 on `127.0.0.1:8787`)**:
  - **Xiaoyuzhou**: Unlocks Chinese podcasts whose `feed.xyzfm.space` feeds are blocked by Tengine IP/UA ACLs — merges up to 200 historical episodes from Apple Podcasts CN with live real-time episodes & full untruncated Shownotes from Xiaoyuzhou web (`__NEXT_DATA__`).
  - **YouTube Pure-Audio Bridge** (inspired by `cwuom/NeriPlayer`): Turns any YouTube channel (`@handle`, `UC...`, video link, or channel search) and playlist into a podcast RSS feed (preserving livestream VOD history) with 3-mode filtering (`?mode=noshorts`, `?mode=long`, `?mode=full`, or `?min=N`), `VISIONOS` → `ANDROID_VR` → `IOS_PRODUCER` (+ optional signed-in cookie `TVHTML5`) audio resolution, automatic `visitorData` reuse, tail-byte `403` pre-verification + per-video client rejection memory, **1 MB → 128 KB adaptive resumable Range chunk streaming**, `429`/`503` backoff, and automatic local Clash/proxy chain fallback.
  - Built-in 3.0-inch dark-mode search, filter, diagnostic & 1-tap AntennaPod subscribe page at `http://127.0.0.1:8787/` (zero modification to official AntennaPod, 0 extra background processes).
- **Unified Capacitive 3-Button + Full Gesture Navigation (`overlays/NavigationBarMode3ButtonOverlay` + `overlays/JellyStarCarrierOverlay`)**:
  - Physical capacitive Back / Home / Recents buttons always work with crisp 30ms haptic feedback **simultaneously** alongside full screen edge-swipe gestures.
  - Completely eliminates the bottom white gesture pill bar and virtual on-screen navigation buttons (`🔺⚪⬛`) to maximize the 3.0-inch display.
- **Fingerprint & Native Night Light**: Full vendor fingerprint HAL support and native Android Night Light overlay enabled.

### 2. Minimalist Small-Screen UI & Bloat Removal / 3 寸小屏极简定制
- **Debloated**: Removed microG, Wireless Emergency Alerts, Terminal, Shizuku, and stock launcher bloat; defaults cleanly to **Mako Launcher** patched with **Omarchy** color palettes (Tokyo Night, Dracula, Catppuccin, Nord, Gruvbox, etc. — `patches/mako`).
- **CameraLite Rear-Only Edition (`patches/cameralite`)**: Stripped front-camera/snapshot clutter for crisp rear photo/QR/video capture, and hooked the thumbnail Gallery button directly into the installed native Gallery app (zero Google Photos crash).
- **Clean Typography Settings, Status Bar, QS Footer & Notification Shade (`overlays/JellyStarSettingsOverlay` + `overlays/JellyStarCarrierOverlay` + `overlays/JellyStarFrameworkOverlay`)**: Removed circular icon clutter in Settings with balanced left padding; hidden carrier label in status bar & lockscreen; removed the `"You're all caught up 🏆"` empty notification shade banner; permanently hidden the Quick Settings footer build number (`17 (CP2A.260605.016)`) and suppressed the persistent `"USB debugging connected"` notification (`persist.adb.notify=0`) while keeping Developer Options & ADB fully active.
- **Zero Bottom Inset (`0px` full-bleed)**: Patched `TaskbarStashController.getContentHeightToReportToApps()` -> `0` and zeroed `navigation_bar_height` (`0dp`) so apps like AntennaPod and Neriplayer use 100% of the screen bottom while retaining `32dp` bottom swipe-up and `30dp` side back gestures.
- **Recents Upgrade (`patches/launcher3` + `patches/services`)**: Replaced bottom `Screenshot` action with direct **`Clear all`** and removed the awkward far-left scroll-to-clear button.
- **Strict Rotation Lock**: Prevents unintended auto-rotation on the tiny 3.0" display unless explicitly enabled.

### 3. Android 17 Boot Logo, BootAnimation & Dynamic Offline Charging (V11)
- **Android 17 Vector Boot Logo (`logo_a17_v11.bin`)**: Replaced stock Unihertz splash & legacy 2012-era 3D battery slots with minimalist Android 17 vector artwork on pure `#000000` black.
- **Native 480×854 @ 30fps Boot Animation**: Eliminates the clipped/overflowing `512×128` AOSP fallback `ANDROID` mask; seamlessly transitions from Bootloader `Slot 0`/`Slot 38` into a smooth rotating Android 17 spiral with subtle shimmer.
- **Fixed MT6789 Offline Charging + OnePlus-Style Dynamic Ring (`system/init/charger.rc` + `system/charger/animation.txt`)**:
  - Fixes SELinux `dri_device` denial on `/dev/dri/card0` (via `u:r:init_gsi:s0` domain) so `/system/bin/charger` takes over display cleanly from Bootloader `Slot 2`.
  - 40-frame full-color 24-bit RGB energy ring encoded in Android `libminui`'s native row-interlaced (`y % frames`) format across 5 SOC tiers (`0–19%`, `20–49%`, `50–79%`, `80–99%`, and **100% closed glowing emerald ring**) with centered live `0%–100%` geometric percentage readout.
  - Enables `ro.charger.enable_suspend=true` so the screen blanks cleanly after animation cycles and the Helio G99 enters deep suspend — fixing trickle-charge stalls when charging from 0%.

### 4. Helio G99 / 8GB RAM / UFS 2.2 / 2000mAh Tuning (V11)
Every tuning parameter is verified against Android 17 system binaries and live `MT6789` sysfs nodes (no placebo `build.prop` tweaks):
- **ART & App Cold Launch**: Balanced 8-core `dex2oat` threads (`boot=8`, `install=6`, `bg=4`) while keeping default Zygote IPC (avoiding SELinux `usap_pool_primary` denials).
- **2000mAh Battery Savings**: Disabled always-on Perfetto tracing daemons (`persist.traced.enable=0`, stopping `traced` & `traced_probes`) and capped background EAS uclamp (`background=50%`, `system-background=75%`) while keeping SurfaceFlinger VSyncs intact on screen-off for instant screen-off fingerprint wake & unlock.
- **8GB LPDDR4X + ZRAM & LMKD**: Lowered aggressive swap churn (`vm.swappiness=60`, `vm.vfs_cache_pressure=80`, `vm.page-cluster=0`) and tuned LMKD PSI thresholds (`psi_partial=70ms`, `psi_complete=250ms`, `thrashing_limit=50`, `swap_free_low=15%`) for far better background app retention on the 480×854 low-texture display.
- **Samsung UFS 2.2 Random I/O**: Reduced oversized `1024KB`/`512KB` read-ahead to `128KB` (`sda`/`sdb`) and `256KB` (`sdc`), plus `tcp_fastopen=3`.
- **Fixed 60Hz ST7701S + Mali-G57 MC2**: Disabled redundant VRR refresh-rate content detection (`ro.surface_flinger.use_content_detection_for_refresh_rate=false`), explicitly disabled SurfaceFlinger Planner layer caching (`debug.sf.enable_layer_caching=0`) to fix MT6789 vendor HWC `DpAsyncBlitStream` launch flicker, and enabled `top-app`/`foreground` `cpu.uclamp.latency_sensitive=1`.

---

## Flashing Guide (Non-Destructive Upgrade) / 刷机教程（不擦除资料）

> **Prerequisites / 前置条件**
> - Bootloader unlocked (`ro.boot.flash.locked=0`) and `vbmeta` verification disabled (`--disable-verity --disable-verification`).
> - Upgrading from PeterGSI Android 17 / earlier Jelly Star GSI versions **does NOT require wiping `/data`**.
> - Coming from stock Android 13/14/16 ROM for the very first time? You must format userdata once (`fastboot -w`) after flashing `system` and disabled `vbmeta`.

### Option A: One-Click Script (Linux / macOS)
Download `jellystar_a17_v11.img.xz` and `logo_a17_v11.bin` from **[Releases](../../releases)**, verify `SHA256SUMS.txt`, and run:

```bash
chmod +x scripts/flash_v11.sh
./scripts/flash_v11.sh jellystar_a17_v11.img.xz logo_a17_v11.bin
```

### Option B: Manual Commands / 手动刷入
```bash
# 1. Decompress system image
xz -dk jellystar_a17_v11.img.xz

# 2. (Optional) Flash Android 17 Boot & Charging Logo in bootloader fastboot
adb reboot bootloader
fastboot flash logo logo_a17_v11.bin

# 3. Flash V11 system image in userspace fastbootd (replace system_b with your active slot)
fastboot reboot fastboot
fastboot flash system_b jellystar_a17_v11.img
fastboot reboot
```

---

## Repository Layout / 仓库结构

```text
├── apps/
│   ├── JellyStarLights/          # Back RGBW LED belt & Flashlight app source
│   └── ledbeltd/                 # Programmable side-key & capacitive 3-button haptic daemon
├── overlays/
│   ├── JellyStarCarrierOverlay/  # Hide carrier label + hide gesture pill & virtual 3-button bar + empty shade banner
│   ├── JellyStarFrameworkOverlay/# Hide QS footer build number (bugreport_status) permanently
│   ├── JellyStarSettingsOverlay/ # Clean text-only Settings UI
│   ├── NavigationBarMode3ButtonOverlay/ # Unified gesture + physical 3-button nav
│   └── NavigationBarModeGesturalOverlay/ # Zero bottom inset (0dp) with 32dp/30dp gesture zones
├── patches/
│   ├── cameralite/               # Rear-only CameraLite & native Gallery hook
│   ├── mako/                     # Omarchy palettes for Mako Launcher
│   ├── launcher3/                # Recents Clear All button & Taskbar pill removal
│   └── services/                 # services.jar signature grant patch
├── system/
│   ├── init/                     # charger.rc, jellystar-perf.rc, jellystar-ledbeltd.rc
│   ├── keylayout/                # unihertz-mtk-kpd.kl
│   └── charger/                  # animation.txt (40-frame OnePlus-style descriptor)
├── scripts/                      # Logo/BootAnim/Charger/Overlay generators, pack_v11.py, flash_v11.sh
└── assets/                       # Previews & extracted Android 17 monochrome SVGs
```

---

## Credits & Disclaimer / 致谢与免责声明
- Base Android 17 GSI: **PeterGSI** (`CP2A.260605.016`)
- Color themes inspired by **Omarchy**
- YouTube audio stream transport inspired by **[NeriPlayer](https://github.com/cwuom/NeriPlayer)**
- Use at your own risk — always back up your `logo` partition and user data before flashing.
