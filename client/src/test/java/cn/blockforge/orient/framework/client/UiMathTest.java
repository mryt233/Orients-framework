// 作者：mryt233
package cn.blockforge.orient.framework.client;

import org.junit.jupiter.api.Test;

import java.util.function.DoubleUnaryOperator;

import static org.junit.jupiter.api.Assertions.*;

class UiMathTest {
    @Test
    void hitUsesHalfOpenBounds() {
        assertTrue(UiMath.hit(-2, 3, -2, 3, 4, 5));
        assertTrue(UiMath.hit(1.99, 7.99, -2, 3, 4, 5));
        assertFalse(UiMath.hit(2, 3, -2, 3, 4, 5));
        assertFalse(UiMath.hit(-2, 8, -2, 3, 4, 5));
        assertFalse(UiMath.hit(-2.01, 3, -2, 3, 4, 5));
    }

    @Test
    void emptyRectanglesAndNonNumericCoordinatesDoNotHit() {
        assertFalse(UiMath.hit(0, 0, 0, 0, 0, 1));
        assertFalse(UiMath.hit(0, 0, 0, 0, 1, -1));
        assertFalse(UiMath.hit(Double.NaN, 0, 0, 0, 1, 1));
        assertFalse(UiMath.hit(0, Double.POSITIVE_INFINITY, 0, 0, 1, 1));
    }

    @Test
    void rectangleEndpointsCannotOverflowAnInt() {
        double outsideInt = (double) Integer.MAX_VALUE + 0.5;
        assertTrue(UiMath.hit(outsideInt, outsideInt, Integer.MAX_VALUE, Integer.MAX_VALUE, 1, 1));
        assertFalse(UiMath.hit(outsideInt + 0.5, outsideInt, Integer.MAX_VALUE, Integer.MAX_VALUE, 1, 1));
    }

    @Test
    void shadeClampsRgbButPreservesAlpha() {
        assertEquals(0x78402000, UiMath.shade(0x78814001, 0.5));
        assertEquals(0x78FF8002, UiMath.shade(0x78814001, 2));
        assertEquals(0x78000000, UiMath.shade(0x78814001, -2));
    }

    @Test
    void alphaClampsAlphaButPreservesRgb() {
        assertEquals(0x42814001, UiMath.alpha(0x85814001, 0.5));
        assertEquals(0xFF814001, UiMath.alpha(0x85814001, 2));
        assertEquals(0x00814001, UiMath.alpha(0x85814001, 0));
    }

    @Test
    void mixClampsRatioWithoutChangingEitherEndpoint() {
        int a = 0x00123456;
        int b = 0xAE654321;
        assertEquals(a, UiMath.mixClamped(a, b, -5));
        assertEquals(a, UiMath.mixClamped(a, b, 0));
        assertEquals(b, UiMath.mixClamped(a, b, 1));
        assertEquals(b, UiMath.mixClamped(a, b, Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> UiMath.mixClamped(a, b, Double.NaN));
    }

    @Test
    void mixRoundsAllArgbChannelsInsteadOfForcingOpacityOrTruncating() {
        assertEquals(0x80408001, UiMath.mixClamped(0xFF008000, 0x00807F01, 0.5));
    }

    @Test
    void phaseUsesFloorIncludingNegativeInput() {
        assertEquals(0.75, UiMath.frac(-2.25));
        assertEquals(0, UiMath.frac(-2));
        assertEquals(0.25, UiMath.frac(2.25));
    }

    @Test
    void easingAnchorsEndpointsAndBackOvershoots() {
        for (DoubleUnaryOperator f : new DoubleUnaryOperator[]{UiMath::easeOutCubic, UiMath::easeOutQuad,
            UiMath::easeInOutSine, UiMath::easeOutBack}) {
            assertEquals(0, f.applyAsDouble(0), 1e-15);
            assertEquals(1, f.applyAsDouble(1), 1e-15);
        }
        assertEquals(0.875, UiMath.easeOutCubic(0.5));
        assertEquals(0.75, UiMath.easeOutQuad(0.5));
        assertEquals(0.5, UiMath.easeInOutSine(0.5), 1e-15);
        assertTrue(UiMath.easeOutBack(0.75) > 1);
    }

    @Test
    void hashMatchesViewerRawDoubleBits() {
        // mod/viewer/screens.js 的原函数，由 DataView.getBigUint64 逐位读取。
        long[][] vectors = {
            {0, 0, 0x0000000000000000L},
            {1, 0, 0x3fe0428e3ac00000L},
            {0, 1, 0x3fe895b484a00000L},
            {1, 2, 0x3fec423cebe00000L},
            {-1, 1, 0x3fd7fe2b6c800000L},
            {1, -1, 0x3fe981f3dcc00000L},
            {-1, -1, 0x3fc5ca5df8800000L},
            {Integer.MAX_VALUE, Integer.MIN_VALUE, 0x3fe14bc32fa00000L},
            {Integer.MIN_VALUE, Integer.MAX_VALUE, 0x3fe13ecec3e00000L},
            {Integer.MIN_VALUE, Integer.MIN_VALUE, 0x0000000000000000L},
            {123456789, -987654321, 0x3fac5fe3ba000000L}
        };
        for (long[] vector : vectors) {
            int a = (int) vector[0];
            int b = (int) vector[1];
            double hash = UiMath.hash(a, b);
            assertTrue(hash >= 0 && hash < 1);
            assertEquals(vector[2], Double.doubleToRawLongBits(hash), () -> a + ", " + b);
        }
    }
}
