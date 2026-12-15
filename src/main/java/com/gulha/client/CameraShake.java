package com.gulha.client;

import com.gulha.Gulha;
import com.gulha.GulhaMod;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** The view trembles with his footsteps when he is close. */
@Mod.EventBusSubscriber(modid = GulhaMod.ID, value = Dist.CLIENT)
public class CameraShake {
    @SubscribeEvent
    public static void shake(ViewportEvent.ComputeCameraAngles event) {
        Minecraft game = Minecraft.getInstance();
        if (game.player == null || game.level == null || game.isPaused()) return;
        float power = 0;
        for (Gulha g : game.level.getEntitiesOfClass(Gulha.class, game.player.getBoundingBox().inflate(30))) {
            float near = Mth.clamp(1.0F - g.distanceTo(game.player) / 30.0F, 0, 1);
            power = Math.max(power, near * Math.min(g.walkAnimation.speed(), 1.0F));
        }
        if (power <= 0.01F) return;
        float time = game.player.tickCount + (float) event.getPartialTick();
        event.setPitch(event.getPitch() + Mth.sin(time * 1.9F) * power * 0.8F);
        event.setRoll(event.getRoll() + Mth.sin(time * 1.3F) * power * 0.6F);
    }
}
