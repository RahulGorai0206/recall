locals {
  backend      = "${path.module}/../backend"
  backend_hash = substr(sha256(join("", [for f in sort(concat(tolist(fileset(local.backend, "app/**/*.py")), ["Dockerfile", "requirements.txt"])) : "${f}${filesha256("${local.backend}/${f}")}"])), 0, 16)
  image        = "${var.region}-docker.pkg.dev/${var.project_id}/${google_artifact_registry_repository.recall.repository_id}/backend:${local.backend_hash}"
}

resource "google_artifact_registry_repository" "recall" {
  repository_id          = "recall"
  location               = var.region
  format                 = "DOCKER"
  cleanup_policy_dry_run = false
  cleanup_policies {
    id     = "keep-two"
    action = "KEEP"
    most_recent_versions {
      keep_count = 2
    }
  }
  cleanup_policies {
    id     = "drop-old"
    action = "DELETE"
    condition {
      older_than = "86400s"
    }
  }
  depends_on = [google_project_service.api]
}
