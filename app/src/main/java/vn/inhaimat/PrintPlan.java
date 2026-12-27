package vn.inhaimat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

/** Tính trang nào nằm ở mặt nào. Không phụ thuộc Android nên dễ kiểm thử. */
final class PrintPlan {
    static final int LEFT = 0, TOP = 1, RIGHT = 2, BOTTOM = 3;

    private PrintPlan() {}

    /** Một mặt giấy: các trang (đếm từ 0, -1 là ô trống). Mảng rỗng là mặt trắng. */
    static final class Side {
        final int[] pages;
        final boolean back;
        final boolean rotate180;

        Side(int[] pages, boolean back, boolean rotate180) {
            this.pages = pages;
            this.back = back;
            this.rotate180 = rotate180;
        }

        boolean blank() {
            for (int p : pages) if (p >= 0) return false;
            return true;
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

    /**
     * Gom trang thành từng mặt theo thứ tự đọc.
     * partStarts: trang đầu của mỗi file đã ghép. splitParts: mỗi file bắt đầu ở tờ mới.
     */
    static List<Side> sides(List<Integer> pages, int[] partStarts, int nUp, boolean splitParts, boolean duplex) {
        List<Side> out = new ArrayList<>();
        int i = 0;
        while (i < pages.size()) {
            int end = pages.size();
            if (splitParts) {
                int part = partOf(pages.get(i), partStarts);
                end = i;
                while (end < pages.size() && partOf(pages.get(end), partStarts) == part) end++;
            }
            if (duplex && out.size() % 2 == 1) out.add(new Side(new int[0], true, false));
            for (; i < end; i += nUp) {
                int[] p = new int[Math.min(nUp, end - i)];
                for (int k = 0; k < p.length; k++) p[k] = pages.get(i + k);
                out.add(new Side(p, duplex && out.size() % 2 == 1, false));
            }
            i = end;
        }
        return out;
    }

    static int partOf(int page, int[] partStarts) {
        int part = 0;
        while (part + 1 < partStarts.length && partStarts[part + 1] <= page) part++;
        return part;
    }

    /** Xếp trang để cả tập giấy lồng vào nhau, gập đôi thành cuốn sách. */
    static List<Side> booklet(List<Integer> pages) {
        int n = (pages.size() + 3) / 4 * 4;
        List<Side> out = new ArrayList<>();
        for (int s = 0; s < n / 4; s++) {
            out.add(new Side(new int[] {at(pages, n - 1 - 2 * s), at(pages, 2 * s)}, false, false));
            out.add(new Side(new int[] {at(pages, 2 * s + 1), at(pages, n - 2 - 2 * s)}, true, false));
        }
        return out;
    }

    private static int at(List<Integer> pages, int i) {
        return i < pages.size() ? pages.get(i) : -1;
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
            out.add(new Side(p, true, rotate180));
        }
        if (reverse) Collections.reverse(out);
        return out;
    }

    /** Kẹt giấy ở lượt mặt sau: những mặt còn lại theo đúng thứ tự in, kể từ tờ số sheet (đếm từ 1). */
    static List<Side> backsFrom(List<Side> backs, int sheet, boolean reverse) {
        int i = reverse ? backs.size() - sheet : sheet - 1;
        return new ArrayList<>(backs.subList(i, backs.size()));
    }

    /** Giấy đứng phải lật theo cạnh dài hay cạnh ngắn để đọc đúng kiểu đã chọn. */
    static boolean longEdge(boolean book, boolean docLandscape, int nUp) {
        return book != viewLandscape(docLandscape, nUp);
    }

    /** Khi đọc có phải xoay ngang tờ giấy không. */
    static boolean viewLandscape(boolean docLandscape, int nUp) {
        return docLandscape != (nUp == 2);
    }

    /** Mép đóng gáy, tính trên tờ giấy đứng trước khi xoay 180°. */
    static int gutterEdge(boolean longEdge, boolean viewLandscape, boolean back) {
        if (!longEdge) return back ? BOTTOM : TOP;
        return viewLandscape == back ? LEFT : RIGHT;
    }

    /** Vị trí {cột, hàng} của trang thứ k trên tờ giấy đứng. */
    static int[] cell(int k, int nUp, boolean viewLandscape) {
        if (nUp == 1) return new int[] {0, 0};
        if (nUp == 2) return new int[] {0, k};
        // Nội dung xoay 90° theo chiều kim đồng hồ: góc trên-phải của giấy là góc đọc đầu tiên.
        return viewLandscape ? new int[] {1 - k / 2, k % 2} : new int[] {k % 2, k / 2};
    }

    /** "trang 5, 6" để người dùng nhận ra tờ giấy. */
    static String describe(Side s) {
        StringBuilder b = new StringBuilder();
        for (int p : s.pages) if (p >= 0) b.append(b.length() == 0 ? "trang " : ", ").append(p + 1);
        return b.length() == 0 ? "trắng" : b.toString();
    }
}
