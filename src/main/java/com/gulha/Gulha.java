package com.gulha;

import net.minecraft.core.BlockPos;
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
import net.minecraft.world.entity.ai.goal.FloatGoal;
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
    /** Ticks since the current action began, counted on both sides. */
    public int actionTicks;
    private int lastAction;

    @Override
    protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(ACTION, NONE);
    }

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
        goalSelector.addGoal(0, new FloatGoal(this));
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
            }
        }
    }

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
