#!/usr/bin/env python3
"""
V11 Logo, BootAnimation, and OnePlus-style Dynamic Offline Charging Generator
for Unihertz Jelly Star (MT6789, 480x854).
"""
import io
import math
import os
import re
import struct
import subprocess
import zipfile
import zlib
from PIL import Image, ImageDraw, ImageFilter, ImageFont

WORK = os.environ.get("WORK_DIR", ".") + "/logo_work"
OUT_DIR = os.environ.get("WORK_DIR", ".") + "/build/patched_files"
ORIG_LOGO = os.environ.get("WORK_DIR", ".") + "/pulled/logo_orig.bin"

OUT_LOGO_BIN = os.path.join(OUT_DIR, "logo_a17_v11.bin")
OUT_BOOTANIM = os.path.join(OUT_DIR, "bootanimation.zip")

# Userspace /product/etc/res/... dynamic charging assets
OUT_PROD_ANIM_TXT = os.path.join(OUT_DIR, "animation.txt")
OUT_PROD_SCALE = os.path.join(OUT_DIR, "prod_battery_scale.png")
OUT_PROD_FAIL = os.path.join(OUT_DIR, "prod_battery_fail.png")
OUT_PROD_FONT = os.path.join(OUT_DIR, "font_percent.png")

# Fallback /system/etc/res/images/charger/ assets + init charger.rc
OUT_SYS_SCALE = os.path.join(OUT_DIR, "battery_scale.png")
OUT_SYS_FAIL = os.path.join(OUT_DIR, "battery_fail.png")
OUT_CHARGER_RC = os.path.join(OUT_DIR, "charger.rc")

os.makedirs(WORK, exist_ok=True)
os.makedirs(OUT_DIR, exist_ok=True)

# --- Palette (Android 17 + OnePlus Warp inspired minimalist dark) ---
A17_GREEN = (61, 219, 132)      # #3DDB84 Android 17 emerald
A17_MINT = (168, 255, 206)      # #A8FFCE bright luminous comet highlight
A17_WHITE = (248, 249, 250)     # #F8F9FA crisp white
A17_CORAL = (242, 139, 130)     # #F28B82 Material low/error coral
A17_AMBER = (255, 183, 77)      # #FFB74D warm low-charge glow
A17_TRACK = (34, 39, 44)        # #22272C subtle dark ring track

# --- 1. Load vector-rendered Android 17 masters ---
mono_svg = open(os.path.join(WORK, "a17_mono.svg")).read()
mono_white_svg = re.sub(r'fill="#[0-9a-fA-F]{6}"', 'fill="#ffffff"', mono_svg)
open(os.path.join(WORK, "a17_mono_white.svg"), "w").write(mono_white_svg)

logotype_svg = open(os.path.join(WORK, "android_logotype.svg")).read()
logotype_white_svg = re.sub(r'fill="#[0-9a-fA-F]{6}"', 'fill="#ffffff"', logotype_svg)
open(os.path.join(WORK, "android_logotype_white.svg"), "w").write(logotype_white_svg)

subprocess.check_call(["resvg", "-w", "512", "-h", "512", os.path.join(WORK, "a17_mono_white.svg"), os.path.join(WORK, "a17_mono_512.png")])
subprocess.check_call(["resvg", "-w", "870", "-h", "192", os.path.join(WORK, "android_logotype_white.svg"), os.path.join(WORK, "logotype_870.png")])

emblem_master = Image.open(os.path.join(WORK, "a17_mono_512.png")).convert("RGBA")
bbox = emblem_master.getbbox()
emblem_crop = emblem_master.crop(bbox)
cw, ch = emblem_crop.size
scale_f = 440.0 / max(cw, ch)
nw, nh = int(round(cw * scale_f)), int(round(ch * scale_f))
emblem_norm = Image.new("RGBA", (512, 512), (0, 0, 0, 0))
emblem_norm.paste(emblem_crop.resize((nw, nh), Image.Resampling.LANCZOS), ((512 - nw) // 2, (512 - nh) // 2))

logotype_master = Image.open(os.path.join(WORK, "logotype_870.png")).convert("RGBA")
logotype_crop = logotype_master.crop(logotype_master.getbbox())


def tint_rgba(mask_rgba: Image.Image, rgb: tuple, alpha_mul: float = 1.0) -> Image.Image:
    _, _, _, a = mask_rgba.split()
    if alpha_mul != 1.0:
        a = a.point(lambda p: max(0, min(255, int(round(p * alpha_mul)))))
    r = Image.new("L", mask_rgba.size, rgb[0])
    g = Image.new("L", mask_rgba.size, rgb[1])
    b = Image.new("L", mask_rgba.size, rgb[2])
    return Image.merge("RGBA", (r, g, b, a))


def lerp_rgb(c0: tuple, c1: tuple, t: float) -> tuple:
    t = max(0.0, min(1.0, t))
    return (
        int(round(c0[0] + (c1[0] - c0[0]) * t)),
        int(round(c0[1] + (c1[1] - c0[1]) * t)),
        int(round(c0[2] + (c1[2] - c0[2]) * t)),
    )


def draw_bolt(draw: ImageDraw.ImageDraw, cx: float, cy: float, scale: float, color: tuple):
    pts = [
        (cx + 4 * scale, cy - 28 * scale),
        (cx - 16 * scale, cy + 4 * scale),
        (cx - 1 * scale, cy + 4 * scale),
        (cx - 6 * scale, cy + 28 * scale),
        (cx + 16 * scale, cy - 4 * scale),
        (cx + 1 * scale, cy - 4 * scale),
    ]
    draw.polygon(pts, fill=color)


def draw_round_arc(
    im: Image.Image,
    cx: float,
    cy: float,
    radius: float,
    thickness: float,
    start_deg: float,
    sweep_deg: float,
    color_start: tuple,
    color_end: tuple,
    alpha: int = 255,
    steps_per_deg: float = 1.2,
):
    """Draw a smooth anti-aliased gradient arc with rounded caps on an RGBA image."""
    if sweep_deg <= 0.1:
        return
    d = ImageDraw.Draw(im)
    steps = max(8, int(round(sweep_deg * steps_per_deg)))
    r_dot = thickness / 2.0
    for s in range(steps + 1):
        u = s / steps
        ang = math.radians(start_deg + sweep_deg * u)
        px = cx + radius * math.cos(ang)
        py = cy + radius * math.sin(ang)
        col = lerp_rgb(color_start, color_end, u) + (alpha,)
        d.ellipse((px - r_dot, py - r_dot, px + r_dot, py + r_dot), fill=col)


def inject_png_text_chunk(png_bytes: bytes, key: str, val: str) -> bytes:
    payload = key.encode("latin1") + b"\x00" + val.encode("latin1")
    crc = zlib.crc32(b"tEXt" + payload) & 0xFFFFFFFF
    chunk = struct.pack(">I4s", len(payload), b"tEXt") + payload + struct.pack(">I", crc)
    pos = 8
    while pos < len(png_bytes):
        ln, ctype = struct.unpack_from(">I4s", png_bytes, pos)
        if ctype == b"IDAT":
            return png_bytes[:pos] + chunk + png_bytes[pos:]
        pos += 12 + ln
    raise RuntimeError("IDAT not found")


# --- 2. OnePlus-style Minimalist Dynamic Charging Ring Frame (360x360 RGB) ---
def render_warp_ring_frame(
    tier_frac: float,       # 0.20, 0.45, 0.72, 0.92, or 1.00 (full)
    phase: float,           # 0.0 .. 1.0 animation cycle phase
    full_mode: bool = False,
    low_mode: bool = False,
) -> Image.Image:
    """
    Render a single 360x360 OnePlus-Warp / Android 17 inspired minimalist energy ring
    at 2x supersampling (720x720 -> 360x360).
    Center (180, 180) is intentionally pure dark so minui percent_display (c, c)
    draws crisp white live 'XX%' right in the heart of the ring!
    """
    S = 720
    cx = cy = S / 2.0
    rad = 266.0
    thick = 20.0

    im = Image.new("RGBA", (S, S), (0, 0, 0, 255))

    if low_mode:
        c_main = A17_CORAL
        c_hi = A17_AMBER
        c_bolt = A17_AMBER
    else:
        c_main = A17_GREEN
        c_hi = A17_MINT
        c_bolt = A17_GREEN

    # 1. Soft outer ambient breathing glow
    glow = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    breath = 0.5 + 0.5 * math.sin(2.0 * math.pi * phase)
    if full_mode:
        glow_alpha = int(round(46 + 38 * breath))
        gd.ellipse(
            (cx - rad - 16, cy - rad - 16, cx + rad + 16, cy + rad + 16),
            outline=c_main + (glow_alpha,),
            width=40,
        )
    else:
        # Sweeping glow concentrated around active comet head
        comet_deg = -90.0 + phase * 360.0
        draw_round_arc(
            glow, cx, cy, rad, 34.0,
            comet_deg - 72.0, 72.0,
            c_main, c_hi, alpha=int(round(65 + 25 * breath)), steps_per_deg=0.8
        )
        # Subtle glow along progress arc
        draw_round_arc(
            glow, cx, cy, rad, 30.0,
            -90.0, 360.0 * tier_frac,
            c_main, c_main, alpha=42, steps_per_deg=0.6
        )
    glow = glow.filter(ImageFilter.GaussianBlur(radius=22))
    im.alpha_composite(glow)

    # 2. Clean dark circular track
    track = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    td = ImageDraw.Draw(track)
    td.ellipse(
        (cx - rad - thick / 2, cy - rad - thick / 2, cx + rad + thick / 2, cy + rad + thick / 2),
        outline=A17_TRACK + (255,),
        width=int(thick),
    )
    im.alpha_composite(track)

    # 3. Main ring energy arc + dynamic motion
    ring = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    if full_mode:
        # 100% FULL: Complete, seamless 360-degree closed emerald ring!
        rd = ImageDraw.Draw(ring)
        col_ring = lerp_rgb(A17_GREEN, (98, 238, 162), breath * 0.45)
        rd.ellipse(
            (cx - rad - thick / 2, cy - rad - thick / 2, cx + rad + thick / 2, cy + rad + thick / 2),
            outline=col_ring + (255,),
            width=int(thick),
        )
        # Gentle soft highlight gliding smoothly around full closed ring (composited, never overwriting alpha!)
        shim = Image.new("RGBA", (S, S), (0, 0, 0, 0))
        shim_deg = -90.0 + phase * 360.0
        steps = 48
        sd = ImageDraw.Draw(shim)
        for s in range(steps + 1):
            u = s / steps
            ang = math.radians(shim_deg - 60.0 * (1.0 - u))
            px = cx + rad * math.cos(ang)
            py = cy + rad * math.sin(ang)
            bell = math.sin(math.pi * u)
            r_dot = thick * 0.48
            sd.ellipse((px - r_dot, py - r_dot, px + r_dot, py + r_dot), fill=A17_MINT + (int(round(180 * bell)),))
        ring.alpha_composite(shim)
    else:
        # Progress arc showing current SOC tier cleanly from 12 o'clock
        sweep = 360.0 * tier_frac
        draw_round_arc(
            ring, cx, cy, rad, thick,
            -90.0, sweep,
            lerp_rgb(c_main, (24, 96, 60) if not low_mode else (140, 58, 52), 0.25),
            c_main,
            alpha=250,
            steps_per_deg=1.1,
        )

        # Flowing OnePlus-style luminous comet composited cleanly on separate layer!
        comet = Image.new("RGBA", (S, S), (0, 0, 0, 0))
        comet_deg = -90.0 + phase * 360.0
        tail_deg = 78.0
        steps = 64
        cd = ImageDraw.Draw(comet)
        for s in range(steps + 1):
            u = s / steps  # 0 = tail end, 1 = bright comet head
            ang = math.radians(comet_deg - tail_deg * (1.0 - u))
            px = cx + rad * math.cos(ang)
            py = cy + rad * math.sin(ang)
            dot_r = (thick * (0.34 + 0.24 * u))
            col = lerp_rgb(c_main, A17_WHITE if u > 0.85 else c_hi, u ** 1.3)
            alp = int(round(255 * (u ** 1.8)))
            cd.ellipse((px - dot_r, py - dot_r, px + dot_r, py + dot_r), fill=col + (alp,))
        ring.alpha_composite(comet)

    im.alpha_composite(ring)

    # 4. Tiny Android 17 spiral mark cleanly centered ABOVE live percentage (cy - 140)
    emb_sz = 58
    emb = tint_rgba(emblem_norm.resize((emb_sz, emb_sz), Image.Resampling.LANCZOS), c_main, 0.90)
    im.alpha_composite(emb, (int(cx - emb_sz / 2), int(cy - 165)))

    # 5. Subtle status icon cleanly centered BELOW live percentage (cy + 130)
    icon_layer = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    idraw = ImageDraw.Draw(icon_layer)
    if full_mode:
        # Clean minimalist emerald checkmark / full indicator bar
        pts = [(cx - 22, cy + 128), (cx - 6, cy + 144), (cx + 24, cy + 112)]
        idraw.line(pts, fill=A17_GREEN + (245,), width=9, joint="curve")
        for px, py in pts:
            idraw.ellipse((px - 4.5, py - 4.5, px + 4.5, py + 4.5), fill=A17_GREEN + (245,))
    else:
        # Crisp pulsing lightning bolt below percentage
        bolt_c = lerp_rgb(c_bolt, A17_WHITE, 0.35 + 0.45 * breath)
        draw_bolt(idraw, cx, cy + 128, 1.05, bolt_c + (245,))
    im.alpha_composite(icon_layer)

    return im.convert("RGB").resize((360, 360), Image.Resampling.LANCZOS)


def render_warp_fail_frame() -> Image.Image:
    S = 720
    cx = cy = S / 2.0
    rad = 266.0
    thick = 20.0
    im = Image.new("RGBA", (S, S), (0, 0, 0, 255))
    d = ImageDraw.Draw(im)
    d.ellipse(
        (cx - rad - thick / 2, cy - rad - thick / 2, cx + rad + thick / 2, cy + rad + thick / 2),
        outline=A17_CORAL + (255,),
        width=int(thick),
    )
    # Clean exclamation mark
    d.rounded_rectangle((cx - 12, cy - 90, cx + 12, cy + 22), radius=12, fill=A17_CORAL + (255,))
    d.ellipse((cx - 14, cy + 48, cx + 14, cy + 76), fill=A17_CORAL + (255,))
    return im.convert("RGB").resize((360, 360), Image.Resampling.LANCZOS)


# --- 3. Build 40-frame OnePlus-style full-color sprite sheet + animation.txt + font_percent.png ---
print("1. Rendering 40-frame OnePlus-style dynamic charging sprite sheet (360x14400 RGB, minui row-interlaced)...")
TIERS = [
    # (min_lvl, max_lvl, disp_ms, frac, full_mode, low_mode)
    (0,   19,  85, 0.18, False, True),
    (20,  49,  80, 0.44, False, False),
    (50,  79,  75, 0.70, False, False),
    (80,  99,  75, 0.90, False, False),
    (100, 100, 130, 1.00, True, False),
]
FRAMES_PER_TIER = 8
TOTAL_FRAMES = len(TIERS) * FRAMES_PER_TIER


def encode_minui_interlaced_png(frames_rgb: list) -> bytes:
    """
    Encode a sequence of same-sized RGB PIL Images into Android libminui's
    res_create_multi_display_surface() ROW-INTERLACED PNG format:
      PNG row y_png -> frame (y_png % num_frames), row (y_png // num_frames)
    with a PNG tEXt chunk: Frames=<num_frames>.
    """
    n_frames = len(frames_rgb)
    w, h = frames_rgb[0].size
    stride = w * 3
    raw_list = [fr.convert("RGB").tobytes() for fr in frames_rgb]
    interlaced = bytearray(w * h * n_frames * 3)
    pos = 0
    for r in range(h):
        off = r * stride
        end = off + stride
        for f in range(n_frames):
            interlaced[pos : pos + stride] = raw_list[f][off:end]
            pos += stride
    sheet_im = Image.frombytes("RGB", (w, h * n_frames), bytes(interlaced))
    buf = io.BytesIO()
    sheet_im.save(buf, format="PNG", optimize=True)
    return inject_png_text_chunk(buf.getvalue(), "Frames", str(n_frames))


def decode_minui_interlaced_png(png_path: str) -> list:
    """Exact Python replica of libminui res_create_multi_display_surface() for verification."""
    im = Image.open(png_path)
    n_frames = int(im.info["Frames"])
    rgb = im.convert("RGB")
    w, total_h = rgb.size
    assert total_h % n_frames == 0
    fh = total_h // n_frames
    stride = w * 3
    raw = rgb.tobytes()
    out = [bytearray(w * fh * 3) for _ in range(n_frames)]
    for y in range(total_h):
        f = y % n_frames
        r = y // n_frames
        out[f][r * stride : (r + 1) * stride] = raw[y * stride : (y + 1) * stride]
    return [Image.frombytes("RGB", (w, fh), bytes(b)) for b in out]


frames_list = []
anim_lines = [
    "animation: 15 1 charger/battery_scale",
    "fail: charger/battery_fail",
    "percent_display: c c 248 249 250 255 charger/font_percent",
]
sample_frames = {}

for t_idx, (min_l, max_l, disp_ms, frac, full_m, low_m) in enumerate(TIERS):
    for k in range(FRAMES_PER_TIER):
        phase = k / float(FRAMES_PER_TIER)
        fr = render_warp_ring_frame(frac, phase, full_mode=full_m, low_mode=low_m)
        frames_list.append(fr)
        anim_lines.append(f"frame: {disp_ms} {min_l} {max_l}")
        if k in (0, 3):
            sample_frames[(t_idx, k)] = fr

prod_scale_png = encode_minui_interlaced_png(frames_list)
open(OUT_PROD_SCALE, "wb").write(prod_scale_png)

# Self-test exact round-trip decoding using libminui's y % frames / y // frames layout!
decoded_frames = decode_minui_interlaced_png(OUT_PROD_SCALE)
assert len(decoded_frames) == TOTAL_FRAMES
for i in range(TOTAL_FRAMES):
    assert decoded_frames[i].tobytes() == frames_list[i].tobytes(), f"Interlace round-trip mismatch on frame {i}"
print(f"  Verified round-trip libminui row-interlacing on all {TOTAL_FRAMES} frames!")

# Also generate clean row-interlaced fallback /system/etc/res/images/charger/ assets (6 frames)
sys_fallback_frames = [
    render_warp_ring_frame(0.16, 0.0, low_mode=True),
    render_warp_ring_frame(0.32, 0.2, low_mode=False),
    render_warp_ring_frame(0.50, 0.4, low_mode=False),
    render_warp_ring_frame(0.68, 0.6, low_mode=False),
    render_warp_ring_frame(0.86, 0.8, low_mode=False),
    render_warp_ring_frame(1.00, 0.0, full_mode=True),
]
open(OUT_SYS_SCALE, "wb").write(encode_minui_interlaced_png(sys_fallback_frames))
assert len(decode_minui_interlaced_png(OUT_SYS_SCALE)) == 6

fail_fr = render_warp_fail_frame()
fail_fr.save(OUT_PROD_FAIL, format="PNG", optimize=True)
fail_fr.save(OUT_SYS_FAIL, format="PNG", optimize=True)

open(OUT_PROD_ANIM_TXT, "w", encoding="ascii", newline="\n").write("\n".join(anim_lines) + "\n")
print(f"  Built prod_battery_scale.png ({len(prod_scale_png)} bytes, {TOTAL_FRAMES} row-interlaced RGB frames) & animation.txt")

# Build minui 2-row 96-glyph ASCII font PNG (width = 96 * char_w, height = 2 * char_h, 8-bit grayscale L)
print("2. Building crisp modern geometric minui font_percent.png (96 cols x 2 rows)...")
CHAR_W, CHAR_H = 26, 54
FONT_REG_PATH = "/usr/share/fonts/Adwaita/AdwaitaSans-Regular.ttf"
FONT_BOLD_PATH = "/usr/share/fonts/liberation/LiberationSans-Bold.ttf"
font_reg = ImageFont.truetype(FONT_REG_PATH, 42)
font_bold = ImageFont.truetype(FONT_BOLD_PATH, 42)

font_img = Image.new("L", (96 * CHAR_W, 2 * CHAR_H), 0)
fd = ImageDraw.Draw(font_img)

# Compute common vertical baseline for digits so '0'..'9' and '%' sit dead-level
ref_bbox = fd.textbbox((0, 0), "8", font=font_reg)
ref_h = ref_bbox[3] - ref_bbox[1]
y_base_reg = (CHAR_H - ref_h) // 2 - ref_bbox[1]

ref_bbox_b = fd.textbbox((0, 0), "8", font=font_bold)
ref_h_b = ref_bbox_b[3] - ref_bbox_b[1]
y_base_bold = (CHAR_H - ref_h_b) // 2 - ref_bbox_b[1]

for i in range(96):
    ch_str = chr(32 + i)
    x0 = i * CHAR_W
    # Row 0: regular (AdwaitaSans / Inter)
    bb = fd.textbbox((0, 0), ch_str, font=font_reg)
    gw = bb[2] - bb[0]
    gx = x0 + (CHAR_W - gw) // 2 - bb[0]
    fd.text((gx, y_base_reg), ch_str, fill=255, font=font_reg)
    # Row 1: bold
    bb2 = fd.textbbox((0, 0), ch_str, font=font_bold)
    gw2 = bb2[2] - bb2[0]
    gx2 = x0 + (CHAR_W - gw2) // 2 - bb2[0]
    fd.text((gx2, CHAR_H + y_base_bold), ch_str, fill=255, font=font_bold)

font_img.save(OUT_PROD_FONT, format="PNG", optimize=True)
print(f"  Built font_percent.png ({font_img.size[0]}x{font_img.size[1]}, {os.path.getsize(OUT_PROD_FONT)} bytes)")


# --- 4. Build V11 MTK logo_a17_v11.bin (Fix Slot 2: NO unfinished gap ring!) ---
print("3. Rebuilding MTK logo_a17_v11.bin (clean closed bootloader charging splash)...")


def render_boot_frame(angle_deg: float = 0.0, glow_strength: float = 0.0, shimmer_pos: float = -1.0) -> Image.Image:
    canvas = Image.new("RGBA", (480, 854), (0, 0, 0, 255))
    cx, cy = 240, 358
    if glow_strength > 0.01:
        glow = Image.new("RGBA", (240, 240), (0, 0, 0, 0))
        gd = ImageDraw.Draw(glow)
        gd.ellipse((46, 46, 194, 194), fill=(61, 219, 132, int(round(34 * glow_strength))))
        glow = glow.filter(ImageFilter.GaussianBlur(radius=26))
        canvas.alpha_composite(glow, (cx - 120, cy - 120))
    rot = emblem_norm.rotate(-angle_deg, resample=Image.Resampling.BICUBIC) if angle_deg != 0.0 else emblem_norm
    canvas.alpha_composite(tint_rgba(rot.resize((124, 124), Image.Resampling.LANCZOS), A17_GREEN), (cx - 62, cy - 62))
    lw = 132
    lh = int(round(logotype_crop.height * (lw / logotype_crop.width)))
    word_base = tint_rgba(logotype_crop.resize((lw, lh), Image.Resampling.LANCZOS), (232, 234, 237), 0.95)
    canvas.alpha_composite(word_base, ((480 - lw) // 2, 736 - lh // 2))
    return canvas


def render_lk_charging_frame(height: int = 854, level: float = 0.65, mode: str = "charge", show_100: bool = False) -> Image.Image:
    W2, H2 = 960, height * 2
    im2 = Image.new("RGBA", (W2, H2), (0, 0, 0, 255))
    d = ImageDraw.Draw(im2)
    cx = W2 // 2

    if mode == "splash_ring":
        # Clean, COMPLETE minimalist bootloader charging splash (NO unfinished 295-deg gap!)
        cy = int(H2 * 0.50)
        rad = 266
        # Soft emerald halo
        glow = Image.new("RGBA", (W2, H2), (0, 0, 0, 0))
        gd = ImageDraw.Draw(glow)
        gd.ellipse((cx - rad - 16, cy - rad - 16, cx + rad + 16, cy + rad + 16), outline=A17_GREEN + (48,), width=38)
        glow = glow.filter(ImageFilter.GaussianBlur(radius=24))
        im2.alpha_composite(glow)
        # Complete subtle dark-emerald closed ring
        d.ellipse((cx - rad - 10, cy - rad - 10, cx + rad + 10, cy + rad + 10), outline=(42, 92, 66, 255), width=18)
        # Centered Android 17 spiral + crisp white lightning bolt below
        emb = tint_rgba(emblem_norm.resize((120, 120), Image.Resampling.LANCZOS), A17_GREEN, 0.95)
        im2.alpha_composite(emb, (cx - 60, cy - 115))
        draw_bolt(d, cx, cy + 72, 1.8, A17_WHITE + (245,))
    else:
        # Clean ring style matching userspace OnePlus animation
        cy = int(H2 * 0.50)
        rad = 266
        col = A17_CORAL if mode in ("error", "low", "plug") else A17_GREEN
        d.ellipse((cx - rad - 10, cy - rad - 10, cx + rad + 10, cy + rad + 10), outline=A17_TRACK + (255,), width=18)
        if mode == "error":
            d.ellipse((cx - rad - 10, cy - rad - 10, cx + rad + 10, cy + rad + 10), outline=A17_CORAL + (255,), width=18)
            d.rounded_rectangle((cx - 12, cy - 90, cx + 12, cy + 22), radius=12, fill=A17_CORAL + (255,))
            d.ellipse((cx - 14, cy + 48, cx + 14, cy + 76), fill=A17_CORAL + (255,))
        else:
            if show_100 or level >= 0.99:
                d.ellipse((cx - rad - 10, cy - rad - 10, cx + rad + 10, cy + rad + 10), outline=A17_GREEN + (255,), width=18)
            elif level > 0.01:
                draw_round_arc(im2, cx, cy, rad, 18.0, -90.0, 360.0 * level, col, col, alpha=255, steps_per_deg=0.8)
            emb = tint_rgba(emblem_norm.resize((72, 72), Image.Resampling.LANCZOS), col, 0.92)
            im2.alpha_composite(emb, (cx - 36, cy - 155))
            draw_bolt(d, cx, cy + 20, 2.0, A17_WHITE + (245,))
            if mode == "plug":
                py = cy + 120
                d.rounded_rectangle((cx - 22, py, cx + 22, py + 38), radius=10, outline=A17_CORAL + (240,), width=5)
                d.line((cx - 10, py - 14, cx - 10, py), fill=A17_CORAL + (240,), width=5)
                d.line((cx + 10, py - 14, cx + 10, py), fill=A17_CORAL + (240,), width=5)
                d.line((cx, py + 38, cx, py + 62), fill=A17_CORAL + (240,), width=5)

    if height == 854:
        lw = 180
        lh = int(round(logotype_crop.height * (lw / logotype_crop.width)))
        wm = tint_rgba(logotype_crop.resize((lw, lh), Image.Resampling.LANCZOS), (154, 160, 166), 0.50)
        im2.alpha_composite(wm, (cx - lw // 2, H2 - 170))

    return im2.resize((480, height), Image.Resampling.LANCZOS)


def rgba_to_bgra_bytes(im: Image.Image) -> bytes:
    r, g, b, a = im.convert("RGBA").split()
    return Image.merge("RGBA", (b, g, r, a)).tobytes()


orig_bin = open(ORIG_LOGO, "rb").read()
magic, orig_dsize = struct.unpack_from("<II", orig_bin, 0)
assert magic == 0x58881688
orig_hdr = bytearray(orig_bin[:512])
orig_payload = orig_bin[512 : 512 + orig_dsize]
cert_start = 512 + ((orig_dsize + 15) & ~15)
orig_certs = orig_bin[cert_start:0x130376]
assert orig_certs[:4] == struct.pack("<I", 0x58881688) and b"cert1" in orig_certs[:32]

num_blocks, orig_total_len = struct.unpack_from("<II", orig_payload, 0)
assert num_blocks == 60
orig_offsets = [struct.unpack_from("<I", orig_payload, 8 + i * 4)[0] for i in range(num_blocks)] + [orig_total_len]

boot_logo_im = render_boot_frame()
boot_logo_bgra = rgba_to_bgra_bytes(boot_logo_im)
splash_ring_im = render_lk_charging_frame(854, mode="splash_ring")
splash_ring_bgra = rgba_to_bgra_bytes(splash_ring_im)

new_zchunks = []
for i in range(num_blocks):
    orig_raw = zlib.decompress(orig_payload[orig_offsets[i] : orig_offsets[i + 1]])
    exp_len = len(orig_raw)
    if i in (0, 38):
        raw_new = boot_logo_bgra
    elif i == 2:
        raw_new = splash_ring_bgra
    elif i == 1:
        raw_new = rgba_to_bgra_bytes(render_lk_charging_frame(854, level=0.50, mode="charge"))
    elif i == 3:
        raw_new = rgba_to_bgra_bytes(render_lk_charging_frame(854, level=0.0, mode="error"))
    elif 15 <= i <= 24:
        raw_new = bytes([A17_GREEN[2], A17_GREEN[1], A17_GREEN[0], 255]) * (exp_len // 4)
    elif 25 <= i <= 35:
        lvl = 0.08 + (i - 25) * (0.92 / 10.0)
        raw_new = rgba_to_bgra_bytes(render_lk_charging_frame(854, level=lvl, mode="charge"))
    elif i in (37, 42):
        raw_new = rgba_to_bgra_bytes(render_lk_charging_frame(854, level=1.0, mode="charge", show_100=True))
    elif i in (39, 40):
        raw_new = rgba_to_bgra_bytes(render_lk_charging_frame(800, level=0.08, mode="low"))
    elif i == 41:
        raw_new = rgba_to_bgra_bytes(render_lk_charging_frame(800, level=0.08, mode="plug"))
    elif 43 <= i <= 48:
        lvl = 0.16 + (i - 43) * (0.84 / 5.0)
        raw_new = rgba_to_bgra_bytes(render_lk_charging_frame(854, level=lvl, mode="charge"))
    else:
        raw_new = orig_raw
    assert len(raw_new) == exp_len, f"Slot {i} size mismatch"
    new_zchunks.append(zlib.compress(raw_new, level=9))

cur_off = 8 + num_blocks * 4
new_offsets = []
for zc in new_zchunks:
    new_offsets.append(cur_off)
    cur_off += len(zc)
new_total_len = cur_off

new_payload = bytearray(struct.pack("<II", num_blocks, new_total_len))
for off in new_offsets:
    new_payload += struct.pack("<I", off)
for zc in new_zchunks:
    new_payload += zc

new_hdr = bytearray(orig_hdr)
struct.pack_into("<I", new_hdr, 4, new_total_len)
pad_align = ((new_total_len + 15) & ~15) - new_total_len
logo_out = bytes(new_hdr) + bytes(new_payload) + (b"\x00" * pad_align) + orig_certs
if len(logo_out) % 4096 != 0:
    logo_out += b"\x00" * (4096 - (len(logo_out) % 4096))
assert len(logo_out) <= len(orig_bin)
open(OUT_LOGO_BIN, "wb").write(logo_out)
print(f"  Built logo_a17_v11.bin ({len(logo_out)} bytes, payload={new_total_len} bytes)")

# --- 5. Write fixed V11 charger.rc (permissive init_gsi domain -> DRM /dev/dri/card0 + suspend!) ---
with open(OUT_CHARGER_RC, "w", encoding="ascii", newline="\n") as f:
    f.write("""# Unihertz Jelly Star (MT6789) Offline Charging Service (V11)
# Uses permissive init_gsi domain so /system/bin/charger can access MTK DRM
# (/dev/dri/card0, labeled dri_device) and LCD backlight cleanly, then blank &
# suspend after animation cycles so 0%-drained batteries charge efficiently.

on charger
    chmod 0660 /dev/dri/card0
    chown system system /dev/dri/card0
    chmod 0666 /sys/class/leds/lcd-backlight/brightness

service charger /system/bin/charger
    class charger
    user root
    group root system shell input graphics wakelock
    capabilities SYS_BOOT SYS_TTY_CONFIG BLOCK_SUSPEND
    seclabel u:r:init_gsi:s0
    file /dev/kmsg w
""")
print(f"  Wrote V11 charger.rc ({os.path.getsize(OUT_CHARGER_RC)} bytes)")

# --- 6. Build visual composite preview showing exact on-screen look with simulated percent_display! ---
def sim_percent_overlay(frame_rgb: Image.Image, text: str) -> Image.Image:
    full = Image.new("RGB", (480, 854), (0, 0, 0))
    full.paste(frame_rgb, ((480 - 360) // 2, (854 - 360) // 2))
    # Simulate minui gr_text(c, c) using exact font_img row 0!
    tw = len(text) * CHAR_W
    sx = (480 - tw) // 2
    sy = (854 - CHAR_H) // 2
    rgba = full.convert("RGBA")
    for idx, ch in enumerate(text):
        ci = ord(ch) - 32
        glyph_a = font_img.crop((ci * CHAR_W, 0, (ci + 1) * CHAR_W, CHAR_H))
        glyph_rgba = Image.merge("RGBA", (
            Image.new("L", (CHAR_W, CHAR_H), 248),
            Image.new("L", (CHAR_W, CHAR_H), 249),
            Image.new("L", (CHAR_W, CHAR_H), 250),
            glyph_a,
        ))
        rgba.alpha_composite(glyph_rgba, (sx + idx * CHAR_W, sy))
    return rgba.convert("RGB")


preview_cards = [
    ("LK Splash (Slot 2)", splash_ring_im.convert("RGB")),
    ("Charging 12% (f0)", sim_percent_overlay(sample_frames[(0, 0)], "12%")),
    ("Charging 38% (f3)", sim_percent_overlay(sample_frames[(1, 3)], "38%")),
    ("Charging 68% (f0)", sim_percent_overlay(sample_frames[(2, 0)], "68%")),
    ("Charging 91% (f3)", sim_percent_overlay(sample_frames[(3, 3)], "91%")),
    ("Full 100% (closed!)", sim_percent_overlay(sample_frames[(4, 0)], "100%")),
]
show = Image.new("RGB", (1120, 360), (20, 22, 26))
sd = ImageDraw.Draw(show)
for i, (label, img) in enumerate(preview_cards):
    x = 16 + i * 182
    thumb = img.resize((166, int(round(166 * 854 / 480))), Image.Resampling.LANCZOS)
    sd.rounded_rectangle((x - 2, 36, x + 168, 38 + thumb.height + 2), radius=10, outline=(66, 72, 80), width=2)
    show.paste(thumb, (x, 38))
    sd.text((x + 4, 12), label, fill=(245, 225, 130))

prev_path = os.path.join(WORK, "v11_charger_preview.png")
show.save(prev_path)
print("Saved V11 charger visual preview:", prev_path)
