package dev.real.thermal;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

final class ThermalData extends SavedData {
    private static final int MAX_CELLS = 32768;
    final ThermalField field = new ThermalField(MAX_CELLS);
    private static final Factory<ThermalData> FACTORY =
            new Factory<>(ThermalData::new, ThermalData::load);

    static ThermalData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, "real_thermal");
    }

    private static ThermalData load(CompoundTag tag, HolderLookup.Provider registries) {
        ThermalData data = new ThermalData();
        ListTag entries = tag.getList("cells", Tag.TAG_COMPOUND);
        for (int i = Math.max(0, entries.size() - MAX_CELLS); i < entries.size(); i++) {
            CompoundTag entry = entries.getCompound(i);
            Medium medium;
            try {
                medium = Medium.valueOf(entry.getString("medium"));
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            double rise = entry.getDouble("rise");
            if (Double.isFinite(rise) && rise > 0) {
                data.field.put(entry.getLong("pos"), new ThermalField.Cell(entry.getString("block"),
                        medium, rise, entry.getLong("tick")));
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag entries = new ListTag();
        field.cells().forEach((pos, cell) -> {
            CompoundTag entry = new CompoundTag();
            entry.putLong("pos", pos);
            entry.putString("block", cell.block());
            entry.putString("medium", cell.medium().name());
            entry.putDouble("rise", cell.rise());
            entry.putLong("tick", cell.tick());
            entries.add(entry);
        });
        tag.put("cells", entries);
        return tag;
    }
}
