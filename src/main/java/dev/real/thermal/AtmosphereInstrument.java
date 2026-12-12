package dev.real.thermal;

import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

final class AtmosphereInstrument extends Item {
    private static final String PRESSURE_HISTORY = "real_thermal_pressure_history";
    private final boolean barometer;

    AtmosphereInstrument(Properties properties, boolean barometer) {
        super(properties);
        this.barometer = barometer;
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        if (context.getPlayer() == null) return InteractionResult.PASS;
        if (context.getPlayer() instanceof ServerPlayer player) {
            BlockPos target = context.getClickedPos().relative(context.getClickedFace());
            if (!RoomTopology.gasCell(player.serverLevel(), target, HeatSimulation.loadedState(player.serverLevel(), target))) {
                target = BlockPos.containing(player.getEyePosition());
            }
            measure(player, target);
        }
        return InteractionResult.sidedSuccess(context.getLevel().isClientSide());
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        if (player instanceof ServerPlayer server) measure(server, BlockPos.containing(player.getEyePosition()));
        return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide());
    }

    private void measure(ServerPlayer player, BlockPos pos) {
        var level = player.serverLevel();
        Component enclosure = Component.translatable(HeatSimulation.isSealed(level, pos)
                ? "real_thermal.sealed" : "real_thermal.ventilated");
        if (!barometer) {
            GasState gas = HeatSimulation.sampleGas(level, pos);
            player.displayClientMessage(Component.translatable("real_thermal.gas_reading", number(gas.oxygenPercent()),
                    number(gas.co2Percent()), number(gas.nitrogenPercent()), number(gas.waterGrams()), enclosure), true);
            return;
        }
        double pressure = HeatSimulation.pressureKPa(level, pos);
        CompoundTag history = player.getPersistentData().getCompound(PRESSURE_HISTORY);
        String dimension = level.dimension().location().toString();
        boolean comparable = dimension.equals(history.getString("dimension")) && history.getLong("pos") == pos.asLong();
        double difference = pressure - history.getDouble("kpa");
        String trend = !comparable ? "first" : difference > 0.05 ? "rising" : difference < -0.05 ? "falling" : "steady";
        history.putString("dimension", dimension);
        history.putLong("pos", pos.asLong());
        history.putDouble("kpa", pressure);
        player.getPersistentData().put(PRESSURE_HISTORY, history);
        player.displayClientMessage(Component.translatable("real_thermal.pressure_reading",
                number(pressure), Component.translatable("real_thermal.trend." + trend), enclosure), true);
    }

    static String number(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable(barometer ? "real_thermal.hint.barometer" : "real_thermal.hint.gas_tube")
                .withStyle(ChatFormatting.GRAY));
    }
}
