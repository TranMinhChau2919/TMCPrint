package vn.inhaimat;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;

/** Vẽ từng mặt giấy ra ảnh. Dùng chung cho in và lưu PDF. */
final class SideRenderer implements Closeable {
    private static final double MAX_PIXELS = 12_000_000; // khoảng A4 ở 350 dpi, tránh tràn RAM
    private static final double GUTTER_IN = 0.4; // khoảng 10 mm

    private final Layout o;
    private final double inW, inH;
    private final float margin, gutter;
    private final Bitmap bmp;
    private final int quality;
    private final ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
    private final int[] row;

    private int openPart = -1;
    private ParcelFileDescriptor fd;
    private PdfRenderer pdf;

    SideRenderer(Layout o, double inW, double inH, double wantDpi, double marginIn, int quality) {
        this.o = o;
        this.inW = inW;
        this.inH = inH;
        this.quality = quality;
        double dpi = Math.min(wantDpi, Math.sqrt(MAX_PIXELS / (inW * inH)));
        margin = (float) (marginIn * dpi);
        gutter = o.gutter ? (float) (GUTTER_IN * dpi) : 0;
        bmp = Bitmap.createBitmap((int) Math.round(inW * dpi), (int) Math.round(inH * dpi), Bitmap.Config.ARGB_8888);
        row = new int[bmp.getWidth() * 32];
    }

    void write(JpegPdfWriter out, PrintPlan.Side side) throws IOException {
        if (side.blank()) {
            out.addPage(inW * 72, inH * 72, null, 0, 0);
            return;
        }
        draw(side);
        jpeg.reset();
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, jpeg);
        out.addPage(inW * 72, inH * 72, jpeg.toByteArray(), bmp.getWidth(), bmp.getHeight());
    }

    private void draw(PrintPlan.Side side) throws IOException {
        bmp.eraseColor(Color.WHITE);
        float left = margin, top = margin, right = margin, bottom = margin;
        if (gutter > 0) {
            switch (PrintPlan.gutterEdge(o.longEdge, o.viewLandscape, side.back)) {
                case PrintPlan.LEFT: left += gutter; break;
                case PrintPlan.TOP: top += gutter; break;
                case PrintPlan.RIGHT: right += gutter; break;
                default: bottom += gutter; break;
            }
        }
        int cols = o.nUp == 4 ? 2 : 1;
        int rows = o.nUp == 1 ? 1 : 2;
        float gap = o.nUp == 1 ? 0 : bmp.getWidth() * 0.02f;
        float cw = (bmp.getWidth() - left - right - gap * (cols - 1)) / cols;
        float ch = (bmp.getHeight() - top - bottom - gap * (rows - 1)) / rows;

        for (int k = 0; k < side.pages.length; k++) {
            int global = side.pages[k];
            if (global < 0) continue;
            int[] cell = PrintPlan.cell(k, o.nUp, o.viewLandscape);
            try (PdfRenderer.Page page = open(global)) {
                float pw = page.getWidth();
                float ph = page.getHeight();
                // Số trang nằm trong một dải riêng bên dưới, không đè lên nội dung.
                float strip = o.numbers ? Math.max(pw, ph) * 0.028f : 0;
                float bh = ph + strip;
                boolean turn = (pw > ph) != (cw > ch);
                float ew = turn ? bh : pw;
                float eh = turn ? pw : bh;
                float s = Math.min(cw / ew, ch / eh);
                Matrix m = new Matrix();
                m.setScale(s, s);
                if (turn) {
                    m.postRotate(90);
                    m.postTranslate(bh * s, 0);
                }
                m.postTranslate(left + cell[0] * (cw + gap) + (cw - ew * s) / 2,
                        top + cell[1] * (ch + gap) + (ch - eh * s) / 2);
                if (side.rotate180) m.postRotate(180, bmp.getWidth() / 2f, bmp.getHeight() / 2f);

                RectF area = new RectF(0, 0, pw, ph);
                m.mapRect(area);
                Rect clip = new Rect();
                area.round(clip);
                if (!clip.intersect(0, 0, bmp.getWidth(), bmp.getHeight())) continue;
                page.render(bmp, clip, m, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                if (o.gray || o.saveInk) filter(clip);
                if (o.numbers) {
                    Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                    p.setColor(Color.BLACK);
                    p.setTextAlign(Paint.Align.CENTER);
                    p.setTextSize(strip * 0.55f);
                    Canvas c = new Canvas(bmp);
                    c.concat(m);
                    c.drawText(String.valueOf(global + 1), pw / 2, ph + strip * 0.72f, p);
                }
            }
        }
    }

    private void filter(Rect r) {
        int w = r.width();
        boolean invert = false;
        if (o.saveInk) {
            long sum = 0;
            int n = 0;
            int step = Math.max(1, Math.min(w, r.height()) / 60);
            for (int y = r.top; y < r.bottom; y += step)
                for (int x = r.left; x < r.right; x += step, n++) sum += InkFilter.luma(bmp.getPixel(x, y));
            invert = n > 0 && sum / n < 105; // trang nền tối
        }
        for (int y = r.top; y < r.bottom; y += 32) {
            int h = Math.min(32, r.bottom - y);
            bmp.getPixels(row, 0, w, r.left, y, w, h);
            InkFilter.apply(row, w * h, o.gray, invert, o.saveInk);
            bmp.setPixels(row, 0, w, r.left, y, w, h);
        }
    }

    private PdfRenderer.Page open(int global) throws IOException {
        int part = PrintPlan.partOf(global, o.doc.starts());
        if (part != openPart) {
            closePdf();
            fd = ParcelFileDescriptor.open(o.doc.parts.get(part).file, ParcelFileDescriptor.MODE_READ_ONLY);
            pdf = new PdfRenderer(fd);
            openPart = part;
        }
        return pdf.openPage(global - o.doc.starts()[part]);
    }

    private void closePdf() throws IOException {
        if (pdf != null) pdf.close(); // đóng luôn fd
        pdf = null;
        openPart = -1;
    }

    @Override
    public void close() throws IOException {
        closePdf();
        bmp.recycle();
    }
}
