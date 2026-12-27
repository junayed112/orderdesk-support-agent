output "public_ip" {
  description = "Elastic IP of the host."
  value       = aws_eip.orderdesk.public_ip
}

output "url" {
  description = "The live URL (HTTPS by Caddy)."
  value       = "https://${local.site_host}"
}

output "instance_id" {
  description = "Set as the GitHub repository variable INSTANCE_ID."
  value       = aws_instance.orderdesk.id
}

output "deploy_role_arn" {
  description = "Set as the GitHub repository variable AWS_DEPLOY_ROLE_ARN."
  value       = aws_iam_role.deploy.arn
}

output "ssh_tunnel_command" {
  description = "Opens localhost:9000 to the payment mock, for scripts/check-provider-refunds.sh."
  value       = "ssh -N -L 9000:localhost:9000 ubuntu@${aws_eip.orderdesk.public_ip}"
}
