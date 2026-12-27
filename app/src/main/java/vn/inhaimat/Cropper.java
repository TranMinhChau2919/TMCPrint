package vn.inhaimat;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;

import java.io.IOException;

/** Đo lề trắng. Mọi trang cùng chiều dùng chung một khung cắt để cỡ chữ đồng đều. */
final class Cropper {
    private Cropper() {}

    static float[][] measure(DocLoader.Doc doc) throws IOException {
        float[][] box = new float[doc.pageCount][];
        boolean[] wide = new boolean[doc.pageCount];
        int n = 0;
        for (DocLoader.Part part : doc.parts) {
            try (PdfRenderer r = new PdfRenderer(ParcelFileDescriptor.open(part.file, ParcelFileDescriptor.MODE_READ_ONLY))) {
                for (int i = 0; i < part.pageCount; i++, n++) {
                    try (PdfRenderer.Page p = r.openPage(i)) {
                        wide[n] = p.getWidth() > p.getHeight();
                        float s = 500f / Math.max(p.getWidth(), p.getHeight());
                        int w = Math.max(1, Math.round(p.getWidth() * s));
                        int h = Math.max(1, Math.round(p.getHeight() * s));
                        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                        b.eraseColor(Color.WHITE);
                        p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        int[] px = new int[w * h];
                        b.getPixels(px, 0, w, 0, 0, w, h);
                        b.recycle();
                        box[n] = ink(px, w, h);
                    }
                }
            }
        }
        return union(box, wide);
    }

    /** Khung bao phần có mực, theo tỉ lệ 0..1. null nếu trang trắng. */
    static float[] ink(int[] px, int w, int h) {
        int l = w, t = h, r = -1, b = -1;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (InkFilter.luma(px[y * w + x]) < 250) {
                    if (x < l) l = x;
                    if (x > r) r = x;
                    if (y < t) t = y;
                    b = y;
                }
            }
        }
        return r < 0 ? null : new float[] {(float) l / w, (float) t / h, (r + 1f) / w, (b + 1f) / h};
    }

    static float[][] union(float[][] box, boolean[] wide) {
        float[][] sum = new float[2][];
        for (int i = 0; i < box.length; i++) {
            if (box[i] == null || full(box[i])) continue;
            int k = wide[i] ? 1 : 0;
            if (sum[k] == null) sum[k] = box[i].clone();
            else {
                sum[k][0] = Math.min(sum[k][0], box[i][0]);
                sum[k][1] = Math.min(sum[k][1], box[i][1]);
                sum[k][2] = Math.max(sum[k][2], box[i][2]);
                sum[k][3] = Math.max(sum[k][3], box[i][3]);
            }
        }
        float pad = 0.008f;
        for (float[] s : sum) {
            if (s == null) continue;
            s[0] = Math.max(0, s[0] - pad);
            s[1] = Math.max(0, s[1] - pad);
            s[2] = Math.min(1, s[2] + pad);
            s[3] = Math.min(1, s[3] + pad);
        }
        float[][] out = new float[box.length][];
        for (int i = 0; i < box.length; i++) {
            float[] s = sum[wide[i] ? 1 : 0];
            // Trang bìa in tràn lề thì giữ nguyên.
            out[i] = s == null || (box[i] != null && full(box[i])) ? new float[] {0, 0, 1, 1} : s;
        }
        return out;
    }

    private static boolean full(float[] b) {
        return (b[2] - b[0]) * (b[3] - b[1]) > 0.95f;
    }
}
