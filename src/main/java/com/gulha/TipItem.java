package com.gulha;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.item.Item;
import javax.annotation.Nullable;
import java.util.List;

/** Shows the name of the mod in blue in the tooltip, like the big mods do. */
public class TipItem extends Item {
    public TipItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tips, TooltipFlag flag) {
        super.appendHoverText(stack, level, tips, flag);
        tips.add(Component.literal("i_JACOB-Gulha").withStyle(ChatFormatting.BLUE, ChatFormatting.ITALIC));
    }
}
