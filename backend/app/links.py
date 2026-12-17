"""Recognise links and give each piece of content one stable ID, so sharing twice doesn't save twice."""
import hashlib
import re
from urllib.parse import parse_qs, parse_qsl, urlencode, urlsplit

_TRACKING = re.compile(r"^(utm_.*|igsh|igshid|fbclid|gclid|si|feature|mibextid|rdid|share_url)$")


def _host_in(host: str, *domains: str) -> bool:
    return any(host == d or host.endswith("." + d) for d in domains)


def source_of(url: str) -> str:
    host = (urlsplit(url).hostname or "").lower()
    if _host_in(host, "instagram.com"):
        return "instagram"
    if _host_in(host, "youtube.com", "youtu.be"):
        return "youtube"
    if _host_in(host, "facebook.com", "fb.watch"):
        return "facebook"
    return "web"


def youtube_id(url: str) -> str | None:
    if source_of(url) != "youtube":
        return None
    p = urlsplit(url)
    if (p.hostname or "").endswith("youtu.be"):
        vid = p.path.strip("/").split("/")[0]
    elif m := re.match(r"^/(?:shorts|live|embed)/([^/]+)", p.path):
        vid = m[1]
    else:
        vid = parse_qs(p.query).get("v", [""])[0]
    return vid if re.fullmatch(r"[\w-]{11}", vid) else None


def canonical(url: str) -> str:
    url = url.strip()
    p = urlsplit(url)
    if p.scheme not in ("http", "https") or not p.hostname:
        raise ValueError("That isn't a web link")
    if vid := youtube_id(url):
        return f"https://www.youtube.com/watch?v={vid}"
    if source_of(url) == "instagram" and (
        m := re.search(r"/(p|reel|reels|tv)/([\w-]+)", p.path)
    ):
        return f"https://www.instagram.com/{'p' if m[1] == 'p' else 'reel'}/{m[2]}/"
    query = urlencode([(k, v) for k, v in parse_qsl(p.query) if not _TRACKING.match(k)])
    port = f":{p.port}" if p.port else ""
    return f"https://{p.hostname.lower()}{port}{p.path}" + (f"?{query}" if query else "")


def item_id(url: str) -> str:
    return hashlib.sha256(canonical(url).encode()).hexdigest()[:24]
