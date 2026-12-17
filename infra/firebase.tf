resource "google_firebase_project" "recall" {
  provider   = google-beta
  project    = var.project_id
  depends_on = [google_project_service.api]
}

# This key only identifies the project. It works from your signed app alone, and only for sign-in.
resource "google_apikeys_key" "android" {
  count        = var.app_sha1 == "" ? 0 : 1
  name         = "recall-android"
  display_name = "Recall Android app"
  restrictions {
    android_key_restrictions {
      allowed_applications {
        package_name     = "com.rahulgorai.recall"
        sha1_fingerprint = lower(replace(var.app_sha1, ":", "")) # the form Google returns
      }
    }
    api_targets {
      service = "identitytoolkit.googleapis.com"
    }
    api_targets {
      service = "securetoken.googleapis.com"
    }
  }
  depends_on = [google_project_service.api]
}

resource "google_firebase_android_app" "recall" {
  count        = var.app_sha1 == "" ? 0 : 1
  provider     = google-beta
  display_name = "Recall"
  package_name = "com.rahulgorai.recall"
  sha1_hashes  = [lower(replace(var.app_sha1, ":", ""))]
  api_key_id   = google_apikeys_key.android[0].uid
  depends_on   = [google_firebase_project.recall]
}

data "google_firebase_android_app_config" "recall" {
  count    = var.app_sha1 == "" ? 0 : 1
  provider = google-beta
  app_id   = google_firebase_android_app.recall[0].app_id
}

locals {
  firebase_file = try(jsondecode(base64decode(data.google_firebase_android_app_config.recall[0].config_file_contents)), null)
  # Appears once Google sign-in is switched on in the Firebase console.
  web_client_id = try([for c in local.firebase_file.client[0].oauth_client : c.client_id if c.client_type == 3][0], "")
}
