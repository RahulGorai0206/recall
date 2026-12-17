"""Media files: a private GCS bucket in production, a local folder in dev."""
import datetime as dt
from pathlib import Path
from typing import Protocol

UPLOAD_TTL = dt.timedelta(minutes=15)
VIEW_TTL = dt.timedelta(minutes=60)  # long enough to finish watching


class Media(Protocol):
    def upload_link(self, path: str, content_type: str, max_bytes: int) -> dict: ...
    def view_link(self, path: str) -> str: ...
    def size(self, path: str) -> int | None: ...
    def read(self, path: str) -> bytes: ...
    def download(self, path: str, dest: Path) -> None: ...
    def save(self, path: str, src: Path, content_type: str) -> None: ...
    def delete(self, path: str) -> None: ...
    def uri(self, path: str) -> str: ...


class GcsMedia:
    def __init__(self, project: str, bucket: str, service_account: str) -> None:
        import google.auth
        from google.cloud import storage
        self.creds, _ = google.auth.default(
            scopes=["https://www.googleapis.com/auth/cloud-platform"])
        self.bucket = storage.Client(project=project, credentials=self.creds).bucket(bucket)
        self.service_account = service_account

    def _sign(self, path: str, **kw) -> str:
        from google.auth.transport.requests import Request
        if not self.creds.valid:
            self.creds.refresh(Request())
        # Signs through the IAM API, so no private key file ever exists.
        return self.bucket.blob(path).generate_signed_url(
            version="v4", service_account_email=self.service_account,
            access_token=self.creds.token, **kw)

    def upload_link(self, path, content_type, max_bytes):
        headers = {"x-goog-content-length-range": f"0,{max_bytes}"}
        url = self._sign(path, method="PUT", expiration=UPLOAD_TTL,
                         content_type=content_type, headers=headers)
        return {"url": url, "headers": {**headers, "Content-Type": content_type}}

    def view_link(self, path):
        return self._sign(path, method="GET", expiration=VIEW_TTL)

    def size(self, path):
        blob = self.bucket.get_blob(path)
        return blob.size if blob else None

    def read(self, path):
        return self.bucket.blob(path).download_as_bytes()

    def download(self, path, dest):
        self.bucket.blob(path).download_to_filename(str(dest))

    def save(self, path, src, content_type):
        self.bucket.blob(path).upload_from_filename(str(src), content_type=content_type)

    def delete(self, path):
        blob = self.bucket.get_blob(path)
        if blob:
            blob.delete()

    def uri(self, path):
        return f"gs://{self.bucket.name}/{path}"


class LocalMedia:
    def __init__(self, root: Path, base_url: str) -> None:
        self.root, self.base_url = root.resolve(), base_url

    def file(self, path: str) -> Path:
        full = (self.root / path).resolve()
        if not full.is_relative_to(self.root):
            raise ValueError("bad path")
        return full

    def upload_link(self, path, content_type, max_bytes):
        return {"url": f"{self.base_url}/dev/media/{path}", "headers": {"Content-Type": content_type}}

    def view_link(self, path):
        return f"{self.base_url}/dev/media/{path}"

    def size(self, path):
        f = self.file(path)
        return f.stat().st_size if f.exists() else None

    def read(self, path):
        return self.file(path).read_bytes()

    def download(self, path, dest):
        dest.write_bytes(self.read(path))

    def save(self, path, src, content_type):
        f = self.file(path)
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_bytes(src.read_bytes())

    def delete(self, path):
        self.file(path).unlink(missing_ok=True)

    def uri(self, path):
        return f"local://{path}"
