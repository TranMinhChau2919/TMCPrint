package vn.inhaimat;

/** Tính vị trí trang trên giấy. Phép biến đổi {a,b,c,d,e,f}: x' = ax+cy+e, y' = bx+dy+f. */
final class Placer {
    static final double GUTTER_PT = 28.8; // khoảng 10 mm
    static final double NUMBER_STRIP = 0.028;

    private Placer() {}

    /** Làm phép first trước rồi đến then. */
    static double[] mul(double[] then, double[] first) {
        return new double[] {
                then[0] * first[0] + then[2] * first[1], then[1] * first[0] + then[3] * first[1],
                then[0] * first[2] + then[2] * first[3], then[1] * first[2] + then[3] * first[3],
                then[0] * first[4] + then[2] * first[5] + then[4], then[1] * first[4] + then[3] * first[5] + then[5]};
    }

    static double[] invert(double[] m) {
        double d = m[0] * m[3] - m[1] * m[2];
        return new double[] {m[3] / d, -m[1] / d, -m[2] / d, m[0] / d,
                (m[2] * m[5] - m[3] * m[4]) / d, (m[1] * m[4] - m[0] * m[5]) / d};
    }

    /** Dải trống dưới mỗi trang để ghi số trang. */
    static double strip(Layout o, double pw, double ph) {
        return o.numbers ? Math.max(pw, ph) * NUMBER_STRIP : 0;
    }

    /**
     * Từ toạ độ trang (gốc trên-trái, y hướng xuống, point) sang toạ độ giấy W x H cùng quy ước.
     * pw, ph là kích thước phần trang được giữ lại, landscape là chiều của trang gốc.
     */
    static double[] place(Layout o, PrintPlan.Side side, int k, double pw, double ph, boolean landscape,
                          double margin) {
        double W = o.W, H = o.H;
        double left = margin, top = margin, right = margin, bottom = margin;
        if (o.gutter) {
            switch (PrintPlan.gutterEdge(o.longEdge, o.viewLandscape, side.back)) {
                case PrintPlan.LEFT: left += GUTTER_PT; break;
                case PrintPlan.TOP: top += GUTTER_PT; break;
                case PrintPlan.RIGHT: right += GUTTER_PT; break;
                default: bottom += GUTTER_PT; break;
            }
        }
        int cols = o.nUp == 4 ? 2 : 1;
        int rows = o.nUp == 1 ? 1 : 2;
        double gap = o.nUp == 1 ? 0 : W * 0.02;
        double cw = (W - left - right - gap * (cols - 1)) / cols;
        double ch = (H - top - bottom - gap * (rows - 1)) / rows;
        int[] cell = PrintPlan.cell(k, o.nUp, o.viewLandscape);

        double bh = ph + strip(o, pw, ph);
        boolean turn = landscape != (cw > ch);
        double ew = turn ? bh : pw;
        double eh = turn ? pw : bh;
        double s = Math.min(cw / ew, ch / eh);
        if (o.exact) s = Math.min(1, s);
        double x = left + cell[0] * (cw + gap) + (cw - ew * s) / 2;
        double y = top + cell[1] * (ch + gap) + (ch - eh * s) / 2;
        // Xoay 90° theo chiều kim đồng hồ: (x, y) thành (-y, x).
        double[] m = turn ? new double[] {0, s, -s, 0, x + bh * s, y} : new double[] {s, 0, 0, s, x, y};
        return side.rotate180 ? mul(new double[] {-1, 0, 0, -1, W, H}, m) : m;
    }

    /** Từ hệ toạ độ PDF của trang (y hướng lên, có /Rotate và khung cắt) sang trang như khi nhìn thấy. */
    static double[] fromPdf(double llx, double lly, double w, double h, int rotation) {
        switch (((rotation % 360) + 360) % 360) {
            case 90: return new double[] {0, 1, 1, 0, -lly, -llx};
            case 180: return new double[] {-1, 0, 0, 1, w + llx, -lly};
            case 270: return new double[] {0, -1, -1, 0, h + lly, w + llx};
            default: return new double[] {1, 0, 0, -1, -llx, h + lly};
        }
    }
}
