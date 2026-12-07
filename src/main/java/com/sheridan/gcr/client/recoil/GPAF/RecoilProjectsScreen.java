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
import java.util.List;
import java.util.Objects;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilText.text;

@OnlyIn(Dist.CLIENT)
final class RecoilProjectsScreen extends Screen {
    private final Screen parent;
    private String draftName = "";
    private String selectedProject;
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
        renameDraft = null;
        refreshProjects();
    }

    private UIElement projectActions(String name) {
        var actions = row().layout(l -> l.justifyContent(AlignContent.END));
        if (renameDraft == null) {
            return actions.addChildren(button(text("Delete", "删除"), () -> confirmDelete(name)),
                    button(text("Rename", "重命名"), () -> {
                        renameDraft = name;
                        refreshProjects();
                    }),
                    button(text("Backup", "备份"), () -> backup(name)));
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
            var project = importLegacy ? RecoilPlanFiles.loadLegacyProject() : new RecoilPlanFiles.Project(
                    RecoilPlan.compile(new RecoilDefinition(RecoilDefinition.VERSION, List.of(), List.of())),
                    ProjectVariables.EMPTY);
            RecoilPlanFiles.create(name, project);
            draftName = "";
            edit(name, project);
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

    private void edit(String name, RecoilPlanFiles.Project project) {
        message = "";
        minecraft.setScreen(new RecoilEditorScreen(this, name, project));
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
        status.setText(Component.literal(message));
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
}
