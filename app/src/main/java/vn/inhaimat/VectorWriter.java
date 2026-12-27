package vn.inhaimat;

import com.tom_roush.harmony.awt.geom.AffineTransform;
import com.tom_roush.pdfbox.io.MemoryUsageSetting;
import com.tom_roush.pdfbox.multipdf.LayerUtility;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDPage;
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream;
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle;
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font;
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject;
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationPopup;
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream;
import com.tom_roush.pdfbox.util.Matrix;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** Sắp trang mà vẫn giữ nguyên chữ, công thức và nét vẽ gốc, nên in ra sắc như file gốc. */
final class VectorWriter {
    private VectorWriter() {}

    /** Trả về false nếu bị huỷ giữa chừng. */
    static boolean write(Layout o, List<PrintPlan.Side> sides, double margin,
                         File target, BooleanSupplier cancelled, IntConsumer progress) throws IOException {
        MemoryUsageSetting memory = MemoryUsageSetting.setupTempFileOnly().setTempDir(target.getParentFile());
        PDDocument[] sources = new PDDocument[o.doc.parts.size()];
        try (PDDocument out = new PDDocument(memory)) {
            LayerUtility layers = new LayerUtility(out);
            for (int i = 0; i < sides.size(); i++) {
                if (cancelled.getAsBoolean()) return false;
                PrintPlan.Side side = sides.get(i);
                PDPage paper = new PDPage(new PDRectangle((float) o.W, (float) o.H));
                out.addPage(paper);
                if (!side.blank()) {
                    try (PDPageContentStream c = new PDPageContentStream(out, paper)) {
                        for (int k = 0; k < side.pages.length; k++) {
                            int global = side.pages[k];
                            if (global < 0) continue;
                            int part = PrintPlan.partOf(global, o.doc.starts());
                            if (sources[part] == null) {
                                sources[part] = PDDocument.load(o.doc.parts.get(part).file, memory);
                            }
                            draw(o, side, k, global, sources[part], global - o.doc.starts()[part], layers, c, margin);
                        }
                    }
                }
                progress.accept(i + 1);
            }
            out.save(target);
            return true;
        } finally {
            for (PDDocument d : sources) if (d != null) d.close();
        }
    }

    private static void draw(Layout o, PrintPlan.Side side, int k, int global, PDDocument src, int index,
                             LayerUtility layers, PDPageContentStream c, double margin)
            throws IOException {
        PDPage page = src.getPage(index);
        bakeAnnotations(src, page);
        PDRectangle box = page.getCropBox();
        int rotation = page.getRotation();
        boolean swap = rotation % 180 != 0;
        double pw = swap ? box.getHeight() : box.getWidth();
        double ph = swap ? box.getWidth() : box.getHeight();

        PDFormXObject form = layers.importPageAsForm(src, page);
        form.setBBox(box);
        form.setMatrix(new AffineTransform()); // tự tính vị trí bên dưới

        double[] keep = o.box(global, pw, ph);
        double[] flip = {1, 0, 0, -1, 0, o.H};
        double[] place = Placer.mul(flip, Placer.place(o, side, k, keep[2], keep[3], pw > ph, margin));
        double[] shown = Placer.mul(place, new double[] {1, 0, 0, 1, -keep[0], -keep[1]});
        double[] m = Placer.fromPdf(box.getLowerLeftX(), box.getLowerLeftY(),
                box.getWidth(), box.getHeight(), rotation);
        c.saveGraphicsState();
        c.transform(matrix(shown));
        c.addRect((float) keep[0], (float) keep[1], (float) keep[2], (float) keep[3]);
        c.clip();
        c.transform(matrix(m));
        c.drawForm(form);
        c.restoreGraphicsState();

        if (o.numbers) {
            double strip = Placer.strip(o, keep[2], keep[3]);
            float size = (float) (strip * 0.55);
            String text = String.valueOf(global + 1);
            double width = PDType1Font.HELVETICA.getStringWidth(text) / 1000 * size;
            double[] t = Placer.mul(place, new double[] {1, 0, 0, -1, (keep[2] - width) / 2, keep[3] + strip * 0.72});
            c.beginText();
            c.setNonStrokingColor(0f);
            c.setFont(PDType1Font.HELVETICA, size);
            c.setTextMatrix(matrix(t));
            c.showText(text);
            c.endText();
        }
    }

    /** Ghi chú, tô sáng, ô biểu mẫu nằm ngoài nội dung trang nên phải vẽ vào trang trước. */
    private static void bakeAnnotations(PDDocument src, PDPage page) {
        try {
            List<PDAnnotation> list = page.getAnnotations();
            for (PDAnnotation a : list) {
                if (a instanceof PDAnnotationLink || a instanceof PDAnnotationPopup) continue;
                if (a.isHidden() || !a.isPrinted()) continue;
                PDAppearanceStream look = a.getNormalAppearanceStream();
                PDRectangle rect = a.getRectangle();
                if (look == null || rect == null || look.getBBox() == null) continue;
                android.graphics.RectF b = new android.graphics.RectF();
                look.getBBox().transform(look.getMatrix()).computeBounds(b, true);
                if (b.width() <= 0 || b.height() <= 0) continue;
                float sx = rect.getWidth() / b.width();
                float sy = rect.getHeight() / b.height();
                try (PDPageContentStream c = new PDPageContentStream(src, page,
                        PDPageContentStream.AppendMode.APPEND, true, true)) {
                    c.transform(new Matrix(sx, 0, 0, sy,
                            rect.getLowerLeftX() - b.left * sx, rect.getLowerLeftY() - b.top * sy));
                    c.drawForm(look);
                }
            }
            page.setAnnotations(null);
        } catch (IOException | RuntimeException e) {
            // Ghi chú hỏng thì bỏ qua, nội dung chính vẫn in.
        }
    }

    private static Matrix matrix(double[] m) {
        return new Matrix((float) m[0], (float) m[1], (float) m[2], (float) m[3], (float) m[4], (float) m[5]);
    }
}
