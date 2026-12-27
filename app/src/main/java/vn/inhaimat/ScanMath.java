package vn.inhaimat;

import java.util.Arrays;

/** Dò mép giấy và làm rõ ảnh chụp. Không phụ thuộc Android. */
final class ScanMath {
    private ScanMath() {}

    /**
     * Tìm tờ giấy sáng trên nền tối hơn. Trả về 4 góc {x, y} theo thứ tự
     * trên-trái, trên-phải, dưới-phải, dưới-trái; null nếu không chắc.
     */
    static float[] corners(int[] px, int w, int h) {
        int[] g = new int[w * h];
        int[] hist = new int[256];
        for (int i = 0; i < g.length; i++) hist[g[i] = InkFilter.luma(px[i])]++;
        int cut = otsu(hist, g.length);
        int[] label = new int[g.length];
        int[] queue = new int[g.length];
        int best = 0;
        float[] out = null;
        for (int s = 0, id = 0; s < g.length; s++) {
            if (label[s] != 0 || g[s] <= cut) continue;
            id++;
            int head = 0, tail = 0;
            queue[tail++] = s;
            label[s] = id;
            int[] e = {s, s, s, s};
            while (head < tail) {
                int p = queue[head++], x = p % w, y = p / w;
                if (x + y < e[0] % w + e[0] / w) e[0] = p;
                if (x - y > e[1] % w - e[1] / w) e[1] = p;
                if (x + y > e[2] % w + e[2] / w) e[2] = p;
                if (x - y < e[3] % w - e[3] / w) e[3] = p;
                if (x > 0) tail = add(p - 1, id, cut, g, label, queue, tail);
                if (x < w - 1) tail = add(p + 1, id, cut, g, label, queue, tail);
                if (y > 0) tail = add(p - w, id, cut, g, label, queue, tail);
                if (y < h - 1) tail = add(p + w, id, cut, g, label, queue, tail);
            }
            if (tail > best) {
                best = tail;
                out = new float[8];
                for (int k = 0; k < 4; k++) {
                    out[2 * k] = e[k] % w + (k == 1 || k == 2 ? 1 : 0);
                    out[2 * k + 1] = e[k] / w + (k >= 2 ? 1 : 0);
                }
            }
        }
        if (out == null) return null;
        double area = 0;
        for (int k = 0; k < 4; k++) {
            int n = (k + 1) % 4;
            area += out[2 * k] * out[2 * n + 1] - out[2 * n] * out[2 * k + 1];
        }
        area = Math.abs(area) / 2;
        double all = (double) w * h;
        // Quá nhỏ, chiếm gần hết ảnh, hoặc hình không giống tứ giác thì để người dùng tự kéo.
        return area < all * 0.12 || area > all * 0.97 || best < area * 0.75 ? null : out;
    }

    private static int add(int p, int id, int cut, int[] g, int[] label, int[] queue, int tail) {
        if (label[p] == 0 && g[p] > cut) {
            label[p] = id;
            queue[tail++] = p;
        }
        return tail;
    }

    private static int otsu(int[] hist, int n) {
        double sum = 0, sumB = 0, best = -1;
        for (int i = 0; i < 256; i++) sum += (double) i * hist[i];
        long nb = 0;
        int cut = 127;
        for (int i = 0; i < 256; i++) {
            nb += hist[i];
            if (nb == 0 || nb == n) continue;
            sumB += (double) i * hist[i];
            double mb = sumB / nb, mf = (sum - sumB) / (n - nb);
            double v = (double) nb * (n - nb) * (mb - mf) * (mb - mf);
            if (v > best) {
                best = v;
                cut = i;
            }
        }
        return cut;
    }

    /** Xoá bóng, đưa nền giấy về trắng, chữ đậm lên. */
    static void cleanPaper(int[] px, int w, int h) {
        int cell = Math.max(8, Math.max(w, h) / 40);
        int gw = (w + cell - 1) / cell, gh = (h + cell - 1) / cell;
        float[] bg = new float[gw * gh];
        int[] hist = new int[256];
        for (int gy = 0; gy < gh; gy++) {
            for (int gx = 0; gx < gw; gx++) {
                Arrays.fill(hist, 0);
                int n = 0;
                for (int y = gy * cell; y < Math.min(h, (gy + 1) * cell); y += 2)
                    for (int x = gx * cell; x < Math.min(w, (gx + 1) * cell); x += 2, n++) hist[InkFilter.luma(px[y * w + x])]++;
                int left = n / 10, v = 255;
                while (v > 0 && (left -= hist[v]) > 0) v--;
                bg[gy * gw + gx] = Math.max(80, v);
            }
        }
        float[] smooth = new float[bg.length];
        for (int gy = 0; gy < gh; gy++) {
            for (int gx = 0; gx < gw; gx++) {
                float s = 0;
                int n = 0;
                for (int y = Math.max(0, gy - 1); y <= Math.min(gh - 1, gy + 1); y++)
                    for (int x = Math.max(0, gx - 1); x <= Math.min(gw - 1, gx + 1); x++, n++) s += bg[y * gw + x];
                smooth[gy * gw + gx] = s / n;
            }
        }
        for (int y = 0; y < h; y++) {
            float fy = Math.max(0, Math.min(gh - 1, (y + 0.5f) / cell - 0.5f));
            int y0 = (int) fy, y1 = Math.min(gh - 1, y0 + 1);
            float ty = fy - y0;
            for (int x = 0; x < w; x++) {
                float fx = Math.max(0, Math.min(gw - 1, (x + 0.5f) / cell - 0.5f));
                int x0 = (int) fx, x1 = Math.min(gw - 1, x0 + 1);
                float tx = fx - x0;
                float b = (smooth[y0 * gw + x0] * (1 - tx) + smooth[y0 * gw + x1] * tx) * (1 - ty)
                        + (smooth[y1 * gw + x0] * (1 - tx) + smooth[y1 * gw + x1] * tx) * ty;
                px[y * w + x] = map(px[y * w + x], 285f / b, 30);
            }
        }
    }

    /** Kéo giãn sáng tối toàn ảnh, giữ được ảnh chân dung trên thẻ. */
    static void levels(int[] px) {
        int[] hist = new int[256];
        for (int c : px) hist[InkFilter.luma(c)]++;
        int lo = 0, hi = 255;
        long n = 0;
        while (lo < 100 && (n += hist[lo]) < px.length / 100) lo++;
        n = 0;
        while (hi > 150 && (n += hist[hi]) < px.length / 50) hi--;
        float scale = 255f / (hi - lo);
        for (int i = 0; i < px.length; i++) px[i] = map(px[i], scale, lo * scale);
    }

    private static int map(int c, float scale, float minus) {
        int r = clamp(((c >> 16) & 255) * scale - minus);
        int g = clamp(((c >> 8) & 255) * scale - minus);
        int b = clamp((c & 255) * scale - minus);
        return 0xFF000000 | r << 16 | g << 8 | b;
    }

    private static int clamp(float v) {
        return v < 0 ? 0 : v > 255 ? 255 : (int) v;
    }
}
