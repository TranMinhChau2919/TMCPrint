package vn.inhaimat;

import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Sắp xếp và sửa trang của tài liệu đang mở (PDF, ảnh hay bản scan), hoặc sổ câu sai. */
public class PagesActivity extends AppCompatActivity {
    static final String FILES = "files";
    static final String NAMES = "names";
    static final String COUNTS = "counts";
    static final String NOTEBOOK = "notebook";

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService painter = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<PageItem, Bitmap> thumbs = new LruCache<PageItem, Bitmap>(48 * 1024 * 1024) {
        @Override protected int sizeOf(PageItem k, Bitmap b) {
            return b.getByteCount();
        }
    };
    private final Set<PageItem> chosen = new LinkedHashSet<>();
    private final Deque<List<PageItem>> undo = new ArrayDeque<>();
    private List<PageItem> items = new ArrayList<>();
    private boolean notebook, busy;
    private Grid grid;
    private TextView title;
    private View listPane, editPane;
    private RegionView region;
    private Button editOk, editPrev, editNext;
    private TextView editTitle;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        int surface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurface, 0);
        getWindow().setStatusBarColor(surface);
        getWindow().setNavigationBarColor(surface);
        setContentView(R.layout.pages);
        notebook = getIntent().getBooleanExtra(NOTEBOOK, false);
        if (notebook) {
            items = Notebook.list(this);
        } else {
            String[] files = getIntent().getStringArrayExtra(FILES), names = getIntent().getStringArrayExtra(NAMES);
            int[] counts = getIntent().getIntArrayExtra(COUNTS);
            for (int i = 0; i < files.length; i++) {
                for (int k = 0; k < counts[i]; k++) items.add(PageItem.whole(new File(files[i]), k, names[i]));
            }
        }
        title = findViewById(R.id.pagesTitle);
        listPane = findViewById(R.id.listPane);
        editPane = findViewById(R.id.editPane);
        region = findViewById(R.id.region);
        editTitle = findViewById(R.id.editTitle);
        editOk = findViewById(R.id.editOk);
        editPrev = findViewById(R.id.editPrev);
        editNext = findViewById(R.id.editNext);

        RecyclerView list = findViewById(R.id.grid);
        int span = Math.max(2, getResources().getConfiguration().screenWidthDp / 180);
        list.setLayoutManager(new GridLayoutManager(this, notebook ? Math.max(1, span / 2) : span));
        grid = new Grid();
        list.setAdapter(grid);
        new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP | ItemTouchHelper.DOWN
                | ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT, 0) {
            private boolean moving;

            @Override public boolean onMove(@NonNull RecyclerView v, @NonNull RecyclerView.ViewHolder a,
                                            @NonNull RecyclerView.ViewHolder b) {
                if (busy) return false;
                int from = a.getBindingAdapterPosition(), to = b.getBindingAdapterPosition();
                if (from < 0 || to < 0) return false; // lưới đang vẽ lại
                if (!moving) remember();
                moving = true;
                items.add(to, items.remove(from));
                grid.notifyItemMoved(from, to);
                return true;
            }

            @Override public void clearView(@NonNull RecyclerView v, @NonNull RecyclerView.ViewHolder h) {
                super.clearView(v, h);
                if (moving) v.post(PagesActivity.this::refresh); // đánh lại số trang
                moving = false;
            }

            @Override public void onSwiped(@NonNull RecyclerView.ViewHolder h, int d) {}
        }).attachToRecyclerView(list);

        click(R.id.pickAll, () -> {
            if (chosen.size() == items.size()) chosen.clear();
            else chosen.addAll(items);
            refresh();
        });
        click(R.id.turnPage, () -> change(p -> one(p.turned())));
        click(R.id.deletePage, () -> change(p -> new ArrayList<>()));
        click(R.id.splitPage, this::startSplit);
        click(R.id.erase, this::askInk);
        click(R.id.cut, this::startCut);
        click(R.id.undo, () -> {
            if (undo.isEmpty()) return;
            items = undo.pop();
            chosen.retainAll(items);
            refresh();
        });
        click(R.id.pagesDone, this::finishPages);
        for (int id : new int[] {R.id.turnPage, R.id.splitPage, R.id.erase, R.id.cut}) {
            if (notebook) findViewById(id).setVisibility(View.GONE);
        }
        findViewById(R.id.editCancel).setOnClickListener(v -> closeEdit());
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (editPane.getVisibility() == View.VISIBLE) closeEdit();
                else if (notebook) run(PagesActivity.this::keepNotebook, PagesActivity.this::finish);
                else if (undo.isEmpty()) finish();
                else new MaterialAlertDialogBuilder(PagesActivity.this)
                            .setTitle("Bỏ các thay đổi?")
                            .setNegativeButton("Ở lại", null)
                            .setPositiveButton("Bỏ", (d, w) -> finish()).show();
            }
        });
        refresh();
    }

    @Override
    protected void onDestroy() {
        worker.shutdown();
        painter.shutdownNow();
        super.onDestroy();
    }

    private void click(int id, Runnable r) {
        findViewById(id).setOnClickListener(v -> {
            if (!busy) r.run();
        });
    }

    private void refresh() {
        String what = notebook ? "câu" : "trang";
        title.setText(busy ? "Đang xử lý…" : items.isEmpty() ? notebook
                ? "Sổ còn trống. Mở một đề, bấm Sắp xếp, sửa trang rồi chọn Cắt câu sai."
                : "Không còn trang nào"
                : chosen.isEmpty() ? items.size() + " " + what + ". Chạm để chọn, giữ rồi kéo để đổi chỗ."
                : "Đã chọn " + chosen.size() + "/" + items.size() + " " + what);
        findViewById(R.id.undo).setEnabled(!undo.isEmpty() && !busy);
        Button done = findViewById(R.id.pagesDone);
        done.setText(!notebook ? "Xong" : chosen.isEmpty() ? "Tạo file để in" : "Tạo file từ " + chosen.size() + " câu");
        done.setEnabled(!items.isEmpty() && !busy);
        grid.notifyDataSetChanged();
    }

    private void remember() {
        undo.push(new ArrayList<>(items));
    }

    private static List<PageItem> one(PageItem p) {
        List<PageItem> l = new ArrayList<>();
        l.add(p);
        return l;
    }

    private interface Edit { List<PageItem> apply(PageItem p) throws Exception; }

    private interface Work { void run() throws Exception; }

    private boolean nothingChosen() {
        if (chosen.isEmpty()) toast(notebook ? "Chạm để chọn câu trước" : "Chạm để chọn trang trước");
        return chosen.isEmpty();
    }

    /** Thay mỗi trang đang chọn bằng kết quả của phép sửa. */
    private void change(Edit e) {
        if (nothingChosen()) return;
        List<PageItem> before = new ArrayList<>(items), after = new ArrayList<>();
        Set<PageItem> picked = new LinkedHashSet<>(chosen), now = new LinkedHashSet<>();
        run(() -> {
            for (PageItem p : before) {
                if (!picked.contains(p)) {
                    after.add(p);
                    continue;
                }
                List<PageItem> r = e.apply(p);
                after.addAll(r);
                now.addAll(r);
            }
        }, () -> {
            remember();
            items = after;
            chosen.clear();
            chosen.addAll(now);
        });
    }

    private void askInk() {
        if (nothingChosen()) return;
        boolean[] on = {true, true};
        new MaterialAlertDialogBuilder(this)
                .setTitle("Xoá nét bút màu nào?")
                .setMultiChoiceItems(new String[] {"Mực xanh, tím", "Mực đỏ, hồng"}, on, (d, i, v) -> on[i] = v)
                .setNegativeButton("Huỷ", null)
                .setPositiveButton("Xoá", (d, w) -> {
                    if (!on[0] && !on[1]) return;
                    toast("Hình in cùng màu mực cũng sẽ mất. Không ưng thì bấm Hoàn tác.");
                    change(p -> one(PageTools.eraseInk(p, on[0], on[1], getCacheDir())));
                }).show();
    }

    // ---- Tách đôi ----

    private void startSplit() {
        if (nothingChosen()) return;
        PageItem first = null;
        for (PageItem p : items) if (first == null && chosen.contains(p)) first = p;
        PageItem page = first;
        Bitmap[] b = new Bitmap[1];
        float[] x = new float[1];
        run(() -> {
            b[0] = page.render(0, 1400);
            Bitmap s = page.render(0, 400);
            int[] px = new int[s.getWidth() * s.getHeight()];
            s.getPixels(px, 0, s.getWidth(), 0, 0, s.getWidth(), s.getHeight());
            x[0] = ScanMath.spine(px, s.getWidth(), s.getHeight());
        }, () -> {
            openEdit("Kéo vạch vào giữa hai trang" + (chosen.size() > 1 ? ". Áp dụng cho cả " + chosen.size() + " trang đã chọn" : ""));
            editPrev.setVisibility(View.GONE);
            editNext.setVisibility(View.GONE);
            editOk.setText("Tách đôi");
            editOk.setEnabled(true);
            region.showSplit(b[0], x[0]);
            editOk.setOnClickListener(v -> {
                float at = region.split();
                closeEdit();
                change(p -> {
                    List<PageItem> two = one(p.part(new float[] {0, 0, at, 1}));
                    two.add(p.part(new float[] {at, 0, 1, 1}));
                    return two;
                });
            });
        });
    }

    // ---- Cắt câu sai ----

    private List<PageItem> cutPages;
    private List<List<float[]>> cutRects;
    private int cutAt;

    private void startCut() {
        cutPages = new ArrayList<>();
        cutRects = new ArrayList<>();
        for (PageItem p : items) {
            if (chosen.isEmpty() || chosen.contains(p)) {
                cutPages.add(p);
                cutRects.add(new ArrayList<>());
            }
        }
        if (cutPages.isEmpty()) return;
        editPrev.setVisibility(View.VISIBLE);
        editNext.setVisibility(View.VISIBLE);
        editPrev.setOnClickListener(v -> showCut(cutAt - 1));
        editNext.setOnClickListener(v -> showCut(cutAt + 1));
        editOk.setOnClickListener(v -> saveCuts());
        showCut(0);
    }

    private void showCut(int i) {
        if (i < 0 || i >= cutPages.size() || busy) return;
        cutAt = i;
        Bitmap[] b = new Bitmap[1];
        run(() -> b[0] = cutPages.get(i).render(0, 1800), () -> {
            openEdit("Trang " + (i + 1) + "/" + cutPages.size() + ": kéo để khoanh câu, chạm vào khung để bỏ");
            region.showRects(b[0], cutRects.get(i), this::countCuts);
            editPrev.setEnabled(i > 0);
            editNext.setEnabled(i < cutPages.size() - 1);
            countCuts();
        });
    }

    private void countCuts() {
        int n = 0;
        for (List<float[]> l : cutRects) n += l.size();
        editOk.setText("Lưu " + n + " câu vào sổ");
        editOk.setEnabled(n > 0);
    }

    private void saveCuts() {
        int[] n = new int[1];
        run(() -> {
            for (int i = 0; i < cutPages.size(); i++) {
                PageItem p = cutPages.get(i);
                for (float[] r : cutRects.get(i)) {
                    Notebook.add(this, p.part(r), p.name + ", trang " + (items.indexOf(p) + 1));
                    n[0]++;
                }
            }
        }, () -> {
            closeEdit();
            toast("Đã lưu " + n[0] + " câu. Xem ở Sổ câu sai ngoài màn hình chính.");
        });
    }

    private void openEdit(String t) {
        editTitle.setText(t);
        listPane.setVisibility(View.GONE);
        editPane.setVisibility(View.VISIBLE);
    }

    private void closeEdit() {
        editPane.setVisibility(View.GONE);
        listPane.setVisibility(View.VISIBLE);
    }

    // ---- Kết thúc ----

    private void keepNotebook() throws IOException {
        Notebook.save(this, items);
    }

    private void finishPages() {
        if (!notebook) {
            if (undo.isEmpty()) {
                finish();
                return;
            }
            List<PageItem> now = new ArrayList<>(items);
            Intent out = new Intent();
            run(() -> {
                List<PageTools.Out> r = PageTools.build(now, getCacheDir());
                String[] files = new String[r.size()], names = new String[r.size()];
                for (int i = 0; i < files.length; i++) {
                    files[i] = r.get(i).file.getPath();
                    names[i] = r.get(i).name;
                }
                out.putExtra(FILES, files).putExtra(NAMES, names);
            }, () -> {
                setResult(RESULT_OK, out);
                finish();
            });
            return;
        }
        List<PageItem> use = new ArrayList<>();
        for (PageItem p : items) if (chosen.isEmpty() || chosen.contains(p)) use.add(p);
        new MaterialAlertDialogBuilder(this)
                .setTitle("Chừa chỗ làm bài sau mỗi câu")
                .setItems(new String[] {"Không chừa", "3 cm", "6 cm", "10 cm"}, (d, w) -> {
                    float space = new float[] {0, 3, 6, 10}[w] * 72 / 2.54f;
                    Intent out = new Intent();
                    run(() -> {
                        keepNotebook();
                        out.putExtra(FILES, new String[] {PageTools.notebook(use, space, getCacheDir()).getPath()})
                                .putExtra(NAMES, new String[] {"Sổ câu sai"});
                    }, () -> {
                        setResult(RESULT_OK, out);
                        finish();
                    });
                }).show();
    }

    /** Làm việc nặng ở luồng phụ, xong mới gọi then trên luồng chính. */
    private void run(Work w, Runnable then) {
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
                if (failed == null) then.run();
                else toast("Có lỗi: " + failed);
                if (!isFinishing()) refresh();
            });
        });
    }

    private void toast(String s) {
        Toast.makeText(getApplicationContext(), s, Toast.LENGTH_LONG).show();
    }

    // ---- Lưới trang ----

    private static final class Cell extends RecyclerView.ViewHolder {
        final MaterialCardView card;
        final ImageView image;
        final TextView number;
        PageItem item;

        Cell(View v) {
            super(v);
            card = (MaterialCardView) v;
            image = v.findViewById(R.id.pageImage);
            number = v.findViewById(R.id.pageNumber);
        }
    }

    private final class Grid extends RecyclerView.Adapter<Cell> {
        @NonNull
        @Override public Cell onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            Cell h = new Cell(LayoutInflater.from(parent.getContext()).inflate(R.layout.page_item, parent, false));
            h.card.setOnClickListener(v -> {
                if (busy || h.item == null) return;
                if (!chosen.remove(h.item)) chosen.add(h.item);
                refresh();
            });
            return h;
        }

        @Override public void onBindViewHolder(@NonNull Cell h, int i) {
            PageItem p = items.get(i);
            h.item = p;
            h.number.setText(notebook ? "Câu " + (i + 1) + "  " + p.name : String.valueOf(i + 1));
            h.card.setChecked(chosen.contains(p));
            Bitmap b = thumbs.get(p);
            h.image.setImageBitmap(b);
            if (b != null) return;
            painter.execute(() -> {
                if (h.item != p) return; // đã cuộn qua
                try {
                    Bitmap t = p.render(0, notebook ? 700 : 420);
                    thumbs.put(p, t);
                    main.post(() -> {
                        if (h.item == p) h.image.setImageBitmap(t);
                    });
                } catch (IOException | RuntimeException | OutOfMemoryError e) {
                    // Không vẽ được thì để ô trống.
                }
            });
        }

        @Override public int getItemCount() {
            return items.size();
        }
    }
}
