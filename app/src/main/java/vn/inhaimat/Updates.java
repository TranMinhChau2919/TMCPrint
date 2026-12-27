package vn.inhaimat;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Scanner;

/** Xem trên GitHub có bản mới không. */
final class Updates {
    private static final String LATEST = "https://api.github.com/repos/TranMinhChau2919/TMCPrint/releases/latest";

    private Updates() {}

    /** {phiên bản, địa chỉ tải} hoặc null nếu đang dùng bản mới nhất. */
    static String[] newer(String current) throws IOException, JSONException {
        HttpURLConnection c = (HttpURLConnection) new URL(LATEST).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        c.setRequestProperty("Accept", "application/vnd.github+json");
        if (c.getResponseCode() == 404) return null; // chưa phát hành bản nào
        if (c.getResponseCode() != 200) throw new IOException("GitHub trả lời HTTP " + c.getResponseCode());
        String body;
        try (Scanner s = new Scanner(c.getInputStream(), StandardCharsets.UTF_8.name()).useDelimiter("\\A")) {
            body = s.hasNext() ? s.next() : "{}";
        }
        JSONObject o = new JSONObject(body);
        String version = o.getString("tag_name").replaceFirst("^v", "");
        if (compare(version, current) <= 0) return null;
        JSONArray assets = o.getJSONArray("assets");
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.getJSONObject(i);
            if (a.getString("name").endsWith(".apk")) return new String[] {version, a.getString("browser_download_url")};
        }
        return null;
    }

    static int compare(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? Integer.parseInt(x[i].replaceAll("\\D", "0")) : 0;
            int q = i < y.length ? Integer.parseInt(y[i].replaceAll("\\D", "0")) : 0;
            if (p != q) return Integer.compare(p, q);
        }
        return 0;
    }
}
