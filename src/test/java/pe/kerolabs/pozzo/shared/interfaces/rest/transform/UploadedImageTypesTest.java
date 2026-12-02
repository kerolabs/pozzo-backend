package pe.kerolabs.pozzo.shared.interfaces.rest.transform;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Uploaded images: the format comes from the bytes, not from the declared type")
class UploadedImageTypesTest {

    @Test
    void recognizesJpegPngAndWebp() {
        assertThat(UploadedImageTypes.typeOf(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0}))
                .isEqualTo("image/jpeg");
        assertThat(UploadedImageTypes.typeOf(new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'}))
                .isEqualTo("image/png");
        assertThat(UploadedImageTypes.typeOf("RIFF\0\0\0\0WEBPVP8 ".getBytes(StandardCharsets.US_ASCII)))
                .isEqualTo("image/webp");
    }

    @Test
    void returnsNullForAFileThatIsNotAnImage() {
        assertThat(UploadedImageTypes.typeOf("%PDF-1.7".getBytes(StandardCharsets.US_ASCII))).isNull();
        assertThat(UploadedImageTypes.typeOf("RIFF\0\0\0\0WAVE".getBytes(StandardCharsets.US_ASCII))).isNull();
        assertThat(UploadedImageTypes.typeOf(new byte[]{(byte) 0xFF})).isNull();
        assertThat(UploadedImageTypes.typeOf(new byte[0])).isNull();
    }
}
