variable "region" {
  description = "AWS region (Mumbai is the closest to the customers)."
  type        = string
  default     = "ap-south-1"
}

variable "instance_type" {
  description = "EC2 size: 2 GB RAM holds the JVM (-Xmx512m), PostgreSQL and the mock."
  type        = string
  default     = "t3.small"
}

variable "ssh_cidr" {
  description = "The operator's public IP as a /32, the only address allowed to SSH (and tunnel to the mock)."
  type        = string

  validation {
    condition     = can(cidrhost(var.ssh_cidr, 0)) && endswith(var.ssh_cidr, "/32")
    error_message = "ssh_cidr must be a single address, for example 203.0.113.7/32."
  }
}

variable "ssh_public_key" {
  description = "Public key for the operator's SSH and tunnel (the private key never leaves the operator's machine)."
  type        = string
}

variable "github_repo" {
  description = "owner/name of the only GitHub repository the deploy role trusts."
  type        = string
  default     = "junayed112/orderdesk-support-agent"
}

variable "image_repo" {
  description = "Registry path of the orderdesk-app and orderdesk-payments images."
  type        = string
  default     = "ghcr.io/junayed112"
}

variable "domain" {
  description = "Host name for HTTPS. Empty: <elastic-ip-with-dashes>.sslip.io, which needs no DNS setup."
  type        = string
  default     = ""
}

variable "budget_email" {
  description = "Address that gets the AWS Budgets alerts."
  type        = string
}

variable "budget_limit_usd" {
  description = "Monthly budget in USD; alerts at 50% and 80% actual and 100% forecast."
  type        = number
  default     = 25
}

variable "github_repo_immutable" {
  description = <<-EOT
    The same repository as GitHub's immutable OIDC subject names it (owner@id/name@id). GitHub sends
    this form when the repository uses immutable subjects; see
    https://api.github.com/repos/<owner>/<name>/actions/oidc/customization/sub (sub_claim_prefix).
  EOT
  type        = string
  default     = "junayed112@54529889/orderdesk-support-agent@1509633551"
}
