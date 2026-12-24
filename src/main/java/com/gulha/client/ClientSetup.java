package com.gulha.client;

import com.gulha.GulhaMod;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = GulhaMod.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public class ClientSetup {
    @SubscribeEvent
    public static void renderers(EntityRenderersEvent.RegisterRenderers e) {
        e.registerEntityRenderer(GulhaMod.GULHA.get(), GulhaRenderer::new);
        e.registerEntityRenderer(GulhaMod.BABY.get(), GulhaRenderer::new);
        e.registerEntityRenderer(GulhaMod.TENTACLE.get(), TentacleRenderer::new);
    }
}
