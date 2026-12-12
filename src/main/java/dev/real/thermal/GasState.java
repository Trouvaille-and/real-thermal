package dev.real.thermal;

/** Moles per cubic metre, with water vapour tracked separately from the dry gases. */
record GasState(double oxygen, double co2, double nitrogen, double other, double water) {
    static final double CAMPFIRE_MOL_PER_SECOND = 0.82;
    static final double PLAYER_MOL_PER_SECOND = 0.00025;
    static final double GAS_CONSTANT = 0.008314462618;
    static final GasState AMBIENT = new GasState(8.82, 0.0168, 32.76, 0.4032, 0);
    static final GasState ZERO = new GasState(0, 0, 0, 0, 0);

    static GasState ambient(double temperatureC, double altitude) {
        return AMBIENT.scale(altitudePressureKPa(altitude) / (GAS_CONSTANT * (temperatureC + 273.15) * 42));
    }

    GasState react(double fire, double breathing) {
        fire = Math.min(oxygen, fire);
        breathing = Math.min(oxygen - fire, breathing);
        // Approximate dry wood as CH2O: each mole of oxygen yields one CO2 and one H2O.
        return new GasState(oxygen - fire - breathing, co2 + fire + breathing, nitrogen, other, water + fire);
    }

    double total() {
        return oxygen + co2 + nitrogen + other + water;
    }

    double oxygenPercent() { return total() > 0 ? oxygen * 100 / total() : 21; }
    double co2Percent() { return total() > 0 ? co2 * 100 / total() : 0.04; }
    double nitrogenPercent() { return total() > 0 ? nitrogen * 100 / total() : 78; }
    double waterGrams() { return water * 18.015; }

    static double altitudePressureKPa(double altitude) {
        return 101.3 * Math.exp(-altitude / 8400);
    }

    double pressureKPa(double temperatureC, double altitude) {
        return total() > 0 ? total() * GAS_CONSTANT * (temperatureC + 273.15) : altitudePressureKPa(altitude);
    }

    GasState plus(GasState otherGas) {
        return new GasState(oxygen + otherGas.oxygen, co2 + otherGas.co2,
                nitrogen + otherGas.nitrogen, other + otherGas.other, water + otherGas.water);
    }

    GasState scale(double fraction) {
        return new GasState(oxygen * fraction, co2 * fraction, nitrogen * fraction, other * fraction, water * fraction);
    }

    GasState mix(GasState destination, double fraction) {
        return scale(1 - fraction).plus(destination.scale(fraction));
    }

    boolean valid() {
        return Double.isFinite(total()) && total() > 0 && oxygen >= 0 && co2 >= 0
                && nitrogen >= 0 && other >= 0 && water >= 0;
    }
}
