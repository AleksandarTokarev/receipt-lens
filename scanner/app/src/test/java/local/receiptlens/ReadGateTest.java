package local.receiptlens;

import org.junit.Test;
import static org.junit.Assert.*;

public class ReadGateTest {
    @Test public void matchBinaryEvenWithAMissedFrameThenStop() {
        ReadGate gate = new ReadGate();
        byte[] data = {0, -1, -128, 12};
        assertFalse(gate.accept(data, 1));
        assertFalse(gate.accept(null, 55));
        assertTrue(gate.accept(data.clone(), 260));
        assertFalse(gate.accept(data, 350));
        assertFalse(gate.accept(data, 370));
    }

    @Test public void differentAndExpiredReadsCannotConfirm() {
        ReadGate gate = new ReadGate();
        assertFalse(gate.accept(new byte[0], 0));
        assertFalse(gate.accept(new byte[]{1}, 100));
        assertFalse(gate.accept(new byte[]{2}, 120));
        assertFalse(gate.accept(new byte[]{1}, 200));
        assertFalse(gate.accept(new byte[]{1}, 1701));
        assertTrue(gate.accept(new byte[]{1}, 1710));
    }

    @Test public void copiesInputAndClearsOnReset() {
        ReadGate gate = new ReadGate();
        byte[] data = {4};
        assertFalse(gate.accept(data, 1));
        data[0] = 9;
        assertFalse(gate.accept(data, 2));
        gate.clear();
        assertFalse(gate.accept(data, 3));
        assertTrue(gate.accept(data, 4));
    }
}
