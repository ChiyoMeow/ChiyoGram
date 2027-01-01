package io.github.chiyomeow.chiyogram.utils.text;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Decodes byte payloads as strict UTF-8 text, falling back to unpadded Base64 for binary payloads.
 */
public final class BinaryTextUtils {

    private BinaryTextUtils() {
    }

    public static String getTextOrBase64(byte[] data) {
        if (data == null || data.length == 0) {
            return "";
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data))
                    .toString();
        } catch (CharacterCodingException e) {
            return Base64.getEncoder().withoutPadding().encodeToString(data);
        }
    }
}
