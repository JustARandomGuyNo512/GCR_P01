package com.sheridan.gcr.client.recoil.GPAF;

import com.sheridan.gcr.Client;
import com.sheridan.gcr.client.recoil.GPAF.variables.InlineVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.ParamVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.ProgrammaticVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableDefinition;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableRegistry;
import com.sheridan.gcr.client.recoil.IRecoilUpdater;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;

/** Registration entry point for integrations that supply variables to the GPAF editor. */
@OnlyIn(Dist.CLIENT)
public final class RecoilVariableProviders {
    public record ShotRandoms(double shotRand1, double shotRand2, double shotRand3) {}

    // The editor reads one complete snapshot published by the weapon thread or test screen.
    private static volatile RecoilShot latest = RecoilShot.EMPTY;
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
                shotBinding("shotRand1", (shot, now) -> shot.randoms().shotRand1()),
                shotBinding("shotRand2", (shot, now) -> shot.randoms().shotRand2()),
                shotBinding("shotRand3", (shot, now) -> shot.randoms().shotRand3()),
                noiseBinding("noiseRandX1", RecoilShot.X1, (shot, now) -> shot.noiseRandX1()),
                noiseBinding("noiseRandY1", RecoilShot.Y1, (shot, now) -> shot.noiseRandY1()),
                noiseBinding("noiseRandX2", RecoilShot.X2, (shot, now) -> shot.noiseRandX2()),
                noiseBinding("noiseRandY2", RecoilShot.Y2, (shot, now) -> shot.noiseRandY2()),
                new ProgrammaticVariableProvider.Binding(
                        new VariableDefinition("recoilRandHeat", "Adds Data.randHeatInc (default "
                                + RecoilShot.INC.defaultValue() + ") per shot. After one fire interval + 0.05 s, "
                                + "loses Data.randHeatDec (default " + RecoilShot.DEC.defaultValue() + ") per second.",
                                0.0, 0.0, 1.0, VariableDefinition.Source.PROGRAMMATIC),
                        (ShotReader) RecoilShot::heatAt,
                        RecoilVariableProviders.class.getName() + ".recoilRandHeat()"))));
    }

    private RecoilVariableProviders() {}

    public static double rpmRatio() {
        return Client.WEAPON_STATUS.getFireIntervalNanos() / 100_000_000.0;
    }

    // The preview uses wall time. Expressions must use the scheduled shot's own timestamp and history.
    interface ShotReader extends DoubleSupplier {
        double read(RecoilShot shot, long now);

        @Override
        default double getAsDouble() {
            return read(latest, System.nanoTime());
        }
    }

    private static ProgrammaticVariableProvider.Binding shotBinding(String name, ShotReader value) {
        return new ProgrammaticVariableProvider.Binding(
                new VariableDefinition(name, "Uniform random value sampled once per shot.", 0.0, 0.0, 1.0,
                        VariableDefinition.Source.PROGRAMMATIC),
                value, RecoilVariableProviders.class.getName() + ".shotRandoms()." + name + "()");
    }

    public static ShotRandoms shotRandoms() {
        return latest.randoms();
    }

    private static ProgrammaticVariableProvider.Binding noiseBinding(String name, VariableDefinition frequency,
                                                                    ShotReader value) {
        String description = "SmoothNoise1D sampled per shot. Data." + frequency.name()
                + " controls frequency (default " + frequency.defaultValue() + " Hz).";
        return new ProgrammaticVariableProvider.Binding(
                new VariableDefinition(name, description, 0.0, -1.0, 1.0, VariableDefinition.Source.PROGRAMMATIC),
                value, RecoilVariableProviders.class.getName() + "." + name + "()");
    }

    public static double noiseRandX1() {
        return latest.noiseRandX1();
    }

    public static double noiseRandY1() {
        return latest.noiseRandY1();
    }

    public static double noiseRandX2() {
        return latest.noiseRandX2();
    }

    public static double noiseRandY2() {
        return latest.noiseRandY2();
    }

    public static double recoilRandHeat() {
        return latest.heatAt(System.nanoTime());
    }

    static void publish(RecoilShot shot) {
        latest = shot;
    }

    public static void onGunEquip(IRecoilUpdater updater) {
        latest = RecoilShot.EMPTY;
        if (updater instanceof GPAFRecoilUpdater gpaf) {
            gpaf.clearShots();
        }
    }

    public static void onShoot(IRecoilUpdater updater) {
        // GPAF samples with the project's Data and the exact shot timestamp in RecoilInstance.
        if (!(updater instanceof GPAFRecoilUpdater)) {
            onShoot();
        }
    }

    public static void onShoot() {
        latest = latest.next(System.nanoTime(), Client.WEAPON_STATUS.getFireIntervalNanos() * 1e-9,
                ThreadLocalRandom.current().nextLong(), null);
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
