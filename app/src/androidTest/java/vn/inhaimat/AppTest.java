package vn.inhaimat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.accessibilityservice.AccessibilityService;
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
import com.tom_roush.pdfbox.text.PDFTextStripper;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.List;

@RunWith(AndroidJUnit4.class)
public class AppTest {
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
        assertTrue(VectorWriter.write(l, sides, PdfSaver.A4_W, PdfSaver.A4_H, 0, f, () -> false, n -> {}));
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
            assertTrue(PdfSaver.write(l, sides, PdfSaver.A4_W, PdfSaver.A4_H, 0, asImages, c.getCacheDir(), o,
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
            assertTrue(DirectPrint.print(url, l, s, 1, "Thử in", c.getCacheDir(), () -> false, n -> {}));
        }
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
                assertEquals(View.GONE, a.findViewById(R.id.binding).getVisibility());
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
