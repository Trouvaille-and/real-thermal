package dev.real.thermal;

import dev.real.thermal.api.HeatSource;
import dev.real.thermal.api.MaterialThermal;
import dev.real.thermal.api.ThermalEnvironmentProvider;
import dev.real.thermal.api.ThermalMaterialProvider;
import dev.real.thermal.api.ThermalProfile;
import dev.real.thermal.api.ThermalSettingsProvider;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.FireBlock;
import net.minecraft.world.level.block.SoulFireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

public final class HeatSimulation {
    private static final String BODY_KEY = "real_thermal_body_c";
    private static final String FEELS_KEY = "real_thermal_feels_c";
    private static final int DISCOVERY_RADIUS = 10;
    private static final int ACTIVITY_RADIUS = 64;
    private static final int FIRES_PER_PLAYER = 8;
    private static final int MAX_SOURCES = 32;
    private static final int MAX_ACTIVE_HEAT = 8192;
    static final Direction[] FACES = Direction.values();
    private static final Map<ResourceLocation, HeatSource> HEAT_SOURCES = new TreeMap<>();
    private static final List<MaterialThermal> MATERIALS = new ArrayList<>();
    private static final List<ThermalMaterialProvider> MATERIAL_PROVIDERS = new ArrayList<>();
    private static final List<ThermalEnvironmentProvider> ENVIRONMENTS = new ArrayList<>();
    private static final List<ThermalSettingsProvider> SETTINGS = new ArrayList<>();
    private static final Map<Medium, MaterialThermal> DEFAULT_MATERIALS = new java.util.EnumMap<>(Medium.class);

    static {
        for (Medium medium : Medium.values()) DEFAULT_MATERIALS.put(medium, medium.material(state -> true));
    }

    private HeatSimulation() {}

    static void blocksChanged(BlockEvent.NeighborNotifyEvent event) {
        if (event.getLevel() instanceof ServerLevel level) {
            ThermalData data = ThermalData.loaded(level);
            if (data != null) data.topology.invalidate();
        }
    }

    static void mined(BlockEvent.BreakEvent event) {
        if (event.isCanceled() || !(event.getLevel() instanceof ServerLevel level) || event.getPlayer().isCreative()) return;
        BlockPos adjacent = event.getPos().relative(event.getPlayer().getDirection().getOpposite());
        BlockState state = loadedState(level, adjacent);
        if (!RoomTopology.gasCell(level, adjacent, state)) return;
        ThermalData data = ThermalData.get(level);
        if (!data.unsupported) inject(level, adjacent, 60);
    }

    private static volatile boolean managed;

    public static void setManaged(boolean enabled) { managed = enabled; }

    static void tick(LevelTickEvent.Post event) {
        if (!managed && event.getLevel() instanceof ServerLevel level && level.getGameTime()%ThermalField.PERIOD==0) {
            tickManaged(level);
        }
    }

    public static void tickManaged(ServerLevel level) {
        if (level.players().isEmpty() || !level.tickRateManager().runsNormally()) return;
        long now = level.getGameTime();
        ThermalData data = ThermalData.get(level);
        if (data.unsupported) return;
        ThermalProfile profile = profile(level);
        Set<BlockPos> sources = new TreeSet<>(Comparator.comparingLong(BlockPos::asLong));
        for (ServerPlayer player : level.players()) discover(level, player.blockPosition(), sources);
        if (sources.size() > MAX_SOURCES) data.degraded();
        List<BlockPos> activeSources = new ArrayList<>(sources.stream().limit(MAX_SOURCES).toList());

        simulateAtmosphere(level, data, activeSources, profile);
        simulateHeat(level, data, activeSources, now);
        if (now % 600 == 0 && data.field.prune(now)) data.setDirty();

        for (ServerPlayer player : level.players()) {
            BlockPos eye = BlockPos.containing(player.getEyePosition());
            double airC = sampleAirC(level, eye);
            ThermalEnvironmentProvider environment = environment(level);
            double feels = airC;
            if (environment != null) {
                feels += finiteOr(environment.bodyTemperatureOffsetK(player), 0);
                feels -= wind(environment, level, eye) * (isSealed(level, eye) ? 0 : 0.4);
            }
            for (BlockPos source : activeSources) {
                double distance = source.distSqr(eye);
                if (distance <= 16 && visible(level, source, eye)) {
                    feels += sourceTemperature(loadedState(level, source)) > 0 ? 18 / (1 + distance) : 0;
                }
            }
            player.getPersistentData().putDouble(FEELS_KEY, feels);
            double externalBody = environment == null ? Double.NaN : environment.authoritativeBodyTemperatureK(player);
            player.getPersistentData().putDouble(BODY_KEY, Double.isFinite(externalBody)
                    ? externalBody-273.15 : ThermalField.bodyStep(body(player), feels));
            if (!breathes(player)) continue;
            GasState gas = sampleGas(level, eye);
            if (gas.oxygenPercent() < profile.suffocationOxygen) {
                player.addEffect(new MobEffectInstance(MobEffects.DARKNESS, 45, 0, false, false));
                player.hurt(level.damageSources().inWall(), 1);
            }
            if (now % 100 == 0 && (gas.oxygenPercent() < 18 || gas.co2Percent() > 2)) {
                player.displayClientMessage(Component.translatable("real_thermal.stuffy"), true);
            }
        }
    }

    private static ThermalProfile profile(ServerLevel level) {
        for (ThermalSettingsProvider provider : SETTINGS) {
            if (provider.appliesTo(level)) return java.util.Objects.requireNonNullElse(provider.profile(level), RealThermal.PROFILE.get());
        }
        return RealThermal.PROFILE.get();
    }

    private static boolean breathes(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && !player.isCreative();
    }

    private static final class RoomLoad {
        final List<BlockPos> fires = new ArrayList<>();
        int breathers;
    }

    private static void simulateAtmosphere(ServerLevel level, ThermalData data, List<BlockPos> sources, ThermalProfile profile) {
        Map<RoomTopology.Room, RoomLoad> rooms = new java.util.IdentityHashMap<>();
        for (BlockPos source : sources) {
            if (fuelRate(loadedState(level, source)) == 0) continue;
            RoomTopology.Room room = data.topology.find(level, source, data);
            if (room.sealed()) rooms.computeIfAbsent(room, ignored -> new RoomLoad()).fires.add(source);
        }
        for (ServerPlayer player : level.players()) {
            BlockPos eye = BlockPos.containing(player.getEyePosition());
            RoomTopology.Room room = data.topology.find(level, eye, data);
            if (room.sealed() && breathes(player)) rooms.computeIfAbsent(room, ignored -> new RoomLoad()).breathers++;
        }
        // A saved enclosure keeps its gas while inactive. An opening flushes nearby loaded cells.
        var previous = new ArrayList<>(data.gas.entrySet());
        int checkedRooms = 0;
        for (var entry : previous) {
            BlockPos pos = BlockPos.of(entry.getKey());
            if (!active(level, pos)) continue;
            if (++checkedRooms > ThermalData.MAX_GAS_CELLS) break;
            BlockState state = loadedState(level, pos);
            if (state == null) continue;
            if (!RoomTopology.gasCell(level, pos, state)) {
                data.gas.remove(entry.getKey());
                data.setDirty();
                continue;
            }
            RoomTopology.Room room = data.topology.find(level, pos, data);
            if (room.sealed()) {
                rooms.computeIfAbsent(room, ignored -> new RoomLoad());
            } else {
                GasState ambient = ambientGas(level, pos);
                GasState mixed = entry.getValue().mix(ambient, 0.2);
                if (Math.abs(mixed.oxygenPercent() - 21) < 0.02 && mixed.waterGrams() < 0.02) {
                    data.gas.remove(entry.getKey());
                } else {
                    entry.setValue(mixed);
                }
                data.setDirty();
            }
        }

        // Sort by representative coordinate so capacity eviction is deterministic.
        var orderedRooms = new ArrayList<>(rooms.entrySet());
        orderedRooms.sort(Comparator.comparingLong(entry -> entry.getKey().cells().getLong(0)));
        for (var entry : orderedRooms) {
            RoomTopology.Room room = entry.getKey();
            RoomLoad load = entry.getValue();
            double volume = room.cells().size();
            GasState air = roomGas(level, data, room);
            if (air.oxygenPercent() < profile.extinctionOxygen) {
                extinguish(level, load);
            }
            double combustion = 0;
            for (BlockPos pos : load.fires) combustion += fuelRate(loadedState(level, pos));
            double breathing = load.breathers * profile.breathingFactor * GasState.PLAYER_MOL_PER_SECOND;
            if (air.oxygenPercent() < 18) breathing *= 1.4;
            GasState next = air.react(combustion / volume, breathing / volume);
            if (next.oxygenPercent() < profile.extinctionOxygen) extinguish(level, load);
            if (combustion == 0 && breathing == 0 && sameRoomGas(data, room, next)) continue;
            for (long cell : room.cells()) data.storeGas(cell, next);
            data.setDirty();
        }
        sources.removeIf(pos -> !isSource(level, pos, loadedState(level, pos)));
    }

    private static boolean sameRoomGas(ThermalData data, RoomTopology.Room room, GasState gas) {
        for (long cell : room.cells()) {
            if (!gas.equals(data.gas.get(cell))) return false;
        }
        return true;
    }

    private static GasState roomGas(ServerLevel level, ThermalData data, RoomTopology.Room room) {
        int n = room.cells().size();
        GasState first = data.gas.get(room.cells().getLong(0));
        if (first != null && sameRoomGas(data, room, first)) return first;
        GasState sum = GasState.ZERO;
        for (long key : room.cells()) {
            GasState cell = data.gas.get(key);
            sum = sum.plus(cell != null ? cell : ambientGas(level, BlockPos.of(key)));
        }
        return sum.scale(1.0 / n);
    }

    private static void extinguish(ServerLevel level, RoomLoad load) {
        for (BlockPos pos : load.fires) {
            BlockState state = loadedState(level, pos);
            if (state == null) continue;
            if (state.getBlock() instanceof CampfireBlock && state.getValue(CampfireBlock.LIT)) {
                CampfireBlock.dowse(null, level, pos, state);
                level.setBlockAndUpdate(pos, state.setValue(CampfireBlock.LIT, false));
            } else if (state.getBlock() instanceof FireBlock || state.getBlock() instanceof SoulFireBlock) {
                level.removeBlock(pos, false);
            }
        }
        load.fires.clear();
    }

    private static double fuelRate(BlockState state) {
        double temperature = sourceTemperature(state);
        if (temperature == 480) return GasState.CAMPFIRE_MOL_PER_SECOND;
        if (temperature == 700) return GasState.CAMPFIRE_MOL_PER_SECOND * 0.7;
        return 0;
    }

    private static boolean active(ServerLevel level, BlockPos pos) {
        for (ServerPlayer player : level.players()) {
            if (pos.distSqr(player.blockPosition()) <= ACTIVITY_RADIUS * ACTIVITY_RADIUS) return true;
        }
        return false;
    }

    private static final class Sample {
        final BlockPos pos;
        final BlockState state;
        final String block;
        final Medium medium;
        final MaterialThermal material;
        final double ambient;
        final double temperature;
        final boolean air;
        double net;

        Sample(ServerLevel level, ThermalData data, BlockPos pos, BlockState state, long time) {
            this.pos = pos;
            this.state = state;
            this.block = blockKey(state);
            this.medium = medium(state);
            this.material = material(state);
            this.ambient = blockAmbient(level, pos, state);
            this.temperature = temperature(data, pos, state, time, ambient);
            this.air = RoomTopology.gasCell(level, pos, state);
        }
    }

    private static void simulateHeat(ServerLevel level, ThermalData data, List<BlockPos> sources, long now) {
        Set<Long> seeds = new TreeSet<>();
        for (Map.Entry<Long, ThermalField.Cell> entry : data.field.cells().entrySet()) {
            BlockPos pos = BlockPos.of(entry.getKey());
            if (!active(level, pos)) continue;
            BlockState state = loadedState(level, pos);
            if (state != null && blockKey(state).equals(entry.getValue().block())
                    && Math.abs(entry.getValue().temperatureC() - entry.getValue().referenceC()) >= 0.025) {
                seeds.add(entry.getKey());
            }
        }
        var cells = new Long2ObjectOpenHashMap<Sample>();
        for (BlockPos pos : sources) {
            Sample source = addSample(level, data, cells, pos, now);
            if (source == null) continue;
            seeds.add(pos.asLong());
            source.net += externalPower(level, pos, source.state);
            if (sourceTemperature(source.state) == 0) continue;
            int radius = ThermalField.RADIUS;
            for (BlockPos target : BlockPos.betweenClosed(pos.offset(-radius, -radius, -radius),
                    pos.offset(radius, radius, radius))) {
                double distance = pos.distSqr(target);
                if (distance == 0 || distance > radius * radius || !visible(level, pos, target)) continue;
                Sample receiver = addSample(level, data, cells, target.immutable(), now);
                if (receiver == null) continue;
                double watts = (source.temperature - receiver.temperature) * (receiver.air ? 24 : 12) / distance;
                receiver.net += Math.max(0, watts);
                if (watts > 0) seeds.add(target.asLong());
            }
        }
        Set<Long> processed = new HashSet<>();
        for (long key : seeds) {
            BlockPos pos = BlockPos.of(key);
            Sample a = addSample(level, data, cells, pos, now);
            if (a == null) continue;
            for (Direction face : FACES) {
                BlockPos neighbor = pos.relative(face);
                if (processed.contains(neighbor.asLong())) continue;
                Sample b = addSample(level, data, cells, neighbor, now);
                if (b == null) continue;
                double conductance = ThermalField.conductance(a.material.conductivity(), b.material.conductivity());
                if (a.air && b.air) conductance = 70; // Mixing between adjoining 1 m³ cells.
                if (a.air != b.air) {
                    Sample solid = a.air ? b : a;
                    Sample air = a.air ? a : b;
                    double convection = exposed(level, air.pos) ? 12 : 8;
                    if (solid.medium == Medium.INSULATION || solid.medium == Medium.WOOD) {
                        // The temperature is stored at the cell center, halfway through each exposed material.
                        conductance = 1 / (1 / convection + 0.5 / solid.material.conductivity());
                    } else {
                        conductance = convection;
                    }
                }
                double exchange = ThermalField.exchangeJ(a.temperature, b.temperature,
                        a.material.heatCapacityJK(), b.material.heatCapacityJK(), conductance);
                a.net -= exchange;
                b.net += exchange;
            }
            processed.add(key);
        }

        var ordered = new ArrayList<>(cells.values());
        ordered.sort(Comparator.comparingLong(sample -> sample.pos.asLong()));
        ThermalEnvironmentProvider environment = environment(level);
        for (Sample cell : ordered) {
            long key = cell.pos.asLong();
            if (sourceTemperature(cell.state) > 0) continue;
            if (!processed.contains(key) && cell.net == 0) continue;
            boolean outside = exposed(level, cell.pos);
            if (cell.air) {
                if (outside || !data.topology.find(level, cell.pos, data).sealed()) {
                    cell.net -= (cell.temperature - cell.ambient) * (outside ? 75 + 5 * wind(environment, level, cell.pos) : 30);
                }
            } else if (outside) {
                double clouds = environment == null ? 0 : Math.clamp(finiteOr(environment.cloudFraction(level, cell.pos), 0), 0, 1);
                double daylight = Math.cos((level.getDayTime() % 24000L - 6000) * Math.PI / 12000);
                cell.net += 70 * Math.max(0, daylight) * (1 - clouds);
                cell.net -= (cell.temperature - cell.ambient) * (daylight < 0 ? 10 - 4 * clouds : 5);
            } else if (cell.pos.getY() < 0) {
                cell.net -= (cell.temperature - cell.ambient) * Math.min(5, -cell.pos.getY() * 0.08);
            }
            double next = Math.max(-273.15, cell.temperature + cell.net / cell.material.heatCapacityJK());
            if (!Double.isFinite(next)) continue;
            if (Math.abs(next - cell.ambient) < 0.025) {
                if (data.field.cells().remove(key) != null) data.setDirty();
                continue;
            }
            double idle = cell.air && !outside ? 180 : cell.medium.idleSeconds;
            data.storeHeat(key, new ThermalField.Cell(cell.block, next, cell.ambient, idle, now));
            data.setDirty();
        }
    }

    private static Sample addSample(ServerLevel level, ThermalData data, Long2ObjectOpenHashMap<Sample> cells,
            BlockPos pos, long now) {
        long key = pos.asLong();
        Sample existing = cells.get(key);
        if (existing != null) return existing;
        if (cells.size() >= MAX_ACTIVE_HEAT) {
            data.degraded();
            return null;
        }
        BlockState state = loadedState(level, pos);
        if (state == null) return null;
        Sample sample = new Sample(level, data, pos, state, now);
        cells.put(key, sample);
        return sample;
    }

    private static boolean visible(ServerLevel level, BlockPos from, BlockPos to) {
        int dx = to.getX() - from.getX();
        int dy = to.getY() - from.getY();
        int dz = to.getZ() - from.getZ();
        int steps = 3 * Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz)));
        for (int i = 1; i < steps; i++) {
            double fraction = (double) i / steps;
            BlockPos here = BlockPos.containing(from.getX() + 0.5 + dx * fraction,
                    from.getY() + 0.5 + dy * fraction, from.getZ() + 0.5 + dz * fraction);
            if (here.equals(from) || here.equals(to)) continue;
            if (!RoomTopology.gasCell(level, here, loadedState(level, here))) return false;
        }
        return true;
    }

    static BlockState loadedState(ServerLevel level, BlockPos pos) {
        if (level.isOutsideBuildHeight(pos)) return null;
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk == null ? null : chunk.getBlockState(pos);
    }

    static boolean exposed(ServerLevel level, BlockPos pos) {
        return level.getHeight(Heightmap.Types.MOTION_BLOCKING, pos.getX(), pos.getZ()) <= pos.getY() + 1;
    }

    private record Candidate(BlockPos pos, int distance) {}
    private static final Comparator<Candidate> NEAREST = Comparator.comparingInt(Candidate::distance)
            .thenComparingLong(candidate -> candidate.pos.asLong());

    private static void discover(ServerLevel level, BlockPos center, Set<BlockPos> result) {
        int r = DISCOVERY_RADIUS;
        BlockPos low = center.offset(-r, -r, -r);
        BlockPos high = center.offset(r, r, r);
        PriorityQueue<Candidate> closest = new PriorityQueue<>(NEAREST.reversed());
        for (int cx = low.getX() >> 4; cx <= high.getX() >> 4; cx++) {
            for (int cz = low.getZ() >> 4; cz <= high.getZ() >> 4; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                int x0 = cx << 4;
                int z0 = cz << 4;
                int minY = Math.max(level.getMinBuildHeight(), low.getY());
                int maxY = Math.min(level.getMaxBuildHeight() - 1, high.getY());
                for (int sy = minY >> 4; sy <= maxY >> 4; sy++) {
                    LevelChunkSection section = chunk.getSection(level.getSectionIndexFromSectionY(sy));
                    if (HEAT_SOURCES.isEmpty() && !section.maybeHas(state -> sourceTemperature(state) > 0)) continue;
                    BlockPos start = new BlockPos(Math.max(x0, low.getX()), Math.max(sy << 4, minY),
                            Math.max(z0, low.getZ()));
                    BlockPos end = new BlockPos(Math.min(x0 + 15, high.getX()), Math.min((sy << 4) + 15, maxY),
                            Math.min(z0 + 15, high.getZ()));
                    for (BlockPos pos : BlockPos.betweenClosed(start, end)) {
                        int distance = (int) center.distSqr(pos);
                        if (distance > r * r) continue;
                        if (!isSource(level, pos, section.getBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15))) continue;
                        Candidate candidate = new Candidate(pos.immutable(), distance);
                        if (closest.size() < FIRES_PER_PLAYER) closest.add(candidate);
                        else if (NEAREST.compare(candidate, closest.element()) < 0) {
                            closest.remove();
                            closest.add(candidate);
                        }
                    }
                }
            }
        }
        closest.forEach(candidate -> result.add(candidate.pos));
    }

    private static boolean isSource(ServerLevel level, BlockPos pos, BlockState state) {
        return state != null && (sourceTemperature(state) > 0 || externalPower(level, pos, state) != 0);
    }

    private static double externalPower(ServerLevel level, BlockPos pos, BlockState state) {
        double watts = 0;
        for (HeatSource source : HEAT_SOURCES.values()) watts += finiteOr(source.watts(level, pos, state), 0);
        return watts;
    }

    private static double sourceTemperature(BlockState state) {
        if (state == null) return 0;
        if (state.getBlock() instanceof CampfireBlock && state.getValue(CampfireBlock.LIT)) return 480;
        if (state.getBlock() instanceof FireBlock || state.getBlock() instanceof SoulFireBlock) return 700;
        return state.is(Blocks.LAVA) ? 950 : 0;
    }

    private static String blockKey(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
    }

    private static Medium medium(BlockState state) {
        if (state.isAir()) return Medium.AIR;
        if (state.is(Blocks.WATER)) return Medium.WATER;
        if (state.is(RealThermal.INSULATION.get()) || state.is(BlockTags.WOOL)) return Medium.INSULATION;
        if (state.is(BlockTags.LOGS) || state.is(BlockTags.PLANKS)) return Medium.WOOD;
        if (state.is(Blocks.COPPER_BLOCK) || state.is(Blocks.IRON_BLOCK) || state.is(Blocks.GOLD_BLOCK))
            return Medium.METAL;
        return Medium.SOLID;
    }

    public static MaterialThermal material(BlockState state) {
        for (ThermalMaterialProvider provider : MATERIAL_PROVIDERS) {
            if (!provider.appliesTo(state)) continue;
            MaterialThermal material = provider.material(state);
            if (material != null) return material;
        }
        for (MaterialThermal material : MATERIALS) {
            if (material.matches().test(state)) return material;
        }
        return DEFAULT_MATERIALS.get(medium(state));
    }

    public static void registerMaterialProvider(ThermalMaterialProvider provider) {
        MATERIAL_PROVIDERS.add(java.util.Objects.requireNonNull(provider));
        MATERIAL_PROVIDERS.sort(Comparator.comparingInt(ThermalMaterialProvider::priority).reversed()
                .thenComparing(p -> p.id().getNamespace()).thenComparing(ThermalMaterialProvider::id));
    }

    public static void registerMaterial(MaterialThermal material) {
        MATERIALS.addFirst(java.util.Objects.requireNonNull(material));
    }

    public static void registerHeatSource(ResourceLocation id, HeatSource source) {
        if (HEAT_SOURCES.putIfAbsent(id, java.util.Objects.requireNonNull(source)) != null) {
            throw new IllegalArgumentException("Duplicate thermal heat source ID " + id);
        }
    }

    public static void registerEnvironment(ThermalEnvironmentProvider provider) {
        ENVIRONMENTS.add(java.util.Objects.requireNonNull(provider));
        ENVIRONMENTS.sort(Comparator.comparingInt(ThermalEnvironmentProvider::priority).reversed()
                .thenComparing(p -> p.id().getNamespace()).thenComparing(ThermalEnvironmentProvider::id));
    }

    public static void registerSettings(ThermalSettingsProvider provider) {
        SETTINGS.add(java.util.Objects.requireNonNull(provider));
        SETTINGS.sort(Comparator.comparingInt(ThermalSettingsProvider::priority).reversed()
                .thenComparing(p -> p.id().getNamespace()).thenComparing(ThermalSettingsProvider::id));
    }

    private static ThermalEnvironmentProvider environment(Level level) {
        for (ThermalEnvironmentProvider provider : ENVIRONMENTS) {
            if (provider.appliesTo(level)) return provider;
        }
        return null;
    }

    public static ResourceLocation environmentId(Level level) {
        ThermalEnvironmentProvider provider = environment(level);
        return provider == null ? ResourceLocation.fromNamespaceAndPath(RealThermal.ID, "vanilla") : provider.id();
    }

    private static double wind(ThermalEnvironmentProvider provider, Level level, BlockPos pos) {
        return provider == null ? 0 : Math.max(0, finiteOr(provider.windMetersPerSecond(level, pos), 0));
    }

    private static double finiteOr(double value, double fallback) {
        return Double.isFinite(value) ? value : fallback;
    }

    public static double body(Player player) {
        return player.getPersistentData().contains(BODY_KEY) ? player.getPersistentData().getDouble(BODY_KEY) : 36.8;
    }

    public static double feelsLike(Player player) {
        return player.getPersistentData().contains(FEELS_KEY) ? player.getPersistentData().getDouble(FEELS_KEY)
                : sampleAirC(player.level(), BlockPos.containing(player.getEyePosition()));
    }

    public static double sampleBlockC(Level level, BlockPos pos) {
        if (level instanceof ServerLevel server) {
            BlockState state = loadedState(server, pos);
            if (state != null) return temperature(server, pos, state);
        }
        return background(level, pos);
    }

    public static double sampleAirC(Level level, BlockPos pos) {
        if (level instanceof ServerLevel server) {
            BlockState state = loadedState(server, pos);
            if (RoomTopology.gasCell(server, pos, state)) {
                // A fire's 480 °C is its block temperature. Nearby air supplies its air reading.
                if (sourceTemperature(state) > 0) return airAboveSource(server, pos.above());
                return temperature(server, pos, state);
            }
        }
        return background(level, pos);
    }

    private static double airAboveSource(ServerLevel level, BlockPos pos) {
        BlockState state = loadedState(level, pos);
        if (RoomTopology.gasCell(level, pos, state) && sourceTemperature(state) == 0) {
            return temperature(level, pos, state);
        }
        return background(level, pos);
    }

    static double temperature(ServerLevel level, BlockPos pos, BlockState state) {
        return temperature(ThermalData.get(level), pos, state, level.getGameTime(), blockAmbient(level, pos, state));
    }

    private static double temperature(ThermalData data, BlockPos pos, BlockState state, long time, double ambient) {
        double source = sourceTemperature(state);
        if (source > 0) return source;
        return data.field.temperature(pos.asLong(), blockKey(state), time, ambient);
    }

    public static void inject(ServerLevel level, BlockPos pos, double joules) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Inject heat on the server thread");
        if (!Double.isFinite(joules)) throw new IllegalArgumentException("Heat energy must be finite");
        if (joules == 0) return;
        BlockState state = loadedState(level, pos);
        if (state == null) throw new IllegalArgumentException("Heat injection requires a loaded cell");
        ThermalData data = ThermalData.get(level);
        if (data.unsupported) throw new IllegalStateException("Unsupported REAL Thermal data version");
        double ambient = blockAmbient(level, pos, state);
        long now = level.getGameTime();
        double current = temperature(data, pos, state, now, ambient);
        double next = Math.max(-273.15, current + joules / material(state).heatCapacityJK());
        if (!Double.isFinite(next)) throw new IllegalArgumentException("Resulting temperature must be finite");
        data.storeHeat(pos.asLong(), new ThermalField.Cell(blockKey(state), next, ambient, medium(state).idleSeconds, now));
        data.setDirty();
    }

    static GasState ambientGas(Level level, BlockPos pos) {
        return GasState.ambient(background(level, pos), pos.getY());
    }

    static GasState sampleGas(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel server)) return ambientGas(level, pos);
        BlockState state = loadedState(server, pos);
        if (!RoomTopology.gasCell(server, pos, state)) return ambientGas(level, pos);
        ThermalData data = ThermalData.get(server);
        if (data.unsupported) return ambientGas(level, pos);
        RoomTopology.Room room = data.topology.find(server, pos, data);
        if (room.sealed()) {
            GasState stateAtCell = data.gas.get(pos.asLong());
            return stateAtCell == null ? ambientGas(level, pos) : stateAtCell;
        }
        return data.gas.getOrDefault(pos.asLong(), ambientGas(level, pos));
    }

    public static double oxygenPercent(Level level, BlockPos pos) { return sampleGas(level, pos).oxygenPercent(); }
    public static double co2Percent(Level level, BlockPos pos) { return sampleGas(level, pos).co2Percent(); }
    public static double nitrogenPercent(Level level, BlockPos pos) { return sampleGas(level, pos).nitrogenPercent(); }
    public static double waterGrams(Level level, BlockPos pos) { return sampleGas(level, pos).waterGrams(); }

    public static double pressureKPa(Level level, BlockPos pos) {
        return isSealed(level, pos) ? sampleGas(level, pos).pressureKPa(sampleAirC(level, pos), pos.getY())
                : GasState.altitudePressureKPa(pos.getY());
    }

    public static boolean isSealed(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel server)) return false;
        ThermalData data = ThermalData.get(server);
        return !data.unsupported && data.topology.find(server, pos, data).sealed();
    }

    private static double blockAmbient(Level level, BlockPos pos, BlockState state) {
        double ambient = background(level, pos);
        return state.is(Blocks.WATER) ? Math.max(0.2, ambient) : ambient;
    }

    static double background(Level level, BlockPos pos) {
        ThermalEnvironmentProvider provider = environment(level);
        if (provider != null) {
            double kelvin = provider.ambientTemperatureK(level, pos);
            if (Double.isFinite(kelvin) && kelvin > 0) return kelvin - 273.15;
        }
        if (level.dimension() == Level.NETHER) return 43;
        if (level.dimension() == Level.END) return 3;
        var biome = level.hasChunkAt(pos) ? level.getBiome(pos) : level.getUncachedNoiseBiome(
                QuartPos.fromBlock(pos.getX()), QuartPos.fromBlock(pos.getY()), QuartPos.fromBlock(pos.getZ()));
        double base = 4 + 20 * biome.value().getBaseTemperature();
        double daylight = Math.cos((level.getDayTime() % 24000L - 6000) * Math.PI / 12000);
        double surface = base + 5 * daylight - Math.max(0, pos.getY() - 80) * 0.07;
        return surface + (12 - surface) * Math.clamp(-pos.getY() / 64.0, 0, 1);
    }
}



