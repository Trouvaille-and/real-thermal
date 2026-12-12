package dev.real.thermal.api;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

/** Optional world-scoped override for the server config profile. */
public interface ThermalSettingsProvider {
    ResourceLocation id();
    int priority();
    boolean appliesTo(ServerLevel level);
    ThermalProfile profile(ServerLevel level);
}
