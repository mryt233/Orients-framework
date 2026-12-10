// 作者：mryt233
package cn.blockforge.orient.framework.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ScrollMetricsTest {
    @Test
    void proportionalThumbAndDragRoundTrip() {
        var m = new ScrollMetrics(400, 100, 75, 80, 10);
        assertEquals(300, m.maxScroll());
        assertEquals(75, m.scroll());
        assertEquals(20, m.thumbHeight());
        assertEquals(15, m.thumbOffset());
        assertEquals(75, m.scrollForThumbOffset(m.thumbOffset()));
        assertEquals(150, m.scrollForDragDelta(15));
        assertEquals(0, m.scrollForDragDelta(-100));
        assertEquals(300, m.scrollForDragDelta(100));
    }

    @Test
    void clampWorksAtAndBeyondBothEnds() {
        var m = new ScrollMetrics(100, 40, Double.POSITIVE_INFINITY, 20, 0);
        assertEquals(60, m.scroll());
        assertEquals(12, m.thumbOffset());
        assertEquals(0, m.clampScroll(Double.NEGATIVE_INFINITY));
        assertEquals(20, m.clampScroll(20));
        assertEquals(60, m.clampScroll(60.1));
        assertEquals(0, new ScrollMetrics(100, 40, -5, 20, 0).thumbOffset());
    }

    @Test
    void minimumThumbChangesTravelAndIsBoundedByTrack() {
        var m = new ScrollMetrics(400, 100, 150, 80, 32);
        assertEquals(32, m.thumbHeight());
        assertEquals(24, m.thumbOffset());
        assertEquals(300, m.scrollForThumbOffset(48));
        var noTravel = new ScrollMetrics(400, 100, 70, 80, 120);
        assertEquals(80, noTravel.thumbHeight());
        assertEquals(0, noTravel.thumbOffset());
        assertEquals(70, noTravel.scrollForThumbOffset(10));
        assertEquals(70, noTravel.scrollForDragDelta(-10));
    }

    @Test
    void contentFittingInViewportDoesNotScroll() {
        for (double content : new double[]{-10, 0, 60, 100}) {
            var m = new ScrollMetrics(content, 100, 25, 40, 100);
            assertEquals(0, m.maxScroll());
            assertEquals(0, m.scroll());
            assertEquals(40, m.thumbHeight());
            assertEquals(0, m.thumbOffset());
            assertEquals(0, m.scrollForDragDelta(10));
        }
    }

    @Test
    void nonPositiveViewportSuppressesScrollAndThumb() {
        for (double viewport : new double[]{0, -1}) {
            var m = new ScrollMetrics(500, viewport, 20, 40, 10);
            assertEquals(0, m.maxScroll());
            assertEquals(0, m.thumbHeight());
            assertEquals(0, m.thumbOffset());
            assertEquals(0, m.scrollForThumbOffset(30));
        }
    }

    @Test
    void nonPositiveTrackDisablesDragNotContentScroll() {
        for (double track : new double[]{0, -1}) {
            var m = new ScrollMetrics(500, 100, 42, track, 20);
            assertEquals(400, m.maxScroll());
            assertEquals(0, m.thumbHeight());
            assertEquals(0, m.thumbOffset());
            assertEquals(100, m.clampScroll(100));
            assertEquals(42, m.scrollForDragDelta(10));
        }
        assertEquals(10, new ScrollMetrics(200, 100, 0, 20, -5).thumbHeight());
    }

    @Test
    void invalidNumbersAreNotSilentlyPropagated() {
        assertThrows(IllegalArgumentException.class, () -> new ScrollMetrics(Double.NaN, 100, 0, 40, 0));
        assertThrows(IllegalArgumentException.class, () -> new ScrollMetrics(100, Double.POSITIVE_INFINITY, 0, 40, 0));
        assertThrows(IllegalArgumentException.class, () -> new ScrollMetrics(100, 10, Double.NaN, 40, 0));
        assertThrows(IllegalArgumentException.class, () -> new ScrollMetrics(100, 10, 0, 40, Double.NEGATIVE_INFINITY));
        var m = new ScrollMetrics(200, 100, 0, 40, 0);
        assertThrows(IllegalArgumentException.class, () -> m.clampScroll(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> m.scrollForThumbOffset(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> m.scrollForDragDelta(Double.NaN));
    }

    @Test
    void hugeFiniteDimensionsDoNotOverflowTheRatios() {
        double size = Double.MAX_VALUE;
        var m = new ScrollMetrics(size, size / 4, size / 4, size / 2, 0);
        assertEquals(size / 8, m.thumbHeight());
        assertTrue(Double.isFinite(m.thumbOffset()));
        assertEquals(m.scroll() / size, m.scrollForThumbOffset(m.thumbOffset()) / size, 1e-14);
        assertEquals(m.scroll(), m.scrollForDragDelta(0));
    }
}
