output "api_url" {
  value = google_cloud_run_v2_service.api.uri
}

output "recall_properties" {
  description = "Settings for android/recall.properties. None of these are secrets."
  value       = <<-EOT
    API_URL=${google_cloud_run_v2_service.api.uri}
    FIREBASE_API_KEY=${try(google_apikeys_key.android[0].key_string, "")}
    FIREBASE_APP_ID=${try(google_firebase_android_app.recall[0].app_id, "")}
    FIREBASE_PROJECT_ID=${var.project_id}
    GOOGLE_WEB_CLIENT_ID=${local.web_client_id}
  EOT
  sensitive   = true # the provider marks the Firebase key as sensitive
}

output "next_step" {
  value = (
    var.app_sha1 == "" ? "Create your signing key, set app_sha1 and apply again (SETUP.md, step 4)." :
    local.web_client_id == "" ? "Turn on Google sign-in in the Firebase console, then apply again (SETUP.md, step 5)." :
    "Everything is set. Run: terraform output -raw recall_properties"
  )
}
