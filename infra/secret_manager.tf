# The provider wants a value on every run, even when the stored key isn't changing. Without one, this marker
# is passed and ignored. If it ever does get stored (a forgotten key), the backend refuses to start.
locals {
  no_key = "KEY_NOT_PROVIDED" # matches NO_KEY in backend/app/config.py
}

resource "google_secret_manager_secret" "gemini" {
  secret_id = "recall-gemini-key"
  replication {
    auto {}
  }
  depends_on = [google_project_service.api]
}

resource "google_secret_manager_secret_version" "gemini" {
  secret                 = google_secret_manager_secret.gemini.id
  secret_data_wo         = coalesce(var.gemini_api_key, local.no_key)
  secret_data_wo_version = var.gemini_key_version
  lifecycle {
    create_before_destroy = true
  }
}

resource "google_secret_manager_secret" "apify" {
  count     = var.use_apify ? 1 : 0
  secret_id = "recall-apify-token"
  replication {
    auto {}
  }
  depends_on = [google_project_service.api]
}

resource "google_secret_manager_secret_version" "apify" {
  count                  = var.use_apify ? 1 : 0
  secret                 = google_secret_manager_secret.apify[0].id
  secret_data_wo         = coalesce(var.apify_token, local.no_key)
  secret_data_wo_version = var.apify_token_version
  lifecycle {
    create_before_destroy = true
  }
}

resource "google_secret_manager_secret_iam_member" "gemini" {
  for_each  = local.services
  secret_id = google_secret_manager_secret.gemini.id
  role      = "roles/secretmanager.secretAccessor"
  member    = each.value.member
}

resource "google_secret_manager_secret_iam_member" "apify" {
  count     = var.use_apify ? 1 : 0
  secret_id = google_secret_manager_secret.apify[0].id
  role      = "roles/secretmanager.secretAccessor"
  member    = google_service_account.sa["worker"].member
}
