package com.example.laser.client;

import com.example.laser.LaserMod;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

import java.util.HashMap;
import java.util.Map;

public class LaserClient implements ClientModInitializer {
    static final double LEBAR = 1.0; // perbesar untuk laser lebih lebar, mis. 1.4
    private record Beam(Vec3d end, int ttl) {}
    private final Map<Integer, Beam> beams = new HashMap<>();

    @Override
    public void onInitializeClient() {
        KeyBinding key = KeyBindingHelper.registerKeyBinding(
                new KeyBinding("key.laser.fire", GLFW.GLFW_KEY_R, "category.laser"));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.world == null || client.isPaused()) return;
            if (key.isPressed() && client.player != null) {
                ClientPlayNetworking.send(LaserMod.FIRE, PacketByteBufs.create());
                beams.put(client.player.getId(),
                        new Beam(client.player.raycast(64, 1f, false).getPos(), 3));
            }
            beams.replaceAll((id, b) -> new Beam(b.end(), b.ttl() - 1));
            beams.values().removeIf(b -> b.ttl() <= 0);
            Corpses.tick();
            Effects.tick();
        });

        ClientPlayNetworking.registerGlobalReceiver(LaserMod.BEAM, (client, handler, buf, sender) -> {
            int id = buf.readVarInt();
            Vector3f e = buf.readVector3f();
            client.execute(() -> beams.put(id, new Beam(new Vec3d(e.x, e.y, e.z), 3)));
        });

        ClientPlayNetworking.registerGlobalReceiver(LaserMod.SLICE, (client, handler, buf, sender) -> {
            int id = buf.readVarInt();
            Vector3f n = buf.readVector3f();
            Vector3f middle = buf.readVector3f();
            client.execute(() -> {
                if (client.world != null && client.world.getEntityById(id) instanceof LivingEntity e) {
                    Corpses.add(e, n, middle);
                    Effects.removeBurn(id);
                }
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(LaserMod.BURN, (client, handler, buf, sender) -> {
            int id = buf.readVarInt();
            Vector3f p = buf.readVector3f();
            client.execute(() -> Effects.addBurn(id, new Vec3d(p.x, p.y, p.z)));
        });

        ClientPlayNetworking.registerGlobalReceiver(LaserMod.HEAT, (client, handler, buf, sender) -> {
            var pos = buf.readBlockPos();
            float progress = buf.readFloat();
            client.execute(() -> Effects.setHeat(pos, progress));
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            beams.clear();
            Corpses.clear();
            Effects.clear();
        });

        WorldRenderEvents.AFTER_ENTITIES.register(context -> {
            Corpses.render(context);
            Effects.render(context);
        });
        // laser digambar paling akhir supaya tidak menutupi badan player
        WorldRenderEvents.AFTER_TRANSLUCENT.register(this::renderBeams);
    }

    private void renderBeams(WorldRenderContext ctx) {
        if (beams.isEmpty()) return;
        Vec3d cam = ctx.camera().getPos();
        // warna solid (bukan aditif) agar tetap jelas di salju dan siang hari
        RenderSystem.setShader(GameRenderer::getPositionColorProgram);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder vc = tessellator.getBuffer();
        vc.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
        var matrices = ctx.matrixStack();
        matrices.push();
        matrices.translate(-cam.x, -cam.y, -cam.z);
        Matrix4f m = matrices.peek().getPositionMatrix();

        beams.forEach((id, beam) -> {
            Entity shooter = ctx.world().getEntityById(id);
            if (shooter == null) return;
            Vec3d eye = shooter.getCameraPosVec(ctx.tickDelta());
            Vec3d look = shooter.getRotationVec(ctx.tickDelta());
            Vec3d side = look.crossProduct(new Vec3d(0, 1, 0));
            if (side.lengthSquared() < 1e-6) side = new Vec3d(1, 0, 0);
            side = side.normalize();
            Vec3d up = side.crossProduct(look).normalize();
            float time = ctx.world().getTime() + ctx.tickDelta();
            double pulse = 1 + 0.18 * Math.sin(time * 1.7);
            var client = net.minecraft.client.MinecraftClient.getInstance();
            boolean firstPerson = shooter == client.player && client.options.getPerspective().isFirstPerson();

            // laser sendiri dihitung tiap frame supaya tidak tertinggal
            Vec3d end = shooter == client.player
                    ? client.player.raycast(64, ctx.tickDelta(), false).getPos() : beam.end();

            for (int s = -1; s <= 1; s += 2) { // dua mata
                Vec3d face = eye.add(look.multiply(0.29)).add(side.multiply(0.12 * s));
                Vec3d start = firstPerson ? face.add(0, -0.12, 0) : face;
                // kamera depan: laser menyebar ke kiri & kanan (tampilan sinematik)
                boolean cinema = shooter == client.player && client.options.getPerspective().isFrontView();
                Vec3d tip = cinema
                        ? face.add(side.multiply(s * 40).add(look.multiply(2)))
                        : end;
                double k = firstPerson ? 0.3 : 1; // di first person dikecilkan agar layar tidak tertutup
                double w = LEBAR * k;
                soft(vc, m, cam, start, tip, 1.10 * pulse * w, 255, 60, 0, 60);    // pendar oranye-merah
                soft(vc, m, cam, start, tip, 0.70 * pulse * w, 255, 110, 0, 140);  // oranye
                soft(vc, m, cam, start, tip, 0.36 * w, 255, 205, 50, 230);         // kuning
                soft(vc, m, cam, start, tip, 0.15 * w, 255, 252, 220, 255);        // inti putih
                soft(vc, m, cam, start, start.add(tip.subtract(start).normalize().multiply(0.5)),
                        0.3 * w, 255, 40, 170, 200);                               // pink di dekat mata
                for (int i = 0; i < 24; i++) { // percikan energi berputar di sekitar laser
                    Vec3d path = tip.subtract(start);
                    double f = ((i / 24.0) + time * 0.04) % 1.0;
                    double angle = i * 2.4 + time * 0.9;
                    Vec3d off = side.multiply(Math.cos(angle) * 0.09).add(up.multiply(Math.sin(angle) * 0.09));
                    Vec3d p0 = start.add(path.multiply(f)).add(off);
                    line(vc, m, p0, p0.add(path.normalize().multiply(0.25)), 0.008, 255, 120, 60, 200);
                }
                if (!firstPerson) { // mata menyala
                    // kecil saja supaya kepala tetap kelihatan
                    Effects.glow(vc, m, face, side, up, 0.075, 255, 0, 120, 70);
                    Effects.glow(vc, m, face.add(look.multiply(0.003)), side, up, 0.045, 255, 30, 90, 230);
                    Effects.glow(vc, m, face.add(look.multiply(0.006)), side, up, 0.02, 255, 220, 200, 255);
                }
            }
            // kilatan di titik kena
            double flash = 0.12 * pulse;
            line(vc, m, end.add(-flash, 0, 0), end.add(flash, 0, 0), 0.05, 255, 120, 30, 150);
            line(vc, m, end.add(0, -flash, 0), end.add(0, flash, 0), 0.05, 255, 120, 30, 150);
            line(vc, m, end.add(0, 0, -flash), end.add(0, 0, flash), 0.05, 255, 120, 30, 150);
        });
        matrices.pop();
        tessellator.draw();
        RenderSystem.enableCull();
        RenderSystem.depthMask(true);
        RenderSystem.disableBlend();
    }

    /** Pita cahaya yang selalu menghadap kamera: terang di tengah, pudar di tepi. */
    private static void soft(VertexConsumer vc, Matrix4f m, Vec3d cam, Vec3d a, Vec3d b, double width,
                             int r, int g, int bl, int alpha) {
        Vec3d whole = b.subtract(a);
        double length = whole.length();
        if (length < 0.01) return;
        Vec3d d = whole.multiply(1 / length);
        double done = 0, step = 0.25;
        while (done < length) {
            double next = Math.min(length, done + step);
            Vec3d p = a.add(d.multiply(done)), q = a.add(d.multiply(next));
            Vec3d sp = spread(d, cam, p, width * grow(done));
            Vec3d sq = spread(d, cam, q, width * grow(next));
            for (int s = -1; s <= 1; s += 2) {
                Vec3d pe = p.add(sp.multiply(s)), qe = q.add(sq.multiply(s));
                Vec3d[] v = {p, q, qe, pe};
                int near = (int) (alpha * fade(cam, p)), far = (int) (alpha * fade(cam, q));
                int[] al = {near, far, 0, 0};
                for (int i = 0; i < 4; i++) vertex(vc, m, v[i], r, g, bl, al[i]);
                for (int i = 3; i >= 0; i--) vertex(vc, m, v[i], r, g, bl, al[i]);
            }
            done = next;
            step = Math.min(step * 1.6, 4);
        }
    }

    private static double fade(Vec3d cam, Vec3d p) {
        return Math.max(0.15, Math.min(1, cam.distanceTo(p) / 5));
    }

    private static double grow(double distance) { // tipis di mata, melebar menjauh
        return Math.min(1, 0.12 + distance / 4);
    }

    private static Vec3d spread(Vec3d d, Vec3d cam, Vec3d p, double width) {
        Vec3d side = d.crossProduct(cam.subtract(p));
        return side.lengthSquared() < 1e-8 ? Vec3d.ZERO : side.normalize().multiply(width);
    }

    static void line(VertexConsumer vc, Matrix4f m, Vec3d a, Vec3d b, double w,
                             int r, int g, int bl, int alpha) {
        Vec3d d = b.subtract(a).normalize();
        Vec3d u = d.crossProduct(new Vec3d(0, 1, 0));
        if (u.lengthSquared() < 1e-6) u = new Vec3d(1, 0, 0);
        u = u.normalize().multiply(w);
        Vec3d v = d.crossProduct(u).normalize().multiply(w);
        for (Vec3d o : new Vec3d[]{u, v}) {
            Vec3d[] q = {a.add(o), b.add(o), b.subtract(o), a.subtract(o)};
            for (int i = 0; i < 4; i++) vertex(vc, m, q[i], r, g, bl, alpha);
            for (int i = 3; i >= 0; i--) vertex(vc, m, q[i], r, g, bl, alpha); // sisi belakang
        }
    }

    private static void vertex(VertexConsumer vc, Matrix4f m, Vec3d p, int r, int g, int b, int a) {
        vc.vertex(m, (float) p.x, (float) p.y, (float) p.z).color(r, g, b, a).next();
    }
}
