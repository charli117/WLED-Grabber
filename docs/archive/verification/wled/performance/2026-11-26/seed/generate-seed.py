#!/usr/bin/env python3
"""Seed 24h of synthetic performance history for visual chart verification."""
import json
import math
import random
import sys
import time

now_ms = int(time.time() * 1000)
hour = 3600 * 1000
minute = 60 * 1000
random.seed(42)

samples = []
# 24h window, one sample per minute; a 30-minute "process dead" gap at -6h.
for i in range(1440, -1, -1):
    t = now_ms - i * minute
    age_h = i / 60.0
    if 5.75 < age_h < 6.25:
        continue  # gap: process was not alive
    # Memory: daily-ish wave 210-330 MB plus noise, in KB.
    mem_mb = 265 + 55 * math.sin(age_h / 3.8) + random.uniform(-8, 8)
    # CPU: idle-ish 3-12% with capture bursts up to ~45%.
    cpu = 6 + 4 * math.sin(age_h * 1.7) + random.uniform(-2, 3)
    if 2.0 < age_h < 3.5 or 9.0 < age_h < 10.0:
        cpu += 28 + random.uniform(-4, 6)
    entry = {"t": t, "m": int(mem_mb * 1024)}
    # First sample after the gap has no prior CPU counter -> unknown.
    if not (5.75 <= age_h < 5.76):
        entry["c"] = round(max(0.0, min(100.0, cpu)), 2)
    samples.append(entry)

json.dump({"v": 1, "samples": samples}, sys.stdout)