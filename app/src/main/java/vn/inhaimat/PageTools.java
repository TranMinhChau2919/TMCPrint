package vn.inhaimat;

import android.graphics.Bitmap;
import android.graphics.Paint;
import android.graphics.pdf.PdfDocument;
import android.util.Log;

import com.tom_roush.harmony.awt.geom.AffineTransform;
import com.tom_roush.pdfbox.io.MemoryUsageSetting;
import com.tom_roush.pdfbox.multipdf.LayerUtility;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDPage;
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream;
import com.tom_roush.pdfbox.pdmodel.PDResources;
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle;
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject;
import com.tom_roush.pdfbox.util.Matrix;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Ghép lại các trang đã sắp xếp, xoá nét bút, dàn trang sổ câu sai. */
final class PageTools {
    private static final float EDGE = 40, LABEL = 18;

    private PageTools() {}

    static final class Out {
        final File file;
        final String name;

        Out(File file, String name) {
            this.file = file;
            this.name = name;
        }
    }

    /** Các file vẫn nằm liền khối thì giữ riêng từng file, để "mỗi file bắt đầu ở tờ mới" còn đúng. */
    static List<Out> build(List<PageItem> items, File dir) throws IOException {
        List<List<PageItem>> runs = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        boolean mixed = false;
        for (PageItem p : items) {
            if (runs.isEmpty() || !runs.get(runs.size() - 1).get(0).name.equals(p.name)) {
                mixed |= !seen.add(p.name);
                runs.add(new ArrayList<>());
            }
            runs.get(runs.size() - 1).add(p);
        }
        if (mixed) {
            runs.clear();
            runs.add(items);
        }
        List<Out> out = new ArrayList<>();
        for (List<PageItem> run : runs) {
            out.add(new Out(write(run, dir), mixed ? "Tài liệu đã sắp xếp" : run.get(0).name));
        }
        return out;
    }

    static File write(List<PageItem> items, File dir) throws IOException {
        File f = File.createTempFile("doc", ".pdf", dir);
        try {
            vector(items, f);
        } catch (IOException | RuntimeException | OutOfMemoryError | StackOverflowError e) {
            Log.w("TMCPrint", "Không ghép giữ chữ gốc được, chuyển sang ảnh", e);
            try (OutputStream o = new BufferedOutputStream(new FileOutputStream(f))) {
                JpegPdfWriter w = new JpegPdfWriter(o);
                for (PageItem p : items) image(w, p.render(300 / 72.0, 0), p.size());
                w.finish();
            }
        }
        return f;
    }

    private static void image(JpegPdfWriter w, Bitmap b, double[] size) throws IOException {
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 92, jpeg);
        double pw = size[0], ph = size[1]; // khổ lớn có thể được vẽ dưới 300 dpi
        w.beginPage(pw, ph);
        w.addImage(jpeg.toByteArray(), b.getWidth(), b.getHeight(), 0, 0, pw, ph);
        w.endPage();
        b.recycle();
    }

    private static void vector(List<PageItem> items, File target) throws IOException {
        MemoryUsageSetting memory = MemoryUsageSetting.setupTempFileOnly().setTempDir(target.getParentFile());
        Map<File, PDDocument> open = new HashMap<>();
        try (PDDocument out = new PDDocument(memory)) {
            for (PageItem p : items) {
                PDPage src = source(open, p.file, memory).getPage(p.index);
                PDPage page = out.importPage(src);
                page.setResources(src.getResources());
                page.setMediaBox(src.getMediaBox());
                page.setCropBox(cropBox(src, p.crop));
                page.setRotation((src.getRotation() + p.rotation) % 360);
            }
            out.save(target);
        } finally {
            for (PDDocument d : open.values()) d.close();
        }
    }

    private static PDDocument source(Map<File, PDDocument> open, File f, MemoryUsageSetting memory) throws IOException {
        PDDocument d = open.get(f);
        if (d == null) {
            d = PDDocument.load(f, memory);
            open.put(f, d);
        }
        return d;
    }

    /** Đổi khung cắt theo tỉ lệ (như nhìn thấy) về toạ độ PDF. */
    private static PDRectangle cropBox(PDPage page, float[] c) {
        PDRectangle b = page.getCropBox();
        boolean swap = page.getRotation() % 180 != 0;
        double pw = swap ? b.getHeight() : b.getWidth(), ph = swap ? b.getWidth() : b.getHeight();
        double[] m = Placer.invert(Placer.fromPdf(b.getLowerLeftX(), b.getLowerLeftY(), b.getWidth(), b.getHeight(),
                page.getRotation()));
        double x0 = c[0] * pw, y0 = c[1] * ph, x1 = c[2] * pw, y1 = c[3] * ph;
        double ax = m[0] * x0 + m[2] * y0 + m[4], ay = m[1] * x0 + m[3] * y0 + m[5];
        double bx = m[0] * x1 + m[2] * y1 + m[4], by = m[1] * x1 + m[3] * y1 + m[5];
        return new PDRectangle((float) Math.min(ax, bx), (float) Math.min(ay, by),
                (float) Math.abs(ax - bx), (float) Math.abs(ay - by));
    }

    static PageItem eraseInk(PageItem p, boolean blue, boolean red, File dir) throws IOException {
        Bitmap b = p.render(300 / 72.0, 0);
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        ScanMath.eraseInk(px, w, h, blue, red);
        b.setPixels(px, 0, w, 0, 0, w, h);
        File f = File.createTempFile("doc", ".pdf", dir);
        try (OutputStream o = new BufferedOutputStream(new FileOutputStream(f))) {
            JpegPdfWriter j = new JpegPdfWriter(o);
            image(j, b, p.size());
            j.finish();
        }
        return PageItem.whole(f, 0, p.name);
    }

    /** Cắt một câu thành file riêng: trang có chữ thật thì giữ chữ, trang scan thì cắt ảnh cho nhẹ. */
    static File cut(PageItem p, File dir) throws IOException {
        boolean text = false;
        try (PDDocument d = PDDocument.load(p.file)) {
            PDResources r = d.getPage(p.index).getResources();
            text = r != null && r.getFontNames().iterator().hasNext();
        } catch (IOException | RuntimeException e) {
            // Không đọc được thì cắt ảnh.
        }
        List<PageItem> one = new ArrayList<>();
        one.add(p);
        if (text) return write(one, dir);
        File f = File.createTempFile("doc", ".pdf", dir);
        try (OutputStream o = new BufferedOutputStream(new FileOutputStream(f))) {
            JpegPdfWriter j = new JpegPdfWriter(o);
            image(j, p.render(300 / 72.0, 0), p.size());
            j.finish();
        }
        return f;
    }

    /** Dàn các câu từ trên xuống trên giấy A4, chừa space point sau mỗi câu để làm bài. */
    static File notebook(List<PageItem> items, float space, File dir) throws IOException {
        File labels = File.createTempFile("labels", ".tmp", dir), f = File.createTempFile("doc", ".pdf", dir);
        float W = 595.276f, H = 841.89f, room = W - 2 * EDGE;
        labels(items, labels, room);
        MemoryUsageSetting memory = MemoryUsageSetting.setupTempFileOnly().setTempDir(dir);
        Map<File, PDDocument> open = new HashMap<>();
        PDPageContentStream c = null;
        try (PDDocument out = new PDDocument(memory); PDDocument tags = PDDocument.load(labels)) {
            LayerUtility layers = new LayerUtility(out);
            float y = 0;
            for (int i = 0; i < items.size(); i++) {
                PageItem p = items.get(i);
                PDDocument src = source(open, p.file, memory);
                PDPage page = src.getPage(p.index);
                PDRectangle b = page.getCropBox();
                int rotation = page.getRotation();
                float w = rotation % 180 != 0 ? b.getHeight() : b.getWidth();
                float h = rotation % 180 != 0 ? b.getWidth() : b.getHeight();
                float s = Math.min(1, Math.min(room / w, (H - 2 * EDGE - LABEL) / h));
                if (c == null || y - LABEL - h * s < EDGE) {
                    if (c != null) c.close();
                    PDPage paper = new PDPage(new PDRectangle(W, H));
                    out.addPage(paper);
                    c = new PDPageContentStream(out, paper);
                    y = H - EDGE;
                }
                PDFormXObject tag = layers.importPageAsForm(tags, i);
                c.saveGraphicsState();
                c.transform(new Matrix(1, 0, 0, 1, EDGE, y - LABEL));
                c.drawForm(tag);
                c.restoreGraphicsState();
                y -= LABEL;

                PDFormXObject form = layers.importPageAsForm(src, page);
                form.setBBox(b);
                form.setMatrix(new AffineTransform());
                double[] m = Placer.mul(new double[] {s, 0, 0, -s, EDGE, y}, Placer.fromPdf(b.getLowerLeftX(),
                        b.getLowerLeftY(), b.getWidth(), b.getHeight(), rotation));
                c.saveGraphicsState();
                c.transform(new Matrix((float) m[0], (float) m[1], (float) m[2], (float) m[3], (float) m[4], (float) m[5]));
                c.drawForm(form);
                c.restoreGraphicsState();
                y -= h * s + 10 + space;
            }
            if (c != null) c.close();
            c = null;
            out.save(f);
            return f;
        } finally {
            if (c != null) c.close();
            for (PDDocument d : open.values()) d.close();
            labels.delete();
        }
    }

    /** Nhãn vẽ bằng font của Android để có dấu tiếng Việt. */
    private static void labels(List<PageItem> items, File f, float room) throws IOException {
        PdfDocument d = new PdfDocument();
        Paint bold = new Paint(Paint.ANTI_ALIAS_FLAG), small = new Paint(Paint.ANTI_ALIAS_FLAG);
        bold.setTextSize(11);
        bold.setFakeBoldText(true);
        small.setTextSize(8);
        small.setColor(0xFF606060);
        for (int i = 0; i < items.size(); i++) {
            PdfDocument.Page p = d.startPage(new PdfDocument.PageInfo.Builder((int) room, (int) LABEL, i + 1).create());
            String n = "Câu " + (i + 1);
            p.getCanvas().drawText(n, 0, 12, bold);
            p.getCanvas().drawText(items.get(i).name, bold.measureText(n) + 10, 12, small);
            d.finishPage(p);
        }
        try (OutputStream o = new FileOutputStream(f)) {
            d.writeTo(o);
        } finally {
            d.close();
        }
    }
}
