package dev.real.thermal;

import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

public final class ThermometerItem extends Item {
    ThermometerItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        if (context.getPlayer() == null) return InteractionResult.PASS;
        if (context.getPlayer() instanceof ServerPlayer player) measure(player);
        return InteractionResult.sidedSuccess(context.getLevel().isClientSide());
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        if (player instanceof ServerPlayer serverPlayer) measure(serverPlayer);
        return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide());
    }

    private static void measure(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        BlockPos eye = BlockPos.containing(player.getEyePosition());
        Component message;
        if (player.isShiftKeyDown()) {
            message = Component.translatable("real_thermal.body", number(HeatSimulation.body(player)),
                    number(HeatSimulation.feelsLike(player)), number(HeatSimulation.sampleAirC(level, eye)));
        } else {
            BlockHitResult hit = getPlayerPOVHitResult(level, player, ClipContext.Fluid.ANY);
            BlockPos pos = hit.getType() == HitResult.Type.BLOCK ? hit.getBlockPos() : eye;
            BlockState state = level.getBlockState(pos);
            BlockPos adjacent = pos.relative(hit.getDirection());
            if (state.is(Blocks.WATER) && HeatSimulation.sampleBlockC(level, pos) <= 1) {
                level.sendParticles(player, ParticleTypes.SNOWFLAKE, false,
                        pos.getX() + 0.5, pos.getY() + 0.95, pos.getZ() + 0.5, 6, 0.2, 0.05, 0.2, 0.01);
            }
            if (hit.getType() == HitResult.Type.BLOCK && level.getBlockState(adjacent).isAir()) {
                message = Component.translatable("real_thermal.sample_face", state.getBlock().getName(),
                        reading(level, pos), reading(level, adjacent));
            } else {
                message = Component.translatable("real_thermal.sample", state.getBlock().getName(), reading(level, pos));
            }
        }
        player.displayClientMessage(message, true);
    }

    private static String reading(ServerLevel level, BlockPos pos) {
        return number(HeatSimulation.temperature(level, pos, level.getBlockState(pos)));
    }

    private static String number(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("real_thermal.hint.sample").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("real_thermal.hint.body").withStyle(ChatFormatting.GRAY));
    }
}

