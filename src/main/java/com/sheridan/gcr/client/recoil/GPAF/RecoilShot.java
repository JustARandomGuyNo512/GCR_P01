package com.sheridan.gcr.client.recoil.GPAF;

import com.sheridan.gcr.client.recoil.GPAF.variables.VariableDefinition;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableRegistry;
import com.sheridan.gcr.client.recoil.SmoothNoise1D;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.util.List;
import java.util.SplittableRandom;

/** Immutable per-shot inputs. Live fire and scheduled test shots have separate histories. */
@OnlyIn(Dist.CLIENT)
record RecoilShot(long time, double interval, double heat, double decay,
                  RecoilVariableProviders.ShotRandoms randoms, Noise noise,
                  double noiseRandX1, double noiseRandY1, double noiseRandX2, double noiseRandY2) {
    static final VariableDefinition X1 = parameter("X1HZ", 2.0, "noiseRandX1 frequency (Hz)");
    static final VariableDefinition Y1 = parameter("Y1HZ", 2.0, "noiseRandY1 frequency (Hz)");
    static final VariableDefinition X2 = parameter("X2HZ", 5.0, "noiseRandX2 frequency (Hz)");
    static final VariableDefinition Y2 = parameter("Y2HZ", 5.0, "noiseRandY2 frequency (Hz)");
    static final VariableDefinition INC = parameter("randHeatInc", 0.1, "Heat added per shot");
    static final VariableDefinition DEC = parameter("randHeatDec", 1.0, "Heat lost per second");
    static final List<VariableDefinition> PARAMETERS = List.of(X1, Y1, X2, Y2, INC, DEC);

    static final RecoilShot EMPTY = new RecoilShot(0, 0, 0, 0,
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

    double heatAt(long now) {
        double coolingSeconds = Math.max(0, (now - time) * 1e-9 - interval - 0.05);
        return Math.max(0, heat - coolingSeconds * decay);
    }

    RecoilShot next(long now, double intervalSeconds, long seed, VariableRegistry registry) {
        var random = new SplittableRandom(seed);
        var samples = new RecoilVariableProviders.ShotRandoms(random.nextDouble(), random.nextDouble(), random.nextDouble());
        Noise source = noise == null ? new Noise(now, random) : noise;
        double seconds = (now - source.start) * 1e-9;
        double nextHeat = Math.min(1, heatAt(now) + read(registry, INC));
        return new RecoilShot(now, intervalSeconds, nextHeat, read(registry, DEC), samples, source,
                sample(source.x1, seconds, read(registry, X1)), sample(source.y1, seconds, read(registry, Y1)),
                sample(source.x2, seconds, read(registry, X2)), sample(source.y2, seconds, read(registry, Y2)));
    }

    private static double read(VariableRegistry registry, VariableDefinition parameter) {
        if (registry == null || !registry.contains(ProjectVariables.DATA_NAMESPACE, parameter.name())) {
            return parameter.defaultValue();
        }
        double value = registry.get(ProjectVariables.DATA_NAMESPACE, parameter.name());
        return value >= 0 ? value : parameter.defaultValue();
    }

    private static double sample(SmoothNoise1D noise, double seconds, double frequency) {
        double phase = seconds * frequency;
        // SmoothNoise1D hashes 49632 * index modulo 2^31, so the lattice repeats every 2^26 steps.
        return noise.sample((float) (Double.isFinite(phase) ? phase % (1 << 26) : 0));
    }
}
