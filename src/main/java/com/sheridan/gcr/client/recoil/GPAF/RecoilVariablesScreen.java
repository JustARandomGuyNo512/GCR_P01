package com.sheridan.gcr.client.recoil.GPAF;

import com.lowdragmc.lowdraglib2.gui.ui.ModularUI;
import com.lowdragmc.lowdraglib2.gui.ui.UI;
import com.lowdragmc.lowdraglib2.gui.ui.UIElement;
import com.lowdragmc.lowdraglib2.gui.ui.data.Horizontal;
import com.lowdragmc.lowdraglib2.gui.ui.data.TextWrap;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Button;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Label;
import com.lowdragmc.lowdraglib2.gui.ui.elements.ScrollerView;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Selector;
import com.lowdragmc.lowdraglib2.gui.ui.elements.TextField;
import com.sheridan.gcr.client.recoil.GPAF.variables.MutableVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableDefinition;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableDefinition.Source;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableRegistry;
import com.sheridan.gcr.client.recoil.GPAF.variables.impl.DataVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.impl.ParamVariableProvider;
import dev.vfyjxf.taffy.style.AlignItems;
import dev.vfyjxf.taffy.style.FlexDirection;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.util.Locale;
import java.util.Objects;
import java.util.function.Supplier;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilText.text;

@OnlyIn(Dist.CLIENT)
final class RecoilVariablesScreen extends Screen {
    private static final int PREVIEW_REFRESH_TICKS = 5;

    private record Draft(VariableDefinition existing, String name, String value, String description) {}

    private record Form(VariableDefinition existing, TextField name, TextField value, TextField description) {
        Draft draft() {
            return new Draft(existing, name.getRawText(), value.getRawText(), description.getRawText());
        }
    }

    private final Screen parent;
    private final boolean finalized;
    private final Runnable onDone;
    private final VariableRegistry registry;
    private String namespace;
    private String selected;
    private String message = "";
    private Form form;
    private Selector<String> namespaces;
    private UIElement rows;
    private UIElement details;
    private Button add;
    private Button done;
    private Label status;
    private Label preview;
    private boolean livePreview;
    private int previewTicks;

    RecoilVariablesScreen(Screen parent, boolean finalized, Runnable onDone) {
        super(Component.literal(text("GPAF Variables", "GPAF 变量池")));
        this.parent = parent;
        this.finalized = finalized;
        this.onDone = onDone;
        this.registry = RecoilVariableProviders.registry();
        namespace = registry.namespaces().getFirst();
        selected = firstVariable();
    }

    @Override
    protected void init() {
        Draft draft = form == null ? null : form.draft();
        var root = new UIElement().layout(l -> l.widthPercent(100).heightPercent(100).paddingAll(7).gapAll(5));
        var title = label(getTitle().getString());
        title.layout(l -> l.flex(1));
        done = button(text("Done", "完成"), this::onClose);
        var header = row().addChildren(title, done);

        namespaces = new Selector<String>().setCandidateUIProvider(name -> clippedLabel(name == null ? "" : name))
                .setCandidates(registry.namespaces()).setSelected(namespace, false).setOnValueChanged(this::selectNamespace);
        namespaces.layout(l -> l.height(17).widthPercent(100));
        rows = column();
        add = button(text("Add variable", "添加变量"), () -> startEdit(null));
        var browser = new UIElement().layout(l -> l.widthPercent(34).maxWidth(175).minWidth(0).minHeight(0).gapAll(4));
        browser.addChildren(label(text("Namespace", "命名空间")), namespaces, scroll(rows), add);
        details = column();
        var workspace = row().layout(l -> l.flex(1).minHeight(0).gapAll(7)).addChildren(browser, scroll(details));
        status = wrappedLabel(message);
        root.addChildren(header, workspace, status);
        refresh(draft);

        var ui = new ModularUI(UI.of(root));
        ui.setScreenAndInit(this);
        addRenderableWidget(ui.getWidget());
    }

    @Override
    public void tick() {
        super.tick();
        if (livePreview && ++previewTicks >= PREVIEW_REFRESH_TICKS) {
            refreshPreview();
        }
    }

    @Override
    public void onClose() {
        if (form != null) {
            setStatus(text("Apply or cancel the variable edit first.", "请先应用或取消当前变量编辑。"));
            return;
        }
        if (onDone != null) {
            onDone.run();
        }
        minecraft.setScreen(parent);
    }

    private void selectNamespace(String name) {
        namespace = name;
        selected = firstVariable();
        showSelection();
    }

    private String firstVariable() {
        var definitions = registry.variables(namespace);
        return definitions.isEmpty() ? null : definitions.getFirst().name();
    }

    private void selectVariable(String name) {
        selected = name;
        showSelection();
    }

    private void showSelection() {
        setStatus("");
        refresh(null);
    }

    private boolean isParam() {
        return ParamVariableProvider.NAMESPACE.equals(namespace);
    }

    private boolean canEdit() {
        return registry.provider(namespace) instanceof MutableVariableProvider
                && registry.provider(namespace).canAddCustomVariable();
    }

    private void refresh(Draft draft) {
        boolean editing = draft != null;
        namespaces.setActive(!editing);
        done.setActive(!editing);
        add.setDisplay(!finalized && canEdit());
        add.setActive(!editing && !finalized);
        rows.clearAllChildren();
        details.clearAllChildren();
        form = null;
        livePreview = false;
        VariableDefinition active = null;
        for (VariableDefinition definition : registry.variables(namespace)) {
            String name = definition.name();
            boolean selectedRow = name.equals(selected);
            var button = button(name, () -> selectVariable(name));
            button.setText(Component.literal(name).withColor(selectedRow ? 0xFFFFA0 : 0xFFFFFF));
            button.textStyle(s -> s.adaptiveWidth(false)
                    .textAlignHorizontal(Horizontal.LEFT)
                    .textWrap(TextWrap.HOVER_ROLL));
            button.text.layout(l -> l.flex(1).minWidth(0));
            button.style(s -> s.tooltips(Component.literal(name)));
            button.layout(l -> l.widthPercent(100));
            button.setActive(!editing);
            rows.addChild(button);
            if (selectedRow) {
                active = definition;
            }
        }
        if (rows.getChildren().isEmpty()) {
            rows.addChild(wrappedLabel(text("No variables", "暂无变量")));
        }
        if (editing) {
            buildForm(draft);
        } else if (active != null) {
            showDetails(active);
        }
    }

    private void showDetails(VariableDefinition definition) {
        details.addChild(wrappedLabel(namespace + "." + definition.name()));
        property(text("Source", "来源"), wrappedLabel(sourceLabel(definition.source())));
        property(text("Type", "类型"), label(definition.type().name().toLowerCase(Locale.ROOT)));
        if (!definition.description().isBlank()) {
            property(text("Description", "描述"), wrappedLabel(definition.description()));
        }
        preview = wrappedLabel("");
        livePreview = definition.source() == Source.PROGRAMMATIC;
        property(text("Preview value", "预览值"), preview);
        refreshPreview();
        if (definition.source() == Source.PROGRAMMATIC) {
            property(text("Default value", "默认值"), wrappedLabel(Double.toString(definition.defaultValue())));
        }
        if (definition.minValue() != null) {
            property(text("Minimum", "最小值"), wrappedLabel(definition.minValue().toString()));
        }
        if (definition.maxValue() != null) {
            property(text("Maximum", "最大值"), wrappedLabel(definition.maxValue().toString()));
        }
        property(text("Java export", "Java 导出"), wrappedLabel(resolved(() -> registry.transform(namespace, selected))));
        if (DataVariableProvider.NAMESPACE.equals(namespace)) {
            details.addChild(row().addChildren(button(text("Edit", "编辑"), () -> startEdit(definition)),
                    button(text("Reset", "重置"), () -> {
                        DataVariableProvider.INSTANCE.reset(selected);
                        showSelection();
                    })));
        } else if (canEdit()) {
            if (finalized) {
                details.addChild(row().addChildren(button(text("Edit value", "修改数值"), () -> startEdit(definition))));
            } else {
                details.addChild(row().addChildren(button(text("Edit", "编辑"), () -> startEdit(definition)),
                        button(text("Delete", "删除"), this::deleteVariable)));
            }
        }
    }

    private void refreshPreview() {
        previewTicks = 0;
        String value = resolved(() -> Double.toString(registry.get(namespace, selected)));
        if (!value.equals(preview.getText().getString())) {
            preview.setText(Component.literal(value));
        }
    }

    private void startEdit(VariableDefinition definition) {
        setStatus("");
        if (definition == null) {
            refresh(new Draft(null, "", "0.0", ""));
            return;
        }
        refresh(new Draft(definition, definition.name(), Double.toString(definition.defaultValue()), definition.description()));
    }

    private void buildForm(Draft draft) {
        var name = input(draft.name(), "");
        var value = input(draft.value(), "");
        var description = input(draft.description(), text("Optional", "可留空"));
        if (DataVariableProvider.NAMESPACE.equals(namespace) || finalized) {
            name.setActive(false);
            description.setActive(false);
        }
        String title = draft.existing() == null ? text("New variable", "新变量") : namespace + "." + draft.existing().name();
        details.addChild(wrappedLabel(title));
        property(text("Name", "名称"), name);
        property(text("Value", "数值"), value);
        property(text("Description", "描述"), description);
        form = new Form(draft.existing(), name, value, description);
        details.addChild(row().addChildren(button(text("Apply", "应用"), this::applyForm),
                button(text("Cancel", "取消"), this::showSelection)));
    }

    private void applyForm() {
        Draft draft = form.draft();
        try {
            if (DataVariableProvider.NAMESPACE.equals(namespace)) {
                DataVariableProvider.INSTANCE.set(selected, number(draft.value()));
                showSelection();
                return;
            }
            VariableProvider provider = registry.provider(namespace);
            if (!(provider instanceof MutableVariableProvider mutable)) {
                throw new IllegalArgumentException(text("Namespace is read-only.", "该命名空间只读。"));
            }
            VariableDefinition existing = draft.existing();
            if (finalized && existing == null) {
                throw new IllegalArgumentException(text("Cannot add new variables after finalizing.", "定稿后不可添加新变量。"));
            }
            String name = finalized ? existing.name() : draft.name().strip();
            if (name.isEmpty()) {
                throw new IllegalArgumentException(text("Enter a variable name.", "请输入变量名称。"));
            }
            Source source = isParam() ? Source.PARAM : Source.INLINE;
            Double minimum = existing == null ? null : existing.minValue();
            Double maximum = existing == null ? null : existing.maxValue();
            String description = finalized ? existing.description() : draft.description().strip();
            var definition = new VariableDefinition(name, description, number(draft.value()),
                    minimum, maximum, source);
            if (existing == null) {
                mutable.add(definition);
            } else {
                mutable.update(existing.name(), definition);
            }
            selected = name;
            showSelection();
        } catch (IllegalArgumentException e) {
            setStatus(text("Could not apply variable · ", "无法应用变量 · ") + e.getMessage());
        }
    }

    private void deleteVariable() {
        if (finalized) {
            return;
        }
        VariableProvider provider = registry.provider(namespace);
        if (provider instanceof MutableVariableProvider mutable) {
            mutable.remove(selected);
        }
        selected = firstVariable();
        showSelection();
    }

    private void setStatus(String message) {
        this.message = message;
        status.setText(Component.literal(message));
    }

    private void property(String name, UIElement value) {
        var caption = label(name);
        caption.layout(l -> l.width(76).flexShrink(0));
        value.layout(l -> l.flex(1).minWidth(0));
        details.addChild(row().layout(l -> l.alignItems(AlignItems.CENTER)).addChildren(caption, value));
    }

    private static String sourceLabel(Source source) {
        return switch (source) {
            case PROGRAMMATIC -> text("Programmatic", "编程式");
            case INLINE -> text("Inline", "内联");
            case PARAM -> text("Param", "参数");
        };
    }

    private static String resolved(Supplier<String> resolve) {
        try {
            return resolve.get();
        } catch (RuntimeException e) {
            return text("Unavailable · ", "不可用 · ") + Objects.toString(e.getMessage(), e.getClass().getSimpleName());
        }
    }

    private static double number(String value) {
        try {
            double parsed = Double.parseDouble(value.strip());
            if (Double.isFinite(parsed)) {
                return parsed;
            }
        } catch (NumberFormatException ignored) {
            // Report invalid numbers and non-finite values in the same place.
        }
        throw new IllegalArgumentException(text("Enter a finite number.", "请输入有限数值。"));
    }

    private static UIElement row() {
        return new UIElement().layout(l -> l.flexDirection(FlexDirection.ROW).gapAll(4));
    }

    private static UIElement column() {
        return new UIElement().layout(l -> l.widthPercent(100).gapAll(3));
    }

    private static ScrollerView scroll(UIElement contents) {
        var scroll = new ScrollerView().addScrollViewChild(contents);
        scroll.layout(l -> l.flex(1).minHeight(0).minWidth(0));
        return scroll;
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

    private static Label clippedLabel(String value) {
        var label = label(value);
        label.layout(l -> l.widthPercent(100).minWidth(0));
        label.textStyle(s -> s.adaptiveWidth(false).textWrap(TextWrap.HOVER_ROLL));
        label.style(s -> s.tooltips(Component.literal(value)));
        return label;
    }

    private static TextField input(String value, String placeholder) {
        var field = new TextField().setText(value, false);
        field.textFieldStyle(s -> s.placeholder(Component.literal(placeholder)));
        field.layout(l -> l.height(17));
        return field;
    }

    private static Button button(String value, Runnable action) {
        var button = new Button().setText(Component.literal(value)).setOnClick(event -> action.run());
        button.layout(l -> l.height(17));
        return button;
    }
}
