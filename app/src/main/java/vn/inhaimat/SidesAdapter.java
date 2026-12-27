package vn.inhaimat;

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
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** Đưa cho hệ thống in Android đúng những mặt giấy cần in ở lượt này. */
final class SidesAdapter extends PrintDocumentAdapter {
    static final double SAFE_MARGIN_IN = 0.16; // khoảng 4 mm

    private final Layout layout;
    private final String title;
    private final List<PrintPlan.Side> sides;
    private final Runnable onDone;
    private final Handler main = new Handler(Looper.getMainLooper());

    private volatile PrintAttributes attrs;
    private volatile boolean preview;

    SidesAdapter(Layout layout, String title, List<PrintPlan.Side> sides, Runnable onDone) {
        this.layout = layout;
        this.title = title;
        this.sides = sides;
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
        // Lề đối xứng để hai mặt chồng khít lên nhau.
        double margin = 0;
        if (layout.margins) {
            margin = SAFE_MARGIN_IN;
            PrintAttributes.Margins m = a.getMinMargins();
            if (m != null) {
                int mils = Math.max(Math.max(m.getLeftMils(), m.getRightMils()),
                        Math.max(m.getTopMils(), m.getBottomMils()));
                margin = Math.min(0.6, Math.max(margin, mils / 1000.0));
            }
        }
        List<PageRange> written = new ArrayList<>();
        try (SideRenderer renderer = new SideRenderer(layout, media.getWidthMils() / 1000.0,
                media.getHeightMils() / 1000.0, isPreview ? 110 : 300, margin, isPreview ? 80 : 93);
             OutputStream out = new BufferedOutputStream(new FileOutputStream(dest.getFileDescriptor()))) {
            JpegPdfWriter writer = new JpegPdfWriter(out);
            for (PageRange r : ranges) {
                int from = Math.max(0, r.getStart());
                int to = Math.min(sides.size() - 1, r.getEnd());
                if (from > to) continue;
                for (int i = from; i <= to; i++) {
                    if (cancel.isCanceled()) return null;
                    renderer.write(writer, sides.get(i));
                }
                written.add(new PageRange(from, to));
            }
            writer.finish();
        }
        return written.toArray(new PageRange[0]);
    }
}
