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

import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Mọi nguồn (PDF, ảnh, trang in thử) đều quy về một file PDF trong cache. */
final class DocLoader {
    private DocLoader() {}

    /** Một file trong tài liệu. */
    static final class Part {
        File file;
        String name;
        int pageCount;
    }

    /** Một hoặc nhiều file ghép lại, trang được đánh số liên tục. */
    static final class Doc {
        final List<Part> parts = new ArrayList<>();
        int pageCount;
        boolean landscape;
        int width;       // bề ngang trang đầu khi để đứng, point
        Bitmap thumb;
        boolean exact;   // phải in đúng kích thước thật
        float[][] crop;  // khung cắt lề, null nếu chưa đo
        private int[] starts = {0};

        int[] starts() {
            return starts;
        }

        String name() {
            return parts.size() == 1 ? parts.get(0).name : parts.get(0).name + " và " + (parts.size() - 1) + " file khác";
        }

        private void add(Part p) {
            starts = Arrays.copyOf(starts, parts.size() + 1);
            starts[parts.size()] = pageCount;
            parts.add(p);
            pageCount += p.pageCount;
        }
    }

    static final class NeedPassword extends IOException {
        NeedPassword(String name) {
            super(name);
        }
    }

    /** before khác null: nối thêm vào sau tài liệu đang mở. Ảnh liền nhau gộp thành một phần. */
    static Doc load(Context c, Doc before, List<Uri> uris, String title, String password) throws IOException {
        Doc d = new Doc();
        if (before != null) {
            for (Part p : before.parts) d.add(p);
            d.landscape = before.landscape;
            d.width = before.width;
            d.thumb = before.thumb;
        }
        List<File> made = new ArrayList<>();
        try {
            for (int i = 0; i < uris.size(); ) {
                // Tên mới mỗi lần để lượt in đang chạy không bị ghi đè file.
                File f = File.createTempFile("doc", ".pdf", c.getCacheDir());
                made.add(f);
                int end = i;
                while (end < uris.size() && isImage(c, uris.get(end))) end++;
                if (end > i) {
                    imagesToPdf(c, uris.subList(i, end), f);
                    append(d, f, title != null ? title : end - i > 1 ? (end - i) + " ảnh" : displayName(c, uris.get(i)));
                    i = end;
                } else {
                    copy(c, uris.get(i), f);
                    String name = title != null ? title : displayName(c, uris.get(i));
                    try {
                        append(d, f, name);
                    } catch (NeedPassword e) {
                        if (password == null) throw e;
                        unlock(f, name, password);
                        append(d, f, name);
                    }
                    i++;
                }
            }
            return d;
        } catch (IOException | RuntimeException e) {
            for (File f : made) f.delete();
            throw e;
        }
    }

    private static void unlock(File f, String name, String password) throws IOException {
        File open = new File(f.getPath() + ".open");
        try (PDDocument d = PDDocument.load(f, password)) {
            d.setAllSecurityToBeRemoved(true);
            d.save(open);
        } catch (InvalidPasswordException e) {
            throw new NeedPassword(name);
        }
        Files.move(open.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    private static boolean isImage(Context c, Uri u) {
        if ("file".equals(u.getScheme())) return !String.valueOf(u.getPath()).toLowerCase(Locale.ROOT).endsWith(".pdf");
        String type = c.getContentResolver().getType(u);
        return type != null && type.startsWith("image/");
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
        Doc doc = new Doc();
        append(doc, f, "Trang in thử");
        return doc;
    }

    static void append(Doc d, File f, String name) throws IOException {
        try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer r = new PdfRenderer(fd)) {
            Part part = new Part();
            part.file = f;
            part.name = name;
            part.pageCount = r.getPageCount();
            if (part.pageCount == 0) throw new IOException("0 trang");
            if (d.parts.isEmpty()) {
                try (PdfRenderer.Page p = r.openPage(0)) {
                    d.landscape = p.getWidth() > p.getHeight();
                    d.width = Math.min(p.getWidth(), p.getHeight());
                    float s = 600f / Math.max(p.getWidth(), p.getHeight());
                    d.thumb = Bitmap.createBitmap(Math.max(1, Math.round(p.getWidth() * s)),
                            Math.max(1, Math.round(p.getHeight() * s)), Bitmap.Config.ARGB_8888);
                    d.thumb.eraseColor(Color.WHITE);
                    p.render(d.thumb, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                }
            }
            d.add(part);
        } catch (SecurityException e) {
            throw new NeedPassword(name);
        } catch (IOException e) {
            throw new IOException(name + " bị hỏng, trống hoặc không phải PDF, ảnh", e);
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
                // Ảnh từ mặt kính máy in: chép thẳng dữ liệu, giữ đủ nét và đúng cỡ thật.
                Matcher m = Pattern.compile("-(\\d+)dpi\\.jpg$").matcher(String.valueOf(u.getPath()));
                if ("file".equals(u.getScheme()) && m.find()) {
                    byte[] raw = Files.readAllBytes(new File(u.getPath()).toPath());
                    int[] size = JpegPdfWriter.info(raw);
                    if (size != null) {
                        double pt = 72.0 / Integer.parseInt(m.group(1));
                        w.beginPage(size[0] * pt, size[1] * pt);
                        w.addImage(raw, size[0], size[1], size[2], 0, 0, size[0] * pt, size[1] * pt);
                        w.endPage();
                        continue;
                    }
                }
                // ImageDecoder tự xoay ảnh theo EXIF.
                Bitmap src = ImageDecoder.decodeBitmap(
                        "file".equals(u.getScheme()) ? ImageDecoder.createSource(new File(u.getPath()))
                                : ImageDecoder.createSource(c.getContentResolver(), u), (dec, info, s) -> {
                            dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                            int big = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                            if (big > 6600) dec.setTargetSampleSize((big + 6599) / 6600);
                        });
                // Nền trắng cho ảnh PNG trong suốt.
                Bitmap b = Bitmap.createBitmap(src.getWidth(), src.getHeight(), Bitmap.Config.ARGB_8888);
                b.eraseColor(Color.WHITE);
                new Canvas(b).drawBitmap(src, 0, 0, null);
                src.recycle();
                ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
                b.compress(Bitmap.CompressFormat.JPEG, 94, jpeg);
                double s = 842.0 / Math.max(b.getWidth(), b.getHeight());
                w.beginPage(b.getWidth() * s, b.getHeight() * s);
                w.addImage(jpeg.toByteArray(), b.getWidth(), b.getHeight(), 0, 0, b.getWidth() * s, b.getHeight() * s);
                w.endPage();
                b.recycle();
            }
            w.finish();
        }
    }

    private static String displayName(Context c, Uri u) {
        if ("file".equals(u.getScheme())) return u.getLastPathSegment();
        try (Cursor q = c.getContentResolver().query(u,
                new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (q != null && q.moveToFirst() && q.getString(0) != null) return q.getString(0);
        } catch (RuntimeException ignored) {
            // Một số app chia sẻ file không cho hỏi tên.
        }
        return "Tài liệu";
    }
}
