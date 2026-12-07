package com.sheridan.gcr.client.recoil.GPAF.curve;

import com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.Interpolation;
import com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.Node;

import java.util.List;

final class CurveInterpolation {
    private CurveInterpolation() {}

    static float sample(List<Node> nodes, Interpolation defaultInterpolation, double seconds) {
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
        Interpolation interpolation = from.interpolation() == null ? defaultInterpolation : from.interpolation();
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
