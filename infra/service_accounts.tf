resource "google_service_account" "sa" {
  for_each = {
    api    = "Recall API: checks sign-in, reads and writes items"
    worker = "Recall worker: reads content with Gemini"
    tasks  = "Recall queue: the only caller of the worker"
    build  = "Recall builds: builds the container image"
  }
  account_id   = "recall-${each.key}"
  display_name = each.value
  depends_on   = [google_project_service.api]
}

locals {
  services = {
    api    = google_service_account.sa["api"]
    worker = google_service_account.sa["worker"]
  }
}

# Google takes a little while to apply new permissions everywhere.
resource "time_sleep" "permissions" {
  create_duration = "60s"
  triggers = {
    apify = var.use_apify
  }
  depends_on = [
    google_project_iam_member.database, google_project_iam_member.build, google_storage_bucket_iam_member.media,
    google_secret_manager_secret_iam_member.gemini, google_secret_manager_secret_iam_member.apify,
    google_cloud_tasks_queue_iam_member.enqueue, google_service_account_iam_member.sign_links,
    google_service_account_iam_member.use_tasks,
  ]
}

# Lets the API sign upload and viewing links as itself, so no key file ever exists.
resource "google_service_account_iam_member" "sign_links" {
  service_account_id = google_service_account.sa["api"].name
  role               = "roles/iam.serviceAccountTokenCreator"
  member             = google_service_account.sa["api"].member
}

# Lets the API create tasks that call the worker as the queue's account.
resource "google_service_account_iam_member" "use_tasks" {
  service_account_id = google_service_account.sa["tasks"].name
  role               = "roles/iam.serviceAccountUser"
  member             = google_service_account.sa["api"].member
}
