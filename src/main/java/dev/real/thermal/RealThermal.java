package dev.real.thermal;

import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

@Mod(RealThermal.ID)
public final class RealThermal {
    public static final String ID = "real_thermal";
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ID);
    public static final DeferredItem<ThermometerItem> THERMOMETER = ITEMS.registerItem(
            "thermometer", ThermometerItem::new, new Item.Properties().stacksTo(1));

    public RealThermal(IEventBus modBus) {
        ITEMS.register(modBus);
        modBus.addListener(RealThermal::creativeTab);
        NeoForge.EVENT_BUS.addListener(HeatSimulation::tick);
    }

    private static void creativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) event.accept(THERMOMETER);
    }
}
