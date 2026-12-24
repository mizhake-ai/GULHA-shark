package com.gulha;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.List;

/** The power of the talisman: tentacles come out of the ground around the GULHA you are aiming at. */
public final class Tentacles {
    private static final int[] COUNT = {2, 4, 6, 8};
    private static final float[] LENGTH = {18, 28, 28, 50};
    private static final float[] THICK = {0.7F, 0.75F, 0.8F, 1.0F};

    /** {@code charge} goes from 1 to 4, one for each square of the bar that was filled. */
    static void unleash(ServerPlayer player, int charge) {
        ServerLevel world = player.serverLevel();
        int level = Mth.clamp(charge, 1, 4) - 1;
        Vec3 eye = player.getEyePosition(), look = player.getLookAngle();
        // The GULHA he is looking at, within a narrow cone.
        Gulha aimed = null;
        double best = 0.985;
        for (Gulha g : world.getEntities(EntityTypeTest.forClass(Gulha.class), x -> x.isAlive() && x.distanceTo(player) < 140)) {
            Vec3 to = g.position().add(0, g.getBbHeight() / 2, 0).subtract(eye);
            double dot = to.normalize().dot(look);
            if (dot > best) {
                best = dot;
                aimed = g;
            }
        }
        Vec3 center = aimed != null ? aimed.position()
                : world.clip(new ClipContext(eye, eye.add(look.scale(40)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).getLocation();
        final Gulha target = aimed;
        List<LivingEntity> others = world.getEntitiesOfClass(LivingEntity.class, new AABB(center, center).inflate(35),
                e -> e != target && e.isAlive() && !(e instanceof Player) && !(e instanceof Gulha));
        others.sort(Comparator.comparingDouble(e -> e.distanceToSqr(center)));
        for (int i = 0; i < COUNT[level]; i++) {
            // Round the target, but not in a perfect circle.
            double angle = Math.PI * 2 * i / COUNT[level] + (world.random.nextDouble() - 0.5) * 0.7;
            double radius = (aimed != null ? 4.5 * aimed.sz() + 2 : 6) + world.random.nextDouble() * 3;
            double x = center.x + Math.cos(angle) * radius, z = center.z + Math.sin(angle) * radius;
            double y = world.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth.floor(x), Mth.floor(z));
            LivingEntity victim;
            if (aimed != null && i < 4) victim = aimed;
            else if (!others.isEmpty()) victim = others.get(i % others.size());
            else victim = aimed;
            GulhaTentacle t = GulhaMod.TENTACLE.get().create(world);
            if (t == null) continue;
            t.moveTo(x, y, z);
            t.setup(LENGTH[level] * (0.85F + world.random.nextFloat() * 0.3F), THICK[level], victim == null ? -1 : victim.getId());
            world.addFreshEntity(t);
        }
        world.playSound(null, player.blockPosition(), GulhaMod.DIG.get(), SoundSource.PLAYERS, 3.0F, 0.5F);
    }

    private Tentacles() { }
}
