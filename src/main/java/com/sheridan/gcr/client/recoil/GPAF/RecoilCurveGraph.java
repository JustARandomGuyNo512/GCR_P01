package com.sheridan.gcr.client.recoil.GPAF;

import com.lowdragmc.lowdraglib2.gui.ui.UIElement;
import com.lowdragmc.lowdraglib2.gui.ui.rendering.GUIContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.util.BitSet;
import java.util.Locale;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.*;

@OnlyIn(Dist.CLIENT)
final class RecoilCurveGraph extends UIElement {
    private static final int LEFT = 33;
    private static final int BOTTOM = 13;
    private static final int PADDING = 6;
    private static final int DASH_LENGTH = 5;
    private static final int DASH_PERIOD = DASH_LENGTH + 3;
    private static final Axis[] AXES = Axis.values();

    private final RecoilEditorScreen editor;
    private double minTime;
    private double timeSpan;
    private double minValue;
    private double valueSpan;

    record NodeHit(Axis axis, int index) {}

    record SelectionBox(double startX, double startY, double endX, double endY, boolean allAxes) {
        double left() { return Math.min(startX, endX); }
        double right() { return Math.max(startX, endX); }
        double top() { return Math.min(startY, endY); }
        double bottom() { return Math.max(startY, endY); }

        boolean isDrag() {
            return Math.abs(endX - startX) >= 3 || Math.abs(endY - startY) >= 3;
        }
    }

    RecoilCurveGraph(RecoilEditorScreen editor) {
        this.editor = editor;
        fit();
    }

    void fit() {
        if (!editor.hasCurve()) {
            return;
        }
        float min = 0f;
        float max = 0f;
        double endTime = .001;
        double minSpan = .05;
        for (Axis axis : AXES) {
            if (!editor.isAxisVisible(axis)) {
                continue;
            }
            if (axis.target() == Target.ROTATION) {
                minSpan = 1;
            }
            var nodes = editor.axisNodes(axis);
            endTime = Math.max(endTime, nodes.getLast().time());
            for (Node node : nodes) {
                min = Math.min(min, node.value());
                max = Math.max(max, node.value());
            }
        }
        timeSpan = endTime * 1.14;
        minTime = -timeSpan * .04;
        valueSpan = Math.max(minSpan, (max - min) * 1.4);
        minValue = (max + min - valueSpan) / 2;
    }

    static int axisColor(Axis axis) {
        return switch (axis) {
            case TX -> 0xffef9d87;
            case TY -> 0xff9fead0;
            case TZ -> 0xff90bafa;
            case RX -> 0xfff7d77d;
            case RY -> 0xffcbb2fa;
            case RZ -> 0xfff4a3cf;
        };
    }

    NodeHit nodeAt(double x, double y) {
        double distance = 36d;
        NodeHit hit = null;
        for (Axis axis : AXES) {
            if (!editor.isAxisVisible(axis)) {
                continue;
            }
            var nodes = editor.axisNodes(axis);
            for (int i = 0; i < nodes.size(); i++) {
                Node node = nodes.get(i);
                double dx = px(node.time()) - x;
                double dy = py(node.value()) - y;
                double squared = dx * dx + dy * dy;
                if (squared < distance || (squared == distance && (hit == null || axis == editor.axis()))) {
                    distance = squared;
                    hit = new NodeHit(axis, i);
                }
            }
        }
        return hit;
    }

    BitSet nodesIn(Axis axis, SelectionBox box) {
        var hits = new BitSet();
        var nodes = editor.axisNodes(axis);
        for (int i = 0; i < nodes.size(); i++) {
            Node node = nodes.get(i);
            int x = Math.round(px(node.time()));
            int y = Math.round(py(node.value()));
            if (overPlot(x, y) && x >= box.left() && x <= box.right() && y >= box.top() && y <= box.bottom()) {
                hits.set(i);
            }
        }
        return hits;
    }

    boolean overPlot(double x, double y) {
        return editor.hasCurve() && x >= left() && x <= left() + plotWidth()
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
        if (!editor.hasCurve() || width < 20 || height < 17) {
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
        graphics.enableScissor(left, top, left + width + 1, bottom + 1);
        try {
            int zero = Math.round(py(0d));
            if (zero >= top && zero <= bottom) {
                graphics.hLine(left, left + width, zero, 0xff677f91);
            }
            boolean showRotation = editor.isAxisVisible(Axis.RX) || editor.isAxisVisible(Axis.RY)
                    || editor.isAxisVisible(Axis.RZ);
            Axis activeAxis = editor.axis();
            for (Axis axis : AXES) {
                if (editor.isAxisVisible(axis) && axis != activeAxis) {
                    drawAxis(graphics, axis, showRotation && axis.target() == Target.TRANSLATION, 1f);
                }
            }
            if (editor.isAxisVisible(activeAxis)) {
                drawAxis(graphics, activeAxis, showRotation && activeAxis.target() == Target.TRANSLATION, 1.5f);
            }
            SelectionBox box = editor.selectionBox();
            if (box != null && box.isDrag()) {
                int x0 = (int) Math.floor(box.left());
                int y0 = (int) Math.floor(box.top());
                int x1 = (int) Math.floor(box.right());
                int y1 = (int) Math.floor(box.bottom());
                graphics.fill(x0, y0, x1 + 1, y1 + 1, 0x335aa7ff);
                graphics.renderOutline(x0, y0, x1 - x0 + 1, y1 - y0 + 1, 0xff79b8ff);
            }
        } finally {
            graphics.disableScissor();
        }
    }

    private void drawAxis(GuiGraphics graphics, Axis axis, boolean dashed, float width) {
        int color = axisColor(axis);
        var nodes = editor.axisNodes(axis);
        Interpolation interpolation = editor.axisInterpolation(axis);
        int start = Math.max(left(), Math.round(px(nodes.getFirst().time())));
        int end = Math.min(left() + plotWidth(), Math.round(px(nodes.getLast().time())));
        float previous = py(RecoilPlan.sample(nodes, interpolation, timeAt(start)));
        int step = Math.max(1, plotWidth() / 150);
        double dashPhase = 0;
        for (int x = start; x < end; x += step) {
            int nextX = Math.min(x + step, end);
            float next = py(RecoilPlan.sample(nodes, interpolation, timeAt(nextX)));
            if (dashed) {
                dashPhase = dashedLine(graphics, x, previous, nextX, next, color, width, dashPhase);
            } else {
                line(graphics, x, previous, nextX, next, color, width);
            }
            previous = next;
        }
        for (int i = 0; i < nodes.size(); i++) {
            Node node = nodes.get(i);
            int x = Math.round(px(node.time()));
            int y = Math.round(py(node.value()));
            boolean selected = editor.isNodeSelected(axis, i);
            graphics.fill(x - 3, y - 3, x + 4, y + 4, 0xff0c151e);
            graphics.fill(x - 2, y - 2, x + 3, y + 3, selected ? 0xfff6fafb : color);
        }
    }

    private double dashedLine(GuiGraphics graphics, float x0, float y0, float x1, float y1, int color, float width,
                              double phase) {
        double dx = x1 - x0;
        double dy = y1 - y0;
        double length = Math.hypot(dx, dy);
        int top = top();
        int bottom = top + plotHeight();
        // Clip before drawing so zoomed-in segments only generate dashes inside the plot.
        if (Math.max(y0, y1) >= top && Math.min(y0, y1) <= bottom) {
            double first = 0;
            double last = length;
            if (dy != 0) {
                double atTop = (top - y0) / dy * length;
                double atBottom = (bottom - y0) / dy * length;
                first = Math.max(0, Math.min(atTop, atBottom));
                last = Math.min(length, Math.max(atTop, atBottom));
            }
            for (double dash = first - (phase + first) % DASH_PERIOD; dash < last; dash += DASH_PERIOD) {
                double from = Math.max(first, dash) / length;
                double to = Math.min(last, dash + DASH_LENGTH) / length;
                if (from < to) {
                    line(graphics, (float) (x0 + dx * from), (float) (y0 + dy * from),
                            (float) (x0 + dx * to), (float) (y0 + dy * to), color, width);
                }
            }
        }
        return (phase + length) % DASH_PERIOD;
    }

    private static void line(GuiGraphics graphics, float x0, float y0, float x1, float y1, int color, float width) {
        var pose = graphics.pose();
        pose.pushPose();
        try {
            pose.translate(x0, y0, 0);
            pose.mulPose(com.mojang.math.Axis.ZP.rotation((float) Math.atan2(y1 - y0, x1 - x0)));
            pose.translate(0f, (1f - width) * .5f, 0f);
            pose.scale(1f, width, 1f);
            graphics.fill(0, 0, Math.max(1, (int) Math.ceil(Math.hypot(x1 - x0, y1 - y0))), 1, color);
        } finally {
            pose.popPose();
        }
    }
}
