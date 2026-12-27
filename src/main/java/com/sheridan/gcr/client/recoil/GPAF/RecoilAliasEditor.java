package com.sheridan.gcr.client.recoil.GPAF;

import com.lowdragmc.lowdraglib2.gui.ui.UIElement;
import com.lowdragmc.lowdraglib2.gui.ui.data.TextWrap;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Button;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Label;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Selector;
import com.lowdragmc.lowdraglib2.gui.ui.elements.TextField;
import com.sheridan.gcr.client.recoil.GPAF.alias.AliasDefinition;
import com.sheridan.gcr.client.recoil.GPAF.alias.AliasScope;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableDefinition;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableRegistry;
import dev.vfyjxf.taffy.style.FlexDirection;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilText.text;

@OnlyIn(Dist.CLIENT)
final class RecoilAliasEditor extends UIElement {
    private record Selection(String name, boolean inherited) {}

    private final boolean global;
    private final boolean readOnly;
    private final AliasScope globals;
    private final VariableRegistry variables;
    private final Consumer<AliasScope> onChange;
    private final List<String> namespaces;
    private AliasScope scope;
    private Selection selected;
    private final UIElement addForm = column();
    private final UIElement rows = column();

    RecoilAliasEditor(boolean global, boolean readOnly, AliasScope scope, AliasScope globals, VariableRegistry variables,
                      Consumer<AliasScope> onChange) {
        this.global = global;
        this.readOnly = readOnly;
        this.scope = scope;
        this.globals = globals;
        this.variables = variables;
        this.onChange = onChange;
        namespaces = variables.namespaces();
        selected = initialSelection();
        layout(l -> l.widthPercent(100).gapAll(4));
        addChildren(addForm, rows);
        rebuild(null, false);
    }

    private Selection initialSelection() {
        if (!scope.definitions().isEmpty()) {
            return new Selection(scope.definitions().getFirst().name(), false);
        }
        if (!global && !globals.definitions().isEmpty()) {
            return new Selection(globals.definitions().getFirst().name(), true);
        }
        return null;
    }

    private void rebuild(AliasDefinition editing, boolean adding) {
        boolean formOpen = !readOnly && (editing != null || adding);
        addForm.clearAllChildren();
        rows.clearAllChildren();
        if (!readOnly) {
            if (adding) {
                addForm.addChild(form(null));
            } else {
                var add = button(text("Add alias", "添加别名"), () -> rebuild(null, true));
                add.layout(l -> l.widthPercent(100));
                add.setActive(!formOpen);
                addForm.addChild(add);
            }
        }

        for (AliasDefinition alias : scope.definitions()) {
            addRow(alias, false, editing, formOpen);
        }
        if (!global) {
            for (AliasDefinition alias : globals.definitions()) {
                addRow(alias, true, editing, formOpen);
            }
        }
        if (rows.getChildren().isEmpty() && !formOpen) {
            rows.addChild(label(text("No aliases", "暂无别名")));
        }
    }

    private void addRow(AliasDefinition alias, boolean inherited, AliasDefinition editing, boolean formOpen) {
        var selection = new Selection(alias.name(), inherited);
        boolean active = selection.equals(selected);
        String caption = inherited && scope.find(alias.name()) != null
                ? alias.name() + text(" [Global]", " [全局]") : alias.name();
        String source = scopeLabel(alias, inherited);
        String target = alias.namespace() + "." + alias.variableName();
        var select = button(caption, () -> {
            selected = selection;
            rebuild(null, false);
        });
        int color = active ? 0xFFFFA0 : inherited ? 0xBBC9D6 : 0xFFFFFF;
        select.setText(Component.literal(caption).withColor(color));
        select.textStyle(s -> s.adaptiveWidth(false).textWrap(TextWrap.HOVER_ROLL));
        select.style(s -> s.tooltips(Component.literal(source), Component.literal(target)));
        select.layout(l -> l.widthPercent(100));
        select.setActive(!formOpen);
        rows.addChild(select);
        if (alias.equals(editing) && !inherited) {
            rows.addChild(form(editing));
        } else if (active && !formOpen) {
            rows.addChild(details(alias, inherited, source, target));
        }
    }

    private UIElement details(AliasDefinition alias, boolean inherited, String source, String target) {
        var details = column();
        var preview = label("");
        Runnable refresh = () -> preview.setText(previewValue(alias));
        refresh.run();
        var refreshButton = button(text("Refresh", "刷新"), refresh);
        details.addChildren(label(source), label(text("Target · ", "目标 · ") + target), preview);
        if (inherited || readOnly) {
            details.addChild(refreshButton);
        } else {
            details.addChildren(row().addChildren(button(text("Edit", "编辑"), () -> rebuild(alias, false)),
                    button(text("Delete", "删除"), () -> delete(alias))), refreshButton);
        }
        return details;
    }

    private Component previewValue(AliasDefinition alias) {
        try {
            double value = variables.get(alias.namespace(), alias.variableName());
            return Component.literal(text("Preview value · ", "预览值 · ") + value);
        } catch (RuntimeException e) {
            return Component.literal(text("Unavailable · ", "不可用 · ")
                    + Objects.toString(e.getMessage(), e.getClass().getSimpleName())).withColor(0xFFAAAA);
        }
    }

    private String scopeLabel(AliasDefinition alias, boolean inherited) {
        if (global) {
            return text("Global", "全局");
        }
        if (inherited) {
            return scope.find(alias.name()) == null ? text("Global · inherited", "全局 · 继承")
                    : text("Global · overridden by local", "全局 · 被局部覆盖");
        }
        return globals.find(alias.name()) == null ? text("Local", "局部")
                : text("Local · overrides global", "局部 · 覆盖全局");
    }

    private UIElement form(AliasDefinition existing) {
        var name = new TextField().setText(existing == null ? "" : existing.name(), false);
        name.layout(l -> l.height(17).widthPercent(100));
        String namespace = existing == null ? null : existing.namespace();
        var namespaceSelect = selector(namespaces, namespace, text("Select a namespace", "选择命名空间"));
        var variableSelect = selector(variableNames(namespace), existing == null ? null : existing.variableName(),
                text("Select a variable", "选择变量"));
        namespaceSelect.setOnValueChanged(value -> {
            variableSelect.setCandidates(variableNames(value));
            variableSelect.setSelected(null, false);
        });

        var problem = label("");
        if (existing != null && !variableNames(namespace).contains(existing.variableName())) {
            setProblem(problem, text("Unavailable · ", "不可用 · ") + namespace + "." + existing.variableName());
        } else {
            problem.setDisplay(false);
        }
        var apply = button(text("Apply", "应用"), () -> {
            try {
                String targetNamespace = namespaceSelect.getValue();
                String targetVariable = variableSelect.getValue();
                if (targetVariable == null || !variableNames(targetNamespace).contains(targetVariable)) {
                    throw new IllegalArgumentException(text("Select an existing variable.", "请选择有效变量。"));
                }
                var alias = new AliasDefinition(name.getRawText().strip(), targetNamespace, targetVariable);
                AliasScope updated = scope.withAlias(existing == null ? null : existing.name(), alias);
                change(updated, new Selection(alias.name(), false));
            } catch (IllegalArgumentException e) {
                setProblem(problem, e.getMessage());
            }
        });
        var cancel = button(text("Cancel", "取消"), () -> rebuild(null, false));
        return column().addChildren(label(text("Alias name", "别名")), name, label(text("Namespace", "命名空间")),
                namespaceSelect, label(text("Variable", "变量")), variableSelect, problem, row().addChildren(apply, cancel));
    }

    private List<String> variableNames(String namespace) {
        if (namespace == null || !namespaces.contains(namespace)) {
            return List.of();
        }
        return variables.variables(namespace).stream().map(VariableDefinition::name).toList();
    }

    private void delete(AliasDefinition alias) {
        Selection next = !global && globals.find(alias.name()) != null ? new Selection(alias.name(), true) : null;
        change(scope.withoutAlias(alias.name()), next);
    }

    private void change(AliasScope updated, Selection selection) {
        scope = updated;
        selected = selection == null ? initialSelection() : selection;
        onChange.accept(updated);
        rebuild(null, false);
    }

    private static void setProblem(Label problem, String message) {
        problem.setText(Component.literal(Objects.toString(message, "")).withColor(0xFFAAAA));
        problem.setDisplay(true);
    }

    private static Selector<String> selector(List<String> candidates, String savedValue, String placeholder) {
        var selector = new Selector<String>().setCandidateUIProvider(value -> {
            String display = value == null ? placeholder : value;
            var label = label(display);
            label.textStyle(s -> s.adaptiveHeight(false).textWrap(TextWrap.HOVER_ROLL));
            label.layout(l -> l.widthPercent(100).minWidth(0));
            label.style(s -> s.tooltips(Component.literal(display)));
            return label;
        }).setCandidates(candidates).setSelected(savedValue, false);
        selector.layout(l -> l.height(17).widthPercent(100));
        return selector;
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
        label.textStyle(s -> s.adaptiveWidth(false).adaptiveHeight(true).textWrap(TextWrap.WRAP));
        return label;
    }

    private static Button button(String caption, Runnable action) {
        var button = new Button().setText(Component.literal(caption)).setOnClick(event -> action.run());
        button.layout(l -> l.height(17));
        return button;
    }
}
