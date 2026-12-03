#!/usr/bin/env python3
"""Walks every screen of Sammy 播放器 on the emulator in the current style and screenshots it.
Needs the demo NAS (10.0.2.2, 客廳 NAS) with play history in 影音/陸劇, and the app open on its home screen.
Usage: SHOTS=dir drive.py <style> [next_style|-] [steps]
At the end it switches the app to next_style in Settings and screenshots the TV home (<next>-00-tv-home).
steps: comma list of home,menus,nas,player,player2,settings,launcher (default all but player2)."""
import os, re, subprocess, sys, time

ADB = os.environ.get("ADB", "/opt/android-sdk/platform-tools/adb")
OUT = os.environ.get("SHOTS", "shots")      # screenshots go here as <style>-<nn>-<screen>.png
ORDER = ["brass", "neon", "paper", "blueprint", "pixel"]
UP, DOWN, LEFT, RIGHT, OK, BACK, HOME = 19, 20, 21, 22, 23, 4, 3

def sh(*a, timeout=120):
    return subprocess.run([ADB, "shell", *a], capture_output=True, text=True, timeout=timeout).stdout

def key(*codes, wait=1.3):
    for c in codes:
        sh("input", "keyevent", str(c)); time.sleep(wait)

def hold(sec=1.2):
    sh(f"sendevent /dev/input/event1 1 28 1; sendevent /dev/input/event1 0 0 0; sleep {sec}; sendevent /dev/input/event1 1 28 0; sendevent /dev/input/event1 0 0 0")

def snap(name):
    t = time.time()
    with open(f"{OUT}/{name}.png", "wb") as fh:
        fh.write(subprocess.run([ADB, "exec-out", "screencap", "-p"], capture_output=True, timeout=180).stdout)
    print(f"  saved {name} ({time.time() - t:.0f}s)", flush=True)

def wait_drawn(limit=40):
    """Waits until the screen shows more than a black frame (a cold start can take 10 s on the emulator)."""
    import io
    from PIL import Image
    for _ in range(limit):
        png = subprocess.run([ADB, "exec-out", "screencap", "-p"], capture_output=True, timeout=180).stdout
        try:
            lo, hi = Image.open(io.BytesIO(png)).convert("L").getextrema()
            if hi > 40: return True
        except Exception:
            pass
        time.sleep(2)
    print("  !! screen still black"); return False

def top():
    out = sh("dumpsys", "activity", "top")
    i = out.find("ACTIVITY com.mina.sammyplayer")
    return out[i:] if i >= 0 else ""

def activity():
    m = re.search(r"ACTIVITY com\.mina\.sammyplayer/\.ui\.(\w+)", top())
    return m.group(1) if m else None

def focus():
    """(id or None, left, top, right, bottom) of the focused view in our activity."""
    for line in top().splitlines():
        m = re.search(r"\{[0-9a-f]+ \S+ \.F\S* (-?\d+),(-?\d+)-(-?\d+),(-?\d+)(?: #\w+ app:id/(\w+))?\}", line)
        if m:
            return (m.group(5), *map(int, m.group(1, 2, 3, 4)))
    return None

def wait_activity(name, limit=40):
    for _ in range(limit):
        if activity() == name: return True
        time.sleep(1)
    print("  !! activity is", activity(), "not", name); return False

def to_focus(target_id, tries):
    """Presses keys from `tries` (list of key lists) until the view with target_id is focused."""
    for seq in tries:
        f = focus()
        if f and f[0] == target_id: return True
        key(*seq, wait=2.0)
    f = focus()
    ok = bool(f and f[0] == target_id)
    if not ok: print("  !! focus is", f, "wanted", target_id)
    return ok

def focus_where():
    """(list id, index among its children) of the focused view, e.g. ("serverList", 0) for the first NAS card."""
    lines = top().splitlines()
    ind = lambda l: len(l) - len(l.lstrip())
    for i, line in enumerate(lines):
        if not re.search(r"\{[0-9a-f]+ \S+ \.F\S* ", line): continue
        child = i
        for j in range(i - 1, -1, -1):
            if ind(lines[j]) >= ind(lines[child]): continue
            m = re.search(r"app:id/(\w+)\}", lines[j])
            if m and m.group(1) in ("historyList", "serverList"):
                idx = sum(1 for k in range(j + 1, child) if ind(lines[k]) == ind(lines[child]))
                return m.group(1), idx
            child = j
        return None, -1
    return None, -1

def to_where(target, tries):
    """Presses keys from `tries` until focus_where() == target."""
    for seq in tries:
        if focus_where() == target: return True
        key(*seq, wait=2.5)      # the emulator can lag a second behind on busy screens
    w = focus_where()
    if w != target: print("  !! focus at", w, "wanted", target)
    return w == target

def run(style, nxt, steps):
    print(f"== {style}", flush=True)
    p = lambda n: f"{style}-{n}"
    if "home" in steps:
        wait_activity("MainActivity"); wait_drawn(); time.sleep(3)
        snap(p("01-home"))
    if "menus" in steps:
        hold(); time.sleep(4)
        snap(p("02-history-menu"))
        key(DOWN, DOWN); key(OK, wait=4)
        if wait_activity("BrowserActivity"):
            time.sleep(8); snap(p("05-folder-episodes"))
            key(BACK, wait=8); snap(p("06-folder-parent"))
            key(BACK, wait=8); snap(p("07-folder-shares"))
            key(BACK, wait=6)
        wait_activity("MainActivity"); time.sleep(2)
    if "nas" in steps:
        nav = {"brass": [[DOWN], [LEFT]], "neon": [[DOWN]] * 8, "paper": [[RIGHT], [UP]],
               "blueprint": [[RIGHT], [LEFT]], "pixel": [[DOWN], [LEFT]]}[style]
        to_where(("serverList", 0), nav)
        print("  nas focus", focus())
        hold(); time.sleep(4)
        snap(p("03-nas-menu"))
        key(OK, wait=4)
        if wait_activity("ServerEditActivity"):
            time.sleep(4); snap(p("08-nas-edit"))
            key(BACK, wait=3)                 # hides the keyboard first
            if activity() == "ServerEditActivity":
                snap(p("08b-nas-edit-form")); key(BACK, wait=3)
        wait_activity("MainActivity"); time.sleep(2)
    def style_menu():             # bar showing -> 字幕 -> 字幕樣式 dialog
        to_focus("btnSubs", [[RIGHT]] * 6)
        key(OK, wait=4); snap(p("10-player-subtitles"))
        key(*([DOWN] * 8), wait=0.7); key(UP, wait=1); key(OK, wait=4)

    def player_tail():            # 字幕樣式 dialog open -> the rest of the player screens -> home
        key(DOWN, wait=1); key(OK, wait=5)      # 調整遮蓋框
        snap(p("12-player-cover-adjust"))
        key(BACK, wait=4)
        key(DOWN, wait=3)                       # bar back, still paused
        to_focus("btnAudio", [[RIGHT]] * 8)
        key(OK, wait=4); snap(p("13-player-audio"))
        key(BACK, wait=2)
        to_focus("btnMore", [[RIGHT]] * 3)
        key(OK, wait=4); snap(p("14-player-more"))
        key(OK, wait=4); snap(p("15-player-episodes"))
        key(BACK, wait=2)
        key(BACK, wait=2); key(BACK, wait=6)
        if activity() == "PlayerActivity": key(BACK, wait=6)
        wait_activity("MainActivity"); time.sleep(3)

    if "player" in steps:
        back = {"brass": [[UP]] * 2, "neon": [[UP]] * 3, "paper": [[LEFT]] + [[UP]] * 6,
                "blueprint": [[LEFT]] + [[UP]] * 6, "pixel": [[UP]] * 2}[style]
        to_where(("historyList", 0), back)
        key(OK, wait=3)
        if wait_activity("PlayerActivity"):
            time.sleep(28)
            key(OK, wait=4)          # pause; shows the bar
            snap(p("09-player"))
            style_menu()
            snap(p("11-player-subtitle-style"))
            if style == "brass":     # once: the white box of the demo folder becomes the calmer black one
                key(OK, wait=3); key(UP, wait=1); key(OK, wait=10)
                key(OK, wait=4)      # the player restarted its output and plays: pause, bar back
                style_menu()
            player_tail()
        else:
            wait_activity("MainActivity"); time.sleep(3)
    if "player2" in steps:           # resume after a failure: the player is open and playing
        key(OK, wait=4)
        style_menu()
        player_tail()
    if "settings" in steps:
        nav = {"brass": [[UP], [UP]], "neon": [[LEFT], [DOWN], [DOWN]], "paper": [[UP], [UP]], "blueprint": [[UP], [RIGHT], [UP]], "pixel": [[UP], [UP]]}[style]
        def open_settings():
            to_focus("btnSettings", nav)
            key(OK, wait=4)
            return wait_activity("SettingsActivity")
        if open_settings():
            time.sleep(4); snap(p("04-settings"))
            key(*([DOWN] * 11), wait=0.8); time.sleep(2)
            snap(p("04b-settings-more"))
            key(BACK, wait=6)
            wait_activity("MainActivity"); time.sleep(2)
            if nxt and open_settings():
                time.sleep(3)
                f = focus(); cur = round(f[1] / 338) if f else 0
                want = ORDER.index(nxt)
                key(*([RIGHT if want > cur else LEFT] * abs(want - cur)))
                key(OK, wait=10)
                print("  switched to", nxt, "focus", focus())
    if "launcher" in steps and nxt:
        key(HOME, wait=12)
        snap(f"{nxt}-00-tv-home")
        sh("am", "start", "-n", "com.mina.sammyplayer/.ui.MainActivity"); time.sleep(12)
    elif nxt and "settings" in steps:
        key(BACK, wait=8)

if __name__ == "__main__":
    style = sys.argv[1]
    nxt = sys.argv[2] if len(sys.argv) > 2 and sys.argv[2] != "-" else None
    steps = sys.argv[3].split(",") if len(sys.argv) > 3 else ["home", "menus", "nas", "player", "settings", "launcher"]
    run(style, nxt, steps)
