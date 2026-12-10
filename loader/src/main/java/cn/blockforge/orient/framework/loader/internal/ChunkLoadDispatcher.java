// 作者：mryt233
package cn.blockforge.orient.framework.loader.internal;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;

/** 每服每刻一份预算；原生加载事件只登记身份和坐标，不读取世界。 */
public final class ChunkLoadDispatcher<S, L, C> {
    private record Key<L>(L level, long position) {
        @Override public int hashCode() { return 31 * System.identityHashCode(level) + Long.hashCode(position); }
        @Override public boolean equals(Object other) {
            return other instanceof Key<?> that && level == that.level && position == that.position;
        }
    }

    private record Work<L, C>(Key<L> key, List<BiConsumer<L, C>> listeners) {}

    private static final class Session<L, C> {
        final Map<Key<L>, Work<L, C>> pending = new LinkedHashMap<>();
        volatile boolean open = true;
    }

    private final int budget;
    private final IdentityHashMap<S, Session<L, C>> sessions = new IdentityHashMap<>();
    private List<BiConsumer<L, C>> listeners = List.of();

    public ChunkLoadDispatcher(int budget) {
        if (budget <= 0) throw new IllegalArgumentException("chunk budget must be positive");
        this.budget = budget;
    }

    public synchronized void subscribe(BiConsumer<L, C> listener) {
        var next = new ArrayList<>(listeners);
        next.add(Objects.requireNonNull(listener, "listener"));
        listeners = List.copyOf(next);
    }

    public synchronized void open(S server) {
        sessions.computeIfAbsent(server, key -> new Session<>());
    }

    public synchronized void stop(S server) {
        var session = sessions.remove(server);
        if (session != null) {
            session.open = false;
            session.pending.clear();
        }
    }

    public synchronized void offer(S server, L level, long position) {
        var session = sessions.get(server);
        if (session == null || listeners.isEmpty()) return;
        var key = new Key<>(level, position);
        session.pending.putIfAbsent(key, new Work<>(key, listeners));
    }

    /** 仅在对应的逻辑服务端线程调用。调度中的新条目留待下个 tick，不持锁访问世界或调用订阅者。 */
    public void drain(S server, BiFunction<L, Long, C> getLoaded, BiConsumer<L, RuntimeException> warn) {
        Session<L, C> session;
        List<Work<L, C>> batch;
        synchronized (this) {
            session = sessions.get(server);
            if (session == null || session.pending.isEmpty()) return;
            batch = new ArrayList<>(Math.min(budget, session.pending.size()));
            for (var queued : session.pending.values()) {
                batch.add(queued);
                if (batch.size() == budget) break;
            }
        }
        for (var work : batch) {
            synchronized (this) {
                if (!session.open) return;
                // 摘批后尚未轮到的坐标仍占待办键；较早订阅触发同坐标的通知时不重复入队。
                if (!session.pending.remove(work.key(), work)) continue;
            }
            L level = work.key().level();
            C loaded = getLoaded.apply(level, work.key().position());
            if (loaded == null) continue;
            for (var listener : work.listeners()) {
                if (!session.open) return;
                try {
                    listener.accept(level, loaded);
                } catch (RuntimeException error) {
                    warn.accept(level, error);
                }
            }
        }
    }
}
