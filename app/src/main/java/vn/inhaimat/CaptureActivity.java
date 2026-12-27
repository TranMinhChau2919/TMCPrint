package vn.inhaimat;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;

import com.google.android.material.button.MaterialButtonToggleGroup;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Chụp hoặc chọn ảnh, chỉnh 4 góc, nắn thẳng. Dùng cho scan nhiều trang và giấy tờ 2 mặt. */
public class CaptureActivity extends AppCompatActivity {
    static final String CARD = "card";    // vào: chế độ giấy tờ
    static final String PAGES = "pages";  // ra: danh sách ảnh đã nắn
    static final String PDF = "pdf";      // ra: trang giấy tờ
    private static final int SHOOT = 1;
    private static final int PICK = 2;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private ArrayList<String> pages = new ArrayList<>();
    private File photo;
    private boolean card, busy;
    private CornerView view;
    private TextView title;
    private Button accept, done, turn;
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
        setContentView(R.layout.capture);
        card = getIntent().getBooleanExtra(CARD, false);
        view = findViewById(R.id.corners);
        title = findViewById(R.id.captureTitle);
        accept = findViewById(R.id.accept);
        done = findViewById(R.id.done);
        turn = findViewById(R.id.turn);
        clean = findViewById(R.id.clean);
        size = findViewById(R.id.cardSize);
        size.setVisibility(card ? View.VISIBLE : View.GONE);
        if (state != null) {
            pages = state.getStringArrayList("pages");
            if (state.getString("photo") != null) photo = new File(state.getString("photo"));
        }
        findViewById(R.id.shoot).setOnClickListener(v -> shoot());
        findViewById(R.id.gallery).setOnClickListener(v -> pick());
        turn.setOnClickListener(v -> turn());
        accept.setOnClickListener(v -> accept());
        done.setOnClickListener(v -> finishPages());
        refresh();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putStringArrayList("pages", pages);
        if (photo != null) out.putString("photo", photo.getPath());
    }

    @Override
    protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }

    private void refresh() {
        boolean has = view.bitmap() != null;
        String step = card ? (pages.isEmpty() ? "Mặt trước" : "Mặt sau") : "Trang " + (pages.size() + 1);
        title.setText(busy ? "Đang xử lý…" : has ? step + ": kéo 4 góc cho khớp mép" : step + ": chụp hoặc chọn ảnh");
        accept.setText(card ? "Nhận mặt này" : "Nhận trang này");
        accept.setEnabled(has && !busy);
        turn.setEnabled(has && !busy);
        done.setText(card ? "Xong, chỉ 1 mặt" : "Xong (" + pages.size() + ")");
        done.setEnabled(!pages.isEmpty() && !busy);
    }

    private void shoot() {
        try {
            photo = File.createTempFile("photo", ".jpg", dir(this));
            Uri u = FileProvider.getUriForFile(this, getPackageName() + ".files", photo);
            startActivityForResult(new Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                    .putExtra(MediaStore.EXTRA_OUTPUT, u)
                    .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION), SHOOT);
        } catch (IOException | ActivityNotFoundException e) {
            toast("Không mở được camera. Hãy chụp trước rồi bấm Chọn ảnh.");
        }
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
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK) return;
        if (request == SHOOT && photo != null) open(Uri.fromFile(photo));
        if (request == PICK && data != null && data.getData() != null) open(data.getData());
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
            main.post(() -> view.set(b, q));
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
        Bitmap b = view.bitmap();
        float[] q = view.corners();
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
            main.post(() -> view.set(r, p));
        });
    }

    private double[] cardSize() {
        return size.getCheckedButtonId() == R.id.sizePassport ? new double[] {125, 88} : new double[] {85.6, 53.98};
    }

    private void accept() {
        Bitmap b = view.bitmap();
        float[] q = view.corners();
        double[] mm = card ? cardSize() : new double[] {0, 0};
        boolean better = clean.isChecked();
        run(() -> {
            File f = PaperMaker.flatten(dir(this), b, q, mm[0], mm[1], better);
            main.post(() -> {
                pages.add(f.getPath());
                size.setVisibility(View.GONE); // hai mặt phải cùng cỡ
                view.set(null, q);
                if (card && pages.size() == 2) finishPages();
            });
        });
    }

    private void finishPages() {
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
