package com.sheridan.gcr.client.recoil.GPAF.curve;

import com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.Axis;
import com.sheridan.gcr.client.recoil.GPAF.alias.AliasScope;

/** A named curve owns one track for each output axis. */
public interface Curve<A extends CurveAxis> {
    String id();

    A axis(Axis axis);

    /** The curve and its axes use this same local alias scope. */
    AliasScope aliases();
}
