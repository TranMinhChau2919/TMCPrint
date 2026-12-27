package vn.inhaimat;

import android.util.Log;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** Tạo file PDF đã sắp trang, dùng cho cả in và lưu. */
final class PdfSaver {
    static final double A4_W = 595.276, A4_H = 841.89;
    static final int PRINT_DPI = 600;

    private PdfSaver() {}

    /**
     * asImages: buộc vẽ thành ảnh (cần xử lý màu). Ngược lại giữ chữ gốc,
     * chỉ vẽ thành ảnh khi file gốc có lỗi. Trả về false nếu bị huỷ.
     */
    static boolean write(Layout l, List<PrintPlan.Side> sides, double W, double H, double margin, boolean asImages,
                         File tempDir, OutputStream target, BooleanSupplier cancelled, IntConsumer progress)
            throws IOException {
        if (!asImages) {
            File temp = File.createTempFile("vector", ".pdf", tempDir);
            try {
                boolean ready = false;
                try {
                    if (!VectorWriter.write(l, sides, W, H, margin, temp, cancelled, progress)) return false;
                    ready = true;
                } catch (IOException | RuntimeException | OutOfMemoryError | StackOverflowError e) {
                    Log.w("TMCPrint", "Không giữ được chữ gốc, chuyển sang vẽ ảnh", e);
                }
                if (ready) {
                    Files.copy(temp.toPath(), target);
                    target.flush();
                    return true;
                }
            } finally {
                temp.delete();
            }
        }
        return images(l, sides, W, H, margin, PRINT_DPI, 93, target, cancelled, progress);
    }

    static boolean images(Layout l, List<PrintPlan.Side> sides, double W, double H, double margin, double dpi,
                          int quality, OutputStream target, BooleanSupplier cancelled, IntConsumer progress)
            throws IOException {
        try (SideRenderer r = new SideRenderer(l, W, H, margin, dpi, quality)) {
            JpegPdfWriter w = new JpegPdfWriter(new BufferedOutputStream(target));
            for (int i = 0; i < sides.size(); i++) {
                if (cancelled.getAsBoolean()) return false;
                r.write(w, sides.get(i));
                progress.accept(i + 1);
            }
            w.finish();
            return true;
        }
    }

    /** Không đổi gì về trình bày thì chép nguyên file gốc. */
    static boolean unchanged(Layout l, int pages) {
        return l.doc.parts.size() == 1 && pages == l.doc.pageCount && l.nUp == 1
                && !l.gutter && !l.numbers && !l.gray && !l.saveInk;
    }

    static void copyOriginal(Layout l, OutputStream target) throws IOException {
        Files.copy(l.doc.parts.get(0).file.toPath(), target);
    }
}
