package dev.real.thermal.api;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

/** Optional boundary conditions for climate, clothing and activity. */
public interface ThermalEnvironmentProvider {
    ResourceLocation id();
    int priority();
    boolean appliesTo(Level level);
    double ambientTemperatureK(Level level, BlockPos pos);

    default double windMetersPerSecond(Level level, BlockPos pos) { return 0; }
    default double cloudFraction(Level level, BlockPos pos) { return 0; }
    default double bodyTemperatureOffsetK(Player player) { return 0; }
    default double authoritativeBodyTemperatureK(Player player) { return Double.NaN; }
}
