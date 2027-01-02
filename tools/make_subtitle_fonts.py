#!/usr/bin/env python3
"""Builds the subtitle fonts in app/src/main/assets/subfonts: five pairs of a Chinese and an English typeface,
each merged into one TTF per weight, so VLC sizes and aligns both languages together.

    pip install fonttools uharfbuzz
    python3 tools/make_subtitle_fonts.py <folder with the source fonts> app/src/main/assets/subfonts [key ...]

Sources (all SIL OFL 1.1): github.com/google/fonts (ofl/…) and github.com/welai/glow-sans v0.93 (TC Condensed).
Characters outside Big5 level 1, GB2312 and kana come from fallback.ttf (key: fallback), the rest of the CJK
characters, Hangul and symbols in Noto Sans. VLC's fontconfig loads every glyph of every font it may use, which takes
very long for the system's own CJK collections, so the player does not let it see those.
"""
import io, os, sys
from concurrent.futures import ProcessPoolExecutor
import uharfbuzz as hb
from fontTools.feaLib.builder import addOpenTypeFeaturesFromString
from fontTools.fontBuilder import FontBuilder
from fontTools.misc.transform import Transform
from fontTools.pens.cu2quPen import Cu2QuPen
from fontTools.pens.recordingPen import DecomposingRecordingPen
from fontTools.pens.transformPen import TransformPen
from fontTools.pens.ttGlyphPen import TTGlyphPen
from fontTools.subset import Options, Subsetter
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont

UPM = 1000
ASCENT, DESCENT = 930, 250          # the line height Roboto has, which the player used before

# key: (weight name -> (CJK file, axes), weight name -> (Latin file, axes), Latin scale)
FONTS = {
    "gothic": ({"Light": ("NotoSansTC[wght].ttf", {"wght": 300}), "Regular": ("NotoSansTC[wght].ttf", {"wght": 430}), "Bold": ("NotoSansTC[wght].ttf", {"wght": 700})},
               {"Light": ("Figtree[wght].ttf", {"wght": 330}), "Regular": ("Figtree[wght].ttf", {"wght": 480}), "Bold": ("Figtree[wght].ttf", {"wght": 720})}, 1.06),
    "song": ({"Light": ("NotoSerifTC[wght].ttf", {"wght": 400}), "Regular": ("NotoSerifTC[wght].ttf", {"wght": 560}), "Bold": ("NotoSerifTC[wght].ttf", {"wght": 800})},
             {"Light": ("SourceSerif4[opsz,wght].ttf", {"opsz": 20, "wght": 400}), "Regular": ("SourceSerif4[opsz,wght].ttf", {"opsz": 20, "wght": 530}), "Bold": ("SourceSerif4[opsz,wght].ttf", {"opsz": 20, "wght": 720})}, 1.08),
    "round": ({"Light": ("ChironGoRoundTC[wght].ttf", {"wght": 300}), "Regular": ("ChironGoRoundTC[wght].ttf", {"wght": 430}), "Bold": ("ChironGoRoundTC[wght].ttf", {"wght": 700})},
              {"Light": ("Nunito[wght].ttf", {"wght": 370}), "Regular": ("Nunito[wght].ttf", {"wght": 520}), "Bold": ("Nunito[wght].ttf", {"wght": 760})}, 1.08),
    "kai": ({"Light": ("LXGWWenKaiTC-Light.ttf", None), "Regular": ("LXGWWenKaiTC-Regular.ttf", None), "Bold": ("LXGWWenKaiTC-Bold.ttf", None)},
            {"Light": ("AlegreyaSans-Light.ttf", None), "Regular": ("AlegreyaSans-Regular.ttf", None), "Bold": ("AlegreyaSans-Medium.ttf", None)}, 1.18),
    "narrow": ({"Light": ("GlowSansTC-Condensed-Regular.otf", None), "Regular": ("GlowSansTC-Condensed-Medium.otf", None), "Bold": ("GlowSansTC-Condensed-Bold.otf", None)},
               {"Light": ("BarlowSemiCondensed-Regular.ttf", None), "Regular": ("BarlowSemiCondensed-Medium.ttf", None), "Bold": ("BarlowSemiCondensed-Bold.ttf", None)}, 1.07),
}

FILL_WEIGHT = {"kai": {"Light": 250, "Regular": 300, "Bold": 400}, "narrow": {"Light": 400, "Regular": 500, "Bold": 700}}

# Everything Western, with the curly quotes and apostrophe (don’t); — … · and full-width signs stay Chinese.
LATIN = set(range(0x20, 0x7F)) | set(range(0xA0, 0x180)) - {0xB7, 0xD7, 0xAD} | {0x2013, 0x2018, 0x2019, 0x201A, 0x201C, 0x201D, 0x201E, 0x2022, 0x20AC, 0x2122}


def charset():
    def decode(enc, rows, cols):
        for a in rows:
            for b in cols:
                try:
                    yield ord(bytes([a, b]).decode(enc))
                except (UnicodeDecodeError, TypeError):
                    pass
    big5 = list(range(0x40, 0x7F)) + list(range(0xA1, 0xFF))
    s = set(decode("big5", range(0xA1, 0xC7), big5))                            # symbols and level 1
    s |= set(decode("gb2312", range(0xA1, 0xF8), range(0xA1, 0xFF)))            # symbols, kana, simplified
    s |= set(range(0x3000, 0x3100)) | set(range(0xFF00, 0xFFEF)) | {0x2014, 0x2015, 0x2026, 0x22EF, 0xB7, 0xD7, 0x266A, 0x266B, 0x2500, 0x30FB}
    s |= {ord(c) for c in "嘅咗喺唔冇嚟啲嗰咁哋噉啱攞搵瞓揸揾俾畀嘢乜嘥埋諗睇嗌冚曱甴囉喎啫咩嚿呃氹冧焗煲靚仔囝囡喆堃犇淼焱煊燊珮瑄玥玨璟曦昀昕晞彧翊軒妤婕嫣嬅琇瑀綺芃苡荃菀蓁薇蕎霏靄驊鵬龔"}
    return s - LATIN


def hkscs():
    """Hong Kong's characters beyond Big5 (Cantonese), many of them outside the basic block."""
    s = set()
    for a in range(0x87, 0xFF):
        for b in range(0x40, 0xFF):
            try:
                s |= {ord(c) for c in bytes([a, b]).decode("big5hkscs")}
            except UnicodeDecodeError:
                pass
    return {c for c in s if c > 0x2FF}


def load(path, axes, keep):
    f = TTFont(path)
    lnum = {}                       # figures as tall as capitals, where a font's own are old-style
    if "GSUB" in f:
        t = f["GSUB"].table
        for r in t.FeatureList.FeatureRecord:
            if r.FeatureTag == "lnum":
                for i in r.Feature.LookupListIndex:
                    for st in t.LookupList.Lookup[i].SubTable:
                        lnum.update(getattr(getattr(st, "ExtSubTable", st), "mapping", {}))
    for c in f["cmap"].tables:
        if c.isUnicode():
            for d in range(0x30, 0x3A):
                if c.cmap.get(d) in lnum: c.cmap[d] = lnum[c.cmap[d]]
    o = Options(); o.layout_features = ["kern", "mark", "ccmp"]; o.hinting = False; o.notdef_outline = True; o.drop_tables += ["vhea", "vmtx", "VORG", "BASE"]
    s = Subsetter(o); s.populate(unicodes=keep); s.subset(f)
    return instantiateVariableFont(f, {k: v for k, v in axes.items()}) if axes else f


def kerning(font, chars):
    """Pair kerning of a font's ASCII letters and signs, in its own units, as HarfBuzz applies it."""
    buf = io.BytesIO(); font.save(buf)
    hf = hb.Font(hb.Face(buf.getvalue())); pairs = {}
    def width(t, kern):
        b = hb.Buffer(); b.add_str(t); b.guess_segment_properties(); hb.shape(hf, b, {"kern": kern, "liga": False, "calt": False})
        return sum(p.x_advance for p in b.glyph_positions)
    for a in chars:
        for c in chars:
            d = width(a + c, True) - width(a + c, False)
            if d: pairs[a, c] = d
    return pairs


def build(job):
    key, weight, src, out = job
    if key == "fallback":
        everywhere = set.intersection(*(set(TTFont(os.path.join(out, n)).getBestCmap()) for n in sorted(os.listdir(out)) if n.endswith(".ttf") and n != "fallback.ttf"))
        rest = (set(range(0x2010, 0x2780)) | set(range(0x3000, 0x3400)) | set(range(0x4E00, 0xA000)) | set(range(0xAC00, 0xD7A4)) | set(range(0xFF00, 0xFFF0)) | set(range(0xFE30, 0xFE70)) | {0xB7, 0xAD} | set(range(0x2B0, 0x370)) | set(range(0xF900, 0xFB00)) | hkscs()) - everywhere      # what any of the typefaces lacks
        parts = [(("NotoSans%s[wght].ttf" % x, {"wght": 430}), rest - (set(range(0x4E00, 0xA000)) if x == "KR" else set()), 1.0) for x in ("TC", "HK", "SC", "JP", "KR")]
        parts.append((("LXGWWenKaiTC-Regular.ttf", None), rest, 1.0))      # a few signs Noto lacks: ∼ ≒
        return assemble("SammyFallback", "fallback.ttf", parts, src, out)
    cjk, latin, scale = FONTS[key]
    han = charset()
    parts = [(latin[weight], LATIN, scale), (cjk[weight], han | LATIN, 1.0)]
    # No typeface has every character of the set (Glow Sans TC lacks 告, which left a hole in a subtitle): what is
    # missing, and the simplified characters, come from Noto at the same weight, as narrow as the typeface itself.
    w = (cjk[weight][1] or {}).get("wght") or FILL_WEIGHT[key][weight]
    for x in ("TC", "SC", "JP"):
        parts.append((("Noto%s%s[wght].ttf" % ("Serif" if key == "song" else "Sans", x), {"wght": w}), han, 1.0))
    # a family of its own for each weight: VLC only tells normal from bold
    return assemble("Sammy" + key.capitalize() + weight, "%s-%s.ttf" % (key, weight.lower()), parts, src, out)


def assemble(fam, filename, parts, src, out):
    sources = []
    for (name, axes), keep, k in parts:
        f = load(os.path.join(src, name), axes, keep)
        sources.append((f, f.getGlyphSet(), f.getBestCmap(), keep, k * UPM / f["head"].unitsPerEm))
    order, cmap, glyphs, metrics = [".notdef"], {}, {".notdef": TTGlyphPen(None).glyph()}, {".notdef": (UPM, 0)}
    for f, gs, cm, keep, k in sources:
        # the width of 一 in the typeface itself (after the Latin part) is the width for every filled-in character
        own = metrics["uni4E00"][0] / UPM if "uni4E00" in metrics else 1.0
        kx = k * own if f is not sources[0][0] and f is not sources[1][0] and fam != "SammyFallback" else k
        for cp in sorted(keep):
            if cp in cmap or cp not in cm: continue
            n = "uni%04X" % cp
            pen = TTGlyphPen(None); cubic = "glyf" not in f
            g = gs[cm[cp]]
            rec = DecomposingRecordingPen(gs); g.draw(rec)
            rec.replay(TransformPen(Cu2QuPen(pen, 0.8, reverse_direction=True) if cubic else pen, Transform(kx, 0, 0, k, 0, 0)))
            order.append(n); cmap[cp] = n; glyphs[n] = pen.glyph(); metrics[n] = (round(g.width * kx), 0)
    if fam != "SammyFallback":      # fallback.ttf leaves these out, so a hole here is a hole on the screen
        gone = [c for c in charset() if c not in cmap and 0x4E00 <= c < 0xA000]
        assert not gone, (fam, "".join(map(chr, gone)))
    fb = FontBuilder(UPM, isTTF=True)
    fb.setupGlyphOrder(order); fb.setupCharacterMap(cmap); fb.setupGlyf(glyphs)
    glyf = fb.font["glyf"]
    fb.setupHorizontalMetrics({n: (w, getattr(glyf[n], "xMin", 0) or 0) for n, (w, _) in metrics.items()})
    fb.setupHorizontalHeader(ascent=ASCENT, descent=-DESCENT)
    lic = "This Font Software is licensed under the SIL Open Font License, Version 1.1. https://openfontlicense.org"
    cr = " / ".join(dict.fromkeys(str(f["name"].getDebugName(0) or "").strip() for f, *_ in reversed(sources)))
    fb.setupNameTable({"copyright": cr, "familyName": fam, "styleName": "Regular", "uniqueFontIdentifier": fam, "fullName": fam, "psName": fam, "version": "Version 1.0", "licenseDescription": lic})
    fb.setupOS2(sTypoAscender=ASCENT, sTypoDescender=-DESCENT, usWinAscent=ASCENT, usWinDescent=DESCENT, usWeightClass=400, achVendID="SMMY")
    fb.setupPost(keepGlyphNames=False)
    lf, _, lcm, _, k = sources[0]
    pairs = {p: round(v * k) for p, v in kerning(lf, [chr(c) for c in range(0x21, 0x7F) if c in lcm] + ["\u2019"]).items()}
    lines = ["pos uni%04X uni%04X %d;" % (ord(a), ord(b), v) for (a, b), v in sorted(pairs.items()) if abs(v) >= 3]
    if lines: addOpenTypeFeaturesFromString(fb.font, "languagesystem DFLT dflt;\nlanguagesystem latn dflt;\nfeature kern {\n" + "\n".join(lines) + "\n} kern;")
    path = os.path.join(out, filename)
    fb.save(path)
    return "%s: %d characters, %d kerning pairs, %.1f MB" % (path, len(cmap), len(lines), os.path.getsize(path) / 1e6)


if __name__ == "__main__":
    src, out = sys.argv[1:3]
    os.makedirs(out, exist_ok=True)
    keys = sys.argv[3:] or [*FONTS, "fallback"]
    jobs = [(k, w, src, out) for k in keys if k != "fallback" for w in ("Light", "Regular", "Bold")]
    with ProcessPoolExecutor(4) as ex:
        for line in ex.map(build, jobs): print(line, flush=True)
    if "fallback" in keys: print(build(("fallback", "Regular", src, out)))     # last: it holds what the others lack
