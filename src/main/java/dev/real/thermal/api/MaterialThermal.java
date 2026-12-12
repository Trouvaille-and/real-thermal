package dev.real.thermal.api;

import java.util.Objects;
import java.util.function.Predicate;
import net.minecraft.world.level.block.state.BlockState;

/** Effective heat capacity (J/K), conductivity (W/(m K)) and density (kg/m³). */
public record MaterialThermal(Predicate<BlockState> matches, double heatCapacityJK,
        double conductivity, double densityKgM3) {
    public MaterialThermal {
        Objects.requireNonNull(matches);
        if (!positive(heatCapacityJK) || !positive(conductivity) || !positive(densityKgM3)) {
            throw new IllegalArgumentException("Material properties must be positive and finite");
        }
    }

    private static boolean positive(double value) {
        return Double.isFinite(value) && value > 0;
    }
}
