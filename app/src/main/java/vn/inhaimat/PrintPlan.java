package vn.inhaimat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

/** Tính trang nào nằm ở mặt nào. Không phụ thuộc Android nên dễ kiểm thử. */
final class PrintPlan {
    private PrintPlan() {}

    /** Một mặt giấy: các trang (đếm từ 0) và có xoay 180° hay không. Mảng rỗng là mặt trắng. */
    static final class Side {
        final int[] pages;
        final boolean rotate180;

        Side(int[] pages, boolean rotate180) {
            this.pages = pages;
            this.rotate180 = rotate180;
        }
    }

    /** "1-5, 8" thành [0,1,2,3,4,7]. Để trống là tất cả. */
    static List<Integer> parseRange(String text, int count) {
        TreeSet<Integer> out = new TreeSet<>();
        String s = text == null ? "" : text.replaceAll("\\s+", "");
        if (s.isEmpty()) {
            for (int i = 0; i < count; i++) out.add(i);
            return new ArrayList<>(out);
        }
        for (String part : s.split("[,;]")) {
            if (part.isEmpty()) continue;
            if (!part.matches("\\d{1,6}(-\\d{1,6})?"))
                throw new IllegalArgumentException("Không hiểu \"" + part + "\". Ví dụ đúng: 1-5, 8");
            String[] ab = part.split("-");
            int a = Integer.parseInt(ab[0]);
            int b = Integer.parseInt(ab[ab.length - 1]);
            if (a < 1 || b < a || b > count)
                throw new IllegalArgumentException("\"" + part + "\" nằm ngoài 1-" + count);
            for (int i = a; i <= b; i++) out.add(i - 1);
        }
        if (out.isEmpty()) throw new IllegalArgumentException("Chưa nhập trang cần in");
        return new ArrayList<>(out);
    }

    /** Gom trang thành từng mặt theo thứ tự đọc. */
    static List<Side> sides(List<Integer> pages, int nUp) {
        List<Side> out = new ArrayList<>();
        for (int i = 0; i < pages.size(); i += nUp) {
            int[] p = new int[Math.min(nUp, pages.size() - i)];
            for (int k = 0; k < p.length; k++) p[k] = pages.get(i + k);
            out.add(new Side(p, false));
        }
        return out;
    }

    static List<Side> fronts(List<Side> all) {
        List<Side> out = new ArrayList<>();
        for (int i = 0; i < all.size(); i += 2) out.add(all.get(i));
        return out;
    }

    /** Luôn đủ một mặt sau cho mỗi tờ (thêm mặt trắng nếu lẻ) để giấy không bị lệch. */
    static List<Side> backs(List<Side> all, boolean reverse, boolean rotate180) {
        List<Side> out = new ArrayList<>();
        for (int i = 0; i < all.size(); i += 2) {
            int[] p = i + 1 < all.size() ? all.get(i + 1).pages : new int[0];
            out.add(new Side(p, rotate180));
        }
        if (reverse) Collections.reverse(out);
        return out;
    }

    /** Giấy đứng phải lật theo cạnh dài hay cạnh ngắn để đọc đúng kiểu đã chọn. */
    static boolean longEdge(boolean book, boolean docLandscape, int nUp) {
        return book != viewLandscape(docLandscape, nUp);
    }

    /** Khi đọc có phải xoay ngang tờ giấy không. */
    static boolean viewLandscape(boolean docLandscape, int nUp) {
        return docLandscape != (nUp == 2);
    }

    /** Vị trí {cột, hàng} của trang thứ k trên tờ giấy đứng. */
    static int[] cell(int k, int nUp, boolean viewLandscape) {
        if (nUp == 1) return new int[] {0, 0};
        if (nUp == 2) return new int[] {0, k};
        // Nội dung xoay 90° theo chiều kim đồng hồ: góc trên-phải của giấy là góc đọc đầu tiên.
        return viewLandscape ? new int[] {1 - k / 2, k % 2} : new int[] {k % 2, k / 2};
    }
}
