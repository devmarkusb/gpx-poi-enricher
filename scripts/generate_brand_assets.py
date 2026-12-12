#!/usr/bin/env python3
"""Generate shared brand bitmaps: Play listing images and the desktop GUI icon."""

from __future__ import annotations

import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

# Brand (distinct from sibling gpx-link blue)
TEAL = (0x0D, 0x94, 0x88)
WHITE = (255, 255, 255)
SLATE_L = (0x0F, 0x17, 0x2A)
SLATE_R = (0x13, 0x4E, 0x4A)

_REPO = Path(__file__).resolve().parent.parent
OUT_DIR = _REPO / "android/fastlane/metadata/android/en-US/images"
PKG_ICON = _REPO / "src/gpx_poi_enricher/data/app_icon.png"


def try_font(size: int) -> ImageFont.FreeTypeFont | ImageFont.ImageFont:
    candidates = [
        "/System/Library/Fonts/Supplemental/Arial Bold.ttf",
        "/System/Library/Fonts/Supplemental/Arial.ttf",
        "/Library/Fonts/Arial.ttf",
        "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
        "/usr/share/fonts/truetype/liberation/LiberationSans-Bold.ttf",
    ]
    for p in candidates:
        fp = Path(p)
        if fp.is_file():
            return ImageFont.truetype(str(fp), size=size)
    return ImageFont.load_default()


def draw_pin(
    draw: ImageDraw.ImageDraw,
    cx: float,
    cy: float,
    scale: float,
    fill,
    outline=None,
) -> None:
    """Simple map-pin silhouette (symmetric teardrop)."""
    r = 12 * scale
    stem_h = 28 * scale
    tip_y = cy + stem_h
    tip_x = cx
    pin_outline = outline or fill
    base_l = (cx - r * 0.85, cy + r * 0.35)
    base_r = (cx + r * 0.85, cy + r * 0.35)
    draw.polygon([base_l, base_r, (tip_x, tip_y)], fill=fill, outline=pin_outline)
    draw.ellipse((cx - r, cy - r, cx + r, cy + r), fill=fill, outline=pin_outline)
    hole_r = r * 0.38
    draw.ellipse(
        (cx - hole_r, cy - hole_r, cx + hole_r, cy + hole_r),
        fill=WHITE if fill == TEAL else TEAL,
        outline=None,
    )


def gen_icon_512() -> Image.Image:
    w = h = 512
    img = Image.new("RGBA", (w, h), WHITE + (255,))
    draw = ImageDraw.Draw(img)
    draw.rounded_rectangle((0, 0, w - 1, h - 1), radius=112, fill=WHITE)
    draw_pin(draw, w / 2, h / 2 - 18, scale=11.2, fill=TEAL)
    return img.convert("RGB")


def gen_feature_1024_500() -> Image.Image:
    w, h = 1024, 500
    img = Image.new("RGB", (w, h))
    px = img.load()
    for x in range(w):
        t = x / (w - 1)
        r = int(SLATE_L[0] + (SLATE_R[0] - SLATE_L[0]) * t)
        g = int(SLATE_L[1] + (SLATE_R[1] - SLATE_L[1]) * t)
        b = int(SLATE_L[2] + (SLATE_R[2] - SLATE_L[2]) * t)
        for y in range(h):
            px[x, y] = (r, g, b)
    draw = ImageDraw.Draw(img)
    title_font = try_font(48)
    sub_font = try_font(22)

    # Google Play renders feature graphics in several card formats and may crop
    # the left/right edges. Keep all meaningful content inside the central area.
    def centered_text(y: int, text: str, font, fill) -> None:
        left, top, right, bottom = draw.textbbox((0, 0), text, font=font)
        x = (w - (right - left)) / 2 - left
        draw.text((x, y - top), text, font=font, fill=fill)

    draw_pin(draw, w / 2, 138, scale=3.9, fill=TEAL, outline=(0x0F, 0x76, 0x6E))
    centered_text(254, "GPX POI Enricher", title_font, WHITE)
    centered_text(
        332, "Find campsites and other stops along your route", sub_font, (0xCC, 0xFB, 0xF1)
    )
    return img


def main() -> int:
    OUT_DIR.mkdir(parents=True, exist_ok=True)

    icon = gen_icon_512()
    icon_path = OUT_DIR / "icon.png"
    icon.save(icon_path, "PNG", optimize=True)
    print(f"Wrote {icon_path}")

    PKG_ICON.parent.mkdir(parents=True, exist_ok=True)
    icon.save(PKG_ICON, "PNG", optimize=True)
    print(f"Wrote {PKG_ICON}")

    feat = gen_feature_1024_500()
    feat_path = OUT_DIR / "featureGraphic.png"
    feat.save(feat_path, "PNG", optimize=True)
    print(f"Wrote {feat_path}")

    return 0


if __name__ == "__main__":
    sys.exit(main())
