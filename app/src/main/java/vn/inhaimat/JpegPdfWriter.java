package vn.inhaimat;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Ghi PDF mà mỗi trang là một ảnh JPEG, ghi thẳng ra luồng từng trang một.
 * PdfDocument của Android giữ mọi trang trong RAM nên dễ tràn bộ nhớ với tài liệu dài.
 */
final class JpegPdfWriter {
    private final OutputStream out;
    private long pos;
    private final List<Long> offsets = new ArrayList<>(); // chỉ số i là object i + 1
    private final List<Integer> pageIds = new ArrayList<>();

    JpegPdfWriter(OutputStream out) throws IOException {
        this.out = out;
        offsets.add(0L); // 1: catalog
        offsets.add(0L); // 2: pages
        text("%PDF-1.4\n");
        raw(new byte[] {'%', (byte) 0xE2, (byte) 0xE3, (byte) 0xCF, (byte) 0xD3, '\n'});
    }

    private double pageW, pageH;
    private final StringBuilder draw = new StringBuilder();
    private final StringBuilder names = new StringBuilder();

    /** Kích thước trang tính bằng point (1/72 inch). Không thêm ảnh nào là trang trắng. */
    void beginPage(double w, double h) {
        pageW = w;
        pageH = h;
        draw.setLength(0);
        names.setLength(0);
    }

    void addImage(byte[] jpeg, int pxW, int pxH, double x, double y, double w, double h) throws IOException {
        addImage(jpeg, pxW, pxH, 3, x, y, w, h);
    }

    /** {rộng, cao, số kênh màu} đọc từ dữ liệu JPEG, null nếu không đọc được. */
    static int[] info(byte[] j) {
        int i = 2;
        while (i + 9 < j.length && (j[i] & 255) == 0xFF) {
            int tag = j[i + 1] & 255, len = (j[i + 2] & 255) << 8 | j[i + 3] & 255;
            if (tag >= 0xC0 && tag <= 0xCF && tag != 0xC4 && tag != 0xC8 && tag != 0xCC) {
                int h = (j[i + 5] & 255) << 8 | j[i + 6] & 255, w = (j[i + 7] & 255) << 8 | j[i + 8] & 255, n = j[i + 9] & 255;
                return w > 0 && h > 0 && (n == 1 || n == 3) ? new int[] {w, h, n} : null;
            }
            i += 2 + len;
        }
        return null;
    }

    /** x, y là góc dưới-trái của ảnh theo hệ toạ độ PDF. */
    void addImage(byte[] jpeg, int pxW, int pxH, int channels, double x, double y, double w, double h) throws IOException {
        int img = begin();
        text("<< /Type /XObject /Subtype /Image /Width " + pxW + " /Height " + pxH
                + " /ColorSpace " + (channels == 1 ? "/DeviceGray" : "/DeviceRGB") + " /BitsPerComponent 8 /Filter /DCTDecode /Length "
                + jpeg.length + " >>\nstream\n");
        raw(jpeg);
        text("\nendstream\nendobj\n");
        names.append("/Im").append(img).append(' ').append(img).append(" 0 R ");
        draw.append(String.format(Locale.US, "q %.4f 0 0 %.4f %.4f %.4f cm /Im%d Do Q\n", w, h, x, y, img));
    }

    void endPage() throws IOException {
        int c = begin();
        text("<< /Length " + draw.length() + " >>\nstream\n" + draw + "\nendstream\nendobj\n");
        pageIds.add(begin());
        text(String.format(Locale.US, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 %.3f %.3f]"
                + " /Resources << /XObject << %s>> >> /Contents %d 0 R >>\nendobj\n", pageW, pageH, names, c));
    }

    void finish() throws IOException {
        offsets.set(0, pos);
        text("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
        offsets.set(1, pos);
        StringBuilder kids = new StringBuilder();
        for (int id : pageIds) kids.append(id).append(" 0 R ");
        text("2 0 obj\n<< /Type /Pages /Count " + pageIds.size() + " /Kids [ " + kids + "] >>\nendobj\n");
        long xref = pos;
        text("xref\n0 " + (offsets.size() + 1) + "\n0000000000 65535 f \n");
        for (long o : offsets) text(String.format(Locale.US, "%010d 00000 n \n", o));
        text("trailer\n<< /Size " + (offsets.size() + 1) + " /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n");
        out.flush();
    }

    private int begin() throws IOException {
        offsets.add(pos);
        int id = offsets.size();
        text(id + " 0 obj\n");
        return id;
    }

    private void text(String s) throws IOException {
        raw(s.getBytes(StandardCharsets.US_ASCII));
    }

    private void raw(byte[] b) throws IOException {
        out.write(b);
        pos += b.length;
    }
}
