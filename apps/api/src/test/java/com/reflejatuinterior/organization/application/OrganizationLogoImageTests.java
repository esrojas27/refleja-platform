package com.reflejatuinterior.organization.application;

import static org.assertj.core.api.Assertions.*;
import com.reflejatuinterior.organization.OrganizationBranding.InvalidLogo;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class OrganizationLogoImageTests {
    @Test void validatesAndNormalizesRealPngAndJpegRegardlessOfFileName() throws Exception {
        for (String format : new String[]{"png", "jpeg"}) {
            var output = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(180, 60, BufferedImage.TYPE_INT_RGB), format, output);
            var image = OrganizationLogoImage.read(output.toByteArray());
            assertThat(image.contentType()).isEqualTo("image/png");
            var normalized=ImageIO.read(new java.io.ByteArrayInputStream(image.bytes()));
            assertThat(normalized.getWidth()).isEqualTo(600);
            assertThat(normalized.getHeight()).isEqualTo(200);
        }
    }
    @Test void rejectsEmptyOversizedExecutableAndSvgContent() {
        for (byte[] invalid : new byte[][]{new byte[0], new byte[OrganizationLogoImage.MAX_BYTES+1],
                "<svg xmlns='http://www.w3.org/2000/svg'><script>alert(1)</script></svg>".getBytes(),
                "%PDF-1.7 fake image".getBytes()}) {
            assertThatThrownBy(() -> OrganizationLogoImage.read(invalid)).isInstanceOf(InvalidLogo.class);
        }
    }
    @Test void rejectsOversizedPixelDimensionsBeforeDecoding() throws Exception {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2049, 1, BufferedImage.TYPE_INT_RGB), "png", output);
        assertThatThrownBy(() -> OrganizationLogoImage.read(output.toByteArray())).isInstanceOf(InvalidLogo.class);
    }
}
