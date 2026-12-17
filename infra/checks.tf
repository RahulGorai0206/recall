# Checked on every plan and apply. A warning right after the first apply can just mean "not ready yet".
check "api_refuses_strangers" {
  data "http" "api" {
    url        = "${google_cloud_run_v2_service.api.uri}/v1/items"
    depends_on = [google_cloud_run_v2_service_iam_member.public_api]
  }
  assert {
    condition     = data.http.api.status_code == 401
    error_message = "Expected the API to answer 401 without sign-in, got ${data.http.api.status_code}."
  }
}

check "worker_is_private" {
  data "http" "worker" {
    url = "${google_cloud_run_v2_service.worker.uri}/health"
  }
  assert {
    condition     = data.http.worker.status_code == 403
    error_message = "Expected the worker to answer 403 to the public, got ${data.http.worker.status_code}."
  }
}
