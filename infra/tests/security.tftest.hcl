# Runs offline with made-up cloud responses: `terraform test`. Nothing is created.
mock_provider "google" {
  override_during = plan
  mock_resource "google_service_account" {
    defaults = {
      name   = "projects/recall-test/serviceAccounts/mock@recall-test.iam.gserviceaccount.com"
      email  = "mock@recall-test.iam.gserviceaccount.com"
      member = "serviceAccount:mock@recall-test.iam.gserviceaccount.com"
    }
  }
  mock_resource "google_cloud_run_v2_service" {
    defaults = { uri = "https://mock.a.run.app" }
  }
}
mock_provider "google-beta" {
  override_during = plan
}
mock_provider "time" {}
mock_provider "http" {
  override_during = plan
}

variables {
  project_id     = "recall-test"
  allowed_emails = ["me@example.com"]
  gemini_api_key = "not-a-real-key"
}

# Made-up clouds can't be imported from.
override_resource {
  target = google_firestore_database.recall
}

run "security" {
  command = plan

  # These two ask the live services, so they have no answer until something is deployed.
  expect_failures = [check.api_refuses_strangers, check.worker_is_private]

  assert {
    condition     = google_storage_bucket.media.public_access_prevention == "enforced" && google_storage_bucket.media.uniform_bucket_level_access
    error_message = "The media bucket must stay private."
  }
  assert {
    condition     = google_cloud_run_v2_service_iam_member.queue_calls_worker.member != "allUsers"
    error_message = "The worker must never be public."
  }
  assert {
    condition     = strcontains(google_firebaserules_ruleset.closed.source[0].files[0].content, "if false")
    error_message = "The database must refuse direct access."
  }
  assert {
    condition = alltrue([for s in [google_cloud_run_v2_service.api, google_cloud_run_v2_service.worker] : alltrue([
      for e in s.template[0].containers[0].env : length(e.value_source) == 1 if endswith(e.name, "_KEY") || endswith(e.name, "_TOKEN")
    ])])
    error_message = "Keys must come from Secret Manager, not plain settings."
  }
  assert {
    condition     = alltrue([for s in [google_cloud_run_v2_service.api, google_cloud_run_v2_service.worker] : s.template[0].scaling[0].max_instance_count <= 2 && s.template[0].scaling[0].min_instance_count == 0])
    error_message = "Keep the cost limits."
  }
  assert {
    condition     = length(google_secret_manager_secret.apify) == 0
    error_message = "The Apify backup must be off by default."
  }
}

run "everything_on" {
  command         = plan
  expect_failures = [check.api_refuses_strangers, check.worker_is_private]
  variables {
    use_apify   = true
    apify_token = "not-a-real-token"
    app_sha1    = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD"
  }
  assert {
    condition     = contains([for e in google_cloud_run_v2_service.worker.template[0].containers[0].env : e.name], "APIFY_TOKEN")
    error_message = "The worker needs the Apify token."
  }
  assert {
    condition     = !contains([for e in google_cloud_run_v2_service.api.template[0].containers[0].env : e.name], "APIFY_TOKEN")
    error_message = "The public API shouldn't hold the Apify token."
  }
}

run "rejects_costly_region" {
  command = plan
  variables {
    region = "asia-south1"
  }
  expect_failures = [var.region]
}
