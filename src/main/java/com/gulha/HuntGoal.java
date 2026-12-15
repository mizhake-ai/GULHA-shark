package com.gulha;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Finds prey by sound, sight and smell, chases it, bites it and eats it. */
class HuntGoal extends Goal {
    private static final double RANGE = 100.0;
    /** 1.43 x 0.25 gives about the speed of a sprinting player. */
    private static final double RUN = 1.43;

    private final Gulha gulha;
    private Map<UUID, Vec3> heard = new HashMap<>();
    private int scanTime, repath, lost, busy, cooldown;

    HuntGoal(Gulha gulha) {
        this.gulha = gulha;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    private boolean prey(LivingEntity e) {
        return e != null && e != gulha && e.isAlive() && !(e instanceof Gulha)
                && !(e instanceof ArmorStand) && e.canBeSeenAsEnemy();
    }

    /** Moving things are heard from far away. Still ones are only smelled or seen when close. */
    private boolean senses(LivingEntity e) {
        double d = gulha.distanceTo(e);
        if (d > RANGE) return false;
        if (d < 12) return true;
        Vec3 before = heard.get(e.getUUID());
        boolean sneaking = e instanceof Player && e.isCrouching();
        if (before != null && !sneaking && before.distanceToSqr(e.position()) > 0.04) return true;
        return d < 64 && !sneaking && gulha.hasLineOfSight(e);
    }

    private void scan() {
        Map<UUID, Vec3> now = new HashMap<>();
        LivingEntity best = null;
        double bestDistance = Double.MAX_VALUE;
        for (LivingEntity e : gulha.level().getEntitiesOfClass(LivingEntity.class,
                gulha.getBoundingBox().inflate(RANGE, 40, RANGE), this::prey)) {
            now.put(e.getUUID(), e.position());
            double d = gulha.distanceToSqr(e);
            if (d < bestDistance && senses(e)) {
                best = e;
                bestDistance = d;
            }
        }
        heard = now;
        if (best != null && gulha.getTarget() == null) gulha.setTarget(best);
    }

    @Override
    public boolean canUse() {
        if (--scanTime <= 0) {
            scanTime = 10;
            if (gulha.getTarget() == null) scan();
        }
        return prey(gulha.getTarget());
    }

    @Override
    public boolean canContinueToUse() {
        return gulha.action() == Gulha.EAT || prey(gulha.getTarget());
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void start() {
        lost = 0;
        repath = 0;
        cooldown = 0;
        busy = 30;
        gulha.act(Gulha.SCREECH);
        gulha.playSound(GulhaMod.SCREECH.get(), 6.0F, 0.9F);
        gulha.getNavigation().stop();
    }

    @Override
    public void stop() {
        gulha.setTarget(null);
        gulha.act(Gulha.NONE);
        gulha.resetAim();
        gulha.getNavigation().stop();
    }

    @Override
    public void tick() {
        LivingEntity target = gulha.getTarget();
        if (cooldown > 0) cooldown--;
        if (--scanTime <= 0) {
            scanTime = 10;
            boolean found = target != null && senses(target);
            scan(); // refreshes what has been heard
            if (found) lost = 0;
            else lost += 10;
        }
        int action = gulha.action();
        if (busy > 0) {
            busy--;
            if (action != Gulha.BITE) gulha.getNavigation().stop();
            if (target != null && action != Gulha.SNIFF) gulha.getLookControl().setLookAt(target, 30, 30);
            if (action == Gulha.BITE && busy == 10) snap(target);
            if (busy == 0) {
                if (gulha.action() == Gulha.SNIFF && lost > 0) gulha.setTarget(null);
                gulha.act(Gulha.NONE);
            }
            return;
        }
        if (!prey(target)) return;
        if (gulha.distanceTo(target) > RANGE) {
            gulha.setTarget(null);
            return;
        }
        if (lost >= 100) {
            busy = 60;
            gulha.act(Gulha.SNIFF);
            gulha.playSound(GulhaMod.SNIFF.get(), 4.0F, 1.0F);
            return;
        }
        gulha.getLookControl().setLookAt(target, 30, 30);
        gulha.aimAt(target);
        if (inReach(target, 0)) {
            gulha.getNavigation().stop();
            if (face(target) && cooldown == 0) {
                busy = 20;
                cooldown = 35;
                gulha.act(Gulha.BITE);
            }
        } else if (--repath <= 0) {
            repath = 10;
            // A wide body often finds no path: then it goes straight for the prey.
            if (!gulha.getNavigation().moveTo(target, RUN)) {
                gulha.getMoveControl().setWantedPosition(target.getX(), target.getY(), target.getZ(), RUN);
            }
        }
    }

    /** The mouth is about six blocks in front of the centre of the body. */
    private boolean inReach(LivingEntity target, double extra) {
        double dx = target.getX() - gulha.getX(), dz = target.getZ() - gulha.getZ();
        double reach = 7.0 + target.getBbWidth() / 2 + extra;
        double dy = target.getY() - gulha.getY();
        return dx * dx + dz * dz <= reach * reach && dy > -4 && dy < 9;
    }

    /** Turns the heavy body step by step; true once the prey is in front. */
    private boolean face(LivingEntity target) {
        float yaw = (float) (Math.toDegrees(Math.atan2(target.getZ() - gulha.getZ(), target.getX() - gulha.getX())) - 90);
        float turned = Mth.approachDegrees(gulha.getYRot(), yaw, 12);
        gulha.setYRot(turned);
        gulha.yBodyRot = turned;
        return Math.abs(Mth.wrapDegrees(yaw - turned)) < 30;
    }

    private void snap(LivingEntity target) {
        gulha.playSound(GulhaMod.BITE.get(), 4.0F, 0.95F);
        if (!prey(target) || !inReach(target, 1.5) || !gulha.hasLineOfSight(target)) return;
        float food = target.getMaxHealth();
        gulha.doHurtTarget(target);
        if (!target.isAlive()) {
            gulha.heal(food);
            gulha.setTarget(null);
            busy = 40;
            gulha.act(Gulha.EAT);
            gulha.playSound(GulhaMod.SWALLOW.get(), 4.0F, 0.9F);
        }
    }
}
