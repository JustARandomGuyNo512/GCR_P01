package com.sheridan.gcr.client.recoil.GPAF;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.*;

public final class RecoilPlan {
    public static final int MAX_CURVES = 24;
    public static final int MAX_PIVOTS = 32;
    public static final int MAX_PIVOTS_PER_CURVE = 4;
    public static final int MAX_NODES = 96;
    public static final float MAX_TIME = 5f;
    public static final float MIN_NODE_SPACING = 0.0001f;

    public record WeightedPivot(Pivot pivot, float coefficient) {}
    public record Group(int order, Target target, List<WeightedPivot> pivots, List<Integer> curveIndices) {}

    private final RecoilDefinition definition;
    private final List<Group> groups;

    private RecoilPlan(RecoilDefinition definition, List<Group> groups) {
        this.definition = definition;
        this.groups = List.copyOf(groups);
    }

    public RecoilDefinition definition() {
        return definition;
    }

    public List<Group> groups() {
        return groups;
    }

    public static RecoilPlan compile(RecoilDefinition definition) {
        if (definition == null || definition.version() != VERSION) {
            throw new ValidationException("Unsupported recoil plan version", "不支持此曲线方案版本");
        }
        List<Curve> curves = definition.curves();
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
        var ids = new HashSet<String>();
        var byOrder = new TreeMap<Integer, List<Group>>();
        for (int i = 0; i < curves.size(); i++) {
            Curve curve = curves.get(i);
            validate(curve);
            if (!ids.add(curve.id())) {
                throw invalid(curve, "duplicate curve ID", "曲线标识重复");
            }
            List<WeightedPivot> weights = resolvePivots(curve, pivots);
            List<Group> groups = byOrder.computeIfAbsent(curve.order(), order -> new ArrayList<>());
            if (!groups.isEmpty() && groups.getFirst().target() != curve.target()) {
                throw invalid(curve, "order " + curve.order() + " already uses a different target",
                        "顺序 " + curve.order() + " 已用于不同的变换目标");
            }
            // Keep different pivot sequences in curve order when they share an execution order.
            if (groups.isEmpty() || !groups.getLast().pivots().equals(weights)) {
                groups.add(new Group(curve.order(), curve.target(), weights, new ArrayList<>()));
            }
            groups.getLast().curveIndices().add(i);
        }
        return new RecoilPlan(definition, byOrder.values().stream().flatMap(List::stream)
                .map(group -> new Group(group.order(), group.target(), group.pivots(),
                        List.copyOf(group.curveIndices())))
                .toList());
    }

    private static List<WeightedPivot> resolvePivots(Curve curve, HashMap<String, Pivot> pivots) {
        List<PivotWeight> weights = curve.pivotWeights();
        if (curve.target() == Target.TRANSLATION) {
            if (!weights.isEmpty()) {
                throw invalid(curve, "pivot weights require a rotation target", "枢轴权重仅适用于旋转曲线");
            }
            return List.of();
        }
        if (weights.isEmpty() || weights.size() > MAX_PIVOTS_PER_CURVE) {
            throw invalid(curve, "expected 1–" + MAX_PIVOTS_PER_CURVE + " pivots",
                    "旋转曲线须选择 1–" + MAX_PIVOTS_PER_CURVE + " 个枢轴");
        }
        var selected = new HashSet<String>();
        var resolved = new ArrayList<WeightedPivot>();
        for (PivotWeight weight : weights) {
            Pivot pivot = pivots.get(weight.pivotId());
            if (pivot == null) {
                throw invalid(curve, "unknown pivot " + weight.pivotId(), "找不到枢轴 " + weight.pivotId());
            }
            if (!selected.add(pivot.id())) {
                throw invalid(curve, "duplicate pivot " + pivot.id(), "枢轴重复 · " + pivot.id());
            }
            if (!Float.isFinite(weight.coefficient())) {
                throw invalid(curve, "pivot coefficients must be finite", "枢轴系数须为有限数值");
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

    private static void validate(Curve curve) {
        if (curve.id() == null || !curve.id().matches("[a-z0-9_./-]{1,48}")) {
            throw invalid(curve, "use a stable ID with 1–48 lowercase letters, digits or _./-",
                    "曲线标识须为 1–48 个小写字母、数字或 _./-");
        }
        if (curve.target() == null || curve.interpolation() == null || curve.eventPolicy() == null) {
            throw invalid(curve, "invalid target, interpolation or event policy", "变换目标、插值或事件策略无效");
        }
        for (int axis = 0; axis < 3; axis++) {
            validateAxis(curve, axis);
        }
        Timing timing = curve.timing();
        if (timing == null || timing.mapping() == null ||
                !inRange(timing.activeEnd(), 0f, MAX_TIME)
                || !inRange(timing.activeIntervals(), .05f, 12f)
                || !inRange(timing.recoveryIntervals(), .05f, 12f)) {
            throw invalid(curve, "invalid time mapping", "时间映射参数无效");
        }
        if (timing.mapping() == TimeMapping.SHOT_INTERVAL
                && !(timing.activeEnd() > 0f && timing.activeEnd() < curve.endTime())) {
            throw invalid(curve, "active end must be between zero and the latest axis endpoint for shot-interval mapping",
                    "按射击间隔映射时，起效末点须晚于零且早于三轴最晚的终点");
        }
        Variables variables = curve.variables();
        if (variables == null || variables.distribution() == null || !bounded(variables.gain(), 8f)
                || !bounded(variables.spread(), 8f) || !inRange(variables.adsGain(), 0f, 4f)
                || !inRange(curve.decayPerSecond(), 0f, 120f)
                || !inRange(curve.ballisticGain(), 0f, 1f)) {
            throw invalid(curve, "invalid gain, random spread, ADS scale, decay or ballistic gain",
                    "增益、随机幅度、瞄准增益、衰减或弹道增益无效");
        }
        if (curve.target() != Target.ROTATION && curve.ballisticGain() != 0f) {
            throw invalid(curve, "ballistic gain applies only to rotation", "弹道增益仅适用于旋转曲线");
        }
    }

    private static void validateAxis(Curve curve, int axis) {
        String prefix = "XYZ".charAt(axis) + " · ";
        AxisCurve track = curve.axis(axis);
        if (track == null || track.nodes().size() < 2 || track.nodes().size() > MAX_NODES) {
            throw invalid(curve, prefix + "expected 2–" + MAX_NODES + " nodes",
                    prefix + "此轴须包含 2–" + MAX_NODES + " 个节点");
        }
        List<Node> nodes = track.nodes();
        float previous = -1f;
        for (Node node : nodes) {
            if (!inRange(node.time(), 0f, MAX_TIME) || node.time() - previous < MIN_NODE_SPACING) {
                throw invalid(curve, prefix + "node times must increase within [0, " + MAX_TIME + "] seconds",
                        prefix + "节点时间须在 0–" + MAX_TIME + " 秒内严格递增");
            }
            if (!inRange(node.value(), -360f, 360f) || !inRange(slope(node.tangentIn()), -2000f, 2000f)
                    || !inRange(slope(node.tangentOut()), -2000f, 2000f)) {
                throw invalid(curve, prefix + "node values or tangents are outside the editable range",
                        prefix + "节点数值或切线超出允许范围");
            }
            previous = node.time();
        }
        if (nodes.getFirst().value() != 0f || nodes.getLast().value() != 0f) {
            throw invalid(curve, prefix + "start and end at zero to avoid jumps outside the curve",
                    prefix + "首尾节点须为零，以免姿态跳变");
        }
    }

    private static boolean bounded(Vec v, float max) {
        return v != null && inRange(v.x(), -max, max) && inRange(v.y(), -max, max) && inRange(v.z(), -max, max);
    }

    private static boolean inRange(float value, float min, float max) {
        return value >= min && value <= max;
    }

    private static ValidationException invalid(Curve curve, String english, String chinese) {
        return new ValidationException(Objects.toString(curve.id(), "(unnamed curve)") + ": " + english,
                Objects.toString(curve.id(), "未命名曲线") + " · " + chinese);
    }

    static final class ValidationException extends IllegalArgumentException {
        final String chinese;

        ValidationException(String english, String chinese) {
            super(english);
            this.chinese = chinese;
        }
    }

    /** Samples the authored curve in seconds. Used by both the runtime and the editor. */
    public static float sample(Curve curve, double seconds, int axis) {
        List<Node> nodes = curve.axis(axis).nodes();
        if (seconds < nodes.getFirst().time() || seconds > nodes.getLast().time()) {
            return 0f;
        }
        int low = 0;
        int high = nodes.size() - 1;
        while (high - low > 1) {
            int middle = (low + high) >>> 1;
            if (seconds < nodes.get(middle).time()) {
                high = middle;
            } else {
                low = middle;
            }
        }
        Node from = nodes.get(low);
        Node to = nodes.get(high);
        float duration = to.time() - from.time();
        float t = (float) ((seconds - from.time()) / duration);
        float a = from.value();
        float b = to.value();
        Interpolation interpolation = from.interpolation() == null ? curve.interpolation() : from.interpolation();
        if (interpolation == Interpolation.BEZIER) {
            float u = 1f - t;
            float p1 = a + slope(from.tangentOut()) * duration / 3f;
            float p2 = b - slope(to.tangentIn()) * duration / 3f;
            return u * u * u * a + 3f * u * u * t * p1 + 3f * u * t * t * p2 + t * t * t * b;
        }
        float weight = switch (interpolation) {
            case LINEAR -> t;
            case SMOOTH -> t * t * (3f - 2f * t);
            case S_CURVE -> t * t * t * (t * (6f * t - 15f) + 10f);
            case BEZIER -> throw new AssertionError();
        };
        return a + (b - a) * weight;
    }

    private static float slope(Float tangent) {
        return tangent == null ? 0f : tangent;
    }
}
