# data "google_project" "this" {
#   count      = var.billing_account == "" ? 0 : 1
#   project_id = var.project_id
#   depends_on = [google_project_service.api]
# }

# resource "google_billing_budget" "recall" {
#   count           = var.billing_account == "" ? 0 : 1
#   billing_account = var.billing_account
#   display_name    = "Recall"
#   budget_filter {
#     projects = ["projects/${data.google_project.this[0].number}"]
#   }
#   amount {
#     specified_amount {
#       units = tostring(floor(var.budget_amount))
#     }
#   }
#   dynamic "threshold_rules" {
#     for_each = [0.5, 1]
#     content {
#       threshold_percent = threshold_rules.value
#     }
#   }
#   depends_on = [google_project_service.api]
# }
