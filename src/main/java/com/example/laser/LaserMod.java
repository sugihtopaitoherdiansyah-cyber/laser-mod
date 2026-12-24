package com.example.laser;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class LaserMod implements ModInitializer {
    public static final Identifier FIRE = new Identifier("laser", "fire");
    public static final Identifier BEAM = new Identifier("laser", "beam");
    public static final Identifier SLICE = new Identifier("laser", "slice");

    static final double RANGE = 64;          // jarak laser
    static final int BLOCKS_PER_TICK = 3;    // jumlah block ditembus per tick
    static final boolean DROP_BLOCKS = true; // block jatuh jadi item

    private final Map<UUID, Vec3d> lastLook = new HashMap<>();

    @Override
    public void onInitialize() {
        ServerPlayNetworking.registerGlobalReceiver(FIRE,
                (server, player, handler, buf, sender) -> server.execute(() -> fire(player)));
    }

    private void fire(ServerPlayerEntity player) {
        if (player.isSpectator() || !player.isAlive()) return;
        ServerWorld world = player.getServerWorld();
        Vec3d eye = player.getEyePos();
        Vec3d dir = player.getRotationVec(1f);
        Vec3d far = eye.add(dir.multiply(RANGE));
        Vec3d end = far;

        for (int i = 0; i < BLOCKS_PER_TICK; i++) {
            BlockHitResult hit = world.raycast(new RaycastContext(eye, far,
                    RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, player));
            if (hit.getType() == HitResult.Type.MISS) { end = far; break; }
            end = hit.getPos();
            if (!world.canPlayerModifyAt(player, hit.getBlockPos())) break;
            // breakBlock juga menghancurkan bedrock, barrier, obsidian, dll.
            if (!world.breakBlock(hit.getBlockPos(), DROP_BLOCKS, player)) break;
        }

        // arah irisan: mengikuti arah sapuan pandangan
        Vec3d prev = lastLook.put(player.getUuid(), dir);
        Vec3d sweep = prev == null ? Vec3d.ZERO : dir.subtract(prev);
        double len = sweep.length();
        if (len < 0.01 || len > 0.6) sweep = new Vec3d(0, 1, 0); // diam: potong tegak
        Vec3d normal = dir.crossProduct(sweep);
        normal = normal.lengthSquared() < 1e-6 ? new Vec3d(1, 0, 0) : normal.normalize();

        Box area = new Box(eye, end).expand(1);
        for (MobEntity mob : world.getEntitiesByClass(MobEntity.class, area, MobEntity::isAlive)) {
            Box box = mob.getBoundingBox().expand(0.15);
            if (!box.contains(eye) && box.raycast(eye, end).isEmpty()) continue;
            mob.damage(player.getDamageSources().playerAttack(player), Float.MAX_VALUE);
            if (mob.isAlive()) continue;

            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeVarInt(mob.getId());
            buf.writeVector3f(normal.toVector3f());
            for (ServerPlayerEntity p : PlayerLookup.tracking(mob)) {
                ServerPlayNetworking.send(p, SLICE, PacketByteBufs.copy(buf));
            }
            world.spawnParticles(new DustParticleEffect(new Vector3f(0.6f, 0f, 0f), 1.5f),
                    mob.getX(), mob.getBodyY(0.5), mob.getZ(), 40, 0.3, 0.3, 0.3, 0);
        }

        world.spawnParticles(ParticleTypes.SMOKE, end.x, end.y, end.z, 4, 0.1, 0.1, 0.1, 0.02);
        if (world.getTime() % 4 == 0) {
            world.playSound(null, player.getBlockPos(), SoundEvents.BLOCK_BEACON_POWER_SELECT,
                    SoundCategory.PLAYERS, 0.5f, 2f);
        }

        PacketByteBuf beam = PacketByteBufs.create();
        beam.writeVarInt(player.getId());
        beam.writeVector3f(end.toVector3f());
        ServerPlayNetworking.send(player, BEAM, PacketByteBufs.copy(beam));
        for (ServerPlayerEntity p : PlayerLookup.tracking(player)) {
            if (p != player) ServerPlayNetworking.send(p, BEAM, PacketByteBufs.copy(beam));
        }
    }
}
