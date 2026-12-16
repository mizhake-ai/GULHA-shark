package com.gulha;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.DustParticleOptions;
import org.joml.Vector3f;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.BossEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.control.BodyRotationControl;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.ForgeEventFactory;

import java.util.HashMap;
import java.util.Map;

public class Gulha extends Monster {
    public static final int NONE = 0, SCREECH = 1, SNIFF = 2, BITE = 3, EAT = 4, HOLD = 5, BREATH = 6, TAIL = 7, STALK = 8, LEAP = 9, LAND = 10, FALLEN = 11, PEEK = 12, HEADBUTT = 13, SEARCH = 14;

    private static final EntityDataAccessor<Integer> ACTION = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> KIND = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> BURROW = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Integer> SLAMMED = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.INT);
    /** Client side: entity id of the prey lying after a slam, and the game time it was last seen so. */
    public static final java.util.Map<Integer, Long> LYING = new java.util.HashMap<>();
    private static final EntityDataAccessor<Boolean> FRENZY = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Float> BREATH_RANGE = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> BREATH_DROP = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> AIM = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.FLOAT);

    /** Ticks since the current action began, counted on both sides. */
    public int actionTicks;
    private int lastAction;
    /** Client-side step cycle. */
    public float gait, gaitO;
    private double stepDistance;

    /** Where he wants to go this tick. */
    float driveYaw;
    double driveSpeed;
    private int wanderTime, stuckTime, detourTime, detourSide = 1;
    private boolean ambushReady;
    private int ramCooldown, burrowTimer, ambushTimer, lungeTicks, trapTimer, barTimer;
    private Vec3 trapSample = Vec3.ZERO;
    /** Client side: smoothed speed, to avoid stuttering between standing and walking poses. */
    public float smoothMove, smoothMoveO, finLevel, finLevelO;
    private boolean leaping;
    private int stage, stageTime = 1200;
    private int weaveTime, lookTime;
    private float weaveDir = 1, headYaw;
    private double leapVy, leapX, leapZ;

    /** Rotten meat stored up for the toxic breath, 0 to 5. */
    int toxin;
    /** Ticks until he is hungry for passing animals again. */
    int fed;
    private int meal;
    private boolean swimNext;
    private Vec3 lastSeen;
    private int searchTicks;
    private java.util.UUID callPlayer;
    private boolean leapAttack;

    void showBar() { barTimer = 50; }

    void callTo(Player player) { callPlayer = player.getUUID(); }

    void setLastSeen(Vec3 where) {
        lastSeen = where;
        searchTicks = 1200;
    }

    void lunge() { lungeTicks = 8; }
    boolean leapActive() { return leaping && !noPhysics; }
    boolean lunging() { return lungeTicks > 0; }

    boolean hungry() { return fed <= 0; }

    /** Called after each kill: a meal is 3 to 7 animals, big ones count double. */
    void ate(float size) {
        if (meal <= 0) meal = 3 + random.nextInt(5);
        meal -= size >= 20 ? 2 : 1;
        if (meal <= 0) {
            meal = 0;
            fed = 3600 + random.nextInt(2400);
            swimNext = true;
        }
    }
    private int burpIn;
    private final ServerBossEvent breathBar = new ServerBossEvent(Component.translatable("bossbar.gulha.breath"),
            BossEvent.BossBarColor.GREEN, BossEvent.BossBarOverlay.NOTCHED_10);

    public Gulha(EntityType<? extends Gulha> type, Level level) {
        super(type, level);
        setMaxUpStep(2.0F);
    }

    public static AttributeSupplier.Builder attributes() {
        // 1024 is the vanilla cap; damage is scaled in hurt() so it behaves as 10,000.
        return Monster.createMonsterAttributes()
                .add(Attributes.MAX_HEALTH, 1024.0)
                .add(Attributes.MOVEMENT_SPEED, 0.25)
                .add(Attributes.ATTACK_DAMAGE, 40.0)
                .add(Attributes.KNOCKBACK_RESISTANCE, 1.0)
                .add(Attributes.FOLLOW_RANGE, 100.0);
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(2, new HuntGoal(this));
    }

    @Override
    protected BodyRotationControl createBodyControl() {
        return new BodyRotationControl(this) {
            @Override
            public void clientTick() {
                yBodyRot = getYRot();
            }
        };
    }

    @Override
    protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(ACTION, NONE);
        entityData.define(KIND, 0);
        entityData.define(AIM, 0.0F);
        entityData.define(BURROW, false);
        entityData.define(FRENZY, false);
        entityData.define(SLAMMED, 0);
        entityData.define(BREATH_RANGE, 0.0F);
        entityData.define(BREATH_DROP, 0.0F);
    }

    public int action() { return entityData.get(ACTION); }
    public int kind() { return entityData.get(KIND); }
    void setSlammed(int id) { entityData.set(SLAMMED, id); }
    public boolean frenzy() { return entityData.get(FRENZY); }
    void setFrenzy(boolean on) { entityData.set(FRENZY, on); }
    public float breathRange() { return entityData.get(BREATH_RANGE); }
    public float breathDrop() { return entityData.get(BREATH_DROP); }
    void diveFor(int ticks) {
        burrowTimer = ticks;
        dive();
    }

    public boolean burrowed() { return entityData.get(BURROW); }
    public boolean leaping() { return leaping; }

    public float aim() { return entityData.get(AIM); }
    void setKind(int kind) { entityData.set(KIND, kind); }
    void resetAim() { entityData.set(AIM, 0.0F); }

    void aimAt(LivingEntity target) {
        double height = target.getY() + target.getBbHeight() * 0.6 - getY();
        entityData.set(AIM, (float) Mth.clamp((height - 6.0) / 4.5, -1.0, 1.0));
    }

    void act(int action) {
        entityData.set(ACTION, action);
        actionTicks = 0;
        lastAction = action;
    }

    @Override
    public void tick() {
        super.tick();
        if (action() != lastAction) {
            lastAction = action();
            actionTicks = 0;
        } else {
            actionTicks++;
        }
        double dx = getX() - xo, dz = getZ() - zo;
        float moved = (float) Math.sqrt(dx * dx + dz * dz);
        if (level().isClientSide) {
            if (entityData.get(SLAMMED) != 0) LYING.put(entityData.get(SLAMMED), level().getGameTime());
            gaitO = gait;
            smoothMoveO = smoothMove;
            smoothMove += (Math.min(moved, 0.6F) - smoothMove) * 0.25F;
            finLevelO = finLevel;
            boolean cruise = (burrowed() || swimmingDeep()) && (action() == NONE || action() == STALK);
            finLevel += ((cruise ? 1.0F : burrowed() || swimmingDeep() ? 0.3F : 0.0F) - finLevel) * 0.05F;
            // Longer strides but a quicker rhythm when he runs.
            gait += Math.min(moved, 1.0F) / (moved > 0.18F ? 6.0F : 8.4F);
            return;
        }
        if (ramCooldown > 0) ramCooldown--;
        if (lungeTicks > 0) lungeTicks--;
        if (barTimer > 0) barTimer--;
        trapCheck();
        if (fed > 0) fed--;
        breathBar.setProgress(toxin / 5.0F);
        breathBar.setVisible(toxin > 0 && barTimer > 0);
        if (burpIn > 0 && --burpIn == 0) burp();
        if (tickCount % 100 == 0 && !cracks.isEmpty()) crackTick();
        if (!zones.isEmpty()) zoneTick();
        int act = action();
        if (act == LAND && actionTicks >= 26) act(NONE);
        if ((act == SCREECH || act == SNIFF) && getTarget() == null && actionTicks >= 60) act(NONE);
        if (act == STALK && getTarget() == null && actionTicks >= 90) act(NONE);
        if (act == FALLEN && actionTicks >= 68) act(NONE);
        if (act == HEADBUTT && actionTicks >= 14) act(NONE);
        if (act == SEARCH && getTarget() == null && actionTicks >= 100) act(NONE);
        if (tickCount % 2 == 0 && !burrowed() && !leaping && (driveSpeed > 0 || getTarget() != null) && ForgeEventFactory.getMobGriefingEvent(level(), this)) {
            demolish();
        }
        if (onGround()) {
            stepDistance += moved;
            if (stepDistance > 4.0) {
                stepDistance = 0;
                footstep();
            }
        }
    }

    private void footstep() {
        playSound(GulhaMod.STEP.get(), 2.0F, 0.9F + random.nextFloat() * 0.2F);
        ServerLevel server = (ServerLevel) level();
        BlockState ground = server.getBlockState(getOnPos());
        if (!ground.isAir()) {
            server.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, ground),
                    getX(), getY() + 0.2, getZ(), 40, 2.0, 0.2, 2.0, 0.15);
            server.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, getX(), getY() + 0.3, getZ(), 3, 1.8, 0.1, 1.8, 0.005);
        }
        if (!ForgeEventFactory.getMobGriefingEvent(level(), this)) return;
        // Trampled grass turns into a dirt path, as with a shovel.
        for (int i = 0; i < 10; i++) {
            BlockPos pos = BlockPos.containing(getX() + random.nextInt(5) - 2, getY() - 0.5, getZ() + random.nextInt(5) - 2);
            if (!server.getBlockState(pos).is(Blocks.GRASS_BLOCK)) continue;
            BlockState above = server.getBlockState(pos.above());
            if (!above.isAir() && !above.canBeReplaced()) continue;
            if (!above.isAir()) server.destroyBlock(pos.above(), false);
            server.setBlockAndUpdate(pos, Blocks.DIRT_PATH.defaultBlockState());
        }
    }

    /** Caught between walls or in a pit: he digs himself out through the ground. */
    private void trapCheck() {
        if (tickCount % 60 != 0) return;
        boolean wants = getTarget() != null || driveSpeed > 0.05;
        boolean free = burrowed() || leaping || action() == HOLD || action() == FALLEN || action() == LAND;
        if (wants && !free && position().distanceTo(trapSample) < 2.0) {
            if (++trapTimer >= 2) {
                trapTimer = 0;
                burrowTimer = 70;
                dive();
            }
        } else {
            trapTimer = 0;
        }
        trapSample = position();
    }

    /** Deep enough to swim: there is water at chest height. */
    public boolean swimmingDeep() {
        return level().getFluidState(BlockPos.containing(getX(), getY() + 3.0, getZ())).is(FluidTags.WATER);
    }

    private double waterSurface() {
        BlockPos.MutableBlockPos pos = BlockPos.containing(getX(), getY() + 3.0, getZ()).mutable();
        for (int i = 0; i < 60 && level().getFluidState(pos).is(FluidTags.WATER); i++) pos.move(0, 1, 0);
        return pos.getY();
    }

    boolean canBurrow() {
        BlockState under = level().getBlockState(getOnPos());
        return onGround() && !swimmingDeep() && (Resist.terrain(under) || under.is(BlockTags.DIRT) || under.is(Blocks.GRASS_BLOCK)
                || under.is(BlockTags.SAND) || under.is(BlockTags.BASE_STONE_OVERWORLD));
    }

    private LivingEntity nearestAnimal() {
        LivingEntity best = null;
        for (LivingEntity e : level().getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(100),
                x -> x != this && x.isAlive() && !(x instanceof Gulha) && !(x instanceof net.minecraft.world.entity.player.Player))) {
            if (best == null || distanceToSqr(e) < distanceToSqr(best)) best = e;
        }
        return best;
    }

    /** What he does when nothing is hunting him: look for food, patrol, mark his ground, sink and cruise. */
    private void wander() {
        if (burrowed()) {
            if (--wanderTime <= 0) {
                wanderTime = 100 + random.nextInt(150);
                driveYaw = getYRot() + random.nextInt(121) - 60;
            }
            if (--burrowTimer <= 0) {
                surface(false);
                stage = 0;
                stageTime = 1800 + random.nextInt(1800);
            }
            // Towards the end of the swim he goes looking for prey to come up under.
            if ((burrowTimer < 500 || hungry()) && getTarget() == null && tickCount % 40 == 0) {
                LivingEntity prey = nearestAnimal();
                if (prey != null && (hungry() || random.nextBoolean())) setTarget(prey);
            }
            return;
        }
        // Called by the flute: walks towards the player, then goes for him.
        if (callPlayer != null) {
            Player caller = level().getPlayerByUUID(callPlayer);
            if (caller == null) {
                callPlayer = null;
            } else {
                double dx = caller.getX() - getX(), dz = caller.getZ() - getZ();
                if (dx * dx + dz * dz < 35 * 35) {
                    callPlayer = null;
                    setTarget(caller);
                    return;
                }
                driveYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
                driveSpeed = 0.18;
                wanderTime = 10;
                return;
            }
        }
        // Goes back to the last place where he noticed an intruder, and sniffs around there.
        if (lastSeen != null && --searchTicks > 0) {
            double dx = lastSeen.x - getX(), dz = lastSeen.z - getZ();
            if (dx * dx + dz * dz < 100) {
                lastSeen = null;
                act(SNIFF);
                playSound(GulhaMod.SNIFF.get(), 2.0F, 1.0F);
                driveSpeed = 0;
                wanderTime = 60;
                return;
            }
            driveYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
            driveSpeed = 0.18;
            wanderTime = 10;
            return;
        }
        lastSeen = null;
        if (swimNext) {
            // After a full meal: down into the ground or the water for a long swim.
            swimNext = false;
            startSwim();
            if (burrowed() || swimmingDeep()) return;
        }
        if (--stageTime <= 0) {
            advanceStage();
            if (burrowed()) return;
        }
        if (--wanderTime > 0) return;
        wanderTime = 80 + random.nextInt(120);
        int roll = stage == 0 && random.nextInt(100) < 55 ? random.nextInt(32) : 46 + random.nextInt(54);
        if (hungry() && random.nextInt(100) < 80) {
            LivingEntity animal = nearestAnimal();
            if (animal != null) {
                // Goes to see what the animals in his range are doing, and eats.
                driveYaw = (float) (Math.toDegrees(Math.atan2(animal.getZ() - getZ(), animal.getX() - getX())) - 90);
                driveSpeed = 0.2;
                wanderTime = 50;
                if ((canBurrow() || swimmingDeep()) && random.nextInt(3) == 0) {
                    burrowTimer = 400 + random.nextInt(400);
                    if (!swimmingDeep()) dive();
                }
                return;
            }
        }
        Float water = roll >= 44 && roll < 58 ? findWater() : null;
        if (roll < 10) {
            // Marks his territory.
            act(SCREECH);
            playSound(GulhaMod.ROAR.get(), 3.5F, 0.9F);
            driveSpeed = 0;
        } else if (roll < 20) {
            act(SNIFF);
            playSound(GulhaMod.SNIFF.get(), 2.0F, 1.0F);
            driveSpeed = 0;
        } else if (roll < 32) {
            if (random.nextBoolean()) {
                // Stops and searches: head to both sides, low, then high, like an animal that has lost a scent.
                act(SEARCH);
                driveSpeed = 0;
                wanderTime = 100;
            } else {
                // Creeps along low, searching.
                act(STALK);
                driveSpeed = 0.06;
                driveYaw = getYRot() + random.nextInt(61) - 30;
                wanderTime = 90;
            }
        } else if (roll < 46 && (canBurrow() || swimmingDeep())) {
            burrowTimer = 500 + random.nextInt(700);
            if (!swimmingDeep()) dive();
            wanderTime = 40;
        } else if (water != null) {
            driveYaw = water;
            driveSpeed = 0.2;
            wanderTime = 180;
        } else if (roll < 74) {
            // Moves on to another part of his territory.
            driveYaw = getYRot() + random.nextInt(181) - 90;
            driveSpeed = 0.14;
            wanderTime = 220;
        } else if (roll < 80) {
            driveSpeed = 0;
        } else {
            driveSpeed = 0.09;
            driveYaw = getYRot() + random.nextInt(161) - 80;
        }
    }

    private void advanceStage() {
        if (stage == 0) {
            // Hungry again: he goes after a whole meal of 3 to 7 animals.
            stage = 1;
            stageTime = 2400;
            fed = 0;
            if (meal <= 0) meal = 3 + random.nextInt(5);
        } else if (stage == 1) {
            startSwim();
        } else {
            stage = 0;
            stageTime = 1800 + random.nextInt(1800);
        }
    }

    private void startSwim() {
        stage = 2;
        stageTime = 3000 + random.nextInt(2400);
        if (canBurrow() || swimmingDeep()) {
            burrowTimer = stageTime;
            if (!swimmingDeep()) dive();
            wanderTime = 40;
        } else {
            stage = 0;
            stageTime = 1800 + random.nextInt(1800);
        }
    }

    /** Direction to the nearest bank, or null. */
    private Float findLand() {
        for (int r = 10; r <= 40; r += 10) {
            for (int k = 0; k < 8; k++) {
                double angle = k * Math.PI / 4;
                int x = Mth.floor(getX() + Math.cos(angle) * r), z = Mth.floor(getZ() + Math.sin(angle) * r);
                int y = level().getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
                if (!level().getFluidState(new BlockPos(x, y, z)).is(FluidTags.WATER) && !level().getBlockState(new BlockPos(x, y, z)).isAir()) {
                    return (float) (Math.toDegrees(Math.atan2(z - getZ(), x - getX())) - 90);
                }
            }
        }
        return null;
    }

    /** Direction to nearby open water, or null. */
    private Float findWater() {
        for (int r = 10; r <= 40; r += 10) {
            for (int k = 0; k < 8; k++) {
                double angle = k * Math.PI / 4;
                int x = Mth.floor(getX() + Math.cos(angle) * r), z = Mth.floor(getZ() + Math.sin(angle) * r);
                int y = level().getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
                if (level().getFluidState(new BlockPos(x, y, z)).is(FluidTags.WATER)) {
                    return (float) (Math.toDegrees(Math.atan2(z - getZ(), x - getX())) - 90);
                }
            }
        }
        return null;
    }

    /** Sinks into the ground, leaving only the back fins above it. */
    void dive() {
        entityData.set(BURROW, true);
        noPhysics = true;
        setNoGravity(true);
        playSound(GulhaMod.DIG.get(), 2.0F, 0.9F);
        ambushTimer = 0;
    }

    /** Bursts out of the ground or the water. {@code attack}: higher jump, towards the prey. */
    void surface(boolean attack) {
        LivingEntity target = getTarget();
        double vy = attack ? 1.6 : 1.3;
        double hx = 0, hz = 0;
        if (attack && target != null) {
            double dx = target.getX() - getX(), dz = target.getZ() - getZ();
            double dist = Math.sqrt(dx * dx + dz * dz);
            double speed = Math.min(0.25, Math.max(0, dist - 2.5) / 30.0);
            if (dist > 0.01) {
                hx = dx / dist * speed;
                hz = dz / dist * speed;
                setYRot((float) (Math.toDegrees(Math.atan2(dz, dx)) - 90));
                yBodyRot = getYRot();
            }
        }
        boolean water = level().getFluidState(BlockPos.containing(getX(), groundTop() - 1, getZ())).is(FluidTags.WATER);
        leapAttack = attack;
        entityData.set(BURROW, false);
        leaping = true;
        leapVy = vy;
        leapX = hx;
        leapZ = hz;
        noPhysics = true;
        setNoGravity(true);
        act(LEAP);
        playSound(water ? GulhaMod.EMERGE_WATER.get() : GulhaMod.EMERGE.get(), 4.0F, 1.0F);
        burst(attack ? 160 : 90);
    }

    private void burst(int amount) {
        if (!(level() instanceof ServerLevel server)) return;
        double top = server.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, (int) getX(), (int) getZ());
        if (swimmingDeep()) {
            server.sendParticles(ParticleTypes.SPLASH, getX(), top + 0.2, getZ(), amount * 2, 3.0, 0.4, 3.0, 0.6);
            server.sendParticles(ParticleTypes.BUBBLE_POP, getX(), top + 0.2, getZ(), amount, 3.0, 0.4, 3.0, 0.3);
        } else {
            BlockState ground = server.getBlockState(BlockPos.containing(getX(), top - 1, getZ()));
            if (!ground.isAir()) {
                server.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, ground), getX(), top + 0.3, getZ(), amount * 2, 2.5, 0.5, 2.5, 0.5);
            }
            server.sendParticles(ParticleTypes.POOF, getX(), top + 0.3, getZ(), amount / 2, 2.5, 0.5, 2.5, 0.2);
        }
    }

    /** Warning of the attack: earth or water boils for a couple of seconds where he will come out. */
    private boolean ambushStep(LivingEntity target, boolean water) {
        double dx = target.getX() - getX(), dz = target.getZ() - getZ();
        double flat = Math.sqrt(dx * dx + dz * dz);
        if (flat > 30 || (water && target.isInWater())) {
            ambushTimer = 0;
            ambushReady = false;
            return false;
        }
        ServerLevel server = (ServerLevel) level();
        if (ambushTimer == 0 && !ambushReady) ambushTimer = 55;
        if (ambushTimer > 0 && --ambushTimer == 0) ambushReady = true;
        // The earth jumps in the middle and less around it, on the spot where he is heading.
        double tx = target.getX(), tz = target.getZ();
        BlockState ground = server.getBlockState(BlockPos.containing(tx, target.getY() - 0.5, tz));
        for (int ox = -1; ox <= 1; ox++) {
            for (int oz = -1; oz <= 1; oz++) {
                int amount = ox == 0 && oz == 0 ? 6 : 2;
                if (water) server.sendParticles(ParticleTypes.SPLASH, tx + ox * 2, target.getY() + 0.9, tz + oz * 2, amount * 2, 0.4, 0.1, 0.4, 0.15);
                else if (!ground.isAir()) server.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, ground),
                        tx + ox * 2, target.getY() + 0.2, tz + oz * 2, amount, 0.5, 0.1, 0.5, 0.3);
            }
        }
        if (ambushTimer % 20 == 0) playSound(GulhaMod.DIG.get(), 2.0F, 0.8F);
        // After the warning he speeds up until he is right under the prey, and only then bursts out.
        if (ambushReady && flat <= 2.6) {
            ambushReady = false;
            surface(true);
            return true;
        }
        return false;
    }

    private double groundTop() {
        return level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth.floor(getX()), Mth.floor(getZ()));
    }

    /** Underground he swims like a shark in the sea, only the fins show. */
    private void burrowTravel() {
        LivingEntity target = getTarget();
        noPhysics = true;
        double speed = 0.22;
        float wanted = getYRot();
        if (target == null) {
            weave();
            wanted = getYRot();
        } else {
            wanted = (float) (Math.toDegrees(Math.atan2(target.getZ() - getZ(), target.getX() - getX())) - 90);
            speed = 0.5;
            if (ambushStep(target, false)) return;
            if (ambushTimer > 0) speed = 0.15;
            else if (ambushReady) speed = 0.45;
        }
        float yaw = Mth.approachDegrees(getYRot(), wanted, 6);
        setYRot(yaw);
        yBodyRot = yaw;
        setYHeadRot(yaw);
        float angle = yaw * Mth.DEG_TO_RAD;
        double vy = Mth.clamp((groundTop() - 7.9 - getY()) * 0.15, -0.5, 0.5);
        Vec3 step = new Vec3(-Mth.sin(angle) * speed, vy, Mth.cos(angle) * speed);
        move(MoverType.SELF, step);
        setDeltaMovement(Vec3.ZERO);
        calculateEntityAnimation(false);
        ServerLevel server = (ServerLevel) level();
        double top = groundTop();
        if (tickCount % 2 == 0) {
            BlockState ground = server.getBlockState(BlockPos.containing(getX(), top - 1, getZ()));
            double fx = -Mth.sin(angle), fz = Mth.cos(angle);
            // Earth thrown up to both sides of the fin, a V that fades behind him.
            for (int k = 0; k < 5; k++) {
                double back = 1.0 + k * 1.2, side = 0.9 + k * 0.35;
                for (int s = -1; s <= 1; s += 2) {
                    double px = getX() + fx * (1.5 - back) + fz * side * s;
                    double pz = getZ() + fz * (1.5 - back) - fx * side * s;
                    if (!ground.isAir()) server.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, ground),
                            px, top + 0.4, pz, 3, 0.15, 0.2, 0.15, 0.12 - k * 0.02);
                }
            }
            server.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, getX() + fx * 1.5, top + 0.8, getZ() + fz * 1.5, 1, 0.3, 0.1, 0.3, 0.01);
        }
        if (tickCount % 50 == 0) playSound(GulhaMod.DIG.get(), 2.0F, 0.9F);
    }

    /** The jump out of the ground, and the fall. */
    private void leapTravel() {
        LivingEntity target = getTarget();
        double top = groundTop();
        noPhysics = leapVy > 0 && getY() < top - 0.2;
        if (target != null && leapVy < 0.3) {
            leapX += Mth.clamp((target.getX() - getX()) * 0.004, -0.02, 0.02);
            leapZ += Mth.clamp((target.getZ() - getZ()) * 0.004, -0.02, 0.02);
        }
        leapVy = (leapVy - 0.08) * 0.98;
        move(MoverType.SELF, new Vec3(leapX, leapVy, leapZ));
        setDeltaMovement(leapX, leapVy, leapZ);
        if (leapVy < 0 && !noPhysics && (onGround() || swimmingDeep() && getY() <= top - 5)) land();
        if (tickCount % 20 == 0 && swimmingDeep()) burst(20);
    }

    private void land() {
        leaping = false;
        noPhysics = false;
        setNoGravity(false);
        setDeltaMovement(Vec3.ZERO);
        if (action() != HOLD) act(LAND);
        playSound(GulhaMod.STEP.get(), 2.0F, 0.5F);
        burst(60);
        for (LivingEntity e : level().getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(7, 1, 7))) {
            if (e == this || !e.canBeSeenAsEnemy() || e == getVehicle()) continue;
            Vec3 away = new Vec3(e.getX() - getX(), 0, e.getZ() - getZ()).normalize().scale(1.2);
            e.hurt(damageSources().mobAttack(this), e instanceof net.minecraft.world.entity.player.Player ? 5.0F : 16.0F);
            e.setDeltaMovement(away.x, 0.6, away.z);
            e.hurtMarked = true;
        }
    }

    @Override public boolean isInWall() { return false; }

    private void weave() {
        if (--weaveTime <= 0) {
            weaveTime = 120 + random.nextInt(140);
            weaveDir = random.nextBoolean() ? 1 : -1;
        }
        setYRot(getYRot() + weaveDir * 1.1F);
        yBodyRot = getYRot();
    }

    /** Standing still he only moves his head: looks around, sniffs, raises and lowers it. */
    private void glance() {
        boolean idle = getTarget() == null && (action() == NONE || action() == STALK) && driveSpeed < 0.2 && !swimmingDeep() && !burrowed();
        if (idle && --lookTime <= 0) {
            lookTime = 40 + random.nextInt(90);
            headYaw = random.nextInt(101) - 50;
            entityData.set(AIM, random.nextFloat() * 1.1F - 0.5F);
        }
        if (!idle) {
            headYaw = 0;
            return;
        }
        float step = Mth.approachDegrees(Mth.wrapDegrees(getYHeadRot() - getYRot()), headYaw, 3.0F);
        setYHeadRot(getYRot() + step);
    }

    /** He steers himself: heavy turns, straight charges, no path finding. */
    @Override
    public void travel(Vec3 input) {
        if (level().isClientSide || !isEffectiveAi()) {
            super.travel(input);
            return;
        }
        if (leaping) {
            leapTravel();
            return;
        }
        if (burrowed()) {
            if (getTarget() == null) wander();
            burrowTravel();
            return;
        }
        if (getTarget() == null && (action() == NONE || action() == SCREECH || action() == SNIFF)) wander();
        if (getTarget() == null && action() == NONE && swimmingDeep()) {
            // Cruises in wide arcs, crossing and circling as a shark does.
            Float bank = stage == 2 ? null : findLand();
            if (bank == null) {
                weave();
                driveSpeed = 0.22;
                driveYaw = getYRot();
            } else {
                // The swim is over: he heads for the shore.
                driveSpeed = 0.25;
                driveYaw = bank;
            }
        }
        glance();
        boolean water = swimmingDeep();
        boolean busy = action() != NONE && action() != STALK;
        double speed = busy ? 0 : driveSpeed;
        // Swimming in water also counts as the long swim of his day.
        // A leaping lunge ignores everything else.
        if (lungeTicks > 0) speed = 0.8;
        float wanted = driveYaw;
        if (detourTime > 0) {
            detourTime--;
            wanted += 75 * detourSide;
        }
        float yaw = getYRot();
        if (speed > 0) {
            // The head turns first and the body follows.
            if (speed > 0.2) setYHeadRot(Mth.approachDegrees(getYHeadRot(), wanted, 10));
            yaw = Mth.approachDegrees(yaw, wanted, speed > 0.2 ? 7 : 2.5F);
            setYRot(yaw);
            yBodyRot = yaw;
        }
        // Turns on the spot first when the prey is off to one side, instead of circling it.
        boolean pivot = Math.abs(Mth.wrapDegrees(wanted - yaw)) > 70;
        float align = Math.max(0, Mth.cos(Mth.wrapDegrees(wanted - yaw) * Mth.DEG_TO_RAD));
        double forward = pivot ? 0 : speed * (0.25 + 0.75 * align * align);
        float angle = yaw * Mth.DEG_TO_RAD;
        double vy;
        if (water) {
            double surface = waterSurface();
            double depth = surface - 7.8;
            LivingEntity target = getTarget();
            if (target != null && target.isInWater()) depth = Math.min(depth, target.getY() - 5.0);
            if (target != null && ambushStep(target, true)) return;
            // Climbs the bank when he runs into it.
            vy = horizontalCollision && speed > 0 ? 0.4 : Mth.clamp((depth - getY()) * 0.08, -0.25, 0.25);
            if (tickCount % 2 == 0 && level() instanceof ServerLevel server) {
                // The back fin parts the water: a V-shaped wake that fades behind him.
                double wx = -Mth.sin(angle), wz = Mth.cos(angle);
                for (int k = 0; k < 6; k++) {
                    double back = 1.0 + k * 1.1, side = 0.8 + k * 0.4;
                    for (int s = -1; s <= 1; s += 2) {
                        server.sendParticles(ParticleTypes.SPLASH, getX() + wx * (1.5 - back) + wz * side * s, surface + 0.1,
                                getZ() + wz * (1.5 - back) - wx * side * s, 2, 0.1, 0.05, 0.1, 0.02);
                    }
                }
                server.sendParticles(ParticleTypes.FISHING, getX() + wx * 1.5, surface + 0.05, getZ() + wz * 1.5, 2, 0.4, 0, 0.4, 0);
            }
        } else if (onGround()) {
            vy = horizontalCollision && speed > 0 ? 0.75 : -0.08;
        } else {
            vy = (getDeltaMovement().y - 0.08) * 0.98;
        }
        Vec3 step = new Vec3(-Mth.sin(angle) * forward, vy, Mth.cos(angle) * forward);
        move(MoverType.SELF, step);
        setDeltaMovement(step);
        calculateEntityAnimation(false);
        double gone = (getX() - xo) * (getX() - xo) + (getZ() - zo) * (getZ() - zo);
        stuckTime = speed > 0 && !pivot && horizontalCollision && gone < 0.0002 ? stuckTime + 1 : 0;
        // Stuck in a hole or against a ledge: a big leap, then try another way round.
        if (stuckTime == 15 && onGround()) {
            setDeltaMovement(-Mth.sin(angle) * 0.5, 1.15, Mth.cos(angle) * 0.5);
        }
        if (stuckTime > 45) {
            stuckTime = 0;
            detourTime = 30;
            detourSide = -detourSide;
        }
    }

    /** Cracks left on blocks he has hit but not yet broken: {hits, needed, last hit tick}. */
    private final Map<BlockPos, int[]> cracks = new HashMap<>();

    /**
     * He goes through what people build. Each kind of block takes a number of blows
     * (see Resist); what he hits and cannot break yet stays cracked.
     */
    private void demolish() {
        float angle = yBodyRot * Mth.DEG_TO_RAD;
        double fx = -Mth.sin(angle), fz = Mth.cos(angle);
        BlockState low = level().getBlockState(BlockPos.containing(getX() + fx * 3, getY() + 0.5, getZ() + fz * 3));
        // Climbs natural ground, but does not walk up onto buildings.
        setMaxUpStep(low.isAir() || Resist.terrain(low) ? 2.0F : 1.0F);
        boolean trapped = stuckTime >= 20;
        boolean ram = getTarget() != null && ramCooldown == 0;
        int toughLeft = 2, flying = 10, budget = 160;
        boolean rammed = false;
        for (int up = 0; up <= 10; up++) {
            for (int ahead = -1; ahead <= 7; ahead++) {
                for (int side = -3; side <= 3; side++) {
                    if (budget <= 0) break;
                    BlockPos pos = BlockPos.containing(getX() + fx * ahead - fz * side,
                            getY() + up + 0.1, getZ() + fz * ahead + fx * side);
                    BlockState state = level().getBlockState(pos);
                    if (state.isAir() || !state.getFluidState().isEmpty()) continue;
                    boolean leaves = state.is(BlockTags.LEAVES);
                    if (!leaves && state.getCollisionShape(level(), pos).isEmpty()) continue;
                    int needed = Resist.hits(state, level(), pos);
                    if (needed < 0) continue;
                    boolean terrain = Resist.terrain(state);
                    // Ground he can walk over is left alone, unless it is a wall above step height or he is trapped.
                    if (terrain && !(trapped && up >= 1) && (up < 2 || level().getBlockState(pos.above(2)).isAir())) continue;
                    // Close to the ground only soft things are cleared on the way; hard blocks are rammed.
                    if (needed > 1) {
                        if (!ram || up < 1 || ahead < 2 || ahead > 6 || side < -2 || side > 2 || state.hasBlockEntity()) continue;
                        rammed = true;
                        int[] c = cracks.computeIfAbsent(pos.immutable(), k -> new int[]{0, needed, 0});
                        c[0]++;
                        c[2] = tickCount;
                        if (c[0] < needed || toughLeft <= 0) {
                            level().destroyBlockProgress(pos.hashCode(), pos, Math.min(9, c[0] * 9 / needed));
                            continue;
                        }
                        toughLeft--;
                        cracks.remove(pos);
                        level().destroyBlockProgress(pos.hashCode(), pos, -1);
                    }
                    budget--;
                    if (leaves) {
                        level().destroyBlock(pos, false, this);
                    } else if (state.is(BlockTags.LOGS)) {
                        // The whole trunk comes down, as items.
                        for (BlockPos log = pos; budget > -40 && level().getBlockState(log).is(BlockTags.LOGS); log = log.above()) {
                            level().destroyBlock(log, true, this);
                            budget--;
                        }
                    } else if ((terrain || needed > 1) && !state.hasBlockEntity() && flying > 0) {
                        flying--;
                        fling(pos, state, fx, fz);
                    } else {
                        // Wood, fences, glass, furniture...: they break and drop as items.
                        level().destroyBlock(pos, true, this);
                    }
                }
            }
        }
        if (rammed) {
            if (action() == NONE) act(HEADBUTT);
            ramCooldown = 30;
            playSound(GulhaMod.STEP.get(), 2.0F, 0.6F);
        }
    }

    /** Keeps the cracks on screen, and lets old ones heal. */
    private void crackTick() {
        for (java.util.Iterator<Map.Entry<BlockPos, int[]>> it = cracks.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<BlockPos, int[]> e = it.next();
            int[] c = e.getValue();
            if (tickCount - c[2] > 1200 || level().getBlockState(e.getKey()).isAir()) {
                level().destroyBlockProgress(e.getKey().hashCode(), e.getKey(), -1);
                it.remove();
            } else {
                level().destroyBlockProgress(e.getKey().hashCode(), e.getKey(), Math.min(9, c[0] * 9 / c[1]));
            }
        }
    }

    private void fling(BlockPos pos, BlockState state, double fx, double fz) {
        level().levelEvent(2001, pos, Block.getId(state));
        FallingBlockEntity block = FallingBlockEntity.fall(level(), pos, state);
        block.setDeltaMovement(fx * 0.35 + (random.nextDouble() - 0.5) * 0.3, 0.25 + random.nextDouble() * 0.3,
                fz * 0.35 + (random.nextDouble() - 0.5) * 0.3);
        block.hurtMarked = true;
    }

    /** Where the jaws are, for anything he holds. */
    public Vec3 mouth(double ahead, double up, double left) {
        float angle = yBodyRot * Mth.DEG_TO_RAD;
        double fx = -Mth.sin(angle), fz = Mth.cos(angle);
        return new Vec3(getX() + fx * ahead + fz * left, getY() + up, getZ() + fz * ahead - fx * left);
    }

    @Override
    protected void positionRider(Entity rider, Entity.MoveFunction move) {
        double[] p = Hold.mouth(kind(), actionTicks);
        Vec3 at = mouth(p[0], p[1], p[2]);
        move.accept(rider, at.x, at.y - rider.getBbHeight() * 0.5, at.z);
    }

    @Override public LivingEntity getControllingPassenger() { return null; }
    @Override public boolean shouldRiderSit() { return false; }

    void digest() {
        toxin = Math.min(5, toxin + 1);
        barTimer = 50;
        playSound(GulhaMod.DIGEST.get(), 2.0F, 1.0F);
        burpIn = 60;
    }

    private void burp() {
        playSound(GulhaMod.BURP.get(), 2.5F, 1.0F);
        Vec3 at = mouth(7, 6, 0);
        ((ServerLevel) level()).sendParticles(ParticleTypes.SNEEZE, at.x, at.y, at.z, 80, 1.0, 0.7, 1.0, 0.05);
    }

    private final java.util.List<double[]> zones = new java.util.ArrayList<>();
    private static final DustParticleOptions GREEN = new DustParticleOptions(new Vector3f(0.2F, 0.85F, 0.1F), 3.5F);

    /** Where the breath is aimed. */
    Vec3 breathGoal = Vec3.ZERO;

    private void addZone(double x, double z) {
        double top = level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth.floor(x), Mth.floor(z));
        if (zones.size() > 14) zones.remove(0);
        zones.add(new double[]{x, top, z, 500});
    }

    /** Poisoned ground: it kills mobs slowly and only sickens players. */
    private void zoneTick() {
        ServerLevel server = (ServerLevel) level();
        for (java.util.Iterator<double[]> it = zones.iterator(); it.hasNext(); ) {
            double[] z = it.next();
            if (--z[3] <= 0) {
                it.remove();
                continue;
            }
            if (tickCount % 2 == 0) server.sendParticles(GREEN, z[0], z[1] + 0.4, z[2], 10, 3.2, 0.25, 3.2, 0.0);
            if (tickCount % 10 != 0) continue;
            for (LivingEntity e : server.getEntitiesOfClass(LivingEntity.class,
                    new AABB(z[0] - 4.5, z[1] - 2, z[2] - 4.5, z[0] + 4.5, z[1] + 3, z[2] + 4.5))) {
                if (e == this) continue;
                if (e instanceof net.minecraft.world.entity.player.Player) {
                    e.addEffect(new MobEffectInstance(MobEffects.POISON, 60, 0), this);
                } else {
                    e.hurt(damageSources().magic(), 3.0F);
                    e.addEffect(new MobEffectInstance(MobEffects.POISON, 60, 1), this);
                }
            }
        }
    }

    /** One tick of the toxic breath: a thick green stream of spit arcing from his mouth to the ground. */
    void miasma() {
        ServerLevel server = (ServerLevel) level();
        Vec3 from = mouth(7.0, 5.5, 0);
        double dx = breathGoal.x - from.x, dz = breathGoal.z - from.z;
        double flat = Math.max(0.01, Math.sqrt(dx * dx + dz * dz));
        double range = Mth.clamp(flat, 10, 22);
        double ux = dx / flat, uz = dz / flat;
        double groundY = server.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth.floor(from.x + ux * range), Mth.floor(from.z + uz * range));
        double drop = groundY - from.y;
        entityData.set(BREATH_RANGE, (float) range);
        entityData.set(BREATH_DROP, (float) drop);
        double front = Math.min(range, actionTicks * 1.6);
        for (double s = Math.max(0, front - 12); s <= front; s += 0.6) {
            double u = s / range;
            double px = from.x + ux * s, py = from.y + drop * u * u, pz = from.z + uz * s;
            server.sendParticles(GREEN, px, py, pz, 1, 0.3, 0.3, 0.3, 0);
            if (random.nextInt(3) == 0) server.sendParticles(ParticleTypes.ITEM_SLIME, px, py, pz, 2, 0.3, 0.3, 0.3, 0.03);
        }
        if (front >= range * 0.9) {
            Vec3 end = new Vec3(from.x + ux * range, groundY, from.z + uz * range);
            server.sendParticles(GREEN, end.x, end.y + 0.5, end.z, 12, 1.6, 0.4, 1.6, 0);
            if (actionTicks % 8 == 0) addZone(end.x, end.z);
        }
        if (actionTicks % 10 != 0) return;
        for (LivingEntity e : server.getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(26))) {
            if (e == this) continue;
            for (double s = 0; s <= front; s += 1.5) {
                double u = s / range;
                double px = from.x + ux * s, py = from.y + drop * u * u, pz = from.z + uz * s;
                if (e.getBoundingBox().inflate(2.0).contains(px, py, pz)) {
                    e.addEffect(new MobEffectInstance(MobEffects.POISON, 160, 1), this);
                    e.addEffect(new MobEffectInstance(MobEffects.CONFUSION, 160, 0), this);
                    break;
                }
            }
        }
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        // 1024 real points stand for 10,000: every blow counts for a tenth of its value.
        boolean hit = super.hurt(source, amount * (1024.0F / 10000.0F));
        if (hit && !level().isClientSide && source.getEntity() instanceof LivingEntity attacker
                && attacker != this && attacker.canBeSeenAsEnemy()
                && (getTarget() == null || distanceToSqr(attacker) < distanceToSqr(getTarget()))) {
            setTarget(attacker);
        }
        return hit;
    }

    @Override
    public boolean canBeAffected(MobEffectInstance effect) {
        return effect.getEffect() != MobEffects.POISON && super.canBeAffected(effect);
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("Toxin", toxin);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        toxin = tag.getInt("Toxin");
    }

    @Override
    public void startSeenByPlayer(ServerPlayer player) {
        super.startSeenByPlayer(player);
        breathBar.addPlayer(player);
    }

    @Override
    public void stopSeenByPlayer(ServerPlayer player) {
        super.stopSeenByPlayer(player);
        breathBar.removePlayer(player);
    }

    @Override public boolean causeFallDamage(float distance, float factor, DamageSource source) { return false; }
    @Override public boolean canBreatheUnderwater() { return true; }
    @Override public boolean isPushedByFluid() { return false; }
    // No body pushing, so players and mobs can walk under it. It can still be hit.
    @Override public boolean isPushable() { return false; }
    @Override protected void doPush(Entity other) { }
    private int lastHurtSound = -100;

    /** One cry every few seconds, so continuous damage is not a constant howl. */
    @Override
    protected void playHurtSound(DamageSource source) {
        if (tickCount - lastHurtSound < 70) return;
        lastHurtSound = tickCount;
        playSound(GulhaMod.HURT.get(), 1.0F, getVoicePitch());
    }

    /** Sweep of the tail: whatever is behind him, or right at his feet, flies and is left dizzy. */
    void tailSweep() {
        playSound(GulhaMod.SWEEP.get(), 3.0F, 1.0F);
        float angle = yBodyRot * Mth.DEG_TO_RAD;
        double bx = Mth.sin(angle), bz = -Mth.cos(angle);
        for (LivingEntity e : level().getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(11, 2, 11))) {
            if (e == this || !e.canBeSeenAsEnemy() || e == getVehicle()) continue;
            double dx = e.getX() - getX(), dz = e.getZ() - getZ();
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist < 0.01 || dist > 11 + e.getBbWidth()) continue;
            // The tail reaches the whole half behind him; close in, all around.
            if (dist > 5 && (dx * bx + dz * bz) / dist < 0.1) continue;
            Vec3 away = new Vec3(dx, 0, dz).normalize().scale(2.0);
            e.hurt(damageSources().mobAttack(this), e instanceof net.minecraft.world.entity.player.Player ? 7.0F : 30.0F);
            e.setDeltaMovement(away.x, 0.9, away.z);
            e.hurtMarked = true;
            e.addEffect(new MobEffectInstance(MobEffects.CONFUSION, 140, 0), this);
            e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 50, 2), this);
        }
    }

    @Override protected void playStepSound(BlockPos pos, BlockState state) { }
    @Override protected SoundEvent getAmbientSound() { return random.nextBoolean() ? GulhaMod.BREATH.get() : GulhaMod.GROWL.get(); }
    @Override public int getAmbientSoundInterval() { return 200; }
    @Override protected SoundEvent getHurtSound(DamageSource source) { return GulhaMod.HURT.get(); }
    @Override protected SoundEvent getDeathSound() { return GulhaMod.ROAR.get(); }
    @Override protected float getSoundVolume() { return 1.6F; }
    @Override public boolean removeWhenFarAway(double distance) { return false; }
    @Override public AABB getBoundingBoxForCulling() { return getBoundingBox().inflate(action() == BREATH ? 28.0 : 12.0); }
}
