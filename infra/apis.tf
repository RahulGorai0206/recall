locals {
  apis = toset([
    "apikeys", "artifactregistry", "billingbudgets", "cloudbuild", "cloudresourcemanager", "cloudtasks", "firebase",
    "firebaserules", "firestore", "iam", "iamcredentials", "identitytoolkit", "run", "secretmanager", "storage",
  ])
}

resource "google_project_service" "api" {
  for_each           = local.apis
  service            = "${each.key}.googleapis.com"
  disable_on_destroy = false
}
