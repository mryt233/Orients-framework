// 作者：mryt233
package cn.blockforge.orient.framework.platform.neoforge;

// mryt233 改（2026-11-11）：限定类名改用 import，逻辑不变。
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.village.VillagerTradesEvent;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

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
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FireBlock;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import java.util.Objects;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** NeoForge 游戏事件适配。 */
final class NeoForgeRuntimeEvents implements RuntimeEvents {
    // mryt233 改（2026-11-10）：仅适配原生事件，不承载内容业务。
    private static final Logger LOGGER = LoggerFactory.getLogger("orient-framework");
    private final ChunkLoadDispatcher<MinecraftServer, ServerLevel, LevelChunk> chunks = new ChunkLoadDispatcher<>(128);
    private final VillagerTradeDeclarations<ResourceLocation, VillagerProfession, VillagerTrades.ItemListing> trades =
        new VillagerTradeDeclarations<>();
    private final Set<ResourceLocation> reloadIds = new HashSet<>();
    private boolean chunkCaptureInstalled;

    // mryt233 改：AboutToStart 早于 loadLevel；只在刻末读取已加载区块。
    void install(IEventBus modBus) {
        NeoForge.EVENT_BUS.addListener((ServerAboutToStartEvent event) -> chunks.open(event.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent event) -> chunks.stop(event.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> chunks.stop(event.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post event) -> dispatchChunks(event.getServer()));
        modBus.addListener((FMLLoadCompleteEvent event) -> trades.seal());
        NeoForge.EVENT_BUS.addListener(this::applyTrades);
    }

    @Override
    public void onServerStarted(Consumer<MinecraftServer> callback) {
        Objects.requireNonNull(callback);
        NeoForge.EVENT_BUS.addListener((ServerStartedEvent event) -> callback.accept(event.getServer()));
    }

    @Override
    public synchronized void onServerDataReload(ResourceLocation id, Consumer<ResourceManager> prepare,
                                                Consumer<MinecraftServer> onReady) {
        Objects.requireNonNull(id, "reload id");
        Objects.requireNonNull(prepare, "prepare");
        Objects.requireNonNull(onReady, "onReady");
        if (!reloadIds.add(id)) throw new IllegalStateException("duplicate server data reload listener: " + id);
        var reloads = new ServerDataReloads<MinecraftServer, ResourceManager>();
        NeoForge.EVENT_BUS.addListener((ServerStartedEvent event) -> reloads.open(event.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent event) -> reloads.stop(event.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> reloads.stop(event.getServer()));
        NeoForge.EVENT_BUS.addListener((AddReloadListenerEvent event) -> {
            var apply = reloads.preparation(MinecraftServer::isSameThread, prepare);
            event.addListener((ResourceManagerReloadListener) apply::accept);
        });
        // 此时新资源已装入、即将发给在线玩家；不是整个 reload future 完成，也不是单人登录。
        NeoForge.EVENT_BUS.addListener((OnDatapackSyncEvent event) -> {
            if (event.getPlayer() != null) return;
            MinecraftServer server = event.getPlayerList().getServer();
            if (reloads.ready(server, server.getResourceManager())) onReady.accept(server);
        });
    }

    @Override
    public void addVillagerTrade(ResourceLocation tradeId, VillagerProfession profession, int level,
                                 VillagerTrades.ItemListing listing) {
        trades.declare(tradeId, profession, level, listing);
    }

    private void applyTrades(VillagerTradesEvent event) {
        trades.apply(event.getType(), (level, listing) -> event.getTrades().get(level.intValue()).add(listing));
    }

    @Override
    public void onServerStarting(Consumer<MinecraftServer> callback) {
        Objects.requireNonNull(callback);
        NeoForge.EVENT_BUS.addListener((ServerStartingEvent e) -> callback.accept(e.getServer()));
    }

    @Override
    public void onServerStopped(Consumer<MinecraftServer> callback) {
        Objects.requireNonNull(callback);
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent e) -> callback.accept(e.getServer()));
    }

    @Override
    public void beforeBlockBreak(BlockBreak callback) {
        Objects.requireNonNull(callback);
        NeoForge.EVENT_BUS.addListener((BlockEvent.BreakEvent e) -> {
            if (e.getLevel() instanceof Level world
                && callback.cancel(world, e.getPlayer(), e.getPos(), e.getState(), world.getBlockEntity(e.getPos()))) {
                e.setCanceled(true);
            }
        });
    }

    @Override
    public void onChunkLoad(BiConsumer<ServerLevel, LevelChunk> callback) {
        synchronized (this) {
            chunks.subscribe(callback);
            if (chunkCaptureInstalled) return;
            // 保留原有的区块坐标记录；平台每进程仅挂一个原生监听。
            record Pending(ServerLevel level, ChunkPos pos) {}
            NeoForge.EVENT_BUS.addListener((ChunkEvent.Load event) -> {
                if (event.getLevel() instanceof ServerLevel level && event.getChunk() instanceof LevelChunk chunk) {
                    var pending = new Pending(level, chunk.getPos());
                    chunks.offer(pending.level().getServer(), pending.level(), pending.pos().toLong());
                }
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
        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent e) ->
            callback.register(e.getDispatcher(), e.getBuildContext(), e.getCommandSelection()));
    }

    @Override
    public void onPlayerJoin(Consumer<ServerPlayer> callback) {
        Objects.requireNonNull(callback);
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer player) callback.accept(player);
        });
    }

    @Override
    public void onPlayerLeave(Consumer<ServerPlayer> callback) {
        Objects.requireNonNull(callback);
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer player) callback.accept(player);
        });
    }

    @Override
    public void onServerStopping(Consumer<MinecraftServer> callback) {
        Objects.requireNonNull(callback);
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent e) -> callback.accept(e.getServer()));
    }

    @Override
    public void onServerTick(Consumer<MinecraftServer> callback) {
        Objects.requireNonNull(callback);
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post e) -> callback.accept(e.getServer()));
    }

    @Override
    public void flammable(Block block, int encouragement, int flammability) {
        if (encouragement < 0 || flammability < 0) throw new IllegalArgumentException("negative fire value");
        ((FireBlock) Blocks.FIRE).setFlammable(Objects.requireNonNull(block), encouragement, flammability);
    }
}
