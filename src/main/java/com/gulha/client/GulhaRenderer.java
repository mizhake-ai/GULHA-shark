package com.gulha.client;

import com.gulha.Gulha;
import com.gulha.GulhaMod;
import com.gulha.Hold;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import java.util.Map;
import java.util.HashMap;
import org.joml.Vector3f;

public class GulhaRenderer extends EntityRenderer<Gulha> {
    /** Mouth and throat of each GULHA, relative to its position, as last drawn. */
    static final Map<Integer, Vector3f[]> JAWS = new HashMap<>();
    private static final ResourceLocation TEXTURE = new ResourceLocation(GulhaMod.ID, "textures/entity/gulha.png");
    private static final ResourceLocation BABY_TEXTURE = new ResourceLocation(GulhaMod.ID, "textures/entity/gulha_baby.png");
    /** About 18 blocks long and 8.5 tall. */
    private static final ResourceLocation SALIVA = new ResourceLocation(GulhaMod.ID, "textures/entity/saliva.png");
    private static final ResourceLocation ACID = new ResourceLocation(GulhaMod.ID, "textures/entity/acid.png");
    private static final ResourceLocation EYES = new ResourceLocation(GulhaMod.ID, "textures/entity/eyes.png");

    public GulhaRenderer(EntityRendererProvider.Context context) {
        super(context);
        shadowRadius = 3.8F;
    }

    @Override
    public void render(Gulha e, float yaw, float partial, PoseStack stack, MultiBufferSource buffers, int light) {
        Mesh mesh = Mesh.get();
        final float scale = 1.85F * e.sz();
        shadowRadius = 3.8F * e.sz();
        if (e.burrowed()) {
            light = LevelRenderer.getLightColor(e.level(), BlockPos.containing(e.getX(), e.getY() + 7.5, e.getZ()));
        }
        float walk = 0;
        float idlePhase = (e.tickCount + partial) / 20.0F / mesh.duration[Mesh.IDLE];
        float walkPhase = Mth.lerp(partial, e.gaitO, e.gait);
        float time = e.actionTicks + partial;
        float moving = Mth.lerp(partial, e.smoothMoveO, e.smoothMove);
        walk = Mth.clamp(moving * 14.0F, 0, 1);
        float speed = Mth.clamp(moving * 3.6F, 0, 1);
        float run = Mth.clamp((moving - 0.13F) / 0.12F, 0, 1);
        Mesh.Motion m = new Mesh.Motion();
        m.armAmp = 0.1F + 0.14F * walk;
        m.armPhase = walk > 0.3F ? walkPhase * Mth.TWO_PI : (e.tickCount + partial) * 0.08F;
        m.sway = 0.05F + 0.04F * walk;
        m.swayPhase = Mth.lerp(walk, (e.tickCount + partial) * 0.07F, walkPhase * Mth.TWO_PI);
        // Running: body low and leaning forward.
        m.run = run;
        m.lean = -0.22F * run;
        float bounce = Math.abs(Mth.sin(walkPhase * Mth.TWO_PI));
        m.crouch = (0.1F + 0.18F * bounce) * run;
        // Head low and forward while charging, and following the height of the prey.
        float aim = e.aim();
        float low = Math.max(-aim, 0), high = Math.max(aim, 0);
        m.pitch = -0.2F * run + 0.45F * aim;
        m.jaw = run * (0.2F + 0.15F * bounce) + (e.frenzy() ? 0.2F * run : 0);
        switch (e.action()) {
            case Gulha.HOLD -> {
                int kind = e.kind();
                double[] p = Hold.mouth(kind, time);
                m.turn = (float) p[2] * 0.22F;
                m.pitch = (float) (p[1] - 6) * 0.1F;
                m.crouch = (float) Math.max(0, 5 - p[1]) * 0.13F;
                m.lean = -m.crouch * 0.4F;
                boolean gaping = (kind == Hold.TOSS && time > 40) || (kind == Hold.SLAM && time > 16);
                m.jaw = gaping ? 0.8F : 0.22F;
                // Swallowing: head far back and jaws wide open, the prey slides down the throat.
                if (kind != Hold.SLAM && kind < Hold.SPIT_SIDE) {
                    float sw = Mth.clamp((time - (Hold.length(kind) - 14)) / 8.0F, 0, 1);
                    m.pitch = Mth.lerp(sw, m.pitch, 0.9F);
                    m.jaw = Mth.lerp(sw, m.jaw, 1.1F);
                    m.lean += 0.35F * sw;
                    m.crouch *= 1 - sw;
                    m.headBack = 0.45F * sw;
                }
                if (kind == Hold.TOSS) {
                    // The head goes far back and the jaws open wide before the prey drops in.
                    float tk = Mth.clamp((time - 44) / 8.0F, 0, 1);
                    m.pitch = Mth.lerp(tk, m.pitch, 1.1F);
                    m.jaw = Mth.lerp(tk, m.jaw, 1.15F);
                    m.lean += 0.4F * tk;
                    m.headBack = Math.max(m.headBack, 0.5F * tk);
                    m.crouch *= 1 - tk;
                }
            }
            case Gulha.TAIL -> {
                // Pulls the tail back, then lashes it round in a violent whip.
                float swing;
                if (time < 10) swing = -0.9F * Mth.sin(time / 10.0F * Mth.HALF_PI);
                else if (time < 15) swing = Mth.lerp((time - 10) / 5.0F, -0.9F, 1.3F);
                else swing = 1.3F * Mth.clamp((26 - time) / 11.0F, 0, 1);
                m.whip = true;
                m.sway = swing;
                m.twist = -swing * 0.45F;
                m.turn = -swing * 0.5F;
                m.crouch = 0.3F * Mth.sin(Mth.clamp(time / 26.0F, 0, 1) * Mth.PI);
            }
            case Gulha.STALK -> {
                // Low and watchful, tilting the head like a raptor.
                m.crouch = 0.55F;
                m.lean = -0.18F;
                m.pitch = -0.1F;
                m.turn += 0.25F * Mth.sin(time * 0.06F);
            }
            case Gulha.LEAP -> {
                // Looks up with the jaws open, snaps them shut at the top, then falls head first.
                if (time < 13) {
                    m.jaw = 1.05F;
                    m.pitch = 0.8F;
                    m.lean = 1.25F * Mth.clamp(time / 6.0F, 0, 1);
                    m.tuck = 0;
                } else if (time < 22) {
                    float k = (time - 13) / 9.0F;
                    m.jaw = 1.05F * (1 - k * k);
                    m.pitch = 0.8F - 1.3F * k;
                    m.lean = 1.25F - 1.65F * k;
                } else {
                    m.jaw = 0;
                    m.pitch = -0.5F;
                    m.lean = -0.4F;
                    m.crouch = 0.35F;
                }
                m.free = time < 22;
            }
            case Gulha.FALLEN -> {
                // Comes down heavily, rolls onto his side and gets up again.
                m.crouch = 0.5F;
                m.jaw = time < 30 ? 0.15F : 0;
                m.pitch = -0.2F;
                m.tuck = 0;
            }
            case Gulha.LAND -> {
                float k = Mth.sin(Mth.clamp(time / 26.0F, 0, 1) * Mth.PI);
                m.crouch = 1.1F * k;
                m.lean = -0.35F * k;
                m.pitch = -0.55F * k;
                m.jaw = 0.2F * k;
            }
            case Gulha.BREATH -> {
                float k = Mth.sin(Mth.clamp(time / 60.0F, 0, 1) * Mth.PI);
                m.jaw = 0.7F * Mth.clamp(k * 2, 0, 1);
                m.pitch = 0.1F * k;
                m.turn = 0.25F * Mth.sin(time * 0.15F) * k;
                m.crouch = 0.2F * k;
            }
            case Gulha.SCREECH -> {
                // Crouches, throws the head back and roars with the tongue lashing inside the mouth.
                float k = Mth.sin(Mth.clamp((time - 2) / 30.0F, 0, 1) * Mth.PI);
                m.crouch = 0.65F * k;
                m.lean = -0.2F * k;
                m.pitch = 0.45F * k;
                m.jaw = 1.0F * k;
                m.turn = 0.15F * Mth.sin(time * 0.25F) * k;
                m.tongueAmp = 0.45F * k;
                m.tonguePhase = time * 0.9F;
            }
            case Gulha.LICK -> {
                // The tongue comes out of the mouth, travels along the outside of the teeth from the right
                // to the left and back to where it started, and goes in again. Up for the upper row, down for the lower.
                float t = Mth.clamp(time / 70.0F, 0, 1);
                boolean upper = e.kind() == 0;
                float out = Mth.clamp(Math.min(t / 0.16F, (1 - t) / 0.16F), 0, 1);
                float phase = Mth.clamp((t - 0.16F) / 0.68F, 0, 1);
                m.jaw = (upper ? 0.5F : 0.75F) * out;
                m.pitch = (upper ? -0.05F : 0.15F) * out;
                m.tongueOut = out;
                m.tongueTilt = upper ? 0.55F : 0.1F;
                m.tongueCurl = upper ? 0.0F : -0.9F;
                m.tongueSweep = -0.55F * Mth.cos(phase * Mth.TWO_PI) * out;
                m.crouch = 0.08F * out;
            }
            case Gulha.SEARCH -> {
                // Head sweeps to both sides, goes low, then rises, with a slow crouch.
                m.turn = 0.9F * Mth.sin(time * 0.075F);
                m.pitch = 0.35F * Mth.sin(time * 0.05F + 1.2F);
                m.crouch = 0.35F * Math.max(0, Mth.sin(time * 0.045F));
                m.lean = -0.1F * m.crouch;
            }
            case Gulha.PEEK -> {
                // Low, head turned sideways with one eye to the window, creeping a little closer.
                float k = Mth.clamp(Mth.sin(Mth.clamp(time / 60.0F, 0, 1) * Mth.PI) * 1.6F, 0, 1);
                m.turn = (1.2F + 0.1F * Mth.sin(time * 0.15F)) * k;
                m.pitch = -0.5F * k;
                m.crouch = 0.55F * k;
                m.lean = -0.15F * k;
            }
            case Gulha.HEADBUTT -> {
                float k = Mth.sin(Mth.clamp((time - 6) / 8.0F, 0, 1) * Mth.PI);
                m.pitch = time < 6 ? 0.4F * time / 6.0F : -0.55F * k;
                m.crouch = 0.4F * k;
                m.lean = -0.25F * k;
            }
            case Gulha.SNIFF -> {
                float k = Mth.sin(Mth.clamp(time / 60.0F, 0, 1) * Mth.PI);
                m.pitch = (0.45F + 0.05F * Mth.sin(time * 1.4F)) * k;
                m.turn = 0.5F * Mth.sin(time * 0.1F) * k;
            }
            case Gulha.BITE -> {
                // Head and hips go down to the prey, the jaws snap on tick 10.
                float down = Mth.clamp(time / 9.0F, 0, 1) * Mth.clamp((20 - time) / 8.0F, 0, 1);
                float drop = low * down;
                m.jaw = time < 10 ? 0.6F * Mth.sin(time / 10.0F * Mth.HALF_PI) : 0;
                m.crouch = 0.65F * drop;
                m.lean = -0.3F * drop + 0.15F * high * down;
                m.pitch = -0.4F * drop + 0.55F * high * down + (time < 6 ? 0.2F * Mth.sin(time / 6.0F * Mth.PI) : 0);
            }
            case Gulha.EAT -> {
                float k = Mth.clamp((40 - time) / 8.0F, 0, 1);
                float down = low * Mth.clamp(1 - time / 14.0F, 0, 1);
                m.crouch = 0.4F * down;
                m.lean = -0.2F * down;
                m.jaw = 0.25F * Math.abs(Mth.sin(time * 0.6F)) * k;
                m.tongueAmp = 0.55F * k;
                m.tonguePhase = time * 0.5F;
                m.turn = 0.3F * Mth.sin(time * 0.9F) * Mth.clamp((24 - time) / 8.0F, 0, 1);
                m.pitch = 0.45F * Mth.sin(Mth.clamp((time - 12) / 28.0F, 0, 1) * Mth.PI) - 0.4F * down;
            }
            default -> m.turn = -Mth.clamp(Mth.wrapDegrees(Mth.rotLerp(partial, e.yHeadRotO, e.yHeadRot)
                    - Mth.rotLerp(partial, e.yBodyRotO, e.yBodyRot)) * Mth.DEG_TO_RAD, -0.5F, 0.5F);
        }
        if (e.burrowed()) {
            walk = 0;
            m.crouch = 0;
            m.lean = 0;
            m.free = true;
            m.lean = -0.2F;
            m.tuck = 0;
            m.sway = 0.16F;
            m.wave = 0.1F;
            m.swayPhase = (e.tickCount + partial) * 0.1F;
            m.fin = Mth.lerp(partial, e.finLevelO, e.finLevel);
            m.armAmp = 0.3F;
            m.armPhase = (e.tickCount + partial) * 0.2F;
        } else if (e.swimmingDeep() && e.action() != Gulha.LEAP && e.action() != Gulha.LAND && e.action() != Gulha.HOLD) {
            walk = 0;
            m.crouch = 0;
            m.lean = 0;
            // Slow, whole-body shark stroke with the legs folded back.
            m.free = true;
            m.lean = -0.2F;
            m.tuck = 0;
            m.sway = 0.2F;
            m.wave = 0.13F;
            m.swayPhase = (e.tickCount + partial) * 0.11F;
            m.fin = Mth.lerp(partial, e.finLevelO, e.finLevel);
            m.armAmp = 0.3F;
            m.armPhase = (e.tickCount + partial) * 0.2F;
        }
        mesh.pose(idlePhase, walkPhase, walk, m);

        float turnBy = (180.0F - Mth.rotLerp(partial, e.yBodyRotO, e.yBodyRot)) * Mth.DEG_TO_RAD;
        JAWS.put(e.getId(), new Vector3f[]{
                mesh.mouthPoint().sub(0, mesh.minY, 0).mul(scale).rotateY(turnBy),
                mesh.throatPoint().sub(0, mesh.minY, 0).mul(scale).rotateY(turnBy)});

        if (e.action() == Gulha.BREATH) drawStream(e, stack, buffers, JAWS.get(e.getId())[0], partial);
        float roll = 0;
        if (e.action() == Gulha.FALLEN) {
            float t = e.actionTicks + partial;
            float fall = t < 12 ? Mth.sin(t / 12.0F * Mth.HALF_PI) : t < 44 ? 1 : 1 - Mth.sin(Mth.clamp((t - 44) / 22.0F, 0, 1) * Mth.HALF_PI);
            roll = 82.0F * fall;
        }
        stack.pushPose();
        stack.mulPose(Axis.YP.rotationDegrees(180.0F - Mth.rotLerp(partial, e.yBodyRotO, e.yBodyRot)));
        if (roll > 0) {
            stack.translate(0, 2.0F * Mth.sin(roll * Mth.DEG_TO_RAD), 0);
            stack.mulPose(Axis.ZP.rotationDegrees(roll));
        }
        stack.scale(scale, scale, scale);
        stack.translate(0, -mesh.minY, 0);
        Matrix4f pose = stack.last().pose();
        Matrix3f normals = stack.last().normal();
        VertexConsumer out = buffers.getBuffer(RenderType.entityCutoutNoCull(getTextureLocation(e)));
        int overlay = OverlayTexture.pack(OverlayTexture.u(0), OverlayTexture.v(e.hurtTime > 0 || e.deathTime > 0));
        int[] t = mesh.triangles;
        for (int i = 0; i < t.length; i += 3) {
            // Entity buffers draw quads, so the last corner is repeated.
            for (int c = 0; c < 4; c++) {
                int v = t[i + Math.min(c, 2)];
                out.vertex(pose, mesh.outPosition[v * 3], mesh.outPosition[v * 3 + 1], mesh.outPosition[v * 3 + 2])
                        .color(255, 255, 255, 255)
                        .uv(mesh.uv[v * 2], mesh.uv[v * 2 + 1])
                        .overlayCoords(overlay)
                        .uv2(light)
                        .normal(normals, mesh.outNormal[v * 3], mesh.outNormal[v * 3 + 1], mesh.outNormal[v * 3 + 2])
                        .endVertex();
            }
        }
        // Glowing eyes, visible in the dark.
        VertexConsumer glow = buffers.getBuffer(RenderType.eyes(EYES));
        // The baby has ordinary eyes, no red glow.
        for (int i = e.baby ? t.length : t.length - mesh.eyeTriangles * 3; i < t.length; i += 3) {
            for (int c = 0; c < 4; c++) {
                int v = t[i + Math.min(c, 2)];
                glow.vertex(pose, mesh.outPosition[v * 3], mesh.outPosition[v * 3 + 1], mesh.outPosition[v * 3 + 2])
                        .color(255, 255, 255, 255)
                        .uv(0.5F, 0.5F)
                        .overlayCoords(OverlayTexture.NO_OVERLAY)
                        .uv2(15728880)
                        .normal(normals, mesh.outNormal[v * 3], mesh.outNormal[v * 3 + 1], mesh.outNormal[v * 3 + 2])
                        .endVertex();
            }
        }
        // Strings of saliva stretch between the teeth when the mouth opens wide.
        VertexConsumer drool = buffers.getBuffer(RenderType.entityTranslucent(SALIVA));
        float clock = e.tickCount + partial;
        for (int i = 0; i < 5; i++) {
            Vector3f top = mesh.strandTop(i), bottom = mesh.strandBottom(i);
            float gap = top.distance(bottom);
            float alpha = Mth.clamp((gap / mesh.strandRest(i) - 1.7F) / 1.0F, 0, 1);
            if (alpha < 0.03F) continue;
            Vector3f prev = new Vector3f(top);
            for (int j = 1; j <= 6; j++) {
                float u = j / 6.0F;
                Vector3f p = new Vector3f(top).lerp(bottom, u);
                p.y -= 0.05F * gap * Mth.sin(u * Mth.PI);
                p.x += 0.03F * Mth.sin(clock * 0.25F + i * 1.7F + u * 4.0F) * Mth.sin(u * Mth.PI);
                ribbon(drool, pose, normals, prev, p, 0.02F, 0.02F, 1, 0, 0, 0, 1, (int) (alpha * 200), light);
                ribbon(drool, pose, normals, prev, p, 0.02F, 0.02F, 0, 0, 1, 0, 1, (int) (alpha * 200), light);
                prev = p;
            }
        }
        stack.popPose();
        super.render(e, yaw, partial, stack, buffers, light);
    }

    private static void ribbon(VertexConsumer out, Matrix4f pose, Matrix3f normals, Vector3f a, Vector3f b,
                               float wa, float wb, float ax, float ay, float az, float ua, float ub, int alpha, int light) {
        float[][] corners = {
                {a.x - ax * wa, a.y - ay * wa, a.z - az * wa, ua, 0}, {a.x + ax * wa, a.y + ay * wa, a.z + az * wa, ua, 1},
                {b.x + ax * wb, b.y + ay * wb, b.z + az * wb, ub, 1}, {b.x - ax * wb, b.y - ay * wb, b.z - az * wb, ub, 0}};
        for (float[] c : corners) {
            out.vertex(pose, c[0], c[1], c[2]).color(255, 255, 255, Mth.clamp(alpha, 0, 255)).uv(c[3], c[4])
                    .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normals, 0, 1, 0).endVertex();
        }
    }

    /** The toxic breath: a thick, glowing stream that arcs from the mouth to the ground. */
    private void drawStream(Gulha e, PoseStack stack, MultiBufferSource buffers, Vector3f mouth, float partial) {
        float range = e.breathRange(), drop = e.breathDrop();
        if (range < 1) return;
        float time = e.actionTicks + partial;
        float front = Math.min(range, time * 1.6F);
        float yaw = Mth.rotLerp(partial, e.yBodyRotO, e.yBodyRot) * Mth.DEG_TO_RAD;
        float fx = -Mth.sin(yaw), fz = Mth.cos(yaw);
        Matrix4f pose = stack.last().pose();
        Matrix3f normals = stack.last().normal();
        VertexConsumer out = buffers.getBuffer(RenderType.entityTranslucentEmissive(ACID));
        float scroll = -(e.tickCount + partial) * 0.12F;
        float tail = Math.max(0, front - 16);
        for (float s = tail; s < front; s += 0.8F) {
            float s2 = Math.min(front, s + 0.8F);
            Vector3f a = new Vector3f(mouth.x + fx * s, mouth.y + drop * (s / range) * (s / range), mouth.z + fz * s);
            Vector3f b = new Vector3f(mouth.x + fx * s2, mouth.y + drop * (s2 / range) * (s2 / range), mouth.z + fz * s2);
            float wa = 0.45F + 0.5F * s / range, wb = 0.45F + 0.5F * s2 / range;
            int alpha = (int) (240 * Mth.clamp((s - tail) / 5.0F + 0.25F, 0.25F, 1));
            ribbon(out, pose, normals, a, b, wa, wb, fz, 0, -fx, s * 0.25F + scroll, s2 * 0.25F + scroll, alpha, 15728880);
            ribbon(out, pose, normals, a, b, wa, wb, 0, 1, 0, s * 0.25F + scroll, s2 * 0.25F + scroll, alpha, 15728880);
        }
    }

    @Override
    public ResourceLocation getTextureLocation(Gulha e) {
        return e.baby ? BABY_TEXTURE : TEXTURE;
    }
}
