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
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.RenderLayer;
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
            renderBeams(context);
        });
    }

    private void renderBeams(WorldRenderContext ctx) {
        if (beams.isEmpty() || ctx.consumers() == null) return;
        Vec3d cam = ctx.camera().getPos();
        VertexConsumer vc = ctx.consumers().getBuffer(RenderLayer.getLightning());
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

            for (int s = -1; s <= 1; s += 2) { // dua mata
                Vec3d face = eye.add(look.multiply(0.27)).add(side.multiply(0.12 * s));
                Vec3d start = firstPerson ? face.add(0, -0.12, 0) : face;
                line(vc, m, start, beam.end(), 0.11 * pulse, 120, 0, 0, 40);     // aura
                line(vc, m, start, beam.end(), 0.065 * pulse, 255, 10, 0, 90);   // merah
                line(vc, m, start, beam.end(), 0.032, 255, 80, 40, 180);         // oranye
                line(vc, m, start, beam.end(), 0.012, 255, 240, 225, 255);       // inti putih
                for (int i = 0; i < 24; i++) { // percikan energi berputar di sekitar laser
                    Vec3d path = beam.end().subtract(start);
                    double f = ((i / 24.0) + time * 0.04) % 1.0;
                    double angle = i * 2.4 + time * 0.9;
                    Vec3d off = side.multiply(Math.cos(angle) * 0.09).add(up.multiply(Math.sin(angle) * 0.09));
                    Vec3d p0 = start.add(path.multiply(f)).add(off);
                    line(vc, m, p0, p0.add(path.normalize().multiply(0.25)), 0.008, 255, 120, 60, 200);
                }
                if (!firstPerson) { // mata menyala
                    Effects.glow(vc, m, face, side, up, 0.11, 255, 0, 0, 70);
                    Effects.glow(vc, m, face.add(look.multiply(0.003)), side, up, 0.055, 255, 40, 20, 180);
                    Effects.glow(vc, m, face.add(look.multiply(0.006)), side, up, 0.028, 255, 235, 220, 255);
                }
            }
            // kilatan di titik kena
            double flash = 0.12 * pulse;
            line(vc, m, beam.end().add(-flash, 0, 0), beam.end().add(flash, 0, 0), 0.05, 255, 120, 30, 150);
            line(vc, m, beam.end().add(0, -flash, 0), beam.end().add(0, flash, 0), 0.05, 255, 120, 30, 150);
            line(vc, m, beam.end().add(0, 0, -flash), beam.end().add(0, 0, flash), 0.05, 255, 120, 30, 150);
        });
        matrices.pop();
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
