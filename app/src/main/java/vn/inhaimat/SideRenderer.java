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
import java.util.Arrays;
import java.util.function.BooleanSupplier;

/**
 * Vẽ mặt giấy thành ảnh. Chỉ dùng cho bản xem trước, khi cần xử lý màu,
 * hoặc khi file gốc không sắp trang trực tiếp được.
 * Ảnh được vẽ từng dải ngang để in 600 dpi mà không tràn RAM.
 */
final class SideRenderer implements Closeable {
    private static final int BAND_PIXELS = 4_000_000;
    private static final int OVERLAP = 2; // chồng 2 dòng để không lộ đường nối

    private final Layout o;
    private final double W, H, margin, scale;
    private final int pxW, pxH, step, quality;
    private final Bitmap bmp;
    private final int[] row;
    private final ByteArrayOutputStream jpeg = new ByteArrayOutputStream();

    private int openPart = -1;
    private PdfRenderer pdf;

    /** margin tính bằng point. */
    SideRenderer(Layout o, double margin, double dpi, int quality) {
        this.o = o;
        W = o.W;
        H = o.H;
        this.margin = margin;
        this.quality = quality;
        scale = dpi / 72;
        pxW = (int) Math.round(W * scale);
        pxH = (int) Math.round(H * scale);
        step = Math.min(pxH, Math.max(64, BAND_PIXELS / pxW));
        bmp = Bitmap.createBitmap(pxW, Math.min(pxH, step + OVERLAP), Bitmap.Config.ARGB_8888);
        row = new int[pxW * 32];
    }

    void write(JpegPdfWriter out, PrintPlan.Side side) throws IOException {
        out.beginPage(W, H);
        if (!side.blank()) {
            boolean[] invert = darkPages(side);
            for (int y = 0; y < pxH; y += step) {
                drawBand(side, y, invert);
                jpeg.reset();
                bmp.compress(Bitmap.CompressFormat.JPEG, quality, jpeg);
                double h = bmp.getHeight() / scale;
                out.addImage(jpeg.toByteArray(), pxW, bmp.getHeight(), 0, H - y / scale - h, W, h);
            }
        }
        out.endPage();
    }

    int width() {
        return pxW;
    }

    int height() {
        return pxH;
    }

    /** Vẽ một mặt rồi đưa từng dòng thang xám cho máy in. Trả về false nếu bị huỷ. */
    boolean rows(PrintPlan.Side side, RasterWriter out, BooleanSupplier cancelled) throws IOException {
        byte[] gray = new byte[pxW];
        boolean blank = side.blank();
        if (blank) Arrays.fill(gray, (byte) 255);
        boolean[] invert = darkPages(side);
        for (int y = 0; y < pxH; y += step) {
            if (cancelled.getAsBoolean()) return false;
            if (!blank) drawBand(side, y, invert);
            int count = Math.min(step, pxH - y);
            for (int r = 0; r < count; r += 32) {
                int h = Math.min(32, count - r);
                if (!blank) bmp.getPixels(row, 0, pxW, 0, r, pxW, h);
                for (int i = 0; i < h; i++) {
                    if (!blank) {
                        for (int x = 0; x < pxW; x++) gray[x] = (byte) InkFilter.luma(row[i * pxW + x]);
                    }
                    out.row(gray, 0);
                }
            }
        }
        return true;
    }

    private boolean[] darkPages(PrintPlan.Side side) throws IOException {
        boolean[] invert = new boolean[side.pages.length];
        if (o.saveInk) {
            for (int k = 0; k < invert.length; k++) invert[k] = side.pages[k] >= 0 && isDark(side.pages[k]);
        }
        return invert;
    }

    private void drawBand(PrintPlan.Side side, int bandY, boolean[] invert) throws IOException {
        bmp.eraseColor(Color.WHITE);
        for (int k = 0; k < side.pages.length; k++) {
            int global = side.pages[k];
            if (global < 0) continue;
            try (PdfRenderer.Page page = open(global)) {
                float pw = page.getWidth();
                float ph = page.getHeight();
                double[] keep = o.box(global, pw, ph);
                double[] a = Placer.mul(Placer.mul(new double[] {scale, 0, 0, scale, 0, -bandY},
                        Placer.place(o, side, k, keep[2], keep[3], pw > ph, margin)),
                        new double[] {1, 0, 0, 1, -keep[0], -keep[1]});
                Matrix m = new Matrix();
                m.setValues(new float[] {(float) a[0], (float) a[2], (float) a[4],
                        (float) a[1], (float) a[3], (float) a[5], 0, 0, 1});
                RectF area = new RectF((float) keep[0], (float) keep[1],
                        (float) (keep[0] + keep[2]), (float) (keep[1] + keep[3]));
                m.mapRect(area);
                Rect clip = new Rect();
                area.round(clip);
                if (clip.intersect(0, 0, bmp.getWidth(), bmp.getHeight())) {
                    page.render(bmp, clip, m, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                    if (o.gray || o.saveInk) filter(clip, invert[k]);
                }
                if (o.numbers) {
                    float strip = (float) Placer.strip(o, keep[2], keep[3]);
                    Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                    p.setColor(Color.BLACK);
                    p.setTextAlign(Paint.Align.CENTER);
                    p.setTextSize(strip * 0.55f);
                    Canvas c = new Canvas(bmp);
                    c.concat(m);
                    c.drawText(String.valueOf(global + 1), (float) (keep[0] + keep[2] / 2),
                            (float) (keep[1] + keep[3] + strip * 0.72), p);
                }
            }
        }
    }

    /** Xem trang có phải nền tối không, bằng một bản vẽ thu nhỏ. */
    private boolean isDark(int global) throws IOException {
        Bitmap b = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.WHITE);
        try (PdfRenderer.Page page = open(global)) {
            page.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
        }
        int[] px = new int[80 * 80];
        b.getPixels(px, 0, 80, 0, 0, 80, 80);
        b.recycle();
        long sum = 0;
        for (int c : px) sum += InkFilter.luma(c);
        return sum / px.length < 105;
    }

    private void filter(Rect r, boolean invert) {
        int w = r.width();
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
            pdf = new PdfRenderer(ParcelFileDescriptor.open(o.doc.parts.get(part).file,
                    ParcelFileDescriptor.MODE_READ_ONLY));
            openPart = part;
        }
        return pdf.openPage(global - o.doc.starts()[part]);
    }

    private void closePdf() {
        if (pdf != null) pdf.close(); // đóng luôn file
        pdf = null;
        openPart = -1;
    }

    @Override
    public void close() {
        closePdf();
        bmp.recycle();
    }
}
