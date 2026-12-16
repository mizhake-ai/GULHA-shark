package com.gulha.client;

import com.gulha.Gulha;
import com.gulha.GulhaMod;
import com.gulha.Hold;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3f;

/** Draws whatever he holds exactly between his teeth, then slides it down the throat. */
@Mod.EventBusSubscriber(modid = GulhaMod.ID, value = Dist.CLIENT)
public class HeldPrey {
    @SubscribeEvent
    public static void place(RenderLivingEvent.Pre<?, ?> event) {
        LivingEntity prey = event.getEntity();
        MobEffectInstance stun = prey.getEffect(MobEffects.MOVEMENT_SLOWDOWN);
        Long lying = Gulha.LYING.get(prey.getId());
        boolean flat = lying != null && prey.level().getGameTime() - lying < 10;
        if (prey.getVehicle() == null && ((stun != null && stun.getAmplifier() >= 6) || flat)) {
            boolean humanoid = prey instanceof net.minecraft.world.entity.player.Player
                    || prey instanceof net.minecraft.world.entity.monster.Zombie
                    || prey instanceof net.minecraft.world.entity.monster.AbstractSkeleton
                    || prey instanceof net.minecraft.world.entity.npc.AbstractVillager
                    || prey instanceof net.minecraft.world.entity.monster.AbstractIllager;
            event.getPoseStack().translate(0, humanoid ? 0.3F : prey.getBbWidth() * 0.5F, 0);
            event.getPoseStack().mulPose(humanoid ? Axis.XP.rotationDegrees(-90.0F) : Axis.ZP.rotationDegrees(90.0F));
            return;
        }
        if (!(prey.getVehicle() instanceof Gulha g) || g.action() != Gulha.HOLD) return;
        float partial = event.getPartialTick();
        Vector3f[] jaws = GulhaRenderer.JAWS.get(g.getId());
        if (jaws == null) return;
        float time = g.actionTicks + partial;
        int kind = g.kind();
        Vector3f at = new Vector3f(jaws[0]);
        // Thrown up in the air before falling back into the mouth.
        if (kind == Hold.TOSS && time > 36 && time < 60) {
            at.y += 6.0F * Mth.sin((time - 36) / 24.0F * Mth.PI);
        }
        float swallow = kind != Hold.SLAM && kind < Hold.SPIT_SIDE ? Mth.clamp((time - (Hold.length(kind) - 12)) / 12.0F, 0, 1) : 0;
        at.lerp(jaws[1], swallow);
        Vec3 wanted = g.getPosition(partial).add(at.x, at.y - prey.getBbHeight() * 0.5, at.z);
        Vec3 now = prey.getPosition(partial);
        PoseStack stack = event.getPoseStack();
        stack.translate(wanted.x - now.x, wanted.y - now.y, wanted.z - now.z);
        if (swallow > 0) {
            float size = 1.0F - 0.6F * swallow;
            float middle = prey.getBbHeight() * 0.5F;
            stack.translate(0, middle, 0);
            stack.scale(size, size, size);
            stack.translate(0, -middle, 0);
        }
    }
}
