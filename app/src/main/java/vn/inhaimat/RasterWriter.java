package vn.inhaimat;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Ghi dữ liệu in thang xám 8 bit theo chuẩn Apple URF hoặc PWG Raster.
 * Trước khi ghi, viền chữ được làm sắc để máy laser không rải chấm quanh chữ.
 */
final class RasterWriter {
    private final OutputStream out;
    private final boolean urf;
    private final int width, height, dpi, pages;
    private final String media;
    private final int duplex; // 1: một mặt, 2: lật cạnh ngắn, 3: lật cạnh dài

    private byte[] prev, cur, next, fixed, last;
    private int rows, repeat;

    /** Phần mở đầu file, đứng trước mọi trang. */
    static byte[] fileHeader(boolean urf, int pages) {
        if (!urf) return "RaS2".getBytes(StandardCharsets.US_ASCII);
        return ByteBuffer.allocate(12).put("UNIRAST\0".getBytes(StandardCharsets.US_ASCII)).putInt(pages).array();
    }

    RasterWriter(OutputStream out, boolean urf, int width, int height, int dpi, int pages, int duplex, String media) {
        this.media = media;
        this.out = out;
        this.urf = urf;
        this.width = width;
        this.height = height;
        this.dpi = dpi;
        this.pages = pages;
        this.duplex = duplex;
        prev = new byte[width];
        cur = new byte[width];
        next = new byte[width];
        fixed = new byte[width];
        last = new byte[width];
    }

    void beginPage() throws IOException {
        rows = 0;
        repeat = 0;
        out.write(urf ? urfHeader() : pwgHeader());
    }

    /** Đưa vào lần lượt đúng height dòng, 0 là đen, 255 là trắng. */
    void row(byte[] gray, int offset) throws IOException {
        byte[] t = prev;
        prev = cur;
        cur = next;
        next = t;
        System.arraycopy(gray, offset, next, 0, width);
        rows++;
        if (rows == 1) return;
        if (rows == 2) prev = Arrays.copyOf(cur, width);
        sharpen();
        emit();
    }

    void endPage() throws IOException {
        if (rows != height) throw new IOException("thiếu dòng: " + rows + "/" + height);
        byte[] t = prev;
        prev = cur;
        cur = next;
        next = t;
        if (rows == 1) System.arraycopy(cur, 0, prev, 0, width);
        System.arraycopy(cur, 0, next, 0, width);
        sharpen();
        emit();
        flushLine();
    }

    /** Điểm xám nằm giữa vùng đen và vùng trắng là viền chữ: đưa hẳn về đen hoặc trắng. Ảnh giữ nguyên. */
    private void sharpen() {
        for (int x = 0; x < width; x++) {
            int v = cur[x] & 255;
            if (v < 40) v = 0;
            else if (v < 250) {
                int min = v, max = v;
                int a = Math.max(0, x - 1), b = Math.min(width - 1, x + 1);
                for (int i = a; i <= b; i++) {
                    int p = prev[i] & 255, c = cur[i] & 255, n = next[i] & 255;
                    min = Math.min(min, Math.min(p, Math.min(c, n)));
                    max = Math.max(max, Math.max(p, Math.max(c, n)));
                }
                if (max - min > 110) v = v < 150 ? 0 : 255;
            }
            fixed[x] = (byte) v;
        }
    }

    private void emit() throws IOException {
        if (repeat > 0 && repeat < 256 && Arrays.equals(fixed, last)) {
            repeat++;
            return;
        }
        flushLine();
        System.arraycopy(fixed, 0, last, 0, width);
        repeat = 1;
    }

    private void flushLine() throws IOException {
        if (repeat == 0) return;
        out.write(repeat - 1);
        repeat = 0;
        int x = 0;
        while (x < width) {
            int run = 1;
            while (run < 128 && x + run < width && last[x + run] == last[x]) run++;
            if (run > 1) {
                out.write(run - 1);
                out.write(last[x]);
                x += run;
                continue;
            }
            int n = 1; // chuỗi điểm khác nhau
            while (n < 128 && x + n < width && (x + n + 1 >= width || last[x + n] != last[x + n + 1])) n++;
            if (n == 1) {
                out.write(0);
                out.write(last[x]);
            } else {
                out.write(257 - n);
                out.write(last, x, n);
            }
            x += n;
        }
    }

    private byte[] urfHeader() {
        ByteBuffer b = ByteBuffer.allocate(32);
        b.put(0, (byte) 8).put(1, (byte) 0).put(2, (byte) duplex).put(3, (byte) 5);
        b.putInt(12, width).putInt(16, height).putInt(20, dpi);
        return b.array();
    }

    private byte[] pwgHeader() {
        ByteBuffer b = ByteBuffer.allocate(1796);
        text(b, 0, "PwgRaster");
        b.putInt(272, duplex > 1 ? 1 : 0);
        b.putInt(276, dpi).putInt(280, dpi);
        b.putInt(340, 1);
        b.putInt(352, Math.round(width * 72f / dpi)).putInt(356, Math.round(height * 72f / dpi));
        b.putInt(368, duplex == 2 ? 1 : 0);
        b.putInt(372, width).putInt(376, height);
        b.putInt(384, 8).putInt(388, 8).putInt(392, width);
        b.putInt(400, 18); // sGray
        b.putInt(420, 1);
        b.putInt(452, pages).putInt(456, 1).putInt(460, 1);
        b.putInt(484, 5);
        text(b, 1732, media);
        return b.array();
    }

    private static void text(ByteBuffer b, int at, String s) {
        byte[] v = s.getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i < v.length; i++) b.put(at + i, v[i]);
    }
}
