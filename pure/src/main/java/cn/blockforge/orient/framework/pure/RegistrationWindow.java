// 作者：mryt233
package cn.blockforge.orient.framework.pure;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

/** 注册窗口与排队 ID 预检；不依赖游戏类。 */
public final class RegistrationWindow {
    private record Key(String registry, String id) {}

    public static final class Reservation {
        private final Key key;
        private final String owner;

        private Reservation(Key key, String owner) {
            this.key = key;
            this.owner = owner;
        }
    }

    private final Set<String> closed = new HashSet<>();
    private final Map<Key, Reservation> owners = new HashMap<>();
    private boolean allClosed;

    public synchronized void claim(String registry, String id, String owner, boolean present) {
        reserve(registry, id, owner, () -> present);
    }

    /** mryt233 改：外部预检与占位同锁；占位只可用原票据释放。 */
    public synchronized Reservation reserve(String registry, String id, String owner, BooleanSupplier present) {
        if (allClosed || closed.contains(registry)) {
            throw RegistrationGuard.failure(registry, id, owner, "closed", null);
        }
        var key = new Key(registry, id);
        Reservation previous = owners.get(key);
        if (present.getAsBoolean() || previous != null) {
            throw RegistrationGuard.failure(registry, id, owner, "declare",
                new IllegalStateException("duplicate registration, previous owner="
                    + (previous == null ? "registry" : previous.owner)));
        }
        var ticket = new Reservation(key, owner);
        owners.put(key, ticket);
        return ticket;
    }

    /** 仅在确定尚未调用原生写入时使用；过期票据不能释放其他声明。 */
    public synchronized void release(Reservation ticket) {
        owners.remove(ticket.key, ticket);
    }

    /** 预检、构造待办与入队同锁；此时尚未触及原生写入，可以释放失败的占位。 */
    public synchronized <V, T> V enqueue(String registry, String id, String owner,
            BooleanSupplier present, Supplier<V> prepare, Function<V, T> entry, List<T> pending) {
        var ticket = reserve(registry, id, owner, present);
        try {
            V value = Objects.requireNonNull(prepare.get(), "null entry");
            pending.add(Objects.requireNonNull(entry.apply(value), "null queue entry"));
            return value;
        } catch (RuntimeException error) {
            release(ticket);
            throw RegistrationGuard.failure(registry, id, owner, "declare", error);
        } catch (Error error) {
            release(ticket);
            throw error;
        }
    }

    /** 待落地列表的生产者也必须持有此窗口的锁。返回的副本应当在锁外落地。 */
    public synchronized <T> List<T> closeAndDrain(String registry, List<T> pending) {
        close(registry);
        var snapshot = List.copyOf(pending);
        pending.clear();
        return snapshot;
    }

    /** 立即型平台注册：关窗等到当前写入完成，不会跨过认领与原生写入之间的间隙。 */
    public synchronized <V, R> R registerNow(String registry, String id, String owner,
            BooleanSupplier present, Supplier<V> prepare, Function<V, R> register) {
        var ticket = reserve(registry, id, owner, present);
        V value;
        try {
            value = Objects.requireNonNull(prepare.get(), "null entry");
        } catch (RuntimeException error) {
            release(ticket);
            throw RegistrationGuard.failure(registry, id, owner, "declare", error);
        } catch (Error error) {
            release(ticket);
            throw error;
        }
        try {
            return register.apply(value);
        } catch (RuntimeException error) {
            // 原生可能已写入：不可释放或重试。本次加载应停止。
            closeAll();
            throw RegistrationGuard.failure(registry, id, owner, "register", error);
        } catch (Error error) {
            closeAll();
            error.addSuppressed(RegistrationGuard.failure(registry, id, owner, "register", null));
            throw error;
        }
    }

    public synchronized void close(String registry) {
        closed.add(registry);
    }

    public synchronized void closeAll() {
        allClosed = true;
    }
}
