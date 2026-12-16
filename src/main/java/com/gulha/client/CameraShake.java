package com.gulha.client;

import com.gulha.Gulha;
import com.gulha.GulhaMod;
import com.gulha.Hold;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** The view trembles with his footsteps when he is close. */
@Mod.EventBusSubscriber(modid = GulhaMod.ID, value = Dist.CLIENT)
public class CameraShake {
    private static CameraType before;

    private static float throat;

    @SubscribeEvent
    public static void overlay(RenderGuiEvent.Pre event) {
        if (throat <= 0.01F) return;
        int w = event.getWindow().getGuiScaledWidth(), h = event.getWindow().getGuiScaledHeight();
        int edge = ((int) (throat * 235) << 24) | 0x5A0A14, centre = ((int) (throat * 255) << 24) | 0x1A0206;
        event.getGuiGraphics().fillGradient(0, 0, w, h, edge, centre);
    }

    @SubscribeEvent
    public static void camera(TickEvent.ClientTickEvent event) {
        Minecraft game = Minecraft.getInstance();
        if (event.phase != TickEvent.Phase.END) return;
        boolean held = game.player != null && game.player.getVehicle() instanceof Gulha;
        throat = 0;
        if (held) {
            Gulha g = (Gulha) game.player.getVehicle();
            int length = Hold.length(g.kind());
            if (g.action() == Gulha.HOLD && g.kind() != Hold.SLAM && g.kind() < Hold.SPIT_SIDE && g.actionTicks > length - 14) {
                // Swallowed: first person, and the view darkens down the throat.
                throat = Math.min(1.0F, (g.actionTicks - (length - 14)) / 14.0F);
                if (game.options.getCameraType() != CameraType.FIRST_PERSON) game.options.setCameraType(CameraType.FIRST_PERSON);
                return;
            }
        }
        if (held && before == null) {
            before = game.options.getCameraType();
            game.options.setCameraType(CameraType.THIRD_PERSON_BACK);
        } else if (!held && before != null) {
            game.options.setCameraType(before);
            before = null;
        }
    }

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
