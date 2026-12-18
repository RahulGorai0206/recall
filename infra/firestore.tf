# "(default)" is the one database per project with a free quota. This project already had one, shared with
# the demo-cloud-finops collections, so Terraform adopts it instead of creating it. Recall only uses "users".
# In a project without a Firestore database, delete this import block.
import {
  to = google_firestore_database.recall
  id = "projects/${var.project_id}/databases/(default)"
}

resource "google_firestore_database" "recall" {
  name                    = "(default)"
  location_id             = var.region
  type                    = "FIRESTORE_NATIVE"
  delete_protection_state = "DELETE_PROTECTION_ENABLED"
  deletion_policy         = "ABANDON"
  depends_on              = [google_project_service.api]
}

resource "google_firestore_index" "search" {
  database    = google_firestore_database.recall.name
  collection  = "chunks"
  query_scope = "COLLECTION"
  fields {
    field_path = "__name__"
    order      = "ASCENDING"
  }
  fields {
    field_path = "embedding"
    vector_config {
      dimension = 768 # matches DIMENSIONS in backend/app/ai.py
      flat {}
    }
  }
}

# Long text doesn't need ordinary indexes. Leaving them out helps the database stay inside the free 1 GiB.
resource "google_firestore_field" "unindexed" {
  for_each = {
    "chunks.text"          = ["chunks", "text"]
    "items.segments"       = ["items", "segments"]
    "items.on_screen_text" = ["items", "on_screen_text"]
    "items.caption"        = ["items", "caption"]
    "items.summary"        = ["items", "summary"]
    "items.description"    = ["items", "description"]
    "items.scenes"         = ["items", "scenes"]
    "items.entities"       = ["items", "entities"]
    "items.places"         = ["items", "places"]
    "items.relation"       = ["items", "relation"]
  }
  database   = google_firestore_database.recall.name
  collection = each.value[0]
  field      = each.value[1]
  index_config {}
}

# Nobody reaches the database directly. Only the two Cloud Run services can, through IAM.
resource "google_firebaserules_ruleset" "closed" {
  source {
    files {
      name    = "firestore.rules"
      content = <<-EOT
        rules_version = "2";
        service cloud.firestore {
          match /databases/{database}/documents {
            match /{document=**} {
              allow read, write: if false;
            }
          }
        }
      EOT
    }
  }
  depends_on = [google_firestore_database.recall, google_firebase_project.recall]
}

resource "google_firebaserules_release" "firestore" {
  name         = "cloud.firestore"
  ruleset_name = google_firebaserules_ruleset.closed.name
  lifecycle {
    replace_triggered_by = [google_firebaserules_ruleset.closed]
  }
}

resource "google_project_iam_member" "database" {
  for_each = local.services
  project  = var.project_id
  role     = "roles/datastore.user"
  member   = each.value.member
}
