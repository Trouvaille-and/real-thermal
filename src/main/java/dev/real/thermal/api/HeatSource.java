package dev.real.thermal.api;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

/** A local heat source. Return zero when the block is inactive. */
@FunctionalInterface
public interface HeatSource {
    double watts(ServerLevel level, BlockPos pos, BlockState state);
}
