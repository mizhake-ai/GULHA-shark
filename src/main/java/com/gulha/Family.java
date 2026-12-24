package com.gulha;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.levelgen.Heightmap;

import javax.annotation.Nullable;
import java.util.List;
import java.util.UUID;

/** When the baby dies, the mother comes for whoever did it. */
public final class Family {
    static void babyDied(ServerLevel level, Gulha baby, @Nullable Entity killer) {
        UUID killerId = killer instanceof LivingEntity && !(killer instanceof Gulha) ? killer.getUUID() : null;
        List<? extends Gulha> mothers = level.getEntities(EntityTypeTest.forClass(Gulha.class), g -> g.isAlive() && !g.baby);
        if (!mothers.isEmpty()) {
            mothers.get(0).avenge(killerId, baby.position());
            return;
        }
        Gulha mother = GulhaMod.GULHA.get().create(level);
        if (mother == null) return;
        double angle = level.random.nextDouble() * Math.PI * 2;
        double x = baby.getX() + Math.cos(angle) * 14, z = baby.getZ() + Math.sin(angle) * 14;
        double y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth.floor(x), Mth.floor(z));
        float yaw = (float) (Math.toDegrees(Math.atan2(baby.getZ() - z, baby.getX() - x)) - 90);
        mother.moveTo(x, y, z, yaw, 0);
        level.addFreshEntity(mother);
        mother.avenge(killerId, baby.position());
        level.playSound(null, baby.blockPosition(), GulhaMod.ROAR.get(), SoundSource.HOSTILE, 4.0F, 0.6F);
    }

    private Family() { }
}
