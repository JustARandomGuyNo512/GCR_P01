package com.sheridan.gcr.client.recoil.GPAF;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.*;
import static com.sheridan.gcr.client.recoil.GPAF.RecoilText.text;

@OnlyIn(Dist.CLIENT)
final class RecoilPlanFiles {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path PRESET = Path.of(
            "src/main/java/com/sheridan/gcr/client/recoil/GPAF/demo-plan.json");
    private static final String CONFIG_NAME = "gcr-gpaf-demo.json";

    private RecoilPlanFiles() {}

    static Path savedPath() {
        return FMLPaths.CONFIGDIR.get().resolve(CONFIG_NAME);
    }

    static RecoilPlan load() throws IOException {
        Path path = savedPath();
        return Files.exists(path) ? read(path) : loadPreset();
    }

    static RecoilPlan loadPreset() throws IOException {
        // The standalone dev demo keeps its authored data in the source package.
        Path gameDir = FMLPaths.GAMEDIR.get().toAbsolutePath();
        for (Path directory = gameDir; directory != null; directory = directory.getParent()) {
            Path preset = directory.resolve(PRESET);
            if (Files.isRegularFile(preset)) {
                return read(preset);
            }
        }
        throw new IOException(text("Cannot find the preset above the dev game directory · ", "在开发客户端目录及其上级目录中找不到预设 · ") + PRESET);
    }

    private static RecoilPlan read(Path path) throws IOException {
        try (var reader = Files.newBufferedReader(path)) {
            return decode(GSON.fromJson(reader, JsonObject.class));
        } catch (RuntimeException e) {
            throw new IOException(text("Could not load ", "无法载入 ") + path.getFileName()
                    + " · " + RecoilText.diagnostic(e), e);
        }
    }

    static RecoilPlan decode(JsonObject json) {
        if (json != null && json.has("version") && json.get("version").getAsInt() == 1) {
            migrateV1(json);
        }
        return RecoilPlan.compile(GSON.fromJson(json, RecoilDefinition.class));
    }

    private static void migrateV1(JsonObject json) {
        var pivots = new JsonArray();
        Map<LegacyPivot, String> ids = new HashMap<>();
        for (var entry : json.getAsJsonArray("curves")) {
            JsonObject curve = entry.getAsJsonObject();
            Vec offset = GSON.fromJson(curve.remove("modelPivot"), Vec.class);
            var bone = curve.remove("bonePivot");
            String boneName = bone == null || bone.isJsonNull() ? null : bone.getAsString();
            String pivotId = ORIGIN.id();
            if (!Target.TRANSLATION.name().equals(curve.get("target").getAsString())
                    && (boneName != null || !Vec.ZERO.equals(offset))) {
                pivotId = ids.computeIfAbsent(new LegacyPivot(offset, boneName), key -> {
                    String id = "pivot_" + (pivots.size() + 1);
                    PivotType type = key.boneName() == null ? PivotType.MODEL : PivotType.BONE;
                    String name = type == PivotType.BONE ? key.boneName() : "";
                    pivots.add(GSON.toJsonTree(new Pivot(id, name, type, key.offset(), key.boneName())));
                    return id;
                });
            }
            curve.addProperty("pivotId", pivotId);
        }
        json.add("pivots", pivots);
        json.addProperty("version", VERSION);
    }

    private record LegacyPivot(Vec offset, String boneName) {}

    static void save(RecoilPlan plan) throws IOException {
        Path path = savedPath();
        Files.createDirectories(path.getParent());
        Path temporary = Files.createTempFile(path.getParent(), "gcr-gpaf-", ".json");
        try {
            try (var writer = Files.newBufferedWriter(temporary)) {
                GSON.toJson(plan.definition(), writer);
            }
            try {
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
