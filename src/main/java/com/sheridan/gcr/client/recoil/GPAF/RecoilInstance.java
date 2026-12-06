package com.sheridan.gcr.client.recoil.GPAF;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.*;

public final class RecoilInstance {
    private static final int MAX_EVENTS_PER_AXIS = 64;

    private final RecoilPlan plan;
    private final List<List<Event>> events;

    private record Event(long startNanos, double activeSeconds, double durationSeconds, float gain) {}
    public record BallisticKick(float pitch, float yaw) {
        public static final BallisticKick ZERO = new BallisticKick(0f, 0f);
    }

    public static final class Sample {
        private final float[] values;
        private float pitch;
        private float yaw;

        public Sample() {
            values = new float[RecoilPlan.MAX_CURVES * Axis.values().length * 3];
        }

        public float value(int group, int axis) {
            return values[group * 3 + axis];
        }

        public BallisticKick ballisticKick() {
            return new BallisticKick(pitch, yaw);
        }
    }

    public RecoilInstance(RecoilPlan plan) {
        this(plan, plan.channels().stream().<List<Event>>map(channel -> List.of()).toList());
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
        List<RecoilPlan.Channel> channels = plan.channels();
        var next = new ArrayList<List<Event>>(channels.size());
        var random = new Random(seed);
        for (int i = 0; i < channels.size(); i++) {
            AxisCurve track = channels.get(i).track();
            Event event = newEvent(track, now, intervalSeconds, ads, random);
            if (track.eventPolicy() == EventPolicy.SINGLE) {
                next.add(List.of(event));
                continue;
            }
            List<Event> previous = events.get(i);
            var queue = new ArrayList<Event>(previous.size() + 1);
            for (int j = Math.max(0, previous.size() + 1 - MAX_EVENTS_PER_AXIS); j < previous.size(); j++) {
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

    private static Event newEvent(AxisCurve track, long now, double interval, float ads, Random random) {
        Timing timing = track.timing();
        double active = timing.activeEnd();
        double duration = track.endTime();
        if (timing.mapping() == TimeMapping.SHOT_INTERVAL) {
            active = timing.activeIntervals() * interval;
            duration = active + timing.recoveryIntervals() * interval;
        }
        Variables variables = track.variables();
        float adsGain = 1f + (variables.adsGain() - 1f) * ads;
        float value = variables.distribution() == Distribution.UNIFORM
                ? random.nextFloat() * 2f - 1f
                : (float) Math.clamp(random.nextGaussian(), -4d, 4d);
        float gain = (variables.gain() + value * variables.spread()) * adsGain;
        return new Event(now, active, duration, gain);
    }

    /** Samples elapsed real time and never mutates the event snapshot. The caller owns its output buffer. */
    public void sample(long now, Sample output) {
        output.pitch = 0f;
        output.yaw = 0f;
        List<RecoilPlan.Channel> channels = plan.channels();
        List<RecoilPlan.Group> groups = plan.groups();
        for (int i = 0; i < groups.size(); i++) {
            int offset = i * 3;
            output.values[offset] = 0f;
            output.values[offset + 1] = 0f;
            output.values[offset + 2] = 0f;
            List<Integer> indices = groups.get(i).axisIndices();
            for (int j = 0; j < indices.size(); j++) {
                int index = indices.get(j);
                RecoilPlan.Channel channel = channels.get(index);
                Axis axis = channel.axis();
                AxisCurve track = channel.track();
                List<Event> history = events.get(index);
                for (int k = 0; k < history.size(); k++) {
                    Event event = history.get(k);
                    double elapsed = age(now, event);
                    if (elapsed < 0d || elapsed >= event.durationSeconds()) {
                        continue;
                    }
                    float decay = track.decayPerSecond() == 0f ? 1f
                            : (float) Math.exp(-elapsed * track.decayPerSecond());
                    float value = axisValue(track, event, elapsed) * decay;
                    output.values[offset + axis.component()] += value;
                    // Model +X lifts a muzzle facing -Z. Minecraft's positive pitch points down.
                    if (axis == Axis.RX) {
                        output.pitch -= value * track.ballisticGain();
                    } else if (axis == Axis.RY) {
                        output.yaw -= value * track.ballisticGain();
                    }
                }
            }
        }
    }

    private static double age(long now, Event event) {
        return (now - event.startNanos()) * 1e-9;
    }

    private static float axisValue(AxisCurve track, Event event, double elapsed) {
        Timing timing = track.timing();
        double time = elapsed;
        if (timing.mapping() == TimeMapping.SHOT_INTERVAL) {
            if (elapsed < event.activeSeconds()) {
                time = elapsed / event.activeSeconds() * timing.activeEnd();
            } else {
                double recovery = (elapsed - event.activeSeconds()) / (event.durationSeconds() - event.activeSeconds());
                time = timing.activeEnd() + recovery * Math.max(0d, track.endTime() - timing.activeEnd());
            }
        }
        return RecoilPlan.sample(track.nodes(), track.interpolation(), time) * event.gain();
    }
}
