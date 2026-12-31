#!/usr/bin/env python3
"""
Jelly Star Android 17 ROM — Upstream Sync, Rebase/Rebuild & Issue/PR Contribution CLI.

Subcommands:
  check           Query all upstreams in upstreams.json and report pinned vs latest.
  sync-lock       Update upstreams.json with newly discovered upstream versions/commits.
  fetch           Download latest upstream release asset (e.g. mako-launcher, obtainx, antennapod).
  rebuild         Compile ledbeltd + overlays and pack a fresh V11 image onto a new base GSI.
  upstream-issue  Check duplicates and file an upstream GitHub Issue via `gh`, recording & syncing.
  upstream-pr     Fork upstream, apply a local patch, open a GitHub PR via `gh`, recording & syncing.
"""
import argparse
import datetime
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
UPSTREAMS_FILE = REPO_ROOT / "upstreams.json"
USER_AGENT = "jellystar-android17-rom-sync/1.0"


def http_get_json(url: str, timeout: int = 15) -> dict:
    headers = {"User-Agent": USER_AGENT, "Accept": "application/json"}
    gh_token = os.environ.get("GITHUB_TOKEN") or os.environ.get("GH_TOKEN")
    if gh_token and "api.github.com" in url:
        headers["Authorization"] = f"Bearer {gh_token}"
    req = urllib.request.Request(url, headers=headers)
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def load_manifest() -> dict:
    with open(UPSTREAMS_FILE, "r", encoding="utf-8") as f:
        return json.load(f)


def save_manifest(data: dict) -> None:
    with open(UPSTREAMS_FILE, "w", encoding="utf-8") as f:
        json.dump(data, f, indent=2, ensure_ascii=False)
        f.write("\n")


def query_upstream(entry: dict) -> dict:
    utype = entry["type"]
    res = {
        "id": entry["id"],
        "name": entry["name"],
        "pinned": entry.get("pinned_version") or entry.get("pinned_commit") or "",
        "latest": "",
        "latest_date": "",
        "url": entry.get("homepage", ""),
        "status": "unknown",
        "changed": False,
        "assets": [],
        "error": "",
    }
    try:
        if utype == "github_release":
            repo = entry["repo"]
            data = http_get_json(f"https://api.github.com/repos/{repo}/releases/latest")
            res["latest"] = data.get("tag_name") or ""
            res["latest_date"] = data.get("published_at") or ""
            res["url"] = data.get("html_url") or res["url"]
            res["assets"] = [
                {"name": a.get("name", ""), "url": a.get("browser_download_url", "")}
                for a in data.get("assets", [])
            ]
            res["status"] = "ok"
            res["changed"] = bool(res["latest"] and res["latest"] != entry.get("pinned_version", ""))
        elif utype == "forgejo_branch":
            host = entry["host"].rstrip("/")
            repo = entry["repo"]
            branch = entry.get("branch", "main")
            data = http_get_json(f"{host}/api/v1/repos/{repo}/branches/{branch}")
            commit = data.get("commit", {})
            sha = (commit.get("id") or "")[:12]
            res["latest"] = sha
            res["latest_date"] = commit.get("timestamp") or ""
            res["url"] = commit.get("url") or res["url"]
            res["status"] = "ok"
            pinned_sha = entry.get("pinned_commit", "")
            res["changed"] = bool(sha and pinned_sha and sha != pinned_sha) or bool(sha and not pinned_sha)
        else:
            res["status"] = "unsupported"
    except Exception as exc:
        res["status"] = "unreachable"
        res["error"] = str(exc)
    return res


def format_markdown_report(results: list, manifest: dict) -> str:
    now = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%d %H:%M UTC")
    changed = [r for r in results if r["changed"]]
    lines = [
        f"## Upstream Sync Report / 上游更新检查报告 ({now})",
        "",
        f"- **ROM Build**: `{manifest['rom']['incremental']}` (Base `{manifest['rom']['base_build_id']}`)",
        f"- **Updates Detected / 检测到更新**: `{len(changed)}`",
        "",
        "| Upstream ID | Name | Pinned | Latest | Status | Link |",
        "| :--- | :--- | :--- | :--- | :--- | :--- |",
    ]
    for r in results:
        if r["status"] == "unreachable":
            st = f"⚠️ unreachable ({r['error'][:48]})"
        elif r["changed"]:
            st = "🆕 **UPDATE AVAILABLE**"
        else:
            st = "✅ up-to-date"
        latest_col = f"`{r['latest']}`" if r["latest"] else "-"
        pinned_col = f"`{r['pinned']}`" if r["pinned"] else "`(unpinned)`"
        lines.append(
            f"| `{r['id']}` | {r['name']} | {pinned_col} | {latest_col} | {st} | [link]({r['url']}) |"
        )
    if changed:
        lines.extend([
            "",
            "### Local Rebuild & Non-Destructive Update / 本地拉取与无损更新",
            "```bash",
            "git pull --rebase origin main",
            "./scripts/update_rom.sh --check",
            "# After downloading a new PeterGSI base .img:",
            "./scripts/update_rom.sh --rebuild /path/to/new_petergsi_a17.img",
            "```",
        ])
    return "\n".join(lines) + "\n"


def cmd_check(args: argparse.Namespace) -> int:
    manifest = load_manifest()
    results = [query_upstream(u) for u in manifest["upstreams"]]
    if args.json:
        print(json.dumps(results, indent=2, ensure_ascii=False))
    else:
        print(format_markdown_report(results, manifest))
    if args.write_report:
        Path(args.write_report).write_text(format_markdown_report(results, manifest), encoding="utf-8")
    if args.fail_on_update and any(r["changed"] for r in results):
        return 2
    return 0


def cmd_sync_lock(args: argparse.Namespace) -> int:
    manifest = load_manifest()
    results = [query_upstream(u) for u in manifest["upstreams"]]
    changed_count = 0
    for u, r in zip(manifest["upstreams"], results):
        if r["status"] != "ok" or not r["changed"]:
            continue
        changed_count += 1
        if u["type"] == "github_release":
            u["pinned_version"] = r["latest"]
            if r["latest_date"]:
                u["pinned_date"] = r["latest_date"]
        elif u["type"] == "forgejo_branch":
            u["pinned_commit"] = r["latest"]
            if r["latest_date"]:
                u["pinned_date"] = r["latest_date"]
    report = format_markdown_report(results, manifest)
    if args.write_report:
        Path(args.write_report).write_text(report, encoding="utf-8")
    print(report)
    if args.apply and changed_count > 0:
        save_manifest(manifest)
        print(f"Updated {UPSTREAMS_FILE} ({changed_count} upstream entries changed).")
    elif changed_count == 0:
        print("All reachable upstreams are already up-to-date.")
    return 0


def cmd_fetch(args: argparse.Namespace) -> int:
    manifest = load_manifest()
    entry = next((u for u in manifest["upstreams"] if u["id"] == args.upstream), None)
    if not entry:
        sys.exit(f"Unknown upstream id: {args.upstream}")
    if entry["type"] != "github_release":
        print(f"Upstream '{args.upstream}' is a {entry['type']} source.")
        if entry.get("binary_download_page"):
            print("Binary download page:", entry["binary_download_page"])
        print("Source repository:", entry.get("homepage"))
        return 0
    res = query_upstream(entry)
    if res["status"] != "ok":
        sys.exit(f"Failed to query {args.upstream}: {res['error']}")
    pattern = re.compile(args.regex or entry.get("asset_regex") or r".*")
    matches = [a for a in res["assets"] if pattern.search(a["name"])]
    if not matches:
        sys.exit(f"No release asset matched pattern '{pattern.pattern}' in {res['latest']}")
    asset = matches[0]
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    out_path = out_dir / asset["name"]
    print(f"Downloading {asset['name']} ({res['latest']}) -> {out_path}...")
    req = urllib.request.Request(asset["url"], headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req, timeout=120) as resp, open(out_path, "wb") as f:
        shutil.copyfileobj(resp, f)
    print(f"Downloaded: {out_path} ({out_path.stat().st_size} bytes)")
    return 0


def cmd_rebuild(args: argparse.Namespace) -> int:
    work_dir = Path(args.work_dir).resolve()
    sdk_root = Path(os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")))
    android_jar = sdk_root / "platforms/android-34/android.jar"
    d8_bin = sdk_root / "build-tools/36.0.0/d8"
    javac_bin = shutil.which("javac") or "/usr/lib/jvm/java-27-openjdk/bin/javac"
    staging_dir = work_dir / "build/v12_staging"
    fallback_dir = work_dir / "build/patched_files"
    staging_dir.mkdir(parents=True, exist_ok=True)
    fallback_dir.mkdir(parents=True, exist_ok=True)

    # 1. Compile ledbeltd.jar (LedBeltDaemon + XiaoyuzhouRssServer v1.7)
    print("[1/4] Compiling V12.6 ledbeltd.jar from repo sources...")
    led_out = work_dir / "ledbeltd_src/out"
    if led_out.exists():
        shutil.rmtree(led_out)
    led_out.mkdir(parents=True, exist_ok=True)
    java_files = sorted(
        str(p) for p in (REPO_ROOT / "apps/ledbeltd/src/com/jellystar/ledbeltd").glob("*.java")
    )
    subprocess.check_call([
        javac_bin, "--release", "11", "-cp", str(android_jar), "-d", str(led_out), *java_files
    ])
    class_files = sorted(str(p) for p in (led_out / "com/jellystar/ledbeltd").glob("*.class"))
    subprocess.check_call([
        str(d8_bin), "--lib", str(android_jar),
        "--output", str(staging_dir / "ledbeltd.jar"), *class_files
    ])

    # 2. Rebuild all 5 V12 RRO overlays into v12_staging when keystore is present
    print("[2/4] Rebuilding V12 overlays...")
    env = os.environ.copy()
    env["WORK_DIR"] = str(work_dir)
    if (work_dir / "lights_app/jellystar_lights.jks").exists():
        for ov_script in [
            "build_framework_overlay.py",
            "build_carrier_overlay.py",
            "build_settings_overlay.py",
            "build_threebutton_overlay.py",
            "build_gestural_overlay.py",
        ]:
            sp = REPO_ROOT / "scripts" / ov_script
            if sp.exists():
                subprocess.check_call([
                    sys.executable, str(sp), "--out-dir", str(staging_dir)
                ], env=env)
        l3_script = REPO_ROOT / "patches/launcher3/build_launcher3.py"
        if l3_script.exists() and (work_dir / "pulled/Launcher3QuickStep.apk").exists():
            subprocess.check_call([
                sys.executable, str(l3_script), "--out-dir", str(staging_dir)
            ], env=env)

    # 3. Sync init/keylayout configs and rebuild Jelly Bean bootanimation + charger assets if needed
    print("[3/4] Syncing init/keylayout configs and V12 boot/charger assets...")
    sync_pairs = [
        (REPO_ROOT / "system/init/jellystar-perf.rc", staging_dir / "jellystar-perf.rc"),
        (REPO_ROOT / "system/init/charger.rc", staging_dir / "charger.rc"),
        (REPO_ROOT / "system/init/jellystar-ledbeltd.rc", staging_dir / "jellystar-ledbeltd.rc"),
        (REPO_ROOT / "system/keylayout/unihertz-mtk-kpd.kl", staging_dir / "unihertz-mtk-kpd.kl"),
        (REPO_ROOT / "system/keylayout/unihertz-mtk-tpd.kl", staging_dir / "unihertz-mtk-tpd.kl"),
        (REPO_ROOT / "system/keylayout/cap_touch.kl", staging_dir / "cap_touch.kl"),
    ]
    for src, dst in sync_pairs:
        if src.exists():
            shutil.copy2(src, dst)

    boot_gen = REPO_ROOT / "scripts/build_v12_boot_charger.py"
    if boot_gen.exists() and not (staging_dir / "boot_charger_spec.json").exists():
        subprocess.check_call([sys.executable, str(boot_gen), "--staging-dir", str(staging_dir)], env=env)

    # 4. Pack V12 system image onto the specified base GSI
    print("[4/4] Packing V12 system image...")
    pack_cmd = [
        sys.executable, str(REPO_ROOT / "scripts/pack_v12.py"),
        "--base", str(Path(args.base).resolve()),
        "--staging-dir", str(staging_dir),
        "--fallback-patch-dir", str(fallback_dir),
        "--out-dir", str(work_dir / "build"),
        "--allow-staging-fallback",
        "--allow-missing-remove",
    ]
    if args.incremental:
        pack_cmd.extend(["--incremental", args.incremental])
    subprocess.check_call(pack_cmd, env=env)
    return 0


def sync_manifest_to_git(commit_msg: str, push: bool) -> None:
    subprocess.check_call(["git", "-C", str(REPO_ROOT), "add", "upstreams.json"])
    subprocess.check_call(["git", "-C", str(REPO_ROOT), "commit", "-m", commit_msg])
    if push:
        subprocess.check_call(["git", "-C", str(REPO_ROOT), "push", "origin", "main"])


def cmd_upstream_issue(args: argparse.Namespace) -> int:
    manifest = load_manifest()
    entry = next((u for u in manifest["upstreams"] if u["id"] == args.upstream), None)
    if not entry or entry["type"] != "github_release":
        sys.exit(f"Upstream '{args.upstream}' is not a GitHub repository in upstreams.json")
    repo = entry["repo"]
    body = Path(args.body_file).read_text(encoding="utf-8") if args.body_file else (args.body or "")
    if not body.strip():
        sys.exit("Provide --body or --body-file for the upstream issue.")

    print(f"Checking existing issues in {repo} for duplicates...")
    dup_out = subprocess.check_output(
        ["gh", "issue", "list", "-R", repo, "--search", args.title[:48], "--limit", "5"],
        text=True,
    )
    if dup_out.strip():
        print("Potential existing issues:\n" + dup_out)

    cmd = ["gh", "issue", "create", "-R", repo, "--title", args.title, "--body", body]
    for lbl in (args.label or []):
        cmd.extend(["--label", lbl])

    if args.dry_run:
        print("[DRY-RUN] Would run:", " ".join(cmd[:6]), "...")
        return 0

    issue_url = subprocess.check_output(cmd, text=True).strip()
    print("Filed upstream issue:", issue_url)
    entry.setdefault("tracked_issues_prs", []).append({
        "kind": "issue",
        "url": issue_url,
        "title": args.title,
        "created_at": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
    })
    save_manifest(manifest)
    if args.sync:
        sync_manifest_to_git(f"chore(upstream): record issue for {args.upstream}", push=True)
    return 0


def cmd_upstream_pr(args: argparse.Namespace) -> int:
    manifest = load_manifest()
    entry = next((u for u in manifest["upstreams"] if u["id"] == args.upstream), None)
    if not entry or entry["type"] != "github_release":
        sys.exit(f"Upstream '{args.upstream}' is not a GitHub repository in upstreams.json")
    repo = entry["repo"]
    patch_path = Path(args.patch).resolve()
    if not patch_path.exists():
        sys.exit(f"Patch file not found: {patch_path}")
    body = Path(args.body_file).read_text(encoding="utf-8") if args.body_file else (args.body or "")

    if args.dry_run:
        print(f"[DRY-RUN] Would fork {repo}, create branch '{args.branch}', apply {patch_path}, and open PR '{args.title}'.")
        return 0

    with tempfile.TemporaryDirectory(prefix="jellystar_upstream_pr_") as td:
        subprocess.check_call(["gh", "repo", "fork", repo, "--clone=true"], cwd=td)
        cloned = next(Path(td).iterdir())
        subprocess.check_call(["git", "checkout", "-b", args.branch], cwd=cloned)
        subprocess.check_call(["git", "apply", "--3way", str(patch_path)], cwd=cloned)
        subprocess.check_call(["git", "add", "-A"], cwd=cloned)
        subprocess.check_call(["git", "commit", "-m", args.title], cwd=cloned)
        subprocess.check_call(["git", "push", "-u", "origin", args.branch], cwd=cloned)
        pr_cmd = ["gh", "pr", "create", "--repo", repo, "--title", args.title, "--body", body]
        if args.draft:
            pr_cmd.append("--draft")
        pr_url = subprocess.check_output(pr_cmd, cwd=cloned, text=True).strip()

    print("Opened upstream PR:", pr_url)
    entry.setdefault("tracked_issues_prs", []).append({
        "kind": "pr",
        "url": pr_url,
        "title": args.title,
        "branch": args.branch,
        "created_at": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
    })
    save_manifest(manifest)
    if args.sync:
        sync_manifest_to_git(f"chore(upstream): record PR for {args.upstream}", push=True)
    return 0


def main() -> int:
    ap = argparse.ArgumentParser(description="Jelly Star ROM upstream sync & contribution CLI")
    sub = ap.add_subparsers(dest="cmd", required=True)

    p_check = sub.add_parser("check", help="Check all upstreams against pinned versions")
    p_check.add_argument("--json", action="store_true")
    p_check.add_argument("--write-report", help="Write markdown report to file")
    p_check.add_argument("--fail-on-update", action="store_true", help="Exit 2 when updates are found")
    p_check.set_defaults(func=cmd_check)

    p_lock = sub.add_parser("sync-lock", help="Update upstreams.json with latest discovered versions")
    p_lock.add_argument("--apply", action="store_true", help="Write changes to upstreams.json")
    p_lock.add_argument("--write-report", help="Write markdown report to file")
    p_lock.set_defaults(func=cmd_sync_lock)

    p_fetch = sub.add_parser("fetch", help="Download latest release asset for a GitHub upstream")
    p_fetch.add_argument("upstream", help="Upstream ID from upstreams.json")
    p_fetch.add_argument("--out-dir", default="/tmp/jellystar_upstreams")
    p_fetch.add_argument("--regex", help="Override asset filename regex")
    p_fetch.set_defaults(func=cmd_fetch)

    p_reb = sub.add_parser("rebuild", help="Recompile daemons/overlays and pack onto a base GSI image")
    p_reb.add_argument("--base", required=True, help="Path to base PeterGSI Android 17 .img")
    p_reb.add_argument("--work-dir", default=os.environ.get("WORK_DIR", "/home/oz/jellystar_work"))
    p_reb.add_argument("--incremental", help="Override ro.build.version.incremental")
    p_reb.set_defaults(func=cmd_rebuild)

    p_iss = sub.add_parser("upstream-issue", help="File a GitHub Issue on an upstream repo and record it")
    p_iss.add_argument("--upstream", required=True)
    p_iss.add_argument("--title", required=True)
    p_iss.add_argument("--body", default="")
    p_iss.add_argument("--body-file")
    p_iss.add_argument("--label", action="append")
    p_iss.add_argument("--sync", action="store_true", help="Commit & push updated upstreams.json")
    p_iss.add_argument("--dry-run", action="store_true")
    p_iss.set_defaults(func=cmd_upstream_issue)

    p_pr = sub.add_parser("upstream-pr", help="Fork upstream, apply local patch, open PR, and record it")
    p_pr.add_argument("--upstream", required=True)
    p_pr.add_argument("--branch", required=True)
    p_pr.add_argument("--title", required=True)
    p_pr.add_argument("--body", default="")
    p_pr.add_argument("--body-file")
    p_pr.add_argument("--patch", required=True, help="Unified diff .patch file to apply cleanly")
    p_pr.add_argument("--draft", action="store_true")
    p_pr.add_argument("--sync", action="store_true", help="Commit & push updated upstreams.json")
    p_pr.add_argument("--dry-run", action="store_true")
    p_pr.set_defaults(func=cmd_upstream_pr)

    args = ap.parse_args()
    return args.func(args)


if __name__ == "__main__":
    raise SystemExit(main())
