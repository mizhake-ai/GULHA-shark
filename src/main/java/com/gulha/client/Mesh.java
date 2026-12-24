package com.gulha.client;

import com.gulha.GulhaMod;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Quaternionf;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** Skinned mesh plus the Idle and Walk animations, loaded from gulha.bin. */
final class Mesh {
    static final int IDLE = 0, WALK = 1;
    private static Mesh instance;

    final int bones, vertices, eyeTriangles;
    final float minY;
    private final int jaw, head, neck, chest, pelvis;
    private final int[] tail = new int[4];
    private final int[] dorsal = new int[3];
    private final int[] arms = new int[4];
    private final int[][] legs = new int[2][4];
    private final Matrix4f[] local;
    private final Vector3f lowerTeeth, upperTeeth;
    private final Vector3f[] strandUp = new Vector3f[5], strandLow = new Vector3f[5];
    private final float[] strandRest = new float[5];
    private final int[] tongue = new int[5];
    private final Vector3f tongueAxis = new Vector3f(0, 0, -1);
    final int[] parent, joints, triangles;
    final Matrix4f[] pre, inverseBind, global, skin;
    final float[] position, normal, uv, weights, outPosition, outNormal;
    final float[][] anim = new float[2][];
    final float[] duration = new float[2];
    final int[] frames = new int[2];

    static Mesh get() {
        if (instance == null) {
            ResourceLocation file = new ResourceLocation(GulhaMod.ID, "models/gulha.bin");
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                    Minecraft.getInstance().getResourceManager().open(file)))) {
                instance = new Mesh(in);
            } catch (IOException ex) {
                throw new IllegalStateException("Cannot load " + file, ex);
            }
        }
        return instance;
    }

    private Mesh(DataInputStream in) throws IOException {
        if (in.readInt() != 0x47554C48) throw new IOException("Bad model file");
        bones = in.readInt();
        minY = in.readFloat();
        Map<String, Integer> names = new HashMap<>();
        for (int i = 0; i < bones; i++) names.put(in.readUTF(), i);
        jaw = names.get("Jaw_025");
        head = names.get("Head_024");
        neck = names.get("Spine_2_023");
        chest = names.get("Spine_1_022");
        pelvis = names.get("Pelvis_02");
        String[] tails = {"Tail_1_012", "Tail_2_013", "Tail_3_014", "Tail_4_015"};
        String[][] limbs = {{"Leg_3_L_05", "Leg_2_L_00", "Leg_1_L_04", "Foot_L_06"},
                {"Leg_3_R_051", "Leg_2_R_050", "Leg_1_R_049", "Foot_R_052"}};
        for (int i = 0; i < 4; i++) {
            tail[i] = names.get(tails[i]);
            legs[0][i] = names.get(limbs[0][i]);
            legs[1][i] = names.get(limbs[1][i]);
        }
        dorsal[0] = names.get("Fin_Front_041");
        dorsal[1] = names.get("Fin_Front_L_042");
        dorsal[2] = names.get("Fin_Front_R_046");
        arms[0] = names.get("Arm_1_L_039");
        arms[1] = names.get("Arm_1_R_044");
        arms[2] = names.get("Arm_2_L_040");
        arms[3] = names.get("Arm_2_R_045");
        for (int i = 0; i < 5; i++) tongue[i] = names.get("Tongue_" + (i + 1) + "_0" + (26 + i));
        local = new Matrix4f[bones];
        parent = new int[bones];
        pre = new Matrix4f[bones];
        inverseBind = new Matrix4f[bones];
        global = new Matrix4f[bones];
        skin = new Matrix4f[bones];
        for (int i = 0; i < bones; i++) {
            parent[i] = in.readInt();
            pre[i] = new Matrix4f().set(floats(in, 16));
            inverseBind[i] = new Matrix4f().set(floats(in, 16));
            global[i] = new Matrix4f();
            skin[i] = new Matrix4f();
            local[i] = new Matrix4f();
        }
        lowerTeeth = new Vector3f(in.readFloat(), in.readFloat(), in.readFloat());
        upperTeeth = new Vector3f(in.readFloat(), in.readFloat(), in.readFloat());
        for (int i = 0; i < 5; i++) strandUp[i] = new Vector3f(in.readFloat(), in.readFloat(), in.readFloat());
        for (int i = 0; i < 5; i++) strandLow[i] = new Vector3f(in.readFloat(), in.readFloat(), in.readFloat());
        for (int i = 0; i < 5; i++) strandRest[i] = strandUp[i].distance(strandLow[i]);
        vertices = in.readInt();
        position = new float[vertices * 3];
        normal = new float[vertices * 3];
        uv = new float[vertices * 2];
        joints = new int[vertices * 4];
        weights = new float[vertices * 4];
        outPosition = new float[vertices * 3];
        outNormal = new float[vertices * 3];
        for (int v = 0; v < vertices; v++) {
            for (int k = 0; k < 3; k++) position[v * 3 + k] = in.readFloat();
            for (int k = 0; k < 3; k++) normal[v * 3 + k] = in.readFloat();
            for (int k = 0; k < 2; k++) uv[v * 2 + k] = in.readFloat();
            for (int k = 0; k < 4; k++) joints[v * 4 + k] = in.readUnsignedByte();
            for (int k = 0; k < 4; k++) weights[v * 4 + k] = in.readFloat();
        }
        triangles = new int[in.readInt() * 3];
        eyeTriangles = in.readInt();
        for (int i = 0; i < triangles.length; i++) triangles[i] = in.readInt();
        computeTongueAxis();
        for (int a = 0; a < 2; a++) {
            frames[a] = in.readInt();
            duration[a] = in.readFloat();
            anim[a] = floats(in, frames[a] * bones * 10);
        }
    }

    private static float[] floats(DataInputStream in, int n) throws IOException {
        float[] f = new float[n];
        for (int i = 0; i < n; i++) f[i] = in.readFloat();
        return f;
    }

    /** Reads translation, rotation and scale of one bone at a point (0..1) of a looping animation. */
    private void sample(int a, float phase, int bone, float[] t, Quaternionf q, float[] s) {
        float f = (phase - (float) Math.floor(phase)) * frames[a];
        int f0 = (int) f % frames[a], f1 = (f0 + 1) % frames[a];
        float blend = f - (int) f;
        int i = (f0 * bones + bone) * 10, j = (f1 * bones + bone) * 10;
        float[] d = anim[a];
        for (int k = 0; k < 3; k++) {
            t[k] = d[i + k] + (d[j + k] - d[i + k]) * blend;
            s[k] = d[i + 7 + k] + (d[j + 7 + k] - d[i + 7 + k]) * blend;
        }
        q.set(d[i + 3], d[i + 4], d[i + 5], d[i + 6])
                .nlerp(new Quaternionf(d[j + 3], d[j + 4], d[j + 5], d[j + 6]), blend);
    }

    /** Extra movement added on top of the baked animation. Angles in radians, distances in model units. */
    static final class Motion {
        float jaw, pitch, turn, lean, crouch, sway, swayPhase, run, tuck, fin, wave, twist, armAmp, armPhase, headBack, tongueAmp, tonguePhase, tongueOut, tongueTilt, tongueSweep, tongueCurl, dropL, dropR;
        boolean free, whip;
    }

    private void forward() {
        for (int b = 0; b < bones; b++) {
            if (parent[b] < 0) global[b].set(local[b]);
            else global[parent[b]].mul(local[b], global[b]);
        }
    }

    /** Turns a bone around an axis of the whole model, keeping its joint in place. */
    private void rotate(int b, float angle, float x, float y) {
        if (angle == 0) return;
        Vector3f axis = new Matrix3f(global[b]).invert().transform(new Vector3f(x, y, 0)).normalize();
        local[b].rotate(angle, axis);
        forward();
    }

    /** Lowers the hips while both feet stay where they were. */
    private void crouch(float depth, float lean, float dropL, float dropR) {
        if (depth < 0.01F && Math.abs(lean) < 0.01F && Math.abs(dropL) < 0.01F && Math.abs(dropR) < 0.01F) return;
        Vector3f[] target = new Vector3f[2];
        Matrix3f[] footTurn = new Matrix3f[2];
        for (int side = 0; side < 2; side++) {
            int foot = legs[side][3];
            target[side] = global[foot].getTranslation(new Vector3f());
            footTurn[side] = new Matrix3f(global[foot]);
        }
        // Each foot goes to the real ground under it, up to a block or two higher or lower; the hips sink with the lowest one.
        target[0].y += dropL;
        target[1].y += dropR;
        float sink = depth + Math.max(0, -Math.min(dropL, dropR)) * 0.5F;
        rotate(pelvis, lean, 1, 0);
        Vector3f down = new Matrix3f(global[parent[pelvis]]).invert().transform(new Vector3f(0, -sink, 0));
        local[pelvis].translateLocal(down);
        forward();
        for (int side = 0; side < 2; side++) {
            int foot = legs[side][3];
            for (int step = 0; step < 8; step++) {
                for (int joint = 0; joint < 3; joint++) {
                    int b = legs[side][joint];
                    Vector3f pivot = global[b].getTranslation(new Vector3f());
                    Vector3f now = global[foot].getTranslation(new Vector3f()).sub(pivot);
                    Vector3f want = new Vector3f(target[side]).sub(pivot);
                    float angle = (float) (Math.atan2(want.z, want.y) - Math.atan2(now.z, now.y));
                    if (angle > Math.PI) angle -= (float) (Math.PI * 2);
                    if (angle < -Math.PI) angle += (float) (Math.PI * 2);
                    rotate(b, Math.max(-0.2F, Math.min(0.2F, angle)), 1, 0);
                }
            }
            local[foot].set3x3(new Matrix3f(global[parent[foot]]).invert().mul(footTurn[side]));
            forward();
        }
    }

    /** Moves anything fixed to the hips (the saddle) along with the body. */
    Matrix4f hipsSkin() { return skin[pelvis]; }

    /** Saliva anchors: five points on the upper teeth and five on the lower, posed. */
    Vector3f strandTop(int i) { return skin[head].transformPosition(new Vector3f(strandUp[i])); }
    Vector3f strandBottom(int i) { return skin[jaw].transformPosition(new Vector3f(strandLow[i])); }
    float strandRest(int i) { return strandRest[i]; }

    /** Point between both rows of teeth, in model units, after posing. */
    Vector3f mouthPoint() {
        Vector3f low = skin[jaw].transformPosition(new Vector3f(lowerTeeth));
        return skin[head].transformPosition(new Vector3f(upperTeeth)).add(low).mul(0.5F);
    }

    Vector3f throatPoint() {
        return global[neck].getTranslation(new Vector3f()).lerp(mouthPoint(), 0.35F);
    }

    /** Scales a bone along one axis of its own only. */
    private void stretch(int bone, float k) {
        Vector3f a = tongueAxis;
        float f = k - 1;
        Matrix3f s = new Matrix3f(1 + f * a.x * a.x, f * a.x * a.y, f * a.x * a.z,
                f * a.x * a.y, 1 + f * a.y * a.y, f * a.y * a.z,
                f * a.x * a.z, f * a.y * a.z, 1 + f * a.z * a.z);
        local[bone].mul(new Matrix4f().set(s));
    }

    /** The tongue's length direction, in the space of its first bone. */
    private void computeTongueAxis() {
        Matrix4f b0 = new Matrix4f(inverseBind[tongue[0]]).invert();
        Matrix4f b1 = new Matrix4f(inverseBind[tongue[1]]).invert();
        Vector3f dir = b1.getTranslation(new Vector3f()).sub(b0.getTranslation(new Vector3f()));
        if (dir.lengthSquared() < 1.0E-8F) return;
        dir.normalize();
        new Matrix3f(b0).invert().transform(dir);
        if (dir.lengthSquared() > 1.0E-8F) tongueAxis.set(dir).normalize();
    }

    private boolean isLeg(int b) {
        for (int[] leg : legs) {
            for (int bone : leg) {
                if (bone == b) return true;
            }
        }
        return false;
    }

    void pose(float idlePhase, float walkPhase, float walkAmount, Motion m) {
        poseSkeleton(idlePhase, walkPhase, walkAmount, m);
        skinVertices();
    }

    /** Where a foot is in the posed model, before it is moved to the ground. */
    Vector3f footModel(int side) {
        return global[legs[side][3]].getTranslation(new Vector3f());
    }

    void poseSkeleton(float idlePhase, float walkPhase, float walkAmount, Motion m) {
        float[] t = new float[3], s = new float[3], t2 = new float[3], s2 = new float[3];
        Quaternionf q = new Quaternionf(), q2 = new Quaternionf();
        for (int b = 0; b < bones; b++) {
            sample(IDLE, idlePhase, b, t, q, s);
            sample(WALK, walkPhase, b, t2, q2, s2);
            float amount = walkAmount * (isLeg(b) ? 1.0F + 0.35F * m.run : 1.0F);
            for (int k = 0; k < 3; k++) {
                t[k] += (t2[k] - t[k]) * walkAmount;
                s[k] += (s2[k] - s[k]) * walkAmount;
            }
            q.nlerp(q2, amount);
            local[b].set(pre[b]).translate(t[0], t[1], t[2]).rotate(q).scale(s[0], s[1], s[2]);
        }
        forward();
        if (m.free) rotate(pelvis, m.lean, 1, 0);
        else crouch(m.crouch, m.lean, m.dropL, m.dropR);
        rotate(chest, m.twist, 0, 1);
        rotate(legs[0][0], -m.tuck, 1, 0);
        rotate(legs[1][0], -m.tuck, 1, 0);
        rotate(chest, m.pitch * 0.25F, 1, 0);
        rotate(neck, m.pitch * 0.35F, 1, 0);
        rotate(head, m.pitch * 0.4F + m.headBack, 1, 0);
        rotate(neck, m.turn * 0.4F, 0, 1);
        rotate(head, m.turn * 0.6F, 0, 1);
        rotate(jaw, -m.jaw, 1, 0);
        if (m.tongueOut > 0) {
            // Longer (along its own axis, so it does not get fatter) and raised: the tip comes out past the teeth.
            stretch(tongue[0], 1.0F + 1.8F * m.tongueOut);
            forward();
            rotate(tongue[0], m.tongueTilt * m.tongueOut, 1, 0);
            rotate(tongue[0], m.tongueSweep, 0, 1);
            for (int i = 2; i < 5; i++) rotate(tongue[i], m.tongueCurl * m.tongueOut, 1, 0);
        }
        if (m.tongueAmp > 0) {
            for (int i = 0; i < 5; i++) {
                rotate(tongue[i], m.tongueAmp * (float) Math.sin(m.tonguePhase - i * 0.8F), 0, 1);
                rotate(tongue[i], m.tongueAmp * 0.5F * (float) Math.sin(m.tonguePhase * 0.7F - i * 0.6F), 1, 0);
            }
        }
        for (int i = 0; i < 4; i++) {
            rotate(tail[i], m.whip ? m.sway * (0.5F + 0.1F * i) : m.sway * (float) Math.sin(m.swayPhase - i * 0.8F), 0, 1);
        }
        // Body wave against the tail, and a taller back fin while he cruises.
        float wave = m.wave * (float) Math.sin(m.swayPhase + 1.2F);
        rotate(chest, wave * 0.5F, 0, 1);
        rotate(head, -wave, 0, 1);
        if (m.fin > 0) {
            rotate(dorsal[0], -0.75F * m.fin, 1, 0);
            rotate(dorsal[1], -0.4F * m.fin, 1, 0);
            rotate(dorsal[2], -0.4F * m.fin, 1, 0);
            local[dorsal[0]].scale(1.0F + 1.6F * m.fin);
            local[dorsal[1]].scale(1.0F + 0.6F * m.fin);
            local[dorsal[2]].scale(1.0F + 0.6F * m.fin);
            forward();
        }
        if (m.armAmp > 0) {
            // The small arms flutter, a little out of step with each other.
            float left = m.armAmp * (float) Math.sin(m.armPhase), right = m.armAmp * (float) Math.sin(m.armPhase + 2.2F);
            rotate(arms[0], left, 1, 0);
            rotate(arms[1], right, 1, 0);
            rotate(arms[2], left * 0.7F, 1, 0);
            rotate(arms[3], right * 0.7F, 1, 0);
        }
        if (m.tuck > 0) {
            for (int[] leg : legs) rotate(leg[1], m.tuck * 0.9F, 1, 0);
        }
        for (int b = 0; b < bones; b++) global[b].mul(inverseBind[b], skin[b]);
    }

    void skinVertices() {
        for (int v = 0; v < vertices; v++) {
            float x = position[v * 3], y = position[v * 3 + 1], z = position[v * 3 + 2];
            float nx = normal[v * 3], ny = normal[v * 3 + 1], nz = normal[v * 3 + 2];
            float px = 0, py = 0, pz = 0, ox = 0, oy = 0, oz = 0;
            for (int k = 0; k < 4; k++) {
                float w = weights[v * 4 + k];
                if (w == 0) continue;
                Matrix4f bm = skin[joints[v * 4 + k]];
                px += w * (bm.m00() * x + bm.m10() * y + bm.m20() * z + bm.m30());
                py += w * (bm.m01() * x + bm.m11() * y + bm.m21() * z + bm.m31());
                pz += w * (bm.m02() * x + bm.m12() * y + bm.m22() * z + bm.m32());
                ox += w * (bm.m00() * nx + bm.m10() * ny + bm.m20() * nz);
                oy += w * (bm.m01() * nx + bm.m11() * ny + bm.m21() * nz);
                oz += w * (bm.m02() * nx + bm.m12() * ny + bm.m22() * nz);
            }
            float len = (float) Math.sqrt(ox * ox + oy * oy + oz * oz);
            if (len < 1.0E-6F) len = 1;
            outPosition[v * 3] = px;
            outPosition[v * 3 + 1] = py;
            outPosition[v * 3 + 2] = pz;
            outNormal[v * 3] = ox / len;
            outNormal[v * 3 + 1] = oy / len;
            outNormal[v * 3 + 2] = oz / len;
        }
    }
}
