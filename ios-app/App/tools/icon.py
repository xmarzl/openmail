"""Zeichnet das App-Symbol (1024 x 1024, ohne Transparenz): weißer Umschlag auf der Primärfarbe.
Aufruf: python3 tools/icon.py  (braucht Pillow). Ergebnis: Resources/Assets.xcassets/AppIcon.appiconset/icon-1024.png
"""
from pathlib import Path
from PIL import Image, ImageDraw

S = 4  # Überabtastung für glatte Kanten
N = 1024 * S
img = Image.new("RGB", (N, N), (0x67, 0x50, 0xA4))
d = ImageDraw.Draw(img)
l, t, r, b = 212 * S, 322 * S, 812 * S, 702 * S
d.rounded_rectangle((l, t, r, b), radius=48 * S, fill=(255, 255, 255))
w = 30 * S
mid = ((l + r) // 2, t + 215 * S)
d.line([(l + 40 * S, t + 44 * S), mid, (r - 40 * S, t + 44 * S)], fill=(0x67, 0x50, 0xA4), width=w, joint="curve")
out = Path(__file__).resolve().parent.parent / "Resources/Assets.xcassets/AppIcon.appiconset/icon-1024.png"
img.resize((1024, 1024), Image.LANCZOS).save(out, optimize=True)
