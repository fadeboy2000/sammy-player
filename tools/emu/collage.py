#!/usr/bin/env python3
"""Contact sheets of the v1.6.0 screenshots: one sheet per style, plus the five home screens side by side."""
import os, sys
from PIL import Image, ImageDraw, ImageFont

SRC = os.environ.get("SHOTS", "shots")
OUT = sys.argv[1] if len(sys.argv) > 1 else SRC + "/sheets"
os.makedirs(OUT, exist_ok=True)
STYLES = [("brass", "黃銅劇院"), ("neon", "霓虹夜幕"), ("paper", "剪紙戲台"), ("blueprint", "藍圖工坊"), ("pixel", "像素街機")]
SHOTS = [("00-tv-home", "電視主畫面的橫幅"), ("01-home", "首頁"), ("02-history-menu", "長按播放紀錄"), ("03-nas-menu", "長按 NAS"),
         ("05-folder-episodes", "資料夾：影片"), ("06-folder-parent", "資料夾：子資料夾"), ("07-folder-shares", "共用資料夾"), ("08-nas-edit", "NAS 連線設定"), ("08b-nas-edit-form", "NAS 連線設定（收起鍵盤）"),
         ("04-settings", "設定：切換風格"), ("04b-settings-more", "設定：下半頁"), ("09-player", "播放控制列"), ("10-player-subtitles", "字幕選單"),
         ("11-player-subtitle-style", "字幕樣式"), ("12-player-cover-adjust", "調整遮蓋框"), ("13-player-audio", "音軌選單"), ("14-player-more", "更多"),
         ("15-player-episodes", "選集")]
F = "/usr/share/fonts/opentype/noto/NotoSansCJK-Bold.ttc"

def tc_font(size):
    for i in range(10):
        try:
            f = ImageFont.truetype(F, size, index=i)
        except OSError:
            break
        if "TC" in " ".join(f.getname()):
            return f
    return ImageFont.truetype(F, size)

TW, TH, PAD, LAB = 640, 360, 24, 46
def sheet(key, name):
    items = [(f, l) for f, l in SHOTS if os.path.exists(f"{SRC}/{key}-{f}.png")]
    cols = 4; rows = (len(items) + cols - 1) // cols
    W = cols * TW + (cols + 1) * PAD; H = 110 + rows * (TH + LAB + PAD) + PAD
    im = Image.new("RGB", (W, H), (24, 24, 30)); d = ImageDraw.Draw(im)
    d.text((PAD, 28), f"Sammy 播放器 v1.6.0 · {name}（{key}）· 全部畫面", font=tc_font(44), fill=(245, 240, 230))
    for i, (f, l) in enumerate(items):
        r, c = divmod(i, cols)
        x = PAD + c * (TW + PAD); y = 110 + r * (TH + LAB + PAD)
        s = Image.open(f"{SRC}/{key}-{f}.png").convert("RGB").resize((TW, TH), Image.LANCZOS)
        im.paste(s, (x, y))
        d.text((x + 4, y + TH + 6), f"{i + 1:02d}  {l}", font=tc_font(26), fill=(220, 215, 205))
    im.save(f"{OUT}/v1.6.0-{key}-all.png", optimize=True)
    print(key, len(items), "shots", im.size)

def homes():
    tw, th = 900, 506
    W = 2 * tw + 3 * PAD; rows = 3
    H = 110 + rows * (th + LAB + PAD) + PAD
    im = Image.new("RGB", (W, H), (24, 24, 30)); d = ImageDraw.Draw(im)
    d.text((PAD, 28), "Sammy 播放器 v1.6.0 · 五種風格的首頁", font=tc_font(44), fill=(245, 240, 230))
    cells = [(k, n, "01-home") for k, n in STYLES] + [("brass", "設定裡的風格選擇", "04-settings")]
    for i, (k, n, f) in enumerate(cells):
        p = f"{SRC}/{k}-{f}.png"
        if not os.path.exists(p): continue
        r, c = divmod(i, 2)
        x = PAD + c * (tw + PAD); y = 110 + r * (th + LAB + PAD)
        im.paste(Image.open(p).convert("RGB").resize((tw, th), Image.LANCZOS), (x, y))
        d.text((x + 4, y + th + 6), n if f != "01-home" else f"{n}（{k}）", font=tc_font(28), fill=(220, 215, 205))
    im.save(f"{OUT}/v1.6.0-five-homes.png", optimize=True)
    print("homes", im.size)

if __name__ == "__main__":
    for k, n in STYLES:
        sheet(k, n)
    homes()
