package com.reflejatuinterior.identity.infrastructure.aws;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Organization-branded invitation for existing accounts; never includes passwords. */
final class CollaboratorWelcomeEmail {
    static final String GUIDE_URL = "https://drive.google.com/file/d/1kky3u0KHF4fN1g1DALHx6wT2Nexi-pVA/view?usp=sharing";
    static final String SUPPORT_EMAIL = "marcayconexion@paularojas.com.co";
    static final String SUBJECT = "Tu espacio en Refleja Tu Interior ya está disponible";
    private static final Pattern TOKEN = Pattern.compile("\\$\\{([a-z_]+)}");
    private static final String TEMPLATE = loadTemplate();

    private CollaboratorWelcomeEmail() {}

    static String text(String name, String email, String accessUrl) {
        return """
                Hola, %s:

                Te damos la bienvenida a Refleja Tu Interior.
                Tienes una invitación para participar en la plataforma.

                Cuenta de Refleja
                %s

                Ya tienes una cuenta. Ingresa con tu contraseña habitual y acepta tu invitación al programa.
                Para iniciar sesión, utiliza el correo en el que recibiste esta invitación.

                [INGRESAR A REFLEJA]
                %s

                Consulta la guía del colaborador:
                [VER GUÍA DEL COLABORADOR]
                %s

                Si necesitas ayuda, escribe a %s

                Equipo Refleja Tu Interior
                Tu historia, tu mayor diferencial.
                """.formatted(name, email, accessUrl, GUIDE_URL, SUPPORT_EMAIL);
    }

    static String html(String name, String email, String accessUrl) {
        return html(name, email, accessUrl, null);
    }

    static String html(String name, String email, String accessUrl, com.reflejatuinterior.organization.OrganizationBranding.Logo logo) {
        URI uri = URI.create(accessUrl);
        String assets = ("localhost".equals(uri.getHost()) ? URI.create("https://reflejati.com") : uri).resolve("/email/welcome-v1").toString();
        return render(Map.of(
                "recipient_greeting", "Hola, <strong>" + escapeHtml(name) + "</strong>:",
                "intro", "Tienes una invitación para participar en la plataforma.",
                "account_email", escapeHtml(email),
                "temporary_password_row", "",
                "access_instructions", "Ya tienes una cuenta. Ingresa con tu contraseña habitual y acepta tu invitación al programa.",
                "invitation_url", escapeHtml(accessUrl),
                "assets_base", escapeHtml(assets),
                "guide_url", escapeHtml(GUIDE_URL),
                "support_email", SUPPORT_EMAIL,
                "organization_brand", logo == null ? "" : organizationBrand(logo)));
    }

    private static String organizationBrand(com.reflejatuinterior.organization.OrganizationBranding.Logo logo) {
        return "<td class=\"brand-cell\" width=\"50%\" align=\"center\" style=\"padding:0 18px 0 0;border-right:2px solid #082a55\">"
                + "<img src=\"" + escapeHtml(logo.url()) + "\" alt=\"" + escapeHtml(logo.organizationName())
                + "\" width=\"220\" style=\"display:block;margin:0 auto;width:auto;max-width:220px;max-height:90px;height:auto\"></td>";
    }

    // Single-pass interpolation prevents recipient text from becoming template markup.
    static String render(Map<String, String> values) {
        Matcher matcher = TOKEN.matcher(TEMPLATE);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String value = values.get(matcher.group(1));
            if (value == null) throw new IllegalArgumentException("Missing welcome template value: " + matcher.group(1));
            matcher.appendReplacement(result, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private static String loadTemplate() {
        try (var stream = CollaboratorWelcomeEmail.class.getResourceAsStream("/mail/welcome.html.tftpl")) {
            if (stream == null) throw new IllegalStateException("Welcome email template is missing");
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String escapeHtml(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
