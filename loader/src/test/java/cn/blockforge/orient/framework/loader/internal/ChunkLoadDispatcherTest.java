// 作者：mryt233
package cn.blockforge.orient.framework.loader.internal;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChunkLoadDispatcherTest {
    private record Token(String value) {}

    @Test void serverAndLevelIdentityDedupFifoAndPerTickBudget() {
        var dispatch = new ChunkLoadDispatcher<Token, Token, Long>(2);
        var a = new Token("server");
        var b = new Token("server");
        var level1 = new Token("dimension");
        var level2 = new Token("dimension");
        var levels = new ArrayList<Token>();
        var coords = new ArrayList<Long>();
        dispatch.subscribe((level, chunk) -> { levels.add(level); coords.add(chunk); });
        dispatch.offer(a, level1, 99); // 尚未开服无效。
        dispatch.open(a);
        dispatch.open(b);
        dispatch.offer(a, level1, 1);
        dispatch.offer(a, level1, 1);
        dispatch.offer(a, level2, 1);
        dispatch.offer(a, level2, 2);
        dispatch.offer(b, level2, 3);
        dispatch.drain(a, (level, pos) -> pos, (level, error) -> fail(error));
        assertEquals(List.of(1L, 1L), coords);
        assertSame(level1, levels.get(0));
        assertSame(level2, levels.get(1));
        dispatch.drain(b, (level, pos) -> pos, (level, error) -> fail(error));
        dispatch.drain(a, (level, pos) -> pos, (level, error) -> fail(error));
        assertEquals(List.of(1L, 1L, 3L, 2L), coords);
    }

    @Test void notLoadedIsSkippedOrdinaryExceptionIsIsolatedAndLaterLoadIsIndependent() {
        var dispatcher = new ChunkLoadDispatcher<Object, Object, Long>(8);
        var server = new Object();
        var level = new Object();
        var delivered = new ArrayList<Long>();
        var warnings = new ArrayList<RuntimeException>();
        var failure = new IllegalStateException("first subscriber");
        dispatcher.subscribe((ignored, chunk) -> { if (chunk == 2) throw failure; });
        dispatcher.subscribe((ignored, chunk) -> delivered.add(chunk));
        dispatcher.open(server);
        dispatcher.offer(server, level, 1);
        dispatcher.offer(server, level, 2);
        dispatcher.offer(server, level, 3);
        dispatcher.drain(server, (ignored, pos) -> pos == 1 ? null : pos, (ignored, error) -> warnings.add(error));
        assertEquals(List.of(2L, 3L), delivered);
        assertEquals(List.of(failure), warnings);
        dispatcher.offer(server, level, 1);
        dispatcher.drain(server, (ignored, pos) -> pos, (ignored, error) -> fail(error));
        assertEquals(List.of(2L, 3L, 1L), delivered);
    }

    @Test void stopDropsPendingAndLateOffersButLeavesOtherServersAlone() {
        var dispatcher = new ChunkLoadDispatcher<Object, Object, Long>(2);
        var server = new Object();
        var other = new Object();
        var level = new Object();
        var got = new ArrayList<Long>();
        dispatcher.subscribe((ignored, pos) -> {
            got.add(pos);
            if (pos == 1) {
                dispatcher.stop(server);
                dispatcher.offer(server, level, 99);
            }
        });
        dispatcher.open(server);
        dispatcher.open(other);
        dispatcher.offer(server, level, 1);
        dispatcher.offer(server, level, 2);
        dispatcher.offer(server, level, 3);
        dispatcher.offer(other, level, 4);
        dispatcher.drain(server, (ignored, pos) -> pos, (ignored, error) -> fail(error));
        dispatcher.drain(server, (ignored, pos) -> fail("stopped"), (ignored, error) -> fail(error));
        dispatcher.drain(other, (ignored, pos) -> pos, (ignored, error) -> fail(error));
        assertEquals(List.of(1L, 4L), got);
    }

    @Test void coordinatesInTheCurrentBatchRemainDeduplicatedUntilDispatched() {
        var dispatcher = new ChunkLoadDispatcher<Object, Object, Long>(2);
        var server = new Object();
        var level = new Object();
        var got = new ArrayList<Long>();
        dispatcher.subscribe((ignored, pos) -> {
            got.add(pos);
            if (pos == 1) dispatcher.offer(server, level, 2);
        });
        dispatcher.open(server);
        dispatcher.offer(server, level, 1);
        dispatcher.offer(server, level, 2);
        dispatcher.drain(server, (ignored, pos) -> pos, (ignored, error) -> fail(error));
        dispatcher.drain(server, (ignored, pos) -> pos, (ignored, error) -> fail(error));
        assertEquals(List.of(1L, 2L), got);
    }

    @Test void fatalErrorPropagatesAndReentrantOffersWaitForNextTick() {
        var dispatcher = new ChunkLoadDispatcher<Object, Object, Long>(2);
        var server = new Object();
        var level = new Object();
        var got = new ArrayList<Long>();
        var fatal = new AssertionError("fatal");
        dispatcher.subscribe((ignored, pos) -> {
            got.add(pos);
            if (pos == 1) dispatcher.offer(server, level, 2);
            else throw fatal;
        });
        dispatcher.open(server);
        dispatcher.offer(server, level, 1);
        dispatcher.drain(server, (ignored, pos) -> pos, (ignored, error) -> fail(error));
        assertEquals(List.of(1L), got);
        assertSame(fatal, assertThrows(AssertionError.class, () ->
            dispatcher.drain(server, (ignored, pos) -> pos, (ignored, error) -> fail(error))));
    }
}
