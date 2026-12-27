package vn.inhaimat;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.List;
import java.util.function.IntConsumer;

/** Lưu bản đã sắp trang thành file PDF khổ A4. */
final class PdfSaver {
    private PdfSaver() {}

    static void save(Layout l, List<PrintPlan.Side> sides, OutputStream target, IntConsumer progress)
            throws IOException {
        try (SideRenderer r = new SideRenderer(l, 8.268, 11.693, 300,
                l.margins ? SidesAdapter.SAFE_MARGIN_IN : 0, 93);
             OutputStream out = new BufferedOutputStream(target)) {
            JpegPdfWriter w = new JpegPdfWriter(out);
            for (int i = 0; i < sides.size(); i++) {
                r.write(w, sides.get(i));
                progress.accept(i + 1);
            }
            w.finish();
        }
    }

    /** Không đổi gì về trình bày thì chép nguyên file gốc, giữ chữ sắc nét và chọn được. */
    static boolean unchanged(Layout l, int pages) {
        return l.doc.parts.size() == 1 && pages == l.doc.pageCount && l.nUp == 1
                && !l.gutter && !l.numbers && !l.gray && !l.saveInk;
    }

    static void copyOriginal(Layout l, OutputStream target) throws IOException {
        try (OutputStream out = target) {
            Files.copy(l.doc.parts.get(0).file.toPath(), out);
        }
    }
}
