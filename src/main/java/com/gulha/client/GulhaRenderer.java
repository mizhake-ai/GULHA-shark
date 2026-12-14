package com.gulha.client;

import com.gulha.Gulha;
import com.gulha.GulhaMod;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

public class GulhaRenderer extends EntityRenderer<Gulha> {
    private static final ResourceLocation TEXTURE = new ResourceLocation(GulhaMod.ID, "textures/entity/gulha.png");
    /** About 18 blocks long and 8.5 tall. */
    private static final float SCALE = 1.85F;
    private static final ResourceLocation EYES = new ResourceLocation(GulhaMod.ID, "textures/entity/eyes.png");
    /** Blocks travelled per walk cycle. Raise it if the feet move too fast. */
    private static final float STRIDE = 11.0F;

    public GulhaRenderer(EntityRendererProvider.Context context) {
        super(context);
        shadowRadius = 3.8F;
    }

    @Override
    public void render(Gulha e, float yaw, float partial, PoseStack stack, MultiBufferSource buffers, int light) {
        Mesh mesh = Mesh.get();
        float walk = Mth.lerp(partial, e.walkBlendO, e.walkBlend);
        float idlePhase = (e.tickCount + partial) / 20.0F / mesh.duration[Mesh.IDLE];
        float walkPhase = Mth.lerp(partial, e.walkDistanceO, e.walkDistance) / STRIDE;
        mesh.pose(idlePhase, walkPhase, walk);

        stack.pushPose();
        stack.mulPose(Axis.YP.rotationDegrees(180.0F - Mth.rotLerp(partial, e.yBodyRotO, e.yBodyRot)));
        stack.scale(SCALE, SCALE, SCALE);
        stack.translate(0, -mesh.minY, 0);
        Matrix4f pose = stack.last().pose();
        Matrix3f normals = stack.last().normal();
        VertexConsumer out = buffers.getBuffer(RenderType.entityCutoutNoCull(TEXTURE));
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
        for (int i = t.length - mesh.eyeTriangles * 3; i < t.length; i += 3) {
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
        stack.popPose();
        super.render(e, yaw, partial, stack, buffers, light);
    }

    @Override
    public ResourceLocation getTextureLocation(Gulha e) {
        return TEXTURE;
    }
}
