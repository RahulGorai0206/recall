"""Where items and searchable chunks live: Firestore in production, memory in dev."""
import math
from typing import Protocol

# Everything the library list needs; the transcript is left out to keep lists small.
LIST_FIELDS = ["id", "url", "source", "title", "summary", "topics", "status", "error", "author",
               "duration", "media_path", "media_type", "thumb_path", "thumb_url", "created_at",
               "subject", "kind", "collections", "places"]


class Store(Protocol):
    def get(self, uid: str, item_id: str) -> dict | None: ...
    def put(self, uid: str, item: dict) -> None: ...
    def update(self, uid: str, item_id: str, fields: dict) -> bool: ...
    def list_items(self, uid: str, limit: int, before: float | None) -> list[dict]: ...
    def delete(self, uid: str, item_id: str) -> None: ...
    def set_chunks(self, uid: str, item_id: str, chunks: list[dict]) -> None: ...
    def search(self, uid: str, vector: list[float], limit: int) -> list[dict]: ...
    def get_profile(self, uid: str) -> dict: ...
    def update_profile(self, uid: str, fields: dict) -> None: ...


class MemoryStore:
    def __init__(self) -> None:
        self.items: dict[tuple[str, str], dict] = {}
        self.chunks: dict[tuple[str, str], list[dict]] = {}
        self.profiles: dict[str, dict] = {}

    def get_profile(self, uid):
        return dict(self.profiles.get(uid, {}))

    def update_profile(self, uid, fields):
        self.profiles.setdefault(uid, {}).update(fields)

    def get(self, uid, item_id):
        item = self.items.get((uid, item_id))
        return dict(item) if item else None

    def put(self, uid, item):
        self.items[(uid, item["id"])] = dict(item)

    def update(self, uid, item_id, fields):
        if (uid, item_id) not in self.items:
            return False
        self.items[(uid, item_id)].update(fields)
        return True

    def list_items(self, uid, limit, before):
        rows = [i for (u, _), i in self.items.items()
                if u == uid and (before is None or i["created_at"] < before)]
        rows.sort(key=lambda i: i["created_at"], reverse=True)
        return [{k: r.get(k) for k in LIST_FIELDS} for r in rows[:limit]]

    def delete(self, uid, item_id):
        self.items.pop((uid, item_id), None)
        self.chunks.pop((uid, item_id), None)

    def set_chunks(self, uid, item_id, chunks):
        self.chunks[(uid, item_id)] = [dict(c, item_id=item_id) for c in chunks]

    def search(self, uid, vector, limit):
        def cos(a, b):
            norm = math.hypot(*a) * math.hypot(*b)
            return sum(x * y for x, y in zip(a, b)) / norm if norm else 0.0
        rows = [c for (u, _), cs in self.chunks.items() if u == uid for c in cs]
        rows.sort(key=lambda c: cos(vector, c["embedding"]), reverse=True)
        return [{k: v for k, v in c.items() if k != "embedding"} for c in rows[:limit]]


class FirestoreStore:
    """users/{uid}/items/{id} and users/{uid}/chunks/{id}_{n}. Each user only ever sees their own."""

    def __init__(self, project: str) -> None:
        from google.cloud import firestore
        self.db = firestore.Client(project=project)

    def _items(self, uid):
        return self.db.collection("users", uid, "items")

    # users/{uid} itself holds the profile: the names of the collections in use.
    def get_profile(self, uid):
        snap = self.db.collection("users").document(uid).get()
        return snap.to_dict() or {} if snap.exists else {}

    def update_profile(self, uid, fields):
        self.db.collection("users").document(uid).set(fields, merge=True)

    def _chunks(self, uid):
        return self.db.collection("users", uid, "chunks")

    def get(self, uid, item_id):
        snap = self._items(uid).document(item_id).get()
        return snap.to_dict() if snap.exists else None

    def put(self, uid, item):
        self._items(uid).document(item["id"]).set(item)

    def update(self, uid, item_id, fields):
        from google.api_core.exceptions import NotFound
        try:
            self._items(uid).document(item_id).update(fields)
            return True
        except NotFound:
            return False

    def list_items(self, uid, limit, before):
        from google.cloud import firestore
        q = self._items(uid).order_by("created_at", direction=firestore.Query.DESCENDING)
        if before is not None:
            q = q.start_after({"created_at": before})
        return [s.to_dict() for s in q.select(LIST_FIELDS).limit(limit).stream()]

    def _drop_chunks(self, uid, item_id):
        from google.cloud.firestore_v1.base_query import FieldFilter
        old = self._chunks(uid).where(filter=FieldFilter("item_id", "==", item_id)).select([])
        refs = [s.reference for s in old.stream()]
        for i in range(0, len(refs), 400):
            batch = self.db.batch()
            for ref in refs[i:i + 400]:
                batch.delete(ref)
            batch.commit()

    def delete(self, uid, item_id):
        self._drop_chunks(uid, item_id)
        self._items(uid).document(item_id).delete()

    def set_chunks(self, uid, item_id, chunks):
        from google.cloud.firestore_v1.vector import Vector
        self._drop_chunks(uid, item_id)
        # Vectors are bulky, so keep each commit well under Firestore's 10 MiB request limit.
        for i in range(0, len(chunks), 100):
            batch = self.db.batch()
            for n, c in enumerate(chunks[i:i + 100], start=i):
                row = dict(c, item_id=item_id, embedding=Vector(c["embedding"]))
                batch.set(self._chunks(uid).document(f"{item_id}_{n}"), row)
            batch.commit()

    def search(self, uid, vector, limit):
        from google.cloud.firestore_v1.base_vector_query import DistanceMeasure
        from google.cloud.firestore_v1.vector import Vector
        q = self._chunks(uid).find_nearest(
            vector_field="embedding", query_vector=Vector(vector),
            distance_measure=DistanceMeasure.COSINE, limit=limit)
        rows = [s.to_dict() for s in q.stream()]
        for r in rows:
            r.pop("embedding", None)
        return rows
