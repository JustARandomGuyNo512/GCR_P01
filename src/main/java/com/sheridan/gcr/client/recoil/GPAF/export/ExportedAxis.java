package com.sheridan.gcr.client.recoil.GPAF.export;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Simplified runtime axis container holding curve nodes, interpolation, timing and event policy.
 * Evaluates single or queued events without group/curve abstractions or locks.
 */
@OnlyIn(Dist.CLIENT)
public final class ExportedAxis {
    public static final int MAX_EVENTS = 64;

    public enum Interpolation { LINEAR, SMOOTH, S_CURVE, BEZIER }
    public enum EventPolicy { SINGLE, QUEUE }
    public enum TimeMapping { NATIVE, SHOT_INTERVAL }

    public record Node(float time, float value, Interpolation interpolation, Float tangentIn, Float tangentOut) {
        public Node(float time, float value) {
            this(time, value, null, null, null);
        }
    }

    private final String id;
    private volatile EventPolicy eventPolicy;
    private volatile List<Node> nodes = List.of();
    private volatile Interpolation interpolation = Interpolation.SMOOTH;
    private volatile float decayPerSecond = 0f;
    private volatile TimeMapping timeMapping = TimeMapping.NATIVE;
    private volatile float activeEnd = 0.1f;
    private volatile float activeIntervals = 1f;
    private volatile float recoveryIntervals = 1f;
    private volatile float ballisticGain = 0f;

    public ExportedAxis(String id, EventPolicy eventPolicy) {
        this.id = id;
        this.eventPolicy = eventPolicy == null ? EventPolicy.SINGLE : eventPolicy;
    }

    public String getId() {
        return id;
    }

    public EventPolicy getEventPolicy() {
        return eventPolicy;
    }

    public void setEventPolicy(EventPolicy eventPolicy) {
        if (eventPolicy != null) {
            this.eventPolicy = eventPolicy;
        }
    }

    public List<Node> getNodes() {
        return nodes;
    }

    public void setNodes(List<Node> nodes) {
        this.nodes = nodes == null ? List.of() : List.copyOf(nodes);
    }

    public Interpolation getInterpolation() {
        return interpolation;
    }

    public void setInterpolation(Interpolation interpolation) {
        if (interpolation != null) {
            this.interpolation = interpolation;
        }
    }

    public float getDecayPerSecond() {
        return decayPerSecond;
    }

    public void setDecayPerSecond(float decayPerSecond) {
        this.decayPerSecond = decayPerSecond;
    }

    public TimeMapping getTimeMapping() {
        return timeMapping;
    }

    public void setTimeMapping(TimeMapping timeMapping) {
        if (timeMapping != null) {
            this.timeMapping = timeMapping;
        }
    }

    public float getActiveEnd() {
        return activeEnd;
    }

    public void setActiveEnd(float activeEnd) {
        this.activeEnd = activeEnd;
    }

    public float getActiveIntervals() {
        return activeIntervals;
    }

    public void setActiveIntervals(float activeIntervals) {
        this.activeIntervals = activeIntervals;
    }

    public float getRecoveryIntervals() {
        return recoveryIntervals;
    }

    public void setRecoveryIntervals(float recoveryIntervals) {
        this.recoveryIntervals = recoveryIntervals;
    }

    public float getBallisticGain() {
        return ballisticGain;
    }

    public void setBallisticGain(float ballisticGain) {
        this.ballisticGain = ballisticGain;
    }

    public void apply(ExportedRecoilData.AxisData data) {
        if (data == null) {
            return;
        }
        setNodes(data.nodes());
        setInterpolation(data.interpolation());
        setDecayPerSecond(data.decay());
        setTimeMapping(data.mapping());
        setActiveEnd(data.activeEnd());
        setActiveIntervals(data.activeIntervals());
        setRecoveryIntervals(data.recoveryIntervals());
        setBallisticGain(data.ballisticGain());
    }

    public ExportedEvent createEvent(long now, double intervalSeconds, double timeScale, double amplitude) {
        List<Node> currentNodes = this.nodes;
        double duration = currentNodes.isEmpty() ? 0d : currentNodes.getLast().time();
        double active = this.activeEnd;
        if (this.timeMapping == TimeMapping.SHOT_INTERVAL) {
            active = this.activeIntervals * intervalSeconds;
            duration = active + this.recoveryIntervals * intervalSeconds;
        }
        double safeScale = Double.isFinite(timeScale) && timeScale > 0d ? timeScale : 1d;
        double scaledDuration = duration * safeScale;
        if (!(scaledDuration > 0d) || !Double.isFinite(scaledDuration)) {
            safeScale = 1d;
            scaledDuration = duration;
        }
        double safeAmplitude = Double.isFinite(amplitude) ? amplitude : 1d;
        return new ExportedEvent(now, active * safeScale, scaledDuration, safeScale, safeAmplitude);
    }

    /**
     * Publishes a shot event into the events map using immutable list replacement for lock-free cross-thread visibility.
     */
    public void dispatch(Map<ExportedAxis, List<ExportedEvent>> events, ExportedEvent event) {
        if (eventPolicy == EventPolicy.SINGLE) {
            events.put(this, List.of(event));
            return;
        }
        List<ExportedEvent> previous = events.get(this);
        if (previous == null || previous.isEmpty()) {
            events.put(this, List.of(event));
            return;
        }
        long now = event.startNanos();
        var queue = new ArrayList<ExportedEvent>(Math.min(previous.size() + 1, MAX_EVENTS));
        int start = Math.max(0, previous.size() + 1 - MAX_EVENTS);
        for (int i = start; i < previous.size(); i++) {
            ExportedEvent old = previous.get(i);
            if ((now - old.startNanos()) * 1e-9 < old.durationSeconds()) {
                queue.add(old);
            }
        }
        queue.add(event);
        events.put(this, List.copyOf(queue));
    }

    public float calc(long now, Map<ExportedAxis, List<ExportedEvent>> events) {
        return calc(now, events.get(this));
    }

    public float calc(long now, List<ExportedEvent> list) {
        if (list == null || list.isEmpty()) {
            return 0f;
        }
        return eventPolicy == EventPolicy.SINGLE
                ? calcSingle(now, list.getFirst())
                : calcQueue(now, list);
    }

    public float calcSingle(long now, ExportedEvent event) {
        if (event == null) {
            return 0f;
        }
        List<Node> currentNodes = this.nodes;
        if (currentNodes.size() < 2) {
            return 0f;
        }
        double elapsed = (now - event.startNanos()) * 1e-9;
        if (elapsed < 0d || elapsed >= event.durationSeconds()) {
            return 0f;
        }
        double time = elapsed / event.timeScale();
        if (this.timeMapping == TimeMapping.SHOT_INTERVAL) {
            if (elapsed < event.activeSeconds()) {
                time = elapsed / event.activeSeconds() * this.activeEnd;
            } else {
                double recovery = (elapsed - event.activeSeconds())
                        / (event.durationSeconds() - event.activeSeconds());
                double endTime = currentNodes.getLast().time();
                time = this.activeEnd + recovery * Math.max(0d, endTime - this.activeEnd);
            }
        }
        float value = (float) (sampleNodes(currentNodes, this.interpolation, time) * event.amplitude());
        float decay = this.decayPerSecond;
        if (decay != 0f) {
            value *= (float) Math.exp(-elapsed * decay);
        }
        return Float.isFinite(value) ? value : 0f;
    }

    public float calcQueue(long now, List<ExportedEvent> list) {
        if (list == null || list.isEmpty()) {
            return 0f;
        }
        float total = 0f;
        for (int i = 0; i < list.size(); i++) {
            float value = calcSingle(now, list.get(i));
            float sum = total + value;
            if (Float.isFinite(sum)) {
                total = sum;
            }
        }
        return total;
    }

    private static float sampleNodes(List<Node> nodes, Interpolation defaultInterpolation, double seconds) {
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
        Interpolation mode = from.interpolation() == null ? defaultInterpolation : from.interpolation();
        if (mode == Interpolation.BEZIER) {
            float u = 1f - t;
            float out = from.tangentOut() == null ? 0f : from.tangentOut();
            float in = to.tangentIn() == null ? 0f : to.tangentIn();
            float p1 = a + out * duration / 3f;
            float p2 = b - in * duration / 3f;
            return u * u * u * a + 3f * u * u * t * p1 + 3f * u * t * t * p2 + t * t * t * b;
        }
        float weight = switch (mode) {
            case LINEAR -> t;
            case SMOOTH -> t * t * (3f - 2f * t);
            case S_CURVE -> t * t * t * (t * (6f * t - 15f) + 10f);
            case BEZIER -> throw new AssertionError();
        };
        return a + (b - a) * weight;
    }
}
