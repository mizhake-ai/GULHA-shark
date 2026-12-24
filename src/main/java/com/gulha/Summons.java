package com.gulha;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

/** After the flute: the ground trembles, then he appears far behind the player and walks towards the sound. */
public final class Summons {
    private record Pending(ServerLevel level, UUID player, long when, double dx, double dz) { }

    private static final List<Pending> PENDING = new ArrayList<>();

    static boolean busy() {
        return !PENDING.isEmpty();
    }

    /** Called when a world starts or stops: nothing pending may survive from another world. */
    public static void clear() {
        PENDING.clear();
    }

    static void schedule(ServerPlayer player) {
        Vec3 look = player.getLookAngle();
        double len = Math.sqrt(look.x * look.x + look.z * look.z);
        double dx = len < 0.01 ? 1 : -look.x / len, dz = len < 0.01 ? 0 : -look.z / len;
        ServerLevel level = (ServerLevel) player.level();
        PENDING.add(new Pending(level, player.getUUID(), level.getGameTime() + 80, dx, dz));
    }

    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || PENDING.isEmpty()) return;
        for (Iterator<Pending> it = PENDING.iterator(); it.hasNext(); ) {
            Pending p = it.next();
            Player player = p.level().getPlayerByUUID(p.player());
            if (player == null) {
                it.remove();
                continue;
            }
            long left = p.when() - p.level().getGameTime();
            if (left > 0) {
                if (left % 10 == 0) tremor(p.level(), player);
                continue;
            }
            it.remove();
            spawn(p, player);
        }
    }

    private static void tremor(ServerLevel level, Player player) {
        BlockState ground = level.getBlockState(player.blockPosition().below());
        if (!ground.isAir()) {
            level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, ground), player.getX(), player.getY() + 0.1,
                    player.getZ(), 30, 3.0, 0.1, 3.0, 0.2);
        }
        level.playSound(null, player.blockPosition(), GulhaMod.DIG.get(), SoundSource.HOSTILE, 3.0F, 0.7F);
    }

    private static void spawn(Pending p, Player player) {
        ServerLevel level = p.level();
        try {
            for (int dist : new int[]{100, 80, 64, 48, 32}) {
                double x = player.getX() + p.dx() * dist, z = player.getZ() + p.dz() * dist;
                if (!level.hasChunkAt(BlockPos.containing(x, 64, z))) continue;
                double y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth_floor(x), Mth_floor(z));
                Gulha gulha = GulhaMod.BABY.get().create(level);
                if (gulha == null) break;
                float yaw = (float) (Math.toDegrees(Math.atan2(player.getZ() - z, player.getX() - x)) - 90);
                gulha.moveTo(x, y, z, yaw, 0);
                if (!level.addFreshEntity(gulha)) break;
                gulha.callTo(player);
                level.playSound(null, player.blockPosition(), GulhaMod.ROAR.get(), SoundSource.HOSTILE, 4.0F, 0.6F);
                return;
            }
        } catch (RuntimeException ex) {
            GulhaMod.LOGGER.error("The flute could not call GULHA", ex);
        }
        // Nothing could be called: the player is told, and the flute can be used again.
        player.displayClientMessage(net.minecraft.network.chat.Component.translatable("message.gulha.nowhere"), true);
    }

    private static int Mth_floor(double v) {
        return (int) Math.floor(v);
    }

    private Summons() { }
}
