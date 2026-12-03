package com.sheridan.gcr.client.recoil.GPAF;

import com.lowdragmc.lowdraglib2.gui.ui.UIElement;
import com.lowdragmc.lowdraglib2.gui.ui.rendering.GUIContext;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.util.Locale;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.*;

@OnlyIn(Dist.CLIENT)
final class RecoilCurveGraph extends UIElement {
    private static final int LEFT = 33;
    private static final int BOTTOM = 13;
    private static final int PADDING = 6;
    private static final int[] AXIS_COLORS = {0xffef9d87, 0xff9fead0, 0xff90bafa};

    private final RecoilEditorScreen editor;
    private double minTime;
    private double timeSpan;
    private double minValue;
    private double valueSpan;

    RecoilCurveGraph(RecoilEditorScreen editor) {
        this.editor = editor;
        fit();
    }

    void fit() {
        Curve c = editor.curve();
        if (c == null) {
            return;
        }
        int axis = editor.axis();
        float min = 0f;
        float max = 0f;
        for (Node node : c.nodes()) {
            min = Math.min(min, node.value().component(axis));
            max = Math.max(max, node.value().component(axis));
        }
        timeSpan = c.nodes().getLast().time() * 1.14;
        minTime = -timeSpan * .04;
        valueSpan = Math.max(c.target() == Target.TRANSLATION ? .05 : 1, (max - min) * 1.4);
        minValue = (max + min - valueSpan) / 2;
    }

    int nodeAt(double x, double y) {
        float distance = 36f;
        int index = -1;
        var nodes = editor.curve().nodes();
        for (int i = 0; i < nodes.size(); i++) {
            Node node = nodes.get(i);
            double dx = px(node.time()) - x;
            double dy = py(node.value().component(editor.axis())) - y;
            double squared = dx * dx + dy * dy;
            if (squared <= distance) {
                distance = (float) squared;
                index = i;
            }
        }
        return index;
    }

    boolean overPlot(double x, double y) {
        return editor.curve() != null && x >= left() && x <= left() + plotWidth()
                && y >= top() && y <= top() + plotHeight();
    }

    float timeAt(double x) {
        return (float) (minTime + (x - left()) / plotWidth() * timeSpan);
    }

    float valueAt(double y) {
        return (float) (minValue + (1d - (y - top()) / plotHeight()) * valueSpan);
    }

    void pan(double x, double y) {
        minTime = Math.clamp(minTime - x / plotWidth() * timeSpan, -RecoilPlan.MAX_TIME, RecoilPlan.MAX_TIME);
        minValue = Math.clamp(minValue + y / plotHeight() * valueSpan, -720d, 720d);
    }

    void zoom(double x, double y, double scroll) {
        double fx = (x - left()) / plotWidth();
        double fy = 1d - (y - top()) / plotHeight();
        double time = minTime + fx * timeSpan;
        double value = minValue + fy * valueSpan;
        double factor = Math.pow(1.25d, -scroll);
        timeSpan = Math.clamp(timeSpan * factor, .001d, 10d);
        valueSpan = Math.clamp(valueSpan * factor, .001d, 800d);
        minTime = Math.clamp(time - fx * timeSpan, -RecoilPlan.MAX_TIME, RecoilPlan.MAX_TIME);
        minValue = Math.clamp(value - fy * valueSpan, -720d, 720d);
    }

    private int left() { return Math.round(getPositionX()) + LEFT; }
    private int top() { return Math.round(getPositionY()) + PADDING; }
    private int plotWidth() { return Math.max(1, Math.round(getSizeWidth()) - LEFT - PADDING); }
    private int plotHeight() { return Math.max(1, Math.round(getSizeHeight()) - BOTTOM - PADDING); }
    private float px(double time) { return (float) (left() + (time - minTime) / timeSpan * plotWidth()); }
    private float py(double value) { return (float) (top() + (1d - (value - minValue) / valueSpan) * plotHeight()); }

    @Override
    public void drawBackgroundAdditional(GUIContext context) {
        var graphics = context.graphics;
        var font = Minecraft.getInstance().font;
        int left = left();
        int top = top();
        int width = plotWidth();
        int height = plotHeight();
        int bottom = top + height;
        graphics.fill(left - LEFT, top - PADDING, left + width + PADDING, bottom + BOTTOM, 0xff14222d);
        Curve curve = editor.curve();
        if (curve == null || width < 20 || height < 17) {
            return;
        }

        for (int i = 0; i <= 4; i++) {
            int x = left + i * width / 4;
            int y = top + i * height / 4;
            graphics.hLine(left, left + width, y, 0xff344757);
            graphics.vLine(x, top, bottom, 0xff344757);
            if (height >= 64 || i % 2 == 0) {
                String label = String.format(Locale.ROOT, "%.3g", valueAt(y));
                graphics.drawString(font, label, left - Math.min(LEFT - 2, font.width(label) + 3),
                        Math.clamp(y - font.lineHeight / 2, top, bottom - font.lineHeight), 0xffa3b7c6, false);
            }
            if (i < 4 && (width >= 160 || i % 2 == 0)) {
                String label = String.format(Locale.ROOT, "%.0f", timeAt(x) * 1000);
                graphics.drawString(font, label, x + 1, bottom + 2, 0xffa3b7c6, false);
            }
        }
        graphics.drawString(font, "ms", left + width - font.width("ms"), bottom + 2, 0xffa3b7c6, false);
        int axis = editor.axis();
        int color = AXIS_COLORS[axis];
        graphics.enableScissor(left, top, left + width + 1, bottom + 1);
        try {
            int zero = Math.round(py(0d));
            if (zero >= top && zero <= bottom) {
                graphics.hLine(left, left + width, zero, 0xff677f91);
            }
            float previous = py(RecoilPlan.sample(curve, timeAt(left), axis));
            int step = Math.max(1, width / 150);
            for (int x = left; x < left + width; x += step) {
                int nextX = Math.min(x + step, left + width);
                float next = py(RecoilPlan.sample(curve, timeAt(nextX), axis));
                line(graphics, x, previous, nextX, next, color);
                previous = next;
            }
            for (int i = 0; i < curve.nodes().size(); i++) {
                Node node = curve.nodes().get(i);
                int x = Math.round(px(node.time()));
                int y = Math.round(py(node.value().component(axis)));
                graphics.fill(x - 3, y - 3, x + 4, y + 4, 0xff0c151e);
                graphics.fill(x - 2, y - 2, x + 3, y + 3, i == editor.nodeIndex() ? 0xfff6fafb : color);
            }
        } finally {
            graphics.disableScissor();
        }
    }

    private static void line(GuiGraphics graphics, float x0, float y0, float x1, float y1, int color) {
        var pose = graphics.pose();
        pose.pushPose();
        try {
            pose.translate(x0, y0, 0);
            pose.mulPose(Axis.ZP.rotation((float) Math.atan2(y1 - y0, x1 - x0)));
            graphics.fill(0, 0, Math.max(1, (int) Math.ceil(Math.hypot(x1 - x0, y1 - y0))), 1, color);
        } finally {
            pose.popPose();
        }
    }
}
