package dev.real.thermal.api;

public enum ThermalProfile {
    REAL(16, 12, 1),
    BALANCED(15, 11, 0.8),
    LENIENT(14, 10, 0.6);

    public final double extinctionOxygen;
    public final double suffocationOxygen;
    public final double breathingFactor;

    ThermalProfile(double extinctionOxygen, double suffocationOxygen, double breathingFactor) {
        this.extinctionOxygen = extinctionOxygen;
        this.suffocationOxygen = suffocationOxygen;
        this.breathingFactor = breathingFactor;
    }
}
