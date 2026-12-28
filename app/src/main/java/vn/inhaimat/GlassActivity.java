package vn.inhaimat;

import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Scan bằng mặt kính máy in: xem trước nhanh, chọn vùng, scan thật rồi xem lại. */
public class GlassActivity extends AppCompatActivity {
    static final String COPY = "copy";       // vào: 0 là scan, 1 hoặc 2 là photo mấy mặt
    static final int FIND = RESULT_FIRST_USER; // ra: cần tìm lại máy scan

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Profiles profiles;
    private ArrayList<String> pages = new ArrayList<>();
    private File result;
    private int copy;
    private boolean busy, previewed;
    private String doing = "";

    private CornerView area;
    private ImageView image;
    private TextView title;
    private Button preview, scan, again, next, done;
    private MaterialButtonToggleGroup dpi, color;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        int surface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurface, 0);
        getWindow().setStatusBarColor(surface);
        getWindow().setNavigationBarColor(surface);
        setContentView(R.layout.glass);
        profiles = new Profiles(getSharedPreferences("printer", MODE_PRIVATE));
        copy = getIntent().getIntExtra(COPY, 0);
        if (state != null) pages = state.getStringArrayList("pages");
        area = findViewById(R.id.glassArea);
        image = findViewById(R.id.glassImage);
        title = findViewById(R.id.glassTitle);
        preview = findViewById(R.id.glassPreview);
        scan = findViewById(R.id.glassScan);
        again = findViewById(R.id.glassAgain);
        next = findViewById(R.id.glassNext);
        done = findViewById(R.id.glassDone);
        dpi = findViewById(R.id.glassDpi);
        color = findViewById(R.id.glassColor);
        area.keepRectangle();
        findViewById(R.id.glassOptions).setVisibility(copy > 0 ? View.GONE : View.VISIBLE);

        preview.setOnClickListener(v -> preview());
        scan.setOnClickListener(v -> scan());
        again.setOnClickListener(v -> {
            result = null;
            refresh();
        });
        next.setOnClickListener(v -> {
            keep();
            previewed = false;
            area.set(null, area.corners());
            refresh();
        });
        done.setOnClickListener(v -> {
            keep();
            setResult(RESULT_OK, new Intent().putStringArrayListExtra(CaptureActivity.PAGES, pages));
            finish();
        });
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (busy) return;
                int n = pages.size() + (result == null ? 0 : 1);
                if (n == 0) finish();
                else new MaterialAlertDialogBuilder(GlassActivity.this)
                        .setTitle("Bỏ " + n + " trang đã scan?")
                        .setNegativeButton("Ở lại", null)
                        .setPositiveButton("Bỏ", (d, w) -> finish()).show();
            }
        });
        arrange(getResources().getConfiguration());
        refresh();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putStringArrayList("pages", pages);
    }

    @Override
    protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration c) {
        super.onConfigurationChanged(c);
        arrange(c);
    }

    /** Màn hình ngang: ảnh chiếm hết chiều cao, nút nằm bên phải. */
    private void arrange(Configuration c) {
        boolean wide = c.screenWidthDp >= 700 && c.screenWidthDp > c.screenHeightDp;
        float dp = getResources().getDisplayMetrics().density;
        LinearLayout root = findViewById(R.id.glassRoot);
        root.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        View stage = findViewById(R.id.glassStage), panel = findViewById(R.id.glassPanel);
        stage.setLayoutParams(wide ? new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1)
                : new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        panel.setLayoutParams(new LinearLayout.LayoutParams(wide ? Math.round(340 * dp) : LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private void keep() {
        if (result != null) pages.add(result.getPath());
        result = null;
    }

    private void refresh() {
        boolean seen = result != null;
        int n = pages.size() + 1;
        String page = copy == 2 ? (n % 2 == 1 ? "mặt trước" : "mặt sau") + " tờ " + (n + 1) / 2 : "trang " + n;
        title.setText(busy ? doing
                : seen ? "Xem lại " + page
                : previewed && copy > 0 ? "Thấy ổn thì bấm Scan"
                : previewed ? "Kéo 4 góc để chọn vùng cần lấy, rồi bấm Scan"
                : copy == 2 && n % 2 == 0 ? "Lật tờ giấy trên mặt kính sang mặt sau, rồi bấm Scan"
                : "Đặt " + page + " úp lên mặt kính và đậy nắp");
        image.setVisibility(seen || previewed && copy > 0 ? View.VISIBLE : View.GONE);
        area.setVisibility(!seen && previewed && copy == 0 ? View.VISIBLE : View.GONE);
        findViewById(R.id.glassEmpty).setVisibility(!seen && !previewed && !busy ? View.VISIBLE : View.GONE);
        findViewById(R.id.glassBusy).setVisibility(busy ? View.VISIBLE : View.GONE);
        preview.setVisibility(seen ? View.GONE : View.VISIBLE);
        preview.setText(previewed ? "Xem trước lại" : "Xem trước");
        scan.setVisibility(seen ? View.GONE : View.VISIBLE);
        again.setVisibility(seen ? View.VISIBLE : View.GONE);
        next.setVisibility(seen ? View.VISIBLE : View.GONE);
        next.setText(copy == 2 && n % 2 == 1 ? "Lật sang mặt sau" : copy > 0 ? "Tờ tiếp" : "Trang tiếp");
        done.setVisibility(seen || !pages.isEmpty() ? View.VISIBLE : View.GONE);
        done.setText((copy > 0 ? "In luôn" : "Xong") + " (" + (pages.size() + (seen ? 1 : 0)) + ")");
        for (Button b : new Button[] {preview, scan, again, next, done}) b.setEnabled(!busy);
    }

    private void preview() {
        run("Đang xem trước…", 75, false, new float[] {0, 0, 1, 1}, f -> {
            Bitmap b = fit(f);
            main.post(() -> {
                float w = b.getWidth(), h = b.getHeight();
                area.set(b, new float[] {0, 0, w, 0, w, h, 0, h});
                if (copy > 0) image.setImageBitmap(b); // photo luôn lấy cả tờ, không cần chọn vùng
                previewed = true;
            });
        });
    }

    private void scan() {
        float[] region = {0, 0, 1, 1};
        if (previewed && copy == 0 && area.bitmap() != null) {
            float[] q = area.corners();
            float w = area.bitmap().getWidth(), h = area.bitmap().getHeight();
            region = new float[] {q[0] / w, q[1] / h, q[4] / w, q[5] / h};
            if (region[2] - region[0] < 0.03f || region[3] - region[1] < 0.03f) {
                toast("Vùng chọn quá nhỏ");
                return;
            }
        }
        int id = dpi.getCheckedButtonId();
        int want = copy > 0 || id == R.id.dpi300 ? 300 : id == R.id.dpi600 ? 600 : 150;
        run("Đang scan…", want, copy == 0 && color.getCheckedButtonId() == R.id.colorGray, region, f -> {
            Bitmap b = fit(f);
            main.post(() -> {
                result = f;
                image.setImageBitmap(b);
            });
        });
    }

    /** Ảnh vừa đủ để xem trên màn hình. */
    static Bitmap fit(File f) throws IOException {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(f), (d, info, s) -> {
            d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            int big = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
            if (big > 2000) d.setTargetSampleSize((big + 1999) / 2000);
        });
    }

    private interface Got { void run(File f) throws Exception; }

    private void run(String what, int want, boolean gray, float[] region, Got got) {
        busy = true;
        doing = what;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        refresh();
        Profiles.Printer p = profiles.now();
        worker.execute(() -> {
            String error = null;
            try {
                got.run(fetch(p, want, gray, region));
            } catch (Exception | OutOfMemoryError e) {
                error = String.valueOf(e.getMessage());
            }
            String failed = error;
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                busy = false;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                profiles.save();
                refresh();
                if (failed != null) explain(failed);
            });
        });
    }

    private File fetch(Profiles.Printer p, int want, boolean gray, float[] region) throws IOException, InterruptedException {
        List<String> tries = new ArrayList<>();
        if (!p.scanUrl.isEmpty()) tries.add(p.scanUrl);
        if (!p.url.isEmpty()) for (String u : DirectPrint.scanUrls(p.url)) if (!tries.contains(u)) tries.add(u);
        IOException first = null;
        for (int round = 0; round < 2; round++) {
            for (String base : tries) {
                try {
                    File f = Escl.scan(base, CaptureActivity.dir(this), want, gray, region);
                    p.scanUrl = base;
                    return f;
                } catch (IOException e) {
                    if (first == null) first = e;
                }
            }
            if (round == 1 || p.url.isEmpty()) break;
            String at;
            try { // có thể máy đã đổi địa chỉ
                at = DirectPrint.reach(this, p.url, p.model, () -> main.post(() -> {
                    doing = "Máy không ở địa chỉ cũ, đang tìm lại…";
                    refresh();
                }));
            } catch (IOException e) {
                break;
            }
            if (at.equals(p.url)) break;
            p.url = at;
            tries = DirectPrint.scanUrls(at);
        }
        throw first == null ? new IOException("Chưa biết máy scan ở đâu") : first;
    }

    private void explain(String why) {
        MaterialAlertDialogBuilder b = new MaterialAlertDialogBuilder(this)
                .setTitle("Không scan được")
                .setMessage(why + "\n\nKiểm tra máy đã bật và cùng Wi-Fi.")
                .setNegativeButton("Đóng", null);
        if (pages.isEmpty() && result == null) {
            b.setPositiveButton("Tìm máy scan khác", (d, w) -> {
                setResult(FIND);
                finish();
            });
        }
        b.show();
    }

    private void toast(String s) {
        Toast.makeText(getApplicationContext(), s, Toast.LENGTH_LONG).show();
    }
}
