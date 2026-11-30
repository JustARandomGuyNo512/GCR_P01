package com.sheridan.gcr.client.recoil.test;

/**
 * 每一路后坐力热度的累积、回落和输出曲线参数。
 *
 * <p>heat 在每一发开火时按“稳定所需发数”的倒数累加，停火超过
 * {@code 武器射击间隔 + recoveryDelay} 后按 {@code recoveryRate} 逐帧回落。</p>
 *
 * @param shotsToStable 打满热度所需的连续发数
 * @param recoveryRate  每个 100 Hz 更新扣除的热度
 * @param recoveryDelay 武器射击间隔之外的额外等待时间（秒）
 * @param start 热度为 0 时的进度，范围 0～1
 * @param exp 线性热度映射为进度时使用的正数指数
 */
public record RecoilHeatProfile(
        float shotsToStable,
        float recoveryRate,
        float recoveryDelay,
        float start,
        float exp
) {
    public RecoilHeatProfile {
        if (!(shotsToStable > 0f) || !Float.isFinite(shotsToStable)) {
            throw new IllegalArgumentException("shotsToStable must be finite and > 0: " + shotsToStable);
        }
        requireNonNegative("recoveryRate", recoveryRate);
        requireNonNegative("recoveryDelay", recoveryDelay);
        if (!(start >= 0f && start <= 1f)) {
            throw new IllegalArgumentException("start must be in [0, 1]: " + start);
        }
        if (!(exp > 0f) || !Float.isFinite(exp)) {
            throw new IllegalArgumentException("exp must be finite and > 0: " + exp);
        }
    }

    public RecoilHeatProfile(float shotsToStable, float recoveryRate, float recoveryDelay) {
        this(shotsToStable, recoveryRate, recoveryDelay, 0f, 1f);
    }

    /** 旧 RecoilUpdater / M4A1 一类的默认值。 */
    public static RecoilHeatProfile defaults() {
        return new RecoilHeatProfile(13f, 0.1f, 0.05f);
    }

    double addShot(double heatShots) {
        return Math.min(shotsToStable, heatShots + 1.0);
    }

    double recover(double heatShots, float sinceShot, float fireIntervalSeconds) {
        if (sinceShot > fireIntervalSeconds + recoveryDelay) {
            return Math.max(0.0, heatShots - (double) recoveryRate * shotsToStable);
        }
        return heatShots;
    }

    float linearHeat(double heatShots) {
        return (float) (heatShots / shotsToStable);
    }

    float progress(double heatShots) {
        float curvedHeat = (float) Math.pow(linearHeat(heatShots), exp);
        return start + (1f - start) * curvedHeat;
    }

    private static void requireNonNegative(String name, float value) {
        if (!(value >= 0f) || !Float.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite and >= 0: " + value);
        }
    }
}
