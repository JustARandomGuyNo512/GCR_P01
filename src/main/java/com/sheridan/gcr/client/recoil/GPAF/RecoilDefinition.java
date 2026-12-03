package com.sheridan.gcr.client.recoil.GPAF;

import java.util.List;

public record RecoilDefinition(int version, List<Pivot> pivots, List<Curve> curves) {
    public static final int VERSION = 2;
    public static final Pivot ORIGIN = new Pivot("origin", "", PivotType.MODEL, Vec.ZERO, null);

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

    public record Pivot(String id, String name, PivotType type, Vec offset, String boneName) {}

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
    public record Node(float time, Vec value, Interpolation interpolation, Vec tangentIn, Vec tangentOut) {}

    // In SHOT_INTERVAL mode, active and recovery lengths are given separately in shot intervals.
    public record Timing(TimeMapping mapping, float activeEnd, float activeIntervals, float recoveryIntervals) {}

    // Per-axis multiplier = gain + spread * random. ADS gain multiplies those values at shot time.
    public record Variables(Vec gain, Vec spread, Distribution distribution, float adsGain) {}

    public record Curve(String id, Target target, int order, String pivotId, List<Node> nodes,
                        Interpolation interpolation, EventPolicy eventPolicy, float decayPerSecond,
                        Timing timing, Variables variables, float ballisticGain) {
        public Curve {
            nodes = List.copyOf(nodes);
        }
    }
}
