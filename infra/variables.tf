variable "project_id" {
  description = "A new Google Cloud project used only for Recall."
  type        = string
}

variable "allowed_emails" {
  description = "Google accounts that may use the app. Everyone else is refused."
  type        = list(string)
  validation {
    condition     = length(var.allowed_emails) > 0 && alltrue([for e in var.allowed_emails : can(regex("^[^@,\\s]+@[^@,\\s]+$", e))])
    error_message = "Give at least one valid email address."
  }
}

variable "region" {
  description = "One of the three US regions that include free Cloud Storage."
  type        = string
  default     = "us-central1"
  validation {
    condition     = contains(["us-central1", "us-east1", "us-west1"], var.region)
    error_message = "Use us-central1, us-east1 or us-west1; other regions have no free storage."
  }
}

# Keys are ephemeral: Terraform passes them to Secret Manager and never writes them to its state or plan.
# Set them with TF_VAR_gemini_api_key / TF_VAR_apify_token, not in a file.
variable "gemini_api_key" {
  description = "Needed on the first apply, and when gemini_key_version goes up."
  type        = string
  default     = null
  sensitive   = true
  ephemeral   = true
}

variable "gemini_key_version" {
  description = "Add 1 to replace the stored Gemini key."
  type        = number
  default     = 1
}

variable "use_apify" {
  description = "Backup downloader: needed for Instagram photo posts."
  type        = bool
  default     = false
}

variable "apify_token" {
  description = "Needed when use_apify is first turned on, and when apify_token_version goes up."
  type        = string
  default     = null
  sensitive   = true
  ephemeral   = true
}

variable "apify_token_version" {
  description = "Add 1 to replace the stored Apify token."
  type        = number
  default     = 1
}

variable "app_sha1" {
  description = "SHA-1 fingerprint of your app signing key. Leave empty until you've created the key."
  type        = string
  default     = ""
  validation {
    condition     = var.app_sha1 == "" || can(regex("^([0-9A-Fa-f]{2}:){19}[0-9A-Fa-f]{2}$", var.app_sha1))
    error_message = "Paste it as keytool prints it: 20 pairs separated by colons."
  }
}

# variable "billing_account" {
#   description = "Billing account ID (XXXXXX-XXXXXX-XXXXXX) to add a budget alert. Leave empty to skip."
#   type        = string
#   default     = ""
# }

# variable "budget_amount" {
#   description = "Monthly budget, in the billing account's own currency. It sends emails; it does not stop spending."
#   type        = number
#   default     = 5
# }
