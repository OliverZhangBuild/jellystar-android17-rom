# Full Customization Catalog / 全部个性化定制清单

> **Device / 目标机型**: Unihertz Jelly Star (`MT6789` Helio G99 · 3.0" `480×854@60Hz` · 8GB LPDDR4X · 256GB UFS 2.2 · 2000mAh)
> **Base / 基础镜像**: PeterGSI Android 17 (`CP2A.260605.016`) · **Build / 版本号**: V11 (`1793547718`)

本文档完整记录本 ROM 相对原版 PeterGSI 的**每一项**个性化定制、硬件适配、UI 净化、内核/属性调优、源码位置以及开关/验证方法。
This document catalogs **every single customization**, hardware adaptation, UI cleanup, and system tuning applied on top of stock PeterGSI, with exact source paths and verification commands.

---

## 1. 硬件交互与外设适配 / Hardware Integration & Peripherals

| 定制项 / Feature | 中文说明 | English Description | 源码 / 产物位置 (`Source / Artifact`) |
| :--- | :--- | :--- | :--- |
| **透明背壳 RGBW 灯带 & 独立手电筒** | 移除原有无效 shortcut 手电筒；重写原生控制 App，支持白/暖/冷/黄/绿/蓝多色背光灯带与独立手电筒及快捷开关磁贴（直连联发科 `IAguiLedBeltLight` HIDL/AIDL HAL）。 | Removed stock broken flashlight shortcut; built native controller app & Quick Settings tiles for back RGBW/warm/cool/green/blue LED belt + clean standalone Flashlight (talks directly to MediaTek `IAguiLedBeltLight` HAL). | `apps/JellyStarLights/`, `apps/ledbeltd/src/com/jellystar/ledbeltd/LedBeltDaemon.java` |
| **实体侧键全能映射** | 在内核键位表中解绑侧键（scancode `249`/`250`）默认的相机事件，由 `ledbeltd` 独占监听，支持**单击 / 双击 / 长按**分别映射整机**任意已安装 APK** 或应用内动作/快捷方式（如 AI 助手 Alma、支付宝扫码、语音触发、拍照等），支持息屏唤醒触发。 | Unmapped stock `CAMERA` events on side button (`scancode 249/250`) in `unihertz-mtk-kpd.kl`; `ledbeltd` exclusively handles **single-click, double-click, and long-press** mapped to **any installed app** or in-app shortcut/action (Alma AI, Alipay scan, voice/camera trigger) with optional screen-wake. | `system/keylayout/unihertz-mtk-kpd.kl`, `apps/ledbeltd/.../LedBeltDaemon.java`, `/data/misc/jellystar_sidekey.conf` |
| **实体电容三大金刚 + 全屏手势并存** | 无论系统导航设置选哪一项，底部**实体电容三键**（返回 / 主页 / 多任务）始终生效并带 **30ms 清脆震动反馈**，同时**全屏边缘滑动手势**（侧边返回 `30dp` + 底部上滑 `32dp`）同步生效。 | Regardless of the selected system navigation mode, physical capacitive **Back / Home / Recents** keys always work with crisp **30ms haptic feedback** simultaneously alongside full edge-swipe gestures (`30dp` side back + `32dp` bottom swipe-up). | `overlays/NavigationBarMode3ButtonOverlay/`, `overlays/NavigationBarModeGesturalOverlay/`, `apps/ledbeltd/.../LedBeltDaemon.java` |
| **指纹识别与息屏指纹解锁** | 修复 GSI 下指纹 HAL 与设置入口缺失问题；保持 SurfaceFlinger 息屏 VSync 正常，实现**息屏一触指纹直接亮屏解锁**（无需先按电源键进 PIN 界面）。 | Restored vendor fingerprint HAL integration & Settings enrollment entry; kept SurfaceFlinger VSyncs intact on screen-off for instant **screen-off fingerprint wake & unlock**. | `system/init/jellystar-perf.rc`, `scripts/pack_v11.py` |
| **原生夜灯 (Night Light)** | 开启并修复系统原生护眼夜灯设置入口。 | Enabled stock Android Night Light overlay and Settings entry. | `scripts/pack_v11.py` |
| **严格锁定竖屏 (Strict Rotation Lock)** | 针对 3 寸小屏修复自动旋转回弹问题：默认锁定竖屏不乱转，仅在用户主动开启时允许旋转。 | Fixed unintended auto-rotation reversion on the 3.0" screen: strictly stays locked portrait unless explicitly toggled on by the user. | `scripts/pack_v11.py` |

---

## 2. 3 寸小屏极简 UI 与系统净化 / Minimalist 3.0" UI & System Cleanup

| 定制项 / Feature | 中文说明 | English Description | 源码 / 产物位置 (`Source / Artifact`) |
| :--- | :--- | :--- | :--- |
| **0px 底部满屏（消除白条与虚拟三键）** | 彻底消除底部手势小白条、消除三大金刚虚拟按键（`🔺⚪⬛`），并将 `navigation_bar_height` 归零（`0dp`）且将 `Launcher3QuickStep` 的 `TaskbarStashController.getContentHeightToReportToApps()` 补丁为 `0`，彻底消除 AntennaPod / NeriPlayer 等应用底部多出的几像素黑边。 | Completely removed the bottom gesture pill and virtual 3-button bar (`🔺⚪⬛`), zeroed `navigation_bar_height` (`0dp`), and patched `TaskbarStashController.getContentHeightToReportToApps()` -> `0` so apps like AntennaPod and NeriPlayer render 100% edge-to-edge with zero wasted bottom inset. | `overlays/JellyStarCarrierOverlay/`, `overlays/NavigationBarModeGesturalOverlay/`, `overlays/NavigationBarMode3ButtonOverlay/`, `patches/launcher3/build_launcher3.py` |
| **多任务界面改「全部清除」** | 将多任务卡片底部无用的 `Screenshot`（截屏）按钮直接替换为 **`Clear all`（全部清除）**，并移除原本需要滑到最左侧才能点到的 Clear all 按钮。 | Replaced the bottom `Screenshot` action in Recents with direct **`Clear all`** and removed the redundant far-left scroll-to-clear button. | `patches/launcher3/build_launcher3.py`, `patches/services/patch_services.py` |
| **纯文字极简设置页 (Settings)** | 去除 Android 17 设置列表前面冗余的圆形图标（`icon_frame` 归零隐藏），并调整左侧留白为舒适的 `16dp`，小屏信息密度大幅提升。 | Removed circular icon clutter in Settings (`icon_frame` zeroed/gone) with balanced `16dp` start padding for crisp text-only readability on 3.0". | `overlays/JellyStarSettingsOverlay/`, `scripts/build_settings_overlay.py` |
| **隐藏状态栏/锁屏运营商文字** | 彻底隐藏左上角/锁屏「中国广电 / 移动 / 联通 / 电信」运营商文字（覆盖 `keyguard_status_bar`、`operator_name`、`shade_carrier`、`shade_carrier_new`）。 | Hidden mobile carrier label across status bar, lockscreen, and QS shade (`keyguard_status_bar`, `operator_name`, `shade_carrier`, `shade_carrier_new`). | `overlays/JellyStarCarrierOverlay/`, `scripts/build_carrier_overlay.py` |
| **去除通知栏空白提示** | 彻底移除无通知时显示的 `"You're all caught up 🏆"`（`empty_shade_view`、`ic_trophy`、`caught_up_shade_text`、`empty_shade_text`）。 | Removed the `"You're all caught up 🏆"` empty notification shade banner (`empty_shade_view`, `ic_trophy`, strings). | `overlays/JellyStarCarrierOverlay/`, `scripts/build_carrier_overlay.py` |
| **永久隐藏下拉栏版本号** | 通过静态框架 RRO 将 `android:string/bugreport_status` 覆写为空串，永久去掉下拉快捷设置底部的 `17 (CP2A.260605.016)`，**同时完整保留开发者选项和 USB 调试开启**。 | Static framework RRO overrides `android:string/bugreport_status` to `""`, permanently removing `17 (CP2A.260605.016)` from the QS footer while keeping Developer Options and ADB fully enabled. | `overlays/JellyStarFrameworkOverlay/`, `scripts/build_framework_overlay.py` |
| **隐藏 USB 调试常驻通知** | 在 `/system/build.prop` 写入原生属性 `persist.adb.notify=0`，插线调试时不再显示 `"USB debugging connected"` 常驻通知。 | Baked native AOSP property `persist.adb.notify=0` into `/system/build.prop` to suppress the persistent `"USB debugging connected"` notification. | `scripts/pack_v11.py` |

---

## 3. 预装应用精简、桌面主题与相机定制 / Debloat, Launcher & Camera

| 定制项 / Feature | 中文说明 | English Description | 源码 / 产物位置 (`Source / Artifact`) |
| :--- | :--- | :--- | :--- |
| **深度精简去臃肿** | 彻底移除 **microG**、**Wireless Emergency Alerts**、**Terminal**、**Shizuku** 与默认 **Launcher3** 桌面入口（仅保留补丁后的 QuickStep 后台多任务提供者）。 | Removed **microG**, **Wireless Emergency Alerts**, **Terminal**, **Shizuku**, and stock Launcher3 as default home (keeping patched QuickStep strictly as Recents provider). | `scripts/pack_v11.py`, `patches/launcher3/build_launcher3.py` |
| **Mako Launcher + 32 套 Omarchy 主题** | 将 **Mako Launcher** 设为默认桌面，并注入来自 **Omarchy** 的 **32 套完整配色方案**（暗色 + 亮色，无颜色槽位冲突）。 | Set **Mako Launcher** as default home and patched **32 full Omarchy color palettes** (dark & light) with collision-free ARGB slot allocation. | `patches/mako/build_mako.py`, `patches/mako/src/OmarchyThemes.java` |
| **CameraLite 仅后置极简版** | 去除无用的前置摄像头切换与快照杂项，专注后置拍照、扫码与**完整视频录制**；并将右下角相册缩略图按钮直接 Hook 到本机原生相册（`org.fossify.gallery`），彻底根治无 Google Photos 时点相册崩溃的问题。 | Stripped front-camera/snapshot clutter while keeping rear photo, QR scanning, and full **Video recording** intact; hooked thumbnail Gallery button directly into installed native Gallery (`org.fossify.gallery`), eliminating Google Photos crashes. | `patches/cameralite/CamHook.java`, `patches/cameralite/build_cameralite.py` |
| **`services.jar` 签名权限补丁** | 为系统补丁版 `Launcher3QuickStep` 授权签名权限白名单，确保 Recents 多任务交互零权限报错。 | Patched `AppIdPermissionPolicy.shouldGrantPermissionBySignature` to allow our re-signed system `Launcher3QuickStep` clean Recents permissions. | `patches/services/patch_services.py` |

<details>
<summary>点击展开 Mako Launcher 内置的全部 32 套 Omarchy 主题 / Expand all 32 built-in Omarchy themes in Mako Launcher</summary>

`Catppuccin Macchiato`, `Catppuccin Frappé`, `Tokyo Night Storm`, `Gruvbox`, `Nord`, `Kanagawa`, `Kanagawa Dragon`, `Everforest`, `Rosé Pine`, `Rosé Pine Moon`, `Ristretto`, `Matte Black`, `Vantablack`, `Anduril Bluechip`, `Ethereal`, `Hackerman`, `Jade Horse`, `Last Horizon`, `Lumon`, `Lupine`, `Miasma`, `Retro 82`, `Solitude`, `Starship`, `Rosé Pine Dawn`, `Flexoki Light`, `Omarchy White`, `One Dark`, `Monokai Pro`, `Ayu Mirage`, `Solarized Dark`, `Solarized Light`.

</details>

---

## 4. 内置本地播客桥接（小宇宙 + YouTube 纯音频流 v1.4）/ Built-in Localhost Podcast Bridge

运行于常驻守护进程 `ledbeltd` 内部（`http://127.0.0.1:8787`，零额外后台进程，无需修改官方 **AntennaPod**）：
Runs inside `ledbeltd` (`http://127.0.0.1:8787`, 0 extra daemons, 100% compatible with unmodified official **AntennaPod**):

- **小宇宙 RSS 解锁 / Xiaoyuzhou RSS Unlocker**:
  - 解决小宇宙 `feed.xyzfm.space` 拦截第三方客户端读取 RSS 的问题。
  - 合并 Apple Podcasts CN 最多 **200 集历史节目** + 小宇宙网页 `__NEXT_DATA__` **最新实时更新与未截断完整 Shownotes**。
  - 支持路由：`/itunes/<cid>`、`/xyz/<pid>`、`/q/<关键词>`、`/rss?url=<链接>`、`/opml`。
- **YouTube 纯音频播客化 & NeriPlayer 级流媒体引擎 (`jellystar-xyzrssd 1.4`) / YouTube Pure-Audio Bridge**:
  - **频道/列表/搜索解析**：支持 `UC...`、`@handle`（含中文/Unicode 句柄自动防占位小号回退）、单视频链接、播放列表 `PL...` 及 InnerTube 频道搜索（`EgIQAg==`）。
  - **三档内容过滤（默认保留直播回放 VOD）**：
    - `?mode=noshorts`（默认）：过滤 Shorts（≤3 分钟或 `#shorts`），保留完整视频与直播回放。
    - `?mode=long`：过滤短视频与切片（仅保留 ≥20 分钟长播客/完整直播，或带 `EPxx`/`第x集` 且 ≥10 分钟）。
    - `?mode=full`：全部内容（含 Shorts 与切片）。
    - `?min=<分钟>`：自定义最短时长。
  - **参考 `cwuom/NeriPlayer` 的音频流解析与传输优化**：
    - 匿名客户端矩阵：`VISIONOS (0.1)` → `ANDROID_VR (1.65.10 / Quest 3)` → `IOS_PRODUCER (0.147.945)`；配置个人登录 Cookie 时优先 `TVHTML5 (7.20260114.12.00)` → `TVHTML5 (5.20260114)` 并附带 `SOCS=CAI` 与 `SAPISIDHASH`/`SAPISID1PHASH`/`SAPISID3PHASH`。
    - 自动从 `/browse`/`/search`/`/player` 捕获并复用 `visitorData`（`X-Goog-Visitor-Id`），补全 `X-Goog-Api-Format-Version: 2` 等上下文头。
    - **尾字节 403 预检 (`Range: bytes=(len-1)-(len-1)`)** + **按视频 30 分钟拒链客户端记忆** + 并发 `HEAD`/`GET` 解析合并。
    - **1 MB → 512 KB → 256 KB → 128 KB 自适应 Range 分片续传**：短读自动从精确字节偏移续传不消耗失败计数，缺失 `contentLength` 时自动解析 URL `clen=` 或 `0-0` 探测总长；`googlevideo.com` 请求剥离 Cookie 并强制 `Accept-Encoding: identity`。
    - **429 / 503 限流退避**：优先遵循 `Retry-After`，否则 `500ms → 1s → 2s → 4s`（封顶 5s）指数退避。
    - **多级代理自动回退**：自定义代理 → 自动探测本机 Clash/Mihomo/v2rayNG（`127.0.0.1:7890` 等）→ 直连路由；网页端 `http://127.0.0.1:8787/` 内置一键音轨连通性诊断与代理/Cookie 配置面板。
- **源码位置 / Source**: `apps/ledbeltd/src/com/jellystar/ledbeltd/XiaoyuzhouRssServer.java`, `system/init/jellystar-ledbeltd.rc`（含 `ANDROID_NO_USE_FWMARK_CLIENT=1` 保障 VPN 开启时回环通信畅通）。

---

## 5. 开机 Logo、原生 Android 17 开机动画与动态关机充电 / Boot Logo, BootAnimation & Offline Charging

| 定制项 / Feature | 中文说明 | English Description | 源码 / 产物位置 (`Source / Artifact`) |
| :--- | :--- | :--- | :--- |
| **Android 17 极简开机 Logo (`logo_a17_v11.bin`)** | 替换原厂 Unihertz Logo 与老旧充电图标为纯黑底（`#000000`）Android 17 矢量 Logo。 | Replaced stock Unihertz splash & legacy battery icons with minimalist Android 17 vector artwork on pure `#000000` black. | `scripts/build_a17_logos.py`, `assets/a17_mono.svg` |
| **原生 480×854 @ 30fps 开机动画** | 替换溢出屏幕的 512×128 默认 `ANDROID` 动画，无缝衔接 Bootloader `Slot 0` 进入流畅旋转的 Android 17 矢量动画。 | Replaced overflowing 512×128 AOSP fallback `ANDROID` animation with crisp native `480×854 @ 30fps` Android 17 spiral animation. | `scripts/build_a17_logos.py`, `assets/bootanim_preview.png` |
| **MT6789 关机充电修复 + OnePlus 风格 40 帧动态光环** | 修复 `charger` 进程访问 `/dev/dri/card0` 的 SELinux 拒绝；按 `libminui` 原生行交错格式（`y % frames`）生成 40 帧 24-bit RGB 动态能量环（5 档电量色阶，100% 闭合翡翠光环 + 居中实时 `%` 电量字模）；开启 `ro.charger.enable_suspend=true` 修复 0% 耗尽后关机充不进电的问题。 | Fixed SELinux `dri_device` denial on `/dev/dri/card0` via `init_gsi`; generated 40-frame full-color 24-bit RGB energy ring in `libminui` row-interlaced format across 5 SOC tiers + centered live `%` font; enabled `ro.charger.enable_suspend=true` to fix 0%-drained charging stalls. | `system/init/charger.rc`, `system/charger/animation.txt`, `scripts/build_v11_charger.py`, `assets/v11_charger_preview.png` |

---

## 6. Helio G99 / 8GB / UFS 2.2 / 2000mAh 系统调优与硬件 Bug 修复 / Performance, Battery & HWC Fixes

| 参数 / Property or Sysfs | 设定值 / Value | 中文作用 | English Purpose | 位置 (`File`) |
| :--- | :--- | :--- | :--- | :--- |
| `debug.sf.enable_layer_caching` | `0` | **修复 MT6789 HWC 闪屏**：关闭与联发科 HWC `DpAsyncBlitStream` 不兼容的 SurfaceFlinger Planner 图层缓存，根治打开 AntennaPod 等应用时屏幕闪烁。 | **Fixes MT6789 HWC launch flicker**: disables SurfaceFlinger Planner layer caching incompatible with MediaTek `DpAsyncBlitStream`. | `scripts/pack_v11.py` |
| `ro.surface_flinger.use_content_detection_for_refresh_rate` | `false` | 针对固定 60Hz 屏关闭冗余的动态刷新率内容检测，降低 CPU 唤醒。 | Disables redundant VRR content detection on the fixed 60Hz ST7701S panel. | `scripts/pack_v11.py` |
| `persist.traced.enable` | `0` | 关闭常驻 Perfetto 追踪进程（`traced`/`traced_probes`），节省 2000mAh 电池与内存。 | Disables always-on Perfetto daemons (`traced`/`traced_probes`) for better 2000mAh battery life. | `scripts/pack_v11.py` |
| `debug.sf.enable_transaction_tracing` / `layer_history_trace` | `0` | 关闭 SurfaceFlinger 调试追踪开销。 | Eliminates SurfaceFlinger debug tracing overhead. | `scripts/pack_v11.py` |
| `dalvik.vm.*dex2oat-threads` | `boot=8 / install=6 / bg=4` | 充分利用 Helio G99 8 核（2×A76 + 6×A55）加速编译，同时保持默认 Zygote IPC（避免 `usap_pool_primary` SELinux 报错）。 | Balances 8-core `dex2oat` compilation speed while keeping default Zygote IPC (zero `usap_pool_primary` SELinux denials). | `scripts/pack_v11.py` |
| `ro.charger.enable_suspend` | `true` | 关机充电息屏后允许 Helio G99 进入深度休眠，提升充电效率并解决亏电充不进问题。 | Allows deep suspend during offline charging for fast recovery from 0% battery. | `scripts/pack_v11.py` |
| LMKD PSI (`psi_partial` / `psi_complete` / `thrashing` / `swap_free_low`) | `70ms / 250ms / 50 / 15%` | 结合 8GB RAM + 480×854 低显存占用，大幅增强后台保活能力。 | Tuned for 8GB RAM + low-texture 480×854 display to dramatically improve background app retention. | `scripts/pack_v11.py`, `system/init/jellystar-perf.rc` |
| VM & ZRAM (`swappiness` / `vfs_cache_pressure` / `page-cluster` / `dirty*`) | `60 / 80 / 0 / 15 / 5` | 降低激进 Swap 抖动，提高前台响应与磁盘写回平滑度。 | Reduces aggressive swap churn and smooths writeback latency. | `system/init/jellystar-perf.rc` |
| UFS 2.2 `read_ahead_kb` (`sda`/`sdb`/`sdc`) | `128 / 128 / 256` | 将过大的默认预读（1024KB/512KB）收敛至 UFS 2.2 最佳随机 I/O 区间，减少读放大。 | Reduces oversized default read-ahead to optimal Samsung UFS 2.2 random I/O values. | `system/init/jellystar-perf.rc` |
| EAS `uclamp` + `tcp_fastopen` | `top-app/fg latency_sensitive=1`, `bg max=50%`, `sys-bg max=75%`, `tfo=3` | 前台跟手，后台限频省电，网络开启 TCP Fast Open。 | Snappy foreground scheduling, capped background draw for 2000mAh battery, and TCP Fast Open enabled. | `system/init/jellystar-perf.rc` |

---

## 7. Android 17 应用兼容修复 / Android 17 App Compatibility Fixes

- **ObtainX (`dev.bikram.obtainx` v2.38.0) 安装弹出 `BAL blocked. goo.gle/android-bal`**:
  - **根因 / Root Cause**: ObtainX `targetSdk=36` 内嵌的 `android_package_installer` 插件在 `PackageInstaller.Session.commit()` 创建回调 `PendingIntent` 时未声明 `MODE_BACKGROUND_ACTIVITY_START_ALLOWED`，在 Android 15/16/17 上触发兼容策略 `DEFAULT_RESCIND_BAL_PRIVILEGES_FROM_PENDING_INTENT_CREATOR`（ChangeId `296478951`）。
  - **缓解方案 / Mitigation**（已集成至 `scripts/flash_v11.sh` 与 `scripts/update_rom.sh`，仅针对 ObtainX 生效、重启持久保留）：
    ```bash
    adb shell am compat disable DEFAULT_RESCIND_BAL_PRIVILEGES_FROM_PENDING_INTENT_CREATOR dev.bikram.obtainx
    ```
