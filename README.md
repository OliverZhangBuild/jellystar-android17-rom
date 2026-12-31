# Unihertz Jelly Star — Android 17 Custom Optimized GSI (V11)

> 专为 **Unihertz Jelly Star (`MT6789` / Helio G99 · 3.0" `480×854@60Hz` · 8GB RAM · 256GB UFS 2.2 · 2000mAh)** 深度定制与极限调优的 **Android 17** 精简系统镜像、开源工具链与上游自动同步体系。
>
> A deeply customized, hardware-tuned **Android 17** Device-Optimized GSI build, full customization toolkit, and automated upstream-sync pipeline for **Unihertz Jelly Star (`MT6789` / Helio G99)** — built on **PeterGSI (`CP2A.260605.016`)**, keeping stock vendor HAL compatibility and **100% non-destructive upgrades (never wipes `/data` when upgrading from PeterGSI or earlier Jelly Star V-builds)**.

- **完整中英个性化清单 / Full Customization Catalog**: [`docs/CUSTOMIZATIONS.md`](docs/CUSTOMIZATIONS.md)
- **上游同步、一键更新与 Issue/PR 贡献流程 / Upstream Sync & Auto-Update Guide**: [`docs/UPSTREAM_SYNC.md`](docs/UPSTREAM_SYNC.md)
- **上游版本清单 / Machine-Readable Upstream Manifest**: [`upstreams.json`](upstreams.json)

---

## Visual Preview / 视觉预览

| Android 17 Native Boot Animation (`480×854 @ 30fps`) | OnePlus-Style Dynamic Offline Charging (`40-frame RGB + Live %`) |
| :---: | :---: |
| <img src="assets/bootanim_preview.png" width="180" alt="Android 17 BootAnimation" /> | <img src="assets/v11_charger_preview.png" width="640" alt="V11 Dynamic Offline Charging" /> |

---

## All Customizations Summary / 全部个性化设置一览

> 每一项的详细技术参数、源码路径、Sysfs/BuildProp 数值与 32 套主题全列表请参阅 **[`docs/CUSTOMIZATIONS.md`](docs/CUSTOMIZATIONS.md)**。
> For exact technical specs, file paths, sysfs/build.prop values, and all 32 Mako palettes, see **[`docs/CUSTOMIZATIONS.md`](docs/CUSTOMIZATIONS.md)**.

### 1. 硬件交互与外设全适配 / Hardware Integration
- **透明背壳 RGBW 灯带 + 独立手电筒 / Back RGBW LED Belt & Standalone Flashlight** (`apps/JellyStarLights` + `apps/ledbeltd`): 移除原厂失效 shortcut 手电筒；重写原生灯带/手电筒 App 与快捷磁贴，完整支持白/暖/冷/黄/绿/蓝光直控（`IAguiLedBeltLight` HAL）。
- **可编程实体侧键 / Programmable Side Hardware Key** (`system/keylayout/unihertz-mtk-kpd.kl` + `apps/ledbeltd`): 解除侧键默认相机事件，独占支持**单击 / 双击 / 长按**映射整机**任意已安装 APK** 或应用内动作（如 AI 助手 Alma、支付宝扫码、语音/拍照等），支持息屏唤醒。
- **实体电容三大金刚 + 全屏手势同时生效 / Simultaneous Capacitive 3-Button + Full Edge Gestures** (`overlays/NavigationBarMode3ButtonOverlay` + `overlays/NavigationBarModeGesturalOverlay` + `overlays/JellyStarCarrierOverlay`): 无论导航菜单如何选择，底部实体电容三键始终可用且带 30ms 震动反馈，同时保留侧滑返回（`30dp`）和底部上滑（`32dp`）手势；彻底消除底部小白条与虚拟三键（`🔺⚪⬛`）。
- **指纹息屏一触解锁 & 原生夜灯 / Instant Screen-Off Fingerprint & Native Night Light**: 完整启用 vendor 指纹 HAL、指纹设置入口、息屏直触亮屏解锁及原生 Night Light。
- **3 寸小屏严格锁屏竖屏 / Strict Rotation Lock**: 杜绝自动回弹旋转，仅在手动打开自动旋转时生效。

### 2. 3 寸小屏极简 UI 与系统净化 / Minimalist 3.0" UI & Debloat
- **0px 零底部留白 / Zero Bottom Inset**: `navigation_bar_height=0dp` + `TaskbarStashController.getContentHeightToReportToApps() -> 0`，彻底消除 AntennaPod / NeriPlayer 等应用底部多余黑边。
- **多任务「全部清除」/ Recents Direct Clear All** (`patches/launcher3` + `patches/services`): 多任务底部 `Screenshot` 改为 **`Clear all`**，删除最左侧冗余清除按钮。
- **纯文字极简设置页 / Text-Only Settings UI** (`overlays/JellyStarSettingsOverlay`): 移除所有冗余圆形图标，保留舒适 `16dp` 左侧留白。
- **状态栏 / 下拉栏 / 通知栏深度净化 / Ultra-Clean Status Bar, QS & Shade**:
  - 隐藏左上角及锁屏运营商文字（「中国广电」等，`overlays/JellyStarCarrierOverlay`）。
  - 去掉通知栏空白提示 `"You're all caught up 🏆"`（`overlays/JellyStarCarrierOverlay`）。
  - **永久隐藏下拉栏版本号 `17 (CP2A.260605.016)`**（静态框架 RRO `overlays/JellyStarFrameworkOverlay`，保留开发者选项与 USB 调试开启）。
  - **永久隐藏 `"USB debugging connected"` 常驻通知**（`persist.adb.notify=0`）。
- **精简去臃肿 + 桌面与相机定制 / Debloat, Mako Launcher & Rear-Only CameraLite**:
  - 移除 microG、Wireless Emergency Alerts、Terminal、Shizuku、原厂桌面入口。
  - 默认桌面采用 **Mako Launcher** 并注入 **32 套 Omarchy 配色**（Catppuccin、Tokyo Night、Gruvbox、Nord、Kanagawa、Everforest、Rosé Pine、Vantablack 等，`patches/mako`）。
  - **CameraLite 仅后置版**（`patches/cameralite`）：去前置与快照杂项，保留后置拍照/扫码/录像，相册缩略图直连原生相册 `org.fossify.gallery`（无 Google Photos 不崩溃）。
- **Android 17 第三方兼容修复 / Android 17 App Compat**: `flash_v11.sh` / `update_rom.sh` 自动为 **ObtainX**（`dev.bikram.obtainx`，`targetSdk=36`）设置 `am compat disable 296478951`，根治安装应用时 `BAL blocked. goo.gle/android-bal` 拦截。

### 3. 内置本地播客桥接（小宇宙 + YouTube 纯音频流 v1.4）/ Built-in Localhost Podcast Bridge
- 运行于 `ledbeltd` 内部（`http://127.0.0.1:8787`，零额外后台进程，完美配合**官方无修改 AntennaPod**）：
  - **小宇宙 RSS 解锁**：合并 Apple Podcasts CN 最多 200 集历史节目 + 小宇宙网页 `__NEXT_DATA__` 实时更新与完整 Shownotes。
  - **YouTube 纯音频 RSS & 自适应 Range 音频流**（参考 **[NeriPlayer](https://github.com/cwuom/NeriPlayer)**）：支持频道/播放列表/`@handle`/关键词搜索与直播回放 VOD；网页端提供三档过滤（`过滤 Shorts` / `过滤短视频+切片` / `全部 Full` + `?min=N`）；采用 `VISIONOS` → `ANDROID_VR` → `IOS_PRODUCER`（+ 可选登录 Cookie `TVHTML5`）客户端栈、自动复用 `visitorData`、尾字节 403 预检与按视频客户端冷却、**1 MB → 128 KB 自适应 Range 分片续传**、429/503 退避与本地 Clash/代理自动回退链。

### 4. Android 17 开机 Logo、原生开机动画、动态关机充电与 Helio G99 调优 / Boot, Charging & Tuning
- **开机 Logo & 动画**：纯黑底 Android 17 矢量 Logo（`logo_a17_v11.bin`）+ 原生 `480×854 @ 30fps` 旋转动画（彻底消除溢出屏幕的 `ANDROID` 字幕）。
- **MT6789 关机充电修复 + 40 帧动态光环**：修复 `/dev/dri/card0` SELinux 权限，OnePlus 风格 40 帧 24-bit RGB 能量环 + 实时 `%` 字模，开启 `ro.charger.enable_suspend=true` 修复 0% 耗尽关机充不进电。
- **Helio G99 / 8GB / UFS 2.2 / 2000mAh 实测调优**：
  - `debug.sf.enable_layer_caching=0`（修复 MT6789 HWC `DpAsyncBlitStream` 打开应用闪屏）。
  - `persist.traced.enable=0`（关闭 Perfetto 常驻进程省电）、`dex2oat` 8/6/4 线程均衡、LMKD PSI + VM/ZRAM 调优、UFS 2.2 预读 `128KB/256KB`、EAS uclamp 调度、`tcp_fastopen=3`。

---

## Upstream Integration & Auto-Sync / 上游对接与自动更新

本仓库通过 [`upstreams.json`](upstreams.json) 与 GitHub Actions（[`.github/workflows/upstream-sync.yml`](.github/workflows/upstream-sync.yml)）自动对接全部上游：

| Upstream | Repository / Source | Pinned | Sync & Contribution |
| :--- | :--- | :--- | :--- |
| **PeterGSI Android 17** | [`PeterGSI/patches`](https://gitea.angry.im/PeterGSI/patches) (`aosp17`) · [Binaries](https://share.typeblog.net/share/KvBXSEXP) | `CP2A.260605.016` | Weekly Action check + `./scripts/update_rom.sh --rebuild` |
| **Mako Launcher** | [`rama-io/mako`](https://github.com/rama-io/mako) | `2026.60` | Weekly Action + `sync_upstream.py fetch mako-launcher` |
| **Omarchy Themes** | [`omacom/omarchy`](https://github.com/omacom/omarchy) | `v4.6.3` | Weekly Action + palette sync |
| **NeriPlayer** | [`cwuom/NeriPlayer`](https://github.com/cwuom/NeriPlayer) | `NeriPlayer-6a810de1f.12271707` | Weekly Action (YouTube audio stream reference) |
| **ObtainX** | [`bikram-agarwal/ObtainX`](https://github.com/bikram-agarwal/ObtainX) | `v2.38.0` | Weekly Action + Android 17 BAL fix & upstream Issue helper |
| **AntennaPod** | [`AntennaPod/AntennaPod`](https://github.com/AntennaPod/AntennaPod) | `3.13.0` | Weekly Action (unmodified official app) |

### 一键拉取最新更新 / One-Command Self-Update
```bash
# 1. 直接拉取仓库最新代码 + 下载最新 Release + 校验 SHA-256 + 无损刷机（不擦除 /data）
./scripts/update_rom.sh

# 2. 检查全部上游（PeterGSI / Mako / Omarchy / NeriPlayer / ObtainX）是否有新版本
./scripts/update_rom.sh --check

# 3. 当 PeterGSI 发布新底包时，一键将全部 Jelly Star 定制重新打入新底包并无损刷机
./scripts/update_rom.sh --rebuild /path/to/new_petergsi_a17.img
```

### 本地修 Bug 自动同步并向上游提 Issue / PR / Sync Local Bugfixes Upstream
```bash
# 自动查重 + 向上游提 Issue + 记录到 upstreams.json 并自动 commit & push 到本仓库
python3 scripts/sync_upstream.py upstream-issue --upstream obtainx --title "..." --body-file bug.md --sync

# 自动 Fork 上游 + 应用本地 .patch + 提 PR + 记录到 upstreams.json 并同步本仓库
python3 scripts/sync_upstream.py upstream-pr --upstream mako-launcher --branch fix/issue --title "..." --body-file pr.md --patch fix.patch --draft --sync
```
详细说明见 **[`docs/UPSTREAM_SYNC.md`](docs/UPSTREAM_SYNC.md)**。

---

## Manual Flashing Guide (Non-Destructive) / 手动无损刷入指南

> **Prerequisites / 前置条件**: Bootloader unlocked & `vbmeta` verification disabled. Upgrading from PeterGSI Android 17 or earlier V-builds **does NOT wipe `/data`**. First-time install from stock Android 13/14/16 requires a one-time `fastboot -w`.

Download `jellystar_a17_v11.img.xz`, `logo_a17_v11.bin`, and `SHA256SUMS.txt` from **[Releases](../../releases)**:
```bash
sha256sum -c SHA256SUMS.txt
chmod +x scripts/flash_v11.sh
./scripts/flash_v11.sh jellystar_a17_v11.img.xz logo_a17_v11.bin
```

---

## Repository Layout / 仓库结构

```text
├── .github/workflows/            # Weekly upstream-sync PR/Issue bot + CI verification
├── docs/
│   ├── CUSTOMIZATIONS.md         # Full bilingual (CN/EN) catalog of every customization
│   └── UPSTREAM_SYNC.md          # Upstream tracking, self-update & Issue/PR workflow
├── upstreams.json                # Machine-readable upstream versions, patches & tracked PRs/Issues
├── apps/
│   ├── JellyStarLights/          # Back RGBW LED belt & Flashlight app
│   └── ledbeltd/                 # Side-key, capacitive haptic & Xiaoyuzhou/YouTube RSS bridge v1.4
├── overlays/
│   ├── JellyStarCarrierOverlay/  # Hide carrier, gesture pill, virtual 3-buttons & empty shade banner
│   ├── JellyStarFrameworkOverlay/# Permanently hide QS build number (bugreport_status)
│   ├── JellyStarSettingsOverlay/ # Clean text-only Settings UI
│   ├── NavigationBarMode3ButtonOverlay/
│   └── NavigationBarModeGesturalOverlay/
├── patches/                      # CameraLite, Mako (32 Omarchy themes), Launcher3 Recents, services.jar
├── system/                       # charger.rc, jellystar-perf.rc, jellystar-ledbeltd.rc, keylayout, animation.txt
├── scripts/                      # sync_upstream.py, update_rom.sh, flash_v11.sh, pack_v11.py, overlay/logo builders
└── assets/                       # BootAnimation & charging previews + Android 17 monochrome SVGs
```

---

## Credits & Disclaimer / 致谢与免责声明
- Base Android 17 GSI: **PeterGSI** (`CP2A.260605.016`)
- Color themes: **[Omarchy](https://github.com/omacom/omarchy)**
- Default launcher: **[Mako](https://github.com/rama-io/mako)**
- YouTube audio stream transport reference: **[NeriPlayer](https://github.com/cwuom/NeriPlayer)**
- Use at your own risk — always back up your `logo` partition and user data before flashing.
