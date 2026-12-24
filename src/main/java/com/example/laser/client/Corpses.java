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
    private static final int LIFE = 40; // tick

    private static class Corpse {
        LivingEntity entity; Vec3d pos; Vector3f normal; int age;
    }
    private static final List<Corpse> LIST = new ArrayList<>();

    public static void add(LivingEntity e, Vector3f normal) {
        if (isHidden(e.getId())) return;
        Corpse c = new Corpse();
        c.entity = e; c.pos = e.getPos(); c.normal = normal;
        LIST.add(c);
    }

    public static boolean isHidden(int id) {
        for (Corpse c : LIST) if (c.entity.getId() == id) return true;
        return false;
    }

    public static void tick() {
        LIST.forEach(c -> c.age++);
        LIST.removeIf(c -> c.age > LIFE);
    }

    public static void clear() { LIST.clear(); }

    public static void render(WorldRenderContext ctx) {
        if (ctx.consumers() == null) return;
        var dispatcher = MinecraftClient.getInstance().getEntityRenderDispatcher();
        Vec3d cam = ctx.camera().getPos();
        var matrices = ctx.matrixStack();

        for (Corpse c : LIST) {
            LivingEntity e = c.entity;
            EntityRenderer<? super LivingEntity> renderer = dispatcher.getRenderer(e);
            float t = c.age + ctx.tickDelta();
            double gap = Math.min(t * 0.04, 0.6);
            double fall = Math.min(t * t * 0.0008, 0.4);
            int light = WorldRenderer.getLightmapCoordinates(ctx.world(), e.getBlockPos());

            // matikan animasi mati/merah selama menggambar
            int death = e.deathTime, hurt = e.hurtTime;
            e.deathTime = 0; e.hurtTime = 0;

            for (int sign = -1; sign <= 1; sign += 2) {
                matrices.push();
                matrices.translate(
                        c.pos.x - cam.x + c.normal.x * sign * gap,
                        c.pos.y - cam.y + c.normal.y * sign * gap - fall,
                        c.pos.z - cam.z + c.normal.z * sign * gap);
                Matrix4f m = matrices.peek().getPositionMatrix();
                Vector3f point = m.transformPosition(new Vector3f(0, e.getHeight() / 2, 0));
                Vector3f n = m.transformDirection(new Vector3f(c.normal).mul(sign)).normalize();
                renderer.render(e, e.getYaw(), 1f, matrices,
                        layer -> ClipConsumer.wrap(layer, ctx.consumers().getBuffer(layer), point, n),
                        light);
                matrices.pop();
            }
            e.deathTime = death; e.hurtTime = hurt;
        }
    }
}
