#!/usr/bin/env python3
"""Navigate the real TV UI to the performance page and screenshot it."""
import re
import subprocess
import sys
import time


def adb(*args):
    return subprocess.run(["adb", *args], capture_output=True, text=True).stdout


def dump():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    return adb("shell", "cat", "/sdcard/ui.xml")


def center(xml, pattern):
    for node in re.findall(r"<node[^>]*>", xml):
        if re.search(pattern, node):
            m = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
            x1, y1, x2, y2 = map(int, m.groups())
            return (x1 + x2) // 2, (y1 + y2) // 2
    return None


def tap(c):
    adb("shell", "input", "tap", str(c[0]), str(c[1]))
    time.sleep(4)


adb("shell", "am", "start", "-n",
    "com.abrenoch.wledgrabber/com.abrenoch.wledgrabber.tv.activities.MainActivity")
time.sleep(4)
for step in range(6):
    xml = dump()
    c = center(xml, r'text="Performance"')
    if c:
        tap(c)
        # Leanback GuidedActions activate on D-pad center, not touch taps.
        adb("shell", "input", "keyevent", "KEYCODE_DPAD_CENTER")
        time.sleep(4)
        shot = subprocess.run(["adb", "exec-out", "screencap", "-p"],
                              capture_output=True).stdout
        open("/tmp/wled-perf-page.png", "wb").write(shot)
        print("NAV_OK bytes=", len(shot))
        sys.exit(0)
    for pattern in (r'resource-id="[^"]*settingsButton"',
                    r'resource-id="[^"]*manualSetupButton"'):
        c = center(xml, pattern)
        if c:
            tap(c)
            break
    else:
        if "Advanced options" in xml:
            # Hub list is taller than the screen; walk focus to the bottom rows.
            for _ in range(12):
                adb("shell", "input", "keyevent", "KEYCODE_DPAD_DOWN")
            time.sleep(1)
            continue
        sys.exit("no navigation control found at step %d" % step)
sys.exit("Performance row never appeared")