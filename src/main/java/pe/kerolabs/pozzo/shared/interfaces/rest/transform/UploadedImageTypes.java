package pe.kerolabs.pozzo.shared.interfaces.rest.transform;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Recognizes the format of an uploaded image from its first bytes.
 *
 * <p>The media type of the multipart part is not trusted: some HTTP clients send every file as
 * {@code application/octet-stream}, and a client can also declare a type that does not match the file.
 * The image endpoints pass the recognized type on, so the rules and the storage see what the file really is.</p>
 */
@NullMarked
public final class UploadedImageTypes {

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G'};
    private static final byte[] RIFF = "RIFF".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] WEBP = "WEBP".getBytes(StandardCharsets.US_ASCII);

    private UploadedImageTypes() {
    }

    /**
     * Returns the media type of the image.
     *
     * @param content the bytes of the uploaded file
     * @return image/jpeg, image/png or image/webp, or null when the file is none of them
     */
    public static @Nullable String typeOf(byte[] content) {
        if (startsWith(content, 0, JPEG)) {
            return "image/jpeg";
        }
        if (startsWith(content, 0, PNG)) {
            return "image/png";
        }
        if (startsWith(content, 0, RIFF) && startsWith(content, 8, WEBP)) {
            return "image/webp";
        }
        return null;
    }

    private static boolean startsWith(byte[] content, int offset, byte[] signature) {
        return content.length >= offset + signature.length
                && Arrays.equals(content, offset, offset + signature.length, signature, 0, signature.length);
    }
}
