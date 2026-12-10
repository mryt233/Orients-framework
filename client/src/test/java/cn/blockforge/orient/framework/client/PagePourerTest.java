// 作者：mryt233
package cn.blockforge.orient.framework.client;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PagePourerTest {
    @Test
    void emptyListProducesNoBlankPage() {
        assertEquals(List.of(), PagePourer.paginate(List.<Integer>of(), Integer::intValue, 7));
    }

    @Test
    void oversizedBlockAlwaysGetsItsOwnPage() {
        assertEquals(List.of(new PagePourer.Page(0, 1)),
            PagePourer.paginate(List.of(12), Integer::intValue, 10));
        assertEquals(List.of(new PagePourer.Page(0, 1), new PagePourer.Page(1, 2),
                new PagePourer.Page(2, 3), new PagePourer.Page(3, 5)),
            PagePourer.paginate(List.of(2, 11, 12, 3, 4), Integer::intValue, 10));
    }

    @Test
    void exactFitAndCrossPageBoundariesPreserveOrder() {
        var heights = List.of(2, 3, 4, 2, 3, 5);
        var pages = PagePourer.paginate(heights, Integer::intValue, 5);
        assertEquals(List.of(new PagePourer.Page(0, 2), new PagePourer.Page(2, 3),
            new PagePourer.Page(3, 5), new PagePourer.Page(5, 6)), pages);
        assertEquals(heights, pages.stream()
            .flatMap(p -> heights.subList(p.fromInclusive(), p.toExclusive()).stream()).toList());
        assertThrows(UnsupportedOperationException.class, () -> pages.clear());
    }

    @Test
    void zeroHeightBlocksDoNotConsumeBudgetOrCreateSpuriousPage() {
        assertEquals(List.of(new PagePourer.Page(0, 3), new PagePourer.Page(3, 4)),
            PagePourer.paginate(List.of(0, 9, 0, 1), Integer::intValue, 9));
        assertEquals(List.of(new PagePourer.Page(0, 2)),
            PagePourer.paginate(List.of(0, 0), Integer::intValue, 9));
    }

    @Test
    void maxIntHeightsCannotOverflowTheBudgetCheck() {
        int cap = Integer.MAX_VALUE;
        assertEquals(List.of(new PagePourer.Page(0, 2), new PagePourer.Page(2, 3), new PagePourer.Page(3, 4)),
            PagePourer.paginate(List.of(cap - 1, 1, cap, 1), Integer::intValue, cap));
    }

    @Test
    void eachEntryOfASequentialListIsMeasuredExactlyOnce() {
        var items = new LinkedList<>(List.of("abc", "d", "efghij", "kl"));
        var seen = new ArrayList<String>();
        var result = PagePourer.paginate(items, item -> {
            seen.add(item);
            return item.length();
        }, 4);
        assertEquals(items, seen);
        assertEquals(List.of(new PagePourer.Page(0, 2), new PagePourer.Page(2, 3), new PagePourer.Page(3, 4)), result);
    }

    @Test
    void nonPositivePageAndNegativeItemHeightsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> PagePourer.paginate(List.of(), i -> 0, 0));
        assertThrows(IllegalArgumentException.class, () -> PagePourer.paginate(List.of(1), Integer::intValue, -3));
        assertThrows(IllegalArgumentException.class, () -> PagePourer.paginate(List.of(1, -2), Integer::intValue, 10));
    }
}
