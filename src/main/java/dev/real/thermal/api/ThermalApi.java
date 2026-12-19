package dev.real.thermal.api;

import dev.real.thermal.HeatSimulation;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/** Temperatures are kelvin. Live field access and heat injection run on the server thread. */
public final class ThermalApi {
    private ThermalApi() {}

    public static double blockTemperatureK(Level level, BlockPos pos) {
        return HeatSimulation.sampleBlockC(level, pos) + 273.15;
    }

    public static double airTemperatureK(Level level, BlockPos pos) {
        return HeatSimulation.sampleAirC(level, pos) + 273.15;
    }

    public static double bodyTemperatureK(Player player) {
        return HeatSimulation.body(player) + 273.15;
    }

    public static double feelsLikeK(Player player) {
        return HeatSimulation.feelsLike(player) + 273.15;
    }

    public static double heatCapacityJK(BlockState state) { return HeatSimulation.material(state).heatCapacityJK(); }
    public static double conductivity(BlockState state) { return HeatSimulation.material(state).conductivity(); }
    public static double oxygenPercent(Level level, BlockPos pos) { return HeatSimulation.oxygenPercent(level, pos); }
    public static double co2Percent(Level level, BlockPos pos) { return HeatSimulation.co2Percent(level, pos); }
    public static double nitrogenPercent(Level level, BlockPos pos) { return HeatSimulation.nitrogenPercent(level, pos); }
    public static double waterGramsPerM3(Level level, BlockPos pos) { return HeatSimulation.waterGrams(level, pos); }
    public static double pressureKPa(Level level, BlockPos pos) { return HeatSimulation.pressureKPa(level, pos); }
    public static boolean isSealed(Level level, BlockPos pos) { return HeatSimulation.isSealed(level, pos); }

    /** Apply an external energy transfer in joules. Negative values remove heat. */
    public static void injectHeat(ServerLevel level, BlockPos pos, double joules) {
        HeatSimulation.inject(level, pos, joules);
    }

    /** Register during setup, before worlds tick. */
    public static void registerHeatSource(ResourceLocation id, HeatSource source) {
        HeatSimulation.registerHeatSource(id, source);
    }

    /** Register during setup. The most recently registered matching override is used. */
    public static void registerMaterial(MaterialThermal material) {
        HeatSimulation.registerMaterial(material);
    }

    public static void registerMaterialProvider(ThermalMaterialProvider provider) {
        HeatSimulation.registerMaterialProvider(provider);
    }

    public static void registerEnvironmentProvider(ThermalEnvironmentProvider provider) {
        HeatSimulation.registerEnvironment(provider);
    }

    public static void registerSettingsProvider(ThermalSettingsProvider provider) {
        HeatSimulation.registerSettings(provider);
    }
}

