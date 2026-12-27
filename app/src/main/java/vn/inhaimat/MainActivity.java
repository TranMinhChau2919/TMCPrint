package vn.inhaimat;

import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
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

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public class MainActivity extends AppCompatActivity {
    private static final int PICK_PDF = 1;
    private static final int PICK_IMAGES = 2;
    private static final int PICK_MORE = 3;
    private static final int SAVE_PDF = 4;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Profiles profiles;
    private DocLoader.Doc doc;
    private Job waitingFlip; // đang chờ người dùng lật giấy
    private Job saveJob;     // đang chờ chọn nơi lưu
    private boolean saving;
    private AlertDialog dialog;

    private TextView fileName, fileInfo, summary;
    private ImageView thumb;
    private Button print, printBack, save, resume, printer, addFiles;
    private RadioGroup mode, binding;
    private MaterialButtonToggleGroup nup;
    private EditText range;
    private CompoundButton margin, newSheet, gutter, numbers, gray, saveInk, reverse, rotate, direct;
    private TextView directInfo;

    /** Cài đặt được chốt lúc bấm In, để lượt mặt sau luôn khớp lượt mặt trước. */
    private static final class Job {
        Layout layout;
        int pages;
        int duplex = PrintAttributes.DUPLEX_MODE_NONE;
        boolean reversed;
        List<PrintPlan.Side> sides; // mọi mặt theo thứ tự đọc
        List<PrintPlan.Side> fronts;
        List<PrintPlan.Side> backs;
        boolean test;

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
    }

    private interface Next { void run(); }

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
        });
        findViewById(R.id.connect).setOnClickListener(v -> findPrinters());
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
        range.addTextChangedListener(new AfterText(t -> refresh()));

        setUpTheme();

        Object last = getLastCustomNonConfigurationInstance();
        if (last instanceof Kept) {
            Kept kept = (Kept) last;
            saveJob = kept.saveJob;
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
        k.saveJob = saveJob;
        return k;
    }

    @Override
    protected void onDestroy() {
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
        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        load(uris, request == PICK_MORE);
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
        load(uris, false);
    }

    private void load(List<Uri> uris, boolean append) {
        if (uris.isEmpty()) return;
        DocLoader.Doc before = append ? doc : null;
        fileInfo.setText("Đang mở…");
        enableActions(false);
        worker.execute(() -> {
            try {
                DocLoader.Doc d = DocLoader.load(this, before, uris);
                main.post(() -> {
                    showDoc(d);
                    if (!append && range.length() > 0) range.setText("");
                    refresh();
                });
            } catch (Exception | OutOfMemoryError e) {
                main.post(() -> {
                    if (doc == null) fileInfo.setText("Chưa mở được tài liệu nào.");
                    else showDoc(doc);
                    refresh();
                    message("Không mở được file", String.valueOf(e.getMessage()));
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
        boolean ok = false;
        if (doc == null) {
            summary.setText("Chọn tài liệu để bắt đầu.");
        } else {
            try {
                Job j = buildJob();
                summary.setText(j.pages + " trang, dùng " + sheets(j) + " tờ giấy.");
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
        l.margins = margin.isChecked();
        l.gutter = !book && gutter.isChecked();
        l.numbers = numbers.isChecked();
        l.gray = gray.isChecked();
        l.saveInk = saveInk.isChecked();

        Job j = new Job();
        j.layout = l;
        j.pages = pages.size();
        j.sides = book ? PrintPlan.booklet(pages)
                : PrintPlan.sides(pages, doc.starts(), l.nUp, newSheet.isChecked(), !single);
        if (is(R.id.modeAuto)) {
            j.duplex = l.longEdge ? PrintAttributes.DUPLEX_MODE_LONG_EDGE : PrintAttributes.DUPLEX_MODE_SHORT_EDGE;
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
        if (!is(R.id.modeManual)) send(j, j.sides, j.layout.doc.name(), () -> {});
        else if (backOnly) printBacks(j);
        else printFronts(j, j.sides.size() > 1);
    }

    private void printFronts(Job j, boolean hasBack) {
        send(j, j.fronts, j.layout.doc.name() + " - mặt trước", () -> {
            if (hasBack) askFlip(j);
        });
    }

    private void askFlip(Job j) {
        waitingFlip = j;
        show(new MaterialAlertDialogBuilder(this)
                .setTitle("Lật giấy")
                .setMessage("1. Chờ máy in xong mặt trước.\n\n"
                        + "2. Lấy đủ " + j.backs.size() + " tờ ra, giữ đúng thứ tự.\n\n"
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
        send(j, j.backs, j.layout.doc.name() + " - mặt sau", () -> {
            if (j.test) askNumbers();
        });
    }

    private void send(Job j, List<PrintPlan.Side> sides, String title, Next next) {
        if (profiles.now().direct && !profiles.now().url.isEmpty()) {
            askDirect(j, sides, title, next);
            return;
        }
        PrintManager pm = getSystemService(PrintManager.class);
        if (pm == null) {
            message("Không in được", "Điện thoại này không hỗ trợ in.");
            return;
        }
        PrintAttributes attrs = new PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                .setColorMode(j.layout.gray ? PrintAttributes.COLOR_MODE_MONOCHROME : PrintAttributes.COLOR_MODE_COLOR)
                .setDuplexMode(j.duplex)
                .build();
        PrintJob[] job = new PrintJob[1];
        SidesAdapter adapter = new SidesAdapter(getCacheDir(), j.layout, title, sides,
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

    // ---- In trực tiếp ----

    private void askDirect(Job j, List<PrintPlan.Side> sides, String title, Next next) {
        Profiles.Printer p = profiles.now();
        show(new MaterialAlertDialogBuilder(this)
                .setTitle("In " + sides.size() + " mặt?")
                .setMessage(p.model + "\nIn trực tiếp, đen trắng, " + p.dpi + " dpi, giấy A4.")
                .setNegativeButton("Huỷ", null)
                .setPositiveButton("In", (d, w) -> sendDirect(j, sides, title, next, p.url)));
    }

    private void sendDirect(Job j, List<PrintPlan.Side> sides, String title, Next next, String url) {
        AtomicBoolean cancel = new AtomicBoolean();
        AlertDialog wait = new MaterialAlertDialogBuilder(this)
                .setTitle("Đang gửi tới máy in")
                .setMessage("Đang kết nối…")
                .setCancelable(false)
                .setNegativeButton("Huỷ", (d, w) -> cancel.set(true))
                .show();
        dialog = wait;
        int duplex = j.duplex == PrintAttributes.DUPLEX_MODE_LONG_EDGE ? 3
                : j.duplex == PrintAttributes.DUPLEX_MODE_SHORT_EDGE ? 2 : 1;
        worker.execute(() -> {
            String error = null;
            boolean sent = false;
            try {
                sent = DirectPrint.print(url, j.layout, sides, duplex, title, getCacheDir(), cancel::get,
                        n -> main.post(() -> wait.setMessage(n < sides.size()
                                ? "Đang chuẩn bị mặt " + (n + 1) + "/" + sides.size()
                                : "Đang gửi, chờ máy in nhận…")));
            } catch (Exception | OutOfMemoryError e) {
                error = String.valueOf(e.getMessage());
            }
            boolean ok = sent;
            String failed = error;
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                wait.dismiss();
                if (failed != null) {
                    message("Không in trực tiếp được", failed
                            + "\n\nKiểm tra máy in và máy tính bảng cùng Wi-Fi. Nếu máy in đã đổi địa chỉ, "
                            + "bấm Kết nối trực tiếp lại.");
                } else if (ok) {
                    toast("Máy in đã nhận");
                    next.run();
                } else {
                    toast("Đã huỷ in");
                }
            });
        });
    }

    private void findPrinters() {
        List<String> names = new ArrayList<>();
        List<String> urls = new ArrayList<>();
        ArrayAdapter<String> list = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, names);
        AlertDialog[] box = new AlertDialog[1];
        DirectPrint.Finder finder = new DirectPrint.Finder(this, (name, url) -> {
            if (urls.contains(url)) return;
            names.add(name);
            urls.add(url);
            list.notifyDataSetChanged();
            if (box[0] != null) box[0].setTitle("Chọn máy in");
        });
        box[0] = new MaterialAlertDialogBuilder(this)
                .setTitle("Đang tìm máy in…")
                .setAdapter(list, (d, w) -> connect(urls.get(w)))
                .setPositiveButton("Nhập địa chỉ IP", (d, w) -> askAddress())
                .setNegativeButton("Đóng", null)
                .setOnDismissListener(d -> finder.stop())
                .show();
        dialog = box[0];
    }

    private void askAddress() {
        EditText ip = new EditText(this);
        ip.setHint("Ví dụ: 192.168.1.20");
        ip.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        ip.setSingleLine(true);
        show(new MaterialAlertDialogBuilder(this)
                .setTitle("Địa chỉ IP của máy in")
                .setView(padded(ip))
                .setNegativeButton("Huỷ", null)
                .setPositiveButton("Kết nối", (d, w) -> {
                    String s = ip.getText().toString().trim();
                    if (s.matches("[A-Za-z0-9.-]+(:\\d+)?")) {
                        connect("http://" + (s.contains(":") ? s : s + ":631") + "/ipp/print");
                    } else {
                        toast("Địa chỉ không đúng");
                    }
                }));
    }

    private void connect(String url) {
        Profiles.Printer p = profiles.now();
        directInfo.setText("Đang hỏi máy in…");
        worker.execute(() -> {
            try {
                Ipp.Caps caps = Ipp.query(url);
                main.post(() -> {
                    p.url = url;
                    p.model = caps.name;
                    p.dpi = caps.dpi;
                    p.direct = true;
                    profiles.save();
                    showPrinter();
                    toast("Đã kết nối " + caps.name);
                });
            } catch (Exception e) {
                main.post(() -> {
                    showPrinter();
                    message("Không kết nối được", String.valueOf(e.getMessage()));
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
                    + "in lại riêng tờ đó trước rồi mới in tiếp mặt sau từ tờ kế.");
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
                    send(j, j.sides.subList((k - 1) * perSheet, j.sides.size()), j.layout.doc.name(), () -> {});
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
        toast("Số tờ phải từ 1 đến " + count);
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
                    PdfSaver.write(l, j.sides, PdfSaver.A4_W, PdfSaver.A4_H,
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
            main.post(() -> {
                saving = false;
                save.setText("Lưu PDF");
                if (failed == null) toast("Đã lưu PDF");
                else message("Không lưu được PDF", failed);
                if (!isDestroyed()) refresh();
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
        directInfo.setText(ready ? p.model + ", " + p.dpi + " dpi, đen trắng"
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
