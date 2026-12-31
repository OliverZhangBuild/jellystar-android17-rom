# Upstream Tracking, Auto-Update & Contribution Workflow
# 上游对接、自动更新与 Issue/PR 提交流程

本仓库通过 **`upstreams.json` + GitHub Actions + `scripts/sync_upstream.py` + `scripts/update_rom.sh`** 建立了一套完整的「上游追踪 → 本地重打包/一键刷机 → 本地修 Bug 回传上游 Issue/PR」闭环。

This repository wires all upstream projects via **`upstreams.json` + GitHub Actions + `scripts/sync_upstream.py` + `scripts/update_rom.sh`** for automated upstream tracking, 1-command self-updates, and clean upstream Issue/PR reporting.

---

## 1. 已接入的上游列表 / Connected Upstreams (`upstreams.json`)

| ID | 上游项目 / Upstream | 托管地址 / Source | 角色 / Role | 追踪方式 / Tracking |
| :--- | :--- | :--- | :--- | :--- |
| `petergsi-patches` | PeterGSI Android 17 Patches | `https://gitea.angry.im/PeterGSI/patches` (`aosp17`) | 基础 GSI 补丁源 / Base GSI patches | Forgejo API (`aosp17` branch) |
| `petergsi-device` | PeterGSI Device Tree | `https://gitea.angry.im/PeterGSI/android_device_peter_gsi` (`aosp17`) | 基础 GSI 设备树 / Base GSI device tree | Forgejo API (`aosp17` branch) |
| `mako-launcher` | Mako Launcher | `https://github.com/rama-io/mako` | 默认极简桌面（注入 32 套 Omarchy 配色） | GitHub Releases API |
| `omarchy` | Omarchy | `https://github.com/omacom/omarchy` | 配色主题上游 / Color palette upstream | GitHub Releases API |
| `neriplayer` | NeriPlayer | `https://github.com/cwuom/NeriPlayer` | YouTube 音频流传输优化参考 | GitHub Releases API |
| `obtainx` | ObtainX | `https://github.com/bikram-agarwal/ObtainX` | 应用更新器（含 Android 17 BAL 兼容修复） | GitHub Releases API |
| `antennapod` | AntennaPod | `https://github.com/AntennaPod/AntennaPod` | 官方无修改播客端（接入 `127.0.0.1:8787`） | GitHub Releases API |

- **PeterGSI Android 17 二进制下载页 / Binary Share**: `https://share.typeblog.net/share/KvBXSEXP`

---

## 2. GitHub Actions 自动拉取最新上游 / Automated Upstream Monitoring

工作流 [`.github/workflows/upstream-sync.yml`](../.github/workflows/upstream-sync.yml) 会：
1. **每周一自动运行**（`cron: '0 4 * * 1'`），也可在 GitHub Actions 页面随时点 **Run workflow** 手动触发。
2. 调用 `python3 scripts/sync_upstream.py check` 与 `sync-lock --apply` 逐一查询所有上游最新版本与提交。
3. 一旦发现任意上游更新：
   - 自动创建/更新分支 `sync/upstream-latest` 并向 `main` 提交 **Pull Request**（附中英双语变更对比与本地重打包命令）。
   - 自动创建或更新带 `upstream-sync` 标签的 **Tracking Issue**，方便你在 GitHub 手机端/网页端直接收到通知。

---

## 3. 以后如何自己一键拉取更新 / Self-Pull & Direct Update

### 方式 A：直接拉取本仓库最新 Release 无损刷机 / Pull & Flash Latest Release
```bash
git pull --rebase origin main
./scripts/update_rom.sh
```
脚本会自动：`git pull` → 从本仓库下载最新公开 Release（`jellystar_a17_v11.img.xz` + `logo_a17_v11.bin` + `SHA256SUMS.txt`）→ 校验 SHA-256 → 调用 `flash_v11.sh` 无损刷入当前活动槽位（绝不擦除 `/data`）→ 自动应用 ObtainX Android 17 BAL 兼容修复。

### 方式 B：拉取新版 PeterGSI 基础包，本地自动重打全部定制并刷入 / Rebase Onto a New PeterGSI Base Image
```bash
# 1. 先检查所有上游是否有新版本 / Check all upstreams
./scripts/update_rom.sh --check

# 2. 下载新版 PeterGSI Android 17 .img 后，一条命令自动重编 ledbeltd + 全部 Overlay + 打包 + 无损刷机
./scripts/update_rom.sh --rebuild /path/to/new_petergsi_a17.img
```
也可以单独只重编重打包不刷机：
```bash
python3 scripts/sync_upstream.py rebuild --base /path/to/new_petergsi_a17.img --incremental 1793547719
```

---

## 4. 本地修复 Bug 后自动同步并向上游提 Issue / PR / Sync Local Bugfixes Upstream

当你在本地定位并修复了某个上游项目的 Bug（例如 ObtainX 在 Android 16/17 `targetSdk=36` 下的 BAL `PendingIntent` 问题，或 Mako / NeriPlayer / AntennaPod 缺陷），可用 `scripts/sync_upstream.py` 一键完成「查重 → 向上游提 Issue 或 Fork 提 PR → 自动回写 `upstreams.json` → 推送同步本仓库」：

### 4.1 向上游提交 Issue（自动查重 + 同步记录到本仓库）
```bash
# 先预览（不实际提交）/ Dry-run preview
python3 scripts/sync_upstream.py upstream-issue \
  --upstream obtainx \
  --title "Android 16/17 (targetSdk 36): BAL blocked on SESSION_API_PACKAGE_INSTALLED PendingIntent" \
  --body-file /path/to/issue_body.md \
  --dry-run

# 确认无误后正式提交并自动 commit & push 到本仓库
python3 scripts/sync_upstream.py upstream-issue \
  --upstream obtainx \
  --title "Android 16/17 (targetSdk 36): BAL blocked on SESSION_API_PACKAGE_INSTALLED PendingIntent" \
  --body-file /path/to/issue_body.md \
  --sync
```

### 4.2 向上游提交 PR（自动 Fork + 应用本地补丁 + 提 Draft/正式 PR + 同步记录）
```bash
python3 scripts/sync_upstream.py upstream-pr \
  --upstream mako-launcher \
  --branch fix/my-bugfix \
  --title "fix: describe the upstream fix" \
  --body-file /path/to/pr_body.md \
  --patch /path/to/fix.patch \
  --draft \
  --sync
```
- 提交成功后，上游 Issue/PR 链接会自动写入 `upstreams.json` 的 `tracked_issues_prs` 字段，并自动 `git commit && git push origin main`，方便你后续随时追踪合并进度并拉取上游新版。
