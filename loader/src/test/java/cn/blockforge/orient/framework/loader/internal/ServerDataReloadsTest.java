// 作者：mryt233
package cn.blockforge.orient.framework.loader.internal;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ServerDataReloadsTest {
    private record Identity(String name) {}

    @Test void startupAndWrongThreadDoNotPrepareAndActualPairIsAcceptedOnlyOnce() {
        var reloads = new ServerDataReloads<Identity, Identity>();
        var server = new Identity("same");
        var other = new Identity("same");
        var resources = new Identity("pack");
        var prepared = new AtomicInteger();
        var startup = reloads.preparation(s -> true, r -> fail("startup is not a runtime reload"));
        reloads.open(server);
        reloads.open(other);
        startup.accept(resources);
        assertFalse(reloads.ready(server, resources));
        reloads.preparation(s -> false, r -> fail("not the logical server thread")).accept(resources);
        reloads.preparation(s -> s == server, r -> prepared.incrementAndGet()).accept(resources);
        assertFalse(reloads.ready(other, resources));
        assertFalse(reloads.ready(server, new Identity("pack")));
        assertTrue(reloads.ready(server, resources));
        assertFalse(reloads.ready(server, resources));
        assertEquals(1, prepared.get());
    }

    @Test void preparationFailureNeverCreatesAnAcceptanceAndOtherRejectionKeepsCurrent() {
        var reloads = new ServerDataReloads<Object, Object>();
        var server = new Object();
        var rejected = new Object();
        var old = new Object();
        reloads.open(server);
        var failure = new IllegalStateException("invalid resource");
        assertSame(failure, assertThrows(IllegalStateException.class,
            () -> reloads.preparation(s -> true, r -> { throw failure; }).accept(rejected)));
        assertFalse(reloads.ready(server, rejected));
        reloads.preparation(s -> true, r -> {}).accept(rejected);
        // 另一原生监听器失败时，平台不发该候选的采纳；当前资源仍是旧实例。
        assertFalse(reloads.ready(server, old));
    }

    @Test void capturedWorkCannotReopenAStoppedServerEvenIfItStartsAgainDuringPrepare() {
        var reloads = new ServerDataReloads<Object, Object>();
        var server = new Object();
        var resource = new Object();
        reloads.open(server);
        var late = reloads.preparation(s -> true, r -> fail("obsolete queued task"));
        reloads.preparation(s -> true, r -> {
            reloads.stop(server);
            reloads.open(server);
        }).accept(resource);
        assertFalse(reloads.ready(server, resource));
        late.accept(resource);
        reloads.preparation(s -> true, r -> {}).accept(resource);
        assertTrue(reloads.ready(server, resource));
    }
}
