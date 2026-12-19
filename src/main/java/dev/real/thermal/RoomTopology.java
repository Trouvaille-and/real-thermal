package dev.real.thermal;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.FireBlock;
import net.minecraft.world.level.block.SoulFireBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

final class RoomTopology {
    private static final int MAX_DEPTH = 16;
    private static final int MAX_ROOM_CELLS = 4096;
    private static final int MAX_SEARCH_CELLS = 8192;
    private static final Room OPEN = new Room(false, LongList.of());
    private final Long2ObjectOpenHashMap<Room> cache = new Long2ObjectOpenHashMap<>();
    private long cacheTick = Long.MIN_VALUE;
    private int searched;

    record Room(boolean sealed, LongList cells) {}

    static boolean gasCell(ServerLevel level, BlockPos pos, BlockState state) {
        if (state == null || !state.getFluidState().isEmpty()) return false;
        if (state.isAir() || state.getBlock() instanceof CampfireBlock
                || state.getBlock() instanceof FireBlock || state.getBlock() instanceof SoulFireBlock) return true;
        if (state.getBlock() instanceof DoorBlock || state.getBlock() instanceof TrapDoorBlock
                || state.getBlock() instanceof FenceGateBlock) return state.getValue(BlockStateProperties.OPEN);
        return !state.isCollisionShapeFullBlock(level, pos);
    }

    void invalidate() {
        cache.clear();
    }

    Room find(ServerLevel level, BlockPos start, ThermalData data) {
        long now = level.getGameTime();
        if (now != cacheTick) {
            cacheTick = now;
            searched = 0;
            cache.clear();
        }
        long startKey = start.asLong();
        Room cached = cache.get(startKey);
        if (cached != null) return cached;
        if (!gasCell(level, start, HeatSimulation.loadedState(level, start))) return OPEN;
        if (HeatSimulation.exposed(level, start)) return OPEN;
        if (searched >= MAX_SEARCH_CELLS) {
            data.degraded();
            return OPEN;
        }

        LongArrayList cells = new LongArrayList();
        LongOpenHashSet visited = new LongOpenHashSet();
        cells.add(startKey);
        visited.add(startKey);
        int depth = 0;
        int layerEnd = cells.size();
        for (int i = 0; i < cells.size(); i++) {
            if (i == layerEnd) {
                depth++;
                layerEnd = cells.size();
            }
            BlockPos pos = BlockPos.of(cells.getLong(i));
            for (Direction face : HeatSimulation.FACES) {
                BlockPos next = pos.relative(face);
                if (!visited.add(next.asLong())) continue;
                searched++;
                if (searched >= MAX_SEARCH_CELLS || cells.size() >= MAX_ROOM_CELLS) {
                    data.degraded();
                    cells.forEach((long cell) -> cache.put(cell, OPEN));
                    return OPEN;
                }
                BlockState state = HeatSimulation.loadedState(level, next);
                if (state == null) {
                    cells.forEach((long cell) -> cache.put(cell, OPEN));
                    return OPEN;
                }
                if (!gasCell(level, next, state)) continue;
                if (depth >= MAX_DEPTH || HeatSimulation.exposed(level, next)) {
                    cells.forEach((long cell) -> cache.put(cell, OPEN));
                    return OPEN;
                }
                cells.add(next.asLong());
            }
        }
        Room sealed = new Room(true, cells);
        cells.forEach((long cell) -> cache.put(cell, sealed));
        return sealed;
    }
}

