package cn.blockforge.orient.framework.platform.fabric;

// mryt233 改（2026-11-11）：限定类名改用 import，逻辑不变。


// mryt233 改（2026-11-10）：第三批 3C 补充平台能力。

import net.minecraft.advancements.CriterionTrigger;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.crafting.RecipeSerializer;
import com.mojang.serialization.MapCodec;
import java.lang.reflect.Constructor;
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
import net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;

/**
 * Fabric 通用注册实现：注册表不冻结，立即注册；重复 id 预检失败即停。
 * 属于框架 Runtime，不含任何内容业务。作者：mryt233
 */
public final class FabricRegistrationApi implements RegistrationApi {
    private final RegistrationWindow window = new RegistrationWindow();

    /** 首个引擎启动事件在全部内容初始化之后关窗。 */
    public void closeRegistration() {
        window.closeAll();
    }

    // mryt233 改：预检、立即写入及关窗用同一把锁，原生登记失败不能重试。
    private <T, V extends T> V put(Registry<T> registry, ResourceLocation id, V value) {
        return window.registerNow(registry.key().location().toString(), id.toString(),
            RegistrationGuard.owner(id.getNamespace()), () -> registry.containsKey(id),
            () -> value, valid -> Registry.register(registry, id, valid));
    }

    @Override
    public ItemRegistrar items() {
        return new ItemRegistrar() {
            @Override
            public <T extends Item> T register(ResourceLocation id, T item) {
                return put(BuiltInRegistries.ITEM, id, item);
            }
        };
    }

    @Override
    public BlockRegistrar blocks() {
        return new BlockRegistrar() {
            @Override
            public <T extends Block> T register(ResourceLocation id, T block) {
                return put(BuiltInRegistries.BLOCK, id, block);
            }
        };
    }

    @Override
    public BlockEntityRegistrar blockEntities() {
        return new BlockEntityRegistrar() {
            @Override
            public <T extends BlockEntity> BlockEntityType<T> register(ResourceLocation id,
                                                                       BlockEntityFactory<T> factory,
                                                                       Block... blocks) {
                return put(BuiltInRegistries.BLOCK_ENTITY_TYPE, id,
                    FabricBlockEntityTypeBuilder.create(factory::create, blocks).build());
            }
        };
    }

    @Override
    public MenuRegistrar menus() {
        return new MenuRegistrar() {
            @Override
            public <T extends AbstractContainerMenu> MenuType<T> register(ResourceLocation id, MenuFactory<T> factory) {
                return put(BuiltInRegistries.MENU, id,
                    new ExtendedScreenHandlerType<>((syncId, inventory, pos) -> factory.create(syncId, inventory, pos),
                        BlockPos.STREAM_CODEC));
            }
        };
    }

    @Override
    public ComponentRegistrar components() {
        return new ComponentRegistrar() {
            @Override
            public <T> DataComponentType<T> register(ResourceLocation id, DataComponentType<T> type) {
                return put(BuiltInRegistries.DATA_COMPONENT_TYPE, id, type);
            }
        };
    }

    @Override
    public CreativeTabRegistrar creativeTabs() {
        return (id, title, icon, content) -> put(BuiltInRegistries.CREATIVE_MODE_TAB, id,
            FabricItemGroup.builder().title(title).icon(icon)
                .displayItems((params, output) -> content.fill(params, output)).build());
    }

    @Override
    public EntityRegistrar entityTypes() {
        return new EntityRegistrar() {
            @Override
            public <T extends Entity> EntityType<T> register(ResourceLocation id, EntityType<T> type) {
                return put(BuiltInRegistries.ENTITY_TYPE, id, type);
            }
        };
    }

    @Override
    public RecipeSerializerRegistrar recipeSerializers() {
        return new RecipeSerializerRegistrar() {
            @Override
            public <T extends RecipeSerializer<?>> T register(ResourceLocation id, T value) {
                return put(BuiltInRegistries.RECIPE_SERIALIZER, id, value);
            }
        };
    }

    @Override
    public RecipeTypeRegistrar recipeTypes() {
        return new RecipeTypeRegistrar() {
            @Override
            public <T extends RecipeType<?>> T register(ResourceLocation id, T value) {
                return put(BuiltInRegistries.RECIPE_TYPE, id, value);
            }
        };
    }

    @Override
    public CriterionRegistrar criteria() {
        return new CriterionRegistrar() {
            @Override
            public <T extends CriterionTrigger<?>> T register(ResourceLocation id, T value) {
                return put(BuiltInRegistries.TRIGGER_TYPES, id, value);
            }
        };
    }

    @Override
    public ArmorMaterialRegistrar armorMaterials() {
        return new ArmorMaterialRegistrar() {
            @Override
            public Holder<ArmorMaterial> register(ResourceLocation id, ArmorMaterial value) {
                var registry = BuiltInRegistries.ARMOR_MATERIAL;
                return window.registerNow(registry.key().location().toString(), id.toString(),
                    RegistrationGuard.owner(id.getNamespace()), () -> registry.containsKey(id),
                    () -> value, valid -> Registry.registerForHolder(registry, id, valid));
            }
        };
    }

    @Override
    public SoundRegistrar sounds() {
        return new SoundRegistrar() {
            @Override
            public SoundEvent register(ResourceLocation id, SoundEvent value) {
                return put(BuiltInRegistries.SOUND_EVENT, id, value);
            }
        };
    }

    @Override
    public ParticleRegistrar particles() {
        return new ParticleRegistrar() {
            @Override
            public <T extends ParticleType<?>> T register(ResourceLocation id, T value) {
                return put(BuiltInRegistries.PARTICLE_TYPE, id, value);
            }
        };
    }

    @Override
    public FoliagePlacerRegistrar foliagePlacers() {
        return new FoliagePlacerRegistrar() {
            @Override
            public <P extends FoliagePlacer> FoliagePlacerType<P> register(ResourceLocation id, MapCodec<P> codec) {
                if (codec == null) {
                    throw new NullPointerException("codec");
                }
                try {
                    // Fabric 映射下 FoliagePlacerType(MapCodec) 构造器为 private，且 MapCodec 为未重命名类型（mryt233 注）。
                    @SuppressWarnings("unchecked")
                    Constructor<FoliagePlacerType<P>> ctor =
                        (Constructor<FoliagePlacerType<P>>) (Constructor<?>) FoliagePlacerType.class
                            .getDeclaredConstructor(MapCodec.class);
                    ctor.setAccessible(true);
                    return put(BuiltInRegistries.FOLIAGE_PLACER_TYPE, id, ctor.newInstance(codec));
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException("Failed to create FoliagePlacerType for " + id, e);
                }
            }
        };
    }
    // mryt233 改：新分域使用同一立即型窗口，不改变平台的 Codec 或数据格式。
    @Override
    public PlacementModifierRegistrar placementModifiers() {
        return new PlacementModifierRegistrar() {
            @Override
            public <P extends PlacementModifier> PlacementModifierType<P> register(ResourceLocation id, PlacementModifierType<P> type) {
                return put(BuiltInRegistries.PLACEMENT_MODIFIER_TYPE, id, type);
            }
        };
    }

    @Override
    public LootConditionRegistrar lootConditions() {
        return (id, type) -> put(BuiltInRegistries.LOOT_CONDITION_TYPE, id, type);
    }

    @Override
    public LootPoolEntryRegistrar lootPoolEntries() {
        return (id, type) -> put(BuiltInRegistries.LOOT_POOL_ENTRY_TYPE, id, type);
    }
}
