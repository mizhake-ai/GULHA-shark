package com.gulha;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.network.chat.Component;
import net.minecraft.core.registries.Registries;
import net.minecraft.ChatFormatting;
import net.minecraftforge.event.AnvilUpdateEvent;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.BlockItem;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityMountEvent;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.common.MinecraftForge;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.ai.goal.AvoidEntityGoal;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraftforge.common.ForgeSpawnEggItem;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.event.entity.EntityAttributeCreationEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

@Mod(GulhaMod.ID)
public class GulhaMod {
    public static final String ID = "gulha";

    private static final DeferredRegister<EntityType<?>> ENTITIES = DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, ID);
    private static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ID);
    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, ID);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, ID);
    private static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(ForgeRegistries.SOUND_EVENTS, ID);

    public static final RegistryObject<EntityType<Gulha>> GULHA = ENTITIES.register("gulha",
            () -> EntityType.Builder.of(Gulha::new, MobCategory.MONSTER)
                    .sized(5.4F, 9.0F).fireImmune().updateInterval(1).clientTrackingRange(12).build(ID + ":gulha"));

    /** The baby: half the size, 500 life, no fire protection. The flute calls this one. */
    public static final RegistryObject<EntityType<Gulha>> BABY = ENTITIES.register("gulha_baby",
            () -> EntityType.Builder.of(Gulha::new, MobCategory.MONSTER)
                    .sized(2.6F, 4.4F).updateInterval(1).clientTrackingRange(10).build(ID + ":gulha_baby"));

    public static final RegistryObject<Item> EGG = ITEMS.register("gulha_spawn_egg",
            () -> new TipEgg(GULHA, 0x2b3038, 0xb5392c, new Item.Properties()));
    public static final RegistryObject<Item> EGG_BABY = ITEMS.register("gulha_baby_spawn_egg",
            () -> new TipEgg(BABY, 0x6f7f8c, 0xd9c8a8, new Item.Properties()));


    public static final RegistryObject<Block> TOOTH_BLOCK = BLOCKS.register("tooth_embedded",
            () -> new ToothBlock(BlockBehaviour.Properties.of().strength(0.4F).sound(SoundType.GRASS).noOcclusion().noCollission()));
    public static final RegistryObject<Item> TOOTH_ITEM = ITEMS.register("tooth_embedded",
            () -> new TipBlockItem(TOOTH_BLOCK.get(), new Item.Properties()));
    public static final RegistryObject<Item> SHARK_TOOTH = ITEMS.register("shark_tooth", () -> new TipItem(new Item.Properties()));
    public static final RegistryObject<Item> FLUTE = ITEMS.register("gulha_flute", () -> new FluteItem(new Item.Properties().stacksTo(1)));
    public static final RegistryObject<SoundEvent> FLUTE_SOUND = sound("flute");

    /** One creative tab with everything, its name in blue like the big mods. */
    public static final RegistryObject<CreativeModeTab> TAB = TABS.register("main", () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.gulha").withStyle(ChatFormatting.BLUE))
            .icon(() -> new ItemStack(FLUTE.get()))
            .displayItems((params, out) -> {
                out.accept(EGG.get());
                out.accept(EGG_BABY.get());
                out.accept(FLUTE.get());
                out.accept(SHARK_TOOTH.get());
                out.accept(TOOTH_ITEM.get());
            })
            .build());

    public static final RegistryObject<SoundEvent> BREATH = sound("breath");
    public static final RegistryObject<SoundEvent> GROWL = sound("growl");
    public static final RegistryObject<SoundEvent> STEP = sound("step");
    public static final RegistryObject<SoundEvent> HURT = sound("hurt");
    public static final RegistryObject<SoundEvent> ROAR = sound("roar");

    public static final RegistryObject<SoundEvent> SCREECH = sound("screech");
    public static final RegistryObject<SoundEvent> SNIFF = sound("sniff");
    public static final RegistryObject<SoundEvent> BITE = sound("bite");
    public static final RegistryObject<SoundEvent> SWALLOW = sound("swallow");

    public static final RegistryObject<SoundEvent> DIGEST = sound("digest");
    public static final RegistryObject<SoundEvent> BURP = sound("burp");
    public static final RegistryObject<SoundEvent> TOXIC = sound("toxic");

    public static final RegistryObject<SoundEvent> SWEEP = sound("sweep");

    public static final RegistryObject<SoundEvent> DIG = sound("dig");
    public static final RegistryObject<SoundEvent> EMERGE = sound("emerge");
    public static final RegistryObject<SoundEvent> EMERGE_WATER = sound("emerge_water");

    private static RegistryObject<SoundEvent> sound(String name) {
        return SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(ID, name)));
    }

    /** Hostile mobs, also from other mods, attack GULHA first; the rest run from it. */
    private static void onJoin(EntityJoinLevelEvent e) {
        if (e.getLevel().isClientSide() || !(e.getEntity() instanceof PathfinderMob mob) || mob instanceof Gulha) return;
        if (mob instanceof Enemy) {
            mob.targetSelector.addGoal(0, new NearestAttackableTargetGoal<>(mob, Gulha.class, true));
        } else {
            mob.goalSelector.addGoal(1, new AvoidEntityGoal<>(mob, Gulha.class, 24.0F, 1.2, 1.5));
        }
    }

    /** Only one GULHA at a time: a second one (egg, command, flute) is not allowed in. */
    private static void onGulhaJoin(EntityJoinLevelEvent e) {
        if (e.getLevel().isClientSide() || !(e.getEntity() instanceof Gulha gulha)) return;
        ServerLevel level = (ServerLevel) e.getLevel();
        boolean other = !level.getEntities(EntityTypeTest.forClass(Gulha.class), g -> g != gulha && g.isAlive() && g.baby == gulha.baby).isEmpty();
        if (other) e.setCanceled(true);
    }

    /** Anvil: shark tooth + shears = flute. The shears are used up. */
    private static void onAnvil(AnvilUpdateEvent e) {
        if (e.getLeft().is(SHARK_TOOTH.get()) && e.getRight().is(Items.SHEARS)) {
            e.setOutput(new ItemStack(FLUTE.get()));
            e.setCost(2);
            e.setMaterialCost(1);
        }
    }

    /** Nobody sneaks out of his jaws. */
    private static void onDismount(EntityMountEvent e) {
        if (e.isDismounting() && !e.getLevel().isClientSide() && e.getEntityBeingMounted() instanceof Gulha g
                && g.isAlive() && !g.isRemoved() && g.action() == Gulha.HOLD
                && e.getEntityMounting() instanceof Player p && p.isAlive() && p.isShiftKeyDown()) {
            e.setCanceled(true);
        }
    }

    public GulhaMod() {
        IEventBus bus = FMLJavaModLoadingContext.get().getModEventBus();
        ENTITIES.register(bus);
        BLOCKS.register(bus);
        TABS.register(bus);
        MinecraftForge.EVENT_BUS.addListener(GulhaMod::onJoin);
        MinecraftForge.EVENT_BUS.addListener(GulhaMod::onDismount);
        MinecraftForge.EVENT_BUS.addListener(GulhaMod::onAnvil);
        MinecraftForge.EVENT_BUS.addListener(GulhaMod::onGulhaJoin);
        MinecraftForge.EVENT_BUS.addListener(Summons::tick);
        ITEMS.register(bus);
        SOUNDS.register(bus);
        bus.addListener((EntityAttributeCreationEvent e) -> {
            e.put(GULHA.get(), Gulha.attributes(false).build());
            e.put(BABY.get(), Gulha.attributes(true).build());
        });
    }
}
