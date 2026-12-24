package com.gulha.client;

import com.gulha.GulhaMod;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** On screen: the four squares that fill while the talisman is charged, and the red arrow that points to GULHA. */
@Mod.EventBusSubscriber(modid = GulhaMod.ID, value = Dist.CLIENT)
public class TalismanHud {
    private static long arrowUntil;

    @SubscribeEvent
    public static void click(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.isAttack() && mc.player != null && mc.level != null && mc.player.getMainHandItem().is(GulhaMod.TALISMAN.get())) {
            arrowUntil = mc.level.getGameTime() + 200;
        }
    }

    @SubscribeEvent
    public static void draw(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.options.hideGui) return;
        GuiGraphics gfx = event.getGuiGraphics();
        int w = event.getWindow().getGuiScaledWidth(), h = event.getWindow().getGuiScaledHeight();
        if (mc.player.isUsingItem() && mc.player.getUseItem().is(GulhaMod.TALISMAN.get())) {
            int ticks = mc.player.getTicksUsingItem();
            for (int i = 0; i < 4; i++) {
                int x = w / 2 - 36 + i * 20, y = h - 62;
                gfx.fill(x - 1, y - 1, x + 15, y + 15, 0xFF14301A);
                gfx.fill(x, y, x + 14, y + 14, 0xAA0A140C);
                float fill = Mth.clamp((ticks - i * 20) / 20.0F, 0, 1);
                int rows = Math.round(14 * fill);
                if (rows > 0) gfx.fill(x, y + 14 - rows, x + 14, y + 14, fill >= 1 ? 0xFF3DDC57 : 0xFF2A9E3F);
            }
        }
        ItemStack held = mc.player.getMainHandItem();
        if (!held.is(GulhaMod.TALISMAN.get()) || mc.level.getGameTime() >= arrowUntil) return;
        CompoundTag tag = held.getTag();
        int cx = w / 2, cy = h / 2 - 60;
        if (tag == null || !tag.getBoolean("Known")) {
            gfx.drawCenteredString(mc.font, Component.translatable("message.gulha.unknown"), cx, cy, 0xFFFF5555);
            return;
        }
        double dx = tag.getDouble("X") - mc.player.getX(), dz = tag.getDouble("Z") - mc.player.getZ();
        // Yaw grows clockwise and 0 looks south, so the direction to the target is atan2(-dx, dz).
        float relative = Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(-dx, dz)) - mc.player.getYRot());
        gfx.pose().pushPose();
        gfx.pose().translate(cx, cy, 0);
        gfx.pose().mulPose(Axis.ZP.rotationDegrees(relative));
        gfx.fill(-2, -12, 3, 10, 0xFFE02020);
        for (int row = 0; row < 12; row++) gfx.fill(-row, -24 + row, row + 1, -23 + row, 0xFFE02020);
        gfx.pose().popPose();
        String meters = (int) Math.sqrt(dx * dx + dz * dz) + " m";
        gfx.drawCenteredString(mc.font, meters, cx, cy + 22, 0xFFFFFFFF);
    }
}
