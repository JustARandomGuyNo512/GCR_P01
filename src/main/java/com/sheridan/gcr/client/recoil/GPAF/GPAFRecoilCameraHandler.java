package com.sheridan.gcr.client.recoil.GPAF;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sheridan.gcr.client.model.modular.IGunModel;
import com.sheridan.gcr.client.recoil.IRecoilCameraHandler;
import com.sheridan.gcr.client.recoil.RecoilCameraHandler;
import com.sheridan.gcr.modularSys.modules.guns.IGun;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.joml.Quaternionf;
import org.joml.Vector2f;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.Target;

@OnlyIn(Dist.CLIENT)
public final class GPAFRecoilCameraHandler implements IRecoilCameraHandler {
    private final GPAFRecoilUpdater updater;
    private final IRecoilCameraHandler previous;

    // Weapon thread (100 Hz update) state: speed (deg/update) and currently applied view transform offset (deg).
    private final Vector2f speed = new Vector2f();
    private final Vector2f trans = new Vector2f();
    private final Vector2f sampledTrans = new Vector2f();
    private volatile boolean clearPending;

    // Client render thread (onBobbingView) state.
    private final RecoilInstance.Sample renderSample = new RecoilInstance.Sample();
    private final Quaternionf renderRotation = new Quaternionf();

    private GPAFRecoilCameraHandler(GPAFRecoilUpdater updater, IRecoilCameraHandler previous) {
        this.updater = updater;
        this.previous = previous;
    }

    static GPAFRecoilCameraHandler install(GPAFRecoilUpdater updater) {
        IRecoilCameraHandler current = RecoilCameraHandler.getInstance();
        IRecoilCameraHandler previous = current instanceof GPAFRecoilCameraHandler gpaf ? gpaf.previous : current;
        var handler = new GPAFRecoilCameraHandler(updater, previous);
        RecoilCameraHandler.setInstance(handler);
        return handler;
    }

    static boolean restorePrevious() {
        if (RecoilCameraHandler.getInstance() instanceof GPAFRecoilCameraHandler gpaf) {
            RecoilCameraHandler.setInstance(gpaf.previous);
            return true;
        }
        return false;
    }

    @Override
    public void update(float deltaTicks) {
        if (clearPending) {
            clearPending = false;
            speed.zero();
            trans.zero();
        }
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            speed.zero();
            trans.zero();
            return;
        }
        RecoilInstance instance = updater.activeInstance(player);
        if (instance == null) {
            if (trans.x != 0f || trans.y != 0f) {
                applyViewDelta(player, trans.x, trans.y);
                trans.zero();
            }
            speed.zero();
            return;
        }
        instance.sampleCameraView(System.nanoTime(), speed, sampledTrans);
        // Positive rx pitches up (Minecraft xRot decreases); positive ry turns left (yRot decreases).
        // View-transform applies only the delta from the previously applied offset so it never accumulates.
        float deltaPitch = -speed.x - (sampledTrans.x - trans.x);
        float deltaYaw = -speed.y - (sampledTrans.y - trans.y);
        trans.set(sampledTrans);
        if (deltaPitch != 0f || deltaYaw != 0f) {
            applyViewDelta(player, deltaPitch, deltaYaw);
        }
    }

    private static void applyViewDelta(LocalPlayer player, float deltaPitch, float deltaYaw) {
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
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        RecoilInstance instance = updater.renderInstance(player);
        if (instance == null) {
            return;
        }
        instance.sampleCameraTransform(System.nanoTime(), renderSample);
        applyCameraSample(poseStack, instance.plan(), renderSample, renderRotation);
    }

    static void applyCameraSample(PoseStack poseStack, RecoilPlan plan, RecoilInstance.Sample sample,
                                  Quaternionf rotation) {
        var groups = plan.cameraGroups();
        for (int i = 0; i < groups.size(); i++) {
            float x = sample.value(i, 0);
            float y = sample.value(i, 1);
            float z = sample.value(i, 2);
            if (x == 0f && y == 0f && z == 0f) {
                continue;
            }
            RecoilPlan.Group group = groups.get(i);
            if (group.target() == Target.TRANSLATION) {
                poseStack.translate(x, y, z);
            } else {
                poseStack.mulPose(rotation.rotationXYZ(
                        (float) Math.toRadians((double) x % 360d),
                        (float) Math.toRadians((double) y % 360d),
                        (float) Math.toRadians((double) z % 360d)));
            }
        }
    }

    @Override
    public float getUp() {
        return 0f;
    }

    @Override
    public void applyGunModelTransform(PoseStack poseStack, boolean aiming, float particleTicks, float recoilHeatRes, IGunModel model) {}
}
