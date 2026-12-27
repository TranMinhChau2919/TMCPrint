package vn.inhaimat;

/** Xử lý màu để đỡ tốn mực. Điểm ảnh dạng 0xAARRGGBB, không phụ thuộc Android. */
final class InkFilter {
    private InkFilter() {}

    static int luma(int c) {
        return (((c >> 16) & 255) * 77 + ((c >> 8) & 255) * 150 + (c & 255) * 29) >> 8;
    }

    /**
     * invert: đảo sáng tối, giữ sắc màu (nền tối thành nền sáng).
     * lighten: làm nhạt mảng màu, giữ nguyên chữ đậm.
     */
    static void apply(int[] px, int count, boolean gray, boolean invert, boolean lighten) {
        for (int i = 0; i < count; i++) {
            int c = px[i];
            int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
            if (invert) {
                int shift = 255 - Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
                r += shift;
                g += shift;
                b += shift;
            }
            if (lighten) {
                int y = (r * 77 + g * 150 + b * 29) >> 8;
                int t = Math.max(0, Math.min(130, y - 70)); // chữ đậm (y < 70) giữ nguyên
                r += (255 - r) * t * 7 / 1300;
                g += (255 - g) * t * 7 / 1300;
                b += (255 - b) * t * 7 / 1300;
            }
            if (gray) r = g = b = (r * 77 + g * 150 + b * 29) >> 8;
            px[i] = 0xFF000000 | r << 16 | g << 8 | b;
        }
    }
}
