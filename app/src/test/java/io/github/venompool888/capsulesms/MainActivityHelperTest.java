package io.github.venompool888.capsulesms;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class MainActivityHelperTest {
    @Test public void resolveSimLabelFallsBackToDisplayNameCarrierNameThenSlot() {
        assertEquals("+8613800000000", MainActivity.resolveSimLabel(
                " +8613800000000 ", "主卡", "China Mobile", 1));
        assertEquals("主卡", MainActivity.resolveSimLabel(
                "   ", "主卡", "China Mobile", 1));
        assertEquals("China Mobile", MainActivity.resolveSimLabel(
                null, "", "China Mobile", 2));
        assertEquals("SIM 2", MainActivity.resolveSimLabel(
                null, null, "  ", 2));
    }
}
