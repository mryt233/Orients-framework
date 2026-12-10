// 作者：mryt233
package cn.blockforge.orient.framework.pure;

import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** 以弱身份键暂存候选，一次发布数据与代号。调用方应提供不可变的值，不在值中强持有键。 */
public final class GenerationSlot<K, T> {
    public record Snapshot<T>(T live, long epoch) {}

    /** 每次 reset 使用不同票据；异步生产者必须在启动工作前获取，而非完成时获取。 */
    public static final class Ticket {
        private Ticket() {}
    }

    private final ReferenceQueue<K> collected = new ReferenceQueue<>();
    private final Map<IdentityKey<K>, T> pending = new HashMap<>();
    private volatile Snapshot<T> published;
    private Ticket current;

    public GenerationSlot(T initial) {
        reset(initial);
    }

    /** 停用后返回 null；非 null 的记录中数据与代号来自同一次发布。 */
    public Snapshot<T> snapshot() { return published; }

    /** 停用后没有票据。 */
    public synchronized Ticket ticket() { return current; }

    public synchronized boolean stage(Ticket ticket, K key, T candidate) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(candidate, "candidate");
        if (ticket == null || ticket != current) return false;
        reap();
        pending.put(new IdentityKey<>(key, collected), candidate);
        Reference.reachabilityFence(key);
        return true;
    }

    public synchronized boolean accept(K key) {
        Objects.requireNonNull(key, "key");
        if (current == null) return false;
        reap();
        T candidate = pending.remove(new IdentityKey<>(key, null));
        Reference.reachabilityFence(key);
        if (candidate == null) return false;
        published = new Snapshot<>(candidate, Math.incrementExact(published.epoch()));
        return true;
    }

    public synchronized void reset(T initial) {
        Objects.requireNonNull(initial, "initial");
        pending.clear();
        reap();
        current = new Ticket();
        published = new Snapshot<>(initial, 0);
    }

    public synchronized void clear() {
        current = null;
        pending.clear();
        reap();
        published = null;
    }

    private void reap() {
        Reference<? extends K> dead;
        while ((dead = collected.poll()) != null) pending.remove(dead);
    }

    private static final class IdentityKey<K> extends WeakReference<K> {
        private final int hash;

        IdentityKey(K key, ReferenceQueue<K> queue) {
            super(key, queue);
            hash = System.identityHashCode(key);
        }

        @Override public int hashCode() { return hash; }

        @Override public boolean equals(Object other) {
            if (other == this) return true;
            K referent = get();
            return referent != null && other instanceof IdentityKey<?> that && referent == that.get();
        }
    }
}
