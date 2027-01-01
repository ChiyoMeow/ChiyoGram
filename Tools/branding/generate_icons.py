#!/usr/bin/env python3
"""
ChiyoGram reproducible brand asset generator.

Generates:
  - Master SVGs under Tools/branding/sources/
  - All Android VectorDrawables, adaptive icons, splash assets, and multi-density
    mipmap PNGs under TMessagesProj/src/main/res/

Requires: Python 3.9+ and Pillow (`pip install pillow`).
"""

import argparse
import json
import math
import os
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

BRANDING_DIR = Path(__file__).resolve().parent
REPO_ROOT = BRANDING_DIR.parent.parent
RES_DIR = REPO_ROOT / "TMessagesProj" / "src" / "main" / "res"
SOURCES_DIR = BRANDING_DIR / "sources"
COMMUNITY_DIR = BRANDING_DIR / "community"
CONFIG_PATH = BRANDING_DIR / "colors.json"

DENSITIES = [
    ("mdpi", 48),
    ("hdpi", 72),
    ("xhdpi", 96),
    ("xxhdpi", 144),
    ("xxxhdpi", 192),
]

BRANDING_FONT_CANDIDATES = [
    r"C:\Windows\Fonts\segoeuib.ttf",
    "/System/Library/Fonts/SFNSDisplay-Bold.otf",
    "/System/Library/Fonts/Supplemental/Arial Bold.ttf",
    "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
    "/usr/share/fonts/truetype/noto/NotoSans-Bold.ttf",
    "/usr/share/fonts/opentype/noto/NotoSans-Bold.ttf",
]

MONO_FONT_CANDIDATES = [
    r"C:\Windows\Fonts\consolab.ttf",
    "/System/Library/Fonts/Supplemental/Courier New Bold.ttf",
    "/usr/share/fonts/truetype/dejavu/DejaVuSansMono-Bold.ttf",
    "/usr/share/fonts/truetype/liberation/LiberationMono-Bold.ttf",
] + BRANDING_FONT_CANDIDATES


def hex_to_rgba(hex_color: str, alpha: int = 255):
    h = hex_color.lstrip("#")
    return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16), alpha)


def _fillet_corner(p_prev, vertex, p_next, radius):
    def unit(dx, dy):
        length = math.hypot(dx, dy)
        return (dx / length, dy / length)

    u1 = unit(p_prev[0] - vertex[0], p_prev[1] - vertex[1])
    u2 = unit(p_next[0] - vertex[0], p_next[1] - vertex[1])
    dot = max(-1.0, min(1.0, u1[0] * u2[0] + u1[1] * u2[1]))
    alpha = math.acos(dot)
    sweep = math.pi - alpha
    dist = radius / math.tan(alpha / 2.0)
    t1 = (vertex[0] + u1[0] * dist, vertex[1] + u1[1] * dist)
    t2 = (vertex[0] + u2[0] * dist, vertex[1] + u2[1] * dist)
    handle = (4.0 / 3.0) * math.tan(sweep / 4.0) * radius
    c1 = (t1[0] - u1[0] * handle, t1[1] - u1[1] * handle)
    c2 = (t2[0] - u2[0] * handle, t2[1] - u2[1] * handle)
    return (t1, c1, c2, t2)


def get_cursor_bezier_segments_uv(geom: dict):
    shift_u = geom["shift_u"]
    u_t = geom["u_tip"] + shift_u
    u_w = geom["u_wing"] + shift_u
    v_w = geom["v_wing"]
    u_n = geom["u_notch"] + shift_u
    r_tip = geom["r_tip"]
    r_wing = geom["r_wing"]
    ra = math.radians(geom["rear_angle_deg"])

    tip = (u_t, 0.0)
    wr = (u_w, v_w)
    wl = (u_w, -v_w)
    notch = (u_n, 0.0)

    d_wr_in = (math.sin(ra), -math.cos(ra))
    d_wl_in = (math.sin(ra), +math.cos(ra))
    p_wr_guide = (wr[0] + d_wr_in[0] * 0.5, wr[1] + d_wr_in[1] * 0.5)
    p_wl_guide = (wl[0] + d_wl_in[0] * 0.5, wl[1] + d_wl_in[1] * 0.5)

    seg_nose = _fillet_corner(wl, tip, wr, r_tip)
    seg_wing_r = _fillet_corner(tip, wr, p_wr_guide, r_wing)
    seg_wing_l = _fillet_corner(p_wl_guide, wl, tip, r_wing)

    t_l, _, _, t_r = seg_nose
    wr_out, _, _, wr_in = seg_wing_r
    wl_in, _, _, wl_out = seg_wing_l

    def lerp(a, b, t):
        return (a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t)

    seg_edge_r = (t_r, lerp(t_r, wr_out, 1 / 3), lerp(t_r, wr_out, 2 / 3), wr_out)
    seg_edge_l = (wl_out, lerp(wl_out, t_l, 1 / 3), lerp(wl_out, t_l, 2 / 3), t_l)

    span_v = wr_in[1]
    c_r1 = (wr_in[0] + d_wr_in[0] * span_v * 0.36, wr_in[1] + d_wr_in[1] * span_v * 0.36)
    c_r2 = (notch[0], notch[1] + span_v * 0.45)
    seg_notch_r = (wr_in, c_r1, c_r2, notch)

    c_l1 = (notch[0], notch[1] - span_v * 0.45)
    c_l2 = (wl_in[0] + d_wl_in[0] * span_v * 0.36, wl_in[1] + d_wl_in[1] * span_v * 0.36)
    seg_notch_l = (notch, c_l1, c_l2, wl_in)

    return [seg_nose, seg_edge_r, seg_wing_r, seg_notch_r, seg_notch_l, seg_wing_l, seg_edge_l]


def uv_to_xy(u, v, cx, cy, radius, angle_deg):
    rad = math.radians(angle_deg)
    ca, sa = math.cos(rad), math.sin(rad)
    return (cx + (u * ca + v * sa) * radius, cy + (-u * sa + v * ca) * radius)


def cubic_bezier(p0, p1, p2, p3, steps=56):
    pts = []
    for i in range(steps):
        t = i / steps
        mt = 1.0 - t
        x = mt**3 * p0[0] + 3 * mt**2 * t * p1[0] + 3 * mt * t**2 * p2[0] + t**3 * p3[0]
        y = mt**3 * p0[1] + 3 * mt**2 * t * p1[1] + 3 * mt * t**2 * p2[1] + t**3 * p3[1]
        pts.append((x, y))
    return pts


def build_svg_path(segs, cx, cy, radius, angle_deg):
    start = uv_to_xy(*segs[0][0], cx, cy, radius, angle_deg)
    parts = [f"M{start[0]:.2f},{start[1]:.2f}"]
    for _, p1, p2, p3 in segs:
        c1 = uv_to_xy(*p1, cx, cy, radius, angle_deg)
        c2 = uv_to_xy(*p2, cx, cy, radius, angle_deg)
        end = uv_to_xy(*p3, cx, cy, radius, angle_deg)
        parts.append(f"C{c1[0]:.2f},{c1[1]:.2f} {c2[0]:.2f},{c2[1]:.2f} {end[0]:.2f},{end[1]:.2f}")
    parts.append("Z")
    return "".join(parts)


def draw_thick_closed_path(draw, pts, stroke_radius, color):
    n = len(pts)
    r = stroke_radius
    for i in range(n):
        x0, y0 = pts[i]
        x1, y1 = pts[(i + 1) % n]
        dx, dy = x1 - x0, y1 - y0
        dist = math.hypot(dx, dy)
        if dist > 1e-6:
            nx, ny = -dy / dist * r, dx / dist * r
            draw.polygon(
                [(x0 + nx, y0 + ny), (x1 + nx, y1 + ny), (x1 - nx, y1 - ny), (x0 - nx, y0 - ny)],
                fill=color,
            )
        draw.ellipse((x0 - r, y0 - r, x0 + r, y0 + r), fill=color)


def render_app_icon(segs, geom, size, bg_color, fill_color, stroke_color, shape, outer_border=None, supersample=4):
    s = size * supersample
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    draw = ImageDraw.Draw(img)

    pad = int(s * 0.02)
    diam = s - 2 * pad
    box = (pad, pad, s - pad, s - pad)

    if shape == "circle":
        draw.ellipse(box, fill=bg_color)
        if outer_border:
            draw.ellipse(box, outline=outer_border, width=max(1, int(s * 0.012)))
    elif shape == "squircle":
        r = int(diam * 0.28)
        draw.rounded_rectangle(box, radius=r, fill=bg_color)
        if outer_border:
            draw.rounded_rectangle(box, radius=r, outline=outer_border, width=max(1, int(s * 0.012)))

    cx, cy = s / 2.0, s / 2.0
    radius = (diam / 2.0) * geom["cursor_scale"]
    pts = []
    for p0, p1, p2, p3 in segs:
        for u, v in cubic_bezier(p0, p1, p2, p3, steps=56):
            pts.append(uv_to_xy(u, v, cx, cy, radius, geom["angle_deg"]))

    stroke_r = diam * geom["visible_stroke_ratio"]
    draw_thick_closed_path(draw, pts, stroke_r, stroke_color)
    draw.polygon(pts, fill=fill_color)
    return img.resize((size, size), Image.Resampling.LANCZOS)


def write_text(path: Path, content: str):
    path.parent.mkdir(parents=True, exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write(content)


def generate_source_svgs(segs, config):
    geom = config["geometry"]
    sakura = config["variants"][0]
    angle = geom["angle_deg"]

    # 1. Master 512x512 circular brand logo SVG
    r_bg = 246.0
    diam = r_bg * 2.0
    cursor_r = r_bg * geom["cursor_scale"] * 1.06
    stroke_w = diam * geom["visible_stroke_ratio"]
    logo_path = build_svg_path(segs, 256.0, 256.0, cursor_r, angle)
    chiyogram_svg = f'''<svg xmlns="http://www.w3.org/2000/svg" width="512" height="512" viewBox="0 0 512 512">
  <circle cx="256" cy="256" r="{r_bg:.0f}" fill="{sakura["background"]}" />
  <path d="{logo_path}" fill="{sakura["fill"]}" stroke="{sakura["stroke"]}" stroke-width="{stroke_w:.2f}" stroke-linejoin="round" stroke-linecap="round" />
</svg>
'''
    write_text(SOURCES_DIR / "chiyogram.svg", chiyogram_svg)

    # 2. Android 13+ Monochrome 108x108 SVG
    mono_path = build_svg_path(segs, 54.0, 54.0, 35.0 * 0.96, angle)
    monochrome_svg = f'''<svg xmlns="http://www.w3.org/2000/svg" width="108" height="108" viewBox="0 0 108 108">
  <path d="{mono_path}" fill="none" stroke="#FFFFFF" stroke-width="4.60" stroke-linejoin="round" stroke-linecap="round" />
</svg>
'''
    write_text(SOURCES_DIR / "monochrome.svg", monochrome_svg)

    # 3. 24x24 Notification Style A SVG
    notif_path = build_svg_path(segs, 12.0, 12.0, 24.0 * 0.70, angle)
    notification_svg = f'''<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24">
  <path d="{notif_path}" fill="none" stroke="#FFFFFF" stroke-width="2.76" stroke-linejoin="round" stroke-linecap="round" />
</svg>
'''
    write_text(SOURCES_DIR / "notification.svg", notification_svg)


def generate_android_resources(segs, config, font_path=None, skip_branding=False):
    geom = config["geometry"]
    splash = config["splash"]
    variants = config["variants"]
    angle = geom["angle_deg"]

    # 1. Color resources
    color_lines = ['<?xml version="1.0" encoding="utf-8"?>', "<resources>"]
    for v in variants:
        color_lines.append(f'    <color name="{v["color_name"]}">{v["background"]}</color>')
    color_lines.append("</resources>\n")
    write_text(RES_DIR / "values" / "chiyogram_icon_colors.xml", "\n".join(color_lines))

    # 2. Adaptive foreground VectorDrawables + Monochrome
    ref_radius = 35.0 * geom["cursor_scale"] * 1.06
    stroke_w = 70.0 * geom["visible_stroke_ratio"]
    fg_path = build_svg_path(segs, 54.0, 54.0, ref_radius, angle)

    seen_fg = {}
    for v in variants:
        seen_fg[v["foreground_group"]] = (v["fill"], v["stroke"])

    for fg_group, (fill_hex, stroke_hex) in seen_fg.items():
        xml = f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path
        android:fillColor="{fill_hex}"
        android:strokeColor="{stroke_hex}"
        android:strokeWidth="{stroke_w:.2f}"
        android:strokeLineJoin="round"
        android:strokeLineCap="round"
        android:pathData="{fg_path}" />
</vector>
'''
        write_text(RES_DIR / "drawable" / f"ic_launcher_chiyo_foreground_{fg_group}.xml", xml)

    mono_path = build_svg_path(segs, 54.0, 54.0, 35.0 * 0.96, angle)
    mono_xml = f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path
        android:fillColor="#00000000"
        android:strokeColor="#FFFFFF"
        android:strokeWidth="4.60"
        android:strokeLineJoin="round"
        android:strokeLineCap="round"
        android:pathData="{mono_path}" />
</vector>
'''
    write_text(RES_DIR / "drawable" / "ic_launcher_chiyo_monochrome.xml", mono_xml)

    # 3. 24dp Notification small icon (Style A)
    notif_path = build_svg_path(segs, 12.0, 12.0, 24.0 * 0.70, angle)
    notif_xml = f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="24"
    android:viewportHeight="24"
    android:tint="#FFFFFF">
    <!-- ChiyoGram Style A monochrome hollow bold-outline cursor -->
    <path
        android:fillColor="#00000000"
        android:strokeColor="#FFFFFF"
        android:strokeWidth="2.76"
        android:strokeLineJoin="round"
        android:strokeLineCap="round"
        android:pathData="{notif_path}" />
</vector>
'''
    write_text(RES_DIR / "drawable-anydpi" / "chiyogram_notification.xml", notif_xml)

    # 4. Android 12+ Splash Screen static & animated VectorDrawables
    sakura = variants[0]
    circle_r = splash["circle_radius_dp"]
    splash_diam = circle_r * 2.0
    splash_cursor_r = circle_r * geom["cursor_scale"] * 1.06
    splash_stroke = splash_diam * geom["visible_stroke_ratio"]
    splash_cursor_path = build_svg_path(segs, 144.0, 144.0, splash_cursor_r, angle)
    circle_path = (
        f"M144,{144 - circle_r:.1f}A{circle_r:.1f},{circle_r:.1f} 0 1,1 144,{144 + circle_r:.1f}"
        f"A{circle_r:.1f},{circle_r:.1f} 0 1,1 144,{144 - circle_r:.1f}Z"
    )

    splash_xml = f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="288dp"
    android:height="288dp"
    android:viewportWidth="288"
    android:viewportHeight="288">
    <group
        android:name="emblem"
        android:pivotX="144"
        android:pivotY="144">
        <path
            android:name="circle_bg"
            android:fillColor="{sakura["background"]}"
            android:pathData="{circle_path}" />
        <group
            android:name="cursor"
            android:pivotX="144"
            android:pivotY="144">
            <path
                android:name="cursor_path"
                android:fillColor="{sakura["fill"]}"
                android:strokeColor="{sakura["stroke"]}"
                android:strokeWidth="{splash_stroke:.2f}"
                android:strokeLineJoin="round"
                android:strokeLineCap="round"
                android:pathData="{splash_cursor_path}" />
        </group>
    </group>
</vector>
'''
    write_text(RES_DIR / "drawable" / "ic_chiyogram_splash.xml", splash_xml)

    splash_anim_xml = '''<?xml version="1.0" encoding="utf-8"?>
<animated-vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:drawable="@drawable/ic_chiyogram_splash">
    <target android:name="emblem">
        <aapt:attr name="android:animation">
            <set android:ordering="together">
                <objectAnimator
                    android:duration="@integer/splash_screen_duration"
                    android:interpolator="@android:interpolator/overshoot"
                    android:propertyName="scaleX"
                    android:valueFrom="0.82"
                    android:valueTo="1.0"
                    android:valueType="floatType" />
                <objectAnimator
                    android:duration="@integer/splash_screen_duration"
                    android:interpolator="@android:interpolator/overshoot"
                    android:propertyName="scaleY"
                    android:valueFrom="0.82"
                    android:valueTo="1.0"
                    android:valueType="floatType" />
            </set>
        </aapt:attr>
    </target>
    <target android:name="cursor">
        <aapt:attr name="android:animation">
            <set android:ordering="together">
                <objectAnimator
                    android:duration="260"
                    android:interpolator="@android:interpolator/fast_out_slow_in"
                    android:propertyName="translateX"
                    android:valueFrom="-10"
                    android:valueTo="0"
                    android:valueType="floatType" />
                <objectAnimator
                    android:duration="260"
                    android:interpolator="@android:interpolator/fast_out_slow_in"
                    android:propertyName="translateY"
                    android:valueFrom="10"
                    android:valueTo="0"
                    android:valueType="floatType" />
            </set>
        </aapt:attr>
    </target>
</animated-vector>
'''
    write_text(RES_DIR / "drawable" / "ic_chiyogram_splash_animated.xml", splash_anim_xml)

    # 5. Splash branding wordmark PNGs (light & night)
    if not skip_branding:
        resolved_font = font_path
        if not resolved_font:
            for candidate in BRANDING_FONT_CANDIDATES:
                if os.path.exists(candidate):
                    resolved_font = candidate
                    break
        if not resolved_font:
            raise FileNotFoundError(
                "No bold sans-serif font found for splash branding PNGs; pass --font <path> or --skip-branding."
            )
        brand_densities = [
            ("xhdpi", 400, 160, 44),
            ("xxhdpi", 600, 240, 66),
            ("xxxhdpi", 800, 320, 88),
        ]
        for folder_prefix, color_hex in [
            ("drawable", splash["branding_light_color"]),
            ("drawable-night", splash["branding_night_color"]),
        ]:
            rgba = hex_to_rgba(color_hex)
            for dens, w, h, fsize in brand_densities:
                scale = 2
                img = Image.new("RGBA", (w * scale, h * scale), (0, 0, 0, 0))
                d = ImageDraw.Draw(img)
                font = ImageFont.truetype(resolved_font, fsize * scale)
                txt = splash["branding_text"]
                tb = d.textbbox((0, 0), txt, font=font)
                tw, th = tb[2] - tb[0], tb[3] - tb[1]
                d.text(((w * scale - tw) // 2 - tb[0], (h * scale - th) // 2 - tb[1]), txt, fill=rgba, font=font)
                out = img.resize((w, h), Image.Resampling.LANCZOS)
                out_path = RES_DIR / f"{folder_prefix}-{dens}" / "ic_chiyogram_splash_branding.png"
                out_path.parent.mkdir(parents=True, exist_ok=True)
                out.save(out_path, "PNG")

    # 6. Adaptive Icon XMLs + multi-density fallback PNGs
    for v in variants:
        key = v["key"]
        adaptive_xml = f'''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/{v["color_name"]}" />
    <foreground android:drawable="@drawable/ic_launcher_chiyo_foreground_{v["foreground_group"]}" />
    <monochrome android:drawable="@drawable/ic_launcher_chiyo_monochrome" />
</adaptive-icon>
'''
        write_text(RES_DIR / "mipmap-anydpi-v26" / f"ic_launcher_chiyo_{key}.xml", adaptive_xml)
        write_text(RES_DIR / "mipmap-anydpi-v26" / f"ic_launcher_chiyo_{key}_round.xml", adaptive_xml)

        border = v.get("outer_border")
        for dens, px in DENSITIES:
            for suffix, shape in [("", "squircle"), ("_round", "circle")]:
                icon_img = render_app_icon(
                    segs,
                    geom,
                    px,
                    bg_color=v["background"],
                    fill_color=v["fill"],
                    stroke_color=v["stroke"],
                    shape=shape,
                    outer_border=border,
                )
                out_path = RES_DIR / f"mipmap-{dens}" / f"ic_launcher_chiyo_{key}{suffix}.png"
                out_path.parent.mkdir(parents=True, exist_ok=True)
                icon_img.save(out_path, "PNG")


def _draw_cursor(draw, segs, geom, cx, cy, radius, stroke_r, fill_color, stroke_color):
    pts = []
    for p0, p1, p2, p3 in segs:
        for u, v in cubic_bezier(p0, p1, p2, p3, steps=56):
            pts.append(uv_to_xy(u, v, cx, cy, radius, geom["angle_deg"]))
    if stroke_color and stroke_r > 0:
        draw_thick_closed_path(draw, pts, stroke_r, stroke_color)
    if fill_color:
        draw.polygon(pts, fill=fill_color)


def _resolve_font(explicit_path, candidates):
    if explicit_path:
        return explicit_path
    for candidate in candidates:
        if os.path.exists(candidate):
            return candidate
    return None


def generate_community_avatars(segs, config, size=1024, mono_font_path=None):
    """
    Generate full-bleed 1024x1024 opaque PNG avatars (Scheme C) ready for Telegram upload:
      - chiyogram_channel.png (@ChiyoGram_Channel): Sakura Pink flagship main icon
      - chiyogram_chat.png    (@ChiyoGram_Chat):    Strawberry Cream + Sakura Pink speech bubble + white cursor
      - chiyogram_ci.png      (@ChiyoGram_CI):      #1F2732 night slate + pink/white cursor + crisp white 'CI' pill
    """
    geom = config["geometry"]
    splash = config["splash"]
    sakura = config["variants"][0]
    COMMUNITY_DIR.mkdir(parents=True, exist_ok=True)

    supersample = 2  # 2048x2048 -> 1024x1024 LANCZOS
    s = size * supersample
    diam = float(s)
    cx, cy = s / 2.0, s / 2.0

    # 1. @ChiyoGram_Channel — Pure Sakura Pink full-bleed square
    img_ch = Image.new("RGB", (s, s), sakura["background"])
    d_ch = ImageDraw.Draw(img_ch)
    _draw_cursor(
        d_ch, segs, geom, cx, cy,
        radius=(diam / 2.0) * geom["cursor_scale"],
        stroke_r=diam * geom["visible_stroke_ratio"],
        fill_color=sakura["fill"],
        stroke_color=sakura["stroke"],
    )
    img_ch.resize((size, size), Image.Resampling.LANCZOS).save(COMMUNITY_DIR / "chiyogram_channel.png", "PNG")

    # 2. @ChiyoGram_Chat — Strawberry Cream (#FFF0F5) + Sakura Pink black-outlined speech bubble + white cursor
    img_chat = Image.new("RGB", (s, s), "#FFF0F5")
    d_chat = ImageDraw.Draw(img_chat)
    bw, bh = diam * 0.61, diam * 0.51
    bx0, by0 = cx - bw / 2.0, cy - bh / 2.0 - diam * 0.028
    bx1, by1 = cx + bw / 2.0, cy + bh / 2.0 - diam * 0.028
    br = int(diam * 0.168)
    sw = int(diam * 0.043)
    tail_pts = [
        (bx0 + diam * 0.09, by1 - diam * 0.06),
        (bx0 + diam * 0.24, by1 - diam * 0.03),
        (bx0 + diam * 0.06, by1 + diam * 0.12),
    ]
    d_chat.rounded_rectangle((bx0 - sw, by0 - sw, bx1 + sw, by1 + sw), radius=br + sw, fill="#141416")
    draw_thick_closed_path(d_chat, tail_pts, sw * 1.15, "#141416")
    d_chat.rounded_rectangle((bx0, by0, bx1, by1), radius=br, fill=sakura["background"])
    draw_thick_closed_path(d_chat, tail_pts, sw * 0.30, sakura["background"])
    d_chat.polygon(tail_pts, fill=sakura["background"])
    _draw_cursor(
        d_chat, segs, geom,
        cx + diam * 0.005, (by0 + by1) / 2.0,
        radius=diam * 0.275,
        stroke_r=diam * 0.030,
        fill_color="#FFFFFF",
        stroke_color="#141416",
    )
    img_chat.resize((size, size), Image.Resampling.LANCZOS).save(COMMUNITY_DIR / "chiyogram_chat.png", "PNG")

    # 3. @ChiyoGram_CI — #1F2732 Night Slate + Sakura Pink white-outlined cursor + crisp white 'CI' pill
    night_bg = splash["background_night"]
    img_ci = Image.new("RGB", (s, s), night_bg)
    d_ci = ImageDraw.Draw(img_ci)
    _draw_cursor(
        d_ci, segs, geom,
        cx, s * 0.385,
        radius=(diam / 2.0) * 0.75,
        stroke_r=diam * 0.042,
        fill_color=sakura["background"],
        stroke_color="#FFFFFF",
    )
    pw, ph = diam * 0.315, diam * 0.150
    pill_cy = s * 0.750
    px0, py0 = cx - pw / 2.0, pill_cy - ph / 2.0
    d_ci.rounded_rectangle((px0, py0, px0 + pw, py0 + ph), radius=int(ph / 2.0), fill="#FFFFFF")
    resolved_mono = _resolve_font(mono_font_path, MONO_FONT_CANDIDATES)
    if not resolved_mono:
        raise FileNotFoundError("No bold monospace/sans font found for CI avatar; pass --mono-font <path>.")
    font = ImageFont.truetype(resolved_mono, int(ph * 0.72))
    txt = "CI"
    tb = d_ci.textbbox((0, 0), txt, font=font)
    tw, th = tb[2] - tb[0], tb[3] - tb[1]
    d_ci.text((cx - tw / 2.0 - tb[0], pill_cy - th / 2.0 - tb[1]), txt, fill=night_bg, font=font)
    img_ci.resize((size, size), Image.Resampling.LANCZOS).save(COMMUNITY_DIR / "chiyogram_ci.png", "PNG")


def main():
    parser = argparse.ArgumentParser(description="Generate ChiyoGram brand SVGs, community avatars, and Android icon resources.")
    parser.add_argument("--font", help="Path to a bold sans-serif TTF/OTF font for splash branding PNGs.")
    parser.add_argument("--mono-font", help="Path to a bold monospace TTF/OTF font for CI community avatar.")
    parser.add_argument("--skip-branding", action="store_true", help="Skip regenerating splash branding wordmark PNGs.")
    parser.add_argument("--skip-community", action="store_true", help="Skip regenerating community avatars under Tools/branding/community/.")
    args = parser.parse_args()

    with open(CONFIG_PATH, "r", encoding="utf-8") as f:
        config = json.load(f)

    segs = get_cursor_bezier_segments_uv(config["geometry"])
    generate_source_svgs(segs, config)
    generate_android_resources(segs, config, font_path=args.font, skip_branding=args.skip_branding)
    if not args.skip_community:
        generate_community_avatars(segs, config, mono_font_path=args.mono_font)
    print("Successfully generated ChiyoGram master SVGs, community avatars, and Android resources.")


if __name__ == "__main__":
    main()
