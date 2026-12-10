// 作者：mryt233
package cn.blockforge.orient.framework.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** 单行文字的等比缩放绘制；颜色和坐标由调用方给定。 */
public final class TextFit {
    private TextFit() {}

    /**
     * 不放大短字；0 表示无缩小下限，超过 1 的下限按 1。
     * 没有可用宽度时返回 0（跳过绘制）；下限可使长字超出目标宽度，不做裁剪。
     * @throws IllegalArgumentException 如果 minScale 为负值或非有限值
     */
    public static float scaleFor(int textWidth, int maxWidth, float minScale) {
        if (!Float.isFinite(minScale) || minScale < 0) {
            throw new IllegalArgumentException("minScale must be finite and non-negative");
        }
        if (maxWidth <= 0) return 0F;
        if (textWidth <= maxWidth) return 1F;
        return Math.max(maxWidth / (float) textWidth, Math.min(1F, minScale));
    }

    /** 以 centerX 居中，保持顶部 y；沿用原版居中文字的阴影。 */
    public static void fittedText(GuiGraphics graphics, Font font, Component text, int centerX, int y,
                                  int maxWidth, int color, float minScale) {
        draw(graphics, font, text, centerX, y, maxWidth, color, minScale, true);
    }

    /** 从 x 左对齐，保持顶部 y；沿用原版文字阴影。 */
    public static void fittedTextLeft(GuiGraphics graphics, Font font, Component text, int x, int y,
                                      int maxWidth, int color, float minScale) {
        draw(graphics, font, text, x, y, maxWidth, color, minScale, false);
    }

    private static void draw(GuiGraphics graphics, Font font, Component text, int x, int y,
                             int maxWidth, int color, float minScale, boolean centered) {
        float scale = scaleFor(maxWidth > 0 ? font.width(text) : 0, maxWidth, minScale);
        if (scale == 0F) return;
        if (scale == 1F) {
            drawLine(graphics, font, text, x, y, color, centered);
            return;
        }
        var pose = graphics.pose();
        pose.pushPose();
        try {
            pose.translate((double) x, y, 0);
            pose.scale(scale, scale, 1F);
            drawLine(graphics, font, text, 0, 0, color, centered);
        } finally {
            pose.popPose();
        }
    }

    private static void drawLine(GuiGraphics graphics, Font font, Component text, int x, int y, int color,
                                 boolean centered) {
        if (centered) graphics.drawCenteredString(font, text, x, y, color);
        else graphics.drawString(font, text, x, y, color, true);
    }
}
