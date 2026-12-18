"""Local test server with sample items. No Google Cloud, no sign-in: never expose it to the internet.

    .venv/bin/python dev_server.py             # emulator, or a phone over USB with `adb reverse`
"""
import os
import subprocess
import tempfile
import time
from pathlib import Path

os.environ["APP_MODE"] = "dev"
os.environ.setdefault("DEV_URL", "http://10.0.2.2:8080")

import uvicorn  # noqa: E402

from app.ai import Analysis, FakeAI, Scene, Segment  # noqa: E402
from app.links import canonical, item_id, source_of, youtube_id  # noqa: E402
from app.main import create_app  # noqa: E402
from app.pipeline import make_chunks  # noqa: E402

SAMPLES = [
    ("https://www.instagram.com/reel/SAMPLE1/", "15-minute paneer tikka without an oven", "sample.kitchen", "0xd9772b:0x5b1e0c",
     ["recipe", "paneer", "dinner"], ["Start with 200 grams of paneer, cut into cubes.", "Mix half a cup of thick yogurt with chilli powder and garam masala.",
      "Let it rest for ten minutes while the pan heats up.", "Cook on high heat, two minutes on each side.", "Finish with lemon and chaat masala."]),
    ("https://www.youtube.com/watch?v=aqz-KE-bpKQ", "Three stretches for lower back pain", "Sample Physio", "0x2b7a78:0x0b2545",
     ["health", "stretching"], ["Begin with the child's pose and hold for thirty seconds.", "Next is the cat cow, ten slow rounds."]),
    ("https://www.instagram.com/reel/SAMPLE2/", "Quiet beaches in South Goa", "sample.travels", "0x1b98c4:0xf2c078",
     ["travel", "goa", "beach"], ["Skip Baga and head to Agonda beach instead.", "Butterfly beach is only reachable by boat or a short trek.", "Go before ten in the morning."]),
    ("https://www.facebook.com/reel/100001", "How to repot a monstera", "Sample Gardens", "0x3a7d44:0x122b16",
     ["plants", "home"], ["Pick a pot only two inches wider than the old one.", "Use chunky soil with bark and perlite."]),
    ("https://www.instagram.com/reel/SAMPLE3/", "The 50/30/20 budget in one minute", "sample.money", "0x7a5c3e:0x221a12",
     ["money", "budget"], ["Fifty percent goes to needs, thirty to wants.", "The last twenty percent is savings."]),
    ("https://www.instagram.com/reel/SAMPLE4/", "Small desk setup under ₹10,000", "sample.desk", "0xc9ada7:0x22223b",
     ["desk", "setup"], ["The lamp is the most important thing on the desk.", "A monitor arm frees up half of the space."]),
    ("https://www.instagram.com/reel/SAMPLE5/", "Boat ride to Butterfly Beach, Goa", "sample.travels", "0x2b9cc4:0xf0d27a",
     ["travel", "goa", "beach"], ["Boats leave from Palolem beach in the morning.", "Butterfly Beach is a small cove with calm water."]),
]

# Sample relations, as the real AI would make them: places, collections and links between the two Goa saves.
PLACES = {"Quiet beaches in South Goa": ("Agonda Beach",), "Boat ride to Butterfly Beach, Goa": ("Butterfly Beach",)}
COLLECTIONS = {"travel": ["Beaches in Goa"], "recipe": ["Recipes"], "health": ["Health"], "plants": ["Plants"],
               "money": ["Money"], "desk": ["Home office"]}


def seed(app) -> None:
    uid, media, store, ai = "dev-user", app.state.media, app.state.store, app.state.ai
    with tempfile.TemporaryDirectory() as tmp:
        for n, (url, title, author, colors, topics, lines) in enumerate(SAMPLES):
            url, iid = canonical(url), item_id(url)
            c0, c1 = colors.split(":")
            thumb, video = Path(tmp) / f"{n}.jpg", Path(tmp) / f"{n}.mp4"
            grad = f"gradients=s=540x810:c0={c0}:c1={c1}:x0=0:y0=0:x1=540:y1=810:speed=0.02"
            subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", grad, "-frames:v", "1", str(thumb)], check=True)
            subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", grad + ":r=30", "-t", "24", "-pix_fmt", "yuv420p",
                            "-movflags", "+faststart", str(video)], check=True)
            yt, base = youtube_id(url), f"users/{uid}/{iid}"
            media.save(f"{base}/thumb", thumb, "image/jpeg")
            if not yt:
                media.save(f"{base}/media", video, "video/mp4")
            a = Analysis(title=title, summary=" ".join(lines[:2]), language="English", topics=topics, on_screen_text=[],
                         description=f"Sample video about {title.lower()}. " + " ".join(lines), has_speech=True,
                         scenes=[Scene(start=i * 5, end=i * 5 + 4, description=f"Sample scene {i + 1}: {t}")
                                 for i, t in enumerate(lines)],
                         segments=[Segment(start=i * 5, text=t) for i, t in enumerate(lines)])
            store.put(uid, {"id": iid, "url": url, "source": source_of(url), "title": title, "summary": a.summary, "topics": topics,
                            "caption": "", "author": author, "duration": 24, "status": "ready", "error": None,
                            "media_path": None if yt else f"{base}/media", "media_type": None if yt else "video/mp4",
                            "thumb_path": f"{base}/thumb", "thumb_url": None, "created_at": time.time() - n * 3600,
                            "segments": [s.model_dump() for s in a.segments], "on_screen_text": [],
                            "description": a.description, "has_speech": True, "scenes": [s.model_dump() for s in a.scenes],
                            "subject": title, "kind": "place" if title in PLACES else "other",
                            "collections": COLLECTIONS.get(topics[0], []),
                            "places": [{"name": PLACES[title][0], "region": "Goa", "country": "India",
                                        }] if title in PLACES else []})
            chunks = make_chunks(a, "")
            for c, v in zip(chunks, ai.embed_docs(title, [c["text"] for c in chunks])):
                c["embedding"] = v
            store.set_chunks(uid, iid, chunks)
    goa = [item_id(canonical(u)) for u, t, *_ in SAMPLES if t in PLACES]
    store.update_profile(uid, {"collections": sorted({c for cs in COLLECTIONS.values() for c in cs})})
    for me, other in ((goa[0], goa[1]), (goa[1], goa[0])):
        store.update(uid, me, {"related_ids": [other], "relation": "Another beach in South Goa."})


class SlowFakeAI(FakeAI):
    """Takes as long as Gemini might, to see the app's waiting states. DEV_READ_SECONDS sets how long."""

    def analyse(self, **kw):
        time.sleep(float(os.environ["DEV_READ_SECONDS"]))
        return super().analyse(**kw)


if __name__ == "__main__":
    app = create_app(ai=SlowFakeAI() if os.getenv("DEV_READ_SECONDS") else None)
    seed(app)
    # 127.0.0.1 keeps it on this Mac; the emulator and `adb reverse` both still reach it.
    uvicorn.run(app, host=os.getenv("DEV_HOST", "127.0.0.1"), port=8080)
