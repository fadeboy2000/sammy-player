"""Draws the launcher icon and the TV banner. Needs pillow and a Noto CJK (or similar) bold font: make_icon.py <font>"""
import os, sys
from PIL import Image, ImageDraw, ImageFont
res = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../app/src/main/res")
INK, TOMATO, SUN, MINT, CREAM, SKY = "#122027", "#FF5638", "#FFC928", "#35D6AE", "#FFF3DC", "#57B8FF"
def disc(d, x, y, r, c): d.ellipse([x - r, y - r, x + r, y + r], fill=c)
def record(d, x, y, r):
    """a record whose label is a smiling face"""
    disc(d, x, y, r, INK)
    for i in range(4): k = r * (.9 - i * .1); d.ellipse([x - k, y - k, x + k, y + k], outline="#33505B", width=max(2, int(r * .012)))
    k = r * .5; disc(d, x, y, k, SUN)
    for s in (-1, 1): disc(d, x + s * k * .36, y - k * .14, k * .12, INK)
    m = k * .5; d.arc([x - m, y - m * .8, x + m, y + m * 1.1], 20, 160, fill=INK, width=int(k * .13))
    for s in (-1, 1): disc(d, x + s * k * .66, y + k * .22, k * .12, TOMATO)
S = 4
im = Image.new("RGB", (512 * S, 512 * S), TOMATO); d = ImageDraw.Draw(im)
d.polygon([(0, 512 * S), (512 * S, 0), (512 * S, 512 * S)], fill=MINT)
record(d, 256 * S, 256 * S, 196 * S)
mask = Image.new("L", im.size, 0); ImageDraw.Draw(mask).rounded_rectangle([0, 0, im.width, im.height], 112 * S, fill=255); im.putalpha(mask)
im.resize((512, 512), Image.LANCZOS).save(f"{res}/mipmap-xxxhdpi/ic_launcher.png")
W, H = 640, 360
im = Image.new("RGB", (W * S, H * S), TOMATO); d = ImageDraw.Draw(im)
d.polygon([(0, H * S), (W * S * .62, 0), (W * S, 0), (W * S, H * S)], fill=MINT)
record(d, 186 * S, 180 * S, 142 * S)
f = lambda n: ImageFont.truetype(sys.argv[1], n * S, index=0)
d.text((354 * S, 84 * S), "Sammy", font=f(68), fill=INK); d.text((350 * S, 176 * S), "音樂", font=f(96), fill=INK)
im.resize((W, H), Image.LANCZOS).save(f"{res}/drawable-nodpi/banner.png")
