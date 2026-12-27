package com.sheridan.gcr.client.recoil.GPAF;

import com.sheridan.gcr.client.recoil.GPAF.variables.VariableDefinition;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableRegistry;
import com.sheridan.gcr.client.recoil.SmoothNoise1D;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.util.List;
import java.util.SplittableRandom;

/** Immutable per-shot variable pool snapshot. */
@OnlyIn(Dist.CLIENT)
record RecoilShot(long time, double interval, double shotHeat, double currentHeat, double decay,
                  RecoilVariableProviders.ShotRandoms randoms, Noise noise,
                  double noiseRandX1, double noiseRandY1, double noiseRandX2, double noiseRandY2) {
    static final VariableDefinition X1 = parameter("X1HZ", 2.0, "noiseRandX1 frequency (Hz)");
    static final VariableDefinition Y1 = parameter("Y1HZ", 2.0, "noiseRandY1 frequency (Hz)");
    static final VariableDefinition X2 = parameter("X2HZ", 5.0, "noiseRandX2 frequency (Hz)");
    static final VariableDefinition Y2 = parameter("Y2HZ", 5.0, "noiseRandY2 frequency (Hz)");
    static final VariableDefinition INC = parameter("randHeatInc", 0.1, "Heat added per shot");
    static final VariableDefinition DEC = parameter("randHeatDec", 1.0, "Heat lost per second");
    static final List<VariableDefinition> PARAMETERS = List.of(X1, Y1, X2, Y2, INC, DEC);

    static final RecoilShot EMPTY = new RecoilShot(0, 0, 0, 0, 0,
            new RecoilVariableProviders.ShotRandoms(0, 0, 0), null, 0, 0, 0, 0);

    private static VariableDefinition parameter(String name, double value, String description) {
        return new VariableDefinition(name, description + ". Default: " + value + ".", value,
                0.0, null, VariableDefinition.Source.PARAM);
    }

    private record Noise(long start, SmoothNoise1D x1, SmoothNoise1D y1, SmoothNoise1D x2, SmoothNoise1D y2) {
        Noise(long start, SplittableRandom random) {
            this(start, new SmoothNoise1D(random.nextLong()), new SmoothNoise1D(random.nextLong()),
                    new SmoothNoise1D(random.nextLong()), new SmoothNoise1D(random.nextLong()));
        }
    }

    static RecoilVariableProviders.ShotConfig configFrom(VariableRegistry registry) {
        if (registry == null) {
            return RecoilVariableProviders.ShotConfig.DEFAULT;
        }
        return new RecoilVariableProviders.ShotConfig(
                read(registry, X1),
                read(registry, Y1),
                read(registry, X2),
                read(registry, Y2),
                read(registry, INC),
                read(registry, DEC)
        );
    }

    double heatAt(long now) {
        if (shotHeat <= 0.0) {
            return 0.0;
        }
        double coolingSeconds = Math.max(0.0, (now - time) * 1e-9 - interval - 0.05);
        return Math.max(0.0, shotHeat - coolingSeconds * decay);
    }

    RecoilShot withCurrentHeat(double cooledHeat) {
        return new RecoilShot(time, interval, shotHeat, cooledHeat, decay,
                randoms, noise, noiseRandX1, noiseRandY1, noiseRandX2, noiseRandY2);
    }

    RecoilShot next(long now, double intervalSeconds, long seed, RecoilVariableProviders.ShotConfig config) {
        RecoilVariableProviders.ShotConfig cfg = config == null ? RecoilVariableProviders.ShotConfig.DEFAULT : config;
        var random = new SplittableRandom(seed);
        var samples = new RecoilVariableProviders.ShotRandoms(random.nextDouble(), random.nextDouble(), random.nextDouble());
        Noise source = noise == null ? new Noise(now, random) : noise;
        double seconds = (now - source.start) * 1e-9;
        double nextHeat = Math.min(1.0, heatAt(now) + cfg.randHeatInc());
        return new RecoilShot(now, intervalSeconds, nextHeat, nextHeat, cfg.randHeatDec(), samples, source,
                sample(source.x1, seconds, cfg.x1Hz()), sample(source.y1, seconds, cfg.y1Hz()),
                sample(source.x2, seconds, cfg.x2Hz()), sample(source.y2, seconds, cfg.y2Hz()));
    }

    private static double read(VariableRegistry registry, VariableDefinition parameter) {
        if (registry == null || !registry.contains(ProjectVariables.DATA_NAMESPACE, parameter.name())) {
            return parameter.defaultValue();
        }
        double value = registry.get(ProjectVariables.DATA_NAMESPACE, parameter.name());
        return Double.isFinite(value) && value >= 0.0 ? value : parameter.defaultValue();
    }

    private static double sample(SmoothNoise1D noise, double seconds, double frequency) {
        double phase = seconds * frequency;
        // SmoothNoise1D hashes 49632 * index modulo 2^31, so the lattice repeats every 2^26 steps.
        return noise.sample((float) (Double.isFinite(phase) ? phase % (1 << 26) : 0));
    }
}
