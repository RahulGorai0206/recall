resource "google_storage_bucket" "media" {
  name                        = "${var.project_id}-recall-media"
  location                    = var.region
  uniform_bucket_level_access = true
  public_access_prevention    = "enforced"
  force_destroy               = false # `terraform destroy` won't delete your saved videos
  depends_on                  = [google_project_service.api]
}

resource "google_storage_bucket_iam_member" "media" {
  for_each = local.services
  bucket   = google_storage_bucket.media.name
  role     = "roles/storage.objectUser"
  member   = each.value.member
}
