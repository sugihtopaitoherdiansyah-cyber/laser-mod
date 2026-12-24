package com.example.laser.client;

import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Block memanas dan garis bakar pada mob yang sedang dilaser. */
public class Effects {
    private static class Burn { final List<Vec3d> points = new ArrayList<>(); int age; }
    private static final Map<Integer, Burn> BURNS = new HashMap<>();
    private static final Map<BlockPos, Float> HEATS = new HashMap<>();

    static void addBurn(int id, Vec3d point) {
        Burn b = BURNS.computeIfAbsent(id, k -> new Burn());
        b.points.add(point);
        b.age = 0;
    }
    static void removeBurn(int id) { BURNS.remove(id); }
    static void setHeat(BlockPos pos, float progress) {
        if (progress <= 0) HEATS.remove(pos);
        else HEATS.put(pos, progress);
    }
    static void tick() { BURNS.values().removeIf(b -> ++b.age > 40); }
    static void clear() { BURNS.clear(); HEATS.clear(); }

    static void render(WorldRenderContext ctx) {
        if (ctx.consumers() == null || (BURNS.isEmpty() && HEATS.isEmpty())) return;
        Vec3d cam = ctx.camera().getPos();
        VertexConsumer vc = ctx.consumers().getBuffer(RenderLayer.getLightning());
        var matrices = ctx.matrixStack();
        matrices.push();
        matrices.translate(-cam.x, -cam.y, -cam.z);
        Matrix4f m = matrices.peek().getPositionMatrix();

        HEATS.forEach((pos, heat) -> {
            VoxelShape shape = ctx.world().getBlockState(pos).getOutlineShape(ctx.world(), pos);
            if (shape.isEmpty()) return;
            Box box = shape.getBoundingBox().offset(pos).expand(0.004);
            // merah gelap -> oranye -> kuning
            int g = (int) (210 * heat * heat);
            int b = (int) (90 * heat * heat * heat);
            cube(vc, m, box, 255, g, b, (int) (40 + 170 * heat));
            cube(vc, m, box.expand(0.03 + 0.04 * heat), 255, g / 2, 0, (int) (60 * heat));
        });

        BURNS.forEach((id, burn) -> {
            Entity e = ctx.world().getEntityById(id);
            if (e == null) return;
            Vec3d base = e.getLerpedPos(ctx.tickDelta());
            for (int i = 0; i < burn.points.size(); i++) {
                Vec3d a = base.add(burn.points.get(Math.max(0, i - 1)));
                Vec3d b = base.add(burn.points.get(i));
                if (a.squaredDistanceTo(b) < 1e-5) b = a.add(0, 0.03, 0);
                LaserClient.line(vc, m, a, b, 0.035, 255, 80, 0, 160);
                LaserClient.line(vc, m, a, b, 0.012, 255, 230, 150, 255);
            }
        });
        matrices.pop();
    }

    static void glow(VertexConsumer vc, Matrix4f m, Vec3d c, Vec3d side, Vec3d up, double size,
                     int r, int g, int b, int a) {
        Vec3d s = side.multiply(size), u = up.multiply(size * 0.6);
        quad(vc, m, c.subtract(s).subtract(u), c.add(s).subtract(u), c.add(s).add(u), c.subtract(s).add(u),
                r, g, b, a);
    }

    private static void cube(VertexConsumer vc, Matrix4f m, Box x, int r, int g, int b, int a) {
        Vec3d p000 = new Vec3d(x.minX, x.minY, x.minZ), p100 = new Vec3d(x.maxX, x.minY, x.minZ);
        Vec3d p010 = new Vec3d(x.minX, x.maxY, x.minZ), p110 = new Vec3d(x.maxX, x.maxY, x.minZ);
        Vec3d p001 = new Vec3d(x.minX, x.minY, x.maxZ), p101 = new Vec3d(x.maxX, x.minY, x.maxZ);
        Vec3d p011 = new Vec3d(x.minX, x.maxY, x.maxZ), p111 = new Vec3d(x.maxX, x.maxY, x.maxZ);
        quad(vc, m, p000, p100, p110, p010, r, g, b, a);
        quad(vc, m, p001, p101, p111, p011, r, g, b, a);
        quad(vc, m, p000, p001, p011, p010, r, g, b, a);
        quad(vc, m, p100, p101, p111, p110, r, g, b, a);
        quad(vc, m, p010, p110, p111, p011, r, g, b, a);
        quad(vc, m, p000, p100, p101, p001, r, g, b, a);
    }

    private static void quad(VertexConsumer vc, Matrix4f m, Vec3d a, Vec3d b, Vec3d c, Vec3d d,
                             int r, int g, int bl, int al) {
        Vec3d[] q = {a, b, c, d};
        for (int i = 0; i < 4; i++) put(vc, m, q[i], r, g, bl, al);
        for (int i = 3; i >= 0; i--) put(vc, m, q[i], r, g, bl, al);
    }

    private static void put(VertexConsumer vc, Matrix4f m, Vec3d p, int r, int g, int b, int a) {
        vc.vertex(m, (float) p.x, (float) p.y, (float) p.z).color(r, g, b, a).next();
    }
}
