package com.gulha;

import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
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

/** Phase 1: the creature exists, wanders, breathes and walks. */
public class Gulha extends Monster {
    private double stepDistance;
    /** Client-side gait, driven by the distance really moved. */
    public float walkDistance, walkDistanceO, walkBlend, walkBlendO;

    public Gulha(EntityType<? extends Gulha> type, Level level) {
        super(type, level);
        setMaxUpStep(2.0F);
    }

    public static AttributeSupplier.Builder attributes() {
        // 1024 is the vanilla cap; the 10,000 health system comes in a later phase.
        return Monster.createMonsterAttributes()
                .add(Attributes.MAX_HEALTH, 1024.0)
                .add(Attributes.MOVEMENT_SPEED, 0.25)
                .add(Attributes.KNOCKBACK_RESISTANCE, 1.0)
                .add(Attributes.FOLLOW_RANGE, 100.0);
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(5, new WaterAvoidingRandomStrollGoal(this, 0.7));
        goalSelector.addGoal(6, new LookAtPlayerGoal(this, Player.class, 30.0F));
    }

    @Override
    public void tick() {
        super.tick();
        double dx = getX() - xo, dz = getZ() - zo;
        float moved = (float) Math.sqrt(dx * dx + dz * dz);
        if (level().isClientSide) {
            walkDistanceO = walkDistance;
            walkBlendO = walkBlend;
            walkDistance += Math.min(moved, 1.0F);
            // Any visible movement plays the full walk, so it never glides.
            walkBlend += Math.max(-0.1F, Math.min(0.2F, (moved > 0.004F ? 1.0F : 0.0F) - walkBlend));
        } else if (onGround() && getNavigation().isDone() && hurtTime == 0) {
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

    @Override protected void playStepSound(BlockPos pos, BlockState state) { }
    @Override protected SoundEvent getAmbientSound() { return random.nextBoolean() ? GulhaMod.BREATH.get() : GulhaMod.GROWL.get(); }
    @Override public int getAmbientSoundInterval() { return 200; }
    @Override protected SoundEvent getHurtSound(DamageSource source) { return GulhaMod.HURT.get(); }
    @Override protected SoundEvent getDeathSound() { return GulhaMod.ROAR.get(); }
    @Override protected float getSoundVolume() { return 2.5F; }
    @Override public boolean removeWhenFarAway(double distance) { return false; }
    @Override public AABB getBoundingBoxForCulling() { return getBoundingBox().inflate(12.0); }
}
