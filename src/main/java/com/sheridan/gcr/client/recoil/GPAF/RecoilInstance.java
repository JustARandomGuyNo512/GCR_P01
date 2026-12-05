package com.sheridan.gcr.client.recoil.GPAF;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.*;

public final class RecoilInstance {
    private static final int MAX_EVENTS_PER_CURVE = 64;

    private final RecoilPlan plan;
    private final List<List<Event>> events;

    private record Event(long startNanos, double activeSeconds, double durationSeconds, Vec target) {}
    public record BallisticKick(float pitch, float yaw) {
        public static final BallisticKick ZERO = new BallisticKick(0f, 0f);
    }

    public static final class Sample {
        private final float[] values;
        private float pitch;
        private float yaw;

        public Sample() {
            values = new float[RecoilPlan.MAX_CURVES * 3];
        }

        public float value(int group, int axis) {
            return values[group * 3 + axis];
        }

        public BallisticKick ballisticKick() {
            return new BallisticKick(pitch, yaw);
        }
    }

    public RecoilInstance(RecoilPlan plan) {
        this(plan, plan.definition().curves().stream().<List<Event>>map(curve -> List.of()).toList());
    }

    private RecoilInstance(RecoilPlan plan, List<List<Event>> events) {
        this.plan = plan;
        this.events = events;
    }

    public RecoilPlan plan() {
        return plan;
    }

    /** Returns a new immutable snapshot containing the shot. Queue overflow discards the oldest event. */
    public RecoilInstance onShoot(long now, double intervalSeconds, float ads, long seed) {
        List<Curve> curves = plan.definition().curves();
        var next = new ArrayList<List<Event>>(curves.size());
        var random = new Random(seed);
        for (int i = 0; i < curves.size(); i++) {
            Curve curve = curves.get(i);
            Event event = newEvent(curve, now, intervalSeconds, ads, random);
            if (curve.eventPolicy() == EventPolicy.SINGLE) {
                next.add(List.of(event));
                continue;
            }
            List<Event> previous = events.get(i);
            var queue = new ArrayList<Event>(previous.size() + 1);
            for (int j = Math.max(0, previous.size() + 1 - MAX_EVENTS_PER_CURVE); j < previous.size(); j++) {
                Event old = previous.get(j);
                if (age(now, old) < old.durationSeconds()) {
                    queue.add(old);
                }
            }
            queue.add(event);
            next.add(List.copyOf(queue));
        }
        return new RecoilInstance(plan, List.copyOf(next));
    }

    private static Event newEvent(Curve curve, long now, double interval, float ads, Random random) {
        Timing timing = curve.timing();
        double active = timing.activeEnd();
        double duration = curve.endTime();
        if (timing.mapping() == TimeMapping.SHOT_INTERVAL) {
            active = timing.activeIntervals() * interval;
            duration = active + timing.recoveryIntervals() * interval;
        }
        Variables v = curve.variables();
        float adsGain = 1f + (v.adsGain() - 1f) * ads;
        Vec target = new Vec(shotGain(v, 0, random) * adsGain, shotGain(v, 1, random) * adsGain,
                shotGain(v, 2, random) * adsGain);
        return new Event(now, active, duration, target);
    }

    private static float shotGain(Variables v, int axis, Random random) {
        float value = v.distribution() == Distribution.UNIFORM
                ? random.nextFloat() * 2f - 1f
                : (float) Math.clamp(random.nextGaussian(), -4d, 4d);
        return v.gain().component(axis) + value * v.spread().component(axis);
    }

    /** Samples elapsed real time and never mutates the event snapshot. The caller owns its output buffer. */
    public void sample(long now, Sample output) {
        output.pitch = 0f;
        output.yaw = 0f;
        List<Curve> curves = plan.definition().curves();
        List<RecoilPlan.Group> groups = plan.groups();
        for (int i = 0; i < groups.size(); i++) {
            float x = 0f;
            float y = 0f;
            float z = 0f;
            List<Integer> indices = groups.get(i).curveIndices();
            for (int j = 0; j < indices.size(); j++) {
                int index = indices.get(j);
                Curve curve = curves.get(index);
                List<Event> history = events.get(index);
                for (int k = 0; k < history.size(); k++) {
                    Event event = history.get(k);
                    double elapsed = age(now, event);
                    if (elapsed < 0d || elapsed >= event.durationSeconds()) {
                        continue;
                    }
                    float decay = curve.decayPerSecond() == 0f ? 1f
                            : (float) Math.exp(-elapsed * curve.decayPerSecond());
                    float pitch = axisValue(curve, event, elapsed, 0) * decay;
                    float yaw = axisValue(curve, event, elapsed, 1) * decay;
                    x += pitch;
                    y += yaw;
                    z += axisValue(curve, event, elapsed, 2) * decay;
                    // Model +X lifts a muzzle facing -Z. Minecraft's positive pitch points down.
                    output.pitch -= pitch * curve.ballisticGain();
                    output.yaw -= yaw * curve.ballisticGain();
                }
            }
            output.values[i * 3] = x;
            output.values[i * 3 + 1] = y;
            output.values[i * 3 + 2] = z;
        }
    }

    private static double age(long now, Event event) {
        return (now - event.startNanos()) * 1e-9;
    }

    private static float axisValue(Curve curve, Event event, double elapsed, int axis) {
        AxisCurve track = curve.axis(axis);
        if (!track.enabled()) {
            return 0f;
        }
        Timing timing = curve.timing();
        double time = elapsed;
        if (timing.mapping() == TimeMapping.SHOT_INTERVAL) {
            if (elapsed < event.activeSeconds()) {
                time = elapsed / event.activeSeconds() * timing.activeEnd();
            } else {
                double recovery = (elapsed - event.activeSeconds()) / (event.durationSeconds() - event.activeSeconds());
                time = timing.activeEnd() + recovery * Math.max(0d, track.endTime() - timing.activeEnd());
            }
        }
        return RecoilPlan.sample(curve, time, axis) * event.target().component(axis);
    }
}
