package com.gulha;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.AbstractSkeleton;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Finds prey, charges it, and devours it. */
class HuntGoal extends Goal {
    private static final double RANGE = 100.0;
    /** A sprinting player does about 0.28 blocks per tick: never faster than that against players. */
    private static final double PLAYER_CHASE = 0.28, BEAST_CHASE = 0.5;

    private final Gulha gulha;
    private Map<UUID, Vec3> heard = new HashMap<>();
    private final Map<UUID, Integer> ignored = new HashMap<>();
    private LivingEntity held;
    private int scanTime, lost, busy, cooldown, noProgress;
    private double closest;

    HuntGoal(Gulha gulha) {
        this.gulha = gulha;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    private boolean prey(LivingEntity e) {
        return e != null && e != gulha && e.isAlive() && !(e instanceof Gulha)
                && !(e instanceof ArmorStand) && e.canBeSeenAsEnemy();
    }

    /** Every creature in range is found. A player can hide by sneaking or keeping still out of sight. */
    private boolean senses(LivingEntity e) {
        double d = gulha.distanceTo(e);
        if (d > RANGE) return false;
        if (!(e instanceof Player) || d < 12) return true;
        if (e.isCrouching()) return false;
        Vec3 before = heard.get(e.getUUID());
        if (before != null && before.distanceToSqr(e.position()) > 0.04) return true;
        return d < 64 && gulha.hasLineOfSight(e);
    }

    private void scan() {
        Map<UUID, Vec3> now = new HashMap<>();
        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;
        for (LivingEntity e : gulha.level().getEntitiesOfClass(LivingEntity.class,
                gulha.getBoundingBox().inflate(RANGE, 40, RANGE), this::prey)) {
            now.put(e.getUUID(), e.position());
            // Things far above or below count as farther away.
            double score = gulha.distanceTo(e) + 3 * Math.abs(e.getY() - gulha.getY());
            if (score < bestScore && ignored.getOrDefault(e.getUUID(), 0) < gulha.tickCount && senses(e)) {
                best = e;
                bestScore = score;
            }
        }
        heard = now;
        if (best != null && gulha.getTarget() == null) gulha.setTarget(best);
    }

    @Override
    public boolean canUse() {
        if (--scanTime <= 0) {
            scanTime = 5;
            if (gulha.getTarget() == null) scan();
        }
        return prey(gulha.getTarget());
    }

    @Override
    public boolean canContinueToUse() {
        return held != null || gulha.action() == Gulha.EAT || prey(gulha.getTarget());
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void start() {
        lost = 0;
        cooldown = 0;
        noProgress = 0;
        closest = Double.MAX_VALUE;
        // Crouches for a moment, screeches and charges.
        busy = 18;
        gulha.act(Gulha.SCREECH);
        gulha.playSound(GulhaMod.SCREECH.get(), 6.0F, 0.9F);
    }

    @Override
    public void stop() {
        LivingEntity was = held;
        held = null;
        if (was != null) was.stopRiding();
        gulha.setTarget(null);
        gulha.act(Gulha.NONE);
        gulha.resetAim();
        gulha.driveSpeed = 0;
    }

    @Override
    public void tick() {
        if (cooldown > 0) cooldown--;
        if (held != null) {
            devour();
            return;
        }
        LivingEntity target = gulha.getTarget();
        if (--scanTime <= 0) {
            scanTime = 10;
            boolean found = target != null && senses(target);
            scan();
            lost = found ? 0 : lost + 10;
        }
        int action = gulha.action();
        if (busy > 0) {
            busy--;
            gulha.driveSpeed = 0;
            if (target != null && action != Gulha.SNIFF) face(target);
            if (action == Gulha.BITE && busy == 10) snap(target);
            if (action == Gulha.BREATH) gulha.miasma();
            // snap() may have started a new scene.
            if (busy == 0 && held == null && gulha.action() == action) {
                if (action == Gulha.SNIFF && lost > 0) gulha.setTarget(null);
                gulha.act(Gulha.NONE);
            }
            return;
        }
        if (!prey(target)) {
            gulha.setTarget(null);
            return;
        }
        double distance = gulha.distanceTo(target);
        if (lost >= 100) {
            busy = 60;
            gulha.act(Gulha.SNIFF);
            gulha.playSound(GulhaMod.SNIFF.get(), 4.0F, 1.0F);
            return;
        }
        // Gives up for a while on prey that cannot be reached.
        if (distance < closest - 1.0) {
            closest = distance;
            noProgress = 0;
        } else if (++noProgress > 300) {
            ignored.put(target.getUUID(), gulha.tickCount + 600);
            gulha.setTarget(null);
            return;
        }
        gulha.aimAt(target);
        float yaw = yawTo(target);
        gulha.driveYaw = yaw;
        if (gulha.toxin >= 3 && distance > 9 && distance < 19 && cooldown == 0) {
            gulha.toxin -= 3;
            busy = 60;
            cooldown = 100;
            gulha.act(Gulha.BREATH);
            gulha.playSound(GulhaMod.TOXIC.get(), 6.0F, 1.0F);
        } else if (inReach(target, 0)) {
            gulha.driveSpeed = 0;
            noProgress = 0;
            if (face(target) && cooldown == 0) {
                busy = 20;
                cooldown = 30;
                gulha.act(Gulha.BITE);
            }
        } else {
            gulha.driveSpeed = target instanceof Player ? PLAYER_CHASE : BEAST_CHASE;
            // Prey that is too close to the body is hard to turn onto: back off the throttle.
            if (distance < 14 && Math.abs(Mth.wrapDegrees(yaw - gulha.getYRot())) > 45) gulha.driveSpeed = 0.1;
        }
    }

    private float yawTo(LivingEntity target) {
        return (float) (Math.toDegrees(Math.atan2(target.getZ() - gulha.getZ(), target.getX() - gulha.getX())) - 90);
    }

    private boolean inReach(LivingEntity target, double extra) {
        double dx = target.getX() - gulha.getX(), dz = target.getZ() - gulha.getZ();
        double reach = 7.5 + target.getBbWidth() / 2 + extra;
        double dy = target.getY() - gulha.getY();
        return dx * dx + dz * dz <= reach * reach && dy > -5 && dy < 11;
    }

    /** Turns the heavy body step by step; true once the prey is in front. */
    private boolean face(LivingEntity target) {
        float yaw = yawTo(target);
        float turned = Mth.approachDegrees(gulha.getYRot(), yaw, 7);
        gulha.setYRot(turned);
        gulha.yBodyRot = turned;
        gulha.setYHeadRot(turned);
        return Math.abs(Mth.wrapDegrees(yaw - turned)) < 30;
    }

    private void snap(LivingEntity target) {
        gulha.playSound(GulhaMod.BITE.get(), 4.0F, 0.95F);
        if (!prey(target) || !inReach(target, 2.0) || !gulha.hasLineOfSight(target)) return;
        boolean player = target instanceof Player;
        // About four bites for a player; armour does not help.
        float bite = target.getMaxHealth() * 0.26F;
        boolean tooBig = target.getBbWidth() > 2.5F || target.getBbHeight() > 3.5F;
        if (!tooBig && (!player || target.getHealth() <= bite) && target.startRiding(gulha, true)) {
            held = target;
            int kind = target instanceof Creeper || target instanceof AbstractSkeleton
                    ? Hold.SPIT_SIDE + gulha.getRandom().nextInt(2)
                    : gulha.getRandom().nextInt(3);
            gulha.setKind(kind);
            gulha.act(Gulha.HOLD);
            busy = 0;
        } else if (player) {
            target.hurt(gulha.damageSources().indirectMagic(gulha, gulha), bite);
        } else {
            gulha.doHurtTarget(target);
        }
    }

    private void devour() {
        int t = gulha.actionTicks, kind = gulha.kind();
        if (!held.isAlive() || held.getVehicle() != gulha) {
            held = null;
            gulha.setTarget(null);
            gulha.act(Gulha.NONE);
            return;
        }
        ServerLevel level = (ServerLevel) gulha.level();
        double[] p = Hold.mouth(kind, t);
        Vec3 at = gulha.mouth(p[0], p[1], p[2]);
        if (t % 4 == 0 && (kind != Hold.TOSS || t < 40)) {
            level.sendParticles(new DustParticleOptions(new Vector3f(0.55F, 0, 0), 2.0F), at.x, at.y, at.z, 14, 0.5, 0.4, 0.5, 0);
        }
        if (t == 12 || (kind == Hold.SLAM && t == 28)) gulha.playSound(GulhaMod.BITE.get(), 3.0F, 0.7F);
        if (t < Hold.length(kind)) return;
        LivingEntity food = held;
        held = null;
        gulha.setTarget(null);
        food.stopRiding();
        gulha.playSound(GulhaMod.BITE.get(), 4.0F, 0.8F);
        if (kind >= Hold.SPIT_SIDE) {
            // Not meat: thrown away.
            Vec3 away = gulha.mouth(p[0] + 4, p[1], kind == Hold.SPIT_SIDE ? 9 : 0).subtract(at).normalize().scale(1.6);
            food.setDeltaMovement(away.x, kind == Hold.SPIT_SIDE ? 0.6 : -0.8, away.z);
            food.hurtMarked = true;
            food.hurt(gulha.damageSources().mobAttack(gulha), 14.0F);
            gulha.act(Gulha.NONE);
            ignored.put(food.getUUID(), gulha.tickCount + 300);
            return;
        }
        float value = food.getMaxHealth();
        food.hurt(gulha.damageSources().indirectMagic(gulha, gulha), 1.0E6F);
        if (food instanceof Zombie) {
            gulha.heal(value * 0.5F);
            gulha.digest();
        } else {
            gulha.heal(value);
        }
        gulha.playSound(GulhaMod.SWALLOW.get(), 4.0F, 0.9F);
        busy = 30;
        gulha.act(Gulha.EAT);
    }
}
