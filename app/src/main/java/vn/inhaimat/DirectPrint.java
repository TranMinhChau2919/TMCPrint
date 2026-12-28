package vn.inhaimat;

import android.content.Context;
import android.net.Uri;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** Tìm máy in trong mạng Wi-Fi và in thẳng, không qua plugin của hãng. */
final class DirectPrint {
    private DirectPrint() {}

    /** forceDpi = 0: theo máy in. Trả về số hiệu lệnh in, -1 nếu bị huỷ trước khi gửi. */
    static int print(String url, Layout l, List<PrintPlan.Side> sides, int duplex, int copies, int forceDpi, String title,
                         File tempDir, BooleanSupplier cancelled, IntConsumer progress) throws IOException {
        Ipp.Caps caps = Ipp.query(url);
        if (forceDpi > 0) caps.dpi = forceDpi;
        String sidesName = duplex == 1 ? "one-sided" : duplex == 2 ? "two-sided-short-edge" : "two-sided-long-edge";
        if (duplex > 1 && !caps.sides.contains(sidesName)) {
            throw new IOException("Máy này không tự in 2 mặt được. Hãy chọn 2 mặt thủ công.");
        }
        File f = File.createTempFile("raster", ".tmp", tempDir);
        try {
            if (!raster(l, sides, duplex, copies, caps, f, cancelled, progress)) return -1;
            return Ipp.print(url, caps, title, sidesName, l.media, f, cancelled);
        } catch (Ipp.Cancelled e) {
            return -1;
        } finally {
            f.delete();
        }
    }

    static boolean raster(Layout l, List<PrintPlan.Side> sides, int duplex, int copies, Ipp.Caps caps, File f,
                          BooleanSupplier cancelled, IntConsumer progress) throws IOException {
        double margin = l.margins ? SidesAdapter.SAFE_MARGIN_PT : 0;
        int pages = sides.size() * copies;
        File once = File.createTempFile("once", ".tmp", f.getParentFile());
        try (SideRenderer r = new SideRenderer(l, margin, caps.dpi, 0);
             OutputStream out = new BufferedOutputStream(new FileOutputStream(once), 1 << 16)) {
            RasterWriter w = new RasterWriter(out, caps.urf, r.width(), r.height(), caps.dpi, pages, duplex, l.media);
            for (int i = 0; i < sides.size(); i++) {
                w.beginPage();
                if (!r.rows(sides.get(i), w, cancelled)) return false;
                w.endPage();
                progress.accept(i + 1);
            }
            out.flush();
            // Vẽ một lần, chép lại cho đủ số bản.
            try (OutputStream all = new FileOutputStream(f)) {
                all.write(RasterWriter.fileHeader(caps.urf, pages));
                for (int k = 0; k < copies; k++) Files.copy(once.toPath(), all);
            }
        } finally {
            once.delete();
        }
        return true;
    }

    /** Địa chỉ đang dùng được của máy in. Router cấp địa chỉ khác thì tự dò lại theo tên máy. */
    static String reach(Context c, String url, String model, Runnable searching) throws IOException, InterruptedException {
        try {
            Ipp.query(url);
            return url;
        } catch (Ipp.Refused e) {
            throw e;
        } catch (IOException e) {
            searching.run();
            for (String found : around(c, 7000)) {
                try {
                    if (Ipp.query(found).name.equals(model)) return found;
                } catch (IOException other) {
                    // Máy khác không trả lời thì bỏ qua.
                }
            }
            throw e;
        }
    }

    /** Những chỗ máy in thường đặt dịch vụ scan. */
    static List<String> scanUrls(String printerUrl) {
        List<String> out = new ArrayList<>();
        Uri u = Uri.parse(printerUrl);
        for (int port : new int[] {80, 8080, u.getPort()}) out.add("http://" + u.getHost() + ":" + port + "/eSCL");
        return out;
    }

    /** Dò trong ms mili giây, trả về địa chỉ mọi máy in thấy được. Gọi từ luồng phụ. */
    static List<String> around(Context c, long ms) throws InterruptedException {
        List<String> urls = Collections.synchronizedList(new ArrayList<>());
        Finder f = new Finder(c, "_ipp._tcp", (name, url) -> urls.add(url));
        Thread.sleep(ms);
        f.stop();
        return new ArrayList<>(urls);
    }

    /** Dò máy in quanh đây. Gọi stop để ngừng. found nhận (tên, địa chỉ) trên luồng chính. */
    static final class Finder implements NsdManager.DiscoveryListener {
        private final NsdManager nsd;
        private final BiConsumer<String, String> found;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final ArrayDeque<NsdServiceInfo> queue = new ArrayDeque<>();
        private final boolean scanner;
        private boolean busy, stopped;

        /** type: _ipp._tcp là máy in, _uscan._tcp là máy scan. */
        Finder(Context c, String type, BiConsumer<String, String> found) {
            scanner = type.startsWith("_uscan");
            nsd = c.getSystemService(NsdManager.class);
            this.found = found;
            nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, this);
        }

        void stop() {
            if (stopped) return;
            stopped = true;
            try {
                nsd.stopServiceDiscovery(this);
            } catch (IllegalArgumentException e) {
                // Chưa kịp bắt đầu dò.
            }
        }

        @Override public void onServiceFound(NsdServiceInfo s) {
            main.post(() -> {
                queue.add(s);
                next();
            });
        }

        /** Android chỉ cho hỏi địa chỉ từng máy một. */
        private void next() {
            if (busy || stopped || queue.isEmpty()) return;
            busy = true;
            nsd.resolveService(queue.poll(), new NsdManager.ResolveListener() {
                @Override public void onResolveFailed(NsdServiceInfo s, int code) {
                    main.post(this::done);
                }

                @Override public void onServiceResolved(NsdServiceInfo s) {
                    main.post(() -> {
                        if (!stopped && s.getHost() instanceof Inet4Address) {
                            byte[] rp = s.getAttributes().get(scanner ? "rs" : "rp");
                            String path = rp == null ? scanner ? "eSCL" : "ipp/print" : new String(rp, StandardCharsets.UTF_8).replaceAll("^/|/$", "");
                            found.accept(s.getServiceName(),
                                    "http://" + s.getHost().getHostAddress() + ":" + s.getPort() + "/" + path);
                        }
                        done();
                    });
                }

                private void done() {
                    busy = false;
                    next();
                }
            });
        }

        @Override public void onStartDiscoveryFailed(String type, int code) {}
        @Override public void onStopDiscoveryFailed(String type, int code) {}
        @Override public void onDiscoveryStarted(String type) {}
        @Override public void onDiscoveryStopped(String type) {}
        @Override public void onServiceLost(NsdServiceInfo s) {}
    }
}
