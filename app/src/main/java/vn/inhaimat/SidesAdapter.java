package vn.inhaimat;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** Đưa cho hệ thống in Android đúng những mặt giấy cần in ở lượt này. */
final class SidesAdapter extends PrintDocumentAdapter {
    private static final double MAX_PIXELS = 12_000_000; // khoảng A4 ở 350 dpi, tránh tràn RAM

    private final File pdf;
    private final String title;
    private final List<PrintPlan.Side> sides;
    private final int nUp;
    private final boolean docLandscape;
    private final boolean useMargins;
    private final Runnable onDone;
    private final Handler main = new Handler(Looper.getMainLooper());

    private volatile PrintAttributes attrs;
    private volatile boolean preview;

    SidesAdapter(File pdf, String title, List<PrintPlan.Side> sides, int nUp,
                 boolean docLandscape, boolean useMargins, Runnable onDone) {
        this.pdf = pdf;
        this.title = title;
        this.sides = sides;
        this.nUp = nUp;
        this.docLandscape = docLandscape;
        this.useMargins = useMargins;
        this.onDone = onDone;
    }

    @Override
    public void onLayout(PrintAttributes oldAttrs, PrintAttributes newAttrs, CancellationSignal cancel,
                         LayoutResultCallback callback, Bundle extras) {
        if (cancel.isCanceled()) {
            callback.onLayoutCancelled();
            return;
        }
        attrs = newAttrs;
        preview = extras != null && extras.getBoolean(EXTRA_PRINT_PREVIEW, false);
        callback.onLayoutFinished(new PrintDocumentInfo.Builder(title)
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .setPageCount(sides.size())
                .build(), true);
    }

    @Override
    public void onWrite(PageRange[] ranges, ParcelFileDescriptor dest, CancellationSignal cancel,
                        WriteResultCallback callback) {
        PrintAttributes a = attrs;
        boolean isPreview = preview;
        new Thread(() -> {
            try {
                PageRange[] written = write(ranges, dest, cancel, a, isPreview);
                main.post(() -> {
                    if (written == null) callback.onWriteCancelled();
                    else callback.onWriteFinished(written);
                });
            } catch (Exception | OutOfMemoryError e) {
                main.post(() -> callback.onWriteFailed("Không tạo được trang in: " + e.getMessage()));
            }
        }, "write-print").start();
    }

    @Override
    public void onFinish() {
        main.post(onDone);
    }

    private PageRange[] write(PageRange[] ranges, ParcelFileDescriptor dest, CancellationSignal cancel,
                              PrintAttributes a, boolean isPreview) throws IOException {
        PrintAttributes.MediaSize media = a.getMediaSize() != null
                ? a.getMediaSize().asPortrait() : PrintAttributes.MediaSize.ISO_A4;
        double inW = media.getWidthMils() / 1000.0;
        double inH = media.getHeightMils() / 1000.0;
        double dpi = Math.min(isPreview ? 110 : 300, Math.sqrt(MAX_PIXELS / (inW * inH)));
        int w = (int) Math.round(inW * dpi);
        int h = (int) Math.round(inH * dpi);

        // Lề đối xứng để hai mặt chồng khít lên nhau.
        double marginIn = 0;
        if (useMargins) {
            marginIn = 0.16;
            PrintAttributes.Margins m = a.getMinMargins();
            if (m != null) {
                int mils = Math.max(Math.max(m.getLeftMils(), m.getRightMils()),
                        Math.max(m.getTopMils(), m.getBottomMils()));
                marginIn = Math.min(0.6, Math.max(marginIn, mils / 1000.0));
            }
        }
        float margin = (float) (marginIn * dpi);

        List<PageRange> written = new ArrayList<>();
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        try (ParcelFileDescriptor in = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer renderer = new PdfRenderer(in);
             OutputStream out = new BufferedOutputStream(new FileOutputStream(dest.getFileDescriptor()))) {
            JpegPdfWriter writer = new JpegPdfWriter(out);
            ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
            for (PageRange r : ranges) {
                int from = Math.max(0, r.getStart());
                int to = Math.min(sides.size() - 1, r.getEnd());
                if (from > to) continue;
                for (int i = from; i <= to; i++) {
                    if (cancel.isCanceled()) return null;
                    PrintPlan.Side side = sides.get(i);
                    if (side.pages.length == 0) {
                        writer.addPage(inW * 72, inH * 72, null, 0, 0);
                        continue;
                    }
                    draw(renderer, bmp, side, margin);
                    jpeg.reset();
                    bmp.compress(Bitmap.CompressFormat.JPEG, isPreview ? 80 : 93, jpeg);
                    writer.addPage(inW * 72, inH * 72, jpeg.toByteArray(), w, h);
                }
                written.add(new PageRange(from, to));
            }
            writer.finish();
        } finally {
            bmp.recycle();
        }
        return written.toArray(new PageRange[0]);
    }

    private void draw(PdfRenderer renderer, Bitmap bmp, PrintPlan.Side side, float margin) {
        bmp.eraseColor(Color.WHITE);
        int cols = nUp == 4 ? 2 : 1;
        int rows = nUp == 1 ? 1 : 2;
        float gap = nUp == 1 ? 0 : bmp.getWidth() * 0.02f;
        float cw = (bmp.getWidth() - 2 * margin - gap * (cols - 1)) / cols;
        float ch = (bmp.getHeight() - 2 * margin - gap * (rows - 1)) / rows;
        boolean landscape = PrintPlan.viewLandscape(docLandscape, nUp);

        for (int k = 0; k < side.pages.length; k++) {
            int[] cell = PrintPlan.cell(k, nUp, landscape);
            try (PdfRenderer.Page page = renderer.openPage(side.pages[k])) {
                float pw = page.getWidth();
                float ph = page.getHeight();
                boolean turn = (pw > ph) != (cw > ch);
                float ew = turn ? ph : pw;
                float eh = turn ? pw : ph;
                float s = Math.min(cw / ew, ch / eh);
                Matrix m = new Matrix();
                m.setScale(s, s);
                if (turn) {
                    m.postRotate(90);
                    m.postTranslate(ph * s, 0);
                }
                m.postTranslate(margin + cell[0] * (cw + gap) + (cw - ew * s) / 2,
                        margin + cell[1] * (ch + gap) + (ch - eh * s) / 2);
                if (side.rotate180) m.postRotate(180, bmp.getWidth() / 2f, bmp.getHeight() / 2f);
                page.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
            }
        }
    }
}
