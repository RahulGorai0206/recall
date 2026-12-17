# Private: only the queue's account can call it.
resource "google_cloud_run_v2_service" "worker" {
  name                = "recall-worker"
  location            = var.region
  deletion_protection = false
  template {
    # Services read the newest key when they start, so a changed key version must start new ones.
    annotations = {
      "recall/key-versions" = "${var.gemini_key_version}-${var.apify_token_version}"
    }
    service_account                  = google_service_account.sa["worker"].email
    timeout                          = "900s"
    max_instance_request_concurrency = 1
    scaling {
      min_instance_count = 0
      max_instance_count = 2
    }
    containers {
      image = local.image
      resources {
        limits   = { cpu = "500m", memory = "256Mi" }
        cpu_idle = true
      }
      dynamic "env" {
        for_each = {
          SERVICE_ROLE         = "worker"
          GOOGLE_CLOUD_PROJECT = var.project_id
          MEDIA_BUCKET         = google_storage_bucket.media.name
        }
        content {
          name  = env.key
          value = env.value
        }
      }
      dynamic "env" {
        for_each = merge(
          { GEMINI_API_KEY = google_secret_manager_secret_version.gemini },
          var.use_apify ? { APIFY_TOKEN = google_secret_manager_secret_version.apify[0] } : {},
        )
        content {
          name = env.key
          value_source {
            secret_key_ref {
              secret  = env.value.secret
              version = "latest" # also picks up keys added in the console
            }
          }
        }
      }
    }
  }
  depends_on = [terraform_data.image, time_sleep.permissions]
}

resource "google_cloud_run_v2_service_iam_member" "queue_calls_worker" {
  name     = google_cloud_run_v2_service.worker.name
  location = var.region
  role     = "roles/run.invoker"
  member   = google_service_account.sa["tasks"].member
}
