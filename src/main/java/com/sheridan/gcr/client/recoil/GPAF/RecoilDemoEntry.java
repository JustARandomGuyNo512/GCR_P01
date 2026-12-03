package com.sheridan.gcr.client.recoil.GPAF;

import com.sheridan.gcr.GCR;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;

import java.io.IOException;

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
    public static void addTitleButton(ScreenEvent.Init.Post event) {
        if (GCR.IS_DEVELOPMENT && event.getScreen() instanceof TitleScreen title) {
            event.addListener(Button.builder(Component.literal("GPAF"), button -> open(title))
                    .bounds(5, 5, 52, 20).build());
        }
    }

    @SubscribeEvent
    public static void register(RegisterClientCommandsEvent event) {
        if (!GCR.IS_DEVELOPMENT) {
            return;
        }
        event.getDispatcher().register(Commands.literal("gcr:gpaf").executes(command -> {
            var client = Minecraft.getInstance();
            client.tell(() -> open(null));
            return 1;
        }));
    }

    private static void open(TitleScreen parent) {
        Minecraft client = Minecraft.getInstance();
        RecoilPlan active = GpafRecoilUpdater.activePlan();
        if (active != null) {
            client.setScreen(new RecoilEditorScreen(parent, active, ""));
            return;
        }
        try {
            client.setScreen(new RecoilEditorScreen(parent, RecoilPlanFiles.load(), ""));
        } catch (IOException e) {
            try {
                client.setScreen(new RecoilEditorScreen(parent, RecoilPlanFiles.loadPreset(), e.getMessage()));
            } catch (IOException presetError) {
                client.setScreen(new AlertScreen(() -> client.setScreen(parent),
                        Component.literal("GPAF"), Component.literal(presetError.getMessage())));
            }
        }
    }
}
