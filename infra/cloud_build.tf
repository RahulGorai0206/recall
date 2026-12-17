# Builds in Cloud Build whenever the backend code changes, so you don't need Docker.
resource "terraform_data" "image" {
  triggers_replace = [local.image]
  provisioner "local-exec" {
    command = "gcloud builds submit \"$SOURCE\" --project=\"$PROJECT\" --region=\"$REGION\" --tag=\"$IMAGE\" --service-account=\"$BUILDER\" --default-buckets-behavior=regional-user-owned-bucket --quiet"
    environment = {
      SOURCE  = local.backend
      PROJECT = var.project_id
      REGION  = var.region
      IMAGE   = local.image
      BUILDER = google_service_account.sa["build"].name
    }
  }
  depends_on = [time_sleep.permissions]
}

resource "google_project_iam_member" "build" {
  project = var.project_id
  role    = "roles/cloudbuild.builds.builder"
  member  = google_service_account.sa["build"].member
}
