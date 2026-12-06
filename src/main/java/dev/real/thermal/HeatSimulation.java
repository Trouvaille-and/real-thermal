package dev.real.thermal;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

final class HeatSimulation {
    private static final String BODY_KEY = "real_thermal_body_c";
    private static final int DISCOVERY_RADIUS = 10;
    private static final int FIRES_PER_PLAYER = 8;

    static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.players().isEmpty()) return;
        long now = level.getGameTime();
        if (now % ThermalField.PERIOD != 0 || !level.tickRateManager().runsNormally()) return;
        ThermalData data = ThermalData.get(level);
        Set<BlockPos> fires = new HashSet<>();
        for (ServerPlayer player : level.players()) discover(level, player.blockPosition(), fires);

        // Overlapping fires influence a cell through the closest source; players share the field.
        Map<Long, Integer> nearest = new HashMap<>();
        int r = ThermalField.RADIUS;
        for (BlockPos fire : fires) {
            for (BlockPos pos : BlockPos.betweenClosed(fire.offset(-r, -r, -r), fire.offset(r, r, r))) {
                int distance = (int) pos.distSqr(fire);
                if (distance <= r * r) nearest.merge(pos.asLong(), distance, Math::min);
            }
        }
        nearest.forEach((key, distance) -> {
            BlockPos pos = BlockPos.of(key);
            LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null || level.isOutsideBuildHeight(pos)) return;
            BlockState state = chunk.getBlockState(pos);
            data.field.heat(key, blockKey(state), medium(state), ThermalField.sourceExcess(distance), now);
        });
        boolean pruned = now % 600 == 0 && data.field.prune(now);
        if (!nearest.isEmpty() || pruned) data.setDirty();
        for (ServerPlayer player : level.players()) {
            BlockPos eye = BlockPos.containing(player.getEyePosition());
            double environment = temperature(level, eye, level.getBlockState(eye));
            player.getPersistentData().putDouble(BODY_KEY, ThermalField.bodyStep(body(player), environment));
        }
    }

    private record Candidate(BlockPos pos, int distance) {}
    private static final Comparator<Candidate> NEAREST = Comparator.comparingInt(Candidate::distance)
            .thenComparingLong(candidate -> candidate.pos.asLong());

    private static void discover(ServerLevel level, BlockPos center, Set<BlockPos> result) {
        int r = DISCOVERY_RADIUS;
        BlockPos low = center.offset(-r, -r, -r);
        BlockPos high = center.offset(r, r, r);
        PriorityQueue<Candidate> closest = new PriorityQueue<>(NEAREST.reversed());
        for (int cx = low.getX() >> 4; cx <= high.getX() >> 4; cx++) {
            for (int cz = low.getZ() >> 4; cz <= high.getZ() >> 4; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                int x0 = cx << 4;
                int z0 = cz << 4;
                int minY = Math.max(level.getMinBuildHeight(), low.getY());
                int maxY = Math.min(level.getMaxBuildHeight() - 1, high.getY());
                for (int sy = minY >> 4; sy <= maxY >> 4; sy++) {
                    LevelChunkSection section = chunk.getSection(level.getSectionIndexFromSectionY(sy));
                    if (!section.maybeHas(HeatSimulation::isLit)) continue;
                    BlockPos start = new BlockPos(Math.max(x0, low.getX()), Math.max(sy << 4, minY),
                            Math.max(z0, low.getZ()));
                    BlockPos end = new BlockPos(Math.min(x0 + 15, high.getX()), Math.min((sy << 4) + 15, maxY),
                            Math.min(z0 + 15, high.getZ()));
                    for (BlockPos pos : BlockPos.betweenClosed(start, end)) {
                        if (!isLit(section.getBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15))) continue;
                        int distance = (int) center.distSqr(pos);
                        if (distance > r * r) continue;
                        Candidate candidate = new Candidate(pos.immutable(), distance);
                        if (closest.size() < FIRES_PER_PLAYER) closest.add(candidate);
                        else if (NEAREST.compare(candidate, closest.element()) < 0) {
                            closest.remove();
                            closest.add(candidate);
                        }
                    }
                }
            }
        }
        closest.forEach(candidate -> result.add(candidate.pos));
    }

    private static boolean isLit(BlockState state) {
        return state.getBlock() instanceof CampfireBlock && state.getValue(CampfireBlock.LIT);
    }

    private static String blockKey(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
    }

    private static Medium medium(BlockState state) {
        if (state.isAir()) return Medium.AIR;
        if (state.getBlock() instanceof LiquidBlock) return Medium.WATER;
        if (state.is(BlockTags.LOGS) || state.is(BlockTags.PLANKS)) return Medium.WOOD;
        if (state.is(Blocks.COPPER_BLOCK) || state.is(Blocks.IRON_BLOCK) || state.is(Blocks.GOLD_BLOCK))
            return Medium.METAL;
        return Medium.SOLID;
    }

    static double body(ServerPlayer player) {
        return player.getPersistentData().contains(BODY_KEY) ? player.getPersistentData().getDouble(BODY_KEY) : 36.8;
    }

    static double temperature(ServerLevel level, BlockPos pos, BlockState state) {
        if (isLit(state)) return 480;
        if (state.is(Blocks.LAVA)) return 950;
        double background = background(level, pos);
        if (state.is(Blocks.WATER)) background = Math.max(0.2, background);
        // Match the simulation clock even if readings arrive between server updates.
        long lastStep = level.getGameTime() / ThermalField.PERIOD * ThermalField.PERIOD;
        return background + ThermalData.get(level).field.excess(pos.asLong(), blockKey(state), lastStep);
    }

    private static double background(ServerLevel level, BlockPos pos) {
        if (level.dimension() == Level.NETHER) return 43;
        if (level.dimension() == Level.END) return 3;
        double base = 4 + 20 * level.getBiome(pos).value().getBaseTemperature();
        double daylight = Math.cos((level.getDayTime() % 24000L - 6000) * Math.PI / 12000);
        return base + 5 * daylight - Math.max(0, pos.getY() - 80) * 0.07;
    }
}
