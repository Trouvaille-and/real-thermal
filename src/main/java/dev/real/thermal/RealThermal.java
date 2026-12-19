package dev.real.thermal;

import com.mojang.brigadier.Command;
import dev.real.thermal.api.ThermalProfile;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

@Mod(RealThermal.ID)
public final class RealThermal {
    public static final String ID = "real_thermal";
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ID);
    public static final DeferredBlock<Block> INSULATION = BLOCKS.registerSimpleBlock(
            "insulation", BlockBehaviour.Properties.ofFullCopy(Blocks.WHITE_WOOL));
    private static final DeferredItem<?> INSULATION_ITEM = ITEMS.registerSimpleBlockItem(INSULATION);
    public static final DeferredItem<ThermometerItem> THERMOMETER = ITEMS.registerItem(
            "thermometer", ThermometerItem::new, new Item.Properties().stacksTo(1));
    public static final DeferredItem<AtmosphereInstrument> BAROMETER = ITEMS.registerItem(
            "barometer", properties -> new AtmosphereInstrument(properties, true), new Item.Properties().stacksTo(1));
    public static final DeferredItem<AtmosphereInstrument> GAS_TUBE = ITEMS.registerItem(
            "gas_tube", properties -> new AtmosphereInstrument(properties, false), new Item.Properties().stacksTo(1));
    public static final DeferredItem<Item> COPPER_NUGGET = ITEMS.registerSimpleItem("copper_nugget");
    static final ModConfigSpec.EnumValue<ThermalProfile> PROFILE;
    private static final ModConfigSpec CONFIG;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        PROFILE = builder.comment("World-scoped thermal reality profile").defineEnum("profile", ThermalProfile.REAL);
        CONFIG = builder.build();
    }

    public RealThermal(IEventBus modBus, ModContainer container) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        container.registerConfig(ModConfig.Type.SERVER, CONFIG);
        modBus.addListener(RealThermal::creativeTab);
        NeoForge.EVENT_BUS.addListener(HeatSimulation::tick);
        NeoForge.EVENT_BUS.addListener(HeatSimulation::blocksChanged);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, HeatSimulation::mined);
        NeoForge.EVENT_BUS.addListener(RealThermal::commands);
    }

    private static void creativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
            event.accept(THERMOMETER);
            event.accept(BAROMETER);
            event.accept(GAS_TUBE);
        }
        if (event.getTabKey() == CreativeModeTabs.INGREDIENTS) event.accept(COPPER_NUGGET);
        if (event.getTabKey() == CreativeModeTabs.BUILDING_BLOCKS) event.accept(INSULATION_ITEM);
    }

    private static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("real").then(Commands.literal("debug")
                .then(Commands.literal("thermal").requires(source -> source.hasPermission(2)).executes(context -> {
                    var source = context.getSource();
                    var level = source.getLevel();
                    var pos = BlockPos.containing(source.getPosition());
                    source.sendSuccess(() -> Component.translatable("real_thermal.debug",
                            HeatSimulation.environmentId(level).toString(),
                            AtmosphereInstrument.number(HeatSimulation.sampleAirC(level, pos) + 273.15),
                            AtmosphereInstrument.number(HeatSimulation.oxygenPercent(level, pos)),
                            AtmosphereInstrument.number(HeatSimulation.co2Percent(level, pos)),
                            AtmosphereInstrument.number(HeatSimulation.pressureKPa(level, pos)),
                            HeatSimulation.isSealed(level, pos)), false);
                    return Command.SINGLE_SUCCESS;
                }))));
    }
}

