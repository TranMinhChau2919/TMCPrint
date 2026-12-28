package vn.inhaimat;

/** Mọi tuỳ chọn trình bày, chốt lại lúc bấm In hoặc Lưu. */
final class Layout implements Cloneable {
    DocLoader.Doc doc;
    double W = 595.276, H = 841.89; // khổ giấy, point
    String media = "iso_a4_210x297mm";
    int nUp = 1;
    boolean viewLandscape;
    boolean longEdge = true;
    boolean margins;
    boolean exact; // không phóng to quá cỡ thật
    boolean gutter;
    boolean numbers;
    boolean gray;
    boolean saveInk;
    float[][] crop; // null: không cắt lề

    Layout copy() {
        try {
            return (Layout) clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }

    void a5() {
        W = 419.528;
        H = 595.276;
        media = "iso_a5_148x210mm";
    }

    /** Phần trang được giữ lại {x, y, rộng, cao}, tính trên trang như khi nhìn thấy. */
    double[] box(int page, double pw, double ph) {
        if (crop == null) return new double[] {0, 0, pw, ph};
        float[] c = crop[page];
        return new double[] {c[0] * pw, c[1] * ph, (c[2] - c[0]) * pw, (c[3] - c[1]) * ph};
    }
}
