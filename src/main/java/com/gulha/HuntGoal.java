package com.gulha;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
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
    private LivingEntity slamPrey;
    private Vec3 slamFwd = Vec3.ZERO, samplePos = Vec3.ZERO;
    private int slamTick, bounces, pinned, lungeWait, peekWait, stalkPhase;
    // Searching a shelter: find the openings, go to one, look in with one eye.
    private boolean inspecting;
    private int inspectStage, inspectTries, inspectTimer, inspectWait;
    private BlockPos window;
    private Vec3 stand = Vec3.ZERO;
    private final java.util.Set<BlockPos> triedWindows = new java.util.HashSet<>();
    private boolean slamAmbush, hiddenCatch;
    private LivingEntity prevTarget;
    private double closest;

    HuntGoal(Gulha gulha) {
        this.gulha = gulha;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    private boolean prey(LivingEntity e) {
        if (e == null || e == gulha || !e.isAlive() || e instanceof Gulha || e instanceof ArmorStand || !e.canBeSeenAsEnemy()) return false;
        // Never its owner. Nor a player right after the taming ended, nor while treats lie on the ground waiting to be eaten.
        if (e.getUUID().equals(gulha.ownerId())) return false;
        return !(e instanceof Player && (gulha.ignoresPlayers() || (gulha.baby && !gulha.tamed() && gulha.foodAround())));
    }

    /** Every creature in range is found. A player can hide by sneaking or keeping still out of sight. */
    private boolean senses(LivingEntity e) {
        if (e.getUUID().equals(gulha.revengeId())) return true;
        double d = gulha.distanceTo(e);
        // The player is found inside a sphere around him: in front, behind, above or below.
        // Once he is after the prey he follows it much farther.
        if (e instanceof Player) return d <= (e == gulha.getTarget() ? RANGE : e.isCrouching() ? 16 : 48);
        if (d > RANGE) return false;
        if (gulha.hungry() || d < 40 || (e.isInWater() && d < 60)) return true;
        if (e.isCrouching()) return false;
        Vec3 before = heard.get(e.getUUID());
        if (before != null && before.distanceToSqr(e.position()) > 0.04) return true;
        return d < 64 && gulha.hasLineOfSight(e);
    }

    /** Players and attackers always; animals only when he is hungry, small ones only when badly hurt. */
    private boolean wants(LivingEntity e) {
        // A tame baby only defends: hostile mobs near it.
        if (gulha.tamed()) return e instanceof Enemy && gulha.distanceTo(e) < 30;
        if (e instanceof Player || e == gulha.getLastHurtByMob()) return true;
        double d = gulha.distanceTo(e);
        if (e instanceof Enemy) return d < 40 || (gulha.hungry() && d < 100);
        float health = gulha.getHealth() / gulha.getMaxHealth();
        if (e.getBbHeight() < 1.0F) return health < 0.5F && d < 30;
        return health < 0.8F || gulha.hungry();
    }

    /** Prey inside a cave far below, or high up where he cannot reach, is not worth chasing. */
    private boolean reachable(LivingEntity e) {
        if (e.getUUID().equals(gulha.revengeId())) return true;
        if (e instanceof Player) return true;
        int top = gulha.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth.floor(e.getX()), Mth.floor(e.getZ()));
        // Things in caves are not his hunting ground: he only goes down there after the player.
        if (top - e.getY() > 6) return false;
        double dy = e.getY() - gulha.getY();
        double base = gulha.burrowed() ? 8.0 : gulha.swimmingDeep() ? 7.8 : 0.0;
        double k = gulha.sz();
        return dy + base > -7 * k && dy + base < 12 * k;
    }

    private void scan() {
        // The mother's revenge comes before everything else, whatever the distance.
        LivingEntity vengeance = gulha.revengeTarget();
        if (vengeance != null) {
            if (gulha.getTarget() != vengeance && busy == 0 && held == null && slamPrey == null && !gulha.leaping()) gulha.setTarget(vengeance);
            return;
        }
        Map<UUID, Vec3> now = new HashMap<>();
        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;
        for (LivingEntity e : gulha.level().getEntitiesOfClass(LivingEntity.class,
                gulha.getBoundingBox().inflate(RANGE), this::prey)) {
            now.put(e.getUUID(), e.position());
            // Things far above or below count as farther away.
            double score = gulha.distanceTo(e) + Math.abs(e.getY() - gulha.getY());
            boolean weak = gulha.getHealth() < gulha.getMaxHealth() * 0.75F;
            // The player always comes first, unless he is hurt enough to need a meal.
            score *= e instanceof Player ? (weak ? 1.0 : 0.2) : (weak ? 0.3 : 1.0);
            if (score < bestScore && ignored.getOrDefault(e.getUUID(), 0) < gulha.tickCount && wants(e) && reachable(e) && senses(e)) {
                best = e;
                bestScore = score;
            }
        }
        heard = now;
        LivingEntity current = gulha.getTarget();
        boolean weak = gulha.getHealth() < gulha.getMaxHealth() * 0.75F;
        // A player inside his range takes him away from whatever he is busy with.
        boolean switchToPlayer = best instanceof Player && current != null && !(current instanceof Player) && !weak
                && busy == 0 && held == null && slamPrey == null && !gulha.burrowed() && !gulha.leaping();
        if (best != null && (current == null || switchToPlayer)) gulha.setTarget(best);
    }

    @Override
    public boolean canUse() {
        if (gulha.isFleeing() || gulha.isRidden()) return false;
        if (--scanTime <= 0) {
            scanTime = 5;
            if (gulha.getTarget() == null) scan();
        }
        return prey(gulha.getTarget());
    }

    @Override
    public boolean canContinueToUse() {
        if (gulha.isFleeing() || gulha.isRidden()) return false;
        return held != null || gulha.action() == Gulha.EAT || gulha.action() == Gulha.LICK || prey(gulha.getTarget());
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
        inspecting = false;
        gulha.setFrenzy(gulha.getTarget() instanceof Player);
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
        gulha.setSlammed(0);
        hiddenCatch = false;
        inspecting = false;
        stalkPhase = 0;
        gulha.setFrenzy(false);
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
        if (slamPrey != null) {
            slamStep();
            return;
        }
        LivingEntity target = gulha.getTarget();
        if (lungeWait > 0) lungeWait--;
        if (peekWait > 0) peekWait--;
        if (inspectWait > 0) inspectWait--;
        if (sweepWait > 0) sweepWait--;
        if (target != prevTarget) {
            gulha.setFrenzy(target instanceof Player);
            prevTarget = target;
            closest = Double.MAX_VALUE;
            noProgress = 0;
            lost = 0;
        }
        if (gulha.leaping()) {
            // In the air with open jaws: bites whatever comes within reach.
            if (prey(target) && cooldown == 0 && gulha.leapActive() && inJaws(target) && gulha.action() != Gulha.BITE) {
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
            if (action == Gulha.PEEK && busy == 0) peekDone(target);
            if (action == Gulha.PEEK && window != null) {
                // Side-on to the wall, head turned to the opening: one eye at the window.
                turnTo((float) (Math.toDegrees(Math.atan2(window.getZ() + 0.5 - gulha.getZ(), window.getX() + 0.5 - gulha.getX())) - 90) + 90);
            } else if (target != null && action != Gulha.SNIFF && action != Gulha.TAIL) {
                face(target);
            }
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
                if (action == Gulha.EAT && gulha.consumeLick()) {
                    // After a few meals he cleans his teeth with the tongue, outside the mouth.
                    busy = 70;
                    gulha.setKind(gulha.lickKind());
                    gulha.act(Gulha.LICK);
                    return;
                }
                gulha.act(Gulha.NONE);
            }
            return;
        }
        if (!prey(target)) {
            gulha.setTarget(null);
            return;
        }
        if (inspecting && inspectStep(target)) return;
        double distance = gulha.distanceTo(target);
        if (lost >= 100) {
            busy = 60;
            gulha.act(Gulha.SNIFF);
            gulha.playSound(GulhaMod.SNIFF.get(), 2.0F, 1.0F);
            return;
        }
        // Gives up for a while on prey he cannot get at, but never on one that is simply running away.
        if (!reachable(target)) {
            ignored.put(target.getUUID(), gulha.tickCount + 400);
            gulha.setTarget(null);
            gulha.driveSpeed = 0;
            return;
        }
        if (gulha.tickCount % 50 == 0) {
            boolean stuck = gulha.position().distanceTo(samplePos) < 2.5 && distance < 20 && !inReach(target, 0);
            samplePos = gulha.position();
            pinned = stuck ? pinned + 1 : 0;
            if (pinned >= (target instanceof Player ? 12 : 3) && !target.getUUID().equals(gulha.revengeId())) {
                ignored.put(target.getUUID(), gulha.tickCount + 400);
                pinned = 0;
                gulha.setTarget(null);
                return;
            }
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
            gulha.showBar();
            gulha.breathGoal = target.position();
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
                cooldown = target instanceof Player ? 20 : 30;
                gulha.act(Gulha.BITE);
            }
        } else if (!gulha.burrowed() && gulha.canBurrow() && !gulha.swimmingDeep() && deepUnder(target)) {
            // The prey is in a cave far below: he goes down through the rock after it.
            gulha.diveFor(900);
        } else if (target instanceof Player && !inspecting && !hiddenCatch && inspectWait == 0 && distance < 45
                && !gulha.swimmingDeep() && hidden(target)) {
            // The prey is hiding in a building: he goes to look for a way in, and to see if it is there.
            beginInspection();
        } else if (distance > 22 && gulha.canBurrow() && !gulha.swimmingDeep() && gulha.getRandom().nextInt(160) == 0) {
            // Sometimes he chases from under the ground and bursts out with his jaws open.
            gulha.diveFor(900);
        } else if (cooldown == 0 && lungeWait == 0 && distance > 8 && distance < 13 && gulha.onGround()
                && !gulha.swimmingDeep() && Math.abs(Mth.wrapDegrees(yaw - gulha.getYRot())) < 20
                && gulha.getRandom().nextInt(30) == 0) {
            // A long leaping lunge, so running away at his own speed is not enough.
            gulha.lunge();
            busy = 22;
            cooldown = 40;
            lungeWait = 100;
            gulha.act(Gulha.BITE);
        } else {
            gulha.driveSpeed = gulha.swimmingDeep() ? 0.5 : target instanceof Player ? PLAYER_CHASE : BEAST_CHASE;
        }
    }

    /** Creeps closer and watches. Returns false once the charge has started. */
    private boolean stalk(LivingEntity target) {
        if (!prey(target) || gulha.distanceTo(target) > RANGE) return false;
        double distance = gulha.distanceTo(target);
        if (target instanceof Player && !hiddenCatch && inspectWait == 0 && distance < 45 && hidden(target)) {
            // He was creeping up on the player, who has gone into a building: he searches it instead.
            gulha.act(Gulha.NONE);
            beginInspection();
            return false;
        }
        gulha.driveYaw = yawTo(target);
        if (distance > 28) {
            // Far away he creeps closer, low and silent.
            gulha.driveSpeed = 0.08;
        } else {
            // Closer he stops and watches, then runs.
            gulha.driveSpeed = 0;
            face(target);
            watched++;
        }
        gulha.getLookControl().setLookAt(target, 30, 30);
        if (watched > 100 || distance < 14 || gulha.getLastHurtByMob() == target) charge();
        return true;
    }

    private void beginInspection() {
        inspecting = true;
        inspectStage = 0;
        inspectTries = 0;
        triedWindows.clear();
        gulha.driveSpeed = 0;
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

    /** The prey is out of sight under a roof or in a cave. */
    private boolean hidden(LivingEntity e) {
        if (gulha.hasLineOfSight(e)) return false;
        int top = gulha.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth.floor(e.getX()), Mth.floor(e.getZ()));
        return top > e.getY() + 2.5;
    }

    /** The prey is deep under the surface (a cave, a mine). */
    private boolean deepUnder(LivingEntity e) {
        int top = gulha.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth.floor(e.getX()), Mth.floor(e.getZ()));
        return e instanceof Player && top - e.getY() > 8;
    }

    private void turnTo(float yaw) {
        float turned = Mth.approachDegrees(gulha.getYRot(), yaw, 7);
        gulha.setYRot(turned);
        gulha.yBodyRot = turned;
        gulha.setYHeadRot(turned);
    }

    private static boolean barrier(BlockState s) {
        return s.is(BlockTags.DOORS) || s.is(BlockTags.TRAPDOORS) || s.is(BlockTags.FENCE_GATES);
    }

    private boolean touchesWall(Level level, BlockPos bp) {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos n = bp.relative(d);
            BlockState s = level.getBlockState(n);
            if (!s.isAir() && s.isSolidRender(level, n)) return true;
        }
        return false;
    }

    /**
     * Windows, doorways and doors of the building around the player: looks out from the player's eye in many
     * directions, and wherever the view gets out of the building it takes the last cell that touches a wall.
     * Returns the one closest to him that he has not tried yet.
     */
    private BlockPos bestOpening(LivingEntity target) {
        Level level = gulha.level();
        Vec3 eye = target.getEyePosition();
        BlockPos best = null;
        double bestDist = 40 * 40;
        for (int yawStep = 0; yawStep < 36; yawStep++) {
            for (int pitchStep = -1; pitchStep <= 1; pitchStep++) {
                double yaw = Math.toRadians(yawStep * 10), pitch = Math.toRadians(pitchStep * 18);
                Vec3 dir = new Vec3(Math.cos(yaw) * Math.cos(pitch), Math.sin(pitch), Math.sin(yaw) * Math.cos(pitch));
                BlockPos edge = null;
                boolean escaped = true;
                for (double t = 0.7; t <= 26; t += 0.5) {
                    BlockPos bp = BlockPos.containing(eye.add(dir.scale(t)));
                    BlockState s = level.getBlockState(bp);
                    if (!s.isAir() && s.isSolidRender(level, bp)) {
                        escaped = false;
                        break;
                    }
                    if (touchesWall(level, bp)) edge = bp;
                }
                if (!escaped || edge == null || triedWindows.contains(edge)) continue;
                if (edge.getY() > gulha.getY() + 9) continue;
                double d = edge.distToCenterSqr(gulha.getX(), gulha.getY(), gulha.getZ());
                if (d < bestDist) {
                    best = edge;
                    bestDist = d;
                }
            }
        }
        return best;
    }

    /** True if nothing opaque lies between the two points (glass and bars do not count). */
    private boolean clearBetween(Vec3 from, Vec3 to) {
        Vec3 d = to.subtract(from);
        double len = d.length();
        if (len < 0.1) return true;
        Vec3 step = d.scale(0.5 / len), p = from;
        for (double t = 0; t < len; t += 0.5) {
            BlockPos bp = BlockPos.containing(p);
            BlockState s = gulha.level().getBlockState(bp);
            if (!s.isAir() && (s.isSolidRender(gulha.level(), bp) || barrier(s))) return false;
            p = p.add(step);
        }
        return true;
    }

    private Vec3 outside(LivingEntity target, double distance) {
        Vec3 out = new Vec3(window.getX() + 0.5 - target.getX(), 0, window.getZ() + 0.5 - target.getZ());
        out = out.lengthSqr() < 0.01 ? new Vec3(1, 0, 0) : out.normalize();
        return new Vec3(window.getX() + 0.5 + out.x * distance, window.getY() + 0.5, window.getZ() + 0.5 + out.z * distance);
    }

    /** Walks to an opening, smashes it if it is a door, then looks in. Returns true while it owns the tick. */
    private boolean inspectStep(LivingEntity target) {
        if (gulha.hasLineOfSight(target) || !hidden(target)) {
            // He can see the prey: no more searching, he charges.
            inspecting = false;
            hiddenCatch = true;
            return false;
        }
        switch (inspectStage) {
            case 0 -> {
                window = bestOpening(target);
                if (window == null) {
                    giveUp(target);
                    return true;
                }
                triedWindows.add(window);
                Vec3 spot = outside(target, 4.5);
                stand = new Vec3(spot.x, gulha.getY(), spot.z);
                inspectStage = 1;
                inspectTimer = 500;
            }
            case 1 -> {
                double dx = stand.x - gulha.getX(), dz = stand.z - gulha.getZ();
                if (dx * dx + dz * dz < 9 || --inspectTimer <= 0) {
                    gulha.driveSpeed = 0;
                    inspectStage = 2;
                    return true;
                }
                gulha.driveYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
                gulha.driveSpeed = 0.2;
            }
            default -> {
                // At the window: if it is a door, one blow takes it out; then he looks in with one eye.
                gulha.driveSpeed = 0;
                BlockState s = gulha.level().getBlockState(window);
                if (barrier(s)) {
                    gulha.level().destroyBlock(window, true, gulha);
                    gulha.playSound(GulhaMod.STEP.get(), 2.0F, 0.6F);
                }
                busy = 60;
                gulha.act(Gulha.PEEK);
                inspectStage = 3;
            }
        }
        return true;
    }

    /** The look is over: did he see the prey through the opening? */
    private void peekDone(LivingEntity target) {
        if (!inspecting || !prey(target)) return;
        Vec3 eye = outside(target, 0.8);
        if (clearBetween(eye, target.getEyePosition())) {
            // Seen: he roars and breaks in.
            inspecting = false;
            hiddenCatch = true;
            gulha.playSound(GulhaMod.SCREECH.get(), 3.5F, 0.8F);
        } else if (++inspectTries < 3) {
            inspectStage = 0;
        } else {
            giveUp(target);
        }
    }

    /** Nothing seen: he goes away, and comes back later to the place where he lost it. */
    private void giveUp(LivingEntity target) {
        inspecting = false;
        inspectWait = 600;
        ignored.put(target.getUUID(), gulha.tickCount + 900);
        gulha.setLastSeen(target.position());
        gulha.setTarget(null);
    }


    /** How many possible enemies are around his legs. */
    private int crowd() {
        return gulha.level().getEntitiesOfClass(LivingEntity.class, gulha.getBoundingBox().inflate(5, 1, 5),
                e -> prey(e) && (e instanceof Enemy || e == gulha.getTarget())).size();
    }

    /** Reach from the air: higher and lower than on foot. */
    private boolean inJaws(LivingEntity target) {
        double dx = target.getX() - gulha.getX(), dz = target.getZ() - gulha.getZ();
        double k = gulha.sz();
        double reach = 9.0 * k + target.getBbWidth() / 2;
        double dy = target.getY() - gulha.getY();
        return dx * dx + dz * dz <= reach * reach && dy > -9 * k && dy < 17 * k;
    }

    private float yawTo(LivingEntity target) {
        return (float) (Math.toDegrees(Math.atan2(target.getZ() - gulha.getZ(), target.getX() - gulha.getX())) - 90);
    }

    private boolean inReach(LivingEntity target, double extra) {
        double dx = target.getX() - gulha.getX(), dz = target.getZ() - gulha.getZ();
        double k = gulha.sz();
        double reach = 7.5 * k + target.getBbWidth() / 2 + extra;
        double dy = target.getY() - gulha.getY();
        return dx * dx + dz * dz <= reach * reach && dy > -5 * k && dy < 11 * k;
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
        if (!prey(target) || !(gulha.leaping() ? inJaws(target) : inReach(target, gulha.lunging() ? 5.0 : 2.5))) return;
        boolean player = target instanceof Player;
        // About four bites for a player; armour does not help.
        float bite = target.getMaxHealth() * 0.26F;
        boolean tooBig = target.getBbWidth() > 2.5F || target.getBbHeight() > 3.5F || target.getMaxHealth() > 150;
        if (!tooBig && (!player || target.getHealth() <= bite) && target.startRiding(gulha, true)) {
            held = target;
            // Under water he only bites, shakes and swallows: no tossing or slamming there.
            boolean wet = gulha.swimmingDeep() || target.isInWater();
            int kind = target instanceof Creeper || target instanceof AbstractSkeleton
                    ? Hold.SPIT_SIDE + gulha.getRandom().nextInt(2)
                    : wet ? Hold.GULP : hiddenCatch && player ? Hold.SLAM : gulha.getRandom().nextInt(3);
            gulha.setKind(kind);
            gulha.act(Gulha.HOLD);
            busy = 0;
        } else if (player) {
            target.hurt(gulha.damageSources().indirectMagic(gulha, gulha), bite);
            gulha.nourish(bite * 0.15F);
        } else {
            // Big prey, bosses included: bitten again and again, weakened, and his own life grows from theirs.
            float before = target.getHealth();
            gulha.doHurtTarget(target);
            gulha.nourish(Math.max(0, before - target.getHealth()) * 0.15F);
            if (tooBig) {
                target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 60, 2), gulha);
                target.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 100, 1), gulha);
            }
        }
    }

    private void devour() {
        ServerLevel level = (ServerLevel) gulha.level();
        int t = gulha.actionTicks, kind = gulha.kind();
        if (!held.isAlive() || held.getVehicle() != gulha) {
            held = null;
            gulha.setTarget(null);
            gulha.act(Gulha.NONE);
            return;
        }
        double[] p = Hold.mouth(kind, t);
        Vec3 at = gulha.mouth(p[0], p[1], p[2]);
        if (t % 4 == 0 && (kind != Hold.TOSS || t < 40)) {
            level.sendParticles(new DustParticleOptions(new Vector3f(0.55F, 0, 0), 2.0F), at.x, at.y, at.z, 14, 0.5, 0.4, 0.5, 0);
        }
        if (t == 12) gulha.playSound(GulhaMod.BITE.get(), 2.5F, 0.7F);
        if (kind == Hold.SLAM && t == Hold.SLAM_RELEASE) {
            slam();
            return;
        }
        if (t < Hold.length(kind)) return;
        LivingEntity food = held;
        held = null;
        gulha.setTarget(null);
        food.stopRiding();
        gulha.playSound(GulhaMod.BITE.get(), 2.5F, 0.8F);
        if (kind >= Hold.SPIT_SIDE) {
            // Not meat: thrown away.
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
        // It dies inside him, so whatever it carries drops there and not behind his back.
        Vec3 inside = gulha.mouth(2.5, 3.5, 0);
        food.teleportTo(inside.x, inside.y, inside.z);
        food.hurt(gulha.damageSources().indirectMagic(gulha, gulha), 1.0E6F);
        if (!(food instanceof Player) && !food.isAlive()) food.discard();
        gulha.ate(value);
        if (food instanceof Zombie) {
            gulha.nourish(value * 1.0F);
            gulha.digest();
        } else {
            gulha.nourish(value * 2.05F);
        }
        gulha.playSound(GulhaMod.SWALLOW.get(), 2.5F, 0.9F);
        busy = 30;
        gulha.act(Gulha.EAT);
    }

    /** The prey is hurled ahead against the ground and bounces away. */
    private void slam() {
        slamPrey = held;
        held = null;
        slamPrey.stopRiding();
        slamFwd = gulha.mouth(1, 0, 0).subtract(gulha.mouth(0, 0, 0));
        Vec3 at = gulha.mouth(7.5, 1.0, 0);
        slamPrey.teleportTo(at.x, at.y, at.z);
        slamPrey.hurt(gulha.damageSources().mobAttack(gulha), slamPrey instanceof Player ? 1.0F : 4.0F);
        slamPrey.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 600, 6), gulha);
        slamPrey.setDeltaMovement(slamFwd.x * 1.6, -0.5, slamFwd.z * 1.6);
        slamPrey.hurtMarked = true;
        gulha.playSound(GulhaMod.STEP.get(), 2.5F, 0.6F);
        slamTick = 0;
        bounces = 0;
        gulha.setSlammed(slamPrey.getId());
        slamAmbush = gulha.canBurrow() && gulha.getRandom().nextBoolean();
        gulha.act(Gulha.NONE);
    }

    /** It bounces twice along the ground and lies still; he walks over and eats it. */
    private void slamStep() {
        LivingEntity prey = slamPrey;
        slamTick++;
        if (!prey.isAlive() || slamTick > 200) {
            slamPrey = null;
            gulha.setSlammed(0);
            gulha.setTarget(null);
            gulha.driveSpeed = 0;
            return;
        }
        if (slamTick > 2 && bounces < 2 && prey.onGround()) {
            double k = bounces == 0 ? 1.0 : 0.5;
            prey.setDeltaMovement(slamFwd.x * 0.9 * k, 0.6 * k, slamFwd.z * 0.9 * k);
            prey.hurtMarked = true;
            gulha.playSound(GulhaMod.STEP.get(), 1.2F, 1.1F);
            bounces++;
        }
        gulha.driveYaw = yawTo(prey);
        face(prey);
        double dx = prey.getX() - gulha.getX(), dz = prey.getZ() - gulha.getZ();
        boolean near = dx * dx + dz * dz < 6.5 * 6.5;
        if (slamAmbush && slamTick > 30) {
            // Looks at it for a moment, sinks into the ground and comes back up under it.
            gulha.driveSpeed = 0;
            if (slamTick >= 75) {
                gulha.setTarget(prey);
                gulha.diveFor(400);
                slamPrey = null;
                gulha.setSlammed(0);
            }
            return;
        }
        // Waits for the bounces to end, then walks the last steps.
        gulha.driveSpeed = slamTick > 30 && !near ? 0.13 : 0;
        if (slamTick > 30 && near && prey.onGround() && prey.startRiding(gulha, true)) {
            held = prey;
            slamPrey = null;
            gulha.setSlammed(0);
            gulha.aimAt(prey);
            gulha.setKind(Hold.SLAM_EAT);
            gulha.act(Gulha.HOLD);
            gulha.driveSpeed = 0;
        }
    }
}
