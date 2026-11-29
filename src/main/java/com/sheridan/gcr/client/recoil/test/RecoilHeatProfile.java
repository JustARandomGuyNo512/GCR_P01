package com.sheridan.gcr.client.recoil.test;

/**
 * 持续射击时的线性后坐力热度参数。
 *
 * <p>heat 在每一发开火时按“稳定所需发数”的倒数累加，停火超过
 * {@code 武器射击间隔 + recoveryDelay} 后按 {@code recoveryRate} 逐帧回落。</p>
 *
 * @param shotsToStable 打满热度所需的连续发数
 * @param recoveryRate  每个 100 Hz 更新扣除的热度
 * @param recoveryDelay 武器射击间隔之外的额外等待时间（秒）
 */
public record RecoilHeatProfile(
        float shotsToStable,
        float recoveryRate,
        float recoveryDelay
) {
    public RecoilHeatProfile {
        if (!(shotsToStable > 0f) || !Float.isFinite(shotsToStable)) {
            throw new IllegalArgumentException("shotsToStable must be finite and > 0: " + shotsToStable);
        }
        requireNonNegative("recoveryRate", recoveryRate);
        requireNonNegative("recoveryDelay", recoveryDelay);
    }

    /** 旧 RecoilUpdater / M4A1 一类的默认值。 */
    public static RecoilHeatProfile defaults() {
        return new RecoilHeatProfile(13f, 0.1f, 0.05f);
    }

    private static void requireNonNegative(String name, float value) {
        if (!(value >= 0f) || !Float.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite and >= 0: " + value);
        }
    }
}
