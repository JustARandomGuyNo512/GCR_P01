package com.sheridan.gcr.client.recoil.GPAF;

import com.lowdragmc.lowdraglib2.gui.ui.ModularUI;
import com.lowdragmc.lowdraglib2.gui.ui.UI;
import com.lowdragmc.lowdraglib2.gui.ui.UIElement;
import com.lowdragmc.lowdraglib2.gui.ui.data.Horizontal;
import com.lowdragmc.lowdraglib2.gui.ui.data.TextWrap;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Button;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Label;
import com.lowdragmc.lowdraglib2.gui.ui.elements.ScrollerView;
import com.lowdragmc.lowdraglib2.gui.ui.elements.TextArea;
import com.lowdragmc.lowdraglib2.gui.ui.elements.TextField;
import com.lowdragmc.lowdraglib2.gui.ui.event.UIEvents;
import com.sheridan.gcr.client.recoil.GPAF.alias.AliasScope;
import com.sheridan.gcr.client.recoil.GPAF.alias.CompoundVariable;
import com.sheridan.gcr.client.recoil.GPAF.expression.NumericExpression;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableRegistry;
import dev.vfyjxf.taffy.style.FlexDirection;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.ToDoubleFunction;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilText.text;

@OnlyIn(Dist.CLIENT)
final class RecoilCompoundVariablesScreen extends Screen {
    private static final int MIN_ORDER = -10000;
    private static final int MAX_ORDER = 10000;

    private static final class Draft {
        String name;
        String expression;
        int order;

        Draft(String name, String expression, int order) {
            this.name = name;
            this.expression = expression;
            this.order = order;
        }
    }

    private final Screen parent;
    private final boolean finalized;
    private final VariableRegistry registry;
    private final BiConsumer<AliasScope, List<CompoundVariable>> onApply;
    private AliasScope globalAliases;
    private final List<Draft> drafts = new ArrayList<>();
    private int selectedIndex;
    private String message = "";

    private UIElement listRows;
    private final List<Button> listButtons = new ArrayList<>();
    private Button addButton;
    private Button deleteButton;
    private TextField aliasField;
    private Label aliasError;
    private TextField orderField;
    private Label exprHeader;
    private TextArea exprArea;
    private Label previewLabel;
    private Label status;

    RecoilCompoundVariablesScreen(Screen parent, boolean finalized, AliasScope globalAliases,
                                  List<CompoundVariable> compoundVariables,
                                  BiConsumer<AliasScope, List<CompoundVariable>> onApply) {
        super(Component.literal(text("GPAF Compound Variables", "GPAF 复合变量")));
        this.parent = parent;
        this.finalized = finalized;
        this.registry = RecoilVariableProviders.registry();
        this.globalAliases = globalAliases == null ? AliasScope.EMPTY : globalAliases;
        this.onApply = onApply;
        if (compoundVariables != null) {
            for (CompoundVariable compound : compoundVariables) {
                drafts.add(new Draft(compound.name(), compound.expression(), compound.order()));
            }
        }
        this.selectedIndex = drafts.isEmpty() ? -1 : 0;
    }

    @Override
    protected void init() {
        var root = new UIElement().layout(l -> l.widthPercent(100).heightPercent(100).paddingAll(7).gapAll(5));

        var title = label(getTitle().getString());
        title.layout(l -> l.flex(1));
        var done = button(text("Done", "完成"), this::onClose);
        var header = row().addChildren(title, done);

        // Left: defined compound variable list + current compound variable's global alias input.
        listRows = column();
        addButton = button(text("+ Add", "+ 添加"), this::addCompound);
        addButton.layout(l -> l.flex(1).height(17));
        addButton.setActive(!finalized);
        deleteButton = button(text("Delete", "删除"), this::deleteCompound);
        deleteButton.layout(l -> l.flex(1).height(17));

        aliasField = new TextField()
                .textFieldStyle(s -> s.placeholder(Component.literal(text("Global alias (e.g. p1)", "全局别名（如 p1）"))));
        aliasField.layout(l -> l.widthPercent(100).height(17));
        aliasField.setTextResponder(value -> {
            if (finalized || selectedIndex < 0 || selectedIndex >= drafts.size()) {
                return;
            }
            drafts.get(selectedIndex).name = value.strip();
            updateListButtonStyle(selectedIndex);
            refreshHeaderAndValidation();
            refreshPreview();
        });
        aliasError = wrappedLabel("");
        aliasError.setDisplay(false);

        orderField = new TextField().setNumbersOnlyInt(MIN_ORDER, MAX_ORDER);
        orderField.layout(l -> l.flex(1).height(17).minWidth(0));
        orderField.setTextResponder(value -> {
            if (finalized || selectedIndex < 0 || selectedIndex >= drafts.size()) {
                return;
            }
            try {
                int parsed = Integer.parseInt(value.strip());
                drafts.get(selectedIndex).order = Math.clamp(parsed, MIN_ORDER, MAX_ORDER);
                updateListButtonStyle(selectedIndex);
                refreshPreview();
            } catch (NumberFormatException ignored) {
                // Allow partial negative sign or empty text while typing.
            }
        });
        var orderLabel = label(text("Order", "顺序"));
        orderLabel.layout(l -> l.width(34));
        var orderRow = row().layout(l -> l.widthPercent(100)).addChildren(orderLabel, orderField);
        orderRow.style(s -> s.tooltips(Component.literal(text(
                "Smaller order evaluates first; larger order can reference smaller-order compound variables.",
                "order 越小越先计算，后续可引用 order 更小的复合变量结果。"))));

        var left = new UIElement().layout(l -> l.width(126).minHeight(0).gapAll(4));
        left.addChildren(
                label(text("Compound vars", "复合变量列表")),
                row().addChildren(addButton, deleteButton),
                scroll(listRows),
                label(text("Global alias", "全局别名")),
                aliasField,
                aliasError,
                orderRow
        );

        // Center: large expression input box + live evaluation preview.
        exprHeader = wrappedLabel("");
        var exprHint = wrappedLabel(text(
                "Supports Namespace.var (e.g. GCR.adsProgress), global aliases, and smaller-order compound variables.",
                "可直接引用 Namespace.var（如 GCR.adsProgress）、全局别名及 order 更小的复合变量。"));
        exprHint.setText(Component.literal(exprHint.getText().getString()).withColor(0xAAAAAA));

        exprArea = new TextArea();
        exprArea.layout(l -> l.flex(1).minHeight(60).widthPercent(100));
        exprArea.textAreaStyle(s -> s.placeholder(Component.literal(
                text("e.g. 1 - GCR.adsProgress + rand1", "例如：1 - GCR.adsProgress + rand1"))));
        exprArea.setLinesResponder(lines -> {
            if (finalized || selectedIndex < 0 || selectedIndex >= drafts.size()) {
                return;
            }
            Draft active = drafts.get(selectedIndex);
            active.expression = String.join("\n", lines);
            updateListButtonStyle(selectedIndex);
            refreshPreview();
        });

        previewLabel = wrappedLabel("");
        previewLabel.layout(l -> l.flex(1).minWidth(0));
        previewLabel.style(s -> s.tooltips(Component.literal(text("Click to refresh preview", "点击刷新预览"))));
        previewLabel.addEventListener(UIEvents.CLICK, event -> refreshPreview());
        var refreshButton = button(text("Refresh", "刷新"), this::refreshPreview);
        refreshButton.layout(l -> l.flexShrink(0).height(17));
        var previewRow = row().layout(l -> l.widthPercent(100)).addChildren(previewLabel, refreshButton);

        var center = new UIElement().layout(l -> l.flex(1).minWidth(0).minHeight(0).gapAll(4));
        center.addChildren(exprHeader, exprHint, exprArea, previewRow);

        // Right: global aliases editor for looking up and defining global aliases.
        var aliasEditor = new RecoilAliasEditor(true, finalized, globalAliases, globalAliases, registry,
                updated -> {
                    globalAliases = updated;
                    refreshAllListButtonStyles();
                    refreshHeaderAndValidation();
                    refreshPreview();
                },
                this::reservedCompoundNames,
                List.of(),
                false);
        var right = new UIElement().layout(l -> l.width(136).minHeight(0).gapAll(4));
        right.addChildren(label(text("Global aliases", "全局别名")), scroll(aliasEditor));

        var workspace = row().layout(l -> l.flex(1).minHeight(0).gapAll(6)).addChildren(left, center, right);
        status = wrappedLabel(message);
        root.addChildren(header, workspace, status);

        rebuildList();
        syncEditorToSelection();

        var ui = new ModularUI(UI.of(root));
        ui.setScreenAndInit(this);
        addRenderableWidget(ui.getWidget());
    }

    @Override
    public void onClose() {
        if (!finalized) {
            String validationError = validateAllBeforeClose();
            if (validationError != null) {
                setStatus(validationError);
                return;
            }
        }
        var result = new ArrayList<CompoundVariable>(drafts.size());
        for (Draft draft : drafts) {
            result.add(new CompoundVariable(draft.name, draft.expression, draft.order));
        }
        if (onApply != null) {
            onApply.accept(globalAliases, List.copyOf(result));
        }
        minecraft.setScreen(parent);
    }

    private String validateAllBeforeClose() {
        var seen = new HashSet<String>();
        for (int i = 0; i < drafts.size(); i++) {
            Draft draft = drafts.get(i);
            String name = draft.name;
            if (!CompoundVariable.isValidIdentifier(name)) {
                selectIndex(i);
                return text("Invalid compound variable alias: ", "复合变量全局别名无效：")
                        + (name.isEmpty() ? text("(empty)", "（空）") : name);
            }
            if (!seen.add(name)) {
                selectIndex(i);
                return text("Duplicate compound variable alias: ", "复合变量全局别名重复：") + name;
            }
            if (globalAliases.find(name) != null) {
                selectIndex(i);
                return text("Compound variable conflicts with global alias: ", "复合变量与全局别名重名：") + name;
            }
        }
        return null;
    }

    private void addCompound() {
        if (finalized) {
            return;
        }
        String name = nextDefaultName();
        drafts.add(new Draft(name, "", 0));
        selectedIndex = drafts.size() - 1;
        setStatus("");
        rebuildList();
        syncEditorToSelection();
    }

    private void deleteCompound() {
        if (finalized || selectedIndex < 0 || selectedIndex >= drafts.size()) {
            return;
        }
        drafts.remove(selectedIndex);
        if (drafts.isEmpty()) {
            selectedIndex = -1;
        } else {
            selectedIndex = Math.min(selectedIndex, drafts.size() - 1);
        }
        setStatus("");
        rebuildList();
        syncEditorToSelection();
    }

    private void selectIndex(int index) {
        if (index < 0 || index >= drafts.size()) {
            selectedIndex = -1;
        } else {
            selectedIndex = index;
        }
        refreshAllListButtonStyles();
        syncEditorToSelection();
    }

    private void rebuildList() {
        listRows.clearAllChildren();
        listButtons.clear();
        for (int i = 0; i < drafts.size(); i++) {
            int index = i;
            var btn = button("", () -> selectIndex(index));
            btn.textStyle(s -> s.adaptiveWidth(false)
                    .textAlignHorizontal(Horizontal.LEFT)
                    .textWrap(TextWrap.HOVER_ROLL));
            btn.text.layout(l -> l.flex(1).minWidth(0));
            btn.layout(l -> l.widthPercent(100).height(17));
            listButtons.add(btn);
            listRows.addChild(btn);
            updateListButtonStyle(index);
        }
        if (drafts.isEmpty()) {
            listRows.addChild(wrappedLabel(text("No compound variables", "暂无复合变量")));
        }
        deleteButton.setActive(!finalized && selectedIndex >= 0);
    }

    private void refreshAllListButtonStyles() {
        for (int i = 0; i < listButtons.size(); i++) {
            updateListButtonStyle(i);
        }
    }

    private void updateListButtonStyle(int index) {
        if (index < 0 || index >= listButtons.size() || index >= drafts.size()) {
            return;
        }
        Draft draft = drafts.get(index);
        Button btn = listButtons.get(index);
        String nameText = draft.name.isEmpty() ? text("(unnamed)", "（未命名）") : draft.name;
        String caption = "[" + draft.order + "] " + nameText;
        boolean selected = index == selectedIndex;
        boolean hasNameError = aliasProblem(index) != null;
        int color = hasNameError ? 0xFFAAAA : selected ? 0xFFFFA0 : 0xFFFFFF;
        btn.setText(Component.literal(caption).withColor(color));
        String tipExpr = draft.expression.isBlank() ? text("(empty expression)", "（空表达式）") : draft.expression;
        btn.style(s -> s.tooltips(
                Component.literal(nameText + "  (order=" + draft.order + ")"),
                Component.literal(tipExpr)));
    }

    private void syncEditorToSelection() {
        boolean hasSelection = selectedIndex >= 0 && selectedIndex < drafts.size();
        deleteButton.setActive(!finalized && hasSelection);
        aliasField.setActive(!finalized && hasSelection);
        orderField.setActive(!finalized && hasSelection);
        exprArea.setActive(!finalized && hasSelection);
        if (!hasSelection) {
            aliasField.setText("", false);
            orderField.setText("", false);
            exprArea.setLines(new String[] { "" }, false);
        } else {
            Draft active = drafts.get(selectedIndex);
            aliasField.setText(active.name, false);
            orderField.setText(Integer.toString(active.order), false);
            exprArea.setLines(Objects.toString(active.expression, "").split("\\R", -1), false);
        }
        refreshHeaderAndValidation();
        refreshPreview();
    }

    private void refreshHeaderAndValidation() {
        if (selectedIndex < 0 || selectedIndex >= drafts.size()) {
            exprHeader.setText(Component.literal(text("Compound expression", "复合变量表达式")));
            aliasError.setText(Component.empty());
            aliasError.setDisplay(false);
            return;
        }
        Draft active = drafts.get(selectedIndex);
        String nameLabel = active.name.isEmpty() ? text("(unnamed)", "（未命名）") : active.name;
        exprHeader.setText(Component.literal(text("Compound expression · ", "复合变量表达式 · ") + nameLabel));
        String problem = aliasProblem(selectedIndex);
        if (problem != null) {
            aliasError.setText(Component.literal(problem).withColor(0xFFAAAA));
            aliasError.setDisplay(true);
        } else {
            aliasError.setText(Component.empty());
            aliasError.setDisplay(false);
        }
    }

    private String aliasProblem(int index) {
        if (index < 0 || index >= drafts.size()) {
            return null;
        }
        String name = drafts.get(index).name;
        if (name.isEmpty()) {
            return text("Enter a global alias", "请输入全局别名");
        }
        if (!CompoundVariable.isValidIdentifier(name)) {
            return text("Use ASCII letters, digits and _", "仅支持字母、数字与下划线且不能以数字开头");
        }
        if (globalAliases.find(name) != null) {
            return text("Conflicts with a global alias", "与已有全局别名重名");
        }
        for (int i = 0; i < drafts.size(); i++) {
            if (i != index && name.equals(drafts.get(i).name)) {
                return text("Duplicate compound variable alias", "与其他复合变量重名");
            }
        }
        return null;
    }

    private void refreshPreview() {
        if (selectedIndex < 0 || selectedIndex >= drafts.size()) {
            previewLabel.setText(Component.literal(text(
                    "Select or add a compound variable on the left.",
                    "请在左侧选择或添加一个复合变量。")).withColor(0xAAAAAA));
            return;
        }
        Draft active = drafts.get(selectedIndex);
        try {
            var compoundOrders = new LinkedHashMap<String, Integer>();
            var draftsByName = new LinkedHashMap<String, Draft>();
            for (Draft draft : drafts) {
                if (!draft.name.isEmpty()) {
                    compoundOrders.putIfAbsent(draft.name, draft.order);
                    draftsByName.putIfAbsent(draft.name, draft);
                }
            }
            var compiled = NumericExpression.compileCompound(
                    active.expression, registry, globalAliases, compoundOrders, active.order);
            var valueCache = new HashMap<String, Double>();
            var compoundCache = new HashMap<String, Double>();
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
                            Draft target = draftsByName.get(c.name());
                            if (target == null) {
                                throw new IllegalArgumentException("Unknown compound variable: " + c.name());
                            }
                            double computed = NumericExpression.compileCompound(
                                            target.expression, registry, globalAliases, compoundOrders, target.order)
                                    .evaluate(this);
                            compoundCache.put(c.name(), computed);
                            yield computed;
                        }
                    };
                }
            };
            double value = compiled.evaluate(evalRef);
            previewLabel.setText(Component.literal(text("Preview · ", "预览 · ") + value));
        } catch (RuntimeException e) {
            previewLabel.setText(Component.literal(text("Expression · ", "表达式 · ") + e.getMessage()).withColor(0xFFAAAA));
        }
    }

    private Set<String> reservedCompoundNames() {
        var names = new HashSet<String>();
        for (Draft draft : drafts) {
            if (!draft.name.isEmpty()) {
                names.add(draft.name);
            }
        }
        return names;
    }

    private String nextDefaultName() {
        Set<String> existing = reservedCompoundNames();
        for (int i = 1; ; i++) {
            String candidate = "p" + i;
            if (!existing.contains(candidate) && globalAliases.find(candidate) == null) {
                return candidate;
            }
        }
    }

    private void setStatus(String text) {
        message = Objects.toString(text, "");
        if (status != null) {
            status.setText(Component.literal(message).withColor(message.isEmpty() ? 0xFFFFFF : 0xFFAAAA));
        }
    }

    private static ScrollerView scroll(UIElement content) {
        var view = new ScrollerView().addScrollViewChild(content);
        view.layout(l -> l.flex(1).minHeight(0).widthPercent(100));
        return view;
    }

    private static UIElement column() {
        return new UIElement().layout(l -> l.widthPercent(100).gapAll(3));
    }

    private static UIElement row() {
        return new UIElement().layout(l -> l.flexDirection(FlexDirection.ROW).gapAll(3));
    }

    private static Label label(String value) {
        var label = new Label();
        label.setText(Component.literal(value));
        return label;
    }

    private static Label wrappedLabel(String value) {
        var label = label(value);
        label.textStyle(s -> s.adaptiveWidth(false).adaptiveHeight(true).textWrap(TextWrap.WRAP));
        return label;
    }

    private static Button button(String caption, Runnable action) {
        var button = new Button().setText(Component.literal(caption)).setOnClick(event -> action.run());
        button.layout(l -> l.height(17));
        return button;
    }
}
