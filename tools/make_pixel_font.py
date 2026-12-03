#!/usr/bin/env python3
"""Builds res/font/pixel.otf: GNU Unifont (dual GPLv2+ with font-embedding exception / SIL OFL 1.1)
cut down to the characters the app's own strings use plus common Chinese, for the pixel theme's titles, headings and buttons.

Run with a Python that has fontTools:  python tools/make_pixel_font.py /usr/share/fonts/opentype/unifont/unifont.otf
"""
import glob, os, re, sys
from fontTools import subset

src = sys.argv[1]
root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
chars = set(chr(c) for c in range(0x20, 0x7f))
chars |= set("，。、：；！？（）「」『』《》〈〉…—～・／＋－＝％＃＆＊＠　▶◀⏸⏩⏪⏭⏮✔✘✏←→↑↓·")
# Common Chinese characters too, so NAS and folder names typed by the user stay in the same lettering:
# Big5 level 1 (frequent traditional) and all of GB2312 (simplified), plus kana.
def table(codec, leads, trails):
    out = set()
    for a in leads:
        for b in trails:
            try:
                out.add(bytes([a, b]).decode(codec))
            except UnicodeDecodeError:
                pass
    return out
chars |= table("big5", range(0xA4, 0xC7), list(range(0x40, 0x7F)) + list(range(0xA1, 0xFF)))
chars |= table("gb2312", range(0xB0, 0xF8), range(0xA1, 0xFF))
chars |= set(chr(c) for c in range(0x3041, 0x3100))
for pat in ("app/src/main/res/layout/*.xml", "app/src/main/java/**/*.kt"):
    for fn in glob.glob(os.path.join(root, pat), recursive=True):
        text = open(fn, encoding="utf-8").read()
        chars |= {ch for ch in text if ord(ch) > 0x7f and ord(ch) <= 0xffff}
out = os.path.join(root, "app/src/main/res/font/pixel.otf")
os.makedirs(os.path.dirname(out), exist_ok=True)
opts = subset.Options()
opts.layout_features = ["*"]
opts.name_IDs = ["*"]
opts.notdef_outline = True
font = subset.load_font(src, opts)
sub = subset.Subsetter(opts)
sub.populate(text="".join(sorted(chars)))
sub.subset(font)
subset.save_font(font, out, opts)
print(len(chars), "characters ->", out, os.path.getsize(out), "bytes")
