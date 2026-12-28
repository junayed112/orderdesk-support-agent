# ---- The host: SSM agent, and read access to its own secrets only ----------------------------

data "aws_iam_policy_document" "ec2_assume" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ec2.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "host" {
  name               = "orderdesk-host"
  assume_role_policy = data.aws_iam_policy_document.ec2_assume.json
}

resource "aws_iam_role_policy_attachment" "host_ssm" {
  role       = aws_iam_role.host.name
  policy_arn = "arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore"
}

# Values are SecureStrings under /orderdesk/prod/, written by scripts/put-secrets.sh, never by
# Terraform (U8-I2): Terraform only grants read.
data "aws_iam_policy_document" "host_secrets" {
  statement {
    actions = ["ssm:GetParametersByPath", "ssm:GetParameters", "ssm:GetParameter"]
    resources = [
      "arn:aws:ssm:${var.region}:${data.aws_caller_identity.current.account_id}:parameter/orderdesk/prod",
      "arn:aws:ssm:${var.region}:${data.aws_caller_identity.current.account_id}:parameter/orderdesk/prod/*",
    ]
  }

  statement {
    actions   = ["kms:Decrypt"]
    resources = ["arn:aws:kms:${var.region}:${data.aws_caller_identity.current.account_id}:key/*"]
    condition {
      test     = "StringEquals"
      variable = "kms:ViaService"
      values   = ["ssm.${var.region}.amazonaws.com"]
    }
  }
}

resource "aws_iam_role_policy" "host_secrets" {
  name   = "orderdesk-read-secrets"
  role   = aws_iam_role.host.id
  policy = data.aws_iam_policy_document.host_secrets.json
}

resource "aws_iam_instance_profile" "host" {
  name = "orderdesk-host"
  role = aws_iam_role.host.name
}

# ---- GitHub Actions: short-lived OIDC credentials, deploy by SSM Run Command only (Q2) --------

resource "aws_iam_openid_connect_provider" "github" {
  url             = "https://token.actions.githubusercontent.com"
  client_id_list  = ["sts.amazonaws.com"]
  thumbprint_list = ["6938fd4d98bab03faadb97b34396831e3780aea1", "1c58a3a8518e8759bf075b76b750d4f2df264fcd"]
}

data "aws_iam_policy_document" "github_assume" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringEquals"
      variable = "token.actions.githubusercontent.com:aud"
      values   = ["sts.amazonaws.com"]
    }
    # Jobs in the production environment (deploy, rollback) or on main. GitHub gives the environment
    # subject to a job on ANY branch that names it, so the production environment must be limited to
    # main in GitHub (Settings > Environments > production > Deployment branches and tags > Selected
    # branches: main). Code review U8 #1; README > Deployment, step 5.
    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com:sub"
      values = [
        "repo:${var.github_repo}:environment:production",
        "repo:${var.github_repo}:ref:refs/heads/main",
        # This repository sends immutable subjects (owner@id/name@id), which survive a rename.
        "repo:${var.github_repo_immutable}:environment:production",
        "repo:${var.github_repo_immutable}:ref:refs/heads/main",
      ]
    }
  }
}

resource "aws_iam_role" "deploy" {
  name                 = "orderdesk-deploy"
  assume_role_policy   = data.aws_iam_policy_document.github_assume.json
  max_session_duration = 3600
}

data "aws_iam_policy_document" "deploy" {
  statement {
    sid     = "RunTheDeployScriptOnThisHostOnly"
    actions = ["ssm:SendCommand"]
    resources = [
      aws_instance.orderdesk.arn,
      "arn:aws:ssm:${var.region}::document/AWS-RunShellScript",
    ]
  }

  statement {
    sid       = "ReadTheResult"
    actions   = ["ssm:GetCommandInvocation", "ssm:ListCommandInvocations"]
    resources = ["*"] # these two actions support no resource-level permissions
  }
}

resource "aws_iam_role_policy" "deploy" {
  name   = "orderdesk-deploy"
  role   = aws_iam_role.deploy.id
  policy = data.aws_iam_policy_document.deploy.json
}
