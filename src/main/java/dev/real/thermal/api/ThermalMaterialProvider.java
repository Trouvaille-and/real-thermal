package dev.real.thermal.api;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;

/** Optional replacement for the built-in block thermal parameters. */
public interface ThermalMaterialProvider {
    ResourceLocation id();
    int priority();
    boolean appliesTo(BlockState state);
    MaterialThermal material(BlockState state);
}
