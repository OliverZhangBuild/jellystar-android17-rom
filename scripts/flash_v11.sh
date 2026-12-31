#!/usr/bin/env bash
# Non-destructive V11 flasher for Unihertz Jelly Star (MT6789 / Helio G99)
# Flashes logo_a17_v11.bin (optional, via root ADB or fastboot) + system image to active slot.
# NEVER wipes /data!

set -euo pipefail

SYS_IMG="${1:-jellystar_a17_v11.img}"
LOGO_BIN="${2:-logo_a17_v11.bin}"

if [[ "$SYS_IMG" == *.xz ]]; then
    RAW_IMG="${SYS_IMG%.xz}"
    if [[ ! -f "$RAW_IMG" ]]; then
        echo "[1/5] Decompressing $SYS_IMG..."
        xz -dkv "$SYS_IMG"
    fi
    SYS_IMG="$RAW_IMG"
fi

if [[ ! -f "$SYS_IMG" ]]; then
    echo "Error: System image not found: $SYS_IMG"
    echo "Usage: $0 <jellystar_a17_v11.img[.xz]> [logo_a17_v11.bin]"
    exit 1
fi

echo "[2/5] Checking ADB connection..."
adb wait-for-device
SLOT="$(adb shell getprop ro.boot.slot_suffix | tr -d '\r\n')"
if [[ -z "$SLOT" ]]; then
    SLOT="_b"
fi
TARGET_PART="system${SLOT}"
echo "  Active slot: ${SLOT} -> target logical partition: ${TARGET_PART}"

if [[ -f "$LOGO_BIN" ]]; then
    echo "[3/5] Flashing Android 17 Boot & Charging Logo ($LOGO_BIN)..."
    LOGO_SIZE="$(stat -c %s "$LOGO_BIN" 2>/dev/null || stat -f %z "$LOGO_BIN")"
    LOGO_SHA="$(sha256sum "$LOGO_BIN" | awk '{print $1}')"
    if adb shell "test -x /system/xbin/su" 2>/dev/null; then
        adb push "$LOGO_BIN" /data/local/tmp/logo_v11.bin
        adb shell "/system/xbin/su 0 sh -c 'dd if=/dev/zero of=/dev/block/by-name/logo bs=4096 count=400 conv=fsync && dd if=/data/local/tmp/logo_v11.bin of=/dev/block/by-name/logo bs=4096 conv=fsync && sync && rm -f /data/local/tmp/logo_v11.bin'"
        READ_SHA="$(adb shell "/system/xbin/su 0 sh -c 'head -c ${LOGO_SIZE} /dev/block/by-name/logo | sha256sum'" | awk '{print $1}')"
        if [[ "$READ_SHA" != "$LOGO_SHA" ]]; then
            echo "Error: logo SHA-256 mismatch ($READ_SHA != $LOGO_SHA)!"
            exit 1
        fi
        echo "  Verified logo partition SHA-256: $READ_SHA"
    else
        echo "  Root su not available; skipping ADB logo write (you can flash logo in bootloader fastboot: fastboot flash logo $LOGO_BIN)."
    fi
else
    echo "[3/5] Skipping logo flash ($LOGO_BIN not provided)."
fi

echo "[4/5] Rebooting to fastbootd & flashing ${TARGET_PART} (user data preserved)..."
adb reboot fastboot
fastboot flash "${TARGET_PART}" "$SYS_IMG"

echo "[5/6] Rebooting into Android 17 V11..."
fastboot reboot
echo "First boot after update takes ~25-30s. Waiting for device to apply post-boot compatibility fixes..."
if adb wait-for-device >/dev/null 2>&1; then
    sleep 5
    # Persist ObtainX Android 16/17 targetSdk=36 BAL PendingIntent compatibility override if installed
    if adb shell pm path dev.bikram.obtainx >/dev/null 2>&1; then
        echo "[6/6] Applying Android 17 BAL compatibility override for ObtainX (ChangeId 296478951)..."
        adb shell am compat disable DEFAULT_RESCIND_BAL_PRIVILEGES_FROM_PENDING_INTENT_CREATOR dev.bikram.obtainx || true
    fi
fi
echo "Done! All customizations and user data preserved."
