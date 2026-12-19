package dev.real.thermal;

import com.mojang.logging.LogUtils;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import org.slf4j.Logger;

final class ThermalData extends SavedData {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int VERSION = 1;
    private static final int MAX_CELLS = 65536;
    static final int MAX_GAS_CELLS = 32768;

    final ThermalField field = new ThermalField(MAX_CELLS);
    final Map<Long, GasState> gas = new LinkedHashMap<>();
    final RoomTopology topology = new RoomTopology();
    private final Map<Long, LegacyCell> legacy = new LinkedHashMap<>();
    boolean unsupported;
    private boolean reportedDegradation;

    private record LegacyCell(String block, Medium medium, double rise, long tick) {}

    private static final Factory<ThermalData> FACTORY =
            new Factory<>(ThermalData::new, ThermalData::load);

    static ThermalData loaded(ServerLevel level) {
        return level.getDataStorage().get(FACTORY, "real_thermal");
    }

    static ThermalData get(ServerLevel level) {
        ThermalData data = level.getDataStorage().computeIfAbsent(FACTORY, "real_thermal");
        if (!data.legacy.isEmpty()) data.migrate(level);
        return data;
    }

    private void migrate(ServerLevel level) {
        long now = level.getGameTime();
        legacy.forEach((pos, old) -> {
            double elapsed = Math.max(0, now - old.tick) / 20.0;
            double previousCooling = switch (old.medium) {
                case AIR -> 3;
                case WATER -> 90;
                case SOLID -> 38;
                case METAL -> 15;
                case WOOD -> 55;
                case INSULATION -> old.medium.idleSeconds;
            };
            double rise = old.rise * Math.exp(-elapsed / previousCooling);
            if (rise < 0.025) return;
            double ambient = HeatSimulation.background(level, BlockPos.of(pos));
            field.put(pos, new ThermalField.Cell(old.block, ambient + rise, ambient, old.medium.idleSeconds, now));
        });
        legacy.clear();
        setDirty();
    }

    void degraded() {
        if (reportedDegradation) return;
        reportedDegradation = true;
        LOGGER.warn("REAL Thermal degraded: reached the bounded thermal/air simulation capacity");
    }

    void storeGas(long key, GasState value) {
        gas.remove(key);
        if (gas.size() == MAX_GAS_CELLS) {
            gas.remove(gas.keySet().iterator().next());
            degraded();
        }
        gas.put(key, value);
    }

    void storeHeat(long key, ThermalField.Cell value) {
        if (field.put(key, value)) degraded();
    }

    private static ThermalData load(CompoundTag tag, HolderLookup.Provider registries) {
        ThermalData data = new ThermalData();
        int version = tag.getInt("data_version");
        if (version > VERSION || version < 0) {
            data.unsupported = true;
            LOGGER.error("REAL Thermal data_version {} is unsupported. Preserving the original file.", version);
            return data;
        }
        ListTag entries = tag.getList("cells", Tag.TAG_COMPOUND);
        for (int i = Math.max(0, entries.size() - MAX_CELLS); i < entries.size(); i++) {
            CompoundTag entry = entries.getCompound(i);
            long pos = entry.getLong("pos");
            long tick = entry.getLong("tick");
            String block = entry.getString("block");
            if (version == 0) {
                try {
                    double rise = entry.getDouble("rise");
                    if (Double.isFinite(rise) && rise > 0) {
                        data.legacy.put(pos, new LegacyCell(block, Medium.valueOf(entry.getString("medium")), rise, tick));
                    }
                } catch (IllegalArgumentException ignored) {
                    // Older builds could leave entries for unrecognised materials.
                }
                continue;
            }
            double temperature = entry.getDouble("temperature_c");
            double base = entry.getDouble("reference_c");
            double idle = entry.getDouble("idle_seconds");
            if (Double.isFinite(temperature) && temperature >= -273.15
                    && Double.isFinite(base) && Double.isFinite(idle) && idle > 0) {
                data.field.put(pos, new ThermalField.Cell(block, temperature, base, idle, tick));
            }
        }
        ListTag air = tag.getList("air", Tag.TAG_COMPOUND);
        for (int i = Math.max(0, air.size() - MAX_GAS_CELLS); i < air.size(); i++) {
            CompoundTag entry = air.getCompound(i);
            GasState gas = new GasState(entry.getDouble("oxygen"), entry.getDouble("co2"),
                    entry.getDouble("nitrogen"), entry.getDouble("other"), entry.getDouble("water"));
            if (gas.valid()) data.gas.put(entry.getLong("pos"), gas);
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        if (unsupported) throw new IllegalStateException("Cannot overwrite unsupported REAL Thermal data");
        tag.putInt("data_version", VERSION);
        ListTag entries = new ListTag();
        field.cells().forEach((pos, cell) -> {
            CompoundTag entry = new CompoundTag();
            entry.putLong("pos", pos);
            entry.putString("block", cell.block());
            entry.putDouble("temperature_c", cell.temperatureC());
            entry.putDouble("reference_c", cell.referenceC());
            entry.putDouble("idle_seconds", cell.idleSeconds());
            entry.putLong("tick", cell.tick());
            entries.add(entry);
        });
        tag.put("cells", entries);
        ListTag air = new ListTag();
        gas.forEach((pos, value) -> {
            CompoundTag entry = new CompoundTag();
            entry.putLong("pos", pos);
            entry.putDouble("oxygen", value.oxygen());
            entry.putDouble("co2", value.co2());
            entry.putDouble("nitrogen", value.nitrogen());
            entry.putDouble("other", value.other());
            entry.putDouble("water", value.water());
            air.add(entry);
        });
        tag.put("air", air);
        return tag;
    }
}



