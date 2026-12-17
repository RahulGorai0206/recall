resource "google_cloud_run_v2_service" "api" {
  name                = "recall-api"
  location            = var.region
  deletion_protection = false
  template {
    # Services read the newest key when they start, so a changed key version must start new ones.
    annotations = {
      "recall/key-versions" = "${var.gemini_key_version}"
    }
    service_account                  = google_service_account.sa["api"].email
    timeout                          = "120s"
    max_instance_request_concurrency = 1
    scaling {
      min_instance_count = 0
      max_instance_count = 2
    }
    containers {
      image = local.image
      resources {
        limits   = { cpu = "500m", memory = "128Mi" }
        cpu_idle = true
      }
      dynamic "env" {
        for_each = {
          SERVICE_ROLE          = "api"
          GOOGLE_CLOUD_PROJECT  = var.project_id
          MEDIA_BUCKET          = google_storage_bucket.media.name
          SERVICE_ACCOUNT_EMAIL = google_service_account.sa["api"].email
          ALLOWED_EMAILS        = join(",", var.allowed_emails)
          TASKS_QUEUE           = google_cloud_tasks_queue.recall.id
          WORKER_URL            = google_cloud_run_v2_service.worker.uri
          TASKS_INVOKER_EMAIL   = google_service_account.sa["tasks"].email
        }
        content {
          name  = env.key
          value = env.value
        }
      }
      env {
        name = "GEMINI_API_KEY"
        value_source {
          secret_key_ref {
            secret  = google_secret_manager_secret_version.gemini.secret
            version = "latest" # also picks up keys added in the console
          }
        }
      }
    }
  }
  depends_on = [terraform_data.image, time_sleep.permissions]
}

# Public on purpose: the app signs in with Firebase, and the code checks that on every request.
resource "google_cloud_run_v2_service_iam_member" "public_api" {
  name     = google_cloud_run_v2_service.api.name
  location = var.region
  role     = "roles/run.invoker"
  member   = "allUsers"
}
