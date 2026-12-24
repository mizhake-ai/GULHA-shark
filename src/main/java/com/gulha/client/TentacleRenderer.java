package com.gulha.client;

import com.gulha.GulhaMod;
import com.gulha.GulhaTentacle;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/** Draws a tentacle as a tube that follows a curve from the ground to the prey, waving as it holds on. */
public class TentacleRenderer extends EntityRenderer<GulhaTentacle> {
    private static final ResourceLocation TEXTURE = new ResourceLocation(GulhaMod.ID, "textures/entity/tentacle.png");
    private static final int RINGS = 28, SIDES = 10;

    public TentacleRenderer(EntityRendererProvider.Context context) {
        super(context);
        shadowRadius = 0;
    }

    @Override
    public ResourceLocation getTextureLocation(GulhaTentacle e) {
        return TEXTURE;
    }

    /** Long and bent: it is always drawn while it exists. */
    @Override
    public boolean shouldRender(GulhaTentacle e, Frustum frustum, double x, double y, double z) {
        return true;
    }

    @Override
    public void render(GulhaTentacle e, float yaw, float partial, PoseStack stack, MultiBufferSource buffers, int light) {
        float growth = e.growth(partial);
        if (growth <= 0.01F) return;
        float length = e.length() * growth;
        Entity target = e.target();
        Vec3 end;
        if (target != null && target.isAlive()) {
            Vec3 to = target.getPosition(partial).add(0, target.getBbHeight() * 0.5, 0).subtract(e.getPosition(partial));
            double d = to.length();
            end = d > length * 0.9 ? to.scale(length * 0.9 / d) : to;
        } else {
            end = new Vec3(0, length * 0.65, 0);
        }
        double reach = Math.max(end.length(), 1.0);
        float time = e.tickCount + partial;
        Vec3 side = end.cross(new Vec3(0, 1, 0));
        side = side.lengthSqr() < 1.0E-4 ? new Vec3(1, 0, 0) : side.normalize();
        Vec3[] pts = new Vec3[RINGS + 1];
        for (int i = 0; i <= RINGS; i++) {
            double t = i / (double) RINGS;
            double arch = Math.sin(Math.PI * t) * Math.min(reach * 0.3, length * 0.5) * (1 - 0.5 * t);
            double wave = Math.sin(t * 7 + time * 0.18 + e.getId()) * 0.05 * Math.min(length, reach + 6) * t;
            double sway = Math.sin(t * 5 + time * 0.13) * 0.03 * length * t;
            pts[i] = end.scale(t).add(0, arch + sway, 0).add(side.scale(wave));
        }
        int lightAbove = LevelRenderer.getLightColor(e.level(), BlockPos.containing(e.getX(), e.getY() + 2, e.getZ()));
        Matrix4f pose = stack.last().pose();
        Matrix3f normals = stack.last().normal();
        VertexConsumer out = buffers.getBuffer(RenderType.entityCutoutNoCull(TEXTURE));
        float thick = e.thick() * (0.6F + 0.4F * growth);
        double[][][] ring = new double[RINGS + 1][SIDES + 1][6];
        for (int i = 0; i <= RINGS; i++) {
            Vec3 a = pts[Math.max(0, i - 1)], b = pts[Math.min(RINGS, i + 1)];
            Vec3 tan = b.subtract(a).normalize();
            Vec3 ref = Math.abs(tan.y) < 0.95 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
            Vec3 n = ref.cross(tan).normalize(), bi = tan.cross(n);
            double r = thick * (1 - 0.82 * i / RINGS);
            for (int k = 0; k <= SIDES; k++) {
                double ang = Math.PI * 2 * k / SIDES;
                Vec3 radial = n.scale(Math.cos(ang)).add(bi.scale(Math.sin(ang)));
                Vec3 p = pts[i].add(radial.scale(r));
                ring[i][k] = new double[]{p.x, p.y, p.z, radial.x, radial.y, radial.z};
            }
        }
        for (int i = 0; i < RINGS; i++) {
            float v0 = i / (float) RINGS * length / 3.0F, v1 = (i + 1) / (float) RINGS * length / 3.0F;
            for (int k = 0; k < SIDES; k++) {
                float u0 = k / (float) SIDES, u1 = (k + 1) / (float) SIDES;
                vertex(out, pose, normals, ring[i][k], u0, v0, lightAbove);
                vertex(out, pose, normals, ring[i][k + 1], u1, v0, lightAbove);
                vertex(out, pose, normals, ring[i + 1][k + 1], u1, v1, lightAbove);
                vertex(out, pose, normals, ring[i + 1][k], u0, v1, lightAbove);
            }
        }
    }

    private static void vertex(VertexConsumer out, Matrix4f pose, Matrix3f normals, double[] p, float u, float v, int light) {
        out.vertex(pose, (float) p[0], (float) p[1], (float) p[2]).color(255, 255, 255, 255).uv(u, v)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normals, (float) p[3], (float) p[4], (float) p[5]).endVertex();
    }
}
