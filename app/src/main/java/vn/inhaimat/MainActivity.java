package vn.inhaimat;

import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.print.PrintAttributes;
import android.print.PrintJob;
import android.print.PrintManager;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;

import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {
    private static final int PICK_PDF = 1;
    private static final int PICK_IMAGES = 2;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private DocLoader.Doc doc;
    private Job waitingFlip; // đang chờ người dùng lật giấy
    private AlertDialog dialog;

    private TextView fileName, fileInfo, summary;
    private ImageView thumb;
    private Button print, printBack;
    private RadioGroup mode, binding;
    private MaterialButtonToggleGroup nup;
    private EditText range;
    private CompoundButton margin, reverse, rotate;

    /** Cài đặt được chốt lúc bấm In, để lượt mặt sau luôn khớp lượt mặt trước. */
    private static final class Job {
        DocLoader.Doc doc;
        int nUp;
        boolean margins;
        List<PrintPlan.Side> fronts;
        List<PrintPlan.Side> backs;
        boolean test;
    }

    /** Giữ lại khi màn hình được tạo lại, ví dụ lúc đổi sáng/tối. */
    private static final class Kept {
        DocLoader.Doc doc;
        Job waitingFlip;
    }

    private interface Next { void run(); }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        int surface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurface, 0);
        getWindow().setStatusBarColor(surface);
        getWindow().setNavigationBarColor(surface);
        setContentView(R.layout.main);
        prefs = getSharedPreferences("printer", MODE_PRIVATE);

        fileName = findViewById(R.id.fileName);
        fileInfo = findViewById(R.id.fileInfo);
        summary = findViewById(R.id.summary);
        thumb = findViewById(R.id.thumb);
        print = findViewById(R.id.print);
        printBack = findViewById(R.id.printBack);
        mode = findViewById(R.id.mode);
        nup = findViewById(R.id.nup);
        binding = findViewById(R.id.binding);
        range = findViewById(R.id.range);
        margin = findViewById(R.id.margin);
        reverse = findViewById(R.id.reverse);
        rotate = findViewById(R.id.rotate);

        reverse.setChecked(prefs.getBoolean("reverse", false));
        rotate.setChecked(prefs.getBoolean("rotate", false));
        reverse.setOnCheckedChangeListener((v, on) -> prefs.edit().putBoolean("reverse", on).apply());
        rotate.setOnCheckedChangeListener((v, on) -> prefs.edit().putBoolean("rotate", on).apply());

        findViewById(R.id.pickPdf).setOnClickListener(v -> pick("application/pdf", PICK_PDF));
        findViewById(R.id.pickImages).setOnClickListener(v -> pick("image/*", PICK_IMAGES));
        findViewById(R.id.calibrate).setOnClickListener(v -> startTest());
        findViewById(R.id.printers).setOnClickListener(v -> openPrintSettings());
        print.setOnClickListener(v -> startPrint(false));
        printBack.setOnClickListener(v -> startPrint(true));

        mode.setOnCheckedChangeListener((g, id) -> refresh());
        nup.addOnButtonCheckedListener((g, id, on) -> refresh());
        range.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) { refresh(); }
        });

        setUpTheme();

        Object last = getLastCustomNonConfigurationInstance();
        if (last instanceof Kept) {
            Kept kept = (Kept) last;
            if (kept.doc != null) showDoc(kept.doc);
            if (kept.waitingFlip != null) askFlip(kept.waitingFlip);
        }

        if (state == null) {
            File[] old = getCacheDir().listFiles((d, n) -> n.endsWith(".pdf"));
            if (old != null) for (File f : old) f.delete();
            handleIntent(getIntent());
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onPostCreate(Bundle state) {
        super.onPostCreate(state);
        refresh(); // các lựa chọn vừa được khôi phục
    }

    @Override
    @SuppressWarnings("deprecation")
    public Object onRetainCustomNonConfigurationInstance() {
        Kept k = new Kept();
        k.doc = doc;
        k.waitingFlip = waitingFlip;
        return k;
    }

    private void setUpTheme() {
        MaterialButtonToggleGroup theme = findViewById(R.id.theme);
        theme.setSaveEnabled(false);
        int now = AppCompatDelegate.getDefaultNightMode();
        theme.check(now == AppCompatDelegate.MODE_NIGHT_YES ? R.id.themeDark
                : now == AppCompatDelegate.MODE_NIGHT_NO ? R.id.themeLight : R.id.themeSystem);
        theme.addOnButtonCheckedListener((g, id, on) -> {
            if (!on) return;
            int night = id == R.id.themeDark ? AppCompatDelegate.MODE_NIGHT_YES
                    : id == R.id.themeLight ? AppCompatDelegate.MODE_NIGHT_NO
                    : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
            if (night == AppCompatDelegate.getDefaultNightMode()) return;
            getSharedPreferences("ui", MODE_PRIVATE).edit().putInt("night", night).apply();
            AppCompatDelegate.setDefaultNightMode(night);
        });
    }

    private void show(AlertDialog.Builder b) {
        dialog = b.show();
    }

    @Override
    protected void onDestroy() {
        if (dialog != null) dialog.dismiss();
        worker.shutdown();
        super.onDestroy();
    }

    // ---- Chọn tài liệu ----

    private void pick(String type, int code) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(type)
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, code == PICK_IMAGES);
        try {
            startActivityForResult(i, code);
        } catch (ActivityNotFoundException e) {
            toast("Máy không có trình chọn file");
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        load(uris);
    }

    @SuppressWarnings("deprecation")
    private void handleIntent(Intent i) {
        if (i == null || i.getAction() == null) return;
        List<Uri> uris = new ArrayList<>();
        switch (i.getAction()) {
            case Intent.ACTION_VIEW:
                if (i.getData() != null) uris.add(i.getData());
                break;
            case Intent.ACTION_SEND:
                Uri one = i.getParcelableExtra(Intent.EXTRA_STREAM);
                if (one != null) uris.add(one);
                break;
            case Intent.ACTION_SEND_MULTIPLE:
                ArrayList<Uri> many = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (many != null) uris.addAll(many);
                break;
            default:
                break;
        }
        load(uris);
    }

    private void load(List<Uri> uris) {
        if (uris.isEmpty()) return;
        fileInfo.setText("Đang mở…");
        print.setEnabled(false);
        printBack.setEnabled(false);
        worker.execute(() -> {
            try {
                DocLoader.Doc d = DocLoader.load(this, uris);
                main.post(() -> {
                    showDoc(d);
                    if (range.length() > 0) range.setText("");
                    refresh();
                });
            } catch (Exception | OutOfMemoryError e) {
                main.post(() -> {
                    fileInfo.setText(doc == null ? "Chưa mở được tài liệu nào." : doc.pageCount + " trang");
                    refresh();
                    if (!isFinishing()) message("Không mở được file", String.valueOf(e.getMessage()));
                });
            }
        });
    }

    private void showDoc(DocLoader.Doc d) {
        doc = d;
        fileName.setText(d.name);
        fileInfo.setText(d.pageCount + " trang");
        thumb.setImageBitmap(d.thumb);
        thumb.setVisibility(View.VISIBLE);
    }

    // ---- Tuỳ chọn ----

    private int nUp() {
        int id = nup.getCheckedButtonId();
        return id == R.id.nup2 ? 2 : id == R.id.nup4 ? 4 : 1;
    }

    private boolean is(int modeId) {
        return mode.getCheckedRadioButtonId() == modeId;
    }

    private void refresh() {
        boolean manual = is(R.id.modeManual);
        print.setText(manual ? "In mặt trước" : "In");
        printBack.setVisibility(manual ? View.VISIBLE : View.GONE);
        boolean ok = false;
        if (doc == null) {
            summary.setText("Chọn tài liệu để bắt đầu.");
        } else {
            try {
                int pages = PrintPlan.parseRange(range.getText().toString(), doc.pageCount).size();
                int sides = (pages + nUp() - 1) / nUp();
                int sheets = is(R.id.modeSingle) ? sides : (sides + 1) / 2;
                summary.setText(pages + " trang, dùng " + sheets + " tờ giấy.");
                ok = true;
            } catch (IllegalArgumentException e) {
                summary.setText(e.getMessage());
            }
        }
        print.setEnabled(ok);
        printBack.setEnabled(ok);
    }

    // ---- In ----

    private void startPrint(boolean backOnly) {
        if (doc == null) return;
        int n = nUp();
        List<PrintPlan.Side> sides;
        try {
            sides = PrintPlan.sides(PrintPlan.parseRange(range.getText().toString(), doc.pageCount), n);
        } catch (IllegalArgumentException e) {
            toast(e.getMessage());
            return;
        }
        boolean longEdge = PrintPlan.longEdge(
                binding.getCheckedRadioButtonId() == R.id.bindBook, doc.landscape, n);

        Job j = new Job();
        j.doc = doc;
        j.nUp = n;
        j.margins = margin.isChecked();

        if (!is(R.id.modeManual)) {
            int duplex = is(R.id.modeSingle) ? PrintAttributes.DUPLEX_MODE_NONE
                    : longEdge ? PrintAttributes.DUPLEX_MODE_LONG_EDGE
                    : PrintAttributes.DUPLEX_MODE_SHORT_EDGE;
            send(j, sides, duplex, j.doc.name, () -> {});
            return;
        }
        j.fronts = PrintPlan.fronts(sides);
        // Lật theo cạnh ngắn thì mặt sau ngược đầu so với cạnh dài.
        j.backs = PrintPlan.backs(sides, reverse.isChecked(), rotate.isChecked() == longEdge);
        if (backOnly) printBacks(j);
        else printFronts(j, sides.size() > 1);
    }

    private void printFronts(Job j, boolean hasBack) {
        send(j, j.fronts, PrintAttributes.DUPLEX_MODE_NONE, j.doc.name + " - mặt trước", () -> {
            if (hasBack) askFlip(j);
        });
    }

    private void askFlip(Job j) {
        waitingFlip = j;
        show(new MaterialAlertDialogBuilder(this)
                .setTitle("Lật giấy")
                .setMessage("1. Chờ máy in xong cả " + j.fronts.size() + " tờ mặt trước.\n\n"
                        + "2. Lấy nguyên chồng giấy ra, giữ đúng thứ tự.\n\n"
                        + "3. Đặt lại vào khay sao cho mặt trắng được in"
                        + (j.test ? ". Nhớ cách đặt này để lần sau làm y hệt." : ", giống cách bạn đặt lúc in thử.")
                        + "\n\n4. Bấm In mặt sau và chọn cùng máy in, khổ giấy, số bản.")
                .setCancelable(false)
                .setPositiveButton("In mặt sau", (d, w) -> {
                    waitingFlip = null;
                    printBacks(j);
                })
                .setNeutralButton("In lại mặt trước", (d, w) -> {
                    waitingFlip = null;
                    printFronts(j, true);
                })
                .setNegativeButton("Huỷ", (d, w) -> waitingFlip = null));
    }

    private void printBacks(Job j) {
        send(j, j.backs, PrintAttributes.DUPLEX_MODE_NONE, j.doc.name + " - mặt sau", () -> {
            if (j.test) askNumbers();
        });
    }

    private void send(Job j, List<PrintPlan.Side> sides, int duplex, String title, Next next) {
        PrintManager pm = getSystemService(PrintManager.class);
        if (pm == null) {
            message("Không in được", "Điện thoại này không hỗ trợ in.");
            return;
        }
        PrintAttributes attrs = new PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                .setDuplexMode(duplex)
                .build();
        PrintJob[] job = new PrintJob[1];
        SidesAdapter adapter = new SidesAdapter(j.doc.file, title, sides, j.nUp, j.doc.landscape, j.margins,
                // Chờ một chút để hệ thống cập nhật trạng thái huỷ.
                () -> main.postDelayed(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (job[0] == null || job[0].isCancelled()) toast("Đã huỷ in");
                    else next.run();
                }, 600));
        try {
            job[0] = pm.print(title, adapter, attrs);
        } catch (RuntimeException e) {
            message("Không in được", String.valueOf(e.getMessage()));
        }
    }

    // ---- In thử để căn chỉnh ----

    private void startTest() {
        worker.execute(() -> {
            try {
                DocLoader.Doc d = DocLoader.testDoc(this);
                main.post(() -> {
                    List<PrintPlan.Side> sides = PrintPlan.sides(PrintPlan.parseRange("", 4), 1);
                    Job j = new Job();
                    j.doc = d;
                    j.nUp = 1;
                    j.margins = true;
                    j.test = true;
                    j.fronts = PrintPlan.fronts(sides);
                    j.backs = PrintPlan.backs(sides, reverse.isChecked(), rotate.isChecked());
                    printFronts(j, true);
                });
            } catch (Exception e) {
                main.post(() -> toast("Không tạo được trang in thử"));
            }
        });
    }

    private void askNumbers() {
        show(new MaterialAlertDialogBuilder(this)
                .setTitle("Kiểm tra thứ tự")
                .setMessage("Xem tờ có MẶT TRƯỚC số 1. Mặt sau của tờ đó cũng là số 1 phải không?\n\n"
                        + "Nếu chữ mặt sau in đè lên mặt trước, bạn đã đặt giấy ngược: bấm Đặt sai giấy rồi in thử lại.")
                .setCancelable(false)
                .setPositiveButton("Đúng, số 1", (d, w) -> askDirection())
                .setNegativeButton("Không, số 2", (d, w) -> {
                    reverse.setChecked(!reverse.isChecked());
                    askDirection();
                })
                .setNeutralButton("Đặt sai giấy", null));
    }

    private void askDirection() {
        show(new MaterialAlertDialogBuilder(this)
                .setTitle("Kiểm tra chiều giấy")
                .setMessage("Lật tờ giấy sang bên như giở sách. Chữ mặt sau có đọc xuôi không?")
                .setCancelable(false)
                .setPositiveButton("Đọc xuôi", (d, w) -> toast("Đã lưu căn chỉnh"))
                .setNegativeButton("Bị ngược đầu", (d, w) -> {
                    rotate.setChecked(!rotate.isChecked());
                    toast("Đã lưu căn chỉnh");
                }));
    }

    // ---- Tiện ích ----

    private void openPrintSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_PRINT_SETTINGS));
        } catch (ActivityNotFoundException e) {
            toast("Mở Cài đặt và tìm mục In");
        }
    }

    private void message(String title, String text) {
        show(new MaterialAlertDialogBuilder(this).setTitle(title).setMessage(text).setPositiveButton("OK", null));
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
