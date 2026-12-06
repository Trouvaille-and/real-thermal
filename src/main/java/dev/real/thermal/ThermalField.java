package dev.real.thermal;

import java.util.LinkedHashMap;
import java.util.Map;

/** Sparse temperature rises above the local background. Time is server game time. */
final class ThermalField {
    static final int PERIOD = 20;
    static final int RADIUS = 4;
    private final int limit;
    // Oldest update first, including after a save/load cycle.
    private final Map<Long, Cell> cells = new LinkedHashMap<>();

    record Cell(String block, Medium medium, double rise, long tick) {
        double cooled(long now) {
            return rise * Math.exp(-Math.max(0L, now - tick) / (20.0 * medium.seconds));
        }
    }

    ThermalField(int limit) {
        this.limit = limit;
    }

    static double sourceExcess(int distanceSquared) {
        if (distanceSquared > RADIUS * RADIUS) return 0;
        return 80 * (1 - Math.sqrt(distanceSquared) / (RADIUS + 1.0));
    }

    static double bodyStep(double previous, double surrounding) {
        double target = Math.clamp(36.8 + (surrounding - 20) * 0.06, 35.1, 37.6);
        return previous + (target - previous) * -Math.expm1(-1.0 / 36);
    }

    double excess(long pos, String block, long now) {
        Cell cell = cells.get(pos);
        return cell != null && cell.block.equals(block) ? cell.cooled(now) : 0;
    }

    void heat(long pos, String block, Medium medium, double targetRise, long now) {
        Cell old = cells.get(pos);
        if (old != null && old.tick == now && old.block.equals(block)) return;
        // A long gap cools passively. Only the last sampled second has a known heat source.
        double start = excess(pos, block, now - PERIOD);
        double rise = start + (targetRise * medium.gain - start) * -Math.expm1(-1 / medium.seconds);
        put(pos, new Cell(block, medium, rise, now));
    }

    void put(long pos, Cell cell) {
        cells.remove(pos);
        if (cells.size() == limit) cells.remove(cells.keySet().iterator().next());
        cells.put(pos, cell);
    }

    boolean prune(long tick) {
        return cells.values().removeIf(cell -> cell.cooled(tick) < 0.03);
    }

    Map<Long, Cell> cells() {
        return cells;
    }
}
