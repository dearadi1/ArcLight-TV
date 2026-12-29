"""Loopback VOD fixture. Route with adb reverse tcp:18757 tcp:18757. No outside media."""
from datetime import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit
import argparse
import json
import re
import time

parser = argparse.ArgumentParser()
parser.add_argument("--directory", type=Path, default=Path(".local/fixtures"))
parser.add_argument("--port", type=int, default=18757)
parser.add_argument("--config", type=Path, default=Path(".local/checks/demo.local.json"))
args = parser.parse_args()
root = args.directory.resolve()
base = f"http://127.0.0.1:{args.port}"
posters = {f"posters/{theme}.webp": Path(__file__).resolve().parents[1] /
           f"app/src/main/res/drawable-nodpi/thumb_{theme}_tall.webp"
           for theme in ("forest", "dawn", "rain", "orbit", "cinema")}
config = {"sites": [
    dict(key=name, type=1, name=title, api=f"{base}/{name}?pagesize=100",
         changeable=1, quickSearch=1, searchable=1, timeout=15, header={"X-Fixture": name})
    for name, title in (("alpha", "样片一号"), ("beta", "样片二号"))]}
args.config.parent.mkdir(exist_ok=True, parents=True)
args.config.write_text(json.dumps(config, ensure_ascii=False), encoding="utf-8")


def catalog(key, query):
    def film(vid, title, path, remark, year="2026", kind="电视剧", multiple=False):
        def episode(i, media):
            return f"第{i:02}集${base}/{media}"

        entries = "#".join(episode(i, path) for i in (1, 2)) if multiple else episode(1, path)
        return dict(vod_id=vid, vod_name=title, vod_year=year, type_name=kind, vod_remarks=remark,
                    vod_area="中国", vod_content="弧光自制测试信号。画面包含时间码、灰阶与色条，用于核对播放位置和左右声道。",
                    vod_play_from="HLS" if ".m3u8" in path else ("DASH" if ".mpd" in path else "MP4"),
                    vod_play_url=entries)

    docs = [
        film("long", "山海长映 第一季", ("stall" if key == "alpha" else "long") + "/index.m3u8", "15 分 40 秒"),
        film("short", "湖畔来信", "clip/index.m3u8", "共 2 集", multiple=True),
        film("markers", "潮汐放映室", "marked/1/index.m3u8", "共 2 集", multiple=True),
        film("quick", "短时换源", ("quick" if key == "alpha" else "clip") + "/index.m3u8", "48 秒"),
        film("audio", "双音轨测试", "audio.mp4", "MP4 · AAC"),
        film("hevc", "解码测试", "hevc.mp4", "HEVC"),
        film("dash", "分段测试", "index.mpd", "DASH"),
        film("pause", "暂停续传", "slow/long.mp4", "限速 MP4"),
        film("parallel", "单集并发测试", "queue/long.mp4", "2 集 · 分段下载", multiple=True),
        film("handover", "升级续传测试", "handover/1/index.m3u8", "2 集 · HLS", multiple=True),
        film("folders", "潮汐来信 第一季", "audio.mp4", "共 15 集", multiple=True),
        film("watch", "沿岸信号", "watch/1/index.m3u8", "共 2 集", multiple=True),
        film("fileplay", "星轨回声", "queue/long.mp4?episode=film", "15 分 40 秒", kind="电影"),
        film("fail", "无匹配版本", "missing.m3u8", "预期失败", "2025" if key == "alpha" else "2024"),
        film("line", "同站换线", "missing.m3u8", "第 1 条线路报错"),
        film("tracks", "轨道选择", "multi/index.m3u8", "双音轨 · 字幕"),
        film("live", "直播拒绝", "live/index.m3u8", "不提供下载"),
    ]
    for doc in docs:
        if doc["vod_id"] == "markers":
            doc["vod_play_url"] = "#".join(
                f"第{i:02}集${base}/marked/{i}/index.m3u8" for i in (1, 2))
        if doc["vod_id"] == "watch":
            doc["vod_play_url"] = "#".join(
                f"第{i:02}集${base}/watch/{i}/index.m3u8" for i in (1, 2))
        if doc["vod_id"] == "folders":
            def part(i):
                path = "audio.mp4" if i <= 7 else "queue/long.mp4"
                return f"第{i:02}集${base}/{path}?episode={i}"
            doc["vod_play_url"] = "#".join(part(i) for i in range(1, 16))
        if doc["vod_id"] == "handover":
            doc["vod_play_url"] = "#".join(
                f"第{i:02}集${base}/handover/{i}/index.m3u8" for i in (1, 2))
        if doc["vod_id"] == "parallel":
            doc["vod_play_url"] = "#".join(
                f"第{i:02}集${base}/queue/long.mp4?episode={i}" for i in (1, 2))
        if doc["vod_id"] == "line":
            doc["vod_play_from"] = "失效$$$备用"
            doc["vod_play_url"] += "$$$第01集$" + base + "/clip/index.m3u8"
    if key == "beta":
        docs.insert(0, film("wrong", "山海长映 第一季", "clip/index.m3u8", "旧版本", "2024"))
        docs.insert(1, film("explain", "山海长映 第一季", "clip/index.m3u8", "解说", kind="电影解说"))
    if "ids" in query:
        return [doc for doc in docs if doc["vod_id"] == query["ids"][0]]
    if query.get("pg", ["1"])[0] != "1":
        return []
    term = query.get("wd", [""])[0]
    if term == "海报联调":
        # More rows than a phone can display. The final two exercise broken and absent images.
        for i, doc in enumerate(docs[:-2]):
            doc["vod_pic"] = f"{base}/{list(posters)[i % len(posters)]}"
        docs[-2]["vod_pic"] = f"{base}/posters/missing.webp"
    filtering = [doc for doc in docs if term in (doc["vod_name"], doc["vod_id"])]
    if key == "beta":
        time.sleep(.6)
    return filtering or docs


def probe_playlist(name):
    # 清单单独可读时不应依赖子线路，只有编码的清单则必须读到分片才能确认高度。
    if name == "probe/header.m3u8":
        return (b'#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=300000,CODECS="avc1.4d401f,mp4a.40.2"\n'
                b'../clip/index.m3u8\n')
    if name == "probe/partial.m3u8":
        return b'#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=950000,RESOLUTION=1280x720\nmissing.m3u8\n'
    if name == "probe/slow.m3u8":
        return b'#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=950000,RESOLUTION=1280x720\nlate.m3u8\n'
    if name == "probe/late.m3u8":
        time.sleep(3)
        return b'#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXT-X-ENDLIST\n'
    if name == "probe/names.m3u8":
        # 部分站点只有可读名称，没有 LANGUAGE。默认音轨故意与测试偏好相反。
        return (b'#EXTM3U\n#EXT-X-VERSION:4\n'
                b'#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="Mandarin",DEFAULT=YES,AUTOSELECT=YES,URI="../multi/zh.m3u8"\n'
                b'#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="English",DEFAULT=NO,AUTOSELECT=YES,URI="../multi/en.m3u8"\n'
                b'#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="s",NAME="Chinese",DEFAULT=NO,AUTOSELECT=YES,URI="../multi/subs.m3u8"\n'
                b'#EXT-X-STREAM-INF:BANDWIDTH=950000,RESOLUTION=1280x720,CODECS="avc1.4d401f,mp4a.40.2",AUDIO="a",SUBTITLES="s"\n'
                b'../multi/hd.m3u8\n')
    if name == "probe/master.m3u8":
        return (b'#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="English",URI="missing.m3u8"\n'
                b'#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="s",NAME="Chinese",URI="missing.m3u8"\n'
                b'#EXT-X-STREAM-INF:BANDWIDTH=900000,RESOLUTION=1920x1080,AUDIO="a",SUBTITLES="s"\n'
                b'missing.m3u8\n')


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, format, *args):
        pass

    def do_HEAD(self):
        self.do_GET()

    def reply(self, data, mime, throttle=0, stall=False, ranges=True, reusable=False):
        start, end = 0, len(data) - 1
        asked = re.fullmatch(r"bytes=(\d+)-(\d*)", self.headers.get("Range", ""))
        if not ranges:
            asked = None
        if asked:
            start = int(asked[1])
            if asked[2]:
                end = min(end, int(asked[2]))
            if start > end:
                self.send_error(416)
                return
        self.send_response(206 if asked else 200)
        self.send_header("Content-Type", mime)
        if asked:
            self.send_header("Content-Range", f"bytes {start}-{end}/{len(data)}")
        if ranges:
            self.send_header("Accept-Ranges", "bytes")
        self.send_header("ETag", f'"fixture-{len(data)}"')
        self.send_header("Content-Length", str(end + 1 - start))
        self.send_header("Cache-Control", "private, max-age=120" if reusable else "no-store")
        self.end_headers()
        if self.command == "HEAD":
            return
        if stall:
            time.sleep(80)
        try:
            for index in range(start, end + 1, 32768):
                self.wfile.write(data[index:min(end+1, index+32768)])
                if throttle:
                    time.sleep(throttle)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def do_GET(self):
        url = urlsplit(self.path)
        name = url.path.lstrip("/")
        episode = parse_qs(url.query).get("episode", [""])[0] if name.startswith("queue/") else ""
        print(f"{datetime.now().isoformat(timespec='milliseconds')} {name} {episode} {self.headers.get('Range', '')}", flush=True)
        if name == "sources.json":
            return self.reply(args.config.read_bytes(), "application/json")
        probe = probe_playlist(name)
        if probe is not None:
            return self.reply(probe, "application/vnd.apple.mpegurl")
        if name in posters:
            if self.headers.get("X-Fixture"):
                return self.send_error(403)
            return self.reply(posters[name].read_bytes(), "image/webp")
        if name == "posters/missing.webp":
            return self.send_error(404)
        if name in ("alpha", "beta"):
            params = parse_qs(url.query)
            if params.get("pagesize") != ["100"] or self.headers.get("X-Fixture") != name:
                return self.send_error(403)
            body = json.dumps({"list": catalog(name, params)}, ensure_ascii=False).encode()
            return self.reply(body, "application/json")
        stall = name in ("stall/part0075.ts", "quick/part0005.ts")
        throttle = {"slow/long.mp4": .25, "queue/long.mp4": .65, "speed/long.mp4": .03125}.get(name, 0)
        live = name == "live/index.m3u8"
        local = name.replace("stall/", "long/").replace("quick/", "clip/").replace("slow/", "").replace("live/", "clip/")
        reusable = name.startswith("warm/clip/") or name == "warm/short.mp4"
        if reusable:
            local = name[len("warm/"):]
        marked = local.startswith(("marked/1/", "marked/2/"))
        if marked:
            local = "clip/" + local.split("/", 2)[2]
        if local.startswith(("watch/1/", "watch/2/")):
            local = "long/" + local.split("/", 2)[2]
            if local.endswith(".ts"):
                time.sleep(1.15)
        if local.startswith(("handover/1/", "handover/2/")):
            local = "long/" + local.split("/", 2)[2]
            if local.endswith(".ts"):
                time.sleep(.38)
        if local.startswith(("speed/", "queue/", "sequential/")):
            local = local.split("/", 1)[1]
            if local.endswith((".ts", ".m4s")):
                time.sleep(.38)
        file = (root / local).resolve()
        if root not in file.parents or not file.is_file():
            return self.send_error(404)
        types = {".ts": "video/mp2t", ".m3u8": "application/vnd.apple.mpegurl", ".mp4": "video/mp4",
                 ".mpd": "application/dash+xml", ".m4s": "video/iso.segment", ".vtt": "text/vtt", ".aac": "audio/aac"}
        data = file.read_bytes()
        if marked and file.suffix == ".m3u8":
            chapter = (b'#EXT-X-PROGRAM-DATE-TIME:2026-01-01T00:00:00.000Z\n'
                       b'#EXT-X-DATERANGE:ID="a",CLASS="intro",START-DATE="2026-01-01T00:00:00Z",DURATION=12.0\n'
                       b'#EXT-X-DATERANGE:ID="b",CLASS="credits",START-DATE="2026-01-01T00:00:34Z",DURATION=14.0\n')
            data = data.replace(b"#EXTINF:", chapter + b"#EXTINF:", 1)
        if live:
            data = data.replace(b"#EXT-X-ENDLIST", b"").replace(b"#EXT-X-PLAYLIST-TYPE:VOD", b"")
        self.reply(data, types.get(file.suffix, "application/octet-stream"), throttle, stall,
                   ranges=not name.startswith("sequential/"), reusable=reusable)


class Server(ThreadingHTTPServer):
    request_queue_size = 64

    def handle_error(self, request, client_address):
        import sys
        if not isinstance(sys.exc_info()[1], (BrokenPipeError, ConnectionResetError)):
            super().handle_error(request, client_address)


if __name__ == "__main__":
    Server(("127.0.0.1", args.port), Handler).serve_forever()
