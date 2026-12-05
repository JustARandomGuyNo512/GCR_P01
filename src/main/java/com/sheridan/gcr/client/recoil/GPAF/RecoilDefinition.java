package com.sheridan.gcr.client.recoil.GPAF;

import java.util.List;

public record RecoilDefinition(int version, List<Pivot> pivots, List<Curve> curves) {
    public static final int VERSION = 5;
    public static final Pivot ORIGIN = new Pivot("origin", "", PivotType.MODEL, Vec.ZERO, null);
    public static final PivotWeight ORIGIN_WEIGHT = new PivotWeight(ORIGIN.id(), 1f);

    public RecoilDefinition {
        pivots = List.copyOf(pivots);
        curves = List.copyOf(curves);
    }

    public enum Target { ROTATION, TRANSLATION }
    public enum EventPolicy { SINGLE, QUEUE }
    public enum TimeMapping { NATIVE, SHOT_INTERVAL }
    public enum Distribution { UNIFORM, GAUSSIAN }
    public enum Interpolation { LINEAR, SMOOTH, S_CURVE, BEZIER }
    public enum PivotType { MODEL, BONE }

    public record AxisVisibility(boolean x, boolean y, boolean z) {
        public static final AxisVisibility ALL = new AxisVisibility(true, true, true);

        public boolean isVisible(int axis) {
            return switch (axis) {
                case 0 -> x;
                case 1 -> y;
                case 2 -> z;
                default -> throw new IllegalArgumentException("Invalid axis " + axis);
            };
        }

        public AxisVisibility withAxis(int axis, boolean shown) {
            return switch (axis) {
                case 0 -> new AxisVisibility(shown, y, z);
                case 1 -> new AxisVisibility(x, shown, z);
                case 2 -> new AxisVisibility(x, y, shown);
                default -> throw new IllegalArgumentException("Invalid axis " + axis);
            };
        }
    }

    public record Pivot(String id, String name, PivotType type, Vec offset, String boneName) {}

    public record PivotWeight(String pivotId, float coefficient) {}

    public record Vec(float x, float y, float z) {
        public static final Vec ZERO = new Vec(0, 0, 0);
        public static final Vec ONE = new Vec(1, 1, 1);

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

    public record AxisCurve(boolean enabled, List<Node> nodes) {
        public AxisCurve {
            nodes = List.copyOf(nodes);
        }

        public float endTime() {
            return nodes.getLast().time();
        }
    }

    // In SHOT_INTERVAL mode, active and recovery lengths are given separately in shot intervals.
    public record Timing(TimeMapping mapping, float activeEnd, float activeIntervals, float recoveryIntervals) {}

    // Per-axis multiplier = gain + spread * random. ADS gain multiplies those values at shot time.
    public record Variables(Vec gain, Vec spread, Distribution distribution, float adsGain) {}

    public record Curve(String id, Target target, int order, List<PivotWeight> pivotWeights, AxisCurve x, AxisCurve y, AxisCurve z,
                        Interpolation interpolation, EventPolicy eventPolicy, float decayPerSecond,
                        Timing timing, Variables variables, float ballisticGain, AxisVisibility visibleAxes) {
        public Curve {
            pivotWeights = List.copyOf(pivotWeights);
            visibleAxes = visibleAxes == null ? AxisVisibility.ALL : visibleAxes;
        }

        public AxisCurve axis(int axis) {
            return switch (axis) {
                case 0 -> x;
                case 1 -> y;
                case 2 -> z;
                default -> throw new IllegalArgumentException("Invalid axis " + axis);
            };
        }

        public float endTime() {
            return Math.max(x.endTime(), Math.max(y.endTime(), z.endTime()));
        }
    }
}
