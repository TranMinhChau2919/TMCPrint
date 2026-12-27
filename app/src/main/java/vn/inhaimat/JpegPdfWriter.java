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

    /** Kích thước trang tính bằng point (1/72 inch). jpeg = null là trang trắng. */
    void addPage(double w, double h, byte[] jpeg, int pxW, int pxH) throws IOException {
        String resources = "<< >>";
        String contents = "";
        if (jpeg != null) {
            int img = begin();
            text("<< /Type /XObject /Subtype /Image /Width " + pxW + " /Height " + pxH
                    + " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length "
                    + jpeg.length + " >>\nstream\n");
            raw(jpeg);
            text("\nendstream\nendobj\n");
            String draw = String.format(Locale.US, "q %.3f 0 0 %.3f 0 0 cm /Im Do Q", w, h);
            int c = begin();
            text("<< /Length " + draw.length() + " >>\nstream\n" + draw + "\nendstream\nendobj\n");
            resources = "<< /XObject << /Im " + img + " 0 R >> >>";
            contents = " /Contents " + c + " 0 R";
        }
        pageIds.add(begin());
        text(String.format(Locale.US,
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 %.3f %.3f] /Resources %s%s >>\nendobj\n",
                w, h, resources, contents));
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
