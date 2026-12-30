package com.sheridan.gcr.client.recoil.GPAF;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sheridan.gcr.Client;
import com.sheridan.gcr.client.DrawHolsterHandler;
import com.sheridan.gcr.client.model.modular.IGunModel;
import com.sheridan.gcr.client.model.modular.IModularModel;
import com.sheridan.gcr.client.recoil.IRecoilUpdater;
import com.sheridan.gcr.client.recoil.RecoilHandler;
import com.sheridan.gcr.items.GunItem;
import com.sheridan.gcr.modularSys.fire.IFireMode;
import com.sheridan.gcr.modularSys.modules.guns.IGun;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.joml.Quaternionf;
import org.joml.Vector2f;

import java.util.concurrent.ThreadLocalRandom;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.Target;
import static com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.Vec;

@OnlyIn(Dist.CLIENT)
final class GPAFRecoilUpdater implements IRecoilUpdater {
    private final RecoilInstance empty;
    private final IRecoilUpdater previous;
    private final RecoilInstance.Sample renderSample = new RecoilInstance.Sample();
    private final Quaternionf renderRotation = new Quaternionf();
    private final ThreadLocal<KickRead> kickRead = ThreadLocal.withInitial(KickRead::new);
    private final Vector2f cameraStep = new Vector2f();

    // The weapon thread publishes an immutable event history for both first-person rendering and firing.
    private volatile ShotSnapshot latest;
    // Test shots are published by the client main/render thread and read by both render and weapon threads.
    private volatile ShotSnapshot testLatest;
    private volatile boolean testGunEnabled = true;
    private volatile boolean testCameraEnabled = true;
    private IGunModel pivotModel;
    private Vec[][] pivots;

    private record ShotSnapshot(Player player, ItemStack stack, String gunId, long time, RecoilInstance instance) {
        boolean matches(Player player, ItemStack candidate) {
            if (this.player != player || candidate == null || candidate.getItem() != stack.getItem()) {
                return false;
            }
            return candidate == stack || (candidate.getItem() instanceof GunItem item
                    && gunId != null && !gunId.isEmpty() && !IGun.NONE.equals(gunId)
                    && gunId.equals(item.getGun().getIdentityID(candidate)));
        }
    }

    private static final class KickRead {
        final RecoilInstance.Sample sample = new RecoilInstance.Sample();
        boolean pendingYaw;
    }

    private GPAFRecoilUpdater(RecoilPlan plan, IRecoilUpdater previous) {
        this.empty = new RecoilInstance(plan);
        this.previous = previous;
    }

    static GPAFRecoilUpdater install(RecoilPlan plan) {
        RecoilHandler handler = RecoilHandler.INSTANCE;
        IRecoilUpdater current = handler.getRecoilUpdater();
        IRecoilUpdater previous = current instanceof GPAFRecoilUpdater gpaf ? gpaf.previous : current;
        var updater = new GPAFRecoilUpdater(plan, previous);
        RecoilVariableProviders.applyDataConfig(plan.variables());
        handler.setRecoilUpdater(updater);
        GPAFRecoilCameraHandler.install(updater);
        return updater;
    }

    static boolean restorePrevious() {
        RecoilHandler handler = RecoilHandler.INSTANCE;
        boolean restored = false;
        if (handler.getRecoilUpdater() instanceof GPAFRecoilUpdater gpaf) {
            handler.setRecoilUpdater(gpaf.previous);
            RecoilVariableProviders.resetDataConfig();
            restored = true;
        }
        return GPAFRecoilCameraHandler.restorePrevious() || restored;
    }

    @Override
    public void onShoot(Player player) {
        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof GunItem item)) {
            return;
        }
        IGun gun = item.getGun();
        latest = recordShot(latest, player, stack, gun, System.nanoTime(), shotInterval(stack, gun), true, true);
        kickRead.get().pendingYaw = false;
    }

    static long shotInterval(ItemStack stack, IGun gun) {
        IFireMode<?> mode = gun.getFireMode(stack);
        int baseRpm = gun.getRpm(stack);
        long interval = IFireMode.rpmToIntervalNanos(mode == null ? baseRpm : mode.modifyRpm(baseRpm));
        return interval > 0L ? interval : Client.WEAPON_STATUS.getFireIntervalNanos();
    }

    private ShotSnapshot recordShot(ShotSnapshot snapshot, Player player, ItemStack stack,
                                    IGun gun, long now, long interval, boolean triggerGun, boolean triggerCamera) {
        RecoilInstance instance = snapshot != null && snapshot.matches(player, stack) ? snapshot.instance : empty;
        float ads = Math.clamp(Client.getAimingProgress(), 0f, 1f);
        return new ShotSnapshot(player, stack, gun.getIdentityID(stack), now,
                instance.onShoot(now, interval * 1e-9, ads, ThreadLocalRandom.current().nextLong(),
                        triggerGun, triggerCamera));
    }

    void setTestEnabled(boolean gun, boolean camera) {
        testGunEnabled = gun;
        testCameraEnabled = camera;
    }

    void testShot(Player player, ItemStack stack, IGun gun, long now, long interval) {
        if (!testGunEnabled && !testCameraEnabled) {
            return;
        }
        testLatest = recordShot(testLatest, player, stack, gun, now, interval, testGunEnabled, testCameraEnabled);
    }

    @Override
    public void onGunEquip() {
        clearShots();
    }

    private void clearShots() {
        latest = null;
        testLatest = null;
    }

    void clearTest() {
        testLatest = null;
        testGunEnabled = true;
        testCameraEnabled = true;
    }

    RecoilInstance activeInstance(Player player) {
        if (!testCameraEnabled) {
            return null;
        }
        ShotSnapshot test = testLatest;
        ShotSnapshot snapshot = test != null ? test : latest;
        return player != null && snapshot != null && snapshot.matches(player, player.getMainHandItem())
                ? snapshot.instance : null;
    }

    RecoilInstance renderInstance(Player player) {
        if (!testCameraEnabled) {
            return null;
        }
        ShotSnapshot test = testLatest;
        ShotSnapshot snapshot = test != null ? test : latest;
        if (snapshot == null || player == null) {
            return null;
        }
        DrawHolsterHandler draw = DrawHolsterHandler.get();
        ItemStack rendered = draw.isBusy() ? draw.getRenderLockedStack() : player.getMainHandItem();
        return snapshot.matches(player, rendered) ? snapshot.instance : null;
    }

    @Override
    public void applyTransformPost(PoseStack poseStack, boolean aiming, float partialTicks, IGunModel model) {
        if (!testGunEnabled) {
            return;
        }
        ShotSnapshot test = testLatest;
        ShotSnapshot snapshot = test != null ? test : latest;
        Player player = Minecraft.getInstance().player;
        if (snapshot == null || player == null) {
            return;
        }
        DrawHolsterHandler draw = DrawHolsterHandler.get();
        ItemStack rendered = draw.isBusy() ? draw.getRenderLockedStack() : player.getMainHandItem();
        if (!snapshot.matches(player, rendered)) {
            return;
        }
        snapshot.instance.sample(System.nanoTime(), renderSample);
        if (pivots == null || model != pivotModel) {
            pivotModel = model;
            IModularModel modularModel = model instanceof IModularModel modular ? modular : null;
            pivots = empty.plan().groups().stream().map(group -> group.pivots().stream()
                    .map(weight -> RecoilPivots.resolve(weight.pivot(), modularModel)).toArray(Vec[]::new))
                    .toArray(Vec[][]::new);
        }
        applySample(poseStack, snapshot.instance.plan(), renderSample, renderRotation, pivots);
    }

    static void applySample(PoseStack poseStack, RecoilPlan plan, RecoilInstance.Sample sample,
                            Quaternionf rotation, Vec[][] pivots) {
        // Model coordinates use +Z back and XYZ Euler angles in degrees.
        var groups = plan.groups();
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
                for (int pivotIndex = 0; pivotIndex < pivots[i].length; pivotIndex++) {
                    Vec pivot = pivots[i][pivotIndex];
                    if (pivot != null) {
                        float coefficient = group.pivots().get(pivotIndex).coefficient();
                        poseStack.translate(pivot.x(), pivot.y(), pivot.z());
                        poseStack.mulPose(rotation.rotationXYZ(weightedRadians(x, coefficient),
                                weightedRadians(y, coefficient), weightedRadians(z, coefficient)));
                        poseStack.translate(-pivot.x(), -pivot.y(), -pivot.z());
                    }
                }
            }
        }
    }

    private static float weightedRadians(float degrees, float coefficient) {
        // Reduce the angle in double precision so even large finite coefficients stay finite in the quaternion.
        return (float) Math.toRadians((double) degrees * coefficient % 360d);
    }

    @Override
    public float getGunKickPitch() {
        // FireMode and the subweapon caller read pitch then yaw before publishing their packet.
        KickRead read = kickRead.get();
        sampleHeldWeapon(read.sample);
        read.pendingYaw = true;
        return read.sample.ballisticKick().pitch();
    }

    @Override
    public float getGunKickYaw() {
        KickRead read = kickRead.get();
        if (!read.pendingYaw) {
            sampleHeldWeapon(read.sample);
        }
        read.pendingYaw = false;
        return read.sample.ballisticKick().yaw();
    }

    private void sampleHeldWeapon(RecoilInstance.Sample sample) {
        ShotSnapshot snapshot = latest;
        Player player = Minecraft.getInstance().player;
        RecoilInstance instance = player != null && snapshot != null
                && snapshot.matches(player, player.getMainHandItem()) ? snapshot.instance : empty;
        instance.sample(System.nanoTime(), sample);
    }

    @Override
    public float distFromLastShoot() {
        ShotSnapshot snapshot = latest;
        return snapshot == null ? 0f : (System.nanoTime() - snapshot.time) * 1e-9f;
    }

    // Compatibility with the existing weapon loop and camera handler.
    @Override
    public void update(double timeDist) {}

    @Override
    public void applyImpulse(float impulseZ, float pitch, float yaw, float globalPitch, float globalYaw, float roll) {}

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
