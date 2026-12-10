// 作者：mryt233
package cn.blockforge.orient.framework.client;

/** 无状态的界面数学；不依赖游戏类型。 */
public final class UiMath {
    private UiMath() {}

    /** 左、上边界计入，右、下边界不计入；非正尺寸不命中。 */
    public static boolean hit(double mx, double my, int x, int y, int w, int h) {
        return w > 0 && h > 0 && mx >= x && mx < (double) x + w && my >= y && my < (double) y + h;
    }

    /** 只乘 RGB 分量，保留原 alpha；分量夹到 [0, 255] 后截去小数。 */
    public static int shade(int color, double factor) {
        return (color & 0xFF000000) | (multiply(color, 16, factor) << 16)
            | (multiply(color, 8, factor) << 8) | multiply(color, 0, factor);
    }

    /** 只乘 alpha 分量，保留原 RGB；分量夹到 [0, 255] 后截去小数。 */
    public static int alpha(int color, double factor) {
        return (multiply(color, 24, factor) << 24) | (color & 0x00FFFFFF);
    }

    /**
     * 将 t 夹到 [0, 1]，逐个插值并四舍五入全部四个非预乘 ARGB 分量。
     * 两端返回原色，不强制 alpha 为不透明，也不是旧的 RGB 截断混色。
     * @throws IllegalArgumentException 如果 t 为 NaN
     */
    public static int mixClamped(int a, int b, double t) {
        if (Double.isNaN(t)) throw new IllegalArgumentException("mix ratio is NaN");
        if (t <= 0) return a;
        if (t >= 1) return b;
        return (mix(a, b, 24, t) << 24) | (mix(a, b, 16, t) << 16)
            | (mix(a, b, 8, t) << 8) | mix(a, b, 0, t);
    }

    private static int channel(int color, int shift) {
        return (color >>> shift) & 0xFF;
    }

    private static int multiply(int color, int shift, double factor) {
        return (int) Math.clamp(channel(color, shift) * factor, 0.0, 255.0);
    }

    private static int mix(int a, int b, int shift, double t) {
        int start = channel(a, shift);
        return (int) Math.round(start + (channel(b, shift) - start) * t);
    }

    /** 取相对向下取整的小数部分，负数相位也从 0 向 1 前进。 */
    public static double frac(double x) {
        return x - Math.floor(x);
    }

    /** 缓动参数约定为 [0, 1]，不替调用方截取时间。 */
    public static double easeOutCubic(double x) {
        double rest = 1 - x;
        return 1 - rest * rest * rest;
    }

    public static double easeOutQuad(double x) {
        double rest = 1 - x;
        return 1 - rest * rest;
    }

    public static double easeInOutSine(double x) {
        return (1 - Math.cos(Math.PI * x)) / 2;
    }

    /** 在动画末段可短暂超过 1，以保留回弹。 */
    public static double easeOutBack(double x) {
        double rest = x - 1;
        double overshoot = 1.70158;
        return 1 + rest * rest * ((overshoot + 1) * rest + overshoot);
    }

    /** 32 位整数溢出与无符号右移，输出 [0, 1) 内的精确二进制分数。 */
    public static double hash(int a, int b) {
        int h = a * 374761393 + b * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return Integer.toUnsignedLong(h) * 0x1.0p-32;
    }
}
