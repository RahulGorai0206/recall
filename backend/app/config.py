"""Settings, read from environment variables."""
import os
from dataclasses import dataclass, field


def _set(name: str) -> frozenset[str]:
    return frozenset(v.strip().lower() for v in os.getenv(name, "").split(",") if v.strip())



NO_KEY = "KEY_NOT_PROVIDED"  # what Terraform stores if a key was forgotten; see infra/secret_manager.tf


@dataclass(frozen=True)
class Settings:
    # "dev" = in-memory store, local files, no sign-in. "prod" = Google Cloud.
    mode: str = field(default_factory=lambda: os.getenv("APP_MODE", "prod"))
    # One image, two services: "api" is public, "worker" is private. "all" is dev only.
    role: str = field(default_factory=lambda: os.getenv("SERVICE_ROLE", "api"))
    project: str = field(default_factory=lambda: os.getenv("GOOGLE_CLOUD_PROJECT", ""))
    bucket: str = field(default_factory=lambda: os.getenv("MEDIA_BUCKET", ""))
    service_account: str = field(default_factory=lambda: os.getenv("SERVICE_ACCOUNT_EMAIL", ""))
    allowed_emails: frozenset[str] = field(default_factory=lambda: _set("ALLOWED_EMAILS"))
    queue: str = field(default_factory=lambda: os.getenv("TASKS_QUEUE", ""))  # full resource name
    worker_url: str = field(default_factory=lambda: os.getenv("WORKER_URL", ""))
    tasks_invoker: str = field(default_factory=lambda: os.getenv("TASKS_INVOKER_EMAIL", ""))
    gemini_key: str = field(default_factory=lambda: os.getenv("GEMINI_API_KEY", "").strip())
    apify_token: str = field(default_factory=lambda: os.getenv("APIFY_TOKEN", "").strip())
    model: str = field(default_factory=lambda: os.getenv("GEMINI_MODEL", "gemini-3.5-flash-lite"))
    embed_model: str = field(default_factory=lambda: os.getenv("EMBED_MODEL", "gemini-embedding-2"))
    max_upload_mb: int = field(default_factory=lambda: int(os.getenv("MAX_UPLOAD_MB", "200")))
    # Longer videos are never uploaded or indexed. The app checks first; the server checks again.
    max_video_seconds: int = field(default_factory=lambda: int(os.getenv("MAX_VIDEO_SECONDS", "150")))
    dev_url: str = field(default_factory=lambda: os.getenv("DEV_URL", "http://10.0.2.2:8080"))

    def check(self) -> None:
        if self.mode == "dev":
            # Dev mode has no real sign-in, so it must never run on Cloud Run.
            if os.getenv("K_SERVICE"):
                raise RuntimeError("APP_MODE=dev is not allowed on Cloud Run")
            return
        if self.role not in ("api", "worker"):
            raise RuntimeError("SERVICE_ROLE must be 'api' or 'worker'")
        need = {"GOOGLE_CLOUD_PROJECT": self.project, "MEDIA_BUCKET": self.bucket,
                "GEMINI_API_KEY": self.gemini_key}
        if self.role == "api":
            need |= {"ALLOWED_EMAILS": self.allowed_emails, "TASKS_QUEUE": self.queue,
                     "WORKER_URL": self.worker_url, "TASKS_INVOKER_EMAIL": self.tasks_invoker,
                     "SERVICE_ACCOUNT_EMAIL": self.service_account}
        if NO_KEY in (self.gemini_key, self.apify_token):
            raise RuntimeError("An API key was never provided. Set it and raise its version in Terraform.")
        missing = [k for k, v in need.items() if not v]
        if missing:
            raise RuntimeError("Missing settings: " + ", ".join(missing))
