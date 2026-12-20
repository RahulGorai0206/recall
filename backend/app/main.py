"""HTTP API. In production the same image runs twice: a public "api" and a private "worker"."""
import hashlib
import logging
import re
import os
import time
from functools import lru_cache
from pathlib import Path
from typing import Annotated, Literal

from fastapi import BackgroundTasks, Depends, FastAPI, Header, HTTPException, Query, Request, Response
from fastapi.responses import JSONResponse
from google.genai.errors import APIError
from pydantic import BaseModel, Field

from . import fallback
from .ai import FakeAI, GeminiAI
from .config import Settings
from .links import canonical, item_id, source_of, youtube_id
from .media import GcsMedia, LocalMedia
from .pipeline import Pipeline
from .store import FirestoreStore, MemoryStore

log = logging.getLogger("recall")
MAX_ATTEMPTS = 5
MIME = r"^(video/(mp4|webm|quicktime|x-matroska|3gpp)|image/(jpeg|png|webp|heic|heif))$"


class NewItem(BaseModel):
    # A link, or empty for a photo or video shared straight from the phone (then file_sha256 names it).
    url: str = Field(default="", max_length=2000)
    file_sha256: str | None = Field(default=None, pattern=r"^[0-9a-f]{64}$")
    # "upload": the phone has the file. "link": the server should work from the link.
    mode: Literal["upload", "link"]
    content_type: str | None = Field(default=None, pattern=MIME)
    has_thumb: bool = False
    title: str = Field(default="", max_length=500)
    caption: str = Field(default="", max_length=20000)
    author: str = Field(default="", max_length=200)
    duration: int = Field(default=0, ge=0)


class Turn(BaseModel):
    role: Literal["user", "assistant"]
    text: str = Field(max_length=8000)


class Question(BaseModel):
    question: str = Field(min_length=1, max_length=2000)
    history: list[Turn] = Field(default=[], max_length=20)
    web: bool = False  # may Google Search be used for this question


CITE = re.compile(r" ?\[(\s*\d+(?:\s*[,;]\s*\d+)*\s*)\]")


def link_citations(text: str, used: list[int], refs: list[tuple[str, int]]) -> tuple[str, str, list[tuple[str, int]]]:
    """
    Turns the model's note numbers ("[3, 7]") into numbers of the saves they come from, in order of first mention,
    so the app can make each one a link. Returns the marked text ("⟦1,2⟧"), the plain text, and the saves.
    Numbers that point at no note are dropped, so nothing links to a save that wasn't supplied.
    """
    order: list[str] = []
    starts: dict[str, int] = {}

    def source_of(n: int) -> int | None:
        if not 1 <= n <= len(refs):
            return None
        iid, start = refs[n - 1]
        if iid not in starts:
            order.append(iid)
            starts[iid] = start
        return order.index(iid) + 1

    def mark(m: re.Match) -> str:
        nums = sorted({s for n in re.split(r"[,;]", m.group(1)) if (s := source_of(int(n)))})
        return f" ⟦{','.join(map(str, nums))}⟧" if nums else ""

    marked = CITE.sub(mark, text)
    for n in used:  # cited in "used" but not in the text: still a source, just without a link in the text
        source_of(n)
    plain = re.sub(r" ?⟦[\d,]+⟧", "", marked)
    return marked, plain, [(iid, starts[iid]) for iid in order]


SOURCE_NAMES = {"instagram": "Instagram", "youtube": "YouTube", "facebook": "Facebook", "device": "your phone"}


def create_app(cfg: Settings | None = None, ai=None, store=None, media=None) -> FastAPI:
    cfg = cfg or Settings()
    cfg.check()
    dev = cfg.mode == "dev"
    app = FastAPI(title="Recall", docs_url="/docs" if dev else None, redoc_url=None,
                  openapi_url="/openapi.json" if dev else None)
    max_bytes = cfg.max_upload_mb * 1024 * 1024
    if dev:
        store = store or MemoryStore()
        media = media or LocalMedia(Path(os.getenv("DEV_MEDIA", ".dev-media")), cfg.dev_url)
        ai = ai or (GeminiAI(cfg.gemini_key, cfg.model, cfg.embed_model) if cfg.gemini_key else FakeAI())
    else:
        store = store or FirestoreStore(cfg.project)
        media = media or GcsMedia(cfg.project, cfg.bucket, cfg.service_account)
        ai = ai or GeminiAI(cfg.gemini_key, cfg.model, cfg.embed_model)
    pipeline = Pipeline(store, media, ai, cfg.apify_token, max_bytes, cfg.max_video_seconds)
    app.state.store, app.state.media, app.state.ai = store, media, ai

    @app.exception_handler(APIError)
    def gemini_failed(request: Request, e: APIError):
        log.error("Gemini refused a request: %s %s", e.code, e.message)
        if "API key" in (e.message or ""):
            text = "The server's Gemini key isn't working. Check it in Secret Manager."
        elif e.code == 429:
            text = "Gemini's usage limit was reached. Try again in a little while."
        else:
            text = "Gemini couldn't answer just now. Try again."
        return JSONResponse({"detail": text}, status_code=503)

    @app.get("/health")
    def health():
        return {"ok": True}

    if dev or cfg.role == "worker":
        class Task(BaseModel):
            uid: str
            item_id: str

        # No token check here: in production this service is private, and Cloud Run
        # itself only lets the queue's service account in.
        @app.post("/tasks/process")
        def process(task: Task, x_cloudtasks_taskretrycount: Annotated[int, Header()] = 0):
            try:
                pipeline.run(task.uid, task.item_id)
            except Exception:
                log.exception("Processing %s failed", task.item_id)
                if x_cloudtasks_taskretrycount + 1 >= MAX_ATTEMPTS:
                    pipeline.give_up(task.uid, task.item_id, "Something went wrong while reading this. Try again.")
                    return {"ok": False}
                raise HTTPException(503, "Will retry")
            return {"ok": True}

    if not dev and cfg.role == "worker":
        return app

    # ---- Everything below is the public API. Every route depends on `user`. ----

    @lru_cache(maxsize=1)
    def firebase():
        import firebase_admin
        try:
            return firebase_admin.get_app()
        except ValueError:  # not created yet
            return firebase_admin.initialize_app(options={"projectId": cfg.project})

    def user(authorization: Annotated[str, Header()] = "") -> str:
        token = authorization.removeprefix("Bearer ").strip()
        if not token:
            raise HTTPException(401, "Please sign in")
        if dev:
            if os.getenv("DEV_DENY"):  # for trying the app's "no permission" screen
                raise HTTPException(403, "This account isn't allowed to use this app")
            return "dev-user"
        from firebase_admin import auth
        fb = firebase()  # outside the try, so a setup error isn't reported as a bad sign-in
        try:
            claims = auth.verify_id_token(token, app=fb)
        except auth.CertificateFetchError:
            raise HTTPException(503, "Sign-in check is unavailable, try again")
        except (ValueError, auth.InvalidIdTokenError, auth.UserDisabledError):
            raise HTTPException(401, "Please sign in again")
        if not claims.get("email_verified") or claims.get("email", "").lower() not in cfg.allowed_emails:
            raise HTTPException(403, "This account isn't allowed to use this app")
        return claims["uid"]

    User = Annotated[str, Depends(user)]

    def enqueue(uid: str, iid: str, background: BackgroundTasks) -> None:
        if dev:
            def work():
                try:
                    pipeline.run(uid, iid)
                except Exception:
                    log.exception("Processing failed")
                    pipeline.give_up(uid, iid, "Something went wrong while reading this. Try again.")
            background.add_task(work)
            return
        import json
        from google.cloud import tasks_v2
        from google.protobuf import duration_pb2
        tasks_v2.CloudTasksClient().create_task(parent=cfg.queue, task={
            "dispatch_deadline": duration_pb2.Duration(seconds=900),
            "http_request": {
                "http_method": "POST", "url": f"{cfg.worker_url}/tasks/process",
                "headers": {"Content-Type": "application/json"},
                "body": json.dumps({"uid": uid, "item_id": iid}).encode(),
                "oidc_token": {"service_account_email": cfg.tasks_invoker, "audience": cfg.worker_url}}})

    def public(item: dict) -> dict:
        return {"id": item["id"], "url": item["url"], "source": item["source"],
                "title": item.get("title") or "", "summary": item.get("summary") or "",
                "topics": item.get("topics") or [], "status": item["status"],
                "error": item.get("error"), "author": item.get("author") or "",
                "duration": item.get("duration") or 0, "media_type": item.get("media_type"),
                "media_uri": media.uri(item["media_path"]) if item.get("media_path") else None,
                "has_thumb": bool(item.get("thumb_path")), "thumb_url": item.get("thumb_url"),
                "created_at": item["created_at"], "subject": item.get("subject") or "",
                "collections": item.get("collections") or []}

    def load(uid: str, iid: str) -> dict:
        item = store.get(uid, iid)
        if not item:
            raise HTTPException(404, "Item not found")
        return item

    @app.post("/v1/items")
    def add(body: NewItem, uid: User, background: BackgroundTasks):
        if body.file_sha256:
            # A file from the phone: no link, and the same file shared twice is the same item.
            if body.mode != "upload" or body.url:
                raise HTTPException(422, "A shared file is uploaded, without a link")
            url, iid = "", hashlib.sha256(f"file:{body.file_sha256}".encode()).hexdigest()[:24]
        else:
            try:
                url = canonical(body.url)
            except ValueError as e:
                raise HTTPException(422, str(e))
            iid = item_id(url)
        if body.mode == "upload" and not body.content_type:
            raise HTTPException(422, "content_type is required for uploads")
        if fallback.too_long(body.duration, cfg.max_video_seconds):  # refused before any upload link exists
            raise HTTPException(422, str(fallback.TooLong(cfg.max_video_seconds)))
        old = store.get(uid, iid)
        if old and old["status"] in ("ready", "queued", "processing", "rereading"):
            return {"item": public(old), "duplicate": True}
        base = f"users/{uid}/{iid}"
        upload = body.mode == "upload"
        vid = youtube_id(url)
        item = {"id": iid, "url": url, "source": source_of(url) if url else "device", "title": body.title,
                "caption": body.caption, "author": body.author, "duration": body.duration,
                "status": "waiting_upload" if upload else "queued", "error": None,
                "media_path": f"{base}/media" if upload else None, "media_type": body.content_type,
                "thumb_path": f"{base}/thumb" if upload and body.has_thumb else None,
                "thumb_url": f"https://i.ytimg.com/vi/{vid}/hqdefault.jpg" if vid else None,
                "created_at": old["created_at"] if old else time.time()}
        store.put(uid, item)
        out = {"item": public(item), "duplicate": False}
        if upload:
            out["upload"] = media.upload_link(item["media_path"], body.content_type, max_bytes)
            if body.has_thumb:
                out["thumb_upload"] = media.upload_link(item["thumb_path"], "image/jpeg", 2_000_000)
        else:
            enqueue(uid, iid, background)
        return out

    @app.post("/v1/items/{iid}/uploaded")
    def uploaded(iid: str, uid: User, background: BackgroundTasks):
        item = load(uid, iid)
        if item["status"] == "waiting_upload":
            if not media.size(item["media_path"]):
                raise HTTPException(409, "The upload hasn't arrived")
            store.update(uid, iid, {"status": "queued"})
            enqueue(uid, iid, background)
            item["status"] = "queued"
        return {"item": public(item)}

    @app.post("/v1/items/{iid}/reread")
    def reread(iid: str, uid: User, background: BackgroundTasks):
        """Analyse a saved item again, for example to add the detailed descriptions to older items."""
        item = load(uid, iid)
        if item["status"] in ("queued", "processing", "rereading"):
            return {"item": public(item)}
        if item["status"] != "ready":
            raise HTTPException(409, "Only saved items can be read again")
        store.update(uid, iid, {"status": "rereading"})
        enqueue(uid, iid, background)
        item["status"] = "rereading"
        return {"item": public(item)}

    @app.post("/v1/items/reread-all")
    def reread_all(uid: User, background: BackgroundTasks):
        """Reads every saved item again, so older ones get subjects, places, collections and links."""
        count = 0
        for item in store.list_items(uid, 500, None):
            if item["status"] == "ready":
                store.update(uid, item["id"], {"status": "rereading"})
                enqueue(uid, item["id"], background)
                count += 1
        return {"count": count}

    @app.get("/v1/items")
    def items(uid: User, limit: Annotated[int, Query(ge=1, le=100)] = 50, before: float | None = None):
        return {"items": [public(i) for i in store.list_items(uid, limit, before)]}

    @app.get("/v1/items/{iid}")
    def detail(iid: str, uid: User):
        item = load(uid, iid)
        has_media = item.get("media_path") and item["status"] != "waiting_upload"
        return {"item": public(item), "segments": item.get("segments") or [],
                "description": item.get("description") or "", "scenes": item.get("scenes") or [],
                "has_speech": item.get("has_speech", True),
                "on_screen_text": item.get("on_screen_text") or [], "caption": item.get("caption") or "",
                "media_url": media.view_link(item["media_path"]) if has_media else None,
                "photo_urls": [media.view_link(p) for p in item.get("extra_paths", [])],
                "places": item.get("places") or [], "relation": item.get("relation") or "",
                "subject": item.get("subject") or "", "collections": item.get("collections") or [],
                "related": [public(r) for r in (store.get(uid, rid) for rid in (item.get("related_ids") or [])[:8])
                            if r and r.get("status") == "ready"]}

    @app.get("/v1/items/{iid}/thumb")
    def thumb(iid: str, uid: User):
        item = load(uid, iid)
        if not item.get("thumb_path") or not media.size(item["thumb_path"]):
            raise HTTPException(404, "No thumbnail")
        return Response(media.read(item["thumb_path"]), media_type="image/jpeg",
                        headers={"Cache-Control": "private, max-age=2592000"})

    @app.delete("/v1/items/{iid}", status_code=204)
    def remove(iid: str, uid: User):
        item = load(uid, iid)
        for path in {item.get("media_path"), item.get("thumb_path"), *item.get("extra_paths", [])} - {None}:
            media.delete(path)
        store.delete(uid, iid)

    @app.post("/v1/chat")
    def chat(body: Question, uid: User):
        plan = ai.plan(body.question, [h.model_dump() for h in body.history])
        question = plan.question or body.question
        # Search with every query the plan made, not just one, so related saves aren't missed.
        hits: dict[tuple, dict] = {}
        broad = plan.broad or plan.wants_all
        for q in ([question] + plan.queries)[:7 if broad else 5]:
            for h in store.search(uid, ai.embed_query(q), 20 if broad else 15):
                hits.setdefault((h["item_id"], h["start"], h["text"][:80]), h)
        items: dict[str, dict] = {}
        for iid in dict.fromkeys(h["item_id"] for h in hits.values()):
            if (it := store.get(uid, iid)) and it.get("status") == "ready":
                items[iid] = it
        notes: list[str] = []
        refs: list[tuple[str, int]] = []
        for h in hits.values():
            if h["item_id"] in items:
                notes.append(f"From \"{items[h['item_id']]['title']}\" at {h['start']}s\n{h['text']}")
                refs.append((h["item_id"], h["start"]))
        # Go wider than the closest matches: other saves in the same collections, or every save for
        # "list all" and planning questions, as one line each.
        wanted = {c for it in items.values() for c in (it.get("collections") or [])}
        if broad or wanted:
            for it in store.list_items(uid, 400, None):
                if it["status"] != "ready" or it["id"] in items and not broad:
                    continue
                if broad or wanted & set(it.get("collections") or []):
                    items.setdefault(it["id"], it)
                    places = "; ".join(p["name"] for p in it.get("places") or [])
                    notes.append(f"Saved item \"{it['title']}\" ({SOURCE_NAMES.get(it['source'], 'web')}): "
                                 f"{it.get('subject') or ''}. {it.get('summary') or ''}"
                                 + (f" Places: {places}." if places else "")
                                 + (f" Collections: {', '.join(it.get('collections') or [])}." if it.get("collections") else ""))
                    refs.append((it["id"], 0))
        web = ai.web(question, plan.language) if body.web and plan.needs_web else None
        if not notes:
            return {"found": False, "answer": "I couldn't find that in your saved items.", "sources": [], "web": web}
        a = ai.answer(question, notes[:300], plan.language, deep=broad)
        marked, plain, cited = link_citations(a.answer, a.used, refs[:300]) if a.found else (a.answer, a.answer, [])
        if a.found and not cited:  # an answer with no source isn't from the saved items
            return {"found": False, "answer": "I couldn't find that in your saved items.", "sources": [], "web": web}
        sources = [{"item": public(items[iid]), "start": start} for iid, start in cited]
        # "answer" stays plain for older app versions; "answer_marked" has ⟦1,2⟧ where the app shows links.
        return {"found": a.found, "answer": plain, "answer_marked": marked, "sources": sources, "web": web}

    if dev:
        from fastapi.responses import FileResponse

        if slow := float(os.getenv("DEV_SLOW", "0")):  # pretend to be a Cloud Run service waking up
            @app.middleware("http")
            async def wake_slowly(request: Request, call_next):
                if request.url.path.startswith("/v1/"):
                    import asyncio
                    await asyncio.sleep(slow)
                return await call_next(request)

        @app.put("/dev/media/{path:path}")
        async def dev_put(path: str, request: Request):
            f = media.file(path)
            f.parent.mkdir(parents=True, exist_ok=True)
            with f.open("wb") as out:
                async for block in request.stream():
                    out.write(block)
            return {}

        @app.get("/dev/media/{path:path}")
        def dev_get(path: str):
            f = media.file(path)
            if not f.exists():
                raise HTTPException(404)
            return FileResponse(f, media_type="video/mp4" if path.endswith("media") else "image/jpeg")
    return app
