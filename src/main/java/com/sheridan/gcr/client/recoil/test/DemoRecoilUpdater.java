package com.sheridan.gcr.client.recoil.test;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.sheridan.gcr.Client;
import com.sheridan.gcr.Utils;
import com.sheridan.gcr.client.model.Bone;
import com.sheridan.gcr.client.model.modular.IGunModel;
import com.sheridan.gcr.client.recoil.IRecoilUpdater;
import com.sheridan.gcr.client.recoil.VisualRecoilMix;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import org.joml.Quaternionf;
import org.joml.Vector2f;

import java.util.Locale;
import java.util.SplittableRandom;

import static com.sheridan.gcr.client.recoil.VisualRecoilMix.MAX_ROLL_RECORDS;

/**
 * Demo 级 RecoilUpdater：由 {@link NoiseRecoilData} 的随机参数驱动两层噪声弹簧。
 *
 * <p>核心随机层委托给 {@link NoiseRecoilHandler}，这个类只做 {@link IRecoilUpdater}
 * 的接口适配、时间记录和视觉合成。每把枪独立提供 {@link VisualRecoilMix}，开火后按其参数
 * 叠加枪模的位移抖动、旋转抖动和 Z 轴后移。各发的 roll 振荡在渲染时叠加。</p>
 *
 * <p>Z 轴后移还会叠加独立弹簧的位移，每发给弹簧施加固定的速度冲量。</p>
 *
 * <p>主上抬由逐发冲量驱动的一维弹簧产生，和 local 层一起绕模型原点旋转。
 * global 层绕 {@link IGunModel#getHandRotPivot()}
 * 转，表现为整把枪被手腕带着慢慢摆；local 层绕模型原点转，表现为枪口附近的高频抖动。
 * 渲染用的角度是物理线程每帧发布的姿态快照插值出来的，不在渲染线程直接读弹簧。</p>
 *
 * <p>符号约定沿用旧 {@code RecoilUpdater}（pose 的 pitch 取负、yaw 取正）；pose 的 yaw 和玩家 yaw 的正方向
 * 相反，所以 {@link #getGunKickYaw()} 对外要取反，子弹方向才和枪口一致。</p>
 *
 * <p>不是线程安全的；和旧 updater 一样，{@link #update} / {@link #onShoot} 应在
 * {@code ClientWeaponLooper} 的武器线程上串行调用。为了让渲染线程安全读取，{@link #update}
 * 结束时会在一把私有锁里发布不可变的姿态快照，{@link #applyTransformPost} 只读该快照。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class DemoRecoilUpdater implements IRecoilUpdater {
    /** 物理推进周期（100Hz），用来算渲染插值的 alpha。 */
    private static final double PHYSICS_TICK_NANOS = 10_000_000.0;
    /** 小于这个角度（度）就当没有扰动，避免空跑矩阵运算。 */
    private static final float POSE_EPSILON_DEG = 1.0e-4f;
    private static final float FULL_HEAT_PITCH_RELEASE_SECONDS = 0.25f;
    private static final float PHI_SHAKE_ROT = (float) -Math.PI * 0.48f;
    private static final float PHI_VISUAL_BACK_Z = (float) -Math.PI * 0.5f;

    private final NoiseRecoilData data;
    private final NoiseRecoilHandler handler;
    private final Spring1D mainPitch;
    private final Spring1D back;
    /** 当前枪独立的视觉振荡参数，由枪切换入口直接发布。 */
    private volatile VisualRecoilMix visualRecoilMix;
    /** 外部线程一次发布四轴范围，武器线程每次 update 只读取同一份不可变数据。 */
    private volatile RecoilRanges requestedRanges;
    private final Vector2f cameraSpeed = new Vector2f();
    private final SplittableRandom random = new SplittableRandom();
    /** 武器线程写入，渲染线程按时间顺序读取，均持有 stateLock。 */
    private final RollRecord[] rollRecords = new RollRecord[MAX_ROLL_RECORDS];
    private int nextRollRecord;
    private int rollRecordCount;

    /** 每一发开火重新随机，供 VisualRecoilMix 的位移/旋转抖动选相位。 */
    private float randomSeed;
    private float randomSeed2;

    // --- 渲染线程读取的状态快照 ---
    private final Object stateLock = new Object();
    /** 两个缓存快照：物理线程原地覆写，避免每个 100Hz 帧 new 一个对象。 */
    private final RecoilSnapshot prevSnapshot = new RecoilSnapshot();
    private final RecoilSnapshot currSnapshot = new RecoilSnapshot();
    /** 渲染线程复用的帧采样，只在渲染线程（手部渲染 / 调试面板）使用。 */
    private final FrameSample frameSample = new FrameSample();
    private volatile long lastPhysicsUpdateNanos = System.nanoTime();

    private double time;
    private double lastShootTime;
    private long lastShootNanos;
    private boolean hasShot;

    /** 用等效发数累积热度，让达到设定发数时能准确封顶。 */
    private double recoilHeatShots;
    private double randHeatGlobalShots;
    private double randHeatLocalShots;
    private boolean lastShotAtFullHeat;

    public DemoRecoilUpdater() {
        this(defaults());
    }

    public static NoiseRecoilData defaults() {
        return new NoiseRecoilData(
                new NoiseRecoilData.Layer(3.5f, 3.5f, 2f, 0.7f, 11f, 1),
                new NoiseRecoilData.Layer(1, 1, 13f, 0.8f, 75f, 0.8f),
                new NoiseRecoilData.MainPitch(4f, 12f, 0.65f, 0.25f),
                new NoiseRecoilData.Back(8f, 20f, 1f),
                0.12f, 0.35f,
                defaultVisualRecoilMix(),
                defaultRecoilHeat(),
                defaultRandHeatGlobal(),
                defaultRandHeatLocal());
    }

    static VisualRecoilMix defaultVisualRecoilMix() {
        // 以旧 M4A1 的视觉参数作为 demo 的默认值。
        return new VisualRecoilMix(
                0f, 25f, 28f, 1.5f, 0.9f, 1.6f,
                0.5f, 65f, 0.47f, 1.15f, 2.5f,
                0.0125f, 0.35f,
                5f, 40, 0.2f, 0.45f, 0.55f, 3);
    }

    static RecoilHeatProfile defaultRandHeatGlobal() {
        return new RecoilHeatProfile(13f, 0.025f, 0.05f, 0.4f, 1f);
    }

    static RecoilHeatProfile defaultRandHeatLocal() {
        return new RecoilHeatProfile(13f, 0.025f, 0.05f, 0.35f, 1f);
    }


    public static RecoilHeatProfile defaultRecoilHeat() {
        return new RecoilHeatProfile(12f, 0.06f, 0.05f);
    }

    public DemoRecoilUpdater(NoiseRecoilData data) {
        if (data == null) {
            throw new IllegalArgumentException("data must not be null");
        }

        this.data = data;
        this.handler = NoiseRecoilHandler.fromData(data);
        for (int i = 0; i < rollRecords.length; i++) {
            rollRecords[i] = new RollRecord();
        }
        this.mainPitch = Spring1D.ofResponse(data.mainPitch().omega(), data.mainPitch().zeta());
        this.back = Spring1D.ofResponse(data.back().omega(), data.back().zeta());
        this.visualRecoilMix = data.visualRecoilMix();
        this.requestedRanges = new RecoilRanges(
                data.global().pitchRange(), data.global().yawRange(),
                data.local().pitchRange(), data.local().yawRange());
    }

    /**
     * 外部调控入口，单位为度，四个值均为单轴半幅上界。
     * 可以从主线程调用，在下一次有效 update 中应用。
     * 例如把 global 的范围从 4 改为 2，会把该层对应轴的输出减半。
     */
    public void setRecoilRanges(float globalPitch, float globalYaw, float localPitch, float localYaw) {
        requestedRanges = new RecoilRanges(globalPitch, globalYaw, localPitch, localYaw);
    }

    /** 两层当前请求的输出范围，允许 0，拒绝负数和非有限值。 */
    public record RecoilRanges(float globalPitch, float globalYaw, float localPitch, float localYaw) {
        public RecoilRanges {
            requireRange(globalPitch);
            requireRange(globalYaw);
            requireRange(localPitch);
            requireRange(localYaw);
        }

        @Override
        public String toString() {
            return "RecoilRanges{" +
                    "globalPitch=" + globalPitch +
                    ", globalYaw=" + globalYaw +
                    ", localPitch=" + localPitch +
                    ", localYaw=" + localYaw +
                    '}';
        }

        private static void requireRange(float range) {
            if (!(range >= 0f) || !Float.isFinite(range)) {
                throw new IllegalArgumentException("recoil range must be finite and >= 0: " + range);
            }
        }
    }

    /**
     * 自定义范围算法入口，在武器线程每次推进弹簧前调用。
     *
     * <p>requested 为外部请求范围，data.global()/local() 中保留定义时的基础范围。
     * 可在这里通过 Client.WEAPON_STATUS 读取武器属性，计算倍率后返回新的 RecoilRanges。
     * 每次从 requested 或基础范围重新计算，避免在上一帧结果上反复乘倍率。
     * dt 单位为秒，可用于自定义平滑过渡；直接改变返回值会立即缩放逻辑角度。</p>
     */
    private RecoilRanges calculateRecoilRanges(RecoilRanges requested, float dt) {

        return requested;
    }

    @Override
    public void update(double timeDist) {
        float dt = (float) timeDist;
        if (!(dt > 0f) || !Float.isFinite(dt)) {
            return;
        }

        time += dt;
        RecoilRanges ranges = calculateRecoilRanges(requestedRanges, dt);
        handler.getGlobalSpring().setRanges(ranges.globalPitch(), ranges.globalYaw());
        handler.getLocalSpring().setRanges(ranges.localPitch(), ranges.localYaw());
        updateHeat(Client.WEAPON_STATUS.getFireInterval());
        handler.update(dt, getRandHeatGlobal(), getRandHeatLocal());
        if (lastShotAtFullHeat) {
            float release = (float) ((time - lastShootTime) / FULL_HEAT_PITCH_RELEASE_SECONDS);
            float target = data.mainPitch().maxPitch() * Math.max(0f, 1f - release * release);
            mainPitch.setTarget(target);
        }
        mainPitch.updateImplicit(dt);
        float pitch = mainPitch.getPosition();
        NoiseRecoilData.MainPitch pitchConfig = data.mainPitch();
        float boundedPitch = Math.clamp(pitch, 0f, pitchConfig.maxPitch());
        if (pitch != boundedPitch) {
            float reboundSpeed = lastShotAtFullHeat && pitch > boundedPitch
                    ? Math.min(mainPitch.getVelocity(), pitchConfig.fullHeatReboundSpeed()) : 0f;
            mainPitch.reset(boundedPitch, mainPitch.getTarget());
            mainPitch.addImpulse(-reboundSpeed);
        }
        back.update(dt);

        // 兼容旧 RecoilCameraHandler：它把 getCameraSpeed() 当“每次 update 的增量”累加，
        // 所以这里返回 velocity * dt，而不是 velocity 本身。
        cameraSpeed.set(handler.getPitchVelocity() * dt, handler.getYawVelocity() * dt);

        publishSnapshot(false, false);
    }

    /**
     * 三路热度各自按配置回落，射击间隔和停火时间共用。
     */
    private void updateHeat(float fireIntervalSeconds) {
        float sinceShot = hasShot ? (float) (time - lastShootTime) : Float.POSITIVE_INFINITY;
        recoilHeatShots = data.recoilHeat().recover(recoilHeatShots, sinceShot, fireIntervalSeconds);
        randHeatGlobalShots = data.randHeatGlobal().recover(randHeatGlobalShots, sinceShot, fireIntervalSeconds);
        randHeatLocalShots = data.randHeatLocal().recover(randHeatLocalShots, sinceShot, fireIntervalSeconds);
    }

    /** 将原始线性热度映射为主上抬进度。默认二次缓出，前几发抬升较快。 */
    private float mainPitchProgress(float heat) {
        return heat * (2f - heat);
    }

    /**
     * 把这一帧的两层弹簧状态打包成不可变快照，发布给渲染线程。
     *
     * <p>除了渲染插值要用的角度，还带上 target、角速度和 activity，让调试面板可以在渲染线程上
     * 安全地显示“逻辑数值”，不用跨线程直接读 handler。</p>
     */
    private void publishSnapshot(boolean snapMainPitch, boolean shot) {
        synchronized (stateLock) {
            if (shot) {
                recordRollShot(lastShootNanos);
            }
            prevSnapshot.copyFrom(currSnapshot);
            currSnapshot.globalPitch = handler.getGlobalPitch();
            currSnapshot.globalYaw = handler.getGlobalYaw();
            currSnapshot.localPitch = handler.getLocalPitch();
            currSnapshot.localYaw = handler.getLocalYaw();
            currSnapshot.mainPitch = getMainPitch();
            currSnapshot.backZ = back.getPosition();
            if (snapMainPitch) {
                prevSnapshot.mainPitch = currSnapshot.mainPitch;
            }
            currSnapshot.globalPitchTarget = handler.getGlobalSpring().getPitchTarget();
            currSnapshot.globalYawTarget = handler.getGlobalSpring().getYawTarget();
            currSnapshot.localPitchTarget = handler.getLocalSpring().getPitchTarget();
            currSnapshot.localYawTarget = handler.getLocalSpring().getYawTarget();
            currSnapshot.pitchVelocity = getPitchVelocity();
            currSnapshot.yawVelocity = handler.getYawVelocity();
            currSnapshot.activity = handler.getActivity();
            currSnapshot.recoilHeat = getRecoilHeat();
            currSnapshot.hasShot = hasShot;
            currSnapshot.lastShootNanos = lastShootNanos;
            currSnapshot.randomSeed = randomSeed;
            currSnapshot.randomSeed2 = randomSeed2;
            lastPhysicsUpdateNanos = System.nanoTime();
        }
    }

    @Override
    public void onShoot(Player player) {
        onShoot();
    }

    /** Demo / 测试用：不依赖 Player 的开火入口。 */
    public void onShoot() {
        handler.onShoot();
        back.addImpulse(data.back().impact());
        lastShootTime = time;
        lastShootNanos = System.nanoTime();
        hasShot = true;
        boolean continuingFullHeat = lastShotAtFullHeat && recoilHeatShots > 0.0;
        recoilHeatShots = data.recoilHeat().addShot(recoilHeatShots);
        randHeatGlobalShots = data.randHeatGlobal().addShot(randHeatGlobalShots);
        randHeatLocalShots = data.randHeatLocal().addShot(randHeatLocalShots);
        float heat = getRecoilHeat();
        NoiseRecoilData.MainPitch pitchConfig = data.mainPitch();
        float kickSpeed = pitchConfig.fullHeatReboundSpeed();
        lastShotAtFullHeat = heat >= 1f;
        boolean reachedFullHeat = lastShotAtFullHeat && !continuingFullHeat;
        if (reachedFullHeat) {
            mainPitch.reset(pitchConfig.maxPitch(), pitchConfig.maxPitch());
            mainPitch.addImpulse(-kickSpeed);
        } else {
            // 逐发补足上抬速度，满热连射时避免重复累加同一股冲量。
            float impulse = kickSpeed > 0f ? Math.max(0f, kickSpeed - mainPitch.getVelocity()) : 0f;
            if (!lastShotAtFullHeat) {
                mainPitch.setTarget(0f);
                float peak = pitchConfig.maxPitch() * Math.clamp(mainPitchProgress(heat), 0f, 1f);
                float remainingLift = Math.max(0f, peak - mainPitch.getPosition());
                // 以临界阻尼弹簧的解析峰值估算冲量，实际轨迹由半隐式积分推进。
                impulse = Math.max(impulse, remainingLift * pitchConfig.omega() * (float) Math.E);
            }
            mainPitch.addImpulse(impulse);
        }
        // VisualRecoilMix 的相位种子；旧实现是在 applyImpulse 里随每发重置的。
        randomSeed = random.nextFloat();
        randomSeed2 = random.nextFloat();
        // 把这发的相位、时间和热度一起发布给渲染线程。
        publishSnapshot(reachedFullHeat, true);
    }

    @Override
    public void applyImpulse(float impulseZ, float pitch, float yaw,
                             float globalPitch, float globalYaw, float shakeRoll) {
        // Demo 的逐发冲量由 onShoot 按自身配置施加。
    }

    /**
     * 把两层随机旋转和旧 {@link VisualRecoilMix} 的附加抖动合成到枪模 pose 上。
     *
     * <p>组合顺序沿用旧 {@code RecoilUpdater}：先应用 VisualRecoilMix 的位移抖动并绕握把
     * 枢轴（{@link IGunModel#getHandRotPivot()} 的 z）做 global 旋转，再绕模型原点做 local
     * 旋转并叠加 mix 的旋转抖动，最后应用 mix 和独立弹簧的 Z 轴位移。</p>
     *
     * <p>物理线程 100Hz、渲染帧率不固定，所以角度在上一帧和当前帧快照之间线性插值，
     * 避免掉帧时枪模一跳一跳。ADS 因子读取 {@link Client#getAimingProgress()} 和
     * {@link Client#WEAPON_STATUS} 的 z 补偿，和旧实现保持一致。</p>
     */
    @Override
    public void applyTransformPost(PoseStack poseStack, boolean aiming,
                                   float particleTicks, IGunModel model) {
        FrameSample frame;
        float zRoll;
        synchronized (stateLock) {
            long now = System.nanoTime();
            frame = sampleFrame(now);
            VisualRecoilMix rollMix = resolveRollMix();
            zRoll = rollMix == null ? 0f : computeRoll(rollMix, now);
        }

        float globalPitch = frame.globalPitch();
        float globalYaw = frame.globalYaw();
        // 主上抬以正数存储，合成到俯仰偏移时向上为负。
        float localPitch = frame.localPitch();
        float localYaw = frame.localYaw();

        float aimingProgress = Client.getAimingProgress();
        aimingProgress *= aimingProgress;
        float adsZCompensation = Client.WEAPON_STATUS.getLerpAdsZCompensation(particleTicks);

        VisualShake shake = computeVisualShake(frame, aimingProgress);
        float visualBackZ = shake.backZ() * Mth.lerp(aimingProgress, 1f, adsZCompensation);
        float zBack = frame.backZ + visualBackZ;

        boolean hasPose = Math.abs(globalPitch) >= POSE_EPSILON_DEG
                || Math.abs(globalYaw) >= POSE_EPSILON_DEG
                || Math.abs(localPitch) >= POSE_EPSILON_DEG
                || Math.abs(localYaw) >= POSE_EPSILON_DEG
                || Math.abs(zRoll) >= POSE_EPSILON_DEG;
        boolean hasShake = Math.abs(shake.x()) + Math.abs(shake.y())
                + Math.abs(shake.rotX()) + Math.abs(shake.rotY())
                + Math.abs(zBack) >= 1.0e-4f;
        if (!hasPose && !hasShake) {
            return;
        }

        float pivotZ = handRotPivotZ(model);
        if (Math.abs(zRoll) >= POSE_EPSILON_DEG) {
            poseStack.mulPose(Axis.ZP.rotationDegrees(zRoll));
        }

        poseStack.translate(0, 0, pivotZ * 1.2f);
        applyPoseRotation(poseStack, globalPitch, globalYaw);
        poseStack.translate(0f, 0f, -pivotZ * 1.2f);
        applyPoseRotation(poseStack, - frame.mainPitch, 0);
        poseStack.translate(0, 0, pivotZ * 0.7f);
        applyPoseRotation(poseStack, localPitch, localYaw);
        poseStack.translate(0, 0, - pivotZ * 0.7f);
        //applyPoseRotation(poseStack, shake.rotX(), shake.rotY());
        poseStack.translate(shake.x(), shake.y() * 0.5f, zBack);

    }

    /**
     * 旧 {@code RecoilUpdater.applyTransformPost} 里的 VisualRecoilMix 部分：开火后按 mix
     * 参数生成额外的位移抖动（shakeX/Y）、旋转抖动（shakeRotX/Y）和后移 Z。
     *
     * <p>ADS 的插值沿用旧实现：aimingProgress 先平方，再在“腰射值 1”和 mix 的 ADS 因子之间
     * lerp。视觉振荡使用 {@code backOmegaMin} 作为基础频率。</p>
     */
    private VisualShake computeVisualShake(FrameSample frame, float aimingProgress) {
        VisualRecoilMix mix = frame.mix;
        float sinceShot = frame.sinceShot();
        if (mix == null || sinceShot >= 3f) {
            return VisualShake.ZERO;
        }

        float heat = frame.recoilHeat();
        float shakeAds = Mth.lerp(aimingProgress, 1f, mix.shakeAdsScaleFactor());
        float backOmegaAds = Mth.lerp(aimingProgress, 1f, mix.backAdsOmegaFactor());
        float rotOmegaAds = Mth.lerp(aimingProgress, 1f, mix.rotAdsOmegaFactor());
        float backZetaAds = Mth.lerp(aimingProgress, 1f, mix.backAdsZetaFactor());
        float rotZetaAds = Mth.lerp(aimingProgress, 1f, mix.rotAdsZetaFactor());

        float scale = (1f + heat * 0.6f) * shakeAds * mix.shakeScale();
        float omega = (1f + heat * 1.5f) * 22f;
        float rand = (frame.randomSeed() * 0.5f + 0.5f) * heat;
        float halfPI = (float) (Math.PI * (0.45f + rand * 0.1f));
        float shakeX = (float) Utils.dampedOscillation(
                sinceShot, scale, omega, 0.26f, rand * halfPI * 0.67f);
        float shakeY = (float) Utils.dampedOscillation(
                sinceShot, scale, omega * 1.1f, 0.28f, rand * halfPI);

        float rotScale = mix.rotScale();
        float ry = Math.signum(frame.randomSeed() - 0.5f)
                * Math.min(frame.randomSeed() + 0.5f, 1f);
        float rx = (Math.signum(frame.randomSeed2() - 0.5f) + 0.5f - aimingProgress * 0.5f)
                * Math.min(frame.randomSeed2() + 0.6f, 1f);
        float rotOmega = mix.rotOmega() * rotOmegaAds;
        float rotZeta = mix.rotZeta() * rotZetaAds;
        float shakeRotY = (float) Utils.dampedOscillation(
                sinceShot, ry * rotScale, rotOmega, rotZeta, PHI_SHAKE_ROT);
        float shakeRotX = (float) Utils.dampedOscillation(
                sinceShot, rx * rotScale, rotOmega, rotZeta, PHI_SHAKE_ROT);

        float backOmega = mix.backOmegaMin() * backOmegaAds;
        float backZeta = mix.backZeta() * backZetaAds;
        float visualBackZ = (float) Utils.dampedOscillation(
                sinceShot, mix.backScale(), backOmega, backZeta, PHI_VISUAL_BACK_Z);

        return new VisualShake(shakeX, shakeY, shakeRotX, shakeRotY, visualBackZ);
    }

    /** 调用方持有 stateLock。 */
    private void recordRollShot(long shotNanos) {
        VisualRecoilMix mix = resolveRollMix();
        if (mix == null || mix.maxRollRecords() == 0 || mix.rollScale() == 0f) {
            return;
        }
        RollRecord record = rollRecords[nextRollRecord];
        record.shotNanos = shotNanos;
        record.sizeSeed = 1;//random.nextFloat() * 0.2f - 0.1f;
        double phaseRange = (double) mix.rollPhaseOffsetEnd() - mix.rollPhaseOffsetStart();
        record.phaseOffset = (float) ((mix.rollPhaseOffsetStart() + random.nextFloat() * phaseRange) * Math.PI);
        nextRollRecord = (nextRollRecord + 1) % rollRecords.length;
        rollRecordCount = Math.min(rollRecordCount + 1, mix.maxRollRecords());
    }

    /** 旧枪械定义只覆盖 XY 和位移，roll 读取 Demo 的配置。调用方持有 stateLock。 */
    private VisualRecoilMix resolveRollMix() {
        VisualRecoilMix mix = visualRecoilMix;
        VisualRecoilMix fallback = data.visualRecoilMix();
        return mix != null && !mix.hasRollOverride() && fallback != null ? fallback : mix;
    }

    /** 调用方持有 stateLock。 */
    private float computeRoll(VisualRecoilMix mix, long nowNanos) {
        float total = 0f;
        int index = Math.floorMod(nextRollRecord - rollRecordCount, rollRecords.length);
        for (int i = 0; i < rollRecordCount; i++) {
            RollRecord record = rollRecords[index];
            float age = (nowNanos - record.shotNanos) / 1_000_000_000f;
            float amplitude = mix.rollScale() * record.sizeSeed;
            total += (float) Utils.dampedOscillation(
                    age, amplitude, mix.rollOmega(), mix.rollZeta(), record.phaseOffset);
            index = (index + 1) % rollRecords.length;
        }
        return total;
    }

    private static final class RollRecord {
        private long shotNanos;
        private float sizeSeed;
        private float phaseOffset;
    }

    /** VisualRecoilMix 在单帧算出的附加量（模型单位 / 度）。 */
    private record VisualShake(float x, float y, float rotX, float rotY, float backZ) {
        public static final VisualShake ZERO = new VisualShake(0f, 0f, 0f, 0f, 0f);
    }

    /**
     * 取当前帧的物理快照和插值系数。调用方持有 stateLock。
     *
     * <p>两个快照都是缓存对象，物理线程在锁内原地覆写；这里同样在锁内把需要的值
     * 拷进复用的 {@link FrameSample}，渲染线程不会持有会变的快照引用。</p>
     */
    private FrameSample sampleFrame(long now) {
        long ageNanos = now - lastPhysicsUpdateNanos;
        float alpha = (float) (ageNanos / PHYSICS_TICK_NANOS);
        if (!(alpha > 0f)) {
            alpha = 0f;
        } else if (alpha > 1f) {
            alpha = 1f;
        }
        frameSample.fill(prevSnapshot, currSnapshot, alpha, ageNanos, now);
        frameSample.mix = visualRecoilMix;
        return frameSample;
    }

    /** 握把枢轴在模型 z 轴上的位置；模型缺失时退化为绕原点旋转。 */
    private static float handRotPivotZ(IGunModel model) {
        if (model == null) {
            return 0f;
        }
        Bone pivot = model.getHandRotPivot();
        return pivot == null ? 0f : pivot.z;
    }

    /**
     * 绕 X / Y 旋转（度）。继承旧 updater 的俯仰取负、偏航取正约定。
     */
    private static void applyPoseRotation(PoseStack poseStack, float pitchDeg, float yawDeg) {
        poseStack.mulPose(new Quaternionf().rotateXYZ(
                -(float) Math.toRadians(pitchDeg),
                (float) Math.toRadians(yawDeg),
                0f));
    }

    /**
     * 一帧的物理状态快照（角度：度，角速度：度/秒）。
     *
     * <p>物理线程持锁原地覆写，渲染线程在同一个锁里把值拷进 {@link FrameSample}；
     * 不再每个 100Hz 帧 new 一个对象。</p>
     */
    private static final class RecoilSnapshot {
        private float globalPitch;
        private float globalYaw;
        private float localPitch;
        private float localYaw;
        private float mainPitch;
        private float backZ;
        private float globalPitchTarget;
        private float globalYawTarget;
        private float localPitchTarget;
        private float localYawTarget;
        private float pitchVelocity;
        private float yawVelocity;
        private float activity;
        private float recoilHeat;
        private boolean hasShot;
        private long lastShootNanos;
        private float randomSeed;
        private float randomSeed2;

        private void copyFrom(RecoilSnapshot other) {
            this.globalPitch = other.globalPitch;
            this.globalYaw = other.globalYaw;
            this.localPitch = other.localPitch;
            this.localYaw = other.localYaw;
            this.mainPitch = other.mainPitch;
            this.backZ = other.backZ;
            this.globalPitchTarget = other.globalPitchTarget;
            this.globalYawTarget = other.globalYawTarget;
            this.localPitchTarget = other.localPitchTarget;
            this.localYawTarget = other.localYawTarget;
            this.pitchVelocity = other.pitchVelocity;
            this.yawVelocity = other.yawVelocity;
            this.activity = other.activity;
            this.recoilHeat = other.recoilHeat;
            this.randomSeed = other.randomSeed;
            this.randomSeed2 = other.randomSeed2;
        }
    }

    /**
     * 当前渲染帧的采样：最新逻辑值 + 插值后的渲染角度。
     * 由渲染线程在 {@link #stateLock} 内复写并立即使用，不跨帧保存。
     */
    private static final class FrameSample {
        private VisualRecoilMix mix;
        private float globalPitch;
        private float globalYaw;
        private float localPitch;
        private float localYaw;
        private float mainPitch;
        private float backZ;

        private float logicGlobalPitch;
        private float logicGlobalYaw;
        private float logicLocalPitch;
        private float logicLocalYaw;
        private float logicMainPitch;

        private float globalPitchTarget;
        private float globalYawTarget;
        private float localPitchTarget;
        private float localYawTarget;

        private float pitchVelocity;
        private float yawVelocity;
        private float activity;
        private float recoilHeat;
        private float sinceShot;
        private float randomSeed;
        private float randomSeed2;

        private float alpha;
        private long ageNanos;

        private void fill(RecoilSnapshot from, RecoilSnapshot to, float alpha, long ageNanos, long now) {
            this.logicGlobalPitch = to.globalPitch;
            this.logicGlobalYaw = to.globalYaw;
            this.logicLocalPitch = to.localPitch;
            this.logicLocalYaw = to.localYaw;
            this.logicMainPitch = to.mainPitch;
            this.globalPitchTarget = to.globalPitchTarget;
            this.globalYawTarget = to.globalYawTarget;
            this.localPitchTarget = to.localPitchTarget;
            this.localYawTarget = to.localYawTarget;
            this.pitchVelocity = to.pitchVelocity;
            this.yawVelocity = to.yawVelocity;
            this.activity = to.activity;
            this.recoilHeat = to.recoilHeat;
            this.sinceShot = to.hasShot ? (now - to.lastShootNanos) / 1_000_000_000f : Float.POSITIVE_INFINITY;
            this.randomSeed = to.randomSeed;
            this.randomSeed2 = to.randomSeed2;

            this.alpha = alpha;
            this.ageNanos = ageNanos;
            this.globalPitch = lerp(from.globalPitch, to.globalPitch, alpha);
            this.globalYaw = lerp(from.globalYaw, to.globalYaw, alpha);
            this.localPitch = lerp(from.localPitch, to.localPitch, alpha);
            this.localYaw = lerp(from.localYaw, to.localYaw, alpha);
            this.mainPitch = lerp(from.mainPitch, to.mainPitch, alpha);
            this.backZ = lerp(from.backZ, to.backZ, alpha);
        }

        private float globalPitch() {
            return globalPitch;
        }

        private float globalYaw() {
            return globalYaw;
        }

        private float localPitch() {
            return localPitch;
        }

        private float localYaw() {
            return localYaw;
        }

        private float logicGlobalPitch() {
            return logicGlobalPitch;
        }

        private float logicGlobalYaw() {
            return logicGlobalYaw;
        }

        private float logicLocalPitch() {
            return logicLocalPitch;
        }

        private float logicLocalYaw() {
            return logicLocalYaw;
        }

        private float globalPitchTarget() {
            return globalPitchTarget;
        }

        private float globalYawTarget() {
            return globalYawTarget;
        }

        private float localPitchTarget() {
            return localPitchTarget;
        }

        private float localYawTarget() {
            return localYawTarget;
        }

        private float pitchVelocity() {
            return pitchVelocity;
        }

        private float yawVelocity() {
            return yawVelocity;
        }

        private float activity() {
            return activity;
        }

        private float recoilHeat() {
            return recoilHeat;
        }

        private float sinceShot() {
            return sinceShot;
        }

        private float randomSeed() {
            return randomSeed;
        }

        private float randomSeed2() {
            return randomSeed2;
        }

        private float alpha() {
            return alpha;
        }

        private long ageNanos() {
            return ageNanos;
        }

        private static float lerp(float a, float b, float t) {
            return a + (b - a) * t;
        }
    }

    @Override
    public float getGunKickPitch() {
        return getPitch();
    }

    /**
     * 这一发的横向后坐偏移（度），由 {@code Gun.serverShoot} 在瞄准方向的局部坐标中应用。
     *
     * <p>注意符号：枪模 pose 绕 +Y 轴用正角度旋转，而玩家 yaw 增大在方向上正好相反；
     * 所以视觉上的 {@code +yaw} 对应世界 yaw 的 <b>负</b>方向。这里必须取反，
     * 否则子弹会相对枪口朝反方向偏。</p>
     */
    @Override
    public float getGunKickYaw() {
        return poseYawToPlayerYaw(getYaw());
    }

    /** 枪模 pose 的 yaw（绕 +Y 正转）换算到玩家 yaw 方向（取反）。 */
    private static float poseYawToPlayerYaw(float poseYaw) {
        return -poseYaw;
    }

    @Override
    public void setVisualRecoilMix(VisualRecoilMix mix) {
        synchronized (stateLock) {
            if (visualRecoilMix != mix) {
                nextRollRecord = 0;
                rollRecordCount = 0;
            }
            visualRecoilMix = mix;
        }
    }

    @Override
    public VisualRecoilMix getVisualRecoilMix() {
        return visualRecoilMix;
    }

    /** 持续射击热度（0~1），移植自旧 RecoilUpdater 的 recoilHeat。 */
    @Override
    public float getRecoilHeat() {
        return data.recoilHeat().linearHeat(recoilHeatShots);
    }

    /** 武器线程读取的 global 随机进度，已应用 start 和 exp。 */
    public float getRandHeatGlobal() {
        return data.randHeatGlobal().progress(randHeatGlobalShots);
    }

    /** 武器线程读取的 local 随机进度，已应用 start 和 exp。 */
    public float getRandHeatLocal() {
        return data.randHeatLocal().progress(randHeatLocalShots);
    }

    @Override
    public float getCamShakeZ() {
        return 0f;
    }

    @Override
    public float distFromLastShoot() {
        return hasShot ? (float) (time - lastShootTime) : 0f;
    }

    /**
     * 兼容旧相机层：RecoilCameraHandler 把该值当作“每次 update 的增量”累加，
     * 所以这里返回 velocity * dt，而不是 velocity 本身。
     * 新代码如果要绝对偏移，直接用 {@link #getPitch()} / {@link #getYaw()}。
     */
    static Vector2f v = new Vector2f(0,0);
    @Override
    public Vector2f getCameraSpeed() {
        return v;
    }

    /** 主上抬和两层随机旋转叠加后的 pitch（度）。 */
    public float getPitch() {
        return handler.getPitch() - getMainPitch();
    }

    public float getMainPitch() {
        return mainPitch.getPosition();
    }

    /** 两层叠加后的 yaw（度）。 */
    public float getYaw() {
        return handler.getYaw();
    }

    public float getPitchVelocity() {
        return handler.getPitchVelocity() - mainPitch.getVelocity();
    }

    public float getYawVelocity() {
        return handler.getYawVelocity();
    }

    public float getGlobalPitch() {
        return handler.getGlobalPitch();
    }

    public float getGlobalYaw() {
        return handler.getGlobalYaw();
    }

    public float getLocalPitch() {
        return handler.getLocalPitch();
    }

    public float getLocalYaw() {
        return handler.getLocalYaw();
    }

    public float getActivity() {
        return handler.getActivity();
    }

    public NoiseRecoilData getData() {
        return data;
    }

    /**
     * 调试面板用：多行状态文本（{@code "\n"} 分隔），角度单位是度。
     *
     * <p>{@code logic} 是最近一次 100Hz update 后的弹簧状态，{@code render} 是本帧真正
     * 写进 poseStack 的插值角度；两者最多相差一个物理周期，属于正常现象。
     * 所有数值都来自 {@link #sampleFrame(long)} 的快照，可以在渲染线程安全调用。</p>
     */
    @Override
    public String getDebugInfo() {
        FrameSample frame;
        synchronized (stateLock) {
            frame = sampleFrame(System.nanoTime());
        }

        StringBuilder sb = new StringBuilder(384);
        sb.append("RecoilDemo  angles in deg\n");
        sb.append(String.format(Locale.ROOT,
                "logic   G p %+7.3f y %+7.3f  L p %+7.3f y %+7.3f\n",
                frame.logicGlobalPitch(), frame.logicGlobalYaw(),
                frame.logicLocalPitch(), frame.logicLocalYaw()));
        sb.append(String.format(Locale.ROOT,
                "target  G p %+7.3f y %+7.3f  L p %+7.3f y %+7.3f\n",
                frame.globalPitchTarget(), frame.globalYawTarget(),
                frame.localPitchTarget(), frame.localYawTarget()));
        sb.append(String.format(Locale.ROOT,
                "        T p %+7.3f y %+7.3f  v p %+7.2f y %+7.2f\n",
                frame.logicGlobalPitch() + frame.logicLocalPitch() - frame.logicMainPitch,
                frame.logicGlobalYaw() + frame.logicLocalYaw(),
                frame.pitchVelocity(), frame.yawVelocity()));
        sb.append(String.format(Locale.ROOT,
                "render  G p %+7.3f y %+7.3f  L p %+7.3f y %+7.3f\n",
                frame.globalPitch(), frame.globalYaw(), frame.localPitch(), frame.localYaw()));
        sb.append(String.format(Locale.ROOT,
                "        T p %+7.3f y %+7.3f  alpha %.2f\n",
                frame.globalPitch() + frame.localPitch() - frame.mainPitch,
                frame.globalYaw() + frame.localYaw(),
                frame.alpha()));
        sb.append(String.format(Locale.ROOT,
                "kick    p %+7.3f y %+7.3f  main p %+7.3f\n",
                frame.logicGlobalPitch() + frame.logicLocalPitch() - frame.logicMainPitch,
                poseYawToPlayerYaw(frame.logicGlobalYaw() + frame.logicLocalYaw()), frame.logicMainPitch));
        sb.append(String.format(Locale.ROOT,
                "act %.3f  heat %.3f  dt %.1f ms\n", frame.activity(), frame.recoilHeat(),
                frame.ageNanos() / 1_000_000.0f));
        sb.append(String.format(Locale.ROOT,
                "randHeatLocal %.3f  randHeatGlobal %.3f", getRandHeatLocal(), getRandHeatGlobal()));
        return sb.toString();
    }
}
