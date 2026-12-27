package com.sheridan.gcr.client.recoil.GPAF;

import com.sheridan.gcr.Client;
import com.sheridan.gcr.client.recoil.RecoilHandler;
import com.sheridan.gcr.modularSys.modules.guns.IGun;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.lwjgl.glfw.GLFW;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilText.text;

@OnlyIn(Dist.CLIENT)
final class RecoilTestScreen extends Screen {
    private static final int BUTTON_WIDTH = 68;
    private static final int BUTTON_GAP = 5;
    private static final int MAX_SHOTS_PER_FRAME = 8;

    private final RecoilEditorScreen editor;
    private final GPAFRecoilUpdater updater;
    private final LocalPlayer player;
    private final ItemStack stack;
    private final IGun gun;
    private long interval;
    private long nextShot;
    private int remaining;
    private boolean automatic;
    private boolean aiming;
    private Button aimButton;
    private boolean cameraEnabled = true;
    private boolean gunEnabled = true;

    RecoilTestScreen(RecoilEditorScreen editor, GPAFRecoilUpdater updater, LocalPlayer player,
                     ItemStack stack, IGun gun) {
        super(Component.literal(text("GPAF Test", "GPAF 测试")));
        this.editor = editor;
        this.updater = updater;
        this.player = player;
        this.stack = stack;
        this.gun = gun;
    }

    @Override
    protected void init() {
        updater.setTestEnabled(gunEnabled, cameraEnabled);
        addRenderableWidget(Checkbox.builder(Component.literal(text("Camera", "相机")), font)
                .pos(8, 8)
                .selected(cameraEnabled)
                .onValueChange((box, selected) -> {
                    cameraEnabled = selected;
                    updater.setTestEnabled(gunEnabled, cameraEnabled);
                })
                .build());
        addRenderableWidget(Checkbox.builder(Component.literal(text("Gun", "枪械")), font)
                .pos(8, 30)
                .selected(gunEnabled)
                .onValueChange((box, selected) -> {
                    gunEnabled = selected;
                    updater.setTestEnabled(gunEnabled, cameraEnabled);
                })
                .build());
        int left = (width - 4 * BUTTON_WIDTH - 3 * BUTTON_GAP) / 2;
        int y = height * 3 / 4;
        addTrigger(left, y, text("Single", "单发"), () -> trigger(1, false));
        addTrigger(left + BUTTON_WIDTH + BUTTON_GAP, y, text("Burst", "连发"), () -> trigger(3, false));
        Button auto = addTrigger(left + 2 * (BUTTON_WIDTH + BUTTON_GAP), y, text("Full auto", "全自动"),
                () -> trigger(1, true));
        auto.setTooltip(Tooltip.create(Component.literal(text("Hold to repeat · Esc to edit",
                "按住持续触发 · Esc 返回编辑器"))));
        aimButton = addTrigger(left + 3 * (BUTTON_WIDTH + BUTTON_GAP), y, aimLabel(), this::toggleAim);
    }

    private String aimLabel() {
        return aiming ? text("Exit aim", "退出瞄准") : text("Aim", "瞄准");
    }

    private void toggleAim() {
        aiming = !aiming;
        Client.RIGHT_BUTTON_PRESSED.set(aiming);
        if (aimButton != null) {
            aimButton.setMessage(Component.literal(aimLabel()));
        }
    }

    private Button addTrigger(int x, int y, String title, Runnable action) {
        return addRenderableWidget(Button.builder(Component.literal(title), button -> action.run())
                .bounds(x, y, BUTTON_WIDTH, 20).build());
    }

    private void trigger(int count, boolean repeat) {
        if (!canTest()) {
            return;
        }
        long now = System.nanoTime();
        interval = GPAFRecoilUpdater.shotInterval(stack, gun);
        nextShot = now + interval;
        remaining = count - 1;
        automatic = repeat && mouseHeld();
        fireTestShot(now);
    }

    private void fireTestShot(long shotTime) {
        if (!gunEnabled && !cameraEnabled) {
            return;
        }
        RecoilVariableProviders.onShoot(shotTime, interval * 1e-9);
        updater.testShot(player, stack, gun, shotTime, interval);
    }

    private boolean canTest() {
        return minecraft.player == player && player.getMainHandItem() == stack
                && RecoilHandler.INSTANCE.getRecoilUpdater() == updater;
    }

    private boolean mouseHeld() {
        return GLFW.glfwGetMouseButton(minecraft.getWindow().getWindow(), GLFW.GLFW_MOUSE_BUTTON_LEFT)
                == GLFW.GLFW_PRESS;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (!canTest()) {
            onClose();
            return;
        }
        if (minecraft.isWindowActive()) {
            automatic &= mouseHeld();
            advance(System.nanoTime());
        } else {
            automatic = false;
            remaining = 0;
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void advance(long now) {
        int shots = 0;
        while ((automatic || remaining > 0) && now - nextShot >= 0L && shots < MAX_SHOTS_PER_FRAME) {
            fireTestShot(nextShot);
            nextShot += interval;
            if (!automatic) {
                remaining--;
            }
            shots++;
        }
        if (automatic && now - nextShot >= 0L) {
            nextShot = now + interval;
        }
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            automatic = false;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {}

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        minecraft.setScreen(editor);
    }

    @Override
    public void removed() {
        if (aiming) {
            aiming = false;
            Client.exitAds();
        }
        updater.clearTest();
        super.removed();
    }
}
