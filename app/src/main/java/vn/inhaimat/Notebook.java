package vn.inhaimat;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Sổ câu sai: mỗi câu là một file PDF nhỏ, lưu lâu dài trong app. */
final class Notebook {
    private Notebook() {}

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "notebook");
        d.mkdirs();
        return d;
    }

    static List<PageItem> list(Context c) {
        List<PageItem> out = new ArrayList<>();
        File index = new File(dir(c), "list.json");
        if (!index.exists()) return out;
        try {
            JSONArray a = new JSONArray(new String(Files.readAllBytes(index.toPath()), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                File f = new File(dir(c), o.getString("file"));
                if (f.exists()) out.add(PageItem.whole(f, 0, o.getString("name")));
            }
        } catch (IOException | JSONException e) {
            // Danh sách hỏng thì coi như trống, file câu vẫn còn.
        }
        return out;
    }

    static void add(Context c, PageItem question, String name) throws IOException {
        File cut = PageTools.cut(question, c.getCacheDir());
        File kept = File.createTempFile("cau", ".pdf", dir(c));
        Files.move(cut.toPath(), kept.toPath(), StandardCopyOption.REPLACE_EXISTING);
        List<PageItem> all = list(c);
        all.add(PageItem.whole(kept, 0, name));
        write(c, all);
    }

    /** Lưu thứ tự mới và xoá những câu đã bỏ. */
    static void save(Context c, List<PageItem> items) throws IOException {
        Set<String> keep = new HashSet<>();
        for (PageItem p : items) keep.add(p.file.getName());
        List<PageItem> old = list(c);
        write(c, items);
        for (PageItem p : old) if (!keep.contains(p.file.getName())) p.file.delete();
    }

    private static void write(Context c, List<PageItem> items) throws IOException {
        JSONArray a = new JSONArray();
        try {
            for (PageItem p : items) a.put(new JSONObject().put("file", p.file.getName()).put("name", p.name));
        } catch (JSONException e) {
            throw new IOException(e);
        }
        File part = new File(dir(c), "list.part");
        Files.write(part.toPath(), a.toString().getBytes(StandardCharsets.UTF_8));
        Files.move(part.toPath(), new File(dir(c), "list.json").toPath(), StandardCopyOption.REPLACE_EXISTING);
    }
}
