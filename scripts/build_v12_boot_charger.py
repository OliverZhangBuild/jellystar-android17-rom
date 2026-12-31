#!/usr/bin/env python3
"""
V12 Visual Asset Generator for Unihertz Jelly Star (MT6789, 480x854 @ 60Hz):
  1. Android Jelly Bean (4.1-4.3) nostalgia BootAnimation (480x854 @ 30fps, ZIP_STORED)
     - Seamless part0 (intro unfurl from Slot 0/38 splash) + part1 (infinite 3D orbit loop)
     - Analytical SDF translucent glossy floating jelly beans, swirling ribbons, 4-point star
  2. Clean single-ring-only Offline Charging Animation (NO Android 17 logo, NO bolt inside!)
     - 40 frames (5 SOC tiers x 8 frames) encoded in Android libminui row-interlaced 24-bit RGB
     - Pure #000000 interior with crisp dead-centered live percentage via font_percent.png
     - 6-frame row-interlaced fallback for /system/etc/res/images/charger/
  3. MT6789 logo_v12.bin (all 60 slots preserving exact original sizes, header & cert1/cert2)
     - Slots 0 & 38: minimalist Jelly Bean dark star splash (matches bootanimation part0/000.png)
     - Slot 2 & battery slots: clean ring-only charging graphics (ZERO Android 17 logo!)
  4. Contact-sheet previews in assets/ + boot_charger_spec.json in v12_staging/
"""
import argparse
import hashlib
import io
import json
import math
import os
import re
import shutil
import struct
import subprocess
import tempfile
import zipfile
import zlib
from typing import Dict, List, Tuple

import numpy as np
from PIL import Image, ImageDraw, ImageFont

REPO_ROOT = "/home/oz/jellystar-android17-rom"
ORIG_LOGO_DEFAULT = "/home/oz/jellystar_work/pulled/logo_orig.bin"
STAGING_DEFAULT = "/home/oz/jellystar_work/build/v12_staging"
REPO_ANIM_TXT = os.path.join(REPO_ROOT, "system", "charger", "animation.txt")
PREVIEW_BOOT = os.path.join(REPO_ROOT, "assets", "v12_bootanim_preview.png")
PREVIEW_CHARGER = os.path.join(REPO_ROOT, "assets", "v12_charger_preview.png")
LOGOTYPE_SVG = os.path.join(REPO_ROOT, "assets", "android_logotype.svg")

FONT_SANS_REG = "/usr/share/fonts/Adwaita/AdwaitaSans-Regular.ttf"
FONT_SANS_MED = "/usr/share/fonts/noto/NotoSans-Medium.ttf"
FONT_SANS_BOLD = "/usr/share/fonts/noto/NotoSans-Bold.ttf"

# Canvas constants
BOOT_W, BOOT_H = 480, 854
BOOT_FPS = 30
PART0_FRAMES = 18  # 0.6s snappy intro unfurl from static splash
PART1_FRAMES = 60  # 2.0s mathematically seamless infinite orbit loop (pure 24-bit RGB < 8 MB)
STAR_CX, STAR_CY = 240.0, 392.0

# Signature Android Jelly Bean (4.1-4.3) / Holo palette (0..1 floats)
JB_GREEN = (164 / 255.0, 198 / 255.0, 57 / 255.0)    # #A4C639 Android Green
JB_HOLO = (51 / 255.0, 181 / 255.0, 229 / 255.0)     # #33B5E5 Holo Blue / Cyan
JB_CORAL = (255 / 255.0, 68 / 255.0, 68 / 255.0)     # #FF4444 Coral Red
JB_AMBER = (255 / 255.0, 187 / 255.0, 51 / 255.0)    # #FFBB33 Warm Amber Gold
JB_VIOLET = (170 / 255.0, 102 / 255.0, 204 / 255.0)  # #AA66CC Soft Violet
JB_MINT = (44 / 255.0, 224 / 255.0, 184 / 255.0)     # #2CE0B8 Starlight Aqua
JB_EMERALD = (52 / 255.0, 211 / 255.0, 153 / 255.0)  # #34D399 Full-charge Emerald
JB_WHITE = (248 / 255.0, 250 / 255.0, 252 / 255.0)   # #F8FAFC Crisp White

# Charger ring SOC tiers (exact 24-bit RGB byte tuples)
RING_SIZE = 360
RING_TRACK_RGB = (27, 31, 36)        # #1B1F24 ultra-subtle dark ring track
TIER_LOW_A = (255, 90, 82)           # #FF5A52 coral
TIER_LOW_B = (255, 187, 51)          # #FFBB33 amber
TIER_MID1_A = (226, 234, 244)        # warm white
TIER_MID1_B = (51, 181, 229)         # #33B5E5 Holo cyan
TIER_MID2_A = (26, 138, 214)         # deep Holo blue
TIER_MID2_B = (51, 181, 229)         # #33B5E5 Holo blue
TIER_HIGH_A = (130, 178, 42)         # deep Android green
TIER_HIGH_B = (164, 198, 57)         # #A4C639 Jelly Bean green
TIER_FULL = (52, 211, 153)           # #34D399 luminous emerald
FAIL_CORAL = (255, 90, 82)           # #FF5A52 coral error ring

# Charger minui font geometry (96 cols x 2 rows, ASCII 32..127)
CHAR_W, CHAR_H = 30, 62

# Precomputed smooth 4x4 Bayer ordered dither (prevents banding while preserving tight PNG deflate!)
_BAYER4 = (np.array([
    [ 0,  8,  2, 10],
    [12,  4, 14,  6],
    [ 3, 11,  1,  9],
    [15,  7, 13,  5],
], dtype=np.float32) / 16.0) - 0.5
_DITHER_BOOT = np.tile(_BAYER4, (BOOT_H // 4 + 1, BOOT_W // 4 + 1))[:BOOT_H, :BOOT_W]


def smoothstep(edge0: float, edge1: float, x: np.ndarray) -> np.ndarray:
    t = np.clip((x - edge0) / (edge1 - edge0 + 1e-12), 0.0, 1.0)
    return t * t * (3.0 - 2.0 * t)


def ease_out_cubic(t: float) -> float:
    u = 1.0 - max(0.0, min(1.0, t))
    return 1.0 - u * u * u


def ease_in_out_cubic(t: float) -> float:
    t = max(0.0, min(1.0, t))
    return 4.0 * t * t * t if t < 0.5 else 1.0 - ((-2.0 * t + 2.0) ** 3) / 2.0


def lerp_tuple(c0: tuple, c1: tuple, t: float) -> tuple:
    t = max(0.0, min(1.0, t))
    return (
        c0[0] + (c1[0] - c0[0]) * t,
        c0[1] + (c1[1] - c0[1]) * t,
        c0[2] + (c1[2] - c0[2]) * t,
    )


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
    raise RuntimeError("IDAT chunk not found in PNG")


def to_rgb_uint8(buf: np.ndarray, dither: np.ndarray = None, amp: float = 0.45) -> np.ndarray:
    """Clamp float 0..1 RGB buffer to uint8 while keeping exact pure black pixels at 0."""
    scaled = np.clip(buf, 0.0, 1.0) * 255.0
    if dither is not None:
        # Only dither visibly non-black glow pixels so PNG compresses pure #000000 tightly
        mask = (scaled.max(axis=2, keepdims=True) > 0.6).astype(np.float32)
        scaled = scaled + dither[:, :, None] * amp * mask
    return np.clip(np.rint(scaled), 0, 255).astype(np.uint8)


# --- 1. Build crisp vector 'android' wordmark + subtle 'JELLY STAR' footer mask ---
def build_footer_masks(work_dir: str) -> Tuple[np.ndarray, np.ndarray]:
    """Return (android_mask [BOOT_H, BOOT_W], subtitle_mask [BOOT_H, BOOT_W]) as 0..1 float32."""
    svg = open(LOGOTYPE_SVG, "r", encoding="utf-8").read()
    white_svg = re.sub(r'fill="#[0-9a-fA-F]{6}"', 'fill="#ffffff"', svg)
    tmp_svg = os.path.join(work_dir, "android_white.svg")
    tmp_png = os.path.join(work_dir, "android_white.png")
    open(tmp_svg, "w", encoding="utf-8").write(white_svg)
    subprocess.check_call(["resvg", "-w", "870", "-h", "192", tmp_svg, tmp_png])

    wm = Image.open(tmp_png).convert("RGBA")
    wm = wm.crop(wm.getbbox())
    lw = 128
    lh = int(round(wm.height * (lw / wm.width)))
    wm_small = wm.resize((lw, lh), Image.Resampling.LANCZOS)

    android_layer = Image.new("L", (BOOT_W, BOOT_H), 0)
    android_layer.paste(wm_small.split()[3], ((BOOT_W - lw) // 2, 728 - lh // 2))

    # Subtle tracked-out 'JELLY STAR' subtitle rendered at 3x supersampling for ultra crisp glyphs
    sub_3x = Image.new("L", (BOOT_W * 3, 120), 0)
    sd = ImageDraw.Draw(sub_3x)
    font = ImageFont.truetype(FONT_SANS_REG, 36)
    text = "JELLY STAR"
    tracking = 16
    advs = []
    for ch in text:
        bb = sd.textbbox((0, 0), ch, font=font)
        advs.append((ch, bb[2] - bb[0], bb[0], bb[1], bb[3]))
    total_w = sum(a[1] for a in advs) + tracking * (len(advs) - 1)
    cx = (BOOT_W * 3 - total_w) // 2
    for ch, gw, xoff, _y0, _y1 in advs:
        sd.text((cx - xoff, 28), ch, fill=255, font=font)
        cx += gw + tracking
    sub_1x = sub_3x.resize((BOOT_W, 40), Image.Resampling.LANCZOS)
    sub_layer = Image.new("L", (BOOT_W, BOOT_H), 0)
    sub_layer.paste(sub_1x, (0, 748))

    return (
        np.asarray(android_layer, dtype=np.float32) / 255.0,
        np.asarray(sub_layer, dtype=np.float32) / 255.0,
    )


# --- 2. Android Jelly Bean (4.1-4.3) 3D Orbit BootAnimation Renderer ---
# 14 gracefully spaced jelly beans across 3 tilted 3D orbits (integer harmonics -> seamless loop!)
def generate_bean_specs() -> List[Dict]:
    specs = []
    palette = [JB_GREEN, JB_HOLO, JB_CORAL, JB_AMBER, JB_VIOLET, JB_MINT]
    orbits = [
        # (n_beans, rx, ry, rz, tilt_z_deg, harm, radius_px, half_len_px, phase_off)
        (5, 168.0, 52.0, 128.0, -25.0, 1, 10.6, 9.4, 0.02),
        (5, 152.0, 62.0, 118.0, 31.0, -1, 9.6, 8.6, 0.24),
        (4, 108.0, 92.0, 92.0, 10.0, 1, 8.2, 7.2, 0.12),
    ]
    idx = 0
    for o_idx, (n_beans, rx, ry, rz, tilt_deg, harm, rad, hlen, poff) in enumerate(orbits):
        tilt = math.radians(tilt_deg)
        for j in range(n_beans):
            col = palette[(idx + o_idx * 2) % len(palette)]
            # Give every 4th bean a crisp frosty pearl sheen tint for classic JB candy sparkle
            if idx % 5 == 4:
                col = lerp_tuple(col, JB_WHITE, 0.28)
            specs.append({
                "idx": idx,
                "orbit": o_idx,
                "u0": j / float(n_beans) + poff,
                "rx": rx,
                "ry": ry,
                "rz": rz,
                "tilt": tilt,
                "harm": harm,
                "rad": rad,
                "hlen": hlen,
                "spin_harm": (1 if (idx % 2 == 0) else -1) * (1 + (idx % 2)),
                "spin0": idx * 0.87,
                "color": col,
                "phase_glow": idx * 1.13,
            })
            idx += 1
    return specs


BEAN_SPECS = generate_bean_specs()


def composite_glow_ribbon(
    buf: np.ndarray,
    rx: float,
    ry: float,
    rz: float,
    tilt_rad: float,
    theta_phase: float,
    color_a: tuple,
    color_b: tuple,
    alpha: float,
    front_pass: bool,
    samples: int = 84,
) -> None:
    """Add delicate translucent swirling Holo/Jelly Bean ribbon arc split by depth (z)."""
    if alpha <= 0.005:
        return
    ct, st = math.cos(tilt_rad), math.sin(tilt_rad)
    # Build two opposing glowing streaks around the tilted elliptical track
    for streak_off, col in ((0.0, color_a), (math.pi, color_b)):
        c_arr = np.array(col, dtype=np.float32)
        for s in range(samples):
            frac = s / float(samples - 1)
            ang = theta_phase + streak_off - frac * 2.15
            xl = rx * math.cos(ang)
            yl = ry * math.sin(ang)
            z = rz * math.sin(ang)
            if front_pass and z < 0.0:
                continue
            if (not front_pass) and z >= 0.0:
                continue
            px = STAR_CX + xl * ct - yl * st
            py = STAR_CY + xl * st + yl * ct
            depth = 0.5 + 0.5 * (z / max(rz, 1.0))
            fade = (1.0 - frac) ** 1.65
            w = alpha * fade * (0.28 + 0.72 * depth)
            if w <= 0.004:
                continue
            rad_g = 4.2 + 3.2 * depth
            pad = int(math.ceil(rad_g * 3.4))
            x0, x1 = max(0, int(px) - pad), min(BOOT_W, int(px) + pad + 1)
            y0, y1 = max(0, int(py) - pad), min(BOOT_H, int(py) + pad + 1)
            if x1 <= x0 or y1 <= y0:
                continue
            gy = np.arange(y0, y1, dtype=np.float32)[:, None] - py
            gx = np.arange(x0, x1, dtype=np.float32)[None, :] - px
            d2 = gx * gx + gy * gy
            spot = np.exp(-d2 / (2.0 * (rad_g * 0.45) ** 2)) * 0.22 + np.exp(-d2 / (2.0 * (rad_g * 0.92) ** 2)) * 0.06
            buf[y0:y1, x0:x1] += spot[:, :, None] * c_arr[None, None, :] * w


def composite_jelly_bean(
    buf: np.ndarray,
    cx: float,
    cy: float,
    scale: float,
    rad_base: float,
    hlen_base: float,
    angle: float,
    color: tuple,
    opacity: float,
    depth: float,
) -> None:
    """
    Render a candy-glossy translucent Android Jelly Bean capsule with:
      - Soft subsurface halo glow
      - Rich jewel vertical/angled translucent body gradient
      - Crisp Fresnel glassy rim highlight
      - Signature curved white specular sheen pill on upper curve
    """
    if opacity <= 0.005 or scale <= 0.05:
        return
    r = rad_base * scale
    hl = hlen_base * scale
    halo_sig = max(r * 0.90, 2.0)
    pad = int(math.ceil(halo_sig * 4.0 + hl + 8))
    x0, x1 = max(0, int(cx) - pad), min(BOOT_W, int(cx) + pad + 1)
    y0, y1 = max(0, int(cy) - pad), min(BOOT_H, int(cy) + pad + 1)
    if x1 <= x0 or y1 <= y0:
        return

    dy = np.arange(y0, y1, dtype=np.float32)[:, None] - cy
    dx = np.arange(x0, x1, dtype=np.float32)[None, :] - cx

    # Rotate into capsule-local frame (u along capsule axis, v perpendicular)
    ca, sa = math.cos(angle), math.sin(angle)
    u = dx * ca + dy * sa
    v = -dx * sa + dy * ca

    # Analytical signed distance to rounded capsule segment [-hl, +hl]
    u_clamped = np.clip(u, -hl, hl)
    du = u - u_clamped
    dist = np.sqrt(du * du + v * v + 1e-6)
    sdf = dist - r

    col = np.array(color, dtype=np.float32)
    white = np.array(JB_WHITE, dtype=np.float32)
    light_dir_y = (-0.75 * dy + -0.66 * dx) / max(r + hl, 1.0)
    light_norm = np.clip(0.5 + 0.5 * light_dir_y, 0.0, 1.0)

    # 1. Soft translucent colored ambient halo tapered cleanly to exact zero before box edge
    halo_win = 1.0 - smoothstep(halo_sig * 2.2, halo_sig * 3.8, np.maximum(sdf, 0.0))
    halo = (
        np.exp(-(np.maximum(sdf, 0.0) ** 2) / (2.0 * halo_sig * halo_sig))
        * halo_win
        * 0.24
        * opacity
        * (0.45 + 0.55 * depth)
    )
    roi = buf[y0:y1, x0:x1]
    roi += halo[:, :, None] * col[None, None, :]

    # 2. Translucent jelly body fill with glossy internal depth
    cov = np.clip(0.5 - sdf / 1.15, 0.0, 1.0) * opacity * (0.58 + 0.42 * depth)
    if np.max(cov) <= 0.002:
        return

    # Subtle internal dome thickness (darker saturated center edge, luminous lower bounce!)
    edge_t = np.clip(-sdf / max(r, 1e-3), 0.0, 1.0)
    dome = np.sqrt(np.clip(edge_t * (2.0 - edge_t), 0.0, 1.0))
    deep_col = col * 0.42
    bright_col = np.clip(col * 1.18 + 0.14 * white, 0.0, 1.0)
    # Upper rim lit, lower belly shows sweet translucent subsurface glow
    sss = np.exp(-((light_norm - 0.18) ** 2) / 0.14) * 0.35
    body_rgb = (
        deep_col[None, None, :] * (1.0 - dome[:, :, None])
        + bright_col[None, None, :] * (dome[:, :, None] * (0.58 + 0.42 * light_norm[:, :, None]) + sss[:, :, None])
    )
    # Make translucent center slightly glassy-sheer so background glow & ribbons peek through!
    body_alpha = cov * (0.72 + 0.24 * (1.0 - dome) ** 0.7)

    # 3. Crisp Fresnel rim glow around perimeter
    rim = np.exp(-((sdf + 0.8) ** 2) / (2.0 * 1.05 * 1.05)) * (0.35 + 0.65 * light_norm) * 0.58 * opacity
    rim_rgb = np.clip(col * 0.7 + white * 0.55, 0.0, 1.0)

    # 4. Iconic curved Jelly Bean white specular sheen pill on upper-left shoulder
    # Positioned in local screen-lit upper-left coordinates for consistent overhead studio light
    spec_ang = angle
    # Pick upper-left side relative to screen (-y, -x) regardless of capsule flip
    sgn_v = -1.0 if (math.cos(spec_ang) >= 0.0) else 1.0
    if abs(math.sin(spec_ang)) > 0.75:
        sgn_v = -1.0 if (-math.sin(spec_ang) < 0.0) else 1.0
    su = (u + hl * 0.08) / max(hl * 0.58 + r * 0.30, 1.0)
    sv = (v - sgn_v * r * 0.44) / max(r * 0.23, 1.0)
    spec_d2 = su * su + sv * sv
    spec = np.exp(-spec_d2 * 1.95) * np.clip(0.6 - sdf, 0.0, 1.0) * 0.90 * opacity
    # Small secondary crisp pinpoint glint on opposite tip
    g2u = (u - hl * 0.45) / max(r * 0.24, 1.0)
    g2v = (v + sgn_v * r * 0.34) / max(r * 0.18, 1.0)
    glint = np.exp(-(g2u * g2u + g2v * g2v) * 2.4) * np.clip(0.4 - sdf, 0.0, 1.0) * 0.42 * opacity

    # Alpha-composite body over ROI, then add glossy rim + specular highlights
    roi[:] = roi * (1.0 - body_alpha[:, :, None]) + body_rgb * body_alpha[:, :, None]
    roi[:] += rim[:, :, None] * rim_rgb[None, None, :]
    roi[:] += (spec + glint)[:, :, None] * white[None, None, :]


def composite_central_star(
    buf: np.ndarray,
    intensity: float,
    pulse_phase: float,
    aurora_rot: float,
) -> None:
    """
    Minimalist iconic 4-point Jelly Star spark + soft multicolor Holo/JB aura.
    Pure #000000 safe — fades cleanly to zero before reaching edges.
    """
    pad = 195
    x0, x1 = max(0, int(STAR_CX) - pad), min(BOOT_W, int(STAR_CX) + pad + 1)
    y0, y1 = max(0, int(STAR_CY) - pad), min(BOOT_H, int(STAR_CY) + pad + 1)
    dy = np.arange(y0, y1, dtype=np.float32)[:, None] - STAR_CY
    dx = np.arange(x0, x1, dtype=np.float32)[None, :] - STAR_CX
    r = np.sqrt(dx * dx + dy * dy + 1e-6)
    ang = np.arctan2(dy, dx)

    # Soft aurora nebula wash shifting gracefully between Holo blue & Android green
    c_mix = 0.5 + 0.5 * np.cos(ang * 2.0 - aurora_rot)
    col_a = np.array(JB_HOLO, dtype=np.float32)
    col_b = np.array(JB_GREEN, dtype=np.float32)
    col_c = np.array(JB_VIOLET, dtype=np.float32)
    aurora_col = col_a * c_mix[:, :, None] + col_b * (1.0 - c_mix[:, :, None])
    violet_w = (0.5 + 0.5 * np.sin(ang * 1.0 + aurora_rot * 1.0)) * 0.25
    aurora_col = aurora_col * (1.0 - violet_w[:, :, None]) + col_c * violet_w[:, :, None]

    breath = 0.90 + 0.10 * math.sin(pulse_phase)
    nebula = np.exp(-(r * r) / (2.0 * 64.0 * 64.0)) * 0.20 * intensity * breath
    core_halo = np.exp(-(r * r) / (2.0 * 19.0 * 19.0)) * 0.42 * intensity * breath

    # Classic crisp 4-point Jelly Star rays (horizontal + vertical slender flares)
    hx = np.exp(-np.abs(dy) / 1.45) * np.exp(-np.abs(dx) / (46.0 * breath))
    hy = np.exp(-np.abs(dx) / 1.45) * np.exp(-np.abs(dy) / (46.0 * breath))
    # Subtle soft diagonal mini-rays (X-nexus nod!)
    u1 = (dx + dy) * 0.70710678
    v1 = (dx - dy) * 0.70710678
    d1 = np.exp(-np.abs(u1) / 1.15) * np.exp(-np.abs(v1) / (24.0 * breath)) * 0.34
    d2 = np.exp(-np.abs(v1) / 1.15) * np.exp(-np.abs(u1) / (24.0 * breath)) * 0.34

    # Sharp crisp diamond star body (astroid-like 4-point silhouette)
    star_rad = (np.abs(dx) ** 0.58 + np.abs(dy) ** 0.58)
    core_star = np.clip(1.0 - star_rad / (11.2 * breath), 0.0, 1.0) ** 1.65

    rays = (hx + hy) * 0.62 + (d1 + d2)
    white = np.array(JB_WHITE, dtype=np.float32)

    roi = buf[y0:y1, x0:x1]
    roi += nebula[:, :, None] * aurora_col
    roi += core_halo[:, :, None] * lerp_tuple(JB_HOLO, JB_MINT, 0.5 + 0.5 * math.sin(pulse_phase))
    roi += rays[:, :, None] * (0.55 * white[None, None, :] + 0.45 * aurora_col) * intensity
    roi += core_star[:, :, None] * white[None, None, :] * (0.95 + 0.25 * intensity)


def render_boot_frame(
    t_loop: float,       # 0..1 seamless orbit phase
    expand: float,       # 0.0 = static Slot 0/38 splash, 1.0 = full orbiting Jelly Bean scene
    shimmer: float,      # -1 = none, 0..1 sweep across bottom 'android' wordmark
    android_mask: np.ndarray,
    sub_mask: np.ndarray,
) -> Image.Image:
    buf = np.zeros((BOOT_H, BOOT_W, 3), dtype=np.float32)
    e = ease_out_cubic(expand)
    theta_base = t_loop * 2.0 * math.pi

    # Subtle ambient background ribbons behind central star
    ribbon_alpha = 0.90 * smoothstep(0.05, 0.85, np.array(expand))[()]
    ribbon_orbits = [
        (168.0 * (0.35 + 0.65 * e), 52.0 * (0.35 + 0.65 * e), 128.0, math.radians(-25.0), theta_base, JB_HOLO, JB_GREEN),
        (152.0 * (0.35 + 0.65 * e), 62.0 * (0.35 + 0.65 * e), 118.0, math.radians(31.0), -theta_base + 1.0, JB_AMBER, JB_VIOLET),
    ]
    for rx, ry, rz, tr, ph, ca, cb in ribbon_orbits:
        composite_glow_ribbon(buf, rx, ry, rz, tr, ph, ca, cb, ribbon_alpha, front_pass=False)

    # Project all 18 jelly beans and split into back (z < 0) and front (z >= 0)
    back_beans = []
    front_beans = []
    bean_fade = float(smoothstep(0.04, 0.68, np.array(expand)))
    if bean_fade > 0.005:
        for b in BEAN_SPECS:
            ang = 2.0 * math.pi * (b["u0"] + b["harm"] * t_loop)
            # Subtle swirl spiral-in during part0 intro
            swirl_extra = (1.0 - e) * 1.15 * (1 if b["harm"] > 0 else -1)
            ang += swirl_extra
            xl = b["rx"] * (0.14 + 0.86 * e) * math.cos(ang)
            yl = b["ry"] * (0.14 + 0.86 * e) * math.sin(ang)
            z = b["rz"] * (0.14 + 0.86 * e) * math.sin(ang)
            ct, st = math.cos(b["tilt"]), math.sin(b["tilt"])
            px = STAR_CX + xl * ct - yl * st
            py = STAR_CY + xl * st + yl * ct
            # Perspective depth scaling (0.56 far -> 1.18 near)
            persp = 360.0 / (360.0 - z)
            depth_norm = 0.5 + 0.5 * (z / max(b["rz"], 1.0))
            sc = persp * (0.28 + 0.72 * e)
            spin = b["spin0"] + b["spin_harm"] * math.pi * 2.0 * t_loop + (1.0 - e) * 0.9
            glow_b = 0.90 + 0.10 * math.sin(2.0 * math.pi * t_loop + b["phase_glow"])
            entry = (z, px, py, sc, b["rad"], b["hlen"], spin, b["color"], bean_fade * glow_b, depth_norm)
            if z < 0.0:
                back_beans.append(entry)
            else:
                front_beans.append(entry)

        back_beans.sort(key=lambda item: item[0])
        front_beans.sort(key=lambda item: item[0])

    # Layer 1: back beans (behind central star)
    for _z, px, py, sc, rad, hlen, spin, col, op, dep in back_beans:
        composite_jelly_bean(buf, px, py, sc, rad, hlen, spin, col, op * 0.92, dep)

    # Layer 2: central minimalist 4-point Jelly Star spark + soft aurora glow
    star_int = 0.95 + 0.25 * e
    composite_central_star(buf, star_int, theta_base, theta_base)

    # Layer 3: front ribbons & front jelly beans (weaving in front of central star!)
    for rx, ry, rz, tr, ph, ca, cb in ribbon_orbits:
        composite_glow_ribbon(buf, rx, ry, rz, tr, ph, ca, cb, ribbon_alpha, front_pass=True)
    for _z, px, py, sc, rad, hlen, spin, col, op, dep in front_beans:
        composite_jelly_bean(buf, px, py, sc, rad, hlen, spin, col, op, dep)

    # Layer 4: crisp bottom 'android' wordmark + subtle tracked 'JELLY STAR' caption
    wm_rgb = np.array((0.91, 0.93, 0.96), dtype=np.float32)
    wm_alpha = 0.92
    if 0.0 <= shimmer <= 1.0:
        sx = (BOOT_W / 2.0 - 76.0) + shimmer * 152.0
        xs = np.arange(BOOT_W, dtype=np.float32)[None, :]
        wave = np.exp(-((xs - sx) ** 2) / (2.0 * 24.0 * 24.0))
        shim_tint = np.array(lerp_tuple(JB_HOLO, JB_GREEN, shimmer), dtype=np.float32)
        wm_c = wm_rgb[None, None, :] * (1.0 - 0.55 * wave[:, :, None]) + shim_tint[None, None, :] * (0.55 * wave[:, :, None])
        wm_c = np.clip(wm_c + 0.12 * wave[:, :, None], 0.0, 1.0)
        buf = buf * (1.0 - android_mask[:, :, None] * wm_alpha) + wm_c * (android_mask[:, :, None] * wm_alpha)
    else:
        buf = buf * (1.0 - android_mask[:, :, None] * wm_alpha) + wm_rgb[None, None, :] * (android_mask[:, :, None] * wm_alpha)

    sub_rgb = np.array((0.62, 0.68, 0.74), dtype=np.float32)
    sub_alpha = 0.52 + 0.18 * e
    buf = buf * (1.0 - sub_mask[:, :, None] * sub_alpha) + sub_rgb[None, None, :] * (sub_mask[:, :, None] * sub_alpha)

    # Tone-map softly above 0.92 so overlapping additive highlights look cinematic, never clipped harsh
    over = np.maximum(buf - 0.85, 0.0)
    buf = np.where(buf > 0.85, 0.85 + 0.15 * np.tanh(over / 0.30), buf)

    rgb_u8 = to_rgb_uint8(buf, dither=None, amp=0.0)
    return Image.fromarray(rgb_u8, mode="RGB")


# --- 3. Clean Ring-Only Offline Charger Renderer (ZERO Android 17 Logo Inside!) ---
_yy_r, _xx_r = np.mgrid[0:RING_SIZE, 0:RING_SIZE].astype(np.float32)
_RCX = _RCY = (RING_SIZE - 1) / 2.0
_DX_R = _xx_r - _RCX
_DY_R = _yy_r - _RCY
_DIST_R = np.sqrt(_DX_R * _DX_R + _DY_R * _DY_R + 1e-6)
# Clockwise angle starting from 12 o'clock (0..360 deg)
_ANG_CW = np.mod(np.degrees(np.arctan2(_DY_R, _DX_R)) + 90.0, 360.0)
_DITHER_RING = np.tile(_BAYER4, (RING_SIZE // 4 + 1, RING_SIZE // 4 + 1))[:RING_SIZE, :RING_SIZE]


def render_clean_ring_frame(
    sweep_frac: float,       # 0.0 .. 1.0 arc coverage from 12 o'clock clockwise
    phase: float,            # 0.0 .. 1.0 animation cycle phase
    col_start: tuple,        # RGB 0..255
    col_end: tuple,          # RGB 0..255
    full_mode: bool = False,
    radius: float = 136.0,
    thickness: float = 11.0,
) -> Image.Image:
    """
    Analytical SDF clean single circular energy ring on pure #000000.
    Interior (r < radius - 26) is GUARANTEED pure #000000 black for live minui 'XX%'!
    """
    c0 = np.array(col_start, dtype=np.float32) / 255.0
    c1 = np.array(col_end, dtype=np.float32) / 255.0
    white = np.array((0.97, 0.99, 1.00), dtype=np.float32)
    track_col = np.array(RING_TRACK_RGB, dtype=np.float32) / 255.0

    half_t = thickness / 2.0
    ring_sdf = np.abs(_DIST_R - radius) - half_t
    # Crisp 1.15px anti-aliased ring edge
    ring_cov = np.clip(0.5 - ring_sdf / 1.15, 0.0, 1.0)

    buf = np.zeros((RING_SIZE, RING_SIZE, 3), dtype=np.float32)
    breath = 0.5 + 0.5 * math.sin(2.0 * math.pi * phase)

    # 1. Subtle dark circular track
    buf = buf * (1.0 - ring_cov[:, :, None]) + track_col[None, None, :] * ring_cov[:, :, None]

    if full_mode:
        # Seamless 360-degree closed luminous emerald ring + soft gliding specular wave
        halo_sig = 11.0
        halo = np.exp(-(np.maximum(ring_sdf, 0.0) ** 2) / (2.0 * halo_sig * halo_sig)) * (0.14 + 0.10 * breath)
        # Keep interior strictly pure #000000 inside r <= radius - 28 for crisp percentage contrast
        inner_clear = smoothstep(radius - 28.0, radius - 10.0, _DIST_R)
        buf += halo[:, :, None] * c1[None, None, :] * inner_clear[:, :, None]

        # Gentle silky highlight gliding seamlessly around closed ring
        wave_deg = (phase * 360.0) % 360.0
        diff = np.abs(np.mod(_ANG_CW - wave_deg + 180.0, 360.0) - 180.0)
        wave = np.exp(-(diff * diff) / (2.0 * 30.0 * 30.0))
        arc_rgb = c0[None, None, :] * (1.0 - 0.18 * breath) + c1[None, None, :] * (0.18 * breath)
        arc_rgb = arc_rgb * (1.0 - 0.42 * wave[:, :, None]) + white[None, None, :] * (0.42 * wave[:, :, None])
        buf = buf * (1.0 - ring_cov[:, :, None]) + arc_rgb * ring_cov[:, :, None]
    else:
        sweep_deg = max(4.0, min(359.5, 360.0 * sweep_frac))
        # Exact rounded end-caps at 12 o'clock (0 deg) and leading tip (sweep_deg)
        start_x, start_y = _RCX, _RCY - radius
        end_rad = math.radians(sweep_deg - 90.0)
        end_x = _RCX + radius * math.cos(end_rad)
        end_y = _RCY + radius * math.sin(end_rad)

        d_cap0 = np.sqrt((_xx_r - start_x) ** 2 + (_yy_r - start_y) ** 2 + 1e-6) - half_t
        d_cap1 = np.sqrt((_xx_r - end_x) ** 2 + (_yy_r - end_y) ** 2 + 1e-6) - half_t

        in_arc = (_ANG_CW <= sweep_deg)
        sdf_arc = np.where(in_arc, ring_sdf, np.minimum(d_cap0, d_cap1))
        arc_cov = np.clip(0.5 - sdf_arc / 1.15, 0.0, 1.0)

        # Normalized position along active arc (0 = start, 1 = leading tip)
        u_arc = np.clip(_ANG_CW / max(sweep_deg, 1.0), 0.0, 1.0)
        # If inside rounded tip cap slightly past sweep_deg, clamp u appropriately
        u_arc = np.where(d_cap1 < d_cap0, np.where(in_arc, u_arc, 1.0), np.where(in_arc, u_arc, 0.0))

        # Soft animated comet pulse gliding smoothly along the ACTIVE arc only!
        # Loops seamlessly across phase 0..1 by wrapping smoothly past tip with fade-out/in
        comet_u = -0.25 + phase * 1.50  # sweeps cleanly from before 0 to past 1
        tail_w = 0.28 + 0.14 * (1.0 - sweep_frac)
        du_c = u_arc - comet_u
        # Bright asymmetrical comet head with soft trailing fade behind it
        comet = np.where(
            du_c <= 0.0,
            np.exp(-(du_c * du_c) / (2.0 * tail_w * tail_w)),
            np.exp(-(du_c * du_c) / (2.0 * 0.06 * 0.06)),
        )
        comet_fade = math.sin(math.pi * max(0.0, min(1.0, phase))) ** 0.45
        comet = comet * comet_fade

        # Subtle soft breathing halo strictly around active arc & leading tip
        inner_clear = smoothstep(radius - 28.0, radius - 10.0, _DIST_R)
        halo = np.exp(-(np.maximum(sdf_arc, 0.0) ** 2) / (2.0 * 10.5 * 10.5)) * (0.14 + 0.10 * comet)
        tip_halo = np.exp(-(np.maximum(d_cap1, 0.0) ** 2) / (2.0 * 12.0 * 12.0)) * (0.18 + 0.14 * breath)
        halo_rgb = c0[None, None, :] * (1.0 - u_arc[:, :, None]) + c1[None, None, :] * u_arc[:, :, None]
        buf += halo[:, :, None] * halo_rgb * inner_clear[:, :, None]
        buf += tip_halo[:, :, None] * c1[None, None, :] * inner_clear[:, :, None]

        # Color gradient along active arc + luminous comet pulse gliding to the tip
        arc_rgb = c0[None, None, :] * (1.0 - u_arc[:, :, None]) + c1[None, None, :] * u_arc[:, :, None]
        arc_rgb = np.clip(arc_rgb + comet[:, :, None] * (0.48 * white[None, None, :] + 0.18 * c1[None, None, :]), 0.0, 1.0)
        # Tiny bright highlight right at the rounded leading tip
        tip_core = np.exp(-(np.maximum(d_cap1, 0.0) ** 2) / (2.0 * 4.5 * 4.5)) * (0.18 + 0.16 * breath)
        arc_rgb = np.clip(arc_rgb + tip_core[:, :, None] * white[None, None, :], 0.0, 1.0)

        buf = buf * (1.0 - arc_cov[:, :, None]) + arc_rgb * arc_cov[:, :, None]

    # Assert circular interior (r <= radius - 28 -> 216px diameter!) is PURE #000000
    rgb_u8 = to_rgb_uint8(buf, dither=None, amp=0.0)
    inner_mask = _DIST_R <= (radius - 28.0)
    assert int(rgb_u8[inner_mask].max()) == 0, f"Ring interior is NOT pure black! max={rgb_u8[inner_mask].max()}"
    return Image.fromarray(rgb_u8, mode="RGB")


def render_clean_fail_ring() -> Image.Image:
    """Clean coral single ring with minimalist '!' only (zero Android 17 logo)."""
    S = RING_SIZE * 2
    im = Image.new("RGBA", (S, S), (0, 0, 0, 255))
    d = ImageDraw.Draw(im)
    cx = cy = S // 2
    rad = 136 * 2
    thick = 11 * 2
    d.ellipse((cx - rad - thick // 2, cy - rad - thick // 2, cx + rad + thick // 2, cy + rad + thick // 2),
              outline=FAIL_CORAL + (255,), width=thick)
    # Minimalist crisp exclamation mark centered inside coral error ring
    d.rounded_rectangle((cx - 12, cy - 86, cx + 12, cy + 20), radius=12, fill=FAIL_CORAL + (255,))
    d.ellipse((cx - 14, cy + 46, cx + 14, cy + 74), fill=FAIL_CORAL + (255,))
    return im.convert("RGB").resize((RING_SIZE, RING_SIZE), Image.Resampling.LANCZOS)


def encode_minui_interlaced_png(frames_rgb: List[Image.Image]) -> bytes:
    """
    Encode same-sized RGB frames into Android libminui res_create_multi_display_surface()
    row-interlaced format: PNG row y -> frame (y % frames), row (y // frames),
    with tEXt Frames=<n>.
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
    sheet = Image.frombytes("RGB", (w, h * n_frames), bytes(interlaced))
    buf = io.BytesIO()
    sheet.save(buf, format="PNG", optimize=True)
    return inject_png_text_chunk(buf.getvalue(), "Frames", str(n_frames))


def decode_minui_interlaced_png(png_path: str) -> List[Image.Image]:
    im = Image.open(png_path)
    n_frames = int(im.info["Frames"])
    rgb = im.convert("RGB")
    w, total_h = rgb.size
    assert total_h % n_frames == 0, f"{total_h} not divisible by {n_frames}"
    fh = total_h // n_frames
    stride = w * 3
    raw = rgb.tobytes()
    out = [bytearray(w * fh * 3) for _ in range(n_frames)]
    for y in range(total_h):
        f = y % n_frames
        r = y // n_frames
        out[f][r * stride : (r + 1) * stride] = raw[y * stride : (y + 1) * stride]
    return [Image.frombytes("RGB", (w, fh), bytes(b)) for b in out]


def build_font_percent() -> Image.Image:
    """Build crisp modern geometric 2-row 96-glyph ASCII font PNG (mode='L')."""
    font_reg = ImageFont.truetype(FONT_SANS_MED, 50)
    font_bold = ImageFont.truetype(FONT_SANS_BOLD, 50)
    font_img = Image.new("L", (96 * CHAR_W, 2 * CHAR_H), 0)
    fd = ImageDraw.Draw(font_img)

    ref_r = fd.textbbox((0, 0), "8", font=font_reg)
    y_reg = (CHAR_H - (ref_r[3] - ref_r[1])) // 2 - ref_r[1]
    ref_b = fd.textbbox((0, 0), "8", font=font_bold)
    y_bold = (CHAR_H - (ref_b[3] - ref_b[1])) // 2 - ref_b[1]

    for i in range(96):
        ch = chr(32 + i)
        x0 = i * CHAR_W
        bb = fd.textbbox((0, 0), ch, font=font_reg)
        gx = x0 + (CHAR_W - (bb[2] - bb[0])) // 2 - bb[0]
        fd.text((gx, y_reg), ch, fill=255, font=font_reg)

        bb2 = fd.textbbox((0, 0), ch, font=font_bold)
        gx2 = x0 + (CHAR_W - (bb2[2] - bb2[0])) // 2 - bb2[0]
        fd.text((gx2, CHAR_H + y_bold), ch, fill=255, font=font_bold)

    return font_img


def sim_percent_overlay(frame_rgb: Image.Image, font_img: Image.Image, text: str) -> Image.Image:
    full = Image.new("RGB", (480, 854), (0, 0, 0))
    full.paste(frame_rgb, ((480 - RING_SIZE) // 2, (854 - RING_SIZE) // 2))
    tw = len(text) * CHAR_W
    sx = (480 - tw) // 2
    sy = (854 - CHAR_H) // 2
    rgba = full.convert("RGBA")
    for idx, ch in enumerate(text):
        ci = ord(ch) - 32
        glyph_a = font_img.crop((ci * CHAR_W, 0, (ci + 1) * CHAR_W, CHAR_H))
        glyph_rgba = Image.merge("RGBA", (
            Image.new("L", (CHAR_W, CHAR_H), 248),
            Image.new("L", (CHAR_W, CHAR_H), 250),
            Image.new("L", (CHAR_W, CHAR_H), 252),
            glyph_a,
        ))
        rgba.alpha_composite(glyph_rgba, (sx + idx * CHAR_W, sy))
    return rgba.convert("RGB")


# --- 4. MT6789 logo_v12.bin Ring-Only Bootloader Slots ---
def tier_colors_for_level(level: float) -> Tuple[tuple, tuple, bool]:
    if level >= 0.99:
        return TIER_FULL, TIER_FULL, True
    if level >= 0.80:
        return TIER_HIGH_A, TIER_HIGH_B, False
    if level >= 0.50:
        return TIER_MID2_A, TIER_MID2_B, False
    if level >= 0.20:
        return TIER_MID1_A, TIER_MID1_B, False
    return TIER_LOW_A, TIER_LOW_B, False


def render_lk_ring_screen(
    height: int = 854,
    level: float = 0.65,
    mode: str = "charge",  # "splash_ring", "charge", "error", "low", "plug"
    show_100: bool = False,
) -> Image.Image:
    """Full 480x{height} pure #000000 LK charging screen with ring ONLY (ZERO A17 logo!)."""
    canvas = Image.new("RGB", (480, height), (0, 0, 0))
    if mode == "splash_ring":
        ring = render_clean_ring_frame(1.0, 0.25, TIER_MID2_B, TIER_FULL, full_mode=True, radius=136.0, thickness=11.0)
    elif mode == "error":
        ring = render_clean_fail_ring()
    elif mode in ("low", "plug"):
        ring = render_clean_ring_frame(max(0.06, level), 0.30, TIER_LOW_A, TIER_LOW_B, full_mode=False)
    else:
        c0, c1, is_full = tier_colors_for_level(1.0 if show_100 else level)
        ring = render_clean_ring_frame(1.0 if is_full else level, 0.40, c0, c1, full_mode=is_full)

    ry = (height - RING_SIZE) // 2
    canvas.paste(ring, ((480 - RING_SIZE) // 2, ry))

    if mode == "plug":
        # Clean minimalist USB-C plug icon BELOW the ring (never inside!)
        d = ImageDraw.Draw(canvas)
        cx = 240
        py = ry + RING_SIZE - 4
        d.rounded_rectangle((cx - 12, py, cx + 12, py + 20), radius=5, outline=TIER_LOW_A, width=3)
        d.line((cx - 5, py - 8, cx - 5, py), fill=TIER_LOW_A, width=3)
        d.line((cx + 5, py - 8, cx + 5, py), fill=TIER_LOW_A, width=3)
        d.line((cx, py + 20, cx, py + 34), fill=TIER_LOW_A, width=3)

    return canvas


def rgb_to_bgra_bytes(im: Image.Image) -> bytes:
    r, g, b, a = im.convert("RGBA").split()
    return Image.merge("RGBA", (b, g, r, a)).tobytes()


def sha256_file(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def build_contact_sheet(cards: List[Tuple[str, Image.Image]], cols: int, title: str, out_path: str) -> None:
    tw, th = 172, int(round(172 * 854 / 480))
    pad_x, pad_y = 16, 46
    header_h = 40
    rows = (len(cards) + cols - 1) // cols
    sheet_w = pad_x + cols * (tw + pad_x)
    sheet_h = header_h + rows * (th + pad_y) + 12
    sheet = Image.new("RGB", (sheet_w, sheet_h), (16, 18, 22))
    sd = ImageDraw.Draw(sheet)
    try:
        f_title = ImageFont.truetype(FONT_SANS_BOLD, 16)
        f_label = ImageFont.truetype(FONT_SANS_REG, 12)
    except Exception:
        f_title = ImageFont.load_default()
        f_label = ImageFont.load_default()

    sd.text((pad_x, 12), title, fill=(232, 238, 246), font=f_title)
    for idx, (label, im) in enumerate(cards):
        rr = idx // cols
        cc = idx % cols
        x = pad_x + cc * (tw + pad_x)
        y = header_h + rr * (th + pad_y) + 22
        sd.text((x + 2, y - 18), label, fill=(240, 214, 122), font=f_label)
        sd.rounded_rectangle((x - 2, y - 2, x + tw + 2, y + th + 2), radius=10, outline=(62, 68, 78), width=2)
        thumb = im.convert("RGB").resize((tw, th), Image.Resampling.LANCZOS)
        sheet.paste(thumb, (x, y))
    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    sheet.save(out_path, format="PNG", optimize=True)


def main() -> int:
    ap = argparse.ArgumentParser(description="Build V12 Jelly Bean bootanimation, ring-only charger, and logo_v12.bin")
    ap.add_argument("--orig-logo", default=ORIG_LOGO_DEFAULT)
    ap.add_argument("--staging-dir", default=STAGING_DEFAULT)
    ap.add_argument("--brain-dir", default=None, help="Optional artifact/brain directory to copy preview PNGs into")
    args = ap.parse_args()

    staging = os.path.abspath(args.staging_dir)
    os.makedirs(staging, exist_ok=True)
    work_dir = tempfile.mkdtemp(prefix="v12_boot_charger_")
    verify_dir = "/tmp/v12_boot_verify"
    if os.path.exists(verify_dir):
        shutil.rmtree(verify_dir)
    os.makedirs(verify_dir, exist_ok=True)

    try:
        # 1. Footer vector masks ('android' + subtle 'JELLY STAR')
        print("1. Rendering crisp vector wordmark masks...")
        android_mask, sub_mask = build_footer_masks(work_dir)

        # 2. BootAnimation (480x854 @ 30fps, ZIP_STORED)
        print(f"2. Rendering Jelly Bean bootanimation.zip ({PART0_FRAMES}+{PART1_FRAMES} frames @ {BOOT_FPS}fps)...")
        bootanim_path = os.path.join(staging, "bootanimation.zip")
        if os.path.exists(bootanim_path):
            os.remove(bootanim_path)

        splash_im = render_boot_frame(0.0, expand=0.0, shimmer=-1.0, android_mask=android_mask, sub_mask=sub_mask)
        boot_preview_cards: List[Tuple[str, Image.Image]] = [("Slot 0/38 Splash", splash_im)]

        with zipfile.ZipFile(bootanim_path, "w", compression=zipfile.ZIP_STORED) as zf:
            desc = f"{BOOT_W} {BOOT_H} {BOOT_FPS}\np 1 0 part0\np 0 0 part1\n"
            zi = zipfile.ZipInfo("desc.txt")
            zi.compress_type = zipfile.ZIP_STORED
            zf.writestr(zi, desc.encode("ascii"))

            for f in range(PART0_FRAMES):
                if f == 0:
                    im = splash_im
                else:
                    expand = f / float(PART0_FRAMES - 1)
                    im = render_boot_frame(0.0, expand=expand, shimmer=-1.0, android_mask=android_mask, sub_mask=sub_mask)
                buf = io.BytesIO()
                im.save(buf, format="PNG", optimize=True)
                zi = zipfile.ZipInfo(f"part0/{f:03d}.png")
                zi.compress_type = zipfile.ZIP_STORED
                zf.writestr(zi, buf.getvalue())
                if f in (4, 9, 14):
                    boot_preview_cards.append((f"part0/{f:03d} (intro)", im))

            for f in range(PART1_FRAMES):
                t_loop = f / float(PART1_FRAMES)
                shimmer = (f / 38.0) if f <= 38 else -1.0
                im = render_boot_frame(t_loop, expand=1.0, shimmer=shimmer, android_mask=android_mask, sub_mask=sub_mask)
                buf = io.BytesIO()
                im.save(buf, format="PNG", optimize=True)
                zi = zipfile.ZipInfo(f"part1/{f:03d}.png")
                zi.compress_type = zipfile.ZIP_STORED
                zf.writestr(zi, buf.getvalue())
                if f in (0, 15, 30, 45, 59):
                    boot_preview_cards.append((f"part1/{f:03d} (loop)", im))

        # Verify ZIP_STORED + desc.txt
        with zipfile.ZipFile(bootanim_path, "r") as zf:
            infos = zf.infolist()
            assert len(infos) == 1 + PART0_FRAMES + PART1_FRAMES
            for info in infos:
                assert info.compress_type == zipfile.ZIP_STORED, f"Non-STORED entry: {info.filename}"
            desc_read = zf.read("desc.txt").decode("ascii")
            assert desc_read == f"{BOOT_W} {BOOT_H} {BOOT_FPS}\np 1 0 part0\np 0 0 part1\n"
        boot_sz = os.path.getsize(bootanim_path)
        assert boot_sz < 8 * 1024 * 1024, f"bootanimation.zip too large: {boot_sz} bytes"
        print(f"   OK bootanimation.zip: {boot_sz:,} bytes ({boot_sz/(1024*1024):.2f} MiB), all {len(infos)} entries ZIP_STORED!")

        # 3. Clean Ring-Only Offline Charger (40-frame minui row-interlaced RGB + 6-frame fallback + font)
        print("3. Rendering clean ring-only offline charging animation (ZERO Android 17 logo!)...")
        tiers = [
            # (min_lvl, max_lvl, disp_ms, sweep_frac, col_a, col_b, full_mode)
            (0,   19,  85, 0.18, TIER_LOW_A,  TIER_LOW_B,  False),
            (20,  49,  80, 0.44, TIER_MID1_A, TIER_MID1_B, False),
            (50,  79,  75, 0.70, TIER_MID2_A, TIER_MID2_B, False),
            (80,  99,  75, 0.90, TIER_HIGH_A, TIER_HIGH_B, False),
            (100, 100, 120, 1.00, TIER_FULL,  TIER_FULL,   True),
        ]
        frames_per_tier = 8
        charger_frames: List[Image.Image] = []
        anim_lines = [
            "animation: 15 1 charger/battery_scale",
            "fail: charger/battery_fail",
            "percent_display: c c 248 250 252 255 charger/font_percent",
        ]
        for min_l, max_l, disp_ms, frac, c0, c1, full_m in tiers:
            for k in range(frames_per_tier):
                phase = k / float(frames_per_tier)
                charger_frames.append(render_clean_ring_frame(frac, phase, c0, c1, full_mode=full_m))
                anim_lines.append(f"frame: {disp_ms} {min_l} {max_l}")

        prod_scale_path = os.path.join(staging, "prod_battery_scale.png")
        prod_scale_bytes = encode_minui_interlaced_png(charger_frames)
        open(prod_scale_path, "wb").write(prod_scale_bytes)

        dec_prod = decode_minui_interlaced_png(prod_scale_path)
        assert len(dec_prod) == len(charger_frames) == 40
        for i, fr in enumerate(charger_frames):
            assert dec_prod[i].tobytes() == fr.tobytes(), f"prod_battery_scale round-trip mismatch at frame {i}"
        for check_i in (0, 19, 39):
            dec_prod[check_i].save(os.path.join(verify_dir, f"prod_frame_{check_i:02d}.png"))

        # 6-frame fallback /system/etc/res/images/charger/battery_scale.png (row-interlaced!)
        sys_frames = [
            render_clean_ring_frame(0.16, 0.45, TIER_LOW_A, TIER_LOW_B, False),
            render_clean_ring_frame(0.32, 0.45, TIER_MID1_A, TIER_MID1_B, False),
            render_clean_ring_frame(0.50, 0.45, TIER_MID2_A, TIER_MID2_B, False),
            render_clean_ring_frame(0.68, 0.45, TIER_MID2_A, TIER_MID2_B, False),
            render_clean_ring_frame(0.86, 0.45, TIER_HIGH_A, TIER_HIGH_B, False),
            render_clean_ring_frame(1.00, 0.25, TIER_FULL, TIER_FULL, True),
        ]
        sys_scale_path = os.path.join(staging, "battery_scale.png")
        open(sys_scale_path, "wb").write(encode_minui_interlaced_png(sys_frames))
        dec_sys = decode_minui_interlaced_png(sys_scale_path)
        assert len(dec_sys) == 6
        for i, fr in enumerate(sys_frames):
            assert dec_sys[i].tobytes() == fr.tobytes(), f"battery_scale round-trip mismatch at frame {i}"

        fail_im = render_clean_fail_ring()
        prod_fail_path = os.path.join(staging, "prod_battery_fail.png")
        sys_fail_path = os.path.join(staging, "battery_fail.png")
        fail_im.save(prod_fail_path, format="PNG", optimize=True)
        fail_im.save(sys_fail_path, format="PNG", optimize=True)

        font_img = build_font_percent()
        font_path = os.path.join(staging, "font_percent.png")
        font_img.save(font_path, format="PNG", optimize=True)

        anim_txt = "\n".join(anim_lines) + "\n"
        anim_staging_path = os.path.join(staging, "animation.txt")
        open(anim_staging_path, "w", encoding="ascii", newline="\n").write(anim_txt)
        os.makedirs(os.path.dirname(REPO_ANIM_TXT), exist_ok=True)
        open(REPO_ANIM_TXT, "w", encoding="ascii", newline="\n").write(anim_txt)
        print(f"   OK prod_battery_scale.png ({len(prod_scale_bytes):,} bytes, 40 frames verified), font_percent.png ({os.path.getsize(font_path):,} bytes), animation.txt")

        # 4. Build MT6789 logo_v12.bin (all 60 slots)
        print("4. Building MT6789 logo_v12.bin (ring-only bootloader slots, Jelly Bean star splash)...")
        orig_bin = open(args.orig_logo, "rb").read()
        magic, orig_dsize = struct.unpack_from("<II", orig_bin, 0)
        assert magic == 0x58881688
        orig_hdr = bytearray(orig_bin[:512])
        orig_payload = orig_bin[512 : 512 + orig_dsize]
        cert_start = 512 + ((orig_dsize + 15) & ~15)
        cert_end = 0x130376
        orig_certs = orig_bin[cert_start:cert_end]
        assert orig_certs[:4] == struct.pack("<I", 0x58881688) and b"cert1" in orig_certs[:32]

        num_blocks, orig_total_len = struct.unpack_from("<II", orig_payload, 0)
        assert num_blocks == 60
        orig_offsets = [struct.unpack_from("<I", orig_payload, 8 + i * 4)[0] for i in range(num_blocks)] + [orig_total_len]

        splash_bgra = rgb_to_bgra_bytes(splash_im)
        lk_slot2_im = render_lk_ring_screen(854, mode="splash_ring")
        assert int(np.asarray(lk_slot2_im).max()) >= 180, "LK Slot 2 ring is unexpectedly dim!"
        lk_slot2_bgra = rgb_to_bgra_bytes(lk_slot2_im)
        lk_err_im = render_lk_ring_screen(854, mode="error")
        lk_plug_im = render_lk_ring_screen(800, level=0.08, mode="plug")

        new_zchunks: List[bytes] = []
        exp_lens: List[int] = []
        for i in range(num_blocks):
            orig_raw = zlib.decompress(orig_payload[orig_offsets[i] : orig_offsets[i + 1]])
            exp_len = len(orig_raw)
            exp_lens.append(exp_len)
            if i in (0, 38):
                raw_new = splash_bgra
            elif i == 2:
                raw_new = lk_slot2_bgra
            elif i == 1:
                raw_new = rgb_to_bgra_bytes(render_lk_ring_screen(854, level=0.50, mode="charge"))
            elif i == 3:
                raw_new = rgb_to_bgra_bytes(lk_err_im)
            elif 15 <= i <= 24:
                # 10 battery fill bar sprites -> flat Jelly Bean green BGRA (#A4C639)
                raw_new = bytes([57, 198, 164, 255]) * (exp_len // 4)
            elif 25 <= i <= 35:
                lvl = 0.08 + (i - 25) * (0.92 / 10.0)
                raw_new = rgb_to_bgra_bytes(render_lk_ring_screen(854, level=lvl, mode="charge"))
            elif i in (37, 42):
                raw_new = rgb_to_bgra_bytes(render_lk_ring_screen(854, level=1.0, mode="charge", show_100=True))
            elif i in (39, 40):
                raw_new = rgb_to_bgra_bytes(render_lk_ring_screen(800, level=0.08, mode="low"))
            elif i == 41:
                raw_new = rgb_to_bgra_bytes(lk_plug_im)
            elif 43 <= i <= 48:
                lvl = 0.16 + (i - 43) * (0.84 / 5.0)
                raw_new = rgb_to_bgra_bytes(render_lk_ring_screen(854, level=lvl, mode="charge"))
            else:
                # Keep stock percentage digit sprites (4..14, 36, 49..59)
                raw_new = orig_raw
            assert len(raw_new) == exp_len, f"Slot {i} raw size mismatch: {len(raw_new)} != {exp_len}"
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
        assert len(new_payload) == new_total_len

        new_hdr = bytearray(orig_hdr)
        struct.pack_into("<I", new_hdr, 4, new_total_len)
        pad_align = ((new_total_len + 15) & ~15) - new_total_len
        logo_out = bytes(new_hdr) + bytes(new_payload) + (b"\x00" * pad_align) + orig_certs
        if len(logo_out) % 4096 != 0:
            logo_out += b"\x00" * (4096 - (len(logo_out) % 4096))
        assert len(logo_out) <= len(orig_bin), "logo_v12.bin exceeds original partition size!"

        logo_path = os.path.join(staging, "logo_v12.bin")
        open(logo_path, "wb").write(logo_out)

        # Round-trip decode verification of EVERY slot in logo_v12.bin
        v_bin = open(logo_path, "rb").read()
        v_magic, v_dsize = struct.unpack_from("<II", v_bin, 0)
        assert v_magic == 0x58881688 and v_dsize == new_total_len
        v_pay = v_bin[512 : 512 + v_dsize]
        v_n, v_tot = struct.unpack_from("<II", v_pay, 0)
        assert v_n == 60 and v_tot == new_total_len
        v_offs = [struct.unpack_from("<I", v_pay, 8 + k * 4)[0] for k in range(60)] + [v_tot]
        for k in range(60):
            dec = zlib.decompress(v_pay[v_offs[k] : v_offs[k + 1]])
            assert len(dec) == exp_lens[k], f"Round-trip slot {k} mismatch"
        v_cert_start = 512 + ((v_dsize + 15) & ~15)
        assert v_bin[v_cert_start : v_cert_start + len(orig_certs)] == orig_certs, "Cert tail mismatch!"
        logo_sha = sha256_file(logo_path)
        print(f"   OK logo_v12.bin: {len(logo_out):,} bytes (payload={new_total_len:,}), all 60 slots + cert tail verified! sha256={logo_sha[:16]}...")

        # 5. Contact-sheet visual previews
        print("5. Building visual contact-sheet previews...")
        build_contact_sheet(
            boot_preview_cards,
            cols=3,
            title="V12 Jelly Bean (4.1-4.3) BootAnimation (480x854 @ 30fps)",
            out_path=PREVIEW_BOOT,
        )

        # Charger contact sheet uses the DE-INTERLACED decoded frames to prove zero vertical-stripe corruption!
        charger_cards = [
            ("LK Slot 2 (Ring Only)", lk_slot2_im),
            ("0-19%  f00 (12%)", sim_percent_overlay(dec_prod[0], font_img, "12%")),
            ("0-19%  f04 (12%)", sim_percent_overlay(dec_prod[4], font_img, "12%")),
            ("20-49% f11 (36%)", sim_percent_overlay(dec_prod[11], font_img, "36%")),
            ("50-79% f19 (68%)", sim_percent_overlay(dec_prod[19], font_img, "68%")),
            ("80-99% f28 (89%)", sim_percent_overlay(dec_prod[28], font_img, "89%")),
            ("100%   f32 (full)", sim_percent_overlay(dec_prod[32], font_img, "100%")),
            ("100%   f39 (full)", sim_percent_overlay(dec_prod[39], font_img, "100%")),
            ("Error / Fail Ring", Image.new("RGB", (480, 854), (0, 0, 0))),
            ("LK Slot 41 (Plug)", lk_plug_im),
        ]
        # Paste fail ring properly into card 8
        fail_full = Image.new("RGB", (480, 854), (0, 0, 0))
        fail_full.paste(fail_im, ((480 - RING_SIZE) // 2, (854 - RING_SIZE) // 2))
        charger_cards[8] = ("Error / Fail Ring", fail_full)

        build_contact_sheet(
            charger_cards,
            cols=5,
            title="V12 Ring-Only Charger (Decoded libminui + LK Slots, ZERO A17 Logo)",
            out_path=PREVIEW_CHARGER,
        )

        if args.brain_dir:
            os.makedirs(args.brain_dir, exist_ok=True)
            shutil.copy2(PREVIEW_BOOT, os.path.join(args.brain_dir, "v12_bootanim_preview.png"))
            shutil.copy2(PREVIEW_CHARGER, os.path.join(args.brain_dir, "v12_charger_preview.png"))

        # 6. Write boot_charger_spec.json manifest
        inject_files = [
            {
                "src": bootanim_path,
                "dst": "system/product/media/bootanimation.zip",
                "mode": "0100644",
                "sha256": sha256_file(bootanim_path),
                "size": os.path.getsize(bootanim_path),
            },
            {
                "src": anim_staging_path,
                "dst": "system/product/etc/res/values/charger/animation.txt",
                "mode": "0100644",
                "sha256": sha256_file(anim_staging_path),
                "size": os.path.getsize(anim_staging_path),
            },
            {
                "src": prod_scale_path,
                "dst": "system/product/etc/res/images/charger/battery_scale.png",
                "mode": "0100644",
                "sha256": sha256_file(prod_scale_path),
                "size": os.path.getsize(prod_scale_path),
            },
            {
                "src": prod_fail_path,
                "dst": "system/product/etc/res/images/charger/battery_fail.png",
                "mode": "0100644",
                "sha256": sha256_file(prod_fail_path),
                "size": os.path.getsize(prod_fail_path),
            },
            {
                "src": prod_fail_path,
                "dst": "system/product/etc/res/images/charger/battery_overheat.png",
                "mode": "0100644",
                "sha256": sha256_file(prod_fail_path),
                "size": os.path.getsize(prod_fail_path),
            },
            {
                "src": font_path,
                "dst": "system/product/etc/res/images/charger/font_percent.png",
                "mode": "0100644",
                "sha256": sha256_file(font_path),
                "size": os.path.getsize(font_path),
            },
            {
                "src": sys_scale_path,
                "dst": "system/etc/res/images/charger/battery_scale.png",
                "mode": "0100644",
                "sha256": sha256_file(sys_scale_path),
                "size": os.path.getsize(sys_scale_path),
            },
            {
                "src": sys_fail_path,
                "dst": "system/etc/res/images/charger/battery_fail.png",
                "mode": "0100644",
                "sha256": sha256_file(sys_fail_path),
                "size": os.path.getsize(sys_fail_path),
            },
        ]
        spec = {
            "version": "V12",
            "theme": "Android Jelly Bean (4.1-4.3) bootanimation + clean ring-only charger (no A17 logo)",
            "bootanimation": {
                "resolution": f"{BOOT_W}x{BOOT_H}",
                "fps": BOOT_FPS,
                "part0_frames": PART0_FRAMES,
                "part1_frames": PART1_FRAMES,
                "compression": "ZIP_STORED",
            },
            "charger": {
                "ring_size": f"{RING_SIZE}x{RING_SIZE}",
                "frames": 40,
                "encoding": "libminui row-interlaced 24-bit RGB (y % frames)",
                "fallback_frames": 6,
                "font_cell": f"{CHAR_W}x{CHAR_H}",
                "has_a17_logo": False,
            },
            "logo_bin": {
                "path": logo_path,
                "sha256": logo_sha,
                "size": len(logo_out),
                "payload_size": new_total_len,
                "slots": 60,
                "has_a17_logo": False,
            },
            "inject_files": inject_files,
            "previews": {
                "bootanimation": PREVIEW_BOOT,
                "charger": PREVIEW_CHARGER,
            },
        }
        spec_path = os.path.join(staging, "boot_charger_spec.json")
        with open(spec_path, "w", encoding="utf-8") as f:
            json.dump(spec, f, indent=2)
            f.write("\n")
        print(f"   OK boot_charger_spec.json written to {spec_path}")
        print("DONE!")
        return 0
    finally:
        shutil.rmtree(work_dir, ignore_errors=True)


if __name__ == "__main__":
    raise SystemExit(main())
