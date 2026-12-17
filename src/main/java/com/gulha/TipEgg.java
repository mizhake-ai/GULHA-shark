package com.gulha;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraftforge.common.ForgeSpawnEggItem;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import java.util.List;

/** Shows the name of the mod in blue in the tooltip, like the big mods do. */
public class TipEgg extends ForgeSpawnEggItem {
    public TipEgg(Supplier<? extends EntityType<? extends Mob>> type, int back, int fore, Properties properties) {
        super(type, back, fore, properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tips, TooltipFlag flag) {
        super.appendHoverText(stack, level, tips, flag);
        tips.add(Component.literal("i_JACOB-Gulha").withStyle(ChatFormatting.BLUE, ChatFormatting.ITALIC));
    }
}
