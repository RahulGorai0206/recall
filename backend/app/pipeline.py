"""Turn one saved link into a searchable item."""
import tempfile
from pathlib import Path

from . import fallback
from .ai import AI, Analysis, Measured
from .links import youtube_id
from .media import Media
from .store import Store

CHUNK_CHARS = 900


def make_chunks(a: Analysis, caption: str) -> list[dict]:
    overview = [a.title, a.summary]
    if a.topics:
        overview.append("Topics: " + ", ".join(a.topics))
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

        chunks = make_chunks(a, caption)
        for c, v in zip(chunks, self.ai.embed_docs(a.title, [c["text"] for c in chunks])):
            c["embedding"] = v
        self.store.set_chunks(uid, item["id"], chunks)
        alive = self.store.update(uid, item["id"], updates | {
            "status": "ready", "error": None, "rereading": False, "title": a.title, "summary": a.summary,
            "topics": a.topics[:6], "language": a.language, "on_screen_text": a.on_screen_text,
            "description": a.description, "has_speech": a.has_speech,
            "scenes": [s.model_dump() for s in a.scenes], "segments": [s.model_dump() for s in a.segments]})
        if not alive:  # deleted while we were working
            self.store.delete(uid, item["id"])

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
