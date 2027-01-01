package com.sheridan.gcr.client.recoil.GPAF;

import com.sheridan.gcr.client.recoil.GPAF.expression.NumericExpression;
import org.joml.Vector2f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Random;
import java.util.function.ToDoubleFunction;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.*;

public final class RecoilInstance {
    private static final int MAX_EVENTS_PER_AXIS = 64;

    private final RecoilPlan plan;
    private final List<List<Event>> events;

    private record Event(long startNanos, double activeSeconds, double durationSeconds, double timeScale, double gain) {}
    private record VariableKey(String namespace, String name) {}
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
        return onShoot(now, intervalSeconds, ads, seed, true, true);
    }

    RecoilInstance onShoot(long now, double intervalSeconds, float ads, long seed,
                           boolean triggerGun, boolean triggerCamera) {
        if (!triggerGun && !triggerCamera) {
            return this;
        }
        List<RecoilPlan.Channel> channels = plan.channels();
        var next = new ArrayList<List<Event>>(channels.size());
        var random = new Random(seed);
        var values = new HashMap<VariableKey, Double>();
        var compoundValues = new HashMap<String, Double>();
        ToDoubleFunction<NumericExpression.Reference> variableValue = new ToDoubleFunction<>() {
            @Override
            public double applyAsDouble(NumericExpression.Reference ref) {
                return switch (ref) {
                    case NumericExpression.Reference.Variable v -> {
                        var key = new VariableKey(v.namespace(), v.variableName());
                        Double cached = values.get(key);
                        if (cached != null) {
                            yield cached;
                        }
                        double computed = plan.value(key.namespace(), key.name());
                        values.put(key, computed);
                        yield computed;
                    }
                    case NumericExpression.Reference.Compound c -> {
                        Double cached = compoundValues.get(c.name());
                        if (cached != null) {
                            yield cached;
                        }
                        double computed = plan.compoundExpression(c.name()).evaluate(this);
                        compoundValues.put(c.name(), computed);
                        yield computed;
                    }
                };
            }
        };
        for (int i = 0; i < channels.size(); i++) {
            boolean camera = plan.isCameraChannel(i);
            if ((camera && !triggerCamera) || (!camera && !triggerGun)) {
                next.add(events.get(i));
                continue;
            }
            var channel = channels.get(i);
            AxisCurve track = channel.track();
            Event event = newEvent(channel, now, intervalSeconds, ads, random, variableValue);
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

    private static Event newEvent(RecoilPlan.Channel channel, long now, double interval, float ads, Random random,
                                  ToDoubleFunction<NumericExpression.Reference> values) {
        AxisCurve track = channel.track();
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
        double gain = channel.amplitude() == null ? (variables.gain() + value * variables.spread()) * adsGain
                : evaluate(channel.amplitude(), values, false);
        double timeScale = evaluate(channel.timeScale(), values, true);
        if (!(duration * timeScale > 0d) || !Double.isFinite(duration * timeScale)) {
            timeScale = 1d;
        }
        return new Event(now, active * timeScale, duration * timeScale, timeScale, gain);
    }

    private static double evaluate(NumericExpression expression, ToDoubleFunction<NumericExpression.Reference> values,
                                   boolean timeScale) {
        try {
            return RecoilPlan.validateCoefficient(expression.evaluate(values), timeScale);
        } catch (RuntimeException e) {
            // A live provider or expression can fail for one event. Use an identity coefficient for that event.
            return 1d;
        }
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
                float value = sampleChannel(now, track, events.get(index));
                int component = offset + axis.component();
                output.values[component] = addFinite(output.values[component], value);
                // Model +X lifts a muzzle facing -Z. Minecraft's positive pitch points down.
                if (axis == Axis.RX) {
                    output.pitch = addFinite(output.pitch, -value * track.ballisticGain());
                } else if (axis == Axis.RY) {
                    output.yaw = addFinite(output.yaw, -value * track.ballisticGain());
                }
            }
        }
    }

    /** Samples camera view speed and view transform (rx, ry in degrees) without mutating the snapshot. */
    public void sampleCameraView(long now, Vector2f speedOut, Vector2f transOut) {
        speedOut.zero();
        transOut.zero();
        sampleCameraAxes(now, plan.cameraSpeedChannels(), speedOut);
        sampleCameraAxes(now, plan.cameraTransformChannels(), transOut);
    }

    private void sampleCameraAxes(long now, List<Integer> indices, Vector2f output) {
        List<RecoilPlan.Channel> channels = plan.channels();
        for (int i = 0; i < indices.size(); i++) {
            int index = indices.get(i);
            RecoilPlan.Channel channel = channels.get(index);
            float value = sampleChannel(now, channel.track(), events.get(index));
            if (channel.axis() == Axis.RX) {
                output.x = addFinite(output.x, value);
            } else if (channel.axis() == Axis.RY) {
                output.y = addFinite(output.y, value);
            }
        }
    }

    /** Samples camera poseStack transform groups without mutating the snapshot. */
    public void sampleCameraTransform(long now, Sample output) {
        List<RecoilPlan.Channel> channels = plan.channels();
        List<RecoilPlan.Group> groups = plan.cameraGroups();
        for (int i = 0; i < groups.size(); i++) {
            int offset = i * 3;
            output.values[offset] = 0f;
            output.values[offset + 1] = 0f;
            output.values[offset + 2] = 0f;
            List<Integer> indices = groups.get(i).axisIndices();
            for (int j = 0; j < indices.size(); j++) {
                int index = indices.get(j);
                RecoilPlan.Channel channel = channels.get(index);
                float value = sampleChannel(now, channel.track(), events.get(index));
                int component = offset + channel.axis().component();
                output.values[component] = addFinite(output.values[component], value);
            }
        }
    }

    private static float sampleChannel(long now, AxisCurve track, List<Event> history) {
        float total = 0f;
        for (int k = 0; k < history.size(); k++) {
            Event event = history.get(k);
            double elapsed = age(now, event);
            if (elapsed < 0d || elapsed >= event.durationSeconds()) {
                continue;
            }
            float decay = track.decayPerSecond() == 0f ? 1f
                    : (float) Math.exp(-elapsed * track.decayPerSecond());
            float value = axisValue(track, event, elapsed) * decay;
            if (Float.isFinite(value)) {
                total = addFinite(total, value);
            }
        }
        return total;
    }

    private static float addFinite(float total, float value) {
        float sum = total + value;
        return Float.isFinite(sum) ? sum : total;
    }

    private static double age(long now, Event event) {
        return (now - event.startNanos()) * 1e-9;
    }

    private static float axisValue(AxisCurve track, Event event, double elapsed) {
        Timing timing = track.timing();
        double time = elapsed / event.timeScale();
        if (timing.mapping() == TimeMapping.SHOT_INTERVAL) {
            if (elapsed < event.activeSeconds()) {
                time = elapsed / event.activeSeconds() * timing.activeEnd();
            } else {
                double recovery = (elapsed - event.activeSeconds()) / (event.durationSeconds() - event.activeSeconds());
                time = timing.activeEnd() + recovery * Math.max(0d, track.endTime() - timing.activeEnd());
            }
        }
        return (float) (track.sample(time) * event.gain());
    }
}
