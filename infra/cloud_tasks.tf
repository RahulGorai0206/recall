resource "google_cloud_tasks_queue" "recall" {
  name     = "recall"
  location = var.region
  rate_limits {
    max_concurrent_dispatches = 2
  }
  retry_config {
    max_attempts = 5 # matches MAX_ATTEMPTS in backend/app/main.py
    min_backoff  = "20s"
    max_backoff  = "600s"
  }
  depends_on = [google_project_service.api]
}

resource "google_cloud_tasks_queue_iam_member" "enqueue" {
  name     = google_cloud_tasks_queue.recall.name
  location = var.region
  role     = "roles/cloudtasks.enqueuer"
  member   = google_service_account.sa["api"].member
}
