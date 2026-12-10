// 作者：mryt233
package cn.blockforge.orient.framework.loader;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.npc.VillagerTrades;
import net.minecraft.world.level.block.Block;
import java.util.function.Consumer;

/** 内容模块可在 runtime(hooks) 中通过 hooks.events() 登记。 */
public interface RuntimeEvents {
    @FunctionalInterface
    interface CommandRegistration {
        void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context,
                      Commands.CommandSelection selection);
    }

    // mryt233 改（2026-11-10）：保留默认方法，已有平台实现仍可加载。
    default void onServerStarting(Consumer<MinecraftServer> callback) {
        throw new UnsupportedOperationException("server starting requires Runtime 0.1.6");
    }
    default void onServerStopped(Consumer<MinecraftServer> callback) {
        throw new UnsupportedOperationException("server stopped requires Runtime 0.1.6");
    }
    @FunctionalInterface
    interface BlockBreak {
        /** 返回 true 取消原版破坏；回调在方块移除之前执行。 */
        boolean cancel(net.minecraft.world.level.Level level, net.minecraft.world.entity.player.Player player,
                       net.minecraft.core.BlockPos pos, net.minecraft.world.level.block.state.BlockState state,
                       net.minecraft.world.level.block.entity.BlockEntity entity);
    }
    default void beforeBlockBreak(BlockBreak callback) {
        throw new UnsupportedOperationException("block breaking requires Runtime 0.1.6");
    }
    /** mryt233 改（2026-11-16）：服务端区块加载完成回调，供旧存档方块与实体无损迁移使用。 */
    default void onChunkLoad(java.util.function.BiConsumer<net.minecraft.server.level.ServerLevel,
            net.minecraft.world.level.chunk.LevelChunk> callback) {
        throw new UnsupportedOperationException("chunk load requires Runtime 0.2.1");
    }
    /** mryt233 改（2026-11-16）：服务端刻末回调，供会话定时结算与限时邀约超时使用。 */
    default void onServerTick(Consumer<MinecraftServer> callback) {
        throw new UnsupportedOperationException("server tick requires Runtime 0.2.1");
    }

    // mryt233 改：只挂平台原生生命周期，不会自动调用 ModuleHost 的任何阶段。
    default void onServerStarted(Consumer<MinecraftServer> callback) {
        throw new UnsupportedOperationException("server started requires Runtime 0.2.4");
    }

    /**
     * 声明一个有唯一 ID 的运行时服务端数据重载监听。prepare 只读候选并暂存，不能发布线上数据；它抛错会使重载失败。
     * onReady 只针对同一服务端当前已采纳的候选，并且最多一次。Fabric 在成功的 END_DATA_PACK_RELOAD 通知；
     * NeoForge 在新资源已装入、即将向在线玩家同步时通知，不代表重载 future 的其余步骤也已完成。
     * 初次基表由内容在启动阶段自行建立。单玩家同步不触发本钩子，停服后不再处理该服尚未完成的候选。
     */
    default void onServerDataReload(ResourceLocation id, Consumer<ResourceManager> prepare,
                                    Consumer<MinecraftServer> onReady) {
        throw new UnsupportedOperationException("server data reload requires Runtime 0.2.4");
    }

    /**
     * 初始化期声明标准村民交易（等级 1 到 5）。相同 ID、职业与等级的重复声明以第一次为准；不同目标冲突时拒绝。
     * 仅覆盖平台支持的交易表，不改写存档中已生成的报价；NeoForge 实验职业的独立表不在此契约内。
     */
    default void addVillagerTrade(ResourceLocation tradeId, VillagerProfession profession, int level,
                                 VillagerTrades.ItemListing listing) {
        throw new UnsupportedOperationException("villager trade requires Runtime 0.2.4");
    }

    void onCommands(CommandRegistration callback);
    void onPlayerJoin(Consumer<ServerPlayer> callback);
    void onPlayerLeave(Consumer<ServerPlayer> callback);
    void onServerStopping(Consumer<MinecraftServer> callback);

    /** 两个参数依次为引燃难度与燃烧速度，语义与原版 FireBlock 一致。 */
    void flammable(Block block, int encouragement, int flammability);
}
