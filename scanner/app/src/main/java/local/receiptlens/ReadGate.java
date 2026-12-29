package local.receiptlens;

import java.util.Arrays;

/** Owned by one camera session. Ignore missed frames, but never mix different payloads. */
final class ReadGate {
    private byte[] candidate;
    private long seenAt;
    private boolean done;

    boolean accept(byte[] bytes, long timeMs) {
        if (done || bytes == null || bytes.length == 0) return false;
        if (candidate != null && timeMs >= seenAt && timeMs - seenAt <= 1500
                && Arrays.equals(bytes, candidate)) {
            clear();
            done = true;
            return true;
        }
        clear();
        candidate = bytes.clone();
        seenAt = timeMs;
        return false;
    }

    void clear() {
        if (candidate != null) Arrays.fill(candidate, (byte) 0);
        candidate = null;
    }
}
