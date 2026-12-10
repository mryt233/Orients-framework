// 作者：mryt233
package cn.blockforge.orient.framework.loader.internal;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VillagerTradeDeclarationsTest {
    @Test void boundsAndNullsFailBeforeIdIsReserved() {
        var book = new VillagerTradeDeclarations<String, String, String>();
        for (int level : new int[]{0, 6}) {
            assertThrows(IllegalArgumentException.class, () -> book.declare("test:id", "farmer", level, "trade"));
        }
        assertThrows(NullPointerException.class, () -> book.declare(null, "farmer", 1, "trade"));
        assertThrows(NullPointerException.class, () -> book.declare("test:id", null, 1, "trade"));
        assertThrows(NullPointerException.class, () -> book.declare("test:id", "farmer", 1, null));
        assertTrue(book.declare("test:id", "farmer", 1, "trade"));
        assertTrue(book.declare("test:top", "farmer", 5, "trade"));
    }

    @Test void stableIdPicksFirstAndFrozenOrderCanBeReappliedOnEveryRebuild() {
        var book = new VillagerTradeDeclarations<String, String, String>();
        assertTrue(book.declare("test:id", "farmer", 1, "first"));
        assertFalse(book.declare("test:id", "farmer", 1, "second"));
        assertThrows(IllegalStateException.class, () -> book.declare("test:id", "farmer", 2, "changed"));
        assertThrows(IllegalStateException.class, () -> book.declare("test:id", "fisherman", 1, "changed"));
        var frozen = book.seal();
        assertEquals(1, frozen.size());
        assertEquals("first", frozen.getFirst().listing());
        assertSame(frozen, book.seal());
        for (int reload = 0; reload < 2; reload++) {
            var additions = new java.util.ArrayList<String>();
            book.apply("fisherman", (level, offer) -> fail("wrong profession"));
            book.apply("farmer", (level, offer) -> additions.add(level + ":" + offer));
            assertEquals(java.util.List.of("1:first"), additions);
        }
        assertThrows(UnsupportedOperationException.class, frozen::clear);
        assertThrows(IllegalStateException.class, () -> book.declare("test:new", "farmer", 1, "late"));
    }
}
