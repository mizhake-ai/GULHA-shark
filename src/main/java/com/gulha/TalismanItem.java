package com.gulha;

import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.List;

/**
 * A green stone in the middle of old ruins. Left click shows a red arrow towards the nearest GULHA that is known;
 * holding right click fills four squares, and on release that many pairs of tentacles come out of the ground.
 */
public class TalismanItem extends Item {
    public TalismanItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        player.startUsingItem(hand);
        return InteractionResultHolder.consume(player.getItemInHand(hand));
    }

    @Override public UseAnim getUseAnimation(ItemStack stack) { return UseAnim.BOW; }
    @Override public int getUseDuration(ItemStack stack) { return 72000; }

    @Override
    public void releaseUsing(ItemStack stack, Level level, LivingEntity entity, int timeLeft) {
        if (level.isClientSide || !(entity instanceof ServerPlayer player)) return;
        int charge = Math.min(4, (getUseDuration(stack) - timeLeft) / 20);
        if (charge < 1) return;
        Tentacles.unleash(player, charge);
        player.getCooldowns().addCooldown(this, 200);
    }

    /** Keeps the position of the nearest known GULHA in the item, which the screen reads for the arrow. */
    @Override
    public void inventoryTick(ItemStack stack, Level level, Entity holder, int slot, boolean selected) {
        if (level.isClientSide || !(level instanceof ServerLevel server) || holder.tickCount % 20 != 0) return;
        GulhaTracker.Spot spot = GulhaTracker.get(server).nearest(level.dimension().location().toString(), holder.getX(), holder.getZ());
        CompoundTag tag = stack.getOrCreateTag();
        tag.putBoolean("Known", spot != null);
        if (spot != null) {
            tag.putDouble("X", spot.x());
            tag.putDouble("Z", spot.z());
        }
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tips, TooltipFlag flag) {
        super.appendHoverText(stack, level, tips, flag);
        tips.add(Component.translatable(getDescriptionId() + ".desc").withStyle(ChatFormatting.GRAY));
        tips.add(Component.translatable(getDescriptionId() + ".desc2").withStyle(ChatFormatting.GRAY));
    }
}
