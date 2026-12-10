// 作者：mryt233
package cn.blockforge.orient.framework.loader.internal;

import cn.blockforge.orient.framework.pure.GenerationSlot;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** 双端事件适配内部件。监听器调度时捕获服生命周期，应用阶段只认当前的逻辑服务端线程。 */
public final class ServerDataReloads<S, R> {
    private final IdentityHashMap<S, GenerationSlot<R, Boolean>> active = new IdentityHashMap<>();

    public synchronized void open(S server) {
        active.computeIfAbsent(server, key -> new GenerationSlot<>(false));
    }

    public synchronized void stop(S server) {
        var slot = active.remove(server);
        if (slot != null) slot.clear();
    }

    /** 在原生应用任务排队前捕获生命周期，不让跨停服的异步工作挂入新世界。 */
    public synchronized Consumer<R> preparation(Predicate<S> onServerThread, Consumer<R> prepare) {
        var captured = new IdentityHashMap<>(active);
        return resource -> {
            Objects.requireNonNull(resource, "resource manager");
            for (var entry : captured.entrySet()) {
                if (!onServerThread.test(entry.getKey())) continue;
                var slot = entry.getValue();
                var ticket = slot.ticket();
                if (ticket != null) {
                    prepare.accept(resource);
                    slot.stage(ticket, resource, true);
                }
                return;
            }
        };
    }

    /** 由对应服务端线程调用；只消费该服当前资源管理器的准备凭据。 */
    public synchronized boolean ready(S server, R currentResource) {
        var slot = active.get(server);
        return slot != null && slot.accept(currentResource);
    }
}
