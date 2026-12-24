package com.example.laser;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.BlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public class LaserMod implements ModInitializer {
    public static final Identifier FIRE = new Identifier("laser", "fire");
    public static final Identifier BEAM = new Identifier("laser", "beam");
    public static final Identifier SLICE = new Identifier("laser", "slice");
    public static final Identifier BURN = new Identifier("laser", "burn");
    public static final Identifier HEAT = new Identifier("laser", "heat");

    static final double RANGE = 64;

    private record BlockKey(ServerWorld world, BlockPos pos) {}
    private static class Heat { float progress; long lastHit; }
    private static class Cut {
        MobEntity mob; UUID player; Vec3d first, last, dir; int ticks; long lastHit;
    }

    private final Map<BlockKey, Heat> heats = new HashMap<>();
    private final Map<UUID, Cut> cuts = new HashMap<>();

    @Override
    public void onInitialize() {
        ServerPlayNetworking.registerGlobalReceiver(FIRE,
                (server, player, handler, buf, sender) -> server.execute(() -> fire(player)));
        ServerTickEvents.END_SERVER_TICK.register(this::tick);
    }

    /** Lama pemanasan (tick, 20 = 1 detik). Makin keras block, makin lama. */
    static float heatTime(float hardness) {
        if (hardness < 0) return 80; // bedrock
        return Math.min(60, 6 + hardness * 4);
    }

    private void fire(ServerPlayerEntity player) {
        if (player.isSpectator() || !player.isAlive()) return;
        ServerWorld world = player.getServerWorld();
        long now = world.getServer().getTicks();
        Vec3d eye = player.getEyePos();
        Vec3d dir = player.getRotationVec(1f);
        Vec3d far = eye.add(dir.multiply(RANGE));
        Vec3d end = far;

        BlockHitResult hit = world.raycast(new RaycastContext(eye, far,
                RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, player));
        if (hit.getType() != HitResult.Type.MISS) {
            end = hit.getPos();
            heatBlock(player, world, hit.getBlockPos(), now);
            world.spawnParticles(ParticleTypes.SMOKE, end.x, end.y, end.z, 2, 0.05, 0.05, 0.05, 0.01);
            world.spawnParticles(ParticleTypes.ELECTRIC_SPARK, end.x, end.y, end.z, 3, 0.05, 0.05, 0.05, 0.3);
        }

        Box area = new Box(eye, end).expand(1);
        for (MobEntity mob : world.getEntitiesByClass(MobEntity.class, area, MobEntity::isAlive)) {
            Optional<Vec3d> point = mob.getBoundingBox().expand(0.05).raycast(eye, end);
            if (point.isEmpty()) continue;
            Vec3d rel = point.get().subtract(mob.getPos());
            Cut cut = cuts.get(mob.getUuid());
            if (cut == null) {
                cut = new Cut();
                cut.mob = mob; cut.first = rel;
                cuts.put(mob.getUuid(), cut);
            }
            cut.player = player.getUuid(); cut.last = rel; cut.dir = dir;
            cut.lastHit = now; cut.ticks++;

            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeVarInt(mob.getId());
            buf.writeVector3f(rel.toVector3f());
            send(mob, BURN, buf);
            world.spawnParticles(ParticleTypes.SMOKE, point.get().x, point.get().y, point.get().z,
                    2, 0.03, 0.03, 0.03, 0.01);
        }

        if (now % 4 == 0) {
            world.playSound(null, player.getBlockPos(), SoundEvents.BLOCK_BEACON_POWER_SELECT,
                    SoundCategory.PLAYERS, 0.5f, 2f);
        }

        PacketByteBuf beam = PacketByteBufs.create();
        beam.writeVarInt(player.getId());
        beam.writeVector3f(end.toVector3f());
        send(player, BEAM, beam);
        ServerPlayNetworking.send(player, BEAM, PacketByteBufs.copy(beam));
    }

    private void heatBlock(ServerPlayerEntity player, ServerWorld world, BlockPos pos, long now) {
        if (!world.canPlayerModifyAt(player, pos)) return;
        BlockState state = world.getBlockState(pos);
        Heat heat = heats.computeIfAbsent(new BlockKey(world, pos.toImmutable()), k -> new Heat());
        if (heat.lastHit == now) return;
        heat.lastHit = now;
        heat.progress += 1f / heatTime(state.getHardness(world, pos));
        if (heat.progress >= 1f) {
            heats.remove(new BlockKey(world, pos));
            showHeat(world, pos, 0);
            world.breakBlock(pos, true, player);
            world.spawnParticles(ParticleTypes.LAVA, pos.getX() + 0.5, pos.getY() + 0.5,
                    pos.getZ() + 0.5, 8, 0.3, 0.3, 0.3, 0);
            world.playSound(null, pos, SoundEvents.BLOCK_FIRE_EXTINGUISH, SoundCategory.BLOCKS, 0.6f, 1.2f);
        } else {
            showHeat(world, pos, heat.progress);
        }
    }

    private void showHeat(ServerWorld world, BlockPos pos, float progress) {
        // retakan seperti saat memukul block
        world.setBlockBreakingInfo(-1 - (pos.hashCode() & 0xFFFFFF), pos,
                progress <= 0 ? -1 : (int) (progress * 10));
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeBlockPos(pos);
        buf.writeFloat(progress);
        for (ServerPlayerEntity p : PlayerLookup.tracking(world, pos)) {
            ServerPlayNetworking.send(p, HEAT, PacketByteBufs.copy(buf));
        }
    }

    private void tick(MinecraftServer server) {
        long now = server.getTicks();
        // block yang tidak dilaser lagi mendingin
        heats.entrySet().removeIf(entry -> {
            Heat h = entry.getValue();
            if (now - h.lastHit <= 10) return false;
            h.progress -= 0.04f;
            showHeat(entry.getKey().world(), entry.getKey().pos(), Math.max(0, h.progress));
            return h.progress <= 0;
        });

        cuts.values().removeIf(cut -> {
            if (!cut.mob.isAlive()) return true;
            boolean left = now - cut.lastHit > 2;                 // laser sudah lewat
            boolean across = cut.first.distanceTo(cut.last) > cut.mob.getWidth() * 1.1;
            if (!left && !across && cut.ticks < 20) return false;
            slice(server, cut);
            return true;
        });
    }

    private void slice(MinecraftServer server, Cut cut) {
        ServerPlayerEntity player = server.getPlayerManager().getPlayer(cut.player);
        if (player == null) return;
        Vec3d line = cut.last.subtract(cut.first); // garis yang digambar laser
        if (line.length() < 0.15) line = new Vec3d(0, 1, 0); // diam: belah tegak
        Vec3d normal = line.crossProduct(cut.dir);
        normal = normal.lengthSquared() < 1e-6 ? new Vec3d(1, 0, 0) : normal.normalize();
        Vec3d middle = cut.first.add(cut.last).multiply(0.5);

        cut.mob.damage(player.getDamageSources().playerAttack(player), Float.MAX_VALUE);
        if (cut.mob.isAlive()) return;

        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeVarInt(cut.mob.getId());
        buf.writeVector3f(normal.toVector3f());
        buf.writeVector3f(middle.toVector3f());
        send(cut.mob, SLICE, buf);
    }

    private static void send(Entity around, Identifier id, PacketByteBuf buf) {
        for (ServerPlayerEntity p : PlayerLookup.tracking(around)) {
            if (p != around) ServerPlayNetworking.send(p, id, PacketByteBufs.copy(buf));
        }
    }
}
