package com.reflejatuinterior.identity.infrastructure.aws;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** Offline preview of the actual renderer. Does not create users or send mail. */
public final class WelcomeEmailPreview {
    private WelcomeEmailPreview() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Pass the preview output directory.");
        Path output = Path.of(args[0]);
        Files.createDirectories(output);
        Path repo = Path.of("").toAbsolutePath().getParent().getParent(); // Run from apps/api.
        String assets = repo.resolve("apps/web/public/email/welcome-v1").toUri().toString().replaceAll("/+$", "");
        String accessUrl = "https://reflejati.com/invitations";
        String email = "ana.martinez@example.test";
        String existing = CollaboratorWelcomeEmail.html("Ana Martínez", email, accessUrl)
                .replace("https://reflejati.com/email/welcome-v1", assets);
        Files.writeString(output.resolve("Cuenta_existente.html"), existing, StandardCharsets.UTF_8);
        Files.writeString(output.resolve("Cuenta_existente.txt"), CollaboratorWelcomeEmail.text("Ana Martínez", email, accessUrl), StandardCharsets.UTF_8);
        String fragment = Files.readString(repo.resolve("infra/cognito/invitation.html.tftpl"))
                .replace("${assets_base}", assets).replace("{####}", "Ejemplo9!Temporal");
        String fresh = CollaboratorWelcomeEmail.render(Map.of(
                "recipient_greeting", "¡Tu espacio ya está disponible!",
                "intro", "Tienes una invitación para participar en la plataforma. Ingresa con estos datos:",
                "account_email", email,
                "temporary_password_row", fragment,
                "access_instructions", "Al ingresar por primera vez, elige una nueva clave y acepta tu invitación.",
                "invitation_url", accessUrl,
                "assets_base", assets,
                "guide_url", CollaboratorWelcomeEmail.GUIDE_URL.replace("&", "&amp;"),
                "support_email", CollaboratorWelcomeEmail.SUPPORT_EMAIL,
                "organization_brand", ""));
        Files.writeString(output.resolve("Cuenta_nueva.html"), fresh, StandardCharsets.UTF_8);
    }
}
