package com.sheridan.gcr.client.recoil.GPAF;

import com.sheridan.gcr.client.recoil.GPAF.alias.AliasResolver;
import com.sheridan.gcr.client.recoil.GPAF.alias.AliasScope;
import com.sheridan.gcr.client.recoil.GPAF.alias.CompoundVariable;
import com.sheridan.gcr.client.recoil.GPAF.curve.Curve;
import com.sheridan.gcr.client.recoil.GPAF.expression.NumericExpression;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableRegistry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.*;

public final class RecoilPlan {
    public static final int MAX_CURVES = 24;
    public static final int MAX_PIVOTS = 32;
    public static final int MAX_PIVOTS_PER_AXIS = 4;
    public static final int MAX_NODES = 96;
    public static final float MAX_TIME = 5f;
    public static final float MIN_NODE_SPACING = 0.0001f;
    static final float MAX_NODE_VALUE = 360f;
    static final float MAX_NODE_SLOPE = 2000f;

    public record WeightedPivot(Pivot pivot, float coefficient) {}
    public record Group(int order, Target target, List<WeightedPivot> pivots, List<Integer> axisIndices) {}
    public record Channel(String curveId, AliasScope localAliases, Axis axis, AxisCurve track,
                          NumericExpression amplitude, NumericExpression timeScale) {}

    private final RecoilDefinition definition;
    private final VariableRegistry variables;
    private final Map<String, NumericExpression> compoundExpressions;
    private final List<Channel> channels;
    private final int gunChannelCount;
    private final List<Group> groups;
    private final List<Integer> cameraSpeedChannels;
    private final List<Integer> cameraTransformChannels;
    private final List<Group> cameraGroups;

    private RecoilPlan(RecoilDefinition definition, VariableRegistry variables,
                       Map<String, NumericExpression> compoundExpressions, List<Channel> channels,
                       int gunChannelCount, List<Group> groups, List<Integer> cameraSpeedChannels,
                       List<Integer> cameraTransformChannels, List<Group> cameraGroups) {
        this.definition = definition;
        this.variables = variables;
        this.compoundExpressions = Collections.unmodifiableMap(new LinkedHashMap<>(compoundExpressions));
        this.channels = List.copyOf(channels);
        this.gunChannelCount = gunChannelCount;
        this.groups = List.copyOf(groups);
        this.cameraSpeedChannels = List.copyOf(cameraSpeedChannels);
        this.cameraTransformChannels = List.copyOf(cameraTransformChannels);
        this.cameraGroups = List.copyOf(cameraGroups);
    }

    public RecoilDefinition definition() {
        return definition;
    }

    public List<Group> groups() {
        return groups;
    }

    public List<Group> cameraGroups() {
        return cameraGroups;
    }

    public List<Integer> cameraSpeedChannels() {
        return cameraSpeedChannels;
    }

    public List<Integer> cameraTransformChannels() {
        return cameraTransformChannels;
    }

    public List<Channel> channels() {
        return channels;
    }

    public boolean isCameraChannel(int index) {
        return index >= gunChannelCount;
    }

    public VariableRegistry variables() {
        return variables;
    }

    public Map<String, NumericExpression> compoundExpressions() {
        return compoundExpressions;
    }

    public NumericExpression compoundExpression(String name) {
        NumericExpression expr = compoundExpressions.get(name);
        if (expr == null) {
            throw new IllegalArgumentException("Unknown compound variable: " + name);
        }
        return expr;
    }

    double value(String namespace, String name) {
        return variables.get(namespace, name);
    }

    public static RecoilPlan compile(RecoilDefinition definition) {
        return compile(definition, RecoilVariableProviders.registry());
    }

    public static RecoilPlan compile(RecoilDefinition definition, VariableRegistry variables) {
        if (definition == null || definition.version() != VERSION) {
            throw new ValidationException("Unsupported recoil plan version", "不支持此曲线方案版本");
        }
        var curves = definition.curves();
        if (curves.size() > MAX_CURVES) {
            throw new ValidationException("The plan supports up to " + MAX_CURVES + " curves",
                    "方案最多可包含 " + MAX_CURVES + " 条曲线");
        }
        if (definition.pivots().size() > MAX_PIVOTS) {
            throw new ValidationException("The plan supports up to " + MAX_PIVOTS + " custom pivots",
                    "方案最多可包含 " + MAX_PIVOTS + " 个自定义枢轴");
        }
        var pivots = new HashMap<String, Pivot>();
        pivots.put(ORIGIN.id(), ORIGIN);
        for (Pivot pivot : definition.pivots()) {
            validate(pivot);
            if (pivots.putIfAbsent(pivot.id(), pivot) != null) {
                throw new ValidationException("Duplicate pivot ID · " + pivot.id(), "枢轴标识重复 · " + pivot.id());
            }
        }
        var compoundOrders = new LinkedHashMap<String, Integer>();
        var sortedCompounds = new ArrayList<CompoundVariable>(definition.compoundVariables().size());
        for (CompoundVariable compound : definition.compoundVariables()) {
            if (compound == null || !CompoundVariable.isValidIdentifier(compound.name())) {
                throw new ValidationException("Invalid compound variable alias", "复合变量别名无效");
            }
            if (compoundOrders.putIfAbsent(compound.name(), compound.order()) != null) {
                throw new ValidationException("Duplicate compound variable · " + compound.name(),
                        "复合变量别名重复 · " + compound.name());
            }
            if (definition.globalAliases().find(compound.name()) != null) {
                throw new ValidationException("Compound variable conflicts with global alias · " + compound.name(),
                        "复合变量与全局别名重名 · " + compound.name());
            }
            sortedCompounds.add(compound);
        }
        sortedCompounds.sort(Comparator.comparingInt(CompoundVariable::order));
        var compoundExpressions = new LinkedHashMap<String, NumericExpression>();
        for (CompoundVariable compound : sortedCompounds) {
            try {
                compoundExpressions.put(compound.name(), NumericExpression.compileCompound(
                        compound.expression(), variables, definition.globalAliases(),
                        compoundOrders, compound.order()));
            } catch (IllegalArgumentException | ArithmeticException e) {
                throw new ValidationException("Compound variable " + compound.name() + " · " + e.getMessage(),
                        "复合变量 " + compound.name() + " · " + e.getMessage());
            }
        }
        var ids = new HashSet<String>();
        var channels = new ArrayList<Channel>();
        var byOrder = new TreeMap<Integer, List<Group>>();
        for (RecoilDefinition.Curve curve : curves) {
            validateId(curve);
            if (!ids.add(curve.id())) {
                throw invalid(curve, "duplicate curve ID", "曲线标识重复");
            }
            var aliases = new AliasResolver(variables, curve.aliases(), definition.globalAliases(),
                    definition.compoundVariables());
            for (Axis axis : Axis.values()) {
                AxisCurve track = curve.axis(axis);
                validateAxis(curve, axis, track);
                String amplitudeSource = track.coefficients().amplitude();
                var amplitude = amplitudeSource == null ? null : coefficient(curve, axis, amplitudeSource, false, aliases);
                var timeScale = coefficient(curve, axis, Objects.requireNonNullElse(track.coefficients().timeScale(), "1"),
                        true, aliases);
                List<WeightedPivot> weights = resolvePivots(curve, axis, track.pivotWeights(), pivots);
                if (!track.enabled()) {
                    continue;
                }
                List<Group> groups = byOrder.computeIfAbsent(track.order(), order -> new ArrayList<>());
                // At equal order, keep curve and axis order. Merge adjacent compatible transforms.
                if (groups.isEmpty() || groups.getLast().target() != axis.target()
                        || !groups.getLast().pivots().equals(weights)) {
                    groups.add(new Group(track.order(), axis.target(), weights, new ArrayList<>()));
                }
                groups.getLast().axisIndices().add(channels.size());
                channels.add(new Channel(curve.id(), curve.aliases(), axis, track, amplitude, timeScale));
            }
        }
        int gunChannelCount = channels.size();
        var cameraCurves = definition.cameraCurves();
        if (cameraCurves.size() > MAX_CURVES) {
            throw new ValidationException("Camera mode supports up to " + MAX_CURVES + " curves",
                    "镜头模式最多可包含 " + MAX_CURVES + " 条曲线");
        }
        var cameraIds = new HashSet<String>();
        var cameraSpeedChannels = new ArrayList<Integer>();
        var cameraTransformChannels = new ArrayList<Integer>();
        var cameraByOrder = new TreeMap<Integer, List<Group>>();
        for (RecoilDefinition.Curve curve : cameraCurves) {
            validateId(curve);
            if (!cameraIds.add(curve.id())) {
                throw invalid(curve, "duplicate curve ID", "曲线标识重复");
            }
            CameraTarget target = curve.cameraTarget() == null ? CameraTarget.VIEW_SPEED : curve.cameraTarget();
            var aliases = new AliasResolver(variables, curve.aliases(), definition.globalAliases(),
                    definition.compoundVariables());
            for (Axis axis : Axis.values()) {
                if (!target.allows(axis)) {
                    continue;
                }
                AxisCurve track = curve.axis(axis);
                validateAxis(curve, axis, track);
                String amplitudeSource = track.coefficients().amplitude();
                var amplitude = amplitudeSource == null ? null : coefficient(curve, axis, amplitudeSource, false, aliases);
                var timeScale = coefficient(curve, axis, Objects.requireNonNullElse(track.coefficients().timeScale(), "1"),
                        true, aliases);
                if (!track.enabled()) {
                    continue;
                }
                int channelIndex = channels.size();
                channels.add(new Channel(curve.id(), curve.aliases(), axis, track, amplitude, timeScale));
                switch (target) {
                    case VIEW_SPEED -> cameraSpeedChannels.add(channelIndex);
                    case VIEW_TRANSFORM -> cameraTransformChannels.add(channelIndex);
                    case CAMERA_TRANSFORM -> {
                        List<Group> groups = cameraByOrder.computeIfAbsent(track.order(), order -> new ArrayList<>());
                        if (groups.isEmpty() || groups.getLast().target() != axis.target()) {
                            groups.add(new Group(track.order(), axis.target(), List.of(), new ArrayList<>()));
                        }
                        groups.getLast().axisIndices().add(channelIndex);
                    }
                }
            }
        }
        return new RecoilPlan(definition, variables, compoundExpressions, channels, gunChannelCount,
                freezeGroups(byOrder), cameraSpeedChannels, cameraTransformChannels, freezeGroups(cameraByOrder));
    }

    private static List<Group> freezeGroups(TreeMap<Integer, List<Group>> byOrder) {
        return byOrder.values().stream().flatMap(List::stream)
                .map(group -> new Group(group.order(), group.target(), group.pivots(),
                        List.copyOf(group.axisIndices())))
                .toList();
    }

    private static NumericExpression coefficient(Curve<?> curve, Axis axis, String source, boolean timeScale,
                                                 AliasResolver aliases) {
        try {
            var expression = NumericExpression.compile(source, aliases);
            if (expression.isConstant()) {
                validateCoefficient(expression.evaluate(null), timeScale);
            }
            return expression;
        } catch (IllegalArgumentException | ArithmeticException e) {
            String english = timeScale ? "Time scale" : "Amplitude";
            String chinese = timeScale ? "倍速系数" : "幅度系数";
            throw invalidAxis(curve, axis, english + " · " + e.getMessage(), chinese + " · " + e.getMessage());
        }
    }

    static double validateCoefficient(double value, boolean timeScale) {
        if (timeScale && !(value > 0d)) {
            throw new IllegalArgumentException("Time scale must be greater than zero");
        }
        return value;
    }

    private static List<WeightedPivot> resolvePivots(Curve<?> curve, Axis axis, List<PivotWeight> weights,
                                                     HashMap<String, Pivot> pivots) {
        if (axis.target() == Target.TRANSLATION) {
            if (!weights.isEmpty()) {
                throw invalidAxis(curve, axis, "pivot weights require a rotation axis", "枢轴权重仅适用于旋转轴");
            }
            return List.of();
        }
        if (weights.isEmpty() || weights.size() > MAX_PIVOTS_PER_AXIS) {
            throw invalidAxis(curve, axis, "expected 1–" + MAX_PIVOTS_PER_AXIS + " pivots",
                    "旋转轴须选择 1–" + MAX_PIVOTS_PER_AXIS + " 个枢轴");
        }
        var selected = new HashSet<String>();
        var resolved = new ArrayList<WeightedPivot>();
        for (PivotWeight weight : weights) {
            Pivot pivot = pivots.get(weight.pivotId());
            if (pivot == null) {
                throw invalidAxis(curve, axis, "unknown pivot " + weight.pivotId(), "找不到枢轴 " + weight.pivotId());
            }
            if (!selected.add(pivot.id())) {
                throw invalidAxis(curve, axis, "duplicate pivot " + pivot.id(), "枢轴重复 · " + pivot.id());
            }
            if (!Float.isFinite(weight.coefficient())) {
                throw invalidAxis(curve, axis, "pivot coefficients must be finite", "枢轴系数须为有限数值");
            }
            if (weight.coefficient() != 0f) {
                resolved.add(new WeightedPivot(pivot, weight.coefficient()));
            }
        }
        return List.copyOf(resolved);
    }

    static boolean normalizePivotWeights(List<PivotWeight> weights) {
        double total = 0;
        for (PivotWeight weight : weights) {
            total += Math.abs(weight.coefficient());
        }
        if (total == 0) {
            return false;
        }
        double divisor = total;
        weights.replaceAll(weight -> new PivotWeight(weight.pivotId(), (float) (weight.coefficient() / divisor)));
        return true;
    }

    private static void validate(Pivot pivot) {
        if (pivot.id() == null || !pivot.id().matches("[a-z0-9_./-]{1,48}")
                || pivot.name() == null || pivot.type() == null || !bounded(pivot.offset(), 10f)
                || (pivot.type() == PivotType.BONE && (pivot.boneName() == null || pivot.boneName().isBlank()))) {
            throw new ValidationException("Invalid pivot · " + pivot.id(), "枢轴设置无效 · " + pivot.id());
        }
    }

    private static void validateId(Curve<?> curve) {
        if (curve.id() == null || !curve.id().matches("[a-z0-9_./-]{1,48}")) {
            throw invalid(curve, "use a stable ID with 1–48 lowercase letters, digits or _./-",
                    "曲线标识须为 1–48 个小写字母、数字或 _./-");
        }
    }

    private static void validateAxis(Curve<?> curve, Axis axis, AxisCurve track) {
        if (track == null || track.nodes().size() < 2 || track.nodes().size() > MAX_NODES) {
            throw invalidAxis(curve, axis, "expected 2–" + MAX_NODES + " nodes",
                    "此轴须包含 2–" + MAX_NODES + " 个节点");
        }
        if (track.interpolation() == null || track.eventPolicy() == null) {
            throw invalidAxis(curve, axis, "invalid interpolation or event policy", "插值或事件策略无效");
        }
        Timing timing = track.timing();
        if (timing == null || timing.mapping() == null ||
                !inRange(timing.activeEnd(), 0f, MAX_TIME)
                || !inRange(timing.activeIntervals(), .05f, 12f)
                || !inRange(timing.recoveryIntervals(), .05f, 12f)) {
            throw invalidAxis(curve, axis, "invalid time mapping", "时间映射参数无效");
        }
        // A legacy shared active phase can outlast this axis's own nodes.
        if (timing.mapping() == TimeMapping.SHOT_INTERVAL && timing.activeEnd() <= 0f) {
            throw invalidAxis(curve, axis, "active end must be positive for shot-interval mapping",
                    "按射击间隔映射时，起效末点须大于零");
        }
        Variables variables = track.variables();
        if (variables == null || variables.distribution() == null || !inRange(variables.gain(), -8f, 8f)
                || !inRange(variables.spread(), -8f, 8f) || !inRange(variables.adsGain(), 0f, 4f)
                || !inRange(track.decayPerSecond(), 0f, 120f)
                || !inRange(track.ballisticGain(), 0f, 1f)) {
            throw invalidAxis(curve, axis, "invalid gain, random spread, ADS scale, decay or ballistic gain",
                    "增益、随机幅度、瞄准增益、衰减或弹道增益无效");
        }
        if (axis.target() == Target.TRANSLATION && track.ballisticGain() != 0f) {
            throw invalidAxis(curve, axis, "ballistic gain applies only to rotation", "弹道增益仅适用于旋转轴");
        }

        List<Node> nodes = track.nodes();
        float previous = -1f;
        for (Node node : nodes) {
            if (!inRange(node.time(), 0f, MAX_TIME) || node.time() - previous < MIN_NODE_SPACING) {
                throw invalidAxis(curve, axis, "node times must increase within [0, " + MAX_TIME + "] seconds",
                        "节点时间须在 0–" + MAX_TIME + " 秒内严格递增");
            }
            if (!inRange(node.value(), -MAX_NODE_VALUE, MAX_NODE_VALUE)
                    || !inRange(slope(node.tangentIn()), -MAX_NODE_SLOPE, MAX_NODE_SLOPE)
                    || !inRange(slope(node.tangentOut()), -MAX_NODE_SLOPE, MAX_NODE_SLOPE)) {
                throw invalidAxis(curve, axis, "node values or tangents are outside the editable range",
                        "节点数值或切线超出允许范围");
            }
            previous = node.time();
        }
        if (nodes.getFirst().value() != 0f || nodes.getLast().value() != 0f) {
            throw invalidAxis(curve, axis, "start and end at zero to avoid jumps outside the curve",
                    "首尾节点须为零，以免姿态跳变");
        }
    }

    private static boolean bounded(Vec v, float max) {
        return v != null && inRange(v.x(), -max, max) && inRange(v.y(), -max, max) && inRange(v.z(), -max, max);
    }

    private static boolean inRange(float value, float min, float max) {
        return value >= min && value <= max;
    }

    private static ValidationException invalid(Curve<?> curve, String english, String chinese) {
        return new ValidationException(Objects.toString(curve.id(), "(unnamed curve)") + ": " + english,
                Objects.toString(curve.id(), "未命名曲线") + " · " + chinese);
    }

    private static ValidationException invalidAxis(Curve<?> curve, Axis axis, String english, String chinese) {
        String prefix = axis.id() + " · ";
        return invalid(curve, prefix + english, prefix + chinese);
    }

    static final class ValidationException extends IllegalArgumentException {
        final String chinese;

        ValidationException(String english, String chinese) {
            super(english);
            this.chinese = chinese;
        }
    }

    private static float slope(Float tangent) {
        return tangent == null ? 0f : tangent;
    }
}
