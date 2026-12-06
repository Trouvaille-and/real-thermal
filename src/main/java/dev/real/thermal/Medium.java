package dev.real.thermal;

/** Thermal response times in game seconds, and equilibrium temperature rise. */
enum Medium {
    AIR(3, 0.8), WATER(90, 0.85), SOLID(38, 1), METAL(15, 1), WOOD(55, 0.8);

    final double seconds;
    final double gain;

    Medium(double seconds, double gain) {
        this.seconds = seconds;
        this.gain = gain;
    }
}
