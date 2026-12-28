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

    /** Vị trí gáy sách theo tỉ lệ ngang: cột tối nhất gần giữa, không rõ thì lấy chính giữa. */
    static float spine(int[] px, int w, int h) {
        int from = w * 2 / 5, to = w * 3 / 5;
        double sum = 0, low = 999;
        int at = w / 2;
        for (int x = from; x < to; x++) {
            double s = 0;
            int n = 0;
            for (int k = Math.max(0, x - 1); k <= Math.min(w - 1, x + 1); k++)
                for (int y = h / 20; y < h - h / 20; y += 2, n++) s += InkFilter.luma(px[y * w + k]);
            s /= Math.max(1, n);
            sum += s;
            if (s < low) {
                low = s;
                at = x;
            }
        }
        return low < sum / Math.max(1, to - from) - 14 ? (at + 0.5f) / w : 0.5f;
    }

    /** Xoá mực màu, giữ chữ in đen. Nền được đưa về trắng trước nếu là ảnh chụp. */
    static void eraseInk(int[] px, int w, int h, boolean blue, boolean red) {
        int[][] hist = new int[3][256];
        int[] luma = new int[256];
        for (int c : px) {
            hist[0][(c >> 16) & 255]++;
            hist[1][(c >> 8) & 255]++;
            hist[2][c & 255]++;
            luma[InkFilter.luma(c)]++;
        }
        // Khử ám màu của giấy để giấy vàng không bị coi là mực.
        float[] gain = new float[3];
        for (int k = 0; k < 3; k++) gain[k] = 255f / Math.max(120, top(hist[k], px.length));
        boolean photo = top(luma, px.length) < 246;
        for (int i = 0; i < px.length && photo; i++) {
            int c = px[i];
            px[i] = 0xFF000000 | clamp(((c >> 16) & 255) * gain[0]) << 16 | clamp(((c >> 8) & 255) * gain[1]) << 8
                    | clamp((c & 255) * gain[2]);
        }
        if (photo) cleanPaper(px, w, h);
        byte[] mask = new byte[px.length]; // 1: mực, 2: lân cận mực
        for (int i = 0; i < px.length; i++) if (isInk(px[i], blue, red)) mask[i] = 1;
        int r = Math.max(1, Math.round(Math.max(w, h) / 1100f));
        spread(mask, w, h, r);
        for (int i = 0; i < px.length; i++) {
            if (mask[i] == 0) continue;
            int c = px[i], hi = Math.max((c >> 16) & 255, Math.max((c >> 8) & 255, c & 255));
            int lo = Math.min((c >> 16) & 255, Math.min((c >> 8) & 255, c & 255));
            // Sát nét mực vẫn có thể là chữ in đen: chỉ xoá viền nhạt hoặc còn ngả màu.
            if (mask[i] == 1 || hi > 130 || hi - lo > 26) px[i] = 0xFFFFFFFF;
        }
    }

    private static int top(int[] hist, int n) {
        int left = n / 20, v = 255;
        while (v > 0 && (left -= hist[v]) > 0) v--;
        return v;
    }

    private static boolean isInk(int c, boolean blue, boolean red) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        int hi = Math.max(r, Math.max(g, b)), lo = Math.min(r, Math.min(g, b)), d = hi - lo;
        if (d < 28 || d < hi * 0.2f) return false;
        float hue = hi == r ? ((g - b) / (float) d + 6) % 6 : hi == g ? (b - r) / (float) d + 2 : (r - g) / (float) d + 4;
        hue *= 60;
        return blue && hue >= 175 && hue < 300 || red && (hue >= 300 || hue < 28);
    }

    private static void spread(byte[] mask, int w, int h, int r) {
        for (int y = 0; y < h; y++) {
            int last = -9999;
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (mask[i] == 1) last = x;
                else if (x - last <= r) mask[i] = 2;
            }
            last = 99999;
            for (int x = w - 1; x >= 0; x--) {
                int i = y * w + x;
                if (mask[i] == 1) last = x;
                else if (last - x <= r) mask[i] = 2;
            }
        }
        for (int x = 0; x < w; x++) { // 1 và 2 đều lan theo chiều dọc, đánh dấu mới bằng 3
            int last = -9999;
            for (int y = 0; y < h; y++) {
                int i = y * w + x;
                if (mask[i] == 1 || mask[i] == 2) last = y;
                else if (y - last <= r) mask[i] = 3;
            }
            last = 99999;
            for (int y = h - 1; y >= 0; y--) {
                int i = y * w + x;
                if (mask[i] == 1 || mask[i] == 2) last = y;
                else if (last - y <= r) mask[i] = 3;
            }
        }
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
