package com.example.laser.client;

import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/** Mob yang sudah terbelah: digambar dua kali, tiap kali hanya satu sisi bidang potong. */
public class Corpses {
    private static final int LIFE = 50; // tick

    private static class Corpse {
        LivingEntity entity; Vec3d pos; Vector3f normal; Vector3f middle; int age;
    }
    private static final List<Corpse> LIST = new ArrayList<>();

    public static void add(LivingEntity e, Vector3f normal, Vector3f middle) {
        if (isHidden(e.getId())) return;
        Corpse c = new Corpse();
        c.entity = e; c.pos = e.getPos(); c.normal = normal; c.middle = middle;
        LIST.add(c);
    }

    public static boolean isHidden(int id) {
        for (Corpse c : LIST) if (c.entity.getId() == id) return true;
        return false;
    }

    public static void tick() {
        var world = MinecraftClient.getInstance().world;
        for (Corpse c : LIST) {
            c.age++;
            if (c.age > 25 || world == null) continue;
            for (int i = 0; i < 4; i++) { // serpihan hitam dari garis potong
                world.addParticle(net.minecraft.particle.ParticleTypes.SMOKE,
                        c.pos.x + c.middle.x + (Math.random() - 0.5) * c.entity.getWidth(),
                        c.pos.y + c.middle.y + (Math.random() - 0.5) * 0.5,
                        c.pos.z + c.middle.z + (Math.random() - 0.5) * c.entity.getWidth(),
                        0, 0.04, 0);
            }
        }
        LIST.removeIf(c -> c.age > LIFE);
    }

    public static void clear() { LIST.clear(); }

    public static void render(WorldRenderContext ctx) {
        if (ctx.consumers() == null) return;
        var dispatcher = MinecraftClient.getInstance().getEntityRenderDispatcher();
        Vec3d cam = ctx.camera().getPos();
        var matrices = ctx.matrixStack();

        List<float[]> edges = new ArrayList<>(); // garis potong: x1 y1 z1 x2 y2 z2 terang

        for (Corpse c : LIST) {
            LivingEntity e = c.entity;
            EntityRenderer<? super LivingEntity> renderer = dispatcher.getRenderer(e);
            float t = c.age + ctx.tickDelta();
            float ember = Math.max(0f, Math.min(1f, (LIFE - t) / 15f));
            int light = WorldRenderer.getLightmapCoordinates(ctx.world(), e.getBlockPos());

            // matikan animasi mati/merah selama menggambar
            int death = e.deathTime, hurt = e.hurtTime;
            e.deathTime = 0; e.hurtTime = 0;

            for (int sign = -1; sign <= 1; sign += 2) {
                matrices.push();
                matrices.translate(c.pos.x - cam.x, c.pos.y - cam.y, c.pos.z - cam.z);
                move(matrices, c, sign, t);
                Matrix4f m = matrices.peek().getPositionMatrix();
                Vector3f point = m.transformPosition(new Vector3f(c.middle));
                Vector3f n = m.transformDirection(new Vector3f(c.normal).mul(sign)).normalize();
                renderer.render(e, e.getYaw(), 1f, matrices,
                        layer -> ClipConsumer.wrap(layer, ctx.consumers().getBuffer(layer), point, n, edges, ember),
                        light);
                matrices.pop();
            }
            e.deathTime = death; e.hurtTime = hurt;
        }

        if (edges.isEmpty()) return;
        var vc = ctx.consumers().getBuffer(net.minecraft.client.render.RenderLayer.getLightning());
        Matrix4f identity = new Matrix4f(); // titik sudah dalam ruang kamera
        for (float[] s : edges) {
            Vec3d a = new Vec3d(s[0], s[1], s[2]), b = new Vec3d(s[3], s[4], s[5]);
            if (a.squaredDistanceTo(b) < 1e-6) continue;
            LaserClient.line(vc, identity, a, b, 0.04, 255, 130, 0, (int) (220 * s[6]));
            LaserClient.line(vc, identity, a, b, 0.015, 255, 235, 110, (int) (255 * s[6]));
        }
    }

    /** Potongan miring/datar: bagian atas merosot. Potongan tegak: kedua sisi roboh ke samping. */
    private static void move(net.minecraft.client.util.math.MatrixStack matrices, Corpse c, int sign, float t) {
        Vector3f side = new Vector3f(c.normal).mul(sign); // arah potongan ini
        float p = Math.min(1f, t / 20f);
        p = p * p; // mulai pelan lalu makin cepat
        Vector3f axis = new Vector3f(0, 1, 0).cross(side);
        if (Math.abs(c.normal.y) > 0.35f) {
            if (side.y < 0) return; // bagian bawah tetap berdiri
            // arah menurun di sepanjang bidang potong
            Vector3f down = new Vector3f(side).mul(side.y).sub(0, 1, 0);
            if (down.lengthSquared() < 0.04f) down.set(c.entity.getWidth() > 0.7f ? 0.5f : 0.3f, 0, 0);
            else down.normalize();
            float slide = p * c.entity.getWidth() * 0.6f;
            matrices.translate(down.x * slide, down.y * slide * 0.7f + 0.03, down.z * slide);
            axis = new Vector3f(0, 1, 0).cross(down);
            tilt(matrices, c.middle, axis, p * 0.45f);
        } else {
            matrices.translate(side.x * p * 0.15f, 0, side.z * p * 0.15f);
            tilt(matrices, new Vector3f(c.middle.x, 0, c.middle.z), axis, p * 1.2f);
        }
    }

    private static void tilt(net.minecraft.client.util.math.MatrixStack matrices, Vector3f pivot,
                             Vector3f axis, float angle) {
        if (axis.lengthSquared() < 1e-6f) return;
        axis.normalize();
        matrices.translate(pivot.x, pivot.y, pivot.z);
        matrices.multiply(new org.joml.Quaternionf().rotationAxis(angle, axis.x, axis.y, axis.z));
        matrices.translate(-pivot.x, -pivot.y, -pivot.z);
    }
}
