// 作者：mryt233
package cn.blockforge.orient.framework.loader.internal;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;

/** 交易声明内部件：同 ID 同目标幂等，不同目标立即报错；声明顺序固定。 */
public final class VillagerTradeDeclarations<I, P, T> {
    public record Trade<I, P, T>(I id, P profession, int level, T listing) {}
    private final Map<I, Trade<I, P, T>> declarations = new LinkedHashMap<>();
    private List<Trade<I, P, T>> sealed;

    public synchronized boolean declare(I id, P profession, int level, T listing) {
        Objects.requireNonNull(id, "tradeId");
        Objects.requireNonNull(profession, "profession");
        Objects.requireNonNull(listing, "listing");
        if (level < 1 || level > 5) throw new IllegalArgumentException("villager trade level must be 1..5: " + id);
        if (sealed != null) throw new IllegalStateException("villager trade declaration window closed: " + id);
        var previous = declarations.putIfAbsent(id, new Trade<>(id, profession, level, listing));
        if (previous == null) return true;
        if (previous.profession() != profession || previous.level() != level) {
            throw new IllegalStateException("villager trade ID has a different target: " + id);
        }
        return false;
    }

    /** 向本次重建的空增量表应用声明；可能在同一进程的后续重载被再次调用。 */
    public void apply(P profession, BiConsumer<Integer, T> add) {
        for (var trade : seal()) {
            if (trade.profession() == profession) add.accept(trade.level(), trade.listing());
        }
    }

    public synchronized List<Trade<I, P, T>> seal() {
        if (sealed == null) {
            sealed = List.copyOf(declarations.values());
            declarations.clear();
        }
        return sealed;
    }
}
