// 作者：mryt233
package cn.blockforge.orient.framework.platform.fabric;

// mryt233 改（2026-11-11）：限定类名改用 import，逻辑不变。
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;

import cn.blockforge.orient.framework.loader.RuntimeEvents;
import cn.blockforge.orient.framework.loader.internal.ChunkLoadDispatcher;
import cn.blockforge.orient.framework.loader.internal.ServerDataReloads;
import cn.blockforge.orient.framework.loader.internal.VillagerTradeDeclarations;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.npc.VillagerTrades;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.registry.FlammableBlockRegistry;
import net.fabricmc.fabric.api.object.builder.v1.trade.TradeOfferHelper;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;
import java.util.Objects;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Fabric 游戏事件适配。 */
final class FabricRuntimeEvents implements RuntimeEvents {
    // mryt233 改（2026-11-10）：仅适配原生事件，不承载内容业务。
    private static final Logger LOGGER = LoggerFactory.getLogger("orient-framework");
    private final ChunkLoadDispatcher<MinecraftServer, ServerLevel, LevelChunk> chunks = new ChunkLoadDispatcher<>(128);
    private final VillagerTradeDeclarations<ResourceLocation, VillagerProfession, VillagerTrades.ItemListing> trades =
        new VillagerTradeDeclarations<>();
    private final Set<ResourceLocation> reloadIds = new HashSet<>();
    private boolean chunkCaptureInstalled;

    // mryt233 改：双端刻末派发；这端在原生 setupServer 前开启队列。
    void install() {
        ServerLifecycleEvents.SERVER_STARTING.register(chunks::open);
        ServerLifecycleEvents.SERVER_STOPPING.register(chunks::stop);
        ServerLifecycleEvents.SERVER_STOPPED.register(chunks::stop);
        ServerTickEvents.END_SERVER_TICK.register(this::dispatchChunks);
        ServerLifecycleEvents.SERVER_STARTING.register(server -> sealTrades());
    }

    synchronized void sealTrades() { trades.seal(); }

    @Override
    public void onServerStarted(Consumer<MinecraftServer> callback) {
        Objects.requireNonNull(callback);
        ServerLifecycleEvents.SERVER_STARTED.register(callback::accept);
    }

    @Override
    public synchronized void onServerDataReload(ResourceLocation id, Consumer<ResourceManager> prepare,
                                                Consumer<MinecraftServer> onReady) {
        Objects.requireNonNull(id, "reload id");
        Objects.requireNonNull(prepare, "prepare");
        Objects.requireNonNull(onReady, "onReady");
        if (!reloadIds.add(id)) throw new IllegalStateException("duplicate server data reload listener: " + id);
        var reloads = new ServerDataReloads<MinecraftServer, ResourceManager>();
        ServerLifecycleEvents.SERVER_STARTED.register(reloads::open);
        ServerLifecycleEvents.SERVER_STOPPING.register(reloads::stop);
        ServerLifecycleEvents.SERVER_STOPPED.register(reloads::stop);
        ResourceManagerHelper.get(PackType.SERVER_DATA).registerReloadListener(new SimpleSynchronousResourceReloadListener() {
            @Override public ResourceLocation getFabricId() { return id; }

            @Override public void onResourceManagerReload(ResourceManager resources) {
                reloads.preparation(MinecraftServer::isSameThread, prepare).accept(resources);
            }

            @Override public CompletableFuture<Void> reload(PreparationBarrier barrier, ResourceManager resources,
                    ProfilerFiller preparation, ProfilerFiller application, Executor background, Executor game) {
                // 在等待资源加载屏障前捕获当前服；仍使用原生同步监听器的应用阶段。
                ResourceManagerReloadListener callback = reloads.preparation(MinecraftServer::isSameThread, prepare)::accept;
                return callback.reload(barrier, resources, preparation, application, background, game);
            }
        });
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> {
            if (success && reloads.ready(server, resources)) onReady.accept(server);
        });
    }

    @Override
    public synchronized void addVillagerTrade(ResourceLocation tradeId, VillagerProfession profession, int level,
                                              VillagerTrades.ItemListing listing) {
        if (!trades.declare(tradeId, profession, level, listing)) return;
        TradeOfferHelper.registerVillagerOffers(profession, level, (additions, rebalanced) -> {
            if (appendTrade(rebalanced, VillagerTrades.TRADES.get(profession), VillagerTrades.EXPERIMENTAL_TRADES.get(profession))) {
                additions.add(listing);
            }
        });
    }

    // 原生给的是空追加列表，实验回退时普通/实验两边可能指向同一张等级表。
    static boolean appendTrade(boolean rebalanced, Object standardTable, Object experimentalTable) {
        return !rebalanced || standardTable != experimentalTable;
    }

    @Override
    public void onServerStarting(Consumer<MinecraftServer> callback) {
        Objects.requireNonNull(callback);
        ServerLifecycleEvents.SERVER_STARTING.register(callback::accept);
    }

    @Override
    public void onServerStopped(Consumer<MinecraftServer> callback) {
        Objects.requireNonNull(callback);
        ServerLifecycleEvents.SERVER_STOPPED.register(callback::accept);
    }

    @Override
    public void beforeBlockBreak(BlockBreak callback) {
        Objects.requireNonNull(callback);
        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, entity) ->
            !callback.cancel(world, player, pos, state, entity));
    }

    @Override
    public void onChunkLoad(BiConsumer<ServerLevel, LevelChunk> callback) {
        synchronized (this) {
            chunks.subscribe(callback);
            if (chunkCaptureInstalled) return;
            // 保留原有的区块坐标记录；平台每进程仅挂一个原生监听。
            record Pending(ServerLevel level, ChunkPos pos) {}
            ServerChunkEvents.CHUNK_LOAD.register((level, chunk) -> {
                var pending = new Pending(level, chunk.getPos());
                chunks.offer(pending.level().getServer(), pending.level(), pending.pos().toLong());
            });
            chunkCaptureInstalled = true;
        }
    }

    private void dispatchChunks(MinecraftServer server) {
        chunks.drain(server, (level, pos) -> level.getChunkSource().getChunkNow(ChunkPos.getX(pos), ChunkPos.getZ(pos)),
            (level, error) -> LOGGER.warn("[ORIENT-FW] chunk load subscriber failed in {}", level.dimension().location(), error));
    }

    @Override
    public void onCommands(CommandRegistration callback) {
        Objects.requireNonNull(callback);
        CommandRegistrationCallback.EVENT.register(callback::register);
    }

    @Override
    public void onPlayerJoin(Consumer<ServerPlayer> callback) {
        Objects.requireNonNull(callback);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> callback.accept(handler.player));
    }

    @Override
    public void onPlayerLeave(Consumer<ServerPlayer> callback) {
        Objects.requireNonNull(callback);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> callback.accept(handler.player));
    }

    @Override
    public void onServerStopping(Consumer<MinecraftServer> callback) {
        Objects.requireNonNull(callback);
        ServerLifecycleEvents.SERVER_STOPPING.register(callback::accept);
    }

    @Override
    public void onServerTick(Consumer<MinecraftServer> callback) {
        Objects.requireNonNull(callback);
        ServerTickEvents.END_SERVER_TICK.register(callback::accept);
    }

    @Override
    public void flammable(Block block, int encouragement, int flammability) {
        if (encouragement < 0 || flammability < 0) throw new IllegalArgumentException("negative fire value");
        FlammableBlockRegistry.getDefaultInstance().add(Objects.requireNonNull(block), encouragement, flammability);
    }
}
