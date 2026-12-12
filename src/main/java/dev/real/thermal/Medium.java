package dev.real.thermal;

import dev.real.thermal.api.MaterialThermal;
import net.minecraft.world.level.block.state.BlockState;
import java.util.function.Predicate;

/** Lumped active surface layer, rather than the full structural volume of a block. */
enum Medium {
    AIR(1200, 0.026, 1.2, 35), WATER(4186000, 0.60, 1000, 1800),
    SOLID(2400, 2.2, 2400, 150), METAL(4500, 45, 7850, 220),
    WOOD(1600, 0.15, 650, 150), INSULATION(700, 0.04, 35, 180);

    final double capacity;
    final double conductivity;
    final double density;
    final double idleSeconds;

    Medium(double capacity, double conductivity, double density, double idleSeconds) {
        this.capacity = capacity;
        this.conductivity = conductivity;
        this.density = density;
        this.idleSeconds = idleSeconds;
    }

    MaterialThermal material(Predicate<BlockState> matches) {
        return new MaterialThermal(matches, capacity, conductivity, density);
    }
}
