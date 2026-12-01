package com.sheridan.gcr.client.recoil;

/** 视觉后坐参数。Roll 幅度用度数，频率用 rad/s，相位偏移以 π 弧度为单位。 */
public record VisualRecoilMix(
        float backScale, float backOmegaMin, float backOmegaMax, float backZeta, float backAdsOmegaFactor, float backAdsZetaFactor,
        float rotScale, float rotOmega, float rotZeta, float rotAdsOmegaFactor, float rotAdsZetaFactor,
        float shakeScale, float shakeAdsScaleFactor,
        float rollScale, float rollOmega, float rollZeta,
        float rollPhaseOffsetStart, float rollPhaseOffsetEnd, int maxRollRecords, boolean hasRollOverride
) {
    public static final int MAX_ROLL_RECORDS = 5;

    public VisualRecoilMix {
        if (!(rollScale >= 0f) || !Float.isFinite(rollScale)
                || !(rollOmega > 0f) || !Float.isFinite(rollOmega)
                || !(rollZeta > 0f) || !Float.isFinite(rollZeta)) {
            throw new IllegalArgumentException("roll requires finite scale >= 0, omega > 0 and zeta > 0");
        }
        if (!Float.isFinite(rollPhaseOffsetStart) || !Float.isFinite(rollPhaseOffsetEnd)) {
            throw new IllegalArgumentException("roll phase offsets must be finite");
        }
        if (rollPhaseOffsetEnd < rollPhaseOffsetStart) {
            throw new IllegalArgumentException("roll phase offset end must be >= start");
        }
        if (maxRollRecords < 0 || maxRollRecords > MAX_ROLL_RECORDS) {
            throw new IllegalArgumentException("maxRollRecords must be in [0, 25]: " + maxRollRecords);
        }
    }

    /** 带独立 roll 参数的定义。 */
    public VisualRecoilMix(
            float backScale, float backOmegaMin, float backOmegaMax, float backZeta,
            float backAdsOmegaFactor, float backAdsZetaFactor,
            float rotScale, float rotOmega, float rotZeta, float rotAdsOmegaFactor,
            float rotAdsZetaFactor, float shakeScale, float shakeAdsScaleFactor,
            float rollScale, float rollOmega, float rollZeta,
            float rollPhaseOffsetStart, float rollPhaseOffsetEnd, int maxRollRecords
    ) {
        this(backScale, backOmegaMin, backOmegaMax, backZeta, backAdsOmegaFactor, backAdsZetaFactor,
                rotScale, rotOmega, rotZeta, rotAdsOmegaFactor, rotAdsZetaFactor,
                shakeScale, shakeAdsScaleFactor, rollScale, rollOmega, rollZeta,
                rollPhaseOffsetStart, rollPhaseOffsetEnd, maxRollRecords, true);
    }

    /** 旧枪械定义使用 updater 的 roll 参数。 */
    public VisualRecoilMix(
            float backScale, float backOmegaMin, float backOmegaMax, float backZeta,
            float backAdsOmegaFactor, float backAdsZetaFactor,
            float rotScale, float rotOmega, float rotZeta, float rotAdsOmegaFactor,
            float rotAdsZetaFactor, float shakeScale, float shakeAdsScaleFactor
    ) {
        this(backScale, backOmegaMin, backOmegaMax, backZeta, backAdsOmegaFactor, backAdsZetaFactor,
                rotScale, rotOmega, rotZeta, rotAdsOmegaFactor, rotAdsZetaFactor,
                shakeScale, shakeAdsScaleFactor, 8f, 45f, 0.45f,
                -0.25f, 0.25f, MAX_ROLL_RECORDS, false);
    }
}
