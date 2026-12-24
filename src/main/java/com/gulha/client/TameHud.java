package com.gulha.client;

import com.gulha.Gulha;
import com.gulha.GulhaMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** A white round clock beside the hotbar: the minutes left of the baby's taming, from 60 to 0. */
@Mod.EventBusSubscriber(modid = GulhaMod.ID, value = Dist.CLIENT)
public class TameHud {
    @SubscribeEvent
    public static void draw(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.options.hideGui) return;
        Gulha mine = null;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof Gulha g && g.baby && mc.player.getUUID().equals(g.ownerId())) {
                mine = g;
                break;
            }
        }
        if (mine == null) return;
        GuiGraphics gfx = event.getGuiGraphics();
        int w = event.getWindow().getGuiScaledWidth(), h = event.getWindow().getGuiScaledHeight();
        int cx = w / 2 + 112, cy = h - 40, r = 10;
        float fraction = Mth.clamp(mine.tameLeftSync() / 72000.0F, 0, 1);
        for (int dy = -r; dy <= r; dy++) {
            for (int dx = -r; dx <= r; dx++) {
                int d = dx * dx + dy * dy;
                if (d > r * r) continue;
                double angle = Math.atan2(dx, -dy);
                if (angle < 0) angle += Math.PI * 2;
                boolean left = angle / (Math.PI * 2) <= fraction;
                int color = d > (r - 1) * (r - 1) ? 0xFFFFFFFF : left ? 0xE6FFFFFF : 0x80303030;
                gfx.fill(cx + dx, cy + dy, cx + dx + 1, cy + dy + 1, color);
            }
        }
        String minutes = Integer.toString((int) Math.ceil(mine.tameLeftSync() / 1200.0));
        gfx.drawString(mc.font, minutes, cx - mc.font.width(minutes) / 2, cy - 4, 0xFF202020);
    }
}
