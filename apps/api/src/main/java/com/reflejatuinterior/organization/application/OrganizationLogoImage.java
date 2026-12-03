package com.reflejatuinterior.organization.application;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import com.reflejatuinterior.organization.OrganizationBranding.InvalidLogo;

/** Bounded image decode and re-encoding; ignores names/MIME claimed by the browser. */
public record OrganizationLogoImage(byte[] bytes, String extension, String contentType) {
    public static final int MAX_BYTES = 2 * 1024 * 1024;
    public static OrganizationLogoImage read(byte[] input) {
        if (input == null || input.length == 0 || input.length > MAX_BYTES) throw new InvalidLogo();
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(input))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw new InvalidLogo();
            var reader = readers.next();
            try {
                String format = reader.getFormatName().toLowerCase(java.util.Locale.ROOT);
                if (!format.equals("png") && !format.equals("jpeg")) throw new InvalidLogo();
                reader.setInput(stream, true, true);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > 2048 || height > 2048) throw new InvalidLogo();
                var decoded = reader.read(0);
                var canvas = new java.awt.image.BufferedImage(600, 200, java.awt.image.BufferedImage.TYPE_INT_ARGB);
                var graphics = canvas.createGraphics();
                try {
                    graphics.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                    double scale = Math.min(600.0 / width, 200.0 / height);
                    int scaledWidth = Math.max(1, (int)Math.round(width * scale)), scaledHeight = Math.max(1, (int)Math.round(height * scale));
                    graphics.drawImage(decoded, (600-scaledWidth)/2, (200-scaledHeight)/2, scaledWidth, scaledHeight, null);
                } finally { graphics.dispose(); decoded.flush(); }
                var normalized = new ByteArrayOutputStream();
                if (!ImageIO.write(canvas, "png", normalized) || normalized.size() > MAX_BYTES) throw new InvalidLogo();
                canvas.flush();
                return new OrganizationLogoImage(normalized.toByteArray(), "png", "image/png");
            } finally { reader.dispose(); }
        } catch (InvalidLogo invalid) { throw invalid; }
        catch (Exception invalid) { throw new InvalidLogo(); }
    }
}
