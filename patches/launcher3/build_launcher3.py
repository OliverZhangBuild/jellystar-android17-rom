#!/usr/bin/env python3
"""
Build patched Launcher3QuickStep.apk for Unihertz Jelly Star:
  - Hides gesture pill & virtual 3-button navigation bar (TaskbarDragLayer, StashedHandleView, NearestTouchFrame)
  - Replaces Overview Screenshot button with Clear All & disables far-left scroll-to-clear button
  - Zeros TaskbarStashController.getContentHeightToReportToApps() -> 0 (eliminates wasted bottom inset)
  - V12.3: Dynamically syncs Recents / Overview scrim background color with Mako Launcher's active theme
    via Settings.Global "jellystar_recents_bg" (fallback to stock overviewScrimColor when 0/unset).
  - V12.13: Unifies Quickstep multitasking / swipe-up / Recents / edge-back haptics with the 4-tier
    capacitive key haptic setting via Settings.Global "jellystar_cap_haptic_ms" (0/15/24/36ms, default 24ms).
"""
import argparse
import hashlib
import os
import struct
import subprocess
import tempfile
import zipfile
import zlib

DEFAULT_WORK_ROOT = "/home/oz/jellystar_work" if os.path.isdir("/home/oz/jellystar_work") else "."
WORK_ROOT = os.environ.get("WORK_DIR", DEFAULT_WORK_ROOT)
SDK_ROOT = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk"))

ap = argparse.ArgumentParser(description="Build patched Launcher3QuickStep.apk")
ap.add_argument("--src", default=os.environ.get("SRC_APK", os.path.join(WORK_ROOT, "pulled/Launcher3QuickStep.apk")),
                help="Original unpatched Launcher3QuickStep.apk")
ap.add_argument("--out", default=None, help="Explicit output APK path")
ap.add_argument("--out-dir", default=os.environ.get("OUT_DIR"),
                help="Output directory for Launcher3QuickStep.apk")
ap.add_argument("--keystore", default=os.environ.get("KEYSTORE", os.path.join(WORK_ROOT, "lights_app/jellystar_lights.jks")))
ap.add_argument("--ks-alias", default=os.environ.get("KEY_ALIAS", "jellystar"))
ap.add_argument("--ks-pass", default=os.environ.get("KEYSTORE_PASS", "jellystar123"))
ARGS = ap.parse_args()

SRC_APK = ARGS.src
OUT_APK = ARGS.out or os.path.join(
    ARGS.out_dir or os.path.join(WORK_ROOT, "build/patched_files"),
    "Launcher3QuickStep.apk",
)
JAVA = "/usr/lib/jvm/java-27-openjdk/bin/java"
JAVAC = "/usr/lib/jvm/java-27-openjdk/bin/javac"
ANDROID_JAR = os.path.join(SDK_ROOT, "platforms/android-34/android.jar")
D8 = os.path.join(SDK_ROOT, "build-tools/36.0.0/d8")
APKSIGNER = os.path.join(SDK_ROOT, "build-tools/36.0.0/lib/apksigner.jar")
ZIPALIGN = os.path.join(SDK_ROOT, "build-tools/36.0.0/zipalign")
AAPT2 = os.path.join(SDK_ROOT, "build-tools/36.0.0/aapt2")
DEXDUMP = os.path.join(SDK_ROOT, "build-tools/36.0.0/dexdump")
KEYSTORE = ARGS.keystore

RECENTS_THEME_HELPER_JAVA = """package com.jellystar.recents;

import android.content.ContentResolver;
import android.content.Context;
import android.content.res.TypedArray;
import android.database.ContentObserver;
import android.media.AudioAttributes;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;

public final class RecentsThemeHelper {
    private static final String KEY_RECENTS_BG = "jellystar_recents_bg";
    private static final String KEY_CAP_HAPTIC_MS = "jellystar_cap_haptic_ms";
    private static final int DEFAULT_HAPTIC_MS = 24;
    private static final int MAX_HAPTIC_MS = 80;

    private static final VibrationEffect EFFECT_15 =
            VibrationEffect.createOneShot(15L, VibrationEffect.DEFAULT_AMPLITUDE);
    private static final VibrationEffect EFFECT_24 =
            VibrationEffect.createOneShot(24L, VibrationEffect.DEFAULT_AMPLITUDE);
    private static final VibrationEffect EFFECT_36 =
            VibrationEffect.createOneShot(36L, VibrationEffect.DEFAULT_AMPLITUDE);

    private static final Object LOCK = new Object();
    private static final Object HAPTIC_LOCK = new Object();
    private static volatile Context sAppContext;
    private static volatile boolean sObserverRegistered;
    private static volatile int sCachedCustomBg;
    private static volatile CachedFallback sCachedFallback;
    private static volatile boolean sHapticObserverRegistered;
    private static volatile int sCachedHapticMs = DEFAULT_HAPTIC_MS;

    private static final class CachedFallback {
        final int attrId;
        final int uiMode;
        final int color;

        CachedFallback(int attrId, int uiMode, int color) {
            this.attrId = attrId;
            this.uiMode = uiMode;
            this.color = color;
        }
    }

    public static int getScrimBgColor(Context context, boolean hasScrim, int attrId) {
        if (!hasScrim) {
            return 0;
        }
        return getAttrOrCustomBg(context, attrId);
    }

    public static int getAttrOrCustomBg(Context context, int attrId) {
        int bg;
        if (sObserverRegistered) {
            bg = sCachedCustomBg;
        } else {
            bg = initAndRead(context);
        }
        if (bg != 0) {
            return bg;
        }
        return getCachedFallbackColor(context, attrId);
    }

    public static void vibrateWithTier(Vibrator vib, VibrationEffect orig, AudioAttributes attrs) {
        if (vib == null) {
            return;
        }
        int ms = getCachedHapticMs();
        if (ms <= 0) {
            return;
        }
        VibrationEffect effect = getEffectForMs(ms, orig);
        if (effect != null) {
            vib.vibrate(effect, attrs);
        }
    }

    public static void vibrateWithTier(Vibrator vib, VibrationEffect orig, VibrationAttributes attrs) {
        if (vib == null) {
            return;
        }
        int ms = getCachedHapticMs();
        if (ms <= 0) {
            return;
        }
        VibrationEffect effect = getEffectForMs(ms, orig);
        if (effect != null) {
            vib.vibrate(effect, attrs);
        }
    }

    private static VibrationEffect getEffectForMs(int ms, VibrationEffect fallback) {
        if (ms == 15) {
            return EFFECT_15;
        }
        if (ms == 24) {
            return EFFECT_24;
        }
        if (ms == 36) {
            return EFFECT_36;
        }
        try {
            return VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static int getCachedHapticMs() {
        if (sHapticObserverRegistered) {
            return sCachedHapticMs;
        }
        return initAndReadHapticMs();
    }

    private static Context resolveAppContext(Context hint) {
        Context cached = sAppContext;
        if (cached != null) {
            return cached;
        }
        if (hint != null) {
            Context appCtx = hint.getApplicationContext();
            cached = appCtx != null ? appCtx : hint;
            sAppContext = cached;
            return cached;
        }
        try {
            Object app = Class.forName("android.app.AppGlobals")
                    .getMethod("getInitialApplication")
                    .invoke(null);
            if (app instanceof Context) {
                sAppContext = (Context) app;
                return sAppContext;
            }
        } catch (Throwable ignored) {
        }
        try {
            Object app = Class.forName("android.app.ActivityThread")
                    .getMethod("currentApplication")
                    .invoke(null);
            if (app instanceof Context) {
                sAppContext = (Context) app;
                return sAppContext;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static int initAndRead(Context context) {
        synchronized (LOCK) {
            if (sObserverRegistered) {
                return sCachedCustomBg;
            }
            Context appCtx = resolveAppContext(context);
            if (appCtx == null) {
                return sCachedCustomBg;
            }
            final ContentResolver cr = appCtx.getContentResolver();
            try {
                Uri uri = Settings.Global.getUriFor(KEY_RECENTS_BG);
                if (uri != null) {
                    ContentObserver observer = new ContentObserver(new Handler(Looper.getMainLooper())) {
                        @Override
                        public void onChange(boolean selfChange) {
                            sCachedCustomBg = readGlobalBg(cr);
                        }
                    };
                    cr.registerContentObserver(uri, false, observer);
                    // Read after registration so updates racing init are never missed.
                    int initial = readGlobalBg(cr);
                    sCachedCustomBg = initial;
                    sObserverRegistered = true;
                    return initial;
                }
            } catch (Throwable ignored) {
            }
            int fallbackRead = readGlobalBg(cr);
            sCachedCustomBg = fallbackRead;
            return fallbackRead;
        }
    }

    private static int initAndReadHapticMs() {
        synchronized (HAPTIC_LOCK) {
            if (sHapticObserverRegistered) {
                return sCachedHapticMs;
            }
            Context appCtx = resolveAppContext(null);
            if (appCtx == null) {
                return sCachedHapticMs;
            }
            final ContentResolver cr = appCtx.getContentResolver();
            try {
                Uri uri = Settings.Global.getUriFor(KEY_CAP_HAPTIC_MS);
                if (uri != null) {
                    ContentObserver observer = new ContentObserver(new Handler(Looper.getMainLooper())) {
                        @Override
                        public void onChange(boolean selfChange) {
                            sCachedHapticMs = readGlobalHapticMs(cr);
                        }
                    };
                    cr.registerContentObserver(uri, false, observer);
                    // Read after registration so updates racing init are never missed.
                    int initial = readGlobalHapticMs(cr);
                    sCachedHapticMs = initial;
                    sHapticObserverRegistered = true;
                    return initial;
                }
            } catch (Throwable ignored) {
            }
            int fallbackRead = readGlobalHapticMs(cr);
            sCachedHapticMs = fallbackRead;
            return fallbackRead;
        }
    }

    private static int readGlobalBg(ContentResolver cr) {
        try {
            return Settings.Global.getInt(cr, KEY_RECENTS_BG, 0);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static int readGlobalHapticMs(ContentResolver cr) {
        try {
            int raw = Settings.Global.getInt(cr, KEY_CAP_HAPTIC_MS, DEFAULT_HAPTIC_MS);
            if (raw < 0) {
                return DEFAULT_HAPTIC_MS;
            }
            if (raw == 0) {
                return 0;
            }
            return raw > MAX_HAPTIC_MS ? MAX_HAPTIC_MS : raw;
        } catch (Throwable ignored) {
            return DEFAULT_HAPTIC_MS;
        }
    }

    private static int getCachedFallbackColor(Context context, int attrId) {
        int uiMode = 0;
        try {
            uiMode = context.getResources().getConfiguration().uiMode;
        } catch (Throwable ignored) {
        }
        CachedFallback cached = sCachedFallback;
        if (cached != null && cached.attrId == attrId && cached.uiMode == uiMode) {
            return cached.color;
        }
        int color = 0;
        TypedArray ta = null;
        try {
            ta = context.obtainStyledAttributes(new int[] { attrId });
            color = ta.getColor(0, 0);
        } finally {
            if (ta != null) {
                ta.recycle();
            }
        }
        sCachedFallback = new CachedFallback(attrId, uiMode, color);
        return color;
    }
}
"""


def read_uleb128(buf, pos):
    result = 0
    shift = 0
    while True:
        b = buf[pos]
        pos += 1
        result |= (b & 0x7F) << shift
        if (b & 0x80) == 0:
            return result, pos
        shift += 7


class DexParser:
    def __init__(self, data: bytes):
        self.dex = bytearray(data)
        self.orig_len = len(data)
        self.str_cnt, self.str_off = struct.unpack_from("<II", data, 56)
        self.typ_cnt, self.typ_off = struct.unpack_from("<II", data, 64)
        self.pro_cnt, self.pro_off = struct.unpack_from("<II", data, 72)
        self.fld_cnt, self.fld_off = struct.unpack_from("<II", data, 80)
        self.mtd_cnt, self.mtd_off = struct.unpack_from("<II", data, 88)
        self.cls_cnt, self.cls_off = struct.unpack_from("<II", data, 96)

        self.strings = []
        for i in range(self.str_cnt):
            off = struct.unpack_from("<I", data, self.str_off + i * 4)[0]
            _, pos = read_uleb128(data, off)
            end = data.index(0, pos)
            self.strings.append(data[pos:end].decode("utf-8", "replace"))

        self.types = [self.strings[struct.unpack_from("<I", data, self.typ_off + i * 4)[0]] for i in range(self.typ_cnt)]
        self.type_to_idx = {t: i for i, t in enumerate(self.types)}

        self.fields = {}
        for i in range(self.fld_cnt):
            c_idx, t_idx, n_idx = struct.unpack_from("<HHI", data, self.fld_off + i * 8)
            self.fields[f"{self.types[c_idx]}->{self.strings[n_idx]}:{self.types[t_idx]}"] = i

        self.methods = {}
        self.method_list = []
        for i in range(self.mtd_cnt):
            c_idx, p_idx, n_idx = struct.unpack_from("<HHI", data, self.mtd_off + i * 8)
            _, r_idx, param_off = struct.unpack_from("<III", data, self.pro_off + p_idx * 12)
            params = []
            if param_off:
                sz = struct.unpack_from("<I", data, param_off)[0]
                for j in range(sz):
                    params.append(self.types[struct.unpack_from("<H", data, param_off + 4 + j * 2)[0]])
            sig = f"{self.types[c_idx]}->{self.strings[n_idx]}({''.join(params)}){self.types[r_idx]}"
            self.methods[sig] = i
            self.method_list.append(sig)

        self.code_offs = {}
        for i in range(self.cls_cnt):
            _, _, _, _, _, _, cdata_off, _ = struct.unpack_from("<IIIIIIII", data, self.cls_off + i * 32)
            if cdata_off == 0:
                continue
            pos = cdata_off
            sf_sz, pos = read_uleb128(data, pos)
            if_sz, pos = read_uleb128(data, pos)
            dm_sz, pos = read_uleb128(data, pos)
            vm_sz, pos = read_uleb128(data, pos)
            for _ in range(sf_sz + if_sz):
                _, pos = read_uleb128(data, pos)
                _, pos = read_uleb128(data, pos)
            for mcount in (dm_sz, vm_sz):
                midx = 0
                for _ in range(mcount):
                    diff, pos = read_uleb128(data, pos)
                    midx += diff
                    _, pos = read_uleb128(data, pos)
                    coff, pos = read_uleb128(data, pos)
                    if coff:
                        self.code_offs[self.method_list[midx]] = coff

    def finalize(self) -> bytes:
        assert len(self.dex) == self.orig_len
        self.dex[12:32] = hashlib.sha1(self.dex[32:]).digest()
        struct.pack_into("<I", self.dex, 8, zlib.adler32(self.dex[12:]) & 0xFFFFFFFF)
        return bytes(self.dex)


with zipfile.ZipFile(SRC_APK, "r") as zin:
    orig_entries = [(info, zin.read(info.filename)) for info in zin.infolist()]

entry_map = {info.filename: data for info, data in orig_entries}

# --- 1. Patch res/layout/overview_actions_container.xml ---
# Replace @string/action_screenshot (0x7f110041) -> @string/recents_clear_all (0x7f110261)
# Replace @drawable/ic_screenshot (0x7f0802de) -> @null (0x00000000)
axml = bytearray(entry_map["res/layout/overview_actions_container.xml"])
old_str_id = struct.pack("<I", 0x7F110041)
new_str_id = struct.pack("<I", 0x7F110261)
old_icon_id = struct.pack("<I", 0x7F0802DE)
null_res_id = struct.pack("<I", 0x00000000)
assert axml.count(old_str_id) == 1, "Expected exact 1 occurrence of 0x7f110041"
assert axml.count(old_icon_id) == 1, "Expected exact 1 occurrence of 0x7f0802de"
axml = axml.replace(old_str_id, new_str_id).replace(old_icon_id, null_res_id)
patched_axml = bytes(axml)
print("Patched res/layout/overview_actions_container.xml (action_screenshot -> recents_clear_all, icon -> @null)")

# --- 2. Patch classes2.dex in-place for V11/V12 nav, clear-all, and zero-inset wins ---
dp = DexParser(entry_map["classes2.dex"])

m_set_bg = dp.methods["Landroid/view/View;->setBackgroundColor(I)V"]
m_get_id = dp.methods["Landroid/view/View;->getId()I"]
m_get_root = dp.methods["Landroid/widget/FrameLayout;->getRootView()Landroid/view/View;"]
m_find_view = dp.methods["Landroid/view/View;->findViewById(I)Landroid/view/View;"]
m_btn_clickable = dp.methods["Landroid/widget/Button;->setClickable(Z)V"]
m_dismiss_lambda = dp.methods[
    "Lcom/android/quickstep/views/RecentsView;->$r8$lambda$8xyHe4cRUMRlRycb-tDhY1rsDAo("
    "Lcom/android/quickstep/views/RecentsView;Landroid/view/View;)V"
]
m_update_scroll = dp.methods["Lcom/android/quickstep/views/RecentsView;->updateMinAndMaxScrollX()V"]

f_light_col = dp.fields["Lcom/android/launcher3/taskbar/StashedHandleView;->mStashedHandleLightColor:I"]
f_dark_col = dp.fields["Lcom/android/launcher3/taskbar/StashedHandleView;->mStashedHandleDarkColor:I"]
f_action_ss = dp.fields["Lcom/android/launcher3/R$id;->action_screenshot:I"]
f_overview_panel = dp.fields["Lcom/android/launcher3/R$id;->overview_panel:I"]
f_disallow_clear = dp.fields["Lcom/android/quickstep/views/RecentsView;->mDisallowScrollToClearAll:Z"]
t_recents_view = dp.type_to_idx["Lcom/android/quickstep/views/RecentsView;"]

# A1. TaskbarDragLayer.dispatchDraw(Canvas)V -> return-void (never draw gesture pill or 3 virtual buttons!)
coff = dp.code_offs["Lcom/android/launcher3/taskbar/TaskbarDragLayer;->dispatchDraw(Landroid/graphics/Canvas;)V"]
regs, ins, outs, tries, _, isz = struct.unpack_from("<HHHHII", dp.dex, coff)
assert tries == 0 and isz == 55
struct.pack_into("<HHHHII", dp.dex, coff, regs, ins, 0, 0, 0, isz)
struct.pack_into(f"<{isz}H", dp.dex, coff + 16, *([0x000E] + [0x0000] * (isz - 1)))
print("Patched TaskbarDragLayer.dispatchDraw -> return-void")

# A2. StashedHandleView.<init>(Context, AttributeSet, int, int)V -> transparent colors + setBackgroundColor(0)
coff = dp.code_offs["Lcom/android/launcher3/taskbar/StashedHandleView;-><init>(Landroid/content/Context;Landroid/util/AttributeSet;II)V"]
regs, ins, outs, tries, _, isz = struct.unpack_from("<HHHHII", dp.dex, coff)
assert tries == 0 and isz == 32
words = list(struct.unpack_from(f"<{isz}H", dp.dex, coff + 16))
assert words[0x0F] == 0x0260  # sget v2, taskbar_stashed_handle_light_color
rep = [
    0x0212,                          # const/4 v2, 0
    0x0259, f_light_col,             # iput v2, v0, mStashedHandleLightColor
    0x0259, f_dark_col,              # iput v2, v0, mStashedHandleDarkColor
    0x206E, m_set_bg, 0x0020,        # invoke-virtual {v0, v2}, View.setBackgroundColor(0)
    0x000E,                          # return-void
]
rep += [0x0000] * (17 - len(rep))
words[0x0F:0x20] = rep
struct.pack_into("<HHHHII", dp.dex, coff, regs, ins, outs, 0, 0, isz)
struct.pack_into(f"<{isz}H", dp.dex, coff + 16, *words)
print("Patched StashedHandleView.<init> -> #00000000")

# A3. StashedHandleView.updateHandleColor(ZZ)V -> setBackgroundColor(0)
coff = dp.code_offs["Lcom/android/launcher3/taskbar/StashedHandleView;->updateHandleColor(ZZ)V"]
regs, ins, outs, tries, _, isz = struct.unpack_from("<HHHHII", dp.dex, coff)
assert tries == 0 and isz == 70
insns = [
    0x0012,                          # const/4 v0, 0
    0x206E, m_set_bg, 0x0002,        # invoke-virtual {v2, v0}, View.setBackgroundColor(0)
    0x000E,                          # return-void
] + [0x0000] * (isz - 5)
struct.pack_into("<HHHHII", dp.dex, coff, regs, ins, 2, 0, 0, isz)
struct.pack_into(f"<{isz}H", dp.dex, coff + 16, *insns)
print("Patched StashedHandleView.updateHandleColor -> #00000000")

# A4. StashedHandleViewController.init(TaskbarControllers)V -> alpha 0f & skip initRegionSampler
coff = dp.code_offs["Lcom/android/launcher3/taskbar/StashedHandleViewController;->init(Lcom/android/launcher3/taskbar/TaskbarControllers;)V"]
regs, ins, outs, tries, _, isz = struct.unpack_from("<HHHHII", dp.dex, coff)
assert tries == 0 and isz == 193
words = list(struct.unpack_from(f"<{isz}H", dp.dex, coff + 16))
assert words[0x70] == 0x2101  # move v1, v2 (1.0f)
assert words[0x9D] == 0x106E  # invoke-virtual {v3}, initRegionSampler()V
words[0x70] = 0x0112          # const/4 v1, 0 (0.0f)
words[0x9D:0xA0] = [0x0000, 0x0000, 0x0000]
struct.pack_into("<HHHHII", dp.dex, coff, regs, ins, outs, 0, 0, isz)
struct.pack_into(f"<{isz}H", dp.dex, coff + 16, *words)
print("Patched StashedHandleViewController.init -> alpha=0f, no luma sampler")

# A5. NearestTouchFrame.onTouchEvent(MotionEvent)Z -> return false
coff = dp.code_offs["Lcom/android/launcher3/taskbar/navbutton/NearestTouchFrame;->onTouchEvent(Landroid/view/MotionEvent;)Z"]
regs, ins, outs, tries, _, isz = struct.unpack_from("<HHHHII", dp.dex, coff)
assert tries == 0 and isz == 115
struct.pack_into("<HHHHII", dp.dex, coff, regs, ins, 0, 0, 0, isz)
struct.pack_into(f"<{isz}H", dp.dex, coff + 16, *([0x0012, 0x000F] + [0x0000] * (isz - 2)))
print("Patched NearestTouchFrame.onTouchEvent -> return false")

# B1. OverviewActionsView.onClick(View)V -> @id/action_screenshot triggers RecentsView.dismissAllTasks!
coff = dp.code_offs["Lcom/android/quickstep/views/OverviewActionsView;->onClick(Landroid/view/View;)V"]
regs, ins, outs, tries, _, isz = struct.unpack_from("<HHHHII", dp.dex, coff)
assert tries == 0 and isz == 39 and ins == 2
onclick_insns = [
    0x106E, m_get_id, 0x0003,        # 0000: invoke-virtual {v3}, View.getId()I
    0x000A,                          # 0003: move-result v0
    0x0160, f_action_ss,             # 0004: sget v1, R$id.action_screenshot
    0x1033, 0x0015,                  # 0006: if-ne v0, v1, +0x15 -> 001b (return-void)
    0x106E, m_get_root, 0x0002,      # 0008: invoke-virtual {v2}, FrameLayout.getRootView()View
    0x010C,                          # 000b: move-result-object v1
    0x0060, f_overview_panel,        # 000c: sget v0, R$id.overview_panel
    0x206E, m_find_view, 0x0001,     # 000e: invoke-virtual {v1, v0}, View.findViewById(I)View
    0x000C,                          # 0011: move-result-object v0
    0x0120, t_recents_view,          # 0012: instance-of v1, v0, RecentsView
    0x0138, 0x0007,                  # 0014: if-eqz v1, +0x07 -> 001b (return-void)
    0x001F, t_recents_view,          # 0016: check-cast v0, RecentsView
    0x2071, m_dismiss_lambda, 0x0030,# 0018: invoke-static {v0, v3}, RecentsView.$r8$lambda$...(RecentsView, View)V
    0x000E,                          # 001b: return-void
]
assert len(onclick_insns) == 28
onclick_insns += [0x0000] * (isz - len(onclick_insns))
struct.pack_into("<HHHHII", dp.dex, coff, 4, 2, 2, 0, 0, isz)
struct.pack_into(f"<{isz}H", dp.dex, coff + 16, *onclick_insns)
print("Patched OverviewActionsView.onClick -> RecentsView.dismissAllTasks")

# B2. OverviewActionsView.updateDisabledFlags(IZ)V -> always enabled (even on FLAG_SECURE / scrolling cards)
coff = dp.code_offs["Lcom/android/quickstep/views/OverviewActionsView;->updateDisabledFlags(IZ)V"]
regs, ins, outs, tries, _, isz = struct.unpack_from("<HHHHII", dp.dex, coff)
assert tries == 0 and isz == 25
words = list(struct.unpack_from(f"<{isz}H", dp.dex, coff + 16))
assert words[0x14] == 0x0212  # const/4 v2, 0
words[0x14] = 0x1212          # const/4 v2, 1
struct.pack_into("<HHHHII", dp.dex, coff, regs, ins, outs, 0, 0, isz)
struct.pack_into(f"<{isz}H", dp.dex, coff + 16, *words)
print("Patched OverviewActionsView.updateDisabledFlags -> always enabled")

# B3. OverviewActionsView.updateActionButtonsVisibility()V -> always show single-task bar (even on split pairs)
coff = dp.code_offs["Lcom/android/quickstep/views/OverviewActionsView;->updateActionButtonsVisibility()V"]
regs, ins, outs, tries, _, isz = struct.unpack_from("<HHHHII", dp.dex, coff)
assert tries == 0 and isz == 95
words = list(struct.unpack_from(f"<{isz}H", dp.dex, coff + 16))
assert words[0x05] == 0x6155  # iget-boolean v1, v6, mIsGroupedTask
words[0x05] = 0x0112          # const/4 v1, 0
words[0x06] = 0x0000          # nop
struct.pack_into("<HHHHII", dp.dex, coff, regs, ins, outs, 0, 0, isz)
struct.pack_into(f"<{isz}H", dp.dex, coff + 16, *words)
print("Patched OverviewActionsView.updateActionButtonsVisibility -> always visible")

# B4. ClearAllButton.draw(Canvas)V -> return-void (never draw leftmost Clear All button!)
coff = dp.code_offs["Lcom/android/quickstep/views/ClearAllButton;->draw(Landroid/graphics/Canvas;)V"]
regs, ins, outs, tries, _, isz = struct.unpack_from("<HHHHII", dp.dex, coff)
assert tries == 0 and isz == 14
struct.pack_into("<HHHHII", dp.dex, coff, regs, ins, 0, 0, 0, isz)
struct.pack_into(f"<{isz}H", dp.dex, coff + 16, *([0x000E] + [0x0000] * (isz - 1)))
print("Patched ClearAllButton.draw -> return-void")

# B5a. RecentsView.<init>(Context, AttributeSet, int)V -> mDisallowScrollToClearAll = true & mClearAllButton.setClickable(false)
coff = dp.code_offs["Lcom/android/quickstep/views/RecentsView;-><init>(Landroid/content/Context;Landroid/util/AttributeSet;I)V"]
regs, ins, outs, tries, _, isz = struct.unpack_from("<HHHHII", dp.dex, coff)
assert tries == 0 and isz == 546
words = list(struct.unpack_from(f"<{isz}H", dp.dex, coff + 16))
assert words[0x14D] == 0x0222  # new-instance v2, RecentsView$$ExternalSyntheticLambda15
assert words[0x152] == 0x206E  # invoke-virtual {v1, v2}, Button.setOnClickListener
rv_init_rep = [
    0x1212,                          # 014d: const/4 v2, 1
    0xC25C, f_disallow_clear,        # 014e: iput-boolean v2, v12, mDisallowScrollToClearAll
    0x206E, m_btn_clickable, 0x00F1, # 0150: invoke-virtual {v1, v15}, Button.setClickable(false)
    0x0000, 0x0000,                  # 0153..0154: nop, nop
]
assert len(rv_init_rep) == 8
words[0x14D:0x155] = rv_init_rep
struct.pack_into("<HHHHII", dp.dex, coff, regs, ins, outs, 0, 0, isz)
struct.pack_into(f"<{isz}H", dp.dex, coff + 16, *words)
print("Patched RecentsView.<init> -> mDisallowScrollToClearAll=true, mClearAllButton unclickable")

# B5b. RecentsView.setDisallowScrollToClearAll(Z)V -> always force true!
coff = dp.code_offs["Lcom/android/quickstep/views/RecentsView;->setDisallowScrollToClearAll(Z)V"]
regs, ins, outs, tries, _, isz = struct.unpack_from("<HHHHII", dp.dex, coff)
assert tries == 0 and isz == 10
set_disallow_insns = [
    0x1012,                          # 0000: const/4 v0, 1
    0x105C, f_disallow_clear,        # 0001: iput-boolean v0, v1, mDisallowScrollToClearAll
    0x106E, m_update_scroll, 0x0001, # 0003: invoke-virtual {v1}, RecentsView.updateMinAndMaxScrollX()V
    0x000E,                          # 0006: return-void
    0x0000, 0x0000, 0x0000,          # 0007..0009: nop*3
]
assert len(set_disallow_insns) == 10
struct.pack_into("<HHHHII", dp.dex, coff, regs, ins, 1, 0, 0, isz)
struct.pack_into(f"<{isz}H", dp.dex, coff + 16, *set_disallow_insns)
print("Patched RecentsView.setDisallowScrollToClearAll -> always true")

# B6. TaskbarStashController.getContentHeightToReportToApps()I -> return 0
# Removes bottom navigationBars inset (36px) reported to apps (AntennaPod, Neriplayer, etc.)
# while keeping mandatorySystemGestures (32dp/48px) and back gestures (30dp/45px) 100% intact!
coff = dp.code_offs["Lcom/android/launcher3/taskbar/TaskbarStashController;->getContentHeightToReportToApps()I"]
regs, ins, outs, tries, _, isz = struct.unpack_from("<HHHHII", dp.dex, coff)
assert tries == 0 and isz >= 2
struct.pack_into("<HHHHII", dp.dex, coff, regs, ins, 0, 0, 0, isz)
struct.pack_into(f"<{isz}H", dp.dex, coff + 16, *([0x0012, 0x000F] + [0x0000] * (isz - 2)))
print("Patched TaskbarStashController.getContentHeightToReportToApps -> return 0 (zero bottom inset)")

mid_dex2 = dp.finalize()

os.makedirs(os.path.dirname(os.path.abspath(OUT_APK)), exist_ok=True)
with tempfile.TemporaryDirectory() as td:
    # --- 3. Compile RecentsThemeHelper & merge into classes2.dex via d8 ---
    src_dir = os.path.join(td, "src/com/jellystar/recents")
    cls_dir = os.path.join(td, "cls")
    d8_out = os.path.join(td, "d8_out")
    os.makedirs(src_dir, exist_ok=True)
    os.makedirs(cls_dir, exist_ok=True)
    os.makedirs(d8_out, exist_ok=True)

    helper_java = os.path.join(src_dir, "RecentsThemeHelper.java")
    with open(helper_java, "w", encoding="utf-8") as f:
        f.write(RECENTS_THEME_HELPER_JAVA)

    subprocess.check_call([JAVAC, "--release", "11", "-Xlint:all", "-cp", ANDROID_JAR, "-d", cls_dir, helper_java])

    mid_dex_path = os.path.join(td, "mid_classes2.dex")
    with open(mid_dex_path, "wb") as f:
        f.write(mid_dex2)

    helper_pkg_dir = os.path.join(cls_dir, "com/jellystar/recents")
    helper_classes = sorted(
        os.path.join(helper_pkg_dir, fn)
        for fn in os.listdir(helper_pkg_dir)
        if fn.endswith(".class")
    )
    assert len(helper_classes) >= 3, f"Expected RecentsThemeHelper + inner classes, got {helper_classes}"
    d8_env = os.environ.copy()
    d8_env["PATH"] = os.path.dirname(JAVA) + ":" + d8_env.get("PATH", "")
    subprocess.check_call([
        D8, "--release", "--min-api", "34",
        "--lib", ANDROID_JAR,
        "--output", d8_out,
        mid_dex_path,
        *helper_classes,
    ], env=d8_env)
    assert not os.path.exists(os.path.join(d8_out, "classes2.dex")), "Unexpected dex overflow from d8 merge"

    with open(os.path.join(d8_out, "classes.dex"), "rb") as f:
        dp2 = DexParser(f.read())

    # --- 4. Patch RecentsState.getScrimColor & OverviewState.getWorkspaceScrimColor ---
    t_scrim_colors = dp2.type_to_idx["Lcom/android/launcher3/views/ScrimColors;"]
    m_scrim_init = dp2.methods["Lcom/android/launcher3/views/ScrimColors;-><init>(II)V"]
    m_has_flag = dp2.methods["Lcom/android/quickstep/fallback/RecentsState;->hasFlag(I)Z"]
    f_flag_scrim = dp2.fields["Lcom/android/quickstep/fallback/RecentsState;->FLAG_SCRIM:I"]
    f_overview_scrim_attr = dp2.fields["Lcom/android/launcher3/R$attr;->overviewScrimColor:I"]
    m_helper_scrim = dp2.methods["Lcom/jellystar/recents/RecentsThemeHelper;->getScrimBgColor(Landroid/content/Context;ZI)I"]
    m_helper_attr = dp2.methods["Lcom/jellystar/recents/RecentsThemeHelper;->getAttrOrCustomBg(Landroid/content/Context;I)I"]

    # C1. RecentsState.getScrimColor(Context)ScrimColors -> honor FLAG_SCRIM + read Settings.Global jellystar_recents_bg
    coff = dp2.code_offs["Lcom/android/quickstep/fallback/RecentsState;->getScrimColor(Landroid/content/Context;)Lcom/android/launcher3/views/ScrimColors;"]
    regs, ins, outs, tries, _, isz = struct.unpack_from("<HHHHII", dp2.dex, coff)
    assert tries == 0 and isz >= 19 and regs == 4 and ins == 2
    recents_scrim_insns = [
        0x0022, t_scrim_colors,          # 0000: new-instance v0, ScrimColors
        0x0160, f_flag_scrim,            # 0002: sget v1, RecentsState.FLAG_SCRIM
        0x206E, m_has_flag, 0x0012,      # 0004: invoke-virtual {v2, v1}, RecentsState.hasFlag(I)Z
        0x010A,                          # 0007: move-result v1
        0x0260, f_overview_scrim_attr,   # 0008: sget v2, R$attr.overviewScrimColor
        0x3071, m_helper_scrim, 0x0213,  # 000a: invoke-static {v3, v1, v2}, RecentsThemeHelper.getScrimBgColor(Context, Z, I)I
        0x020A,                          # 000d: move-result v2
        0x0112,                          # 000e: const/4 v1, 0
        0x3070, m_scrim_init, 0x0120,    # 000f: invoke-direct {v0, v2, v1}, ScrimColors.<init>(II)V
        0x0011,                          # 0012: return-object v0
    ]
    assert len(recents_scrim_insns) == 19
    recents_scrim_insns += [0x0000] * (isz - len(recents_scrim_insns))
    struct.pack_into("<HHHHII", dp2.dex, coff, regs, ins, max(outs, 3), 0, 0, isz)
    struct.pack_into(f"<{isz}H", dp2.dex, coff + 16, *recents_scrim_insns)
    print("Patched RecentsState.getScrimColor -> Settings.Global jellystar_recents_bg")

    # C2. OverviewState.getWorkspaceScrimColor(Launcher)ScrimColors -> read Settings.Global jellystar_recents_bg
    coff = dp2.code_offs["Lcom/android/launcher3/uioverrides/states/OverviewState;->getWorkspaceScrimColor(Lcom/android/launcher3/Launcher;)Lcom/android/launcher3/views/ScrimColors;"]
    regs, ins, outs, tries, _, isz = struct.unpack_from("<HHHHII", dp2.dex, coff)
    assert tries == 0 and isz >= 13 and regs == 3 and ins == 2
    overview_scrim_insns = [
        0x0060, f_overview_scrim_attr,   # 0000: sget v0, R$attr.overviewScrimColor
        0x2071, m_helper_attr, 0x0002,   # 0002: invoke-static {v2, v0}, RecentsThemeHelper.getAttrOrCustomBg(Context, I)I
        0x020A,                          # 0005: move-result v2
        0x0122, t_scrim_colors,          # 0006: new-instance v1, ScrimColors
        0x0012,                          # 0008: const/4 v0, 0
        0x3070, m_scrim_init, 0x0021,    # 0009: invoke-direct {v1, v2, v0}, ScrimColors.<init>(II)V
        0x0111,                          # 000c: return-object v1
    ]
    assert len(overview_scrim_insns) == 13
    overview_scrim_insns += [0x0000] * (isz - len(overview_scrim_insns))
    struct.pack_into("<HHHHII", dp2.dex, coff, regs, ins, max(outs, 3), 0, 0, isz)
    struct.pack_into(f"<{isz}H", dp2.dex, coff + 16, *overview_scrim_insns)
    print("Patched OverviewState.getWorkspaceScrimColor -> Settings.Global jellystar_recents_bg")

    # D. V12.13: Unify Quickstep multitasking / swipe-up / Recents / edge-back haptics
    # via Settings.Global "jellystar_cap_haptic_ms" (0/15/24/36ms, default 24ms).
    f_vw_vibrator = dp2.fields["Lcom/android/launcher3/util/VibratorWrapper;->mVibrator:Landroid/os/Vibrator;"]
    f_vw_attrs = dp2.fields["Lcom/android/launcher3/util/VibratorWrapper;->VIBRATION_ATTRS:Landroid/media/AudioAttributes;"]
    f_vw_haptic_enabled = dp2.fields["Lcom/android/launcher3/util/VibratorWrapper;->mIsHapticFeedbackEnabled:Z"]
    m_vibrate_audio = dp2.methods[
        "Lcom/jellystar/recents/RecentsThemeHelper;->vibrateWithTier("
        "Landroid/os/Vibrator;Landroid/os/VibrationEffect;Landroid/media/AudioAttributes;)V"
    ]
    m_vibrate_vattr = dp2.methods[
        "Lcom/jellystar/recents/RecentsThemeHelper;->vibrateWithTier("
        "Landroid/os/Vibrator;Landroid/os/VibrationEffect;Landroid/os/VibrationAttributes;)V"
    ]

    # D1. VibratorWrapper.vibrate(VibrationEffect)V -> drop mIsHapticFeedbackEnabled gate (keep mHasVibrator)
    for vw_sig in [
        "Lcom/android/launcher3/util/VibratorWrapper;->vibrate(Landroid/os/VibrationEffect;)V",
        "Lcom/android/launcher3/util/VibratorWrapper;->vibrate(IFLandroid/os/VibrationEffect;)V",
    ]:
        coff = dp2.code_offs[vw_sig]
        regs, ins, outs, tries, _, isz = struct.unpack_from("<HHHHII", dp2.dex, coff)
        assert tries == 0 and isz >= 8
        words = list(struct.unpack_from(f"<{isz}H", dp2.dex, coff + 16))
        assert words[0x04] == 0x2055 and words[0x05] == f_vw_haptic_enabled and words[0x06] == 0x0038
        words[0x04:0x08] = [0x0000, 0x0000, 0x0000, 0x0000]
        struct.pack_into(f"<{isz}H", dp2.dex, coff + 16, *words)
        print(f"Patched {vw_sig} -> delegate gating to jellystar_cap_haptic_ms")

    # D2. VibratorWrapper.lambda$vibrate$1(VibrationEffect)V -> RecentsThemeHelper.vibrateWithTier(AudioAttributes)
    coff = dp2.code_offs["Lcom/android/launcher3/util/VibratorWrapper;->lambda$vibrate$1(Landroid/os/VibrationEffect;)V"]
    regs, ins, outs, tries, _, isz = struct.unpack_from("<HHHHII", dp2.dex, coff)
    assert tries == 0 and regs == 3 and ins == 2 and isz == 8
    vw_l1_insns = [
        0x1154, f_vw_vibrator,           # 0000: iget-object v1, v1, VibratorWrapper.mVibrator
        0x0062, f_vw_attrs,              # 0002: sget-object v0, VibratorWrapper.VIBRATION_ATTRS
        0x3071, m_vibrate_audio, 0x0021, # 0004: invoke-static {v1, v2, v0}, RecentsThemeHelper.vibrateWithTier(...)
        0x000E,                          # 0007: return-void
    ]
    assert len(vw_l1_insns) == 8
    struct.pack_into("<HHHHII", dp2.dex, coff, regs, ins, max(outs, 3), 0, 0, isz)
    struct.pack_into(f"<{isz}H", dp2.dex, coff + 16, *vw_l1_insns)
    print("Patched VibratorWrapper.lambda$vibrate$1 -> RecentsThemeHelper.vibrateWithTier")

    # D3. VibratorWrapper.lambda$vibrate$2(IFVibrationEffect)V -> RecentsThemeHelper.vibrateWithTier(AudioAttributes)
    coff = dp2.code_offs["Lcom/android/launcher3/util/VibratorWrapper;->lambda$vibrate$2(IFLandroid/os/VibrationEffect;)V"]
    regs, ins, outs, tries, _, isz = struct.unpack_from("<HHHHII", dp2.dex, coff)
    assert tries == 0 and regs == 6 and ins == 4 and isz == 42
    vw_l2_insns = [
        0x2054, f_vw_vibrator,           # 0000: iget-object v0, v2, VibratorWrapper.mVibrator
        0x0162, f_vw_attrs,              # 0002: sget-object v1, VibratorWrapper.VIBRATION_ATTRS
        0x3071, m_vibrate_audio, 0x0150, # 0004: invoke-static {v0, v5, v1}, RecentsThemeHelper.vibrateWithTier(...)
        0x000E,                          # 0007: return-void
    ] + [0x0000] * (isz - 8)
    assert len(vw_l2_insns) == isz
    struct.pack_into("<HHHHII", dp2.dex, coff, regs, ins, max(outs, 3), 0, 0, isz)
    struct.pack_into(f"<{isz}H", dp2.dex, coff + 16, *vw_l2_insns)
    print("Patched VibratorWrapper.lambda$vibrate$2 -> RecentsThemeHelper.vibrateWithTier")

    # D4. MSDLPlayerImpl$playData$1.run()V -> RecentsThemeHelper.vibrateWithTier(VibrationAttributes)
    # Covers AbsSwipeUpHandler.performHapticFeedback() (SWIPE_THRESHOLD_INDICATOR),
    # TaskViewDismissTouchController, RecentsDismissUtils, and IconAppChipView.
    coff = dp2.code_offs["Lcom/google/android/msdl/domain/MSDLPlayerImpl$playData$1;->run()V"]
    regs, ins, outs, tries, _, isz = struct.unpack_from("<HHHHII", dp2.dex, coff)
    assert tries == 0 and regs == 3 and ins == 1 and isz == 14
    words = list(struct.unpack_from(f"<{isz}H", dp2.dex, coff + 16))
    m_vib_vattr = dp2.methods["Landroid/os/Vibrator;->vibrate(Landroid/os/VibrationEffect;Landroid/os/VibrationAttributes;)V"]
    assert words[0x0A] == 0x306E and words[0x0B] == m_vib_vattr and words[0x0C] == 0x0210
    words[0x0A:0x0D] = [0x3071, m_vibrate_vattr, 0x0210]
    struct.pack_into("<HHHHII", dp2.dex, coff, regs, ins, max(outs, 3), 0, 0, isz)
    struct.pack_into(f"<{isz}H", dp2.dex, coff + 16, *words)
    print("Patched MSDLPlayerImpl$playData$1.run -> RecentsThemeHelper.vibrateWithTier")

    patched_dex2 = dp2.finalize()

    dex2_tmp = os.path.join(td, "classes2.dex")
    with open(dex2_tmp, "wb") as f:
        f.write(patched_dex2)
    subprocess.check_call([DEXDUMP, "-c", dex2_tmp], stdout=subprocess.DEVNULL)
    dump2 = subprocess.check_output([DEXDUMP, "-d", dex2_tmp], text=True, errors="ignore")
    for check_str in [
        "com.android.quickstep.views.OverviewActionsView.onClick:",
        "com.android.quickstep.views.RecentsView.setDisallowScrollToClearAll:",
        "com.android.quickstep.fallback.RecentsState.getScrimColor:",
        "com.android.launcher3.uioverrides.states.OverviewState.getWorkspaceScrimColor:",
        "com.jellystar.recents.RecentsThemeHelper.getScrimBgColor:",
        "com.android.launcher3.util.VibratorWrapper.lambda$vibrate$1:",
        "com.android.launcher3.util.VibratorWrapper.lambda$vibrate$2:",
        "com.google.android.msdl.domain.MSDLPlayerImpl$playData$1.run:",
        "com.jellystar.recents.RecentsThemeHelper.vibrateWithTier:",
    ]:
        p = dump2.find(check_str)
        assert p != -1, f"Missing {check_str} in final classes2.dex"
        nm = dump2.find("      catches", p)
        print(f"=== Verified dexdump: {check_str} ===")
        print(dump2[p:nm])

    unaligned = os.path.join(td, "unaligned.apk")
    aligned = os.path.join(td, "aligned.apk")
    with zipfile.ZipFile(unaligned, "w") as zout:
        for info, data in orig_entries:
            fn = info.filename
            if fn.startswith("META-INF/") and (fn.endswith(".SF") or fn.endswith(".RSA") or fn.endswith(".DSA") or fn.endswith(".EC") or fn == "META-INF/MANIFEST.MF"):
                continue
            zi = zipfile.ZipInfo(filename=fn, date_time=info.date_time)
            if fn == "resources.arsc" or fn.endswith(".so"):
                zi.compress_type = zipfile.ZIP_STORED
            else:
                zi.compress_type = info.compress_type
            zi.external_attr = info.external_attr
            if fn == "classes2.dex":
                payload = patched_dex2
            elif fn == "res/layout/overview_actions_container.xml":
                payload = patched_axml
            else:
                payload = data
            zout.writestr(zi, payload)

    subprocess.check_call([ZIPALIGN, "-p", "-f", "4", unaligned, aligned])
    subprocess.check_call([
        JAVA, "-jar", APKSIGNER, "sign",
        "--ks", KEYSTORE,
        "--ks-key-alias", ARGS.ks_alias,
        "--ks-pass", f"pass:{ARGS.ks_pass}",
        "--key-pass", f"pass:{ARGS.ks_pass}",
        "--out", OUT_APK,
        aligned,
    ])
    subprocess.check_call([JAVA, "-jar", APKSIGNER, "verify", "--print-certs", OUT_APK])
    print("=== Verified aapt2 xmltree of patched overview_actions_container.xml ===")
    print(subprocess.check_output([AAPT2, "dump", "xmltree", OUT_APK, "--file", "res/layout/overview_actions_container.xml"], text=True))

print("Successfully built patched Launcher3QuickStep.apk ->", OUT_APK, os.path.getsize(OUT_APK), "bytes")
