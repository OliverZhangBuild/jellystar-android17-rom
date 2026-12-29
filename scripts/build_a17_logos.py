#!/usr/bin/env python3
import io
import math
import os
import struct
import subprocess
import zipfile
import zlib
from PIL import Image, ImageDraw, ImageFilter

WORK = os.environ.get("WORK_DIR", ".") + "/logo_work"
OUT_DIR = os.environ.get("WORK_DIR", ".") + "/build/patched_files"
ORIG_LOGO = os.environ.get("WORK_DIR", ".") + "/pulled/logo_orig.bin"

OUT_LOGO_BIN = os.path.join(OUT_DIR, "logo_a17.bin")
OUT_BOOTANIM = os.path.join(OUT_DIR, "bootanimation.zip")
OUT_BAT_SCALE = os.path.join(OUT_DIR, "battery_scale.png")
OUT_BAT_FAIL = os.path.join(OUT_DIR, "battery_fail.png")
OUT_CHARGER_RC = os.path.join(OUT_DIR, "charger.rc")

os.makedirs(WORK, exist_ok=True)
os.makedirs(OUT_DIR, exist_ok=True)

# --- 1. Render high-res (512px+) master layers from Android 17 built-in SVGs ---
mono_svg = open(os.path.join(WORK, "a17_mono.svg")).read()
# Recolor monochrome SVG to crisp white (#FFFFFF) so we can tint cleanly to any RGB with exact alpha
mono_white_svg = mono_svg.replace('fill="#000000"', 'fill="#ffffff"').replace('fill="#6ddc84"', 'fill="#ffffff"')
# Actually replace any non-none fill="#xxxxxx" with fill="#ffffff"
import re
mono_white_svg = re.sub(r'fill="#[0-9a-fA-F]{6}"', 'fill="#ffffff"', mono_svg)
open(os.path.join(WORK, "a17_mono_white.svg"), "w").write(mono_white_svg)

logotype_svg = open(os.path.join(WORK, "android_logotype.svg")).read()
logotype_white_svg = re.sub(r'fill="#[0-9a-fA-F]{6}"', 'fill="#ffffff"', logotype_svg)
open(os.path.join(WORK, "android_logotype_white.svg"), "w").write(logotype_white_svg)

subprocess.check_call(["resvg", "-w", "512", "-h", "512", os.path.join(WORK, "a17_mono_white.svg"), os.path.join(WORK, "a17_mono_512.png")])
subprocess.check_call(["resvg", "-w", "870", "-h", "192", os.path.join(WORK, "android_logotype_white.svg"), os.path.join(WORK, "logotype_870.png")])

emblem_master = Image.open(os.path.join(WORK, "a17_mono_512.png")).convert("RGBA")
# Crop emblem tight to its visible bounding box and center in a square 512x512 canvas so rotation is 100% wobble-free!
bbox = emblem_master.getbbox()
emblem_crop = emblem_master.crop(bbox)
# Scale cropped emblem so outer circle diameter = 440px inside 512x512
cw, ch = emblem_crop.size
scale_f = 440.0 / max(cw, ch)
nw, nh = int(round(cw * scale_f)), int(round(ch * scale_f))
emblem_norm = Image.new("RGBA", (512, 512), (0, 0, 0, 0))
emblem_norm.paste(emblem_crop.resize((nw, nh), Image.Resampling.LANCZOS), ((512 - nw) // 2, (512 - nh) // 2))

logotype_master = Image.open(os.path.join(WORK, "logotype_870.png")).convert("RGBA")
lbbox = logotype_master.getbbox()
logotype_crop = logotype_master.crop(lbbox)

A17_GREEN = (61, 219, 132)     # #3DDB84 Android 17 signature mint-green
A17_WHITE = (248, 249, 250)    # #F8F9FA crisp soft white
A17_CORAL = (242, 139, 130)    # #F28B82 Material low-battery coral
A17_TRACK = (60, 64, 67)       # #3C4043 subtle dark outline


def tint_rgba(mask_rgba: Image.Image, rgb: tuple, alpha_mul: float = 1.0) -> Image.Image:
    _, _, _, a = mask_rgba.split()
    if alpha_mul != 1.0:
        a = a.point(lambda p: max(0, min(255, int(round(p * alpha_mul)))))
    r = Image.new("L", mask_rgba.size, rgb[0])
    g = Image.new("L", mask_rgba.size, rgb[1])
    b = Image.new("L", mask_rgba.size, rgb[2])
    return Image.merge("RGBA", (r, g, b, a))


def render_boot_frame(angle_deg: float = 0.0, glow_strength: float = 0.0, shimmer_pos: float = -1.0) -> Image.Image:
    """Render a 480x854 minimalist Android 17 boot screen."""
    canvas = Image.new("RGBA", (480, 854), (0, 0, 0, 255))

    # Optional subtle emerald ambient halo behind emblem during bootanimation
    cx, cy = 240, 358
    if glow_strength > 0.01:
        glow = Image.new("RGBA", (240, 240), (0, 0, 0, 0))
        gd = ImageDraw.Draw(glow)
        alpha = int(round(34 * glow_strength))
        gd.ellipse((46, 46, 194, 194), fill=(61, 219, 132, alpha))
        glow = glow.filter(ImageFilter.GaussianBlur(radius=26))
        canvas.alpha_composite(glow, (cx - 120, cy - 120))

    # Rotate 512x512 master emblem cleanly with BICUBIC, then 4x LANCZOS downsample to 124x124
    rot = emblem_norm.rotate(-angle_deg, resample=Image.Resampling.BICUBIC) if angle_deg != 0.0 else emblem_norm
    emblem_small = tint_rgba(rot.resize((124, 124), Image.Resampling.LANCZOS), A17_GREEN)
    canvas.alpha_composite(emblem_small, (cx - 62, cy - 62))

    # Bottom 'android' wordmark: 132px wide, preserving exact aspect ratio
    lw = 132
    lh = int(round(logotype_crop.height * (lw / logotype_crop.width)))
    logo_resized = logotype_crop.resize((lw, lh), Image.Resampling.LANCZOS)
    word_base = tint_rgba(logo_resized, (232, 234, 237), 0.92 if shimmer_pos >= 0 else 0.95)

    if shimmer_pos >= 0.0:
        # Soft luminous highlight sweeping across 'android' wordmark
        sx_center = shimmer_pos * (lw + 60) - 30
        px_word = word_base.load()
        for x in range(lw):
            dist = abs(x - sx_center)
            if dist < 34:
                t = 0.5 * (1.0 + math.cos(math.pi * dist / 34.0))
                r = int(round(232 * (1 - 0.35 * t) + 61 * (0.35 * t)))
                g = int(round(234 * (1 - 0.35 * t) + 219 * (0.35 * t)))
                b = int(round(237 * (1 - 0.35 * t) + 132 * (0.35 * t)))
                for y in range(lh):
                    _, _, _, a0 = px_word[x, y]
                    if a0:
                        px_word[x, y] = (min(255, r + int(22 * t)), min(255, g + int(20 * t)), min(255, b + int(18 * t)), min(255, int(a0 + 20 * t)))

    canvas.alpha_composite(word_base, ((480 - lw) // 2, 736 - lh // 2))
    return canvas


def draw_bolt_2x(draw: ImageDraw.ImageDraw, cx: int, cy: int, scale: float, color: tuple):
    pts = [
        (cx + int(4 * scale), cy - int(28 * scale)),
        (cx - int(16 * scale), cy + int(4 * scale)),
        (cx - int(1 * scale), cy + int(4 * scale)),
        (cx - int(6 * scale), cy + int(28 * scale)),
        (cx + int(16 * scale), cy - int(4 * scale)),
        (cx + int(1 * scale), cy - int(4 * scale)),
    ]
    draw.polygon(pts, fill=color)


def render_charging_frame(
    height: int = 854,
    level: float = 0.65,
    mode: str = "charge",  # "charge", "ring", "error", "low", "plug"
    show_100_badge: bool = False,
) -> Image.Image:
    """Render minimalist Android 17 charging / battery status frame at 2x supersampling."""
    W2, H2 = 480 * 2, height * 2
    im2 = Image.new("RGBA", (W2, H2), (0, 0, 0, 255))
    d = ImageDraw.Draw(im2)

    cx = W2 // 2
    # Small Android 17 spiral mark at top-center
    emb_sz = 92
    emb_col = A17_CORAL if mode in ("error", "low", "plug") else A17_GREEN
    emb = tint_rgba(emblem_norm.resize((emb_sz, emb_sz), Image.Resampling.LANCZOS), emb_col, 0.95)
    im2.alpha_composite(emb, (cx - emb_sz // 2, int(H2 * 0.22)))

    if mode == "ring":
        # Minimalist circular charging ring (for Slot 2)
        cy = int(H2 * 0.50)
        rad = 152
        d.ellipse((cx - rad, cy - rad, cx + rad, cy + rad), outline=A17_TRACK + (255,), width=12)
        d.arc((cx - rad, cy - rad, cx + rad, cy + rad), start=-90, end=205, fill=A17_GREEN + (255,), width=12)
        draw_bolt_2x(d, cx, cy, 1.8, A17_WHITE + (255,))
    else:
        # Minimalist flat rounded-pill battery centered on screen
        bw, bh = 216, 376
        bx0 = cx - bw // 2
        by0 = int(H2 * 0.33)
        bx1 = bx0 + bw
        by1 = by0 + bh

        # Top terminal cap
        tw, th = 68, 16
        d.rounded_rectangle((cx - tw // 2, by0 - th - 6, cx + tw // 2, by0 - 4), radius=7, fill=(130, 136, 142, 255))

        # Outer battery rounded body
        border_col = A17_CORAL + (255,) if mode == "error" else (110, 116, 122, 255)
        d.rounded_rectangle((bx0, by0, bx1, by1), radius=42, outline=border_col, width=8)

        # Inner fill
        pad = 18
        ix0, iy0, ix1, iy1 = bx0 + pad, by0 + pad, bx1 - pad, by1 - pad
        max_fh = iy1 - iy0
        lvl = max(0.0, min(1.0, level))
        if lvl > 0.01 and mode != "error":
            fh = max(28, int(round(max_fh * lvl)))
            fy0 = iy1 - fh
            fcol = A17_CORAL + (255,) if mode in ("low", "plug") else A17_GREEN + (255,)
            d.rounded_rectangle((ix0, fy0, ix1, iy1), radius=26, fill=fcol)

        bcy = (by0 + by1) // 2
        if mode == "error":
            # Clean exclamation mark inside battery
            d.rounded_rectangle((cx - 7, bcy - 54, cx + 7, bcy + 14), radius=7, fill=A17_CORAL + (255,))
            d.ellipse((cx - 8, bcy + 30, cx + 8, bcy + 46), fill=A17_CORAL + (255,))
        else:
            bolt_col = (18, 22, 20, 255) if lvl >= 0.58 else A17_WHITE + (255,)
            draw_bolt_2x(d, cx, bcy, 1.55, bolt_col)

        if mode == "plug":
            # Clean minimalist USB-C plug icon below battery
            py = by1 + 56
            d.rounded_rectangle((cx - 22, py, cx + 22, py + 38), radius=10, outline=A17_WHITE + (220,), width=5)
            d.line((cx - 10, py - 14, cx - 10, py), fill=A17_WHITE + (220,), width=5)
            d.line((cx + 10, py - 14, cx + 10, py), fill=A17_WHITE + (220,), width=5)
            d.line((cx, py + 38, cx, py + 62), fill=A17_WHITE + (220,), width=5)

        if show_100_badge:
            # Subtle clean pill indicator dot below battery showing full charge
            py = by1 + 48
            d.rounded_rectangle((cx - 36, py, cx + 36, py + 12), radius=6, fill=A17_GREEN + (255,))

    # Bottom tiny 'android' wordmark for cohesive OEM polish (only on 480x854 frames)
    if height == 854:
        lw = 180
        lh = int(round(logotype_crop.height * (lw / logotype_crop.width)))
        wm = tint_rgba(logotype_crop.resize((lw, lh), Image.Resampling.LANCZOS), (154, 160, 166), 0.55)
        im2.alpha_composite(wm, (cx - lw // 2, H2 - 170))

    return im2.resize((480, height), Image.Resampling.LANCZOS)


def rgba_to_bgra_bytes(im: Image.Image) -> bytes:
    rgba = im.convert("RGBA")
    r, g, b, a = rgba.split()
    bgra = Image.merge("RGBA", (b, g, r, a))
    return bgra.tobytes()


# --- 2. Build patched MTK logo_a17.bin (all 60 slots!) ---
orig_bin = open(ORIG_LOGO, "rb").read()
magic, orig_dsize = struct.unpack_from("<II", orig_bin, 0)
assert magic == 0x58881688
orig_hdr = bytearray(orig_bin[:512])
orig_payload = orig_bin[512 : 512 + orig_dsize]
# Extract original cert1+cert2 tail starting at 0x12f4f0..0x130375
cert_start = 512 + ((orig_dsize + 15) & ~15)
cert_end = 0x130376
orig_certs = orig_bin[cert_start:cert_end]
assert orig_certs[:4] == struct.pack("<I", 0x58881688) and b"cert1" in orig_certs[:32], "Missing cert1 block!"

num_blocks, orig_total_len = struct.unpack_from("<II", orig_payload, 0)
assert num_blocks == 60
orig_offsets = [struct.unpack_from("<I", orig_payload, 8 + i * 4)[0] for i in range(num_blocks)] + [orig_total_len]

boot_logo_im = render_boot_frame(angle_deg=0.0, glow_strength=0.0, shimmer_pos=-1.0)
boot_logo_im.save(os.path.join(WORK, "new_slot00_boot.png"))
boot_logo_bgra = rgba_to_bgra_bytes(boot_logo_im)
assert len(boot_logo_bgra) == 480 * 854 * 4

new_zchunks = []
preview_slots = {}

for i in range(num_blocks):
    orig_z = orig_payload[orig_offsets[i] : orig_offsets[i + 1]]
    orig_raw = zlib.decompress(orig_z)
    exp_len = len(orig_raw)

    if i in (0, 38):
        # Power-on bootloader logo (0) & kernel handoff logo (38)
        raw_new = boot_logo_bgra
        preview_slots[i] = boot_logo_im
    elif i == 1:
        im = render_charging_frame(854, level=0.50, mode="charge")
        raw_new = rgba_to_bgra_bytes(im)
        preview_slots[i] = im
    elif i == 2:
        im = render_charging_frame(854, level=0.75, mode="ring")
        raw_new = rgba_to_bgra_bytes(im)
        preview_slots[i] = im
    elif i == 3:
        im = render_charging_frame(854, level=0.0, mode="error")
        raw_new = rgba_to_bgra_bytes(im)
        preview_slots[i] = im
    elif 15 <= i <= 24:
        # 10 battery fill bar sprites (3240 pixels = 12960 bytes): flat Android 17 green BGRA
        px_bgra = bytes([A17_GREEN[2], A17_GREEN[1], A17_GREEN[0], 255])
        raw_new = px_bgra * (exp_len // 4)
    elif 25 <= i <= 35:
        # 11 progressive charging levels (5% -> 100%)
        lvl = 0.06 + (i - 25) * (0.94 / 10.0)
        im = render_charging_frame(854, level=lvl, mode="charge")
        raw_new = rgba_to_bgra_bytes(im)
        if i in (25, 30, 35):
            preview_slots[i] = im
    elif i == 37:
        im = render_charging_frame(854, level=1.0, mode="charge", show_100_badge=True)
        raw_new = rgba_to_bgra_bytes(im)
        preview_slots[i] = im
    elif i in (39, 40):
        im = render_charging_frame(800, level=0.08, mode="low")
        raw_new = rgba_to_bgra_bytes(im)
        if i == 39:
            preview_slots[i] = im
    elif i == 41:
        im = render_charging_frame(800, level=0.08, mode="plug")
        raw_new = rgba_to_bgra_bytes(im)
        preview_slots[i] = im
    elif i == 42:
        im = render_charging_frame(854, level=1.0, mode="charge", show_100_badge=True)
        raw_new = rgba_to_bgra_bytes(im)
        preview_slots[i] = im
    elif 43 <= i <= 48:
        # 6 progressive charging animation frames (15% -> 100%)
        lvl = 0.15 + (i - 43) * (0.85 / 5.0)
        im = render_charging_frame(854, level=lvl, mode="charge")
        raw_new = rgba_to_bgra_bytes(im)
        if i in (43, 46, 48):
            preview_slots[i] = im
    else:
        # Keep crisp white percentage digit sprites (Slots 4..14, 36, 49..59)
        raw_new = orig_raw

    assert len(raw_new) == exp_len, f"Slot {i} raw size mismatch: {len(raw_new)} != {exp_len}"
    new_zchunks.append(zlib.compress(raw_new, level=9))

# Assemble MTK LOGO resource table
table_hdr_size = 8 + num_blocks * 4
cur_off = table_hdr_size
new_offsets = []
for zc in new_zchunks:
    new_offsets.append(cur_off)
    cur_off += len(zc)
new_total_len = cur_off

new_payload = bytearray()
new_payload += struct.pack("<II", num_blocks, new_total_len)
for off in new_offsets:
    new_payload += struct.pack("<I", off)
for zc in new_zchunks:
    new_payload += zc
assert len(new_payload) == new_total_len

# Build final logo_a17.bin with updated dsize in 512-byte MTK header + 16-byte aligned cert1/cert2 tail
new_hdr = bytearray(orig_hdr)
struct.pack_into("<I", new_hdr, 4, new_total_len)
pad_align = ((new_total_len + 15) & ~15) - new_total_len
logo_out = bytes(new_hdr) + bytes(new_payload) + (b"\x00" * pad_align) + orig_certs
# Pad up to 4096-byte block alignment cleanly with 0x00
if len(logo_out) % 4096 != 0:
    logo_out += b"\x00" * (4096 - (len(logo_out) % 4096))
assert len(logo_out) <= len(orig_bin), "New logo.bin exceeds partition size!"
open(OUT_LOGO_BIN, "wb").write(logo_out)
print(f"Built logo_a17.bin: total_file={len(logo_out)} bytes, payload={new_total_len} bytes (was {orig_dsize} bytes)")

# Verify round-trip decompression of all 60 slots in OUT_LOGO_BIN
v_bin = open(OUT_LOGO_BIN, "rb").read()
v_magic, v_dsize = struct.unpack_from("<II", v_bin, 0)
assert v_magic == 0x58881688 and v_dsize == new_total_len
v_pay = v_bin[512 : 512 + v_dsize]
v_n, v_tot = struct.unpack_from("<II", v_pay, 0)
assert v_n == 60 and v_tot == new_total_len
v_offs = [struct.unpack_from("<I", v_pay, 8 + k * 4)[0] for k in range(60)] + [v_tot]
for k in range(60):
    orig_len = len(zlib.decompress(orig_payload[orig_offsets[k] : orig_offsets[k + 1]]))
    dec_len = len(zlib.decompress(v_pay[v_offs[k] : v_offs[k + 1]]))
    assert dec_len == orig_len
print("Verified all 60 slots in logo_a17.bin decompress to exact original byte sizes!")

# --- 3. Build 480x854 @ 30fps ZIP_STORED bootanimation.zip ---
if os.path.exists(OUT_BOOTANIM):
    os.remove(OUT_BOOTANIM)

with zipfile.ZipFile(OUT_BOOTANIM, "w", compression=zipfile.ZIP_STORED) as zf:
    desc = "480 854 30\np 1 0 part0\np 0 0 part1\n"
    zi = zipfile.ZipInfo("desc.txt")
    zi.compress_type = zipfile.ZIP_STORED
    zf.writestr(zi, desc.encode("ascii"))

    # part0: 12 frames transitioning seamlessly from exact Slot 0 / Slot 38 static boot frame!
    for f in range(12):
        t = f / 11.0
        im = render_boot_frame(angle_deg=0.0, glow_strength=t * 0.75, shimmer_pos=-1.0)
        # Quantize to 8-bit RGB/P PNG for compact fast decoding
        rgb = im.convert("RGB")
        buf = io.BytesIO()
        rgb.save(buf, format="PNG", optimize=True)
        zi = zipfile.ZipInfo(f"part0/{f:03d}.png")
        zi.compress_type = zipfile.ZIP_STORED
        zf.writestr(zi, buf.getvalue())

    # part1: 48 frames (1.6s @ 30fps) smooth 360-deg Android 17 spiral rotation + soft shimmer
    for f in range(48):
        ang = (f / 48.0) * 360.0
        glow = 0.75 + 0.25 * math.sin(2.0 * math.pi * f / 48.0)
        shim = (f / 48.0) * 1.4 if f < 34 else -1.0
        im = render_boot_frame(angle_deg=ang, glow_strength=glow, shimmer_pos=shim)
        if f in (0, 12, 24):
            im.save(os.path.join(WORK, f"bootanim_part1_{f:02d}.png"))
        rgb = im.convert("RGB")
        buf = io.BytesIO()
        rgb.save(buf, format="PNG", optimize=True)
        zi = zipfile.ZipInfo(f"part1/{f:03d}.png")
        zi.compress_type = zipfile.ZIP_STORED
        zf.writestr(zi, buf.getvalue())

# Verify every entry in bootanimation.zip is ZIP_STORED (compress_type == 0)
with zipfile.ZipFile(OUT_BOOTANIM, "r") as zf:
    for info in zf.infolist():
        assert info.compress_type == zipfile.ZIP_STORED, f"Compressed entry {info.filename}!"
print(f"Built ZIP_STORED bootanimation.zip (480x854 @ 30fps, 60 frames): {os.path.getsize(OUT_BOOTANIM)} bytes")

# --- 4. Build minimalist Android 17 charger battery_scale.png (120x1116, 6 frames + tEXt Frames=6) & battery_fail.png ---
def make_charger_sprite_frame(fill_frac: float, fail: bool = False) -> Image.Image:
    # Render at 2x (240x372) then downsample to 120x186 grayscale
    W2, H2 = 240, 372
    im = Image.new("L", (W2, H2), 0)
    d = ImageDraw.Draw(im)
    # Top cap
    d.rounded_rectangle((88, 12, 152, 28), radius=7, fill=195)
    # Rounded pill body
    d.rounded_rectangle((24, 34, 216, 356), radius=38, outline=235, width=10)
    if fail:
        d.rounded_rectangle((112, 122, 128, 218), radius=8, fill=255)
        d.ellipse((111, 238, 129, 256), fill=255)
    else:
        pad = 22
        ix0, iy0, ix1, iy1 = 24 + pad, 34 + pad, 216 - pad, 356 - pad
        fill_top = iy1 + 10
        if fill_frac > 0.01:
            fh = max(24, int(round((iy1 - iy0) * fill_frac)))
            fill_top = iy1 - fh
            d.rounded_rectangle((ix0, fill_top, ix1, iy1), radius=22, fill=255)
        # Split-contrast lightning bolt: white above fill_top, dark inside white fill!
        bolt_mask = Image.new("L", (W2, H2), 0)
        bd = ImageDraw.Draw(bolt_mask)
        cx, cy = 120, 195
        sc = 1.25
        pts = [
            (cx + int(4 * sc), cy - int(28 * sc)),
            (cx - int(16 * sc), cy + int(4 * sc)),
            (cx - int(1 * sc), cy + int(4 * sc)),
            (cx - int(6 * sc), cy + int(28 * sc)),
            (cx + int(16 * sc), cy - int(4 * sc)),
            (cx + int(1 * sc), cy - int(4 * sc)),
        ]
        bd.polygon(pts, fill=255)
        px_im = im.load()
        px_bm = bolt_mask.load()
        for y in range(cy - 45, cy + 45):
            for x in range(cx - 30, cx + 30):
                bm = px_bm[x, y]
                if bm:
                    target = 18 if px_im[x, y] > 128 else 255
                    px_im[x, y] = int((px_im[x, y] * (255 - bm) + target * bm) // 255)
    return im.resize((120, 186), Image.Resampling.LANCZOS)


def inject_png_text_chunk(png_bytes: bytes, key: str, val: str) -> bytes:
    payload = key.encode("latin1") + b"\x00" + val.encode("latin1")
    crc = zlib.crc32(b"tEXt" + payload) & 0xFFFFFFFF
    chunk = struct.pack(">I4s", len(payload), b"tEXt") + payload + struct.pack(">I", crc)
    # Insert right before first IDAT
    pos = 8
    while pos < len(png_bytes):
        ln, ctype = struct.unpack_from(">I4s", png_bytes, pos)
        if ctype == b"IDAT":
            return png_bytes[:pos] + chunk + png_bytes[pos:]
        pos += 12 + ln
    raise RuntimeError("IDAT not found")


scale_sheet = Image.new("L", (120, 186 * 6), 0)
for idx, frac in enumerate([0.0, 0.20, 0.40, 0.60, 0.80, 1.00]):
    scale_sheet.paste(make_charger_sprite_frame(frac, fail=False), (0, idx * 186))

buf_scale = io.BytesIO()
scale_sheet.save(buf_scale, format="PNG")
scale_png = inject_png_text_chunk(buf_scale.getvalue(), "Frames", "6")
open(OUT_BAT_SCALE, "wb").write(scale_png)

fail_im = make_charger_sprite_frame(0.0, fail=True)
fail_im.save(OUT_BAT_FAIL, format="PNG")

with open(OUT_CHARGER_RC, "w") as f:
    f.write("""service charger /system/bin/charger
    class charger
    user system
    group system shell input graphics wakelock
    capabilities SYS_BOOT
    file /dev/kmsg w
""")
print(f"Built battery_scale.png ({len(scale_png)} bytes, Frames=6), battery_fail.png, and charger.rc")

# --- 5. Build visual showcase sheet for inspection ---
show = Image.new("RGB", (1020, 620), (22, 22, 26))
sd = ImageDraw.Draw(show)
cards = [
    ("1. Boot Logo (Slot 0 & 38)", preview_slots[0]),
    ("2. BootAnim Frame 12 (480x854)", Image.open(os.path.join(WORK, "bootanim_part1_12.png"))),
    ("3. Charge Ring (Slot 2)", preview_slots[2]),
    ("4. Charging 50% (Slot 1/30)", preview_slots[1]),
    ("5. Charging 100% (Slot 37/42)", preview_slots[37]),
    ("6. Low Battery (Slot 41)", preview_slots[41]),
]
for idx, (title, im) in enumerate(cards):
    x = 15 + idx * 166
    thumb = im.convert("RGB").resize((154, int(im.height * 154 / 480)), Image.Resampling.LANCZOS)
    # Draw subtle phone bezel frame
    sd.rounded_rectangle((x - 2, 38, x + 156, 40 + thumb.height + 2), radius=10, outline=(70, 74, 80), width=2)
    show.paste(thumb, (x, 40))
    sd.text((x, 14), title, fill=(255, 225, 110))

# Also show userspace charger battery_scale frames horizontally at bottom
sd.text((15, 345), "7. Userspace /system/bin/charger frames (battery_scale.png 0%..100% + battery_fail.png):", fill=(255, 225, 110))
for idx in range(6):
    fr = scale_sheet.crop((0, idx * 186, 120, (idx + 1) * 186)).convert("RGB").resize((84, 130), Image.Resampling.LANCZOS)
    show.paste(fr, (20 + idx * 110, 372))
show.paste(fail_im.convert("RGB").resize((84, 130), Image.Resampling.LANCZOS), (20 + 6 * 110, 372))

show.save(os.path.join(WORK, "new_logos_showcase.png"))
print("Saved visual showcase:", os.path.join(WORK, "new_logos_showcase.png"))
