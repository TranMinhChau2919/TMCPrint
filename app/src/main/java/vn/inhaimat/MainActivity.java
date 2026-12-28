package vn.inhaimat;

import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.IntentSender;
import android.content.SharedPreferences;
import android.Manifest;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.print.PrintAttributes;
import android.print.PrintJob;
import android.print.PrintManager;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;

import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions;
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning;
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public class MainActivity extends AppCompatActivity {
    private static final int PICK_PDF = 1;
    private static final int PICK_IMAGES = 2;
    private static final int PICK_MORE = 3;
    private static final int SAVE_PDF = 4;
    private static final int SCAN_GOOGLE = 5;
    private static final int SCAN_OWN = 6;
    private static final int SCAN_CARD = 7;
    private static final int EDIT_PAGES = 8;
    private static final int OPEN_NOTEBOOK = 9;
    private static final int[] MODES = {R.id.modeManual, R.id.modeAuto, R.id.modeSingle};
    private static final int[] NUPS = {R.id.nup1, R.id.nup2, R.id.nup4, R.id.nupBook};
    private static final int[] BINDINGS = {R.id.bindBook, R.id.bindCalendar};
    private static final int[] PAPERS = {R.id.paperA4, R.id.paperA5};

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Profiles profiles;
    private DocLoader.Doc doc;
    private Job waitingFlip; // đang chờ người dùng lật giấy
    private Job saveJob;     // đang chờ chọn nơi lưu
    private boolean saving, takingInbox;
    private DocLoader.Doc measuring;
    private ArrayList<Job> queue = new ArrayList<>();
    private Next afterLoad; // chạy một lần khi mở xong tài liệu
    private ArrayList<Uri> glassPages; // đã scan bằng mặt kính, đang chờ người dùng chọn
    private List<Uri> newScan;         // đang hỏi ghép hay mở riêng
    private int copySides;  // 0: scan, 1 hoặc 2: photo mấy mặt
    private AlertDialog dialog;

    private TextView fileName, fileInfo, summary;
    private ImageView thumb;
    private Button print, printBack, save, resume, printer, addFiles;
    private RadioGroup mode, binding;
    private MaterialButtonToggleGroup nup, paper;
    private EditText range, copies;
    private final Map<String, CompoundButton> switches = new LinkedHashMap<>();
    private CompoundButton margin, newSheet, gutter, numbers, gray, saveInk, reverse, rotate, direct, crop;
    private TextView directInfo;

    /** Cài đặt được chốt lúc bấm In, để lượt mặt sau luôn khớp lượt mặt trước. */
    private static final class Job {
        Layout layout;
        int pages;
        int copies = 1;
        int duplex = PrintAttributes.DUPLEX_MODE_NONE;
        boolean reversed;
        List<PrintPlan.Side> sides; // mọi mặt theo thứ tự đọc
        List<PrintPlan.Side> fronts;
        List<PrintPlan.Side> backs;
        boolean test;
        boolean manual;
        boolean quiet;  // đã xác nhận ở hàng chờ, khỏi hỏi lại
        String label = "";
        Next then;      // việc cần làm khi in xong

        void done(MainActivity a) {
            if (then != null) then.run(a);
        }

        /** Cùng cài đặt, chỉ khác những mặt cần in. */
        Job with(List<PrintPlan.Side> newFronts, List<PrintPlan.Side> newBacks) {
            Job j = new Job();
            j.layout = layout;
            j.pages = pages;
            j.reversed = reversed;
            j.sides = sides;
            j.fronts = newFronts;
            j.backs = newBacks;
            return j;
        }
    }

    /** Giữ lại khi màn hình được tạo lại, ví dụ lúc đổi sáng/tối. */
    private static final class Kept {
        DocLoader.Doc doc;
        Job waitingFlip;
        Job saveJob;
        ArrayList<Job> queue;
        Next afterLoad;
        int copySides;
        ArrayList<Uri> glassPages;
        List<Uri> newScan;
    }

    /** Nhận màn hình đang mở, vì đổi sáng/tối giữa chừng sẽ tạo lại màn hình. */
    private interface Next { void run(MainActivity a); }

    static MainActivity live;
    static boolean remember = true; // bài kiểm thử tắt đi để luôn bắt đầu từ mặc định

    /** Chạy trên màn hình đang mở, kể cả khi màn hình lúc bắt đầu đã bị thay. */
    private void onLive(Next n) {
        main.post(() -> {
            MainActivity a = isDestroyed() ? live : this;
            if (a != null && !a.isFinishing()) n.run(a);
        });
    }

    /** TextWatcher chỉ quan tâm nội dung sau khi gõ. */
    private static final class AfterText implements TextWatcher {
        private final Consumer<String> then;

        AfterText(Consumer<String> then) {
            this.then = then;
        }

        @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
        @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
        @Override public void afterTextChanged(Editable e) { then.accept(e.toString()); }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        boolean first = live == null;
        live = this;
        int surface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurface, 0);
        getWindow().setStatusBarColor(surface);
        getWindow().setNavigationBarColor(surface);
        setContentView(R.layout.main);
        profiles = new Profiles(getSharedPreferences("printer", MODE_PRIVATE));

        fileName = findViewById(R.id.fileName);
        fileInfo = findViewById(R.id.fileInfo);
        summary = findViewById(R.id.summary);
        thumb = findViewById(R.id.thumb);
        print = findViewById(R.id.print);
        printBack = findViewById(R.id.printBack);
        save = findViewById(R.id.save);
        resume = findViewById(R.id.resume);
        printer = findViewById(R.id.printer);
        addFiles = findViewById(R.id.addFiles);
        mode = findViewById(R.id.mode);
        nup = findViewById(R.id.nup);
        binding = findViewById(R.id.binding);
        range = findViewById(R.id.range);
        margin = findViewById(R.id.margin);
        newSheet = findViewById(R.id.newSheet);
        gutter = findViewById(R.id.gutter);
        numbers = findViewById(R.id.numbers);
        gray = findViewById(R.id.gray);
        saveInk = findViewById(R.id.saveInk);
        reverse = findViewById(R.id.reverse);
        rotate = findViewById(R.id.rotate);

        direct = findViewById(R.id.direct);
        directInfo = findViewById(R.id.directInfo);

        paper = findViewById(R.id.paper);
        copies = findViewById(R.id.copies);
        crop = findViewById(R.id.crop);
        switches.put("margin", margin);
        switches.put("newSheet", newSheet);
        switches.put("gutter", gutter);
        switches.put("numbers", numbers);
        switches.put("gray", gray);
        switches.put("saveInk", saveInk);
        switches.put("crop", crop);

        findViewById(R.id.scan).setOnClickListener(v -> chooseScan());
        findViewById(R.id.card).setOnClickListener(v -> startActivityForResult(
                new Intent(this, CaptureActivity.class).putExtra(CaptureActivity.CARD, true), SCAN_CARD));
        findViewById(R.id.photo).setOnClickListener(v -> choosePhoto());
        findViewById(R.id.notebook).setOnClickListener(v -> startActivityForResult(
                new Intent(this, PagesActivity.class).putExtra(PagesActivity.NOTEBOOK, true), OPEN_NOTEBOOK));
        findViewById(R.id.pages).setOnClickListener(v -> openPages());
        thumb.setOnClickListener(v -> openPages());
        findViewById(R.id.queueAdd).setOnClickListener(v -> addToQueue());
        findViewById(R.id.queue).setOnClickListener(v -> showQueue());
        findViewById(R.id.ruled).setOnClickListener(v -> chooseRuled());
        findViewById(R.id.fromApps).setOnClickListener(v -> explainFromApps());
        findViewById(R.id.presets).setOnClickListener(v -> choosePreset());
        findViewById(R.id.tryDpi).setOnClickListener(v -> tryDpi());
        findViewById(R.id.update).setOnClickListener(v -> checkUpdate(true));
        ((TextView) findViewById(R.id.version)).setText("Phiên bản " + version());

        direct.setSaveEnabled(false);
        reverse.setSaveEnabled(false);
        rotate.setSaveEnabled(false);
        showPrinter();
        reverse.setOnCheckedChangeListener((v, on) -> {
            profiles.now().reverse = on;
            profiles.save();
        });
        direct.setOnCheckedChangeListener((v, on) -> {
            profiles.now().direct = on;
            profiles.save();
            refresh();
        });
        findViewById(R.id.connect).setOnClickListener(v -> findDevices(false, this::connect));
        rotate.setOnCheckedChangeListener((v, on) -> {
            profiles.now().rotate = on;
            profiles.save();
        });

        findViewById(R.id.pickPdf).setOnClickListener(v -> pick("application/pdf", PICK_PDF));
        findViewById(R.id.pickImages).setOnClickListener(v -> pick("image/*", PICK_IMAGES));
        addFiles.setOnClickListener(v -> pick("*/*", PICK_MORE));
        print.setOnClickListener(v -> startPrint(false));
        printBack.setOnClickListener(v -> startPrint(true));
        save.setOnClickListener(v -> startSave());
        resume.setOnClickListener(v -> askResume());
        printer.setOnClickListener(v -> choosePrinter());
        findViewById(R.id.calibrate).setOnClickListener(v -> startTest());
        findViewById(R.id.printers).setOnClickListener(v -> openPrintSettings());

        mode.setOnCheckedChangeListener((g, id) -> refresh());
        nup.addOnButtonCheckedListener((g, id, on) -> refresh());
        newSheet.setOnCheckedChangeListener((v, on) -> refresh());
        crop.setOnCheckedChangeListener((v, on) -> refresh());
        paper.addOnButtonCheckedListener((g, id, on) -> refresh());
        copies.addTextChangedListener(new AfterText(t -> refresh()));
        range.addTextChangedListener(new AfterText(t -> refresh()));

        setUpTheme();

        Object last = getLastCustomNonConfigurationInstance();
        if (last instanceof Kept) {
            Kept kept = (Kept) last;
            saveJob = kept.saveJob;
            queue = kept.queue;
            afterLoad = kept.afterLoad;
            copySides = kept.copySides;
            if (kept.doc != null) showDoc(kept.doc);
            if (kept.waitingFlip != null) askFlip(kept.waitingFlip);
            else if (kept.glassPages != null) askAfterGlass(kept.glassPages);
            else if (kept.newScan != null) addScan(kept.newScan);
        }

        if (state == null) {
            if (first) {
                sweep(getCacheDir());
                sweep(CaptureActivity.dir(this));
            }
            restoreSettings();
            handleIntent(getIntent());
            checkUpdate(false);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (!remember) return;
        try {
            getSharedPreferences("ui", MODE_PRIVATE).edit().putString("last", currentPreset().toString()).apply();
        } catch (JSONException e) {
            // Không nhớ được thì lần sau dùng mặc định.
        }
    }

    private void restoreSettings() {
        String last = getSharedPreferences("ui", MODE_PRIVATE).getString("last", "");
        if (!remember || last.isEmpty()) return;
        try {
            applyPreset(new JSONObject(last));
        } catch (JSONException e) {
            // Cài đặt cũ hỏng thì dùng mặc định.
        }
    }

    /** Xoá file tạm của lần chạy trước, kể cả file sót lại khi app bị tắt giữa chừng. */
    private static void sweep(File dir) {
        File[] all = dir.listFiles();
        if (all != null) for (File f : all) if (f.isFile()) f.delete();
    }

    @Override
    protected void onResume() {
        super.onResume();
        takeInbox();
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
        k.saveJob = saveJob;
        k.queue = queue;
        k.afterLoad = afterLoad;
        k.copySides = copySides;
        k.glassPages = glassPages;
        k.newScan = newScan;
        return k;
    }

    @Override
    protected void onDestroy() {
        if (live == this) live = null;
        if (dialog != null) dialog.dismiss();
        worker.shutdown();
        super.onDestroy();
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

    // ---- Chọn tài liệu ----

    private void pick(String type, int code) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(type)
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        if (code == PICK_MORE) i.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {"application/pdf", "image/*"});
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
        if (request == SAVE_PDF) {
            writePdf(data.getData());
            return;
        }
        if (request == SCAN_GOOGLE) {
            GmsDocumentScanningResult scan = GmsDocumentScanningResult.fromActivityResultIntent(data);
            List<Uri> found = new ArrayList<>();
            if (scan != null && scan.getPages() != null) {
                for (GmsDocumentScanningResult.Page p : scan.getPages()) found.add(p.getImageUri());
            }
            addScan(found);
            return;
        }
        if (request == SCAN_OWN) {
            List<Uri> found = new ArrayList<>();
            for (String p : data.getStringArrayListExtra(CaptureActivity.PAGES)) found.add(Uri.fromFile(new File(p)));
            addScan(found);
            return;
        }
        if (request == EDIT_PAGES || request == OPEN_NOTEBOOK) {
            loadParts(data.getStringArrayExtra(PagesActivity.FILES), data.getStringArrayExtra(PagesActivity.NAMES),
                    request == EDIT_PAGES && doc != null && doc.exact);
            return;
        }
        if (request == SCAN_CARD) {
            paper.check(R.id.paperA4);
            loadExact(new File(data.getStringExtra(CaptureActivity.PDF)), "Giấy tờ 2 mặt");
            return;
        }
        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        load(uris, request == PICK_MORE, null, null);
    }

    @SuppressWarnings("deprecation")
    private void handleIntent(Intent i) {
        if (i == null || i.getAction() == null) return;
        // Mở lại từ danh sách app gần đây: Android đưa lại yêu cầu cũ, lúc này không còn quyền đọc file.
        if ((i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return;
        List<Uri> uris = new ArrayList<>();
        switch (i.getAction()) {
            case Intent.ACTION_MAIN: // chuyển từ OpenActivity
                if (i.hasExtra(OpenActivity.OPEN) && i.getClipData() != null) {
                    for (int k = 0; k < i.getClipData().getItemCount(); k++) uris.add(i.getClipData().getItemAt(k).getUri());
                }
                break;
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
        load(uris, false, null, null);
    }

    /** Tài liệu gửi tới "máy in TMCPrint" từ app khác. */
    private void takeInbox() {
        File[] in = TmcPrintService.inbox(this).listFiles((d, n) -> n.endsWith(".pdf"));
        if (takingInbox || in == null || in.length == 0) return;
        takingInbox = true;
        getSystemService(android.app.NotificationManager.class).cancel(1);
        Arrays.sort(in, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        List<Uri> uris = new ArrayList<>();
        for (File f : in) uris.add(Uri.fromFile(f));
        load(uris, false, null, null);
    }

    private void clearInbox(List<Uri> uris) {
        String box = TmcPrintService.inbox(this).getPath();
        for (Uri u : uris) {
            if ("file".equals(u.getScheme()) && String.valueOf(u.getPath()).startsWith(box)) new File(u.getPath()).delete();
        }
        takingInbox = false;
    }

    /** Trang do app tự tạo, phải in đúng kích thước thật. */
    private void loadExact(File pdf, String name) {
        worker.execute(() -> {
            try {
                DocLoader.Doc d = new DocLoader.Doc();
                DocLoader.append(d, pdf, name);
                d.exact = true;
                onLive(a -> {
                    a.nup.check(R.id.nup1);
                    a.range.setText("");
                    a.showDoc(d);
                    a.refresh();
                });
            } catch (IOException | RuntimeException e) {
                onLive(a -> a.message("Không tạo được trang", String.valueOf(e.getMessage())));
            }
        });
    }

    private void openPages() {
        if (doc == null) return;
        int n = doc.parts.size();
        String[] files = new String[n], names = new String[n];
        int[] counts = new int[n];
        for (int i = 0; i < n; i++) {
            files[i] = doc.parts.get(i).file.getPath();
            names[i] = doc.parts.get(i).name;
            counts[i] = doc.parts.get(i).pageCount;
        }
        startActivityForResult(new Intent(this, PagesActivity.class).putExtra(PagesActivity.FILES, files)
                .putExtra(PagesActivity.NAMES, names).putExtra(PagesActivity.COUNTS, counts), EDIT_PAGES);
    }

    /** Nhận lại tài liệu từ màn hình sắp xếp trang hoặc sổ câu sai. */
    private void loadParts(String[] files, String[] names, boolean exact) {
        worker.execute(() -> {
            try {
                DocLoader.Doc d = new DocLoader.Doc();
                for (int i = 0; i < files.length; i++) DocLoader.append(d, new File(files[i]), names[i]);
                d.exact = exact;
                onLive(a -> {
                    a.range.setText("");
                    a.showDoc(d);
                    a.refresh();
                });
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                onLive(a -> a.message("Không mở được tài liệu", String.valueOf(e.getMessage())));
            }
        });
    }

    private void askPassword(List<Uri> uris, boolean append, String title, String name, boolean wrong) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setHint("Mật khẩu");
        show(new MaterialAlertDialogBuilder(this)
                .setTitle(wrong ? "Mật khẩu chưa đúng" : "PDF có mật khẩu")
                .setMessage(name)
                .setView(padded(input))
                .setCancelable(false)
                .setNegativeButton("Huỷ", (d, w) -> {
                    afterLoad = null;
                    clearInbox(uris); // để tài liệu gửi tới sau vẫn tự mở
                })
                .setPositiveButton("Mở", (d, w) -> load(uris, append, title, input.getText().toString())));
    }

    private void load(List<Uri> uris, boolean append, String title, String password) {
        if (uris.isEmpty()) return;
        DocLoader.Doc before = append ? doc : null;
        fileInfo.setText("Đang mở…");
        enableActions(false);
        worker.execute(() -> {
            try {
                DocLoader.Doc d = DocLoader.load(this, before, uris, title, password);
                onLive(a -> {
                    a.clearInbox(uris);
                    a.showDoc(d);
                    if (!append && a.range.length() > 0) a.range.setText("");
                    a.refresh();
                    Next n = a.afterLoad;
                    a.afterLoad = null;
                    if (n != null) n.run(a);
                });
            } catch (Exception | OutOfMemoryError e) {
                onLive(a -> {
                    if (a.doc == null) a.fileInfo.setText("Chưa mở được tài liệu nào.");
                    else a.showDoc(a.doc);
                    a.refresh();
                    if (e instanceof DocLoader.NeedPassword) {
                        a.askPassword(uris, append, title, e.getMessage(), password != null);
                        return;
                    }
                    a.afterLoad = null;
                    a.clearInbox(uris);
                    a.message("Không mở được file", String.valueOf(e.getMessage()));
                });
            }
        });
    }

    private void showDoc(DocLoader.Doc d) {
        doc = d;
        fileName.setText(d.name());
        StringBuilder info = new StringBuilder().append(d.pageCount).append(" trang");
        if (d.parts.size() > 1) {
            for (int i = 0; i < d.parts.size(); i++) {
                DocLoader.Part p = d.parts.get(i);
                int first = d.starts()[i] + 1;
                info.append("\n").append(p.name).append(": trang ").append(first);
                if (p.pageCount > 1) info.append("-").append(first + p.pageCount - 1);
            }
        }
        fileInfo.setText(info);
        thumb.setImageBitmap(d.thumb);
        thumb.setVisibility(View.VISIBLE);
        addFiles.setVisibility(View.VISIBLE);
        findViewById(R.id.pages).setVisibility(View.VISIBLE);
    }

    // ---- Tuỳ chọn ----

    private int nUp() {
        int id = nup.getCheckedButtonId();
        return id == R.id.nup2 || id == R.id.nupBook ? 2 : id == R.id.nup4 ? 4 : 1;
    }

    private boolean booklet() {
        return nup.getCheckedButtonId() == R.id.nupBook;
    }

    private boolean is(int modeId) {
        return mode.getCheckedRadioButtonId() == modeId;
    }

    private static void visible(View v, boolean on) {
        v.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    private void enableActions(boolean on) {
        print.setEnabled(on);
        printBack.setEnabled(on);
        resume.setEnabled(on);
        save.setEnabled(on && !saving);
        findViewById(R.id.queueAdd).setEnabled(on);
    }

    private void refresh() {
        boolean manual = is(R.id.modeManual);
        boolean book = booklet();
        print.setText(manual ? "In mặt trước" : "In");
        visible(printBack, manual);
        visible(findViewById(R.id.bookHint), book);
        visible(findViewById(R.id.bindingTitle), !book);
        visible(binding, !book);
        visible(gutter, !book);
        visible(newSheet, !book && doc != null && doc.parts.size() > 1);
        boolean exact = doc != null && doc.exact;
        visible(crop, !exact);
        visible(copies, directOn());
        visible(findViewById(R.id.copiesTitle), directOn());
        measureCrop();
        Button line = findViewById(R.id.queue);
        visible(line, !queue.isEmpty());
        line.setText("Hàng chờ in (" + queue.size() + ")");
        boolean ok = false;
        if (doc == null) {
            summary.setText("Chọn tài liệu để bắt đầu.");
        } else {
            try {
                Job j = buildJob();
                summary.setText(j.pages + " trang, dùng " + sheets(j) * j.copies + " tờ giấy."
                        + (!exact || nUp() > 1 ? "" : doc.width > j.layout.W + 2 ? " Giấy nhỏ hơn trang nên sẽ bị thu nhỏ."
                        : " In đúng kích thước thật."));
                ok = true;
            } catch (IllegalArgumentException e) {
                summary.setText(e.getMessage());
            }
        }
        enableActions(ok);
    }

    private int sheets(Job j) {
        return is(R.id.modeSingle) ? j.sides.size() : j.fronts.size();
    }

    private boolean directOn() {
        return profiles.now().direct && !profiles.now().url.isEmpty();
    }

    /** Đo lề trắng ở luồng phụ, mỗi tài liệu một lần. */
    private void measureCrop() {
        DocLoader.Doc d = doc;
        if (d == null || d.exact || !crop.isChecked() || d.crop != null || measuring == d) return;
        measuring = d;
        worker.execute(() -> {
            float[][] found;
            try {
                found = Cropper.measure(d);
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                found = new float[d.pageCount][];
                Arrays.fill(found, new float[] {0, 0, 1, 1}); // không đo được thì giữ nguyên trang
            }
            float[][] box = found;
            main.post(() -> {
                d.crop = box;
                refresh();
            });
        });
    }

    /** Chốt mọi cài đặt trên màn hình thành một lượt in. */
    private Job buildJob() {
        boolean book = booklet();
        boolean single = is(R.id.modeSingle);
        if (book && single) throw new IllegalArgumentException("Sách nhỏ cần in 2 mặt. Hãy đổi kiểu in.");
        List<Integer> pages = PrintPlan.parseRange(range.getText().toString(), doc.pageCount);

        Layout l = new Layout();
        l.doc = doc;
        l.nUp = nUp();
        l.viewLandscape = PrintPlan.viewLandscape(doc.landscape, l.nUp);
        // Sách nhỏ gập ngang giữa tờ giấy đứng nên luôn lật theo cạnh ngắn.
        l.longEdge = !book && PrintPlan.longEdge(
                binding.getCheckedRadioButtonId() == R.id.bindBook, doc.landscape, l.nUp);
        if (paper.getCheckedButtonId() == R.id.paperA5) l.a5();
        boolean exact = doc.exact && l.nUp == 1;
        l.exact = exact;
        l.margins = !exact && margin.isChecked();
        l.gutter = !exact && !book && gutter.isChecked();
        l.numbers = !exact && numbers.isChecked();
        if (crop.isChecked() && !doc.exact) {
            if (doc.crop == null) throw new IllegalArgumentException("Đang đo lề trắng…");
            l.crop = doc.crop;
        }
        l.gray = gray.isChecked();
        l.saveInk = saveInk.isChecked();

        Job j = new Job();
        j.layout = l;
        j.pages = pages.size();
        j.manual = is(R.id.modeManual);
        j.sides = book ? PrintPlan.booklet(pages)
                : PrintPlan.sides(pages, doc.starts(), l.nUp, newSheet.isChecked(), !single);
        if (is(R.id.modeAuto)) {
            j.duplex = l.longEdge ? PrintAttributes.DUPLEX_MODE_LONG_EDGE : PrintAttributes.DUPLEX_MODE_SHORT_EDGE;
        }
        if (directOn()) {
            j.copies = parse(copies.getText().toString());
            if (j.copies < 1 || j.copies > 99) throw new IllegalArgumentException("Số bản phải từ 1 đến 99");
            // In 2 mặt tự động nhiều bản: mỗi bản phải bắt đầu ở tờ mới.
            if (is(R.id.modeAuto) && j.copies > 1 && j.sides.size() % 2 == 1) {
                j.sides.add(new PrintPlan.Side(new int[0], true, false));
            }
        }
        j.reversed = profiles.now().reverse;
        j.fronts = PrintPlan.fronts(j.sides);
        // Lật theo cạnh ngắn thì mặt sau ngược đầu so với cạnh dài.
        j.backs = PrintPlan.backs(j.sides, j.reversed, profiles.now().rotate == l.longEdge);
        return j;
    }

    /** null nếu chưa có tài liệu hoặc cài đặt chưa hợp lệ. */
    private Job jobOrToast() {
        if (doc == null) return null;
        try {
            return buildJob();
        } catch (IllegalArgumentException e) {
            toast(e.getMessage());
            return null;
        }
    }

    // ---- In ----

    private void startPrint(boolean backOnly) {
        Job j = jobOrToast();
        if (j == null) return;
        if (backOnly) printBacks(j);
        else start(j);
    }

    private void start(Job j) {
        if (j.manual) printFronts(j, j.sides.size() > 1);
        else send(j, j.sides, j.layout.doc.name(), j::done);
    }

    // ---- Hàng chờ ----

    private void addToQueue() {
        Job j = jobOrToast();
        if (j == null) return;
        j.label = j.layout.doc.name() + ", " + sheets(j) * j.copies + " tờ";
        queue.add(j);
        refresh();
        toast("Đã thêm. Mở file khác rồi thêm tiếp, hoặc bấm Hàng chờ in.");
    }

    private void showQueue() {
        String[] names = new String[queue.size()];
        for (int i = 0; i < names.length; i++) names[i] = (i + 1) + ". " + queue.get(i).label;
        show(new MaterialAlertDialogBuilder(this)
                .setTitle("Hàng chờ, chạm để bỏ bớt")
                .setItems(names, (d, i) -> {
                    queue.remove(i);
                    refresh();
                    if (!queue.isEmpty()) showQueue();
                })
                .setNegativeButton("Xoá hết", (d, w) -> {
                    queue.clear();
                    refresh();
                })
                .setPositiveButton("In lần lượt", (d, w) -> runQueue()));
    }

    /** Lỗi hoặc bấm huỷ giữa chừng thì dừng, file chưa in xong vẫn nằm trong hàng chờ. */
    private void runQueue() {
        if (queue.isEmpty()) {
            toast("Đã in hết hàng chờ");
            return;
        }
        Job j = queue.get(0);
        j.quiet = true;
        j.then = a -> {
            a.queue.remove(j);
            a.refresh();
            a.runQueue();
        };
        start(j);
    }

    private void printFronts(Job j, boolean hasBack) {
        send(j, j.fronts, j.layout.doc.name() + " - mặt trước", a -> {
            if (hasBack) a.askFlip(j);
            else j.done(a);
        });
    }

    private void askFlip(Job j) {
        waitingFlip = j;
        show(new MaterialAlertDialogBuilder(this)
                .setTitle(j.quiet ? "Lật giấy: " + j.layout.doc.name() : "Lật giấy")
                .setMessage("1. Chờ máy in xong mặt trước.\n\n"
                        + "2. Lấy đủ " + j.backs.size() * j.copies + " tờ ra, giữ đúng thứ tự.\n\n"
                        + "3. Đặt lại vào khay sao cho mặt trắng được in"
                        + (j.test ? ". Nhớ cách đặt này để lần sau làm y hệt." : ", giống cách bạn đặt lúc in thử.")
                        + "\n\n4. Bấm In mặt sau và chọn cùng máy in, khổ giấy, số bản.")
                .setCancelable(false)
                .setPositiveButton("In mặt sau", (d, w) -> {
                    waitingFlip = null;
                    j.quiet = true; // đã bấm In, khỏi hỏi lại
                    printBacks(j);
                })
                .setNeutralButton("In lại mặt trước", (d, w) -> {
                    waitingFlip = null;
                    printFronts(j, true);
                })
                .setNegativeButton("Huỷ", (d, w) -> waitingFlip = null));
    }

    private void printBacks(Job j) {
        send(j, j.backs, j.layout.doc.name() + " - mặt sau", a -> {
            if (j.test) a.askNumbers();
            else j.done(a);
        });
    }

    private void send(Job j, List<PrintPlan.Side> sides, String title, Next next) {
        if (directOn()) {
            askDirect(j, sides, title, next);
            return;
        }
        PrintManager pm = getSystemService(PrintManager.class);
        if (pm == null) {
            message("Không in được", "Điện thoại này không hỗ trợ in.");
            return;
        }
        PrintAttributes attrs = new PrintAttributes.Builder()
                .setMediaSize(j.layout.media.contains("a5") ? PrintAttributes.MediaSize.ISO_A5
                        : PrintAttributes.MediaSize.ISO_A4)
                .setColorMode(j.layout.gray ? PrintAttributes.COLOR_MODE_MONOCHROME : PrintAttributes.COLOR_MODE_COLOR)
                .setDuplexMode(j.duplex)
                .build();
        PrintJob[] job = new PrintJob[1];
        SidesAdapter adapter = new SidesAdapter(getCacheDir(), j.layout, title, sides,
                // Chờ một chút để hệ thống cập nhật trạng thái huỷ.
                () -> main.postDelayed(() -> {
                    MainActivity a = isDestroyed() ? live : this;
                    if (a == null || a.isFinishing()) return;
                    if (job[0] == null || job[0].isCancelled()) a.cancelled(j, sides);
                    else next.run(a);
                }, 600));
        try {
            job[0] = pm.print(title, adapter, attrs);
        } catch (RuntimeException e) {
            message("Không in được", String.valueOf(e.getMessage()));
        }
    }

    // ---- In trực tiếp ----

    private static int dpi(Profiles.Printer p) {
        return p.forceDpi > 0 ? p.forceDpi : p.dpi;
    }

    private void askDirect(Job j, List<PrintPlan.Side> sides, String title, Next next) {
        Profiles.Printer p = profiles.now();
        if (j.quiet) {
            sendDirect(j, sides, title, next, p.forceDpi);
            return;
        }
        show(new MaterialAlertDialogBuilder(this)
                .setTitle("In " + sides.size() * j.copies + " mặt?")
                .setMessage(p.model + "\nIn trực tiếp, đen trắng, " + dpi(p) + " dpi, giấy "
                        + (j.layout.media.contains("a5") ? "A5" : "A4") + (j.copies > 1 ? ", " + j.copies + " bản" : "") + ".")
                .setNegativeButton("Huỷ", null)
                .setPositiveButton("In", (d, w) -> sendDirect(j, sides, title, next, p.forceDpi)));
    }

    /** Gửi lệnh in rồi chờ máy in xong, để báo đúng lúc cần lật giấy. */
    private void sendDirect(Job j, List<PrintPlan.Side> sides, String title, Next next, int forceDpi) {
        String url = profiles.now().url, model = profiles.now().model;
        AtomicBoolean stop = new AtomicBoolean();
        AlertDialog wait = new MaterialAlertDialogBuilder(this)
                .setTitle("Đang gửi tới máy in")
                .setMessage("Đang kết nối…")
                .setCancelable(false)
                .setNegativeButton("Huỷ", (d, w) -> stop.set(true))
                .show();
        dialog = wait;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        int duplex = j.duplex == PrintAttributes.DUPLEX_MODE_LONG_EDGE ? 3
                : j.duplex == PrintAttributes.DUPLEX_MODE_SHORT_EDGE ? 2 : 1;
        worker.execute(() -> {
            String error = null;
            int id = -1;
            try {
                String at = reach(url, model, () -> main.post(() -> wait.setMessage("Máy in không ở địa chỉ cũ, đang tìm lại…")));
                id = DirectPrint.print(at, j.layout, sides, duplex, j.copies, forceDpi, title, getCacheDir(), stop::get,
                        n -> main.post(() -> wait.setMessage(n < sides.size()
                                ? "Đang chuẩn bị mặt " + (n + 1) + "/" + sides.size()
                                : "Đang gửi, chờ máy in nhận…")));
                if (id > 0) {
                    main.post(() -> {
                        wait.setTitle("Máy đang in");
                        wait.setMessage("Giữ app mở, in xong app sẽ báo.");
                        if (wait.getButton(AlertDialog.BUTTON_NEGATIVE) != null) {
                            wait.getButton(AlertDialog.BUTTON_NEGATIVE).setText("Không chờ nữa");
                        }
                    });
                    watch(at, id, stop, wait);
                }
            } catch (Exception | OutOfMemoryError e) {
                error = String.valueOf(e.getMessage());
            }
            boolean sent = id >= 0;
            String failed = error;
            onLive(a -> {
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (a == this) wait.dismiss();
                if (failed != null) {
                    a.show(new MaterialAlertDialogBuilder(a)
                            .setTitle("Không in trực tiếp được")
                            .setMessage(failed + "\n\nKiểm tra máy in đã bật và cùng Wi-Fi với máy này. "
                                    + "Trước khi thử lại, xem máy in có đang in dở không.")
                            .setCancelable(false)
                            .setPositiveButton("Thử lại", (d, w) -> a.sendDirect(j, sides, title, next, forceDpi))
                            .setNegativeButton("Đóng", (d, w) -> {
                                if (sides == j.backs && !j.test) a.askFlip(j);
                            }));
                } else if (sent) {
                    if (!stop.get()) ring();
                    toast("Máy in đã nhận xong");
                    next.run(a);
                } else {
                    a.cancelled(j, sides);
                }
            });
        });
    }

    /** Địa chỉ đang dùng được của máy in. Router cấp địa chỉ khác thì tự dò lại theo tên máy và nhớ luôn. */
    private String reach(String url, String model, Runnable searching) throws IOException, InterruptedException {
        try {
            Ipp.query(url);
            return url;
        } catch (Ipp.Refused e) {
            throw e;
        } catch (IOException e) {
            searching.run();
            for (String found : DirectPrint.around(this, 7000)) {
                try {
                    if (!Ipp.query(found).name.equals(model)) continue;
                } catch (IOException other) {
                    continue;
                }
                onLive(a -> {
                    for (Profiles.Printer p : a.profiles.list) if (p.url.equals(url)) p.url = found;
                    a.profiles.save();
                });
                return found;
            }
            throw e;
        }
    }

    private static List<String> scanUrls(String printerUrl) {
        List<String> out = new ArrayList<>();
        Uri u = Uri.parse(printerUrl);
        for (int port : new int[] {80, 8080, u.getPort()}) out.add("http://" + u.getHost() + ":" + port + "/eSCL");
        return out;
    }

    /** Huỷ ở lượt mặt sau thì mặt trước đã in rồi, nên quay lại bước lật giấy. */
    private void cancelled(Job j, List<PrintPlan.Side> sides) {
        toast("Đã huỷ in");
        if (sides == j.backs && !j.test) askFlip(j);
    }

    private void watch(String url, int id, AtomicBoolean stop, AlertDialog wait) throws IOException, InterruptedException {
        int fails = 0;
        String last = "";
        while (!stop.get() && fails < 5) {
            Thread.sleep(2000);
            try {
                if (Ipp.finished(url, id)) return;
                String trouble = Ipp.trouble(url);
                fails = 0;
                if (!trouble.equals(last)) {
                    last = trouble;
                    main.post(() -> {
                        wait.setMessage(trouble.isEmpty() ? "Giữ app mở, in xong app sẽ báo." : "Máy in báo: " + trouble);
                        if (!trouble.isEmpty()) ring();
                    });
                }
            } catch (Ipp.Refused e) {
                throw e;
            } catch (IOException e) {
                fails++; // Wi-Fi chập chờn thì thử lại vài lần
            }
        }
    }

    private void ring() {
        try {
            Ringtone t = RingtoneManager.getRingtone(getApplicationContext(),
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION));
            if (t != null) t.play();
        } catch (RuntimeException e) {
            // Máy không có âm báo.
        }
    }

    private void tryDpi() {
        Profiles.Printer p = profiles.now();
        if (p.forceDpi > 0) {
            p.forceDpi = 0;
            profiles.save();
            showPrinter();
            return;
        }
        worker.execute(() -> {
            try {
                Job j = new Job();
                j.layout = new Layout();
                j.layout.doc = new DocLoader.Doc();
                DocLoader.append(j.layout.doc, PaperMaker.sharpness(getCacheDir()), "Trang thử độ nét");
                List<PrintPlan.Side> one = PrintPlan.sides(PrintPlan.parseRange("", 1), new int[] {0}, 1, false, false);
                main.post(() -> sendDirect(j, one, "Thu 600 dpi", a -> a.show(new MaterialAlertDialogBuilder(a)
                        .setTitle("Trang vừa in có ổn không?")
                        .setMessage("Xem chữ có nét không và vạch cuối trang có dài đúng 10 cm không. "
                                + "Nếu máy không in gì hoặc in sai cỡ, chọn Không ổn.")
                        .setCancelable(false)
                        .setPositiveButton("Ổn, dùng 600 dpi", (d, w) -> {
                            a.profiles.now().forceDpi = 600;
                            a.profiles.save();
                            a.showPrinter();
                        })
                        .setNegativeButton("Không ổn", (d, w) -> toast("Giữ mức " + p.dpi + " dpi"))), 600));
            } catch (IOException | RuntimeException e) {
                main.post(() -> toast("Không tạo được trang thử"));
            }
        });
    }

    /** Hộp thoại dò thiết bị trong mạng Wi-Fi. */
    private void findDevices(boolean scanner, Consumer<String> then) {
        List<String> names = new ArrayList<>();
        List<String> urls = new ArrayList<>();
        ArrayAdapter<String> list = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, names);
        AlertDialog[] box = new AlertDialog[1];
        DirectPrint.Finder finder = new DirectPrint.Finder(this, scanner ? "_uscan._tcp" : "_ipp._tcp", (name, url) -> {
            if (urls.contains(url)) return;
            names.add(name);
            urls.add(url);
            list.notifyDataSetChanged();
            if (box[0] != null) box[0].setTitle("Chọn máy");
        });
        box[0] = new MaterialAlertDialogBuilder(this)
                .setTitle("Đang tìm trong Wi-Fi…")
                .setAdapter(list, (d, w) -> then.accept(urls.get(w)))
                .setPositiveButton("Nhập địa chỉ IP", (d, w) -> askAddress(scanner, then))
                .setNegativeButton("Đóng", null)
                .setOnDismissListener(d -> finder.stop())
                .show();
        dialog = box[0];
    }

    private void askAddress(boolean scanner, Consumer<String> then) {
        EditText ip = new EditText(this);
        ip.setHint("Ví dụ: 192.168.1.20");
        ip.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        ip.setSingleLine(true);
        show(new MaterialAlertDialogBuilder(this)
                .setTitle("Địa chỉ IP của máy")
                .setView(padded(ip))
                .setNegativeButton("Huỷ", null)
                .setPositiveButton("Kết nối", (d, w) -> {
                    String t = ip.getText().toString().trim();
                    if (t.matches("[A-Za-z0-9.-]+(:\\d+)?")) {
                        then.accept("http://" + (t.contains(":") ? t : t + (scanner ? ":80" : ":631"))
                                + (scanner ? "/eSCL" : "/ipp/print"));
                    } else {
                        toast("Địa chỉ không đúng");
                    }
                }));
    }

    private void connect(String url) {
        directInfo.setText("Đang hỏi máy in…");
        worker.execute(() -> {
            try {
                Ipp.Caps caps = Ipp.query(url);
                onLive(a -> {
                    Profiles.Printer p = a.profiles.now();
                    p.url = url;
                    p.model = caps.name;
                    p.dpi = caps.dpi;
                    p.forceDpi = 0;
                    p.direct = true;
                    a.profiles.save();
                    a.showPrinter();
                    a.refresh();
                    toast("Đã kết nối " + caps.name);
                });
            } catch (Exception e) {
                onLive(a -> {
                    a.showPrinter();
                    a.message("Không kết nối được", String.valueOf(e.getMessage()));
                });
            }
        });
    }

    // ---- Kẹt giấy ----

    /** In tiếp từ một tờ, hoặc chỉ in lại tờ hỏng. */
    private void askResume() {
        Job j = jobOrToast();
        if (j == null) return;
        int perSheet = is(R.id.modeSingle) ? 1 : 2;
        int count = sheets(j);
        String one = j.copies > 1 ? " Chỉ in cho 1 bản." : "";
        j.copies = 1;

        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint("Tờ số (1-" + count + ")");
        TextView info = new TextView(this);
        info.setText("Nhập số tờ để xem tờ đó gồm trang nào.");
        input.addTextChangedListener(new AfterText(t -> {
            int k = parse(t);
            if (k < 1 || k > count) {
                info.setText("Nhập từ 1 đến " + count + ".");
                return;
            }
            int i = (k - 1) * perSheet;
            String s = "Mặt trước: " + PrintPlan.describe(j.sides.get(i));
            if (perSheet == 2) {
                s += "\nMặt sau: " + (i + 1 < j.sides.size() ? PrintPlan.describe(j.sides.get(i + 1)) : "trắng");
            }
            info.setText(s);
        }));

        MaterialAlertDialogBuilder b = new MaterialAlertDialogBuilder(this)
                .setTitle("In tiếp sau khi kẹt giấy")
                .setView(padded(input, info));
        if (is(R.id.modeManual)) {
            b.setMessage("Giữ nguyên các cài đặt như lúc in. Nếu một tờ bị hỏng ở lượt mặt sau, "
                    + "in lại riêng tờ đó trước rồi mới in tiếp mặt sau từ tờ kế." + one);
            b.setPositiveButton("Mặt trước từ tờ này", (d, w) -> {
                int k = sheetNumber(input, count);
                // Mặt sau vẫn in đủ cả chồng.
                if (k > 0) printFronts(j.with(j.fronts.subList(k - 1, count), j.backs), j.sides.size() > 1);
            });
            b.setNegativeButton("Mặt sau từ tờ này", (d, w) -> {
                int k = sheetNumber(input, count);
                if (k > 0) printBacks(j.with(j.fronts, PrintPlan.backsFrom(j.backs, k, j.reversed)));
            });
            b.setNeutralButton("Chỉ in lại tờ này", (d, w) -> {
                int k = sheetNumber(input, count);
                if (k > 0) {
                    printFronts(j.with(Collections.singletonList(j.fronts.get(k - 1)),
                            Collections.singletonList(j.backs.get(j.reversed ? count - k : k - 1))), true);
                }
            });
        } else {
            b.setPositiveButton("In từ tờ này", (d, w) -> {
                int k = sheetNumber(input, count);
                if (k > 0) {
                    send(j, j.sides.subList((k - 1) * perSheet, j.sides.size()), j.layout.doc.name(), a -> {});
                }
            });
            b.setNegativeButton("Huỷ", null);
        }
        show(b);
    }

    private static int parse(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private int sheetNumber(EditText input, int count) {
        int k = parse(input.getText().toString());
        if (k >= 1 && k <= count) return k;
        toast("Hãy nhập số từ 1 đến " + count);
        return 0;
    }

    // ---- Lưu PDF ----

    private void startSave() {
        Job j = jobOrToast();
        if (j == null) return;
        if (!is(R.id.modeManual) || j.sides.size() < 2) {
            chooseWhere(j, "");
            return;
        }
        // File mặt trước / mặt sau để mang ra máy khác in thủ công.
        String[] items = {"Đủ các mặt, theo thứ tự đọc", "Chỉ mặt trước", "Chỉ mặt sau (theo căn chỉnh máy in)"};
        show(new MaterialAlertDialogBuilder(this)
                .setTitle("Lưu PDF")
                .setItems(items, (d, w) -> {
                    if (w == 1) j.sides = j.fronts;
                    if (w == 2) j.sides = j.backs;
                    if (w > 0) j.pages = -1; // không phải toàn bộ tài liệu
                    chooseWhere(j, w == 1 ? " - mat truoc" : w == 2 ? " - mat sau" : "");
                }));
    }

    private void chooseWhere(Job j, String suffix) {
        saveJob = j;
        String base = j.layout.doc.name()
                .replaceAll("(?i)\\.(pdf|jpe?g|png|webp|heic)\\b", "")
                .replaceAll("[\\\\/:*?\"<>|]", "_");
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/pdf")
                .putExtra(Intent.EXTRA_TITLE, base + (suffix.isEmpty() ? " - TMCPrint" : suffix) + ".pdf");
        try {
            startActivityForResult(i, SAVE_PDF);
        } catch (ActivityNotFoundException e) {
            toast("Máy không có trình lưu file");
        }
    }

    private void writePdf(Uri uri) {
        Job j = saveJob;
        saveJob = null;
        if (uri == null) return;
        if (j == null) {
            toast("Hãy bấm Lưu PDF lại");
            return;
        }
        saving = true;
        save.setEnabled(false);
        save.setText("Đang lưu…");
        worker.execute(() -> {
            String error = null;
            try (OutputStream out = getContentResolver().openOutputStream(uri, "w")) {
                if (out == null) throw new IOException("không ghi được vào nơi này");
                Layout l = j.layout;
                if (PdfSaver.unchanged(l, j.pages)) {
                    PdfSaver.copyOriginal(l, out);
                } else {
                    PdfSaver.write(l, j.sides,
                            l.margins ? SidesAdapter.SAFE_MARGIN_PT : 0, l.gray || l.saveInk, getCacheDir(), out,
                            () -> false, n -> main.post(() -> save.setText("Đang lưu " + n + "/" + j.sides.size())));
                }
            } catch (Exception | OutOfMemoryError e) {
                error = String.valueOf(e.getMessage());
                try {
                    DocumentsContract.deleteDocument(getContentResolver(), uri); // bỏ file dở dang
                } catch (Exception ignored) {
                    // Nơi lưu không cho xoá.
                }
            }
            String failed = error;
            onLive(a -> {
                a.saving = false;
                a.save.setText("Lưu PDF");
                if (failed == null) toast("Đã lưu PDF");
                else a.message("Không lưu được PDF", failed);
                a.refresh();
            });
        });
    }

    // ---- In thử để căn chỉnh ----

    private void startTest() {
        worker.execute(() -> {
            try {
                DocLoader.Doc d = DocLoader.testDoc(this);
                main.post(() -> {
                    Job j = new Job();
                    j.layout = new Layout();
                    j.layout.doc = d;
                    j.layout.margins = true;
                    j.test = true;
                    j.sides = PrintPlan.sides(PrintPlan.parseRange("", 4), d.starts(), 1, false, true);
                    j.fronts = PrintPlan.fronts(j.sides);
                    j.backs = PrintPlan.backs(j.sides, profiles.now().reverse, profiles.now().rotate);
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
        String saved = "Đã lưu cho " + profiles.now().name;
        show(new MaterialAlertDialogBuilder(this)
                .setTitle("Kiểm tra chiều giấy")
                .setMessage("Lật tờ giấy sang bên như giở sách. Chữ mặt sau có đọc xuôi không?")
                .setCancelable(false)
                .setPositiveButton("Đọc xuôi", (d, w) -> toast(saved))
                .setNegativeButton("Bị ngược đầu", (d, w) -> {
                    rotate.setChecked(!rotate.isChecked());
                    toast(saved);
                }));
    }

    // ---- Hồ sơ máy in ----

    private void showPrinter() {
        // Đọc trước khi đổi công tắc, vì công tắc đổi là lưu ngay.
        boolean rev = profiles.now().reverse;
        boolean rot = profiles.now().rotate;
        printer.setText("Đang dùng: " + profiles.now().name);
        Profiles.Printer p = profiles.now();
        boolean ready = !p.url.isEmpty();
        boolean dir = p.direct;
        reverse.setChecked(rev);
        rotate.setChecked(rot);
        direct.setChecked(dir);
        visible(direct, ready);
        Button tryDpi = findViewById(R.id.tryDpi);
        visible(tryDpi, ready && (p.dpi < 600 || p.forceDpi > 0));
        tryDpi.setText(p.forceDpi > 0 ? "Quay về " + p.dpi + " dpi" : "Thử in nét hơn, 600 dpi");
        directInfo.setText(ready ? p.model + ", " + dpi(p) + " dpi, đen trắng"
                : "Chữ in ra bị mờ? Kết nối trực tiếp để bỏ qua plugin máy in.");
    }

    private void choosePrinter() {
        MaterialAlertDialogBuilder b = new MaterialAlertDialogBuilder(this)
                .setTitle("Chọn máy in")
                .setSingleChoiceItems(profiles.names(), profiles.index(), (d, w) -> {
                    profiles.select(w);
                    showPrinter();
                    d.dismiss();
                })
                .setPositiveButton("Thêm máy", (d, w) -> addPrinter());
        if (profiles.list.size() > 1) {
            b.setNegativeButton("Xoá máy đang dùng", (d, w) -> {
                profiles.removeCurrent();
                showPrinter();
            });
        }
        show(b);
    }

    private void addPrinter() {
        EditText name = new EditText(this);
        name.setHint("Ví dụ: Máy ở nhà");
        name.setSingleLine(true);
        show(new MaterialAlertDialogBuilder(this)
                .setTitle("Thêm máy in")
                .setView(padded(name))
                .setNegativeButton("Huỷ", null)
                .setPositiveButton("Thêm", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (n.isEmpty()) return;
                    profiles.add(n);
                    showPrinter();
                    toast("Đã thêm. Bấm In thử và căn chỉnh cho máy này.");
                }));
    }

    private void openPrintSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_PRINT_SETTINGS));
        } catch (ActivityNotFoundException e) {
            toast("Mở Cài đặt và tìm mục In");
        }
    }

    // ---- Scan ----

    private void chooseScan() {
        show(new MaterialAlertDialogBuilder(this)
                .setTitle("Scan tài liệu")
                .setItems(new String[] {"Bằng camera", "Bằng mặt kính máy in"}, (d, w) -> {
                    copySides = 0;
                    if (w == 0) scanCamera();
                    else scanGlass(new ArrayList<>());
                }));
    }

    /** Ưu tiên bộ scan của Google; máy không có dịch vụ Google thì dùng bộ scan của app. */
    private void scanCamera() {
        try {
            GmsDocumentScannerOptions o = new GmsDocumentScannerOptions.Builder()
                    .setGalleryImportAllowed(true)
                    .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
                    .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                    .build();
            GmsDocumentScanning.getClient(o).getStartScanIntent(this)
                    .addOnSuccessListener(sender -> {
                        try {
                            startIntentSenderForResult(sender, SCAN_GOOGLE, null, 0, 0, 0);
                        } catch (IntentSender.SendIntentException e) {
                            scanOwn();
                        }
                    })
                    .addOnFailureListener(e -> scanOwn());
        } catch (RuntimeException e) {
            scanOwn();
        }
    }

    private void scanOwn() {
        startActivityForResult(new Intent(this, CaptureActivity.class), SCAN_OWN);
    }

    private void addScan(List<Uri> found) {
        if (found.isEmpty()) return;
        String title = "Scan " + found.size() + " trang";
        if (doc == null || doc.exact) {
            openScan(found, false, title);
            return;
        }
        newScan = found;
        show(new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setMessage("Ghép vào sau tài liệu đang mở, hay mở riêng?")
                .setCancelable(false) // chạm ra ngoài không làm mất bản scan
                .setPositiveButton("Ghép vào sau", (d, w) -> openScan(found, true, title))
                .setNegativeButton("Mở riêng", (d, w) -> openScan(found, false, title))
                .setNeutralButton("Bỏ bản scan", (d, w) -> newScan = null));
    }

    /** Scan nhiều trang thì mở luôn màn hình sắp xếp để sửa. */
    private void openScan(List<Uri> found, boolean append, String title) {
        newScan = null;
        afterLoad = found.size() > 1 ? MainActivity::openPages : null;
        load(found, append, title, null);
    }

    private void scanGlass(ArrayList<Uri> pages) {
        glassPages = null;
        Profiles.Printer p = profiles.now();
        List<String> tries = new ArrayList<>();
        if (!p.scanUrl.isEmpty()) {
            tries.add(p.scanUrl);
        } else if (!p.url.isEmpty()) {
            tries.addAll(scanUrls(p.url));
        }
        if (tries.isEmpty()) findDevices(true, url -> scanGlass(pages, Collections.singletonList(url)));
        else scanGlass(pages, tries);
    }

    private void scanGlass(ArrayList<Uri> pages, List<String> tries) {
        Profiles.Printer p = profiles.now();
        AlertDialog wait = new MaterialAlertDialogBuilder(this)
                .setTitle("Đang scan trang " + (pages.size() + 1))
                .setMessage("Đặt giấy úp lên mặt kính và đậy nắp.")
                .setCancelable(false)
                .show();
        dialog = wait;
        worker.execute(() -> {
            String error = null;
            try {
                File f = File.createTempFile("glass", ".jpg", CaptureActivity.dir(this));
                error = scanAny(p, tries, f);
                if (error != null && !p.url.isEmpty()) { // có thể máy đã đổi địa chỉ
                    try {
                        String at = reach(p.url, p.model, () -> main.post(() -> wait.setMessage("Đang tìm lại máy…")));
                        List<String> again = scanUrls(at);
                        again.removeAll(tries);
                        if (!again.isEmpty()) error = scanAny(p, again, f);
                    } catch (IOException e) {
                        // Giữ lỗi đầu tiên để báo.
                    }
                }
                if (error == null) pages.add(Uri.fromFile(f));
            } catch (Exception e) {
                error = String.valueOf(e.getMessage());
            }
            String failed = error;
            onLive(a -> {
                if (a == this) wait.dismiss();
                a.profiles.now().scanUrl = failed == null ? p.scanUrl : "";
                a.profiles.save();
                if (failed == null) {
                    a.askAfterGlass(pages);
                    return;
                }
                MaterialAlertDialogBuilder b = new MaterialAlertDialogBuilder(a)
                        .setTitle("Không scan được")
                        .setMessage(failed)
                        .setCancelable(pages.isEmpty())
                        .setPositiveButton("Tìm máy scan", (d, w) ->
                                a.findDevices(true, url -> a.scanGlass(pages, Collections.singletonList(url))))
                        .setNegativeButton(pages.isEmpty() ? "Đóng" : "Bỏ hết", null);
                if (!pages.isEmpty()) {
                    b.setNeutralButton("Dùng " + pages.size() + " trang đã có", (d, w) -> a.askAfterGlass(pages));
                }
                a.show(b);
            });
        });
    }

    /** null nếu scan được, không thì lý do của lần thử cuối. */
    private static String scanAny(Profiles.Printer p, List<String> tries, File f) throws InterruptedException {
        String error = "Không tìm thấy máy scan";
        for (String base : tries) {
            try {
                Escl.scan(base, f);
                p.scanUrl = base;
                return null;
            } catch (IOException e) {
                error = String.valueOf(e.getMessage());
            }
        }
        return error;
    }

    private void askAfterGlass(ArrayList<Uri> pages) {
        glassPages = pages;
        if (copySides > 0) {
            askNextCopy(pages);
            return;
        }
        show(new MaterialAlertDialogBuilder(this)
                .setTitle("Đã scan " + pages.size() + " trang")
                .setCancelable(false)
                .setPositiveButton("Xong", (d, w) -> {
                    glassPages = null;
                    addScan(pages);
                })
                .setNegativeButton("Scan trang nữa", (d, w) -> scanGlass(pages)));
    }

    // ---- Photo ----

    private void choosePhoto() {
        show(new MaterialAlertDialogBuilder(this)
                .setTitle("Photo bằng máy in")
                .setItems(new String[] {"Photo 1 mặt", "Photo 2 mặt"}, (d, w) -> startCopy(w + 1)));
    }

    void startCopy(int sides) {
        copySides = sides;
        scanGlass(new ArrayList<>());
    }

    private void askNextCopy(ArrayList<Uri> pages) {
        MaterialAlertDialogBuilder b = new MaterialAlertDialogBuilder(this).setCancelable(false);
        if (copySides == 2 && pages.size() % 2 == 1) {
            b.setTitle("Xong mặt trước tờ " + (pages.size() + 1) / 2)
                    .setMessage("Lật tờ giấy trên mặt kính sang mặt sau.")
                    .setPositiveButton("Scan mặt sau", (d, w) -> scanGlass(pages))
                    .setNegativeButton("Hết rồi, in luôn", (d, w) -> printCopy(pages));
        } else {
            b.setTitle("Đã scan " + pages.size() + " trang")
                    .setPositiveButton("In luôn", (d, w) -> printCopy(pages))
                    .setNegativeButton("Scan tờ nữa", (d, w) -> scanGlass(pages));
        }
        show(b);
    }

    private void printCopy(List<Uri> pages) {
        glassPages = null;
        toast("Đang chuẩn bị bản photo…");
        worker.execute(() -> {
            List<Uri> clean = new ArrayList<>();
            for (Uri u : pages) {
                try {
                    clean.add(Uri.fromFile(PaperMaker.brighten(CaptureActivity.dir(this), new File(u.getPath()))));
                } catch (IOException | RuntimeException | OutOfMemoryError e) {
                    clean.add(u); // không làm sáng được thì in ảnh gốc
                }
            }
            onLive(a -> {
                JSONObject usual = null;
                try {
                    usual = a.currentPreset();
                } catch (JSONException e) {
                    // Không trả lại được cài đặt cũ thì thôi.
                }
                JSONObject before = usual;
                if (a.copySides == 1) a.mode.check(R.id.modeSingle);
                else if (a.is(R.id.modeSingle)) a.mode.check(R.id.modeManual);
                a.nup.check(R.id.nup1);
                a.paper.check(R.id.paperA4);
                a.afterLoad = b -> {
                    b.doc.exact = true; // bản photo phải bằng cỡ bản gốc
                    b.refresh();
                    b.startPrint(false);
                    if (before != null) b.applyPreset(before); // photo xong trả lại cài đặt in thường ngày
                };
                a.load(clean, false, "Photo " + clean.size() + " trang", null);
            });
        });
    }

    // ---- Giấy kẻ, in từ app khác ----

    private void chooseRuled() {
        show(new MaterialAlertDialogBuilder(this)
                .setTitle("Giấy kẻ sẵn")
                .setItems(PaperMaker.KINDS, (d, kind) -> {
                    EditText n = new EditText(this);
                    n.setInputType(InputType.TYPE_CLASS_NUMBER);
                    n.setText("5");
                    show(new MaterialAlertDialogBuilder(this)
                            .setTitle("Số tờ, kẻ cả 2 mặt")
                            .setView(padded(n))
                            .setNegativeButton("Huỷ", null)
                            .setPositiveButton("Tạo", (d2, w) -> makeRuled(kind, sheetNumber(n, 100))));
                }));
    }

    private void makeRuled(int kind, int sheets) {
        if (sheets == 0) return;
        Layout size = new Layout();
        if (paper.getCheckedButtonId() == R.id.paperA5) size.a5();
        worker.execute(() -> {
            try {
                File f = PaperMaker.ruled(getCacheDir(), kind, sheets * 2, size.W, size.H);
                main.post(() -> loadExact(f, PaperMaker.KINDS[kind]));
            } catch (IOException | RuntimeException e) {
                main.post(() -> toast("Không tạo được giấy kẻ"));
            }
        });
    }

    private void explainFromApps() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        show(new MaterialAlertDialogBuilder(this)
                .setTitle("In từ Word và app khác")
                .setMessage("1. Trong Word, Chrome hay app bất kỳ, bấm In.\n\n"
                        + "2. Ở danh sách máy in, chọn TMCPrint (in 2 mặt).\n\n"
                        + "3. Bấm nút in. Tài liệu sẽ mở trong TMCPrint. Nếu app không tự mở, bấm vào thông báo.\n\n"
                        + "Không thấy TMCPrint trong danh sách thì mở cài đặt in và bật nó lên.")
                .setPositiveButton("Đã hiểu", null)
                .setNegativeButton("Mở cài đặt in", (d, w) -> openPrintSettings()));
    }

    // ---- Bộ cài đặt ----

    private static int indexOf(int[] ids, int id) {
        for (int i = 0; i < ids.length; i++) if (ids[i] == id) return i;
        return 0;
    }

    private JSONArray presets() {
        try {
            return new JSONArray(getSharedPreferences("presets", MODE_PRIVATE).getString("list", "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    private void savePresets(JSONArray a) {
        getSharedPreferences("presets", MODE_PRIVATE).edit().putString("list", a.toString()).apply();
    }

    private void choosePreset() {
        JSONArray a = presets();
        String[] names = new String[a.length()];
        for (int i = 0; i < names.length; i++) names[i] = a.optJSONObject(i).optString("name");
        MaterialAlertDialogBuilder b = new MaterialAlertDialogBuilder(this)
                .setTitle(names.length == 0 ? "Chưa có bộ cài đặt nào" : "Bộ cài đặt")
                .setPositiveButton("Lưu cài đặt hiện tại", (d, w) -> namePreset());
        if (names.length > 0) {
            b.setItems(names, (d, w) -> applyPreset(a.optJSONObject(w)));
            b.setNegativeButton("Xoá bớt", (d, w) -> show(new MaterialAlertDialogBuilder(this)
                    .setTitle("Chọn bộ cần xoá")
                    .setItems(names, (d2, i) -> {
                        a.remove(i);
                        savePresets(a);
                        toast("Đã xoá " + names[i]);
                    })));
        } else {
            b.setMessage("Chỉnh xong kiểu in và các tuỳ chọn, rồi lưu lại để lần sau chạm một cái là dùng.");
        }
        show(b);
    }

    private void namePreset() {
        EditText name = new EditText(this);
        name.setHint("Ví dụ: Đề cương");
        name.setSingleLine(true);
        show(new MaterialAlertDialogBuilder(this)
                .setTitle("Tên bộ cài đặt")
                .setView(padded(name))
                .setNegativeButton("Huỷ", null)
                .setPositiveButton("Lưu", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (n.isEmpty()) return;
                    try {
                        JSONArray a = presets();
                        a.put(currentPreset().put("name", n));
                        savePresets(a);
                        toast("Đã lưu " + n);
                    } catch (JSONException e) {
                        toast("Không lưu được");
                    }
                }));
    }

    JSONObject currentPreset() throws JSONException {
        JSONObject o = new JSONObject()
                .put("mode", indexOf(MODES, mode.getCheckedRadioButtonId()))
                .put("nup", indexOf(NUPS, nup.getCheckedButtonId()))
                .put("binding", indexOf(BINDINGS, binding.getCheckedRadioButtonId()))
                .put("paper", indexOf(PAPERS, paper.getCheckedButtonId()));
        for (Map.Entry<String, CompoundButton> e : switches.entrySet()) o.put(e.getKey(), e.getValue().isChecked());
        return o;
    }

    void applyPreset(JSONObject o) {
        mode.check(MODES[o.optInt("mode")]);
        nup.check(NUPS[o.optInt("nup")]);
        binding.check(BINDINGS[o.optInt("binding")]);
        paper.check(PAPERS[o.optInt("paper")]);
        for (Map.Entry<String, CompoundButton> e : switches.entrySet()) {
            e.getValue().setChecked(o.optBoolean(e.getKey(), e.getValue().isChecked()));
        }
        refresh();
    }

    // ---- Bản mới ----

    private String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return "0";
        }
    }

    /** asked = false: tự kiểm tra, mỗi ngày nhiều nhất một lần, không có gì mới thì im lặng. */
    private void checkUpdate(boolean asked) {
        SharedPreferences p = getSharedPreferences("ui", MODE_PRIVATE);
        long now = System.currentTimeMillis();
        if (!asked && now - p.getLong("checked", 0) < 20 * 3600_000L) return;
        String current = version();
        new Thread(() -> {
            String[] found = null;
            String error = null;
            try {
                found = Updates.newer(current);
                p.edit().putLong("checked", now).apply();
            } catch (IOException | JSONException | RuntimeException e) {
                error = String.valueOf(e.getMessage());
            }
            String[] update = found;
            String failed = error;
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (update != null) {
                    show(new MaterialAlertDialogBuilder(this)
                            .setTitle("Có bản " + update[0])
                            .setMessage("Tải xong, mở file để cài đè. Cài đặt máy in vẫn giữ nguyên.")
                            .setNegativeButton("Để sau", null)
                            .setPositiveButton("Tải", (d, w) -> {
                                try {
                                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(update[1])));
                                } catch (ActivityNotFoundException e) {
                                    toast("Máy không có trình duyệt");
                                }
                            }));
                } else if (asked) {
                    toast(failed == null ? "Bạn đang dùng bản mới nhất" : "Không kiểm tra được: " + failed);
                }
            });
        }, "update").start();
    }

    // ---- Tiện ích ----

    private View padded(View... views) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 3, pad, 0);
        for (View v : views) box.addView(v);
        return box;
    }

    private void show(AlertDialog.Builder b) {
        dialog = b.show();
    }

    private void message(String title, String text) {
        if (isFinishing() || isDestroyed()) return;
        show(new MaterialAlertDialogBuilder(this).setTitle(title).setMessage(text).setPositiveButton("OK", null));
    }

    private void toast(String s) {
        Toast.makeText(getApplicationContext(), s, Toast.LENGTH_LONG).show();
    }
}
