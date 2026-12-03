mock_provider "aws" {}

variables {
  enable_organization_branding = false
  aws_region                   = "us-east-1"
  cognito_domain_prefix        = "welcome-template-test"
  callback_urls                = ["https://portal.example.test/account"]
  logout_urls                  = ["https://portal.example.test/login"]
  enable_ses_delivery          = false
  ses_sender_email             = null
  ses_delivery_sender_email    = null
}

run "welcome_template_preserves_credentials_and_links" {
  command = plan

  assert {
    condition = alltrue([
      strcontains(aws_cognito_user_pool.development.admin_create_user_config[0].invite_message_template[0].email_message, "{username}"),
      strcontains(aws_cognito_user_pool.development.admin_create_user_config[0].invite_message_template[0].email_message, ">{####}</code>"),
      strcontains(aws_cognito_user_pool.development.admin_create_user_config[0].invite_message_template[0].email_message, "https://portal.example.test/invitations"),
      strcontains(aws_cognito_user_pool.development.admin_create_user_config[0].invite_message_template[0].email_message, "https://portal.example.test/email/welcome-v1/lock.png"),
      strcontains(aws_cognito_user_pool.development.admin_create_user_config[0].invite_message_template[0].email_message, "target=\"_blank\" rel=\"noopener noreferrer\"")
    ])
    error_message = "Retain both Cognito placeholders, a punctuation-free password, environment-specific assets/access and a separate guide link."
  }

  assert {
    condition     = length(aws_cognito_user_pool.development.admin_create_user_config[0].invite_message_template[0].email_message) < 19000 && !strcontains(aws_cognito_user_pool.development.admin_create_user_config[0].invite_message_template[0].email_message, "$${")
    error_message = "Fit Cognito's 20,000-character limit with room for substituted credentials and no unresolved tokens."
  }

  assert {
    condition     = aws_cognito_user_pool_client.web.explicit_auth_flows == toset(["ALLOW_REFRESH_TOKEN_AUTH"]) && aws_cognito_user_pool.development.admin_create_user_config[0].allow_admin_create_user_only
    error_message = "Preserve existing authentication and account creation policies."
  }
}
