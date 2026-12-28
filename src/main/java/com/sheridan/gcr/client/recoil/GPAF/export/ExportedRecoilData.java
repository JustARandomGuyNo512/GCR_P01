package com.sheridan.gcr.client.recoil.GPAF.export;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sheridan.gcr.client.recoil.GPAF.RecoilVariableProviders;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.io.IOException;
import java.io.Reader;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Simplified curve parameter preset container loaded at runtime through Minecraft's ResourceManager.
 */
@OnlyIn(Dist.CLIENT)
public final class ExportedRecoilData {
    public static final int VERSION = 1;
    public static final ExportedRecoilData EMPTY = new ExportedRecoilData(
            VERSION, "empty", Map.of(), Map.of(), Map.of(), Map.of());

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public record AxisData(List<ExportedAxis.Node> nodes,
                           ExportedAxis.Interpolation interpolation,
                           float decay,
                           ExportedAxis.TimeMapping mapping,
                           float activeEnd,
                           float activeIntervals,
                           float recoveryIntervals,
                           float ballisticGain) {
        public AxisData {
            nodes = nodes == null ? List.of() : List.copyOf(nodes);
            interpolation = interpolation == null ? ExportedAxis.Interpolation.SMOOTH : interpolation;
            mapping = mapping == null ? ExportedAxis.TimeMapping.NATIVE : mapping;
        }
    }

    private final int version;
    private final String name;
    private final Map<String, AxisData> gun;
    private final Map<String, AxisData> camera;
    private final Map<String, Double> params;
    private final Map<String, Double> data;

    public ExportedRecoilData(int version, String name,
                              Map<String, AxisData> gun,
                              Map<String, AxisData> camera,
                              Map<String, Double> params,
                              Map<String, Double> data) {
        this.version = version;
        this.name = name == null ? "" : name;
        this.gun = copyMap(gun);
        this.camera = copyMap(camera);
        this.params = copyDoubleMap(params);
        this.data = copyDoubleMap(data);
    }

    public static ExportedRecoilData load(JsonObject json) throws IOException {
        if (json == null) {
            throw new IOException("Empty recoil preset JSON");
        }
        try {
            ExportedRecoilData loaded = GSON.fromJson(json, ExportedRecoilData.class);
            if (loaded == null) {
                throw new IOException("Empty recoil preset JSON");
            }
            if (loaded.version != VERSION) {
                throw new IOException("Unsupported recoil preset version: " + loaded.version);
            }
            return new ExportedRecoilData(
                    loaded.version, loaded.name, loaded.gun, loaded.camera, loaded.params, loaded.data);
        } catch (RuntimeException e) {
            throw new IOException("Failed to parse recoil preset JSON: " + e.getMessage(), e);
        }
    }

    public static ExportedRecoilData load(String json) throws IOException {
        if (json == null || json.isBlank()) {
            throw new IOException("Empty recoil preset JSON string");
        }
        try {
            JsonElement element = JsonParser.parseString(json);
            if (!element.isJsonObject()) {
                throw new IOException("Recoil preset JSON must be an object");
            }
            return load(element.getAsJsonObject());
        } catch (RuntimeException e) {
            throw new IOException("Failed to parse recoil preset JSON string: " + e.getMessage(), e);
        }
    }

    public static ExportedRecoilData load(ResourceLocation location) throws IOException {
        Resource resource = Minecraft.getInstance().getResourceManager().getResource(location)
                .orElseThrow(() -> new IOException("Recoil preset resource not found: " + location));
        try (Reader reader = resource.openAsReader()) {
            JsonElement element = JsonParser.parseReader(reader);
            if (!element.isJsonObject()) {
                throw new IOException("Recoil preset resource must be a JSON object: " + location);
            }
            return load(element.getAsJsonObject());
        } catch (RuntimeException e) {
            throw new IOException("Failed to parse recoil preset " + location + ": " + e.getMessage(), e);
        }
    }

    public int version() {
        return version;
    }

    public String name() {
        return name;
    }

    public Map<String, AxisData> gun() {
        return gun;
    }

    public Map<String, AxisData> camera() {
        return camera;
    }

    public Map<String, Double> params() {
        return params;
    }

    public Map<String, Double> data() {
        return data;
    }

    /**
     * Reads a numeric PARAM or Data variable by name (used by ParamVariableProvider.transform()).
     */
    public double get(String key) {
        Double value = params.get(key);
        if (value == null) {
            value = data.get(key);
        }
        return value != null && Double.isFinite(value) ? value : 0.0;
    }

    public void applyGunAxes(ExportedAxis... axes) {
        if (axes == null) {
            return;
        }
        for (ExportedAxis axis : axes) {
            AxisData axisData = gun.get(axis.getId());
            if (axisData != null) {
                axis.apply(axisData);
            }
        }
    }

    public void applyCameraAxes(ExportedAxis... axes) {
        if (axes == null) {
            return;
        }
        for (ExportedAxis axis : axes) {
            AxisData axisData = camera.get(axis.getId());
            if (axisData != null) {
                axis.apply(axisData);
            }
        }
    }

    public RecoilVariableProviders.ShotConfig toShotConfig() {
        var defaults = RecoilVariableProviders.ShotConfig.DEFAULT;
        return new RecoilVariableProviders.ShotConfig(
                dataOrDefault("X1HZ", defaults.x1Hz()),
                dataOrDefault("Y1HZ", defaults.y1Hz()),
                dataOrDefault("X2HZ", defaults.x2Hz()),
                dataOrDefault("Y2HZ", defaults.y2Hz()),
                dataOrDefault("randHeatInc", defaults.randHeatInc()),
                dataOrDefault("randHeatDec", defaults.randHeatDec())
        );
    }

    public String toJson() {
        return GSON.toJson(this);
    }

    private double dataOrDefault(String key, double fallback) {
        Double value = data.get(key);
        return value != null && Double.isFinite(value) ? value : fallback;
    }

    private static <V> Map<String, V> copyMap(Map<String, V> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        var copy = new LinkedHashMap<String, V>();
        for (var entry : source.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return Collections.unmodifiableMap(copy);
    }

    private static Map<String, Double> copyDoubleMap(Map<String, Double> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        var copy = new LinkedHashMap<String, Double>();
        for (var entry : source.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null && Double.isFinite(entry.getValue())) {
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return Collections.unmodifiableMap(copy);
    }
}
