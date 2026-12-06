package dev.real.thermal;

/** Standalone regression checks; run through Gradle check or with java. */
public final class ThermalFieldTest {
    public static void main(String[] args) {
        ThermalField field = new ThermalField(3);
        double near = ThermalField.sourceExcess(1);
        double far = ThermalField.sourceExcess(9);
        check(near > far && far > 0 && ThermalField.sourceExcess(25) == 0, "source falloff");
        for (long tick = 20; tick <= 600; tick += 20) {
            field.heat(1, "stone", Medium.SOLID, near, tick);
            field.heat(2, "water", Medium.WATER, near, tick);
            field.heat(3, "air", Medium.AIR, near, tick);
        }
        double stone = field.excess(1, "stone", 600);
        check(field.excess(3, "air", 600) > stone && stone > field.excess(2, "water", 600),
                "different materials warm at different rates");
        check(stone > 15 && stone < near, "measurable, gradual stone heating");
        check(field.excess(1, "wood", 600) == 0, "replacement block starts cold");
        field.heat(1, "stone", Medium.SOLID, near, 600);
        check(field.excess(1, "stone", 600) == stone, "duplicate update cannot add heat");
        double cooling = field.excess(1, "stone", 1000);
        check(cooling > 2 && cooling < stone, "stone retains heat after extinguishing");
        for (int i = 0; i < 1000; i++) field.excess(1, "stone", 1000);
        check(field.excess(1, "stone", 1000) == cooling, "measurement does not change heat");
        field.heat(1, "stone", Medium.SOLID, near, 1020);
        check(field.excess(1, "stone", 1020) > cooling &&
                field.excess(1, "stone", 1020) < stone, "relighting starts from residual heat");
        field.heat(4, "stone", Medium.SOLID, near, 1020);
        check(field.cells().size() == 3, "bounded field");
        check(field.prune(20000) && field.cells().isEmpty(), "cold history expires");
        double body = 36.8;
        for (int i = 0; i < 60; i++) body = ThermalField.bodyStep(body, -8);
        double chilled = body;
        for (int i = 0; i < 30; i++) body = ThermalField.bodyStep(body, 32);
        check(chilled < 36 && body > chilled + 0.4 && body < 37.2, "gradual player recovery");
        System.out.println("Thermal field regression checks passed.");
    }

    private static void check(boolean passed, String description) {
        if (!passed) throw new AssertionError(description);
    }
}
