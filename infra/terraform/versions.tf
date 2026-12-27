# U8 / F22: one EC2 host running Docker Compose. State is local and git-ignored (Q6); the operator
# runs terraform by hand, CI never applies.
terraform {
  required_version = ">= 1.6"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 5.60"
    }
  }
}

provider "aws" {
  region = var.region

  default_tags {
    tags = {
      project = "orderdesk"
    }
  }
}

data "aws_caller_identity" "current" {}
