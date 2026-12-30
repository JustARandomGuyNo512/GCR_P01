package com.sheridan.gcr.client.recoil.GPAF;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonSerializer;
import com.sheridan.gcr.client.recoil.GPAF.alias.AliasDefinition;
import com.sheridan.gcr.client.recoil.GPAF.alias.AliasScope;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableDefinition;
import com.sheridan.gcr.client.recoil.GPAF.variables.impl.DataVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.impl.InlineVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.impl.ParamVariableProvider;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.*;
import static com.sheridan.gcr.client.recoil.GPAF.RecoilText.text;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

@OnlyIn(Dist.CLIENT)
final class RecoilPlanFiles {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting()
            .registerTypeAdapter(AliasScope.class, (JsonSerializer<AliasScope>) (scope, type, context) ->
                    scope.definitions().isEmpty() ? JsonNull.INSTANCE : context.serialize(scope.definitions()))
            .registerTypeAdapter(AliasScope.class, (JsonDeserializer<AliasScope>) (json, type, context) ->
                    new AliasScope(List.of(context.<AliasDefinition[]>deserialize(json, AliasDefinition[].class))))
            .create();
    private static final Path ASSETS = Path.of("src/main/resources/assets/gcr");
    private static final String PROJECT_FILE = "project.json";
    private static final String PRESETS_DIR = "presets";
    private static final String PRESET_EXTENSION = ".json";
    private static final String VARIABLE_POOL = "variablePool";
    private static final String LEGACY_FILE = "gcr-gpaf-demo.json";
    private static final Pattern INVALID_NAME = Pattern.compile(
            "[\\p{Cntrl}\\\\/:*?\"<>|]|[. ]$|^(?:CON|PRN|AUX|NUL|CONIN\\$|CONOUT\\$|COM[1-9¹²³]|LPT[1-9¹²³]) *(?:\\.|$)",
            Pattern.CASE_INSENSITIVE);

    private RecoilPlanFiles() {}

    static List<String> listProjects() throws IOException {
        Path root = projectsDirectory();
        if (Files.notExists(root, NOFOLLOW_LINKS)) {
            return List.of();
        }
        checkDirectory(root);
        try (var directories = Files.list(root)) {
            return directories
                    .filter(path -> Files.isDirectory(path, NOFOLLOW_LINKS))
                    .filter(path -> Files.isRegularFile(path.resolve(PROJECT_FILE), NOFOLLOW_LINKS))
                    .map(path -> path.getFileName().toString())
                    .filter(RecoilPlanFiles::validName)
                    .sorted(String.CASE_INSENSITIVE_ORDER.thenComparing(String::compareTo))
                    .toList();
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    static RecoilPlan load(String name) throws IOException {
        return read(projectFile(name, false));
    }

    static boolean isFinalized(String name) {
        try {
            Path path = projectFile(name, false);
            try (var reader = Files.newBufferedReader(path)) {
                JsonObject json = GSON.fromJson(reader, JsonObject.class);
                return json != null && json.has("finalized") && json.get("finalized").getAsBoolean();
            }
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    static Path exportDirectory(String projectName) throws IOException {
        requireValidName(projectName);
        return FMLPaths.GAMEDIR.get().toAbsolutePath().resolve("gpaf_export").resolve(projectName);
    }

    static void create(String name, RecoilPlan plan) throws IOException {
        Path path = projectFile(name, true);
        try {
            write(path, plan, false);
        } catch (FileAlreadyExistsException e) {
            throw new IOException(text("A project with this name already exists · ", "已有同名工程 · ") + name, e);
        }
    }

    static void save(String name, RecoilPlan plan) throws IOException {
        write(projectFile(name, false), plan, true);
    }

    static List<String> listPresets(String projectName) throws IOException {
        Path dir = presetsDirectory(projectName, false);
        if (Files.notExists(dir, NOFOLLOW_LINKS)) {
            return List.of();
        }
        checkDirectory(dir);
        try (var files = Files.list(dir)) {
            return files
                    .filter(path -> Files.isRegularFile(path, NOFOLLOW_LINKS))
                    .map(path -> path.getFileName().toString())
                    .filter(file -> file.endsWith(PRESET_EXTENSION))
                    .map(file -> file.substring(0, file.length() - PRESET_EXTENSION.length()))
                    .filter(RecoilPlanFiles::validName)
                    .sorted(String.CASE_INSENSITIVE_ORDER.thenComparing(String::compareTo))
                    .toList();
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    static boolean hasPreset(String projectName, String presetName) {
        if (presetName == null || !validName(presetName)) {
            return false;
        }
        try {
            Path path = presetFile(projectName, presetName, false);
            return Files.isRegularFile(path, NOFOLLOW_LINKS);
        } catch (IOException ignored) {
            return false;
        }
    }

    static RecoilParamPreset loadPreset(String projectName, String presetName) throws IOException {
        Path path = presetFile(projectName, presetName, false);
        try (var reader = Files.newBufferedReader(path)) {
            RecoilParamPreset preset = GSON.fromJson(reader, RecoilParamPreset.class);
            if (preset == null) {
                throw new IOException(text("Empty preset file · ", "空的存档文件 · ") + presetName);
            }
            return preset;
        } catch (RuntimeException e) {
            throw new IOException(text("Could not load preset ", "无法载入参数存档 ") + presetName
                    + " · " + RecoilText.diagnostic(e), e);
        }
    }

    static void createPreset(String projectName, String presetName, RecoilParamPreset preset) throws IOException {
        Path path = presetFile(projectName, presetName, true);
        if (Files.exists(path, NOFOLLOW_LINKS)) {
            throw new IOException(text("A preset with this name already exists · ", "已有同名参数存档 · ") + presetName);
        }
        try {
            writeJson(path, GSON.toJsonTree(preset), false);
        } catch (FileAlreadyExistsException e) {
            throw new IOException(text("A preset with this name already exists · ", "已有同名参数存档 · ") + presetName, e);
        }
    }

    static void savePreset(String projectName, String presetName, RecoilParamPreset preset) throws IOException {
        Path path = presetFile(projectName, presetName, true);
        writeJson(path, GSON.toJsonTree(preset), true);
    }

    static void renamePreset(String projectName, String oldName, String newName) throws IOException {
        requireValidPresetName(newName);
        Path source = presetFile(projectName, oldName, false);
        if (oldName.equals(newName)) {
            return;
        }
        Path target = source.resolveSibling(newName + PRESET_EXTENSION);
        try {
            if (oldName.equalsIgnoreCase(newName) && Files.exists(target, NOFOLLOW_LINKS)
                    && target.toRealPath().equals(source.toRealPath())) {
                Path temp = Files.createTempFile(source.getParent(), ".gpaf-preset-rename-", ".tmp");
                Files.deleteIfExists(temp);
                Files.move(source, temp);
                Files.move(temp, target);
            } else {
                Files.move(source, target);
            }
        } catch (FileAlreadyExistsException e) {
            throw new IOException(text("A preset with this name already exists · ", "已有同名参数存档 · ") + newName, e);
        }
    }

    static void deletePreset(String projectName, String presetName) throws IOException {
        Path path = presetFile(projectName, presetName, false);
        Files.delete(path);
    }

    private static void requireValidPresetName(String name) throws IOException {
        if (!validName(name)) {
            throw new IOException(text("Enter a valid preset name", "请输入有效的参数存档名称"));
        }
    }

    private static Path presetsDirectory(String projectName, boolean create) throws IOException {
        Path projectDir = projectFile(projectName, false).getParent();
        Path presets = projectDir.resolve(PRESETS_DIR);
        if (create) {
            Files.createDirectories(presets);
        }
        return presets;
    }

    private static Path presetFile(String projectName, String presetName, boolean create) throws IOException {
        requireValidPresetName(presetName);
        Path dir = presetsDirectory(projectName, create);
        if (Files.exists(dir, NOFOLLOW_LINKS)) {
            checkDirectory(dir);
        } else if (!create) {
            throw new IOException(text("Preset file unavailable · ", "参数存档文件不可用 · ") + presetName);
        }
        Path path = dir.resolve(presetName + PRESET_EXTENSION);
        if (!create && !Files.isRegularFile(path, NOFOLLOW_LINKS)) {
            throw new IOException(text("Preset file unavailable · ", "参数存档文件不可用 · ") + presetName);
        }
        return path;
    }

    static void rename(String name, String newName) throws IOException {
        requireValidName(newName);
        Path source = projectFile(name, false).getParent();
        if (name.equals(newName)) {
            return;
        }
        Path target = source.resolveSibling(newName);
        try {
            if (name.equalsIgnoreCase(newName) && Files.exists(target, NOFOLLOW_LINKS)
                    && target.toRealPath().toString().equals(source.toString())) {
                renameCase(source, target);
            } else {
                Files.move(source, target);
            }
        } catch (FileAlreadyExistsException | DirectoryNotEmptyException e) {
            throw new IOException(text("A folder with this name already exists · ", "已有同名目录 · ") + newName, e);
        }
    }

    private static void renameCase(Path source, Path target) throws IOException {
        // On case-insensitive file systems a direct move may treat both paths as the same name.
        Path temporary = Files.createTempDirectory(source.getParent().getParent(), ".gpaf-rename-");
        Path staged = temporary.resolve("project");
        try {
            Files.move(source, staged);
            try {
                Files.move(staged, target);
            } catch (IOException e) {
                try {
                    Files.move(staged, source);
                } catch (IOException restoreError) {
                    e.addSuppressed(restoreError);
                    throw new IOException(text("Project can be recovered from · ", "可从以下目录恢复工程 · ") + staged, e);
                }
                throw e;
            }
        } finally {
            if (Files.notExists(staged, NOFOLLOW_LINKS)) {
                Files.deleteIfExists(temporary);
            }
        }
    }

    static String backup(String name) throws IOException {
        Path source = projectFile(name, false).getParent();
        Path root = source.getParent();
        Path staged = Files.createTempDirectory(root.getParent(), ".gpaf-backup-");
        var created = new ArrayList<Path>();
        created.add(staged);
        try {
            Files.walkFileTree(source, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) throws IOException {
                    if (attributes.isOther()) {
                        throw unsupportedBackupEntry(source.relativize(directory));
                    }
                    if (!source.equals(directory)) {
                        Path copy = staged.resolve(source.relativize(directory));
                        Files.createDirectory(copy);
                        created.add(copy);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                    if (!attributes.isRegularFile()) {
                        throw unsupportedBackupEntry(source.relativize(file));
                    }
                    Path copy = staged.resolve(source.relativize(file));
                    created.add(copy);
                    Files.copy(file, copy, NOFOLLOW_LINKS);
                    return FileVisitResult.CONTINUE;
                }
            });
            for (int index = 1; ; index++) {
                String backupName = name + "备份[" + index + "]";
                try {
                    Files.move(staged, root.resolve(backupName));
                    return backupName;
                } catch (FileAlreadyExistsException | DirectoryNotEmptyException ignored) {
                    // Try the next index if another file or project already has this name.
                }
            }
        } catch (IOException e) {
            for (Path copy : created.reversed()) {
                try {
                    Files.deleteIfExists(copy);
                } catch (IOException cleanupError) {
                    e.addSuppressed(cleanupError);
                }
            }
            throw e;
        }
    }

    private static IOException unsupportedBackupEntry(Path path) {
        return new IOException(text("Cannot copy project entry · ", "无法复制工程中的路径 · ") + path);
    }

    static void delete(String name) throws IOException {
        Path path = projectFile(name, false);
        Path projectDir = path.getParent();
        Path presetsDir = projectDir.resolve(PRESETS_DIR);
        if (Files.isDirectory(presetsDir, NOFOLLOW_LINKS)) {
            checkDirectory(presetsDir);
            Files.walkFileTree(presetsDir, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                    Files.deleteIfExists(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path directory, IOException exc) throws IOException {
                    if (exc != null) {
                        throw exc;
                    }
                    Files.deleteIfExists(directory);
                    return FileVisitResult.CONTINUE;
                }
            });
        }
        Files.delete(path);
        try {
            Files.deleteIfExists(projectDir);
        } catch (DirectoryNotEmptyException ignored) {
            // Keep any other unrelated files stored alongside the project JSON.
        }
    }

    private static boolean validName(String name) {
        return !name.isBlank() && !INVALID_NAME.matcher(name).find();
    }

    private static void requireValidName(String name) throws IOException {
        if (!validName(name)) {
            throw new IOException(text("Enter a valid project folder name", "请输入有效的工程目录名"));
        }
    }

    private static Path projectsDirectory() throws IOException {
        Path gameDir = FMLPaths.GAMEDIR.get().toAbsolutePath();
        for (Path directory = gameDir; directory != null; directory = directory.getParent()) {
            Path assets = directory.resolve(ASSETS);
            if (Files.isDirectory(assets)) {
                return assets.toRealPath().resolve("gpaf");
            }
        }
        throw new IOException(text("Cannot find the GCR source checkout above the dev game directory.",
                "在开发客户端目录及其上级目录中找不到 GCR 源码目录。"));
    }

    private static Path projectFile(String name, boolean create) throws IOException {
        requireValidName(name);
        Path root = projectsDirectory();
        if (create) {
            Files.createDirectories(root);
        }
        checkDirectory(root);
        Path directory = root.resolve(name);
        if (create) {
            Files.createDirectories(directory);
        }
        checkDirectory(directory);
        Path path = directory.resolve(PROJECT_FILE);
        if (!create && !Files.isRegularFile(path, NOFOLLOW_LINKS)) {
            throw new IOException(text("Project file unavailable · ", "工程文件不可用 · ") + name);
        }
        return path;
    }

    private static void checkDirectory(Path path) throws IOException {
        if (!Files.isDirectory(path, NOFOLLOW_LINKS) || !path.toRealPath().equals(path)) {
            throw new IOException(text("Project directory unavailable · ", "工程目录不可用 · ") + path);
        }
    }

    static boolean hasLegacyPlan() {
        return Files.isRegularFile(legacyPath());
    }

    static RecoilPlan loadLegacyProject() throws IOException {
        return read(legacyPath());
    }

    private static Path legacyPath() {
        return FMLPaths.CONFIGDIR.get().resolve(LEGACY_FILE);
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
        JsonObject poolJson = json != null && json.has(VARIABLE_POOL) && json.get(VARIABLE_POOL).isJsonObject()
                ? json.getAsJsonObject(VARIABLE_POOL) : null;
        loadVariablePool(poolJson);
        return RecoilPlan.compile(decodeDefinition(json), RecoilVariableProviders.registry());
    }

    /** Captures current CONST / PARAM / Data singleton pools as JSON for saving, undo, or dirty checks. */
    static JsonObject captureVariablePool() {
        List<VariableDefinition> inline = InlineVariableProvider.INSTANCE.variables();
        List<ParamVariableProvider.Entry> params = ParamVariableProvider.INSTANCE.entries();
        Map<String, Double> data = DataVariableProvider.INSTANCE.nonDefaultMap();
        if (inline.isEmpty() && params.isEmpty() && data.isEmpty()) {
            return null;
        }
        JsonObject pool = new JsonObject();
        pool.add("inline", GSON.toJsonTree(inline));
        pool.add("params", GSON.toJsonTree(params));
        pool.add("data", GSON.toJsonTree(data));
        return pool;
    }

    /** Loads a variablePool JSON object directly into CONST / PARAM / Data singleton pools. */
    static void loadVariablePool(JsonObject poolJson) {
        if (poolJson == null) {
            RecoilVariableProviders.resetProjectPools();
            return;
        }
        List<VariableDefinition> inline = new ArrayList<>();
        if (poolJson.has("inline") && poolJson.get("inline").isJsonArray()) {
            VariableDefinition[] defs = GSON.fromJson(poolJson.get("inline"), VariableDefinition[].class);
            if (defs != null) {
                for (VariableDefinition def : defs) {
                    if (def != null) {
                        inline.add(def);
                    }
                }
            }
        }
        List<ParamVariableProvider.Entry> params = new ArrayList<>();
        if (poolJson.has("params") && poolJson.get("params").isJsonArray()) {
            ParamVariableProvider.Entry[] entries = GSON.fromJson(poolJson.get("params"), ParamVariableProvider.Entry[].class);
            if (entries != null) {
                for (ParamVariableProvider.Entry entry : entries) {
                    if (entry != null) {
                        params.add(entry);
                    }
                }
            }
        }
        Map<String, Double> data = new LinkedHashMap<>();
        if (poolJson.has("data") && poolJson.get("data").isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : poolJson.getAsJsonObject("data").entrySet()) {
                if (entry.getValue() != null && entry.getValue().isJsonPrimitive()) {
                    data.put(entry.getKey(), entry.getValue().getAsDouble());
                }
            }
        }
        InlineVariableProvider.INSTANCE.load(inline);
        ParamVariableProvider.INSTANCE.load(params);
        RecoilVariableProviders.applyDataConfig(data);
    }

    private static RecoilDefinition decodeDefinition(JsonObject json) {
        if (json != null && json.has("version")) {
            int version = json.get("version").getAsInt();
            if (version == 1) {
                migrateV1(json);
            }
            if (version == 1 || version == 2) {
                migrateV2(json);
            }
            if (version >= 1 && version <= 3) {
                migrateV3(json);
            }
            if (version >= 1 && version <= 4) {
                migrateV4(json);
            }
            if (version >= 1 && version <= 5) {
                migrateV5(json);
            }
        }
        return GSON.fromJson(json, RecoilDefinition.class);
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
    }

    private record LegacyPivot(Vec offset, String boneName) {}
    private record LegacyAxis(boolean enabled, List<Node> nodes) {}
    private record LegacyVisibility(boolean x, boolean y, boolean z) {
        boolean isVisible(int component) {
            return switch (component) {
                case 0 -> x;
                case 1 -> y;
                case 2 -> z;
                default -> throw new IllegalArgumentException("Invalid axis " + component);
            };
        }
    }

    private record LegacyVariables(Vec gain, Vec spread, Distribution distribution, float adsGain) {
        Variables forComponent(int component) {
            return new Variables(gain.component(component), spread.component(component), distribution, adsGain);
        }
    }

    private record LegacyCurve(String id, Target target, int order, List<PivotWeight> pivotWeights,
                               LegacyAxis x, LegacyAxis y, LegacyAxis z, Interpolation interpolation,
                               EventPolicy eventPolicy, float decayPerSecond, Timing timing,
                               LegacyVariables variables, float ballisticGain, LegacyVisibility visibleAxes) {
        AxisCurve forAxis(Axis axis) {
            int component = axis.component();
            LegacyAxis old = switch (component) {
                case 0 -> x;
                case 1 -> y;
                case 2 -> z;
                default -> throw new IllegalArgumentException("Invalid axis " + component);
            };
            boolean sameTarget = axis.target() == target;
            boolean rotation = axis.target() == Target.ROTATION;
            List<PivotWeight> weights = rotation ? (sameTarget ? pivotWeights : List.of(ORIGIN_WEIGHT)) : List.of();
            boolean visible = sameTarget && (visibleAxes == null || visibleAxes.isVisible(component));
            return new AxisCurve(sameTarget && old.enabled(), visible, old.nodes(), order, weights, interpolation,
                    eventPolicy, decayPerSecond, timing, variables.forComponent(component), rotation ? ballisticGain : 0f);
        }
    }

    private record LegacyNode(float time, Vec value, Interpolation interpolation, Vec tangentIn, Vec tangentOut) {
        Node forAxis(int axis) {
            return new Node(time, value.component(axis), interpolation,
                    tangentIn == null ? null : tangentIn.component(axis),
                    tangentOut == null ? null : tangentOut.component(axis));
        }
    }

    private static void migrateV2(JsonObject json) {
        for (var entry : json.getAsJsonArray("curves")) {
            JsonObject curve = entry.getAsJsonObject();
            var nodes = new ArrayList<LegacyNode>();
            for (var node : curve.remove("nodes").getAsJsonArray()) {
                nodes.add(GSON.fromJson(node, LegacyNode.class));
            }
            for (int axis = 0; axis < 3; axis++) {
                int component = axis;
                var axisNodes = nodes.stream().map(node -> node.forAxis(component)).toList();
                curve.add(String.valueOf("xyz".charAt(axis)), GSON.toJsonTree(new LegacyAxis(true, axisNodes)));
            }
        }
    }

    private static void migrateV3(JsonObject json) {
        var sharedVisibility = json.remove("visibleAxes");
        if (sharedVisibility != null && !sharedVisibility.isJsonNull()) {
            for (var entry : json.getAsJsonArray("curves")) {
                JsonObject curve = entry.getAsJsonObject();
                if (!curve.has("visibleAxes") || curve.get("visibleAxes").isJsonNull()) {
                    curve.add("visibleAxes", sharedVisibility.deepCopy());
                }
            }
        }
    }

    private static void migrateV4(JsonObject json) {
        for (var entry : json.getAsJsonArray("curves")) {
            JsonObject curve = entry.getAsJsonObject();
            var pivotId = curve.remove("pivotId");
            List<PivotWeight> weights = Target.ROTATION.name().equals(curve.get("target").getAsString())
                    ? List.of(new PivotWeight(pivotId.getAsString(), 1f)) : List.of();
            curve.add("pivotWeights", GSON.toJsonTree(weights));
        }
    }

    private static void migrateV5(JsonObject json) {
        JsonArray migrated = new JsonArray();
        for (var entry : json.getAsJsonArray("curves")) {
            LegacyCurve old = GSON.fromJson(entry, LegacyCurve.class);
            var curve = new JsonObject();
            curve.addProperty("id", old.id());
            for (Axis axis : Axis.values()) {
                curve.add(axis.id(), GSON.toJsonTree(old.forAxis(axis)));
            }
            migrated.add(curve);
        }
        json.add("curves", migrated);
        json.addProperty("version", VERSION);
    }

    private static void write(Path path, RecoilPlan plan, boolean replace) throws IOException {
        JsonObject json = GSON.toJsonTree(plan.definition()).getAsJsonObject();
        JsonObject pool = captureVariablePool();
        if (pool != null) {
            json.add(VARIABLE_POOL, pool);
        }
        writeJson(path, json, replace);
    }

    private static void writeJson(Path path, Object json, boolean replace) throws IOException {
        Path temporary = Files.createTempFile(path.getParent(), "gcr-gpaf-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temporary)) {
                GSON.toJson(json, writer);
            }
            if (replace) {
                try {
                    Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
                }
            } else {
                Files.move(temporary, path);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
