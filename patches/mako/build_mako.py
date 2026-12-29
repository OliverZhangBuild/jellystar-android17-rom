#!/usr/bin/env python3
import glob
import hashlib
import os
import re
import shutil
import struct
import subprocess
import tomllib
import zipfile
import zlib

WORK = os.environ.get("WORK_DIR", ".") + "/mako_patch"
SRC_APK = os.environ.get("WORK_DIR", ".") + "/pulled/Mako.apk"
OUT_APK = os.environ.get("WORK_DIR", ".") + "/build/patched_files/Mako.apk"

JAVAC = "/usr/lib/jvm/java-27-openjdk/bin/javac"
JAVA = "/usr/lib/jvm/java-27-openjdk/bin/java"
D8_JAR = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/build-tools/36.0.0/lib/d8.jar"
APKSIGNER_JAR = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/build-tools/36.0.0/lib/apksigner.jar"
AAPT2 = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/build-tools/36.0.0/aapt2"
DEXDUMP = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/build-tools/36.0.0/dexdump"
ZIPALIGN = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/build-tools/36.0.0/zipalign"
ANDROID_JAR = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/platforms/android-34/android.jar"
KEYSTORE = os.environ.get("WORK_DIR", ".") + "/lights_app/release.jks"

os.makedirs(WORK, exist_ok=True)
src_dir = os.path.join(WORK, "src")
cls_dir = os.path.join(WORK, "classes")
d8_dir = os.path.join(WORK, "d8_out")
for d in [src_dir, cls_dir, d8_dir]:
    if os.path.exists(d):
        shutil.rmtree(d)
    os.makedirs(d, exist_ok=True)


def hex_to_rgb(h: str):
    h = h.strip().lstrip("#")
    if len(h) == 8:
        h = h[2:]
    return int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16)


def rgb_to_argb(r: int, g: int, b: int) -> int:
    r = max(0, min(255, int(round(r))))
    g = max(0, min(255, int(round(g))))
    b = max(0, min(255, int(round(b))))
    val = (0xFF << 24) | (r << 16) | (g << 8) | b
    if val >= 0x80000000:
        val -= 0x100000000
    return val


def blend(c1, c2, t: float):
    return (
        c1[0] + (c2[0] - c1[0]) * t,
        c1[1] + (c2[1] - c1[1]) * t,
        c1[2] + (c2[2] - c1[2]) * t,
    )


def lum(c):
    return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]


# 1. Collect all existing colors in Mako (from resources + Lfz.<clinit>) so Lcz.d never collides!
used_colors = set()
res_out = subprocess.check_output([AAPT2, "dump", "resources", SRC_APK], text=True, errors="replace")
for m in re.finditer(r"#([0-9a-fA-F]{6,8})\b", res_out):
    hx = m.group(1)
    if len(hx) == 6:
        r, g, b = int(hx[0:2], 16), int(hx[2:4], 16), int(hx[4:6], 16)
        used_colors.add(rgb_to_argb(r, g, b))
    elif len(hx) == 8:
        v = int(hx, 16)
        if v >= 0x80000000:
            v -= 0x100000000
        used_colors.add(v)

dex_txt = open("/tmp/mako_theme_full.txt", encoding="utf-8", errors="replace").read()
fz_sec = dex_txt[:dex_txt.find("CLASS: Lcz;")]
for m in re.finditer(r"// #([0-9a-fA-F]{4,8})\b", fz_sec):
    hx = m.group(1)
    if len(hx) == 8:
        v = int(hx, 16)
        if v >= 0x80000000:
            v -= 0x100000000
        used_colors.add(v)
# Also add special const/4 and const/16 colors in mono_dark/mono_light
for special in [-1, -2, -5, -6, -7, -257, -1025, -1286, -1543, -10496, -18324, -24988,
                -16711680, -16646144, -16580608, -16515072]:
    used_colors.add(special)

print(f"Collected {len(used_colors)} reserved Mako ARGB ints")


def alloc_unique_color(rgb):
    r0, g0, b0 = max(0, min(255, int(round(rgb[0])))), max(0, min(255, int(round(rgb[1])))), max(0, min(255, int(round(rgb[2]))))
    for radius in range(0, 12):
        for db in range(-radius, radius + 1):
            for dg in range(-radius, radius + 1):
                for dr in range(-radius, radius + 1):
                    if max(abs(dr), abs(dg), abs(db)) != radius:
                        continue
                    nr, ng, nb = r0 + dr, g0 + dg, b0 + db
                    if 0 <= nr <= 255 and 0 <= ng <= 255 and 0 <= nb <= 255:
                        val = rgb_to_argb(nr, ng, nb)
                        if val not in used_colors:
                            used_colors.add(val)
                            return val
    raise RuntimeError(f"Could not allocate unique color near {rgb}")


def build_23_slots(d: dict):
    mode = d.get("mode", "dark")
    bg = hex_to_rgb(d["background"])
    fg = hex_to_rgb(d.get("bright_foreground") or d["foreground"])
    fg_base = hex_to_rgb(d["foreground"])
    accent = hex_to_rgb(d.get("accent") or d.get("blue") or d["foreground"])

    dark_bg = hex_to_rgb(d["dark_background"]) if "dark_background" in d else (
        blend(bg, (0, 0, 0), 0.25) if mode == "dark" else blend(bg, (0, 0, 0), 0.06)
    )
    darker_bg = hex_to_rgb(d["darker_background"]) if "darker_background" in d else (
        blend(bg, (0, 0, 0), 0.45) if mode == "dark" else blend(bg, (0, 0, 0), 0.12)
    )
    lighter_bg = hex_to_rgb(d["lighter_background"]) if "lighter_background" in d else blend(bg, fg, 0.09)
    if abs(lum(lighter_bg) - lum(bg)) < 6:
        lighter_bg = blend(bg, fg, 0.09)

    sel_bg = hex_to_rgb(d["selection"]) if "selection" in d else blend(bg, fg, 0.16)
    if abs(lum(sel_bg) - lum(lighter_bg)) < 5:
        sel_bg = blend(bg, fg, 0.17)
    bg4 = blend(bg, fg, 0.24)

    muted = hex_to_rgb(d.get("dark_foreground") or d.get("muted") or "#777777")
    if abs(lum(muted) - lum(bg)) < 38:
        muted = blend(bg, fg, 0.46)

    red = hex_to_rgb(d.get("red") or d.get("bright_red") or "#e06c75")
    yellow = hex_to_rgb(d.get("yellow") or d.get("bright_yellow") or "#e5c07b")
    orange = hex_to_rgb(d["orange"]) if "orange" in d else blend(yellow, red, 0.45)
    green = hex_to_rgb(d.get("green") or d.get("bright_green") or d.get("accent"))
    cyan = hex_to_rgb(d.get("cyan") or d.get("bright_cyan") or d.get("accent"))
    blue = hex_to_rgb(d.get("blue") or d.get("accent"))
    magenta = hex_to_rgb(d.get("magenta") or d.get("bright_magenta") or d.get("accent"))
    b_cyan = hex_to_rgb(d.get("bright_cyan") or d.get("cyan") or d.get("accent"))

    clock = hex_to_rgb(d["icon_mark"]) if "icon_mark" in d else accent
    btn1 = accent
    btn1_sel = blend(btn1, (255, 255, 255) if mode == "dark" else (0, 0, 0), 0.26)
    btn2 = cyan
    header = accent
    icon = fg_base
    media_bg = blend(lighter_bg, cyan, 0.55)
    prog = blend(sel_bg, accent, 0.50)
    prog_rest = blend(lighter_bg, green, 0.42)
    sugg = b_cyan

    raw23 = [
        clock,      # 0  a: clock
        fg,         # 1  b: foreground
        bg,         # 2  c: bg_1
        lighter_bg, # 3  d: bg_2
        sel_bg,     # 4  e: bg_3
        bg4,        # 5  f: bg_4
        darker_bg,  # 6  g: bg_display
        green,      # 7  h: accent_1 (checked radio/toggle active)
        yellow,     # 8  i: accent_2
        orange,     # 9  j: accent_3
        b_cyan,     # 10 k: accent_4
        muted,      # 11 l: disabled (unchecked radio/muted text)
        dark_bg,    # 12 m: input
        btn1,       # 13 n: button_1
        btn1_sel,   # 14 o: button_1_selected
        btn2,       # 15 p: button_2
        red,        # 16 q: danger
        header,     # 17 r: collapsible_header
        icon,       # 18 s: icon
        media_bg,   # 19 t: media_background
        prog,       # 20 u: progress
        prog_rest,  # 21 v: progress_rest
        sugg,       # 22 w: suggestion
    ]
    return [alloc_unique_color(c) for c in raw23]


# 2. Load all Omarchy themes (skipping 3 already built into Mako: tokyo-night, catppuccin, catppuccin-latte)
OMARCHY_SKIP = {"tokyo-night", "catppuccin", "catppuccin-latte"}
OMARCHY_LABELS = {
    "anduril-bluechip": ("anduril_bluechip", "Anduril Bluechip"),
    "ethereal": ("ethereal", "Ethereal"),
    "everforest": ("everforest", "Everforest"),
    "flexoki-light": ("flexoki_light", "Flexoki Light"),
    "gruvbox": ("gruvbox", "Gruvbox"),
    "hackerman": ("hackerman", "Hackerman"),
    "jade-horse": ("jade_horse", "Jade Horse"),
    "kanagawa": ("kanagawa", "Kanagawa"),
    "last-horizon": ("last_horizon", "Last Horizon"),
    "lumon": ("lumon", "Lumon"),
    "lupine": ("lupine", "Lupine"),
    "matte-black": ("matte_black", "Matte Black"),
    "miasma": ("miasma", "Miasma"),
    "nord": ("nord", "Nord"),
    "retro-82": ("retro_82", "Retro 82"),
    "ristretto": ("ristretto", "Ristretto"),
    "rose-pine": ("rose_pine_dawn", "Rosé Pine Dawn"),
    "solitude": ("solitude", "Solitude"),
    "starship": ("starship", "Starship"),
    "vantablack": ("vantablack", "Vantablack"),
    "white": ("omarchy_white", "Omarchy White"),
}

omarchy_raw = {}
for p in sorted(glob.glob("/usr/share/omarchy/themes/*/colors.toml")):
    folder = os.path.basename(os.path.dirname(p))
    if folder in OMARCHY_SKIP:
        continue
    with open(p, "rb") as f:
        omarchy_raw[folder] = tomllib.load(f)

OPEN_SOURCE_THEMES = [
    ("catppuccin_macchiato", "Catppuccin Macchiato", {
        "mode": "dark", "icon_mark": "#c6a0f6", "accent": "#8aadf4",
        "background": "#24273a", "dark_background": "#1e2030", "darker_background": "#181926",
        "lighter_background": "#363a4f", "selection": "#494d64", "muted": "#5b6078",
        "foreground": "#cad3f5", "dark_foreground": "#6e738d", "bright_foreground": "#cad3f5",
        "red": "#ed8796", "yellow": "#eed49f", "orange": "#f5a97f", "green": "#a6da95",
        "cyan": "#8bd5ca", "blue": "#8aadf4", "magenta": "#f5bde6", "bright_cyan": "#91d7e3",
    }),
    ("catppuccin_frappe", "Catppuccin Frappé", {
        "mode": "dark", "icon_mark": "#ca9ee6", "accent": "#8caaee",
        "background": "#303446", "dark_background": "#292c3c", "darker_background": "#232634",
        "lighter_background": "#414559", "selection": "#51576d", "muted": "#626880",
        "foreground": "#c6d0f5", "dark_foreground": "#737994", "bright_foreground": "#c6d0f5",
        "red": "#e78284", "yellow": "#e5c890", "orange": "#ef9f76", "green": "#a6d189",
        "cyan": "#81c8be", "blue": "#8caaee", "magenta": "#f4b8e4", "bright_cyan": "#99d1db",
    }),
    ("tokyo_night_storm", "Tokyo Night Storm", {
        "mode": "dark", "accent": "#7aa2f7",
        "background": "#24283b", "dark_background": "#1f2335", "darker_background": "#1a1e2e",
        "lighter_background": "#292e42", "selection": "#3b4261", "muted": "#565f89",
        "foreground": "#c0caf5", "dark_foreground": "#565f89", "bright_foreground": "#c0caf5",
        "red": "#f7768e", "yellow": "#e0af68", "orange": "#ff9e64", "green": "#9ece6a",
        "cyan": "#7dcfff", "blue": "#7aa2f7", "magenta": "#bb9af7", "bright_cyan": "#73daca",
    }),
    ("rose_pine", "Rosé Pine", {
        "mode": "dark", "icon_mark": "#ebbcba", "accent": "#c4a7e7",
        "background": "#191724", "dark_background": "#1f1d2e", "darker_background": "#13111c",
        "lighter_background": "#26233a", "selection": "#403d52", "muted": "#6e6a86",
        "foreground": "#e0def4", "dark_foreground": "#6e6a86", "bright_foreground": "#e0def4",
        "red": "#eb6f92", "yellow": "#f6c177", "orange": "#ebbcba", "green": "#31748f",
        "cyan": "#9ccfd8", "blue": "#31748f", "magenta": "#c4a7e7", "bright_cyan": "#9ccfd8",
    }),
    ("rose_pine_moon", "Rosé Pine Moon", {
        "mode": "dark", "icon_mark": "#ea9a97", "accent": "#c4a7e7",
        "background": "#232136", "dark_background": "#2a273f", "darker_background": "#191726",
        "lighter_background": "#393552", "selection": "#44415a", "muted": "#6e6a86",
        "foreground": "#e0def4", "dark_foreground": "#6e6a86", "bright_foreground": "#e0def4",
        "red": "#eb6f92", "yellow": "#f6c177", "orange": "#ea9a97", "green": "#3e8fb0",
        "cyan": "#9ccfd8", "blue": "#3e8fb0", "magenta": "#c4a7e7", "bright_cyan": "#9ccfd8",
    }),
    ("kanagawa_dragon", "Kanagawa Dragon", {
        "mode": "dark", "accent": "#8ba4b0",
        "background": "#181616", "dark_background": "#12120f", "darker_background": "#0d0c0c",
        "lighter_background": "#282727", "selection": "#393836", "muted": "#737c73",
        "foreground": "#c5c9c5", "dark_foreground": "#7a8382", "bright_foreground": "#c5c9c5",
        "red": "#c4746e", "yellow": "#c4b28a", "orange": "#b6927b", "green": "#8a9a7b",
        "cyan": "#8ea4a2", "blue": "#8ba4b0", "magenta": "#a292a3", "bright_cyan": "#949fb5",
    }),
    ("one_dark", "One Dark", {
        "mode": "dark", "icon_mark": "#c678dd", "accent": "#61afef",
        "background": "#282c34", "dark_background": "#21252b", "darker_background": "#1b1f27",
        "lighter_background": "#323842", "selection": "#3e4451", "muted": "#5c6370",
        "foreground": "#abb2bf", "dark_foreground": "#5c6370", "bright_foreground": "#d7dae0",
        "red": "#e06c75", "yellow": "#e5c07b", "orange": "#d19a66", "green": "#98c379",
        "cyan": "#56b6c2", "blue": "#61afef", "magenta": "#c678dd", "bright_cyan": "#56b6c2",
    }),
    ("monokai_pro", "Monokai Pro", {
        "mode": "dark", "icon_mark": "#ffd866", "accent": "#ffd866",
        "background": "#2d2a2e", "dark_background": "#221f22", "darker_background": "#19181a",
        "lighter_background": "#403e41", "selection": "#5b595c", "muted": "#727072",
        "foreground": "#fcfcfa", "dark_foreground": "#727072", "bright_foreground": "#fcfcfa",
        "red": "#ff6188", "yellow": "#ffd866", "orange": "#fc9867", "green": "#a9dc76",
        "cyan": "#78dce8", "blue": "#78dce8", "magenta": "#ab9df2", "bright_cyan": "#78dce8",
    }),
    ("ayu_mirage", "Ayu Mirage", {
        "mode": "dark", "icon_mark": "#ffcc66", "accent": "#ffcc66",
        "background": "#1f2430", "dark_background": "#191e2a", "darker_background": "#141925",
        "lighter_background": "#282e3d", "selection": "#343f4c", "muted": "#5c6773",
        "foreground": "#cbccc6", "dark_foreground": "#707a8c", "bright_foreground": "#d9d7ce",
        "red": "#f28779", "yellow": "#ffd580", "orange": "#ffa759", "green": "#bae67e",
        "cyan": "#95e6cb", "blue": "#73d0ff", "magenta": "#d4bfff", "bright_cyan": "#95e6cb",
    }),
    ("solarized_dark", "Solarized Dark", {
        "mode": "dark", "icon_mark": "#2aa198", "accent": "#268bd2",
        "background": "#002b36", "dark_background": "#00212b", "darker_background": "#001920",
        "lighter_background": "#073642", "selection": "#0d4654", "muted": "#586e75",
        "foreground": "#93a1a1", "dark_foreground": "#657b83", "bright_foreground": "#eee8d5",
        "red": "#dc322f", "yellow": "#b58900", "orange": "#cb4b16", "green": "#859900",
        "cyan": "#2aa198", "blue": "#268bd2", "magenta": "#d33682", "bright_cyan": "#2aa198",
    }),
    ("solarized_light", "Solarized Light", {
        "mode": "light", "icon_mark": "#2aa198", "accent": "#268bd2",
        "background": "#fdf6e3", "dark_background": "#eee8d5", "darker_background": "#e4decb",
        "lighter_background": "#eee8d5", "selection": "#ded8c5", "muted": "#93a1a1",
        "foreground": "#586e75", "dark_foreground": "#93a1a1", "bright_foreground": "#073642",
        "red": "#dc322f", "yellow": "#b58900", "orange": "#cb4b16", "green": "#859900",
        "cyan": "#2aa198", "blue": "#268bd2", "magenta": "#d33682", "bright_cyan": "#2aa198",
    }),
]

# Order nicely: popular dark & Omarchy themes first, light themes clearly named
ordered_entries = []
# Put user-requested & famous themes right up front, followed by all Omarchy themes
priority_omarchy = [
    "gruvbox", "nord", "kanagawa", "everforest", "ristretto", "matte-black",
    "vantablack", "anduril-bluechip", "ethereal", "hackerman", "jade-horse",
    "last-horizon", "lumon", "lupine", "miasma", "retro-82", "solitude",
    "starship", "rose-pine", "flexoki-light", "white",
]
os_map = {slug: (slug, label, pal) for slug, label, pal in OPEN_SOURCE_THEMES}

for slug in ["catppuccin_macchiato", "catppuccin_frappe", "tokyo_night_storm"]:
    s, lbl, pal = os_map[slug]
    ordered_entries.append((s, lbl, build_23_slots(pal)))

for folder in priority_omarchy:
    if folder in omarchy_raw:
        s, lbl = OMARCHY_LABELS[folder]
        ordered_entries.append((s, lbl, build_23_slots(omarchy_raw[folder])))
        if folder == "kanagawa":
            s2, lbl2, pal2 = os_map["kanagawa_dragon"]
            ordered_entries.append((s2, lbl2, build_23_slots(pal2)))
        elif folder == "everforest":
            for rslug in ["rose_pine", "rose_pine_moon"]:
                s2, lbl2, pal2 = os_map[rslug]
                ordered_entries.append((s2, lbl2, build_23_slots(pal2)))

for slug in ["one_dark", "monokai_pro", "ayu_mirage", "solarized_dark", "solarized_light"]:
    s, lbl, pal = os_map[slug]
    ordered_entries.append((s, lbl, build_23_slots(pal)))

print(f"Generated {len(ordered_entries)} unique 23-slot Mako themes!")

# 3. Write compile-time stubs for ez, fz, cz + real OmarchyThemes.java (in default package!)
with open(os.path.join(src_dir, "ez.java"), "w") as f:
    f.write("""public final class ez {
    public ez(int a, int b, int c, int d, int e, int f, int g, int h, int i, int j,
              int k, int l, int m, int n, int o, int p, int q, int r, int s, int t,
              int u, int v, int w) {}
}
""")

with open(os.path.join(src_dir, "fz.java"), "w") as f:
    f.write("""import java.util.Map;
public abstract class fz {
    public static ez a, b, c, d, e, f, g, h, i, j;
    public static Map<String, ez> k;
}
""")

with open(os.path.join(src_dir, "cz.java"), "w") as f:
    f.write("""import android.content.Context;
public abstract class cz {
    public static ez c(Context ctx) { return null; }
}
""")

java_entries = []
for slug, label, slots in ordered_entries:
    args_str = ", ".join(str(x) for x in slots)
    esc_label = label.replace("\\", "\\\\").replace('"', '\\"')
    java_entries.append(f'        add(m, "{slug}", "{esc_label}", new ez({args_str}));')

with open(os.path.join(src_dir, "OmarchyThemes.java"), "w", encoding="utf-8") as f:
    f.write("""import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RadioButton;
import android.widget.RadioGroup;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class OmarchyThemes {
    private static final List<String> SLUGS = new ArrayList<>();
    private static final List<String> LABELS = new ArrayList<>();
    private static Map<String, ez> EXTRA_MAP;

    private static void add(Map<String, ez> m, String slug, String label, ez theme) {
        SLUGS.add(slug);
        LABELS.add(label);
        m.put(slug, theme);
    }

    private static synchronized Map<String, ez> ensureExtras() {
        if (EXTRA_MAP == null) {
            SLUGS.clear();
            LABELS.clear();
            Map<String, ez> m = new LinkedHashMap<>();
""" + "\n".join(java_entries) + """
            EXTRA_MAP = m;
        }
        return EXTRA_MAP;
    }

    public static Map<String, ez> buildFullMap() {
        LinkedHashMap<String, ez> all = new LinkedHashMap<>();
        all.put("teyin", fz.a);
        all.put("mako", fz.b);
        all.put("rama", fz.c);
        all.put("catppuccin_mocha", fz.d);
        all.put("catppuccin_latte", fz.e);
        all.put("dracula", fz.f);
        all.put("melange", fz.g);
        all.put("tokyo_night", fz.h);
        all.put("mono_dark", fz.i);
        all.put("mono_light", fz.j);
        all.putAll(ensureExtras());
        return all;
    }

    public static ez resolve(Context ctx, String slug) {
        if ("custom".equals(slug)) {
            return ctx != null ? cz.c(ctx) : fz.a;
        }
        if (slug != null) {
            Map<String, ez> k = fz.k;
            if (k != null) {
                ez found = k.get(slug);
                if (found != null) return found;
            }
            ez extra = ensureExtras().get(slug);
            if (extra != null) return extra;
        }
        return fz.a;
    }

    public static void setupSettings(
            final Activity act,
            final RadioGroup group,
            final View customView,
            final RadioGroup.OnCheckedChangeListener orig) {
        if (act == null || group == null) return;
        ensureExtras();

        RadioButton template = null;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof RadioButton) {
                template = (RadioButton) child;
                break;
            }
        }

        View customBtn = group.findViewById(0x7f090157);
        int insertIdx = (customBtn != null) ? group.indexOfChild(customBtn) : group.getChildCount();
        if (insertIdx < 0) insertIdx = group.getChildCount();

        SharedPreferences sp = act.getSharedPreferences("settings", 0);
        String current = sp.getString("app:theme:name", "");
        int matchId = -1;

        for (int i = 0; i < SLUGS.size(); i++) {
            String slug = SLUGS.get(i);
            String label = LABELS.get(i);
            RadioButton rb = new RadioButton(act);
            int id = View.generateViewId();
            rb.setId(id);
            rb.setTag(slug);
            rb.setText(label);

            if (template != null) {
                rb.setTypeface(template.getTypeface());
                rb.setTextSize(TypedValue.COMPLEX_UNIT_PX, template.getTextSize());
                if (template.getTextColors() != null) {
                    rb.setTextColor(template.getTextColors());
                }
                if (template.getButtonTintList() != null) {
                    rb.setButtonTintList(template.getButtonTintList());
                }
                rb.setPadding(
                    template.getPaddingLeft(),
                    template.getPaddingTop(),
                    template.getPaddingRight(),
                    template.getPaddingBottom()
                );
                rb.setMinHeight(template.getMinHeight());
                rb.setGravity(template.getGravity());
                ViewGroup.LayoutParams tlp = template.getLayoutParams();
                RadioGroup.LayoutParams lp = new RadioGroup.LayoutParams(
                    tlp != null ? tlp.width : ViewGroup.LayoutParams.MATCH_PARENT,
                    tlp != null ? tlp.height : ViewGroup.LayoutParams.WRAP_CONTENT
                );
                if (tlp instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) tlp;
                    lp.setMargins(mlp.leftMargin, mlp.topMargin, mlp.rightMargin, mlp.bottomMargin);
                }
                rb.setLayoutParams(lp);
            }

            group.addView(rb, insertIdx++);
            if (slug.equals(current)) {
                matchId = id;
            }
        }

        if (matchId != -1) {
            group.check(matchId);
        }

        group.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup g, int checkedId) {
                if (checkedId == -1) return;
                View v = g.findViewById(checkedId);
                Object tag = (v != null) ? v.getTag() : null;
                if (tag instanceof String) {
                    String slug = (String) tag;
                    if (customView != null) {
                        customView.setVisibility(View.GONE);
                    }
                    SharedPreferences prefs = act.getSharedPreferences("settings", 0);
                    String prev = prefs.getString("app:theme:name", "");
                    if (!slug.equals(prev)) {
                        prefs.edit().putString("app:theme:name", slug).apply();
                        act.recreate();
                    }
                } else if (orig != null) {
                    orig.onCheckedChanged(g, checkedId);
                }
            }
        });
    }
}
""")

# 4. Compile Java & merge ONLY OmarchyThemes*.class with original Mako classes.dex via D8
subprocess.check_call([
    JAVAC, "--release", "11",
    "-cp", ANDROID_JAR,
    "-d", cls_dir,
    os.path.join(src_dir, "ez.java"),
    os.path.join(src_dir, "fz.java"),
    os.path.join(src_dir, "cz.java"),
    os.path.join(src_dir, "OmarchyThemes.java"),
])

orig_dex_path = os.path.join(WORK, "orig_classes.dex")
with zipfile.ZipFile(SRC_APK, "r") as z:
    with open(orig_dex_path, "wb") as f:
        f.write(z.read("classes.dex"))

omarchy_classes = sorted(glob.glob(os.path.join(cls_dir, "OmarchyThemes*.class")))
print("Merging classes into Mako classes.dex:", [os.path.basename(c) for c in omarchy_classes])
subprocess.check_call([
    JAVA, "-cp", D8_JAR, "com.android.tools.r8.D8",
    "--min-api", "26",
    "--lib", ANDROID_JAR,
    "--output", d8_dir,
    orig_dex_path,
] + omarchy_classes)

merged_dex_path = os.path.join(d8_dir, "classes.dex")
assert os.path.exists(merged_dex_path) and not os.path.exists(os.path.join(d8_dir, "classes2.dex")), "Unexpected multidex split!"

# 5. Parse merged DEX table to locate method indices and code offsets accurately
dex = bytearray(open(merged_dex_path, "rb").read())


def read_uleb128(buf, pos):
    result = 0
    shift = 0
    while True:
        b = buf[pos]
        pos += 1
        result |= (b & 0x7F) << shift
        if (b & 0x80) == 0:
            break
        shift += 7
    return result, pos


string_ids_size, string_ids_off = struct.unpack_from("<II", dex, 0x38)
type_ids_size, type_ids_off = struct.unpack_from("<II", dex, 0x40)
proto_ids_size, proto_ids_off = struct.unpack_from("<II", dex, 0x48)
method_ids_size, method_ids_off = struct.unpack_from("<II", dex, 0x58)
class_defs_size, class_defs_off = struct.unpack_from("<II", dex, 0x60)


def get_string(idx):
    off = struct.unpack_from("<I", dex, string_ids_off + idx * 4)[0]
    _, pos = read_uleb128(dex, off)
    end = dex.index(0, pos)
    return dex[pos:end].decode("utf-8", errors="replace")


def get_type(idx):
    s_idx = struct.unpack_from("<I", dex, type_ids_off + idx * 4)[0]
    return get_string(s_idx)


def get_proto(idx):
    _, ret_idx, params_off = struct.unpack_from("<III", dex, proto_ids_off + idx * 12)
    ret = get_type(ret_idx)
    if params_off == 0:
        params = ""
    else:
        sz = struct.unpack_from("<I", dex, params_off)[0]
        params = "".join(get_type(struct.unpack_from("<H", dex, params_off + 4 + i * 2)[0]) for i in range(sz))
    return f"({params}){ret}"


method_Index_by_sig = {}
for i in range(method_ids_size):
    c_idx, p_idx, n_idx = struct.unpack_from("<HHI", dex, method_ids_off + i * 8)
    sig = f"{get_type(c_idx)}->{get_string(n_idx)}{get_proto(p_idx)}"
    method_Index_by_sig[sig] = i

m_build_map = method_Index_by_sig["LOmarchyThemes;->buildFullMap()Ljava/util/Map;"]
m_resolve = method_Index_by_sig["LOmarchyThemes;->resolve(Landroid/content/Context;Ljava/lang/String;)Lez;"]
m_setup = method_Index_by_sig["LOmarchyThemes;->setupSettings(Landroid/app/Activity;Landroid/widget/RadioGroup;Landroid/view/View;Landroid/widget/RadioGroup$OnCheckedChangeListener;)V"]
m_to_M = method_Index_by_sig["Lto;->M([Lcr;)Ljava/util/Map;"]
m_set_listener = method_Index_by_sig["Landroid/widget/RadioGroup;->setOnCheckedChangeListener(Landroid/widget/RadioGroup$OnCheckedChangeListener;)V"]
print(f"Method IDs: buildFullMap={m_build_map:#x}, resolve={m_resolve:#x}, setupSettings={m_setup:#x}")


def find_method_code_off(target_cls, target_name, target_proto):
    for i in range(class_defs_size):
        c_idx, _, _, _, _, _, class_data_off, _ = struct.unpack_from("<IIIIIIII", dex, class_defs_off + i * 32)
        if get_type(c_idx) != target_cls:
            continue
        pos = class_data_off
        sf_sz, pos = read_uleb128(dex, pos)
        if_sz, pos = read_uleb128(dex, pos)
        dm_sz, pos = read_uleb128(dex, pos)
        vm_sz, pos = read_uleb128(dex, pos)
        for _ in range(sf_sz + if_sz):
            _, pos = read_uleb128(dex, pos)
            _, pos = read_uleb128(dex, pos)
        for count in (dm_sz, vm_sz):
            m_idx = 0
            for _ in range(count):
                d_idx, pos = read_uleb128(dex, pos)
                m_idx += d_idx
                _, pos = read_uleb128(dex, pos)
                code_off, pos = read_uleb128(dex, pos)
                mc, mp, mn = struct.unpack_from("<HHI", dex, method_ids_off + m_idx * 8)
                if get_string(mn) == target_name and get_proto(mp) == target_proto:
                    return code_off
    raise RuntimeError(f"Method not found: {target_cls}->{target_name}{target_proto}")


# Hook 1: Lfz;-><clinit>()V — replace invoke-static {v9}, Lto;->M([Lcr;)Ljava/util/Map; with invoke-static {}, LOmarchyThemes;->buildFullMap()Ljava/util/Map;
fz_code = find_method_code_off("Lfz;", "<clinit>", "()V")
fz_insns_sz = struct.unpack_from("<I", dex, fz_code + 12)[0]
fz_insns_off = fz_code + 16
old_call = struct.pack("<HHH", 0x1071, m_to_M, 0x0009)
pos1 = dex.find(old_call, fz_insns_off, fz_insns_off + fz_insns_sz * 2)
assert pos1 != -1, "Could not find Lto;->M call in Lfz.<clinit>"
dex[pos1:pos1 + 6] = struct.pack("<HHH", 0x0071, m_build_map, 0x0000)
print(f"Patched Lfz.<clinit> at {pos1:#x}")

# Hook 2: Lcz;->e(Landroid/content/Context;Ljava/lang/String;)Lez; — delegate straight to OmarchyThemes.resolve(v1, v2)
cz_code = find_method_code_off("Lcz;", "e", "(Landroid/content/Context;Ljava/lang/String;)Lez;")
cz_insns_off = cz_code + 16
# registers=3, ins=2 -> v1=Context, v2=String
# invoke-static {v1, v2}, m_resolve -> 0x2071, m_resolve, 0x0021; move-result-object v0 -> 0x000c; return-object v0 -> 0x0011
dex[cz_insns_off:cz_insns_off + 10] = struct.pack("<HHHHH", 0x2071, m_resolve, 0x0021, 0x000c, 0x0011)
print(f"Patched Lcz.e at {cz_insns_off:#x}")

# Hook 3: SettingsActivity.onCreate — replace themes_group setOnCheckedChangeListener(v2, v6) + sget-object v2, Lcz.a (5 units = 10 bytes)
# with invoke-static {v0, v2, v9, v6}, LOmarchyThemes;->setupSettings(...) (3 units) + 2 nops (2 units)
sa_code = find_method_code_off("Lcom/rama/mako/activities/SettingsActivity;", "onCreate", "(Landroid/os/Bundle;)V")
sa_insns_sz = struct.unpack_from("<I", dex, sa_code + 12)[0]
sa_insns_off = sa_code + 16
# Pattern: invoke-virtual {v2, v6}, RadioGroup.setOnCheckedChangeListener (0x206e, m_set_listener, 0x0062) followed by sget-object v2, ... (opcode 0x62, reg v2 -> low word 0x0262)
pat_prefix = struct.pack("<HHHH", 0x206e, m_set_listener, 0x0062, 0x0262)
pos3 = dex.find(pat_prefix, sa_insns_off, sa_insns_off + sa_insns_sz * 2)
assert pos3 != -1 and dex.find(pat_prefix, pos3 + 2, sa_insns_off + sa_insns_sz * 2) == -1, f"Ambiguous or missing themes_group hook site: {pos3}"
# invoke-static {v0, v2, v9, v6}: count=4 -> 0x4071, m_setup, args D|C|B|A = (6<<12)|(9<<8)|(2<<4)|0 = 0x6920
dex[pos3:pos3 + 10] = struct.pack("<HHHHH", 0x4071, m_setup, 0x6920, 0x0000, 0x0000)
print(f"Patched SettingsActivity.onCreate at {pos3:#x}")

# Recompute DEX SHA-1 & Adler32
dex[12:32] = hashlib.sha1(dex[32:]).digest()
struct.pack_into("<I", dex, 8, zlib.adler32(dex[12:]) & 0xFFFFFFFF)

patched_dex_path = os.path.join(WORK, "patched_classes.dex")
with open(patched_dex_path, "wb") as f:
    f.write(dex)

# Verify DEX structure and checksum with dexdump -c!
subprocess.check_call([DEXDUMP, "-c", patched_dex_path], stdout=subprocess.DEVNULL)
print("DEX verification (dexdump -c) PASSED!")

# 6. Repack Mako.apk preserving compression methods (STORED for resources.arsc / .so), zipalign, and sign
unaligned_apk = os.path.join(WORK, "Mako_unaligned.apk")
aligned_apk = os.path.join(WORK, "Mako_aligned.apk")

with zipfile.ZipFile(SRC_APK, "r") as zin, zipfile.ZipFile(unaligned_apk, "w") as zout:
    for item in zin.infolist():
        fn = item.filename
        if fn.startswith("META-INF/") and (fn.endswith(".SF") or fn.endswith(".RSA") or fn.endswith(".DSA") or fn.endswith(".EC") or fn == "META-INF/MANIFEST.MF"):
            continue
        if fn == "classes.dex":
            ni = zipfile.ZipInfo("classes.dex")
            ni.compress_type = zipfile.ZIP_DEFLATED
            ni.external_attr = item.external_attr
            zout.writestr(ni, bytes(dex))
        else:
            data = zin.read(fn)
            ni = zipfile.ZipInfo(fn)
            if fn == "resources.arsc" or fn.endswith(".so"):
                ni.compress_type = zipfile.ZIP_STORED
            else:
                ni.compress_type = item.compress_type
            ni.external_attr = item.external_attr
            zout.writestr(ni, data)

subprocess.check_call([ZIPALIGN, "-f", "-p", "4", unaligned_apk, aligned_apk])
subprocess.check_call([
    JAVA, "-jar", APKSIGNER_JAR, "sign",
    "--ks", KEYSTORE,
    "--ks-key-alias", "jellystar",
    "--ks-pass", "pass:" + os.environ.get("KEYSTORE_PASS", "changeme"),
    "--key-pass", "pass:" + os.environ.get("KEYSTORE_PASS", "changeme"),
    "--out", OUT_APK,
    aligned_apk,
])
subprocess.check_call([JAVA, "-jar", APKSIGNER_JAR, "verify", OUT_APK])
print("Built & signed Mako.apk successfully:", os.path.getsize(OUT_APK), "bytes")
