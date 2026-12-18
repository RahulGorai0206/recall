"""Turn one saved link into a searchable item."""
import logging
import tempfile
from pathlib import Path

from . import fallback
from .ai import AI, Analysis, Measured
from .links import youtube_id
from .media import Media
from .store import Store

CHUNK_CHARS = 900
log = logging.getLogger("recall")


def describe_for_relating(a: Analysis) -> str:
    places = "; ".join(f"{p.name}, {p.region}, {p.country}" for p in a.places)
    return f"{a.title}. About: {a.subject or a.title}. {a.summary}" + (f" Places: {places}." if places else "")


def make_chunks(a: Analysis, caption: str, related: dict | None = None) -> list[dict]:
    overview = [a.title]
    if a.subject:
        overview.append(f"Saved for: {a.subject} ({a.kind})")
    overview.append(a.summary)
    if a.topics:
        overview.append("Topics: " + ", ".join(a.topics))
    if a.places:
        overview.append("Places: " + "; ".join(f"{p.name}, {p.region}, {p.country}" for p in a.places))
    if a.entities:
        overview.append("Mentions: " + "; ".join(f"{e.name} ({e.type})" for e in a.entities[:20]))
    related = related or {}
    if related.get("collections"):
        overview.append("Collections: " + ", ".join(related["collections"]))
    if related.get("relation"):
        overview.append("Related: " + related["relation"])
    if not a.has_speech:
        overview.append("No speech: the information is in the picture.")
    chunks = [{"start": 0, "text": "\n".join(overview)}]

    def pack(lines: list[tuple[int, str]], label: str = "") -> None:
        start, buf = 0, ""
        for at, text in lines:
            text = text.strip()
            while text:
                piece, text = text[:CHUNK_CHARS], text[CHUNK_CHARS:]
                if buf and len(buf) + len(piece) > CHUNK_CHARS:
                    chunks.append({"start": start, "text": label + buf})
                    buf = ""
                if not buf:
                    start = at
                buf = f"{buf} {piece}".strip()
        if buf:
            chunks.append({"start": start, "text": label + buf})

    pack([(0, a.description)], "Description: ")
    # Each scene starts its own chunk, so a search match can jump to the moment it's shown.
    for s in a.scenes:
        pack([(s.start, s.description)], f"Shown at {s.start}s: ")
    pack([(s.start, s.text) for s in a.segments], "Said: ")
    pack([(0, t) for t in a.on_screen_text], "On screen: ")
    pack([(0, caption)], "Caption: ")
    return chunks


class Pipeline:
    def __init__(self, store: Store, media: Media, ai: AI, apify_token: str, max_bytes: int, max_seconds: int = 150) -> None:
        self.store, self.media, self.ai = store, media, ai
        self.apify_token, self.max_bytes, self.max_seconds = apify_token, max_bytes, max_seconds

    def _check_length(self, seconds: float | None) -> None:
        if fallback.too_long(seconds, self.max_seconds):
            raise fallback.TooLong(self.max_seconds)

    def run(self, uid: str, item_id: str) -> None:
        """Safe to run twice. Raises on temporary problems so the queue retries."""
        item = self.store.get(uid, item_id)
        if not item or item["status"] == "ready":
            return
        # A re-read that fails must leave the saved item as it was, not mark it as failed.
        rereading = item["status"] == "rereading" or item.get("rereading", False)
        self.store.update(uid, item_id, {"status": "processing", "error": None, "rereading": rereading})
        try:
            self._process(uid, item)
        except fallback.Unavailable as e:
            self.give_up(uid, item_id, str(e))

    def give_up(self, uid: str, item_id: str, error: str) -> None:
        item = self.store.get(uid, item_id) or {}
        if item.get("rereading"):
            self.store.update(uid, item_id, {"status": "ready", "rereading": False, "error": "Couldn't read it again: " + error})
        else:
            self.store.update(uid, item_id, {"status": "failed", "error": error})

    def _process(self, uid: str, item: dict) -> None:
        updates: dict = {}
        try:
            self._read(uid, item, updates)
        except fallback.TooLong:
            if not item.get("rereading") and item["status"] != "rereading":
                # Too long to keep: remove every stored copy, so nothing of it stays uploaded.
                stored = {item.get("media_path"), item.get("thumb_path"), *(item.get("extra_paths") or []),
                          updates.get("media_path"), updates.get("thumb_path"), *(updates.get("extra_paths") or [])}
                for path in stored - {None}:
                    self.media.delete(path)
                self.store.update(uid, item["id"], {"media_path": None, "thumb_path": None, "extra_paths": []})
            raise

    def _read(self, uid: str, item: dict, updates: dict) -> None:
        caption, youtube = item.get("caption") or "", None
        files: list[tuple[Path, str]] = []
        with tempfile.TemporaryDirectory() as tmp:
            if item.get("media_path"):
                file = Path(tmp) / "media"
                self.media.download(item["media_path"], file)
                if (item.get("media_type") or "").startswith("video/"):
                    self._check_length(fallback.video_seconds(file) or item.get("duration"))
                files.append((file, item["media_type"]))
                for n, path in enumerate(item.get("extra_paths") or [], start=1):  # the other photos of a post
                    extra = Path(tmp) / f"photo{n}"
                    self.media.download(path, extra)
                    files.append((extra, "image/jpeg"))
            elif youtube_id(item["url"]):
                self._check_length(item.get("duration"))  # as the phone measured it, before Gemini watches
                youtube = item["url"]
            else:
                found = fallback.lookup(self.apify_token, item["source"], item["url"])
                if found.video:
                    self._check_length(found.seconds)  # before downloading anything
                caption = caption or found.caption
                updates |= {"caption": caption, "author": item.get("author") or found.author}
                updates |= self._save_found(found, f"users/{uid}/{item['id']}", Path(tmp), files)
                if found.video:
                    self._check_length(fallback.video_seconds(files[0][0]))
            result = self.ai.analyse(files=files, youtube=youtube, caption=caption)
        # Gemini's own measure catches what the file header couldn't tell (YouTube, WebM), before indexing.
        a, measured = (result.analysis, result.seconds) if isinstance(result, Measured) else (result, None)
        self._check_length(measured)

        related = self._relate(uid, item["id"], a)
        chunks = make_chunks(a, caption, related)
        for c, v in zip(chunks, self.ai.embed_docs(a.title, [c["text"] for c in chunks])):
            c["embedding"] = v
        self.store.set_chunks(uid, item["id"], chunks)
        alive = self.store.update(uid, item["id"], updates | {
            "status": "ready", "error": None, "rereading": False, "title": a.title, "summary": a.summary,
            "topics": a.topics[:6], "language": a.language, "on_screen_text": a.on_screen_text,
            "description": a.description, "has_speech": a.has_speech, "subject": a.subject, "kind": a.kind,
            "entities": [e.model_dump() for e in a.entities], "places": [p.model_dump() for p in a.places],
            "collections": related.get("collections", []), "related_ids": related.get("related_ids", []),
            "relation": related.get("relation", ""),
            "scenes": [s.model_dump() for s in a.scenes], "segments": [s.model_dump() for s in a.segments]})
        if not alive:  # deleted while we were working
            self.store.delete(uid, item["id"])

    def _relate(self, uid: str, iid: str, a: Analysis) -> dict:
        """Links a new save to earlier ones and gives it collections. Never fails the save itself."""
        try:
            me = describe_for_relating(a)
            hits = self.store.search(uid, self.ai.embed_query(me), 20)
            ids = list(dict.fromkeys(h["item_id"] for h in hits if h["item_id"] != iid))[:8]
            earlier = [x for x in (self.store.get(uid, i) for i in ids) if x and x.get("status") == "ready"]
            profile = self.store.get_profile(uid)
            lines = [f"{x['title']}. About: {x.get('subject') or x['title']}. {x.get('summary', '')}"
                     f" Collections: {', '.join(x.get('collections') or []) or 'none'}" for x in earlier]
            rel = self.ai.relate(me, lines, profile.get("collections") or [])
            related_ids = [earlier[n - 1]["id"] for n in rel.related if 1 <= n <= len(earlier)]
            collections = [c.strip()[:60] for c in rel.collections if c.strip()][:3]
            out = {"collections": collections, "related_ids": related_ids, "relation": rel.note if related_ids else ""}
            known = profile.get("collections") or []
            self.store.update_profile(uid, {"collections": (known + [c for c in collections if c not in known])[-100:]})
            for rid in related_ids:  # the link goes both ways
                other = self.store.get(uid, rid) or {}
                self.store.update(uid, rid, {"related_ids": list(dict.fromkeys([*(other.get("related_ids") or []), iid]))[-20:]})
            return out
        except Exception:
            log.exception("Couldn't relate %s to earlier saves", iid)
            return {}

    def _save_found(self, found: fallback.Found, base: str, tmp: Path, files: list) -> dict:
        """Store what the backup found. Every photo in a multi-photo post is kept and read."""
        def keep(link: str, name: str, limit: int, mime: str | None = None) -> tuple[str, str]:
            file = tmp / name
            got = fallback.fetch(link, file, limit)
            mime = mime or (got if got in ("image/jpeg", "image/png", "image/webp") else "image/jpeg")
            self.media.save(f"{base}/{name}", file, mime)
            return f"{base}/{name}", mime

        if found.video:
            path, mime = keep(found.video, "media", self.max_bytes, "video/mp4")
            files.append((tmp / "media", mime))
            saved = {"media_path": path, "media_type": mime}
            if found.images:
                saved["thumb_path"], _ = keep(found.images[0], "thumb", 10_000_000)
            return saved
        paths = []
        for n, link in enumerate(found.images):
            name = "media" if n == 0 else f"photo{n}"
            paths.append(keep(link, name, 20_000_000))
            files.append((tmp / name, paths[-1][1]))
        if not paths:
            return {}
        return {"media_path": paths[0][0], "media_type": paths[0][1], "thumb_path": paths[0][0],
                "extra_paths": [p for p, _ in paths[1:]]}
