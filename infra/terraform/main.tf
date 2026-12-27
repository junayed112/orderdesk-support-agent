locals {
  site_host = var.domain != "" ? var.domain : "${replace(aws_eip.orderdesk.public_ip, ".", "-")}.sslip.io"
}

# Canonical's Ubuntu 24.04 LTS (x86_64): ships the SSM agent; Docker's apt repo has the Compose plugin.
data "aws_ami" "ubuntu" {
  most_recent = true
  owners      = ["099720109477"]

  filter {
    name   = "name"
    values = ["ubuntu/images/hvm-ssd-gp3/ubuntu-noble-24.04-amd64-server-*"]
  }
}

data "aws_vpc" "default" {
  default = true
}

resource "aws_key_pair" "operator" {
  key_name   = "orderdesk-operator"
  public_key = var.ssh_public_key
}

# U8-I1: 80/443 for Caddy, 22 for the operator only. PostgreSQL (5432) and the mock (9000) are
# never opened.
resource "aws_security_group" "orderdesk" {
  name        = "orderdesk"
  description = "OrderDesk: HTTPS for everyone, SSH for the operator"
  vpc_id      = data.aws_vpc.default.id

  ingress {
    description = "SSH and the mock tunnel, operator only"
    from_port   = 22
    to_port     = 22
    protocol    = "tcp"
    cidr_blocks = [var.ssh_cidr]
  }

  ingress {
    description = "HTTP (Caddy redirects to HTTPS and answers ACME challenges)"
    from_port   = 80
    to_port     = 80
    protocol    = "tcp"
    cidr_blocks = ["0.0.0.0/0"]
  }

  ingress {
    description = "HTTPS"
    from_port   = 443
    to_port     = 443
    protocol    = "tcp"
    cidr_blocks = ["0.0.0.0/0"]
  }

  egress {
    description = "Image pulls, SSM, model providers, Lets Encrypt"
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }
}

# Allocated before the instance, so user-data can know the host name without a cycle.
resource "aws_eip" "orderdesk" {
  domain = "vpc"
}

resource "aws_instance" "orderdesk" {
  ami                    = data.aws_ami.ubuntu.id
  instance_type          = var.instance_type
  key_name               = aws_key_pair.operator.key_name
  vpc_security_group_ids = [aws_security_group.orderdesk.id]
  iam_instance_profile   = aws_iam_instance_profile.host.name

  user_data = templatefile("${path.module}/user-data.sh.tftpl", {
    image_repo = var.image_repo
    site_host  = local.site_host
    region     = var.region
  })

  metadata_options {
    http_endpoint               = "enabled"
    http_tokens                 = "required"
    http_put_response_hop_limit = 1
  }

  root_block_device {
    volume_size = 20
    volume_type = "gp3"
    encrypted   = true
  }

  # PostgreSQL lives on the root disk: a newer AMI or edited user-data must never replace the host.
  lifecycle {
    ignore_changes = [ami, user_data]
  }

  tags = {
    Name = "orderdesk"
  }
}

resource "aws_eip_association" "orderdesk" {
  instance_id   = aws_instance.orderdesk.id
  allocation_id = aws_eip.orderdesk.id
}
