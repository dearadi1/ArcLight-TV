"""Measure visible logo motion in an Android screenrecord without resampling.

The default window is for the 0.7.8 Android TV preview. For a fresh capture, set the
bounds to include the fully revealed wordmark, the trip to the top left
and the first paused frames there. Stop before the home UI gets bright.
The box tracks the visible lettering, including its velocity-driven stretch.
Its centre is pixel-quantised and may differ from the transform origin.
"""
import argparse
import csv
import math
from pathlib import Path
import re
import statistics
import subprocess


def read_boxes(video, start, end, ffmpeg):
    filters = f"select='between(t,{start},{end})',bbox=min_val=162"
    result = subprocess.run([
        ffmpeg, "-nostdin", "-hide_banner", "-nostats", "-i", str(video),
        "-map", "0:v:0", "-vf", filters, "-fps_mode", "passthrough",
        "-enc_time_base", "1:90000", "-f", "null", "-",
    ], check=True, stderr=subprocess.PIPE, text=True)
    match = re.compile(r"pts_time:([\d.]+) x1:(\d+) x2:(\d+) y1:(\d+) y2:(\d+)")
    boxes = []
    for line in result.stderr.splitlines():
        if "Parsed_bbox" not in line or "pts_time:" not in line:
            continue
        m = match.search(line)
        if not m:
            raise ValueError("No visible mark. Check the start and end times.")
        t, left, right, top, bottom = map(float, m.groups())
        boxes.append((t, (left + right) / 2, (top + bottom) / 2, int(right - left + 1)))
    if len(boxes) < 3 or boxes[-1][1] > .4 * boxes[0][1] or boxes[-1][2] > .4 * boxes[0][2]:
        raise ValueError("The time window must show the entire move against the dark background.")
    return boxes


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("video", type=Path)
    parser.add_argument("--ffmpeg", default="ffmpeg")
    parser.add_argument("--start", type=float, default=0.92)
    parser.add_argument("--end", type=float, default=1.89)
    parser.add_argument("--csv", type=Path)
    args = parser.parse_args()
    if not 0 <= args.start < args.end or not math.isfinite(args.end):
        parser.error("Set a valid start and end time in seconds.")
    boxes = read_boxes(args.video, args.start, args.end, args.ffmpeg)
    steps = []
    for before, after in zip(boxes, boxes[1:]):
        seconds = after[0] - before[0]
        if seconds <= 0:
            raise ValueError("Frame timestamps must increase.")
        distance = math.hypot(after[1] - before[1], after[2] - before[2])
        steps.append((*after, round(distance, 3), round(1000 * seconds, 3)))
    distances = [row[4] for row in steps]
    print(f"{len(boxes)} frames, median center step {statistics.median(distances):.2f} px, "
          f"maximum {max(distances):.2f} px")
    if args.csv:
        with args.csv.open("w", newline="", encoding="utf-8") as out:
            writer = csv.writer(out)
            writer.writerow(["seconds", "centerX", "centerY", "brightWidth", "centerStepPx", "deltaMs"])
            writer.writerow([*boxes[0], "", ""])
            writer.writerows(steps)


if __name__ == "__main__":
    main()
