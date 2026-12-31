#!/usr/bin/env bash
# One-command self-update & non-destructive ROM updater for Unihertz Jelly Star.
# Usage:
#   ./scripts/update_rom.sh                       # Pull latest repo + download latest GitHub Release + flash non-destructively
#   ./scripts/update_rom.sh --check               # Pull latest repo + check all upstreams (PeterGSI/Mako/Omarchy/NeriPlayer/ObtainX)
#   ./scripts/update_rom.sh --rebuild <base.img>  # Pull latest repo + rebuild all customizations onto new base GSI + flash

set -euo pipefail

REPO_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
GH_REPO="OliverZhangBuild/jellystar-android17-rom"
DL_DIR="${JELLYSTAR_DL_DIR:-/tmp/jellystar_update}"

cd "$REPO_DIR"
echo "[1/4] Pulling latest jellystar-android17-rom from GitHub..."
git pull --rebase --autostash origin main

case "${1:-}" in
  --check)
    echo "[2/4] Checking all upstreams in upstreams.json..."
    python3 "$REPO_DIR/scripts/sync_upstream.py" check
    exit 0
    ;;
  --rebuild)
    BASE_IMG="${2:-}"
    if [[ -z "$BASE_IMG" || ! -f "$BASE_IMG" ]]; then
      echo "Usage: $0 --rebuild /path/to/petergsi_a17.img [incremental_id]"
      exit 1
    fi
    INC_ARG=()
    if [[ -n "${3:-}" ]]; then
      INC_ARG=(--incremental "$3")
    fi
    echo "[2/4] Rebuilding all Jelly Star V12 customizations onto $BASE_IMG..."
    python3 "$REPO_DIR/scripts/sync_upstream.py" rebuild --base "$BASE_IMG" "${INC_ARG[@]}"
    WORK_DIR="${WORK_DIR:-/home/oz/jellystar_work}"
    SIMG="$WORK_DIR/build/jellystar_a17_patched_v12.simg"
    if [[ -f "$WORK_DIR/build/v12_staging/logo_v12.bin" ]]; then
      LOGO="$WORK_DIR/build/v12_staging/logo_v12.bin"
    elif [[ -f "$WORK_DIR/build/patched_files/logo_v12.bin" ]]; then
      LOGO="$WORK_DIR/build/patched_files/logo_v12.bin"
    else
      LOGO="$WORK_DIR/build/patched_files/logo_a17_v11.bin"
    fi
    echo "[3/4] Flashing rebuilt V12 image non-destructively..."
    bash "$REPO_DIR/scripts/flash_v12.sh" "$SIMG" "$LOGO"
    exit 0
    ;;
esac

echo "[2/4] Downloading latest public Release from $GH_REPO..."
rm -rf "$DL_DIR"
mkdir -p "$DL_DIR"
if command -v gh >/dev/null 2>&1; then
  gh release download -R "$GH_REPO" -D "$DL_DIR" --clobber
else
  LATEST_BASE="https://github.com/$GH_REPO/releases/latest/download"
  curl -fL "$LATEST_BASE/SHA256SUMS.txt" -o "$DL_DIR/SHA256SUMS.txt"
  curl -fL "$LATEST_BASE/jellystar_a17_v12.img.xz" -o "$DL_DIR/jellystar_a17_v12.img.xz"
  curl -fL "$LATEST_BASE/logo_v12.bin" -o "$DL_DIR/logo_v12.bin"
fi

echo "[3/4] Verifying SHA-256 checksums..."
(cd "$DL_DIR" && sha256sum -c SHA256SUMS.txt)

echo "[4/4] Flashing V12 non-destructively (preserving /data)..."
IMG_DL="$DL_DIR/jellystar_a17_v12.img.xz"
if [[ ! -f "$IMG_DL" && -f "$DL_DIR/jellystar_a17_v11.img.xz" ]]; then
  IMG_DL="$DL_DIR/jellystar_a17_v11.img.xz"
fi
LOGO_DL="$DL_DIR/logo_v12.bin"
if [[ ! -f "$LOGO_DL" && -f "$DL_DIR/logo_a17_v11.bin" ]]; then
  LOGO_DL="$DL_DIR/logo_a17_v11.bin"
fi
bash "$REPO_DIR/scripts/flash_v12.sh" "$IMG_DL" "$LOGO_DL"
