#!/usr/bin/env python3
"""Generate TeleSpace launcher mipmaps from the decoded logo PNG.

The repo is pushed as UTF-8 text only, so the logo ships as
icon/telespace-logo.png.b64 and CI decodes it to icon/telespace-logo.png,
then runs this script to create every mipmap PNG before the Gradle build.

Usage: python3 icon/generate_icons.py [logo_png] [res_dir]
Defaults: icon/telespace-logo.png  app/src/main/res

The approved logo is a flat single sky-blue background with a small centred
white cloud + paper-plane, so every variant is a plain centred resize of the
full square artwork: nothing is cropped, the margin stays balanced, and no
part of the artwork touches or crosses the launcher mask edge. The round
variant only adds a circular alpha mask; the adaptive-icon foreground is the
same full-bleed artwork at 108dp (its background colour matches the logo).
"""

import os
import sys

from PIL import Image, ImageDraw

# density -> (launcher px at 48dp, adaptive foreground px at 108dp)
DENSITIES = {
    "mdpi": (48, 108),
    "hdpi": (72, 162),
    "xhdpi": (96, 216),
    "xxhdpi": (144, 324),
    "xxxhdpi": (192, 432),
}


def circular_mask(size):
    """Antialiased circular alpha mask (supersampled 4x)."""
    scale = 4
    big = Image.new("L", (size * scale, size * scale), 0)
    ImageDraw.Draw(big).ellipse((0, 0, size * scale, size * scale), fill=255)
    return big.resize((size, size), Image.LANCZOS)


def main():
    logo_path = sys.argv[1] if len(sys.argv) > 1 else "icon/telespace-logo.png"
    res_dir = sys.argv[2] if len(sys.argv) > 2 else "app/src/main/res"

    logo = Image.open(logo_path).convert("RGB")
    if logo.width != logo.height:
        side = min(logo.size)
        left = (logo.width - side) // 2
        top = (logo.height - side) // 2
        logo = logo.crop((left, top, left + side, top + side))

    for density, (launcher_px, foreground_px) in DENSITIES.items():
        out_dir = os.path.join(res_dir, "mipmap-" + density)
        os.makedirs(out_dir, exist_ok=True)

        square = logo.resize((launcher_px, launcher_px), Image.LANCZOS)
        square.save(os.path.join(out_dir, "ic_launcher.png"))

        round_icon = square.convert("RGBA")
        round_icon.putalpha(circular_mask(launcher_px))
        round_icon.save(os.path.join(out_dir, "ic_launcher_round.png"))

        foreground = logo.resize((foreground_px, foreground_px), Image.LANCZOS)
        foreground.convert("RGBA").save(
            os.path.join(out_dir, "ic_launcher_foreground.png")
        )
        print(
            "%s: ic_launcher/ic_launcher_round %dx%d, foreground %dx%d"
            % (density, launcher_px, launcher_px, foreground_px, foreground_px)
        )


if __name__ == "__main__":
    main()
