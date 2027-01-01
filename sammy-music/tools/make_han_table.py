"""Builds app/src/main/assets/han.txt: for U+4E00..U+9FFF, three lines of 20992 characters each:
pinyin initial, zhuyin initial, and the simplified form (so 周杰倫 is found by "zjl", "ㄓㄐㄌ" and 周杰伦).
Needs: pip install pypinyin opencc-python-reimplemented"""
import os
from opencc import OpenCC
from pypinyin import Style, pinyin
t2s = OpenCC("t2s")
py, zy, simp = [], [], []
for cp in range(0x4E00, 0xA000):
    c = chr(cp)
    p = pinyin(c, style=Style.NORMAL, errors=lambda _: ["-"])[0][0]
    z = pinyin(c, style=Style.BOPOMOFO, errors=lambda _: ["-"])[0][0]
    py.append(p[0] if p[0].isascii() and p[0].isalpha() else "-")
    zy.append(z[0] if "\u3105" <= z[0] <= "\u3129" else "-")
    s = t2s.convert(c)
    simp.append(s if len(s) == 1 and ord(s) < 0x10000 else c)
out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../app/src/main/assets/han.txt")
open(out, "w", encoding="utf-8").write("\n".join("".join(x) for x in (py, zy, simp)))
