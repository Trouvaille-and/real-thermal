package dev.real.thermal;

import java.util.LinkedHashMap;
import java.util.Map;

/** Sparse absolute temperatures in Celsius, with a reference for passive cooling. */
final class ThermalField {
    static final int PERIOD = 20;
    static final int RADIUS = 4;
    private final int limit;
    private final Map<Long, Cell> cells = new LinkedHashMap<>();

    record Cell(String block, double temperatureC, double referenceC, double idleSeconds, long tick) {
        double temperature(long now, double ambient, long holdTicks) {
            long elapsed = Math.max(0, now - tick - holdTicks);
            return ambient + (temperatureC - referenceC) * Math.exp(-elapsed / (20 * idleSeconds));
        }
    }

    ThermalField(int limit) {
        this.limit = limit;
    }

    static double conductance(double a, double b) {
        return 2 / (1 / a + 1 / b);
    }

    static double exchangeJ(double a, double b, double capacityA, double capacityB, double conductance) {
        double equivalentCapacity = 1 / (1 / capacityA + 1 / capacityB);
        return (a - b) * Math.min(conductance, equivalentCapacity / 6);
    }

    static double bodyStep(double previous, double surrounding) {
        double target = Math.clamp(36.8 + (surrounding - 20) * 0.06, 34, 40);
        return previous + (target - previous) * -Math.expm1(-1.0 / 36);
    }

    double temperature(long pos, String block, long now, double ambient) {
        Cell cell = cells.get(pos);
        if (cell == null || !cell.block.equals(block)) return ambient;
        if (now <= cell.tick + PERIOD) return cell.temperatureC;
        return cell.temperature(now, ambient, PERIOD);
    }

    boolean put(long pos, Cell cell) {
        cells.remove(pos);
        boolean evicted = cells.size() == limit;
        if (evicted) cells.remove(cells.keySet().iterator().next());
        cells.put(pos, cell);
        return evicted;
    }

    boolean prune(long tick) {
        return cells.values().removeIf(cell -> Math.abs(cell.temperature(tick, cell.referenceC, PERIOD)
                - cell.referenceC) < 0.025);
    }

    Map<Long, Cell> cells() {
        return cells;
    }
}
