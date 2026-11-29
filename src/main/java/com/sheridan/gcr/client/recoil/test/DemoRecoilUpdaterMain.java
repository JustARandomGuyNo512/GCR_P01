package com.sheridan.gcr.client.recoil.test;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sheridan.gcr.client.recoil.RecoilController;
import com.sheridan.gcr.client.recoil.RecoilData;
import com.sheridan.gcr.client.recoil.RecoilImpulse;
import com.sheridan.gcr.client.recoil.VisualRecoilMix;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.joml.Vector3f;

import java.util.Locale;

/**
 * {@link DemoRecoilUpdater} 的手动测试 / 演示。
 *
 * <p>验证这些行为：</p>
 * <ol>
 *   <li>给 {@code setRecoilData(...)} 传一份极端离谱的旧 RecoilData，运动完全不变；</li>
 *   <li>换一份 {@link NoiseRecoilData}（只改 global 范围），运动确实改变；</li>
 *   <li>主上抬随非线性进度增长，满热当发精确触顶，并在热度下降前开始回落；</li>
 *   <li>12 发连射后停火，activity 和输出都能回到 0。</li>
 * </ol>
 */
@OnlyIn(Dist.CLIENT)
public final class DemoRecoilUpdaterMain {
    private static final float DT = 0.01f;
    private static final int SHOTS = 12;
    private static final float SHOT_INTERVAL = 0.1f;
    private static final float RECOVERY = 1.5f;

    private DemoRecoilUpdaterMain() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);

        DemoRecoilUpdater plain = new DemoRecoilUpdater();
        DemoRecoilUpdater withLegacy = new DemoRecoilUpdater();
        VisualRecoilMix defaultMix = withLegacy.getVisualRecoilMix();
        RecoilData extremeLegacy = extremeLegacyData();
        withLegacy.setRecoilData(extremeLegacy);
        check(withLegacy.getVisualRecoilMix() == defaultMix, "legacy data must not replace the visual mix");

        float legacyDiff = runPair(plain, withLegacy);
        System.out.printf("legacy RecoilData ignored: max diff = %.7f%n", legacyDiff);
        check(legacyDiff < 1.0e-6f, "legacy RecoilData must not affect motion");
        check(withLegacy.getRecoilData() == null, "demo must not retain legacy RecoilData");
        withLegacy.setVisualRecoilMix(null);
        check(withLegacy.getVisualRecoilMix() == null, "the visual mix can be disabled independently");

        NoiseRecoilData wide = new NoiseRecoilData(
                new NoiseRecoilData.Layer(3.0f, 2.5f, 0.6f, 0.55f, 9f, 0.9f),
                NoiseRecoilData.defaults().local(),
                NoiseRecoilData.MainPitch.defaults(),
                0.12f, 0.35f,
                NoiseRecoilData.defaultVisualRecoilMix(),
                RecoilHeatProfile.defaults());
        DemoRecoilUpdater custom = new DemoRecoilUpdater(wide);
        DemoRecoilUpdater baseline = new DemoRecoilUpdater();
        float dataDiff = runPair(custom, baseline);
        System.out.printf("custom NoiseRecoilData changes motion: max diff = %.4f%n", dataDiff);
        check(dataDiff > 0.1f, "NoiseRecoilData should actually drive the motion");

        checkNoiseAlpha();
        checkMainPitch();

        System.out.println();
        runAndPrint(new DemoRecoilUpdater());
    }

    private static void checkMainPitch() {
        var data = DemoRecoilUpdater.defaults();
        var updater = new DemoRecoilUpdater(data);
        updater.setRecoilRanges(0f, 0f, 0f, 0f);
        updater.setVisualRecoilMix(null);
        float maxPitch = data.mainPitch().maxPitch();
        int shotsToStable = (int) data.recoilHeat().shotsToStable();

        check(updater.getMainPitch() == 0f, "main pitch should start at zero");
        updater.onShoot();
        float shotHeat = updater.getRecoilHeat();
        float singleShotPeak = 0f;
        for (int step = 0; step < 14; step++) {
            updater.update(DT);
            singleShotPeak = Math.max(singleShotPeak, updater.getMainPitch());
        }
        check(updater.getRecoilHeat() == shotHeat && updater.getMainPitch() < singleShotPeak,
                "main pitch should fall after its peak while partial heat is held");
        check(singleShotPeak > maxPitch * shotHeat && singleShotPeak < maxPitch,
                "main pitch should follow the non-linear curve");

        updater.onShoot();
        for (int shot = 2; shot < shotsToStable; shot++) {
            for (int step = 0; step < 10; step++) {
                updater.update(DT);
            }
            updater.onShoot();
        }
        check(updater.getRecoilHeat() == 1f && updater.getMainPitch() == maxPitch,
                "main pitch must reach the limit on the shot that fills recoil heat");
        check(updater.getGunKickPitch() == -maxPitch, "main pitch should kick upward");
        PoseStack pose = new PoseStack();
        updater.applyTransformPost(pose, false, 0f, null);
        Vector3f muzzleDirection = pose.last().pose().transformDirection(new Vector3f(0f, 0f, -1f));
        double lift = Math.toDegrees(Math.atan2(muzzleDirection.y, -muzzleDirection.z));
        check(Math.abs(lift - maxPitch) < 1e-5,
                "the first full-heat render must lift the muzzle by the maximum main pitch");
        updater.update(DT);
        check(updater.getRecoilHeat() == 1f && updater.getMainPitch() < maxPitch,
                "main pitch should start falling on the first update while heat is still full");
        float lowestFullHeatPitch = updater.getMainPitch();
        for (int shot = 0; shot < 8; shot++) {
            for (int step = shot == 0 ? 1 : 0; step < 10; step++) {
                updater.update(DT);
                lowestFullHeatPitch = Math.min(lowestFullHeatPitch, updater.getMainPitch());
            }
            float pitchBeforeShot = updater.getMainPitch();
            updater.onShoot();
            check(updater.getRecoilHeat() == 1f && updater.getMainPitch() == pitchBeforeShot,
                    "holding full heat should preserve pitch across consecutive shots");
        }
        float fullHeatDrop = maxPitch - lowestFullHeatPitch;
        check(fullHeatDrop < 1f, "600 RPM full-heat pitch should stay within one degree of the limit");
        for (int step = 0; step < 150; step++) {
            updater.update(DT);
            float mainPitch = updater.getMainPitch();
            check(mainPitch >= 0f && mainPitch <= maxPitch, "main pitch should stay within its bounds");
        }
        check(updater.getRecoilHeat() == 0f && updater.getMainPitch() < 1e-3f,
                "main pitch should return to zero after cooling");
        System.out.printf("main pitch: full-heat drop %.3f deg at 600 RPM, recovery checks ok%n", fullHeatDrop);
    }

    /**
     * noiseAlpha 的直接验证：同一噪声、同一弹簧，alpha 越低，目标越黏，总变差应该更小。
     */
    private static void checkNoiseAlpha() {
        NoiseRotationSpring raw = new NoiseRotationSpring(
                1f, 1f, 4f, 1f, 30f, 0.8f, 12345L);
        NoiseRotationSpring smooth = new NoiseRotationSpring(
                1f, 1f, 4f, 0.1f, 30f, 0.8f, 12345L);

        float rawVariation = totalVariation(raw);
        float smoothVariation = totalVariation(smooth);
        System.out.printf("noiseAlpha: raw variation=%.3f, smooth variation=%.3f%n",
                rawVariation, smoothVariation);
        check(smoothVariation < rawVariation,
                "lower noiseAlpha should reduce target variation");
    }

    private static float totalVariation(NoiseRotationSpring spring) {
        float total = 0f;
        float last = spring.getPitchTarget();

        for (int i = 0; i < 400; i++) {
            spring.update(DT);
            float value = spring.getPitchTarget();
            total += Math.abs(value - last);
            last = value;
        }
        return total;
    }

    private static float runPair(DemoRecoilUpdater a, DemoRecoilUpdater b) {
        int totalSteps = Math.round((SHOTS * SHOT_INTERVAL + RECOVERY) / DT);
        int nextShot = 0;
        float maxDiff = 0f;

        for (int step = 0; step <= totalSteps; step++) {
            if (nextShot < SHOTS && step >= Math.round(nextShot * SHOT_INTERVAL / DT)) {
                a.onShoot();
                b.onShoot();
                nextShot++;
            }
            a.update(DT);
            b.update(DT);
            maxDiff = Math.max(maxDiff, Math.abs(a.getPitch() - b.getPitch()));
            maxDiff = Math.max(maxDiff, Math.abs(a.getYaw() - b.getYaw()));
        }
        return maxDiff;
    }

    private static void runAndPrint(DemoRecoilUpdater updater) {
        int totalSteps = Math.round((SHOTS * SHOT_INTERVAL + RECOVERY) / DT);
        int nextShot = 0;
        SeriesStats pitch = new SeriesStats();
        SeriesStats yaw = new SeriesStats();

        System.out.printf("=== DemoRecoilUpdater: %d shots @ %dms, then %.1fs recovery ===%n",
                SHOTS, Math.round(SHOT_INTERVAL * 1000f), RECOVERY);
        System.out.println("  t(ms)   act   pitch     yaw");

        for (int step = 0; step <= totalSteps; step++) {
            if (nextShot < SHOTS && step >= Math.round(nextShot * SHOT_INTERVAL / DT)) {
                updater.onShoot();
                nextShot++;
            }
            updater.update(DT);
            pitch.add(updater.getPitch());
            yaw.add(updater.getYaw());

            if (step % 10 == 0) {
                System.out.printf("  %5.0f  %5.2f  %7.3f  %7.3f%n",
                        step * DT * 1000f, updater.getActivity(),
                        updater.getPitch(), updater.getYaw());
            }
        }

        System.out.println();
        System.out.printf("  pitch range [%6.3f, %6.3f] span %.3f, rms %.3f%n",
                pitch.min, pitch.max, pitch.range(), pitch.rms());
        System.out.printf("  yaw   range [%6.3f, %6.3f] span %.3f, rms %.3f%n",
                yaw.min, yaw.max, yaw.range(), yaw.rms());
        System.out.printf("  final activity = %.6f, pitch = %.6f, yaw = %.6f%n",
                updater.getActivity(), updater.getPitch(), updater.getYaw());

        check(updater.getActivity() < 1.0e-3f, "activity should decay to zero");
        check(Math.abs(updater.getPitch()) < 1.0e-3f, "pitch should return to zero");
        check(Math.abs(updater.getYaw()) < 1.0e-3f, "yaw should return to zero");
        System.out.println("  checks ok");
    }

    /**
     * 故意构造一份极端旧参数；DemoRecoilUpdater 不应该读取其中任何一个字段。
     */
    private static RecoilData extremeLegacyData() {
        return new RecoilData(
                new RecoilImpulse(
                        999f, 999f, 999f, 999f, 999f, 999f, 1f, 1f, 999f),
                new RecoilController(
                        999f, 999f, 999f, 999f, 999f,
                        999f, 999f, 999f, 999f, 999f,
                        999f, 999f, 999f, 999f, 999f),
                new VisualRecoilMix(
                        999f, 999f, 999f, 999f, 999f, 999f,
                        999f, 999f, 999f, 999f, 999f,
                        999f, 999f));
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static final class SeriesStats {
        private float min = Float.POSITIVE_INFINITY;
        private float max = Float.NEGATIVE_INFINITY;
        private double sumSq;
        private int count;

        private void add(float value) {
            min = Math.min(min, value);
            max = Math.max(max, value);
            sumSq += (double) value * value;
            count++;
        }

        private float range() {
            return max - min;
        }

        private float rms() {
            return (float) Math.sqrt(sumSq / count);
        }
    }
}
