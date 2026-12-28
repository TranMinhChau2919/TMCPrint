package vn.inhaimat;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.pdf.PdfDocument;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

/** Tạo các trang do app tự vẽ: giấy kẻ, giấy tờ 2 mặt, trang thử độ nét. */
final class PaperMaker {
    static final String[] KINDS = {"Ô vuông 5 mm", "Ô ly vở học sinh", "Kẻ ngang 8 mm", "Chấm bi 5 mm"};
    private static final float MM = 72 / 25.4f;

    private PaperMaker() {}

    static File ruled(File dir, int kind, int pages, double W, double H) throws IOException {
        File f = File.createTempFile("doc", ".pdf", dir);
        PdfDocument d = new PdfDocument();
        float w = (float) W, h = (float) H;
        Paint thin = new Paint(), bold = new Paint(), dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        thin.setStrokeWidth(0.35f);
        bold.setStrokeWidth(0.8f);
        thin.setColor(0xFF909090);
        bold.setColor(0xFF606060);
        dot.setColor(0xFF606060);
        float edge = 5 * MM;
        for (int i = 0; i < pages; i++) {
            PdfDocument.Page p = d.startPage(new PdfDocument.PageInfo.Builder(Math.round(w), Math.round(h), i + 1).create());
            Canvas c = p.getCanvas();
            float step = (kind == 1 ? 2 : kind == 2 ? 8 : 5) * MM;
            int cols = (int) ((w - 2 * edge) / step), rows = (int) ((h - 2 * edge) / step);
            if (kind == 1) { // ô lớn 8 mm gồm 4 ô nhỏ
                cols -= cols % 4;
                rows -= rows % 4;
            }
            float x0 = (w - cols * step) / 2, y0 = (h - rows * step) / 2;
            float x1 = x0 + cols * step, y1 = y0 + rows * step;
            for (int r = 0; r <= rows; r++) {
                float y = y0 + r * step;
                if (kind == 3) for (int k = 0; k <= cols; k++) c.drawCircle(x0 + k * step, y, 0.6f, dot);
                else c.drawLine(kind == 2 ? edge : x0, y, kind == 2 ? w - edge : x1, y, kind == 1 && r % 4 == 0 ? bold : thin);
            }
            if (kind < 2) for (int k = 0; k <= cols; k++) {
                float x = x0 + k * step;
                c.drawLine(x, y0, x, y1, kind == 1 && k % 4 == 0 ? bold : thin);
            }
            d.finishPage(p);
        }
        save(d, f);
        return f;
    }

    /** Hai mặt thẻ xếp dọc giữa tờ A4, đúng kích thước thật. */
    static File card(File dir, List<File> jpegs, double mmW, double mmH) throws IOException {
        File f = File.createTempFile("doc", ".pdf", dir);
        double W = 595.276, H = 841.89, w = mmW * MM, h = mmH * MM, gap = 15 * MM;
        double y = (H + jpegs.size() * h + (jpegs.size() - 1) * gap) / 2; // mép trên, hệ toạ độ PDF
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(f))) {
            JpegPdfWriter pdf = new JpegPdfWriter(out);
            pdf.beginPage(W, H);
            for (File j : jpegs) {
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeFile(j.getPath(), o);
                pdf.addImage(java.nio.file.Files.readAllBytes(j.toPath()), o.outWidth, o.outHeight, (W - w) / 2, y - h, w, h);
                y -= h + gap;
            }
            pdf.endPage();
            pdf.finish();
        }
        return f;
    }

    /** Cắt vùng 4 góc, nắn thẳng, làm rõ rồi lưu JPEG. mmW = 0: giữ tỉ lệ theo ảnh chụp. */
    static File flatten(File dir, Bitmap src, float[] q, double mmW, double mmH, boolean clean) throws IOException {
        double w, h;
        if (mmW > 0) {
            w = mmW / 25.4 * 500;
            h = mmH / 25.4 * 500;
        } else {
            w = (Math.hypot(q[2] - q[0], q[3] - q[1]) + Math.hypot(q[4] - q[6], q[5] - q[7])) / 2;
            h = (Math.hypot(q[6] - q[0], q[7] - q[1]) + Math.hypot(q[4] - q[2], q[5] - q[3])) / 2;
            double s = Math.min(1, 3508 / Math.max(w, h));
            w *= s;
            h *= s;
        }
        int pw = Math.max(16, (int) Math.round(w)), ph = Math.max(16, (int) Math.round(h));
        Matrix m = new Matrix();
        if (!m.setPolyToPoly(q, 0, new float[] {0, 0, pw, 0, pw, ph, 0, ph}, 0, 4)) {
            throw new IOException("4 góc chưa hợp lệ, hãy kéo lại");
        }
        Bitmap b = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.WHITE);
        new Canvas(b).drawBitmap(src, m, new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
        if (clean) {
            int[] px = new int[pw * ph];
            b.getPixels(px, 0, pw, 0, 0, pw, ph);
            if (mmW > 0) ScanMath.levels(px);
            else ScanMath.cleanPaper(px, pw, ph);
            b.setPixels(px, 0, pw, 0, 0, pw, ph);
        }
        File f = File.createTempFile("page", ".jpg", dir);
        try (OutputStream out = new FileOutputStream(f)) {
            b.compress(Bitmap.CompressFormat.JPEG, 92, out);
        }
        b.recycle();
        return f;
    }

    /** Đưa nền giấy của bản photo về trắng để máy laser không rải chấm. */
    static File brighten(File dir, File jpeg) throws IOException {
        Bitmap b = android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(jpeg),
                (d, info, s) -> {
                    d.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
                    d.setMutableRequired(true);
                });
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        ScanMath.levels(px);
        b.setPixels(px, 0, w, 0, 0, w, h);
        File f = File.createTempFile("copy", jpeg.getName().replaceFirst("^.*?(-\\d+dpi)?\\.jpg$", "$1.jpg"), dir);
        try (OutputStream out = new FileOutputStream(f)) {
            b.compress(Bitmap.CompressFormat.JPEG, 94, out);
        }
        b.recycle();
        return f;
    }

    /** Trang so độ nét: chữ nhiều cỡ, nét mảnh, thước 10 cm. */
    static File sharpness(File dir) throws IOException {
        File f = File.createTempFile("doc", ".pdf", dir);
        PdfDocument d = new PdfDocument();
        PdfDocument.Page p = d.startPage(new PdfDocument.PageInfo.Builder(595, 842, 1).create());
        Canvas c = p.getCanvas();
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        float y = 80;
        for (int size : new int[] {24, 14, 11, 9, 7, 6, 5, 4}) {
            t.setTextSize(size);
            c.drawText("Cỡ " + size + ": x² + y² = z², ∑ aᵢ, √2, ∫ f(x)dx, Tiếng Việt", 60, y, t);
            y += size * 1.6f + 6;
        }
        for (int i = 0; i < 12; i++) {
            t.setStrokeWidth(0.12f * (i + 1));
            c.drawLine(60, y + i * 8, 535, y + i * 8, t);
        }
        y += 130;
        t.setStrokeWidth(0.8f);
        c.drawLine(60, y, 60 + 100 * MM, y, t);
        for (int i = 0; i <= 10; i++) c.drawLine(60 + i * 10 * MM, y - 8, 60 + i * 10 * MM, y, t);
        t.setTextSize(11);
        c.drawText("Vạch này phải dài đúng 10 cm", 60, y + 18, t);
        d.finishPage(p);
        save(d, f);
        return f;
    }

    private static void save(PdfDocument d, File f) throws IOException {
        try (OutputStream out = new FileOutputStream(f)) {
            d.writeTo(out);
        } finally {
            d.close();
        }
    }
}
