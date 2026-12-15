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
    public static final int NONE = 0, SCREECH = 1, SNIFF = 2, BITE = 3, EAT = 4, HOLD = 5, BREATH = 6, TAIL = 7, STALK = 8, LEAP = 9, LAND = 10, FALLEN = 11;

    private static final EntityDataAccessor<Integer> ACTION = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> KIND = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> BURROW = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.BOOLEAN);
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
    private int ramCooldown, burrowTimer, ambushTimer;
    private boolean leaping;
    private int weaveTime, lookTime;
    private float weaveDir = 1, headYaw;
    private double leapVy, leapX, leapZ;
    private final Map<BlockPos, Integer> damaged = new HashMap<>();

    /** Rotten meat stored up for the toxic breath, 0 to 5. */
    int toxin;
    /** Ticks until he is hungry for passing animals again. */
    int fed;
    private int meal;
    private boolean leapAttack;

    boolean hungry() { return fed <= 0; }

    /** Called after each kill: a meal is 3 to 7 animals, big ones count double. */
    void ate(float size) {
        if (meal <= 0) meal = 3 + random.nextInt(5);
        meal -= size >= 20 ? 2 : 1;
        if (meal <= 0) {
            meal = 0;
            fed = 3600 + random.nextInt(2400);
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
        // 1024 is the vanilla cap; the 10,000 health system comes in a later phase.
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
    }

    public int action() { return entityData.get(ACTION); }
    public int kind() { return entityData.get(KIND); }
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
            gaitO = gait;
            // Longer strides but a quicker rhythm when he runs.
            gait += Math.min(moved, 1.0F) / (moved > 0.18F ? 6.0F : 8.4F);
            return;
        }
        if (ramCooldown > 0) ramCooldown--;
        if (fed > 0) fed--;
        breathBar.setProgress(toxin / 5.0F);
        breathBar.setVisible(toxin > 0);
        if (burpIn > 0 && --burpIn == 0) burp();
        if (!zones.isEmpty()) zoneTick();
        int act = action();
        if (act == LAND && actionTicks >= 26) act(NONE);
        if ((act == SCREECH || act == SNIFF) && getTarget() == null && actionTicks >= 60) act(NONE);
        if (act == STALK && getTarget() == null && actionTicks >= 90) act(NONE);
        if (act == FALLEN && actionTicks >= 68) act(NONE);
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

    /** Deep enough to swim: there is water at chest height. */
    public boolean swimmingDeep() {
        return level().getFluidState(BlockPos.containing(getX(), getY() + 3.0, getZ())).is(FluidTags.WATER);
    }

    private double waterSurface() {
        BlockPos.MutableBlockPos pos = BlockPos.containing(getX(), getY() + 3.0, getZ()).mutable();
        for (int i = 0; i < 60 && level().getFluidState(pos).is(FluidTags.WATER); i++) pos.move(0, 1, 0);
        return pos.getY();
    }

    private boolean canBurrow() {
        BlockState under = level().getBlockState(getOnPos());
        return onGround() && !swimmingDeep() && (natural(under) || under.is(BlockTags.DIRT) || under.is(Blocks.GRASS_BLOCK)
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
            if (--burrowTimer <= 0) surface(false);
            return;
        }
        if (--wanderTime > 0) return;
        wanderTime = 80 + random.nextInt(120);
        int roll = random.nextInt(100);
        if (hungry() && roll < 65) {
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
            // Creeps along low, searching.
            act(STALK);
            driveSpeed = 0.06;
            driveYaw = getYRot() + random.nextInt(61) - 30;
            wanderTime = 90;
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
            double speed = Math.min(0.7, dist / 33.0);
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
            return false;
        }
        ServerLevel server = (ServerLevel) level();
        if (ambushTimer == 0) ambushTimer = 55;
        ambushTimer--;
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
        if (ambushTimer <= 0 && flat < 14) {
            ambushTimer = 0;
            surface(true);
            return true;
        }
        if (ambushTimer < 0) ambushTimer = 0;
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
        if (tickCount % 40 == 0) playSound(GulhaMod.DIG.get(), 2.0F, 0.9F);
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
        if (action() != HOLD) act(leapAttack ? FALLEN : LAND);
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
            weave();
            driveSpeed = 0.22;
            driveYaw = getYRot();
        }
        glance();
        boolean water = swimmingDeep();
        boolean busy = action() != NONE && action() != STALK;
        double speed = busy ? 0 : driveSpeed;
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
            if (tickCount % 3 == 0 && level() instanceof ServerLevel server) {
                server.sendParticles(ParticleTypes.SPLASH, getX(), surface + 0.1, getZ(), 20, 1.5, 0.1, 1.5, 0.1);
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

    private static boolean natural(BlockState s) {
        return s.is(BlockTags.DIRT) || s.is(BlockTags.BASE_STONE_OVERWORLD) || s.is(BlockTags.SAND);
    }

    /**
     * Wood, glass and earth give way at once. Stone and metal crack first:
     * each charge breaks only a couple of those blocks.
     */
    private void demolish() {
        float angle = yBodyRot * Mth.DEG_TO_RAD;
        double fx = -Mth.sin(angle), fz = Mth.cos(angle);
        BlockState low = level().getBlockState(BlockPos.containing(getX() + fx * 3, getY() + 0.5, getZ() + fz * 3));
        // Climbs natural ground, but does not walk up onto buildings.
        setMaxUpStep(low.isAir() || natural(low) ? 2.0F : 1.0F);
        plough(fx, fz);
        int toughLeft = 2, flying = 10;
        boolean rammed = false;
        for (int up = 2; up <= 8; up++) {
            for (int ahead = 2; ahead <= 6; ahead++) {
                for (int side = -2; side <= 2; side++) {
                    BlockPos pos = BlockPos.containing(getX() + fx * ahead - fz * side,
                            getY() + up + 0.1, getZ() + fz * ahead + fx * side);
                    BlockState state = level().getBlockState(pos);
                    if (state.isAir() || state.hasBlockEntity() || !state.getFluidState().isEmpty()) continue;
                    if (state.is(BlockTags.LOGS)) continue;
                    boolean leaves = state.is(BlockTags.LEAVES);
                    if (!leaves && state.getCollisionShape(level(), pos).isEmpty()) continue;
                    float hardness = state.getDestroySpeed(level(), pos);
                    if (hardness < 0) continue;
                    if (natural(state) && stuckTime < 20 && level().getBlockState(pos.above(2)).isAir()) continue;
                    boolean soft = (natural(state) && stuckTime >= 20) || leaves || hardness <= 0.8F || state.is(BlockTags.MINEABLE_WITH_AXE)
                            || state.is(BlockTags.MINEABLE_WITH_SHOVEL);
                    if (!soft) {
                        if (getTarget() == null || ramCooldown > 0) continue;
                        rammed = true;
                        int needed = hardness >= 25 ? 14 : hardness >= 4 ? 8 : 2 + Math.floorMod(pos.hashCode(), 3);
                        int hits = damaged.merge(pos, 1, Integer::sum);
                        if (hits < needed || toughLeft <= 0) {
                            level().destroyBlockProgress(pos.hashCode(), pos, Math.min(9, 2 + hits * 7 / needed));
                            continue;
                        }
                        toughLeft--;
                        damaged.remove(pos);
                        level().destroyBlockProgress(pos.hashCode(), pos, -1);
                    }
                    if (leaves) {
                        level().destroyBlock(pos, false, this);
                    } else if (flying > 0) {
                        flying--;
                        fling(pos, state, fx, fz);
                    } else {
                        level().destroyBlock(pos, true, this);
                    }
                }
            }
        }
        if (rammed) {
            ramCooldown = 30;
            playSound(GulhaMod.STEP.get(), 2.0F, 0.6F);
        }
        if (damaged.size() > 400) damaged.clear();
    }

    /** Trees do not stop him: leaves vanish and trunks drop as items, from the ground up. */
    private void plough(double fx, double fz) {
        int budget = 90;
        for (int up = 0; up <= 10 && budget > 0; up++) {
            for (int ahead = -1; ahead <= 7 && budget > 0; ahead++) {
                for (int side = -3; side <= 3 && budget > 0; side++) {
                    BlockPos pos = BlockPos.containing(getX() + fx * ahead - fz * side,
                            getY() + up + 0.1, getZ() + fz * ahead + fx * side);
                    BlockState state = level().getBlockState(pos);
                    if (state.is(BlockTags.LEAVES)) {
                        level().destroyBlock(pos, false, this);
                        budget--;
                    } else if (state.is(BlockTags.LOGS) && (getTarget() != null || driveSpeed > 0)) {
                        // The whole trunk comes down with it.
                        for (BlockPos log = pos; budget > -40 && level().getBlockState(log).is(BlockTags.LOGS); log = log.above()) {
                            level().destroyBlock(log, true, this);
                            budget--;
                        }
                    }
                }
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

    /** One tick of the toxic miasma, in a cone in front of him. */
    void miasma() {
        ServerLevel server = (ServerLevel) level();
        float angle = yBodyRot * Mth.DEG_TO_RAD;
        double fx = -Mth.sin(angle), fz = Mth.cos(angle);
        for (int i = 0; i < 12; i++) {
            double far = 7 + random.nextDouble() * Math.min(14, actionTicks * 0.6);
            double wide = (random.nextDouble() - 0.5) * far * 0.5;
            server.sendParticles(GREEN, getX() + fx * far - fz * wide,
                    getY() + 6 - (far - 7) * 0.35, getZ() + fz * far + fx * wide, 3, 0.7, 0.6, 0.7, 0.0);
        }
        if (actionTicks % 8 == 0) {
            double far = 9 + Math.min(14, actionTicks * 0.4);
            addZone(getX() + fx * far, getZ() + fz * far);
        }
        if (actionTicks % 10 != 0) return;
        for (LivingEntity e : server.getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(20))) {
            double dx = e.getX() - getX(), dz = e.getZ() - getZ();
            double far = Math.sqrt(dx * dx + dz * dz);
            if (e == this || far > 21 || (dx * fx + dz * fz) / Math.max(far, 0.01) < 0.8) continue;
            e.addEffect(new MobEffectInstance(MobEffects.POISON, 160, 1), this);
            e.addEffect(new MobEffectInstance(MobEffects.CONFUSION, 160, 0), this);
        }
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        boolean hit = super.hurt(source, amount);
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
    @Override public AABB getBoundingBoxForCulling() { return getBoundingBox().inflate(12.0); }
}
