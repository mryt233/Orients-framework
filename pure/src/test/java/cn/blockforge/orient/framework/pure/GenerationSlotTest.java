// 作者：mryt233
package cn.blockforge.orient.framework.pure;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GenerationSlotTest {
    private record Key(String value) {}

    @Test void equalKeysAreIndependentAndOnlyAcceptedOnce() {
        var slot = new GenerationSlot<Key, String>("initial");
        var a = new Key("same");
        var b = new Key("same");
        assertEquals(a, b);
        assertTrue(slot.stage(slot.ticket(), a, "a"));
        assertTrue(slot.stage(slot.ticket(), b, "b"));
        assertFalse(slot.accept(new Key("same")));
        assertEquals(new GenerationSlot.Snapshot<>("initial", 0), slot.snapshot());
        assertTrue(slot.accept(b));
        assertFalse(slot.accept(b));
        assertEquals(new GenerationSlot.Snapshot<>("b", 1), slot.snapshot());
        assertTrue(slot.accept(a));
        assertEquals(new GenerationSlot.Snapshot<>("a", 2), slot.snapshot());
    }

    @Test void expiredAndForeignTicketsCannotPublishAfterStopOrReset() {
        var slot = new GenerationSlot<Key, String>("initial");
        var key = new Key("old");
        var stale = slot.ticket();
        assertTrue(slot.stage(stale, key, "unaccepted"));
        slot.clear();
        assertNull(slot.snapshot());
        assertNull(slot.ticket());
        assertFalse(slot.stage(stale, key, "late"));
        assertFalse(slot.accept(key));
        slot.reset("fresh");
        assertFalse(slot.stage(stale, key, "late again"));
        assertFalse(slot.stage(new GenerationSlot<Key, String>("other").ticket(), key, "other"));
        assertFalse(slot.accept(key));
        assertEquals(new GenerationSlot.Snapshot<>("fresh", 0), slot.snapshot());
    }

    @Test void concurrentAcceptancePublishesExactlyOneMatchedPair() throws Exception {
        var slot = new GenerationSlot<Key, Integer>(0);
        var go = new CountDownLatch(1);
        var key = new Key("shared");
        assertTrue(slot.stage(slot.ticket(), key, 1));
        try (var threads = Executors.newFixedThreadPool(2)) {
            var a = threads.submit(() -> { assertTrue(go.await(5, TimeUnit.SECONDS)); return slot.accept(key); });
            var b = threads.submit(() -> { assertTrue(go.await(5, TimeUnit.SECONDS)); return slot.accept(key); });
            go.countDown();
            assertNotEquals(a.get(5, TimeUnit.SECONDS), b.get(5, TimeUnit.SECONDS));
        }
        assertEquals(new GenerationSlot.Snapshot<>(1, 1), slot.snapshot());
    }
}
