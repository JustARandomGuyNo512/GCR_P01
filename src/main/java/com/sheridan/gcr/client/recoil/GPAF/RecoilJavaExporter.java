package com.sheridan.gcr.client.recoil.GPAF;

import com.sheridan.gcr.client.recoil.GPAF.alias.AliasDefinition;
import com.sheridan.gcr.client.recoil.GPAF.alias.AliasResolver;
import com.sheridan.gcr.client.recoil.GPAF.expression.ExpressionJavaExporter;
import com.sheridan.gcr.client.recoil.GPAF.variables.InlineVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.ParamVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableDefinition;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableRegistry;
import net.minecraft.FileUtil;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.*;
import static com.sheridan.gcr.client.recoil.GPAF.RecoilText.text;

/**
 * Exports a finalized GPAF project into two static, pre-sorted Java source classes:
 * {@code <Prefix>RecoilUpdater.java} and {@code <Prefix>RecoilCameraHandler.java}.
 * Uses Minecraft's native {@link FileUtil} and standard file IO only (no runtime compilation or ClassLoader API).
 */
@OnlyIn(Dist.CLIENT)
final class RecoilJavaExporter {
    private static final String EXPORT_DIR = "gpaf_export";
    private static final String TARGET_PACKAGE = "com.sheridan.gcr.client.recoil.exported";
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z")
            .withZone(ZoneId.systemDefault());

    private RecoilJavaExporter() {}

    record ExportResult(Path directory, Path updaterFile, Path cameraFile, String updaterClass, String cameraClass) {}

    private record ChannelSpec(int index, String fieldPrefix, String setterPrefix, String curveId, Axis axis,
                               AxisCurve track, String amplitudeJava, String timeScaleJava,
                               CameraTarget cameraTarget) {}

    private record GroupSpec(int order, Target target, List<ResolvedPivotWeight> pivots, List<ChannelSpec> channels) {}

    private record ResolvedPivotWeight(Pivot pivot, String pivotIdent, float coefficient) {}

    private record ProgVar(String localName, String javaExpr) {}

    static ExportResult export(String projectName, RecoilPlanFiles.Project project) throws IOException {
        RecoilDefinition definition = project.plan().definition();
        if (!definition.finalized()) {
            throw new IOException(text("Finalize the project before exporting Java classes.", "请先定稿方案后再导出 Java 实现。"));
        }
        ProjectVariables variables = project.variables();
        VariableRegistry registry = variables.registry();

        String classPrefix = toClassPrefix(projectName);
        String updaterClass = classPrefix + "RecoilUpdater";
        String cameraClass = classPrefix + "RecoilCameraHandler";
        String timestamp = TIMESTAMP.format(Instant.now());

        String updaterSource = generateUpdater(projectName, updaterClass, cameraClass, definition, variables, registry, timestamp);
        String cameraSource = generateCameraHandler(projectName, cameraClass, definition, variables, registry, timestamp);

        Path exportDir = FMLPaths.GAMEDIR.get().resolve(EXPORT_DIR).resolve(projectName);
        FileUtil.createDirectoriesSafe(exportDir);

        Path updaterFile = exportDir.resolve(updaterClass + ".java");
        Path cameraFile = exportDir.resolve(cameraClass + ".java");
        Files.writeString(updaterFile, updaterSource, StandardCharsets.UTF_8);
        Files.writeString(cameraFile, cameraSource, StandardCharsets.UTF_8);
        return new ExportResult(exportDir, updaterFile, cameraFile, updaterClass, cameraClass);
    }

    private static String generateUpdater(String projectName, String className, String cameraClassName,
                                          RecoilDefinition definition, ProjectVariables variables,
                                          VariableRegistry registry, String timestamp) {
        var pivotLookup = new LinkedHashMap<String, Pivot>();
        pivotLookup.put(ORIGIN.id(), ORIGIN);
        for (Pivot pivot : definition.pivots()) {
            pivotLookup.put(pivot.id(), pivot);
        }

        var usedPivots = new LinkedHashMap<String, String>();
        var usedProgVars = new LinkedHashMap<String, ProgVar>();
        var channels = new ArrayList<ChannelSpec>();
        var byOrder = new TreeMap<Integer, List<GroupSpec>>();
        var usedSetterNames = new HashSet<String>();

        for (Curve curve : definition.curves()) {
            var aliases = new AliasResolver(registry, curve.aliases(), definition.globalAliases());
            for (Axis axis : Axis.values()) {
                AxisCurve track = curve.axis(axis);
                if (!track.enabled()) {
                    continue;
                }
                int idx = channels.size();
                String fieldPrefix = "c" + idx + "_" + sanitizeField(curve.id()) + "_" + axis.id();
                String setterPrefix = uniqueSetterPrefix(curve.id(), axis, usedSetterNames);
                String ampJava = compileExpressionOrNull(track.coefficients().amplitude(), aliases, registry, variables, usedProgVars);
                String timeJava = compileExpressionOrNull(
                        Objects.requireNonNullElse(track.coefficients().timeScale(), "1"),
                        aliases, registry, variables, usedProgVars);

                var spec = new ChannelSpec(idx, fieldPrefix, setterPrefix, curve.id(), axis, track, ampJava, timeJava, null);
                channels.add(spec);

                List<ResolvedPivotWeight> weights = new ArrayList<>();
                if (axis.target() == Target.ROTATION) {
                    for (PivotWeight w : track.pivotWeights()) {
                        if (w.coefficient() == 0f) {
                            continue;
                        }
                        Pivot pivot = pivotLookup.get(w.pivotId());
                        if (pivot == null) {
                            throw new IllegalArgumentException("Unknown pivot: " + w.pivotId());
                        }
                        String pIdent = usedPivots.computeIfAbsent(pivot.id(),
                                id -> "pv" + usedPivots.size() + "_" + sanitizeField(id));
                        weights.add(new ResolvedPivotWeight(pivot, pIdent, w.coefficient()));
                    }
                }
                List<GroupSpec> groups = byOrder.computeIfAbsent(track.order(), k -> new ArrayList<>());
                if (groups.isEmpty() || groups.getLast().target() != axis.target()
                        || !samePivots(groups.getLast().pivots(), weights)) {
                    groups.add(new GroupSpec(track.order(), axis.target(), List.copyOf(weights), new ArrayList<>()));
                }
                groups.getLast().channels().add(spec);
            }
        }
        List<GroupSpec> orderedGroups = byOrder.values().stream().flatMap(List::stream).toList();
        boolean hasBonePivots = usedPivots.keySet().stream().anyMatch(id -> pivotLookup.get(id).type() == PivotType.BONE);
        boolean hasQueue = channels.stream().anyMatch(c -> c.track().eventPolicy() == EventPolicy.QUEUE);
        boolean hasSingle = channels.stream().anyMatch(c -> c.track().eventPolicy() == EventPolicy.SINGLE);
        boolean hasLegacyAmp = channels.stream().anyMatch(c -> c.amplitudeJava() == null);
        List<ChannelSpec> kickPitchChannels = channels.stream().filter(c -> c.axis() == Axis.RX).toList();
        List<ChannelSpec> kickYawChannels = channels.stream().filter(c -> c.axis() == Axis.RY).toList();

        var sb = new StringBuilder(8192);
        appendHeader(sb, projectName, definition, timestamp, "IRecoilUpdater (Gun Recoil)",
                channels.size(), orderedGroups.size());
        sb.append("package ").append(TARGET_PACKAGE).append(";\n\n");
        sb.append("import com.mojang.blaze3d.vertex.PoseStack;\n");
        sb.append("import com.sheridan.gcr.Client;\n");
        sb.append("import com.sheridan.gcr.client.DrawHolsterHandler;\n");
        if (hasBonePivots) {
            sb.append("import com.sheridan.gcr.client.model.Bone;\n");
        }
        sb.append("import com.sheridan.gcr.client.model.modular.IGunModel;\n");
        if (hasBonePivots) {
            sb.append("import com.sheridan.gcr.client.model.modular.IModularModel;\n");
        }
        sb.append("import com.sheridan.gcr.client.recoil.IRecoilUpdater;\n");
        sb.append("import com.sheridan.gcr.client.recoil.GPAF.RecoilVariableProviders;\n");
        sb.append("import com.sheridan.gcr.items.GunItem;\n");
        sb.append("import com.sheridan.gcr.modularSys.fire.IFireMode;\n");
        sb.append("import com.sheridan.gcr.modularSys.modules.guns.IGun;\n");
        sb.append("import net.minecraft.client.Minecraft;\n");
        sb.append("import net.minecraft.world.entity.player.Player;\n");
        sb.append("import net.minecraft.world.item.ItemStack;\n");
        sb.append("import net.neoforged.api.distmarker.Dist;\n");
        sb.append("import net.neoforged.api.distmarker.OnlyIn;\n");
        if (hasBonePivots) {
            sb.append("import org.joml.Matrix4f;\n");
        }
        sb.append("import org.joml.Quaternionf;\n");
        sb.append("import org.joml.Vector2f;\n");
        if (hasLegacyAmp) {
            sb.append("import java.util.concurrent.ThreadLocalRandom;\n");
        }
        sb.append("\n");

        sb.append("@OnlyIn(Dist.CLIENT)\n");
        sb.append("public final class ").append(className)
                .append(" implements IRecoilUpdater, RecoilVariableProviders.ShotDataProvider {\n");
        sb.append("    public static final int INTERP_DEFAULT = -1;\n");
        sb.append("    public static final int INTERP_LINEAR = 0;\n");
        sb.append("    public static final int INTERP_SMOOTH = 1;\n");
        sb.append("    public static final int INTERP_S_CURVE = 2;\n");
        sb.append("    public static final int INTERP_BEZIER = 3;\n");
        sb.append("    public static final int TIME_NATIVE = 0;\n");
        sb.append("    public static final int TIME_SHOT_INTERVAL = 1;\n");
        if (hasQueue) {
            sb.append("    private static final int MAX_QUEUE_EVENTS = 64;\n");
        }
        sb.append("\n");

        // Model-space pivot constants & cached bone-space pivot floats.
        for (var entry : usedPivots.entrySet()) {
            Pivot p = pivotLookup.get(entry.getKey());
            String id = entry.getValue();
            if (p.type() == PivotType.MODEL) {
                sb.append("    private static final float ").append(id).append("_x = ").append(flt(p.offset().x())).append(";\n");
                sb.append("    private static final float ").append(id).append("_y = ").append(flt(p.offset().y())).append(";\n");
                sb.append("    private static final float ").append(id).append("_z = ").append(flt(p.offset().z())).append(";\n");
            } else {
                sb.append("    private float ").append(id).append("_x;\n");
                sb.append("    private float ").append(id).append("_y;\n");
                sb.append("    private float ").append(id).append("_z;\n");
                sb.append("    private boolean ").append(id).append("_valid;\n");
            }
        }
        if (hasBonePivots) {
            sb.append("    private IGunModel cachedPivotModel;\n");
            sb.append("    private final Matrix4f pivotScratch = new Matrix4f();\n");
        }
        sb.append("    private final Quaternionf renderRotation = new Quaternionf();\n");
        sb.append("    private final Vector2f cameraStep = new Vector2f();\n");
        sb.append("    private volatile ").append(cameraClassName).append(" cameraHandler;\n");
        sb.append("    private volatile ShotSnapshot latest;\n\n");

        // Runtime-configurable variable fields (CONST, PARAM, Data).
        appendVariableFields(sb, variables, true);

        // Runtime-configurable curve node/lerp/timing/decay/ballisticGain fields.
        appendChannelFields(sb, channels, true);

        // ShotSnapshot inner class with flat primitive storage per channel.
        appendSnapshotClass(sb, channels, true);

        // Camera handler link.
        sb.append("    public void setCameraHandler(").append(cameraClassName).append(" cameraHandler) {\n");
        sb.append("        this.cameraHandler = cameraHandler;\n");
        sb.append("    }\n\n");
        sb.append("    public ").append(cameraClassName).append(" getCameraHandler() {\n");
        sb.append("        return this.cameraHandler;\n");
        sb.append("    }\n\n");

        // ShotDataProvider implementation.
        sb.append("    @Override public double dataX1Hz() { return this.data_X1HZ; }\n");
        sb.append("    @Override public double dataY1Hz() { return this.data_Y1HZ; }\n");
        sb.append("    @Override public double dataX2Hz() { return this.data_X2HZ; }\n");
        sb.append("    @Override public double dataY2Hz() { return this.data_Y2HZ; }\n");
        sb.append("    @Override public double dataRandHeatInc() { return this.data_randHeatInc; }\n");
        sb.append("    @Override public double dataRandHeatDec() { return this.data_randHeatDec; }\n\n");
        sb.append("    @Override\n");
        sb.append("    public void clearExportedShots() {\n");
        sb.append("        this.latest = null;\n");
        sb.append("        ").append(cameraClassName).append(" cam = this.cameraHandler;\n");
        sb.append("        if (cam != null) {\n");
        sb.append("            cam.clearShots();\n");
        sb.append("        }\n");
        sb.append("    }\n\n");

        // Variable setters & getters.
        appendVariableAccessors(sb, variables, true);

        // Per-channel runtime curve setters.
        appendChannelSetters(sb, channels, true);

        // onShoot: Segment 1 (variables) -> Segment 2 (hardcoded coefficient expressions) -> publish snapshot.
        sb.append("    @Override\n");
        sb.append("    public void onShoot(Player player) {\n");
        sb.append("        ItemStack stack = player.getMainHandItem();\n");
        sb.append("        if (!(stack.getItem() instanceof GunItem item)) {\n");
        sb.append("            return;\n");
        sb.append("        }\n");
        sb.append("        IGun gun = item.getGun();\n");
        sb.append("        long now = System.nanoTime();\n");
        sb.append("        IFireMode<?> mode = gun.getFireMode(stack);\n");
        sb.append("        int baseRpm = gun.getRpm(stack);\n");
        sb.append("        long intervalNanos = IFireMode.rpmToIntervalNanos(mode == null ? baseRpm : mode.modifyRpm(baseRpm));\n");
        sb.append("        if (intervalNanos <= 0L) {\n");
        sb.append("            intervalNanos = Client.WEAPON_STATUS.getFireIntervalNanos();\n");
        sb.append("        }\n");
        sb.append("        double intervalSec = intervalNanos * 1e-9;\n");
        sb.append("        float ads = Math.clamp(Client.getAimingProgress(), 0f, 1f);\n");
        sb.append("        ShotSnapshot prev = this.latest;\n");
        sb.append("        boolean keepPrev = prev != null && prev.matches(player, stack);\n");
        sb.append("        ShotSnapshot next = new ShotSnapshot(player, stack, gun.getIdentityID(stack), now);\n");
        if (!usedProgVars.isEmpty()) {
            sb.append("        // Stage 1: Sample referenced runtime variables once for this shot.\n");
            for (ProgVar pv : usedProgVars.values()) {
                sb.append("        final double ").append(pv.localName()).append(" = ").append(pv.javaExpr()).append(";\n");
            }
        }
        if (hasLegacyAmp) {
            sb.append("        ThreadLocalRandom rng = ThreadLocalRandom.current();\n");
        }
        if (!channels.isEmpty()) {
            sb.append("        // Stage 2: Evaluate hardcoded coefficient expressions and schedule channel events.\n");
            for (ChannelSpec ch : channels) {
                appendOnShootChannel(sb, ch);
            }
        }
        sb.append("        this.latest = next;\n");
        sb.append("        ").append(cameraClassName).append(" cam = this.cameraHandler;\n");
        sb.append("        if (cam != null) {\n");
        sb.append("            cam.onShoot(player, stack, gun, now, intervalSec, ads);\n");
        sb.append("        }\n");
        sb.append("    }\n\n");

        // Procedural hardcoded bone pivot updater.
        if (hasBonePivots) {
            sb.append("    private void updateBonePivots(IGunModel model) {\n");
            sb.append("        this.cachedPivotModel = model;\n");
            sb.append("        IModularModel modular = model instanceof IModularModel m ? m : null;\n");
            for (var entry : usedPivots.entrySet()) {
                Pivot p = pivotLookup.get(entry.getKey());
                if (p.type() != PivotType.BONE) {
                    continue;
                }
                String id = entry.getValue();
                sb.append("        {\n");
                sb.append("            Bone bone = modular == null ? null : modular.getBone(\"").append(escapeJava(p.boneName())).append("\");\n");
                sb.append("            if (bone != null && bone.initialPose != null) {\n");
                sb.append("                this.pivotScratch.identity();\n");
                sb.append("                accumulateBindPose(bone, this.pivotScratch);\n");
                sb.append("                this.").append(id).append("_x = this.pivotScratch.m30() + ").append(flt(p.offset().x())).append(";\n");
                sb.append("                this.").append(id).append("_y = this.pivotScratch.m31() + ").append(flt(p.offset().y())).append(";\n");
                sb.append("                this.").append(id).append("_z = this.pivotScratch.m32() + ").append(flt(p.offset().z())).append(";\n");
                sb.append("                this.").append(id).append("_valid = true;\n");
                sb.append("            } else {\n");
                sb.append("                this.").append(id).append("_valid = false;\n");
                sb.append("            }\n");
                sb.append("        }\n");
            }
            sb.append("    }\n\n");
            sb.append("    private static void accumulateBindPose(Bone bone, Matrix4f transform) {\n");
            sb.append("        if (bone.parent != null) {\n");
            sb.append("            accumulateBindPose(bone.parent, transform);\n");
            sb.append("        }\n");
            sb.append("        if (bone.initialPose != null) {\n");
            sb.append("            transform.translate(bone.initialPose.x, bone.initialPose.y, bone.initialPose.z)\n");
            sb.append("                    .rotateZYX(bone.initialPose.zRot, bone.initialPose.yRot, bone.initialPose.xRot);\n");
            sb.append("        }\n");
            sb.append("    }\n\n");
        }

        // applyTransformPost: fixed stages — bone pivots -> curve evaluation -> pre-sorted transform groups.
        sb.append("    @Override\n");
        sb.append("    public void applyTransformPost(PoseStack poseStack, boolean aiming, float partialTicks, IGunModel model) {\n");
        sb.append("        ShotSnapshot snapshot = this.latest;\n");
        sb.append("        Player player = Minecraft.getInstance().player;\n");
        sb.append("        if (snapshot == null || player == null) {\n");
        sb.append("            return;\n");
        sb.append("        }\n");
        sb.append("        DrawHolsterHandler draw = DrawHolsterHandler.get();\n");
        sb.append("        ItemStack rendered = draw.isBusy() ? draw.getRenderLockedStack() : player.getMainHandItem();\n");
        sb.append("        if (!snapshot.matches(player, rendered)) {\n");
        sb.append("            return;\n");
        sb.append("        }\n");
        if (hasBonePivots) {
            sb.append("        // Stage 1: Resolve cached bone pivots when model changes.\n");
            sb.append("        if (model != this.cachedPivotModel) {\n");
            sb.append("            updateBonePivots(model);\n");
            sb.append("        }\n");
        }
        if (!channels.isEmpty()) {
            sb.append("        long now = System.nanoTime();\n");
            sb.append("        // Stage 2: Sample curve values multiplied by per-shot coefficient gain and decay.\n");
            for (ChannelSpec ch : channels) {
                appendSampleCall(sb, ch, "        ");
            }
            sb.append("        // Stage 3: Apply pre-sorted transform groups directly (zero runtime sorting).\n");
            int groupIdx = 0;
            for (GroupSpec group : orderedGroups) {
                sb.append("        // Group ").append(groupIdx++).append(" (order=").append(group.order())
                        .append(", ").append(group.target()).append(")\n");
                sb.append("        {\n");
                appendGroupAxisSum(sb, group, 0, "gx");
                appendGroupAxisSum(sb, group, 1, "gy");
                appendGroupAxisSum(sb, group, 2, "gz");
                sb.append("            if (gx != 0f || gy != 0f || gz != 0f) {\n");
                if (group.target() == Target.TRANSLATION) {
                    sb.append("                poseStack.translate(gx, gy, gz);\n");
                } else {
                    for (ResolvedPivotWeight w : group.pivots()) {
                        Pivot p = w.pivot();
                        String id = w.pivotIdent();
                        String coeff = flt(w.coefficient());
                        if (p.type() == PivotType.MODEL && p.offset().equals(Vec.ZERO)) {
                            sb.append("                poseStack.mulPose(this.renderRotation.rotationXYZ(\n");
                            sb.append("                        weightedRadians(gx, ").append(coeff).append("),\n");
                            sb.append("                        weightedRadians(gy, ").append(coeff).append("),\n");
                            sb.append("                        weightedRadians(gz, ").append(coeff).append(")));\n");
                        } else if (p.type() == PivotType.MODEL) {
                            sb.append("                poseStack.translate(").append(id).append("_x, ").append(id).append("_y, ").append(id).append("_z);\n");
                            sb.append("                poseStack.mulPose(this.renderRotation.rotationXYZ(\n");
                            sb.append("                        weightedRadians(gx, ").append(coeff).append("),\n");
                            sb.append("                        weightedRadians(gy, ").append(coeff).append("),\n");
                            sb.append("                        weightedRadians(gz, ").append(coeff).append(")));\n");
                            sb.append("                poseStack.translate(-").append(id).append("_x, -").append(id).append("_y, -").append(id).append("_z);\n");
                        } else {
                            sb.append("                if (this.").append(id).append("_valid) {\n");
                            sb.append("                    poseStack.translate(this.").append(id).append("_x, this.").append(id).append("_y, this.").append(id).append("_z);\n");
                            sb.append("                    poseStack.mulPose(this.renderRotation.rotationXYZ(\n");
                            sb.append("                            weightedRadians(gx, ").append(coeff).append("),\n");
                            sb.append("                            weightedRadians(gy, ").append(coeff).append("),\n");
                            sb.append("                            weightedRadians(gz, ").append(coeff).append(")));\n");
                            sb.append("                    poseStack.translate(-this.").append(id).append("_x, -this.").append(id).append("_y, -this.").append(id).append("_z);\n");
                            sb.append("                }\n");
                        }
                    }
                }
                sb.append("            }\n");
                sb.append("        }\n");
            }
        }
        sb.append("    }\n\n");

        // Ballistic kick pitch / yaw.
        sb.append("    @Override\n");
        sb.append("    public float getGunKickPitch() {\n");
        if (kickPitchChannels.isEmpty()) {
            sb.append("        return 0f;\n");
        } else {
            sb.append("        ShotSnapshot snapshot = activeSnapshot();\n");
            sb.append("        if (snapshot == null) {\n");
            sb.append("            return 0f;\n");
            sb.append("        }\n");
            sb.append("        long now = System.nanoTime();\n");
            sb.append("        float total = 0f;\n");
            for (ChannelSpec ch : kickPitchChannels) {
                appendSampleCall(sb, ch, "        ");
                sb.append("        total = addFinite(total, -v_").append(ch.fieldPrefix()).append(" * this.").append(ch.fieldPrefix()).append("_ballisticGain);\n");
            }
            sb.append("        return total;\n");
        }
        sb.append("    }\n\n");

        sb.append("    @Override\n");
        sb.append("    public float getGunKickYaw() {\n");
        if (kickYawChannels.isEmpty()) {
            sb.append("        return 0f;\n");
        } else {
            sb.append("        ShotSnapshot snapshot = activeSnapshot();\n");
            sb.append("        if (snapshot == null) {\n");
            sb.append("            return 0f;\n");
            sb.append("        }\n");
            sb.append("        long now = System.nanoTime();\n");
            sb.append("        float total = 0f;\n");
            for (ChannelSpec ch : kickYawChannels) {
                appendSampleCall(sb, ch, "        ");
                sb.append("        total = addFinite(total, -v_").append(ch.fieldPrefix()).append(" * this.").append(ch.fieldPrefix()).append("_ballisticGain);\n");
            }
            sb.append("        return total;\n");
        }
        sb.append("    }\n\n");

        if (!kickPitchChannels.isEmpty() || !kickYawChannels.isEmpty()) {
            sb.append("    private ShotSnapshot activeSnapshot() {\n");
            sb.append("        ShotSnapshot snapshot = this.latest;\n");
            sb.append("        Player player = Minecraft.getInstance().player;\n");
            sb.append("        return player != null && snapshot != null && snapshot.matches(player, player.getMainHandItem()) ? snapshot : null;\n");
            sb.append("    }\n\n");
        }

        sb.append("    @Override\n");
        sb.append("    public float distFromLastShoot() {\n");
        sb.append("        ShotSnapshot snapshot = this.latest;\n");
        sb.append("        return snapshot == null ? 0f : (System.nanoTime() - snapshot.time) * 1e-9f;\n");
        sb.append("    }\n\n");

        sb.append("    @Override public void update(double timeDist) {}\n");
        sb.append("    @Override public void applyImpulse(float impulseZ, float pitch, float yaw, float globalPitch, float globalYaw, float roll) {}\n");
        sb.append("    @Override public float getRecoilHeat() { return (float) RecoilVariableProviders.recoilRandHeat(); }\n");
        sb.append("    @Override public float getCamShakeZ() { return 0f; }\n");
        sb.append("    @Override public Vector2f getCameraSpeed() { return this.cameraStep.zero(); }\n\n");

        appendCommonMathHelpers(sb, hasSingle, hasQueue, true);
        sb.append("}\n");
        return sb.toString();
    }

    private static String generateCameraHandler(String projectName, String className,
                                                RecoilDefinition definition, ProjectVariables variables,
                                                VariableRegistry registry, String timestamp) {
        var usedProgVars = new LinkedHashMap<String, ProgVar>();
        var channels = new ArrayList<ChannelSpec>();
        var speedChannels = new ArrayList<ChannelSpec>();
        var transformChannels = new ArrayList<ChannelSpec>();
        var byOrder = new TreeMap<Integer, List<GroupSpec>>();
        var usedSetterNames = new HashSet<String>();

        for (Curve curve : definition.cameraCurves()) {
            CameraTarget target = curve.cameraTarget() == null ? CameraTarget.VIEW_SPEED : curve.cameraTarget();
            var aliases = new AliasResolver(registry, curve.aliases(), definition.globalAliases());
            for (Axis axis : Axis.values()) {
                if (!target.allows(axis)) {
                    continue;
                }
                AxisCurve track = curve.axis(axis);
                if (!track.enabled()) {
                    continue;
                }
                int idx = channels.size();
                String fieldPrefix = "c" + idx + "_" + sanitizeField(curve.id()) + "_" + axis.id();
                String setterPrefix = uniqueSetterPrefix(curve.id(), axis, usedSetterNames);
                String ampJava = compileExpressionOrNull(track.coefficients().amplitude(), aliases, registry, variables, usedProgVars);
                String timeJava = compileExpressionOrNull(
                        Objects.requireNonNullElse(track.coefficients().timeScale(), "1"),
                        aliases, registry, variables, usedProgVars);
                var spec = new ChannelSpec(idx, fieldPrefix, setterPrefix, curve.id(), axis, track, ampJava, timeJava, target);
                channels.add(spec);
                switch (target) {
                    case VIEW_SPEED -> speedChannels.add(spec);
                    case VIEW_TRANSFORM -> transformChannels.add(spec);
                    case CAMERA_TRANSFORM -> {
                        List<GroupSpec> groups = byOrder.computeIfAbsent(track.order(), k -> new ArrayList<>());
                        if (groups.isEmpty() || groups.getLast().target() != axis.target()) {
                            groups.add(new GroupSpec(track.order(), axis.target(), List.of(), new ArrayList<>()));
                        }
                        groups.getLast().channels().add(spec);
                    }
                }
            }
        }
        List<GroupSpec> orderedGroups = byOrder.values().stream().flatMap(List::stream).toList();
        boolean hasQueue = channels.stream().anyMatch(c -> c.track().eventPolicy() == EventPolicy.QUEUE);
        boolean hasSingle = channels.stream().anyMatch(c -> c.track().eventPolicy() == EventPolicy.SINGLE);
        boolean hasLegacyAmp = channels.stream().anyMatch(c -> c.amplitudeJava() == null);

        var sb = new StringBuilder(6144);
        appendHeader(sb, projectName, definition, timestamp, "IRecoilCameraHandler (Camera Recoil)",
                channels.size(), orderedGroups.size());
        sb.append("package ").append(TARGET_PACKAGE).append(";\n\n");
        sb.append("import com.mojang.blaze3d.vertex.PoseStack;\n");
        sb.append("import com.sheridan.gcr.client.DrawHolsterHandler;\n");
        sb.append("import com.sheridan.gcr.client.model.modular.IGunModel;\n");
        sb.append("import com.sheridan.gcr.client.recoil.IRecoilCameraHandler;\n");
        sb.append("import com.sheridan.gcr.items.GunItem;\n");
        sb.append("import com.sheridan.gcr.modularSys.modules.guns.IGun;\n");
        sb.append("import net.minecraft.client.Minecraft;\n");
        sb.append("import net.minecraft.client.player.LocalPlayer;\n");
        sb.append("import net.minecraft.world.entity.player.Player;\n");
        sb.append("import net.minecraft.world.item.ItemStack;\n");
        sb.append("import net.neoforged.api.distmarker.Dist;\n");
        sb.append("import net.neoforged.api.distmarker.OnlyIn;\n");
        sb.append("import org.joml.Quaternionf;\n");
        sb.append("import org.joml.Vector2f;\n");
        if (hasLegacyAmp) {
            sb.append("import java.util.concurrent.ThreadLocalRandom;\n");
        }
        sb.append("\n");

        sb.append("@OnlyIn(Dist.CLIENT)\n");
        sb.append("public final class ").append(className).append(" implements IRecoilCameraHandler {\n");
        sb.append("    public static final int INTERP_DEFAULT = -1;\n");
        sb.append("    public static final int INTERP_LINEAR = 0;\n");
        sb.append("    public static final int INTERP_SMOOTH = 1;\n");
        sb.append("    public static final int INTERP_S_CURVE = 2;\n");
        sb.append("    public static final int INTERP_BEZIER = 3;\n");
        sb.append("    public static final int TIME_NATIVE = 0;\n");
        sb.append("    public static final int TIME_SHOT_INTERVAL = 1;\n");
        if (hasQueue) {
            sb.append("    private static final int MAX_QUEUE_EVENTS = 64;\n");
        }
        sb.append("\n");

        sb.append("    private final Vector2f speed = new Vector2f();\n");
        sb.append("    private final Vector2f trans = new Vector2f();\n");
        sb.append("    private volatile boolean clearPending;\n");
        sb.append("    private final Quaternionf renderRotation = new Quaternionf();\n");
        sb.append("    private volatile ShotSnapshot latest;\n\n");

        appendVariableFields(sb, variables, false);
        appendChannelFields(sb, channels, false);
        appendSnapshotClass(sb, channels, false);
        appendVariableAccessors(sb, variables, false);
        appendChannelSetters(sb, channels, false);

        sb.append("    public void onShoot(Player player, ItemStack stack, IGun gun, long now, double intervalSec, float ads) {\n");
        if (channels.isEmpty()) {
            sb.append("        // No enabled camera curves in this finalized plan.\n");
            sb.append("    }\n\n");
        } else {
            sb.append("        ShotSnapshot prev = this.latest;\n");
            sb.append("        boolean keepPrev = prev != null && prev.matches(player, stack);\n");
            sb.append("        ShotSnapshot next = new ShotSnapshot(player, stack, gun.getIdentityID(stack), now);\n");
            if (!usedProgVars.isEmpty()) {
                sb.append("        // Stage 1: Sample referenced runtime variables once for this shot.\n");
                for (ProgVar pv : usedProgVars.values()) {
                    sb.append("        final double ").append(pv.localName()).append(" = ").append(pv.javaExpr()).append(";\n");
                }
            }
            if (hasLegacyAmp) {
                sb.append("        ThreadLocalRandom rng = ThreadLocalRandom.current();\n");
            }
            sb.append("        // Stage 2: Evaluate hardcoded coefficient expressions and schedule camera channel events.\n");
            for (ChannelSpec ch : channels) {
                appendOnShootChannel(sb, ch);
            }
            sb.append("        this.latest = next;\n");
            sb.append("    }\n\n");
        }

        sb.append("    public void clearShots() {\n");
        sb.append("        this.latest = null;\n");
        sb.append("    }\n\n");

        // update (100 Hz weapon thread): VIEW_SPEED + non-accumulating VIEW_TRANSFORM.
        sb.append("    @Override\n");
        sb.append("    public void update(float deltaTicks) {\n");
        sb.append("        if (this.clearPending) {\n");
        sb.append("            this.clearPending = false;\n");
        sb.append("            this.speed.zero();\n");
        sb.append("            this.trans.zero();\n");
        sb.append("        }\n");
        sb.append("        LocalPlayer player = Minecraft.getInstance().player;\n");
        sb.append("        if (player == null) {\n");
        sb.append("            this.speed.zero();\n");
        sb.append("            this.trans.zero();\n");
        sb.append("            return;\n");
        sb.append("        }\n");
        if (speedChannels.isEmpty() && transformChannels.isEmpty()) {
            sb.append("    }\n\n");
        } else {
            sb.append("        ShotSnapshot snapshot = this.latest;\n");
            sb.append("        if (snapshot == null || !snapshot.matches(player, player.getMainHandItem())) {\n");
            sb.append("            if (this.trans.x != 0f || this.trans.y != 0f) {\n");
            sb.append("                applyViewDelta(player, this.trans.x, this.trans.y);\n");
            sb.append("                this.trans.zero();\n");
            sb.append("            }\n");
            sb.append("            this.speed.zero();\n");
            sb.append("            return;\n");
            sb.append("        }\n");
            sb.append("        long now = System.nanoTime();\n");
            sb.append("        float speedX = 0f, speedY = 0f;\n");
            sb.append("        float sampledTransX = 0f, sampledTransY = 0f;\n");
            for (ChannelSpec ch : speedChannels) {
                appendSampleCall(sb, ch, "        ");
                if (ch.axis() == Axis.RX) {
                    sb.append("        speedX = addFinite(speedX, v_").append(ch.fieldPrefix()).append(");\n");
                } else if (ch.axis() == Axis.RY) {
                    sb.append("        speedY = addFinite(speedY, v_").append(ch.fieldPrefix()).append(");\n");
                }
            }
            for (ChannelSpec ch : transformChannels) {
                appendSampleCall(sb, ch, "        ");
                if (ch.axis() == Axis.RX) {
                    sb.append("        sampledTransX = addFinite(sampledTransX, v_").append(ch.fieldPrefix()).append(");\n");
                } else if (ch.axis() == Axis.RY) {
                    sb.append("        sampledTransY = addFinite(sampledTransY, v_").append(ch.fieldPrefix()).append(");\n");
                }
            }
            sb.append("        this.speed.set(speedX, speedY);\n");
            sb.append("        float deltaPitch = -speedX - (sampledTransX - this.trans.x);\n");
            sb.append("        float deltaYaw = -speedY - (sampledTransY - this.trans.y);\n");
            sb.append("        this.trans.set(sampledTransX, sampledTransY);\n");
            sb.append("        if (deltaPitch != 0f || deltaYaw != 0f) {\n");
            sb.append("            applyViewDelta(player, deltaPitch, deltaYaw);\n");
            sb.append("        }\n");
            sb.append("    }\n\n");
            sb.append("    private static void applyViewDelta(LocalPlayer player, float deltaPitch, float deltaYaw) {\n");
            sb.append("        if (Float.isFinite(deltaPitch) && deltaPitch != 0f) {\n");
            sb.append("            player.setXRot(Math.clamp(player.getXRot() + deltaPitch, -90f, 90f));\n");
            sb.append("        }\n");
            sb.append("        if (Float.isFinite(deltaYaw) && deltaYaw != 0f) {\n");
            sb.append("            player.setYRot(player.getYRot() + deltaYaw);\n");
            sb.append("        }\n");
            sb.append("    }\n\n");
        }

        sb.append("    @Override\n");
        sb.append("    public void clear() {\n");
        sb.append("        this.clearPending = true;\n");
        sb.append("    }\n\n");

        // onBobbingView (render thread): pre-sorted CAMERA_TRANSFORM groups.
        sb.append("    @Override\n");
        sb.append("    public void onBobbingView(PoseStack poseStack, float partialTicks, IGun gun) {\n");
        if (orderedGroups.isEmpty()) {
            sb.append("    }\n\n");
        } else {
            sb.append("        ShotSnapshot snapshot = this.latest;\n");
            sb.append("        LocalPlayer player = Minecraft.getInstance().player;\n");
            sb.append("        if (snapshot == null || player == null) {\n");
            sb.append("            return;\n");
            sb.append("        }\n");
            sb.append("        DrawHolsterHandler draw = DrawHolsterHandler.get();\n");
            sb.append("        ItemStack rendered = draw.isBusy() ? draw.getRenderLockedStack() : player.getMainHandItem();\n");
            sb.append("        if (!snapshot.matches(player, rendered)) {\n");
            sb.append("            return;\n");
            sb.append("        }\n");
            sb.append("        long now = System.nanoTime();\n");
            for (GroupSpec group : orderedGroups) {
                for (ChannelSpec ch : group.channels()) {
                    appendSampleCall(sb, ch, "        ");
                }
            }
            int groupIdx = 0;
            for (GroupSpec group : orderedGroups) {
                sb.append("        // Camera group ").append(groupIdx++).append(" (order=").append(group.order())
                        .append(", ").append(group.target()).append(")\n");
                sb.append("        {\n");
                appendGroupAxisSum(sb, group, 0, "gx");
                appendGroupAxisSum(sb, group, 1, "gy");
                appendGroupAxisSum(sb, group, 2, "gz");
                sb.append("            if (gx != 0f || gy != 0f || gz != 0f) {\n");
                if (group.target() == Target.TRANSLATION) {
                    sb.append("                poseStack.translate(gx, gy, gz);\n");
                } else {
                    sb.append("                poseStack.mulPose(this.renderRotation.rotationXYZ(\n");
                    sb.append("                        (float) Math.toRadians((double) gx % 360d),\n");
                    sb.append("                        (float) Math.toRadians((double) gy % 360d),\n");
                    sb.append("                        (float) Math.toRadians((double) gz % 360d)));\n");
                }
                sb.append("            }\n");
                sb.append("        }\n");
            }
            sb.append("    }\n\n");
        }

        sb.append("    @Override public float getUp() { return 0f; }\n");
        sb.append("    @Override public void applyGunModelTransform(PoseStack poseStack, boolean aiming, float particleTicks, float recoilHeatRes, IGunModel model) {}\n\n");

        appendCommonMathHelpers(sb, hasSingle, hasQueue, false);
        sb.append("}\n");
        return sb.toString();
    }

    private static void appendHeader(StringBuilder sb, String projectName, RecoilDefinition definition,
                                     String timestamp, String role, int channelCount, int groupCount) {
        sb.append("/*\n");
        sb.append(" * Exported by GPAF (GCR Procedural Recoil System) — ").append(role).append("\n");
        sb.append(" * Project: ").append(projectName).append("\n");
        if (definition.activePreset() != null) {
            sb.append(" * Active preset: ").append(definition.activePreset()).append("\n");
        }
        sb.append(" * Exported at: ").append(timestamp).append("\n");
        sb.append(" * Pre-sorted channels: ").append(channelCount).append(", transform groups: ").append(groupCount).append("\n");
        sb.append(" * Structure (curve list, execution order, pivots, formulas) is hardcoded for production performance.\n");
        sb.append(" * Curve nodes, interpolations, timing, decay, and declared variable values remain configurable via setters.\n");
        sb.append(" */\n");
    }

    private static void appendVariableFields(StringBuilder sb, ProjectVariables variables, boolean includeDataDefaults) {
        for (VariableDefinition def : variables.inline()) {
            sb.append("    private double const_").append(def.name()).append(" = ").append(def.defaultValue()).append(";\n");
        }
        for (ParamVariableProvider.Entry entry : variables.params()) {
            if (entry.bindingId() == null) {
                VariableDefinition def = entry.definition();
                sb.append("    private double param_").append(def.name()).append(" = ").append(def.defaultValue()).append(";\n");
            }
        }
        if (includeDataDefaults || !variables.data().isEmpty()) {
            for (VariableDefinition param : RecoilShot.PARAMETERS) {
                double value = variables.data().getOrDefault(param.name(), param.defaultValue());
                sb.append("    private double data_").append(param.name()).append(" = ").append(value).append(";\n");
            }
        }
        sb.append("\n");
    }

    private static void appendVariableAccessors(StringBuilder sb, ProjectVariables variables, boolean includeDataDefaults) {
        for (VariableDefinition def : variables.inline()) {
            String cap = capitalize(def.name());
            sb.append("    public void setConst").append(cap).append("(double value) { this.const_").append(def.name()).append(" = value; }\n");
            sb.append("    public double getConst").append(cap).append("() { return this.const_").append(def.name()).append("; }\n");
        }
        for (ParamVariableProvider.Entry entry : variables.params()) {
            if (entry.bindingId() == null) {
                String name = entry.definition().name();
                String cap = capitalize(name);
                sb.append("    public void setParam").append(cap).append("(double value) { this.param_").append(name).append(" = value; }\n");
                sb.append("    public double getParam").append(cap).append("() { return this.param_").append(name).append("; }\n");
            }
        }
        if (includeDataDefaults || !variables.data().isEmpty()) {
            for (VariableDefinition param : RecoilShot.PARAMETERS) {
                String name = param.name();
                String cap = capitalize(name);
                sb.append("    public void setData").append(cap).append("(double value) { this.data_").append(name).append(" = value; }\n");
                sb.append("    public double getData").append(cap).append("() { return this.data_").append(name).append("; }\n");
            }
        }
        sb.append("\n");
    }

    private static void appendChannelFields(StringBuilder sb, List<ChannelSpec> channels, boolean gun) {
        for (ChannelSpec ch : channels) {
            String p = ch.fieldPrefix();
            AxisCurve track = ch.track();
            List<Node> nodes = track.nodes();
            sb.append("    // Curve '").append(ch.curveId()).append("' axis ").append(ch.axis().id())
                    .append(" (order=").append(track.order()).append(", policy=").append(track.eventPolicy()).append(")\n");
            sb.append("    private volatile float[] ").append(p).append("_times = ").append(floatArrayLiteral(nodes, Node::time)).append(";\n");
            sb.append("    private volatile float[] ").append(p).append("_values = ").append(floatArrayLiteral(nodes, Node::value)).append(";\n");
            sb.append("    private volatile int[] ").append(p).append("_interps = ").append(interpArrayLiteral(nodes)).append(";\n");
            sb.append("    private volatile float[] ").append(p).append("_tanIn = ").append(tangentArrayLiteral(nodes, true)).append(";\n");
            sb.append("    private volatile float[] ").append(p).append("_tanOut = ").append(tangentArrayLiteral(nodes, false)).append(";\n");
            sb.append("    private volatile int ").append(p).append("_defaultInterp = ").append(interpCode(track.interpolation())).append(";\n");
            sb.append("    private volatile float ").append(p).append("_decay = ").append(flt(track.decayPerSecond())).append(";\n");
            sb.append("    private volatile int ").append(p).append("_timeMapping = ")
                    .append(track.timing().mapping() == TimeMapping.SHOT_INTERVAL ? "TIME_SHOT_INTERVAL" : "TIME_NATIVE").append(";\n");
            sb.append("    private volatile float ").append(p).append("_activeEnd = ").append(flt(track.timing().activeEnd())).append(";\n");
            sb.append("    private volatile float ").append(p).append("_activeIntervals = ").append(flt(track.timing().activeIntervals())).append(";\n");
            sb.append("    private volatile float ").append(p).append("_recoveryIntervals = ").append(flt(track.timing().recoveryIntervals())).append(";\n");
            if (gun && (ch.axis() == Axis.RX || ch.axis() == Axis.RY)) {
                sb.append("    private volatile float ").append(p).append("_ballisticGain = ").append(flt(track.ballisticGain())).append(";\n");
            }
        }
        sb.append("\n");
    }

    private static void appendChannelSetters(StringBuilder sb, List<ChannelSpec> channels, boolean gun) {
        for (ChannelSpec ch : channels) {
            String p = ch.fieldPrefix();
            String sp = ch.setterPrefix();
            sb.append("    public void set").append(sp).append("Nodes(float[] times, float[] values, int[] interps, float[] tangentIn, float[] tangentOut) {\n");
            sb.append("        if (times == null || values == null || times.length < 2 || times.length != values.length) {\n");
            sb.append("            throw new IllegalArgumentException(\"Invalid node arrays for ").append(ch.curveId()).append(".").append(ch.axis().id()).append("\");\n");
            sb.append("        }\n");
            sb.append("        int n = times.length;\n");
            sb.append("        this.").append(p).append("_times = times.clone();\n");
            sb.append("        this.").append(p).append("_values = values.clone();\n");
            sb.append("        this.").append(p).append("_interps = interps != null && interps.length == n ? interps.clone() : filledInterps(n, INTERP_DEFAULT);\n");
            sb.append("        this.").append(p).append("_tanIn = tangentIn != null && tangentIn.length == n ? tangentIn.clone() : new float[n];\n");
            sb.append("        this.").append(p).append("_tanOut = tangentOut != null && tangentOut.length == n ? tangentOut.clone() : new float[n];\n");
            sb.append("    }\n\n");
            sb.append("    public void set").append(sp).append("Interpolation(int defaultInterp) {\n");
            sb.append("        this.").append(p).append("_defaultInterp = defaultInterp;\n");
            sb.append("    }\n\n");
            sb.append("    public void set").append(sp).append("Timing(int mapping, float activeEnd, float activeIntervals, float recoveryIntervals) {\n");
            sb.append("        this.").append(p).append("_timeMapping = mapping;\n");
            sb.append("        this.").append(p).append("_activeEnd = activeEnd;\n");
            sb.append("        this.").append(p).append("_activeIntervals = activeIntervals;\n");
            sb.append("        this.").append(p).append("_recoveryIntervals = recoveryIntervals;\n");
            sb.append("    }\n\n");
            sb.append("    public void set").append(sp).append("Decay(float decayPerSecond) {\n");
            sb.append("        this.").append(p).append("_decay = decayPerSecond;\n");
            sb.append("    }\n\n");
            if (gun && (ch.axis() == Axis.RX || ch.axis() == Axis.RY)) {
                sb.append("    public void set").append(sp).append("BallisticGain(float ballisticGain) {\n");
                sb.append("        this.").append(p).append("_ballisticGain = ballisticGain;\n");
                sb.append("    }\n\n");
            }
        }
    }

    private static void appendSnapshotClass(StringBuilder sb, List<ChannelSpec> channels, boolean includeTime) {
        sb.append("    private static final class ShotSnapshot {\n");
        sb.append("        final Player player;\n");
        sb.append("        final ItemStack stack;\n");
        sb.append("        final String gunId;\n");
        if (includeTime) {
            sb.append("        final long time;\n");
        }
        for (ChannelSpec ch : channels) {
            String p = ch.fieldPrefix();
            if (ch.track().eventPolicy() == EventPolicy.SINGLE) {
                sb.append("        long ").append(p).append("_start;\n");
                sb.append("        double ").append(p).append("_active;\n");
                sb.append("        double ").append(p).append("_duration;\n");
                sb.append("        double ").append(p).append("_timeScale;\n");
                sb.append("        double ").append(p).append("_gain;\n");
            } else {
                sb.append("        int ").append(p).append("_count;\n");
                sb.append("        long[] ").append(p).append("_starts;\n");
                sb.append("        double[] ").append(p).append("_actives;\n");
                sb.append("        double[] ").append(p).append("_durations;\n");
                sb.append("        double[] ").append(p).append("_timeScales;\n");
                sb.append("        double[] ").append(p).append("_gains;\n");
            }
        }
        sb.append("\n        ShotSnapshot(Player player, ItemStack stack, String gunId, long time) {\n");
        sb.append("            this.player = player;\n");
        sb.append("            this.stack = stack;\n");
        sb.append("            this.gunId = gunId;\n");
        if (includeTime) {
            sb.append("            this.time = time;\n");
        }
        sb.append("        }\n\n");
        sb.append("        boolean matches(Player player, ItemStack candidate) {\n");
        sb.append("            if (this.player != player || candidate == null || candidate.getItem() != this.stack.getItem()) {\n");
        sb.append("                return false;\n");
        sb.append("            }\n");
        sb.append("            return candidate == this.stack || (candidate.getItem() instanceof GunItem item\n");
        sb.append("                    && this.gunId != null && !this.gunId.isEmpty() && !IGun.NONE.equals(this.gunId)\n");
        sb.append("                    && this.gunId.equals(item.getGun().getIdentityID(candidate)));\n");
        sb.append("        }\n");
        sb.append("    }\n\n");
    }

    private static void appendOnShootChannel(StringBuilder sb, ChannelSpec ch) {
        String p = ch.fieldPrefix();
        AxisCurve track = ch.track();
        sb.append("        {\n");
        sb.append("            float[] times = this.").append(p).append("_times;\n");
        sb.append("            double active = this.").append(p).append("_activeEnd;\n");
        sb.append("            double duration = times[times.length - 1];\n");
        sb.append("            if (this.").append(p).append("_timeMapping == TIME_SHOT_INTERVAL) {\n");
        sb.append("                active = this.").append(p).append("_activeIntervals * intervalSec;\n");
        sb.append("                duration = active + this.").append(p).append("_recoveryIntervals * intervalSec;\n");
        sb.append("            }\n");
        if (ch.amplitudeJava() == null) {
            Variables v = track.variables();
            sb.append("            double adsGain = 1.0 + (").append(v.adsGain()).append(" - 1.0) * ads;\n");
            if (v.distribution() == Distribution.UNIFORM) {
                sb.append("            double rnd = rng.nextDouble() * 2.0 - 1.0;\n");
            } else {
                sb.append("            double rnd = Math.clamp(rng.nextGaussian(), -4.0, 4.0);\n");
            }
            sb.append("            double gain = (").append(v.gain()).append(" + rnd * ").append(v.spread()).append(") * adsGain;\n");
        } else {
            sb.append("            double gain = safeAmplitude(").append(ch.amplitudeJava()).append(");\n");
        }
        sb.append("            double timeScale = safeTimeScale(").append(ch.timeScaleJava()).append(");\n");
        sb.append("            if (!(duration * timeScale > 0.0) || !Double.isFinite(duration * timeScale)) {\n");
        sb.append("                timeScale = 1.0;\n");
        sb.append("            }\n");
        sb.append("            double scaledActive = active * timeScale;\n");
        sb.append("            double scaledDuration = duration * timeScale;\n");
        if (track.eventPolicy() == EventPolicy.SINGLE) {
            sb.append("            next.").append(p).append("_start = now;\n");
            sb.append("            next.").append(p).append("_active = scaledActive;\n");
            sb.append("            next.").append(p).append("_duration = scaledDuration;\n");
            sb.append("            next.").append(p).append("_timeScale = timeScale;\n");
            sb.append("            next.").append(p).append("_gain = gain;\n");
        } else {
            sb.append("            int prevCount = keepPrev ? prev.").append(p).append("_count : 0;\n");
            sb.append("            int startIdx = Math.max(0, prevCount + 1 - MAX_QUEUE_EVENTS);\n");
            sb.append("            int alive = 0;\n");
            sb.append("            for (int j = startIdx; j < prevCount; j++) {\n");
            sb.append("                if ((now - prev.").append(p).append("_starts[j]) * 1e-9 < prev.").append(p).append("_durations[j]) {\n");
            sb.append("                    alive++;\n");
            sb.append("                }\n");
            sb.append("            }\n");
            sb.append("            int total = alive + 1;\n");
            sb.append("            long[] starts = new long[total];\n");
            sb.append("            double[] actives = new double[total];\n");
            sb.append("            double[] durations = new double[total];\n");
            sb.append("            double[] scales = new double[total];\n");
            sb.append("            double[] gains = new double[total];\n");
            sb.append("            int w = 0;\n");
            sb.append("            for (int j = startIdx; j < prevCount; j++) {\n");
            sb.append("                if ((now - prev.").append(p).append("_starts[j]) * 1e-9 < prev.").append(p).append("_durations[j]) {\n");
            sb.append("                    starts[w] = prev.").append(p).append("_starts[j];\n");
            sb.append("                    actives[w] = prev.").append(p).append("_actives[j];\n");
            sb.append("                    durations[w] = prev.").append(p).append("_durations[j];\n");
            sb.append("                    scales[w] = prev.").append(p).append("_timeScales[j];\n");
            sb.append("                    gains[w] = prev.").append(p).append("_gains[j];\n");
            sb.append("                    w++;\n");
            sb.append("                }\n");
            sb.append("            }\n");
            sb.append("            starts[w] = now;\n");
            sb.append("            actives[w] = scaledActive;\n");
            sb.append("            durations[w] = scaledDuration;\n");
            sb.append("            scales[w] = timeScale;\n");
            sb.append("            gains[w] = gain;\n");
            sb.append("            next.").append(p).append("_count = total;\n");
            sb.append("            next.").append(p).append("_starts = starts;\n");
            sb.append("            next.").append(p).append("_actives = actives;\n");
            sb.append("            next.").append(p).append("_durations = durations;\n");
            sb.append("            next.").append(p).append("_timeScales = scales;\n");
            sb.append("            next.").append(p).append("_gains = gains;\n");
        }
        sb.append("        }\n");
    }

    private static void appendSampleCall(StringBuilder sb, ChannelSpec ch, String indent) {
        String p = ch.fieldPrefix();
        if (ch.track().eventPolicy() == EventPolicy.SINGLE) {
            sb.append(indent).append("final float v_").append(p).append(" = sampleSingle(now, snapshot.")
                    .append(p).append("_start, snapshot.").append(p).append("_active, snapshot.")
                    .append(p).append("_duration, snapshot.").append(p).append("_timeScale, snapshot.")
                    .append(p).append("_gain, this.").append(p).append("_times, this.").append(p)
                    .append("_values, this.").append(p).append("_interps, this.").append(p)
                    .append("_defaultInterp, this.").append(p)
                    .append("_tanIn, this.").append(p).append("_tanOut, this.").append(p)
                    .append("_timeMapping, this.").append(p).append("_activeEnd, this.").append(p)
                    .append("_decay);\n");
        } else {
            sb.append(indent).append("final float v_").append(p).append(" = sampleQueue(now, snapshot.")
                    .append(p).append("_count, snapshot.").append(p).append("_starts, snapshot.")
                    .append(p).append("_actives, snapshot.").append(p).append("_durations, snapshot.")
                    .append(p).append("_timeScales, snapshot.").append(p).append("_gains, this.")
                    .append(p).append("_times, this.").append(p).append("_values, this.").append(p)
                    .append("_interps, this.").append(p).append("_defaultInterp, this.").append(p)
                    .append("_tanIn, this.").append(p).append("_tanOut, this.").append(p)
                    .append("_timeMapping, this.").append(p).append("_activeEnd, this.").append(p)
                    .append("_decay);\n");
        }
    }

    private static void appendGroupAxisSum(StringBuilder sb, GroupSpec group, int component, String varName) {
        List<ChannelSpec> matching = group.channels().stream()
                .filter(c -> c.axis().component() == component).toList();
        if (matching.isEmpty()) {
            sb.append("            float ").append(varName).append(" = 0f;\n");
            return;
        }
        if (matching.size() == 1) {
            sb.append("            float ").append(varName).append(" = v_").append(matching.getFirst().fieldPrefix()).append(";\n");
            return;
        }
        sb.append("            float ").append(varName).append(" = 0f;\n");
        for (ChannelSpec ch : matching) {
            sb.append("            ").append(varName).append(" = addFinite(").append(varName).append(", v_").append(ch.fieldPrefix()).append(");\n");
        }
    }

    private static void appendCommonMathHelpers(StringBuilder sb, boolean hasSingle, boolean hasQueue, boolean hasWeightedRadians) {
        sb.append("    private static int[] filledInterps(int length, int interp) {\n");
        sb.append("        int[] result = new int[length];\n");
        sb.append("        java.util.Arrays.fill(result, interp);\n");
        sb.append("        return result;\n");
        sb.append("    }\n\n");
        sb.append("    private static double safeAmplitude(double value) {\n");
        sb.append("        return Double.isFinite(value) ? value : 1.0;\n");
        sb.append("    }\n\n");
        sb.append("    private static double safeTimeScale(double value) {\n");
        sb.append("        return Double.isFinite(value) && value > 0.0 ? value : 1.0;\n");
        sb.append("    }\n\n");
        sb.append("    private static float addFinite(float total, float value) {\n");
        sb.append("        float sum = total + value;\n");
        sb.append("        return Float.isFinite(sum) ? sum : total;\n");
        sb.append("    }\n\n");
        if (hasWeightedRadians) {
            sb.append("    private static float weightedRadians(float degrees, float coefficient) {\n");
            sb.append("        return (float) Math.toRadians((double) degrees * coefficient % 360d);\n");
            sb.append("    }\n\n");
        }
        if (hasSingle) {
            sb.append("    private static float sampleSingle(long now, long start, double active, double duration,\n");
            sb.append("                                      double timeScale, double gain,\n");
            sb.append("                                      float[] times, float[] values, int[] interps, int defaultInterp, float[] tanIn, float[] tanOut,\n");
            sb.append("                                      int timeMapping, float activeEnd, float decayPerSecond) {\n");
            sb.append("        double elapsed = (now - start) * 1e-9;\n");
            sb.append("        if (elapsed < 0.0 || elapsed >= duration) {\n");
            sb.append("            return 0f;\n");
            sb.append("        }\n");
            sb.append("        float decay = decayPerSecond == 0f ? 1f : (float) Math.exp(-elapsed * decayPerSecond);\n");
            sb.append("        float value = evaluateEvent(elapsed, active, duration, timeScale, gain, times, values, interps, defaultInterp, tanIn, tanOut, timeMapping, activeEnd) * decay;\n");
            sb.append("        return Float.isFinite(value) ? value : 0f;\n");
            sb.append("    }\n\n");
        }
        if (hasQueue) {
            sb.append("    private static float sampleQueue(long now, int count, long[] starts, double[] actives, double[] durations,\n");
            sb.append("                                     double[] timeScales, double[] gains,\n");
            sb.append("                                     float[] times, float[] values, int[] interps, int defaultInterp, float[] tanIn, float[] tanOut,\n");
            sb.append("                                     int timeMapping, float activeEnd, float decayPerSecond) {\n");
            sb.append("        float total = 0f;\n");
            sb.append("        for (int i = 0; i < count; i++) {\n");
            sb.append("            double elapsed = (now - starts[i]) * 1e-9;\n");
            sb.append("            if (elapsed < 0.0 || elapsed >= durations[i]) {\n");
            sb.append("                continue;\n");
            sb.append("            }\n");
            sb.append("            float decay = decayPerSecond == 0f ? 1f : (float) Math.exp(-elapsed * decayPerSecond);\n");
            sb.append("            float value = evaluateEvent(elapsed, actives[i], durations[i], timeScales[i], gains[i], times, values, interps, defaultInterp, tanIn, tanOut, timeMapping, activeEnd) * decay;\n");
            sb.append("            if (Float.isFinite(value)) {\n");
            sb.append("                total = addFinite(total, value);\n");
            sb.append("            }\n");
            sb.append("        }\n");
            sb.append("        return total;\n");
            sb.append("    }\n\n");
        }
        if (hasSingle || hasQueue) {
            sb.append("    private static float evaluateEvent(double elapsed, double active, double duration, double timeScale, double gain,\n");
            sb.append("                                       float[] times, float[] values, int[] interps, int defaultInterp, float[] tanIn, float[] tanOut,\n");
            sb.append("                                       int timeMapping, float activeEnd) {\n");
            sb.append("        double time = elapsed / timeScale;\n");
            sb.append("        if (timeMapping == TIME_SHOT_INTERVAL) {\n");
            sb.append("            if (elapsed < active) {\n");
            sb.append("                time = elapsed / active * activeEnd;\n");
            sb.append("            } else {\n");
            sb.append("                double recovery = (elapsed - active) / (duration - active);\n");
            sb.append("                time = activeEnd + recovery * Math.max(0.0, times[times.length - 1] - activeEnd);\n");
            sb.append("            }\n");
            sb.append("        }\n");
            sb.append("        return (float) (sampleCurve(times, values, interps, defaultInterp, tanIn, tanOut, time) * gain);\n");
            sb.append("    }\n\n");
            sb.append("    private static float sampleCurve(float[] times, float[] values, int[] interps, int defaultInterp, float[] tanIn, float[] tanOut, double seconds) {\n");
            sb.append("        int last = times.length - 1;\n");
            sb.append("        if (seconds < times[0] || seconds > times[last]) {\n");
            sb.append("            return 0f;\n");
            sb.append("        }\n");
            sb.append("        int low = 0;\n");
            sb.append("        int high = last;\n");
            sb.append("        while (high - low > 1) {\n");
            sb.append("            int mid = (low + high) >>> 1;\n");
            sb.append("            if (seconds < times[mid]) {\n");
            sb.append("                high = mid;\n");
            sb.append("            } else {\n");
            sb.append("                low = mid;\n");
            sb.append("            }\n");
            sb.append("        }\n");
            sb.append("        float duration = times[high] - times[low];\n");
            sb.append("        float t = (float) ((seconds - times[low]) / duration);\n");
            sb.append("        float a = values[low];\n");
            sb.append("        float b = values[high];\n");
            sb.append("        int interp = interps[low] == INTERP_DEFAULT ? defaultInterp : interps[low];\n");
            sb.append("        if (interp == INTERP_BEZIER) {\n");
            sb.append("            float u = 1f - t;\n");
            sb.append("            float p1 = a + tanOut[low] * duration / 3f;\n");
            sb.append("            float p2 = b - tanIn[high] * duration / 3f;\n");
            sb.append("            return u * u * u * a + 3f * u * u * t * p1 + 3f * u * t * t * p2 + t * t * t * b;\n");
            sb.append("        }\n");
            sb.append("        float weight;\n");
            sb.append("        if (interp == INTERP_LINEAR) {\n");
            sb.append("            weight = t;\n");
            sb.append("        } else if (interp == INTERP_S_CURVE) {\n");
            sb.append("            weight = t * t * t * (t * (6f * t - 15f) + 10f);\n");
            sb.append("        } else {\n");
            sb.append("            weight = t * t * (3f - 2f * t);\n");
            sb.append("        }\n");
            sb.append("        return a + (b - a) * weight;\n");
            sb.append("    }\n");
        }
    }

    private static String compileExpressionOrNull(String source, AliasResolver aliases, VariableRegistry registry,
                                                  ProjectVariables variables, Map<String, ProgVar> usedProgVars) {
        if (source == null) {
            return null;
        }
        return ExpressionJavaExporter.toJava(source, aliases, alias -> emitVariable(alias, registry, variables, usedProgVars));
    }

    private static String emitVariable(AliasDefinition alias, VariableRegistry registry, ProjectVariables variables,
                                       Map<String, ProgVar> usedProgVars) {
        String ns = alias.namespace();
        String name = alias.variableName();
        if (InlineVariableProvider.NAMESPACE.equals(ns)) {
            return "this.const_" + name;
        }
        if (ProjectVariables.DATA_NAMESPACE.equals(ns)) {
            return "this.data_" + name;
        }
        if (ProjectVariables.PARAM_NAMESPACE.equals(ns)) {
            boolean hasLegacyBinding = variables.params().stream()
                    .anyMatch(e -> e.definition().name().equals(name) && e.bindingId() != null);
            if (!hasLegacyBinding) {
                return "this.param_" + name;
            }
            return registry.transform(ns, name);
        }
        String key = ns + "." + name;
        ProgVar cached = usedProgVars.computeIfAbsent(key,
                k -> new ProgVar("v_" + sanitizeField(ns) + "_" + sanitizeField(name), registry.transform(ns, name)));
        return cached.localName();
    }

    private static boolean samePivots(List<ResolvedPivotWeight> a, List<ResolvedPivotWeight> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (!a.get(i).pivot().id().equals(b.get(i).pivot().id())
                    || Float.compare(a.get(i).coefficient(), b.get(i).coefficient()) != 0) {
                return false;
            }
        }
        return true;
    }

    private static String floatArrayLiteral(List<Node> nodes, java.util.function.Function<Node, Float> getter) {
        var sb = new StringBuilder("new float[] { ");
        for (int i = 0; i < nodes.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(flt(getter.apply(nodes.get(i))));
        }
        return sb.append(" }").toString();
    }

    private static String tangentArrayLiteral(List<Node> nodes, boolean in) {
        var sb = new StringBuilder("new float[] { ");
        for (int i = 0; i < nodes.size(); i++) {
            if (i > 0) sb.append(", ");
            Float t = in ? nodes.get(i).tangentIn() : nodes.get(i).tangentOut();
            sb.append(flt(t == null ? 0f : t));
        }
        return sb.append(" }").toString();
    }

    private static String interpArrayLiteral(List<Node> nodes) {
        var sb = new StringBuilder("new int[] { ");
        for (int i = 0; i < nodes.size(); i++) {
            if (i > 0) sb.append(", ");
            Interpolation m = nodes.get(i).interpolation();
            sb.append(m == null ? "INTERP_DEFAULT" : interpCode(m));
        }
        return sb.append(" }").toString();
    }

    private static String interpCode(Interpolation interpolation) {
        return switch (interpolation) {
            case LINEAR -> "INTERP_LINEAR";
            case SMOOTH -> "INTERP_SMOOTH";
            case S_CURVE -> "INTERP_S_CURVE";
            case BEZIER -> "INTERP_BEZIER";
        };
    }

    private static String flt(float v) {
        return v + "f";
    }

    private static String toClassPrefix(String projectName) {
        var sb = new StringBuilder();
        boolean upperNext = true;
        for (int i = 0; i < projectName.length(); i++) {
            char c = projectName.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) {
                sb.append(upperNext ? Character.toUpperCase(c) : c);
                upperNext = false;
            } else {
                upperNext = true;
            }
        }
        if (sb.isEmpty()) {
            return "GpafPlan" + Integer.toHexString(projectName.hashCode() & 0xFFFF).toUpperCase(Locale.ROOT);
        }
        if (Character.isDigit(sb.charAt(0))) {
            sb.insert(0, "Gpaf");
        }
        return sb.toString();
    }

    private static String uniqueSetterPrefix(String curveId, Axis axis, Set<String> used) {
        String base = toPascalCase(curveId) + axis.name();
        String candidate = base;
        int suffix = 2;
        while (!used.add(candidate)) {
            candidate = base + "_" + suffix++;
        }
        return candidate;
    }

    private static String toPascalCase(String raw) {
        var sb = new StringBuilder();
        boolean upperNext = true;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) {
                sb.append(upperNext ? Character.toUpperCase(c) : c);
                upperNext = false;
            } else {
                upperNext = true;
            }
        }
        return sb.isEmpty() ? "Curve" : sb.toString();
    }

    private static String sanitizeField(String raw) {
        var sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_') {
                sb.append(c);
            } else {
                sb.append('_');
            }
        }
        return sb.isEmpty() ? "v" : sb.toString();
    }

    private static String capitalize(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        return Character.toUpperCase(raw.charAt(0)) + raw.substring(1);
    }

    private static String escapeJava(String raw) {
        return raw.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
