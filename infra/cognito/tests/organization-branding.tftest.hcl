mock_provider "aws" {
  mock_resource "aws_iam_role" {
    defaults = { arn = "arn:aws:iam::123456789012:role/test-welcome" }
  }
  mock_resource "aws_lambda_function" {
    defaults = { arn = "arn:aws:lambda:us-east-1:123456789012:function:test-welcome" }
  }
  mock_resource "aws_cognito_user_pool" {
    defaults = { arn = "arn:aws:cognito-idp:us-east-1:123456789012:userpool/us-east-1_test", id = "us-east-1_test" }
  }
  mock_resource "aws_sesv2_email_identity" {
    defaults = { arn = "arn:aws:ses:us-east-1:123456789012:identity/sender@example.test" }
  }
  mock_data "aws_caller_identity" {
    defaults = { account_id = "123456789012" }
  }
}

variables {
  aws_region                         = "us-east-1"
  cognito_domain_prefix              = "organization-branding-test"
  callback_urls                      = ["https://reflejati.com/account"]
  logout_urls                        = ["https://reflejati.com/login"]
  enable_ses_delivery                = true
  ses_sender_email                   = "sender@example.test"
  ses_delivery_sender_email          = null
  enable_organization_branding       = true
  organization_logo_writer_role_name = "existing-application-role"
}

run "dedicated_public_logos_and_contextual_welcome" {
  # Mocked apply resolves generated ARNs; no requests reach AWS.
  command = apply

  assert {
    condition     = aws_cognito_user_pool.development.lambda_config[0].custom_message == aws_lambda_function.organization_welcome[0].arn && length(aws_cognito_user_pool.development.admin_create_user_config[0].invite_message_template) == 0
    error_message = "Contextual welcomes use the trigger without a static console template overriding the organization logo."
  }
  assert {
    condition = alltrue([
      aws_s3_bucket_public_access_block.organization_logos[0].block_public_acls,
      aws_s3_bucket_public_access_block.organization_logos[0].ignore_public_acls,
      strcontains(aws_s3_bucket_policy.organization_logos[0].policy, "/logos/*"),
      !strcontains(aws_s3_bucket_policy.organization_logos[0].policy, "s3:ListBucket"),
      strcontains(aws_iam_role_policy.organization_logo_writer[0].policy, "/logos/*"),
      aws_cloudwatch_log_group.organization_welcome[0].retention_in_days == 7
    ])
    error_message = "Expose only public logo reads, keep ACLs disabled, restrict application writes and bound log retention."
  }
  assert {
    condition     = aws_lambda_function.organization_welcome[0].environment[0].variables["ASSETS_BASE"] == "https://reflejati.com/email/welcome-v1" && aws_cognito_user_pool_client.web.explicit_auth_flows == toset(["ALLOW_REFRESH_TOKEN_AUTH"])
    error_message = "Keep public email artwork and the existing Cognito authentication flow."
  }
}
