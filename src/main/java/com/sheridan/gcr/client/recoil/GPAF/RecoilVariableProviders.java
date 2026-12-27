package com.sheridan.gcr.client.recoil.GPAF;

import com.sheridan.gcr.Client;
import com.sheridan.gcr.client.recoil.GPAF.variables.InlineVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.ParamVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.ProgrammaticVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableDefinition;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableRegistry;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.DoubleSupplier;

/** Registration entry point for integrations that supply variables to the GPAF editor. */
@OnlyIn(Dist.CLIENT)
public final class RecoilVariableProviders {
    public record ShotRandoms(double shotRand1, double shotRand2, double shotRand3) {}

    public record ShotConfig(double x1Hz, double y1Hz, double x2Hz, double y2Hz,
                             double randHeatInc, double randHeatDec) {
        public static final ShotConfig DEFAULT = new ShotConfig(
                RecoilShot.X1.defaultValue(),
                RecoilShot.Y1.defaultValue(),
                RecoilShot.X2.defaultValue(),
                RecoilShot.Y2.defaultValue(),
                RecoilShot.INC.defaultValue(),
                RecoilShot.DEC.defaultValue()
        );


        public ShotConfig {
            x1Hz = sanitize(x1Hz, RecoilShot.X1);
            y1Hz = sanitize(y1Hz, RecoilShot.Y1);
            x2Hz = sanitize(x2Hz, RecoilShot.X2);
            y2Hz = sanitize(y2Hz, RecoilShot.Y2);
            randHeatInc = sanitize(randHeatInc, RecoilShot.INC);
            randHeatDec = sanitize(randHeatDec, RecoilShot.DEC);
        }

        private static double sanitize(double value, VariableDefinition parameter) {
            return Double.isFinite(value) && value >= 0.0 ? value : parameter.defaultValue();
        }
    }

    // Lock-free immutable snapshot published by RecoilHandler (onShoot / update / onGunEquip)
    // and read lock-free by any IRecoilUpdater and the editor preview.
    private static final AtomicReference<RecoilShot> LATEST = new AtomicReference<>(RecoilShot.EMPTY);
    private static volatile ShotConfig shotConfig = ShotConfig.DEFAULT;
    private static final VariableRegistry PROGRAMMATIC = new VariableRegistry();
    private static final Map<String, ParamVariableProvider.Binding> PARAM_BINDINGS = new LinkedHashMap<>();

    static {
        register(new ProgrammaticVariableProvider("GCR", List.of(
                new ProgrammaticVariableProvider.Binding(
                        new VariableDefinition("adsProgress", "Current aim-down-sights progress.", 0.0, 0.0, 1.0,
                                VariableDefinition.Source.PROGRAMMATIC),
                        Client::getAimingProgress, "com.sheridan.gcr.Client.getAimingProgress()"),
                new ProgrammaticVariableProvider.Binding(
                        new VariableDefinition("rpmRatio", "Ratio of 600 RPM to the current weapon RPM.", 1.0, 0.0, null,
                                VariableDefinition.Source.PROGRAMMATIC),
                        RecoilVariableProviders::rpmRatio, RecoilVariableProviders.class.getName() + ".rpmRatio()"),
                new ProgrammaticVariableProvider.Binding(
                        new VariableDefinition("shootCount", "Number of consecutive shots fired.", 0.0, 0.0, null,
                                VariableDefinition.Source.PROGRAMMATIC),
                        () -> Client.WEAPON_STATUS.fireCount, "com.sheridan.gcr.Client.WEAPON_STATUS.fireCount"),
                shotBinding("shotRand1", () -> shotRandoms().shotRand1()),
                shotBinding("shotRand2", () -> shotRandoms().shotRand2()),
                shotBinding("shotRand3", () -> shotRandoms().shotRand3()),
                noiseBinding("noiseRandX1", RecoilShot.X1, RecoilVariableProviders::noiseRandX1),
                noiseBinding("noiseRandY1", RecoilShot.Y1, RecoilVariableProviders::noiseRandY1),
                noiseBinding("noiseRandX2", RecoilShot.X2, RecoilVariableProviders::noiseRandX2),
                noiseBinding("noiseRandY2", RecoilShot.Y2, RecoilVariableProviders::noiseRandY2),
                new ProgrammaticVariableProvider.Binding(
                        new VariableDefinition("recoilRandHeat", "Adds Data.randHeatInc (default "
                                + RecoilShot.INC.defaultValue() + ") per shot. After one fire interval + 0.05 s, "
                                + "loses Data.randHeatDec (default " + RecoilShot.DEC.defaultValue() + ") per second.",
                                0.0, 0.0, 1.0, VariableDefinition.Source.PROGRAMMATIC),
                        RecoilVariableProviders::recoilRandHeat,
                        RecoilVariableProviders.class.getName() + ".recoilRandHeat()"))));
    }

    private RecoilVariableProviders() {}

    public static double rpmRatio() {
        return Client.WEAPON_STATUS.getFireIntervalNanos() / 100_000_000.0;
    }

    private static ProgrammaticVariableProvider.Binding shotBinding(String name, DoubleSupplier value) {
        return new ProgrammaticVariableProvider.Binding(
                new VariableDefinition(name, "Uniform random value sampled once per shot.", 0.0, 0.0, 1.0,
                        VariableDefinition.Source.PROGRAMMATIC),
                value, RecoilVariableProviders.class.getName() + ".shotRandoms()." + name + "()");
    }

    public static ShotRandoms shotRandoms() {
        return LATEST.get().randoms();
    }

    private static ProgrammaticVariableProvider.Binding noiseBinding(String name, VariableDefinition frequency,
                                                                    DoubleSupplier value) {
        String description = "SmoothNoise1D sampled per shot. Data." + frequency.name()
                + " controls frequency (default " + frequency.defaultValue() + " Hz).";
        return new ProgrammaticVariableProvider.Binding(
                new VariableDefinition(name, description, 0.0, -1.0, 1.0, VariableDefinition.Source.PROGRAMMATIC),
                value, RecoilVariableProviders.class.getName() + "." + name + "()");
    }

    public static double noiseRandX1() {
        return LATEST.get().noiseRandX1();
    }

    public static double noiseRandY1() {
        return LATEST.get().noiseRandY1();
    }

    public static double noiseRandX2() {
        return LATEST.get().noiseRandX2();
    }

    public static double noiseRandY2() {
        return LATEST.get().noiseRandY2();
    }

    public static double recoilRandHeat() {
        return LATEST.get().currentHeat();
    }

    public static void setShotConfig(ShotConfig config) {
        shotConfig = config == null ? ShotConfig.DEFAULT : config;
    }

    public static void resetShotConfig() {
        shotConfig = ShotConfig.DEFAULT;
    }

    public static void onGunEquip() {
        LATEST.set(RecoilShot.EMPTY);
    }

    public static void onShoot() {
        onShoot(System.nanoTime(), Client.WEAPON_STATUS.getFireIntervalNanos() * 1e-9);
    }

    public static void onShoot(long nowNanos, double intervalSeconds) {
        long seed = ThreadLocalRandom.current().nextLong();
        ShotConfig config = shotConfig;
        LATEST.updateAndGet(prev -> prev.next(nowNanos, intervalSeconds, seed, config));
    }

    public static void update(double deltaSeconds) {
        RecoilShot shot = LATEST.get();
        if (shot.currentHeat() <= 0.0) {
            return;
        }
        double nextHeat = shot.heatAt(System.nanoTime());
        if (nextHeat != shot.currentHeat()) {
            LATEST.compareAndSet(shot, shot.withCurrentHeat(nextHeat));
        }
    }

    /** Register during editor setup. The provider owns preview values and its Java expressions. */
    public static synchronized void register(VariableProvider provider) {
        String namespace = provider.namespace();
        if (InlineVariableProvider.NAMESPACE.equals(namespace) || ParamVariableProvider.NAMESPACE.equals(namespace)
                || ProjectVariables.DATA_NAMESPACE.equals(namespace)) {
            throw new IllegalArgumentException("Reserved variable namespace: " + namespace);
        }
        PROGRAMMATIC.register(provider);
    }

    /** Registers a data reader for existing projects that reference its binding ID. */
    public static synchronized void registerParamBinding(ParamVariableProvider.Binding binding) {
        if (PARAM_BINDINGS.putIfAbsent(binding.id(), binding) != null) {
            throw new IllegalArgumentException("Duplicate parameter binding: " + binding.id());
        }
    }

    static synchronized List<ParamVariableProvider.Binding> paramBindings() {
        return List.copyOf(PARAM_BINDINGS.values());
    }

    static synchronized void addProgrammaticProviders(VariableRegistry registry) {
        for (String namespace : PROGRAMMATIC.namespaces()) {
            registry.register(PROGRAMMATIC.provider(namespace));
        }
    }
}
