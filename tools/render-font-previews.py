"""Render catalog names from their exact TTF files for the offline font picker."""

import argparse
import hashlib
import json
import math
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont


ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app" / "src" / "main" / "assets"


def render(font_path, output, name, variable_weight):
    font = ImageFont.truetype(font_path, 48)
    if variable_weight:
        axes = font.get_variation_axes()
        font.set_variation_by_axes([
            min(axis["maximum"], max(axis["minimum"], 400)) if axis["name"] == b"Weight"
            else axis["default"]
            for axis in axes
        ])
    left, top, right, bottom = font.getbbox(name, anchor="ls")
    height = 68
    baseline = min(height - bottom - 2, max(51, 2 - top))
    sample = Image.new("RGBA", (math.ceil(right - left) + 2, height))
    ImageDraw.Draw(sample).text((1 - left, baseline), name, font=font, anchor="ls", fill=(0, 0, 0, 255))
    sample.save(output, "WEBP", lossless=True, method=6)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("font_directory", type=Path, help="directory with the catalog files named <id>.ttf")
    args = parser.parse_args()
    catalog = json.loads((ASSETS / "font-catalog.json").read_text(encoding="utf-8"))
    previews = ASSETS / "font-previews"
    previews.mkdir(exist_ok=True)
    for entry in catalog["fonts"]:
        font_path = args.font_directory / (entry["id"] + ".ttf")
        if hashlib.sha256(font_path.read_bytes()).hexdigest() != entry["sha256"]:
            raise ValueError(f"{font_path} does not match the catalog")
        render(font_path, previews / ("catalog-" + entry["id"] + ".webp"), entry["name"], "weights" in entry)


if __name__ == "__main__":
    main()
