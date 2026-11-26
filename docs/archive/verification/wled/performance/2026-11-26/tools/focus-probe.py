#!/usr/bin/env python3
"""Probe D-pad focus stepping on the settings hub."""
import re
import subprocess
import time


def adb(*args):
    return subprocess.run(["adb", *args], capture_output=True, text=True).stdout


def dump():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    return adb("shell", "cat", "/sdcard/ui.xml")


def focused_text(xml):
    fb = None
    for node in re.findall(r"<node[^>]*>", xml):
        if 'focused="true"' in node:
            m = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
            if m:
                fb = tuple(map(int, m.groups()))
    if not fb:
        return "(no focus)"
    for node in re.findall(r"<node[^>]*>", xml):
        t = re.search(r'text="([^"]*)"', node)
        m = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if t and t.group(1) and m:
            x1, y1, x2, y2 = map(int, m.groups())
            if fb[0] <= x1 and fb[1] <= y1 and x2 <= fb[2] and y2 <= fb[3]:
                return t.group(1)
    return "(focus without text)"


def center(xml, pattern):
    for node in re.findall(r"<node[^>]*>", xml):
        if re.search(pattern, node):
            m = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
            x1, y1, x2, y2 = map(int, m.groups())
            return (x1 + x2) // 2, (y1 + y2) // 2
    return None


adb("shell", "am", "start", "-n",
    "com.abrenoch.wledgrabber/com.abrenoch.wledgrabber.tv.activities.MainActivity")
time.sleep(3)
for _ in range(4):
    xml = dump()
    if "Advanced options" in xml:
        break
    c = center(xml, r'resource-id="[^"]*manualSetupButton"') or \
        center(xml, r'resource-id="[^"]*settingsButton"')
    if c:
        adb("shell", "input", "tap", str(c[0]), str(c[1]))
        time.sleep(3)
print("start:", focused_text(dump()))
for i in range(16):
    adb("shell", "input", "keyevent", "KEYCODE_DPAD_DOWN")
    time.sleep(0.6)
    print(i + 1, focused_text(dump()))