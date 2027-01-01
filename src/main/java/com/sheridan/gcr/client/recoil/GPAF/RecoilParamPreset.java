package com.sheridan.gcr.client.recoil.GPAF;

import com.sheridan.gcr.client.recoil.GPAF.variables.VariableDefinition;
import com.sheridan.gcr.client.recoil.GPAF.variables.impl.DataVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.impl.InlineVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.impl.ParamVariableProvider;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.*;

/**
 * Parameter-only snapshot for a finalized recoil plan: curve node/timing parameters and declared variable values.
 */
@OnlyIn(Dist.CLIENT)
record RecoilParamPreset(int version,
                         Map<String, Map<String, AxisParams>> curves,
                         Map<String, Map<String, AxisParams>> cameraCurves,
                         Map<String, Double> inline,
                         Map<String, Double> params,
                         Map<String, Double> data) {
    static final int VERSION = 1;

    record AxisParams(List<Node> nodes, Interpolation interpolation, float decayPerSecond,
                      Timing timing, float ballisticGain) {
        AxisParams {
            nodes = nodes == null ? List.of() : List.copyOf(nodes);
        }
    }

    RecoilParamPreset {
        curves = copyCurveMap(curves);
        cameraCurves = copyCurveMap(cameraCurves);
        inline = inline == null ? Map.of() : copyDoubleMap(inline);
        params = params == null ? Map.of() : copyDoubleMap(params);
        data = data == null ? Map.of() : copyDoubleMap(data);
    }

    private static Map<String, Map<String, AxisParams>> copyCurveMap(Map<String, Map<String, AxisParams>> source) {
        if (source == null) {
            return Map.of();
        }
        var copy = new LinkedHashMap<String, Map<String, AxisParams>>();
        for (var entry : source.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                copy.put(entry.getKey(), Map.copyOf(entry.getValue()));
            }
        }
        return Map.copyOf(copy);
    }

    private static Map<String, Double> copyDoubleMap(Map<String, Double> source) {
        var copy = new LinkedHashMap<String, Double>();
        for (var entry : source.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return Map.copyOf(copy);
    }

    static RecoilParamPreset capture(RecoilDefinition definition) {
        var gunMap = captureCurves(definition.curves(), false);
        var cameraMap = captureCurves(definition.cameraCurves(), true);

        var inlineValues = new LinkedHashMap<String, Double>();
        for (VariableDefinition def : InlineVariableProvider.INSTANCE.variables()) {
            inlineValues.put(def.name(), def.defaultValue());
        }
        var paramValues = new LinkedHashMap<String, Double>();
        for (ParamVariableProvider.Entry entry : ParamVariableProvider.INSTANCE.entries()) {
            paramValues.put(entry.definition().name(), entry.definition().defaultValue());
        }
        return new RecoilParamPreset(VERSION, gunMap, cameraMap, inlineValues, paramValues,
                DataVariableProvider.INSTANCE.toMap());
    }

    private static Map<String, Map<String, AxisParams>> captureCurves(List<Curve> list, boolean camera) {
        var result = new LinkedHashMap<String, Map<String, AxisParams>>();
        for (Curve curve : list) {
            var axes = new LinkedHashMap<String, AxisParams>();
            CameraTarget target = camera ? curve.cameraTarget() : null;
            for (Axis axis : Axis.values()) {
                if (camera && target != null && !target.allows(axis)) {
                    continue;
                }
                AxisCurve track = curve.axis(axis);
                axes.put(axis.id(), new AxisParams(
                        track.nodes(),
                        track.interpolation(),
                        track.decayPerSecond(),
                        track.timing(),
                        track.ballisticGain()
                ));
            }
            result.put(curve.id(), axes);
        }
        return result;
    }

    RecoilPlan applyTo(RecoilDefinition baseDefinition, String presetName) {
        if (version != VERSION) {
            throw new RecoilPlan.ValidationException(
                    "Unsupported parameter preset version: " + version,
                    "不支持的参数存档版本：" + version);
        }
        List<Curve> updatedGunCurves = applyCurves(baseDefinition.curves(), curves, false);
        List<Curve> updatedCameraCurves = applyCurves(baseDefinition.cameraCurves(), cameraCurves, true);

        // Validate and prepare variable updates before mutating singleton pools.
        List<VariableDefinition> updatedInline = buildUpdatedInline();
        List<ParamVariableProvider.Entry> updatedParams = buildUpdatedParams();
        Map<String, Double> updatedData = buildUpdatedData();

        RecoilDefinition merged = new RecoilDefinition(
                baseDefinition.version(),
                baseDefinition.pivots(),
                updatedGunCurves,
                updatedCameraCurves,
                baseDefinition.globalAliases(),
                baseDefinition.compoundVariables(),
                baseDefinition.finalized(),
                presetName
        );
        InlineVariableProvider.INSTANCE.load(updatedInline);
        ParamVariableProvider.INSTANCE.load(updatedParams);
        RecoilVariableProviders.applyDataConfig(updatedData);
        return RecoilPlan.compile(merged, RecoilVariableProviders.registry());
    }

    private static List<Curve> applyCurves(List<Curve> baseCurves, Map<String, Map<String, AxisParams>> presetCurves,
                                           boolean camera) {
        String scopeEn = camera ? "camera curve" : "gun curve";
        String scopeZh = camera ? "镜头曲线" : "枪械曲线";
        Set<String> expectedIds = baseCurves.stream().map(Curve::id).collect(Collectors.toSet());
        for (String id : presetCurves.keySet()) {
            if (!expectedIds.contains(id)) {
                throw new RecoilPlan.ValidationException(
                        "Preset contains unknown " + scopeEn + " · " + id,
                        "存档包含当前方案不存在的" + scopeZh + " · " + id);
            }
        }
        var updated = new ArrayList<Curve>(baseCurves.size());
        for (Curve curve : baseCurves) {
            Map<String, AxisParams> presetAxes = presetCurves.get(curve.id());
            if (presetAxes == null) {
                throw new RecoilPlan.ValidationException(
                        "Preset is missing " + scopeEn + " · " + curve.id(),
                        "存档缺少当前方案的" + scopeZh + " · " + curve.id());
            }
            CameraTarget target = camera ? curve.cameraTarget() : null;
            var mergedAxes = new EnumMap<Axis, AxisCurve>(Axis.class);
            for (Axis axis : Axis.values()) {
                AxisCurve base = curve.axis(axis);
                if (camera && target != null && !target.allows(axis)) {
                    mergedAxes.put(axis, base);
                    continue;
                }
                AxisParams override = presetAxes.get(axis.id());
                if (override == null) {
                    throw new RecoilPlan.ValidationException(
                            "Preset is missing axis " + curve.id() + "." + axis.id(),
                            "存档缺少轴数据 · " + curve.id() + "." + axis.id());
                }
                mergedAxes.put(axis, new AxisCurve(
                        base.enabled(),
                        base.visible(),
                        override.nodes(),
                        base.order(),
                        base.pivotWeights(),
                        override.interpolation() != null ? override.interpolation() : base.interpolation(),
                        base.eventPolicy(),
                        override.decayPerSecond(),
                        override.timing() != null ? override.timing() : base.timing(),
                        base.variables(),
                        override.ballisticGain(),
                        base.coefficients()
                ));
            }
            updated.add(new Curve(
                    curve.id(),
                    mergedAxes.get(Axis.TX), mergedAxes.get(Axis.TY), mergedAxes.get(Axis.TZ),
                    mergedAxes.get(Axis.RX), mergedAxes.get(Axis.RY), mergedAxes.get(Axis.RZ),
                    curve.aliases(),
                    curve.cameraTarget()
            ));
        }
        return updated;
    }

    private List<VariableDefinition> buildUpdatedInline() {
        List<VariableDefinition> baseInline = InlineVariableProvider.INSTANCE.variables();
        Set<String> expectedInline = baseInline.stream().map(VariableDefinition::name).collect(Collectors.toSet());
        for (String name : inline.keySet()) {
            if (!expectedInline.contains(name)) {
                throw new RecoilPlan.ValidationException(
                        "Preset contains unknown inline variable · " + name,
                        "存档包含当前方案未声明的内联变量 · " + name);
            }
        }
        var updatedInline = new ArrayList<VariableDefinition>(baseInline.size());
        for (VariableDefinition def : baseInline) {
            Double value = inline.get(def.name());
            if (value == null) {
                throw new RecoilPlan.ValidationException(
                        "Preset is missing inline variable · " + def.name(),
                        "存档缺少内联变量数值 · " + def.name());
            }
            updatedInline.add(new VariableDefinition(def.name(), def.description(), value,
                    def.minValue(), def.maxValue(), def.source()));
        }
        return updatedInline;
    }

    private List<ParamVariableProvider.Entry> buildUpdatedParams() {
        List<ParamVariableProvider.Entry> baseParams = ParamVariableProvider.INSTANCE.entries();
        Set<String> expectedParams = baseParams.stream()
                .map(entry -> entry.definition().name()).collect(Collectors.toSet());
        for (String name : params.keySet()) {
            if (!expectedParams.contains(name)) {
                throw new RecoilPlan.ValidationException(
                        "Preset contains unknown parameter variable · " + name,
                        "存档包含当前方案未声明的参数变量 · " + name);
            }
        }
        var updatedParams = new ArrayList<ParamVariableProvider.Entry>(baseParams.size());
        for (ParamVariableProvider.Entry entry : baseParams) {
            VariableDefinition def = entry.definition();
            Double value = params.get(def.name());
            if (value == null) {
                throw new RecoilPlan.ValidationException(
                        "Preset is missing parameter variable · " + def.name(),
                        "存档缺少参数变量数值 · " + def.name());
            }
            updatedParams.add(new ParamVariableProvider.Entry(
                    new VariableDefinition(def.name(), def.description(), value,
                            def.minValue(), def.maxValue(), def.source()),
                    entry.bindingId()));
        }
        return updatedParams;
    }

    private Map<String, Double> buildUpdatedData() {
        Set<String> validDataKeys = DataVariableProvider.PARAMETERS.stream()
                .map(VariableDefinition::name).collect(Collectors.toSet());
        var updatedData = new LinkedHashMap<String, Double>();
        for (var entry : data.entrySet()) {
            if (!validDataKeys.contains(entry.getKey())) {
                throw new RecoilPlan.ValidationException(
                        "Preset contains unknown Data parameter · " + entry.getKey(),
                        "存档包含未知 Data 参数 · " + entry.getKey());
            }
            if (!Double.isFinite(entry.getValue()) || entry.getValue() < 0.0) {
                throw new RecoilPlan.ValidationException(
                        "Invalid Data parameter value · " + entry.getKey(),
                        "Data 参数数值无效 · " + entry.getKey());
            }
            updatedData.put(entry.getKey(), entry.getValue());
        }
        return updatedData;
    }
}
