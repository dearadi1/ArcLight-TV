"""Generate original AV calibration media using only FFmpeg sources and filters."""
import argparse
from pathlib import Path
import subprocess

parser = argparse.ArgumentParser()
parser.add_argument("--ffmpeg", default="ffmpeg")
parser.add_argument("--font", default="/System/Library/Fonts/Supplemental/Arial Bold.ttf")
parser.add_argument("--mono", default="/System/Library/Fonts/Supplemental/Courier New Bold.ttf")
parser.add_argument("--directory", type=Path, default=Path(".local/fixtures"))
parser.add_argument("--demo", action="store_true", help="also render the 20-second in-app clip")
parser.add_argument("--demo-only", action="store_true", help="render just the 20-second app asset")
parser.add_argument("--long", action="store_true", help="also render the 15 min 40 s HLS test")
args = parser.parse_args()
root = args.directory
root.mkdir(exist_ok=True, parents=True)


def run(*params):
    subprocess.run([args.ffmpeg, "-v", "error", "-nostdin", "-y", *map(str, params)], check=True)


def text(value, x, y, size, color="e6eee9", mono=False, enabled=None):
    spec = f"drawtext=fontfile='{args.mono if mono else args.font}':text='{value}':fontsize={size}:fontcolor=0x{color}:x='{x}':y={y}"
    return spec if enabled is None else spec + f":enable='{enabled}'"


def generate(file, duration, small=False):
    left = "lt(mod(t,4),2)"
    right = "gte(mod(t,4),2)"
    filters = [
        "drawgrid=width=64:height=64:color=0x233437@0.5:thickness=1",
        "drawbox=x=64:y=64:w=10:h=38:c=0xbdf782:t=fill",
        text("ARC LIGHT    /    SIGNAL TEST", 94, 70, 30),
        text("H.264   +   AAC     25 FPS", "w-tw-64", 76, 22, "a9bab8", True),
        text("%{pts\\:hms}", "(w-tw)/2", 176, 92, "ffffff", True),
    ]
    for index, col in enumerate(["f7f9ed", "f9d470", "6bddd8", "bdf782", "d1a0ec", "fb9178", "6a92f2", "142b36"]):
        filters.append(f"drawbox=x={64+144*index}:y=338:w=144:h=96:c=0x{col}:t=fill")
    for index in range(16):
        col = f"{index*17:02x}" * 3
        filters.append(f"drawbox=x={64+72*index}:y=444:w=72:h=46:c=0x{col}:t=fill")
    filters += [
        "drawbox=x=64:y=548:w=1152:h=2:c=0x667b7c:t=fill",
        text("I", "64+1142*(1-cos(t*PI/2))/2", 524, 64, "bdf782"),
        text("L   /   LEFT", 64, 620, 28, "647575"),
        text("R   /   RIGHT", "w-tw-64", 620, 28, "647575"),
        text("L   /   LEFT", 64, 620, 28, "bdf782", enabled=left),
        text("R   /   RIGHT", "w-tw-64", 620, 28, "bdf782", enabled=right),
        text("STEREO", "(w-tw)/2", 624, 24, "a9bab8", True),
    ]
    if small:
        filters.append("scale=640:360")
    # A soft, short channel-identification chime every two seconds on the 20 s clip.
    amplitude = "0.11" if duration <= 30 else "0.012"
    audio = "|".join(f"{amplitude}*sin(2*PI*{hz}*t)*exp(-6*mod(t+{offset},4))" for hz, offset in ((440, 0), (660, 2)))
    run("-f", "lavfi", "-i", f"color=c=0x0d191f:s=1280x720:r=25:d={duration}",
        "-f", "lavfi", "-i", f"aevalsrc='{audio}':s=48000:d={duration}", "-vf", ",".join(filters),
        "-c:v", "libx264", "-threads", 4, "-preset", "veryfast", "-crf", "20",
        "-pix_fmt", "yuv420p", "-profile:v", "main", "-g", "100", "-keyint_min", "100", "-sc_threshold", "0",
        "-c:a", "aac", "-b:a", "80k", "-movflags", "+faststart", file)


def hls(source, output):
    output.mkdir(exist_ok=True, parents=True)
    run("-i", source, "-c", "copy", "-hls_time", "4", "-hls_playlist_type", "vod",
        "-hls_segment_filename", output / "part%04d.ts", output / "index.m3u8")


if args.demo or args.demo_only:
    generate("app/src/main/assets/signal.mp4", 20)
    if args.demo_only:
        raise SystemExit(0)
generate(root / "short.mp4", 48, small=True)
hls(root / "short.mp4", root / "clip")
run("-i", root / "short.mp4", "-c", "copy", "-seg_duration", "4", "-f", "dash", root / "index.mpd")
run("-i", root / "short.mp4", "-f", "lavfi", "-i", "sine=frequency=330:sample_rate=48000:duration=48",
    "-map", "0:v", "-map", "0:a", "-map", "1:a", "-c:v", "copy", "-c:a", "aac",
    "-metadata:s:a:0", "language=zho", "-metadata:s:a:1", "language=eng", "-movflags", "+faststart",
    root / "audio.mp4")
run("-i", root / "short.mp4", "-c:v", "libx265", "-x265-params", "pools=2:log-level=error", "-tag:v", "hvc1",
    "-preset", "ultrafast", "-c:a", "copy", "-movflags", "+faststart", root / "hevc.mp4")
if args.long:
    generate(root / "long.mp4", 940, small=True)
    hls(root / "long.mp4", root / "long")


def multi_audio():
    output = root / "multi"
    output.mkdir(exist_ok=True, parents=True)
    for label, selector in (("video", "0:v"), ("zh", "0:a:0"), ("en", "0:a:1")):
        run("-i", root / "audio.mp4", "-map", selector, "-c", "copy",
            "-hls_time", "4", "-hls_playlist_type", "vod", "-hls_segment_filename",
            output / f"{label}%04d.ts", output / f"{label}.m3u8")
    (output / "index.m3u8").write_text('''#EXTM3U
#EXT-X-VERSION:4
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",NAME="Stereo",DEFAULT=YES,AUTOSELECT=YES,LANGUAGE="zh",URI="zh.m3u8"
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",NAME="Tone",DEFAULT=NO,AUTOSELECT=YES,LANGUAGE="en",URI="en.m3u8"
#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",NAME="Signal",DEFAULT=YES,AUTOSELECT=YES,LANGUAGE="zh",URI="subs.m3u8"
#EXT-X-STREAM-INF:BANDWIDTH=450000,RESOLUTION=640x360,CODECS="avc1.4d401f,mp4a.40.2",AUDIO="audio",SUBTITLES="subs"
video.m3u8
''')
    (output / "subs.m3u8").write_text('''#EXTM3U
#EXT-X-VERSION:3
#EXT-X-PLAYLIST-TYPE:VOD
#EXT-X-TARGETDURATION:48
#EXTINF:48.0,
captions.vtt
#EXT-X-ENDLIST
''')
    (output / "captions.vtt").write_text('''WEBVTT
X-TIMESTAMP-MAP=LOCAL:00:00:00.000,MPEGTS:133200

00:00:00.000 --> 00:00:20.000
弧光 · 片头字幕测试

00:00:20.000 --> 00:00:35.000
弧光 · 中段字幕测试

00:00:35.000 --> 00:00:48.000
弧光 · 片尾字幕测试
''', encoding="utf-8")


def multi_resolution():
    # 保留原有单画质样片，另建多档清单验证下载和播放是否选中同一组轨道。
    output = root / "multi"
    source = output / "hd.mp4"
    generate(source, 48)
    run("-i", source, "-map", "0:v", "-c", "copy", "-hls_time", "4", "-hls_playlist_type", "vod",
        "-hls_segment_filename", output / "hd%04d.ts", output / "hd.m3u8")
    base = (output / "index.m3u8").read_text()
    extra = '#EXT-X-STREAM-INF:BANDWIDTH=950000,RESOLUTION=1280x720,CODECS="avc1.4d401f,mp4a.40.2",AUDIO="audio",SUBTITLES="subs"'
    (output / "levels.m3u8").write_text(f"{base}{extra}\nhd.m3u8\n")


multi_audio()
multi_resolution()
