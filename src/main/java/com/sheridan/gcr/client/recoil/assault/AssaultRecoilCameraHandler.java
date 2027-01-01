package com.sheridan.gcr.client.recoil.assault;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sheridan.gcr.client.model.modular.IGunModel;
import com.sheridan.gcr.client.recoil.IRecoilCameraHandler;
import com.sheridan.gcr.client.recoil.GPAF.export.ExportedAxis;
import com.sheridan.gcr.client.recoil.GPAF.export.ExportedEvent;
import com.sheridan.gcr.client.recoil.GPAF.export.ExportedPivotHelper;
import com.sheridan.gcr.client.recoil.GPAF.export.ExportedRecoilData;
import com.sheridan.gcr.modularSys.modules.guns.IGun;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.joml.Quaternionf;
import org.joml.Vector2f;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@OnlyIn(Dist.CLIENT)
public class AssaultRecoilCameraHandler implements IRecoilCameraHandler {
    private final IRecoilCameraHandler previous;
    private final Vector2f trans = new Vector2f();
    private volatile boolean clearPending;
    private final Quaternionf renderRotation = new Quaternionf();
    private final Map<ExportedAxis, List<ExportedEvent>> events = new ConcurrentHashMap<>();
    private volatile ExportedRecoilData data = ExportedRecoilData.EMPTY;

    // Camera axes in execution order
    private final ExportedAxis rx1 = new ExportedAxis("view_rand_slow.rx", ExportedAxis.EventPolicy.QUEUE);
    private final ExportedAxis ry2 = new ExportedAxis("view_rand_slow.ry", ExportedAxis.EventPolicy.QUEUE);
    private final ExportedAxis rx3 = new ExportedAxis("view_rand_fast.rx", ExportedAxis.EventPolicy.SINGLE);
    private final ExportedAxis ry4 = new ExportedAxis("view_rand_fast.ry", ExportedAxis.EventPolicy.SINGLE);
    private final ExportedAxis rx5 = new ExportedAxis("view_up.rx", ExportedAxis.EventPolicy.QUEUE);
    private final ExportedAxis tz6 = new ExportedAxis("cam_shake.tz", ExportedAxis.EventPolicy.QUEUE);
    private final ExportedAxis rx7 = new ExportedAxis("cam_shake.rx", ExportedAxis.EventPolicy.SINGLE);
    private final ExportedAxis ry8 = new ExportedAxis("cam_shake.ry", ExportedAxis.EventPolicy.QUEUE);
    private final ExportedAxis rz9 = new ExportedAxis("cam_shake.rz", ExportedAxis.EventPolicy.QUEUE);
    private final ExportedAxis[] allAxes = {
        rx1, ry2, rx3, ry4, rx5, tz6, rx7, ry8,
        rz9
    };

    public AssaultRecoilCameraHandler(IRecoilCameraHandler previous) {
        this.previous = previous;
        for (ExportedAxis axis : allAxes) {
            events.put(axis, List.of());
        }
    }

    public IRecoilCameraHandler getPrevious() {
        return previous;
    }

    public void applyData(ExportedRecoilData nextData) {
        if (nextData == null) {
            return;
        }
        this.data = nextData;
        nextData.applyCameraAxes(allAxes);
    }

    public void onShoot(long now, double interval) {
        double noisex1 = com.sheridan.gcr.client.recoil.GPAF.variables.impl.GCRVariableProvider.INSTANCE.noiseRandX1.value;
        double ads = com.sheridan.gcr.Client.getAimingProgress();
        double noisey1 = com.sheridan.gcr.client.recoil.GPAF.variables.impl.GCRVariableProvider.INSTANCE.noiseRandY1.value;
        double noisex2 = com.sheridan.gcr.client.recoil.GPAF.variables.impl.GCRVariableProvider.INSTANCE.noiseRandX2.value;
        double noisey2 = com.sheridan.gcr.client.recoil.GPAF.variables.impl.GCRVariableProvider.INSTANCE.noiseRandY2.value;
        double r_heat1 = com.sheridan.gcr.client.recoil.GPAF.variables.impl.GCRVariableProvider.INSTANCE.recoilRandHeat.value;
        double rand8 = com.sheridan.gcr.client.recoil.GPAF.variables.impl.GCRVariableProvider.INSTANCE.shotRand8.value;
        double rand6 = com.sheridan.gcr.client.recoil.GPAF.variables.impl.GCRVariableProvider.INSTANCE.shotRand6.value;
        double rand7 = com.sheridan.gcr.client.recoil.GPAF.variables.impl.GCRVariableProvider.INSTANCE.shotRand7.value;
        double recoil = com.sheridan.gcr.Client.WEAPON_STATUS.getImpulse();
        double control = com.sheridan.gcr.Client.WEAPON_STATUS.getRecoilControl();
        double stable = com.sheridan.gcr.Client.WEAPON_STATUS.getStability();

        double stable_factor = Math.max((-0.6) * (stable - 1) + 1 + 0.2, 1 / (stable - (-10)));
        double control_factor = Math.max((-0.7) * (control - 1) + 1 + 0.2, 1 / (control - (-10)));
        double pitch = recoil * 0.9 + control_factor * 0.1;
        double sway_slow = recoil * 0.2 + control_factor * 0.6 + stable_factor * 0.2;
        double sway_fast = stable_factor * 0.6 + control_factor * 0.25 + recoil * 0.15;
        double cam_shake = recoil * 0.5 + stable_factor * 0.25 + control_factor * 0.25;

        rx1.dispatch(events, rx1.createEvent(now, interval, 1, noisex1 * 0.2 * (1 - ads) * sway_slow));
        ry2.dispatch(events, ry2.createEvent(now, interval, 1, noisey1 * (0.1 + ads * 0.15) * sway_slow));
        rx3.dispatch(events, rx3.createEvent(now, interval, 1, noisex2 * 0.3 * (1 - ads) * sway_fast));
        ry4.dispatch(events, ry4.createEvent(now, interval, 1, noisey2 * (0.15 + ads * 0.2) * sway_fast));
        rx5.dispatch(events, rx5.createEvent(now, interval, 1, (0.25 + Math.max(ads, r_heat1) * 0.5 + ads * 0.25) * pitch));
        tz6.dispatch(events, tz6.createEvent(now, interval, 1, ads * ads));
        rx7.dispatch(events, rx7.createEvent(now, interval, 1, (rand8 - 0.5) * cam_shake));
        ry8.dispatch(events, ry8.createEvent(now, interval, 1, (rand6 - 0.5) * 2 * cam_shake));
        rz9.dispatch(events, rz9.createEvent(now, interval, 1, (1 + rand7 * 0.5 - 0.5) * Math.sqrt(recoil) * cam_shake));
    }

    public void onGunEquip() {
        for (ExportedAxis axis : allAxes) {
            events.put(axis, List.of());
        }
        clearPending = true;
    }

    @Override
    public void update(float deltaTicks) {
        if (clearPending) {
            clearPending = false;
            trans.zero();
        }
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            trans.zero();
            return;
        }
        long now = System.nanoTime();
        float speedX = rx1.calc(now, events) + rx3.calc(now, events) + rx5.calc(now, events);
        float speedY = ry2.calc(now, events) + ry4.calc(now, events);
        float sampledTransX = 0f;
        float sampledTransY = 0f;
        float deltaPitch = -speedX - (sampledTransX - trans.x);
        float deltaYaw = -speedY - (sampledTransY - trans.y);
        trans.set(sampledTransX, sampledTransY);
        if (Float.isFinite(deltaPitch) && deltaPitch != 0f) {
            player.setXRot(Math.clamp(player.getXRot() + deltaPitch, -90f, 90f));
        }
        if (Float.isFinite(deltaYaw) && deltaYaw != 0f) {
            player.setYRot(player.getYRot() + deltaYaw);
        }
    }

    @Override
    public void clear() {
        clearPending = true;
    }

    @Override
    public void onBobbingView(PoseStack poseStack, float partialTicks, IGun gun) {
        if (Minecraft.getInstance().player == null) {
            return;
        }
        long now = System.nanoTime();

        // Order 40: TRANSLATION
        float g0z = tz6.calc(now, events);
        if (g0z != 0f) {
            poseStack.translate(0f, 0f, g0z);
        }

        // Order 40: ROTATION
        float g1x = rx7.calc(now, events);
        float g1y = ry8.calc(now, events);
        float g1z = rz9.calc(now, events);
        if (g1x != 0f || g1y != 0f || g1z != 0f) {
            poseStack.mulPose(renderRotation.rotationXYZ(ExportedPivotHelper.radians(g1x), ExportedPivotHelper.radians(g1y), ExportedPivotHelper.radians(g1z)));
        }
    }

    @Override
    public float getUp() {
        return 0f;
    }

    @Override
    public void applyGunModelTransform(PoseStack poseStack, boolean aiming, float particleTicks, float recoilHeatRes, IGunModel model) {}
}
