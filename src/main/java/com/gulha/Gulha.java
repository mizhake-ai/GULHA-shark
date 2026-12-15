package com.gulha;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraft.world.entity.MoverType;
import net.minecraft.util.Mth;
import net.minecraft.tags.FluidTags;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.tags.BlockTags;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.WaterAvoidingRandomStrollGoal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/** Wanders, detects, hunts, bites and eats. */
public class Gulha extends Monster {
    private double stepDistance;

    public static final int NONE = 0, SCREECH = 1, SNIFF = 2, BITE = 3, EAT = 4;
    private static final EntityDataAccessor<Integer> ACTION = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Float> AIM = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.FLOAT);
    private int ramCooldown;
    /** Ticks since the current action began, counted on both sides. */
    public int actionTicks;
    private int lastAction;

    @Override
    protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(ACTION, NONE);
        entityData.define(AIM, 0.0F);
    }

    /** Height of the prey relative to the mouth: -1 is at his feet, 1 is high above. */
    public float aim() { return entityData.get(AIM); }

    void aimAt(LivingEntity target) {
        double height = target.getY() + target.getBbHeight() * 0.6 - getY();
        entityData.set(AIM, (float) Math.max(-1, Math.min(1, (height - 6.0) / 4.5)));
    }

    void resetAim() { entityData.set(AIM, 0.0F); }

    public int action() { return entityData.get(ACTION); }

    void act(int action) {
        entityData.set(ACTION, action);
        actionTicks = 0;
        lastAction = action;
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        boolean hit = super.hurt(source, amount);
        if (hit && !level().isClientSide && source.getEntity() instanceof LivingEntity attacker
                && attacker != this && attacker.canBeSeenAsEnemy() && getTarget() == null) {
            setTarget(attacker);
        }
        return hit;
    }

    public Gulha(EntityType<? extends Gulha> type, Level level) {
        super(type, level);
        setMaxUpStep(2.0F);
        setPathfindingMalus(BlockPathTypes.WATER, 0.0F);
    }

    public static AttributeSupplier.Builder attributes() {
        // 1024 is the vanilla cap; the 10,000 health system comes in a later phase.
        return Monster.createMonsterAttributes()
                .add(Attributes.MAX_HEALTH, 1024.0)
                .add(Attributes.MOVEMENT_SPEED, 0.25)
                .add(Attributes.ATTACK_DAMAGE, 24.0)
                .add(Attributes.KNOCKBACK_RESISTANCE, 1.0)
                .add(Attributes.FOLLOW_RANGE, 100.0);
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(2, new HuntGoal(this));
        goalSelector.addGoal(5, new WaterAvoidingRandomStrollGoal(this, 0.8));
        goalSelector.addGoal(6, new LookAtPlayerGoal(this, Player.class, 30.0F));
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
        if (ramCooldown > 0) ramCooldown--;
        if (!level().isClientSide && tickCount % 4 == 0 && (horizontalCollision || getTarget() != null)
                && ForgeEventFactory.getMobGriefingEvent(level(), this)) {
            demolish();
        }
        double dx = getX() - xo, dz = getZ() - zo;
        float moved = (float) Math.sqrt(dx * dx + dz * dz);
        if (!level().isClientSide && onGround() && getTarget() == null && getNavigation().isDone() && hurtTime == 0) {
            // Stop dead when there is nowhere to go.
            setZza(0);
            setDeltaMovement(getDeltaMovement().multiply(0, 1, 0));
        }
        if (!level().isClientSide && onGround()) {
            stepDistance += Math.sqrt((getX() - xo) * (getX() - xo) + (getZ() - zo) * (getZ() - zo));
            if (stepDistance > 4.0) {
                stepDistance = 0;
                playSound(GulhaMod.STEP.get(), 2.5F, 0.9F + random.nextFloat() * 0.2F);
                BlockState ground = level().getBlockState(getOnPos());
                if (!ground.isAir() && level() instanceof ServerLevel server) {
                    server.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, ground),
                            getX(), getY() + 0.2, getZ(), 40, 2.0, 0.2, 2.0, 0.15);
                    server.sendParticles(ParticleTypes.POOF, getX(), getY() + 0.3, getZ(), 8, 2.0, 0.2, 2.0, 0.02);
                }
            }
        }
    }

    /**
     * Smashes what is in front of the upper body. Wood, leaves and earth give way at once.
     * Stone takes a few blocks per charge, then he needs time before the next one.
     */
    private void demolish() {
        float angle = yBodyRot * ((float) Math.PI / 180);
        double fx = -Math.sin(angle), fz = Math.cos(angle);
        int hardLeft = ramCooldown == 0 ? 4 : 0;
        int flying = 10, broken = 40;
        boolean rammed = false;
        // Starts above step height, so the ground is never dug up.
        for (int up = 2; up <= 7; up++) {
            for (int ahead = 2; ahead <= 5; ahead++) {
                for (int side = -2; side <= 2; side++) {
                    if (broken <= 0) return;
                    BlockPos pos = BlockPos.containing(getX() + fx * ahead - fz * side,
                            getY() + up + 0.1, getZ() + fz * ahead + fx * side);
                    BlockState state = level().getBlockState(pos);
                    if (state.isAir() || state.hasBlockEntity() || !state.getFluidState().isEmpty()) continue;
                    if (!state.is(BlockTags.LEAVES) && state.getCollisionShape(level(), pos).isEmpty()) continue;
                    float hardness = state.getDestroySpeed(level(), pos);
                    if (hardness < 0 || hardness >= 25) continue;
                    if (state.is(BlockTags.MINEABLE_WITH_PICKAXE)) {
                        if (getTarget() == null || hardLeft <= 0) continue;
                        hardLeft -= hardness > 1.5F ? 2 : 1;
                        rammed = true;
                    }
                    broken--;
                    if (state.is(BlockTags.LEAVES)) {
                        level().destroyBlock(pos, false, this);
                    } else if (flying > 0) {
                        flying--;
                        fling(pos, state, fx, fz);
                        // A broken trunk brings down the logs above it.
                        if (state.is(BlockTags.LOGS)) {
                            for (BlockPos above = pos.above(); flying > 0
                                    && level().getBlockState(above).is(BlockTags.LOGS); above = above.above()) {
                                flying--;
                                fling(above, level().getBlockState(above), fx, fz);
                            }
                        }
                    } else {
                        level().destroyBlock(pos, true, this);
                    }
                }
            }
        }
        if (rammed) {
            ramCooldown = 60;
            playSound(GulhaMod.STEP.get(), 5.0F, 0.6F);
        }
    }

    private void fling(BlockPos pos, BlockState state, double fx, double fz) {
        level().levelEvent(2001, pos, Block.getId(state));
        FallingBlockEntity block = FallingBlockEntity.fall(level(), pos, state);
        block.setDeltaMovement(fx * 0.35 + (random.nextDouble() - 0.5) * 0.3, 0.25 + random.nextDouble() * 0.3,
                fz * 0.35 + (random.nextDouble() - 0.5) * 0.3);
        block.hurtMarked = true;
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

    /** In deep water he swims like a shark, with only the back fins showing. */
    @Override
    public void travel(Vec3 input) {
        if (level().isClientSide || !isEffectiveAi() || !swimmingDeep()) {
            super.travel(input);
            return;
        }
        LivingEntity target = getTarget();
        double surface = waterSurface();
        double wantedY = surface - 6.8;
        float yaw = getYRot();
        double speed = 0.12;
        if (target != null) {
            float wanted = (float) (Math.toDegrees(Math.atan2(target.getZ() - getZ(), target.getX() - getX())) - 90);
            yaw = Mth.approachDegrees(yaw, wanted, 6);
            double dx = target.getX() - getX(), dz = target.getZ() - getZ();
            speed = dx * dx + dz * dz > 36 ? 0.32 : 0.04;
            // Dives after prey that is under water.
            if (target.isInWater()) wantedY = Math.min(wantedY, target.getY() - 5.0);
        } else {
            if (horizontalCollision) yaw += 25;
            else yaw += Mth.sin(tickCount * 0.02F) * 0.8F;
        }
        setYRot(yaw);
        yBodyRot = yaw;
        float angle = yaw * Mth.DEG_TO_RAD;
        Vec3 move = new Vec3(-Mth.sin(angle) * speed, Mth.clamp((wantedY - getY()) * 0.08, -0.25, 0.25),
                Mth.cos(angle) * speed);
        setDeltaMovement(move);
        move(MoverType.SELF, move);
        calculateEntityAnimation(false);
        if (tickCount % 3 == 0 && level() instanceof ServerLevel server) {
            server.sendParticles(ParticleTypes.SPLASH, getX(), surface + 0.1, getZ(), 20, 1.5, 0.1, 1.5, 0.1);
        }
    }

    @Override public boolean canBreatheUnderwater() { return true; }
    @Override public boolean isPushedByFluid() { return false; }

    // No body pushing, so players and mobs can walk under it. It can still be hit.
    @Override public boolean isPushable() { return false; }
    @Override protected void doPush(Entity other) { }

    @Override protected void playStepSound(BlockPos pos, BlockState state) { }
    @Override protected SoundEvent getAmbientSound() { return random.nextBoolean() ? GulhaMod.BREATH.get() : GulhaMod.GROWL.get(); }
    @Override public int getAmbientSoundInterval() { return 200; }
    @Override protected SoundEvent getHurtSound(DamageSource source) { return GulhaMod.HURT.get(); }
    @Override protected SoundEvent getDeathSound() { return GulhaMod.ROAR.get(); }
    @Override protected float getSoundVolume() { return 2.5F; }
    @Override public boolean removeWhenFarAway(double distance) { return false; }
    @Override public AABB getBoundingBoxForCulling() { return getBoundingBox().inflate(12.0); }
}
