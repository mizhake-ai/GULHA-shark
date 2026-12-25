package com.gulha;

import net.minecraft.core.BlockPos;
import java.util.UUID;
import java.util.Optional;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Item;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionHand;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.DustParticleOptions;
import org.joml.Vector3f;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.BossEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.control.BodyRotationControl;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.ForgeEventFactory;

import java.util.HashMap;
import java.util.Map;

public class Gulha extends Monster {
    public static final int NONE = 0, SCREECH = 1, SNIFF = 2, BITE = 3, EAT = 4, HOLD = 5, BREATH = 6, TAIL = 7, STALK = 8, LEAP = 9, LAND = 10, FALLEN = 11, PEEK = 12, HEADBUTT = 13, SEARCH = 14, LICK = 15, ROAR = 16;
    /** Length of the roar sound, in ticks. */
    public static final int ROAR_TICKS = 130;

    private static final EntityDataAccessor<Integer> ACTION = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> KIND = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> BURROW = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Optional<UUID>> OWNER = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.OPTIONAL_UUID);
    private static final EntityDataAccessor<Integer> TAME_SYNC = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> SADDLED = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Integer> SLAMMED = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.INT);
    /** Client side: entity id of the prey lying after a slam, and the game time it was last seen so. */
    public static final java.util.Map<Integer, Long> LYING = new java.util.HashMap<>();
    private static final EntityDataAccessor<Boolean> FRENZY = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Float> BREATH_RANGE = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> BREATH_DROP = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> AIM = SynchedEntityData.defineId(Gulha.class, EntityDataSerializers.FLOAT);

    /** Ticks since the current action began, counted on both sides. */
    public int actionTicks;
    private int lastAction;
    /** Client-side step cycle. */
    public float gait, gaitO;
    private double stepDistance;

    /** Where he wants to go this tick. */
    float driveYaw;
    double driveSpeed;
    private int wanderTime, stuckTime, detourTime, detourSide = 1;
    private boolean ambushReady;
    private int ramCooldown, burrowTimer, ambushTimer, lungeTicks, trapTimer, barTimer;
    private Vec3 trapSample = Vec3.ZERO;
    /** Client side: smoothed speed, to avoid stuttering between standing and walking poses. */
    public float smoothMove, smoothMoveO, finLevel, finLevelO;
    private boolean leaping;
    private static final int ST_EAT = 0, ST_WALK = 1, ST_SWIM = 2;
    /** His day repeats for ever: eat a meal, walk and search, swim; then eat again. */
    private int state = ST_EAT, stateTime = 3600, beatTime, eatenSinceLick, lickAt = 4, lickKind;
    private boolean standingBeat;
    private int cruiseTime;
    private float cruiseRate;
    private double emergeTop;
    /** Client only: how far each foot is moved to reach the ground, smoothed. */
    public float footL, footR;
    private int waterStay, grabbedTicks, sunk;
    private boolean wasDeep, sonarNext;
    private float landRate;
    /** Family: the mother hunts whoever killed the baby; the baby runs when badly hurt and can be tamed. */
    private UUID revenge, tamer;
    private int tameLeft, foodMask, foodMemory, grace, fleeTicks, lavaCooldown;
    private boolean foodAround, lavaSlap;
    private int leapTicks;
    private int weaveTime, lookTime;
    private float weaveDir = 1, headYaw;
    private double leapVy, leapX, leapZ;

    /** Rotten meat stored up for the toxic breath, 0 to 5. */
    int toxin;
    /** Animals still to eat in the current meal. */
    private int meal = 5;
    private Vec3 lastSeen;
    private int searchTicks;
    private java.util.UUID callPlayer;
    private boolean leapAttack;

    void showBar() { barTimer = 50; }

    void callTo(Player player) {
        callPlayer = player.getUUID();
        state = ST_WALK;
        stateTime = 2400;
        meal = 0;
    }

    void setLastSeen(Vec3 where) {
        lastSeen = where;
        searchTicks = 400;
    }

    void lunge() { lungeTicks = 8; }
    boolean leapActive() { return leaping && !noPhysics; }
    boolean lunging() { return lungeTicks > 0; }

    /** Hungry means: it is time for a meal. Outside that part of his day he leaves passing animals alone. */
    boolean hungry() { return state == ST_EAT && meal > 0; }

    /** Called after each kill: a meal is 3 to 7 animals, big ones count double. */
    void ate(float size) {
        meal -= size >= 20 ? 2 : 1;
        if (meal <= 0) {
            meal = 0;
            // Full: the meal is over soon.
            if (state == ST_EAT) stateTime = Math.min(stateTime, 60);
        }
    }

    /** True now and then, after a few meals: he licks his teeth clean. */
    boolean consumeLick() {
        if (++eatenSinceLick < lickAt) return false;
        eatenSinceLick = 0;
        lickAt = 4 + random.nextInt(2);
        lickKind = 1 - lickKind;
        return true;
    }

    public int lickKind() { return lickKind; }
    private int burpIn;
    private final ServerBossEvent breathBar = new ServerBossEvent(Component.translatable("bossbar.gulha.breath"),
            BossEvent.BossBarColor.GREEN, BossEvent.BossBarOverlay.NOTCHED_10);

    /** The baby is half the size of the original GULHA; the mother is about four blocks bigger than it. */
    public final boolean baby;

    public Gulha(EntityType<? extends Gulha> type, Level level) {
        super(type, level);
        baby = type == GulhaMod.BABY.get();
        setMaxUpStep(2.0F * sz());
    }

    /** Size compared with the original (1.0 = scale 1.85 of the model). */
    public float sz() {
        return baby ? 0.5F : 1.216F;
    }

    /** Food heals the baby much less than the mother. */
    void nourish(float amount) {
        heal(amount * (baby ? 0.4F : 1.0F));
    }

    public static AttributeSupplier.Builder attributes(boolean baby) {
        // 1024 is the vanilla cap; damage is scaled in hurt() so it behaves as 10,000. The baby has a plain 500.
        return Monster.createMonsterAttributes()
                .add(Attributes.MAX_HEALTH, baby ? 500.0 : 1024.0)
                .add(Attributes.MOVEMENT_SPEED, 0.25)
                .add(Attributes.ATTACK_DAMAGE, baby ? 30.0 : 40.0)
                .add(Attributes.KNOCKBACK_RESISTANCE, 1.0)
                .add(Attributes.FOLLOW_RANGE, 100.0);
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(2, new HuntGoal(this));
    }

    @Override
    protected BodyRotationControl createBodyControl() {
        return new BodyRotationControl(this) {
            @Override
            public void clientTick() {
                yBodyRot = getYRot();
            }
        };
    }

    @Override
    protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(ACTION, NONE);
        entityData.define(KIND, 0);
        entityData.define(AIM, 0.0F);
        entityData.define(BURROW, false);
        entityData.define(FRENZY, false);
        entityData.define(SLAMMED, 0);
        entityData.define(OWNER, Optional.empty());
        entityData.define(TAME_SYNC, 0);
        entityData.define(SADDLED, false);
        entityData.define(BREATH_RANGE, 0.0F);
        entityData.define(BREATH_DROP, 0.0F);
    }

    public int action() { return entityData.get(ACTION); }
    public int kind() { return entityData.get(KIND); }
    void setSlammed(int id) { entityData.set(SLAMMED, id); }
    public boolean frenzy() { return entityData.get(FRENZY); }
    void setFrenzy(boolean on) { entityData.set(FRENZY, on); }
    public float breathRange() { return entityData.get(BREATH_RANGE); }
    public float breathDrop() { return entityData.get(BREATH_DROP); }
    void diveFor(int ticks) {
        burrowTimer = ticks;
        dive();
    }

    public UUID ownerId() { return entityData.get(OWNER).orElse(null); }
    public boolean tamed() { return entityData.get(OWNER).isPresent(); }
    /** Ticks of taming left, synced about once a second, for the clock on the screen. */
    public int tameLeftSync() { return entityData.get(TAME_SYNC); }
    public boolean saddled() { return entityData.get(SADDLED); }
    public boolean isFleeing() { return fleeTicks > 0; }
    public boolean isRidden() { return getControllingPassenger() != null; }
    public boolean foodAround() { return foodAround; }
    public boolean ignoresPlayers() { return grace > 0; }
    public UUID revengeId() { return revenge; }

    public boolean burrowed() { return entityData.get(BURROW); }
    public boolean leaping() { return leaping; }

    public float aim() { return entityData.get(AIM); }
    void setKind(int kind) { entityData.set(KIND, kind); }
    void resetAim() { entityData.set(AIM, 0.0F); }

    void aimAt(LivingEntity target) {
        double height = target.getY() + target.getBbHeight() * 0.6 - getY();
        entityData.set(AIM, (float) Mth.clamp((height - 6.0) / 4.5, -1.0, 1.0));
    }

    void act(int action) {
        entityData.set(ACTION, action);
        actionTicks = 0;
        lastAction = action;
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
        if (level().isClientSide) {
            if (entityData.get(SLAMMED) != 0) LYING.put(entityData.get(SLAMMED), level().getGameTime());
            gaitO = gait;
            smoothMoveO = smoothMove;
            smoothMove += (Math.min(moved, 0.6F) - smoothMove) * 0.25F;
            finLevelO = finLevel;
            boolean cruise = (burrowed() || swimmingDeep()) && (action() == NONE || action() == STALK);
            finLevel += ((cruise ? 1.0F : burrowed() || swimmingDeep() ? 0.3F : 0.0F) - finLevel) * 0.05F;
            // Longer strides but a quicker rhythm when he runs.
            gait += Math.min(moved, 1.0F) / (moved > 0.18F ? 6.0F : 8.4F);
            return;
        }
        if (ramCooldown > 0) ramCooldown--;
        if (lungeTicks > 0) lungeTicks--;
        if (barTimer > 0) barTimer--;
        trapCheck();
        brainTick();
        familyTick();
        breathBar.setProgress(toxin / 5.0F);
        breathBar.setVisible(toxin > 0 && barTimer > 0);
        if (burpIn > 0 && --burpIn == 0) burp();
        if (tickCount % 100 == 0 && !cracks.isEmpty()) crackTick();
        if (!zones.isEmpty()) zoneTick();
        int act = action();
        if (act == LAND && actionTicks >= 26) act(NONE);
        if ((act == SCREECH || act == SNIFF) && getTarget() == null && actionTicks >= 60) act(NONE);
        if (act == STALK && getTarget() == null && actionTicks >= 90) act(NONE);
        if (act == FALLEN && actionTicks >= 68) act(NONE);
        if (act == HEADBUTT && actionTicks >= 14) act(NONE);
        if (act == SEARCH && getTarget() == null && actionTicks >= 100) act(NONE);
        if (act == LICK && actionTicks >= 72) act(NONE);
        if (act == ROAR && getTarget() == null && actionTicks >= ROAR_TICKS) act(NONE);
        if (act == TAIL && lavaSlap && actionTicks >= 26) {
            act(NONE);
            lavaSlap = false;
        }
        if (tickCount % 2 == 0 && !burrowed() && !leaping && (driveSpeed > 0 || getTarget() != null) && ForgeEventFactory.getMobGriefingEvent(level(), this)) {
            demolish();
        }
        if (onGround()) {
            stepDistance += moved;
            if (stepDistance > 4.0) {
                stepDistance = 0;
                footstep();
            }
        }
    }

    private void footstep() {
        playSound(GulhaMod.STEP.get(), 2.0F, 0.9F + random.nextFloat() * 0.2F);
        ServerLevel server = (ServerLevel) level();
        BlockState ground = server.getBlockState(getOnPos());
        if (!ground.isAir()) {
            server.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, ground),
                    getX(), getY() + 0.2, getZ(), 40, 2.0, 0.2, 2.0, 0.15);
            server.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, getX(), getY() + 0.3, getZ(), 3, 1.8, 0.1, 1.8, 0.005);
        }
        if (!ForgeEventFactory.getMobGriefingEvent(level(), this)) return;
        // Trampled grass turns into a dirt path, as with a shovel.
        for (int i = 0; i < 10; i++) {
            BlockPos pos = BlockPos.containing(getX() + random.nextInt(5) - 2, getY() - 0.5, getZ() + random.nextInt(5) - 2);
            if (!server.getBlockState(pos).is(Blocks.GRASS_BLOCK)) continue;
            BlockState above = server.getBlockState(pos.above());
            if (!above.isAir() && !above.canBeReplaced()) continue;
            if (!above.isAir()) server.destroyBlock(pos.above(), false);
            server.setBlockAndUpdate(pos, Blocks.DIRT_PATH.defaultBlockState());
        }
    }

    /** Caught between walls or in a pit: he digs himself out through the ground. */
    private void trapCheck() {
        if (tickCount % 60 != 0) return;
        boolean wants = getTarget() != null || driveSpeed > 0.05;
        boolean free = burrowed() || leaping || swimmingDeep() || action() == HOLD || action() == FALLEN || action() == LAND;
        if (wants && !free && position().distanceTo(trapSample) < 2.0) {
            if (++trapTimer >= 2) {
                trapTimer = 0;
                burrowTimer = 70;
                dive();
            }
        } else {
            trapTimer = 0;
        }
        trapSample = position();
    }

    // ------------------------------------------------------------------ family, taming, riding

    private int foodBit(ItemStack stack) {
        Item it = stack.getItem();
        return it == GulhaMod.KING_BOAR_CHOP.get() ? 1 : it == GulhaMod.WHALE_WHEEL.get() ? 2 : it == GulhaMod.OSTRICH_CUTLET.get() ? 4 : 0;
    }

    private ItemEntity findFood(double range) {
        ItemEntity best = null;
        for (ItemEntity item : level().getEntitiesOfClass(ItemEntity.class, getBoundingBox().inflate(range, 8, range),
                i -> foodBit(i.getItem()) != 0)) {
            if (best == null || distanceToSqr(item) < distanceToSqr(best)) best = item;
        }
        return best;
    }

    private void munch() {
        playSound(SoundEvents.GENERIC_EAT, 1.5F, 0.8F);
        ((ServerLevel) level()).sendParticles(ParticleTypes.HEART, getX(), getY() + 2.0 * sz(), getZ(), 5, 1.0, 0.5, 1.0, 0);
    }

    private void tameBy(UUID player) {
        entityData.set(OWNER, Optional.of(player));
        tameLeft = 72000;
        entityData.set(TAME_SYNC, tameLeft);
        foodMask = 0;
        setTarget(null);
        playSound(SoundEvents.PLAYER_LEVELUP, 1.5F, 0.7F);
        ((ServerLevel) level()).sendParticles(ParticleTypes.HEART, getX(), getY() + 2.0 * sz(), getZ(), 25, 1.5, 1.0, 1.5, 0);
    }

    /** The hour is over: it is wild again, and leaves the player alone for a minute. */
    private void release() {
        entityData.set(OWNER, Optional.empty());
        entityData.set(TAME_SYNC, 0);
        grace = 1200;
        ejectPassengers();
        if (saddled()) {
            spawnAtLocation(Items.SADDLE);
            entityData.set(SADDLED, false);
        }
        playSound(GulhaMod.GROWL.get(), 1.5F, 1.0F);
    }

    /** The baby eats the special food that is dropped near it; all three together tame it for an hour. */
    private void eatTreats(boolean tameNow) {
        for (ItemEntity item : level().getEntitiesOfClass(ItemEntity.class, getBoundingBox().inflate(3.0 * sz() + 1.0, 2.0, 3.0 * sz() + 1.0))) {
            ItemStack stack = item.getItem();
            if (stack.isEmpty()) continue;
            Item it = stack.getItem();
            int bit = foodBit(stack);
            if (tameNow) {
                // Raw meat and fish keep the tame time up.
                if (bit == 0 && it != Items.PORKCHOP && it != Items.SALMON && it != Items.CHICKEN) continue;
                tameLeft = Math.min(72000, tameLeft + 3600);
                entityData.set(TAME_SYNC, tameLeft);
            } else {
                if (bit == 0) continue;
                foodMask |= bit;
                foodMemory = 12000;
                Player p = level().getNearestPlayer(this, 64);
                if (p != null) tamer = p.getUUID();
            }
            stack.shrink(1);
            if (stack.isEmpty()) item.discard();
            else item.setItem(stack);
            munch();
            if (!tameNow && foodMask == 7 && tamer != null) tameBy(tamer);
            return;
        }
    }

    private void startFlee() {
        fleeTicks = 1200;
        setTarget(null);
        act(NONE);
        playSound(GulhaMod.HURT.get(), 1.5F, 1.3F);
        // Under the ground if it can, so nothing follows it.
        if (canBurrow()) diveFor(1200);
    }

    private boolean lavaNear() {
        BlockPos base = blockPosition();
        for (int dx = -5; dx <= 5; dx++) {
            for (int dz = -5; dz <= 5; dz++) {
                for (int dy = -2; dy <= 2; dy++) {
                    if (level().getFluidState(base.offset(dx, dy, dz)).is(FluidTags.LAVA)) return true;
                }
            }
        }
        return false;
    }

    /** The mother puts lava out with a slap of the tail: sources become obsidian, flowing lava cobblestone. */
    private void quench() {
        ServerLevel server = (ServerLevel) level();
        BlockPos base = blockPosition();
        int turned = 0;
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                for (int dy = -3; dy <= 3; dy++) {
                    BlockPos p = base.offset(dx, dy, dz);
                    FluidState fluid = server.getFluidState(p);
                    if (!fluid.is(FluidTags.LAVA)) continue;
                    server.setBlockAndUpdate(p, (fluid.isSource() ? Blocks.OBSIDIAN : Blocks.COBBLESTONE).defaultBlockState());
                    turned++;
                }
            }
        }
        if (turned > 0) {
            playSound(SoundEvents.LAVA_EXTINGUISH, 3.0F, 0.8F);
            server.sendParticles(ParticleTypes.LARGE_SMOKE, getX(), getY() + 1.0, getZ(), 60, 4.0, 1.0, 4.0, 0.05);
        }
    }

    private void familyTick() {
        if (grace > 0) grace--;
        if (tickCount % 100 == 0) GulhaTracker.get((ServerLevel) level()).update(this);
        if (grabbedTicks > 0 && --grabbedTicks == 0 && sunk > 0) {
            // Let go while half under the ground: he swims out and comes up somewhere else.
            sunk = 0;
            dive();
            burrowTimer = 100;
        }
        boolean deep = swimmingDeep();
        if (deep && !wasDeep && state != ST_SWIM) waterStay = 900 + random.nextInt(1200);
        wasDeep = deep;
        if (waterStay > 0) waterStay--;
        if (fleeTicks > 0) fleeTicks--;
        if (lavaCooldown > 0) lavaCooldown--;
        if (revenge != null && tickCount % 40 == 0) revengeTarget();
        if (tamed()) {
            if (--tameLeft <= 0) release();
            else if (tickCount % 20 == 0) entityData.set(TAME_SYNC, tameLeft);
            if (tickCount % 4 == 0) eatTreats(true);
        } else if (baby) {
            if (tickCount % 10 == 0) foodAround = findFood(30) != null;
            if (tickCount % 4 == 0) eatTreats(false);
            if (foodMemory > 0 && --foodMemory == 0) foodMask = 0;
            // The baby is delicate: at a quarter of its life it runs away.
            if (fleeTicks == 0 && getHealth() < getMaxHealth() * 0.25F && !leaping && action() != HOLD) startFlee();
        }
        if (!baby && lavaCooldown == 0 && action() == NONE && tickCount % 10 == 0 && lavaNear()) {
            lavaSlap = true;
            lavaCooldown = 100;
            act(TAIL);
        }
        if (lavaSlap && action() == TAIL && actionTicks == 13) quench();
    }

    private void followOwner() {
        Player owner = level().getPlayerByUUID(ownerId());
        if (owner == null) {
            driveSpeed = 0;
            return;
        }
        double dx = owner.getX() - getX(), dz = owner.getZ() - getZ();
        double d = Math.sqrt(dx * dx + dz * dz);
        if (d > 70) {
            teleportTo(owner.getX() - 2, owner.getY(), owner.getZ());
            return;
        }
        driveYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
        driveSpeed = d > 30 ? 0.3 : d > 14 ? 0.22 : d > 7 ? 0.1 : 0;
    }

    /** The mother learns that the baby is dead and who did it. */
    void avenge(UUID killer, Vec3 where) {
        revenge = killer;
        if (killer == null) setLastSeen(where);
        act(SCREECH);
        playSound(GulhaMod.ROAR.get(), 4.0F, 0.7F);
    }

    /** The one she wants: null once he is dead or the revenge is done. */
    public LivingEntity revengeTarget() {
        if (revenge == null || level().isClientSide) return null;
        Entity e = ((ServerLevel) level()).getEntity(revenge);
        if (e instanceof LivingEntity living) {
            if (living.isAlive()) return living;
            revenge = null;
        }
        return null;
    }

    /** Called when something he hurt last dies: if it was the one he was avenging, the revenge is over. */
    @Override
    public void awardKillScore(Entity victim, int score, DamageSource source) {
        if (revenge != null && revenge.equals(victim.getUUID())) {
            revenge = null;
            playSound(GulhaMod.ROAR.get(), 4.0F, 0.7F);
        }
        super.awardKillScore(victim, score, source);
    }

    @Override
    public void die(DamageSource source) {
        super.die(source);
        if (!level().isClientSide && baby) Family.babyDied((ServerLevel) level(), this, source.getEntity());
    }

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (baby && tamed() && player.getUUID().equals(ownerId())) {
            ItemStack held = player.getItemInHand(hand);
            if (!saddled() && held.is(Items.SADDLE)) {
                if (!level().isClientSide) {
                    entityData.set(SADDLED, true);
                    if (!player.getAbilities().instabuild) held.shrink(1);
                    playSound(SoundEvents.HORSE_SADDLE, 1.0F, 1.0F);
                }
                return InteractionResult.sidedSuccess(level().isClientSide);
            }
            if (saddled() && !isVehicle() && !player.isSecondaryUseActive()) {
                if (!level().isClientSide) player.startRiding(this);
                return InteractionResult.sidedSuccess(level().isClientSide);
            }
        }
        return super.mobInteract(player, hand);
    }

    /** The owner steers it like a horse. In the water it swims on the surface with him on its back. */
    private void ridden(LivingEntity rider, Vec3 input) {
        setYRot(rider.getYRot());
        yRotO = getYRot();
        setXRot(rider.getXRot() * 0.5F);
        yBodyRot = getYRot();
        yHeadRot = yBodyRot;
        float strafe = rider.xxa * 0.5F, forward = rider.zza;
        if (forward <= 0) forward *= 0.25F;
        if (swimmingDeep()) {
            double surface = waterSurface();
            double speed = 0.3 * Mth.clamp(forward, -0.3F, 1.0F);
            float angle = getYRot() * Mth.DEG_TO_RAD;
            double vy = Mth.clamp((surface - 4.0 * sz() - getY()) * 0.15, -0.3, 0.3);
            Vec3 step = new Vec3(-Mth.sin(angle) * speed, vy, Mth.cos(angle) * speed);
            move(MoverType.SELF, step);
            setDeltaMovement(step);
            calculateEntityAnimation(false);
            return;
        }
        setSpeed((float) getAttributeValue(Attributes.MOVEMENT_SPEED) * 1.2F);
        super.travel(new Vec3(strafe, input.y, forward));
    }

    /** The tentacles hold him: he cannot move, and sinks slowly into the ground. */
    void grab() {
        grabbedTicks = 6;
    }

    /** Dragged to the lost world: the GULHA disappears, to be called again with the flute. */
    private void banish() {
        if (level() instanceof ServerLevel server) {
            server.sendParticles(ParticleTypes.LARGE_SMOKE, getX(), getY() + 2, getZ(), 80, 3.0, 2.0, 3.0, 0.05);
            playSound(GulhaMod.DIG.get(), 4.0F, 0.5F);
        }
        discard();
    }

    @Override
    public void remove(Entity.RemovalReason reason) {
        if (reason.shouldDestroy() && level() instanceof ServerLevel server) GulhaTracker.get(server).remove(getUUID());
        super.remove(reason);
    }

    /** Deep enough to swim: there is water at chest height. */
    public boolean swimmingDeep() {
        return level().getFluidState(BlockPos.containing(getX(), getY() + 3.0 * sz(), getZ())).is(FluidTags.WATER);
    }

    private double waterSurface() {
        BlockPos.MutableBlockPos pos = BlockPos.containing(getX(), getY() + 3.0 * sz(), getZ()).mutable();
        for (int i = 0; i < 60 && level().getFluidState(pos).is(FluidTags.WATER); i++) pos.move(0, 1, 0);
        return pos.getY();
    }

    boolean canBurrow() {
        if (tamed()) return false;
        BlockState under = level().getBlockState(getOnPos());
        return onGround() && !swimmingDeep() && (Resist.terrain(under) || under.is(BlockTags.DIRT) || under.is(Blocks.GRASS_BLOCK)
                || under.is(BlockTags.SAND) || under.is(BlockTags.BASE_STONE_OVERWORLD));
    }


    private LivingEntity nearestAnimal() {
        LivingEntity best = null;
        for (LivingEntity e : level().getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(100, 12, 100),
                x -> x != this && x.isAlive() && !(x instanceof Gulha) && !(x instanceof Player)
                        && x.getY() - getY() > -7 && x.getY() - getY() < 12)) {
            if (best == null || distanceToSqr(e) < distanceToSqr(best)) best = e;
        }
        return best;
    }

    /** One clock, always running: when a part of the day ends, the next one begins. */
    private void brainTick() {
        if (tamed()) {
            state = ST_WALK;
            stateTime = 200;
            return;
        }
        if (--stateTime > 0) return;
        int a = action();
        // Not in the middle of a bite, a throw or a leap.
        if (leaping || a == HOLD || a == BITE || a == LEAP || a == LAND || a == EAT) {
            stateTime = 20;
            return;
        }
        if (state == ST_EAT) {
            state = ST_WALK;
            stateTime = 2400 + random.nextInt(2400);
            beatTime = 0;
            burrowTimer = 40;
        } else if (state == ST_WALK) {
            state = ST_SWIM;
            stateTime = 2400 + random.nextInt(2400);
            beatTime = 0;
        } else {
            state = ST_EAT;
            stateTime = 3600 + random.nextInt(1200);
            meal = 3 + random.nextInt(5);
            burrowTimer = 600;
        }
    }

    /** What he does when nothing is hunting him, according to the part of his day. */
    private void wander() {
        if (!burrowed() && isFleeing()) {
            // Runs away from whatever hurt it.
            LivingEntity enemy = getLastHurtByMob();
            if (enemy != null) driveYaw = (float) (Math.toDegrees(Math.atan2(enemy.getZ() - getZ(), enemy.getX() - getX())) - 90) + 180;
            driveSpeed = 0.4;
            beatTime = 10;
            return;
        }
        if (tamed()) {
            followOwner();
            return;
        }
        if (baby && !burrowed()) {
            // The treats thrown to it: it walks over to eat them.
            ItemEntity treat = findFood(24);
            if (treat != null) {
                driveYaw = (float) (Math.toDegrees(Math.atan2(treat.getZ() - getZ(), treat.getX() - getX())) - 90);
                driveSpeed = 0.2;
                beatTime = 10;
                return;
            }
        }
        // Called by the flute: walks towards the player, then goes for him.
        if (callPlayer != null) {
            Player caller = level().getPlayerByUUID(callPlayer);
            if (caller == null) {
                callPlayer = null;
            } else {
                double dx = caller.getX() - getX(), dz = caller.getZ() - getZ();
                if (dx * dx + dz * dz < 35 * 35) {
                    callPlayer = null;
                    setTarget(caller);
                    return;
                }
                driveYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
                driveSpeed = 0.18;
                beatTime = 10;
                return;
            }
        }
        // Goes back to the last place where he noticed an intruder, and sniffs around there.
        if (lastSeen != null && !burrowed() && --searchTicks > 0) {
            double dx = lastSeen.x - getX(), dz = lastSeen.z - getZ();
            if (dx * dx + dz * dz < 100 || stuckTime > 30) {
                lastSeen = null;
                act(SEARCH);
                driveSpeed = 0;
                beatTime = 100;
                return;
            }
            driveYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
            driveSpeed = 0.18;
            beatTime = 10;
            return;
        }
        lastSeen = null;
        if (burrowed()) {
            // Underground, a hungry GULHA looks for prey to come up under.
            if (hungry() && tickCount % 20 == 0) {
                LivingEntity prey = nearestAnimal();
                if (prey != null) setTarget(prey);
            }
            if ((state == ST_WALK || state == ST_EAT) && --burrowTimer <= 0) surface(false);
            return;
        }
        if (state == ST_SWIM && !swimmingDeep()) {
            // Time to swim: down into the ground, or to the nearest water.
            if (canBurrow()) {
                dive();
                return;
            }
            Float water = findWater();
            if (water != null) {
                driveYaw = water;
                driveSpeed = 0.22;
                return;
            }
            state = ST_EAT;
            stateTime = 3600;
            meal = 3 + random.nextInt(5);
        }
        driveYaw += landRate;
        if (--beatTime > 0) return;
        landRate = 0;
        nextBeat();
    }

    /** A short piece of behaviour: never two stops in a row, so he is always on the move. */
    private void nextBeat() {
        if (sonarNext) {
            sonarNext = false;
            standingBeat = false;
            sonar();
            return;
        }
        boolean wasStill = standingBeat;
        standingBeat = false;
        if (state == ST_EAT) {
            // Looking for food: long purposeful walks, and now and then he goes under to hunt from below.
            if (canBurrow() && random.nextInt(100) < 15) {
                dive();
                beatTime = 60;
                return;
            }
            if (wasStill || random.nextInt(100) < 75) relocate();
            else still();
            return;
        }
        if (!wasStill && random.nextInt(100) < 40) still();
        else move();
    }

    private void relocate() {
        driveSpeed = 0.2;
        driveYaw = getYRot() + random.nextInt(141) - 70;
        landRate = 0;
        beatTime = 300 + random.nextInt(300);
    }

    private void still() {
        standingBeat = true;
        driveSpeed = 0;
        landRate = 0;
        int r = random.nextInt(100);
        if (r < 35) {
            // Head to both sides, low, then high, like an animal that has lost a scent.
            act(SEARCH);
            beatTime = 100;
        } else if (r < 65) {
            // Sniffs the air; when it is over he picks a new heading with what he found.
            act(SNIFF);
            playSound(GulhaMod.SNIFF.get(), 2.0F, 1.0F);
            beatTime = 60;
            sonarNext = true;
        } else if (r < 85) {
            // Marks his territory with a roar that lasts as long as the sound.
            act(ROAR);
            playSound(GulhaMod.ROAR.get(), 3.5F, 0.9F);
            beatTime = ROAR_TICKS + 5;
        } else {
            beatTime = 50;
        }
    }

    private void move() {
        int r = random.nextInt(100);
        landRate = 0;
        if (r < 24) {
            driveSpeed = 0.12 + random.nextDouble() * 0.08;
            driveYaw = getYRot() + random.nextInt(61) - 30;
            beatTime = 80 + random.nextInt(100);
        } else if (r < 46) {
            // A wide arc, curving to one side.
            driveSpeed = 0.14 + random.nextDouble() * 0.06;
            landRate = (random.nextBoolean() ? 1 : -1) * (0.6F + random.nextFloat() * 0.9F);
            beatTime = 90 + random.nextInt(120);
        } else if (r < 58) {
            // Turns back the way he came, or crosses to the other side.
            driveSpeed = 0.16;
            driveYaw = getYRot() + (random.nextBoolean() ? 1 : -1) * (110 + random.nextInt(70));
            beatTime = 120 + random.nextInt(120);
        } else if (r < 72) {
            // Creeps along, low and watching.
            act(STALK);
            driveSpeed = 0.06;
            driveYaw = getYRot() + random.nextInt(61) - 30;
            beatTime = 100;
        } else if (r < 90) {
            relocate();
        } else {
            Float water = findWater();
            if (water != null) {
                driveYaw = water;
                driveSpeed = 0.2;
                beatTime = 300;
            } else {
                relocate();
            }
        }
    }

    /** After sniffing the air: he heads for what he sensed (the player, hostile mobs, or prey if hungry), or somewhere new. */
    private void sonar() {
        LivingEntity best = null;
        double bestD = Double.MAX_VALUE;
        for (LivingEntity e : level().getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(80, 20, 80),
                x -> x != this && x.isAlive() && !(x instanceof Gulha) && x.canBeSeenAsEnemy())) {
            double d = distanceToSqr(e);
            boolean interesting = e instanceof Player ? d < 80 * 80 : e instanceof Enemy ? d < 60 * 60 : hungry();
            if (interesting && d < bestD) {
                best = e;
                bestD = d;
            }
        }
        driveSpeed = 0.2;
        landRate = 0;
        beatTime = 300 + random.nextInt(200);
        if (best != null) driveYaw = (float) (Math.toDegrees(Math.atan2(best.getZ() - getZ(), best.getX() - getX())) - 90);
        else driveYaw = getYRot() + (random.nextBoolean() ? 1 : -1) * (60 + random.nextInt(110));
    }

    /** Direction to the nearest bank, or null. */
    private Float findLand() {
        for (int r = 10; r <= 40; r += 10) {
            for (int k = 0; k < 8; k++) {
                double angle = k * Math.PI / 4;
                int x = Mth.floor(getX() + Math.cos(angle) * r), z = Mth.floor(getZ() + Math.sin(angle) * r);
                int y = level().getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
                if (!level().getFluidState(new BlockPos(x, y, z)).is(FluidTags.WATER) && !level().getBlockState(new BlockPos(x, y, z)).isAir()) {
                    return (float) (Math.toDegrees(Math.atan2(z - getZ(), x - getX())) - 90);
                }
            }
        }
        return null;
    }

    /** Direction to nearby open water, or null. */
    private Float findWater() {
        for (int r = 10; r <= 40; r += 10) {
            for (int k = 0; k < 8; k++) {
                double angle = k * Math.PI / 4;
                int x = Mth.floor(getX() + Math.cos(angle) * r), z = Mth.floor(getZ() + Math.sin(angle) * r);
                int y = level().getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
                if (level().getFluidState(new BlockPos(x, y, z)).is(FluidTags.WATER)) {
                    return (float) (Math.toDegrees(Math.atan2(z - getZ(), x - getX())) - 90);
                }
            }
        }
        return null;
    }

    /** Sinks into the ground, leaving only the back fins above it. */
    void dive() {
        entityData.set(BURROW, true);
        noPhysics = true;
        setNoGravity(true);
        playSound(GulhaMod.DIG.get(), 2.0F, 0.9F);
        ambushTimer = 0;
    }

    /** Bursts out of the ground or the water. {@code attack}: higher jump, towards the prey. */
    void surface(boolean attack) {
        LivingEntity target = getTarget();
        double vy = (attack ? 1.6 : 1.3) * Math.sqrt(sz());
        double hx = 0, hz = 0;
        if (attack && target != null) {
            double dx = target.getX() - getX(), dz = target.getZ() - getZ();
            double dist = Math.sqrt(dx * dx + dz * dz);
            double speed = Math.min(0.25, Math.max(0, dist - 2.5) / 30.0);
            if (dist > 0.01) {
                hx = dx / dist * speed;
                hz = dz / dist * speed;
                setYRot((float) (Math.toDegrees(Math.atan2(dz, dx)) - 90));
                yBodyRot = getYRot();
            }
        }
        boolean inCave = attack && target != null && target.getY() < level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                Mth.floor(target.getX()), Mth.floor(target.getZ())) - 5;
        emergeTop = inCave ? getY() + 1.0 : groundTop();
        boolean water = level().getFluidState(BlockPos.containing(getX(), emergeTop - 1, getZ())).is(FluidTags.WATER);
        leapAttack = attack;
        leapTicks = 0;
        smashAbove();
        entityData.set(BURROW, false);
        leaping = true;
        leapVy = vy;
        leapX = hx;
        leapZ = hz;
        noPhysics = true;
        setNoGravity(true);
        act(LEAP);
        playSound(water ? GulhaMod.EMERGE_WATER.get() : GulhaMod.EMERGE.get(), 4.0F, 1.0F);
        burst(attack ? 160 : 90);
    }

    /** Coming up through a building he takes the wooden parts with him. */
    private void smashAbove() {
        int budget = 120;
        for (int up = 0; up <= 11 && budget > 0; up++) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    BlockPos pos = BlockPos.containing(getX() + dx, getY() + up + 0.1, getZ() + dz);
                    BlockState s = level().getBlockState(pos);
                    if (s.isAir() || !s.getFluidState().isEmpty() || Resist.terrain(s) || s.hasBlockEntity()) continue;
                    if (Resist.hits(s, level(), pos) != 1) continue;
                    level().destroyBlock(pos, true, this);
                    budget--;
                }
            }
        }
    }

    private void burst(int amount) {
        if (!(level() instanceof ServerLevel server)) return;
        double top = emergeTop;
        if (swimmingDeep()) {
            server.sendParticles(ParticleTypes.SPLASH, getX(), top + 0.2, getZ(), amount * 2, 3.0, 0.4, 3.0, 0.6);
            server.sendParticles(ParticleTypes.BUBBLE_POP, getX(), top + 0.2, getZ(), amount, 3.0, 0.4, 3.0, 0.3);
        } else {
            BlockState ground = server.getBlockState(BlockPos.containing(getX(), top - 1, getZ()));
            if (!ground.isAir()) {
                server.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, ground), getX(), top + 0.3, getZ(), amount * 2, 2.5, 0.5, 2.5, 0.5);
            }
            server.sendParticles(ParticleTypes.POOF, getX(), top + 0.3, getZ(), amount / 2, 2.5, 0.5, 2.5, 0.2);
        }
    }

    /** Warning of the attack: earth or water boils for a couple of seconds where he will come out. */
    private boolean ambushStep(LivingEntity target, boolean water) {
        double dx = target.getX() - getX(), dz = target.getZ() - getZ();
        double flat = Math.sqrt(dx * dx + dz * dz);
        if (flat > 30 || (water && target.isInWater())) {
            ambushTimer = 0;
            ambushReady = false;
            return false;
        }
        ServerLevel server = (ServerLevel) level();
        if (ambushTimer == 0 && !ambushReady) ambushTimer = 55;
        if (ambushTimer > 0 && --ambushTimer == 0) ambushReady = true;
        // The earth jumps in the middle and less around it, on the spot where he is heading.
        double tx = target.getX(), tz = target.getZ();
        BlockState ground = server.getBlockState(BlockPos.containing(tx, target.getY() - 0.5, tz));
        for (int ox = -1; ox <= 1; ox++) {
            for (int oz = -1; oz <= 1; oz++) {
                int amount = ox == 0 && oz == 0 ? 6 : 2;
                if (water) server.sendParticles(ParticleTypes.SPLASH, tx + ox * 2, target.getY() + 0.9, tz + oz * 2, amount * 2, 0.4, 0.1, 0.4, 0.15);
                else if (!ground.isAir()) server.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, ground),
                        tx + ox * 2, target.getY() + 0.2, tz + oz * 2, amount, 0.5, 0.1, 0.5, 0.3);
            }
        }
        if (ambushTimer % 20 == 0) {
            if (water) playSound(SoundEvents.GENERIC_SPLASH, 2.0F, 0.7F);
            else playSound(GulhaMod.DIG.get(), 2.0F, 0.8F);
        }
        // After the warning he speeds up until he is right under the prey, and only then bursts out.
        if (ambushReady && flat <= 2.6 && getY() <= target.getY() + 1.0) {
            ambushReady = false;
            surface(true);
            return true;
        }
        return false;
    }

    private double groundTop() {
        return level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth.floor(getX()), Mth.floor(getZ()));
    }

    /** Underground he swims like a shark in the sea, only the fin shows. In caves he tunnels to the prey. */
    private void burrowTravel() {
        LivingEntity target = getTarget();
        noPhysics = true;
        ServerLevel server = (ServerLevel) level();
        double top = groundTop();
        boolean wet = level().getFluidState(BlockPos.containing(getX(), top - 1, getZ())).is(FluidTags.WATER);
        if (wet && level().noCollision(this)) {
            // The ground above has become a lake and he is out of the rock: he just swims.
            entityData.set(BURROW, false);
            noPhysics = false;
            setNoGravity(false);
            return;
        }
        double speed = 0.22;
        float wanted;
        double wantedY = top - 7.9 * sz();
        if (target == null) {
            cruise();
            wanted = getYRot();
        } else {
            wanted = (float) (Math.toDegrees(Math.atan2(target.getZ() - getZ(), target.getX() - getX())) - 90);
            speed = 0.5;
            double targetTop = level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth.floor(target.getX()), Mth.floor(target.getZ()));
            // The prey is in a cave far below the surface: he goes down to its level, through the rock.
            if (target.getY() < targetTop - 5) wantedY = Math.max(level().getMinBuildHeight() + 2, target.getY() - 1.0);
            if (ambushStep(target, false)) return;
            if (ambushTimer > 0) speed = 0.15;
            else if (ambushReady) speed = 0.45;
        }
        float yaw = Mth.approachDegrees(getYRot(), wanted, 6);
        setYRot(yaw);
        yBodyRot = yaw;
        setYHeadRot(yaw);
        float angle = yaw * Mth.DEG_TO_RAD;
        double vy = Mth.clamp((wantedY - getY()) * 0.15, -0.5, 0.5);
        Vec3 step = new Vec3(-Mth.sin(angle) * speed, vy, Mth.cos(angle) * speed);
        move(MoverType.SELF, step);
        setDeltaMovement(Vec3.ZERO);
        calculateEntityAnimation(false);
        if (tickCount % 2 == 0 && top - getY() < 14) {
            double fx = -Mth.sin(angle), fz = Mth.cos(angle);
            BlockState ground = server.getBlockState(BlockPos.containing(getX(), top - 1, getZ()));
            // A V of earth (or of water) thrown up on both sides of the fin, fading behind him.
            for (int k = 0; k < 5; k++) {
                double back = 1.0 + k * 1.2, side = 0.9 + k * 0.35;
                for (int s = -1; s <= 1; s += 2) {
                    double px = getX() + fx * (1.5 - back) + fz * side * s;
                    double pz = getZ() + fz * (1.5 - back) - fx * side * s;
                    if (wet) server.sendParticles(ParticleTypes.SPLASH, px, top + 0.1, pz, 2, 0.1, 0.05, 0.1, 0.02);
                    else if (!ground.isAir()) server.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, ground),
                            px, top + 0.4, pz, 3, 0.15, 0.2, 0.15, 0.12 - k * 0.02);
                }
            }
            if (!wet) server.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, getX() + fx * 1.5, top + 0.8, getZ() + fz * 1.5, 1, 0.3, 0.1, 0.3, 0.01);
        }
        if (tickCount % 50 == 0) {
            if (wet) playSound(SoundEvents.PLAYER_SWIM, 2.0F, 0.6F);
            else playSound(GulhaMod.DIG.get(), 2.0F, 0.9F);
        }
    }

    /** The jump out of the ground, and the fall. */
    private void leapTravel() {
        LivingEntity target = getTarget();
        if (++leapTicks > 100) {
            // Stuck in rock: he goes back to swimming through it and comes out somewhere else.
            leaping = false;
            noPhysics = true;
            act(NONE);
            dive();
            burrowTimer = 80;
            return;
        }
        double top = emergeTop;
        // Inside rock he passes through it; once his body is in the open (or a cave) he is solid again.
        noPhysics = leapVy > 0 && !level().noCollision(this);
        if (target != null && leapVy < 0.3) {
            leapX += Mth.clamp((target.getX() - getX()) * 0.004, -0.02, 0.02);
            leapZ += Mth.clamp((target.getZ() - getZ()) * 0.004, -0.02, 0.02);
        }
        leapVy = (leapVy - 0.08) * 0.98;
        move(MoverType.SELF, new Vec3(leapX, leapVy, leapZ));
        setDeltaMovement(leapX, leapVy, leapZ);
        if (leapVy < 0 && !noPhysics && (onGround() || swimmingDeep() && getY() <= top - 5)) land();
        if (tickCount % 20 == 0 && swimmingDeep()) burst(20);
    }

    private void land() {
        leaping = false;
        noPhysics = false;
        setNoGravity(false);
        setDeltaMovement(Vec3.ZERO);
        if (action() != HOLD) act(LAND);
        playSound(GulhaMod.STEP.get(), 2.0F, 0.5F);
        emergeTop = getY();
        burst(60);
        for (LivingEntity e : level().getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(7, 1, 7))) {
            if (e == this || !e.canBeSeenAsEnemy() || e == getVehicle()) continue;
            Vec3 away = new Vec3(e.getX() - getX(), 0, e.getZ() - getZ()).normalize().scale(1.2);
            e.hurt(damageSources().mobAttack(this), e instanceof net.minecraft.world.entity.player.Player ? 5.0F : 16.0F);
            e.setDeltaMovement(away.x, 0.6, away.z);
            e.hurtMarked = true;
        }
    }

    @Override public boolean isInWall() { return false; }

    /** Underground and in the water he does not swim in circles: straight runs, arcs, sharp turns, S curves. */
    private void cruise() {
        if (--cruiseTime <= 0) {
            int pick = random.nextInt(10);
            float side = random.nextBoolean() ? 1 : -1;
            if (pick < 3) {
                cruiseRate = 0;
                cruiseTime = 80 + random.nextInt(160);
            } else if (pick < 6) {
                cruiseRate = side * (0.5F + random.nextFloat() * 0.9F);
                cruiseTime = 50 + random.nextInt(90);
            } else if (pick < 8) {
                setYRot(getYRot() + side * (60 + random.nextInt(70)));
                cruiseRate = 0;
                cruiseTime = 60 + random.nextInt(100);
            } else {
                cruiseRate = -Math.signum(cruiseRate == 0 ? side : cruiseRate) * 0.6F;
                cruiseTime = 40 + random.nextInt(60);
            }
        }
        setYRot(getYRot() + cruiseRate);
        if (horizontalCollision) {
            setYRot(getYRot() + 90 + random.nextInt(90));
            cruiseRate = 0;
            cruiseTime = 60;
        }
        yBodyRot = getYRot();
    }

    /** Standing still he only moves his head: looks around, sniffs, raises and lowers it. */
    private void glance() {
        boolean idle = getTarget() == null && (action() == NONE || action() == STALK) && driveSpeed < 0.2 && !swimmingDeep() && !burrowed();
        if (idle && --lookTime <= 0) {
            lookTime = 40 + random.nextInt(90);
            headYaw = random.nextInt(101) - 50;
            entityData.set(AIM, random.nextFloat() * 1.1F - 0.5F);
        }
        if (!idle) {
            headYaw = 0;
            return;
        }
        float step = Mth.approachDegrees(Mth.wrapDegrees(getYHeadRot() - getYRot()), headYaw, 3.0F);
        setYHeadRot(getYRot() + step);
    }

    /** He steers himself: heavy turns, straight charges, no path finding. */
    @Override
    public void travel(Vec3 input) {
        if (grabbedTicks > 0) {
            noPhysics = true;
            setDeltaMovement(Vec3.ZERO);
            if (!level().isClientSide) {
                move(MoverType.SELF, new Vec3(0, -0.1, 0));
                if (++sunk > 80) banish();
            }
            return;
        }
        LivingEntity rider = getControllingPassenger();
        if (rider != null) {
            ridden(rider, input);
            return;
        }
        if (level().isClientSide || !isEffectiveAi()) {
            super.travel(input);
            return;
        }
        if (leaping) {
            leapTravel();
            return;
        }
        if (burrowed()) {
            if (getTarget() == null) wander();
            burrowTravel();
            return;
        }
        int current = action();
        if (getTarget() == null && (current == NONE || current == SCREECH || current == SNIFF || current == SEARCH || current == STALK || current == ROAR)) wander();
        if (getTarget() == null && current == NONE && swimmingDeep() && callPlayer == null) {
            // Cruises in wide arcs, crossing and circling as a shark does.
            Float bank = state == ST_SWIM || waterStay > 0 ? null : findLand();
            if (bank == null) {
                cruise();
                driveSpeed = 0.22;
                driveYaw = getYRot();
            } else {
                // The swim is over: he heads for the shore.
                driveSpeed = 0.25;
                driveYaw = bank;
            }
        }
        glance();
        boolean water = swimmingDeep();
        boolean busy = action() != NONE && action() != STALK;
        double speed = busy ? 0 : driveSpeed;
        // Swimming in water also counts as the long swim of his day.
        // A leaping lunge ignores everything else.
        if (lungeTicks > 0) speed = 0.8;
        float wanted = driveYaw;
        if (detourTime > 0) {
            detourTime--;
            wanted += 75 * detourSide;
        }
        float yaw = getYRot();
        if (speed > 0) {
            // The head turns first and the body follows.
            if (speed > 0.2) setYHeadRot(Mth.approachDegrees(getYHeadRot(), wanted, 10));
            yaw = Mth.approachDegrees(yaw, wanted, speed > 0.2 ? 7 : 2.5F);
            setYRot(yaw);
            yBodyRot = yaw;
        }
        // Turns on the spot first when the prey is off to one side, instead of circling it.
        boolean pivot = Math.abs(Mth.wrapDegrees(wanted - yaw)) > 70;
        float align = Math.max(0, Mth.cos(Mth.wrapDegrees(wanted - yaw) * Mth.DEG_TO_RAD));
        double forward = pivot ? 0 : speed * (0.25 + 0.75 * align * align);
        float angle = yaw * Mth.DEG_TO_RAD;
        double vy;
        if (water) {
            double surface = waterSurface();
            double depth = surface - 7.8 * sz();
            LivingEntity target = getTarget();
            if (target != null && target.isInWater()) depth = Math.min(depth, target.getY() - 5.0);
            if (target != null && ambushStep(target, true)) return;
            // Climbs the bank when he runs into it.
            vy = horizontalCollision && speed > 0 ? 0.4 : Mth.clamp((depth - getY()) * 0.08, -0.25, 0.25);
            if (tickCount % 2 == 0 && level() instanceof ServerLevel server) {
                // The back fin parts the water: a V-shaped wake that fades behind him.
                double wx = -Mth.sin(angle), wz = Mth.cos(angle);
                for (int k = 0; k < 6; k++) {
                    double back = 1.0 + k * 1.1, side = 0.8 + k * 0.4;
                    for (int s = -1; s <= 1; s += 2) {
                        server.sendParticles(ParticleTypes.SPLASH, getX() + wx * (1.5 - back) + wz * side * s, surface + 0.1,
                                getZ() + wz * (1.5 - back) - wx * side * s, 2, 0.1, 0.05, 0.1, 0.02);
                    }
                }
                server.sendParticles(ParticleTypes.FISHING, getX() + wx * 1.5, surface + 0.05, getZ() + wz * 1.5, 2, 0.4, 0, 0.4, 0);
            }
        } else if (onGround()) {
            vy = horizontalCollision && speed > 0 ? 0.75 : -0.08;
        } else {
            vy = (getDeltaMovement().y - 0.08) * 0.98;
        }
        Vec3 step = new Vec3(-Mth.sin(angle) * forward, vy, Mth.cos(angle) * forward);
        move(MoverType.SELF, step);
        setDeltaMovement(step);
        calculateEntityAnimation(false);
        double gone = (getX() - xo) * (getX() - xo) + (getZ() - zo) * (getZ() - zo);
        stuckTime = speed > 0 && !pivot && horizontalCollision && gone < 0.0002 ? stuckTime + 1 : 0;
        // Stuck in a hole or against a ledge: a big leap, then try another way round.
        if (stuckTime == 15 && onGround()) {
            setDeltaMovement(-Mth.sin(angle) * 0.5, 1.15, Mth.cos(angle) * 0.5);
        }
        if (stuckTime > 45) {
            stuckTime = 0;
            detourTime = 30;
            detourSide = -detourSide;
        }
    }

    /** Cracks left on blocks he has hit but not yet broken: {hits, needed, last hit tick}. */
    private final Map<BlockPos, int[]> cracks = new HashMap<>();

    /**
     * He goes through what people build. Each kind of block takes a number of blows
     * (see Resist); what he hits and cannot break yet stays cracked.
     */
    private void demolish() {
        float angle = getYRot() * Mth.DEG_TO_RAD;
        double fx = -Mth.sin(angle), fz = Mth.cos(angle);
        BlockState low = level().getBlockState(BlockPos.containing(getX() + fx * 3, getY() + 0.5, getZ() + fz * 3));
        // Climbs natural ground, but does not walk up onto buildings.
        setMaxUpStep((low.isAir() || Resist.terrain(low) ? 2.0F : 1.0F) * sz());
        boolean trapped = stuckTime >= 20;
        boolean ram = getTarget() != null && ramCooldown == 0;
        int toughLeft = 2, flying = 10, budget = 160;
        boolean rammed = false;
        int upMax = Math.max(4, Math.round(10 * sz())), aheadMax = Math.max(3, Math.round(7 * sz())), sideMax = Math.max(2, Math.round(3 * sz()));
        for (int up = 0; up <= upMax; up++) {
            for (int ahead = -1; ahead <= aheadMax; ahead++) {
                for (int side = -sideMax; side <= sideMax; side++) {
                    if (budget <= 0) break;
                    BlockPos pos = BlockPos.containing(getX() + fx * ahead - fz * side,
                            getY() + up + 0.1, getZ() + fz * ahead + fx * side);
                    BlockState state = level().getBlockState(pos);
                    if (state.isAir() || !state.getFluidState().isEmpty()) continue;
                    boolean leaves = state.is(BlockTags.LEAVES);
                    if (!leaves && state.getCollisionShape(level(), pos).isEmpty()) {
                        // Plants, sugar cane, bamboo, torches: trampled flat.
                        if (state.getDestroySpeed(level(), pos) == 0.0F && ahead >= 0 && ahead <= 4 && side >= -2 && side <= 2) {
                            level().destroyBlock(pos, false, this);
                            budget--;
                        }
                        continue;
                    }
                    int needed = Resist.hits(state, level(), pos);
                    if (needed < 0) continue;
                    boolean terrain = Resist.terrain(state);
                    // Ground he can walk over is left alone, unless it is a wall above step height or he is trapped.
                    if (terrain && !(trapped && up >= 1) && (up < 2 || level().getBlockState(pos.above(2)).isAir())) continue;
                    // Close to the ground only soft things are cleared on the way; hard blocks are rammed.
                    if (needed > 1) {
                        if (!ram || up < 1 || ahead < 2 || ahead > 6 || side < -2 || side > 2 || state.hasBlockEntity()) continue;
                        rammed = true;
                        int[] c = cracks.computeIfAbsent(pos.immutable(), k -> new int[]{0, needed, 0});
                        c[0]++;
                        c[2] = tickCount;
                        if (c[0] < needed || toughLeft <= 0) {
                            level().destroyBlockProgress(pos.hashCode(), pos, Math.min(9, c[0] * 9 / needed));
                            continue;
                        }
                        toughLeft--;
                        cracks.remove(pos);
                        level().destroyBlockProgress(pos.hashCode(), pos, -1);
                    }
                    budget--;
                    if (leaves) {
                        level().destroyBlock(pos, false, this);
                    } else if (state.is(BlockTags.LOGS)) {
                        // The whole trunk comes down, as items.
                        for (BlockPos log = pos; budget > -40 && level().getBlockState(log).is(BlockTags.LOGS); log = log.above()) {
                            level().destroyBlock(log, true, this);
                            budget--;
                        }
                    } else if ((terrain || needed > 1) && !state.hasBlockEntity() && flying > 0) {
                        flying--;
                        fling(pos, state, fx, fz);
                    } else {
                        // Wood, fences, glass, furniture...: they break and drop as items.
                        level().destroyBlock(pos, true, this);
                    }
                }
            }
        }
        if (rammed) {
            if (action() == NONE) act(HEADBUTT);
            ramCooldown = 30;
            playSound(GulhaMod.STEP.get(), 2.0F, 0.6F);
        }
    }

    /** Keeps the cracks on screen, and lets old ones heal. */
    private void crackTick() {
        for (java.util.Iterator<Map.Entry<BlockPos, int[]>> it = cracks.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<BlockPos, int[]> e = it.next();
            int[] c = e.getValue();
            if (tickCount - c[2] > 1200 || level().getBlockState(e.getKey()).isAir()) {
                level().destroyBlockProgress(e.getKey().hashCode(), e.getKey(), -1);
                it.remove();
            } else {
                level().destroyBlockProgress(e.getKey().hashCode(), e.getKey(), Math.min(9, c[0] * 9 / c[1]));
            }
        }
    }

    private void fling(BlockPos pos, BlockState state, double fx, double fz) {
        level().levelEvent(2001, pos, Block.getId(state));
        FallingBlockEntity block = FallingBlockEntity.fall(level(), pos, state);
        block.setDeltaMovement(fx * 0.35 + (random.nextDouble() - 0.5) * 0.3, 0.25 + random.nextDouble() * 0.3,
                fz * 0.35 + (random.nextDouble() - 0.5) * 0.3);
        block.hurtMarked = true;
    }

    /** Where the jaws are, for anything he holds. */
    public Vec3 mouth(double ahead, double up, double left) {
        float angle = getYRot() * Mth.DEG_TO_RAD;
        double fx = -Mth.sin(angle), fz = Mth.cos(angle);
        double k = sz();
        return new Vec3(getX() + fx * ahead * k + fz * left * k, getY() + up * k, getZ() + fz * ahead * k - fx * left * k);
    }

    @Override
    protected void positionRider(Entity rider, Entity.MoveFunction move) {
        if (action() != HOLD) {
            // A rider sits on the saddle, behind the big back fin.
            float yaw = getYRot() * Mth.DEG_TO_RAD;
            double scale = 1.85 * sz(), back = -1.53 * scale;
            double height = swimmingDeep() ? 2.4 : 2.95;
            move.accept(rider, getX() - Mth.sin(yaw) * back, getY() + height * scale, getZ() + Mth.cos(yaw) * back);
            return;
        }
        double[] p = Hold.mouth(kind(), actionTicks);
        Vec3 at = mouth(p[0], p[1], p[2]);
        move.accept(rider, at.x, at.y - rider.getBbHeight() * 0.5, at.z);
    }

    @Override
    public LivingEntity getControllingPassenger() {
        Entity first = getFirstPassenger();
        return action() != HOLD && saddled() && first instanceof Player p && p.getUUID().equals(ownerId()) ? p : null;
    }

    @Override public boolean shouldRiderSit() { return action() != HOLD; }

    void digest() {
        toxin = Math.min(5, toxin + 1);
        barTimer = 50;
        playSound(GulhaMod.DIGEST.get(), 2.0F, 1.0F);
        burpIn = 60;
    }

    private void burp() {
        playSound(GulhaMod.BURP.get(), 2.5F, 1.0F);
        Vec3 at = mouth(7, 6, 0);
        ((ServerLevel) level()).sendParticles(ParticleTypes.SNEEZE, at.x, at.y, at.z, 80, 1.0, 0.7, 1.0, 0.05);
    }

    private final java.util.List<double[]> zones = new java.util.ArrayList<>();
    private static final DustParticleOptions GREEN = new DustParticleOptions(new Vector3f(0.2F, 0.85F, 0.1F), 3.5F);

    /** Where the breath is aimed. */
    Vec3 breathGoal = Vec3.ZERO;

    private void addZone(double x, double z) {
        double top = level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth.floor(x), Mth.floor(z));
        if (zones.size() > 14) zones.remove(0);
        zones.add(new double[]{x, top, z, 500});
    }

    /** Poisoned ground: it kills mobs slowly and only sickens players. */
    private void zoneTick() {
        ServerLevel server = (ServerLevel) level();
        for (java.util.Iterator<double[]> it = zones.iterator(); it.hasNext(); ) {
            double[] z = it.next();
            if (--z[3] <= 0) {
                it.remove();
                continue;
            }
            if (tickCount % 2 == 0) server.sendParticles(GREEN, z[0], z[1] + 0.4, z[2], 10, 3.2, 0.25, 3.2, 0.0);
            if (tickCount % 10 != 0) continue;
            for (LivingEntity e : server.getEntitiesOfClass(LivingEntity.class,
                    new AABB(z[0] - 4.5, z[1] - 2, z[2] - 4.5, z[0] + 4.5, z[1] + 3, z[2] + 4.5))) {
                if (e == this) continue;
                if (e instanceof net.minecraft.world.entity.player.Player) {
                    e.addEffect(new MobEffectInstance(MobEffects.POISON, 60, 0), this);
                } else {
                    e.hurt(damageSources().magic(), 3.0F);
                    e.addEffect(new MobEffectInstance(MobEffects.POISON, 60, 1), this);
                }
            }
        }
    }

    /** One tick of the toxic breath: a thick green stream of spit arcing from his mouth to the ground. */
    void miasma() {
        ServerLevel server = (ServerLevel) level();
        Vec3 from = mouth(7.0, 5.5, 0);
        double dx = breathGoal.x - from.x, dz = breathGoal.z - from.z;
        double flat = Math.max(0.01, Math.sqrt(dx * dx + dz * dz));
        double range = Mth.clamp(flat, 10, 22);
        double ux = dx / flat, uz = dz / flat;
        double groundY = server.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth.floor(from.x + ux * range), Mth.floor(from.z + uz * range));
        double drop = groundY - from.y;
        entityData.set(BREATH_RANGE, (float) range);
        entityData.set(BREATH_DROP, (float) drop);
        double front = Math.min(range, actionTicks * 1.6);
        for (double s = Math.max(0, front - 12); s <= front; s += 0.6) {
            double u = s / range;
            double px = from.x + ux * s, py = from.y + drop * u * u, pz = from.z + uz * s;
            server.sendParticles(GREEN, px, py, pz, 1, 0.3, 0.3, 0.3, 0);
            if (random.nextInt(3) == 0) server.sendParticles(ParticleTypes.ITEM_SLIME, px, py, pz, 2, 0.3, 0.3, 0.3, 0.03);
        }
        if (front >= range * 0.9) {
            Vec3 end = new Vec3(from.x + ux * range, groundY, from.z + uz * range);
            server.sendParticles(GREEN, end.x, end.y + 0.5, end.z, 12, 1.6, 0.4, 1.6, 0);
            if (actionTicks % 8 == 0) addZone(end.x, end.z);
        }
        if (actionTicks % 10 != 0) return;
        for (LivingEntity e : server.getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(26))) {
            if (e == this) continue;
            for (double s = 0; s <= front; s += 1.5) {
                double u = s / range;
                double px = from.x + ux * s, py = from.y + drop * u * u, pz = from.z + uz * s;
                if (e.getBoundingBox().inflate(2.0).contains(px, py, pz)) {
                    e.addEffect(new MobEffectInstance(MobEffects.POISON, 160, 1), this);
                    e.addEffect(new MobEffectInstance(MobEffects.CONFUSION, 160, 0), this);
                    break;
                }
            }
        }
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        // 1024 real points stand for 10,000: every blow counts for a tenth of its value.
        boolean hit = super.hurt(source, baby ? amount : amount * (1024.0F / 10000.0F));
        if (hit && !level().isClientSide && source.getEntity() instanceof LivingEntity attacker
                && attacker != this && attacker.canBeSeenAsEnemy() && !isFleeing()
                && !attacker.getUUID().equals(ownerId())
                && (getTarget() == null || distanceToSqr(attacker) < distanceToSqr(getTarget()))) {
            setTarget(attacker);
        }
        return hit;
    }

    @Override
    public boolean canBeAffected(MobEffectInstance effect) {
        return effect.getEffect() != MobEffects.POISON && super.canBeAffected(effect);
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("Toxin", toxin);
        if (revenge != null) tag.putUUID("Revenge", revenge);
        if (tamed()) tag.putUUID("Owner", ownerId());
        tag.putInt("TameLeft", tameLeft);
        tag.putBoolean("Saddled", saddled());
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        toxin = tag.getInt("Toxin");
        if (tag.hasUUID("Revenge")) revenge = tag.getUUID("Revenge");
        if (tag.hasUUID("Owner")) entityData.set(OWNER, Optional.of(tag.getUUID("Owner")));
        tameLeft = tag.getInt("TameLeft");
        entityData.set(TAME_SYNC, tameLeft);
        entityData.set(SADDLED, tag.getBoolean("Saddled"));
    }

    @Override
    public void startSeenByPlayer(ServerPlayer player) {
        super.startSeenByPlayer(player);
        breathBar.addPlayer(player);
    }

    @Override
    public void stopSeenByPlayer(ServerPlayer player) {
        super.stopSeenByPlayer(player);
        breathBar.removePlayer(player);
    }

    @Override public boolean causeFallDamage(float distance, float factor, DamageSource source) { return false; }
    @Override public boolean canBreatheUnderwater() { return true; }
    @Override public boolean isPushedByFluid() { return false; }
    // No body pushing, so players and mobs can walk under it. It can still be hit.
    @Override public boolean isPushable() { return false; }
    @Override protected void doPush(Entity other) { }
    private int lastHurtSound = -100;

    /** One cry every few seconds, so continuous damage is not a constant howl. */
    @Override
    protected void playHurtSound(DamageSource source) {
        if (tickCount - lastHurtSound < 70) return;
        lastHurtSound = tickCount;
        playSound(GulhaMod.HURT.get(), 1.0F, getVoicePitch());
    }

    /** Sweep of the tail: whatever is behind him, or right at his feet, flies and is left dizzy. */
    void tailSweep() {
        playSound(GulhaMod.SWEEP.get(), 3.0F, 1.0F);
        float angle = getYRot() * Mth.DEG_TO_RAD;
        double bx = Mth.sin(angle), bz = -Mth.cos(angle);
        for (LivingEntity e : level().getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(11, 2, 11))) {
            if (e == this || !e.canBeSeenAsEnemy() || e == getVehicle()) continue;
            double dx = e.getX() - getX(), dz = e.getZ() - getZ();
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist < 0.01 || dist > 11 + e.getBbWidth()) continue;
            // The tail reaches the whole half behind him; close in, all around.
            if (dist > 5 && (dx * bx + dz * bz) / dist < 0.1) continue;
            Vec3 away = new Vec3(dx, 0, dz).normalize().scale(2.0);
            e.hurt(damageSources().mobAttack(this), e instanceof net.minecraft.world.entity.player.Player ? 7.0F : 30.0F);
            e.setDeltaMovement(away.x, 0.9, away.z);
            e.hurtMarked = true;
            e.addEffect(new MobEffectInstance(MobEffects.CONFUSION, 140, 0), this);
            e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 50, 2), this);
        }
    }

    @Override protected void playStepSound(BlockPos pos, BlockState state) { }
    @Override protected SoundEvent getAmbientSound() { return random.nextBoolean() ? GulhaMod.BREATH.get() : GulhaMod.GROWL.get(); }
    @Override public int getAmbientSoundInterval() { return 400; }
    @Override protected SoundEvent getHurtSound(DamageSource source) { return GulhaMod.HURT.get(); }
    @Override protected SoundEvent getDeathSound() { return GulhaMod.ROAR.get(); }
    @Override protected float getSoundVolume() { return 1.6F; }
    @Override public boolean removeWhenFarAway(double distance) { return false; }
    @Override public AABB getBoundingBoxForCulling() { return getBoundingBox().inflate(action() == BREATH ? 28.0 : 12.0); }
}
