package com.gulha;

import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.ToolActions;

/** Dirty shark tooth + a shovel or a brush = clean shark tooth. The tool is not used up, it only loses one use. */
public class CleanToothRecipe extends CustomRecipe {
    public CleanToothRecipe(ResourceLocation id, CraftingBookCategory category) {
        super(id, category);
    }

    private static boolean tool(ItemStack s) {
        return s.is(Items.BRUSH) || s.canPerformAction(ToolActions.SHOVEL_DIG);
    }

    @Override
    public boolean matches(CraftingContainer container, Level level) {
        boolean tooth = false, tool = false;
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack s = container.getItem(i);
            if (s.isEmpty()) continue;
            if (!tooth && s.is(GulhaMod.DIRTY_TOOTH.get())) tooth = true;
            else if (!tool && tool(s)) tool = true;
            else return false;
        }
        return tooth && tool;
    }

    @Override
    public ItemStack assemble(CraftingContainer container, RegistryAccess access) {
        return new ItemStack(GulhaMod.SHARK_TOOTH.get());
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return width * height >= 2;
    }

    @Override
    public NonNullList<ItemStack> getRemainingItems(CraftingContainer container) {
        NonNullList<ItemStack> rest = NonNullList.withSize(container.getContainerSize(), ItemStack.EMPTY);
        for (int i = 0; i < rest.size(); i++) {
            ItemStack s = container.getItem(i);
            if (s.isEmpty() || !tool(s)) continue;
            ItemStack copy = s.copy();
            copy.setCount(1);
            if (copy.isDamageableItem()) {
                copy.setDamageValue(copy.getDamageValue() + 1);
                if (copy.getDamageValue() >= copy.getMaxDamage()) copy = ItemStack.EMPTY;
            }
            rest.set(i, copy);
        }
        return rest;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return GulhaMod.CLEAN_TOOTH.get();
    }
}
