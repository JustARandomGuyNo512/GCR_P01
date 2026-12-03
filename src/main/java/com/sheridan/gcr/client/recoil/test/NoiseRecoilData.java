package com.sheridan.gcr.client.recoil.test;

import com.sheridan.gcr.client.recoil.VisualRecoilMix;

/**
 * Demo 版后坐力数据，包含两层随机旋转以及独立的上抬和后移弹簧。
 *
 * <p>每层随机旋转使用以下参数：</p>
 * <ul>
 *   <li>{@code pitchRange / yawRange}：单层输出的基础半幅上界（度），updater 可动态调控实际范围；</li>
 *   <li>{@code noiseHz}：噪声推进速度，决定“变相”多快；</li>
 *   <li>{@code noiseAlpha}：噪声目标的 EMA 平滑系数，1 为原始噪声，越小越黏；</li>
 *   <li>{@code omega / zeta}：弹簧跟随的快慢和阻尼，主要影响过程手感；ζ&lt;1 时会有少量超调。</li>
 * </ul>
 *
 * <p>两层叠加：global 大范围慢漂移，local 小范围快抖动。具体的弹簧实现见
 * {@link NoiseRotationSpring}，demo updater 见 {@link DemoRecoilUpdater}。</p>
 * <p>{@code mainPitch} 配置一维上抬弹簧，{@code back} 配置独立的 Z 轴后移弹簧。</p>
 * <p>{@code visualRecoilMix} 配置枪模的附加振荡，可传 null 关闭。三路热度各有一份 {@link RecoilHeatProfile}。</p>
 */
public record NoiseRecoilData(
        Layer global,
        Layer local,
        MainPitch mainPitch,
        Back back,
        float holdTime,
        float recoverTime,
        VisualRecoilMix visualRecoilMix,
        RecoilHeatProfile recoilHeat,
        RecoilHeatProfile randHeatGlobal,
        RecoilHeatProfile randHeatLocal
) {
    public NoiseRecoilData {
        if (global == null) {
            throw new IllegalArgumentException("global must not be null");
        }
        if (local == null) {
            throw new IllegalArgumentException("local must not be null");
        }
        if (mainPitch == null) {
            throw new IllegalArgumentException("mainPitch must not be null");
        }
        if (back == null) {
            throw new IllegalArgumentException("back must not be null");
        }
        if (recoilHeat == null) {
            throw new IllegalArgumentException("recoilHeat must not be null");
        }
        if (randHeatGlobal == null || randHeatLocal == null) {
            throw new IllegalArgumentException("both random heat profiles are required");
        }
        if (!(holdTime >= 0f) || !Float.isFinite(holdTime)) {
            throw new IllegalArgumentException("holdTime must be finite and >= 0: " + holdTime);
        }
        if (!(recoverTime > 0f) || !Float.isFinite(recoverTime)) {
            throw new IllegalArgumentException("recoverTime must be finite and > 0: " + recoverTime);
        }
    }

    public NoiseRecoilData(Layer global, Layer local, MainPitch mainPitch, float holdTime, float recoverTime,
                           VisualRecoilMix visualRecoilMix, RecoilHeatProfile recoilHeat,
                           RecoilHeatProfile randHeatGlobal, RecoilHeatProfile randHeatLocal) {
        this(global, local, mainPitch, Back.defaults(), holdTime, recoverTime, visualRecoilMix,
                recoilHeat, randHeatGlobal, randHeatLocal);
    }

    public NoiseRecoilData(Layer global, Layer local, MainPitch mainPitch, float holdTime, float recoverTime,
                           VisualRecoilMix visualRecoilMix, RecoilHeatProfile recoilHeat) {
        this(global, local, mainPitch, holdTime, recoverTime, visualRecoilMix, recoilHeat,
                new RecoilHeatProfile(13f, 0.1f, 0.05f, 0.35f, 1f),
                new RecoilHeatProfile(13f, 0.1f, 0.05f, 0.65f, 1f));
    }

    /** Demo 默认值：global 大而慢，local 小而快。 */
    public static NoiseRecoilData defaults() {
        return new NoiseRecoilData(
                new Layer(4f, 4f, 1f, 0.55f, 10f, 0.9f),
                new Layer(2.5f, 2.5f, 5f, 0.8f, 45f, 0.8f),
                MainPitch.defaults(),
                0.12f, 0.35f,
                defaultVisualRecoilMix(),
                RecoilHeatProfile.defaults());
    }

    static VisualRecoilMix defaultVisualRecoilMix() {
        // 以旧 M4A1 的视觉参数作为 demo 的默认值。
        return new VisualRecoilMix(
                0.46f, 25f, 28f, 1.5f, 0.9f, 1.6f,
                0.56f, 65f, 0.47f, 1.15f, 2.5f,
                0.0126f, 0.35f);
    }

    /**
     * 单层随机旋转参数。
     *
     * @param pitchRange 俯仰输出的基础半幅上界（度）
     * @param yawRange   偏航输出的基础半幅上界（度）
     * @param noiseHz    噪声推进速度（Hz）；越大目标变化越快
     * @param noiseAlpha 噪声目标 EMA 系数（0~1，按 100Hz 归一化）；1 为原始噪声，
     *                   0 表示完全冻结在首次采样值（通常不用）
     * @param omega      弹簧固有频率（rad/s）；越大跟得越快
     * @param zeta       阻尼比；1 为临界阻尼，不超调
     */
    public record Layer(
            float pitchRange,
            float yawRange,
            float noiseHz,
            float noiseAlpha,
            float omega,
            float zeta
    ) {
        public Layer {
            requireRange("pitchRange", pitchRange);
            requireRange("yawRange", yawRange);
            if (!(noiseHz >= 0f) || !Float.isFinite(noiseHz)) {
                throw new IllegalArgumentException("noiseHz must be finite and >= 0: " + noiseHz);
            }
            if (!(noiseAlpha >= 0f) || noiseAlpha > 1f || !Float.isFinite(noiseAlpha)) {
                throw new IllegalArgumentException(
                        "noiseAlpha must be finite and in [0, 1]: " + noiseAlpha);
            }
            if (!(omega > 0f) || !Float.isFinite(omega)) {
                throw new IllegalArgumentException("omega must be finite and > 0: " + omega);
            }
            if (!(zeta >= 0f) || !Float.isFinite(zeta)) {
                throw new IllegalArgumentException("zeta must be finite and >= 0: " + zeta);
            }
        }
    }

    /** 上抬角上限（度）、固有频率（rad/s）、阻尼比，以及逐发上跳和满热回弹速度相对 maxPitch × omega 的比例。 */
    public record MainPitch(float maxPitch, float omega, float zeta, float fullHeatReboundRatio) {
        public MainPitch {
            requireRange("maxPitch", maxPitch);
            if (!(omega > 0f) || !Float.isFinite(omega)) {
                throw new IllegalArgumentException("omega must be finite and > 0: " + omega);
            }
            requireRange("zeta", zeta);
            if (!(fullHeatReboundRatio >= 0f && fullHeatReboundRatio <= 1f)) {
                throw new IllegalArgumentException("fullHeatReboundRatio must be in [0, 1]: " + fullHeatReboundRatio);
            }
        }

        public MainPitch(float maxPitch, float omega, float zeta) {
            this(maxPitch, omega, zeta, 0f);
        }

        float fullHeatReboundSpeed() {
            return maxPitch * fullHeatReboundRatio * omega;
        }

        public static MainPitch defaults() {
            return new MainPitch(6f, 32f, 1f);
        }
    }

    /**
     * @param impact 每发向模型 +Z 叠加的速度增量（模型单位/秒），0 关闭后移
     * @param omega  弹簧固有频率（rad/s）
     * @param zeta   阻尼比，1 为临界阻尼
     */
    public record Back(float impact, float omega, float zeta) {
        public Back {
            requireRange("impact", impact);
            if (!(omega > 0f) || !Float.isFinite(omega)) {
                throw new IllegalArgumentException("omega must be finite and > 0: " + omega);
            }
            requireRange("zeta", zeta);
        }

        public static Back defaults() {
            return new Back(12f, 28f, 1f);
        }
    }

    private static void requireRange(String name, float value) {
        if (!(value >= 0f) || !Float.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite and >= 0: " + value);
        }
    }
}
