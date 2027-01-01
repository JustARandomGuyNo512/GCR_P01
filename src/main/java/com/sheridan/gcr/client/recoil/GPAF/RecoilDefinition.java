package com.sheridan.gcr.client.recoil.GPAF;

import com.sheridan.gcr.client.recoil.GPAF.alias.AliasScope;
import com.sheridan.gcr.client.recoil.GPAF.alias.CompoundVariable;
import com.sheridan.gcr.client.recoil.GPAF.curve.CurveAxis;

import java.util.List;
import java.util.Locale;

public record RecoilDefinition(int version, List<Pivot> pivots, List<Curve> curves,
                               List<Curve> cameraCurves, AliasScope globalAliases,
                               List<CompoundVariable> compoundVariables,
                               boolean finalized, String activePreset) {
    public static final int VERSION = 6;
    public static final Pivot ORIGIN = new Pivot("origin", "", PivotType.MODEL, Vec.ZERO, null);
    public static final PivotWeight ORIGIN_WEIGHT = new PivotWeight(ORIGIN.id(), 1f);

    public RecoilDefinition {
        pivots = pivots == null ? List.of() : List.copyOf(pivots);
        curves = curves == null ? List.of() : List.copyOf(curves);
        cameraCurves = cameraCurves == null ? List.of() : cameraCurves.stream()
                .map(curve -> curve.cameraTarget() == null ? curve.withCameraTarget(CameraTarget.VIEW_SPEED) : curve)
                .toList();
        globalAliases = globalAliases == null ? AliasScope.EMPTY : globalAliases;
        compoundVariables = compoundVariables == null ? List.of() : List.copyOf(compoundVariables);
        activePreset = !finalized || activePreset == null || activePreset.isBlank() ? null : activePreset;
    }

    public RecoilDefinition(int version, List<Pivot> pivots, List<Curve> curves,
                            List<Curve> cameraCurves, AliasScope globalAliases, boolean finalized, String activePreset) {
        this(version, pivots, curves, cameraCurves, globalAliases, List.of(), finalized, activePreset);
    }

    public RecoilDefinition(int version, List<Pivot> pivots, List<Curve> curves,
                            List<Curve> cameraCurves, AliasScope globalAliases, boolean finalized) {
        this(version, pivots, curves, cameraCurves, globalAliases, List.of(), finalized, null);
    }

    public RecoilDefinition(int version, List<Pivot> pivots, List<Curve> curves,
                            List<Curve> cameraCurves, AliasScope globalAliases) {
        this(version, pivots, curves, cameraCurves, globalAliases, List.of(), false, null);
    }

    public RecoilDefinition(int version, List<Pivot> pivots, List<Curve> curves, AliasScope globalAliases) {
        this(version, pivots, curves, List.of(), globalAliases, List.of(), false, null);
    }

    public RecoilDefinition(int version, List<Pivot> pivots, List<Curve> curves) {
        this(version, pivots, curves, List.of(), AliasScope.EMPTY, List.of(), false, null);
    }

    public enum Target { ROTATION, TRANSLATION }
    public enum CameraTarget {
        VIEW_SPEED, VIEW_TRANSFORM, CAMERA_TRANSFORM;

        public boolean allows(Axis axis) {
            return this == CAMERA_TRANSFORM || axis == Axis.RX || axis == Axis.RY;
        }
    }
    public enum EventPolicy { SINGLE, QUEUE }
    public enum TimeMapping { NATIVE, SHOT_INTERVAL }
    public enum Distribution { UNIFORM, GAUSSIAN }
    public enum Interpolation { LINEAR, SMOOTH, S_CURVE, BEZIER }
    public enum PivotType { MODEL, BONE }

    public enum Axis {
        TX(Target.TRANSLATION, 0), TY(Target.TRANSLATION, 1), TZ(Target.TRANSLATION, 2),
        RX(Target.ROTATION, 0), RY(Target.ROTATION, 1), RZ(Target.ROTATION, 2);

        private final Target target;
        private final int component;

        Axis(Target target, int component) {
            this.target = target;
            this.component = component;
        }

        public Target target() {
            return target;
        }

        public int component() {
            return component;
        }

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public record Pivot(String id, String name, PivotType type, Vec offset, String boneName) {}

    public record PivotWeight(String pivotId, float coefficient) {}

    public record Vec(float x, float y, float z) {
        public static final Vec ZERO = new Vec(0, 0, 0);

        public float component(int axis) {
            return switch (axis) {
                case 0 -> x;
                case 1 -> y;
                case 2 -> z;
                default -> throw new IllegalArgumentException("Invalid axis " + axis);
            };
        }

        public Vec withComponent(int axis, float value) {
            return switch (axis) {
                case 0 -> new Vec(value, y, z);
                case 1 -> new Vec(x, value, z);
                case 2 -> new Vec(x, y, value);
                default -> throw new IllegalArgumentException("Invalid axis " + axis);
            };
        }
    }

    // Tangents are slopes in value per curve-second. Interpolation overrides the outgoing segment.
    public record Node(float time, float value, Interpolation interpolation, Float tangentIn, Float tangentOut) {}

    public record AxisCurve(boolean enabled, boolean visible, List<Node> nodes, int order, List<PivotWeight> pivotWeights,
                            Interpolation interpolation, EventPolicy eventPolicy, float decayPerSecond,
                            Timing timing, Variables variables, float ballisticGain, Coefficients coefficients) implements CurveAxis {
        public AxisCurve {
            nodes = List.copyOf(nodes);
            pivotWeights = List.copyOf(pivotWeights);
            coefficients = coefficients == null ? Coefficients.LEGACY : coefficients;
        }

        public AxisCurve(boolean enabled, boolean visible, List<Node> nodes, int order, List<PivotWeight> pivotWeights,
                         Interpolation interpolation, EventPolicy eventPolicy, float decayPerSecond,
                         Timing timing, Variables variables, float ballisticGain) {
            this(enabled, visible, nodes, order, pivotWeights, interpolation, eventPolicy, decayPerSecond,
                    timing, variables, ballisticGain, Coefficients.LEGACY);
        }
    }

    public record Coefficients(String amplitude, String timeScale) {
        public static final Coefficients DEFAULT = new Coefficients("1", "1");
        // A missing amplitude in old projects continues to use their authored gain settings.
        private static final Coefficients LEGACY = new Coefficients(null, "1");
    }

    // In SHOT_INTERVAL mode, active and recovery lengths are given separately in shot intervals.
    public record Timing(TimeMapping mapping, float activeEnd, float activeIntervals, float recoveryIntervals) {}

    // Per-axis multiplier = gain + spread * random. ADS gain multiplies those values at shot time.
    public record Variables(float gain, float spread, Distribution distribution, float adsGain) {}

    public record Curve(String id, AxisCurve tx, AxisCurve ty, AxisCurve tz, AxisCurve rx, AxisCurve ry, AxisCurve rz,
                        AliasScope aliases, CameraTarget cameraTarget)
            implements com.sheridan.gcr.client.recoil.GPAF.curve.Curve<AxisCurve> {
        public Curve {
            aliases = aliases == null ? AliasScope.EMPTY : aliases;
        }

        public Curve(String id, AxisCurve tx, AxisCurve ty, AxisCurve tz, AxisCurve rx, AxisCurve ry, AxisCurve rz,
                     AliasScope aliases) {
            this(id, tx, ty, tz, rx, ry, rz, aliases, null);
        }

        public Curve(String id, AxisCurve tx, AxisCurve ty, AxisCurve tz, AxisCurve rx, AxisCurve ry, AxisCurve rz) {
            this(id, tx, ty, tz, rx, ry, rz, AliasScope.EMPTY, null);
        }

        public Curve withCameraTarget(CameraTarget target) {
            return new Curve(id, tx, ty, tz, rx, ry, rz, aliases, target);
        }

        @Override
        public AxisCurve axis(Axis axis) {
            return switch (axis) {
                case TX -> tx;
                case TY -> ty;
                case TZ -> tz;
                case RX -> rx;
                case RY -> ry;
                case RZ -> rz;
            };
        }
    }
}
