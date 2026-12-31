# Unihertz Jelly Star — Android 17 Custom Optimized GSI (V12.12)

> 专为 **Unihertz Jelly Star (`MT6789` / Helio G99 · 3.0" `480×854@60Hz` · 8GB RAM · 256GB UFS 2.2 · 2000mAh)** 深度定制与极限调优的 **Android 17** 精简系统镜像、开源工具链与上游自动同步体系（当前版本：**V12.12 / `1793547812`**）。
>
> A deeply customized, hardware-tuned **Android 17** Device-Optimized GSI build, full customization toolkit, and automated upstream-sync pipeline for **Unihertz Jelly Star (`MT6789` / Helio G99)** — built on **PeterGSI (`CP2A.260605.016`)**, keeping stock vendor HAL compatibility and **100% non-destructive upgrades (never wipes `/data` when upgrading from PeterGSI or earlier Jelly Star V-builds)**.

- **完整中英个性化清单 / Full Customization Catalog**: [`docs/CUSTOMIZATIONS.md`](docs/CUSTOMIZATIONS.md)
- **上游同步、一键更新与 Issue/PR 贡献流程 / Upstream Sync & Auto-Update Guide**: [`docs/UPSTREAM_SYNC.md`](docs/UPSTREAM_SYNC.md)
- **上游版本清单 / Machine-Readable Upstream Manifest**: [`upstreams.json`](upstreams.json)

---

## Visual Preview / 视觉预览

| Android Jelly Bean Era BootAnimation (`480×854 @ 30fps`) | Clean Ring-Only Dynamic Offline Charging (`40-frame RGB + Live %`) |
| :---: | :---: |
| <img src="assets/v12_bootanim_preview.png" width="420" alt="V12 Jelly Bean BootAnimation" /> | <img src="assets/v12_charger_preview.png" width="420" alt="V12 Ring-Only Offline Charging" /> |

---

## All Customizations Summary / 全部个性化设置一览

> 每一项的详细技术参数、源码路径、Sysfs/BuildProp/RRO 数值与 32 套主题全列表请参阅 **[`docs/CUSTOMIZATIONS.md`](docs/CUSTOMIZATIONS.md)**。
> For exact technical specs, file paths, sysfs/build.prop/RRO values, and all 32 Mako palettes, see **[`docs/CUSTOMIZATIONS.md`](docs/CUSTOMIZATIONS.md)**.

### 1. 硬件交互、NFC 门禁与贴一贴 / Hardware Integration, NFC Door Cards & Tap-to-Pay
- **透明背壳 RGBW 灯带 + 独立手电筒 + 10 分钟防误触超时 + 一键冻结后台 / Back RGBW LED Belt, Torch Auto-Off & BG Freeze (`V12.6`)** (`apps/JellyStarLights` `v4.4` + `apps/ledbeltd`): 移除原厂失效 shortcut 手电筒；重写原生灯带/手电筒 App 与快捷磁贴（`IAguiLedBeltLight` HAL）；V12 新增 **2000mAh 电池守卫**（低电量 ≤25% 或省电模式降为低占空比呼吸，≤15% 未充电自动熄灭）；**V12.6** 新增 **10 分钟手电筒口袋防误触自动熄灭** 及 **`一键冻结后台驻留 (释放内存/省电)`**（`BG_FREEZE`，保护前台/音乐/NFC/输入法/Ednovas）。
- **实体电容三大金刚防误触 + 零干扰 4 档可调震动 + 动态 fd 门控 + 全屏手势并存 / Pocket Guard, Clean Haptics, Zero-Idle `cap_touch` & Edge Gestures (`V12.10`)** (`system/keylayout/{cap_touch,unihertz-mtk-tpd}.kl` + `overlays/NavigationBarMode*` + `apps/ledbeltd` + `apps/JellyStarLights`): 底部实体电容三键与侧滑返回（`30dp`）/ 底部上滑（`32dp`）手势并存；**V12.10** 同时保留 `system/usr/keylayout/cap_touch.kl` 与 `system/system_ext/quirks/keylayout/unihertz-mtk-tpd.kl`（均剥离 `VIRTUAL` 且无 `WAKE`），不仅根治关闭震动（`capHapticMs=0`）后系统仍强行震动或双重震动，还阻止 `init_gsi` 在 `Q10` 之后执行 `Q8` 将 TrustKernel Keymaster `OS_VERSION` 回滚至 `16`（彻底解决 `init_user0_failed` 进 Recovery 问题）；`ledbeltd` 改用 `Os.poll()` + `4080B` 批量缓冲并在息屏或 `capHapticMs=0` 时**彻底关闭 `/dev/input/event2` fd（0 系统调用）**。
- **可编程实体侧键 / Programmable Side Hardware Key** (`system/keylayout/unihertz-mtk-kpd.kl` + `apps/ledbeltd`): 解除侧键默认相机事件，独占支持**单击 / 双击 / 长按**映射整机**任意已安装 APK** 或应用内动作（如 AI 助手 Alma、**支付宝扫一扫**、`NFC_TOGGLE`、`NFC_HUB`、`USB_TOGGLE` 等），支持息屏唤醒。
- **快捷面板 2 选 1 USB 连接模式切换 / 2-Option USB Mode Panel Toggle (`V12.2`)** (`apps/JellyStarLights` `v4.4` + `apps/ledbeltd`): 下拉栏新增 **`USB 模式` (`UsbModeTileService`)** 磁贴并在 `JellyStarLights` 内提供**双图标切换卡片（⚡ 仅充电 / 📁 文件传输 MTP）**，通过 Android 17 `IUsbManager` Binder IPC 直接切换 `FUNCTION_NONE(0)` 与 `FUNCTION_MTP(4)`（保持 ADB 可用，同时通过 `persist.charging.notify=0` 隐藏 USB 充电常驻通知）。
- **无痛升级 Ednovas (`com.ednovas.clash`) 状态栏去圆点 + `||`/纸飞机 快捷磁贴 / Upgrade-Proof Ednovas Dot Removal & Proxy QS Tile (`V12.11`)** (`apps/JellyStarLights` `v4.4` + `apps/ledbeltd`): **不修改/不重签原版 `com.ednovas.clash` APK**（未来 ObtainX 升级零冲突）；`ledbeltd` 通过 `INotificationManager` Binder 将 `ClashVpnServiceChannel` 设为 `IMPORTANCE_MIN` 并关角标（彻底隐藏左上角圆点、0px 不留白，保留前台服务与右侧 VPN 图标）、加入 `BG_FREEZE` 白名单，并在 **V12.11** 使用 `nc -u -q 1` 触发解锁后 `MAKO_SYNC` 及 `cmd statusbar set-tiles` 原地迁移 Android 17 `CurrentTilesInteractorImpl` 快捷磁贴槽位；系统磁贴 **`EdnovasTileService`** 基于真实 `TRANSPORT_VPN` 状态切换图标（未连接/冷启动显示 **`||`** 暂停，已连接显示原版**箭头纸飞机**），支持冷启动一键直连与长按打开 Ednovas。
- **中国门禁卡 & 支付宝碰一下 / 银联贴一贴全适配 / NFC Door Access & Tap-to-Pay Hub** (`apps/JellyStarLights` + `apps/ledbeltd`):
  - **零冲突原生 NFC 配置**：移除冗余 `/system/etc/libnfc-nci.conf` 避免与 APEX `/apex/com.android.nfcservices/etc/libnfc-nci.conf` 及厂商 `/vendor/etc/libnfc-tms.conf`（THN31）产生键冲突，确保 `com.android.nfc` 零崩溃稳定运行。
  - **事件驱动 0mA 息屏射频守卫 (`V12.3`)**：通过 `IDisplayManagerCallback` 监听屏幕状态（彻底移除 6 秒定时轮询），息屏 600ms 防抖暂停主动读卡轮询（保留 HCE 被动监听），亮屏瞬间恢复。
  - `JellyStarLights` (`v4.4`) 适配 Android 17 边到边状态栏安全边距（`WindowInsets`），内置 **NFC 磁贴 (`NfcTileService`)** 与 **门禁卡/标签管家**（支持 13.56MHz 读卡保存、THN31 Type-A UID 模拟、`DoorCardHceService`、CUID Block 0 写入、NDEF 写入）；仅在前台弹出读/写卡窗口时启用 `enableReaderMode`，**绝不劫持后台 NDEF 标签**，确保支付宝「碰一下」原生直达。
- **指纹息屏一触解锁、原生夜灯与严格竖屏锁定（去旋转建议浮窗）/ Screen-Off Fingerprint, Night Light & Clean Rotation Lock (`V12.12`)**: 完整启用 vendor 指纹 HAL、息屏一触直解、原生 Night Light 与 3 寸小屏严格竖屏锁定；**V12.12** 在 `jellystar-perf.rc` 写入 `show_rotation_suggestions=0`，关闭关闭自动旋转时的角落悬浮旋转建议按钮并让加速度计方向传感器随锁屏竖屏彻底休眠。

### 2. 3 寸小屏 (`480×854 @ 60Hz`) 极简 UI 与系统净化 / Minimalist 3.0" UI & Debloat
- **0px 零底部留白 + 多任务「全部清除」+ 零 IPC 随 Mako 主题同步背景色 / Zero Bottom Inset, Recents Clear All & 1ns Cached Mako Theme Scrim (`V12.6`)** (`overlays/JellyStarCarrierOverlay` + `patches/launcher3` + `patches/services` + `apps/ledbeltd`): `navigation_bar_height=0dp` + `TaskbarStashController -> 0` 彻底消除底部小白条、虚拟三键与黑边；多任务底部 `Screenshot` 改为 **`Clear all`**；由 `ledbeltd` 零轮询 `FileObserver` 监听 Mako 当前主题并同步至 `Settings.Global.jellystar_recents_bg`（含 BFU 解锁保护与 `sys.user.0.ce_available=true` 触发 `MAKO_SYNC`）；**V12.6** 将 `Launcher3QuickStep` 的 `RecentsThemeHelper` 升级为 `ContentObserver` 内存缓存（手势热路径单次 `volatile` 读取、0 Binder IPC、0 `TypedArray` 分配，`outs=3` 零 `VerifyError`）。
- **60Hz 丝滑极速动画 + 100% 不透明零模糊下拉栏 + 紧凑弹窗/通知栏 / Razor-Snappy 60Hz Transitions, Solid Opaque Zero-Blur Shade & High-Density 3.0" UI (`V12.8`)** (`overlays/JellyStarFrameworkOverlay` `v3/1.3` + `overlays/JellyStarCarrierOverlay` `v10/1.9` + `overlays/JellyStarSettingsOverlay`):
  - 框架过渡动画提速（`activityDefaultDur 220→150ms`、`activityShortDur 150→100ms`、`shortAnimTime 200→130ms`、`mediumAnimTime 400→220ms`、`longAnimTime 500→280ms`），开启 `config_skipScreenOnBrightnessRamp=true` 实现 1 帧秒亮屏，加快 Light/Quick Doze（`60s / 30s`）；**V12.9** 仅通过 `Settings.Global.disable_window_blurs=1`（移除 `ro.surface_flinger.supports_background_blur=0` 保留厂商默认值，`28` 项验证 `build_props`）并配合 `CarrierOverlay v10` 恢复 4 项模糊半径默认值，让 `ScrimController` 走 **100% 纯色不透明 `1.0f` 底色** 且保持 0 GPU 模糊开销。
  - 紧凑化对话框、通知最小高度（`88→72dp`）、快捷开关高度（`72→60dp`）与纯文字设置页（去圆形图标、行高 `72→48dp`、内边距 `16/12→9dp`），3 寸屏一屏多显示约 25%+ 内容；**V12.2** 保持 `notification_section_header_height=48dp`、`notification_bundle_header_height=48dp` 与 `notification_section_divider_height=16dp`，确保通知栏 `Silent` 分组标题无任何裁切（状态栏高度原封不动防 MT6789 HWC 裁切）。
- **状态栏 / 下拉栏 / 通知栏深度净化 / Ultra-Clean Status Bar, QS & Shade**: 隐藏运营商文字、去掉 `"You're all caught up 🏆"`、静态框架 RRO 永久隐藏下拉栏版本号（保留开发者选项与 USB 调试）、`persist.adb.notify=0` 与 `persist.charging.notify=0` 永久隐藏 USB 调试与 `"Charging this device via USB"` 常驻通知。
- **外貌精简 + 419 项外科级去臃肿 / Surgical GSI Debloat (`419` paths, `20.85 MiB` logical / `22.39 MiB` on 4K ext4)**: V12 移除 10 个无用 AOSP 应用（`BasicDreams`、`EasterEgg`、`Traceur`、`BuiltInPrintService`、`LiveWallpapersPicker`、`Music`、`PhotoTable` 等）与 409 个非 Unihertz 品牌 `treble-overlay-*.apk`（保留全部通用/MTK/Unihertz/IMS/Telephony/WiFi/Tethering 覆盖层）；默认 **Mako Launcher（32 套 Omarchy 主题）** + **CameraLite 仅后置版**。
- **Android 17 第三方兼容修复 / Android 17 App Compat**: `flash_v12.sh` / `update_rom.sh` 自动为 **ObtainX**（`dev.bikram.obtainx`，`targetSdk=36`）保留 `am compat disable 296478951` 修复 BAL 拦截。

### 3. 内置本地播客桥接（小宇宙 + YouTube 纯音频流 v1.7）/ Built-in Localhost Podcast Bridge
- 运行于 `ledbeltd` 内部（`http://127.0.0.1:8787`，零额外后台进程，完美配合**官方无修改 AntennaPod**）：
  - **V12.6 (`v1.7`) 极简高吞吐 & 零热路径分配**：`32 KB` 中继缓冲 + 本地回环 `TCP_NODELAY` + `64 KB SO_SNDBUF`（系统调用降低 75%）；静态复用 `DocumentBuilderFactory` / `DateTimeFormatter` / 预编译正则，消除 RSS/请求热路径正则与临时字符串分配；`QCACHE_PATH` 脏标记按需落盘。
  - **零闲置并发池 & 代理健康故障转移**：`createHttpWorkerPool`（`core=16, max=16, allowCoreThreadTimeOut=true, keepAlive=30s`, `LinkedBlockingQueue(64)` + `503 Retry-After: 2`），**闲置时 0 后台线程驻留内存**；`PROXY_HEALTH` 15s–60s 负向冷却、`2.5s/3.5s` 快速连接超时、`PROXY_GEN` 自动失效缓存。
  - **YouTube Atom + InnerTube 合并与精准流传输**：并发合并官方 `videos.xml` Atom 获取精确 ISO-8601 发布时间（`ytpub:`/`ytpubx:`）+ 24h 故障兜底缓存；`Range` 大小写无关解析 + 标准 `416` + `1MB→2MB→4MB`（跌落退至 `128KB`）自适应续传 + `VISIONOS`/`ANDROID_VR`/`IOS_PRODUCER` 客户端栈。

### 4. Jelly Bean 怀旧开机动画、极简纯环关机充电与 Helio G99 实测调优 / Boot, Charging & Tuning
- **Android Jelly Bean (4.1–4.3) 怀旧开机动画 & `logo_v12.bin`**：纯黑底 `#000000` 原生 `480×854 @ 30fps` 3D 浮空果冻豆 + 全息流光轨迹（`ZIP_STORED` 6.27 MiB），与 `logo_v12.bin` Slot 0/38 无缝衔接。
- **纯圆环极简关机充电（内部无 A17 Logo）**：OnePlus 风格 40 帧 `libminui` 行交错 24-bit RGB 能量环（5 档电量色阶，100% 闭合翡翠绿环），圆环内部全黑仅居中显示实时 `%` 电量；`charger.rc` 修复 `/dev/dri/card0` 权限并将 A76 大核 `cpu6`/`cpu7` 离线省电（开机恢复），配合 `ro.charger.enable_suspend=true` 解决 0% 耗尽充不进电。
- **Helio G99 / 8GB / UFS 2.2 / 2000mAh 实测调优**：
  - 保留 `debug.sf.enable_layer_caching=0`（修复 MT6789 HWC 打开应用闪屏）、`persist.traced.enable=0`、`dalvik.vm.usap_pool_enabled=false`、息屏指纹 VSync。
  - **V12.9 启动稳定性与实测调优**：保持 V12.6 全部 `28` 项验证 `build_props`（含 `debug.hwui.app_memory_policy=lowram`，移除覆盖厂商值的 `ro.surface_flinger.supports_background_blur`）、单块 `sleep 20` `jellystar-perf.rc`（含 `disable_window_blurs=1`、`freeze_debounce_timeout=1500ms`、`app_standby_enabled=1` / `adaptive_battery_management_enabled=1`）、移除 `EdnovasTileService` `ACTIVE_TILE` 与早启动 `initEdnovasSupport()`（改为解锁后 `MAKO_SYNC` + `EDNOVAS_*` 触发）。
  - **关于开机 `Orange State` 5 秒提示的只读取证结论**：经只读分析 `lk_b.img` 证实，`Orange State` 与 5 秒延时位于经 **RSASSA-PSS (`cert1`/`cert2`)** 签名的 `lk` 可执行代码段（`0x05c720..0x05c748`），不在 `logo.bin` 或 `charger` 中；在解锁 `orange` 状态下不可通过 `system`/`logo` 安全移除，且篡改 `lk_b` 会触发 `LK_AUTH_IMG_AUTH_FAIL` / BROM 变砖风险，故保持原厂 `lk_a`/`lk_b` 原封不动。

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

# 3. 当 PeterGSI 发布新底包时，一键将全部 Jelly Star V12 定制重新打入新底包并无损刷机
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

Download `jellystar_a17_v12.img.xz` (or `jellystar_a17_patched_v12.simg`), `logo_v12.bin`, and `SHA256SUMS.txt` from **[Releases](../../releases)**:
```bash
sha256sum -c SHA256SUMS.txt
chmod +x scripts/flash_v12.sh
./scripts/flash_v12.sh jellystar_a17_v12.img.xz logo_v12.bin
```

---

## Repository Layout / 仓库结构

```text
├── .github/workflows/            # Weekly upstream-sync PR/Issue bot + CI verification
├── docs/
│   ├── CUSTOMIZATIONS.md         # Full bilingual (CN/EN) catalog of every V12 customization
│   └── UPSTREAM_SYNC.md          # Upstream tracking, self-update & Issue/PR workflow
├── upstreams.json                # Machine-readable upstream versions, patches & tracked PRs/Issues
├── apps/
│   ├── JellyStarLights/          # LED belt, haptics, Torch auto-off, BG freeze, NFC Hub, USB & Ednovas tiles (v4.4)
│   └── ledbeltd/                 # Side-key, gated cap_touch, NFC guard, Mako sync, Ednovas helper, BG_FREEZE & RSS v1.7
├── overlays/
│   ├── JellyStarCarrierOverlay/  # Hide carrier/pill/virtual nav/empty shade + compact QS & Notification dimens
│   ├── JellyStarFrameworkOverlay/# Hide QS build number + 60Hz snappy transitions + Doze + compact dialogs/notifs
│   ├── JellyStarSettingsOverlay/ # Clean text-only high-density Settings UI
│   ├── NavigationBarMode3ButtonOverlay/
│   └── NavigationBarModeGesturalOverlay/
├── patches/                      # CameraLite, Mako (32 Omarchy themes), Launcher3 Recents, services.jar
├── system/                       # charger.rc, jellystar-perf.rc, jellystar-ledbeltd.rc, keylayout, animation.txt
├── scripts/                      # sync_upstream.py, update_rom.sh, flash_v12.sh, pack_v12.py, overlay/boot-charger builders
└── assets/                       # V12 Jelly Bean bootanim & ring-only charger previews + SVGs
```

---

## Credits & Disclaimer / 致谢与免责声明
- Base Android 17 GSI: **PeterGSI** (`CP2A.260605.016`)
- Color themes: **[Omarchy](https://github.com/omacom/omarchy)**
- Default launcher: **[Mako](https://github.com/rama-io/mako)**
- YouTube audio stream transport reference: **[NeriPlayer](https://github.com/cwuom/NeriPlayer)**
- Use at your own risk — always back up your `logo` partition and user data before flashing.
