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
        });

        ClientPlayNetworking.registerGlobalReceiver(LaserMod.BEAM, (client, handler, buf, sender) -> {
            int id = buf.readVarInt();
            Vector3f e = buf.readVector3f();
            client.execute(() -> beams.put(id, new Beam(new Vec3d(e.x, e.y, e.z), 3)));
        });

        ClientPlayNetworking.registerGlobalReceiver(LaserMod.SLICE, (client, handler, buf, sender) -> {
            int id = buf.readVarInt();
            Vector3f n = buf.readVector3f();
            client.execute(() -> {
                if (client.world != null && client.world.getEntityById(id) instanceof LivingEntity e) {
                    Corpses.add(e, n);
                }
            });
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            beams.clear();
            Corpses.clear();
        });

        WorldRenderEvents.AFTER_ENTITIES.register(context -> {
            Corpses.render(context);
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
            for (int s = -1; s <= 1; s += 2) { // dua mata
                Vec3d start = eye.add(look.multiply(0.3)).add(side.multiply(0.12 * s)).add(0, -0.08, 0);
                line(vc, m, start, beam.end(), 0.06, 255, 20, 20, 110); // cahaya luar
                line(vc, m, start, beam.end(), 0.02, 255, 190, 190, 255); // inti
            }
        });
        matrices.pop();
    }

    private static void line(VertexConsumer vc, Matrix4f m, Vec3d a, Vec3d b, double w,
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
