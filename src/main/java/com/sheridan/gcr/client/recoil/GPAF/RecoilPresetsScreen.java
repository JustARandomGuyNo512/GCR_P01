package com.sheridan.gcr.client.recoil.GPAF;

import com.lowdragmc.lowdraglib2.gui.ui.ModularUI;
import com.lowdragmc.lowdraglib2.gui.ui.UI;
import com.lowdragmc.lowdraglib2.gui.ui.UIElement;
import com.lowdragmc.lowdraglib2.gui.ui.data.TextWrap;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Button;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Label;
import com.lowdragmc.lowdraglib2.gui.ui.elements.ScrollerView;
import com.lowdragmc.lowdraglib2.gui.ui.elements.TextField;
import dev.vfyjxf.taffy.style.AlignContent;
import dev.vfyjxf.taffy.style.FlexDirection;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.io.IOException;
import java.util.Objects;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilText.text;

@OnlyIn(Dist.CLIENT)
final class RecoilPresetsScreen extends Screen {
    private final RecoilEditorScreen editor;
    private final String projectName;
    private String selectedPreset;
    private String renameDraft;
    private String message = "";
    private Label status;
    private UIElement rows;

    RecoilPresetsScreen(RecoilEditorScreen editor, String projectName) {
        super(Component.literal(text("Parameter Presets", "参数存档列表")));
        this.editor = editor;
        this.projectName = projectName;
    }

    @Override
    protected void init() {
        var root = new UIElement().layout(l -> l.widthPercent(100).heightPercent(100)
                .paddingAll(7).gapAll(5));
        String active = editor.activePreset();
        String titleText = active == null
                ? getTitle().getString()
                : getTitle().getString() + "  ·  " + text("Active: ", "当前加载：") + active;
        var title = label(titleText);
        title.layout(l -> l.flex(1).minWidth(0));
        title.textStyle(s -> s.adaptiveWidth(false).textWrap(TextWrap.HOVER_ROLL));
        var header = row().addChildren(title, button(text("Back", "返回"), this::onClose));

        rows = new UIElement().layout(l -> l.widthPercent(100).gapAll(3));
        var list = new ScrollerView().addScrollViewChild(rows);
        list.layout(l -> l.flex(1).minHeight(0).widthPercent(100));

        status = label(message);
        status.textStyle(s -> s.adaptiveWidth(false).adaptiveHeight(true).textWrap(TextWrap.WRAP));
        root.addChildren(header, list, status);
        refreshPresets();

        var ui = new ModularUI(UI.of(root));
        ui.setScreenAndInit(this);
        addRenderableWidget(ui.getWidget());
    }

    private void refreshPresets() {
        rows.clearAllChildren();
        String active = editor.activePreset();
        try {
            var names = RecoilPlanFiles.listPresets(projectName);
            if (names.isEmpty()) {
                rows.addChild(label(text("No parameter presets saved yet", "暂无参数存档")));
            }
            for (String name : names) {
                boolean isActive = name.equals(active);
                String caption = isActive ? name + text(" [Loaded]", " [当前]") : name;
                var load = button(caption, () -> loadPreset(name))
                        .textStyle(s -> s.adaptiveWidth(false).textWrap(TextWrap.HOVER_ROLL));
                load.setText(Component.literal(caption).withColor(isActive ? 0xFFFFA0 : 0xFFFFFF));
                load.style(s -> s.tooltips(Component.literal(text("Click to load this parameter preset", "点击加载此参数存档"))));
                load.layout(l -> l.flex(1).minWidth(0));
                rows.addChild(row().addChildren(load, button(text("Edit", "管理"), () -> toggleActions(name))));
                if (name.equals(selectedPreset)) {
                    rows.addChild(presetActions(name));
                }
            }
        } catch (IOException e) {
            setStatus(text("Could not list presets · ", "无法读取参数存档列表 · ") + e.getMessage());
        }
    }

    private void toggleActions(String name) {
        selectedPreset = Objects.equals(selectedPreset, name) ? null : name;
        renameDraft = null;
        refreshPresets();
    }

    private UIElement presetActions(String name) {
        var actions = row().layout(l -> l.justifyContent(AlignContent.END));
        if (renameDraft == null) {
            return actions.addChildren(
                    button(text("Delete", "删除"), () -> confirmDelete(name)),
                    button(text("Rename", "重命名"), () -> {
                        renameDraft = name;
                        refreshPresets();
                    })
            );
        }
        var nameField = new TextField()
                .textFieldStyle(s -> s.placeholder(Component.literal(text("New preset name", "新存档名称"))));
        nameField.setText(renameDraft, false);
        nameField.setTextResponder(value -> renameDraft = value);
        nameField.layout(l -> l.flex(1).minWidth(0).height(17));
        return actions.addChildren(nameField, button(text("Rename", "重命名"), () -> rename(name)),
                button(text("Cancel", "取消"), () -> {
                    renameDraft = null;
                    refreshPresets();
                }));
    }

    private void loadPreset(String name) {
        String error = editor.loadPreset(name);
        if (error != null) {
            setStatus(error);
            return;
        }
        minecraft.setScreen(editor);
    }

    private void rename(String oldName) {
        String newName = renameDraft.strip();
        try {
            RecoilPlanFiles.renamePreset(projectName, oldName, newName);
            editor.onPresetRenamed(oldName, newName);
            selectedPreset = newName;
            renameDraft = null;
            setStatus(text("Preset renamed · ", "已重命名参数存档 · ") + newName);
            refreshPresets();
        } catch (IOException e) {
            setStatus(text("Could not rename preset · ", "无法重命名参数存档 · ") + e.getMessage());
        }
    }

    private void confirmDelete(String name) {
        minecraft.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) {
                try {
                    RecoilPlanFiles.deletePreset(projectName, name);
                    editor.onPresetDeleted(name);
                    selectedPreset = null;
                    renameDraft = null;
                    message = text("Preset deleted · ", "已删除参数存档 · ") + name;
                } catch (IOException e) {
                    message = text("Could not delete preset · ", "无法删除参数存档 · ") + e.getMessage();
                }
            }
            minecraft.setScreen(this);
        }, Component.literal(text("Delete parameter preset?", "删除参数存档？")),
                Component.literal(name), Component.literal(text("Delete", "删除")), CommonComponents.GUI_CANCEL));
    }

    private void setStatus(String message) {
        this.message = message;
        status.setText(Component.literal(message));
    }

    @Override
    public void onClose() {
        minecraft.setScreen(editor);
    }

    private static UIElement row() {
        return new UIElement().layout(l -> l.flexDirection(FlexDirection.ROW).gapAll(3));
    }

    private static Label label(String text) {
        Label label = new Label();
        label.setText(Component.literal(text));
        return label;
    }

    private static Button button(String text, Runnable action) {
        Button button = new Button().setText(Component.literal(text)).setOnClick(event -> action.run());
        button.layout(l -> l.height(17));
        return button;
    }

    /**
     * Prompt screen asking the user for a parameter preset name before creating and writing the JSON file.
     */
    @OnlyIn(Dist.CLIENT)
    static final class SavePrompt extends Screen {
        private final RecoilEditorScreen editor;
        private String draftName = "";
        private String message = "";
        private Label status;

        SavePrompt(RecoilEditorScreen editor) {
            super(Component.literal(text("Save Parameter Preset", "存档参数")));
            this.editor = editor;
        }

        @Override
        protected void init() {
            var root = new UIElement().layout(l -> l.widthPercent(100).heightPercent(100)
                    .paddingAll(7).gapAll(5));
            var card = new UIElement().layout(l -> l.widthPercent(60).maxWidth(260).minWidth(160).gapAll(5));
            card.addChild(label(getTitle().getString()));
            var prompt = label(text("Enter a name for the new parameter preset:", "请输入新参数存档的名称："));
            prompt.textStyle(s -> s.adaptiveWidth(false).adaptiveHeight(true).textWrap(TextWrap.WRAP));
            var nameField = new TextField()
                    .textFieldStyle(s -> s.placeholder(Component.literal(text("Preset name", "参数存档名称"))));
            nameField.setText(draftName, false);
            nameField.setTextResponder(value -> draftName = value);
            nameField.layout(l -> l.widthPercent(100).height(17));

            var buttons = row().layout(l -> l.justifyContent(AlignContent.END)).addChildren(
                    button(text("Confirm", "确认"), this::confirm),
                    button(text("Cancel", "取消"), this::onClose)
            );
            status = label(message);
            status.textStyle(s -> s.adaptiveWidth(false).adaptiveHeight(true).textWrap(TextWrap.WRAP));
            card.addChildren(prompt, nameField, buttons, status);

            var center = new UIElement().layout(l -> l.flex(1).widthPercent(100)
                    .justifyContent(AlignContent.CENTER).alignItems(dev.vfyjxf.taffy.style.AlignItems.CENTER));
            center.addChild(card);
            root.addChild(center);

            var ui = new ModularUI(UI.of(root));
            ui.setScreenAndInit(this);
            addRenderableWidget(ui.getWidget());
        }

        private void confirm() {
            String name = draftName.strip();
            String error = editor.createPreset(name);
            if (error != null) {
                message = error;
                status.setText(Component.literal(error).withColor(0xFFAAAA));
                return;
            }
            minecraft.setScreen(editor);
        }

        @Override
        public void onClose() {
            minecraft.setScreen(editor);
        }
    }
}
