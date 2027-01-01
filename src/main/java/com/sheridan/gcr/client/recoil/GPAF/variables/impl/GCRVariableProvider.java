package com.sheridan.gcr.client.recoil.GPAF.variables.impl;

import com.sheridan.gcr.Client;
import com.sheridan.gcr.client.recoil.SmoothNoise1D;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableDefinition;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableEntry;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableProvider;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.ThreadLocalRandom;

/**
 * GCR built-in programmatic variable pool (singleton).
 * Reads noise frequencies and heat rates directly from {@link DataVariableProvider#INSTANCE}.
 */
@OnlyIn(Dist.CLIENT)
public final class GCRVariableProvider implements VariableProvider {
    public static final String NAMESPACE = "GCR";
    private static final String SELF = GCRVariableProvider.class.getName() + ".INSTANCE.";

    // Must be initialized after SELF and DataVariableProvider constants.
    public static final GCRVariableProvider INSTANCE = new GCRVariableProvider();

    private final Map<String, VariableEntry> vars = new LinkedHashMap<>();
    private final List<VariableDefinition> definitions = new ArrayList<>();

    public final VariableEntry adsProgress;
    public final VariableEntry rpmRatio;
    public final VariableEntry shootCount;
    public final VariableEntry stability;
    public final VariableEntry recoilControl;
    public final VariableEntry impulse;
    public final VariableEntry playerDynamicFactor;
    public final VariableEntry isUsingScope;
    public final VariableEntry shotRand1;
    public final VariableEntry shotRand2;
    public final VariableEntry shotRand3;
    public final VariableEntry shotRand4;
    public final VariableEntry shotRand5;
    public final VariableEntry shotRand6;
    public final VariableEntry shotRand7;
    public final VariableEntry shotRand8;
    public final VariableEntry shotRand9;
    public final VariableEntry noiseRandX1;
    public final VariableEntry noiseRandY1;
    public final VariableEntry noiseRandX2;
    public final VariableEntry noiseRandY2;
    public final VariableEntry recoilRandHeat;

    // Runtime state updated in onShoot / update / onGunEquip.
    private volatile long lastShotNanos;
    private volatile double lastIntervalSeconds;
    private volatile double shotHeat;
    private long noiseStartNanos;
    private SmoothNoise1D noiseX1;
    private SmoothNoise1D noiseY1;
    private SmoothNoise1D noiseX2;
    private SmoothNoise1D noiseY2;

    private GCRVariableProvider() {
        adsProgress = add("adsProgress", "Current aim-down-sights progress.", 0.0, 0.0, 1.0,
                "com.sheridan.gcr.Client.getAimingProgress()");
        rpmRatio = add("rpmRatio", "Ratio of 600 RPM to the current weapon RPM.", 1.0, 0.0, null,
                GCRVariableProvider.class.getName() + ".rpmRatio()");
        shootCount = add("shootCount", "Number of consecutive shots fired.", 0.0, 0.0, null,
                "com.sheridan.gcr.Client.WEAPON_STATUS.fireCount");
        stability = add("stability", "Current weapon stability.", 0.0, 0.0, null,
                "com.sheridan.gcr.Client.WEAPON_STATUS.getStability()");
        recoilControl = add("recoilControl", "Current weapon recoil control.", 0.0, 0.0, null,
                "com.sheridan.gcr.Client.WEAPON_STATUS.getRecoilControl()");
        impulse = add("impulse", "Current weapon impulse ratio.", 0.0, 0.0, null,
                "com.sheridan.gcr.Client.WEAPON_STATUS.getImpulse()");
        playerDynamicFactor = add("playerDynamicFactor",
                "Dynamic factor based on player movement, crouching, sprinting, and jumping.", 1.0, 0.0, null,
                "com.sheridan.gcr.Client.WEAPON_STATUS.getPlayerDynamicFactor()");
        isUsingScope = add("isUsingScope", "Whether the active sight is a scope (1 when true, 0 when false).",
                0.0, 0.0, 1.0, GCRVariableProvider.class.getName() + ".isUsingScope()");

        shotRand1 = add("shotRand1", "Uniform random value sampled once per shot.", 0.0, 0.0, 1.0,
                SELF + "shotRand1.value");
        shotRand2 = add("shotRand2", "Uniform random value sampled once per shot.", 0.0, 0.0, 1.0,
                SELF + "shotRand2.value");
        shotRand3 = add("shotRand3", "Uniform random value sampled once per shot.", 0.0, 0.0, 1.0,
                SELF + "shotRand3.value");
        shotRand4 = add("shotRand4", "Uniform random value sampled once per shot.", 0.0, 0.0, 1.0,
                SELF + "shotRand4.value");
        shotRand5 = add("shotRand5", "Uniform random value sampled once per shot.", 0.0, 0.0, 1.0,
                SELF + "shotRand5.value");
        shotRand6 = add("shotRand6", "Uniform random value sampled once per shot.", 0.0, 0.0, 1.0,
                SELF + "shotRand6.value");
        shotRand7 = add("shotRand7", "Uniform random value sampled once per shot.", 0.0, 0.0, 1.0,
                SELF + "shotRand7.value");
        shotRand8 = add("shotRand8", "Uniform random value sampled once per shot.", 0.0, 0.0, 1.0,
                SELF + "shotRand8.value");
        shotRand9 = add("shotRand9", "Uniform random value sampled once per shot.", 0.0, 0.0, 1.0,
                SELF + "shotRand9.value");

        noiseRandX1 = add("noiseRandX1", noiseDesc(DataVariableProvider.X1HZ), 0.0, -1.0, 1.0, SELF + "noiseRandX1.value");
        noiseRandY1 = add("noiseRandY1", noiseDesc(DataVariableProvider.Y1HZ), 0.0, -1.0, 1.0, SELF + "noiseRandY1.value");
        noiseRandX2 = add("noiseRandX2", noiseDesc(DataVariableProvider.X2HZ), 0.0, -1.0, 1.0, SELF + "noiseRandX2.value");
        noiseRandY2 = add("noiseRandY2", noiseDesc(DataVariableProvider.Y2HZ), 0.0, -1.0, 1.0, SELF + "noiseRandY2.value");

        recoilRandHeat = add("recoilRandHeat",
                "Adds Data.randHeatInc (default " + DataVariableProvider.RAND_HEAT_INC.defaultValue
                        + ") per shot. After one fire interval + 0.05 s, loses Data.randHeatDec (default "
                        + DataVariableProvider.RAND_HEAT_DEC.defaultValue + ") per second.",
                0.0, 0.0, 1.0, SELF + "recoilRandHeat.value");
    }

    private VariableEntry add(String name, String description, double defaultValue,
                              Double minValue, Double maxValue, String javaExpr) {
        VariableEntry entry = new VariableEntry(name, description, defaultValue, minValue, maxValue, javaExpr);
        vars.put(name, entry);
        definitions.add(entry.definition);
        return entry;
    }

    private static String noiseDesc(VariableDefinition frequency) {
        return "SmoothNoise1D sampled per shot. Data." + frequency.name
                + " controls frequency (default " + frequency.defaultValue + " Hz).";
    }

    public static double rpmRatio() {
        return Client.WEAPON_STATUS.getFireIntervalNanos() / 100_000_000.0;
    }

    public static double isUsingScope() {
        return Client.WEAPON_STATUS.isUsingScope() ? 1.0 : 0.0;
    }

    @Override
    public String namespace() {
        return NAMESPACE;
    }

    @Override
    public List<VariableDefinition> variables() {
        return Collections.unmodifiableList(definitions);
    }

    @Override
    public double get(String name) {
        if ("adsProgress".equals(name)) {
            return Client.getAimingProgress();
        }
        if ("rpmRatio".equals(name)) {
            return rpmRatio();
        }
        if ("shootCount".equals(name)) {
            return Client.WEAPON_STATUS.fireCount;
        }
        if ("stability".equals(name)) {
            return Client.WEAPON_STATUS.getStability();
        }
        if ("recoilControl".equals(name)) {
            return Client.WEAPON_STATUS.getRecoilControl();
        }
        if ("impulse".equals(name)) {
            return Client.WEAPON_STATUS.getImpulse();
        }
        if ("playerDynamicFactor".equals(name)) {
            return Client.WEAPON_STATUS.getPlayerDynamicFactor();
        }
        if ("isUsingScope".equals(name)) {
            return isUsingScope();
        }
        VariableEntry entry = vars.get(name);
        if (entry == null) {
            throw new IllegalArgumentException("Unknown variable: " + NAMESPACE + "." + name);
        }
        return entry.value;
    }

    @Override
    public String transform(String name) {
        VariableEntry entry = vars.get(name);
        if (entry == null) {
            throw new IllegalArgumentException("Unknown variable: " + NAMESPACE + "." + name);
        }
        return entry.javaExpr;
    }

    @Override
    public void onShoot(long nowNanos, double intervalSeconds) {
        SplittableRandom random = new SplittableRandom(ThreadLocalRandom.current().nextLong());
        shotRand1.value = random.nextDouble();
        shotRand2.value = random.nextDouble();
        shotRand3.value = random.nextDouble();
        shotRand4.value = random.nextDouble();
        shotRand5.value = random.nextDouble();
        shotRand6.value = random.nextDouble();
        shotRand7.value = random.nextDouble();
        shotRand8.value = random.nextDouble();
        shotRand9.value = random.nextDouble();

        if (noiseX1 == null) {
            noiseStartNanos = nowNanos;
            noiseX1 = new SmoothNoise1D(random.nextLong());
            noiseY1 = new SmoothNoise1D(random.nextLong());
            noiseX2 = new SmoothNoise1D(random.nextLong());
            noiseY2 = new SmoothNoise1D(random.nextLong());
        }
        DataVariableProvider dataPool = DataVariableProvider.INSTANCE;
        double seconds = (nowNanos - noiseStartNanos) * 1e-9;
        noiseRandX1.value = sampleNoise(noiseX1, seconds, dataPool.x1Hz.value);
        noiseRandY1.value = sampleNoise(noiseY1, seconds, dataPool.y1Hz.value);
        noiseRandX2.value = sampleNoise(noiseX2, seconds, dataPool.x2Hz.value);
        noiseRandY2.value = sampleNoise(noiseY2, seconds, dataPool.y2Hz.value);

        double nextHeat = Math.min(1.0, heatAt(nowNanos) + dataPool.randHeatInc.value);
        lastShotNanos = nowNanos;
        lastIntervalSeconds = intervalSeconds;
        shotHeat = nextHeat;
        recoilRandHeat.value = nextHeat;
    }

    @Override
    public void update(double deltaSeconds) {
        if (recoilRandHeat.value <= 0.0) {
            return;
        }
        recoilRandHeat.value = heatAt(System.nanoTime());
    }

    @Override
    public void onGunEquip() {
        shotRand1.value = 0.0;
        shotRand2.value = 0.0;
        shotRand3.value = 0.0;
        noiseRandX1.value = 0.0;
        noiseRandY1.value = 0.0;
        noiseRandX2.value = 0.0;
        noiseRandY2.value = 0.0;
        recoilRandHeat.value = 0.0;
        shotHeat = 0.0;
        lastShotNanos = 0L;
        lastIntervalSeconds = 0.0;
        noiseX1 = null;
        noiseY1 = null;
        noiseX2 = null;
        noiseY2 = null;
    }

    private double heatAt(long nowNanos) {
        if (shotHeat <= 0.0) {
            return 0.0;
        }
        double coolingSeconds = Math.max(0.0, (nowNanos - lastShotNanos) * 1e-9 - lastIntervalSeconds - 0.05);
        return Math.max(0.0, shotHeat - coolingSeconds * DataVariableProvider.INSTANCE.randHeatDec.value);
    }

    private static double sampleNoise(SmoothNoise1D noise, double seconds, double frequency) {
        double phase = seconds * frequency;
        return noise.sample((float) (Double.isFinite(phase) ? phase % (1 << 26) : 0));
    }
}
