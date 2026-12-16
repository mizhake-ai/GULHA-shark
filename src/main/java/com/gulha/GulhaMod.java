package com.gulha;

import net.minecraft.resources.ResourceLocation;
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
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, ID);
    private static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(ForgeRegistries.SOUND_EVENTS, ID);

    public static final RegistryObject<EntityType<Gulha>> GULHA = ENTITIES.register("gulha",
            () -> EntityType.Builder.of(Gulha::new, MobCategory.MONSTER)
                    .sized(4.5F, 7.5F).fireImmune().updateInterval(1).clientTrackingRange(12).build(ID + ":gulha"));

    public static final RegistryObject<Item> EGG = ITEMS.register("gulha_spawn_egg",
            () -> new ForgeSpawnEggItem(GULHA, 0x2b3038, 0xb5392c, new Item.Properties()));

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
        MinecraftForge.EVENT_BUS.addListener(GulhaMod::onJoin);
        MinecraftForge.EVENT_BUS.addListener(GulhaMod::onDismount);
        ITEMS.register(bus);
        SOUNDS.register(bus);
        bus.addListener((EntityAttributeCreationEvent e) -> e.put(GULHA.get(), Gulha.attributes().build()));
        bus.addListener((BuildCreativeModeTabContentsEvent e) -> {
            if (e.getTabKey() == CreativeModeTabs.SPAWN_EGGS) e.accept(EGG);
        });
    }
}
