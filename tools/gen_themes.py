#!/usr/bin/env python3
"""Generates the resources of the five UI themes.

Writes res/values/attrs.xml and themes.xml, res/color/c_*.xml (focus-aware colours that read theme
attributes), res/drawable/t_<theme>_<part>.xml and the small pattern tiles in res/drawable-nodpi/.
Layouts only refer to ?attr/... so one layout works in every theme; the per-theme home layouts are
hand-written. Run: python3 tools/gen_themes.py app/src/main/res
"""
import math, os, random, sys
from PIL import Image, ImageDraw, ImageFilter

RES = sys.argv[1] if len(sys.argv) > 1 else "app/src/main/res"
NS = 'xmlns:android="http://schemas.android.com/apk/res/android"'

def write(rel, text):
    p = os.path.join(RES, rel)
    os.makedirs(os.path.dirname(p), exist_ok=True)
    with open(p, "w", encoding="utf-8") as fh:
        fh.write('<?xml version="1.0" encoding="utf-8"?>\n' + text + "\n")

def rooted(xml):
    i = xml.index(">") if not xml.startswith("<shape") else xml.index(">")
    tag_end = xml.index(" ") if xml.index(" ") < xml.index(">") else xml.index(">")
    return xml[:tag_end] + " " + NS + xml[tag_end:]

def shape(solid=None, r=None, stroke=None, grad=None, oval=False, size=None, kind=None):
    p = []
    if grad:
        g = f'<gradient android:type="{grad.get("type", "linear")}" android:angle="{grad.get("angle", 270)}" android:startColor="{grad["s"]}"'
        if "c" in grad: g += f' android:centerColor="{grad["c"]}"'
        g += f' android:endColor="{grad["e"]}"'
        if "radius" in grad: g += f' android:gradientRadius="{grad["radius"]}"'
        if "cy" in grad: g += f' android:centerY="{grad["cy"]}"'
        p.append(g + "/>")
    if solid: p.append(f'<solid android:color="{solid}"/>')
    if r is not None: p.append(f'<corners android:radius="{r}dp"/>')
    if stroke:
        dash = f' android:dashWidth="{stroke[2]}dp" android:dashGap="{stroke[3]}dp"' if len(stroke) > 2 else ""
        p.append(f'<stroke android:width="{stroke[0]}dp" android:color="{stroke[1]}"{dash}/>')
    if size: p.append(f'<size android:width="{size[0]}dp" android:height="{size[1]}dp"/>')
    kind = kind or ("oval" if oval else None)
    k = f' android:shape="{kind}"' if kind else ""
    return f"<shape{k}>" + "".join(p) + "</shape>"

def selector(*items):
    return "<selector>" + "".join(f'<item{(" " + st) if st else ""}>{x}</item>' for st, x in items) + "</selector>"

def layers(*items):
    return "<layer-list>" + "".join(f"<item{(' ' + at) if at else ''}>{x}</item>" for at, x in items) + "</layer-list>"

def ins(l=0, t=0, r=0, b=0):
    return f'android:left="{l}dp" android:top="{t}dp" android:right="{r}dp" android:bottom="{b}dp"'

F = 'android:state_focused="true"'
S = 'android:state_selected="true"'
P = 'android:state_pressed="true"'

def progress(bg, fg, h=None, inset=0, r=3, sec=None):
    hh = f' android:gravity="center_vertical" android:height="{h}dp"' if h else ""
    it = []
    it.append(f'<item android:id="@android:id/background"{hh}>{shape(solid=bg, r=r)}</item>')
    if sec:
        it.append(f'<item android:id="@android:id/secondaryProgress"{hh}><scale android:scaleWidth="100%">{shape(solid=sec, r=r)}</scale></item>')
    pad = f' {ins(inset, inset, inset, inset)}' if inset else ""
    fgx = shape(grad=fg, r=r) if isinstance(fg, dict) else shape(solid=fg, r=r)
    if h and inset:
        it.append(f'<item android:id="@android:id/progress" android:gravity="center_vertical" android:height="{h - 2 * inset}dp" android:left="{inset}dp" android:right="{inset}dp"><scale android:scaleWidth="100%">{fgx}</scale></item>')
    else:
        it.append(f'<item android:id="@android:id/progress"{hh}{pad}><scale android:scaleWidth="100%">{fgx}</scale></item>')
    return "<layer-list>" + "".join(it) + "</layer-list>"

def tile(src, alpha=None, gravity=None, mode="repeat"):
    a = f' android:alpha="{alpha}"' if alpha is not None else ""
    g = f' android:gravity="{gravity}"' if gravity else ""
    m = f' android:tileMode="{mode}"' if mode else ""
    return f'<bitmap android:src="@drawable/{src}"{m}{g}{a}/>'

# --------------------------------------------------------------------------- themes
T = {}

T["brass"] = dict(
    parent="Theme.AppCompat.NoActionBar", dialog_parent="Theme.AppCompat.Dialog.Alert",
    c=dict(sTopShadow="#FF000000", sBg="#FF1A110B", sSurface="#FF2A1C13", sSurface2="#FF3A2819", sLine="#FF6B4A2A", sText="#FFF6E7C8", sText2="#FFC2A886",
           sOnFocus="#FF1E1208", sOnFocus2="#FF4A2E12", sAccent="#FFD9A441", sAccent2="#FFE7C27A", sAccent3="#FFD0573F",
           sGood="#FF9FCB6B", sBad="#FFE06A4F", sHint="#80C2A886", sThumbIcon="#FFFFF3D0", sPlayIcon="#FFF6E7C8",
           sPillText="#FFF6E7C8", sPillTextFocus="#FF1E1208"),
    dim=dict(sCtlBarHeight="54dp", sCtlBarSide="40dp", sCtlBarBottom="20dp", sCtlBarPad="10dp"),
    font=dict(sMetaFont="sans-serif"),
    title=dict(fontFamily="serif", textStyle="bold", textSize="32sp", textColor="#FFF3D07A", shadowColor="#FF000000", shadowDx="2", shadowDy="3", shadowRadius="3"),
    section=dict(fontFamily="serif", textStyle="bold", textSize="23sp", textColor="#FFE7C27A", shadowColor="#FF000000", shadowDx="2", shadowDy="2", shadowRadius="2"),
    pill=dict(fontFamily="serif"),
)
GOLD = dict(s="#FFF7DB8A", c="#FFE2B04F", e="#FFB98232", angle=270)
T["brass"]["d"] = dict(
    page=layers(("", shape(grad=dict(type="radial", s="#FF3D2615", e="#FF0F0805", radius="80%p", cy="0.35")))),
    card=selector((F, layers(("", shape(grad=GOLD, r=8, stroke=(3, "#FFFFF2C4"))))),
                  ("", shape(solid="#FF2A1C13", r=8, stroke=(2, "#FF6B4A2A")))),
    row=selector((F, shape(grad=GOLD, r=6, stroke=(3, "#FFFFF2C4"))), (S, shape(grad=GOLD, r=6)),
                 ("", shape(solid="#FF241811", r=6, stroke=(1, "#FF4E3620")))),
    pill=selector((F, shape(grad=GOLD, r=6, stroke=(3, "#FFFFF2C4"))), ("", shape(solid="#FF8E1F24", r=6, stroke=(2, "#FFD9A441")))),
    edit=selector((F, shape(solid="#FF3A2819", r=6, stroke=(3, "#FFE9BE62"))), ("", shape(solid="#FF20150E", r=6, stroke=(2, "#FF5C4128")))),
    ctlbar=shape(solid="#D91A110B", r=12, stroke=(2, "#FFD9A441")),
    ctlbtn=selector((F, shape(solid="#FFE9BE62", oval=True)), (P, shape(solid="#FFD0573F", oval=True)), ("", shape(solid="#00000000", oval=True))),
    ctlplay=selector((F, shape(solid="#FFE9BE62", oval=True, stroke=(3, "#FFFFF2C4"))), ("", shape(solid="#FF8E1F24", oval=True, stroke=(2, "#FFD9A441")))),
    osd=shape(solid="#E61A110B", r=8, stroke=(2, "#FFD9A441")),
    topbar=shape(grad=dict(s="#B3000000", e="#00000000", angle=270)),
    dialog=shape(solid="#FF2A1C13", r=10, stroke=(3, "#FFD9A441")),
    dsel=selector((F, shape(grad=GOLD, r=8, stroke=(2, "#FFFFF2C4"))), (S, shape(grad=GOLD, r=8)), (P, shape(grad=GOLD, r=8)), ("", shape(solid="#00000000"))),
    progress=progress("#33FFFFFF", dict(s="#FFE9BE62", e="#FFC8553D", angle=0)),
    seek=progress("#40FFFFFF", dict(s="#FFE9BE62", e="#FFD9A441", angle=0), h=5, sec="#66FFFFFF"),
    thumb=selector((F, shape(solid="#FFE9BE62", oval=True, size=(20, 20), stroke=(4, "#FF8E1F24"))), ("", shape(solid="#FFE9BE62", oval=True, size=(12, 12)))),
    overlay=shape(grad=dict(type="radial", s="#00000000", e="#80000000", radius="70%p")),
    rail=shape(solid="#FF20150E"),
    nav=selector((F, shape(grad=GOLD, r=6)), ("", shape(solid="#00000000"))),
    panel=shape(solid="#FF241811", r=10, stroke=(2, "#FFD9A441")),
    divider=shape(grad=dict(s="#00D9A441", c="#FFF3D07A", e="#00D9A441", angle=0)),
)

T["neon"] = dict(
    parent="Theme.AppCompat.NoActionBar", dialog_parent="Theme.AppCompat.Dialog.Alert",
    c=dict(sTopShadow="#FF000000", sBg="#FF0B0614", sSurface="#FF160D26", sSurface2="#FF22123A", sLine="#FF5A2E8C", sText="#FFF4EEFF", sText2="#FFA99BC9",
           sOnFocus="#FFFFFFFF", sOnFocus2="#FFBDF6FF", sAccent="#FFFF3EA5", sAccent2="#FF29E6FF", sAccent3="#FFFFE45E",
           sGood="#FF6DFFB2", sBad="#FFFF5C7A", sHint="#80A99BC9", sThumbIcon="#FFFFFFFF", sPlayIcon="#FFFFFFFF",
           sPillText="#FFFF8CC8", sPillTextFocus="#FFFFFFFF"),
    dim=dict(sCtlBarHeight="56dp", sCtlBarSide="110dp", sCtlBarBottom="24dp", sCtlBarPad="14dp"),
    font=dict(sMetaFont="sans-serif-condensed"),
    title=dict(fontFamily="sans-serif-condensed", textStyle="bold|italic", textSize="32sp", textColor="#FFFFFFFF", shadowColor="#FFFF3EA5", shadowDx="0", shadowDy="0", shadowRadius="14"),
    section=dict(fontFamily="sans-serif-condensed", textStyle="bold", textSize="22sp", textColor="#FF29E6FF", shadowColor="#FF29E6FF", shadowDx="0", shadowDy="0", shadowRadius="10", letterSpacing="0.06"),
    pill=dict(fontFamily="sans-serif-condensed"),
)
GLOW = "#5529E6FF"
T["neon"]["d"] = dict(
    page=layers(("", shape(grad=dict(s="#FF05020C", c="#FF14072A", e="#FF1E0A36", angle=270))),
                ('android:gravity="bottom"', tile("tile_neon_floor", gravity="bottom|fill_horizontal", mode=None))),
    card=selector((F, layers(("", shape(r=16, stroke=(7, GLOW))), (ins(4, 4, 4, 4), shape(solid="#FF2A1550", r=12, stroke=(2.5, "#FF29E6FF"))))),
                  ("", layers((ins(4, 4, 4, 4), shape(solid="#FF160D26", r=12, stroke=(1.5, "#FF5A2E8C")))))),
    row=selector((F, layers(("", shape(r=12, stroke=(6, GLOW))), (ins(3, 3, 3, 3), shape(solid="#FF2A1550", r=10, stroke=(2, "#FF29E6FF"))))),
                 (S, layers((ins(3, 3, 3, 3), shape(solid="#FF2A1550", r=10)))),
                 ("", layers((ins(3, 3, 3, 3), shape(solid="#FF120A20", r=10, stroke=(1, "#FF3B2160")))))),
    pill=selector((F, layers(("", shape(r=26, stroke=(6, "#55FF3EA5"))), (ins(3, 3, 3, 3), shape(solid="#FFFF3EA5", r=24)))),
                  ("", layers((ins(3, 3, 3, 3), shape(solid="#00000000", r=24, stroke=(2, "#FFFF3EA5")))))),
    edit=selector((F, shape(solid="#FF22123A", r=10, stroke=(2.5, "#FF29E6FF"))), ("", shape(solid="#FF120A20", r=10, stroke=(1.5, "#FF5A2E8C")))),
    ctlbar=shape(solid="#D90B0614", r=28, stroke=(2, "#FFFF3EA5")),
    ctlbtn=selector((F, shape(solid="#3329E6FF", oval=True, stroke=(2.5, "#FF29E6FF"))), (P, shape(solid="#FFFF3EA5", oval=True)), ("", shape(solid="#00000000", oval=True))),
    ctlplay=selector((F, shape(solid="#FFFF3EA5", oval=True, stroke=(3, "#FF29E6FF"))), ("", shape(solid="#FFFF3EA5", oval=True))),
    osd=shape(solid="#E60B0614", r=14, stroke=(1.5, "#FF29E6FF")),
    topbar=shape(grad=dict(s="#CC0B0614", e="#000B0614", angle=270)),
    dialog=shape(solid="#FF160D26", r=16, stroke=(2, "#FFFF3EA5")),
    dsel=selector((F, shape(solid="#FF2A1550", r=10, stroke=(2, "#FF29E6FF"))), (S, shape(solid="#FF2A1550", r=10, stroke=(2, "#FF29E6FF"))), (P, shape(solid="#FF2A1550", r=10)), ("", shape(solid="#00000000"))),
    progress=progress("#33FFFFFF", dict(s="#FFFF3EA5", e="#FF29E6FF", angle=0)),
    seek=progress("#33FFFFFF", dict(s="#FFFF3EA5", e="#FF29E6FF", angle=0), h=4, sec="#55FFFFFF"),
    thumb=selector((F, shape(solid="#FFFFFFFF", oval=True, size=(20, 20), stroke=(4, "#FFFF3EA5"))), ("", shape(solid="#FF29E6FF", oval=True, size=(12, 12)))),
    overlay=tile("tile_scan", alpha="0.6"),
    rail=layers(("", shape(solid="#F00E0820")), ('android:left="-4dp" android:top="-4dp" android:bottom="-4dp"', shape(stroke=(2, "#FFFF3EA5")))),
    nav=selector((F, layers(("", shape(r=12, stroke=(6, GLOW))), (ins(3, 3, 3, 3), shape(solid="#FF2A1550", r=10, stroke=(2, "#FF29E6FF"))))), ("", shape(solid="#00000000"))),
    panel=shape(solid="#CC160D26", r=16, stroke=(1.5, "#FF5A2E8C")),
    divider=shape(grad=dict(s="#FFFF3EA5", e="#FF29E6FF", angle=0)),
)

T["paper"] = dict(
    parent="Theme.AppCompat.Light.NoActionBar", dialog_parent="Theme.AppCompat.Light.Dialog.Alert",
    c=dict(sTopShadow="#00000000", sBg="#FFF3EAD8", sSurface="#FFFFF9EE", sSurface2="#FFEFE2C8", sLine="#FFD8C4A0", sText="#FF2B211C", sText2="#FF7A6757",
           sOnFocus="#FFFFFFFF", sOnFocus2="#FFFCE3DA", sAccent="#FFC63B2F", sAccent2="#FF2F7C82", sAccent3="#FFC07F14",
           sGood="#FF2E8550", sBad="#FFC63B2F", sHint="#997A6757", sThumbIcon="#FFFFF9EE", sPlayIcon="#FFFFF9EE",
           sPillText="#FFFFF9EE", sPillTextFocus="#FFFFFFFF"),
    dim=dict(sCtlBarHeight="58dp", sCtlBarSide="0dp", sCtlBarBottom="0dp", sCtlBarPad="52dp"),
    font=dict(sMetaFont="serif"),
    title=dict(fontFamily="serif", textStyle="bold", textSize="32sp", textColor="#FFC63B2F", shadowColor="#33000000", shadowDx="1", shadowDy="2", shadowRadius="2"),
    section=dict(fontFamily="serif", textStyle="bold", textSize="22sp", textColor="#FF2F7C82"),
    pill=dict(fontFamily="serif"),
)
SH = "#33000000"
T["paper"]["d"] = dict(
    page=layers(("", shape(solid="#FFF3EAD8")), ("", tile("tile_paper"))),
    card=selector((F, layers((ins(6, 6, 0, 0), shape(solid="#40000000", r=8)), (ins(0, 0, 6, 6), shape(solid="#FFC63B2F", r=8, stroke=(2, "#FF2B211C"))))),
                  ("", layers((ins(4, 4, 0, 0), shape(solid="#22000000", r=8)), (ins(0, 0, 4, 4), shape(solid="#FFFFF9EE", r=8, stroke=(1, "#FFE2D2B5")))))),
    row=selector((F, layers((ins(5, 5, 0, 0), shape(solid="#40000000", r=6)), (ins(0, 0, 5, 5), shape(solid="#FFC63B2F", r=6, stroke=(2, "#FF2B211C"))))),
                 (S, layers((ins(0, 0, 5, 5), shape(solid="#FFC63B2F", r=6)))),
                 ("", layers((ins(3, 3, 0, 0), shape(solid="#1A000000", r=6)), (ins(0, 0, 3, 3), shape(solid="#FFFFF9EE", r=6, stroke=(1, "#FFE2D2B5")))))),
    pill=selector((F, layers((ins(4, 4, 0, 0), shape(solid="#55000000", r=6)), (ins(0, 0, 4, 4), shape(solid="#FFC63B2F", r=6, stroke=(2, "#FF2B211C"))))),
                  ("", layers((ins(3, 3, 0, 0), shape(solid="#26000000", r=6)), (ins(0, 0, 3, 3), shape(solid="#FF2F7C82", r=6))))),
    edit=selector((F, shape(solid="#FFFFFFFF", r=6, stroke=(2.5, "#FFC63B2F"))), ("", shape(solid="#FFFFF9EE", r=6, stroke=(1.5, "#FFD8C4A0")))),
    ctlbar=layers(("", shape(solid="#F2FFF9EE")), ('android:bottom="-4dp" android:left="-4dp" android:right="-4dp"', shape(stroke=(3, "#FFC63B2F")))),
    ctlbtn=selector((F, shape(solid="#FFC63B2F", oval=True)), (P, shape(solid="#FF2F7C82", oval=True)), ("", shape(solid="#00000000", oval=True))),
    ctlplay=selector((F, shape(solid="#FFC63B2F", oval=True, stroke=(2, "#FF2B211C"))), ("", shape(solid="#FF2F7C82", oval=True))),
    osd=shape(solid="#F2FFF9EE", r=8, stroke=(2, "#FFC63B2F")),
    topbar=layers(("", shape(solid="#EEFFF9EE")), ('android:top="-4dp" android:left="-4dp" android:right="-4dp"', shape(stroke=(3, "#FFC63B2F")))),
    dialog=shape(solid="#FFFFF9EE", r=10, stroke=(3, "#FFC63B2F")),
    dsel=selector((F, shape(solid="#FFC63B2F", r=8)), (S, shape(solid="#FFC63B2F", r=8)), (P, shape(solid="#FFC63B2F", r=8)), ("", shape(solid="#00000000"))),
    progress=progress("#26000000", "#FF2F7C82"),
    seek=progress("#40000000", "#FFC63B2F", h=5, sec="#66000000"),
    thumb=selector((F, shape(solid="#FFC63B2F", oval=True, size=(20, 20), stroke=(3, "#FFFFF9EE"))), ("", shape(solid="#FFC63B2F", oval=True, size=(12, 12)))),
    overlay=tile("tile_paper", alpha="0.9"),
    rail=shape(solid="#FFFFF9EE"),
    nav=selector((F, shape(solid="#FFC63B2F", r=6)), ("", shape(solid="#00000000"))),
    panel=layers((ins(4, 4, 0, 0), shape(solid="#22000000", r=10)), (ins(0, 0, 4, 4), shape(solid="#FFFFF9EE", r=10, stroke=(1, "#FFE2D2B5")))),
    divider=tile("tile_paper_dash", mode="repeat"),
)

T["blueprint"] = dict(
    parent="Theme.AppCompat.NoActionBar", dialog_parent="Theme.AppCompat.Dialog.Alert",
    c=dict(sTopShadow="#FF000000", sBg="#FF0F3B6A", sSurface="#FF13467D", sSurface2="#FF185592", sLine="#FF8FBCE6", sText="#FFEAF4FF", sText2="#FFA9C6E6",
           sOnFocus="#FF0F3B6A", sOnFocus2="#FF2D5F93", sAccent="#FFFFB04D", sAccent2="#FF9FD8FF", sAccent3="#FFFFFFFF",
           sGood="#FF7CE0A0", sBad="#FFFF8A7A", sHint="#80A9C6E6", sThumbIcon="#FFEAF4FF", sPlayIcon="#FFEAF4FF",
           sPillText="#FFEAF4FF", sPillTextFocus="#FF0F3B6A"),
    dim=dict(sCtlBarHeight="52dp", sCtlBarSide="48dp", sCtlBarBottom="22dp", sCtlBarPad="10dp"),
    font=dict(sMetaFont="monospace"),
    title=dict(fontFamily="monospace", textStyle="bold", textSize="28sp", textColor="#FFEAF4FF", letterSpacing="0.08"),
    section=dict(fontFamily="monospace", textStyle="bold", textSize="20sp", textColor="#FF9FD8FF", letterSpacing="0.08"),
    pill=dict(fontFamily="monospace"),
)
T["blueprint"]["d"] = dict(
    page=layers(("", shape(solid="#FF0F3B6A")), ("", tile("tile_grid"))),
    card=selector((F, shape(solid="#FFEAF4FF", r=2, stroke=(3, "#FFFFFFFF"))), ("", shape(solid="#2613467D", r=2, stroke=(1.5, "#FF8FBCE6", 8, 5)))),
    row=selector((F, shape(solid="#FFEAF4FF", r=2, stroke=(2, "#FFFFFFFF"))), (S, shape(solid="#FFEAF4FF", r=2)), ("", shape(solid="#00000000", r=2, stroke=(1.2, "#998FBCE6", 6, 5)))),
    pill=selector((F, shape(solid="#FFFFB04D", r=2, stroke=(2, "#FFFFFFFF"))), ("", shape(solid="#00000000", r=2, stroke=(2, "#FFEAF4FF")))),
    edit=selector((F, shape(solid="#FF13467D", r=2, stroke=(2.5, "#FFFFFFFF"))), ("", shape(solid="#FF0F3B6A", r=2, stroke=(1.5, "#FF8FBCE6", 6, 4)))),
    ctlbar=shape(solid="#E60F3B6A", r=2, stroke=(2, "#FFEAF4FF")),
    ctlbtn=selector((F, shape(solid="#FFEAF4FF", r=2)), (P, shape(solid="#FFFFB04D", r=2)), ("", shape(solid="#00000000"))),
    ctlplay=selector((F, shape(solid="#FFFFB04D", r=2, stroke=(2, "#FFFFFFFF"))), ("", shape(solid="#00000000", r=2, stroke=(2, "#FFEAF4FF")))),
    osd=shape(solid="#E60F3B6A", r=2, stroke=(1.5, "#FFEAF4FF")),
    topbar=shape(grad=dict(s="#CC0B2D52", e="#000B2D52", angle=270)),
    dialog=layers(("", shape(solid="#FF0F3B6A", r=2, stroke=(2, "#FFEAF4FF"))), ("", tile("tile_grid"))),
    dsel=selector((F, shape(solid="#FFEAF4FF", r=2)), (S, shape(solid="#FFEAF4FF", r=2)), (P, shape(solid="#FFEAF4FF", r=2)), ("", shape(solid="#00000000"))),
    progress=progress("#33FFFFFF", "#FFFFB04D", r=0),
    seek=progress("#40FFFFFF", "#FFFFB04D", h=4, sec="#66FFFFFF", r=0),
    thumb=selector((F, shape(solid="#FFFFB04D", size=(18, 18), stroke=(3, "#FFFFFFFF"))), ("", shape(solid="#FFEAF4FF", size=(10, 10)))),
    overlay=tile("tile_grid", alpha="0.9"),
    rail=shape(solid="#FF0F3B6A"),
    nav=selector((F, shape(solid="#FFEAF4FF", r=2)), ("", shape(solid="#00000000"))),
    panel=layers(("", shape(solid="#330B2D52", r=2, stroke=(2, "#FFEAF4FF"))), (ins(6, 6, 6, 6), shape(r=1, stroke=(1, "#998FBCE6", 6, 5)))),
    divider=tile("tile_blue_dash", mode="repeat"),
)

T["pixel"] = dict(
    parent="Theme.AppCompat.NoActionBar", dialog_parent="Theme.AppCompat.Dialog.Alert",
    c=dict(sTopShadow="#FF000000", sBg="#FF1B1E3C", sSurface="#FF2B2F5E", sSurface2="#FF3C4180", sLine="#FF0D0B1A", sText="#FFFFFFFF", sText2="#FFB8C0FF",
           sOnFocus="#FF0D0B1A", sOnFocus2="#FF3A3150", sAccent="#FFFF5A5F", sAccent2="#FF4CC9F0", sAccent3="#FFFFD23F",
           sGood="#FF6BCB77", sBad="#FFFF5A5F", sHint="#80B8C0FF", sThumbIcon="#FFFFFFFF", sPlayIcon="#FFFFFFFF",
           sPillText="#FFFFFFFF", sPillTextFocus="#FF0D0B1A"),
    dim=dict(sCtlBarHeight="62dp", sCtlBarSide="32dp", sCtlBarBottom="22dp", sCtlBarPad="12dp"),
    font=dict(sMetaFont="monospace"),
    title=dict(fontFamily="@font/pixel", textSize="32sp", textColor="#FFFFD23F", shadowColor="#FF0D0B1A", shadowDx="4", shadowDy="4", shadowRadius="0.01"),
    section=dict(fontFamily="@font/pixel", textSize="24sp", textColor="#FF4CC9F0", shadowColor="#FF0D0B1A", shadowDx="3", shadowDy="3", shadowRadius="0.01"),
    pill=dict(fontFamily="@font/pixel", textStyle="normal", textSize="16sp"),
)
K = "#FF0D0B1A"
T["pixel"]["d"] = dict(
    page=layers(("", shape(solid="#FF1B1E3C")), ("", tile("tile_stars"))),
    card=selector((F, layers((ins(8, 8, 0, 0), shape(solid=K)), (ins(0, 0, 8, 8), shape(solid="#FFFFD23F", stroke=(4, K))))),
                  ("", layers((ins(6, 6, 2, 2), shape(solid="#99000000")), (ins(0, 0, 8, 8), shape(solid="#FF2B2F5E", stroke=(4, K)))))),
    row=selector((F, layers((ins(6, 6, 0, 0), shape(solid=K)), (ins(0, 0, 6, 6), shape(solid="#FFFFD23F", stroke=(3, K))))),
                 (S, layers((ins(0, 0, 6, 6), shape(solid="#FFFFD23F", stroke=(3, K))))),
                 ("", layers((ins(0, 0, 6, 6), shape(solid="#FF2B2F5E", stroke=(3, K)))))),
    pill=selector((F, layers((ins(6, 6, 0, 0), shape(solid=K)), (ins(0, 0, 6, 6), shape(solid="#FFFFD23F", stroke=(4, K))))),
                  ("", layers((ins(4, 4, 2, 2), shape(solid="#99000000")), (ins(0, 0, 6, 6), shape(solid="#FFFF5A5F", stroke=(4, K)))))),
    edit=selector((F, shape(solid="#FF3C4180", stroke=(4, "#FFFFD23F"))), ("", shape(solid="#FF2B2F5E", stroke=(4, K)))),
    ctlbar=layers(("", shape(solid="#F01B1E3C", stroke=(4, K))), (ins(4, 4, 4, 4), shape(stroke=(2, "#FF3C4180")))),
    ctlbtn=selector((F, shape(solid="#FFFFD23F", stroke=(3, K))), (P, shape(solid="#FFFF5A5F", stroke=(3, K))), ("", shape(solid="#00000000"))),
    ctlplay=selector((F, shape(solid="#FFFFD23F", stroke=(3, K))), ("", shape(solid="#FFFF5A5F", stroke=(3, K)))),
    osd=shape(solid="#F01B1E3C", stroke=(4, "#FFFFD23F")),
    topbar=shape(grad=dict(s="#E61B1E3C", e="#001B1E3C", angle=270)),
    dialog=shape(solid="#FF2B2F5E", stroke=(4, "#FFFFD23F")),
    dsel=selector((F, shape(solid="#FFFFD23F", stroke=(3, K))), (S, shape(solid="#FFFFD23F", stroke=(3, K))), (P, shape(solid="#FFFFD23F")), ("", shape(solid="#00000000"))),
    progress=progress(K, "#FF6BCB77", inset=2, r=0),
    seek=progress(K, "#FF6BCB77", h=10, inset=2, r=0, sec="#FF3C4180"),
    thumb=selector((F, shape(solid="#FFFFD23F", size=(22, 22), stroke=(3, K))), ("", shape(solid="#FFFFFFFF", size=(14, 14), stroke=(3, K)))),
    overlay=tile("tile_checker", alpha="0.5"),
    rail=shape(solid="#FF2B2F5E"),
    nav=selector((F, shape(solid="#FFFFD23F", stroke=(3, K))), ("", shape(solid="#00000000"))),
    panel=layers((ins(6, 6, 0, 0), shape(solid="#99000000")), (ins(0, 0, 6, 6), shape(solid="#FF2B2F5E", stroke=(4, K)))),
    divider=tile("tile_pixel_dash", mode="repeat"),
)

DRAWABLE_ATTRS = dict(page="sPage", card="sCardBg", row="sRowBg", pill="sPillBg", edit="sEditBg", ctlbar="sCtlBarBg",
                      ctlbtn="sCtlBtnBg", ctlplay="sCtlPlayBg", osd="sOsdBg", topbar="sTopBarBg", dialog="sDialogBg",
                      dsel="sDialogSel", progress="sProgress", seek="sSeekProgress", thumb="sSeekThumb", overlay="sThumbOverlay",
                      rail="sRailBg", nav="sNavBg", panel="sPanelBg", divider="sDivider")
COLOR_ATTRS = list(T["brass"]["c"].keys())
DIM_ATTRS = list(T["brass"]["dim"].keys())

def gen_attrs():
    a = [f'<attr name="{n}" format="color"/>' for n in COLOR_ATTRS]
    a += [f'<attr name="{n}" format="reference"/>' for n in DRAWABLE_ATTRS.values()]
    a += [f'<attr name="{n}" format="dimension"/>' for n in DIM_ATTRS]
    a += ['<attr name="sMetaFont" format="string|reference"/>',
          '<attr name="sTitleStyle" format="reference"/>', '<attr name="sSectionStyle" format="reference"/>', '<attr name="sPillStyle" format="reference"/>']
    write("values/attrs.xml", "<resources>\n    " + "\n    ".join(a) + "\n</resources>")

def items(d):
    return "".join(f'\n        <item name="android:{k}">{v}</item>' for k, v in d.items())

def gen_themes():
    out = ["<resources>"]
    out.append('''    <!-- shared widgets: they read the current theme's attributes -->
    <style name="SammyEdit" parent="Widget.AppCompat.EditText">
        <item name="android:background">?attr/sEditBg</item>
        <item name="android:textColor">?attr/sText</item>
        <item name="android:textColorHint">?attr/sHint</item>
        <item name="android:padding">12dp</item>
        <item name="android:textSize">18sp</item>
        <item name="android:singleLine">true</item>
    </style>
    <style name="PillBase">
        <item name="android:background">?attr/sPillBg</item>
        <item name="android:textColor">@color/c_pill_text</item>
        <item name="android:textStyle">bold</item>
        <item name="android:textSize">18sp</item>
        <item name="android:paddingStart">24dp</item>
        <item name="android:paddingEnd">24dp</item>
        <item name="android:paddingTop">10dp</item>
        <item name="android:paddingBottom">12dp</item>
        <item name="android:focusable">true</item>
        <item name="android:clickable">true</item>
        <item name="android:gravity">center</item>
    </style>
    <style name="CtlBtn">
        <item name="android:layout_width">40dp</item>
        <item name="android:layout_height">40dp</item>
        <item name="android:padding">8dp</item>
        <item name="android:background">?attr/sCtlBtnBg</item>
        <item name="android:focusable">true</item>
        <item name="android:clickable">true</item>
        <item name="android:scaleType">fitCenter</item>
        <item name="tint">@color/c_tint_focus</item>
        <item name="android:layout_marginStart">2dp</item>
        <item name="android:layout_marginEnd">2dp</item>
    </style>''')
    for key, t in T.items():
        K_ = key.capitalize()
        c = "".join(f'\n        <item name="{n}">{v}</item>' for n, v in t["c"].items())
        dr = "".join(f'\n        <item name="{a}">@drawable/t_{key}_{p}</item>' for p, a in DRAWABLE_ATTRS.items())
        dm = "".join(f'\n        <item name="{n}">{v}</item>' for n, v in t["dim"].items())
        out.append(f'''
    <style name="Title.{K_}" parent="">{items(t["title"])}
    </style>
    <style name="Section.{K_}" parent="">{items(t["section"])}
    </style>
    <style name="Pill.{K_}" parent="PillBase">{items(t["pill"])}
    </style>
    <style name="DialogButton.{K_}" parent="Widget.AppCompat.Button.ButtonBar.AlertDialog">
        <item name="android:textColor">@color/c_text_focus</item>
        <item name="android:textStyle">bold</item>
        <item name="android:textSize">18sp</item>
        <item name="android:background">@drawable/t_{key}_dsel</item>
    </style>
    <style name="Dialog.Sammy.{K_}" parent="{t["dialog_parent"]}">
        <item name="android:windowBackground">@drawable/t_{key}_dialog</item>
        <item name="colorAccent">{t["c"]["sAccent"]}</item>
        <item name="android:textColorPrimary">{t["c"]["sText"]}</item>
        <item name="android:textColor">{t["c"]["sText"]}</item>
        <item name="android:textColorSecondary">{t["c"]["sText2"]}</item>
        <item name="android:textColorAlertDialogListItem">@color/c_dialog_item</item>
        <item name="buttonBarButtonStyle">@style/DialogButton.{K_}</item>
    </style>
    <style name="Theme.Sammy.{K_}" parent="{t["parent"]}">
        <item name="android:windowBackground">@drawable/t_{key}_page</item>
        <item name="android:windowFullscreen">true</item>
        <item name="colorPrimary">{t["c"]["sAccent"]}</item>
        <item name="colorPrimaryDark">{t["c"]["sBg"]}</item>
        <item name="colorAccent">{t["c"]["sAccent"]}</item>
        <item name="android:textColorPrimary">{t["c"]["sText"]}</item>
        <item name="android:textColorSecondary">{t["c"]["sText2"]}</item>
        <item name="alertDialogTheme">@style/Dialog.Sammy.{K_}</item>
        <item name="android:editTextStyle">@style/SammyEdit</item>
        <item name="editTextStyle">@style/SammyEdit</item>
        <item name="sTitleStyle">@style/Title.{K_}</item>
        <item name="sSectionStyle">@style/Section.{K_}</item>
        <item name="sPillStyle">@style/Pill.{K_}</item>
        <item name="sMetaFont">{t["font"]["sMetaFont"]}</item>{c}{dr}{dm}
    </style>''')
    out.append('''
    <!-- the manifest's theme: each screen switches to the chosen style in onCreate. No starting window,
         so a light style does not open with a flash of the dark default. -->
    <style name="Theme.Sammy" parent="Theme.Sammy.Brass">
        <item name="android:windowDisablePreview">true</item>
    </style>
</resources>''')
    write("values/themes.xml", "\n".join(out))

def gen_colors():
    cs = dict(
        c_text_focus=[(F, "sOnFocus"), (S, "sOnFocus"), ("", "sText")],
        c_text2_focus=[(F, "sOnFocus2"), (S, "sOnFocus2"), ("", "sText2")],
        c_tint_focus=[(F, "sOnFocus"), ("", "sText")],
        c_tint_play=[(F, "sOnFocus"), ("", "sPlayIcon")],
        c_pill_text=[(F, "sPillTextFocus"), ("", "sPillText")],
        c_dialog_item=[(S, "sOnFocus"), (P, "sOnFocus"), (F, "sOnFocus"), ("", "sText")],
        c_accent_focus=[(F, "sOnFocus"), ("", "sAccent")],
        c_accent2_focus=[(F, "sOnFocus"), ("", "sAccent2")],
        c_accent3_focus=[(F, "sOnFocus"), ("", "sAccent3")],
    )
    for name, its in cs.items():
        body = "".join(f'\n  <item{(" " + st) if st else ""} android:color="?attr/{a}"/>' for st, a in its)
        write(f"color/{name}.xml", f"<selector {NS}>{body}\n</selector>")

def gen_drawables():
    for key, t in T.items():
        for part, xml in t["d"].items():
            write(f"drawable/t_{key}_{part}.xml", rooted(xml))

# --------------------------------------------------------------------------- pattern tiles
def gen_tiles():
    d = os.path.join(RES, "drawable-nodpi"); os.makedirs(d, exist_ok=True)
    rnd = random.Random(7)
    # paper grain
    im = Image.new("RGBA", (256, 256), (0, 0, 0, 0)); px = im.load()
    for y in range(256):
        for x in range(256):
            v = rnd.random()
            if v < .18: px[x, y] = (120, 90, 60, int(10 + rnd.random() * 18))
            elif v > .93: px[x, y] = (255, 255, 255, int(20 + rnd.random() * 30))
    dr = ImageDraw.Draw(im)
    for _ in range(46):
        x, y = rnd.random() * 256, rnd.random() * 256; a = rnd.random() * math.pi; L = 6 + rnd.random() * 18
        dr.line([(x, y), (x + math.cos(a) * L, y + math.sin(a) * L)], fill=(140, 110, 80, 26), width=1)
    im.save(os.path.join(d, "tile_paper.png"))
    # blueprint grid: 64px tile, minor lines every 16px
    im = Image.new("RGBA", (64, 64), (0, 0, 0, 0)); dr = ImageDraw.Draw(im)
    for k in range(0, 64, 16):
        dr.line([(k, 0), (k, 63)], fill=(255, 255, 255, 18)); dr.line([(0, k), (63, k)], fill=(255, 255, 255, 18))
    dr.line([(0, 0), (0, 63)], fill=(255, 255, 255, 40)); dr.line([(0, 0), (63, 0)], fill=(255, 255, 255, 40))
    im.save(os.path.join(d, "tile_grid.png"))
    # pixel stars
    im = Image.new("RGBA", (192, 192), (0, 0, 0, 0)); dr = ImageDraw.Draw(im)
    for _ in range(14):
        x, y = rnd.randrange(0, 188, 4), rnd.randrange(0, 188, 4)
        c = rnd.choice([(255, 255, 255, 200), (255, 210, 63, 190), (76, 201, 240, 170)])
        s = rnd.choice([4, 4, 8])
        dr.rectangle([x, y, x + s - 1, y + s - 1], fill=c)
    for _ in range(20):
        x, y = rnd.randrange(0, 190, 2), rnd.randrange(0, 190, 2)
        dr.rectangle([x, y, x + 1, y + 1], fill=(184, 192, 255, 90))
    im.save(os.path.join(d, "tile_stars.png"))
    # checker overlay for pixel thumbnails
    im = Image.new("RGBA", (16, 16), (0, 0, 0, 0)); dr = ImageDraw.Draw(im)
    dr.rectangle([0, 0, 7, 7], fill=(255, 255, 255, 26)); dr.rectangle([8, 8, 15, 15], fill=(255, 255, 255, 26))
    im.save(os.path.join(d, "tile_checker.png"))
    # scanlines for neon thumbnails
    im = Image.new("RGBA", (4, 4), (0, 0, 0, 0)); dr = ImageDraw.Draw(im)
    dr.line([(0, 0), (3, 0)], fill=(0, 0, 0, 90))
    im.save(os.path.join(d, "tile_scan.png"))
    # dashed rules
    im = Image.new("RGBA", (28, 6), (0, 0, 0, 0)); ImageDraw.Draw(im).rectangle([0, 1, 17, 4], fill=(198, 59, 47, 255))
    im.save(os.path.join(d, "tile_paper_dash.png"))
    im = Image.new("RGBA", (20, 4), (0, 0, 0, 0)); ImageDraw.Draw(im).rectangle([0, 1, 11, 2], fill=(234, 244, 255, 230))
    im.save(os.path.join(d, "tile_blue_dash.png"))
    im = Image.new("RGBA", (16, 8), (0, 0, 0, 0)); dr = ImageDraw.Draw(im)
    dr.rectangle([0, 0, 7, 7], fill=(255, 210, 63, 255)); dr.rectangle([8, 0, 15, 7], fill=(13, 11, 26, 255))
    im.save(os.path.join(d, "tile_pixel_dash.png"))
    # neon floor grid (perspective), drawn big then blurred for the glow
    W, H = 1280, 240
    im = Image.new("RGBA", (W, H), (0, 0, 0, 0)); dr = ImageDraw.Draw(im)
    vx, vy = W / 2, -260
    for i in range(-16, 17):
        bx = W / 2 + i * 110
        x1 = vx + (bx - vx) * ((0 - vy) / (H - vy))
        dr.line([(x1, 0), (bx, H)], fill=(255, 62, 165, 150), width=2)
    k = 1
    while True:
        y = 6 * k * k
        if y > H: break
        dr.line([(0, y), (W, y)], fill=(255, 62, 165, 150), width=2); k += 1
    glow = im.filter(ImageFilter.GaussianBlur(4))
    out = Image.alpha_composite(glow, im)
    fade = Image.linear_gradient("L").resize((W, H))  # 0 at top -> 255 at bottom
    a = out.split()[3].point(lambda v: v)
    a = Image.composite(a, Image.new("L", (W, H), 0), fade)
    out.putalpha(a)
    out.save(os.path.join(d, "tile_neon_floor.png"))

if __name__ == "__main__":
    gen_attrs(); gen_themes(); gen_colors(); gen_drawables(); gen_tiles()
    print("themes:", ", ".join(T))
