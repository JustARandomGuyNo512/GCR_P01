package com.sheridan.gcr.client.recoil.GPAF;

import com.google.gson.JsonObject;
import com.lowdragmc.lowdraglib2.gui.ui.ModularUI;
import com.lowdragmc.lowdraglib2.gui.ui.UI;
import com.lowdragmc.lowdraglib2.gui.ui.UIElement;
import com.lowdragmc.lowdraglib2.gui.ui.data.TextWrap;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Button;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Label;
import com.lowdragmc.lowdraglib2.gui.ui.elements.ScrollerView;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Selector;
import com.lowdragmc.lowdraglib2.gui.ui.elements.TextArea;
import com.lowdragmc.lowdraglib2.gui.ui.elements.TextField;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Toggle;
import com.lowdragmc.lowdraglib2.gui.ui.event.UIEvents;
import com.mojang.blaze3d.platform.InputConstants;
import com.sheridan.gcr.Client;
import com.sheridan.gcr.client.recoil.GPAF.alias.AliasResolver;
import com.sheridan.gcr.client.recoil.GPAF.alias.AliasScope;
import com.sheridan.gcr.client.recoil.GPAF.alias.CompoundVariable;
import com.sheridan.gcr.client.recoil.GPAF.curve.Curve;
import com.sheridan.gcr.client.recoil.GPAF.curve.CurveAxis;
import com.sheridan.gcr.client.recoil.GPAF.expression.NumericExpression;
import com.sheridan.gcr.items.GunItem;
import dev.vfyjxf.taffy.style.AlignContent;
import dev.vfyjxf.taffy.style.FlexDirection;
import dev.vfyjxf.taffy.style.FlexWrap;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.*;
import static com.sheridan.gcr.client.recoil.GPAF.RecoilPlan.MAX_NODE_SLOPE;
import static com.sheridan.gcr.client.recoil.GPAF.RecoilPlan.MAX_NODE_VALUE;
import static com.sheridan.gcr.client.recoil.GPAF.RecoilText.text;

@OnlyIn(Dist.CLIENT)
final class RecoilEditorScreen extends Screen {
    private enum EditMode { GUN, CAMERA }
    private enum ScaleAxis { X, Y, XY }
    private enum Panel { Node, Curve, Coefficients, Pivot, LocalAliases, GlobalAliases }
    private static final int MAX_STEPS = 32;
    private static final Axis[] AXES = Axis.values();

    private record EditState(RecoilDefinition definition, JsonObject variablePool, EditMode editMode,
                             int gunCurveIndex, int cameraCurveIndex, int pivotIndex,
                             Panel panel, Axis axis, int nodeIndex, Map<Axis, BitSet> selection) {}

    private final Screen parent;
    private final String projectName;
    private final EnumMap<EditMode, List<CurveDraft>> curveGroups = new EnumMap<>(EditMode.class);
    private final EnumMap<EditMode, Integer> curveIndices = new EnumMap<>(EditMode.class);
    private final List<PivotDraft> pivots = new ArrayList<>();
    private RecoilDefinition savedDefinition;
    private JsonObject savedVariablePool;
    private AliasScope globalAliases;
    private List<CompoundVariable> compoundVariables;
    private boolean finalized;
    private String activePreset;
    private final ArrayDeque<EditState> undoHistory = new ArrayDeque<>();
    private UIElement editingTextField;
    private long undoCount;
    private Button undoButton;
    private Button addCurveButton;
    private Button deleteCurveButton;
    private RecoilCurveGraph graph;
    private UIElement inspector;
    private Label status;
    private Selector<EditMode> modeSelector;
    private Selector<Integer> curveSelector;
    private Selector<Panel> panelSelector;
    private Selector<Axis> axisSelector;
    private final Toggle[] visibilityToggles = new Toggle[AXES.length];
    private EditMode editMode = EditMode.GUN;
    private ScaleAxis scaleAxis = ScaleAxis.Y;
    private Panel panel = Panel.Node;
    private int pivotIndex = -1;
    private int nodeIndex;
    private final EnumMap<Axis, BitSet> selectedNodes = new EnumMap<>(Axis.class);
    private Axis axis;
    private int dragButton = -1;
    private EditState beforeDrag;
    private Map<Axis, List<Node>> dragNodes;
    private float dragStartTime;
    private float dragStartValue;
    private RecoilCurveGraph.SelectionBox selectionBox;
    private String message = "";
    private TextField nodeTime;
    private TextField nodeValue;

    RecoilEditorScreen(Screen parent, String projectName, RecoilPlan plan) {
        super(Component.literal(text("GPAF Recoil Editor", "GPAF 后坐力编辑器")));
        this.parent = parent;
        this.projectName = projectName;
        var gunCurves = new ArrayList<CurveDraft>();
        var cameraCurves = new ArrayList<CurveDraft>();
        plan.definition().curves().forEach(curve -> gunCurves.add(new CurveDraft(curve)));
        plan.definition().cameraCurves().forEach(curve -> cameraCurves.add(new CurveDraft(curve)));
        curveGroups.put(EditMode.GUN, gunCurves);
        curveGroups.put(EditMode.CAMERA, cameraCurves);
        curveIndices.put(EditMode.GUN, gunCurves.isEmpty() ? -1 : 0);
        curveIndices.put(EditMode.CAMERA, cameraCurves.isEmpty() ? -1 : 0);
        plan.definition().pivots().forEach(pivot -> pivots.add(new PivotDraft(pivot)));
        pivotIndex = pivots.isEmpty() ? -1 : 0;
        globalAliases = plan.definition().globalAliases();
        compoundVariables = new ArrayList<>(plan.definition().compoundVariables());
        finalized = plan.definition().finalized();
        String loadedPreset = plan.definition().activePreset();
        activePreset = finalized && RecoilPlanFiles.hasPreset(projectName, loadedPreset) ? loadedPreset : null;
        savedDefinition = definition();
        savedVariablePool = RecoilPlanFiles.captureVariablePool();
        setEditingAxis(primaryAxis());
    }

    @Override
    public void onClose() {
        if (savedDefinition.equals(definition())
                && Objects.equals(savedVariablePool, RecoilPlanFiles.captureVariablePool())) {
            minecraft.setScreen(parent);
            return;
        }
        minecraft.setScreen(new ConfirmScreen(saveChanges -> {
            if (saveChanges && save()) {
                minecraft.setScreen(parent);
            } else {
                minecraft.setScreen(this);
            }
        }, Component.literal(text("Save changes before closing?", "关闭前保存修改？")),
                Component.literal(projectName), Component.literal(text("Save", "保存")),
                CommonComponents.GUI_CANCEL) {
            @Override
            protected void addButtons(int y) {
                int buttonWidth = Math.min(100, (width - 30) / 3);
                int gap = 5;
                int x = (width - 3 * buttonWidth - 2 * gap) / 2;
                addExitButton(net.minecraft.client.gui.components.Button.builder(yesButton, b -> callback.accept(true))
                        .bounds(x, y, buttonWidth, 20).build());
                addExitButton(net.minecraft.client.gui.components.Button.builder(
                                Component.literal(text("Don't save", "不保存")), b -> minecraft.setScreen(parent))
                        .bounds(x + buttonWidth + gap, y, buttonWidth, 20).build());
                addExitButton(net.minecraft.client.gui.components.Button.builder(noButton, b -> callback.accept(false))
                        .bounds(x + 2 * (buttonWidth + gap), y, buttonWidth, 20).build());
            }
        });
    }

    @Override
    protected void init() {
        finishDrag();
        editingTextField = null;
        graph = new RecoilCurveGraph(this);
        graph.layout(l -> l.flex(1).minHeight(26).widthPercent(100));
        graph.addEventListener(UIEvents.MOUSE_DOWN, event -> {
            if (!graph.overPlot(event.x, event.y) || (event.button != 0 && event.button != 1)) {
                return;
            }
            dragButton = event.button;
            if (event.button == 0) {
                if (Screen.hasControlDown()) {
                    boolean allAxes = InputConstants.isKeyDown(minecraft.getWindow().getWindow(), GLFW.GLFW_KEY_B);
                    selectionBox = new RecoilCurveGraph.SelectionBox(event.x, event.y, event.x, event.y, allAxes);
                } else {
                    startNodeDrag(event.x, event.y);
                }
            }
            event.stopPropagation();
        });
        graph.addEventListener(UIEvents.CLICK, event -> {
            if (event.button == 2 && isAxisVisible(axis) && graph.overPlot(event.x, event.y)) {
                addNodeAt(graph.timeAt(event.x), graph.valueAt(event.y));
            }
        });
        graph.addEventListener(UIEvents.MOUSE_WHEEL, event -> {
            if (graph.overPlot(event.x, event.y)) {
                graph.zoom(event.x, event.y, event.deltaY);
                event.stopPropagation();
            }
        });

        UIElement root = new UIElement().layout(l -> l.widthPercent(100).heightPercent(100)
                .paddingAll(7).gapAll(5));
        UIElement actions = row().layout(l -> l.flex(1).minWidth(0).flexWrap(FlexWrap.WRAP));
        var finalizeButton = button(finalized ? text("Unfinalize", "撤销定稿") : text("Finalize plan", "定稿方案"),
                this::confirmFinalize);
        if (finalized) {
            finalizeButton.setText(Component.literal(text("Unfinalize", "撤销定稿")).withColor(0xFFFFD080));
        }
        actions.addChildren(button(text("Test", "测试"), this::startTest),
                button(text("Apply", "应用"), this::applyToWeapon),
                button(text("Variables", "变量池"), this::openVariables),
                button(text("Compound vars", "复合变量"), this::openCompoundVariables),
                button(optionLabel(Panel.GlobalAliases), () -> selectPanel(Panel.GlobalAliases)),
                finalizeButton);
        if (finalized) {
            var presetsButton = button(text("Presets", "存档列表"), this::openPresets);
            if (activePreset != null) {
                presetsButton.style(s -> s.tooltips(Component.literal(
                        text("Active preset · ", "当前加载存档 · ") + activePreset)));
            }
            actions.addChildren(presetsButton, button(text("Save preset", "存档参数"), this::openSavePreset));
        }
        actions.addChild(button(text("Save", "保存"), this::save));
        modeSelector = option(EditMode.values(), editMode, this::selectEditMode)
                .selectorStyle(style -> style.maxItemCount(EditMode.values().length));
        modeSelector.layout(l -> l.width(68).height(17).flexShrink(0));
        modeSelector.style(s -> s.tooltips(Component.literal(text("Recoil edit mode", "后坐力编辑模式"))));
        UIElement topBar = row().layout(l -> l.widthPercent(100)).addChildren(actions, modeSelector);
        var name = label(projectName);
        name.layout(l -> l.minWidth(0).maxWidthPercent(100));
        name.textStyle(s -> s.textWrap(TextWrap.HOVER_ROLL));

        UIElement controls = row();
        curveSelector = new Selector<>();
        curveSelector.layout(l -> l.flex(1).height(17));
        curveSelector.setCandidateUIProvider(index -> {
            List<CurveDraft> current = curves();
            return label(index != null && index >= 0 && index < current.size()
                    ? curveLabel(current.get(index).id()) : "");
        });
        refreshCurves();
        curveSelector.setOnValueChanged(this::selectCurve);

        var fit = button(text("Fit view", "适应视图"), graph::fit)
                .style(style -> style.tooltips(Component.literal(text(
                        "Resets pan and zoom to show the nodes of all visible axes.",
                        "调整到最佳显示比例。"))));
        fit.layout(l -> l.flexShrink(0));
        addCurveButton = button(text("+ Curve", "添加曲线"), this::addCurve);
        deleteCurveButton = button(text("Delete curve", "删除曲线"), this::deleteCurve);
        addCurveButton.setActive(!finalized);
        deleteCurveButton.setActive(!finalized && !curves().isEmpty());
        controls.addChildren(curveSelector, addCurveButton, deleteCurveButton);
        UIElement axisVisibility = row().layout(l -> l.flex(1).minWidth(0).flexWrap(FlexWrap.WRAP));
        for (Axis component : AXES) {
            var visibility = axisToggle(component, isAxisVisible(component));
            visibility.setOnToggleChanged(shown -> setAxisVisible(component, shown));
            visibilityToggles[component.ordinal()] = visibility;
            axisVisibility.addChild(visibility);
        }
        refreshVisibilityToggles();
        UIElement viewControls = row().layout(l -> l.widthPercent(100)).addChildren(axisVisibility, fit);

        UIElement workspace = row().layout(l -> l.flex(1).minHeight(0));
        UIElement left = new UIElement().layout(l -> l.flex(1).minWidth(0).minHeight(0).gapAll(4));
        left.addChildren(controls, viewControls, curveTools(), graph);

        UIElement right = new UIElement().layout(l -> l.width(127).gapAll(4));
        Panel[] panels = availablePanels();
        panelSelector = option(panels, panel, value -> {
            panel = value;
            rebuildInspector();
        }).selectorStyle(style -> style.maxItemCount(panels.length));
        panelSelector.layout(l -> l.widthPercent(100).height(17));
        axisSelector = option(AXES, axis, selected -> {
            setEditingAxis(selected);
            rebuildInspector();
        });
        axisSelector.layout(l -> l.widthPercent(100).height(17));
        inspector = new UIElement().layout(l -> l.gapAll(3).widthPercent(100));
        var settingsScroll = new ScrollerView().addScrollViewChild(inspector);
        settingsScroll.layout(l -> l.flex(1).minHeight(0).widthPercent(100));
        right.addChildren(panelSelector, axisSelector, settingsScroll);
        workspace.addChildren(left, right);

        status = label(message.isEmpty() ? defaultStatusMessage() : message);
        root.addChildren(topBar, workspace, status);
        rebuildInspector();

        ModularUI ui = new ModularUI(UI.of(root));
        ui.setScreenAndInit(this);
        addRenderableWidget(ui.getWidget());
    }

    private void openVariables() {
        finishDrag();
        EditState before = snapshot();
        minecraft.setScreen(new RecoilVariablesScreen(this, finalized, () -> remember(before, null)));
    }

    private void openCompoundVariables() {
        finishDrag();
        EditState before = snapshot();
        minecraft.setScreen(new RecoilCompoundVariablesScreen(this, finalized, globalAliases, compoundVariables,
                (updatedGlobals, updatedCompounds) -> {
                    globalAliases = updatedGlobals;
                    compoundVariables = new ArrayList<>(updatedCompounds);
                    remember(before, null);
                }));
    }

    private void confirmFinalize() {
        finishDrag();
        if (!finalized) {
            minecraft.setScreen(new ConfirmScreen(confirmed -> {
                if (confirmed) {
                    finalized = true;
                    undoHistory.clear();
                    message = text("Plan finalized (structure locked)", "方案已定稿（结构已锁定，仅可调整曲线与变量数值）");
                }
                minecraft.setScreen(this);
            }, Component.literal(text("Finalize this recoil plan?", "确认定稿方案？")),
                    Component.literal(text(
                            "Finalizing locks the plan structure: you can no longer add/delete curves, toggle axis output, "
                                    + "add/delete/rename variables or aliases, or edit coefficient formulas, pivots/weights, "
                                    + "curve event policy, order, or output target.\n"
                                    + "You can still adjust existing axis curves (add/delete/move nodes) and change values of declared variables.",
                            "定稿后将锁定方案结构：不可添加/删除曲线，不可开关已有曲线的轴输出，不可添加/删除/重命名变量和别名，"
                                    + "不可修改系数计算公式、枢轴及其权重、曲线事件策略、执行顺序与输出目标。\n"
                                    + "仍可调整已有各轴曲线（增删/移动节点）以及修改已声明变量的数值。")),
                    Component.literal(text("Finalize", "确认定稿")),
                    CommonComponents.GUI_CANCEL));
        } else {
            minecraft.setScreen(new ConfirmScreen(confirmed -> {
                if (confirmed) {
                    finalized = false;
                    activePreset = null;
                    undoHistory.clear();
                    message = text("Finalization revoked (full editing unlocked)", "已撤销定稿（已恢复完整编辑）");
                }
                minecraft.setScreen(this);
            }, Component.literal(text("Unfinalize this recoil plan?", "确认撤销定稿？")),
                    Component.literal(text(
                            "Revoking finalization unlocks structural edits. Existing numeric config saves based on this plan may fail to load.",
                            "撤销定稿将解除结构锁定，修改结构后已有的数值配置存档可能加载错误。")),
                    Component.literal(text("Unfinalize", "确认撤销定稿")),
                    CommonComponents.GUI_CANCEL));
        }
    }

    private String defaultStatusMessage() {
        String hint = text("Drag nodes  ·  Wheel zoom  ·  RMB pan  ·  MMB add", "拖拽节点 · 滚轮缩放 · 右键平移 · 中键插入");
        if (finalized && activePreset != null) {
            return text("Preset: ", "当前存档：") + activePreset + "  ·  " + hint;
        }
        return hint;
    }

    String activePreset() {
        return finalized ? activePreset : null;
    }

    private void openPresets() {
        if (!finalized) {
            return;
        }
        finishDrag();
        minecraft.setScreen(new RecoilPresetsScreen(this, projectName));
    }

    private void openSavePreset() {
        if (!finalized) {
            return;
        }
        finishDrag();
        minecraft.setScreen(new RecoilPresetsScreen.SavePrompt(this));
    }

    String createPreset(String name) {
        if (!finalized) {
            return text("Finalize the plan before saving a preset.", "请先定稿方案后再存档参数。");
        }
        RecoilPlan plan = compile();
        if (plan == null) {
            return message;
        }
        RecoilParamPreset preset = RecoilParamPreset.capture(plan.definition());
        try {
            RecoilPlanFiles.createPreset(projectName, name, preset);
            activePreset = name;
            RecoilDefinition withPointer = definition();
            RecoilPlan updatedPlan = RecoilPlan.compile(withPointer, RecoilVariableProviders.registry());
            RecoilPlanFiles.save(projectName, updatedPlan);
            savedDefinition = updatedPlan.definition();
            savedVariablePool = RecoilPlanFiles.captureVariablePool();
            message = text("Parameter preset saved · ", "已创建参数存档 · ") + name;
            return null;
        } catch (IOException | IllegalArgumentException e) {
            return RecoilText.diagnostic(e);
        }
    }

    String loadPreset(String name) {
        if (!finalized) {
            return text("Finalize the plan before loading a preset.", "请先定稿方案后再加载参数存档。");
        }
        try {
            RecoilParamPreset preset = RecoilPlanFiles.loadPreset(projectName, name);
            RecoilPlan merged = preset.applyTo(definition(), name);
            RecoilPlanFiles.save(projectName, merged);
            RecoilPlanFiles.savePreset(projectName, name, RecoilParamPreset.capture(merged.definition()));
            applyLoadedProject(merged, name);
            message = text("Loaded parameter preset · ", "已加载参数存档 · ") + name;
            return null;
        } catch (IOException | IllegalArgumentException e) {
            return RecoilText.diagnostic(e);
        }
    }

    private void applyLoadedProject(RecoilPlan plan, String presetName) {
        finishDrag();
        undoHistory.clear();
        List<CurveDraft> gunCurves = curveGroups.get(EditMode.GUN);
        List<CurveDraft> cameraCurves = curveGroups.get(EditMode.CAMERA);
        gunCurves.clear();
        plan.definition().curves().forEach(curve -> gunCurves.add(new CurveDraft(curve)));
        cameraCurves.clear();
        plan.definition().cameraCurves().forEach(curve -> cameraCurves.add(new CurveDraft(curve)));
        activePreset = presetName;
        for (EditMode mode : EditMode.values()) {
            List<CurveDraft> group = curveGroups.get(mode);
            int idx = curveIndices.get(mode);
            if (group.isEmpty()) {
                curveIndices.put(mode, -1);
            } else if (idx < 0 || idx >= group.size()) {
                curveIndices.put(mode, 0);
            }
        }
        savedDefinition = definition();
        savedVariablePool = RecoilPlanFiles.captureVariablePool();
        setEditingAxis(primaryAxis());
    }

    void onPresetRenamed(String oldName, String newName) {
        if (Objects.equals(activePreset, oldName)) {
            activePreset = newName;
            RecoilPlan plan = compile();
            if (plan != null) {
                try {
                    RecoilPlanFiles.save(projectName, plan);
                    savedDefinition = plan.definition();
                    savedVariablePool = RecoilPlanFiles.captureVariablePool();
                } catch (IOException ignored) {
                    // Project pointer will still be saved on next manual save.
                }
            }
        }
    }

    void onPresetDeleted(String name) {
        if (Objects.equals(activePreset, name)) {
            activePreset = null;
            RecoilPlan plan = compile();
            if (plan != null) {
                try {
                    RecoilPlanFiles.save(projectName, plan);
                    savedDefinition = plan.definition();
                    savedVariablePool = RecoilPlanFiles.captureVariablePool();
                } catch (IOException ignored) {
                    // Project pointer will still be cleared on next manual save.
                }
            }
        }
    }

    private UIElement curveTools() {
        undoButton = button(text("Undo", "撤销"), this::undo);
        undoButton.setActive(!undoHistory.isEmpty());
        undoButton.style(s -> s.tooltips(Component.literal("Ctrl+Z")));
        var factor = new TextField().setNumbersOnlyFloat(-Float.MAX_VALUE, Float.MAX_VALUE).setText("1", false);
        factor.layout(l -> l.width(44).height(17));
        factor.style(s -> s.tooltips(Component.literal(text("Scale multiplier", "倍化倍数"))));
        var scaleAxisSelector = option(ScaleAxis.values(), scaleAxis, value -> scaleAxis = value)
                .selectorStyle(style -> style.maxItemCount(ScaleAxis.values().length));
        scaleAxisSelector.layout(l -> l.width(38).height(17));
        scaleAxisSelector.style(s -> s.tooltips(Component.literal(text(
                "Scale axis: x (stretch time from left endpoint), y (scale value), xy (uniform shape scale)",
                "倍化轴：x（沿 X 轴以左端点不动倍化）、y（沿 Y 轴倍化）、xy（保持形状等比放大）"))));
        var selectAll = button(text("Select all", "全选"), this::selectAllNodes);
        selectAll.style(s -> s.tooltips(Component.literal(text(
                "Ctrl-drag selects on this axis. Ctrl+B-drag selects across visible axes.",
                "按住 Ctrl 拖动可框选当前轴。按住 Ctrl+B 拖动可框选所有可见轴。"))));
        return row().layout(l -> l.flexWrap(FlexWrap.WRAP)).addChildren(
                button(text("Flip", "翻转"), () -> scaleCurve(-1f, ScaleAxis.Y)), selectAll, factor, scaleAxisSelector,
                button(text("Scale", "倍化"), () -> {
                    String input = factor.getRawText();
                    if (isFiniteNumber(input)) {
                        scaleCurve(Float.parseFloat(input), scaleAxis);
                    } else {
                        setStatus(text("Enter a finite multiplier", "请输入有效倍数"));
                    }
                }), undoButton);
    }

    private void rebuildInspector() {
        nodeTime = null;
        nodeValue = null;
        inspector.clearAllChildren();
        List<Axis> editable = editableAxes();
        if (!editable.contains(axis)) {
            setEditingAxis(primaryAxis());
        }
        axisSelector.setCandidates(editable);
        axisSelector.setDisplay(hasCurve() && (panel == Panel.Curve || panel == Panel.Coefficients));
        axisSelector.setSelected(axis, false);
        if (panel == Panel.Pivot) {
            buildPivotInspector();
            return;
        }
        if (panel == Panel.GlobalAliases) {
            Set<String> compoundNames = compoundVariables.stream().map(CompoundVariable::name).collect(Collectors.toSet());
            inspector.addChild(new RecoilAliasEditor(true, finalized, globalAliases, globalAliases,
                    RecoilVariableProviders.registry(),
                    aliases -> globalAliases = aliases,
                    () -> compoundNames, compoundVariables, true));
            return;
        }
        if (curves().isEmpty()) {
            inspector.addChild(label(text("Add a curve to start", "添加一条曲线开始编辑")));
            return;
        }
        CurveDraft curve = draft();
        if (panel == Panel.LocalAliases) {
            Set<String> compoundNames = compoundVariables.stream().map(CompoundVariable::name).collect(Collectors.toSet());
            inspector.addChild(new RecoilAliasEditor(false, finalized, curve.aliases(), globalAliases,
                    RecoilVariableProviders.registry(),
                    aliases -> curve.aliases = aliases,
                    () -> compoundNames, List.of(), false));
            return;
        }
        AxisDraft track = curve.axis(axis);
        switch (panel) {
            case Node -> {
                int selectionSize = selectionSize();
                if (selectionSize == 0) {
                    inspector.addChild(label(text("Select a node in the graph", "请在图表中选中节点")));
                    return;
                }
                List<Node> nodes = track.nodes();
                Node node = nodes.get(nodeIndex);
                String component = axis.id();
                inspector.addChild(label(component + (selectionSize > 1
                        ? text(" · Selected ", " · 已选节点 ") + selectionSize
                        : text(" node ", " 轴节点 ") + (nodeIndex + 1) + " / " + nodes.size())));
                nodeTime = number(text("Time (ms)", "时间 (ms)"), node.time() * 1000f, 0f, RecoilPlan.MAX_TIME * 1000f,
                        value -> moveNodes(selectedTracks(false), (double) (value / 1000f) - nodes.get(nodeIndex).time(), 0f));
                float bound = isEndpoint(nodeIndex, nodes.size()) ? 0f : MAX_NODE_VALUE;
                nodeValue = number(component, node.value(), -bound, bound,
                        value -> moveNodes(selectedTracks(false), 0f, (double) value - nodes.get(nodeIndex).value()));
                nodeTime.addEventListener(UIEvents.FOCUS_OUT, event -> refreshNodeFields());
                nodeValue.addEventListener(UIEvents.FOCUS_OUT, event -> refreshNodeFields());
                if (selectionSize > 1) {
                    inspector.addChild(button(text("Delete selected", "删除选中"), this::deleteNodes));
                    return;
                }
                var segment = new ArrayList<>(List.of("Default"));
                Arrays.stream(Interpolation.values()).map(Enum::name).forEach(segment::add);
                var segmentSelector = selector(segment, node.interpolation() == null ? "Default" : node.interpolation().name(),
                        value -> {
                            Node current = nodes.get(nodeIndex);
                            Interpolation method = value.equals("Default") ? null : Interpolation.valueOf(value);
                            nodes.set(nodeIndex, new Node(current.time(), current.value(), method,
                                    current.tangentIn(), current.tangentOut()));
                            rebuildInspector();
                        });
                segmentSelector.setCandidateUIProvider(value -> label(value == null || value.equals("Default")
                        ? text("Default", "继承默认") : optionLabel(Interpolation.valueOf(value))));
                property(text("Segment", "出段插值"), segmentSelector);
                Interpolation method = outgoingInterpolation(track, node);
                if (method == Interpolation.BEZIER || node.tangentIn() != null || node.tangentOut() != null
                        || nodeIndex > 0 && outgoingInterpolation(track, nodes.get(nodeIndex - 1)) == Interpolation.BEZIER) {
                    number(text("In ", "入切线 ") + component, tangent(node.tangentIn()),
                            -MAX_NODE_SLOPE, MAX_NODE_SLOPE, v -> setTangent(true, v));
                    number(text("Out ", "出切线 ") + component, tangent(node.tangentOut()),
                            -MAX_NODE_SLOPE, MAX_NODE_SLOPE, v -> setTangent(false, v));
                }
                inspector.addChild(row().addChildren(button(text("+ Node", "添加节点"), this::addNode),
                        button(text("Delete", "删除"), this::deleteNodes)));
            }
            case Curve -> {
                var output = new Toggle().setText(Component.literal(text("Enable axis output", "启用轴输出")))
                        .setOn(track.enabled, false);
                output.setOnToggleChanged(on -> {
                    if (!finalized) {
                        track.enabled = on;
                    }
                });
                output.setActive(!finalized);
                output.layout(l -> l.height(17));
                inspector.addChild(output);
                var name = new TextField().setText(curve.id(), false).setTextResponder(value -> {
                    if (!finalized) {
                        curve.id = value;
                    }
                });
                name.setActive(!finalized);
                property(text("ID", "标识"), name);
                if (editMode == EditMode.CAMERA) {
                    var targetSelector = option(CameraTarget.values(), curve.cameraTarget(), target -> {
                        if (finalized) {
                            return;
                        }
                        curve.cameraTarget = target;
                        refreshVisibilityToggles();
                        if (!isAxisEditable(axis)) {
                            setEditingAxis(primaryAxis());
                        }
                        graph.fit();
                        rebuildInspector();
                    });
                    targetSelector.setActive(!finalized);
                    property(text("Output target", "输出目标"), targetSelector);
                } else if (axis.target() == Target.ROTATION) {
                    buildPivotWeights(track);
                }
                var orderField = number(text("Order", "执行顺序"), track.order, -10000, 10000, value -> {
                    if (!finalized) {
                        track.order = Math.round(value);
                    }
                });
                orderField.setActive(!finalized);
                property(text("Default", "默认插值"), option(Interpolation.values(), track.interpolation(), v -> track.interpolation = v));
                var policySelector = option(EventPolicy.values(), track.policy, v -> {
                    if (!finalized) {
                        track.policy = v;
                    }
                });
                policySelector.setActive(!finalized);
                property(text("Policy", "事件策略"), policySelector);
                number(text("Decay / s", "衰减 / 秒"), track.decay, 0f, 120f, value -> track.decay = value);
                property(text("Time map", "时间映射"), option(TimeMapping.values(), track.mapping, v -> {
                    track.mapping = v;
                    rebuildInspector();
                }));
                if (track.mapping == TimeMapping.SHOT_INTERVAL) {
                    number(text("Active (ms)", "起效末点 (ms)"), track.activeEnd * 1000f, 0f, RecoilPlan.MAX_TIME * 1000f,
                            v -> track.activeEnd = v / 1000f);
                    number(text("Active shots", "起效间隔数"), track.activeIntervals, .05f, 12f, v -> track.activeIntervals = v);
                    number(text("Return shots", "回正间隔数"), track.recoveryIntervals, .05f, 12f, v -> track.recoveryIntervals = v);
                }
                if (editMode == EditMode.GUN && (axis == Axis.RX || axis == Axis.RY)) {
                    number(text("Kick gain", "弹道增益"), track.ballisticGain, 0f, 1f, v -> track.ballisticGain = v);
                }
            }
            case Coefficients -> {
                var registry = RecoilVariableProviders.registry();
                var aliases = new AliasResolver(registry, curve.aliases(), globalAliases, compoundVariables);
                coefficient(text("Amplitude", "幅度系数"), track.amplitude, false, aliases,
                        source -> track.amplitude = source);
                coefficient(text("Time scale", "倍速系数"), track.timeScale, true, aliases,
                        source -> track.timeScale = source);
            }
            case Pivot, LocalAliases, GlobalAliases -> throw new AssertionError();
        }
    }

    private void buildPivotWeights(AxisDraft track) {
        List<PivotWeight> weights = track.pivotWeights;
        inspector.addChild(button(text("Apply pivots", "应用枢轴") + " (" + weights.size() + ")", () -> {
            track.pivotWeightsExpanded = !track.pivotWeightsExpanded;
            rebuildInspector();
        }).style(s -> s.tooltips(Component.literal(text("Add or edit pivots in Manage pivots.",
                "在「枢轴管理」中添加或编辑枢轴。")))));
        if (!track.pivotWeightsExpanded) {
            return;
        }

        var available = new ArrayList<String>();
        available.add(ORIGIN.id());
        pivots.forEach(pivot -> available.add(pivot.id));
        weights.forEach(weight -> available.remove(weight.pivotId()));
        var coefficients = new ArrayList<TextField>();
        for (int i = 0; i < weights.size(); i++) {
            int index = i;
            PivotWeight weight = weights.get(index);
            var choices = new ArrayList<>(available);
            choices.addFirst(weight.pivotId());
            var pivotChoice = selector(choices, weight.pivotId(), id -> {
                if (finalized) {
                    return;
                }
                weights.set(index, new PivotWeight(id, weights.get(index).coefficient()));
                rebuildInspector();
            }).setCandidateUIProvider(id -> label(pivotLabel(id))
                    .textStyle(s -> s.adaptiveWidth(false).textWrap(TextWrap.HOVER_ROLL)));
            pivotChoice.layout(l -> l.flex(1).height(17).minWidth(0));
            pivotChoice.setActive(!finalized);
            var pivotRow = row().addChild(pivotChoice);
            if (!finalized && weights.size() > 1) {
                pivotRow.addChild(button("×", () -> {
                    weights.remove(index);
                    rebuildInspector();
                }).style(s -> s.tooltips(Component.literal(text("Remove pivot", "移除枢轴")))));
            }
            inspector.addChild(pivotRow);

            var coefficient = new TextField().setTextValidator(RecoilEditorScreen::isFiniteNumber)
                    .setCharValidator(c -> Character.isDigit(c) || ".+-eE".indexOf(c) >= 0)
                    .setText(Float.toString(weight.coefficient()), false)
                    .setTextResponder(value -> {
                        if (!finalized) {
                            weights.set(index,
                                    new PivotWeight(weights.get(index).pivotId(), Float.parseFloat(value)));
                        }
                    });
            coefficient.setActive(!finalized);
            coefficients.add(coefficient);
            property(text("Coefficient", "系数"), coefficient);
        }

        if (!finalized && weights.size() < RecoilPlan.MAX_PIVOTS_PER_AXIS && !available.isEmpty()) {
            inspector.addChild(button(text("+ Pivot", "添加枢轴"), () -> {
                weights.add(new PivotWeight(available.getFirst(), 1f));
                rebuildInspector();
            }));
        }
        if (!finalized) {
            inspector.addChild(button(text("Normalize", "归一化"), () -> {
                if (coefficients.stream().anyMatch(TextField::isError)) {
                    setStatus(text("Enter valid pivot coefficients first", "请先输入有效的枢轴系数"));
                    return;
                }
                if (!RecoilPlan.normalizePivotWeights(weights)) {
                    setStatus(text("All pivot coefficients are zero", "枢轴系数全为零，无法归一化"));
                    return;
                }
                for (int i = 0; i < weights.size(); i++) {
                    coefficients.get(i).setText(Float.toString(weights.get(i).coefficient()), false);
                }
                setStatus(text("Pivot coefficients normalized", "已归一化枢轴系数"));
            }).style(s -> s.tooltips(Component.literal(text("Divide each coefficient by the sum of their absolute values.",
                    "将各系数除以绝对值之和，保留正负号。")))));
        }
    }

    private static boolean isFiniteNumber(String value) {
        try {
            return Float.isFinite(Float.parseFloat(value));
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    private void buildPivotInspector() {
        var addPivotButton = button(text("+ Pivot", "添加枢轴"), this::addPivot);
        var deletePivotButton = button(text("Delete pivot", "删除枢轴"), this::deletePivot);
        addPivotButton.setActive(!finalized);
        deletePivotButton.setActive(!finalized && pivotIndex >= 0);
        inspector.addChild(row().addChildren(addPivotButton, deletePivotButton));
        if (pivots.isEmpty()) {
            inspector.addChild(label(text("Model origin is available on each curve", "曲线可直接选择模型原点")));
            return;
        }
        var indices = java.util.stream.IntStream.range(0, pivots.size()).boxed().toList();
        var menu = selector(indices, pivotIndex, index -> {
            pivotIndex = index;
            rebuildInspector();
        }).setCandidateUIProvider(index -> label(index == null || index >= pivots.size()
                ? "" : pivots.get(index).label()));
        menu.layout(l -> l.widthPercent(100).height(17));
        inspector.addChild(menu);
        PivotDraft pivot = pivots.get(pivotIndex);
        var pivotName = new TextField().setText(pivot.name, false).setTextResponder(name -> {
            if (finalized) {
                return;
            }
            pivot.name = name.trim();
            menu.setCandidateUIProvider(index -> label(index == null || index >= pivots.size()
                    ? "" : pivots.get(index).label()));
        });
        pivotName.setActive(!finalized);
        property(text("Name", "名称"), pivotName);
        var pivotType = option(PivotType.values(), pivot.type, type -> {
            if (finalized) {
                return;
            }
            pivot.type = type;
            rebuildInspector();
        });
        pivotType.setActive(!finalized);
        property(text("Pivot type", "枢轴类型"), pivotType);
        if (pivot.type == PivotType.BONE) {
            buildBonePicker(pivot);
        }
        inspector.addChild(label(text("Model-space offset", "模型坐标偏移")));
        for (int i = 0; i < 3; i++) {
            int component = i;
            var offsetField = number("XYZ".substring(i, i + 1), pivot.offset.component(i), -10f, 10f,
                    v -> {
                        if (!finalized) {
                            pivot.offset = pivot.offset.withComponent(component, v);
                        }
                    });
            offsetField.setActive(!finalized);
        }
    }

    private void buildBonePicker(PivotDraft pivot) {
        inspector.addChild(label(text("Bone", "骨骼")));
        var names = RecoilPivots.boneNames(RecoilPivots.heldModel());
        var search = new TextField();
        search.layout(l -> l.widthPercent(100).height(17));
        search.setActive(!finalized);
        if (names.isEmpty()) {
            search.setText(pivot.boneName, false).setTextResponder(name -> {
                if (!finalized) {
                    pivot.boneName = name.trim();
                }
            });
            inspector.addChildren(search, label(text("Hold a gun to search its bones", "手持武器可搜索其骨骼"))
                    .textStyle(s -> s.adaptiveWidth(false).adaptiveHeight(true).textWrap(TextWrap.WRAP)));
            return;
        }

        var selected = new Label();
        selected.textStyle(s -> s.adaptiveWidth(false).adaptiveHeight(true).textWrap(TextWrap.WRAP));
        selected.setText(pivot.boneName.isEmpty() ? text("No bone selected", "尚未选择骨骼") : pivot.boneName, false);
        search.textFieldStyle(s -> s.placeholder(Component.literal(text("Search bones", "搜索骨骼"))));
        var results = new UIElement().layout(l -> l.widthPercent(100).gapAll(2));
        results.setDisplay(false);
        search.setTextResponder(value -> {
            String query = value.strip().toLowerCase(Locale.ROOT);
            results.clearAllChildren();
            results.setDisplay(!query.isEmpty());
            if (query.isEmpty()) {
                return;
            }
            for (String name : names) {
                if (name.toLowerCase(Locale.ROOT).contains(query)) {
                    var match = new Button().setText(Component.literal(name)).setOnClick(event -> {
                        pivot.boneName = name;
                        selected.setText(name, false);
                        search.setText("", false);
                        results.clearAllChildren();
                        results.setDisplay(false);
                    });
                    match.layout(l -> l.widthPercent(100).heightAuto().minHeight(17));
                    match.text.layout(l -> l.heightAuto().flex(1).minWidth(0));
                    match.textStyle(s -> s.adaptiveWidth(false).adaptiveHeight(true).textWrap(TextWrap.WRAP));
                    results.addChild(match);
                }
            }
            if (results.getChildren().isEmpty()) {
                results.addChild(label(text("No matching bones", "没有匹配的骨骼")));
            }
        });
        inspector.addChildren(selected, search, results);
    }

    private String pivotLabel(String id) {
        if (ORIGIN.id().equals(id)) {
            return text("Model origin", "模型原点");
        }
        for (PivotDraft pivot : pivots) {
            if (pivot.id.equals(id)) {
                return pivot.label();
            }
        }
        return Objects.toString(id, "");
    }

    private void addPivot() {
        if (finalized) {
            return;
        }
        if (pivots.size() >= RecoilPlan.MAX_PIVOTS) {
            setStatus(text("Pivot limit reached", "枢轴数已达上限"));
            return;
        }
        var ids = new HashSet<String>();
        pivots.forEach(pivot -> ids.add(pivot.id));
        int suffix = 1;
        while (ids.contains("pivot_" + suffix)) {
            suffix++;
        }
        pivots.add(new PivotDraft(new Pivot("pivot_" + suffix, "", PivotType.MODEL, Vec.ZERO, null)));
        pivotIndex = pivots.size() - 1;
        rebuildInspector();
    }

    private void deletePivot() {
        if (finalized || pivotIndex < 0) {
            return;
        }
        PivotDraft pivot = pivots.get(pivotIndex);
        var users = curveGroups.get(EditMode.GUN).stream()
                .filter(curve -> Arrays.stream(AXES).map(curve::axis)
                        .flatMap(track -> track.pivotWeights.stream())
                        .anyMatch(weight -> pivot.id.equals(weight.pivotId())))
                .map(CurveDraft::id).toList();
        if (!users.isEmpty()) {
            setStatus(text("Change the pivot on these curves first · ", "请先为这些曲线改选枢轴 · ")
                    + String.join(", ", users));
            return;
        }
        pivots.remove(pivotIndex);
        pivotIndex = Math.min(pivotIndex, pivots.size() - 1);
        rebuildInspector();
    }

    private void addCurve() {
        if (finalized) {
            return;
        }
        List<CurveDraft> current = curves();
        if (current.size() >= RecoilPlan.MAX_CURVES) {
            setStatus(text("Curve limit reached", "曲线数已达上限"));
            return;
        }
        var ids = new HashSet<String>();
        var orders = new HashSet<Integer>();
        for (CurveDraft curve : current) {
            ids.add(curve.id());
            for (Axis component : AXES) {
                orders.add(curve.axis(component).order);
            }
        }
        int suffix = 1;
        while (ids.contains("curve_" + suffix)) {
            suffix++;
        }
        int order = 10;
        while (orders.contains(order)) {
            order += 10;
        }
        // A blank curve includes a middle node so it can be edited immediately.
        var nodes = List.of(new Node(0f, 0f, null, null, null), new Node(.1f, 0f, null, null, null),
                new Node(.2f, 0f, null, null, null));
        var timing = new Timing(TimeMapping.NATIVE, .1f, 1f, 1f);
        var variables = new Variables(1f, 0f, Distribution.UNIFORM, 1f);
        var translation = new AxisCurve(false, false, nodes, order, List.of(), Interpolation.SMOOTH,
                EventPolicy.SINGLE, 0f, timing, variables, 0f, Coefficients.DEFAULT);
        var rotation = new AxisCurve(true, true, nodes, order, List.of(ORIGIN_WEIGHT), Interpolation.SMOOTH,
                EventPolicy.SINGLE, 0f, timing, variables, 0f, Coefficients.DEFAULT);
        var disabledRotation = new AxisCurve(false, false, nodes, order, List.of(ORIGIN_WEIGHT), Interpolation.SMOOTH,
                EventPolicy.SINGLE, 0f, timing, variables, 0f, Coefficients.DEFAULT);
        var curve = editMode == EditMode.CAMERA
                ? new RecoilDefinition.Curve("curve_" + suffix, translation, translation, translation,
                        rotation, rotation, disabledRotation, AliasScope.EMPTY, CameraTarget.VIEW_SPEED)
                : new RecoilDefinition.Curve("curve_" + suffix, translation, translation, translation,
                        rotation, rotation, rotation);
        current.add(new CurveDraft(curve));
        setCurveIndex(current.size() - 1);
        refreshCurves();
        selectCurve(curveIndex());
        selectPanel(Panel.Node);
    }

    private void deleteCurve() {
        if (finalized) {
            return;
        }
        List<CurveDraft> current = curves();
        if (current.isEmpty()) {
            return;
        }
        int index = curveIndex();
        String deleted = current.remove(index).id();
        setCurveIndex(Math.min(index, current.size() - 1));
        refreshCurves();
        selectCurve(curveIndex());
        setStatus(text("Deleted curve · ", "已删除曲线 · ") + deleted);
    }

    private static Interpolation outgoingInterpolation(CurveAxis track, Node node) {
        Interpolation method = node.interpolation();
        return method == null ? track.interpolation() : method;
    }

    private static float tangent(Float tangent) {
        return tangent == null ? 0f : tangent;
    }

    private void setTangent(boolean incoming, float slope) {
        var nodes = axisNodes();
        Node node = nodes.get(nodeIndex);
        nodes.set(nodeIndex, new Node(node.time(), node.value(), node.interpolation(),
                incoming ? Float.valueOf(slope) : node.tangentIn(),
                incoming ? node.tangentOut() : Float.valueOf(slope)));
    }

    private void selectEditMode(EditMode mode) {
        if (mode == null || mode == editMode) {
            return;
        }
        finishDrag();
        editMode = mode;
        List<CurveDraft> current = curves();
        int index = curveIndex();
        if (index >= current.size()) {
            setCurveIndex(current.size() - 1);
        } else if (index < 0 && !current.isEmpty()) {
            setCurveIndex(0);
        }
        refreshPanels();
        refreshCurves();
        refreshVisibilityToggles();
        setEditingAxis(primaryAxis());
        graph.fit();
        rebuildInspector();
    }

    private Panel[] availablePanels() {
        return Arrays.stream(Panel.values())
                .filter(value -> value != Panel.GlobalAliases && (editMode == EditMode.GUN || value != Panel.Pivot))
                .toArray(Panel[]::new);
    }

    private void refreshPanels() {
        if (editMode == EditMode.CAMERA && panel == Panel.Pivot) {
            panel = Panel.Node;
        }
        Panel[] panels = availablePanels();
        panelSelector.setCandidates(Arrays.asList(panels));
        panelSelector.selectorStyle(style -> style.maxItemCount(panels.length));
        panelSelector.setSelected(panel, false);
    }

    private void refreshCurves() {
        List<CurveDraft> current = curves();
        curveSelector.setCandidates(java.util.stream.IntStream.range(0, current.size()).boxed().toList());
        int index = curveIndex();
        curveSelector.setSelected(index < 0 ? null : index, false);
        if (addCurveButton != null) {
            addCurveButton.setActive(!finalized);
        }
        if (deleteCurveButton != null) {
            deleteCurveButton.setActive(!finalized && !current.isEmpty());
        }
    }

    private void selectCurve(Integer index) {
        setCurveIndex(index == null ? -1 : index);
        refreshVisibilityToggles();
        setEditingAxis(primaryAxis());
        graph.fit();
        rebuildInspector();
    }

    private boolean isAxisEditable(Axis component) {
        if (editMode == EditMode.GUN || !hasCurve()) {
            return true;
        }
        return draft().cameraTarget().allows(component);
    }

    private List<Axis> editableAxes() {
        return Arrays.stream(AXES).filter(this::isAxisEditable).toList();
    }

    private void refreshVisibilityToggles() {
        for (Axis component : AXES) {
            Toggle toggle = visibilityToggles[component.ordinal()];
            boolean editable = isAxisEditable(component);
            toggle.setDisplay(editable);
            toggle.setOn(editable && isAxisVisible(component), false);
            toggle.setActive(hasCurve() && editable);
        }
    }

    private Axis primaryAxis() {
        Axis selected = Axis.RX;
        float largest = -1f;
        for (Axis component : editableAxes()) {
            if (!isAxisVisible(component)) {
                continue;
            }
            for (Node node : axisNodes(component)) {
                float value = Math.abs(node.value());
                if (value > largest) {
                    largest = value;
                    selected = component;
                }
            }
        }
        return selected;
    }

    private void setAxisVisible(Axis component, boolean shown) {
        if (!hasCurve() || !isAxisEditable(component)) {
            return;
        }
        draft().axis(component).visible = shown;
        if (panel == Panel.Node && (shown || axis == component)) {
            setEditingAxis(shown ? component : primaryAxis());
        }
        graph.fit();
        rebuildInspector();
    }

    private void setEditingAxis(Axis component) {
        finishDrag();
        axis = component;
        setNodeSelection(1);
    }

    private void setNodeSelection(int index) {
        selectedNodes.clear();
        var selection = new BitSet();
        selection.set(index);
        selectedNodes.put(axis, selection);
        nodeIndex = index;
    }

    private void selectNode(int index) {
        setNodeSelection(index);
        selectPanel(Panel.Node);
    }

    private void toggleNode(RecoilCurveGraph.NodeHit picked) {
        if (axis != picked.axis()) {
            axis = picked.axis();
            selectNode(picked.index());
            return;
        }
        int index = picked.index();
        BitSet selection = selectedNodes.computeIfAbsent(axis, component -> new BitSet());
        if (!selection.get(index) || selectionSize() > 1) {
            selection.flip(index);
            if (selection.isEmpty()) {
                selectedNodes.remove(axis);
            }
            updateSelectionAnchor(index);
        }
        selectPanel(Panel.Node);
    }

    private void selectBox(RecoilCurveGraph.SelectionBox box) {
        if (!box.isDrag()) {
            var picked = graph.nodeAt(box.startX(), box.startY());
            if (picked != null) {
                toggleNode(picked);
            }
            return;
        }
        selectedNodes.clear();
        for (Axis component : AXES) {
            if (isAxisVisible(component) && (box.allAxes() || component == axis)) {
                BitSet hits = graph.nodesIn(component, box);
                if (!hits.isEmpty()) {
                    selectedNodes.put(component, hits);
                }
            }
        }
        updateSelectionAnchor(nodeIndex);
        selectPanel(Panel.Node);
    }

    private void updateSelectionAnchor(int preferredIndex) {
        if (selectedNodes.isEmpty()) {
            return;
        }
        if (!selectedNodes.containsKey(axis)) {
            axis = selectedNodes.keySet().iterator().next();
            preferredIndex = -1;
        }
        BitSet selection = selectedNodes.get(axis);
        nodeIndex = preferredIndex >= 0 && selection.get(preferredIndex) ? preferredIndex : selection.nextSetBit(0);
    }

    private void selectAllNodes() {
        if (!hasCurve()) {
            return;
        }
        int count = axisNodes().size();
        selectedNodes.clear();
        var selection = new BitSet(count);
        selection.set(0, count);
        selectedNodes.put(axis, selection);
        if (count > 2 && isEndpoint(nodeIndex, count)) {
            nodeIndex = 1;
        }
        selectPanel(Panel.Node);
    }

    private void selectPanel(Panel selected) {
        panel = selected;
        panelSelector.setSelected(selected, false);
        rebuildInspector();
    }

    Axis axis() { return axis; }
    boolean hasCurve() { return curveIndex() >= 0; }
    boolean isAxisVisible(Axis axis) { return hasCurve() && isAxisEditable(axis) && draft().axis(axis).visible; }
    CurveAxis curveAxis(Axis axis) { return draft().axis(axis); }
    boolean isNodeSelected(Axis axis, int index) {
        BitSet selection = selectedNodes.get(axis);
        return selection != null && selection.get(index);
    }
    RecoilCurveGraph.SelectionBox selectionBox() { return selectionBox; }
    private List<CurveDraft> curves() { return curveGroups.get(editMode); }
    private int curveIndex() { return curveIndices.get(editMode); }
    private void setCurveIndex(int index) { curveIndices.put(editMode, index); }
    private CurveDraft draft() { return curves().get(curveIndex()); }
    private List<Node> axisNodes() { return axisNodes(axis); }
    private List<Node> axisNodes(Axis axis) { return draft().axis(axis).nodes(); }

    private int selectionSize() {
        return selectedNodes.values().stream().mapToInt(BitSet::cardinality).sum();
    }

    private Map<Axis, List<Node>> selectedTracks(boolean copy) {
        var tracks = new EnumMap<Axis, List<Node>>(Axis.class);
        for (Axis component : selectedNodes.keySet()) {
            List<Node> nodes = axisNodes(component);
            tracks.put(component, copy ? List.copyOf(nodes) : nodes);
        }
        return tracks;
    }

    private static boolean isEndpoint(int index, int count) {
        return index == 0 || index == count - 1;
    }

    private void moveNodes(Map<Axis, List<Node>> startingTracks, double timeDelta, double valueDelta) {
        double minTimeDelta = -RecoilPlan.MAX_TIME;
        double maxTimeDelta = RecoilPlan.MAX_TIME;
        double minValueDelta = -2d * MAX_NODE_VALUE;
        double maxValueDelta = 2d * MAX_NODE_VALUE;
        // Only the edges of each selected block can hit stationary nodes.
        double spacing = RecoilPlan.MIN_NODE_SPACING * 1.01;
        for (var entry : startingTracks.entrySet()) {
            List<Node> nodes = entry.getValue();
            BitSet selection = selectedNodes.get(entry.getKey());
            minTimeDelta = Math.max(minTimeDelta, -nodes.get(selection.nextSetBit(0)).time());
            maxTimeDelta = Math.min(maxTimeDelta, RecoilPlan.MAX_TIME - (double) nodes.get(selection.length() - 1).time());
            for (int i = selection.nextSetBit(0); i >= 0; i = selection.nextSetBit(i + 1)) {
                Node node = nodes.get(i);
                if (i > 0 && !selection.get(i - 1)) {
                    minTimeDelta = Math.max(minTimeDelta, nodes.get(i - 1).time() + spacing - node.time());
                }
                if (i + 1 < nodes.size() && !selection.get(i + 1)) {
                    maxTimeDelta = Math.min(maxTimeDelta, nodes.get(i + 1).time() - spacing - node.time());
                }
                if (!isEndpoint(i, nodes.size())) {
                    minValueDelta = Math.max(minValueDelta, -MAX_NODE_VALUE - (double) node.value());
                    maxValueDelta = Math.min(maxValueDelta, MAX_NODE_VALUE - (double) node.value());
                }
            }
        }
        double timeShift = Math.clamp(timeDelta, Math.min(0, minTimeDelta), Math.max(0, maxTimeDelta));
        double valueShift = Math.clamp(valueDelta, minValueDelta, maxValueDelta);

        // A shared shift must also preserve spacing after conversion back to float.
        for (var entry : startingTracks.entrySet()) {
            if (!validTimeShift(entry.getValue(), selectedNodes.get(entry.getKey()), timeShift)) {
                timeShift = 0d;
                break;
            }
        }
        for (var entry : startingTracks.entrySet()) {
            List<Node> startingNodes = entry.getValue();
            List<Node> nodes = axisNodes(entry.getKey());
            BitSet selection = selectedNodes.get(entry.getKey());
            for (int i = selection.nextSetBit(0); i >= 0; i = selection.nextSetBit(i + 1)) {
                Node node = startingNodes.get(i);
                float time = (float) (node.time() + timeShift);
                float value = isEndpoint(i, nodes.size()) ? node.value() : (float) (node.value() + valueShift);
                nodes.set(i, new Node(time, value, node.interpolation(), node.tangentIn(), node.tangentOut()));
            }
        }
    }

    private static boolean validTimeShift(List<Node> nodes, BitSet selection, double shift) {
        float previous = -1f;
        for (int i = 0; i < nodes.size(); i++) {
            float time = nodes.get(i).time();
            if (selection.get(i)) {
                time = (float) (time + shift);
            }
            if (time - previous < RecoilPlan.MIN_NODE_SPACING) {
                return false;
            }
            previous = time;
        }
        return true;
    }

    private void scaleCurve(float multiplier, ScaleAxis mode) {
        if (!hasCurve()) {
            return;
        }
        boolean scaleX = mode == ScaleAxis.X || mode == ScaleAxis.XY;
        boolean scaleY = mode == ScaleAxis.Y || mode == ScaleAxis.XY;
        if (scaleX && !(multiplier > 0f)) {
            setStatus(text("X and XY scaling require a positive multiplier", "X 和 XY 倍化需要大于 0 的倍数"));
            return;
        }
        List<Node> nodes = axisNodes();
        if (nodes.isEmpty()) {
            return;
        }
        float xScale = scaleX ? multiplier : 1f;
        float yScale = scaleY ? multiplier : 1f;
        float slopeScale = yScale / xScale;
        float originTime = nodes.getFirst().time();
        var scaled = new ArrayList<Node>(nodes.size());
        float previousTime = -1f;
        for (int i = 0; i < nodes.size(); i++) {
            Node node = nodes.get(i);
            float time = !scaleX || i == 0 ? node.time() : originTime + (node.time() - originTime) * xScale;
            if (!Float.isFinite(time) || time < 0f || time > RecoilPlan.MAX_TIME) {
                setStatus(text("Multiplier exceeds the curve time range", "倍化后的节点时间超出允许范围"));
                return;
            }
            if (i > 0 && time - previousTime < RecoilPlan.MIN_NODE_SPACING) {
                setStatus(text("Multiplier makes nodes too close together", "倍化后的节点间距过小"));
                return;
            }
            float value = scaleY ? node.value() * yScale : node.value();
            Float in = scaleTangent(node.tangentIn(), slopeScale);
            Float out = scaleTangent(node.tangentOut(), slopeScale);
            if (!Float.isFinite(value) || Math.abs(value) > MAX_NODE_VALUE
                    || !Float.isFinite(tangent(in)) || Math.abs(tangent(in)) > MAX_NODE_SLOPE
                    || !Float.isFinite(tangent(out)) || Math.abs(tangent(out)) > MAX_NODE_SLOPE) {
                setStatus(text("Multiplier exceeds the node value or tangent limit", "倍化后的节点值或切线超出允许范围"));
                return;
            }
            scaled.add(new Node(time == 0f ? 0f : time, value == 0f ? 0f : value, node.interpolation(), in, out));
            previousTime = time;
        }
        nodes.clear();
        nodes.addAll(scaled);
        graph.fit();
        rebuildInspector();
    }

    private static Float scaleTangent(Float tangent, float slopeScale) {
        if (tangent == null) {
            return null;
        }
        float scaled = tangent * slopeScale;
        return scaled == 0f ? 0f : scaled;
    }

    private void addNode() {
        CurveAxis track = curveAxis(axis);
        List<Node> nodes = track.nodes();
        int from = Math.min(nodeIndex, nodes.size() - 2);
        float time = (nodes.get(from).time() + nodes.get(from + 1).time()) * .5f;
        addNodeAt(time, track.sample(time));
    }

    private void addNodeAt(float time, float value) {
        List<Node> nodes = axisNodes();
        if (nodes.size() == RecoilPlan.MAX_NODES) {
            setStatus(text("Too many nodes", "节点数已达上限"));
            return;
        }
        int i = 1;
        while (i < nodes.size() && nodes.get(i).time() < time) {
            i++;
        }
        if (i >= nodes.size() || time - nodes.get(i - 1).time() < RecoilPlan.MIN_NODE_SPACING
                || nodes.get(i).time() - time < RecoilPlan.MIN_NODE_SPACING) {
            setStatus(text("Insert between two nodes with enough time between them", "请在间距足够的两个节点之间插入"));
            return;
        }
        nodes.add(i, new Node(time, clampNodeValue(value), nodes.get(i - 1).interpolation(), null, null));
        selectNode(i);
    }

    private static float clampNodeValue(float value) {
        return Math.clamp(value, -MAX_NODE_VALUE, MAX_NODE_VALUE);
    }

    private void deleteNodes() {
        boolean removed = false;
        int nextIndex = nodeIndex;
        for (var entry : selectedNodes.entrySet()) {
            var nodes = axisNodes(entry.getKey());
            BitSet selection = entry.getValue();
            for (int i = selection.previousSetBit(nodes.size() - 2); i > 0; i = selection.previousSetBit(i - 1)) {
                nodes.remove(i);
                removed = true;
                if (entry.getKey() == axis) {
                    nextIndex = i - 1;
                }
            }
        }
        if (removed) {
            selectNode(nextIndex);
        } else {
            setStatus(text("The two zero endpoints mark the start and end", "首尾零值节点定义曲线的起止位置"));
        }
    }

    private void startNodeDrag(double x, double y) {
        var picked = graph.nodeAt(x, y);
        if (picked == null) {
            dragButton = -1;
            if (selectionSize() > 1) {
                selectNode(nodeIndex);
            }
            return;
        }
        axis = picked.axis();
        if (isNodeSelected(axis, picked.index())) {
            nodeIndex = picked.index();
            selectPanel(Panel.Node);
        } else {
            selectNode(picked.index());
        }
        beforeDrag = snapshot();
        dragNodes = selectedTracks(true);
        dragStartTime = graph.timeAt(x);
        dragStartValue = graph.valueAt(y);
    }

    private void finishDrag() {
        if (beforeDrag != null) {
            remember(beforeDrag, null);
        }
        beforeDrag = null;
        dragButton = -1;
        dragNodes = null;
        selectionBox = null;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        finishDrag();
        editingTextField = null;
        return trackEdit(() -> super.mouseClicked(x, y, button), null);
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (dragButton == button) {
            if (selectionBox != null) {
                selectionBox = new RecoilCurveGraph.SelectionBox(selectionBox.startX(), selectionBox.startY(),
                        x, y, selectionBox.allAxes());
            } else if (button == 0) {
                moveNodes(dragNodes, (double) graph.timeAt(x) - dragStartTime,
                        (double) graph.valueAt(y) - dragStartValue);
                refreshNodeFields();
            } else {
                graph.pan(dx, dy);
            }
            return true;
        }
        return super.mouseDragged(x, y, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        boolean handled = trackEdit(() -> super.mouseReleased(x, y, button), null);
        if (dragButton == button) {
            if (selectionBox != null) {
                selectBox(new RecoilCurveGraph.SelectionBox(selectionBox.startX(), selectionBox.startY(),
                        x, y, selectionBox.allAxes()));
            }
            finishDrag();
            return true;
        }
        return handled;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        return trackEdit(() -> super.mouseScrolled(x, y, scrollX, scrollY), focusedTextField());
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == GLFW.GLFW_KEY_Z && (modifiers & GLFW.GLFW_MOD_CONTROL) != 0
                && (modifiers & (GLFW.GLFW_MOD_SHIFT | GLFW.GLFW_MOD_ALT | GLFW.GLFW_MOD_SUPER)) == 0) {
            undo();
            return true;
        }
        return trackEdit(() -> super.keyPressed(key, scanCode, modifiers), focusedTextField());
    }

    @Override
    public boolean charTyped(char character, int modifiers) {
        return trackEdit(() -> super.charTyped(character, modifiers), focusedTextField());
    }

    private UIElement focusedTextField() {
        var focused = graph.getModularUI().getFocusedElement();
        return focused instanceof TextField || focused instanceof TextArea ? focused : null;
    }

    private boolean trackEdit(BooleanSupplier input, UIElement textField) {
        EditState before = snapshot();
        long previousUndoCount = undoCount;
        boolean handled = input.getAsBoolean();
        if (undoCount == previousUndoCount) {
            remember(before, textField);
        }
        return handled;
    }

    private EditState snapshot() {
        var selection = new EnumMap<Axis, BitSet>(Axis.class);
        selectedNodes.forEach((component, nodes) -> selection.put(component, (BitSet) nodes.clone()));
        return new EditState(definition(), RecoilPlanFiles.captureVariablePool(), editMode, curveIndices.get(EditMode.GUN),
                curveIndices.get(EditMode.CAMERA), pivotIndex, panel, axis, nodeIndex, selection);
    }

    private void remember(EditState before, UIElement textField) {
        if (before.definition().equals(definition())
                && Objects.equals(before.variablePool(), RecoilPlanFiles.captureVariablePool())) {
            return;
        }
        // Text input in one focused field is a single edit.
        if (textField == null || textField != editingTextField) {
            if (undoHistory.size() == MAX_STEPS) {
                undoHistory.removeFirst();
            }
            undoHistory.addLast(before);
            undoButton.setActive(true);
        }
        editingTextField = textField;
    }

    private void undo() {
        finishDrag();
        EditState previous = undoHistory.pollLast();
        if (previous == null) {
            return;
        }
        undoCount++;
        graph.getModularUI().clearFocus();
        editingTextField = null;
        List<CurveDraft> gunCurves = curveGroups.get(EditMode.GUN);
        List<CurveDraft> cameraCurves = curveGroups.get(EditMode.CAMERA);
        gunCurves.clear();
        previous.definition().curves().forEach(curve -> gunCurves.add(new CurveDraft(curve)));
        cameraCurves.clear();
        previous.definition().cameraCurves().forEach(curve -> cameraCurves.add(new CurveDraft(curve)));
        pivots.clear();
        previous.definition().pivots().forEach(pivot -> pivots.add(new PivotDraft(pivot)));
        RecoilPlanFiles.loadVariablePool(previous.variablePool());
        globalAliases = previous.definition().globalAliases();
        compoundVariables = new ArrayList<>(previous.definition().compoundVariables());
        editMode = previous.editMode();
        curveIndices.put(EditMode.GUN, previous.gunCurveIndex());
        curveIndices.put(EditMode.CAMERA, previous.cameraCurveIndex());
        pivotIndex = previous.pivotIndex();
        axis = previous.axis();
        nodeIndex = previous.nodeIndex();
        selectedNodes.clear();
        selectedNodes.putAll(previous.selection());
        modeSelector.setSelected(editMode, false);
        panel = previous.panel();
        refreshPanels();
        refreshCurves();
        refreshVisibilityToggles();
        graph.fit();
        selectPanel(panel);
        undoButton.setActive(!undoHistory.isEmpty());
    }

    private void refreshNodeFields() {
        if (nodeTime == null) {
            return;
        }
        Node node = axisNodes().get(nodeIndex);
        nodeTime.setText(Float.toString(node.time() * 1000f), false);
        nodeValue.setText(Float.toString(node.value()), false);
    }

    private RecoilDefinition definition() {
        return new RecoilDefinition(VERSION, pivots.stream().map(PivotDraft::definition).toList(),
                curveGroups.get(EditMode.GUN).stream().map(CurveDraft::definition).toList(),
                curveGroups.get(EditMode.CAMERA).stream().map(CurveDraft::definition).toList(),
                globalAliases, List.copyOf(compoundVariables), finalized, finalized ? activePreset : null);
    }

    private RecoilPlan compile() {
        try {
            RecoilPlan plan = RecoilPlan.compile(definition(), RecoilVariableProviders.registry());
            refreshCurves();
            return plan;
        } catch (IllegalArgumentException e) {
            setStatus(RecoilText.diagnostic(e));
            return null;
        }
    }

    private void applyToWeapon() {
        RecoilPlan plan = compile();
        if (plan != null && validHeldPivots(plan)) {
            GPAFRecoilUpdater.install(plan);
            setStatus(text("GPAF active. Close the editor to fire.", "GPAF 已应用，关闭编辑器即可试射。"));
        }
    }

    private void startTest() {
        var player = minecraft.player;
        if (player == null || !(player.getMainHandItem().getItem() instanceof GunItem item)) {
            setStatus(text("Hold a gun to test recoil", "请先在主手持有武器"));
            return;
        }
        RecoilPlan plan = compile();
        if (plan != null && validHeldPivots(plan)) {
            var updater = GPAFRecoilUpdater.install(plan);
            minecraft.setScreen(new RecoilTestScreen(this, updater, player, player.getMainHandItem(), item.getGun()));
        }
    }

    private boolean validHeldPivots(RecoilPlan plan) {
        var model = RecoilPivots.heldModel();
        if (model != null) {
            for (RecoilPlan.Group group : plan.groups()) {
                for (RecoilPlan.WeightedPivot weight : group.pivots()) {
                    Pivot pivot = weight.pivot();
                    if (pivot.type() == PivotType.BONE && RecoilPivots.resolve(pivot, model) == null) {
                        setStatus(text("Bone absent on held gun · ", "当前枪模缺少骨骼 · ") + pivot.boneName());
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private boolean save() {
        RecoilPlan plan = compile();
        if (plan == null) {
            return false;
        }
        try {
            RecoilPlanFiles.save(projectName, plan);
            if (finalized && activePreset != null) {
                RecoilPlanFiles.savePreset(projectName, activePreset,
                        RecoilParamPreset.capture(plan.definition()));
            }
            savedDefinition = plan.definition();
            savedVariablePool = RecoilPlanFiles.captureVariablePool();
            setStatus(finalized && activePreset != null
                    ? text("Project saved · ", "已保存工程 · ") + projectName
                            + text(" (synced preset: ", "（已同步参数存档：") + activePreset + text(")", "）")
                    : text("Project saved · ", "已保存工程 · ") + projectName);
            return true;
        } catch (IOException e) {
            setStatus(text("Save failed — ", "保存失败 · ") + e.getMessage());
            return false;
        }
    }

    private void setStatus(String message) {
        this.message = message;
        status.setText(message);
    }

    private void coefficient(String name, String source, boolean timeScale, AliasResolver aliases, Consumer<String> edit) {
        var field = new TextArea();
        field.setLines(Objects.toString(source, "").split("\\R", -1), false);
        field.layout(l -> l.widthPercent(100).height(19));
        field.textAreaStyle(s -> s.placeholder(Component.literal(text("Legacy gain", "旧版增益"))));
        field.setActive(!finalized);
        var preview = label("");
        preview.textStyle(s -> s.adaptiveWidth(false).adaptiveHeight(true).textWrap(TextWrap.WRAP));
        Runnable refresh = () -> {
            String expression = String.join("\n", field.getValue());
            if (source == null && expression.isEmpty()) {
                preview.setText(text("Uses legacy gain settings", "使用旧版增益设置"));
                return;
            }
            try {
                var compiled = NumericExpression.compile(expression, aliases);
                var registry = aliases.registry();
                var valueCache = new HashMap<String, Double>();
                var compoundCache = new HashMap<String, Double>();
                var compoundOrders = new LinkedHashMap<String, Integer>();
                var compoundsByName = new LinkedHashMap<String, CompoundVariable>();
                for (CompoundVariable item : compoundVariables) {
                    compoundOrders.putIfAbsent(item.name(), item.order());
                    compoundsByName.putIfAbsent(item.name(), item);
                }
                ToDoubleFunction<NumericExpression.Reference> evalRef = new ToDoubleFunction<>() {
                    @Override
                    public double applyAsDouble(NumericExpression.Reference ref) {
                        return switch (ref) {
                            case NumericExpression.Reference.Variable v -> {
                                String key = v.namespace() + "." + v.variableName();
                                Double cached = valueCache.get(key);
                                if (cached != null) {
                                    yield cached;
                                }
                                double computed = registry.get(v.namespace(), v.variableName());
                                valueCache.put(key, computed);
                                yield computed;
                            }
                            case NumericExpression.Reference.Compound c -> {
                                Double cached = compoundCache.get(c.name());
                                if (cached != null) {
                                    yield cached;
                                }
                                CompoundVariable cv = compoundsByName.get(c.name());
                                if (cv == null) {
                                    throw new IllegalArgumentException("Unknown compound variable: " + c.name());
                                }
                                double computed = NumericExpression.compileCompound(
                                                cv.expression(), registry, aliases.globalScope(), compoundOrders, cv.order())
                                        .evaluate(this);
                                compoundCache.put(c.name(), computed);
                                yield computed;
                            }
                        };
                    }
                };
                double value = RecoilPlan.validateCoefficient(compiled.evaluate(evalRef), timeScale);
                preview.setText(text("Preview · ", "预览 · ") + value);
            } catch (RuntimeException e) {
                preview.setText(Component.literal(text("Expression · ", "表达式 · ") + e.getMessage()).withColor(0xFFAAAA));
            }
        };
        field.setLinesResponder(lines -> {
            if (finalized) {
                return;
            }
            String expression = String.join("\n", lines);
            edit.accept(source == null && expression.isEmpty() ? null : expression);
            refresh.run();
        });
        var caption = label(name);
        caption.layout(l -> l.flex(1).minWidth(0));
        if (timeScale) {
            caption.style(s -> s.tooltips(Component.literal(text("200 ms × 0.5 = 100 ms", "200 ms × 0.5 = 100 ms"))));
        }
        var expand = new Button().setText(text("Expand", "展开"));
        expand.layout(l -> l.height(17));
        expand.setOnClick(event -> {
            boolean expanded = field.getSizeHeight() > 19;
            field.layout(l -> l.height(expanded ? 19 : 75));
            expand.setText(expanded ? text("Expand", "展开") : text("Collapse", "收起"));
        });
        preview.style(s -> s.tooltips(Component.literal(text("Click to refresh preview", "点击刷新预览"))));
        preview.addEventListener(UIEvents.CLICK, event -> refresh.run());
        inspector.addChildren(row().addChildren(caption, expand), field, preview);
        refresh.run();
    }

    private TextField number(String name, float value, float min, float max, Consumer<Float> edit) {
        TextField field = new TextField().setNumbersOnlyFloat(min, max);
        field.setText(Float.toString(value), false);
        field.setTextResponder(text -> {
            try {
                float parsed = Float.parseFloat(text);
                if (Float.isFinite(parsed)) {
                    edit.accept(Math.clamp(parsed, min, max));
                }
            } catch (NumberFormatException ignored) {
                // Let the user finish a partial negative or decimal value.
            }
        });
        property(name, field);
        return field;
    }

    private void property(String name, UIElement control) {
        Label label = label(name);
        label.layout(l -> l.width(61));
        control.layout(l -> l.flex(1).height(16).minWidth(0));
        inspector.addChild(row().addChildren(label, control));
    }

    private static <T extends Enum<T>> Selector<T> option(T[] values, T selected, Consumer<T> change) {
        return selector(Arrays.asList(values), selected, change)
                .setCandidateUIProvider(value -> label(value == null ? "" : optionLabel(value)));
    }

    private static String optionLabel(Enum<?> value) {
        return switch ((Object) value) {
            case EditMode.GUN -> text("Gun", "枪械");
            case EditMode.CAMERA -> text("Camera", "镜头");
            case ScaleAxis.X -> "x";
            case ScaleAxis.Y -> "y";
            case ScaleAxis.XY -> "xy";
            case CameraTarget.VIEW_SPEED -> text("View - Speed", "视角-速度");
            case CameraTarget.VIEW_TRANSFORM -> text("View - Transform", "视角-变换");
            case CameraTarget.CAMERA_TRANSFORM -> text("Camera transform", "镜头变换");
            case Panel.Node -> text("Node", "节点");
            case Panel.Curve -> text("Curve", "曲线");
            case Panel.Coefficients -> text("Coefficients", "系数");
            case Panel.Pivot -> text("Manage pivots", "枢轴管理");
            case Panel.LocalAliases -> text("Local aliases", "局部别名");
            case Panel.GlobalAliases -> text("Global aliases", "全局别名");
            case PivotType.MODEL -> text("Model", "模型坐标");
            case PivotType.BONE -> text("Bone", "骨骼");
            case Interpolation.LINEAR -> text("Linear", "线性");
            case Interpolation.SMOOTH -> text("Smooth", "平滑");
            case Interpolation.S_CURVE -> text("S-curve", "S 曲线");
            case Interpolation.BEZIER -> text("Bézier", "贝塞尔");
            case Axis axis -> axis.id();
            case EventPolicy.SINGLE -> text("Replace", "替换");
            case EventPolicy.QUEUE -> text("Stack", "叠加");
            case TimeMapping.NATIVE -> text("Native", "固定时长");
            case TimeMapping.SHOT_INTERVAL -> text("Interval", "按射击间隔");
            default -> value.name();
        };
    }

    private static String curveLabel(String id) {
        return switch (id) {
            case "stroke" -> text(id, "后移 (stroke)");
            case "snap" -> text(id, "瞬时上抬 (snap)");
            case "rise" -> text(id, "持续上抬 (rise)");
            default -> id;
        };
    }

    private static <T> Selector<T> selector(List<T> values, T selected, Consumer<T> change) {
        return new Selector<T>().setCandidates(values).setSelected(selected, false).setOnValueChanged(change);
    }

    private static UIElement row() {
        return new UIElement().layout(l -> l.flexDirection(FlexDirection.ROW).gapAll(3));
    }

    private static Label label(String text) {
        Label label = new Label();
        label.setText(text);
        return label;
    }

    private static Button button(String text, Runnable action) {
        Button button = new Button().setText(text).setOnClick(event -> action.run());
        button.layout(l -> l.height(17));
        return button;
    }

    private static Toggle axisToggle(Axis axis, boolean checked) {
        var name = Component.literal(axis.id()).withColor(RecoilCurveGraph.axisColor(axis));
        var toggle = new Toggle().setText(name).setOn(checked, false);
        toggle.layout(l -> l.width(27).height(17));
        return toggle;
    }

    private static final class CurveDraft implements Curve<AxisDraft> {
        private String id;
        private AliasScope aliases;
        private CameraTarget cameraTarget;
        private final EnumMap<Axis, AxisDraft> axes = new EnumMap<>(Axis.class);

        private CurveDraft(RecoilDefinition.Curve curve) {
            id = curve.id();
            aliases = curve.aliases();
            cameraTarget = curve.cameraTarget();
            for (Axis axis : AXES) {
                axes.put(axis, new AxisDraft(curve.axis(axis)));
            }
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public AxisDraft axis(Axis axis) {
            return axes.get(axis);
        }

        @Override
        public AliasScope aliases() {
            return aliases;
        }

        private CameraTarget cameraTarget() {
            return cameraTarget == null ? CameraTarget.VIEW_SPEED : cameraTarget;
        }

        private RecoilDefinition.Curve definition() {
            return new RecoilDefinition.Curve(id(), axis(Axis.TX).definition(), axis(Axis.TY).definition(),
                    axis(Axis.TZ).definition(), axis(Axis.RX).definition(),
                    axis(Axis.RY).definition(), axis(Axis.RZ).definition(), aliases(), cameraTarget);
        }
    }

    private static final class AxisDraft implements CurveAxis {
        private boolean enabled;
        private boolean visible;
        private int order;
        private final List<PivotWeight> pivotWeights;
        private boolean pivotWeightsExpanded;
        private final List<Node> nodes;
        private Interpolation interpolation;
        private EventPolicy policy;
        private float decay;
        private TimeMapping mapping;
        private float activeEnd;
        private float activeIntervals;
        private float recoveryIntervals;
        private final Variables legacyVariables;
        private float ballisticGain;
        private String amplitude;
        private String timeScale;

        private AxisDraft(AxisCurve track) {
            enabled = track.enabled();
            visible = track.visible();
            order = track.order();
            pivotWeights = new ArrayList<>(track.pivotWeights());
            nodes = new ArrayList<>(track.nodes());
            interpolation = track.interpolation();
            policy = track.eventPolicy();
            decay = track.decayPerSecond();
            Timing t = track.timing();
            mapping = t.mapping();
            activeEnd = t.activeEnd();
            activeIntervals = t.activeIntervals();
            recoveryIntervals = t.recoveryIntervals();
            legacyVariables = track.variables();
            ballisticGain = track.ballisticGain();
            amplitude = track.coefficients().amplitude();
            timeScale = Objects.requireNonNullElse(track.coefficients().timeScale(), "1");
        }

        @Override
        public List<Node> nodes() {
            return nodes;
        }

        @Override
        public Interpolation interpolation() {
            return interpolation;
        }

        private AxisCurve definition() {
            return new AxisCurve(enabled, visible, nodes, order, pivotWeights,
                    interpolation, policy, decay,
                    new Timing(mapping, activeEnd, activeIntervals, recoveryIntervals),
                    legacyVariables, ballisticGain, new Coefficients(amplitude, timeScale));
        }
    }

    private static final class PivotDraft {
        private final String id;
        private String name;
        private PivotType type;
        private Vec offset;
        private String boneName;

        private PivotDraft(Pivot pivot) {
            id = pivot.id();
            name = pivot.name();
            type = pivot.type();
            offset = pivot.offset();
            boneName = Objects.toString(pivot.boneName(), "");
        }

        private String label() {
            return name.isEmpty() ? id : name + " (" + id + ")";
        }

        private Pivot definition() {
            return new Pivot(id, name, type, offset, type == PivotType.BONE ? boneName : null);
        }
    }
}
