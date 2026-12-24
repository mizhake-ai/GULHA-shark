package com.gulha;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** One of the tentacles that rise from underground: they hold their prey and drag it down into the earth. */
public class GulhaTentacle extends Entity {
    private static final EntityDataAccessor<Float> LENGTH = SynchedEntityData.defineId(GulhaTentacle.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> THICK = SynchedEntityData.defineId(GulhaTentacle.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Integer> TARGET = SynchedEntityData.defineId(GulhaTentacle.class, EntityDataSerializers.INT);
    private static final int RISE = 25, LIFE = 140;
    private int dragged;

    public GulhaTentacle(EntityType<? extends GulhaTentacle> type, Level level) {
        super(type, level);
        noPhysics = true;
    }

    void setup(float length, float thick, int target) {
        entityData.set(LENGTH, length);
        entityData.set(THICK, thick);
        entityData.set(TARGET, target);
    }

    @Override
    protected void defineSynchedData() {
        entityData.define(LENGTH, 20.0F);
        entityData.define(THICK, 0.8F);
        entityData.define(TARGET, -1);
    }

    public float length() { return entityData.get(LENGTH); }
    public float thick() { return entityData.get(THICK); }

    public Entity target() {
        int id = entityData.get(TARGET);
        return id < 0 ? null : level().getEntity(id);
    }

    /** How far it has grown out of the ground: 0 to 1, rising at first and sinking back at the end. */
    public float growth(float partial) {
        float t = tickCount + partial;
        float g = Math.min(Mth.clamp(t / RISE, 0, 1), Mth.clamp((LIFE - t) / RISE, 0, 1));
        return g * g * (3 - 2 * g);
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide) return;
        ServerLevel server = (ServerLevel) level();
        if (tickCount == 1) playSound(GulhaMod.DIG.get(), 3.0F, 0.6F + random.nextFloat() * 0.4F);
        if (tickCount >= LIFE) {
            discard();
            return;
        }
        Entity t = target();
        if (!(t instanceof LivingEntity prey) || !prey.isAlive() || tickCount < RISE - 5 || tickCount > LIFE - RISE) return;
        if (prey instanceof Gulha gulha) {
            gulha.grab();
        } else {
            // Held tight and pulled into the ground.
            prey.noPhysics = true;
            prey.setDeltaMovement(Vec3.ZERO);
            prey.setPos(prey.getX(), prey.getY() - 0.12, prey.getZ());
            prey.hurtMarked = true;
            if (++dragged > 45) {
                server.sendParticles(ParticleTypes.LARGE_SMOKE, prey.getX(), prey.getY() + 1, prey.getZ(), 20, 0.5, 0.5, 0.5, 0.05);
                prey.discard();
            }
        }
    }

    /** Big, so that it is drawn even when only its tip is in view. */
    @Override
    public AABB getBoundingBoxForCulling() {
        double r = length();
        return new AABB(getX() - r, getY() - 3, getZ() - r, getX() + r, getY() + r, getZ() + r);
    }

    @Override public boolean isPickable() { return false; }
    @Override public boolean isPushedByFluid() { return false; }
    @Override protected void readAdditionalSaveData(CompoundTag tag) { discard(); }
    @Override protected void addAdditionalSaveData(CompoundTag tag) { }
}
