// 作者：mryt233
package cn.blockforge.orient.framework.pure;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RegistrationWindowC1Test {
    @Test void enqueueFailureReleasesOnlyOriginalReservation() {
        var window = new RegistrationWindow();
        var queue = new ArrayList<String>();
        var error = assertThrows(IllegalStateException.class, () -> window.enqueue("table", "test:id", "owner",
            () -> false, () -> "value", v -> { throw new IllegalArgumentException("failed"); }, queue));
        assertTrue(error.getMessage().contains("owner=owner"));
        assertTrue(queue.isEmpty());
        assertEquals("value", window.enqueue("table", "test:id", "owner", () -> false, () -> "value", v -> v, queue));
        assertEquals(List.of("value"), window.closeAndDrain("table", queue));
        assertTrue(queue.isEmpty());
        assertThrows(IllegalStateException.class, () -> window.claim("table", "test:other", "owner", false));
    }

    @Test void anOldReservationCannotReleaseNewOwner() {
        var window = new RegistrationWindow();
        var old = window.reserve("table", "test:id", "old", () -> false);
        window.release(old);
        window.claim("table", "test:id", "new", false);
        window.release(old);
        assertTrue(assertThrows(IllegalStateException.class, () -> window.claim("table", "test:id", "third", false))
            .getCause().getMessage().contains("new"));
    }

    @Test void sealingDoesNotDropAnInFlightEnqueue() throws Exception {
        var window = new RegistrationWindow();
        var queue = new ArrayList<String>();
        var inside = new CountDownLatch(1);
        var contest = new CountDownLatch(1);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var producer = threads.submit(() -> window.enqueue("table", "test:id", "owner", () -> false, () -> {
                inside.countDown();
                await(contest);
                return "first";
            }, v -> v, queue));
            await(inside);
            var closer = threads.submit(() -> {
                contest.countDown();
                return window.closeAndDrain("table", queue);
            });
            assertEquals("first", producer.get(5, TimeUnit.SECONDS));
            var snapshot = closer.get(5, TimeUnit.SECONDS);
            assertEquals(List.of("first"), snapshot);
            assertThrows(UnsupportedOperationException.class, snapshot::clear);
            assertTrue(queue.isEmpty());
        }
    }

    @Test void immediatePreparationFailureIsRecoverableButNativeFailureClosesWindow() {
        var window = new RegistrationWindow();
        assertThrows(IllegalStateException.class, () -> window.registerNow("table", "test:id", "owner", () -> false,
            () -> null, value -> fail("null cannot be written")));
        assertEquals("holder", window.registerNow("table", "test:id", "owner", () -> false, () -> "value", v -> "holder"));
        var nativeFailure = new IllegalArgumentException("native");
        var error = assertThrows(IllegalStateException.class, () -> window.registerNow("table", "test:second", "owner",
            () -> false, () -> "value", value -> { throw nativeFailure; }));
        assertSame(nativeFailure, error.getCause());
        assertTrue(error.getMessage().contains("registry=table, id=test:second, owner=owner, phase=register"));
        assertThrows(IllegalStateException.class, () -> window.claim("another", "test:third", "owner", false));
    }

    private static void await(CountDownLatch latch) {
        try { assertTrue(latch.await(5, TimeUnit.SECONDS)); }
        catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new AssertionError(error); }
    }
}
