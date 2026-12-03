data "aws_caller_identity" "branding" {
  count = var.enable_organization_branding ? 1 : 0
}

resource "aws_s3_bucket" "organization_logos" {
  count  = var.enable_organization_branding ? 1 : 0
  bucket = "${var.resource_prefix}-organization-logos-${data.aws_caller_identity.branding[0].account_id}"
}

resource "aws_s3_bucket_ownership_controls" "organization_logos" {
  count  = var.enable_organization_branding ? 1 : 0
  bucket = aws_s3_bucket.organization_logos[0].id
  rule { object_ownership = "BucketOwnerEnforced" }
}

resource "aws_ssm_parameter" "organization_logos_bucket" {
  count = var.enable_organization_branding ? 1 : 0
  name  = "/refleja-tu-interior/dev/ORGANIZATION_LOGOS_BUCKET"
  type  = "String"
  value = aws_s3_bucket.organization_logos[0].bucket
}

resource "aws_s3_bucket_public_access_block" "organization_logos" {
  count                   = var.enable_organization_branding ? 1 : 0
  bucket                  = aws_s3_bucket.organization_logos[0].id
  block_public_acls       = true
  ignore_public_acls      = true
  block_public_policy     = false
  restrict_public_buckets = false
}

resource "aws_s3_bucket_server_side_encryption_configuration" "organization_logos" {
  count  = var.enable_organization_branding ? 1 : 0
  bucket = aws_s3_bucket.organization_logos[0].id
  rule {
    apply_server_side_encryption_by_default { sse_algorithm = "AES256" }
  }
}

resource "aws_s3_bucket_policy" "organization_logos" {
  count      = var.enable_organization_branding ? 1 : 0
  bucket     = aws_s3_bucket.organization_logos[0].id
  depends_on = [aws_s3_bucket_public_access_block.organization_logos]
  # Only logos are public email artwork. This does not expose participant files or backups.
  policy = jsonencode({ Version = "2012-10-17", Statement = [
    { Sid = "ReadPublicEmailLogos", Effect = "Allow", Principal = "*", Action = "s3:GetObject", Resource = "${aws_s3_bucket.organization_logos[0].arn}/logos/*" },
    { Sid = "RequireTLS", Effect = "Deny", Principal = "*", Action = "s3:*", Resource = [aws_s3_bucket.organization_logos[0].arn, "${aws_s3_bucket.organization_logos[0].arn}/*"], Condition = { Bool = { "aws:SecureTransport" = "false" } } }
  ] })
}

resource "aws_iam_role_policy" "organization_logo_writer" {
  count = var.enable_organization_branding && var.organization_logo_writer_role_name != null ? 1 : 0
  name  = "${var.resource_prefix}-organization-logo-writer"
  role  = var.organization_logo_writer_role_name
  policy = jsonencode({ Version = "2012-10-17", Statement = [
    { Effect = "Allow", Action = ["s3:PutObject", "s3:DeleteObject"], Resource = "${aws_s3_bucket.organization_logos[0].arn}/logos/*" }
  ] })
}

data "archive_file" "organization_welcome" {
  count       = var.enable_organization_branding ? 1 : 0
  type        = "zip"
  output_path = "${path.module}/.terraform/organization-welcome.zip"
  source {
    content  = file("${path.module}/welcome/handler.py")
    filename = "handler.py"
  }
  source {
    content  = file("${path.module}/../../apps/api/src/main/resources/mail/welcome.html.tftpl")
    filename = "welcome.html.tftpl"
  }
  source {
    content  = file("${path.module}/invitation.html.tftpl")
    filename = "invitation.html.tftpl"
  }
}

resource "aws_iam_role" "organization_welcome" {
  count = var.enable_organization_branding ? 1 : 0
  name  = "${var.resource_prefix}-organization-welcome"
  assume_role_policy = jsonencode({ Version = "2012-10-17", Statement = [
    { Effect = "Allow", Principal = { Service = "lambda.amazonaws.com" }, Action = "sts:AssumeRole" }
  ] })
}

resource "aws_cloudwatch_log_group" "organization_welcome" {
  count             = var.enable_organization_branding ? 1 : 0
  name              = "/aws/lambda/${var.resource_prefix}-organization-welcome"
  retention_in_days = 7
}

resource "aws_iam_role_policy" "organization_welcome_logs" {
  count = var.enable_organization_branding ? 1 : 0
  name  = "${var.resource_prefix}-organization-welcome-logs"
  role  = aws_iam_role.organization_welcome[0].id
  policy = jsonencode({ Version = "2012-10-17", Statement = [
    { Effect = "Allow", Action = ["logs:CreateLogStream", "logs:PutLogEvents"], Resource = "${aws_cloudwatch_log_group.organization_welcome[0].arn}:*" }
  ] })
}

resource "aws_lambda_function" "organization_welcome" {
  count            = var.enable_organization_branding ? 1 : 0
  function_name    = "${var.resource_prefix}-organization-welcome"
  role             = aws_iam_role.organization_welcome[0].arn
  runtime          = "python3.13"
  architectures    = ["arm64"]
  handler          = "handler.handler"
  filename         = data.archive_file.organization_welcome[0].output_path
  source_code_hash = data.archive_file.organization_welcome[0].output_base64sha256
  timeout          = 4
  memory_size      = 128
  environment {
    variables = {
      PORTAL_URL             = trimsuffix(var.callback_urls[0], "/account")
      ALLOWED_PORTAL_ORIGINS = jsonencode([for url in var.callback_urls : trimsuffix(url, "/account")])
      ASSETS_BASE            = "${trimsuffix(var.callback_urls[0], "/account")}/email/welcome-v1"
      LOGO_BASE              = "https://${aws_s3_bucket.organization_logos[0].bucket_regional_domain_name}"
    }
  }
  depends_on = [aws_iam_role_policy.organization_welcome_logs]
}

resource "aws_lambda_permission" "organization_welcome" {
  count          = var.enable_organization_branding ? 1 : 0
  statement_id   = "AllowCognitoWelcome"
  action         = "lambda:InvokeFunction"
  function_name  = aws_lambda_function.organization_welcome[0].function_name
  principal      = "cognito-idp.amazonaws.com"
  source_arn     = aws_cognito_user_pool.development.arn
  source_account = data.aws_caller_identity.branding[0].account_id
}

output "organization_logos_bucket" {
  value = var.enable_organization_branding ? aws_s3_bucket.organization_logos[0].bucket : null
}
