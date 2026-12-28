package vn.inhaimat;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.AspectRatio;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.core.resolutionselector.AspectRatioStrategy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.common.util.concurrent.ListenableFuture;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Scan bằng camera, phủ kín màn hình. Mỗi trang đi qua 3 bước: chụp, chỉnh 4 góc, xem trước.
 * Dùng cho scan nhiều trang và giấy tờ 2 mặt.
 */
public class CaptureActivity extends AppCompatActivity {
    static final String CARD = "card";    // vào: chế độ giấy tờ
    static final String PAGES = "pages";  // ra: danh sách ảnh đã nắn
    static final String PDF = "pdf";      // ra: trang giấy tờ
    private static final int PICK = 2;

    private enum Step { SHOOT, EDIT, REVIEW }

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService eyes = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private ArrayList<String> pages = new ArrayList<>();
    private Step step = Step.SHOOT;
    private boolean card, busy, ready;
    private Bitmap photo;
    private File flat;
    private ProcessCameraProvider provider;
    private ImageCapture capture;
    private ImageAnalysis analysis;
    private Camera camera;

    private CornerView corners;
    private OutlineView outline;
    private ImageView result;
    private TextView hint, title;
    private Button shoot, doneCamera, accept, next, done, torch;
    private CompoundButton clean;
    private MaterialButtonToggleGroup size;

    static File dir(android.content.Context c) {
        File d = new File(c.getCacheDir(), "scan");
        d.mkdirs();
        return d;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.capture);
        hideBars();
        card = getIntent().getBooleanExtra(CARD, false);
        corners = findViewById(R.id.corners);
        outline = findViewById(R.id.outline);
        result = findViewById(R.id.captureResult);
        hint = findViewById(R.id.cameraHint);
        title = findViewById(R.id.captureTitle);
        shoot = findViewById(R.id.shoot);
        doneCamera = findViewById(R.id.doneCamera);
        accept = findViewById(R.id.accept);
        next = findViewById(R.id.next);
        done = findViewById(R.id.done);
        torch = findViewById(R.id.torch);
        clean = findViewById(R.id.clean);
        size = findViewById(R.id.cardSize);
        if (state != null) pages = state.getStringArrayList("pages");

        shoot.setOnClickListener(v -> shoot());
        findViewById(R.id.gallery).setOnClickListener(v -> pick());
        torch.setOnClickListener(v -> {
            Integer on = camera == null ? null : camera.getCameraInfo().getTorchState().getValue();
            if (on != null) camera.getCameraControl().enableTorch(on == 0);
        });
        doneCamera.setOnClickListener(v -> finishPages());
        findViewById(R.id.again).setOnClickListener(v -> to(Step.SHOOT));
        findViewById(R.id.turn).setOnClickListener(v -> turn());
        accept.setOnClickListener(v -> flatten());
        findViewById(R.id.fix).setOnClickListener(v -> to(Step.EDIT));
        clean.setOnCheckedChangeListener((v, on) -> {
            if (step == Step.REVIEW && !busy) flatten();
        });
        next.setOnClickListener(v -> {
            keep();
            if (card && pages.size() == 2) finishPages();
            else to(Step.SHOOT);
        });
        done.setOnClickListener(v -> {
            keep();
            finishPages();
        });
        findViewById(R.id.closeCamera).setOnClickListener(v -> leave());
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (busy) return;
                if (step == Step.REVIEW) to(Step.EDIT);
                else if (step == Step.EDIT) to(Step.SHOOT);
                else leave();
            }
        });
        to(Step.SHOOT);
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera();
        else requestPermissions(new String[] {Manifest.permission.CAMERA}, 1);
    }

    private void hideBars() {
        WindowInsetsControllerCompat c = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        c.hide(WindowInsetsCompat.Type.systemBars());
        c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) hideBars();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putStringArrayList("pages", pages);
    }

    @Override
    protected void onDestroy() {
        worker.shutdown();
        eyes.shutdown();
        super.onDestroy();
    }

    private void leave() {
        if (pages.isEmpty()) {
            finish();
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("Bỏ " + pages.size() + " trang đã scan?")
                .setNegativeButton("Ở lại", null)
                .setPositiveButton("Bỏ", (d, w) -> finish()).show();
    }

    // ---- Camera ----

    @Override
    public void onRequestPermissionsResult(int code, @NonNull String[] names, @NonNull int[] granted) {
        super.onRequestPermissionsResult(code, names, granted);
        if (granted.length > 0 && granted[0] == PackageManager.PERMISSION_GRANTED) startCamera();
        else noCamera("App chưa được dùng camera. Cho phép trong Cài đặt của máy, hoặc bấm Chọn ảnh.");
    }

    private void noCamera(String why) {
        ready = false;
        hint.setText(why);
        refresh();
    }

    private void startCamera() {
        ListenableFuture<ProcessCameraProvider> f = ProcessCameraProvider.getInstance(this);
        f.addListener(() -> {
            if (isDestroyed()) return;
            try {
                provider = f.get();
                bind();
            } catch (Exception e) {
                noCamera("Không mở được camera. Bạn vẫn có thể bấm Chọn ảnh.");
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void bind() throws Exception {
        PreviewView finder = findViewById(R.id.finder);
        ResolutionSelector ratio = new ResolutionSelector.Builder()
                .setAspectRatioStrategy(new AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO))
                .build();
        Preview preview = new Preview.Builder().setResolutionSelector(ratio).build();
        preview.setSurfaceProvider(finder.getSurfaceProvider());
        capture = new ImageCapture.Builder().setResolutionSelector(ratio)
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build();
        analysis = new ImageAnalysis.Builder().setResolutionSelector(ratio)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888).build();
        analysis.setAnalyzer(eyes, this::look);
        CameraSelector which = provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
                ? CameraSelector.DEFAULT_BACK_CAMERA : CameraSelector.DEFAULT_FRONT_CAMERA;
        provider.unbindAll();
        camera = provider.bindToLifecycle(this, which, preview, capture, analysis);
        torch.setVisibility(camera.getCameraInfo().hasFlashUnit() ? View.VISIBLE : View.GONE);
        ready = true;
        hint.setText("Đưa cả tờ giấy vào khung hình");
        refresh();
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration c) {
        super.onConfigurationChanged(c);
        if (getDisplay() == null || capture == null) return;
        capture.setTargetRotation(getDisplay().getRotation());
        analysis.setTargetRotation(getDisplay().getRotation());
    }

    @Override
    public android.view.Display getDisplay() {
        return android.os.Build.VERSION.SDK_INT >= 30 ? super.getDisplay() : getWindowManager().getDefaultDisplay();
    }

    /** Dò mép giấy trên hình camera thu nhỏ, chạy ở luồng riêng. */
    private void look(ImageProxy image) {
        float[] found = null;
        int turned = image.getImageInfo().getRotationDegrees(), iw = image.getWidth(), ih = image.getHeight();
        try {
            int step = Math.max(1, Math.max(iw, ih) / 200), w = iw / step, h = ih / step;
            ByteBuffer b = image.getPlanes()[0].getBuffer();
            int stride = image.getPlanes()[0].getRowStride(), pixel = image.getPlanes()[0].getPixelStride();
            int[] px = new int[w * h];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int at = y * step * stride + x * step * pixel;
                    px[y * w + x] = 0xFF000000 | (b.get(at) & 255) << 16 | (b.get(at + 1) & 255) << 8 | (b.get(at + 2) & 255);
                }
            }
            float[] q = ScanMath.corners(px, w, h);
            if (q != null) {
                found = new float[8];
                for (int i = 0; i < 4; i++) {
                    float x = q[2 * i] / w, y = q[2 * i + 1] / h;
                    found[2 * i] = turned == 90 ? 1 - y : turned == 180 ? 1 - x : turned == 270 ? y : x;
                    found[2 * i + 1] = turned == 90 ? x : turned == 180 ? 1 - y : turned == 270 ? 1 - x : y;
                }
            }
        } catch (RuntimeException e) {
            // Khung hình lỗi thì bỏ qua.
        } finally {
            image.close();
        }
        float[] q = found;
        boolean side = turned % 180 != 0;
        main.post(() -> {
            outline.show(q, side ? ih : iw, side ? iw : ih);
            if (ready) hint.setText(q == null ? "Đưa cả tờ giấy vào khung hình" : "Đã thấy tờ giấy, bấm Chụp");
        });
        try {
            Thread.sleep(120); // khoảng 6 lần mỗi giây là đủ, đỡ nóng máy
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void shoot() {
        if (busy || capture == null) return;
        File f;
        try {
            f = File.createTempFile("photo", ".jpg", dir(this));
        } catch (IOException e) {
            toast("Không đủ chỗ lưu ảnh");
            return;
        }
        busy = true;
        refresh();
        capture.takePicture(new ImageCapture.OutputFileOptions.Builder(f).build(), ContextCompat.getMainExecutor(this),
                new ImageCapture.OnImageSavedCallback() {
                    @Override public void onImageSaved(@NonNull ImageCapture.OutputFileResults r) {
                        busy = false;
                        open(Uri.fromFile(f));
                    }

                    @Override public void onError(@NonNull ImageCaptureException e) {
                        busy = false;
                        refresh();
                        toast("Chụp không được, thử lại");
                    }
                });
    }

    private void pick() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), PICK);
        } catch (ActivityNotFoundException e) {
            toast("Máy không có trình chọn ảnh");
        }
    }

    @Override
    protected void onActivityResult(int request, int code, Intent data) {
        super.onActivityResult(request, code, data);
        if (code == RESULT_OK && request == PICK && data != null && data.getData() != null) open(data.getData());
    }

    // ---- Chỉnh góc và xem trước ----

    private void to(Step s) {
        step = s;
        if (s == Step.SHOOT) {
            photo = null;
            flat = null;
            result.setImageBitmap(null);
        }
        refresh();
    }

    private void refresh() {
        show(R.id.cameraPane, step == Step.SHOOT);
        show(R.id.workPane, step != Step.SHOOT);
        show(R.id.corners, step == Step.EDIT);
        show(R.id.captureResult, step == Step.REVIEW);
        show(R.id.editBar, step == Step.EDIT);
        show(R.id.reviewBar, step == Step.REVIEW);
        size.setVisibility(card && pages.isEmpty() ? View.VISIBLE : View.GONE); // hai mặt phải cùng cỡ
        String page = card ? (pages.isEmpty() ? "Mặt trước" : "Mặt sau") : "Trang " + (pages.size() + 1);
        ((TextView) findViewById(R.id.cameraTitle)).setText(page);
        title.setText(busy ? "Đang xử lý…" : step == Step.EDIT ? page + ": kéo 4 góc cho khớp mép giấy" : page + ": xem trước");
        shoot.setEnabled(ready && !busy);
        doneCamera.setText("Xong (" + pages.size() + ")");
        doneCamera.setEnabled(!pages.isEmpty() && !busy);
        for (int id : new int[] {R.id.again, R.id.turn, R.id.accept, R.id.fix, R.id.next, R.id.done, R.id.clean, R.id.gallery}) {
            findViewById(id).setEnabled(!busy);
        }
        next.setText(card ? "Chụp mặt sau" : "Trang tiếp");
        show(R.id.next, !card || pages.isEmpty());
        done.setText(card && pages.isEmpty() ? "Chỉ 1 mặt" : "Xong");
    }

    private void show(int id, boolean on) {
        findViewById(id).setVisibility(on ? View.VISIBLE : View.GONE);
    }

    void open(Uri uri) {
        run(() -> {
            ImageDecoder.Source src = "file".equals(uri.getScheme())
                    ? ImageDecoder.createSource(new File(uri.getPath()))
                    : ImageDecoder.createSource(getContentResolver(), uri);
            Bitmap b = ImageDecoder.decodeBitmap(src, (dec, info, s) -> {
                dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                int big = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                if (big > 4200) dec.setTargetSampleSize((big + 4199) / 4200);
            });
            float[] q = detect(b);
            main.post(() -> {
                photo = b;
                corners.set(b, q);
                to(Step.EDIT);
            });
        });
    }

    private static float[] detect(Bitmap b) {
        float s = 240f / Math.max(b.getWidth(), b.getHeight());
        int w = Math.max(1, Math.round(b.getWidth() * s)), h = Math.max(1, Math.round(b.getHeight() * s));
        Bitmap small = Bitmap.createScaledBitmap(b, w, h, true);
        int[] px = new int[w * h];
        small.getPixels(px, 0, w, 0, 0, w, h);
        float[] q = ScanMath.corners(px, w, h);
        if (q == null) {
            float x = b.getWidth() * 0.08f, y = b.getHeight() * 0.08f, r = b.getWidth() - x, d = b.getHeight() - y;
            return new float[] {x, y, r, y, r, d, x, d};
        }
        for (int i = 0; i < 8; i++) q[i] *= i % 2 == 0 ? (float) b.getWidth() / w : (float) b.getHeight() / h;
        return q;
    }

    private void turn() {
        Bitmap b = photo;
        if (b == null) return;
        float[] q = corners.corners();
        run(() -> {
            Matrix m = new Matrix();
            m.setRotate(90);
            Bitmap r = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
            float[] p = new float[8];
            for (int i = 0; i < 4; i++) { // góc dưới-trái cũ thành trên-trái mới
                int o = (i + 3) % 4;
                p[2 * i] = b.getHeight() - q[2 * o + 1];
                p[2 * i + 1] = q[2 * o];
            }
            main.post(() -> {
                photo = r;
                corners.set(r, p);
            });
        });
    }

    private double[] cardSize() {
        return size.getCheckedButtonId() == R.id.sizePassport ? new double[] {125, 88} : new double[] {85.6, 53.98};
    }

    private void flatten() {
        Bitmap b = photo;
        if (b == null) return;
        float[] q = corners.corners();
        double[] mm = card ? cardSize() : new double[] {0, 0};
        boolean better = clean.isChecked();
        run(() -> {
            File f = PaperMaker.flatten(dir(this), b, q, mm[0], mm[1], better);
            Bitmap shown = GlassActivity.fit(f);
            main.post(() -> {
                flat = f;
                result.setImageBitmap(shown);
                to(Step.REVIEW);
            });
        });
    }

    private void keep() {
        if (flat != null) pages.add(flat.getPath());
        flat = null;
    }

    private void finishPages() {
        if (pages.isEmpty()) return;
        if (!card) {
            setResult(RESULT_OK, new Intent().putStringArrayListExtra(PAGES, pages));
            finish();
            return;
        }
        double[] mm = cardSize();
        run(() -> {
            List<File> files = new ArrayList<>();
            for (String p : pages) files.add(new File(p));
            File pdf = PaperMaker.card(getCacheDir(), files, mm[0], mm[1]);
            main.post(() -> {
                setResult(RESULT_OK, new Intent().putExtra(PDF, pdf.getPath()));
                finish();
            });
        });
    }

    private interface Work { void run() throws Exception; }

    private void run(Work w) {
        busy = true;
        refresh();
        worker.execute(() -> {
            String error = null;
            try {
                w.run();
            } catch (Exception | OutOfMemoryError e) {
                error = String.valueOf(e.getMessage());
            }
            String failed = error;
            main.post(() -> {
                if (isDestroyed()) return;
                busy = false;
                refresh();
                if (failed != null) toast("Có lỗi: " + failed);
            });
        });
    }

    private void toast(String s) {
        Toast.makeText(getApplicationContext(), s, Toast.LENGTH_LONG).show();
    }
}
