package vn.inhaimat;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.print.PrintAttributes;
import android.print.PrinterCapabilitiesInfo;
import android.print.PrinterId;
import android.print.PrinterInfo;
import android.printservice.PrintJob;
import android.printservice.PrintService;
import android.printservice.PrinterDiscoverySession;

import androidx.core.app.NotificationCompat;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.List;

/** Hiện TMCPrint như một máy in trong mọi app. Tài liệu in vào đây sẽ mở trong app để in 2 mặt. */
public class TmcPrintService extends PrintService {
    static volatile int received; // số tài liệu đã nhận, để kiểm thử

    private final Handler main = new Handler(Looper.getMainLooper());

    static File inbox(Context c) {
        File d = new File(c.getFilesDir(), "inbox");
        d.mkdirs();
        return d;
    }

    @Override
    protected PrinterDiscoverySession onCreatePrinterDiscoverySession() {
        return new Session();
    }

    @Override
    protected void onRequestCancelPrintJob(PrintJob job) {
        job.cancel();
    }

    @Override
    protected void onPrintJobQueued(PrintJob job) {
        if (!job.start()) return;
        ParcelFileDescriptor data = job.getDocument().getData();
        String name = job.getInfo().getLabel().replaceAll("(?i)\\.pdf$", "").replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        String base = name.isEmpty() ? "Tài liệu" : name.length() > 60 ? name.substring(0, 60) : name;
        new Thread(() -> {
            String error = null;
            File part = new File(inbox(this), System.nanoTime() + ".part");
            try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(data)) {
                Files.copy(in, part.toPath(), StandardCopyOption.REPLACE_EXISTING);
                Files.move(part.toPath(), new File(inbox(this), base + ".pdf").toPath(), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException | RuntimeException e) {
                part.delete();
                error = "Không nhận được tài liệu";
            }
            String failed = error;
            main.post(() -> {
                if (failed != null) {
                    job.fail(failed);
                    return;
                }
                received++;
                job.complete();
                open(base);
            });
        }, "inbox").start();
    }

    /** Android có thể chặn tự mở app, nên kèm một thông báo để bấm. */
    private void open(String name) {
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("jobs", "Tài liệu chờ in", NotificationManager.IMPORTANCE_HIGH));
        nm.notify(1, new NotificationCompat.Builder(this, "jobs")
                .setSmallIcon(R.drawable.ic_print)
                .setContentTitle("Bấm để in 2 mặt")
                .setContentText(name)
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE))
                .build());
        try {
            startActivity(i);
        } catch (RuntimeException e) {
            // Đã có thông báo.
        }
    }

    private final class Session extends PrinterDiscoverySession {
        private void show() {
            PrinterId id = generatePrinterId("tmcprint");
            PrinterCapabilitiesInfo caps = new PrinterCapabilitiesInfo.Builder(id)
                    .addMediaSize(PrintAttributes.MediaSize.ISO_A4, true)
                    .addMediaSize(PrintAttributes.MediaSize.ISO_A5, false)
                    .addMediaSize(PrintAttributes.MediaSize.NA_LETTER, false)
                    .addResolution(new PrintAttributes.Resolution("600", "600 dpi", 600, 600), true)
                    .setColorModes(PrintAttributes.COLOR_MODE_COLOR | PrintAttributes.COLOR_MODE_MONOCHROME,
                            PrintAttributes.COLOR_MODE_COLOR)
                    .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                    .build();
            addPrinters(Collections.singletonList(
                    new PrinterInfo.Builder(id, "TMCPrint (in 2 mặt)", PrinterInfo.STATUS_IDLE)
                            .setCapabilities(caps).build()));
        }

        @Override public void onStartPrinterDiscovery(List<PrinterId> priority) { show(); }
        @Override public void onStartPrinterStateTracking(PrinterId id) { show(); }
        @Override public void onValidatePrinters(List<PrinterId> ids) { show(); }
        @Override public void onStopPrinterDiscovery() {}
        @Override public void onStopPrinterStateTracking(PrinterId id) {}
        @Override public void onDestroy() {}
    }
}
