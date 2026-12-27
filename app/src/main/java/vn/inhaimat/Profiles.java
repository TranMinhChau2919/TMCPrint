package vn.inhaimat;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Căn chỉnh mặt sau, lưu riêng cho từng máy in. */
final class Profiles {
    static final class Printer {
        String name;
        boolean reverse;
        boolean rotate;
        String url = "";   // địa chỉ để in trực tiếp
        String model = "";
        int dpi;
        int forceDpi;      // 600 nếu đã thử và thấy đẹp
        String scanUrl = "";
        boolean direct;
    }

    private final SharedPreferences prefs;
    final List<Printer> list = new ArrayList<>();
    private int current;

    Profiles(SharedPreferences prefs) {
        this.prefs = prefs;
        try {
            JSONArray a = new JSONArray(prefs.getString("list", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Printer p = new Printer();
                p.name = o.getString("name");
                p.reverse = o.optBoolean("reverse");
                p.rotate = o.optBoolean("rotate");
                p.url = o.optString("url");
                p.model = o.optString("model");
                p.dpi = o.optInt("dpi");
                p.forceDpi = o.optInt("forceDpi");
                p.scanUrl = o.optString("scanUrl");
                p.direct = o.optBoolean("direct");
                list.add(p);
            }
        } catch (JSONException e) {
            list.clear();
        }
        if (list.isEmpty()) {
            Printer p = new Printer();
            p.name = "Máy in của tôi";
            p.reverse = prefs.getBoolean("reverse", false); // căn chỉnh từ bản cũ
            p.rotate = prefs.getBoolean("rotate", false);
            list.add(p);
        }
        current = Math.max(0, Math.min(list.size() - 1, prefs.getInt("current", 0)));
    }

    Printer now() {
        return list.get(current);
    }

    int index() {
        return current;
    }

    void select(int i) {
        current = i;
        save();
    }

    void add(String name) {
        Printer p = new Printer();
        p.name = name;
        list.add(p);
        select(list.size() - 1);
    }

    void removeCurrent() {
        if (list.size() < 2) return;
        list.remove(current);
        select(0);
    }

    String[] names() {
        String[] n = new String[list.size()];
        for (int i = 0; i < n.length; i++) n[i] = list.get(i).name;
        return n;
    }

    void save() {
        JSONArray a = new JSONArray();
        try {
            for (Printer p : list) {
                a.put(new JSONObject().put("name", p.name).put("reverse", p.reverse).put("rotate", p.rotate)
                        .put("url", p.url).put("model", p.model).put("dpi", p.dpi).put("direct", p.direct)
                        .put("forceDpi", p.forceDpi).put("scanUrl", p.scanUrl));
            }
        } catch (JSONException e) {
            return;
        }
        prefs.edit().putString("list", a.toString()).putInt("current", current).apply();
    }
}
