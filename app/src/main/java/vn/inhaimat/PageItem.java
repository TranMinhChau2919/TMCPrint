package vn.inhaimat;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.IOException;

/** Một trang trong màn hình sắp xếp: trang nào của file nào, xoay bao nhiêu, giữ phần nào. */
final class PageItem {
    final File file;
    final int index;
    final int rotation;  // xoay thêm theo chiều kim đồng hồ
    final float[] crop;  // {trái, trên, phải, dưới} theo tỉ lệ, tính trước khi xoay thêm
    final String name;   // tên tài liệu gốc

    PageItem(File file, int index, int rotation, float[] crop, String name) {
        this.file = file;
        this.index = index;
        this.rotation = rotation;
        this.crop = crop;
        this.name = name;
    }

    static PageItem whole(File file, int index, String name) {
        return new PageItem(file, index, 0, new float[] {0, 0, 1, 1}, name);
    }

    PageItem turned() {
        return new PageItem(file, index, (rotation + 90) % 360, crop, name);
    }

    /** Giữ lại một phần, khung tính theo trang như đang nhìn thấy. */
    PageItem part(float[] shown) {
        float[] a = back(shown[0], shown[1]), b = back(shown[2], shown[3]);
        float w = crop[2] - crop[0], h = crop[3] - crop[1];
        return new PageItem(file, index, rotation, new float[] {
                crop[0] + Math.min(a[0], b[0]) * w, crop[1] + Math.min(a[1], b[1]) * h,
                crop[0] + Math.max(a[0], b[0]) * w, crop[1] + Math.max(a[1], b[1]) * h}, name);
    }

    private float[] back(float x, float y) {
        switch (rotation) {
            case 90: return new float[] {y, 1 - x};
            case 180: return new float[] {1 - x, 1 - y};
            case 270: return new float[] {1 - y, x};
            default: return new float[] {x, y};
        }
    }

    /** Kích thước trang như đang nhìn thấy, tính bằng point. */
    double[] size() throws IOException {
        try (PdfRenderer r = new PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY));
             PdfRenderer.Page p = r.openPage(index)) {
            double w = (crop[2] - crop[0]) * p.getWidth(), h = (crop[3] - crop[1]) * p.getHeight();
            return rotation % 180 == 0 ? new double[] {w, h} : new double[] {h, w};
        }
    }

    /** scale: điểm ảnh trên mỗi point. longSide > 0 thì vẽ vừa cạnh dài đó thay cho scale. */
    Bitmap render(double scale, int longSide) throws IOException {
        try (PdfRenderer r = new PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY));
             PdfRenderer.Page p = r.openPage(index)) {
            double w = (crop[2] - crop[0]) * p.getWidth(), h = (crop[3] - crop[1]) * p.getHeight();
            double s = longSide > 0 ? longSide / Math.max(w, h) : scale;
            s = Math.min(s, Math.sqrt(12_000_000 / (w * h))); // tránh tràn RAM
            Bitmap b = Bitmap.createBitmap(Math.max(1, (int) Math.round(w * s)), Math.max(1, (int) Math.round(h * s)),
                    Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.WHITE);
            Matrix m = new Matrix();
            m.setScale((float) s, (float) s);
            m.postTranslate((float) (-crop[0] * p.getWidth() * s), (float) (-crop[1] * p.getHeight() * s));
            p.render(b, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            if (rotation == 0) return b;
            Matrix t = new Matrix();
            t.setRotate(rotation);
            Bitmap turned = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), t, true);
            if (turned != b) b.recycle();
            return turned;
        }
    }
}
