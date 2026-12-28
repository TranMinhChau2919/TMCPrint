package vn.inhaimat;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Nói chuyện thẳng với máy in qua IPP (giao thức AirPrint và Mopria dùng), không qua plugin. */
final class Ipp {
    private Ipp() {}

    static final class Refused extends IOException {
        final int status;

        Refused(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    static final class Cancelled extends IOException {}

    /** Những gì máy in khai báo, chỉ phần app cần. */
    static final class Caps {
        String name = "Máy in";
        boolean urf; // false: PWG raster
        int dpi;
        boolean high, mono, resolution;
        List<String> sides = new ArrayList<>();
    }

    /** url dạng http://192.168.1.5:631/ipp/print */
    static Caps query(String url) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(b);
        head(d, 0x000B, url);
        attr(d, 0x44, "requested-attributes", "all");
        d.writeByte(3);
        return caps(post(url, b.toByteArray(), null, () -> false));
    }

    static Caps caps(Map<String, List<String>> a) throws IOException {
        Caps c = new Caps();
        List<String> formats = get(a, "document-format-supported");
        List<String> urf = get(a, "urf-supported");
        int urfDpi = 0;
        for (String u : urf) if (u.startsWith("RS")) urfDpi = Math.max(urfDpi, best(u));
        int pwgDpi = 0;
        for (String r : get(a, "pwg-raster-document-resolution-supported")) pwgDpi = Math.max(pwgDpi, best(r));
        if (!formats.contains("image/urf")) urfDpi = 0;
        else if (urfDpi == 0) urfDpi = 300;
        if (!formats.contains("image/pwg-raster")) pwgDpi = 0;
        else if (pwgDpi == 0) pwgDpi = 300;
        if (urfDpi == 0 && pwgDpi == 0) {
            throw new IOException("Máy in không nhận kiểu dữ liệu app tạo được. Máy chỉ nhận: " + String.join(", ", formats));
        }
        c.urf = urfDpi >= pwgDpi;
        c.dpi = Math.max(urfDpi, pwgDpi);
        List<String> names = get(a, "printer-make-and-model");
        if (!names.isEmpty()) c.name = names.get(0);
        c.high = get(a, "print-quality-supported").contains("5");
        c.mono = get(a, "print-color-mode-supported").contains("monochrome");
        c.resolution = get(a, "printer-resolution-supported").contains(c.dpi + "x" + c.dpi + "dpi");
        c.sides = get(a, "sides-supported");
        return c;
    }

    /** Độ phân giải vuông lớn nhất trong "RS300-600" hay "600x600dpi", tối đa 1200. */
    private static int best(String s) {
        int max = 0;
        Matcher m = Pattern.compile("\\d+").matcher(s);
        if (s.contains("x")) {
            int x = m.find() ? Integer.parseInt(m.group()) : 0;
            int y = m.find() ? Integer.parseInt(m.group()) : 0;
            return x == y && x <= 1200 ? x : 0;
        }
        while (m.find()) {
            int v = Integer.parseInt(m.group());
            if (v <= 1200) max = Math.max(max, v);
        }
        return max;
    }

    /** Trả về số hiệu lệnh in, 0 nếu máy không cho biết. */
    static int print(String url, Caps c, String title, String sides, String media, File data,
                     BooleanSupplier cancelled) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(b);
        head(d, 0x0002, url);
        attr(d, 0x42, "requesting-user-name", "TMCPrint");
        attr(d, 0x42, "job-name", title.length() > 60 ? title.substring(0, 60) : title);
        attr(d, 0x49, "document-format", c.urf ? "image/urf" : "image/pwg-raster");
        d.writeByte(2); // thuộc tính của lệnh in
        attr(d, 0x44, "media", media);
        if (c.sides.contains(sides)) attr(d, 0x44, "sides", sides);
        if (c.high) integer(d, 0x23, "print-quality", 5);
        if (c.mono) attr(d, 0x44, "print-color-mode", "monochrome");
        if (c.resolution) {
            name(d, 0x32, "printer-resolution");
            d.writeShort(9);
            d.writeInt(c.dpi);
            d.writeInt(c.dpi);
            d.writeByte(3); // dpi
        }
        d.writeByte(3);
        List<String> id = get(post(url, b.toByteArray(), data, cancelled), "job-id");
        return id.isEmpty() ? 0 : Integer.parseInt(id.get(0));
    }

    /** true khi lệnh in đã kết thúc. Báo lỗi nếu máy huỷ lệnh. */
    static boolean finished(String url, int job) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(b);
        head(d, 0x0009, url);
        integer(d, 0x21, "job-id", job);
        attr(d, 0x42, "requesting-user-name", "TMCPrint");
        d.writeByte(3);
        try {
            List<String> s = get(post(url, b.toByteArray(), null, () -> false), "job-state");
            int state = s.isEmpty() ? 9 : Integer.parseInt(s.get(0));
            if (state == 7 || state == 8) throw new Refused(0, "Máy in đã huỷ lệnh này");
            return state >= 9;
        } catch (Refused e) {
            if (e.status >= 0x0400 && e.status < 0x0500) return true; // máy đã xoá lệnh vì in xong
            throw e;
        }
    }

    /** Lý do máy đang dừng, chuỗi rỗng nếu bình thường. */
    static String trouble(String url) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(b);
        head(d, 0x000B, url);
        attr(d, 0x44, "requested-attributes", "printer-state-reasons");
        d.writeByte(3);
        return explain(String.join(" ", get(post(url, b.toByteArray(), null, () -> false), "printer-state-reasons")));
    }

    static String explain(String r) {
        if (r.contains("jam")) return "Kẹt giấy";
        if (r.contains("media-empty") || r.contains("media-needed")) return "Hết giấy";
        if (r.contains("door-open") || r.contains("cover-open") || r.contains("interlock-open")) return "Nắp máy đang mở";
        if (r.contains("toner-empty") || r.contains("marker-supply-empty")) return "Hết mực";
        if (r.contains("toner-low") || r.contains("marker-supply-low")) return "Sắp hết mực";
        return "";
    }

    private static List<String> get(Map<String, List<String>> a, String k) {
        List<String> v = a.get(k);
        return v == null ? new ArrayList<>() : v;
    }

    private static void head(DataOutputStream d, int operation, String url) throws IOException {
        d.writeShort(0x0101); // IPP 1.1, máy nào cũng hiểu
        d.writeShort(operation);
        d.writeInt(1);
        d.writeByte(1);
        attr(d, 0x47, "attributes-charset", "utf-8");
        attr(d, 0x48, "attributes-natural-language", "en");
        attr(d, 0x45, "printer-uri", url.replaceFirst("^http", "ipp"));
    }

    private static void name(DataOutputStream d, int tag, String name) throws IOException {
        d.writeByte(tag);
        d.writeShort(name.length());
        d.writeBytes(name);
    }

    private static void attr(DataOutputStream d, int tag, String name, String value) throws IOException {
        name(d, tag, name);
        byte[] v = value.getBytes(StandardCharsets.UTF_8);
        d.writeShort(v.length);
        d.write(v);
    }

    private static void integer(DataOutputStream d, int tag, String name, int value) throws IOException {
        name(d, tag, name);
        d.writeShort(4);
        d.writeInt(value);
    }

    static Map<String, List<String>> post(String url, byte[] request, File data,
                                          BooleanSupplier cancelled) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        AtomicBoolean over = new AtomicBoolean();
        if (data != null) {
            // Lúc gửi hoặc chờ trả lời đều có thể đứng rất lâu, nên theo dõi nút Huỷ từ luồng khác.
            Thread guard = new Thread(() -> {
                while (!over.get()) {
                    if (cancelled.getAsBoolean()) {
                        h.disconnect();
                        return;
                    }
                    try {
                        Thread.sleep(250);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }, "cancel-guard");
            guard.setDaemon(true);
            guard.start();
        }
        try {
            h.setConnectTimeout(8000);
            // Máy hết giấy có thể giữ lệnh in rất lâu mới trả lời.
            h.setReadTimeout(data == null ? 15000 : 900000);
            h.setRequestMethod("POST");
            h.setDoOutput(true);
            h.setUseCaches(false);
            h.setRequestProperty("Content-Type", "application/ipp");
            h.setRequestProperty("Accept-Encoding", "identity");
            h.setFixedLengthStreamingMode(request.length + (data == null ? 0 : data.length()));
            try (OutputStream o = h.getOutputStream()) {
                o.write(request);
                if (data != null) {
                    try (InputStream in = Files.newInputStream(data.toPath())) {
                        byte[] buf = new byte[32768];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            if (cancelled.getAsBoolean()) throw new Cancelled();
                            o.write(buf, 0, n);
                        }
                    }
                }
            }
            if (h.getResponseCode() != 200) throw new IOException("Máy in trả lời HTTP " + h.getResponseCode());
            try (InputStream in = h.getInputStream()) {
                return parse(in);
            }
        } catch (IOException | RuntimeException e) {
            if (data != null && cancelled.getAsBoolean()) throw new Cancelled();
            throw e;
        } finally {
            over.set(true);
            h.disconnect();
        }
    }

    static Map<String, List<String>> parse(InputStream in) throws IOException {
        DataInputStream d = new DataInputStream(in);
        d.readShort();
        int status = d.readUnsignedShort();
        d.readInt();
        Map<String, List<String>> out = new LinkedHashMap<>();
        String key = "";
        int depth = 0; // bên trong nhóm lồng nhau thì bỏ qua
        while (true) {
            int tag = d.read();
            if (tag < 0 || tag == 3) break;
            if (tag < 0x10) continue; // bắt đầu nhóm mới
            byte[] n = new byte[d.readUnsignedShort()];
            d.readFully(n);
            byte[] v = new byte[d.readUnsignedShort()];
            d.readFully(v);
            if (tag == 0x34) depth++;
            if (depth == 0 || (depth == 1 && tag == 0x34)) {
                if (n.length > 0) key = new String(n, StandardCharsets.UTF_8);
            }
            if (depth == 0) out.computeIfAbsent(key, k -> new ArrayList<>()).add(value(tag, v));
            if (tag == 0x37) depth--;
        }
        if (status >= 0x0400) {
            List<String> m = get(out, "status-message");
            throw new Refused(status, "Máy in từ chối (mã " + Integer.toHexString(status) + ")"
                    + (m.isEmpty() ? "" : ": " + m.get(0)));
        }
        return out;
    }

    private static int int4(byte[] v, int i) {
        return (v[i] & 255) << 24 | (v[i + 1] & 255) << 16 | (v[i + 2] & 255) << 8 | (v[i + 3] & 255);
    }

    private static String value(int tag, byte[] v) {
        if ((tag == 0x21 || tag == 0x23) && v.length == 4) return String.valueOf(int4(v, 0));
        if (tag == 0x32 && v.length == 9) return int4(v, 0) + "x" + int4(v, 4) + (v[8] == 3 ? "dpi" : "dpcm");
        return new String(v, StandardCharsets.UTF_8);
    }
}
