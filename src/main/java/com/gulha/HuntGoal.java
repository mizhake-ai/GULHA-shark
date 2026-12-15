package com.gulha;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.effect.MobEffectInstance;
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
    private int scanTime, lost, busy, cooldown, noProgress, watched, sweepWait, closeMiss;
    private float sweepYaw;
    private LivingEntity prevTarget;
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
        if (!(e instanceof Player) || d < 40 || (e.isInWater() && d < 60)) return true;
        if (e.isCrouching()) return false;
        Vec3 before = heard.get(e.getUUID());
        if (before != null && before.distanceToSqr(e.position()) > 0.04) return true;
        return d < 64 && gulha.hasLineOfSight(e);
    }

    /** Players and attackers always; animals only when he is hungry, small ones only when badly hurt. */
    private boolean wants(LivingEntity e) {
        if (e instanceof Player || e == gulha.getLastHurtByMob()) return true;
        double d = gulha.distanceTo(e);
        if (e instanceof Enemy) return d < 40;
        float health = gulha.getHealth() / gulha.getMaxHealth();
        if (e.getBbWidth() < 0.8F) return health < 0.5F && d < 30;
        return health < 0.8F || gulha.hungry();
    }

    /** Prey inside a cave far below, or high up where he cannot reach, is not worth chasing. */
    private boolean reachable(LivingEntity e) {
        double dy = e.getY() - gulha.getY();
        double base = gulha.burrowed() ? 8.0 : gulha.swimmingDeep() ? 7.8 : 0.0;
        return dy + base > -7 && dy + base < 12;
    }

    private void scan() {
        Map<UUID, Vec3> now = new HashMap<>();
        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;
        for (LivingEntity e : gulha.level().getEntitiesOfClass(LivingEntity.class,
                gulha.getBoundingBox().inflate(RANGE), this::prey)) {
            now.put(e.getUUID(), e.position());
            // Things far above or below count as farther away.
            double score = gulha.distanceTo(e) + Math.abs(e.getY() - gulha.getY());
            if (score < bestScore && ignored.getOrDefault(e.getUUID(), 0) < gulha.tickCount && wants(e) && reachable(e) && senses(e)) {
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
        busy = 0;
        watched = 0;
        if (gulha.burrowed()) return;
        prevTarget = gulha.getTarget();
        LivingEntity target = prevTarget;
        // A player who has not hurt him is studied first.
        if (target instanceof Player && target != gulha.getLastHurtByMob() && gulha.distanceTo(target) > 14) {
            gulha.act(Gulha.STALK);
        } else if (target == gulha.getLastHurtByMob()) {
            gulha.playSound(GulhaMod.SCREECH.get(), 3.5F, 1.0F);
        } else {
            charge();
        }
    }

    /** Gathers himself for a moment, screeches and leaps after the prey. */
    private void charge() {
        busy = 14;
        gulha.act(Gulha.SCREECH);
        gulha.playSound(GulhaMod.SCREECH.get(), 3.5F, 0.9F);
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
        if (sweepWait > 0) sweepWait--;
        if (target != prevTarget) {
            prevTarget = target;
            closest = Double.MAX_VALUE;
            noProgress = 0;
            lost = 0;
        }
        if (gulha.leaping()) {
            // In the air with open jaws: bites whatever comes within reach.
            if (prey(target) && cooldown == 0 && inJaws(target) && gulha.action() != Gulha.BITE) {
                gulha.aimAt(target);
                snap(target);
                cooldown = 30;
            }
            return;
        }
        if (gulha.burrowed()) {
            if (!prey(target)) gulha.setTarget(null);
            return;
        }
        if (gulha.action() == Gulha.STALK && stalk(target)) return;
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
            if (target != null && action != Gulha.SNIFF && action != Gulha.TAIL) face(target);
            if (action == Gulha.BITE && busy == 10) snap(target);
            if (action == Gulha.BREATH) gulha.miasma();
            if (action == Gulha.TAIL) {
                // Winds up away from the crowd, then spins hard so the tail comes round into it.
                int t = 24 - busy;
                float goal = t < 9 ? sweepYaw - 40 : sweepYaw + 35;
                float turned = Mth.approachDegrees(gulha.getYRot(), goal, t < 9 ? 14 : 22);
                gulha.setYRot(turned);
                gulha.yBodyRot = turned;
                gulha.setYHeadRot(turned);
                if (t == 13 || t == 16) gulha.tailSweep();
            }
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
            gulha.playSound(GulhaMod.SNIFF.get(), 2.0F, 1.0F);
            return;
        }
        // Gives up for a while on prey that cannot be reached, instead of circling it.
        closeMiss = distance < 16 && !inReach(target, 0) ? closeMiss + 1 : 0;
        if (!reachable(target) || closeMiss > 50) {
            ignored.put(target.getUUID(), gulha.tickCount + 400);
            closeMiss = 0;
            gulha.setTarget(null);
            gulha.driveSpeed = 0;
            return;
        }
        if (distance < closest - 1.0) {
            closest = distance;
            noProgress = 0;
        } else if (++noProgress > 120) {
            ignored.put(target.getUUID(), gulha.tickCount + 600);
            gulha.setTarget(null);
            return;
        }
        gulha.aimAt(target);
        float yaw = yawTo(target);
        gulha.driveYaw = yaw;
        if (sweepWait == 0 && distance < 9 && crowd() >= 2) {
            busy = 24;
            sweepWait = 120;
            sweepYaw = crowdYaw() + 180;
            gulha.act(Gulha.TAIL);
        } else if (gulha.toxin > 0 && distance > 9 && distance < 19 && cooldown == 0
                && gulha.getRandom().nextInt(50) == 0) {
            gulha.toxin--;
            busy = 60;
            cooldown = 100;
            gulha.act(Gulha.BREATH);
            gulha.playSound(GulhaMod.TOXIC.get(), 3.5F, 1.0F);
        } else if (inReach(target, 0)) {
            gulha.driveSpeed = 0;
            noProgress = 0;
            // Right under him there is no need to line up.
            if ((face(target) || distance < 4.5) && cooldown == 0) {
                busy = 20;
                cooldown = 30;
                gulha.act(Gulha.BITE);
            }
        } else {
            gulha.driveSpeed = gulha.swimmingDeep() ? 0.5 : target instanceof Player ? PLAYER_CHASE : BEAST_CHASE;
        }
    }

    /** Creeps closer and watches. Returns false once the charge has started. */
    private boolean stalk(LivingEntity target) {
        if (!prey(target) || gulha.distanceTo(target) > RANGE) return false;
        float yaw = yawTo(target);
        gulha.driveYaw = yaw;
        double distance = gulha.distanceTo(target);
        if (distance > 28) {
            gulha.driveSpeed = 0.08;
        } else {
            gulha.driveSpeed = 0;
            face(target);
            watched++;
        }
        gulha.getLookControl().setLookAt(target, 30, 30);
        if (watched > 100 || distance < 14 || gulha.getLastHurtByMob() == target) charge();
        return true;
    }

    /** Direction (yaw) to the middle of the enemies close to his legs. */
    private float crowdYaw() {
        double x = 0, z = 0;
        int n = 0;
        for (LivingEntity e : gulha.level().getEntitiesOfClass(LivingEntity.class, gulha.getBoundingBox().inflate(9, 1, 9),
                v -> prey(v) && (v instanceof Enemy || v == gulha.getTarget()))) {
            x += e.getX() - gulha.getX();
            z += e.getZ() - gulha.getZ();
            n++;
        }
        if (n == 0) return gulha.getYRot();
        return (float) (Math.toDegrees(Math.atan2(z, x)) - 90);
    }

    /** How many possible enemies are around his legs. */
    private int crowd() {
        return gulha.level().getEntitiesOfClass(LivingEntity.class, gulha.getBoundingBox().inflate(5, 1, 5),
                e -> prey(e) && (e instanceof Enemy || e == gulha.getTarget())).size();
    }

    /** Reach from the air: higher and lower than on foot. */
    private boolean inJaws(LivingEntity target) {
        double dx = target.getX() - gulha.getX(), dz = target.getZ() - gulha.getZ();
        double reach = 9.0 + target.getBbWidth() / 2;
        double dy = target.getY() - gulha.getY();
        return dx * dx + dz * dz <= reach * reach && dy > -9 && dy < 17;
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
        gulha.playSound(GulhaMod.BITE.get(), 2.5F, 0.95F);
        if (!prey(target) || !(gulha.leaping() ? inJaws(target) : inReach(target, 2.5))) return;
        boolean player = target instanceof Player;
        // About four bites for a player; armour does not help.
        float bite = target.getMaxHealth() * 0.26F;
        boolean tooBig = target.getBbWidth() > 2.5F || target.getBbHeight() > 3.5F || target.getMaxHealth() > 150;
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
        ServerLevel level = (ServerLevel) gulha.level();
        int t = gulha.actionTicks, kind = gulha.kind();
        // Slammed onto the ground and left stunned before he picks it up again.
        boolean dropped = kind == Hold.SLAM && t > 28 && t < 46;
        if (!held.isAlive() || (!dropped && t != 46 && held.getVehicle() != gulha)) {
            held = null;
            gulha.setTarget(null);
            gulha.act(Gulha.NONE);
            return;
        }
        if (kind == Hold.SLAM && t == 28) {
            held.stopRiding();
            Vec3 floor = gulha.mouth(7, 0, 0);
            int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, (int) Math.floor(floor.x), (int) Math.floor(floor.z));
            held.teleportTo(floor.x, top <= gulha.getY() + 6 ? top : gulha.getY(), floor.z);
            if (held instanceof Mob mob) mob.setNoAi(true);
            gulha.aimAt(held);
            held.hurt(gulha.damageSources().mobAttack(gulha), held instanceof Player ? 1.0F : 4.0F);
            held.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 30, 6), gulha);
            gulha.playSound(GulhaMod.STEP.get(), 2.0F, 0.6F);
            held.setDeltaMovement(0, -1.4, 0);
            held.hurtMarked = true;
        }
        // A small bounce from the violence of the blow.
        if (kind == Hold.SLAM && t == 32) {
            held.setDeltaMovement(0, 0.45, 0);
            held.hurtMarked = true;
        }
        if (kind == Hold.SLAM && t == 46) {
            if (held instanceof Mob mob) mob.setNoAi(false);
            held.startRiding(gulha, true);
        }
        double[] p = Hold.mouth(kind, t);
        Vec3 at = gulha.mouth(p[0], p[1], p[2]);
        if (t % 4 == 0 && (kind != Hold.TOSS || t < 40)) {
            level.sendParticles(new DustParticleOptions(new Vector3f(0.55F, 0, 0), 2.0F), at.x, at.y, at.z, 14, 0.5, 0.4, 0.5, 0);
        }
        if (t == 12 || (kind == Hold.SLAM && t == 28)) gulha.playSound(GulhaMod.BITE.get(), 2.5F, 0.7F);
        if (t < Hold.length(kind)) return;
        LivingEntity food = held;
        held = null;
        gulha.setTarget(null);
        food.stopRiding();
        gulha.playSound(GulhaMod.BITE.get(), 2.5F, 0.8F);
        if (kind >= Hold.SPIT_SIDE) {
            // Not meat: thrown away.
            Vec3 away = gulha.mouth(p[0] + 4, p[1], kind == Hold.SPIT_SIDE ? 9 : 0).subtract(at).normalize().scale(2.8);
            food.teleportTo(at.x, at.y, at.z);
            food.hurt(gulha.damageSources().mobAttack(gulha), 20.0F);
            Vec3 left = gulha.mouth(0, 0, 1).subtract(gulha.mouth(0, 0, 0));
            Vec3 front = gulha.mouth(1, 0, 0).subtract(gulha.mouth(0, 0, 0));
            // Flung hard sideways with a whip of the head, or hurled down in front of him.
            Vec3 shot = kind == Hold.SPIT_SIDE ? left.scale(3.2).add(front.scale(0.6)) : front.scale(1.3);
            food.setDeltaMovement(shot.x, kind == Hold.SPIT_SIDE ? 0.5 : -3.0, shot.z);
            food.hurtMarked = true;
            gulha.act(Gulha.NONE);
            ignored.put(food.getUUID(), gulha.tickCount + 300);
            return;
        }
        float value = food.getMaxHealth();
        food.hurt(gulha.damageSources().indirectMagic(gulha, gulha), 1.0E6F);
        // Swallowed: the items drop, but no body is left lying around.
        if (!(food instanceof Player) && !food.isAlive()) food.discard();
        gulha.ate(value);
        if (food instanceof Zombie) {
            gulha.heal(value * 0.5F);
            gulha.digest();
        } else {
            gulha.heal(value);
        }
        gulha.playSound(GulhaMod.SWALLOW.get(), 2.5F, 0.9F);
        busy = 30;
        gulha.act(Gulha.EAT);
    }
}
