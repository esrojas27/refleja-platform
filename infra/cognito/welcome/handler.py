"""Brand Cognito admin invitations without receiving or generating real passwords."""
import html
import json
import os
import pathlib
import re
import uuid

ROOT = pathlib.Path(__file__).parent
TEMPLATE = (ROOT / "welcome.html.tftpl").read_text(encoding="utf-8")
PASSWORD = (ROOT / "invitation.html.tftpl").read_text(encoding="utf-8")
TOKEN = re.compile(r"\$\{([a-z_]+)}")
GUIDE = "https://drive.google.com/file/d/1kky3u0KHF4fN1g1DALHx6wT2Nexi-pVA/view?usp=sharing"


def substitute(template, values):
    return TOKEN.sub(lambda match: values[match.group(1)], template)


def handler(event, context):
    if event.get("triggerSource") != "CustomMessage_AdminCreateUser":
        return event
    request = event["request"]
    metadata = request.get("clientMetadata") or {}
    assets = html.escape(os.environ["ASSETS_BASE"], quote=True)
    brand = ""
    # The gateway obtains the organization from the stored invitation, never from a browser logo URL.
    try:
        organization = str(uuid.UUID(metadata.get("organizationId", "")))
        key = metadata.get("organizationLogoKey", "")
        if re.fullmatch(r"logos/" + re.escape(organization) + r"/[a-f0-9-]{36}\.(png|jpg)", key):
            url = html.escape(os.environ["LOGO_BASE"].rstrip("/") + "/" + key, quote=True)
            name = html.escape(metadata.get("organizationName", "")[:255], quote=True)
            brand = ('<td class="brand-cell" width="50%" align="center" style="padding:0 18px 0 0;border-right:2px solid #082a55">'
                     f'<img src="{url}" alt="{name}" width="220" style="display:block;margin:0 auto;width:auto;max-width:220px;max-height:90px;height:auto"></td>')
    except (ValueError, TypeError, AttributeError):
        pass  # A legacy send without organization context receives the generic Refleja design.
    recipient = html.escape(metadata.get("recipientName", "")[:511], quote=True)
    portal = os.environ["PORTAL_URL"].rstrip("/")
    requested_portal = metadata.get("portalOrigin", "")
    allowed_portals = json.loads(os.environ.get("ALLOWED_PORTAL_ORIGINS", "[]"))
    if requested_portal in allowed_portals:
        portal = requested_portal.rstrip("/")
    password = substitute(PASSWORD, {"assets_base": assets}).replace("{####}", html.escape(request["codeParameter"], quote=True))
    message = substitute(TEMPLATE, {
        "organization_brand": brand,
        "recipient_greeting": f"Hola, <strong>{recipient}</strong>:" if recipient else "¡Tu espacio ya está disponible!",
        "intro": "Tienes una invitación para participar en la plataforma. Ingresa con estos datos:",
        "account_email": html.escape(request["usernameParameter"], quote=True),
        "temporary_password_row": password,
        "access_instructions": "Al ingresar por primera vez, elige una nueva clave y acepta tu invitación.",
        "invitation_url": html.escape(portal + "/invitations", quote=True),
        "assets_base": assets,
        "guide_url": html.escape(GUIDE, quote=True),
        "support_email": "marcayconexion@paularojas.com.co",
    })
    if len(message) > 19000:
        raise ValueError("Welcome message exceeds safe template size")
    event.setdefault("response", {}).update(emailSubject="Tu invitación a Refleja Tu Interior", emailMessage=message)
    return event
