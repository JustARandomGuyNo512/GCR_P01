package com.sheridan.gcr.client.recoil.GPAF;

import com.lowdragmc.lowdraglib2.gui.ui.UIElement;
import com.lowdragmc.lowdraglib2.gui.ui.data.Horizontal;
import com.lowdragmc.lowdraglib2.gui.ui.data.TextWrap;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Button;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Label;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Selector;
import com.lowdragmc.lowdraglib2.gui.ui.elements.TextField;
import com.sheridan.gcr.client.recoil.GPAF.alias.AliasDefinition;
import com.sheridan.gcr.client.recoil.GPAF.alias.AliasScope;
import com.sheridan.gcr.client.recoil.GPAF.alias.CompoundVariable;
import com.sheridan.gcr.client.recoil.GPAF.expression.NumericExpression;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableDefinition;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableRegistry;
import dev.vfyjxf.taffy.style.FlexDirection;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilText.text;

@OnlyIn(Dist.CLIENT)
final class RecoilAliasEditor extends UIElement {
    private record Selection(String name, boolean compound) {}

    private final boolean global;
    private final boolean readOnly;
    private final AliasScope globals;
    private final VariableRegistry variables;
    private final Consumer<AliasScope> onChange;
    private final Supplier<Set<String>> reservedNames;
    private final List<CompoundVariable> compoundVariables;
    private final boolean showCompounds;
    private final List<String> namespaces;
    private AliasScope scope;
    private Selection selected;
    private final UIElement addForm = column();
    private final UIElement rows = column();

    RecoilAliasEditor(boolean global, boolean readOnly, AliasScope scope, AliasScope globals, VariableRegistry variables,
                      Consumer<AliasScope> onChange) {
        this(global, readOnly, scope, globals, variables, onChange, Set::of, List.of(), false);
    }

    RecoilAliasEditor(boolean global, boolean readOnly, AliasScope scope, AliasScope globals, VariableRegistry variables,
                      Consumer<AliasScope> onChange, Supplier<Set<String>> reservedNames,
                      List<CompoundVariable> compoundVariables, boolean showCompounds) {
        this.global = global;
        this.readOnly = readOnly;
        this.scope = scope;
        this.globals = globals;
        this.variables = variables;
        this.onChange = onChange;
        this.reservedNames = reservedNames == null ? Set::of : reservedNames;
        this.compoundVariables = compoundVariables == null ? List.of() : List.copyOf(compoundVariables);
        this.showCompounds = showCompounds;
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
        if (global && showCompounds && !compoundVariables.isEmpty()) {
            return new Selection(compoundVariables.getFirst().name(), true);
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
            addRow(alias, editing, formOpen);
        }
        if (global && showCompounds) {
            for (CompoundVariable compound : compoundVariables) {
                addCompoundRow(compound, formOpen);
            }
        }
        if (rows.getChildren().isEmpty() && !formOpen) {
            rows.addChild(label(global ? text("No aliases", "暂无别名") : text("No local aliases", "暂无局部别名")));
        }
    }

    private void addRow(AliasDefinition alias, AliasDefinition editing, boolean formOpen) {
        var selection = new Selection(alias.name(), false);
        boolean active = selection.equals(selected);
        String conflict = localConflictMessage(alias.name());
        String caption = conflict != null ? alias.name() + text(" [Conflict]", " [冲突]") : alias.name();
        String source = scopeLabel();
        String target = alias.namespace() + "." + alias.variableName();
        var select = button(caption, () -> {
            selected = selection;
            rebuild(null, false);
        });
        int color = conflict != null ? 0xFFAAAA : active ? 0xFFFFA0 : 0xFFFFFF;
        select.setText(Component.literal(caption).withColor(color));
        select.textStyle(s -> s.adaptiveWidth(false)
                .textAlignHorizontal(Horizontal.LEFT)
                .textWrap(TextWrap.HOVER_ROLL));
        select.text.layout(l -> l.flex(1).minWidth(0));
        if (conflict != null) {
            select.style(s -> s.tooltips(Component.literal(conflict).withColor(0xFFAAAA), Component.literal(target)));
        } else {
            select.style(s -> s.tooltips(Component.literal(source), Component.literal(target)));
        }
        select.layout(l -> l.widthPercent(100));
        select.setActive(!formOpen);
        rows.addChild(select);
        if (alias.equals(editing)) {
            rows.addChild(form(editing));
        } else if (active && !formOpen) {
            rows.addChild(details(alias, source, target, conflict));
        }
    }

    private void addCompoundRow(CompoundVariable compound, boolean formOpen) {
        var selection = new Selection(compound.name(), true);
        boolean active = selection.equals(selected);
        String caption = compound.name() + text(" [Compound]", " [复合]");
        String source = text("Global · Compound", "全局 · 复合变量");
        var select = button(caption, () -> {
            selected = selection;
            rebuild(null, false);
        });
        int color = active ? 0xFFFFA0 : 0xB8E0C0;
        select.setText(Component.literal(caption).withColor(color));
        select.textStyle(s -> s.adaptiveWidth(false)
                .textAlignHorizontal(Horizontal.LEFT)
                .textWrap(TextWrap.HOVER_ROLL));
        select.text.layout(l -> l.flex(1).minWidth(0));
        select.style(s -> s.tooltips(Component.literal(source), Component.literal(compound.expression())));
        select.layout(l -> l.widthPercent(100));
        select.setActive(!formOpen);
        rows.addChild(select);
        if (active && !formOpen) {
            var details = column();
            var preview = label("");
            Runnable refresh = () -> preview.setText(previewCompoundValue(compound));
            refresh.run();
            var refreshButton = button(text("Refresh", "刷新"), refresh);
            details.addChildren(label(source),
                    label(text("Order · ", "顺序 · ") + compound.order()),
                    label(text("Expr · ", "表达式 · ") + compound.expression()),
                    preview,
                    label(text("Edit in Compound vars", "在「复合变量」中编辑")),
                    refreshButton);
            rows.addChild(details);
        }
    }

    private Component previewCompoundValue(CompoundVariable compound) {
        try {
            var compoundOrders = new LinkedHashMap<String, Integer>();
            var byName = new LinkedHashMap<String, CompoundVariable>();
            for (CompoundVariable item : compoundVariables) {
                compoundOrders.putIfAbsent(item.name(), item.order());
                byName.putIfAbsent(item.name(), item);
            }
            AliasScope activeGlobals = global ? scope : globals;
            var compiled = NumericExpression.compileCompound(
                    compound.expression(), variables, activeGlobals, compoundOrders, compound.order());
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
                            double computed = variables.get(v.namespace(), v.variableName());
                            valueCache.put(key, computed);
                            yield computed;
                        }
                        case NumericExpression.Reference.Compound c -> {
                            Double cached = compoundCache.get(c.name());
                            if (cached != null) {
                                yield cached;
                            }
                            CompoundVariable target = byName.get(c.name());
                            if (target == null) {
                                throw new IllegalArgumentException("Unknown compound variable: " + c.name());
                            }
                            double computed = NumericExpression.compileCompound(
                                            target.expression(), variables, activeGlobals, compoundOrders, target.order())
                                    .evaluate(this);
                            compoundCache.put(c.name(), computed);
                            yield computed;
                        }
                    };
                }
            };
            double value = compiled.evaluate(evalRef);
            return Component.literal(text("Preview value · ", "预览值 · ") + value);
        } catch (RuntimeException e) {
            return Component.literal(text("Unavailable · ", "不可用 · ")
                    + Objects.toString(e.getMessage(), e.getClass().getSimpleName())).withColor(0xFFAAAA);
        }
    }

    private UIElement details(AliasDefinition alias, String source, String target, String conflict) {
        var details = column();
        var preview = label("");
        Runnable refresh = () -> preview.setText(previewValue(alias));
        refresh.run();
        var refreshButton = button(text("Refresh", "刷新"), refresh);
        details.addChildren(label(source), label(text("Target · ", "目标 · ") + target), preview);
        if (conflict != null) {
            var conflictLabel = label(conflict);
            conflictLabel.setText(Component.literal(conflict).withColor(0xFFAAAA));
            details.addChild(conflictLabel);
        }
        if (readOnly) {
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

    private String scopeLabel() {
        return global ? text("Global", "全局") : text("Local", "局部");
    }

    private String localConflictMessage(String name) {
        if (global || name == null) {
            return null;
        }
        if (globals.find(name) != null) {
            return text("Conflicts with global alias: ", "与全局别名冲突：") + name;
        }
        if (reservedNames.get().contains(name)) {
            return text("Conflicts with global compound variable: ", "与全局复合变量冲突：") + name;
        }
        return null;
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
        String existingConflict = existing == null ? null : localConflictMessage(existing.name());
        if (existingConflict != null) {
            setProblem(problem, existingConflict);
        } else if (existing != null && !variableNames(namespace).contains(existing.variableName())) {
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
                String aliasName = name.getRawText().strip();
                if (global && reservedNames.get().contains(aliasName)) {
                    throw new IllegalArgumentException(text("Conflicts with compound variable: ", "与复合变量重名：") + aliasName);
                }
                String conflict = localConflictMessage(aliasName);
                if (conflict != null) {
                    throw new IllegalArgumentException(conflict);
                }
                var alias = new AliasDefinition(aliasName, targetNamespace, targetVariable);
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
        change(scope.withoutAlias(alias.name()), null);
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
