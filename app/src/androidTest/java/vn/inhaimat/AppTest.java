package vn.inhaimat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.CompoundButton;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.android.material.button.MaterialButtonToggleGroup;

import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDPage;
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream;
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle;
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font;
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission;
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import com.tom_roush.pdfbox.text.PDFTextStripper;

import org.json.JSONObject;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@RunWith(AndroidJUnit4.class)
public class AppTest {
    @Before
    public void startFromDefaults() {
        MainActivity.remember = false;
    }

    private final Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();

    /** Mỗi trang có ô đen ở góc trên bên trái. */
    private File pdf(int pages, int w, int h, int background) throws Exception {
        File f = File.createTempFile("unit", ".pdf", c.getFilesDir());
        PdfDocument d = new PdfDocument();
        for (int i = 0; i < pages; i++) {
            PdfDocument.Page p = d.startPage(new PdfDocument.PageInfo.Builder(w, h, i + 1).create());
            Paint paint = new Paint();
            paint.setColor(background);
            p.getCanvas().drawRect(0, 0, w, h, paint);
            paint.setColor(Color.BLACK);
            p.getCanvas().drawRect(0, 0, 120, 120, paint);
            d.finishPage(p);
        }
        try (OutputStream o = new FileOutputStream(f)) {
            d.writeTo(o);
        }
        d.close();
        return f;
    }

    private Layout layout(File... files) throws Exception {
        Layout l = new Layout();
        l.doc = new DocLoader.Doc();
        for (File f : files) DocLoader.append(l.doc, f, f.getName());
        return l;
    }

    /** Vẽ bằng cả hai cách, bảo đảm vị trí khớp nhau, rồi trả về bản giữ chữ gốc. */
    private Bitmap[] render(Layout l, List<PrintPlan.Side> sides) throws Exception {
        Bitmap[] images = open(make(l, sides, true));
        if (l.saveInk || l.gray) return images;
        File f = File.createTempFile("vec", ".pdf", c.getFilesDir());
        assertTrue(VectorWriter.write(l, sides, 0, f, () -> false, n -> {}));
        Bitmap[] vector = open(f);
        assertEquals(images.length, vector.length);
        for (int i = 0; i < images.length; i++) {
            long diff = 0;
            for (int y = 0; y < 842; y += 3) for (int x = 0; x < 595; x += 3)
                diff += Math.abs(InkFilter.luma(images[i].getPixel(x, y)) - InkFilter.luma(vector[i].getPixel(x, y)));
            double mean = diff / (842 * 595 / 9.0);
            assertTrue("lech vi tri o mat " + i + ": " + mean, mean < 2);
        }
        return vector;
    }

    private File make(Layout l, List<PrintPlan.Side> sides, boolean asImages) throws Exception {
        File f = File.createTempFile("out", ".pdf", c.getFilesDir());
        try (OutputStream o = new FileOutputStream(f)) {
            assertTrue(PdfSaver.write(l, sides, 0, asImages, c.getCacheDir(), o,
                    () -> false, n -> {}));
        }
        return f;
    }

    private Bitmap[] open(File f) throws Exception {
        try (PdfRenderer r = new PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY))) {
            Bitmap[] out = new Bitmap[r.getPageCount()];
            for (int i = 0; i < out.length; i++) {
                out[i] = Bitmap.createBitmap(595, 842, Bitmap.Config.ARGB_8888);
                out[i].eraseColor(Color.WHITE);
                try (PdfRenderer.Page p = r.openPage(i)) {
                    p.render(out[i], null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                }
            }
            return out;
        }
    }

    private static void dark(Bitmap b, int x, int y) {
        assertTrue("phai toi " + x + "," + y, InkFilter.luma(b.getPixel(x, y)) < 60);
    }

    private static void light(Bitmap b, int x, int y) {
        assertTrue("phai sang " + x + "," + y, InkFilter.luma(b.getPixel(x, y)) > 200);
    }

    private static List<Integer> all(Layout l) {
        return PrintPlan.parseRange("", l.doc.pageCount);
    }

    @Test
    public void bookletTurnsPagesClockwise() throws Exception {
        Layout l = layout(pdf(5, 595, 842, Color.WHITE));
        l.nUp = 2;
        l.viewLandscape = true;
        l.longEdge = false;
        Bitmap[] b = render(l, PrintPlan.booklet(all(l)));
        assertEquals(4, b.length);
        // Tờ 1 mặt trước: ô trên trống, ô dưới là trang 1, góc trên-trái của trang nằm ở mép phải giấy.
        light(b[0], 570, 20);
        dark(b[0], 570, 450);
        light(b[0], 30, 450);
        // Mặt sau tờ 1: trang 2 ở trên.
        dark(b[1], 570, 20);
        light(b[1], 570, 450);
    }

    @Test
    public void rotateGutterAndNumbers() throws Exception {
        Layout l = layout(pdf(2, 595, 842, Color.WHITE));
        List<PrintPlan.Side> s = PrintPlan.sides(all(l), l.doc.starts(), 1, true, true);
        Bitmap[] b = render(l, PrintPlan.backs(s, false, true));
        dark(b[0], 570, 820); // xoay 180°: góc trên-trái xuống dưới-phải
        light(b[0], 20, 20);

        l.gutter = true;
        b = render(l, s);
        light(b[0], 15, 60); // lề gáy bên trái ở mặt trước
        dark(b[0], 60, 60);
        dark(b[1], 15, 60);  // mặt sau chừa bên phải

        l.gutter = false;
        l.numbers = true;
        b = render(l, s);
        boolean ink = false;
        for (int x = 270; x < 325; x++) for (int y = 815; y < 842; y++) ink |= InkFilter.luma(b[0].getPixel(x, y)) < 120;
        assertTrue("phai co so trang", ink);
    }

    @Test
    public void mergeAndSaveInk() throws Exception {
        Layout l = layout(pdf(3, 595, 842, Color.WHITE), pdf(2, 595, 842, Color.rgb(20, 30, 80)));
        assertEquals(5, l.doc.pageCount);
        l.saveInk = true;
        Bitmap[] b = render(l, PrintPlan.sides(all(l), l.doc.starts(), 1, true, true));
        assertEquals(6, b.length); // có một mặt trắng để file 2 sang tờ mới
        dark(b[0], 40, 40);        // trang nền sáng giữ nguyên
        light(b[3], 40, 40);       // mặt trắng
        light(b[4], 300, 500);     // nền tối thành nền sáng
    }

    @Test
    public void keepsTextSharp() throws Exception {
        PDFBoxResourceLoader.init(c);
        // File gốc có chữ, một trang bị xoay và có khung cắt lệch gốc toạ độ.
        File src = File.createTempFile("text", ".pdf", c.getFilesDir());
        try (PDDocument d = new PDDocument()) {
            for (int rotation = 0; rotation < 360; rotation += 90) {
                PDPage p = new PDPage(new PDRectangle(0, 0, 700, 900));
                p.setCropBox(new PDRectangle(40, 30, 595, 842));
                p.setRotation(rotation);
                d.addPage(p);
                try (PDPageContentStream s = new PDPageContentStream(d, p)) {
                    s.addRect(60, 700, 200, 150);
                    s.fill();
                    s.beginText();
                    s.setFont(PDType1Font.HELVETICA, 14);
                    s.newLineAtOffset(100, 400);
                    s.showText("Equation" + rotation);
                    s.endText();
                }
            }
            d.save(src);
        }
        Layout l = layout(src);
        for (int nUp : new int[] {1, 2, 4}) {
            l.nUp = nUp;
            l.viewLandscape = PrintPlan.viewLandscape(l.doc.landscape, nUp);
            l.numbers = nUp == 2;
            List<PrintPlan.Side> s = PrintPlan.sides(all(l), l.doc.starts(), nUp, true, true);
            render(l, s);
            try (PDDocument d = PDDocument.load(make(l, s, false))) {
                String text = new PDFTextStripper().getText(d).replaceAll("\\s", "");
                for (int rotation = 0; rotation < 360; rotation += 90) {
                    assertTrue("mat chu goc: " + text, text.contains("Equation" + rotation));
                }
            }
        }
    }

    /** In thật tới máy in giả (ippeveprinter) chạy trên máy chủ build. */
    @Test
    public void printsDirectly() throws Exception {
        Layout l = layout(pdf(3, 595, 842, Color.WHITE));
        List<PrintPlan.Side> s = PrintPlan.sides(all(l), l.doc.starts(), 1, true, true);
        s.add(new PrintPlan.Side(new int[0], true, false));
        for (int port : new int[] {8631, 8632}) {
            String url = "http://10.0.2.2:" + port + "/ipp/print";
            Ipp.Caps caps = Ipp.query(url);
            assertEquals(port == 8631, caps.urf);
            assertEquals(600, caps.dpi);
boolean two = port == 8632; // 2 mặt x 2 bản cũng là 4 trang
            int id = DirectPrint.print(url, l, two ? s.subList(0, 2) : s, 1, two ? 2 : 1, 0, "Thử in", c.getCacheDir(),
                    () -> false, n -> {});
            assertTrue("khong co so hieu lenh in", id > 0);
            int t = 0;
            while (!Ipp.finished(url, id)) {
                assertTrue("cho qua lau", t++ < 40);
                Thread.sleep(1000);
            }
            assertEquals("", Ipp.trouble(url));
        }
    }

    @Test
    public void cropsWhiteMargins() throws Exception {
        // Ô đen chỉ nằm giữa trang: cắt lề xong phải to ra và chạm gần mép giấy.
        File f = File.createTempFile("crop", ".pdf", c.getFilesDir());
        PdfDocument d = new PdfDocument();
        for (int i = 0; i < 2; i++) {
            PdfDocument.Page p = d.startPage(new PdfDocument.PageInfo.Builder(595, 842, i + 1).create());
            p.getCanvas().drawRect(150, 212, 445, 630, new Paint());
            d.finishPage(p);
        }
        try (OutputStream o = new FileOutputStream(f)) {
            d.writeTo(o);
        }
        d.close();
        Layout l = layout(f);
        l.crop = Cropper.measure(l.doc);
        List<PrintPlan.Side> s = PrintPlan.sides(all(l), l.doc.starts(), 1, true, true);
        Bitmap[] b = render(l, s);
        dark(b[0], 40, 421);
        dark(b[0], 555, 421);
        l.nUp = 2;
        l.viewLandscape = true;
        l.numbers = true;
        render(l, PrintPlan.sides(all(l), l.doc.starts(), 2, true, true));
    }

    /** Đang sắp xếp trang, về màn hình chính rồi bấm lại icon: phải còn nguyên màn hình đó. */
    @Test
    public void iconKeepsWork() throws Exception {
        UiAutomation ui = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        for (File f : TmcPrintService.inbox(c).listFiles()) f.delete();
        java.nio.file.Files.copy(pdf(3, 595, 842, Color.WHITE).toPath(),
                new File(TmcPrintService.inbox(c), "viec.pdf").toPath());
        Intent icon = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClass(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        c.startActivity(icon);
        Thread.sleep(4000);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            assertEquals("viec.pdf", text(MainActivity.live, R.id.fileName));
            MainActivity.live.findViewById(R.id.pages).performClick();
        });
        Thread.sleep(2000);
        assertTrue(windowsHave(ui, "Chạm để chọn"));
        ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
        Thread.sleep(2000);
        assertTrue(!windowsHave(ui, "Chạm để chọn"));
        c.startActivity(new Intent(icon));
        Thread.sleep(2500);
        assertTrue("mat man hinh dang lam", windowsHave(ui, "Chạm để chọn"));

        // Mở file từ app khác: vẫn chỉ một màn hình chính, hiện đúng file mới.
        MainActivity before = MainActivity.live;
        File shared = File.createTempFile("chiase", ".jpg", CaptureActivity.dir(c));
        Bitmap b = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888);
        try (OutputStream o = new FileOutputStream(shared)) {
            b.compress(Bitmap.CompressFormat.JPEG, 90, o);
        }
        Uri u = androidx.core.content.FileProvider.getUriForFile(c, c.getPackageName() + ".files", shared);
        c.startActivity(new Intent(Intent.ACTION_SEND).setClass(c, OpenActivity.class).setType("image/jpeg")
                .putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Thread.sleep(4000);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            assertTrue("tao them man hinh chinh", before == MainActivity.live);
            assertEquals(shared.getName(), text(MainActivity.live, R.id.fileName));
            MainActivity.live.finish();
        });
        Thread.sleep(1500);
    }

    /** Đóng app mở lại vẫn nhớ kiểu in; trang cỡ thật không bị phóng to. */
    @Test
    public void remembersSettings() throws Exception {
        MainActivity.remember = true;
        c.getSharedPreferences("ui", 0).edit().remove("last").commit();
        Intent i = new Intent(c, MainActivity.class);
        try (ActivityScenario<MainActivity> s = ActivityScenario.launch(i)) {
            s.onActivity(a -> {
                ((MaterialButtonToggleGroup) a.findViewById(R.id.nup)).check(R.id.nup4);
                ((CompoundButton) a.findViewById(R.id.numbers)).setChecked(true);
            });
        }
        Thread.sleep(1500);
        try (ActivityScenario<MainActivity> s = ActivityScenario.launch(i)) {
            s.onActivity(a -> {
                assertEquals(R.id.nup4, ((MaterialButtonToggleGroup) a.findViewById(R.id.nup)).getCheckedButtonId());
                assertTrue(((CompoundButton) a.findViewById(R.id.numbers)).isChecked());
            });
        }
        c.getSharedPreferences("ui", 0).edit().remove("last").commit();
        MainActivity.remember = false;

        Layout l = layout(pdf(1, 420, 595, Color.WHITE)); // trang A5 trên giấy A4
        l.exact = true;
        Bitmap b = render(l, PrintPlan.sides(all(l), l.doc.starts(), 1, true, false))[0];
        dark(b, 100, 140);
        light(b, 70, 140);
        light(b, 100, 110);
    }

    /** Máy in nhận xong mà không trả lời: bấm Huỷ phải thoát ngay. */
    @Test
    public void cancelsWhileWaitingForAnswer() throws Exception {
        File data = File.createTempFile("data", ".tmp", c.getCacheDir());
        java.nio.file.Files.write(data.toPath(), new byte[1000]);
        long start = System.currentTimeMillis();
        try {
            Ipp.post("http://10.0.2.2:8633/slow", new byte[10], data, () -> System.currentTimeMillis() - start > 3000);
            fail("phai huy");
        } catch (Ipp.Cancelled e) {
            assertTrue(System.currentTimeMillis() - start < 8000);
        }
        assertEquals(0, DirectPrint.around(c, 1500).size()); // dò mạng không có máy in thì không lỗi
    }

    /** Huỷ khi đang gửi thì dừng, file hỏng thì báo bằng tiếng Việt. */
    @Test
    public void cancelsWhileSendingAndExplainsBadFiles() throws Exception {
        Layout l = layout(pdf(1, 595, 842, Color.WHITE));
        List<PrintPlan.Side> s = PrintPlan.sides(all(l), l.doc.starts(), 1, true, false);
        boolean[] ready = new boolean[1];
        assertEquals(-1, DirectPrint.print("http://10.0.2.2:8635/ipp/print", l, s, 1, 1, 0, "Huy", c.getCacheDir(),
                () -> ready[0], n -> ready[0] = true));
        File bad = File.createTempFile("hong", ".pdf", c.getFilesDir());
        java.nio.file.Files.write(bad.toPath(), "khong phai pdf".getBytes());
        try {
            DocLoader.load(c, null, Collections.singletonList(Uri.fromFile(bad)), null, null);
            fail("phai bao loi");
        } catch (java.io.IOException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("không phải PDF"));
        }
    }

    /** Huỷ ô mật khẩu xong, tài liệu in sang từ app khác vẫn phải tự mở. */
    @Test
    public void cancelledPasswordDoesNotBlockInbox() throws Exception {
        PDFBoxResourceLoader.init(c);
        File box = TmcPrintService.inbox(c);
        for (File f : box.listFiles()) f.delete();
        try (PDDocument d = new PDDocument()) {
            d.addPage(new PDPage());
            StandardProtectionPolicy p = new StandardProtectionPolicy("chu", "bimat", new AccessPermission());
            p.setEncryptionKeyLength(128);
            d.protect(p);
            d.save(new File(box, "khoa.pdf"));
        }
        UiAutomation ui = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        try (ActivityScenario<MainActivity> s = ActivityScenario.launch(new Intent(c, MainActivity.class))) {
            tap(ui, "button2", null);
            Thread.sleep(1500);
            assertEquals(0, box.listFiles().length);
            java.nio.file.Files.copy(pdf(3, 595, 842, Color.WHITE).toPath(), new File(box, "sau.pdf").toPath());
            s.moveToState(androidx.lifecycle.Lifecycle.State.STARTED);
            s.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED);
            Thread.sleep(3000);
            s.onActivity(a -> assertEquals("sau.pdf", text(a, R.id.fileName)));
        }
    }

    @Test
    public void opensLockedPdf() throws Exception {
        PDFBoxResourceLoader.init(c);
        File f = File.createTempFile("locked", ".pdf", c.getFilesDir());
        try (PDDocument d = new PDDocument()) {
            d.addPage(new PDPage());
            StandardProtectionPolicy p = new StandardProtectionPolicy("chu", "bimat", new AccessPermission());
            p.setEncryptionKeyLength(128);
            d.protect(p);
            d.save(f);
        }
        List<Uri> u = Collections.singletonList(Uri.fromFile(f));
        for (String wrong : new String[] {null, "sai"}) {
            try {
                DocLoader.load(c, null, u, null, wrong);
                fail("phai hoi mat khau");
            } catch (DocLoader.NeedPassword e) {
                assertEquals(f.getName(), e.getMessage());
            }
        }
        assertEquals(1, DocLoader.load(c, null, u, null, "bimat").pageCount);
    }

    @Test
    public void scansAndPrintsCardAtRealSize() throws Exception {
        // Tờ giấy trắng nằm nghiêng trên bàn tối, góc trên-trái có chấm đen.
        Bitmap photo = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888);
        photo.eraseColor(Color.rgb(60, 50, 40));
        float[] want = {250, 150, 980, 210, 940, 700, 200, 640};
        android.graphics.Canvas cv = new android.graphics.Canvas(photo);
        android.graphics.Path path = new android.graphics.Path();
        path.moveTo(want[0], want[1]);
        for (int i = 1; i < 4; i++) path.lineTo(want[2 * i], want[2 * i + 1]);
        path.close();
        Paint paint = new Paint();
        paint.setColor(Color.rgb(230, 228, 220));
        cv.drawPath(path, paint);
        paint.setColor(Color.BLACK);
        cv.drawCircle(300, 200, 22, paint);
        Bitmap small = Bitmap.createScaledBitmap(photo, 240, 180, true);
        int[] px = new int[240 * 180];
        small.getPixels(px, 0, 240, 0, 0, 240, 180);
        float[] q = ScanMath.corners(px, 240, 180);
        assertNotNull("khong thay to giay", q);
        for (int i = 0; i < 8; i++) assertEquals("goc " + i, want[i], q[i] * 5, 25);

        File side = PaperMaker.flatten(c.getCacheDir(), photo, want, 85.6, 53.98, true);
        Bitmap flat = android.graphics.BitmapFactory.decodeFile(side.getPath());
        light(flat, flat.getWidth() / 2, flat.getHeight() / 2);
        dark(flat, Math.round(flat.getWidth() * 0.075f), Math.round(flat.getHeight() * 0.095f));
        File page = PaperMaker.flatten(c.getCacheDir(), photo, want, 0, 0, true);
        Bitmap clean = android.graphics.BitmapFactory.decodeFile(page.getPath());
        assertTrue("nen phai trang", InkFilter.luma(clean.getPixel(clean.getWidth() / 2, clean.getHeight() / 2)) > 245);

        // Thẻ đen đặc để đo kích thước in ra.
        Bitmap black = Bitmap.createBitmap(856, 540, Bitmap.Config.ARGB_8888);
        black.eraseColor(Color.BLACK);
        File j = File.createTempFile("black", ".jpg", c.getCacheDir());
        try (OutputStream o = new FileOutputStream(j)) {
            black.compress(Bitmap.CompressFormat.JPEG, 95, o);
        }
        Layout l = layout(PaperMaker.card(c.getCacheDir(), Arrays.asList(j, j), 85.6, 53.98));
        Bitmap b = render(l, PrintPlan.sides(all(l), l.doc.starts(), 1, true, true))[0];
        int w = 0, h = 0;
        for (int x = 0; x < 595; x++) if (InkFilter.luma(b.getPixel(x, 330)) < 128) w++;
        for (int y = 0; y < 842; y++) if (InkFilter.luma(b.getPixel(297, y)) < 128) h++;
        assertEquals(85.6 * 72 / 25.4, w, 2);
        assertEquals(2 * 53.98 * 72 / 25.4, h, 3);
    }

    @Test
    public void scansFromGlass() throws Exception {
        File f = File.createTempFile("glass", ".jpg", c.getCacheDir());
        float[] all = {0, 0, 1, 1};
        for (int i = 0; i < 3; i++) f = Escl.scan("http://10.0.2.2:8633/eSCL", CaptureActivity.dir(c), 75, false, all); // liên tiếp
        assertTrue(f.getName(), f.getName().endsWith("-100dpi.jpg")); // máy không có 75 thì lấy mức kế trên
        DocLoader.Doc d = DocLoader.load(c, null, Collections.singletonList(Uri.fromFile(f)), "Scan 1 trang", null);
        assertEquals(1, d.pageCount);
        assertEquals("Scan 1 trang", d.name());
        double[] size = PageItem.whole(d.parts.get(0).file, 0, "").size();
        assertEquals(620 * 72 / 100.0, size[0], 1); // cỡ thật tính từ dpi
    }

    private static double difference(Bitmap a, Bitmap b) {
        assertEquals(a.getWidth(), b.getWidth(), 1);
        assertEquals(a.getHeight(), b.getHeight(), 1);
        int w = Math.min(a.getWidth(), b.getWidth()), h = Math.min(a.getHeight(), b.getHeight());
        long d = 0;
        int n = 0;
        for (int y = 0; y < h; y += 2) for (int x = 0; x < w; x += 2, n++)
            d += Math.abs(InkFilter.luma(a.getPixel(x, y)) - InkFilter.luma(b.getPixel(x, y)));
        return (double) d / n;
    }

    /** File có chữ thật, 4 trang xoay 0, 90, 180, 270 độ, khung cắt lệch gốc toạ độ. */
    private File turnedText() throws Exception {
        PDFBoxResourceLoader.init(c);
        File src = File.createTempFile("turned", ".pdf", c.getFilesDir());
        try (PDDocument d = new PDDocument()) {
            for (int rotation = 0; rotation < 360; rotation += 90) {
                PDPage p = new PDPage(new PDRectangle(0, 0, 700, 900));
                p.setCropBox(new PDRectangle(40, 30, 595, 842));
                p.setRotation(rotation);
                d.addPage(p);
                try (PDPageContentStream s = new PDPageContentStream(d, p)) {
                    s.addRect(60, 700, 200, 150);
                    s.fill();
                    s.beginText();
                    s.setFont(PDType1Font.HELVETICA, 14);
                    s.newLineAtOffset(100, 400);
                    s.showText("Equation" + rotation);
                    s.endText();
                }
            }
            d.save(src);
        }
        return src;
    }

    @Test
    public void rearrangesPages() throws Exception {
        File a = turnedText(), b = pdf(2, 595, 842, Color.WHITE);
        List<PageItem> items = new java.util.ArrayList<>();
        for (int i = 3; i >= 0; i--) {
            PageItem p = PageItem.whole(a, i, "A").turned();
            items.add(p.part(new float[] {0, 0, 0.4f, 1})); // tách đôi sau khi xoay
            items.add(p.part(new float[] {0.4f, 0, 1, 1}).turned());
        }
        items.add(PageItem.whole(b, 1, "B"));
        List<PageTools.Out> out = PageTools.build(items, c.getCacheDir());
        assertEquals(2, out.size()); // hai file vẫn tách riêng
        for (int i = 0; i < 8; i++) {
            double d = difference(items.get(i).render(1, 0), PageItem.whole(out.get(0).file, i, "").render(1, 0));
            assertTrue("trang " + i + " lech " + d, d < 3);
        }
        try (PDDocument d = PDDocument.load(out.get(0).file)) {
            assertTrue(new PDFTextStripper().getText(d).contains("Equation"));
        }
        java.util.Collections.swap(items, 4, 8);
        assertEquals(1, PageTools.build(items, c.getCacheDir()).size());
    }

    @Test
    public void erasesInkAndKeepsNotebook() throws Exception {
        File f = File.createTempFile("ink", ".pdf", c.getFilesDir());
        PdfDocument d = new PdfDocument();
        PdfDocument.Page page = d.startPage(new PdfDocument.PageInfo.Builder(595, 842, 1).create());
        Paint p = new Paint();
        page.getCanvas().drawRect(100, 100, 300, 130, p);
        p.setColor(Color.rgb(30, 60, 180));
        page.getCanvas().drawRect(100, 200, 300, 204, p);
        p.setColor(Color.rgb(200, 30, 40));
        page.getCanvas().drawRect(100, 300, 300, 304, p);
        d.finishPage(page);
        try (OutputStream o = new FileOutputStream(f)) {
            d.writeTo(o);
        }
        d.close();
        PageItem item = PageItem.whole(f, 0, "Đề 1");
        Bitmap blue = PageTools.eraseInk(item, true, false, c.getCacheDir()).render(1, 0);
        dark(blue, 200, 115);
        light(blue, 200, 202);
        assertTrue("muc do phai con", InkFilter.luma(blue.getPixel(200, 302)) < 140);
        light(PageTools.eraseInk(item, true, true, c.getCacheDir()).render(1, 0), 200, 302);

        // Trang A3 xoá nét bút xong vẫn phải là A3.
        double[] a3 = PageTools.eraseInk(PageItem.whole(pdf(1, 842, 1191, Color.WHITE), 0, "A3"), true, true,
                c.getCacheDir()).size();
        assertEquals(842, a3[0], 1);
        assertEquals(1191, a3[1], 1);

        Notebook.save(c, new java.util.ArrayList<>());
        File text = turnedText();
        for (int i = 0; i < 4; i++) {
            Notebook.add(c, PageItem.whole(text, i, "").part(new float[] {0, 0, 1, 0.7f}), "Đề Toán, trang " + (i + 1));
        }
        Notebook.add(c, item.part(new float[] {0.1f, 0.1f, 0.6f, 0.2f}), "Đề 1, trang 1");
        List<PageItem> all = Notebook.list(c);
        assertEquals(5, all.size());
        File out = PageTools.notebook(all, 85, c.getCacheDir());
        try (PDDocument n = PDDocument.load(out)) {
            assertTrue("so trang " + n.getNumberOfPages(), n.getNumberOfPages() >= 3 && n.getNumberOfPages() <= 5);
            assertTrue("mat chu that", new PDFTextStripper().getText(n).replaceAll("\\s", "").contains("Equation"));
        }
        all.remove(0);
        Notebook.save(c, all);
        assertEquals(4, Notebook.list(c).size());
        assertEquals(5, Notebook.dir(c).listFiles().length); // 4 câu và danh sách
    }

    @Test
    public void pagesScreenEdits() throws Exception {
        File f = pdf(3, 842, 595, Color.WHITE);
        Intent i = new Intent(c, PagesActivity.class).putExtra(PagesActivity.FILES, new String[] {f.getPath()})
                .putExtra(PagesActivity.NAMES, new String[] {"Bản scan"}).putExtra(PagesActivity.COUNTS, new int[] {3});
        UiAutomation ui = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        try (ActivityScenario<PagesActivity> s = ActivityScenario.launchActivityForResult(i)) {
            Thread.sleep(2000);
            press(s, R.id.pickAll);
            press(s, R.id.splitPage);
            press(s, R.id.editOk);
            s.onActivity(a -> assertTrue(((TextView) a.findViewById(R.id.pagesTitle)).getText().toString().contains("6/6")));
            press(s, R.id.turnPage);
            press(s, R.id.undo);
            press(s, R.id.erase);
            tap(ui, null, "Xoá");
            Thread.sleep(6000);
            press(s, R.id.cut);
            press(s, R.id.editCancel);
            press(s, R.id.pagesDone);
            Thread.sleep(3000);
            Intent out = s.getResult().getResultData();
            DocLoader.Doc d = new DocLoader.Doc();
            DocLoader.append(d, new File(out.getStringArrayExtra(PagesActivity.FILES)[0]), "x");
            assertEquals(6, d.pageCount);
            assertTrue(!d.landscape); // nửa trang ngang thành trang đứng
        }
        try (ActivityScenario<PagesActivity> s = ActivityScenario.launch(
                new Intent(c, PagesActivity.class).putExtra(PagesActivity.NOTEBOOK, true))) {
            Thread.sleep(1500);
        }
    }

    private static <T extends android.app.Activity> void press(ActivityScenario<T> s, int id) throws Exception {
        s.onActivity(a -> {
            assertTrue("nut dang tat: " + a.getResources().getResourceEntryName(id), a.findViewById(id).isEnabled());
            a.findViewById(id).performClick();
        });
        Thread.sleep(2500);
    }

    /** Photo 2 mặt rồi hàng chờ, in thẳng tới máy in giả thứ ba. */
    @Test
    public void copiesAndRunsQueue() throws Exception {
        c.getSharedPreferences("printer", 0).edit().putInt("current", 0).putString("list",
                "[{\"name\":\"Máy thử\",\"url\":\"http://10.0.2.2:8634/ipp/print\",\"model\":\"Test\",\"dpi\":600,"
                        + "\"direct\":true,\"scanUrl\":\"http://10.0.2.2:8633/eSCL\"}]").commit();
        UiAutomation ui = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        Intent i = new Intent(c, MainActivity.class).setAction(Intent.ACTION_VIEW)
                .setData(Uri.fromFile(pdf(1, 595, 842, Color.WHITE)));
        ActivityScenario<MainActivity> s = ActivityScenario.launch(i);
        try {
            Thread.sleep(3000);
            s.onActivity(a -> {
                ((android.widget.RadioGroup) a.findViewById(R.id.mode)).check(R.id.modeSingle);
                a.findViewById(R.id.queueAdd).performClick();
                a.findViewById(R.id.queueAdd).performClick();
                assertEquals("Hàng chờ in (2)", text(a, R.id.queue));
                a.findViewById(R.id.queue).performClick();
            });
            tap(ui, null, "In lần lượt");
            boolean[] empty = new boolean[1];
            for (int t = 0; t < 60 && !empty[0]; t++) {
                Thread.sleep(1000);
                s.onActivity(a -> empty[0] = a.findViewById(R.id.queue).getVisibility() == View.GONE);
            }
            assertTrue("hang cho chua in het", empty[0]);
            Thread.sleep(1500);
            s.onActivity(a -> a.startCopy(2));
            tap(ui, "glassPreview", null);
            Thread.sleep(6000);
            shot(ui, "glass");
            tap(ui, "glassScan", null);
            tap(ui, "glassNext", null);
            tap(ui, "glassScan", null);
            Thread.sleep(6000);
            shot(ui, "glass-result");
            tap(ui, "glassDone", null);
            Thread.sleep(3000);
            // Bản photo in 2 mặt: lượt đầu chỉ có 1 mặt trước, còn kiểu in thường ngày được trả lại.
            assertTrue("photo phai in 2 mat", windowsHave(ui, "In 1 mặt?"));
            s.onActivity(a -> assertEquals(R.id.modeSingle,
                    ((android.widget.RadioGroup) a.findViewById(R.id.mode)).getCheckedRadioButtonId()));
            tap(ui, "button1", null);        // xác nhận in mặt trước
            Thread.sleep(1000);
            s.recreate();                    // như lúc máy tự đổi sáng/tối giữa chừng
            Thread.sleep(20000);
            assertTrue("chua nhac lat giay", windowsHave(ui, "Lật giấy"));
            tap(ui, "button1", null);
        } finally {
            c.getSharedPreferences("printer", 0).edit().clear().commit();
        }
        Thread.sleep(2000);
        ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
        Thread.sleep(1000);
    }

    @Test
    public void newScreensAndPresets() throws Exception {
        for (int k = 0; k < 4; k++) assertTrue(PaperMaker.ruled(c.getCacheDir(), k, 2, 595, 842).length() > 500);
        assertTrue(PaperMaker.sharpness(c.getCacheDir()).length() > 500);
        assertEquals(1, Updates.compare("1.10", "1.9"));
        assertEquals(0, Updates.compare("1.5", "1.5"));
        Bitmap photo = Bitmap.createBitmap(600, 400, Bitmap.Config.ARGB_8888);
        photo.eraseColor(Color.GRAY);
        File j = File.createTempFile("photo", ".jpg", c.getCacheDir());
        try (OutputStream o = new FileOutputStream(j)) {
            photo.compress(Bitmap.CompressFormat.JPEG, 90, o);
        }
        for (boolean card : new boolean[] {true, false}) {
            Intent i = new Intent(c, CaptureActivity.class).putExtra(CaptureActivity.CARD, card);
            try (ActivityScenario<CaptureActivity> s = ActivityScenario.launchActivityForResult(i)) {
                s.onActivity(a -> a.open(Uri.fromFile(j)));
                Thread.sleep(2500);
                s.onActivity(a -> {
                    assertTrue(a.findViewById(R.id.accept).isEnabled());
                    a.findViewById(R.id.turn).performClick();
                });
                Thread.sleep(1500);
                s.onActivity(a -> a.findViewById(R.id.accept).performClick());
                Thread.sleep(3000);
                s.onActivity(a -> assertEquals(View.VISIBLE, a.findViewById(R.id.captureResult).getVisibility()));
                s.onActivity(a -> a.findViewById(R.id.done).performClick());
                Thread.sleep(2000);
                Intent out = s.getResult().getResultData();
                assertNotNull(card ? out.getStringExtra(CaptureActivity.PDF)
                        : out.getStringArrayListExtra(CaptureActivity.PAGES).get(0));
            }
        }
        Intent i = new Intent(c, MainActivity.class).setAction(Intent.ACTION_VIEW)
                .setData(Uri.fromFile(pdf(9, 595, 842, Color.WHITE)));
        try (ActivityScenario<MainActivity> s = ActivityScenario.launch(i)) {
            Thread.sleep(3000);
            JSONObject[] saved = new JSONObject[1];
            s.onActivity(a -> {
                try {
                    ((MaterialButtonToggleGroup) a.findViewById(R.id.nup)).check(R.id.nup2);
                    ((MaterialButtonToggleGroup) a.findViewById(R.id.paper)).check(R.id.paperA5);
                    ((CompoundButton) a.findViewById(R.id.crop)).setChecked(true);
                    saved[0] = a.currentPreset();
                    ((MaterialButtonToggleGroup) a.findViewById(R.id.nup)).check(R.id.nup1);
                    ((CompoundButton) a.findViewById(R.id.crop)).setChecked(false);
                    a.applyPreset(saved[0]);
                } catch (org.json.JSONException e) {
                    throw new AssertionError(e);
                }
            });
            Thread.sleep(3000);
            s.onActivity(a -> assertEquals("9 trang, dùng 3 tờ giấy.", text(a, R.id.summary)));
        }
    }

    /** Từ hộp thoại in của Android, chọn máy in TMCPrint rồi in: tài liệu phải quay về app. */
    @Test
    public void receivesFromOtherApps() throws Exception {
        UiAutomation ui = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        for (File f : TmcPrintService.inbox(c).listFiles()) f.delete();
        Intent i = new Intent(c, MainActivity.class).setAction(Intent.ACTION_VIEW)
                .setData(Uri.fromFile(pdf(3, 595, 842, Color.WHITE)));
        ActivityScenario<MainActivity> s = ActivityScenario.launch(i);
        Thread.sleep(3000);
        s.onActivity(a -> {
            ((android.widget.RadioGroup) a.findViewById(R.id.mode)).check(R.id.modeSingle);
            a.findViewById(R.id.print).performClick();
        });
        tap(ui, "destination_spinner", null);
        Thread.sleep(1500);
        if (!windowsHave(ui, "TMCPrint (in 2")) {
            tap(ui, null, "All printers");
            Thread.sleep(2500);
        }
        tap(ui, null, "TMCPrint (in 2");
        Thread.sleep(3000);
        tap(ui, "print_button", null);
        String seen = "";
        for (int t = 0; t < 25; t++) {
            Thread.sleep(1000);
            AccessibilityNodeInfo top = ui.getRootInActiveWindow();
            if (top == null) continue;
            // Lần đầu Android hỏi có tin dịch vụ in này không.
            AccessibilityNodeInfo ok = find(top, "button1", null);
            if (ok != null && String.valueOf(top.getPackageName()).contains("printspooler")) {
                ok.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            }
            StringBuilder b = new StringBuilder().append(top.getPackageName()).append(' ');
            dump(top, b);
            seen = b.toString();
            if (TmcPrintService.received > 0 && TmcPrintService.inbox(c).listFiles().length == 0
                    && top.getPackageName().toString().equals(c.getPackageName())) break;
        }
        assertTrue("dich vu in chua nhan: " + seen, TmcPrintService.received > 0);
        assertEquals("tai lieu chua duoc mo: " + seen, 0, TmcPrintService.inbox(c).listFiles().length);
        assertTrue("app chua len truoc: " + seen, seen.startsWith(c.getPackageName()));
        assertTrue("sai so trang: " + seen, seen.contains("3 trang"));
        ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
        Thread.sleep(1500);
    }

    private static void shell(UiAutomation ui, String cmd) throws Exception {
        try (java.io.InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(cmd))) {
            while (in.read() >= 0) { }
        }
    }

    private static void shot(UiAutomation ui, String name) throws Exception {
        shell(ui, "mkdir -p /sdcard/shots");
        shell(ui, "screencap -p /sdcard/shots/" + name + ".png");
    }

    /** Màn hình tablet nằm ngang: camera thật của máy ảo, các tab, chụp lại để xem. */
    @Test
    public void tabletScreens() throws Exception {
        UiAutomation ui = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        ui.grantRuntimePermission(c.getPackageName(), android.Manifest.permission.CAMERA);
        shell(ui, "wm size 2560x1600");
        shell(ui, "wm density 320");
        Thread.sleep(3000);
        try {
            try (ActivityScenario<CaptureActivity> s = ActivityScenario.launchActivityForResult(new Intent(c, CaptureActivity.class))) {
                Thread.sleep(6000);
                shot(ui, "camera");
                s.onActivity(a -> {
                    android.util.Log.i("TMCTEST", "camera " + ((TextView) a.findViewById(R.id.cameraHint)).getText());
                    assertTrue("camera chua chay", a.findViewById(R.id.shoot).isEnabled());
                    View finder = a.findViewById(R.id.finder);
                    android.util.DisplayMetrics m = new android.util.DisplayMetrics();
                    a.getDisplay().getRealMetrics(m);
                    assertEquals("khong kin chieu ngang", m.widthPixels, finder.getWidth());
                    assertEquals("khong kin chieu doc", m.heightPixels, finder.getHeight());
                    a.findViewById(R.id.shoot).performClick();
                });
                Thread.sleep(6000);
                shot(ui, "corners");
                press(s, R.id.accept);
                Thread.sleep(3000);
                shot(ui, "review");
                press(s, R.id.done);
                assertEquals(1, s.getResult().getResultData().getStringArrayListExtra(CaptureActivity.PAGES).size());
            }
            Intent i = new Intent(c, MainActivity.class).setAction(Intent.ACTION_VIEW)
                    .setData(Uri.fromFile(turnedText()));
            try (ActivityScenario<MainActivity> s = ActivityScenario.launch(i)) {
                Thread.sleep(4000);
                shot(ui, "tab-print");
                int[] tabs = {R.id.tabScan, R.id.tabTools, R.id.tabSettings};
                String[] names = {"tab-scan", "tab-tools", "tab-settings"};
                int[] panes = {R.id.paneScan, R.id.paneTools, R.id.paneSettings};
                for (int k = 0; k < 3; k++) {
                    int tab = tabs[k], pane = panes[k];
                    s.onActivity(a -> {
                        ((com.google.android.material.bottomnavigation.BottomNavigationView) a.findViewById(R.id.nav)).setSelectedItemId(tab);
                        assertEquals(View.VISIBLE, a.findViewById(pane).getVisibility());
                        assertEquals(View.GONE, a.findViewById(R.id.panePrint).getVisibility());
                    });
                    Thread.sleep(1200);
                    shot(ui, names[k]);
                }
            }
        } finally {
            shell(ui, "wm size reset");
            shell(ui, "wm density reset");
            Thread.sleep(2000);
        }
    }

    private static boolean windowsHave(UiAutomation ui, String text) {
        return search(ui, null, text) != null;
    }

    private static void tap(UiAutomation ui, String id, String text) throws Exception {
        for (int t = 0; t < 15; t++) {
            AccessibilityNodeInfo n = search(ui, id, text);
            while (n != null && !n.isClickable()) n = n.getParent();
            if (n != null && n.isEnabled() && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
            Thread.sleep(1000);
        }
        StringBuilder b = new StringBuilder();
        dump(ui.getRootInActiveWindow(), b);
        fail("khong thay nut " + id + " / " + text + " trong: " + b);
    }

    private static AccessibilityNodeInfo search(UiAutomation ui, String id, String text) {
        AccessibilityServiceInfo info = ui.getServiceInfo();
        info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        ui.setServiceInfo(info);
        for (AccessibilityWindowInfo w : ui.getWindows()) {
            AccessibilityNodeInfo n = find(w.getRoot(), id, text);
            if (n != null) return n;
        }
        return null;
    }

    private static AccessibilityNodeInfo find(AccessibilityNodeInfo n, String id, String text) {
        if (n == null) return null;
        if (id != null && String.valueOf(n.getViewIdResourceName()).endsWith("/" + id)) return n;
        if (text != null && n.getText() != null && n.getText().toString().contains(text)) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo r = find(n.getChild(i), id, text);
            if (r != null) return r;
        }
        return null;
    }

    private static void dump(AccessibilityNodeInfo n, StringBuilder b) {
        if (n == null) return;
        if (n.getText() != null) b.append('[').append(n.getText()).append('|').append(n.getViewIdResourceName()).append(']');
        for (int i = 0; i < n.getChildCount(); i++) dump(n.getChild(i), b);
    }

    @Test
    public void opensFileAndPrintDialog() throws Exception {
        File f = pdf(9, 595, 842, Color.WHITE);
        Intent i = new Intent(c, MainActivity.class).setAction(Intent.ACTION_VIEW).setData(Uri.fromFile(f));
        UiAutomation ui = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        try (ActivityScenario<MainActivity> s = ActivityScenario.launch(i)) {
            Thread.sleep(3000);
            s.onActivity(a -> {
                assertEquals("9 trang, dùng 5 tờ giấy.", text(a, R.id.summary));
                ((MaterialButtonToggleGroup) a.findViewById(R.id.nup)).check(R.id.nupBook);
                assertEquals("9 trang, dùng 3 tờ giấy.", text(a, R.id.summary));
            });
            s.recreate();
            s.onActivity(a -> {
                assertEquals("9 trang, dùng 3 tờ giấy.", text(a, R.id.summary));
                a.findViewById(R.id.resume).performClick();
            });
            Thread.sleep(1500);
            ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
            Thread.sleep(1000);
            ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK); // lần đầu có thể chỉ đóng bàn phím
            Thread.sleep(1000);
        }
        try (ActivityScenario<MainActivity> s = ActivityScenario.launch(i)) {
            Thread.sleep(3000);
            s.onActivity(a -> a.findViewById(R.id.print).performClick());
            String pkg = "";
            for (int t = 0; t < 20 && !pkg.contains("printspooler"); t++) {
                Thread.sleep(1000);
                if (ui.getRootInActiveWindow() != null) pkg = String.valueOf(ui.getRootInActiveWindow().getPackageName());
            }
            assertTrue("chua thay hop thoai in: " + pkg, pkg.contains("printspooler"));
            Thread.sleep(4000); // chờ vẽ bản xem trước
            ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
            Thread.sleep(3000);
        }
    }

    private static String text(MainActivity a, int id) {
        return ((TextView) a.findViewById(id)).getText().toString();
    }
}
