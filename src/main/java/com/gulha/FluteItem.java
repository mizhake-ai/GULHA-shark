package com.gulha;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.item.TooltipFlag;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.Level;

/** A flute made from a shark tooth. Played to its end, it wakes him up. */
public class FluteItem extends Item {
    public FluteItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack held = player.getItemInHand(hand);
        if (!level.isClientSide) {
            boolean exists = !((ServerLevel) level).getEntities(EntityTypeTest.forClass(Gulha.class), g -> g.isAlive() && g.baby).isEmpty();
            if (exists || Summons.busy()) {
                player.displayClientMessage(Component.translatable("message.gulha.already"), true);
                return InteractionResultHolder.fail(held);
            }
            level.playSound(null, player.getX(), player.getY(), player.getZ(), GulhaMod.FLUTE_SOUND.get(),
                    SoundSource.PLAYERS, 2.0F, 1.0F);
        }
        player.startUsingItem(hand);
        return InteractionResultHolder.consume(player.getItemInHand(hand));
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tips, TooltipFlag flag) {
        super.appendHoverText(stack, level, tips, flag);
        tips.add(Component.translatable(getDescriptionId() + ".desc").withStyle(net.minecraft.ChatFormatting.GRAY));
    }

    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        return UseAnim.TOOT_HORN;
    }

    @Override
    public int getUseDuration(ItemStack stack) {
        return 100;
    }

    /** Released before the end: if the melody was played long enough it still calls. */
    @Override
    public void releaseUsing(ItemStack stack, Level level, LivingEntity entity, int timeLeft) {
        int used = getUseDuration(stack) - timeLeft;
        if (!level.isClientSide && used >= 60 && entity instanceof ServerPlayer player) {
            Summons.schedule(player);
            player.getCooldowns().addCooldown(this, 1200);
        }
    }

    @Override
    public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity entity) {
        if (!level.isClientSide && entity instanceof ServerPlayer player) {
            Summons.schedule(player);
            player.getCooldowns().addCooldown(this, 1200);
        }
        return stack;
    }
}
