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

/** Skinned mesh plus the Idle and Walk animations, loaded from gulha.bin. */
final class Mesh {
    static final int IDLE = 0, WALK = 1;
    private static Mesh instance;

    final int bones, vertices, eyeTriangles;
    final float minY;
    final int jaw, head, neck;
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
        jaw = in.readInt();
        head = in.readInt();
        neck = in.readInt();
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
        }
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

    /** Turns a bone around an axis of the whole model, keeping its joint in place. */
    private static void rotate(Matrix4f bone, float angle, float x, float y) {
        Vector3f axis = new Matrix3f(bone).invert().transform(new Vector3f(x, y, 0)).normalize();
        bone.rotate(angle, axis);
    }

    /** jawOpen and lift are radians; turn swings the head sideways. */
    void pose(float idlePhase, float walkPhase, float walkAmount, float jawOpen, float lift, float turn) {
        float[] t = new float[3], s = new float[3], t2 = new float[3], s2 = new float[3];
        Quaternionf q = new Quaternionf(), q2 = new Quaternionf();
        for (int b = 0; b < bones; b++) {
            sample(IDLE, idlePhase, b, t, q, s);
            sample(WALK, walkPhase, b, t2, q2, s2);
            for (int k = 0; k < 3; k++) {
                t[k] += (t2[k] - t[k]) * walkAmount;
                s[k] += (s2[k] - s[k]) * walkAmount;
            }
            q.nlerp(q2, walkAmount);
            Matrix4f base = parent[b] < 0 ? global[b].identity() : global[b].set(global[parent[b]]);
            base.mul(pre[b]).translate(t[0], t[1], t[2]).rotate(q).scale(s[0], s[1], s[2]);
            if (b == jaw) rotate(global[b], -jawOpen, 1, 0);
            if (b == neck) rotate(global[b], lift * 0.5F, 1, 0);
            if (b == head) {
                rotate(global[b], lift * 0.5F, 1, 0);
                rotate(global[b], turn, 0, 1);
            }
            skin[b].set(global[b]).mul(inverseBind[b]);
        }
        for (int v = 0; v < vertices; v++) {
            float x = position[v * 3], y = position[v * 3 + 1], z = position[v * 3 + 2];
            float nx = normal[v * 3], ny = normal[v * 3 + 1], nz = normal[v * 3 + 2];
            float px = 0, py = 0, pz = 0, ox = 0, oy = 0, oz = 0;
            for (int k = 0; k < 4; k++) {
                float w = weights[v * 4 + k];
                if (w == 0) continue;
                Matrix4f m = skin[joints[v * 4 + k]];
                px += w * (m.m00() * x + m.m10() * y + m.m20() * z + m.m30());
                py += w * (m.m01() * x + m.m11() * y + m.m21() * z + m.m31());
                pz += w * (m.m02() * x + m.m12() * y + m.m22() * z + m.m32());
                ox += w * (m.m00() * nx + m.m10() * ny + m.m20() * nz);
                oy += w * (m.m01() * nx + m.m11() * ny + m.m21() * nz);
                oz += w * (m.m02() * nx + m.m12() * ny + m.m22() * nz);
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
