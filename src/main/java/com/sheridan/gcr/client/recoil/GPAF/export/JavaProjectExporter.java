package com.sheridan.gcr.client.recoil.GPAF.export;

import com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition;
import com.sheridan.gcr.client.recoil.GPAF.RecoilPlan;
import com.sheridan.gcr.client.recoil.GPAF.alias.AliasDefinition;
import com.sheridan.gcr.client.recoil.GPAF.alias.AliasResolver;
import com.sheridan.gcr.client.recoil.GPAF.alias.AliasScope;
import com.sheridan.gcr.client.recoil.GPAF.alias.CompoundVariable;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableRegistry;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.*;

/**
 * Exports a finalized GPAF project into three clean Java source files plus simplified preset JSON files.
 */
@OnlyIn(Dist.CLIENT)
public final class JavaProjectExporter {
    public static final String DEFAULT_PACKAGE = "com.sheridan.gcr.client.recoil";

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Set<String> JAVA_KEYWORDS = Set.of(
            "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class",
            "const", "continue", "default", "do", "double", "else", "enum", "extends", "final",
            "finally", "float", "for", "goto", "if", "implements", "import", "instanceof", "int",
            "interface", "long", "native", "new", "package", "private", "protected", "public",
            "return", "short", "static", "strictfp", "super", "switch", "synchronized", "this",
            "throw", "throws", "transient", "try", "void", "volatile", "while", "true", "false", "null", "var"
    );
    private static final Set<String> RESERVED_LOCAL_NAMES = Set.of(
            "player", "stack", "item", "gun", "now", "interval", "data", "events", "legacyAds",
            "previous", "cameraHandler", "allAxes", "renderRotation", "cameraStep", "lastShootNanos",
            "speed", "trans", "clearPending"
    );

    private JavaProjectExporter() {}

    public record PresetSource(String name, RecoilPlan plan, Map<String, Double> params, Map<String, Double> data) {}

    public record ExportRequest(String projectName, String prefix, String packageName,
                                RecoilPlan plan, List<PresetSource> presets, Path outputDirectory) {}

    public record ExportResult(Path outputDirectory, List<Path> javaFiles, List<Path> presetFiles) {}

    private record AxisBinding(int channelIndex, String fieldName, String axisId, RecoilPlan.Channel channel) {}

    private record VariableKey(String namespace, String variableName) {}

    private record AliasVar(String javaName, String transformExpr) {}

    private record CompoundCode(CompoundVariable compound, int originalIndex, String javaName, String code) {}

    private record AxisDispatch(AxisBinding binding, String timeScaleCode, String amplitudeCode) {}

    public static String validatePrefix(String prefix) {
        if (prefix == null || prefix.isBlank()) {
            return "Class prefix cannot be empty";
        }
        if (!IDENTIFIER.matcher(prefix).matches()) {
            return "Class prefix must be a valid Java identifier (letters, digits, underscore)";
        }
        return null;
    }

    public static String validatePackage(String packageName) {
        if (packageName == null || packageName.isBlank()) {
            return "Package name cannot be empty";
        }
        String[] parts = packageName.split("\\.", -1);
        for (String part : parts) {
            if (!IDENTIFIER.matcher(part).matches() || JAVA_KEYWORDS.contains(part)) {
                return "Invalid Java package segment: " + part;
            }
        }
        return null;
    }

    public static ExportResult export(ExportRequest request) throws IOException {
        Objects.requireNonNull(request, "request");
        RecoilPlan plan = Objects.requireNonNull(request.plan(), "plan");
        if (!plan.definition().finalized()) {
            throw new IllegalStateException("Project must be finalized before exporting to Java");
        }
        String prefixError = validatePrefix(request.prefix());
        if (prefixError != null) {
            throw new IllegalArgumentException(prefixError);
        }
        String packageError = validatePackage(request.packageName());
        if (packageError != null) {
            throw new IllegalArgumentException(packageError);
        }

        String prefix = request.prefix();
        String pkg = request.packageName();
        String updaterClass = prefix + "RecoilUpdater";
        String cameraClass = prefix + "RecoilCameraHandler";
        String installerClass = prefix + "RecoilInstaller";

        // 1. Determine exact execution order from the compiled plan.
        List<AxisBinding> gunAxes = collectGunAxes(plan);
        Map<Integer, AxisBinding> gunByChannel = indexByChannel(gunAxes);

        List<AxisBinding> cameraAxes = collectCameraAxes(plan);
        Map<Integer, AxisBinding> cameraByChannel = indexByChannel(cameraAxes);

        // 2. Generate the three Java source files.
        String updaterSource = generateUpdater(pkg, updaterClass, cameraClass, plan, gunAxes, gunByChannel);
        String cameraSource = generateCameraHandler(pkg, cameraClass, plan, cameraAxes, cameraByChannel);
        String installerSource = generateInstaller(pkg, installerClass, updaterClass, cameraClass);

        // 3. Write Java files and simplified preset JSON files.
        Path outDir = request.outputDirectory();
        Files.createDirectories(outDir);

        Path updaterPath = outDir.resolve(updaterClass + ".java");
        Path cameraPath = outDir.resolve(cameraClass + ".java");
        Path installerPath = outDir.resolve(installerClass + ".java");
        Files.writeString(updaterPath, updaterSource, StandardCharsets.UTF_8);
        Files.writeString(cameraPath, cameraSource, StandardCharsets.UTF_8);
        Files.writeString(installerPath, installerSource, StandardCharsets.UTF_8);

        Path presetsDir = outDir.resolve("presets");
        Files.createDirectories(presetsDir);
        var presetFiles = new ArrayList<Path>();
        for (PresetSource preset : request.presets()) {
            ExportedRecoilData simplified = buildPresetData(preset, gunAxes, cameraAxes);
            Path presetPath = presetsDir.resolve(preset.name() + ".json");
            Files.writeString(presetPath, simplified.toJson(), StandardCharsets.UTF_8);
            presetFiles.add(presetPath);
        }

        return new ExportResult(outDir, List.of(updaterPath, cameraPath, installerPath), List.copyOf(presetFiles));
    }

    private static List<AxisBinding> collectGunAxes(RecoilPlan plan) {
        var result = new ArrayList<AxisBinding>();
        var seen = new HashSet<Integer>();
        List<RecoilPlan.Channel> channels = plan.channels();
        int seq = 1;
        for (RecoilPlan.Group group : plan.groups()) {
            for (int channelIndex : group.axisIndices()) {
                if (seen.add(channelIndex)) {
                    RecoilPlan.Channel ch = channels.get(channelIndex);
                    String fieldName = ch.axis().id() + (seq++);
                    String axisId = ch.curveId() + "." + ch.axis().id();
                    result.add(new AxisBinding(channelIndex, fieldName, axisId, ch));
                }
            }
        }
        return result;
    }

    private static List<AxisBinding> collectCameraAxes(RecoilPlan plan) {
        var result = new ArrayList<AxisBinding>();
        var seen = new HashSet<Integer>();
        List<RecoilPlan.Channel> channels = plan.channels();
        int seq = 1;
        for (int channelIndex : plan.cameraSpeedChannels()) {
            if (seen.add(channelIndex)) {
                RecoilPlan.Channel ch = channels.get(channelIndex);
                result.add(new AxisBinding(channelIndex, ch.axis().id() + (seq++),
                        ch.curveId() + "." + ch.axis().id(), ch));
            }
        }
        for (int channelIndex : plan.cameraTransformChannels()) {
            if (seen.add(channelIndex)) {
                RecoilPlan.Channel ch = channels.get(channelIndex);
                result.add(new AxisBinding(channelIndex, ch.axis().id() + (seq++),
                        ch.curveId() + "." + ch.axis().id(), ch));
            }
        }
        for (RecoilPlan.Group group : plan.cameraGroups()) {
            for (int channelIndex : group.axisIndices()) {
                if (seen.add(channelIndex)) {
                    RecoilPlan.Channel ch = channels.get(channelIndex);
                    result.add(new AxisBinding(channelIndex, ch.axis().id() + (seq++),
                            ch.curveId() + "." + ch.axis().id(), ch));
                }
            }
        }
        return result;
    }

    private static Map<Integer, AxisBinding> indexByChannel(List<AxisBinding> bindings) {
        var map = new HashMap<Integer, AxisBinding>();
        for (AxisBinding binding : bindings) {
            map.put(binding.channelIndex(), binding);
        }
        return map;
    }

    private static ExportedRecoilData buildPresetData(PresetSource preset,
                                                      List<AxisBinding> gunOrder,
                                                      List<AxisBinding> cameraOrder) {
        RecoilPlan plan = preset.plan();
        List<RecoilPlan.Channel> channels = plan.channels();
        var gunMap = new LinkedHashMap<String, ExportedRecoilData.AxisData>();
        for (AxisBinding binding : gunOrder) {
            RecoilPlan.Channel ch = channels.get(binding.channelIndex());
            gunMap.put(binding.axisId(), toAxisData(ch.track()));
        }
        var cameraMap = new LinkedHashMap<String, ExportedRecoilData.AxisData>();
        for (AxisBinding binding : cameraOrder) {
            RecoilPlan.Channel ch = channels.get(binding.channelIndex());
            cameraMap.put(binding.axisId(), toAxisData(ch.track()));
        }
        return new ExportedRecoilData(ExportedRecoilData.VERSION, preset.name(),
                gunMap, cameraMap, preset.params(), preset.data());
    }

    private static ExportedRecoilData.AxisData toAxisData(AxisCurve track) {
        List<ExportedAxis.Node> nodes = track.nodes().stream()
                .map(n -> new ExportedAxis.Node(
                        n.time(),
                        n.value(),
                        n.interpolation() == null ? null : mapInterpolation(n.interpolation()),
                        n.tangentIn(),
                        n.tangentOut()))
                .toList();
        return new ExportedRecoilData.AxisData(
                nodes,
                mapInterpolation(track.interpolation()),
                track.decayPerSecond(),
                mapTimeMapping(track.timing().mapping()),
                track.timing().activeEnd(),
                track.timing().activeIntervals(),
                track.timing().recoveryIntervals(),
                track.ballisticGain()
        );
    }

    private static ExportedAxis.Interpolation mapInterpolation(Interpolation interpolation) {
        return switch (interpolation) {
            case LINEAR -> ExportedAxis.Interpolation.LINEAR;
            case SMOOTH -> ExportedAxis.Interpolation.SMOOTH;
            case S_CURVE -> ExportedAxis.Interpolation.S_CURVE;
            case BEZIER -> ExportedAxis.Interpolation.BEZIER;
        };
    }

    private static ExportedAxis.TimeMapping mapTimeMapping(TimeMapping mapping) {
        return mapping == TimeMapping.SHOT_INTERVAL
                ? ExportedAxis.TimeMapping.SHOT_INTERVAL
                : ExportedAxis.TimeMapping.NATIVE;
    }

    private static String policyCode(EventPolicy policy) {
        return policy == EventPolicy.QUEUE ? "ExportedAxis.EventPolicy.QUEUE" : "ExportedAxis.EventPolicy.SINGLE";
    }

    private static final class ShootCodePlan {
        final List<AliasVar> aliasVars = new ArrayList<>();
        final List<AliasVar> compoundVars = new ArrayList<>();
        final List<AxisDispatch> dispatches = new ArrayList<>();
        boolean usesMth;
        boolean usesLegacyRandom;
        boolean usesLegacyAds;
        boolean usesData;

        private final VariableRegistry registry;
        private final Set<String> usedJavaNames = new HashSet<>(RESERVED_LOCAL_NAMES);
        private final Map<String, String> globalNameByAlias = new LinkedHashMap<>();
        private final Map<String, String> localNameByKey = new LinkedHashMap<>();
        private final Map<VariableKey, String> varNameByTarget = new LinkedHashMap<>();
        private final Map<VariableKey, AliasDefinition> globalAliasByTarget = new LinkedHashMap<>();

        ShootCodePlan(RecoilPlan plan, List<AxisBinding> axes) {
            this.registry = plan.variables();
            AliasScope globalScope = plan.definition().globalAliases();
            List<CompoundVariable> allCompounds = plan.definition().compoundVariables();
            var compoundsByName = new LinkedHashMap<String, CompoundVariable>();
            var originalIndexByName = new HashMap<String, Integer>();
            for (int i = 0; i < allCompounds.size(); i++) {
                CompoundVariable compound = allCompounds.get(i);
                compoundsByName.put(compound.name(), compound);
                originalIndexByName.put(compound.name(), i);
            }
            for (AliasDefinition alias : globalScope.definitions()) {
                globalAliasByTarget.putIfAbsent(new VariableKey(alias.namespace(), alias.variableName()), alias);
            }

            var compoundNameByAlias = new LinkedHashMap<String, String>();
            var referencedCompounds = new ArrayList<CompoundVariable>();
            java.util.function.Function<CompoundVariable, String> compoundNamer = compound ->
                    compoundNameByAlias.computeIfAbsent(compound.name(), ignored -> {
                        String unique = uniqueJavaName(compound.name(), usedJavaNames);
                        referencedCompounds.add(compound);
                        return unique;
                    });

            for (AxisBinding binding : axes) {
                RecoilPlan.Channel ch = binding.channel();
                AliasScope localScope = ch.localAliases();
                var resolver = new AliasResolver(registry, localScope, globalScope, allCompounds);

                java.util.function.Function<AliasDefinition, String> namer = alias -> {
                    boolean isLocal = localScope.find(alias.name()) != null;
                    if (isLocal) {
                        String key = ch.curveId() + "\0" + alias.name();
                        return localNameByKey.computeIfAbsent(key, ignored -> {
                            String candidate = sanitizeIdent(ch.curveId()) + "_" + alias.name();
                            String unique = uniqueJavaName(candidate, usedJavaNames);
                            String expr = registry.transform(alias.namespace(), alias.variableName());
                            if (expr.contains("data.")) {
                                usesData = true;
                            }
                            aliasVars.add(new AliasVar(unique, expr));
                            return unique;
                        });
                    }
                    return resolveGlobalAlias(alias);
                };

                AxisCurve track = ch.track();
                String tsSource = Objects.requireNonNullElse(track.coefficients().timeScale(), "1");
                var tsResult = JavaExpressionTranslator.translate(tsSource, resolver, registry, namer, compoundNamer);
                usesMth |= tsResult.usesMth();

                String ampCode;
                String ampSource = track.coefficients().amplitude();
                if (ampSource == null) {
                    ampCode = legacyAmplitudeCode(track.variables());
                } else {
                    var ampResult = JavaExpressionTranslator.translate(ampSource, resolver, registry, namer, compoundNamer);
                    usesMth |= ampResult.usesMth();
                    ampCode = ampResult.javaCode();
                }

                dispatches.add(new AxisDispatch(binding, tsResult.javaCode(), ampCode));
            }

            // Translate referenced compound variables (including transitive dependencies) and emit in ascending order.
            var translatedCompounds = new ArrayList<CompoundCode>();
            for (int i = 0; i < referencedCompounds.size(); i++) {
                CompoundVariable compound = referencedCompounds.get(i);
                var result = JavaExpressionTranslator.translateCompound(
                        compound.expression(), globalScope, registry, compoundsByName, compound.order(),
                        this::resolveGlobalAlias, this::resolveDirectVariable, compoundNamer);
                usesMth |= result.usesMth();
                translatedCompounds.add(new CompoundCode(
                        compound,
                        originalIndexByName.getOrDefault(compound.name(), i),
                        compoundNameByAlias.get(compound.name()),
                        result.javaCode()));
            }
            translatedCompounds.sort(Comparator.comparingInt((CompoundCode c) -> c.compound().order())
                    .thenComparingInt(CompoundCode::originalIndex));
            for (CompoundCode translated : translatedCompounds) {
                compoundVars.add(new AliasVar(translated.javaName(), translated.code()));
            }
        }

        private String resolveGlobalAlias(AliasDefinition alias) {
            String javaName = globalNameByAlias.computeIfAbsent(alias.name(), ignored -> {
                String unique = uniqueJavaName(alias.name(), usedJavaNames);
                String expr = registry.transform(alias.namespace(), alias.variableName());
                if (expr.contains("data.")) {
                    usesData = true;
                }
                aliasVars.add(new AliasVar(unique, expr));
                return unique;
            });
            varNameByTarget.putIfAbsent(new VariableKey(alias.namespace(), alias.variableName()), javaName);
            return javaName;
        }

        private String resolveDirectVariable(String namespace, String variableName) {
            var key = new VariableKey(namespace, variableName);
            String cached = varNameByTarget.get(key);
            if (cached != null) {
                return cached;
            }
            AliasDefinition globalAlias = globalAliasByTarget.get(key);
            if (globalAlias != null) {
                return resolveGlobalAlias(globalAlias);
            }
            String unique = uniqueJavaName(sanitizeIdent(variableName), usedJavaNames);
            String expr = registry.transform(namespace, variableName);
            if (expr.contains("data.")) {
                usesData = true;
            }
            aliasVars.add(new AliasVar(unique, expr));
            varNameByTarget.put(key, unique);
            return unique;
        }

        private String legacyAmplitudeCode(Variables vars) {
            String base;
            if (vars.spread() == 0f) {
                base = formatDouble(vars.gain());
            } else {
                usesLegacyRandom = true;
                String rand = vars.distribution() == Distribution.UNIFORM
                        ? "(ThreadLocalRandom.current().nextDouble() * 2.0 - 1.0)"
                        : "Math.clamp(ThreadLocalRandom.current().nextGaussian(), -4.0, 4.0)";
                base = "(" + formatDouble(vars.gain()) + " + " + rand + " * " + formatDouble(vars.spread()) + ")";
            }
            if (vars.adsGain() == 1f) {
                return base;
            }
            usesLegacyAds = true;
            return base + " * (1.0 + (" + formatDouble(vars.adsGain()) + " - 1.0) * legacyAds)";
        }
    }

    private static String generateUpdater(String pkg, String updaterClass, String cameraClass,
                                          RecoilPlan plan, List<AxisBinding> gunAxes,
                                          Map<Integer, AxisBinding> gunByChannel) {
        var shootPlan = new ShootCodePlan(plan, gunAxes);

        // Collect distinct bone pivots in execution order.
        var bonePivots = new LinkedHashMap<String, Pivot>();
        var pivotFieldById = new HashMap<String, String>();
        var usedPivotFields = new HashSet<String>();
        for (RecoilPlan.Group group : plan.groups()) {
            if (group.target() != Target.ROTATION) {
                continue;
            }
            for (RecoilPlan.WeightedPivot wp : group.pivots()) {
                Pivot pivot = wp.pivot();
                if (pivot.type() == PivotType.BONE && !bonePivots.containsKey(pivot.id())) {
                    bonePivots.put(pivot.id(), pivot);
                    String field = uniqueJavaName("pivot_" + sanitizeIdent(pivot.boneName()), usedPivotFields);
                    pivotFieldById.put(pivot.id(), field);
                }
            }
        }

        boolean sameRecoilPkg = DEFAULT_PACKAGE.equals(pkg);
        boolean hasBonePivots = !bonePivots.isEmpty();
        boolean hasRotationGroups = plan.groups().stream().anyMatch(g -> g.target() == Target.ROTATION);

        var sb = new StringBuilder(4096);
        sb.append("package ").append(pkg).append(";\n\n");

        sb.append("import com.mojang.blaze3d.vertex.PoseStack;\n");
        if (shootPlan.usesLegacyAds) {
            sb.append("import com.sheridan.gcr.Client;\n");
        }
        sb.append("import com.sheridan.gcr.client.model.modular.IGunModel;\n");
        if (hasBonePivots) {
            sb.append("import com.sheridan.gcr.client.model.modular.IModularModel;\n");
        }
        if (!sameRecoilPkg) {
            sb.append("import com.sheridan.gcr.client.recoil.IRecoilUpdater;\n");
        }
        sb.append("import com.sheridan.gcr.client.recoil.GPAF.RecoilVariableProviders;\n");
        sb.append("import com.sheridan.gcr.client.recoil.GPAF.export.ExportedAxis;\n");
        sb.append("import com.sheridan.gcr.client.recoil.GPAF.export.ExportedEvent;\n");
        sb.append("import com.sheridan.gcr.client.recoil.GPAF.export.ExportedPivotHelper;\n");
        sb.append("import com.sheridan.gcr.client.recoil.GPAF.export.ExportedRecoilData;\n");
        sb.append("import com.sheridan.gcr.items.GunItem;\n");
        sb.append("import com.sheridan.gcr.modularSys.modules.guns.IGun;\n");
        sb.append("import net.minecraft.resources.ResourceLocation;\n");
        if (shootPlan.usesMth) {
            sb.append("import net.minecraft.util.Mth;\n");
        }
        sb.append("import net.minecraft.world.entity.player.Player;\n");
        sb.append("import net.minecraft.world.item.ItemStack;\n");
        sb.append("import net.neoforged.api.distmarker.Dist;\n");
        sb.append("import net.neoforged.api.distmarker.OnlyIn;\n");
        if (hasRotationGroups) {
            sb.append("import org.joml.Quaternionf;\n");
        }
        sb.append("import org.joml.Vector2f;\n");
        if (hasBonePivots) {
            sb.append("import org.joml.Vector3f;\n");
        }
        sb.append("\n");
        sb.append("import java.io.IOException;\n");
        sb.append("import java.util.List;\n");
        sb.append("import java.util.Map;\n");
        sb.append("import java.util.concurrent.ConcurrentHashMap;\n");
        if (shootPlan.usesLegacyRandom) {
            sb.append("import java.util.concurrent.ThreadLocalRandom;\n");
        }
        sb.append("\n");

        sb.append("@OnlyIn(Dist.CLIENT)\n");
        sb.append("public class ").append(updaterClass).append(" implements IRecoilUpdater {\n");
        sb.append("    private final IRecoilUpdater previous;\n");
        sb.append("    private final ").append(cameraClass).append(" cameraHandler;\n");
        if (hasRotationGroups) {
            sb.append("    private final Quaternionf renderRotation = new Quaternionf();\n");
        }
        sb.append("    private final Vector2f cameraStep = new Vector2f();\n");
        sb.append("    private final Map<ExportedAxis, List<ExportedEvent>> events = new ConcurrentHashMap<>();\n");
        sb.append("    private volatile ExportedRecoilData data = ExportedRecoilData.EMPTY;\n");
        sb.append("    private volatile long lastShootNanos;\n\n");

        // Axis fields in execution order
        if (!gunAxes.isEmpty()) {
            sb.append("    // Axes in execution order\n");
            for (AxisBinding axis : gunAxes) {
                sb.append("    private final ExportedAxis ").append(axis.fieldName())
                        .append(" = new ExportedAxis(\"").append(escapeJava(axis.axisId())).append("\", ")
                        .append(policyCode(axis.channel().track().eventPolicy())).append(");\n");
            }
            sb.append("    private final ExportedAxis[] allAxes = {\n        ");
            for (int i = 0; i < gunAxes.size(); i++) {
                if (i > 0) {
                    sb.append(i % 8 == 0 ? ",\n        " : ", ");
                }
                sb.append(gunAxes.get(i).fieldName());
            }
            sb.append("\n    };\n\n");
        } else {
            sb.append("    private final ExportedAxis[] allAxes = {};\n\n");
        }

        // Cached bone pivots
        if (hasBonePivots) {
            sb.append("    private IGunModel pivotModel;\n");
            for (Pivot pivot : bonePivots.values()) {
                sb.append("    private Vector3f ").append(pivotFieldById.get(pivot.id())).append(";\n");
            }
            sb.append("\n");
        }

        // Constructor
        sb.append("    public ").append(updaterClass).append("(IRecoilUpdater previous, ")
                .append(cameraClass).append(" cameraHandler) {\n");
        sb.append("        this.previous = previous;\n");
        sb.append("        this.cameraHandler = cameraHandler;\n");
        sb.append("        for (ExportedAxis axis : allAxes) {\n");
        sb.append("            events.put(axis, List.of());\n");
        sb.append("        }\n");
        sb.append("    }\n\n");

        sb.append("    public IRecoilUpdater getPrevious() {\n");
        sb.append("        return previous;\n");
        sb.append("    }\n\n");

        sb.append("    public ").append(cameraClass).append(" getCameraHandler() {\n");
        sb.append("        return cameraHandler;\n");
        sb.append("    }\n\n");

        sb.append("    public ExportedRecoilData getData() {\n");
        sb.append("        return data;\n");
        sb.append("    }\n\n");

        // Runtime preset loading & switching
        sb.append("    public void loadPreset(ResourceLocation location) throws IOException {\n");
        sb.append("        applyData(ExportedRecoilData.load(location));\n");
        sb.append("    }\n\n");

        sb.append("    public void applyData(ExportedRecoilData nextData) {\n");
        sb.append("        if (nextData == null) {\n");
        sb.append("            return;\n");
        sb.append("        }\n");
        sb.append("        this.data = nextData;\n");
        sb.append("        nextData.applyGunAxes(allAxes);\n");
        sb.append("        RecoilVariableProviders.applyDataConfig(nextData.data());\n");
        sb.append("        if (cameraHandler != null) {\n");
        sb.append("            cameraHandler.applyData(nextData);\n");
        sb.append("        }\n");
        sb.append("    }\n\n");

        // onShoot
        sb.append("    @Override\n");
        sb.append("    public void onShoot(Player player) {\n");
        sb.append("        if (player == null) {\n");
        sb.append("            return;\n");
        sb.append("        }\n");
        sb.append("        ItemStack stack = player.getMainHandItem();\n");
        sb.append("        if (!(stack.getItem() instanceof GunItem item)) {\n");
        sb.append("            return;\n");
        sb.append("        }\n");
        sb.append("        IGun gun = item.getGun();\n");
        sb.append("        long now = System.nanoTime();\n");
        sb.append("        double interval = ExportedPivotHelper.shotIntervalNanos(stack, gun) * 1e-9;\n");
        sb.append("        lastShootNanos = now;\n");
        if (shootPlan.usesData) {
            sb.append("        ExportedRecoilData data = this.data;\n");
        }
        if (shootPlan.usesLegacyAds) {
            sb.append("        float legacyAds = Math.clamp(Client.getAimingProgress(), 0f, 1f);\n");
        }
        if (!shootPlan.aliasVars.isEmpty()) {
            sb.append("\n");
            for (AliasVar var : shootPlan.aliasVars) {
                sb.append("        double ").append(var.javaName()).append(" = ").append(var.transformExpr()).append(";\n");
            }
        }
        if (!shootPlan.compoundVars.isEmpty()) {
            sb.append("\n");
            for (AliasVar var : shootPlan.compoundVars) {
                sb.append("        double ").append(var.javaName()).append(" = ").append(var.transformExpr()).append(";\n");
            }
        }
        if (!shootPlan.dispatches.isEmpty()) {
            sb.append("\n");
            for (AxisDispatch d : shootPlan.dispatches) {
                String f = d.binding().fieldName();
                sb.append("        ").append(f).append(".dispatch(events, ").append(f)
                        .append(".createEvent(now, interval, ").append(d.timeScaleCode())
                        .append(", ").append(d.amplitudeCode()).append("));\n");
            }
        }
        sb.append("\n");
        sb.append("        if (cameraHandler != null) {\n");
        sb.append("            cameraHandler.onShoot(now, interval);\n");
        sb.append("        }\n");
        sb.append("    }\n\n");

        // onGunEquip
        sb.append("    @Override\n");
        sb.append("    public void onGunEquip() {\n");
        sb.append("        lastShootNanos = 0L;\n");
        sb.append("        for (ExportedAxis axis : allAxes) {\n");
        sb.append("            events.put(axis, List.of());\n");
        sb.append("        }\n");
        sb.append("        if (cameraHandler != null) {\n");
        sb.append("            cameraHandler.onGunEquip();\n");
        sb.append("        }\n");
        sb.append("    }\n\n");

        // resolvePivots
        if (hasBonePivots) {
            sb.append("    private void resolvePivots(IGunModel model) {\n");
            sb.append("        if (model == pivotModel) {\n");
            sb.append("            return;\n");
            sb.append("        }\n");
            sb.append("        pivotModel = model;\n");
            sb.append("        IModularModel modular = model instanceof IModularModel m ? m : null;\n");
            for (Pivot pivot : bonePivots.values()) {
                Vec offset = pivot.offset();
                sb.append("        ").append(pivotFieldById.get(pivot.id()))
                        .append(" = ExportedPivotHelper.resolveBone(modular, \"")
                        .append(escapeJava(pivot.boneName())).append("\", ")
                        .append(formatFloat(offset.x())).append(", ")
                        .append(formatFloat(offset.y())).append(", ")
                        .append(formatFloat(offset.z())).append(");\n");
            }
            sb.append("    }\n\n");
        }

        // applyTransformPost
        sb.append("    @Override\n");
        sb.append("    public void applyTransformPost(PoseStack poseStack, boolean aiming, float partialTicks, IGunModel model) {\n");
        List<RecoilPlan.Group> groups = plan.groups();
        if (!groups.isEmpty()) {
            sb.append("        long now = System.nanoTime();\n");
            if (hasBonePivots) {
                sb.append("        resolvePivots(model);\n");
            }
            for (int gi = 0; gi < groups.size(); gi++) {
                RecoilPlan.Group group = groups.get(gi);
                appendGroupTransform(sb, gi, group, gunByChannel, pivotFieldById, true);
            }
        }
        sb.append("    }\n\n");

        // getGunKickPitch & getGunKickYaw
        List<AxisBinding> rxAxes = gunAxes.stream().filter(a -> a.channel().axis() == Axis.RX).toList();
        List<AxisBinding> ryAxes = gunAxes.stream().filter(a -> a.channel().axis() == Axis.RY).toList();
        appendBallisticMethod(sb, "getGunKickPitch", rxAxes);
        appendBallisticMethod(sb, "getGunKickYaw", ryAxes);

        // distFromLastShoot & compatibility methods
        sb.append("    @Override\n");
        sb.append("    public float distFromLastShoot() {\n");
        sb.append("        long last = lastShootNanos;\n");
        sb.append("        return last == 0L ? 0f : (System.nanoTime() - last) * 1e-9f;\n");
        sb.append("    }\n\n");

        sb.append("    @Override\n");
        sb.append("    public void update(double timeDist) {}\n\n");

        sb.append("    @Override\n");
        sb.append("    public void applyImpulse(float impulseZ, float pitch, float yaw, float globalPitch, float globalYaw, float shakeRoll) {}\n\n");

        sb.append("    @Override\n");
        sb.append("    public float getRecoilHeat() {\n");
        sb.append("        return 0f;\n");
        sb.append("    }\n\n");

        sb.append("    @Override\n");
        sb.append("    public float getCamShakeZ() {\n");
        sb.append("        return 0f;\n");
        sb.append("    }\n\n");

        sb.append("    @Override\n");
        sb.append("    public Vector2f getCameraSpeed() {\n");
        sb.append("        return cameraStep.zero();\n");
        sb.append("    }\n");
        sb.append("}\n");

        return sb.toString();
    }

    private static void appendGroupTransform(StringBuilder sb, int groupIndex, RecoilPlan.Group group,
                                             Map<Integer, AxisBinding> byChannel,
                                             Map<String, String> pivotFieldById,
                                             boolean supportPivots) {
        @SuppressWarnings("unchecked")
        List<String>[] compExprs = new List[] { new ArrayList<String>(), new ArrayList<String>(), new ArrayList<String>() };
        for (int channelIndex : group.axisIndices()) {
            AxisBinding binding = byChannel.get(channelIndex);
            int comp = binding.channel().axis().component();
            compExprs[comp].add(binding.fieldName() + ".calc(now, events)");
        }

        String[] names = { "g" + groupIndex + "x", "g" + groupIndex + "y", "g" + groupIndex + "z" };
        boolean[] active = new boolean[3];
        sb.append("\n        // Order ").append(group.order()).append(": ").append(group.target().name()).append("\n");
        for (int c = 0; c < 3; c++) {
            if (!compExprs[c].isEmpty()) {
                active[c] = true;
                sb.append("        float ").append(names[c]).append(" = ")
                        .append(String.join(" + ", compExprs[c])).append(";\n");
            }
        }

        var cond = new ArrayList<String>();
        for (int c = 0; c < 3; c++) {
            if (active[c]) {
                cond.add(names[c] + " != 0f");
            }
        }
        if (cond.isEmpty()) {
            return;
        }
        String vx = active[0] ? names[0] : "0f";
        String vy = active[1] ? names[1] : "0f";
        String vz = active[2] ? names[2] : "0f";

        sb.append("        if (").append(String.join(" || ", cond)).append(") {\n");
        if (group.target() == Target.TRANSLATION) {
            sb.append("            poseStack.translate(").append(vx).append(", ").append(vy).append(", ").append(vz).append(");\n");
        } else if (!supportPivots || group.pivots().isEmpty()) {
            sb.append("            poseStack.mulPose(renderRotation.rotationXYZ(")
                    .append(angleArg(active[0], names[0], 1f)).append(", ")
                    .append(angleArg(active[1], names[1], 1f)).append(", ")
                    .append(angleArg(active[2], names[2], 1f)).append("));\n");
        } else {
            for (RecoilPlan.WeightedPivot wp : group.pivots()) {
                Pivot pivot = wp.pivot();
                float coeff = wp.coefficient();
                String rotCall = "poseStack.mulPose(renderRotation.rotationXYZ("
                        + angleArg(active[0], names[0], coeff) + ", "
                        + angleArg(active[1], names[1], coeff) + ", "
                        + angleArg(active[2], names[2], coeff) + "));";
                if (pivot.type() == PivotType.BONE) {
                    String pf = pivotFieldById.get(pivot.id());
                    sb.append("            if (").append(pf).append(" != null) {\n");
                    sb.append("                poseStack.translate(").append(pf).append(".x, ").append(pf).append(".y, ").append(pf).append(".z);\n");
                    sb.append("                ").append(rotCall).append("\n");
                    sb.append("                poseStack.translate(-").append(pf).append(".x, -").append(pf).append(".y, -").append(pf).append(".z);\n");
                    sb.append("            }\n");
                } else {
                    Vec off = pivot.offset();
                    boolean isOrigin = off.x() == 0f && off.y() == 0f && off.z() == 0f;
                    if (isOrigin) {
                        sb.append("            ").append(rotCall).append("\n");
                    } else {
                        sb.append("            poseStack.translate(")
                                .append(formatFloat(off.x())).append(", ")
                                .append(formatFloat(off.y())).append(", ")
                                .append(formatFloat(off.z())).append(");\n");
                        sb.append("            ").append(rotCall).append("\n");
                        sb.append("            poseStack.translate(")
                                .append(formatFloat(-off.x())).append(", ")
                                .append(formatFloat(-off.y())).append(", ")
                                .append(formatFloat(-off.z())).append(");\n");
                    }
                }
            }
        }
        sb.append("        }\n");
    }

    private static String angleArg(boolean active, String varName, float coeff) {
        if (!active) {
            return "0f";
        }
        if (coeff == 1f) {
            return "ExportedPivotHelper.radians(" + varName + ")";
        }
        return "ExportedPivotHelper.weightedRadians(" + varName + ", " + formatFloat(coeff) + ")";
    }

    private static void appendBallisticMethod(StringBuilder sb, String methodName, List<AxisBinding> axes) {
        sb.append("    @Override\n");
        sb.append("    public float ").append(methodName).append("() {\n");
        if (axes.isEmpty()) {
            sb.append("        return 0f;\n");
            sb.append("    }\n\n");
            return;
        }
        sb.append("        long now = System.nanoTime() - 16_000_000;\n");
        sb.append("        float total = 0f;\n");
        for (AxisBinding axis : axes) {
            String f = axis.fieldName();
            sb.append("        if (").append(f).append(".getBallisticGain() != 0f) {\n");
            sb.append("            total += -").append(f).append(".calc(now, events) * ").append(f).append(".getBallisticGain();\n");
            sb.append("        }\n");
        }
        sb.append("        return Float.isFinite(total) ? total : 0f;\n");
        sb.append("    }\n\n");
    }

    private static String generateCameraHandler(String pkg, String cameraClass, RecoilPlan plan,
                                                List<AxisBinding> cameraAxes,
                                                Map<Integer, AxisBinding> cameraByChannel) {
        var shootPlan = new ShootCodePlan(plan, cameraAxes);
        boolean sameRecoilPkg = DEFAULT_PACKAGE.equals(pkg);
        boolean hasCameraRotation = plan.cameraGroups().stream().anyMatch(g -> g.target() == Target.ROTATION);
        boolean hasSpeedOrTransform = !plan.cameraSpeedChannels().isEmpty() || !plan.cameraTransformChannels().isEmpty();

        var sb = new StringBuilder(3072);
        sb.append("package ").append(pkg).append(";\n\n");

        sb.append("import com.mojang.blaze3d.vertex.PoseStack;\n");
        if (shootPlan.usesLegacyAds) {
            sb.append("import com.sheridan.gcr.Client;\n");
        }
        sb.append("import com.sheridan.gcr.client.model.modular.IGunModel;\n");
        if (!sameRecoilPkg) {
            sb.append("import com.sheridan.gcr.client.recoil.IRecoilCameraHandler;\n");
        }
        sb.append("import com.sheridan.gcr.client.recoil.GPAF.export.ExportedAxis;\n");
        sb.append("import com.sheridan.gcr.client.recoil.GPAF.export.ExportedEvent;\n");
        if (hasCameraRotation) {
            sb.append("import com.sheridan.gcr.client.recoil.GPAF.export.ExportedPivotHelper;\n");
        }
        sb.append("import com.sheridan.gcr.client.recoil.GPAF.export.ExportedRecoilData;\n");
        sb.append("import com.sheridan.gcr.modularSys.modules.guns.IGun;\n");
        sb.append("import net.minecraft.client.Minecraft;\n");
        sb.append("import net.minecraft.client.player.LocalPlayer;\n");
        if (shootPlan.usesMth) {
            sb.append("import net.minecraft.util.Mth;\n");
        }
        sb.append("import net.neoforged.api.distmarker.Dist;\n");
        sb.append("import net.neoforged.api.distmarker.OnlyIn;\n");
        if (hasCameraRotation) {
            sb.append("import org.joml.Quaternionf;\n");
        }
        sb.append("import org.joml.Vector2f;\n\n");
        sb.append("import java.util.List;\n");
        sb.append("import java.util.Map;\n");
        sb.append("import java.util.concurrent.ConcurrentHashMap;\n");
        if (shootPlan.usesLegacyRandom) {
            sb.append("import java.util.concurrent.ThreadLocalRandom;\n");
        }
        sb.append("\n");

        sb.append("@OnlyIn(Dist.CLIENT)\n");
        sb.append("public class ").append(cameraClass).append(" implements IRecoilCameraHandler {\n");
        sb.append("    private final IRecoilCameraHandler previous;\n");
        sb.append("    private final Vector2f trans = new Vector2f();\n");
        sb.append("    private volatile boolean clearPending;\n");
        if (hasCameraRotation) {
            sb.append("    private final Quaternionf renderRotation = new Quaternionf();\n");
        }
        sb.append("    private final Map<ExportedAxis, List<ExportedEvent>> events = new ConcurrentHashMap<>();\n");
        sb.append("    private volatile ExportedRecoilData data = ExportedRecoilData.EMPTY;\n\n");

        if (!cameraAxes.isEmpty()) {
            sb.append("    // Camera axes in execution order\n");
            for (AxisBinding axis : cameraAxes) {
                sb.append("    private final ExportedAxis ").append(axis.fieldName())
                        .append(" = new ExportedAxis(\"").append(escapeJava(axis.axisId())).append("\", ")
                        .append(policyCode(axis.channel().track().eventPolicy())).append(");\n");
            }
            sb.append("    private final ExportedAxis[] allAxes = {\n        ");
            for (int i = 0; i < cameraAxes.size(); i++) {
                if (i > 0) {
                    sb.append(i % 8 == 0 ? ",\n        " : ", ");
                }
                sb.append(cameraAxes.get(i).fieldName());
            }
            sb.append("\n    };\n\n");
        } else {
            sb.append("    private final ExportedAxis[] allAxes = {};\n\n");
        }

        sb.append("    public ").append(cameraClass).append("(IRecoilCameraHandler previous) {\n");
        sb.append("        this.previous = previous;\n");
        sb.append("        for (ExportedAxis axis : allAxes) {\n");
        sb.append("            events.put(axis, List.of());\n");
        sb.append("        }\n");
        sb.append("    }\n\n");

        sb.append("    public IRecoilCameraHandler getPrevious() {\n");
        sb.append("        return previous;\n");
        sb.append("    }\n\n");

        sb.append("    public void applyData(ExportedRecoilData nextData) {\n");
        sb.append("        if (nextData == null) {\n");
        sb.append("            return;\n");
        sb.append("        }\n");
        sb.append("        this.data = nextData;\n");
        sb.append("        nextData.applyCameraAxes(allAxes);\n");
        sb.append("    }\n\n");

        // onShoot
        sb.append("    public void onShoot(long now, double interval) {\n");
        if (shootPlan.usesData) {
            sb.append("        ExportedRecoilData data = this.data;\n");
        }
        if (shootPlan.usesLegacyAds) {
            sb.append("        float legacyAds = Math.clamp(Client.getAimingProgress(), 0f, 1f);\n");
        }
        if (!shootPlan.aliasVars.isEmpty()) {
            for (AliasVar var : shootPlan.aliasVars) {
                sb.append("        double ").append(var.javaName()).append(" = ").append(var.transformExpr()).append(";\n");
            }
            sb.append("\n");
        }
        if (!shootPlan.compoundVars.isEmpty()) {
            for (AliasVar var : shootPlan.compoundVars) {
                sb.append("        double ").append(var.javaName()).append(" = ").append(var.transformExpr()).append(";\n");
            }
            sb.append("\n");
        }
        for (AxisDispatch d : shootPlan.dispatches) {
            String f = d.binding().fieldName();
            sb.append("        ").append(f).append(".dispatch(events, ").append(f)
                    .append(".createEvent(now, interval, ").append(d.timeScaleCode())
                    .append(", ").append(d.amplitudeCode()).append("));\n");
        }
        sb.append("    }\n\n");

        sb.append("    public void onGunEquip() {\n");
        sb.append("        for (ExportedAxis axis : allAxes) {\n");
        sb.append("            events.put(axis, List.of());\n");
        sb.append("        }\n");
        sb.append("        clearPending = true;\n");
        sb.append("    }\n\n");

        // update(deltaTicks)
        sb.append("    @Override\n");
        sb.append("    public void update(float deltaTicks) {\n");
        sb.append("        if (clearPending) {\n");
        sb.append("            clearPending = false;\n");
        sb.append("            trans.zero();\n");
        sb.append("        }\n");
        sb.append("        LocalPlayer player = Minecraft.getInstance().player;\n");
        sb.append("        if (player == null) {\n");
        sb.append("            trans.zero();\n");
        sb.append("            return;\n");
        sb.append("        }\n");
        if (hasSpeedOrTransform) {
            sb.append("        long now = System.nanoTime();\n");
            String speedX = sumCameraComponent(plan.cameraSpeedChannels(), cameraByChannel, Axis.RX);
            String speedY = sumCameraComponent(plan.cameraSpeedChannels(), cameraByChannel, Axis.RY);
            String transX = sumCameraComponent(plan.cameraTransformChannels(), cameraByChannel, Axis.RX);
            String transY = sumCameraComponent(plan.cameraTransformChannels(), cameraByChannel, Axis.RY);

            sb.append("        float speedX = ").append(speedX).append(";\n");
            sb.append("        float speedY = ").append(speedY).append(";\n");
            sb.append("        float sampledTransX = ").append(transX).append(";\n");
            sb.append("        float sampledTransY = ").append(transY).append(";\n");
            sb.append("        float deltaPitch = -speedX - (sampledTransX - trans.x);\n");
            sb.append("        float deltaYaw = -speedY - (sampledTransY - trans.y);\n");
            sb.append("        trans.set(sampledTransX, sampledTransY);\n");
            sb.append("        if (Float.isFinite(deltaPitch) && deltaPitch != 0f) {\n");
            sb.append("            player.setXRot(Math.clamp(player.getXRot() + deltaPitch, -90f, 90f));\n");
            sb.append("        }\n");
            sb.append("        if (Float.isFinite(deltaYaw) && deltaYaw != 0f) {\n");
            sb.append("            player.setYRot(player.getYRot() + deltaYaw);\n");
            sb.append("        }\n");
        }
        sb.append("    }\n\n");

        sb.append("    @Override\n");
        sb.append("    public void clear() {\n");
        sb.append("        clearPending = true;\n");
        sb.append("    }\n\n");

        // onBobbingView
        sb.append("    @Override\n");
        sb.append("    public void onBobbingView(PoseStack poseStack, float partialTicks, IGun gun) {\n");
        List<RecoilPlan.Group> cameraGroups = plan.cameraGroups();
        if (!cameraGroups.isEmpty()) {
            sb.append("        if (Minecraft.getInstance().player == null) {\n");
            sb.append("            return;\n");
            sb.append("        }\n");
            sb.append("        long now = System.nanoTime();\n");
            for (int gi = 0; gi < cameraGroups.size(); gi++) {
                appendGroupTransform(sb, gi, cameraGroups.get(gi), cameraByChannel, Map.of(), false);
            }
        }
        sb.append("    }\n\n");

        sb.append("    @Override\n");
        sb.append("    public float getUp() {\n");
        sb.append("        return 0f;\n");
        sb.append("    }\n\n");

        sb.append("    @Override\n");
        sb.append("    public void applyGunModelTransform(PoseStack poseStack, boolean aiming, float particleTicks, float recoilHeatRes, IGunModel model) {}\n");
        sb.append("}\n");

        return sb.toString();
    }

    private static String sumCameraComponent(List<Integer> channels, Map<Integer, AxisBinding> byChannel, Axis targetAxis) {
        var parts = new ArrayList<String>();
        for (int index : channels) {
            AxisBinding binding = byChannel.get(index);
            if (binding != null && binding.channel().axis() == targetAxis) {
                parts.add(binding.fieldName() + ".calc(now, events)");
            }
        }
        return parts.isEmpty() ? "0f" : String.join(" + ", parts);
    }

    private static String generateInstaller(String pkg, String installerClass,
                                            String updaterClass, String cameraClass) {
        boolean sameRecoilPkg = DEFAULT_PACKAGE.equals(pkg);
        var sb = new StringBuilder(1024);
        sb.append("package ").append(pkg).append(";\n\n");
        if (!sameRecoilPkg) {
            sb.append("import com.sheridan.gcr.client.recoil.IRecoilCameraHandler;\n");
            sb.append("import com.sheridan.gcr.client.recoil.IRecoilUpdater;\n");
            sb.append("import com.sheridan.gcr.client.recoil.RecoilCameraHandler;\n");
            sb.append("import com.sheridan.gcr.client.recoil.RecoilHandler;\n");
        }
        sb.append("import com.sheridan.gcr.client.recoil.GPAF.RecoilVariableProviders;\n");
        sb.append("import com.sheridan.gcr.client.recoil.GPAF.export.ExportedRecoilData;\n");
        sb.append("import net.minecraft.resources.ResourceLocation;\n");
        sb.append("import net.neoforged.api.distmarker.Dist;\n");
        sb.append("import net.neoforged.api.distmarker.OnlyIn;\n\n");
        sb.append("import java.io.IOException;\n\n");

        sb.append("@OnlyIn(Dist.CLIENT)\n");
        sb.append("public final class ").append(installerClass).append(" {\n");
        sb.append("    private ").append(installerClass).append("() {}\n\n");

        sb.append("    public static ").append(updaterClass).append(" install() {\n");
        sb.append("        return install((ExportedRecoilData) null);\n");
        sb.append("    }\n\n");

        sb.append("    public static ").append(updaterClass).append(" install(ResourceLocation presetLocation) throws IOException {\n");
        sb.append("        return install(ExportedRecoilData.load(presetLocation));\n");
        sb.append("    }\n\n");

        sb.append("    public static ").append(updaterClass).append(" install(ExportedRecoilData data) {\n");
        sb.append("        RecoilHandler handler = RecoilHandler.INSTANCE;\n");
        sb.append("        IRecoilUpdater currentUpdater = handler.getRecoilUpdater();\n");
        sb.append("        IRecoilUpdater previousUpdater = currentUpdater instanceof ").append(updaterClass)
                .append(" existing ? existing.getPrevious() : currentUpdater;\n\n");
        sb.append("        IRecoilCameraHandler currentCamera = RecoilCameraHandler.getInstance();\n");
        sb.append("        IRecoilCameraHandler previousCamera = currentCamera instanceof ").append(cameraClass)
                .append(" existing ? existing.getPrevious() : currentCamera;\n\n");
        sb.append("        ").append(cameraClass).append(" cameraHandler = new ").append(cameraClass).append("(previousCamera);\n");
        sb.append("        ").append(updaterClass).append(" updater = new ").append(updaterClass).append("(previousUpdater, cameraHandler);\n");
        sb.append("        if (data != null) {\n");
        sb.append("            updater.applyData(data);\n");
        sb.append("        }\n");
        sb.append("        handler.setRecoilUpdater(updater);\n");
        sb.append("        RecoilCameraHandler.setInstance(cameraHandler);\n");
        sb.append("        return updater;\n");
        sb.append("    }\n\n");

        sb.append("    public static boolean restorePrevious() {\n");
        sb.append("        RecoilHandler handler = RecoilHandler.INSTANCE;\n");
        sb.append("        boolean restored = false;\n");
        sb.append("        if (handler.getRecoilUpdater() instanceof ").append(updaterClass).append(" existing) {\n");
        sb.append("            handler.setRecoilUpdater(existing.getPrevious());\n");
        sb.append("            RecoilVariableProviders.resetDataConfig();\n");
        sb.append("            restored = true;\n");
        sb.append("        }\n");
        sb.append("        if (RecoilCameraHandler.getInstance() instanceof ").append(cameraClass).append(" existing) {\n");
        sb.append("            RecoilCameraHandler.setInstance(existing.getPrevious());\n");
        sb.append("            restored = true;\n");
        sb.append("        }\n");
        sb.append("        return restored;\n");
        sb.append("    }\n");
        sb.append("}\n");

        return sb.toString();
    }

    private static String sanitizeIdent(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "c";
        }
        var out = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if ((ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || ch == '_'
                    || (i > 0 && ch >= '0' && ch <= '9')) {
                out.append(ch);
            } else if (i == 0 && ch >= '0' && ch <= '9') {
                out.append('_').append(ch);
            } else {
                out.append('_');
            }
        }
        return out.isEmpty() ? "c" : out.toString();
    }

    private static String uniqueJavaName(String base, Set<String> used) {
        String candidate = JAVA_KEYWORDS.contains(base) || used.contains(base) ? "v_" + base : base;
        if (used.add(candidate)) {
            return candidate;
        }
        for (int i = 2; ; i++) {
            String next = candidate + "_" + i;
            if (used.add(next)) {
                return next;
            }
        }
    }

    private static String escapeJava(String text) {
        return text.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String formatFloat(float value) {
        if (value == 0f) {
            return "0f";
        }
        return value + "f";
    }

    private static String formatDouble(double value) {
        if (value == 0d) {
            return "0.0";
        }
        return Double.toString(value);
    }
}
