package com.sheridan.gcr.client.recoil.GPAF;

import com.sheridan.gcr.GCR;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.Commands;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

@EventBusSubscriber(modid = GCR.MODID, value = Dist.CLIENT)
public final class RecoilDemoEntry {
    private RecoilDemoEntry() {}

    @SubscribeEvent
    public static void hideHudDuringTest(RenderGuiEvent.Pre event) {
        if (Minecraft.getInstance().screen instanceof RecoilTestScreen) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void register(RegisterClientCommandsEvent event) {
        if (!GCR.IS_DEVELOPMENT) {
            return;
        }
        event.getDispatcher().register(Commands.literal("gcr:gpaf").executes(command -> {
            var client = Minecraft.getInstance();
            client.tell(() -> Minecraft.getInstance().setScreen(new RecoilProjectsScreen(null)));
            return 1;
        }));
    }
}
