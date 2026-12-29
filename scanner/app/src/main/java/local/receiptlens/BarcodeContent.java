package local.receiptlens;

import android.util.Base64;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;

/** Scan data lives in the activity's in-memory model, never in a saved-state bundle. */
final class BarcodeContent {
    final String base64;
    final String text;
    final int length;
    final boolean live, corrected;

    BarcodeContent(byte[] bytes, boolean live, boolean corrected) {
        this.live = live;
        this.corrected = corrected;
        length = bytes.length;
        base64 = Base64.encodeToString(bytes, Base64.NO_WRAP);
        text = readable(bytes);
    }

    private static String readable(byte[] bytes) {
        try {
            String value = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                if ((Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t')
                        || Character.getType(c) == Character.FORMAT) return null;
            }
            return value.trim().isEmpty() ? null : value;
        } catch (CharacterCodingException e) {
            return null;
        }
    }
}
