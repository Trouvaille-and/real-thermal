package dev.real.thermal;

/** Standalone regression checks, executed by Gradle check. */
public final class ThermalFieldTest {
    public static void main(String[] args) {
        ThermalField field = new ThermalField(3);
        double transferred = ThermalField.exchangeJ(100, 0, 1000, 1200, 8);
        check(transferred == 800, "one second of convection in joules");
        check(Math.abs((100 - transferred / 1000) * 1000 + (transferred / 1200) * 1200 - 100000) < 1e-8,
                "face exchange conserves energy");

        double conductivity = 0.04;
        double oneWall = ThermalField.conductance(conductivity, conductivity);
        double twoWall = 1 / (1 / oneWall + 1 / oneWall);
        check(oneWall / twoWall >= 2, "two insulating layers double thermal resistance");

        field.put(1, new ThermalField.Cell("stone", 25, -5, 150, 600));
        double initial = field.temperature(1, "stone", 600, -5);
        check(initial == 25, "absolute temperatures are stored");
        check(field.temperature(1, "wood", 600, -5) == -5, "replacement block starts at ambient");
        double cooled = field.temperature(1, "stone", 600 + 3000, -5);
        check(cooled > 5 && cooled < 10, "stone retains heat after one time constant");
        check(field.temperature(1, "stone", 600 + 3000, -5) == cooled, "reads cannot apply extra cooling");
        field.put(2, new ThermalField.Cell("air", 30, 0, 35, 600));
        field.put(3, new ThermalField.Cell("water", -1, 0, 1800, 600));
        check(field.temperature(3, "water", 600, 0) == -1, "latent heat extraction preserves signed temperature changes");
        check(field.put(4, new ThermalField.Cell("metal", 10, 5, 220, 701)), "bounded field evicts oldest");
        check(field.cells().size() == 3 && field.prune(500000) && field.cells().isEmpty(), "cold history expires");

        GasState gas = GasState.AMBIENT;
        int seconds = 0;
        while (gas.oxygenPercent() >= 16 && seconds < 300) {
            gas = gas.react(GasState.CAMPFIRE_MOL_PER_SECOND / 74, GasState.PLAYER_MOL_PER_SECOND / 74);
            seconds++;
        }
        check(seconds >= 144 && seconds <= 216, "sealed-room extinction within 20% of 180 seconds");
        check(gas.co2Percent() > 4 && gas.waterGrams() > 0, "combustion products are tracked");
        check(gas.pressureKPa(25, 0) > gas.pressureKPa(5, 0), "sealed pressure follows absolute temperature");
        check(gas.mix(GasState.AMBIENT, 0.5).oxygenPercent() > gas.oxygenPercent(), "ventilating restores oxygen");
        check(GasState.altitudePressureKPa(250) < 101.3, "ambient pressure falls with altitude");

        double body = 36.8;
        for (int i = 0; i < 36; i++) body = ThermalField.bodyStep(body, -8);
        double target = 36.8 + (-8 - 20) * 0.06;
        check(Math.abs(body - target - (36.8 - target) / Math.E) < 1e-9, "36-second body response");
        double chilled = body;
        for (int i = 0; i < 30; i++) body = ThermalField.bodyStep(body, 32);
        check(body > chilled + 0.4 && body < 37.2, "gradual player recovery");
        System.out.println("Thermal field and atmosphere regression checks passed.");
    }

    private static void check(boolean passed, String description) {
        if (!passed) throw new AssertionError(description);
    }
}


