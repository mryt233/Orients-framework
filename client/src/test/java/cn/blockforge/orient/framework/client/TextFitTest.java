// 作者：mryt233
package cn.blockforge.orient.framework.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TextFitTest {
    @Test
    void shortExactAndEmptyTextAreNotScaled() {
        assertEquals(1F, TextFit.scaleFor(9, 10, 0));
        assertEquals(1F, TextFit.scaleFor(10, 10, 0.6F));
        assertEquals(1F, TextFit.scaleFor(0, 10, 0));
    }

    @Test
    void longTextScalesProportionallyWithZeroFloor() {
        assertEquals(0.25F, TextFit.scaleFor(80, 20, 0));
        assertEquals(1F / Integer.MAX_VALUE, TextFit.scaleFor(Integer.MAX_VALUE, 1, 0));
    }

    @Test
    void requestedFloorWinsOnlyWhenHigherThanTheFit() {
        assertEquals(0.6F, TextFit.scaleFor(80, 20, 0.6F));
        assertEquals(0.75F, TextFit.scaleFor(80, 60, 0.6F));
        assertEquals(1F, TextFit.scaleFor(80, 20, 1.2F));
    }

    @Test
    void nonPositiveAvailableWidthTakesPrecedenceOverFloor() {
        assertEquals(0F, TextFit.scaleFor(100, 0, 0.6F));
        assertEquals(0F, TextFit.scaleFor(0, 0, 0));
        assertEquals(0F, TextFit.scaleFor(100, -4, 1));
    }

    @Test
    void invalidFloorsAreRejectedEvenForShortTextOrNoSpace() {
        for (float floor : new float[]{-0.01F, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> TextFit.scaleFor(4, 8, floor));
            assertThrows(IllegalArgumentException.class, () -> TextFit.scaleFor(4, 0, floor));
        }
    }
}
