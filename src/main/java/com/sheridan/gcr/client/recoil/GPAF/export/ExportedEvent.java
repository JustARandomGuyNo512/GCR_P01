package com.sheridan.gcr.client.recoil.GPAF.export;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * Immutable shot event stored in exported recoil updaters and camera handlers.
 */
@OnlyIn(Dist.CLIENT)
public record ExportedEvent(long startNanos, double activeSeconds, double durationSeconds,
                            double timeScale, double amplitude) {
}
