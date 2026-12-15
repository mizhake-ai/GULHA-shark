package com.gulha;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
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
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.ForgeEventFactory;

import java.util.HashMap;
import java.util.Map;

public class Gulha extends Monster {
    public static final int NONE = 0, SCREECH = 1, SNIFF = 2, BITE = 3, EAT = 4, HOLD = 5, BREATH = 6, TAIL = 7, STALK = 8;

    private static final EntityDataAccessor<Integer> ACTION = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> KIND = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.INT);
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
    private int ramCooldown;
    private final Map<BlockPos, Integer> damaged = new HashMap<>();

    /** Rotten meat stored up for the toxic breath, 0 to 5. */
    int toxin;
    /** Ticks until he is hungry for passing animals again. */
    int fed;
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
    }

    public int action() { return entityData.get(ACTION); }
    public int kind() { return entityData.get(KIND); }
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
        if (tickCount % 2 == 0 && (driveSpeed > 0 || getTarget() != null) && ForgeEventFactory.getMobGriefingEvent(level(), this)) {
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
        playSound(GulhaMod.STEP.get(), 2.5F, 0.9F + random.nextFloat() * 0.2F);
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

    private void wander() {
        if (--wanderTime > 0) return;
        wanderTime = 80 + random.nextInt(120);
        if (random.nextInt(3) == 0 && !swimmingDeep()) {
            driveSpeed = 0;
        } else {
            driveSpeed = 0.09;
            driveYaw = getYRot() + random.nextInt(161) - 80;
        }
    }

    /** He steers himself: heavy turns, straight charges, no path finding. */
    @Override
    public void travel(Vec3 input) {
        if (level().isClientSide || !isEffectiveAi()) {
            super.travel(input);
            return;
        }
        if (getTarget() == null && action() == NONE) wander();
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
            setYHeadRot(Mth.approachDegrees(getYHeadRot(), wanted, 10));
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
            double depth = surface - 7.4;
            LivingEntity target = getTarget();
            if (target != null && target.isInWater()) depth = Math.min(depth, target.getY() - 5.0);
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
        stuckTime = speed > 0 && !pivot && gone < 0.001 ? stuckTime + 1 : 0;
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
                    if (natural(state) && level().getBlockState(pos.above(2)).isAir()) continue;
                    boolean soft = leaves || hardness <= 0.8F || state.is(BlockTags.MINEABLE_WITH_AXE)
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
            playSound(GulhaMod.STEP.get(), 5.0F, 0.6F);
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
        playSound(GulhaMod.DIGEST.get(), 3.0F, 1.0F);
        burpIn = 60;
    }

    private void burp() {
        playSound(GulhaMod.BURP.get(), 4.0F, 1.0F);
        Vec3 at = mouth(7, 6, 0);
        ((ServerLevel) level()).sendParticles(ParticleTypes.SNEEZE, at.x, at.y, at.z, 80, 1.0, 0.7, 1.0, 0.05);
    }

    /** One tick of the toxic miasma, in a cone in front of him. */
    void miasma() {
        ServerLevel server = (ServerLevel) level();
        float angle = yBodyRot * Mth.DEG_TO_RAD;
        double fx = -Mth.sin(angle), fz = Mth.cos(angle);
        for (int i = 0; i < 12; i++) {
            double far = 7 + random.nextDouble() * Math.min(14, actionTicks * 0.6);
            double wide = (random.nextDouble() - 0.5) * far * 0.5;
            server.sendParticles(ParticleTypes.SNEEZE, getX() + fx * far - fz * wide,
                    getY() + 6 - (far - 7) * 0.35, getZ() + fz * far + fx * wide, 2, 0.4, 0.4, 0.4, 0.01);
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
    @Override protected void playHurtSound(DamageSource source) { playSound(GulhaMod.HURT.get(), 1.1F, getVoicePitch()); }

    /** Sweep of the tail: everything around him flies and is left dizzy. */
    void tailSweep() {
        playSound(GulhaMod.SWEEP.get(), 4.0F, 1.0F);
        for (LivingEntity e : level().getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(7, 1, 7))) {
            if (e == this || !e.canBeSeenAsEnemy()) continue;
            Vec3 away = new Vec3(e.getX() - getX(), 0, e.getZ() - getZ()).normalize().scale(1.8);
            e.hurt(damageSources().mobAttack(this), e instanceof net.minecraft.world.entity.player.Player ? 4.0F : 18.0F);
            e.setDeltaMovement(away.x, 0.8, away.z);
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
    @Override protected float getSoundVolume() { return 2.5F; }
    @Override public boolean removeWhenFarAway(double distance) { return false; }
    @Override public AABB getBoundingBoxForCulling() { return getBoundingBox().inflate(12.0); }
}
