package com.sheridan.gcr.client.recoil.assault;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sheridan.gcr.client.model.modular.IGunModel;
import com.sheridan.gcr.client.model.modular.IModularModel;
import com.sheridan.gcr.client.recoil.IRecoilUpdater;
import com.sheridan.gcr.client.recoil.GPAF.RecoilVariableProviders;
import com.sheridan.gcr.client.recoil.GPAF.export.ExportedAxis;
import com.sheridan.gcr.client.recoil.GPAF.export.ExportedEvent;
import com.sheridan.gcr.client.recoil.GPAF.export.ExportedPivotHelper;
import com.sheridan.gcr.client.recoil.GPAF.export.ExportedRecoilData;
import com.sheridan.gcr.items.GunItem;
import com.sheridan.gcr.modularSys.modules.guns.IGun;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.joml.Quaternionf;
import org.joml.Vector2f;
import org.joml.Vector3f;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@OnlyIn(Dist.CLIENT)
public class AssaultRecoilUpdater implements IRecoilUpdater {
    private final IRecoilUpdater previous;
    private final AssaultRecoilCameraHandler cameraHandler;
    private final Quaternionf renderRotation = new Quaternionf();
    private final Vector2f cameraStep = new Vector2f();
    private final Map<ExportedAxis, List<ExportedEvent>> events = new ConcurrentHashMap<>();
    private volatile ExportedRecoilData data = ExportedRecoilData.EMPTY;
    private volatile long lastShootNanos;

    // Axes in execution order
    private final ExportedAxis ty1 = new ExportedAxis("stroke.ty", ExportedAxis.EventPolicy.QUEUE);
    private final ExportedAxis tz2 = new ExportedAxis("stroke.tz", ExportedAxis.EventPolicy.QUEUE);
    private final ExportedAxis rx3 = new ExportedAxis("rot_rand_fast.rx", ExportedAxis.EventPolicy.QUEUE);
    private final ExportedAxis ry4 = new ExportedAxis("rot_rand_fast.ry", ExportedAxis.EventPolicy.QUEUE);
    private final ExportedAxis tx5 = new ExportedAxis("offest.tx", ExportedAxis.EventPolicy.QUEUE);
    private final ExportedAxis ty6 = new ExportedAxis("offest.ty", ExportedAxis.EventPolicy.QUEUE);
    private final ExportedAxis tx7 = new ExportedAxis("roll_z.tx", ExportedAxis.EventPolicy.SINGLE);
    private final ExportedAxis rx8 = new ExportedAxis("rise.rx", ExportedAxis.EventPolicy.QUEUE);
    private final ExportedAxis rx9 = new ExportedAxis("rand_rot_slow.rx", ExportedAxis.EventPolicy.QUEUE);
    private final ExportedAxis ry10 = new ExportedAxis("rand_rot_slow.ry", ExportedAxis.EventPolicy.QUEUE);
    private final ExportedAxis rz11 = new ExportedAxis("roll_z.rz", ExportedAxis.EventPolicy.QUEUE);
    private final ExportedAxis tx12 = new ExportedAxis("back_kick.tx", ExportedAxis.EventPolicy.SINGLE);
    private final ExportedAxis tz13 = new ExportedAxis("back_kick.tz", ExportedAxis.EventPolicy.SINGLE);
    private final ExportedAxis ty14 = new ExportedAxis("roll_kick.ty", ExportedAxis.EventPolicy.SINGLE);
    private final ExportedAxis rx15 = new ExportedAxis("roll_kick.rx", ExportedAxis.EventPolicy.SINGLE);
    private final ExportedAxis ry16 = new ExportedAxis("roll_kick.ry", ExportedAxis.EventPolicy.SINGLE);
    private final ExportedAxis ty17 = new ExportedAxis("up_lift.ty", ExportedAxis.EventPolicy.QUEUE);
    private final ExportedAxis rx18 = new ExportedAxis("shake.rx", ExportedAxis.EventPolicy.SINGLE);
    private final ExportedAxis ry19 = new ExportedAxis("shake.ry", ExportedAxis.EventPolicy.SINGLE);
    private final ExportedAxis[] allAxes = {
        ty1, tz2, rx3, ry4, tx5, ty6, tx7, rx8,
        rx9, ry10, rz11, tx12, tz13, ty14, rx15, ry16,
        ty17, rx18, ry19
    };

    private IGunModel pivotModel;
    private Vector3f pivot_REAR_HAND;
    private Vector3f pivot_ROLL_HEIGHT;

    public AssaultRecoilUpdater(IRecoilUpdater previous, AssaultRecoilCameraHandler cameraHandler) {
        this.previous = previous;
        this.cameraHandler = cameraHandler;
        for (ExportedAxis axis : allAxes) {
            events.put(axis, List.of());
        }
    }

    public IRecoilUpdater getPrevious() {
        return previous;
    }

    public AssaultRecoilCameraHandler getCameraHandler() {
        return cameraHandler;
    }

    public ExportedRecoilData getData() {
        return data;
    }

    public void loadPreset(ResourceLocation location) throws IOException {
        applyData(ExportedRecoilData.load(location));
    }

    public void applyData(ExportedRecoilData nextData) {
        if (nextData == null) {
            return;
        }
        this.data = nextData;
        nextData.applyGunAxes(allAxes);
        RecoilVariableProviders.applyDataConfig(nextData.data());
        if (cameraHandler != null) {
            cameraHandler.applyData(nextData);
        }
    }

    @Override
    public void onShoot(Player player) {
        if (player == null) {
            return;
        }
        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof GunItem item)) {
            return;
        }
        IGun gun = item.getGun();
        long now = System.nanoTime();
        double interval = ExportedPivotHelper.shotIntervalNanos(stack, gun) * 1e-9;
        lastShootNanos = now;

        double ads = com.sheridan.gcr.Client.getAimingProgress();
        double rand1 = com.sheridan.gcr.client.recoil.GPAF.variables.impl.GCRVariableProvider.INSTANCE.shotRand1.value;
        double is_scope = com.sheridan.gcr.client.recoil.GPAF.variables.impl.GCRVariableProvider.isUsingScope();
        double noisex2 = com.sheridan.gcr.client.recoil.GPAF.variables.impl.GCRVariableProvider.INSTANCE.noiseRandX2.value;
        double noisey2 = com.sheridan.gcr.client.recoil.GPAF.variables.impl.GCRVariableProvider.INSTANCE.noiseRandY2.value;
        double noisey1 = com.sheridan.gcr.client.recoil.GPAF.variables.impl.GCRVariableProvider.INSTANCE.noiseRandY1.value;
        double noisex1 = com.sheridan.gcr.client.recoil.GPAF.variables.impl.GCRVariableProvider.INSTANCE.noiseRandX1.value;
        double rpm = com.sheridan.gcr.client.recoil.GPAF.variables.impl.GCRVariableProvider.rpmRatio();
        double rand2 = com.sheridan.gcr.client.recoil.GPAF.variables.impl.GCRVariableProvider.INSTANCE.shotRand2.value;
        double r_heat1 = com.sheridan.gcr.client.recoil.GPAF.variables.impl.GCRVariableProvider.INSTANCE.recoilRandHeat.value;
        double rand3 = com.sheridan.gcr.client.recoil.GPAF.variables.impl.GCRVariableProvider.INSTANCE.shotRand3.value;
        double rand4 = com.sheridan.gcr.client.recoil.GPAF.variables.impl.GCRVariableProvider.INSTANCE.shotRand4.value;
        double recoil = com.sheridan.gcr.Client.WEAPON_STATUS.getImpulse();
        double control = com.sheridan.gcr.Client.WEAPON_STATUS.getRecoilControl();
        double stable = com.sheridan.gcr.Client.WEAPON_STATUS.getStability();

        double stable_factor = Math.max((-0.6) * (stable - 1) + 1 + 0.2, 1 / (stable - (-10)));
        double control_factor = Math.max((-0.7) * (control - 1) + 1 + 0.2, 1 / (control - (-10)));
        double pitch = recoil * 0.9 + control_factor * 0.1;
        double sway_slow = recoil * 0.2 + control_factor * 0.6 + stable_factor * 0.2;
        double sway_fast = stable_factor * 0.6 + control_factor * 0.25 + recoil * 0.15;
        double offset_sway = Math.pow(sway_slow * 0.7 + sway_fast * 0.3, 0.65);
        double hip_pitch = Math.sqrt(pitch);
        double hip_sway_slow = Math.pow(sway_slow, 0.75);
        double hip_sway_fast = Math.sqrt(sway_fast);

        ty1.dispatch(events, ty1.createEvent(now, interval, 1, 1 - ads));
        tz2.dispatch(events, tz2.createEvent(now, interval, 1 * (1 - ads * 0.5), (0.9 + rand1 * 0.2) * (1 - ads * (0.6 + 0.2 * is_scope)) * hip_pitch));
        rx3.dispatch(events, rx3.createEvent(now, interval, 1, noisex2 * 2 * (1 - ads) * hip_sway_fast));
        ry4.dispatch(events, ry4.createEvent(now, interval, 1, noisey2 * 2 * (1 - ads) * hip_sway_fast));
        tx5.dispatch(events, tx5.createEvent(now, interval, 1 - ads * 0.5, ((-noisey1) * 0.4 + (-noisey2) * 0.5) * (1 - ads * 0.8) * offset_sway));
        ty6.dispatch(events, ty6.createEvent(now, interval, 1 - ads * 0.5, ((-noisex1) * 0.7 + (-noisex2) * 0.4) * (1 - ads * 0.8) * offset_sway));
        tx7.dispatch(events, tx7.createEvent(now, interval, rpm, 1 - ads));
        rx8.dispatch(events, rx8.createEvent(now, interval, 1, (0.9 + rand2 * 0.2) * (r_heat1 * 0.3 + 0.7) * (1 - ads) * hip_pitch));
        rx9.dispatch(events, rx9.createEvent(now, interval, 1, noisex1 * 1.5 * (r_heat1 * 0.5 + 0.5) * (1 - ads) * hip_sway_slow));
        ry10.dispatch(events, ry10.createEvent(now, interval, 1, noisey1 * 1.5 * (r_heat1 * 0.5 + 0.5) * (1 - ads) * hip_sway_slow));
        rz11.dispatch(events, rz11.createEvent(now, interval, 1 - ads * 0.4, (0.8 + rand3 * 0.4) * (1 - ads * 0.85)));
        tx12.dispatch(events, tx12.createEvent(now, interval, Math.sqrt(rpm), (rand2 * 2 - 1) * (1 - ads)));
        tz13.dispatch(events, tz13.createEvent(now, interval, Math.sqrt(rpm) * (1.5 - r_heat1 * 0.5), 1 - ads * (0.4 + 0.3 * is_scope)));
        ty14.dispatch(events, ty14.createEvent(now, interval, rpm, 1 - ads * 0.9));
        rx15.dispatch(events, rx15.createEvent(now, interval, rpm, 1 - ads));
        ry16.dispatch(events, ry16.createEvent(now, interval, rpm, rand3 * 0.5 + rand1 * 0.5 + 0.25));
        ty17.dispatch(events, ty17.createEvent(now, interval, 1, (1 - ads) * pitch));
        rx18.dispatch(events, rx18.createEvent(now, interval, Math.sqrt(rpm), (rand4 * 2 - 1) * (1 - ads * 0.9)));
        ry19.dispatch(events, ry19.createEvent(now, interval, rpm, (rand1 * 2 - 1) * (1 - ads)));

        if (cameraHandler != null) {
            cameraHandler.onShoot(now, interval);
        }
    }

    @Override
    public void onGunEquip() {
        lastShootNanos = 0L;
        for (ExportedAxis axis : allAxes) {
            events.put(axis, List.of());
        }
        if (cameraHandler != null) {
            cameraHandler.onGunEquip();
        }
    }

    private void resolvePivots(IGunModel model) {
        if (model == pivotModel) {
            return;
        }
        pivotModel = model;
        IModularModel modular = model instanceof IModularModel m ? m : null;
        pivot_REAR_HAND = ExportedPivotHelper.resolveBone(modular, "REAR_HAND", 0f, 0f, 0f);
        pivot_ROLL_HEIGHT = ExportedPivotHelper.resolveBone(modular, "ROLL_HEIGHT", 0f, 0f, 0f);
    }

    @Override
    public void applyTransformPost(PoseStack poseStack, boolean aiming, float partialTicks, IGunModel model) {
        long now = System.nanoTime();
        resolvePivots(model);

        // Order 10: TRANSLATION
        float g0y = ty1.calc(now, events);
        float g0z = tz2.calc(now, events);
        if (g0y != 0f || g0z != 0f) {
            poseStack.translate(0f, g0y, g0z);
        }

        // Order 12: ROTATION
        float g1x = rx3.calc(now, events);
        float g1y = ry4.calc(now, events);
        if (g1x != 0f || g1y != 0f) {
            poseStack.mulPose(renderRotation.rotationXYZ(ExportedPivotHelper.radians(g1x), ExportedPivotHelper.radians(g1y), 0f));
        }

        // Order 12: TRANSLATION
        float g2x = tx5.calc(now, events);
        float g2y = ty6.calc(now, events);
        if (g2x != 0f || g2y != 0f) {
            poseStack.translate(g2x, g2y, 0f);
        }

        // Order 15: TRANSLATION
        float g3x = tx7.calc(now, events);
        if (g3x != 0f) {
            poseStack.translate(g3x, 0f, 0f);
        }

        // Order 20: ROTATION
        float g4x = rx8.calc(now, events);
        if (g4x != 0f) {
            poseStack.mulPose(renderRotation.rotationXYZ(ExportedPivotHelper.radians(g4x), 0f, 0f));
        }

        // Order 21: ROTATION
        float g5x = rx9.calc(now, events);
        float g5y = ry10.calc(now, events);
        if (g5x != 0f || g5y != 0f) {
            if (pivot_REAR_HAND != null) {
                poseStack.translate(pivot_REAR_HAND.x, pivot_REAR_HAND.y, pivot_REAR_HAND.z);
                poseStack.mulPose(renderRotation.rotationXYZ(ExportedPivotHelper.weightedRadians(g5x, 0.6666667f), ExportedPivotHelper.weightedRadians(g5y, 0.6666667f), 0f));
                poseStack.translate(-pivot_REAR_HAND.x, -pivot_REAR_HAND.y, -pivot_REAR_HAND.z);
            }
            poseStack.mulPose(renderRotation.rotationXYZ(ExportedPivotHelper.weightedRadians(g5x, 0.33333334f), ExportedPivotHelper.weightedRadians(g5y, 0.33333334f), 0f));
        }

        // Order 25: ROTATION
        float g6z = rz11.calc(now, events);
        if (g6z != 0f) {
            if (pivot_ROLL_HEIGHT != null) {
                poseStack.translate(pivot_ROLL_HEIGHT.x, pivot_ROLL_HEIGHT.y, pivot_ROLL_HEIGHT.z);
                poseStack.mulPose(renderRotation.rotationXYZ(0f, 0f, ExportedPivotHelper.radians(g6z)));
                poseStack.translate(-pivot_ROLL_HEIGHT.x, -pivot_ROLL_HEIGHT.y, -pivot_ROLL_HEIGHT.z);
            }
        }

        // Order 30: TRANSLATION
        float g7x = tx12.calc(now, events);
        float g7z = tz13.calc(now, events);
        if (g7x != 0f || g7z != 0f) {
            poseStack.translate(g7x, 0f, g7z);
        }

        // Order 40: TRANSLATION
        float g8y = ty14.calc(now, events);
        if (g8y != 0f) {
            poseStack.translate(0f, g8y, 0f);
        }

        // Order 40: ROTATION
        float g9x = rx15.calc(now, events);
        float g9y = ry16.calc(now, events);
        if (g9x != 0f || g9y != 0f) {
            if (pivot_REAR_HAND != null) {
                poseStack.translate(pivot_REAR_HAND.x, pivot_REAR_HAND.y, pivot_REAR_HAND.z);
                poseStack.mulPose(renderRotation.rotationXYZ(ExportedPivotHelper.radians(g9x), ExportedPivotHelper.radians(g9y), 0f));
                poseStack.translate(-pivot_REAR_HAND.x, -pivot_REAR_HAND.y, -pivot_REAR_HAND.z);
            }
        }

        // Order 50: TRANSLATION
        float g10y = ty17.calc(now, events);
        if (g10y != 0f) {
            poseStack.translate(0f, g10y, 0f);
        }

        // Order 60: ROTATION
        float g11x = rx18.calc(now, events);
        float g11y = ry19.calc(now, events);
        if (g11x != 0f || g11y != 0f) {
            if (pivot_REAR_HAND != null) {
                poseStack.translate(pivot_REAR_HAND.x, pivot_REAR_HAND.y, pivot_REAR_HAND.z);
                poseStack.mulPose(renderRotation.rotationXYZ(ExportedPivotHelper.weightedRadians(g11x, 0.5f), ExportedPivotHelper.weightedRadians(g11y, 0.5f), 0f));
                poseStack.translate(-pivot_REAR_HAND.x, -pivot_REAR_HAND.y, -pivot_REAR_HAND.z);
            }
            poseStack.mulPose(renderRotation.rotationXYZ(ExportedPivotHelper.weightedRadians(g11x, 0.5f), ExportedPivotHelper.weightedRadians(g11y, 0.5f), 0f));
        }
    }

    @Override
    public float getGunKickPitch() {
        long now = System.nanoTime() - 16_000_000;
        float total = 0f;
        if (rx3.getBallisticGain() != 0f) {
            total += -rx3.calc(now, events) * rx3.getBallisticGain();
        }
        if (rx8.getBallisticGain() != 0f) {
            total += -rx8.calc(now, events) * rx8.getBallisticGain();
        }
        if (rx9.getBallisticGain() != 0f) {
            total += -rx9.calc(now, events) * rx9.getBallisticGain();
        }
        if (rx15.getBallisticGain() != 0f) {
            total += -rx15.calc(now, events) * rx15.getBallisticGain();
        }
        if (rx18.getBallisticGain() != 0f) {
            total += -rx18.calc(now, events) * rx18.getBallisticGain();
        }
        return Float.isFinite(total) ? total : 0f;
    }

    @Override
    public float getGunKickYaw() {
        long now = System.nanoTime() - 16_000_000;
        float total = 0f;
        if (ry4.getBallisticGain() != 0f) {
            total += -ry4.calc(now, events) * ry4.getBallisticGain();
        }
        if (ry10.getBallisticGain() != 0f) {
            total += -ry10.calc(now, events) * ry10.getBallisticGain();
        }
        if (ry16.getBallisticGain() != 0f) {
            total += -ry16.calc(now, events) * ry16.getBallisticGain();
        }
        if (ry19.getBallisticGain() != 0f) {
            total += -ry19.calc(now, events) * ry19.getBallisticGain();
        }
        return Float.isFinite(total) ? total : 0f;
    }

    @Override
    public float distFromLastShoot() {
        long last = lastShootNanos;
        return last == 0L ? 0f : (System.nanoTime() - last) * 1e-9f;
    }

    @Override
    public void update(double timeDist) {}

    @Override
    public void applyImpulse(float impulseZ, float pitch, float yaw, float globalPitch, float globalYaw, float shakeRoll) {}

    @Override
    public float getRecoilHeat() {
        return 0f;
    }

    @Override
    public float getCamShakeZ() {
        return 0f;
    }

    @Override
    public Vector2f getCameraSpeed() {
        return cameraStep.zero();
    }
}
