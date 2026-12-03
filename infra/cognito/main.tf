provider "aws" {
  region = var.aws_region

  default_tags {
    tags = {
      Application = "refleja-tu-interior"
      Environment = "development"
      ManagedBy   = "terraform"
    }
  }
}

resource "aws_sesv2_email_identity" "invitation_sender" {
  count          = var.ses_sender_email == null ? 0 : 1
  email_identity = var.ses_sender_email
}

locals {
  active_ses_sender_email = var.ses_delivery_sender_email != null ? var.ses_delivery_sender_email : var.ses_sender_email
}

# Rotate to an already verified identity without replacing/deleting the original.
data "aws_sesv2_email_identity" "delivery_sender" {
  count          = var.enable_ses_delivery && var.ses_delivery_sender_email != null ? 1 : 0
  email_identity = var.ses_delivery_sender_email

  lifecycle {
    postcondition {
      condition     = self.verified_for_sending_status
      error_message = "The external SES delivery sender must already be verified in this region."
    }
  }
}

resource "aws_cognito_user_pool" "development" {
  name = "${var.resource_prefix}-development"

  username_attributes      = ["email"]
  auto_verified_attributes = ["email"]
  mfa_configuration        = "OFF"

  dynamic "lambda_config" {
    for_each = var.enable_organization_branding ? [1] : []
    content {
      custom_message = aws_lambda_function.organization_welcome[0].arn
    }
  }

  username_configuration {
    case_sensitive = false
  }

  admin_create_user_config {
    allow_admin_create_user_only = true

    dynamic "invite_message_template" {
      for_each = var.enable_organization_branding ? [] : [1]
      content {
        email_subject = "Tu invitación a Refleja Tu Interior"
        email_message = templatefile("${path.module}/../../apps/api/src/main/resources/mail/welcome.html.tftpl", {
          organization_brand = ""
          recipient_greeting = "¡Tu espacio ya está disponible!"
          intro              = "Tienes una invitación para participar en la plataforma. Ingresa con estos datos:"
          account_email      = "{username}"
          temporary_password_row = templatefile("${path.module}/invitation.html.tftpl", {
            assets_base = "${trimsuffix(var.callback_urls[0], "/account")}/email/welcome-v1"
          })
          access_instructions = "Al ingresar por primera vez, elige una nueva clave y acepta tu invitación."
          invitation_url      = "${trimsuffix(var.callback_urls[0], "/account")}/invitations"
          assets_base         = "${trimsuffix(var.callback_urls[0], "/account")}/email/welcome-v1"
          guide_url           = "https://drive.google.com/file/d/1kky3u0KHF4fN1g1DALHx6wT2Nexi-pVA/view?usp=sharing"
          support_email       = "marcayconexion@paularojas.com.co"
        })
        sms_message = "Usuario: {username}. Clave temporal: {####}"
      }
    }
  }

  dynamic "email_configuration" {
    for_each = var.enable_ses_delivery ? [local.active_ses_sender_email] : []
    content {
      email_sending_account = "DEVELOPER"
      from_email_address    = email_configuration.value
      source_arn            = var.ses_delivery_sender_email != null ? data.aws_sesv2_email_identity.delivery_sender[0].arn : aws_sesv2_email_identity.invitation_sender[0].arn
    }
  }
}

resource "aws_cognito_user_pool_client" "web" {
  name         = "${var.resource_prefix}-web-development"
  user_pool_id = aws_cognito_user_pool.development.id

  generate_secret                      = false
  allowed_oauth_flows_user_pool_client = true
  allowed_oauth_flows                  = ["code"]
  allowed_oauth_scopes                 = ["openid"]
  callback_urls                        = var.callback_urls
  logout_urls                          = var.logout_urls
  default_redirect_uri                 = var.callback_urls[0]
  supported_identity_providers         = ["COGNITO"]
  explicit_auth_flows                  = ["ALLOW_REFRESH_TOKEN_AUTH"]
  prevent_user_existence_errors        = "ENABLED"
  enable_token_revocation              = true

  access_token_validity  = 60
  id_token_validity      = 60
  refresh_token_validity = 30

  token_validity_units {
    access_token  = "minutes"
    id_token      = "minutes"
    refresh_token = "days"
  }
}

resource "aws_cognito_user_pool_domain" "development" {
  domain       = var.cognito_domain_prefix
  user_pool_id = aws_cognito_user_pool.development.id
}

resource "aws_cognito_user_pool_ui_customization" "web" {
  client_id    = aws_cognito_user_pool_client.web.id
  user_pool_id = aws_cognito_user_pool_domain.development.user_pool_id
  css          = file("${path.module}/hosted-ui.css")
  image_file   = filebase64("${path.module}/../../apps/web/public/brand/RP_CIRCULAR.jpeg")
}
