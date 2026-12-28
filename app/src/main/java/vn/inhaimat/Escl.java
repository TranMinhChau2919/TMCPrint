package vn.inhaimat;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Scan bằng mặt kính của máy in qua eSCL (giao thức AirScan). */
final class Escl {
    private Escl() {}

    /**
     * base dạng http://192.168.1.5:80/eSCL. region là phần mặt kính cần lấy {trái, trên, phải, dưới}, tỉ lệ 0..1.
     * Tên file trả về ghi kèm dpi thật để sau này in ra đúng cỡ.
     */
    static File scan(String base, File dir, int want, boolean gray, float[] region) throws IOException, InterruptedException {
        HttpURLConnection c = open(base + "/ScannerCapabilities");
        if (c.getResponseCode() != 200) throw new IOException("Máy không hỗ trợ scan qua Wi-Fi (HTTP " + c.getResponseCode() + ")");
        String caps = text(c.getInputStream());
        int w = Math.min(2480, max(caps, "MaxWidth", 2480)), h = Math.min(3508, max(caps, "MaxHeight", 3508));
        int dpi = resolution(caps, want);
        String mode = gray && caps.contains("Grayscale8") ? "Grayscale8" : "RGB24";
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<scan:ScanSettings xmlns:pwg=\"http://www.pwg.org/schemas/2010/12/sm\""
                + " xmlns:scan=\"http://schemas.hp.com/imaging/escl/2011/05/03\">"
                + "<pwg:Version>2.0</pwg:Version><pwg:ScanRegions><pwg:ScanRegion>"
                + "<pwg:ContentRegionUnits>escl:ThreeHundredthsOfInches</pwg:ContentRegionUnits>"
                + "<pwg:XOffset>" + Math.round(region[0] * w) + "</pwg:XOffset><pwg:YOffset>" + Math.round(region[1] * h) + "</pwg:YOffset>"
                + "<pwg:Width>" + Math.round((region[2] - region[0]) * w) + "</pwg:Width>"
                + "<pwg:Height>" + Math.round((region[3] - region[1]) * h) + "</pwg:Height>"
                + "</pwg:ScanRegion></pwg:ScanRegions><pwg:InputSource>Platen</pwg:InputSource>"
                + "<pwg:DocumentFormat>image/jpeg</pwg:DocumentFormat><scan:DocumentFormatExt>image/jpeg</scan:DocumentFormatExt>"
                + "<scan:ColorMode>" + mode + "</scan:ColorMode><scan:XResolution>" + dpi + "</scan:XResolution>"
                + "<scan:YResolution>" + dpi + "</scan:YResolution></scan:ScanSettings>";
        byte[] body = xml.getBytes(StandardCharsets.UTF_8);
        int code = 0;
        String job = null;
        for (int i = 0; i < 12; i++) { // thanh quét đang chạy về thì máy báo bận, chờ chút rồi thử lại
            c = open(base + "/ScanJobs");
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "text/xml");
            c.setFixedLengthStreamingMode(body.length);
            try (OutputStream o = c.getOutputStream()) {
                o.write(body);
            }
            code = c.getResponseCode();
            job = c.getHeaderField("Location");
            c.disconnect();
            if (code != 503 && code != 409) break;
            Thread.sleep(1500);
        }
        if (code == 503 || code == 409) throw new IOException("Máy scan đang bận");
        if (code != 201 || job == null) throw new IOException("Máy không nhận lệnh scan (HTTP " + code + ")");
        // Máy hay trả về tên miền .local mà Android không hiểu, nên chỉ lấy đường dẫn.
        URL root = new URL(base);
        String path = job.startsWith("http") ? new URL(job).getPath() : job;
        String next = new URL(root.getProtocol(), root.getHost(), root.getPort(), path).toString() + "/NextDocument";
        for (int i = 0; i < 40; i++) {
            c = open(next);
            code = c.getResponseCode();
            if (code == 200) {
                File target = File.createTempFile("glass", "-" + dpi + "dpi.jpg", dir);
                try (InputStream in = c.getInputStream()) {
                    Files.copy(in, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
                finish(next);
                return target;
            }
            c.disconnect();
            if (code != 503) throw new IOException("Scan không thành công (HTTP " + code + ")");
            Thread.sleep(1500);
        }
        throw new IOException("Máy scan không trả lời");
    }

    /** Hỏi trang kế tiếp để máy biết lệnh này đã xong, nếu không lần scan sau có thể bị báo bận. */
    private static void finish(String next) {
        try {
            HttpURLConnection c = open(next);
            c.setReadTimeout(5000);
            c.getResponseCode();
            c.disconnect();
        } catch (IOException e) {
            // Đã có ảnh rồi, không sao.
        }
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(6000);
        c.setReadTimeout(90000);
        c.setInstanceFollowRedirects(false);
        return c;
    }

    /** Mức gần nhất không thấp hơn mức muốn có mà máy hỗ trợ. */
    static int resolution(String caps, int want) {
        int best = 0, top = 0;
        Matcher m = Pattern.compile("<scan:XResolution>(\\d+)<").matcher(caps);
        while (m.find()) {
            int v = Integer.parseInt(m.group(1));
            top = Math.max(top, v);
            if (v >= want && (best == 0 || v < best)) best = v;
        }
        return best > 0 ? best : top > 0 ? top : Math.max(want, 100);
    }

    private static int max(String xml, String tag, int fallback) {
        Matcher m = Pattern.compile("<scan:" + tag + ">(\\d+)<").matcher(xml);
        return m.find() ? Integer.parseInt(m.group(1)) : fallback;
    }

    private static String text(InputStream in) throws IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = i.read(buf)) > 0) b.write(buf, 0, n);
            return b.toString("UTF-8");
        }
    }
}
