package com.sheridan.gcr.client.recoil.GPAF;

import com.google.gson.JsonObject;
import com.lowdragmc.lowdraglib2.gui.ui.ModularUI;
import com.lowdragmc.lowdraglib2.gui.ui.UI;
import com.lowdragmc.lowdraglib2.gui.ui.UIElement;
import com.lowdragmc.lowdraglib2.gui.ui.data.TextWrap;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Button;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Label;
import com.lowdragmc.lowdraglib2.gui.ui.elements.ScrollerView;
import com.lowdragmc.lowdraglib2.gui.ui.elements.TextField;
import com.sheridan.gcr.client.recoil.GPAF.export.JavaProjectExporter;
import com.sheridan.gcr.client.recoil.GPAF.variables.VariableDefinition;
import com.sheridan.gcr.client.recoil.GPAF.variables.impl.DataVariableProvider;
import com.sheridan.gcr.client.recoil.GPAF.variables.impl.ParamVariableProvider;
import dev.vfyjxf.taffy.style.AlignContent;
import dev.vfyjxf.taffy.style.AlignItems;
import dev.vfyjxf.taffy.style.FlexDirection;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilText.text;

@OnlyIn(Dist.CLIENT)
final class RecoilProjectsScreen extends Screen {
    private final Screen parent;
    private String draftName = "";
    private String selectedProject;
    private boolean selectedFinalized;
    private String renameDraft;
    private String message = "";
    private Label status;
    private UIElement rows;

    RecoilProjectsScreen(Screen parent) {
        super(Component.literal(text("GPAF Projects", "GPAF 工程")));
        this.parent = parent;
    }

    @Override
    protected void init() {
        var root = new UIElement().layout(l -> l.widthPercent(100).heightPercent(100)
                .paddingAll(7).gapAll(5));
        var title = label(getTitle().getString());
        title.layout(l -> l.flex(1));
        var header = row().addChildren(title, button(text("Close", "关闭"), this::onClose));

        var nameField = new TextField()
                .textFieldStyle(s -> s.placeholder(Component.literal(text("Project name", "工程名称"))));
        nameField.setText(draftName, false);
        nameField.setTextResponder(value -> draftName = value);
        nameField.layout(l -> l.flex(1).minWidth(0).height(17));
        var actions = row().addChildren(nameField, button(text("New project", "新建工程"), () -> create(false)));
        if (RecoilPlanFiles.hasLegacyPlan()) {
            actions.addChild(button(text("Import old config", "导入旧配置"), () -> create(true)));
        }

        rows = new UIElement().layout(l -> l.widthPercent(100).gapAll(3));
        var projects = new ScrollerView().addScrollViewChild(rows);
        projects.layout(l -> l.flex(1).minHeight(0).widthPercent(100));
        status = label(message);
        status.textStyle(s -> s.adaptiveWidth(false).adaptiveHeight(true).textWrap(TextWrap.WRAP));
        root.addChildren(header, actions, projects, status);
        refreshProjects();

        var ui = new ModularUI(UI.of(root));
        ui.setScreenAndInit(this);
        addRenderableWidget(ui.getWidget());
    }

    private void refreshProjects() {
        rows.clearAllChildren();
        try {
            var names = RecoilPlanFiles.listProjects();
            if (names.isEmpty()) {
                rows.addChild(label(text("No projects", "暂无工程")));
            }
            for (String name : names) {
                var open = button(name, () -> open(name))
                        .textStyle(s -> s.adaptiveWidth(false).textWrap(TextWrap.HOVER_ROLL));
                open.style(s -> s.tooltips(Component.literal(name)));
                open.layout(l -> l.flex(1).minWidth(0));
                rows.addChild(row().addChildren(open, button(text("Edit", "编辑"), () -> toggleActions(name))));
                if (name.equals(selectedProject)) {
                    rows.addChild(projectActions(name));
                }
            }
        } catch (IOException e) {
            setStatus(text("Could not list projects · ", "无法读取工程列表 · ") + e.getMessage());
        }
    }

    private void toggleActions(String name) {
        selectedProject = Objects.equals(selectedProject, name) ? null : name;
        selectedFinalized = selectedProject != null && RecoilPlanFiles.isFinalized(selectedProject);
        renameDraft = null;
        refreshProjects();
    }

    private UIElement projectActions(String name) {
        var actions = row().layout(l -> l.justifyContent(AlignContent.END));
        if (renameDraft == null) {
            actions.addChildren(button(text("Delete", "删除"), () -> confirmDelete(name)),
                    button(text("Rename", "重命名"), () -> {
                        renameDraft = name;
                        refreshProjects();
                    }),
                    button(text("Backup", "备份"), () -> backup(name)));
            if (selectedFinalized) {
                actions.addChild(button(text("Export Java Project", "导出为java工程"), () -> openExportPrompt(name)));
            }
            return actions;
        }
        var nameField = new TextField()
                .textFieldStyle(s -> s.placeholder(Component.literal(text("New project name", "新工程名称"))));
        nameField.setText(renameDraft, false);
        nameField.setTextResponder(value -> renameDraft = value);
        nameField.layout(l -> l.flex(1).minWidth(0).height(17));
        return actions.addChildren(nameField, button(text("Rename", "重命名"), () -> rename(name)),
                button(text("Cancel", "取消"), () -> {
                    renameDraft = null;
                    refreshProjects();
                }));
    }

    private void rename(String name) {
        String newName = renameDraft.strip();
        try {
            RecoilPlanFiles.rename(name, newName);
            selectedProject = newName;
            renameDraft = null;
            setStatus(text("Project renamed · ", "已重命名工程 · ") + newName);
            refreshProjects();
        } catch (IOException e) {
            setStatus(text("Could not rename project · ", "无法重命名工程 · ") + e.getMessage());
        }
    }

    private void backup(String name) {
        try {
            String backupName = RecoilPlanFiles.backup(name);
            setStatus(text("Backup created · ", "已创建备份 · ") + backupName);
            refreshProjects();
        } catch (IOException e) {
            setStatus(text("Could not back up project · ", "无法备份工程 · ") + e.getMessage());
        }
    }

    private void create(boolean importLegacy) {
        String name = draftName.strip();
        try {
            RecoilPlan plan;
            if (importLegacy) {
                plan = RecoilPlanFiles.loadLegacyProject();
            } else {
                RecoilVariableProviders.resetProjectPools();
                plan = RecoilPlan.compile(new RecoilDefinition(RecoilDefinition.VERSION, List.of(), List.of()));
            }
            RecoilPlanFiles.create(name, plan);
            draftName = "";
            edit(name, plan);
        } catch (IOException e) {
            setStatus(text("Could not create project · ", "无法新建工程 · ") + e.getMessage());
        }
    }

    private void open(String name) {
        try {
            edit(name, RecoilPlanFiles.load(name));
        } catch (IOException e) {
            setStatus(text("Could not open project · ", "无法打开工程 · ") + name + " · " + e.getMessage());
        }
    }

    private void edit(String name, RecoilPlan plan) {
        message = "";
        minecraft.setScreen(new RecoilEditorScreen(this, name, plan));
    }

    private void confirmDelete(String name) {
        minecraft.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) {
                try {
                    RecoilPlanFiles.delete(name);
                    selectedProject = null;
                    renameDraft = null;
                    message = text("Project deleted · ", "已删除工程 · ") + name;
                } catch (IOException e) {
                    message = text("Could not delete project · ", "无法删除工程 · ") + e.getMessage();
                }
            }
            minecraft.setScreen(this);
        }, Component.literal(text("Delete project?", "删除工程？")),
                Component.literal(name), Component.literal(text("Delete", "删除")), CommonComponents.GUI_CANCEL));
    }

    private void setStatus(String message) {
        this.message = message;
        if (status != null) {
            status.setText(Component.literal(message));
        }
    }

    private void openExportPrompt(String projectName) {
        minecraft.setScreen(new ExportPrompt(this, projectName));
    }

    private static List<JavaProjectExporter.PresetSource> collectPresetSources(
            String projectName, RecoilPlan basePlan) throws IOException {
        var sources = new ArrayList<JavaProjectExporter.PresetSource>();
        List<String> presetNames = RecoilPlanFiles.listPresets(projectName);
        if (presetNames.isEmpty()) {
            sources.add(toPresetSource("default", basePlan));
            return sources;
        }
        RecoilDefinition baseDef = basePlan.definition();
        JsonObject basePool = RecoilPlanFiles.captureVariablePool();
        try {
            for (String presetName : presetNames) {
                RecoilPlanFiles.loadVariablePool(basePool);
                RecoilParamPreset preset = RecoilPlanFiles.loadPreset(projectName, presetName);
                RecoilPlan applied = preset.applyTo(baseDef, presetName);
                sources.add(toPresetSource(presetName, applied));
            }
        } finally {
            // Restore base project variables into singleton pools after iterating presets.
            RecoilPlanFiles.loadVariablePool(basePool);
        }
        return sources;
    }

    private static JavaProjectExporter.PresetSource toPresetSource(String name, RecoilPlan plan) {
        var params = new LinkedHashMap<String, Double>();
        for (ParamVariableProvider.Entry entry : ParamVariableProvider.INSTANCE.entries()) {
            VariableDefinition def = entry.definition();
            params.put(def.name(), def.defaultValue());
        }
        return new JavaProjectExporter.PresetSource(name, plan, params, DataVariableProvider.INSTANCE.toMap());
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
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

    @OnlyIn(Dist.CLIENT)
    private static final class ExportPrompt extends Screen {
        private final RecoilProjectsScreen parent;
        private final String projectName;
        private String prefixDraft = "";
        private String packageDraft = JavaProjectExporter.DEFAULT_PACKAGE;
        private String message = "";
        private Label preview;
        private Label status;

        ExportPrompt(RecoilProjectsScreen parent, String projectName) {
            super(Component.literal(text("Export Java Project", "导出为 Java 工程")));
            this.parent = parent;
            this.projectName = projectName;
        }

        @Override
        protected void init() {
            var root = new UIElement().layout(l -> l.widthPercent(100).heightPercent(100)
                    .paddingAll(7).gapAll(5));
            var card = new UIElement().layout(l -> l.widthPercent(68).maxWidth(320).minWidth(200).gapAll(5));
            card.addChild(label(getTitle().getString() + " · " + projectName));

            var prefixLabel = label(text("Class name prefix:", "类命名前缀："));
            var prefixField = new TextField()
                    .textFieldStyle(s -> s.placeholder(Component.literal(text("e.g. AssaultRifle", "例如 AssaultRifle"))));
            prefixField.setText(prefixDraft, false);
            prefixField.setTextResponder(value -> {
                prefixDraft = value;
                updatePreview();
            });
            prefixField.layout(l -> l.widthPercent(100).height(17));

            var packageLabel = label(text("Package name:", "包名（package）："));
            var packageField = new TextField()
                    .textFieldStyle(s -> s.placeholder(Component.literal(JavaProjectExporter.DEFAULT_PACKAGE)));
            packageField.setText(packageDraft, false);
            packageField.setTextResponder(value -> packageDraft = value);
            packageField.layout(l -> l.widthPercent(100).height(17));

            preview = label("");
            preview.textStyle(s -> s.adaptiveWidth(false).adaptiveHeight(true).textWrap(TextWrap.WRAP));
            updatePreview();

            var buttons = row().layout(l -> l.justifyContent(AlignContent.END)).addChildren(
                    button(text("Confirm", "确认导出"), this::confirm),
                    button(text("Cancel", "取消"), this::onClose)
            );
            status = label(message);
            status.textStyle(s -> s.adaptiveWidth(false).adaptiveHeight(true).textWrap(TextWrap.WRAP));

            card.addChildren(prefixLabel, prefixField, packageLabel, packageField, preview, buttons, status);
            var center = new UIElement().layout(l -> l.flex(1).widthPercent(100)
                    .justifyContent(AlignContent.CENTER).alignItems(AlignItems.CENTER));
            center.addChild(card);
            root.addChild(center);

            var ui = new ModularUI(UI.of(root));
            ui.setScreenAndInit(this);
            addRenderableWidget(ui.getWidget());
        }

        private void updatePreview() {
            if (preview == null) {
                return;
            }
            String p = prefixDraft.isBlank() ? "<prefix>" : prefixDraft.strip();
            preview.setText(Component.literal(
                    text("Output: run/gpaf_export/", "导出目录：run/gpaf_export/") + projectName + "\n"
                            + p + "RecoilUpdater.java, " + p + "RecoilCameraHandler.java, " + p + "RecoilInstaller.java")
                    .withColor(0xAAAAAA));
        }

        private void confirm() {
            String prefix = prefixDraft.strip();
            String pkg = packageDraft.strip();
            String prefixError = JavaProjectExporter.validatePrefix(prefix);
            if (prefixError != null) {
                showError(text("Invalid prefix · ", "类命名前缀无效 · ") + prefixError);
                return;
            }
            String packageError = JavaProjectExporter.validatePackage(pkg);
            if (packageError != null) {
                showError(text("Invalid package · ", "包名无效 · ") + packageError);
                return;
            }
            try {
                RecoilPlan plan = RecoilPlanFiles.load(projectName);
                if (!plan.definition().finalized()) {
                    showError(text("Project must be finalized before export", "工程必须先定稿才能导出"));
                    return;
                }
                List<JavaProjectExporter.PresetSource> presets = collectPresetSources(projectName, plan);
                Path outDir = RecoilPlanFiles.exportDirectory(projectName);
                JavaProjectExporter.ExportResult result = JavaProjectExporter.export(
                        new JavaProjectExporter.ExportRequest(projectName, prefix, pkg, plan, presets, outDir));
                parent.message = text("Exported Java project to ", "已导出 Java 工程至 ")
                        + result.outputDirectory()
                        + text(" (" + result.presetFiles().size() + " preset(s))",
                        "（含 " + result.presetFiles().size() + " 个参数存档）");
                minecraft.setScreen(parent);
            } catch (IOException | RuntimeException e) {
                showError(text("Export failed · ", "导出失败 · ") + RecoilText.diagnostic(e));
            }
        }

        private void showError(String error) {
            message = error;
            if (status != null) {
                status.setText(Component.literal(error).withColor(0xFFAAAA));
            }
        }

        @Override
        public void onClose() {
            minecraft.setScreen(parent);
        }
    }
}
