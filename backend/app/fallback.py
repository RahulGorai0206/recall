"""When the phone can't download something, ask Apify for it (Instagram and Facebook only)."""
from dataclasses import dataclass, field
from pathlib import Path
from urllib.parse import urlsplit

import httpx

# Only fetch files from the platforms' own media servers, never an arbitrary address from a result.
_CDN = ("cdninstagram.com", "fbcdn.net")
_ACTORS = {
    "instagram": ("apify~instagram-scraper",
                  lambda u: {"directUrls": [u], "resultsType": "posts", "resultsLimit": 1}),
    "facebook": ("apify~facebook-posts-scraper",
                 lambda u: {"startUrls": [{"url": u}], "resultsLimit": 1}),
    "facebook_reel": ("apify~facebook-reels-scraper",
                      lambda u: {"startUrls": [{"url": u}], "resultsLimit": 1}),
}


class Unavailable(Exception):
    """A permanent problem, worded for the user. Retrying won't help."""


class TooLong(Unavailable):
    def __init__(self, limit: int) -> None:
        super().__init__(f"Longer than {limit // 60}:{limit % 60:02d}, not saved")


def too_long(seconds: float | None, limit: int) -> bool:
    """Rounded to the second, so 150.4 s counts as 2:30 and 151 s doesn't. An unknown length isn't refused here."""
    return bool(seconds) and round(seconds) > limit


def video_seconds(path) -> float | None:
    """The length stored in a video file's own header (MP4 and similar), or None if it can't be read."""
    try:
        import mutagen
        info = mutagen.File(str(path))
        return float(info.info.length) if info and getattr(info.info, "length", 0) else None
    except Exception:
        return None


@dataclass
class Found:
    video: str | None = None
    images: list[str] = field(default_factory=list)
    caption: str = ""
    author: str = ""
    seconds: float = 0


def is_cdn(url: object) -> bool:
    if not isinstance(url, str):
        return False
    p = urlsplit(url)
    host = p.hostname or ""
    return p.scheme == "https" and any(host.endswith("." + d) for d in _CDN)


def parse(row: dict) -> Found:
    """Result shapes differ between actors, so look for media links by name anywhere in the result."""
    videos: list[tuple[int, str]] = []
    images: list[str] = []

    def walk(node, key=""):
        if isinstance(node, dict):
            for k, v in node.items():
                walk(v, f"{key}.{k}".lower())
        elif isinstance(node, list):
            for v in node:
                walk(v, key)
        elif is_cdn(node):
            path = urlsplit(node).path.lower()
            if path.endswith(".mp4") or any(k in key for k in ("videourl", "playable_url", "playback")):
                videos.append((1 if "hd" in key else 0, node))
            elif path.endswith((".jpg", ".jpeg", ".webp", ".png")) and not any(
                    k in key for k in ("profile", "avatar", "comment", "owner", "music")):
                images.append(node)

    walk(row)
    owner = row.get("ownerUsername") or row.get("pageName") or (row.get("user") or {}).get("name") or ""
    seconds = next((float(row[k]) for k in ("videoDuration", "video_duration", "duration", "playable_duration_in_ms")
                    if isinstance(row.get(k), (int, float)) and row[k] > 0), 0.0)
    if "playable_duration_in_ms" in row and seconds == row.get("playable_duration_in_ms"):
        seconds /= 1000
    return Found(video=max(videos)[1] if videos else None, images=list(dict.fromkeys(images))[:10],
                 caption=row.get("caption") or row.get("text") or "", author=owner, seconds=seconds)


def lookup(token: str, source: str, url: str) -> Found:
    if source == "facebook" and ("/reel/" in url or "/share/r/" in url):
        source = "facebook_reel"
    if source not in _ACTORS:
        raise Unavailable("Your phone couldn't download this, and there's no backup for this site.")
    if not token:
        raise Unavailable("Your phone couldn't download this, and the backup downloader isn't set up.")
    actor, make = _ACTORS[source]
    r = httpx.post(f"https://api.apify.com/v2/acts/{actor}/run-sync-get-dataset-items",
                   headers={"Authorization": f"Bearer {token}"}, json=make(url),
                   params={"maxItems": 1, "timeout": 240}, timeout=280)
    r.raise_for_status()
    rows = r.json()
    found = parse(rows[0]) if rows and not rows[0].get("error") else Found()
    if not (found.video or found.images or found.caption):
        raise Unavailable("This post is private, deleted or not downloadable.")
    return found


def fetch(url: str, dest: Path, max_bytes: int) -> str:
    if not is_cdn(url):
        raise Unavailable("The download link wasn't from a trusted server.")
    with httpx.stream("GET", url, timeout=120) as r:  # redirects stay off on purpose
        r.raise_for_status()
        total = 0
        with dest.open("wb") as f:
            for block in r.iter_bytes():
                total += len(block)
                if total > max_bytes:
                    raise Unavailable("This video is too large to save.")
                f.write(block)
        return r.headers.get("content-type", "").split(";")[0]
