import time

import pytest
from fastapi.testclient import TestClient

from app import fallback
from app.ai import Analysis, FakeAI, Segment
from app.config import Settings
from app.links import canonical, item_id, source_of
from app.main import create_app
from app.media import LocalMedia
from app.pipeline import CHUNK_CHARS, make_chunks
from app.store import MemoryStore

H = {"Authorization": "Bearer dev"}
REEL = "https://www.instagram.com/reel/ABC123/?igsh=xyz"


@pytest.fixture
def client(tmp_path):
    media = LocalMedia(tmp_path, "http://testserver")
    return TestClient(create_app(Settings(mode="dev"), media=media))


def save(client, url=REEL, caption="Paneer tikka needs 200g paneer and yogurt", **kw):
    body = {"url": url, "mode": "upload", "content_type": "video/mp4", "caption": caption} | kw
    r = client.post("/v1/items", json=body, headers=H).json()
    up = r["upload"]
    assert client.put(up["url"], content=b"video", headers=up["headers"]).status_code == 200
    assert client.post(f"/v1/items/{r['item']['id']}/uploaded", headers=H).status_code == 200
    return r["item"]["id"]


def test_same_content_gets_one_id():
    same = ["https://youtu.be/dQw4w9WgXcQ?si=abc", "https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=4",
            "https://youtube.com/shorts/dQw4w9WgXcQ"]
    assert len({item_id(u) for u in same}) == 1
    assert item_id(REEL) == item_id("https://instagram.com/someone/reel/ABC123")
    assert canonical("https://www.facebook.com/watch/?v=12&mibextid=z") == "https://www.facebook.com/watch/?v=12"


def test_source_is_not_fooled_by_lookalike_hosts():
    assert source_of("https://evilinstagram.com/reel/1") == "web"
    assert source_of("https://instagram.com.evil.com/reel/1") == "web"


@pytest.mark.parametrize("bad", ["file:///etc/passwd", "hello", "javascript:alert(1)"])
def test_rejects_non_links(client, bad):
    assert client.post("/v1/items", json={"url": bad, "mode": "link"}, headers=H).status_code == 422


def test_every_public_route_needs_sign_in(client):
    for method, path in [("get", "/v1/items"), ("get", "/v1/items/x"), ("get", "/v1/items/x/thumb"),
                         ("delete", "/v1/items/x"), ("post", "/v1/items/x/uploaded")]:
        assert getattr(client, method)(path).status_code == 401, path
    assert client.post("/v1/chat", json={"question": "hi"}).status_code == 401
    assert client.post("/v1/items", json={"url": REEL, "mode": "link"}).status_code == 401


def test_upload_then_ask(client):
    iid = save(client)
    d = client.get(f"/v1/items/{iid}", headers=H).json()
    assert d["item"]["status"] == "ready" and d["segments"]
    assert client.get(d["media_url"]).content == b"video"
    r = client.post("/v1/chat", json={"question": "how much paneer?"}, headers=H).json()
    assert r["found"] and r["sources"][0]["item"]["id"] == iid
    assert r["sources"][0]["item"]["url"].startswith("https://www.instagram.com/")
    assert r["sources"][0]["item"]["media_uri"]


def test_unknown_question_is_not_answered(client):
    save(client)
    r = client.post("/v1/chat", json={"question": "quantum entanglement"}, headers=H).json()
    assert not r["found"] and r["sources"] == []


def test_answer_without_valid_source_is_refused(tmp_path):
    class Liar(FakeAI):
        def answer(self, q, notes, language, deep=False):
            a = super().answer(q, notes, language, deep)
            a.found, a.answer, a.used = True, "Made up", [99]
            return a
    c = TestClient(create_app(Settings(mode="dev"), ai=Liar(), media=LocalMedia(tmp_path, "http://testserver")))
    save(c)
    r = c.post("/v1/chat", json={"question": "paneer"}, headers=H).json()
    assert not r["found"] and "Made up" not in r["answer"]


def test_sharing_twice_is_a_duplicate(client):
    iid = save(client)
    r = client.post("/v1/items", json={"url": REEL, "mode": "link"}, headers=H).json()
    assert r["duplicate"] and r["item"]["id"] == iid and "upload" not in r
    assert len(client.get("/v1/items", headers=H).json()["items"]) == 1


def test_uploaded_before_file_arrives(client):
    r = client.post("/v1/items", json={"url": REEL, "mode": "upload", "content_type": "video/mp4"}, headers=H).json()
    assert client.post(f"/v1/items/{r['item']['id']}/uploaded", headers=H).status_code == 409


def test_delete_removes_it_from_search(client):
    iid = save(client)
    assert client.delete(f"/v1/items/{iid}", headers=H).status_code == 204
    assert client.get(f"/v1/items/{iid}", headers=H).status_code == 404
    assert not client.post("/v1/chat", json={"question": "paneer"}, headers=H).json()["found"]


def test_link_without_backup_fails_clearly_then_can_be_retried(client):
    r = client.post("/v1/items", json={"url": REEL, "mode": "link"}, headers=H).json()
    item = client.get(f"/v1/items/{r['item']['id']}", headers=H).json()["item"]
    assert item["status"] == "failed" and "backup" in item["error"]
    save(client)


def test_backup_downloader(tmp_path, monkeypatch):
    row = {"caption": "Goa beach guide", "ownerUsername": "traveller",
           "videoUrl": "https://scontent.cdninstagram.com/v/a.mp4?x=1",
           "displayUrl": "https://scontent.cdninstagram.com/v/a.jpg"}
    monkeypatch.setattr(fallback, "lookup", lambda *a: fallback.parse(row))
    monkeypatch.setattr(fallback, "fetch", lambda url, dest, n: (dest.write_bytes(b"x"), "image/jpeg")[1])
    c = TestClient(create_app(Settings(mode="dev"), media=LocalMedia(tmp_path, "http://testserver")))
    r = c.post("/v1/items", json={"url": REEL, "mode": "link"}, headers=H).json()
    item = c.get(f"/v1/items/{r['item']['id']}", headers=H).json()["item"]
    assert (item["status"], item["author"], item["media_type"]) == ("ready", "traveller", "video/mp4")
    assert c.get(f"/v1/items/{item['id']}/thumb", headers=H).status_code == 200


def test_every_photo_in_a_post_is_read_and_deleted(tmp_path, monkeypatch):
    cdn = "https://scontent.cdninstagram.com/v/"
    row = {"caption": "Menu", "ownerProfilePicUrl": cdn + "me.jpg", "images": [cdn + f"{i}.jpg" for i in range(3)]}
    monkeypatch.setattr(fallback, "lookup", lambda *a: fallback.parse(row))
    monkeypatch.setattr(fallback, "fetch", lambda url, dest, n: (dest.write_bytes(b"x"), "image/jpeg")[1])
    seen = []

    class Watching(FakeAI):
        def analyse(self, *, files, youtube, caption):
            seen.extend(files)
            return super().analyse(files=files, youtube=youtube, caption=caption)
    c = TestClient(create_app(Settings(mode="dev"), ai=Watching(), media=LocalMedia(tmp_path, "http://testserver")))
    iid = c.post("/v1/items", json={"url": REEL, "mode": "link"}, headers=H).json()["item"]["id"]
    assert len(seen) == 3 and len(c.get(f"/v1/items/{iid}", headers=H).json()["photo_urls"]) == 2
    c.delete(f"/v1/items/{iid}", headers=H)
    assert not [f for f in tmp_path.rglob("*") if f.is_file()]


def test_backup_only_trusts_platform_servers():
    assert fallback.is_cdn("https://video.xx.fbcdn.net/a.mp4")
    for bad in ["http://video.fbcdn.net/a.mp4", "https://fbcdn.net.evil.com/a.mp4",
                "https://169.254.169.254/", "https://evilfbcdn.net/a.mp4", None]:
        assert not fallback.is_cdn(bad)


def test_chunks_keep_every_word_and_start_times():
    a = Analysis(title="T", summary="S", description="D", language="en", has_speech=True, topics=[],
                 scenes=[], on_screen_text=["MENU"],
                 segments=[Segment(start=i * 5, text=f"line{i} " + "x" * 200) for i in range(20)])
    chunks = make_chunks(a, "y" * 2000)
    text = " ".join(c["text"] for c in chunks)
    assert all(f"line{i} " in text for i in range(20)) and text.count("y") == 2000
    assert all(len(c["text"]) <= CHUNK_CHARS + 20 for c in chunks)
    starts = [c["start"] for c in chunks if c["text"].startswith("Said: line")]
    assert starts == sorted(starts) and starts[1] > 0


def test_temporary_failure_retries_then_gives_up(tmp_path):
    class Down(FakeAI):
        def analyse(self, **kw):
            raise RuntimeError("down")
    store = MemoryStore()
    c = TestClient(create_app(Settings(mode="dev"), ai=Down(), store=store, media=LocalMedia(tmp_path, "http://t")))
    store.put("u", {"id": "a", "url": "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "source": "youtube",
                    "status": "queued", "created_at": time.time()})
    body = {"uid": "u", "item_id": "a"}
    assert c.post("/tasks/process", json=body).status_code == 503
    assert c.post("/tasks/process", json=body, headers={"X-CloudTasks-TaskRetryCount": "4"}).status_code == 200
    assert store.get("u", "a")["status"] == "failed"


def prod(role):
    return Settings(mode="prod", role=role, project="p", bucket="b", service_account="s@x", queue="q",
                    worker_url="https://w", tasks_invoker="t@x", gemini_key="k",
                    allowed_emails=frozenset({"me@example.com"}))


def test_prod_services_expose_only_their_own_routes(tmp_path):
    def paths(role):
        app = create_app(prod(role), ai=FakeAI(), store=MemoryStore(), media=LocalMedia(tmp_path, ""))
        return set(TestClient(app).app.openapi()["paths"])
    assert paths("worker") == {"/health", "/tasks/process"}
    assert "/tasks/process" not in paths("api") and not any("/dev/" in p for p in paths("api"))


@pytest.mark.parametrize("claims,code", [
    ({"uid": "1", "email": "Me@example.com", "email_verified": True}, 200),
    ({"uid": "1", "email": "me@example.com", "email_verified": False}, 403),
    ({"uid": "2", "email": "stranger@example.com", "email_verified": True}, 403)])
def test_only_allowed_accounts_get_in(tmp_path, monkeypatch, claims, code):
    from firebase_admin import auth
    monkeypatch.setattr(auth, "verify_id_token", lambda t, app: claims)
    c = TestClient(create_app(prod("api"), ai=FakeAI(), store=MemoryStore(), media=LocalMedia(tmp_path, "")))
    assert c.get("/v1/items", headers=H).status_code == code


def test_forged_token_is_rejected(tmp_path):
    c = TestClient(create_app(prod("api"), ai=FakeAI(), store=MemoryStore(), media=LocalMedia(tmp_path, "")))
    assert c.get("/v1/items", headers=H).status_code == 401


@pytest.mark.parametrize("code,message,expect", [(400, "API key not valid.", "key isn't working"), (429, "Quota", "usage limit")])
def test_gemini_problems_are_explained_in_chat(tmp_path, code, message, expect):
    from google.genai.errors import ClientError

    class Refused(FakeAI):
        def embed_query(self, text):
            raise ClientError(code, {"error": {"code": code, "message": message, "status": "X"}})
    c = TestClient(create_app(Settings(mode="dev"), ai=Refused(), media=LocalMedia(tmp_path, "http://t")))
    r = c.post("/v1/chat", json={"question": "hi"}, headers=H)
    assert r.status_code == 503 and expect in r.json()["detail"]


def test_pasted_key_is_trimmed(monkeypatch):
    monkeypatch.setenv("GEMINI_API_KEY", "abc\n")
    assert Settings().gemini_key == "abc"


def test_forgotten_key_stops_startup():
    import dataclasses
    for field in ("gemini_key", "apify_token"):
        with pytest.raises(RuntimeError, match="never provided"):
            dataclasses.replace(prod("worker"), **{field: "KEY_NOT_PROVIDED"}).check()


def test_dev_mode_refuses_to_run_on_cloud_run(monkeypatch):
    monkeypatch.setenv("K_SERVICE", "api")
    with pytest.raises(RuntimeError):
        create_app(Settings(mode="dev"))


def silent(scenes):
    from app.ai import Scene
    return Analysis(title="Folding a fitted sheet", summary="How to fold a fitted sheet.", language="none",
                    description="Hands fold a white fitted sheet on a bed, in silence with soft music.",
                    has_speech=False, topics=["home"], segments=[], on_screen_text=["Step 1"],
                    scenes=[Scene(start=s, end=s + 4, description=d) for s, d in scenes])


def test_silent_video_is_searchable_by_what_is_shown(tmp_path):
    class Silent(FakeAI):
        def analyse(self, **kw):
            return silent([(0, "Hands tuck the four elastic corners into each other"), (6, "The sheet is folded into a neat square")])
    c = TestClient(create_app(Settings(mode="dev"), ai=Silent(), media=LocalMedia(tmp_path, "http://t")))
    iid = save(c)
    d = c.get(f"/v1/items/{iid}", headers=H).json()
    assert not d["has_speech"] and len(d["scenes"]) == 2 and d["description"].startswith("Hands fold")
    r = c.post("/v1/chat", json={"question": "how are the elastic corners tucked"}, headers=H).json()
    assert r["found"] and r["sources"][0]["start"] == 0
    r = c.post("/v1/chat", json={"question": "neat square sheet folded"}, headers=H).json()
    assert r["found"] and r["sources"][0]["start"] == 6


def test_reread_adds_descriptions_and_keeps_the_item_if_it_fails(tmp_path):
    class Flaky(FakeAI):
        works = True
        def analyse(self, **kw):
            if not Flaky.works:
                raise RuntimeError("down")
            return silent([(0, "A blue kettle boils")])
    c = TestClient(create_app(Settings(mode="dev"), ai=Flaky(), media=LocalMedia(tmp_path, "http://t")))
    iid = save(c)
    assert c.post(f"/v1/items/{iid}/reread", headers=H).json()["item"]["status"] == "rereading"
    assert c.get(f"/v1/items/{iid}", headers=H).json()["scenes"][0]["description"] == "A blue kettle boils"
    Flaky.works = False
    c.post(f"/v1/items/{iid}/reread", headers=H)
    item = c.get(f"/v1/items/{iid}", headers=H).json()["item"]
    assert item["status"] == "ready" and item["title"] == "Folding a fitted sheet" and "again" in item["error"]
    assert c.post("/v1/chat", json={"question": "blue kettle boils"}, headers=H).json()["found"]


# ---- The 2:30 limit -------------------------------------------------------------------------------

def clip(tmp_path, seconds):
    """A real, tiny MP4 of the given length (needs ffmpeg)."""
    import shutil
    import subprocess
    if not shutil.which("ffmpeg"):
        pytest.skip("ffmpeg isn't installed")
    out = tmp_path / f"clip{seconds}.mp4"
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "color=c=black:s=16x16:r=1",
                    "-t", str(seconds), "-c:v", "libx264", "-pix_fmt", "yuv420p", str(out)], check=True)
    return out.read_bytes()


def upload(c, data, claimed=0, url=REEL):
    r = c.post("/v1/items", json={"url": url, "mode": "upload", "content_type": "video/mp4", "duration": claimed},
               headers=H).json()
    up = r["upload"]
    c.put(up["url"], content=data, headers=up["headers"])
    c.post(f"/v1/items/{r['item']['id']}/uploaded", headers=H)
    return c.get(f"/v1/items/{r['item']['id']}", headers=H).json()


def test_long_video_is_refused_before_any_upload(client):
    r = client.post("/v1/items", json={"url": REEL, "mode": "upload", "content_type": "video/mp4", "duration": 151},
                    headers=H)
    assert r.status_code == 422 and "2:30" in r.json()["detail"]
    assert client.get("/v1/items", headers=H).json()["items"] == []


def test_limit_rounds_to_the_second():
    assert [fallback.too_long(s, 150) for s in (0, None, 149, 150, 150.4, 150.6, 151)] == \
        [False, False, False, False, False, True, True]


def test_video_up_to_the_limit_is_saved(client, tmp_path):
    assert upload(client, clip(tmp_path, 149), claimed=149)["item"]["status"] == "ready"


def test_long_file_is_caught_and_deleted_even_if_the_app_says_otherwise(tmp_path):
    media_dir = tmp_path / "media"
    c = TestClient(create_app(Settings(mode="dev"), media=LocalMedia(media_dir, "http://testserver")))
    d = upload(c, clip(tmp_path, 200), claimed=20)
    assert d["item"]["status"] == "failed" and "2:30" in d["item"]["error"]
    assert d["media_url"] is None and not [f for f in media_dir.rglob("*") if f.is_file()]
    assert not c.post("/v1/chat", json={"question": "paneer"}, headers=H).json()["found"]


def test_long_backup_download_is_refused_before_downloading(tmp_path, monkeypatch):
    row = {"caption": "Long tour", "videoUrl": "https://scontent.cdninstagram.com/v/a.mp4", "videoDuration": 300.5}
    fetched = []
    monkeypatch.setattr(fallback, "lookup", lambda *a: fallback.parse(row))
    monkeypatch.setattr(fallback, "fetch", lambda url, dest, n: fetched.append(url))
    c = TestClient(create_app(Settings(mode="dev"), media=LocalMedia(tmp_path, "http://testserver")))
    iid = c.post("/v1/items", json={"url": REEL, "mode": "link"}, headers=H).json()["item"]["id"]
    item = c.get(f"/v1/items/{iid}", headers=H).json()["item"]
    assert item["status"] == "failed" and "2:30" in item["error"] and fetched == []


def test_long_youtube_video_measured_by_gemini_is_not_indexed(tmp_path):
    from app.ai import Measured

    class Measuring(FakeAI):
        def analyse(self, **kw):
            return Measured(analysis=super().analyse(**kw), seconds=600)
    c = TestClient(create_app(Settings(mode="dev"), ai=Measuring(), media=LocalMedia(tmp_path, "http://t")))
    r = c.post("/v1/items", json={"url": "https://youtu.be/dQw4w9WgXcQ", "mode": "link", "caption": "paneer"}, headers=H)
    item = c.get(f"/v1/items/{r.json()['item']['id']}", headers=H).json()["item"]
    assert item["status"] == "failed" and "2:30" in item["error"]
    assert not c.post("/v1/chat", json={"question": "paneer"}, headers=H).json()["found"]


def test_rereading_an_older_long_video_keeps_it(tmp_path):
    store = MemoryStore()
    media = LocalMedia(tmp_path, "http://t")
    c = TestClient(create_app(Settings(mode="dev"), store=store, media=media))
    iid = upload(c, clip(tmp_path, 149), claimed=149)["item"]["id"]
    media.file(f"users/dev-user/{iid}/media").write_bytes(clip(tmp_path, 200))  # as if saved before the limit
    c.post(f"/v1/items/{iid}/reread", headers=H)
    d = c.get(f"/v1/items/{iid}", headers=H).json()
    assert d["item"]["status"] == "ready" and "2:30" in d["item"]["error"] and d["media_url"]


# ---- Photos and videos shared straight from the phone ------------------------------------------------

def share_file(c, data, mime, sha):
    r = c.post("/v1/items", json={"mode": "upload", "content_type": mime, "file_sha256": sha,
                                  "title": "IMG_2041"}, headers=H).json()
    if "upload" in r:
        c.put(r["upload"]["url"], content=data, headers=r["upload"]["headers"])
        c.post(f"/v1/items/{r['item']['id']}/uploaded", headers=H)
    return r


def test_photo_from_the_phone_is_saved_without_a_link(client):
    r = share_file(client, b"jpeg bytes", "image/jpeg", "a" * 64)
    d = client.get(f"/v1/items/{r['item']['id']}", headers=H).json()
    assert d["item"]["status"] == "ready" and d["item"]["source"] == "device" and d["item"]["url"] == ""
    assert d["media_url"] and d["item"]["media_type"] == "image/jpeg"


def test_same_file_shared_twice_is_one_item(client):
    first = share_file(client, b"video", "video/mp4", "b" * 64)
    again = share_file(client, b"video", "video/mp4", "b" * 64)
    assert again["duplicate"] and again["item"]["id"] == first["item"]["id"]
    assert share_file(client, b"other", "video/mp4", "c" * 64)["item"]["id"] != first["item"]["id"]


def test_shared_long_video_is_refused_before_upload(client):
    r = client.post("/v1/items", json={"mode": "upload", "content_type": "video/mp4", "file_sha256": "d" * 64,
                                       "duration": 400}, headers=H)
    assert r.status_code == 422 and "2:30" in r.json()["detail"]


@pytest.mark.parametrize("body", [
    {"mode": "link", "file_sha256": "e" * 64},
    {"mode": "upload", "content_type": "video/mp4", "file_sha256": "e" * 64, "url": "https://x.com/a"},
    {"mode": "upload", "content_type": "video/mp4", "file_sha256": "NOT-A-HASH"},
    {"mode": "upload", "content_type": "application/pdf", "file_sha256": "e" * 64},
    {"mode": "upload", "content_type": "video/mp4"}])
def test_bad_file_shares_are_refused(client, body):
    assert client.post("/v1/items", json=body, headers=H).status_code == 422


def test_heic_photos_are_accepted(client):
    assert "upload" in share_file(client, b"heic", "image/heic", "f" * 64)


def test_shared_video_is_held_to_the_same_limits_as_reels(tmp_path):
    media_dir = tmp_path / "media"
    c = TestClient(create_app(Settings(mode="dev"), media=LocalMedia(media_dir, "http://testserver")))
    # Says it's short, but the file is 200 s: caught from the file itself and deleted, like a reel.
    r = c.post("/v1/items", json={"mode": "upload", "content_type": "video/mp4", "file_sha256": "1" * 64,
                                  "duration": 20}, headers=H).json()
    c.put(r["upload"]["url"], content=clip(tmp_path, 200), headers=r["upload"]["headers"])
    c.post(f"/v1/items/{r['item']['id']}/uploaded", headers=H)
    item = c.get(f"/v1/items/{r['item']['id']}", headers=H).json()["item"]
    assert item["status"] == "failed" and "2:30" in item["error"]
    assert not [f for f in media_dir.rglob("*") if f.is_file()]



# ---- Subjects, relations, deeper chat, Google Search ---------------------------------------------------

def place_ai(places):
    """Answers as Gemini would for a save about the given places (name, lat, lon)."""
    from app.ai import Place

    class PlaceAI(FakeAI):
        def analyse(self, *, files, youtube, caption, **kw):
            a = super().analyse(files=files, youtube=youtube, caption=caption)
            name = places[caption]
            return a.model_copy(update={"title": f"{name} trek", "subject": f"{name} trek", "kind": "place",
                                        "summary": f"A fort trek to {name} near Pune.",
                                        "places": [Place(name=name, region="Maharashtra", country="India")]})
    return PlaceAI()


FORTS = {"sinhgad fort trek": "Sinhgad Fort", "rajgad fort trek": "Rajgad Fort", "kenjalgad fort trek": "Kenjalgad Fort"}


def test_new_save_is_grouped_and_linked_with_similar_ones(tmp_path):
    c = TestClient(create_app(Settings(mode="dev"), ai=place_ai(FORTS), media=LocalMedia(tmp_path, "http://t")))
    first = save(c, url="https://www.instagram.com/reel/AAA/", caption="sinhgad fort trek")
    second = save(c, url="https://www.instagram.com/reel/BBB/", caption="rajgad fort trek")
    d = c.get(f"/v1/items/{second}", headers=H).json()
    assert [r["id"] for r in d["related"]] == [first] and d["relation"]
    assert d["item"]["collections"] == d["collections"] and d["places"][0]["name"] == "Rajgad Fort"
    back = c.get(f"/v1/items/{first}", headers=H).json()
    assert [r["id"] for r in back["related"]] == [second]  # linked both ways
    assert back["item"]["collections"] == d["item"]["collections"]  # the same collection, reused


def test_list_questions_include_every_matching_save(tmp_path, monkeypatch):
    store = MemoryStore()
    c = TestClient(create_app(Settings(mode="dev"), ai=place_ai(FORTS), store=store, media=LocalMedia(tmp_path, "http://t")))
    for n, cap in enumerate(FORTS):
        save(c, url=f"https://www.instagram.com/reel/F{n}/", caption=cap)
    real = store.search
    monkeypatch.setattr(store, "search", lambda uid, v, k: real(uid, v, k)[:1])  # the search alone finds only one
    r = c.post("/v1/chat", json={"question": "list all fort treks"}, headers=H).json()
    assert r["found"] and len(r["sources"]) == 3


def test_follow_up_becomes_a_full_question(tmp_path):
    c = TestClient(create_app(Settings(mode="dev"), ai=place_ai(FORTS), media=LocalMedia(tmp_path, "http://t")))
    for n, cap in enumerate(FORTS):
        save(c, url=f"https://www.instagram.com/reel/G{n}/", caption=cap)
    history = [{"role": "user", "text": "fort treks"}, {"role": "assistant", "text": "- Sinhgad Fort trek"}]
    r = c.post("/v1/chat", json={"question": "That's not all I have saved", "history": history}, headers=H).json()
    assert r["found"] and len(r["sources"]) == 3


def test_google_search_answer_is_shown_but_never_stored(tmp_path):
    seen = []

    class WebAI(FakeAI):
        def web(self, question, language):
            seen.append(question)
            return {"text": "About 90 km.", "suggestions_html": "<div>chips</div>", "sources": []}
    store = MemoryStore()
    c = TestClient(create_app(Settings(mode="dev"), ai=WebAI(), store=store, media=LocalMedia(tmp_path, "http://t")))
    save(c)
    before = (dict(store.items), {k: list(v) for k, v in store.chunks.items()}, dict(store.profiles))
    off = c.post("/v1/chat", json={"question": "how far is paneer"}, headers=H).json()
    assert off["web"] is None and not seen  # only when the app allows it
    on = c.post("/v1/chat", json={"question": "how far is paneer", "web": True}, headers=H).json()
    assert on["web"]["suggestions_html"] and seen
    assert (dict(store.items), {k: list(v) for k, v in store.chunks.items()}, dict(store.profiles)) == before


def test_reread_all_queues_every_saved_item(client):
    save(client, url="https://www.instagram.com/reel/R1/")
    save(client, url="https://www.instagram.com/reel/R2/")
    assert client.post("/v1/items/reread-all", headers=H).json()["count"] == 2



# ---- Linked citations and broad questions ----------------------------------------------------------------

def test_citations_become_numbered_links_to_saves():
    from app.main import link_citations
    refs = [("goa", 0), ("konkan", 12), ("goa", 30), ("fort", 0)]
    marked, plain, saves = link_citations("Beaches [3, 1]. Bike route [2]. Made up [9]. Forts [4; 2].", [], refs)
    assert saves == [("goa", 30), ("konkan", 12), ("fort", 0)]  # in order of first mention, repeats merged
    assert marked == "Beaches ⟦1⟧. Bike route ⟦2⟧. Made up. Forts ⟦2,3⟧."
    assert plain == "Beaches. Bike route. Made up. Forts."
    assert link_citations("No citations.", [4], refs)[2] == [("fort", 0)]  # "used" still counts as a source


KONKAN = {"ratnagiri beaches konkan": "Ratnagiri", "harihareshwar bike konkan": "Harihareshwar",
          "ganpatipule temple konkan": "Ganpatipule", "kashid beach konkan": "Kashid"}


def test_planning_question_draws_on_every_related_save(tmp_path, monkeypatch):
    store = MemoryStore()
    c = TestClient(create_app(Settings(mode="dev"), ai=place_ai(KONKAN), store=store, media=LocalMedia(tmp_path, "http://t")))
    for n, cap in enumerate(KONKAN):
        save(c, url=f"https://www.instagram.com/reel/K{n}/", caption=cap)
    real = store.search
    monkeypatch.setattr(store, "search", lambda uid, v, k: real(uid, v, k)[:1])  # search alone finds just one
    r = c.post("/v1/chat", json={"question": "help me plan konkan trip from pune by bike"}, headers=H).json()
    assert r["found"] and len(r["sources"]) == 4
    assert "⟦" in r["answer_marked"] and "⟦" not in r["answer"] and "[" not in r["answer"]
