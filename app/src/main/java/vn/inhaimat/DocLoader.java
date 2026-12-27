package vn.inhaimat;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

/** Mọi nguồn (PDF, ảnh, trang in thử) đều quy về một file PDF trong cache. */
final class DocLoader {
    private DocLoader() {}

    static final class Doc {
        File file;
        String name;
        int pageCount;
        boolean landscape;
        Bitmap thumb;
    }

    static Doc load(Context c, List<Uri> uris) throws IOException {
        Uri first = uris.get(0);
        String type = c.getContentResolver().getType(first);
        boolean image = uris.size() > 1 || (type != null && type.startsWith("image/"));
        // Tên mới mỗi lần để lượt in đang chạy không bị ghi đè file.
        File f = File.createTempFile("doc", ".pdf", c.getCacheDir());
        try {
            if (image) imagesToPdf(c, uris, f);
            else copy(c, first, f);
            return open(f, image && uris.size() > 1 ? uris.size() + " ảnh" : displayName(c, first));
        } catch (IOException | RuntimeException e) {
            f.delete();
            throw e;
        }
    }

    /** 2 tờ in thử: trước 1, sau 1, trước 2, sau 2. */
    static Doc testDoc(Context c) throws IOException {
        File f = File.createTempFile("test", ".pdf", c.getCacheDir());
        PdfDocument d = new PdfDocument();
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < 4; i++) {
            PdfDocument.Page page = d.startPage(new PdfDocument.PageInfo.Builder(595, 842, i + 1).create());
            Canvas cv = page.getCanvas();
            p.setColor(Color.BLACK);
            p.setTextSize(26);
            cv.drawText("▲ ĐẦU TRANG ▲", 297, 90, p);
            p.setTextSize(46);
            cv.drawText(i % 2 == 0 ? "MẶT TRƯỚC" : "MẶT SAU", 297, 340, p);
            p.setTextSize(180);
            cv.drawText(String.valueOf(i / 2 + 1), 297, 540, p);
            d.finishPage(page);
        }
        try (OutputStream out = new FileOutputStream(f)) {
            d.writeTo(out);
        } finally {
            d.close();
        }
        return open(f, "Trang in thử");
    }

    private static Doc open(File f, String name) throws IOException {
        try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer r = new PdfRenderer(fd)) {
            Doc d = new Doc();
            d.file = f;
            d.name = name;
            d.pageCount = r.getPageCount();
            if (d.pageCount == 0) throw new IOException("file không có trang nào");
            try (PdfRenderer.Page p = r.openPage(0)) {
                d.landscape = p.getWidth() > p.getHeight();
                float s = 600f / Math.max(p.getWidth(), p.getHeight());
                d.thumb = Bitmap.createBitmap(Math.max(1, Math.round(p.getWidth() * s)),
                        Math.max(1, Math.round(p.getHeight() * s)), Bitmap.Config.ARGB_8888);
                d.thumb.eraseColor(Color.WHITE);
                p.render(d.thumb, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            }
            return d;
        } catch (SecurityException e) {
            throw new IOException("PDF có mật khẩu. Hãy bỏ mật khẩu rồi thử lại.");
        }
    }

    private static void copy(Context c, Uri uri, File f) throws IOException {
        try (InputStream in = c.getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(f)) {
            if (in == null) throw new IOException("không mở được file");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private static void imagesToPdf(Context c, List<Uri> uris, File f) throws IOException {
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(f))) {
            JpegPdfWriter w = new JpegPdfWriter(out);
            for (Uri u : uris) {
                // ImageDecoder tự xoay ảnh theo EXIF.
                Bitmap src = ImageDecoder.decodeBitmap(
                        ImageDecoder.createSource(c.getContentResolver(), u), (dec, info, s) -> {
                            dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                            int big = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                            if (big > 3300) dec.setTargetSampleSize((big + 3299) / 3300);
                        });
                // Nền trắng cho ảnh PNG trong suốt.
                Bitmap b = Bitmap.createBitmap(src.getWidth(), src.getHeight(), Bitmap.Config.ARGB_8888);
                b.eraseColor(Color.WHITE);
                new Canvas(b).drawBitmap(src, 0, 0, null);
                src.recycle();
                ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
                b.compress(Bitmap.CompressFormat.JPEG, 94, jpeg);
                double s = 842.0 / Math.max(b.getWidth(), b.getHeight());
                w.addPage(b.getWidth() * s, b.getHeight() * s, jpeg.toByteArray(), b.getWidth(), b.getHeight());
                b.recycle();
            }
            w.finish();
        }
    }

    private static String displayName(Context c, Uri u) {
        try (Cursor q = c.getContentResolver().query(u,
                new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (q != null && q.moveToFirst() && q.getString(0) != null) return q.getString(0);
        } catch (RuntimeException ignored) {
            // Một số app chia sẻ file không cho hỏi tên.
        }
        return "Tài liệu";
    }
}
