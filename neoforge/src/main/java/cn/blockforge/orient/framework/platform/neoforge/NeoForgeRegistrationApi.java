package cn.blockforge.orient.framework.platform.neoforge;

// mryt233 改（2026-11-11）：限定类名改用 import，逻辑不变。
import net.neoforged.neoforge.registries.DeferredHolder;

// mryt233 改（2026-11-10）：第三批 3C 补充平台能力。

import net.minecraft.advancements.CriterionTrigger;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.crafting.RecipeSerializer;
import com.mojang.serialization.MapCodec;
import java.util.Objects;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.levelgen.feature.foliageplacers.FoliagePlacer;
import net.minecraft.world.level.levelgen.feature.foliageplacers.FoliagePlacerType;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;
import net.minecraft.world.level.levelgen.placement.PlacementModifierType;
import net.minecraft.world.level.storage.loot.entries.LootPoolEntryType;
import net.minecraft.world.level.storage.loot.predicates.LootItemConditionType;
import cn.blockforge.orient.framework.pure.RegistrationWindow;

import cn.blockforge.orient.framework.loader.RegistrationApi;
import cn.blockforge.orient.framework.pure.RegistrationGuard;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.network.IContainerFactory;
import net.neoforged.neoforge.registries.RegisterEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * NeoForge 通用注册实现：对象立即构造、按注册表排队，在各自 RegisterEvent 窗口内落地。
 * 重复 id 预检失败即停（与 Fabric 行为统一）。属于框架 Runtime，不含内容业务。作者：mryt233
 *
 * <p>mryt233 改（2026-11-01，前置检查 F1）：某个注册表的 RegisterEvent 过了以后再登记，以前会进队列但永远不注册、
 * 也不报错；现在每个注册表落地后关窗，之后再登记直接抛出带 id 的异常（与「注册失败即停」一致）。</p>
 */
public final class NeoForgeRegistrationApi implements RegistrationApi {
    private record Entry<T>(ResourceLocation id, T value, String owner) {
    }

    private final RegistrationWindow window = new RegistrationWindow();

    // mryt233 改：预检、占位、构造和入队同一把锁；封窗时摘走快照，原生注册永远在锁外。
    private <T, V extends T> V enqueue(ResourceKey<? extends Registry<T>> registry, ResourceLocation id,
            List<Entry<T>> queue, Supplier<V> value) {
        var key = registry.location();
        String owner = RegistrationGuard.owner(id.getNamespace());
        return window.enqueue(key.toString(), id.toString(), owner, () -> {
            Registry<?> target = BuiltInRegistries.REGISTRY.get(key);
            return target != null && target.containsKey(id);
        }, value, valid -> new Entry<>(id, valid, owner), queue);
    }

    private <T> void flushAndClose(ResourceKey<?> key, Registry<T> registry, List<Entry<T>> queue) {
        flush(registry, window.closeAndDrain(key.location().toString(), queue));
    }

    private final List<Entry<Item>> items = new ArrayList<>();
    private final List<Entry<Block>> blocks = new ArrayList<>();
    private final List<Entry<BlockEntityType<?>>> blockEntities = new ArrayList<>();
    private final List<Entry<MenuType<?>>> menus = new ArrayList<>();
    private final List<Entry<DataComponentType<?>>> components = new ArrayList<>();
    private final List<Entry<CreativeModeTab>> tabs = new ArrayList<>();
    private final List<Entry<EntityType<?>>> entities = new ArrayList<>();

    private final List<Entry<RecipeSerializer<?>>> recipeSerializers = new ArrayList<>();
    private final List<Entry<RecipeType<?>>> recipeTypes = new ArrayList<>();
    private final List<Entry<CriterionTrigger<?>>> criteria = new ArrayList<>();
    private final List<Entry<ArmorMaterial>> armorMaterials = new ArrayList<>();
    private final List<Entry<SoundEvent>> sounds = new ArrayList<>();
    private final List<Entry<ParticleType<?>>> particles = new ArrayList<>();
    private final List<Entry<FoliagePlacerType<?>>> foliagePlacers = new ArrayList<>();

    private final List<Entry<PlacementModifierType<?>>> placementModifiers = new ArrayList<>();
    private final List<Entry<LootItemConditionType>> lootConditions = new ArrayList<>();
    private final List<Entry<LootPoolEntryType>> lootPoolEntries = new ArrayList<>();

    private static <T> void flush(Registry<T> registry, List<Entry<T>> queue) {
        for (Entry<T> entry : queue) {
            try {
                RegistrationGuard.requireAbsent(registry.containsKey(entry.id()),
                    registry.key().location().toString(), entry.id().toString(), entry.owner());
                Registry.register(registry, entry.id(), entry.value());
            } catch (RuntimeException error) {
                throw RegistrationGuard.failure(registry.key().location().toString(),
                    entry.id().toString(), entry.owner(), "register", error);
            } catch (Error error) {
                error.addSuppressed(RegistrationGuard.failure(registry.key().location().toString(),
                    entry.id().toString(), entry.owner(), "register", null));
                throw error;
            }
        }
    }

    void onRegisterEvent(RegisterEvent event) {
        ResourceKey<?> key = event.getRegistryKey();
        if (key.equals(Registries.ITEM)) {
            flushAndClose(key, BuiltInRegistries.ITEM, items);
        } else if (key.equals(Registries.BLOCK)) {
            flushAndClose(key, BuiltInRegistries.BLOCK, blocks);
        } else if (key.equals(Registries.BLOCK_ENTITY_TYPE)) {
            flushAndClose(key, BuiltInRegistries.BLOCK_ENTITY_TYPE, blockEntities);
        } else if (key.equals(Registries.MENU)) {
            flushAndClose(key, BuiltInRegistries.MENU, menus);
        } else if (key.equals(Registries.DATA_COMPONENT_TYPE)) {
            flushAndClose(key, BuiltInRegistries.DATA_COMPONENT_TYPE, components);
        } else if (key.equals(Registries.CREATIVE_MODE_TAB)) {
            flushAndClose(key, BuiltInRegistries.CREATIVE_MODE_TAB, tabs);
        } else if (key.equals(Registries.ENTITY_TYPE)) {
            flushAndClose(key, BuiltInRegistries.ENTITY_TYPE, entities);
        } else if (key.equals(Registries.RECIPE_SERIALIZER)) {
            flushAndClose(key, BuiltInRegistries.RECIPE_SERIALIZER, recipeSerializers);
        } else if (key.equals(Registries.RECIPE_TYPE)) {
            flushAndClose(key, BuiltInRegistries.RECIPE_TYPE, recipeTypes);
        } else if (key.equals(Registries.TRIGGER_TYPE)) {
            flushAndClose(key, BuiltInRegistries.TRIGGER_TYPES, criteria);
        } else if (key.equals(Registries.ARMOR_MATERIAL)) {
            flushAndClose(key, BuiltInRegistries.ARMOR_MATERIAL, armorMaterials);
        } else if (key.equals(Registries.SOUND_EVENT)) {
            flushAndClose(key, BuiltInRegistries.SOUND_EVENT, sounds);
        } else if (key.equals(Registries.PARTICLE_TYPE)) {
            flushAndClose(key, BuiltInRegistries.PARTICLE_TYPE, particles);
        } else if (key.equals(Registries.FOLIAGE_PLACER_TYPE)) {
            flushAndClose(key, BuiltInRegistries.FOLIAGE_PLACER_TYPE, foliagePlacers);
        } else if (key.equals(Registries.PLACEMENT_MODIFIER_TYPE)) {
            flushAndClose(key, BuiltInRegistries.PLACEMENT_MODIFIER_TYPE, placementModifiers);
        } else if (key.equals(Registries.LOOT_CONDITION_TYPE)) {
            flushAndClose(key, BuiltInRegistries.LOOT_CONDITION_TYPE, lootConditions);
        } else if (key.equals(Registries.LOOT_POOL_ENTRY_TYPE)) {
            flushAndClose(key, BuiltInRegistries.LOOT_POOL_ENTRY_TYPE, lootPoolEntries);
        }
    }

    @Override
    public ItemRegistrar items() {
        return new ItemRegistrar() {
            @Override
            public <T extends Item> T register(ResourceLocation id, T item) {
                return enqueue(Registries.ITEM, id, items, () -> item);
            }
        };
    }

    @Override
    public BlockRegistrar blocks() {
        return new BlockRegistrar() {
            @Override
            public <T extends Block> T register(ResourceLocation id, T block) {
                return enqueue(Registries.BLOCK, id, blocks, () -> block);
            }
        };
    }

    @Override
    public BlockEntityRegistrar blockEntities() {
        return new BlockEntityRegistrar() {
            @Override
            public <T extends BlockEntity> BlockEntityType<T> register(ResourceLocation id,
                                                                       BlockEntityFactory<T> factory,
                                                                       Block... blockArray) {
                return enqueue(Registries.BLOCK_ENTITY_TYPE, id, blockEntities,
                    () -> BlockEntityType.Builder.of(factory::create, blockArray).build(null));
            }
        };
    }

    @Override
    public MenuRegistrar menus() {
        return new MenuRegistrar() {
            @Override
            public <T extends AbstractContainerMenu> MenuType<T> register(ResourceLocation id, MenuFactory<T> factory) {
                return enqueue(Registries.MENU, id, menus, () -> IMenuTypeExtension.create((IContainerFactory<T>)
                    (syncId, inventory, data) -> factory.create(syncId, inventory, data.readBlockPos())));
            }
        };
    }

    @Override
    public ComponentRegistrar components() {
        return new ComponentRegistrar() {
            @Override
            public <T> DataComponentType<T> register(ResourceLocation id, DataComponentType<T> type) {
                return enqueue(Registries.DATA_COMPONENT_TYPE, id, components, () -> type);
            }
        };
    }

    @Override
    public CreativeTabRegistrar creativeTabs() {
        return (id, title, icon, content) -> enqueue(Registries.CREATIVE_MODE_TAB, id, tabs,
            () -> CreativeModeTab.builder(CreativeModeTab.Row.TOP, 0).title(title).icon(icon)
                .displayItems((params, output) -> content.fill(params, output)).build());
    }

    @Override
    public EntityRegistrar entityTypes() {
        return new EntityRegistrar() {
            @Override
            public <T extends Entity> EntityType<T> register(ResourceLocation id, EntityType<T> type) {
                return enqueue(Registries.ENTITY_TYPE, id, entities, () -> type);
            }
        };
    }
    @Override
    public RecipeSerializerRegistrar recipeSerializers() {
        return new RecipeSerializerRegistrar() {
            @Override
            public <T extends RecipeSerializer<?>> T register(ResourceLocation id, T value) {
                return enqueue(Registries.RECIPE_SERIALIZER, id, recipeSerializers, () -> value);
            }
        };
    }

    @Override
    public RecipeTypeRegistrar recipeTypes() {
        return new RecipeTypeRegistrar() {
            @Override
            public <T extends RecipeType<?>> T register(ResourceLocation id, T value) {
                return enqueue(Registries.RECIPE_TYPE, id, recipeTypes, () -> value);
            }
        };
    }

    @Override
    public CriterionRegistrar criteria() {
        return new CriterionRegistrar() {
            @Override
            public <T extends CriterionTrigger<?>> T register(ResourceLocation id, T value) {
                return enqueue(Registries.TRIGGER_TYPE, id, criteria, () -> value);
            }
        };
    }

    @Override
    public ArmorMaterialRegistrar armorMaterials() {
        return new ArmorMaterialRegistrar() {
            @Override
            public Holder<ArmorMaterial> register(ResourceLocation id, ArmorMaterial value) {
                enqueue(Registries.ARMOR_MATERIAL, id, armorMaterials, () -> value);
                return DeferredHolder.create(Registries.ARMOR_MATERIAL, id);
            }
        };
    }

    @Override
    public SoundRegistrar sounds() {
        return new SoundRegistrar() {
            @Override
            public SoundEvent register(ResourceLocation id, SoundEvent value) {
                return enqueue(Registries.SOUND_EVENT, id, sounds, () -> value);
            }
        };
    }

    @Override
    public ParticleRegistrar particles() {
        return new ParticleRegistrar() {
            @Override
            public <T extends ParticleType<?>> T register(ResourceLocation id, T value) {
                return enqueue(Registries.PARTICLE_TYPE, id, particles, () -> value);
            }
        };
    }

    @Override
    public FoliagePlacerRegistrar foliagePlacers() {
        return new FoliagePlacerRegistrar() {
            @Override
            public <P extends FoliagePlacer> FoliagePlacerType<P> register(ResourceLocation id, MapCodec<P> codec) {
                return enqueue(Registries.FOLIAGE_PLACER_TYPE, id, foliagePlacers,
                    () -> new FoliagePlacerType<>(Objects.requireNonNull(codec, "codec")));
            }
        };
    }

    @Override
    public PlacementModifierRegistrar placementModifiers() {
        return new PlacementModifierRegistrar() {
            @Override
            public <P extends PlacementModifier> PlacementModifierType<P> register(ResourceLocation id, PlacementModifierType<P> type) {
                return enqueue(Registries.PLACEMENT_MODIFIER_TYPE, id, placementModifiers, () -> type);
            }
        };
    }

    @Override
    public LootConditionRegistrar lootConditions() {
        return (id, type) -> enqueue(Registries.LOOT_CONDITION_TYPE, id, lootConditions, () -> type);
    }

    @Override
    public LootPoolEntryRegistrar lootPoolEntries() {
        return (id, type) -> enqueue(Registries.LOOT_POOL_ENTRY_TYPE, id, lootPoolEntries, () -> type);
    }
}