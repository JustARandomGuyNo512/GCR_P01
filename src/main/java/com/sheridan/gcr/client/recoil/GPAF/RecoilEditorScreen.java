package com.sheridan.gcr.client.recoil.GPAF;

import com.lowdragmc.lowdraglib2.gui.ui.ModularUI;
import com.lowdragmc.lowdraglib2.gui.ui.UI;
import com.lowdragmc.lowdraglib2.gui.ui.UIElement;
import com.lowdragmc.lowdraglib2.gui.ui.data.TextWrap;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Button;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Label;
import com.lowdragmc.lowdraglib2.gui.ui.elements.ScrollerView;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Selector;
import com.lowdragmc.lowdraglib2.gui.ui.elements.TextField;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Toggle;
import com.lowdragmc.lowdraglib2.gui.ui.event.UIEvents;
import com.sheridan.gcr.items.GunItem;
import dev.vfyjxf.taffy.style.AlignContent;
import dev.vfyjxf.taffy.style.FlexDirection;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.List;
import java.util.function.Consumer;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.*;
import static com.sheridan.gcr.client.recoil.GPAF.RecoilText.text;

@OnlyIn(Dist.CLIENT)
final class RecoilEditorScreen extends Screen {
    private enum Panel { Node, Curve, Gain, Pivot }

    private final Screen parent;
    private final String projectName;
    private final List<CurveDraft> curves = new ArrayList<>();
    private final List<PivotDraft> pivots = new ArrayList<>();
    private RecoilDefinition savedDefinition;
    private RecoilCurveGraph graph;
    private UIElement inspector;
    private Label status;
    private Selector<Integer> curveSelector;
    private Selector<Panel> panelSelector;
    private final Toggle[] visibilityToggles = new Toggle[3];
    private Panel panel = Panel.Node;
    private int curveIndex;
    private int pivotIndex = -1;
    private int nodeIndex = 1;
    private int axis;
    private int dragButton = -1;
    private String message = "";
    private TextField nodeTime;
    private TextField nodeValue;

    RecoilEditorScreen(Screen parent, String projectName, RecoilPlan initialPlan) {
        super(Component.literal(text("GPAF Recoil Editor", "GPAF 后坐力编辑器")));
        this.parent = parent;
        this.projectName = projectName;
        load(initialPlan);
        savedDefinition = definition();
        axis = primaryAxis();
    }

    @Override
    public void onClose() {
        if (savedDefinition.equals(definition())) {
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
        dragButton = -1;
        graph = new RecoilCurveGraph(this);
        graph.layout(l -> l.flex(1).minHeight(26).widthPercent(100));
        graph.addEventListener(UIEvents.MOUSE_DOWN, event -> {
            if (!graph.overPlot(event.x, event.y) || (event.button != 0 && event.button != 1)) {
                return;
            }
            dragButton = event.button;
            if (event.button == 0) {
                var picked = graph.nodeAt(event.x, event.y);
                if (picked != null) {
                    axis = picked.axis();
                    selectNode(picked.index());
                } else {
                    dragButton = -1;
                }
            }
            event.stopPropagation();
        });
        graph.addEventListener(UIEvents.CLICK, event -> {
            if (event.button == 2 && axis >= 0 && graph.overPlot(event.x, event.y)) {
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
        UIElement actions = row();
        var title = label(getTitle().getString() + " · " + projectName);
        title.textStyle(s -> s.adaptiveWidth(false).textWrap(TextWrap.HOVER_ROLL));
        actions.addChildren(button(text("Test", "测试"), this::startTest),
                button(text("Apply", "应用"), this::applyToWeapon),
                button(text("Restore old recoil", "恢复旧版"), this::restorePrevious),
                button(text("Save", "保存"), this::save),
                button(text("Restore preset", "恢复预设"), this::confirmReset),
                button(text("Projects", "工程列表"), this::onClose));

        UIElement controls = row();
        curveSelector = new Selector<>();
        curveSelector.layout(l -> l.flex(1).height(17));
        curveSelector.setCandidateUIProvider(index -> label(index != null && index < curves.size()
                ? curveLabel(curves.get(index).id) : ""));
        refreshCurves();
        curveSelector.setOnValueChanged(this::selectCurve);

        var fit = button(text("Fit view", "适应视图"), graph::fit)
                .style(style -> style.tooltips(Component.literal(text(
                        "Resets pan and zoom to show the nodes of all visible axes.",
                        "调整到最佳显示比例。"))));
        controls.addChildren(curveSelector, button(text("+ Curve", "添加曲线"), this::addCurve),
                button(text("Delete curve", "删除曲线"), this::deleteCurve));
        var showLabel = label(text("Show", "显示"));
        showLabel.textStyle(s -> s.adaptiveWidth(true));
        UIElement viewActions = row().addChild(fit);
        for (int i = 0; i < 3; i++) {
            int component = i;
            var visibility = axisToggle(i, isAxisVisible(i));
            visibility.setOnToggleChanged(shown -> setAxisVisible(component, shown));
            visibilityToggles[i] = visibility;
            viewActions.addChild(visibility);
        }
        refreshVisibilityToggles();
        UIElement viewControls = row().layout(l -> l.widthPercent(100).justifyContent(AlignContent.SPACE_BETWEEN))
                .addChildren(showLabel, viewActions);

        UIElement workspace = row().layout(l -> l.flex(1).minHeight(0));
        UIElement left = new UIElement().layout(l -> l.flex(1).minWidth(0).minHeight(0).gapAll(4));
        left.addChildren(controls, viewControls, graph);

        UIElement right = new UIElement().layout(l -> l.width(127).gapAll(4));
        panelSelector = option(Panel.values(), panel, value -> {
            panel = value;
            rebuildInspector();
        });
        panelSelector.layout(l -> l.widthPercent(100).height(17));
        inspector = new UIElement().layout(l -> l.gapAll(3).widthPercent(100));
        var settingsScroll = new ScrollerView().addScrollViewChild(inspector);
        settingsScroll.layout(l -> l.flex(1).minHeight(0).widthPercent(100));
        right.addChildren(panelSelector, settingsScroll);
        workspace.addChildren(left, right);

        status = label(message.isEmpty() ? text("Drag nodes  ·  Wheel zoom  ·  RMB pan  ·  MMB add", "拖拽节点 · 滚轮缩放 · 右键平移 · 中键插入") : message);
        root.addChildren(title, actions, workspace, status);
        rebuildInspector();

        ModularUI ui = new ModularUI(UI.of(root));
        ui.setScreenAndInit(this);
        addRenderableWidget(ui.getWidget());
    }

    private void rebuildInspector() {
        inspector.clearAllChildren();
        nodeTime = null;
        nodeValue = null;
        if (panel == Panel.Pivot) {
            buildPivotInspector();
            return;
        }
        if (curves.isEmpty()) {
            inspector.addChild(label(text("Add a curve to start", "添加一条曲线开始编辑")));
            return;
        }
        CurveDraft curve = draft();
        switch (panel) {
            case Node -> {
                if (axis < 0) {
                    inspector.addChild(label(text("Show an axis to edit it", "勾选一个轴即可编辑")));
                    return;
                }
                List<Node> nodes = axisNodes();
                Node node = nodes.get(nodeIndex);
                String component = String.valueOf("XYZ".charAt(axis));
                inspector.addChild(label(component + text(" node ", " 轴节点 ") + (nodeIndex + 1) + " / " + nodes.size()));
                nodeTime = number(text("Time (ms)", "时间 (ms)"), node.time() * 1000f, 0f, RecoilPlan.MAX_TIME * 1000f, value ->
                        moveNode(value / 1000f, null));
                float bound = isEndpoint() ? 0f : 360f;
                nodeValue = number(component, node.value(), -bound, bound, this::setNodeValue);
                var segment = new ArrayList<>(List.of("Default"));
                Arrays.stream(Interpolation.values()).map(Enum::name).forEach(segment::add);
                var segmentSelector = selector(segment, node.interpolation() == null ? "Default" : node.interpolation().name(),
                        value -> {
                            Node current = nodes.get(nodeIndex);
                            Interpolation method = value.equals("Default") ? null : Interpolation.valueOf(value);
                            nodes.set(nodeIndex, new Node(current.time(), current.value(), method,
                                    current.tangentIn(), current.tangentOut()));
                            curve.updateView();
                            rebuildInspector();
                        });
                segmentSelector.setCandidateUIProvider(value -> label(value == null || value.equals("Default")
                        ? text("Default", "继承默认") : optionLabel(Interpolation.valueOf(value))));
                property(text("Segment", "出段插值"), segmentSelector);
                Interpolation method = outgoingInterpolation(curve, node);
                if (method == Interpolation.BEZIER || node.tangentIn() != null || node.tangentOut() != null
                        || nodeIndex > 0 && outgoingInterpolation(curve, nodes.get(nodeIndex - 1)) == Interpolation.BEZIER) {
                    number(text("In ", "入切线 ") + component, tangent(node.tangentIn()), -2000, 2000, v -> setTangent(true, v));
                    number(text("Out ", "出切线 ") + component, tangent(node.tangentOut()), -2000, 2000, v -> setTangent(false, v));
                }
                inspector.addChild(row().addChildren(button(text("+ Node", "添加节点"), this::addNode), button(text("Delete", "删除"), this::deleteNode)));
            }
            case Curve -> {
                var output = row();
                for (int i = 0; i < 3; i++) {
                    int component = i;
                    var enabled = axisToggle(i, curve.outputEnabled[i]);
                    enabled.setOnToggleChanged(on -> {
                        curve.outputEnabled[component] = on;
                        curve.updateView();
                    });
                    output.addChild(enabled);
                }
                var outputLabel = label(text("Enable axis output", "启用轴输出"));
                outputLabel.style(s -> s.tooltips(Component.literal(text(
                        "Controls each axis in Test and Apply. Use Show to change the graph.",
                        "控制各轴在「测试」和「应用」中的输出。图表显示由「显示」勾选框控制。"))));
                inspector.addChildren(outputLabel, output);
                var name = new TextField().setText(curve.id, false).setTextResponder(value -> curve.id = value);
                property(text("ID", "标识"), name);
                property(text("Target", "变换目标"), option(Target.values(), curve.target, v -> {
                    curve.target = v;
                    if (v == Target.TRANSLATION) {
                        curve.ballisticGain = 0f;
                        curve.pivotWeights.clear();
                    } else if (curve.pivotWeights.isEmpty()) {
                        curve.pivotWeights.add(ORIGIN_WEIGHT);
                    }
                    curve.updateView();
                    graph.fit();
                    rebuildInspector();
                }));
                if (curve.target == Target.ROTATION) {
                    buildPivotWeights(curve);
                }
                number(text("Order", "执行顺序"), curve.order, -10000, 10000, value -> curve.order = Math.round(value));
                property(text("Default", "默认插值"), option(Interpolation.values(), curve.interpolation, v -> {
                    curve.interpolation = v;
                    curve.updateView();
                }));
                property(text("Policy", "事件策略"), option(EventPolicy.values(), curve.policy, v -> curve.policy = v));
                number(text("Decay / s", "衰减 / 秒"), curve.decay, 0f, 120f, value -> curve.decay = value);
                property(text("Time map", "时间映射"), option(TimeMapping.values(), curve.mapping, v -> {
                    curve.mapping = v;
                    rebuildInspector();
                }));
                if (curve.mapping == TimeMapping.SHOT_INTERVAL) {
                    number(text("Active (ms)", "起效末点 (ms)"), curve.activeEnd * 1000f, 0f, RecoilPlan.MAX_TIME * 1000f,
                            v -> curve.activeEnd = v / 1000f);
                    number(text("Active shots", "起效间隔数"), curve.activeIntervals, .05f, 12f, v -> curve.activeIntervals = v);
                    number(text("Return shots", "回正间隔数"), curve.recoveryIntervals, .05f, 12f, v -> curve.recoveryIntervals = v);
                }
            }
            case Gain -> {
                for (int i = 0; i < 3; i++) {
                    int component = i;
                    String suffix = " " + "XYZ".charAt(i);
                    number(text("Gain", "增益") + suffix, curve.gain.component(i), -8f, 8f,
                            v -> curve.gain = curve.gain.withComponent(component, v));
                    number(text("Random", "随机幅度") + suffix, curve.spread.component(i), -8f, 8f,
                            v -> curve.spread = curve.spread.withComponent(component, v));
                }
                property(text("Distribution", "随机分布"), option(Distribution.values(), curve.distribution, v -> curve.distribution = v));
                number(text("ADS gain", "瞄准增益"), curve.adsGain, 0f, 4f, v -> curve.adsGain = v);
                if (curve.target == Target.ROTATION) {
                    number(text("Kick gain", "弹道增益"), curve.ballisticGain, 0f, 1f, v -> curve.ballisticGain = v);
                }
            }
            case Pivot -> throw new AssertionError();
        }
    }

    private void buildPivotWeights(CurveDraft curve) {
        List<PivotWeight> weights = curve.pivotWeights;
        inspector.addChild(button(text("Apply pivots", "应用枢轴") + " (" + weights.size() + ")", () -> {
            curve.pivotWeightsExpanded = !curve.pivotWeightsExpanded;
            rebuildInspector();
        }).style(s -> s.tooltips(Component.literal(text("Add or edit pivots in Manage pivots.",
                "在「枢轴管理」中添加或编辑枢轴。")))));
        if (!curve.pivotWeightsExpanded) {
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
                weights.set(index, new PivotWeight(id, weights.get(index).coefficient()));
                rebuildInspector();
            }).setCandidateUIProvider(id -> label(pivotLabel(id))
                    .textStyle(s -> s.adaptiveWidth(false).textWrap(TextWrap.HOVER_ROLL)));
            pivotChoice.layout(l -> l.flex(1).height(17).minWidth(0));
            var pivotRow = row().addChild(pivotChoice);
            if (weights.size() > 1) {
                pivotRow.addChild(button("×", () -> {
                    weights.remove(index);
                    rebuildInspector();
                }).style(s -> s.tooltips(Component.literal(text("Remove pivot", "移除枢轴")))));
            }
            inspector.addChild(pivotRow);

            var coefficient = new TextField().setTextValidator(RecoilEditorScreen::isFiniteCoefficient)
                    .setCharValidator(c -> Character.isDigit(c) || ".+-eE".indexOf(c) >= 0)
                    .setText(Float.toString(weight.coefficient()), false)
                    .setTextResponder(value -> weights.set(index,
                            new PivotWeight(weights.get(index).pivotId(), Float.parseFloat(value))));
            coefficients.add(coefficient);
            property(text("Coefficient", "系数"), coefficient);
        }

        if (weights.size() < RecoilPlan.MAX_PIVOTS_PER_CURVE && !available.isEmpty()) {
            inspector.addChild(button(text("+ Pivot", "添加枢轴"), () -> {
                weights.add(new PivotWeight(available.getFirst(), 1f));
                rebuildInspector();
            }));
        }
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

    private static boolean isFiniteCoefficient(String value) {
        try {
            return Float.isFinite(Float.parseFloat(value));
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    private void buildPivotInspector() {
        inspector.addChild(row().addChildren(button(text("+ Pivot", "添加枢轴"), this::addPivot),
                button(text("Delete pivot", "删除枢轴"), this::deletePivot)));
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
        property(text("Name", "名称"), new TextField().setText(pivot.name, false).setTextResponder(name -> {
            pivot.name = name.trim();
            menu.setCandidateUIProvider(index -> label(index == null || index >= pivots.size()
                    ? "" : pivots.get(index).label()));
        }));
        property(text("Pivot type", "枢轴类型"), option(PivotType.values(), pivot.type, type -> {
            pivot.type = type;
            rebuildInspector();
        }));
        if (pivot.type == PivotType.BONE) {
            buildBonePicker(pivot);
        }
        inspector.addChild(label(text("Model-space offset", "模型坐标偏移")));
        for (int i = 0; i < 3; i++) {
            int component = i;
            number("XYZ".substring(i, i + 1), pivot.offset.component(i), -10f, 10f,
                    v -> pivot.offset = pivot.offset.withComponent(component, v));
        }
    }

    private void buildBonePicker(PivotDraft pivot) {
        inspector.addChild(label(text("Bone", "骨骼")));
        var names = RecoilPivots.boneNames(RecoilPivots.heldModel());
        var search = new TextField();
        search.layout(l -> l.widthPercent(100).height(17));
        if (names.isEmpty()) {
            search.setText(pivot.boneName, false).setTextResponder(name -> pivot.boneName = name.trim());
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
        if (pivotIndex < 0) {
            return;
        }
        PivotDraft pivot = pivots.get(pivotIndex);
        var users = curves.stream().filter(curve -> curve.pivotWeights.stream()
                .anyMatch(weight -> pivot.id.equals(weight.pivotId()))).map(curve -> curve.id).toList();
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
        if (curves.size() >= RecoilPlan.MAX_CURVES) {
            setStatus(text("Curve limit reached", "曲线数已达上限"));
            return;
        }
        var ids = new HashSet<String>();
        var orders = new HashSet<Integer>();
        for (CurveDraft curve : curves) {
            ids.add(curve.id);
            orders.add(curve.order);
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
        var blank = new AxisCurve(true, List.of(new Node(0f, 0f, null, null, null),
                new Node(.1f, 0f, null, null, null), new Node(.2f, 0f, null, null, null)));
        var curve = new Curve("curve_" + suffix, Target.ROTATION, order, List.of(ORIGIN_WEIGHT), blank, blank, blank, Interpolation.SMOOTH,
                EventPolicy.SINGLE, 0f, new Timing(TimeMapping.NATIVE, .1f, 1f, 1f),
                new Variables(Vec.ONE, Vec.ZERO, Distribution.UNIFORM, 1f), 0f, AxisVisibility.ALL);
        curves.add(new CurveDraft(curve));
        curveIndex = curves.size() - 1;
        refreshCurves();
        selectCurve(curveIndex);
        selectPanel(Panel.Node);
    }

    private void deleteCurve() {
        if (curves.isEmpty()) {
            return;
        }
        String deleted = curves.remove(curveIndex).id;
        curveIndex = Math.min(curveIndex, curves.size() - 1);
        refreshCurves();
        selectCurve(curveIndex);
        setStatus(text("Deleted curve · ", "已删除曲线 · ") + deleted);
    }

    private static Interpolation outgoingInterpolation(CurveDraft curve, Node node) {
        Interpolation method = node.interpolation();
        return method == null ? curve.interpolation : method;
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
        draft().updateView();
    }

    private void refreshCurves() {
        curveSelector.setCandidates(java.util.stream.IntStream.range(0, curves.size()).boxed().toList());
        curveSelector.setSelected(curveIndex < 0 ? null : curveIndex, false);
    }

    private void selectCurve(int index) {
        curveIndex = index;
        refreshVisibilityToggles();
        setEditingAxis(primaryAxis());
        graph.fit();
        rebuildInspector();
    }

    private void refreshVisibilityToggles() {
        for (int i = 0; i < visibilityToggles.length; i++) {
            visibilityToggles[i].setOn(isAxisVisible(i), false);
            visibilityToggles[i].setActive(curveIndex >= 0);
        }
    }

    private int primaryAxis() {
        int selected = -1;
        float largest = -1f;
        for (int i = 0; i < 3; i++) {
            if (!isAxisVisible(i)) {
                continue;
            }
            for (Node node : draft().nodes.get(i)) {
                float value = Math.abs(node.value());
                if (value > largest) {
                    largest = value;
                    selected = i;
                }
            }
        }
        return selected;
    }

    private void setAxisVisible(int component, boolean shown) {
        if (curveIndex < 0) {
            return;
        }
        CurveDraft curve = draft();
        curve.visibleAxes = curve.visibleAxes.withAxis(component, shown);
        curve.updateView();
        if (shown || axis == component) {
            setEditingAxis(shown ? component : primaryAxis());
        }
        graph.fit();
        rebuildInspector();
    }

    private void setEditingAxis(int component) {
        axis = component;
        nodeIndex = 1;
    }

    private void selectNode(int index) {
        nodeIndex = index;
        selectPanel(Panel.Node);
    }

    private void selectPanel(Panel selected) {
        panel = selected;
        panelSelector.setSelected(selected, false);
        rebuildInspector();
    }

    int axis() { return axis; }
    boolean isAxisVisible(int axis) { return curveIndex >= 0 && draft().visibleAxes.isVisible(axis); }
    int nodeIndex() { return nodeIndex; }
    private CurveDraft draft() { return curves.get(curveIndex); }
    private List<Node> axisNodes() { return draft().nodes.get(axis); }
    Curve curve() { return curves.isEmpty() ? null : draft().view; }

    private boolean isEndpoint() {
        return nodeIndex == 0 || nodeIndex == axisNodes().size() - 1;
    }

    private void moveNode(float time, Float value) {
        var nodes = axisNodes();
        var node = nodes.get(nodeIndex);
        // Leave room for the compiler's strict spacing even after float rounding.
        float min = nodeIndex == 0 ? 0f : nodes.get(nodeIndex - 1).time() + RecoilPlan.MIN_NODE_SPACING * 1.01f;
        float max = nodeIndex == nodes.size() - 1 ? RecoilPlan.MAX_TIME
                : nodes.get(nodeIndex + 1).time() - RecoilPlan.MIN_NODE_SPACING * 1.01f;
        float clampedTime = min > max ? node.time() : Math.clamp(time, min, max);
        float nextValue = value == null || isEndpoint() ? node.value() : clampNodeValue(value);
        nodes.set(nodeIndex, new Node(clampedTime, nextValue, node.interpolation(), node.tangentIn(), node.tangentOut()));
        draft().updateView();
    }

    private void setNodeValue(float value) {
        if (isEndpoint()) {
            return;
        }
        var nodes = axisNodes();
        Node node = nodes.get(nodeIndex);
        nodes.set(nodeIndex, new Node(node.time(), value, node.interpolation(), node.tangentIn(), node.tangentOut()));
        draft().updateView();
    }

    private void addNode() {
        List<Node> nodes = axisNodes();
        int from = Math.min(nodeIndex, nodes.size() - 2);
        float time = (nodes.get(from).time() + nodes.get(from + 1).time()) * .5f;
        addNodeAt(time, RecoilPlan.sample(curve(), time, axis));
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
        draft().updateView();
        selectNode(i);
    }

    private static float clampNodeValue(float value) {
        return Math.clamp(value, -360f, 360f);
    }

    private void deleteNode() {
        if (isEndpoint()) {
            setStatus(text("The two zero endpoints mark the start and end", "首尾零值节点定义曲线的起止位置"));
            return;
        }
        axisNodes().remove(nodeIndex);
        draft().updateView();
        selectNode(nodeIndex - 1);
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (dragButton == button) {
            if (button == 0) {
                moveNode(graph.timeAt(x), graph.valueAt(y));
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
        boolean handled = super.mouseReleased(x, y, button);
        if (dragButton == button) {
            dragButton = -1;
            return true;
        }
        return handled;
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
                curves.stream().map(CurveDraft::definition).toList());
    }

    private RecoilPlan compile() {
        try {
            RecoilPlan plan = RecoilPlan.compile(definition());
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

    private void restorePrevious() {
        if (GPAFRecoilUpdater.restorePrevious()) {
            setStatus(text("Previous recoil restored", "已恢复旧版后坐力"));
        } else {
            setStatus(text("Previous recoil is active", "当前使用旧版后坐力"));
        }
    }

    private boolean save() {
        RecoilPlan plan = compile();
        if (plan == null) {
            return false;
        }
        try {
            RecoilPlanFiles.save(projectName, plan);
            savedDefinition = plan.definition();
            setStatus(text("Project saved · ", "已保存工程 · ") + projectName);
            return true;
        } catch (IOException e) {
            setStatus(text("Save failed — ", "保存失败 · ") + e.getMessage());
            return false;
        }
    }

    private void confirmReset() {
        minecraft.setScreen(new ConfirmScreen(confirmed -> {
            minecraft.setScreen(this);
            if (confirmed) {
                reset();
            }
        }, Component.literal(text("Restore the built-in preset?", "恢复内置预设？")),
                Component.literal(text(
                        "This replaces the curves and pivots in the editor. Save your current work first to keep a copy. "
                                + "The saved JSON and the plan applied to your weapon are kept until you save or apply again.",
                        "此操作会替换编辑器中的曲线和枢轴，未保存的修改将丢失。已保存的方案和武器上已应用的方案会保留。")),
                Component.literal(text("Restore preset", "确认恢复")), CommonComponents.GUI_CANCEL));
    }

    private void reset() {
        try {
            load(RecoilPlanFiles.loadPreset());
            refreshCurves();
            selectCurve(curveIndex);
            setStatus(text("Preset loaded", "已载入预设"));
        } catch (IOException e) {
            setStatus(e.getMessage());
        }
    }

    private void load(RecoilPlan plan) {
        curves.clear();
        plan.definition().curves().forEach(curve -> curves.add(new CurveDraft(curve)));
        curveIndex = curves.isEmpty() ? -1 : 0;
        pivots.clear();
        plan.definition().pivots().forEach(pivot -> pivots.add(new PivotDraft(pivot)));
        pivotIndex = pivots.isEmpty() ? -1 : 0;
    }

    private void setStatus(String message) {
        this.message = message;
        status.setText(message);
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
            case Panel.Node -> text("Node", "节点");
            case Panel.Curve -> text("Curve", "曲线");
            case Panel.Gain -> text("Gain", "增益");
            case Panel.Pivot -> text("Manage pivots", "枢轴管理");
            case PivotType.MODEL -> text("Model", "模型坐标");
            case PivotType.BONE -> text("Bone", "骨骼");
            case Interpolation.LINEAR -> text("Linear", "线性");
            case Interpolation.SMOOTH -> text("Smooth", "平滑");
            case Interpolation.S_CURVE -> text("S-curve", "S 曲线");
            case Interpolation.BEZIER -> text("Bézier", "贝塞尔");
            case Target.ROTATION -> text("Rotation", "旋转");
            case Target.TRANSLATION -> text("Translate", "平移");
            case EventPolicy.SINGLE -> text("Replace", "替换");
            case EventPolicy.QUEUE -> text("Stack", "叠加");
            case TimeMapping.NATIVE -> text("Native", "固定时长");
            case TimeMapping.SHOT_INTERVAL -> text("Interval", "按射击间隔");
            case Distribution.UNIFORM -> text("Uniform", "均匀");
            case Distribution.GAUSSIAN -> text("Gaussian", "高斯");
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

    private static Toggle axisToggle(int axis, boolean checked) {
        var name = Component.literal(String.valueOf("XYZ".charAt(axis))).withColor(RecoilCurveGraph.axisColor(axis));
        var toggle = new Toggle().setText(name).setOn(checked, false);
        toggle.layout(l -> l.width(27).height(17));
        return toggle;
    }

    private static final class CurveDraft {
        private String id;
        private Target target;
        private int order;
        private final List<PivotWeight> pivotWeights;
        private boolean pivotWeightsExpanded;
        private final List<List<Node>> nodes;
        private final boolean[] outputEnabled;
        private AxisVisibility visibleAxes;
        private Interpolation interpolation;
        private EventPolicy policy;
        private float decay;
        private TimeMapping mapping;
        private float activeEnd;
        private float activeIntervals;
        private float recoveryIntervals;
        private Vec gain;
        private Vec spread;
        private Distribution distribution;
        private float adsGain;
        private float ballisticGain;
        private Curve view;

        private CurveDraft(Curve c) {
            id = c.id();
            target = c.target();
            order = c.order();
            pivotWeights = new ArrayList<>(c.pivotWeights());
            nodes = List.of(new ArrayList<>(c.x().nodes()), new ArrayList<>(c.y().nodes()), new ArrayList<>(c.z().nodes()));
            outputEnabled = new boolean[]{c.x().enabled(), c.y().enabled(), c.z().enabled()};
            visibleAxes = c.visibleAxes();
            interpolation = c.interpolation();
            policy = c.eventPolicy();
            decay = c.decayPerSecond();
            Timing t = c.timing();
            mapping = t.mapping();
            activeEnd = t.activeEnd();
            activeIntervals = t.activeIntervals();
            recoveryIntervals = t.recoveryIntervals();
            Variables v = c.variables();
            gain = v.gain();
            spread = v.spread();
            distribution = v.distribution();
            adsGain = v.adsGain();
            ballisticGain = c.ballisticGain();
            updateView();
        }

        private void updateView() {
            view = definition();
        }

        private Curve definition() {
            return new Curve(id, target, order, pivotWeights, axisDefinition(0), axisDefinition(1), axisDefinition(2),
                    interpolation, policy, decay,
                    new Timing(mapping, activeEnd, activeIntervals, recoveryIntervals),
                    new Variables(gain, spread, distribution, adsGain), ballisticGain, visibleAxes);
        }

        private AxisCurve axisDefinition(int axis) {
            return new AxisCurve(outputEnabled[axis], nodes.get(axis));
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
