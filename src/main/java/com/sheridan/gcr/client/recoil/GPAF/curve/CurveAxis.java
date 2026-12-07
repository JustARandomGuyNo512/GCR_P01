package com.sheridan.gcr.client.recoil.GPAF.curve;

import com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.Interpolation;
import com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.Node;

import java.util.List;

/** The authored geometry of one output axis. */
public interface CurveAxis {
    /** At least two nodes in strictly increasing time order for a sampleable axis. */
    List<Node> nodes();

    /** Default interpolation for segments without a node override. */
    Interpolation interpolation();

    default float endTime() {
        return nodes().getLast().time();
    }

    /** Samples the axis in authored seconds and returns zero outside the node range. */
    default float sample(double seconds) {
        return CurveInterpolation.sample(nodes(), interpolation(), seconds);
    }
}
