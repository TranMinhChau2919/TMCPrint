package vn.inhaimat;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** Xem một trang, kéo vạch để tách đôi hoặc kéo khung để khoanh câu. Toạ độ theo tỉ lệ 0..1. */
public class RegionView extends View {
    private final Paint image = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint();
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp = getResources().getDisplayMetrics().density;
    private final RectF area = new RectF();
    private Bitmap bitmap;
    private boolean split;
    private float at = 0.5f;
    private List<float[]> rects = new ArrayList<>();
    private float[] drawing;
    private float downX, downY;
    private Runnable changed = () -> {};

    public RegionView(Context c, AttributeSet a) {
        super(c, a);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2.5f * dp);
        line.setColor(0xFF00A088);
        fill.setColor(0x3300A088);
        text.setColor(0xFF00806C);
        text.setTextSize(18 * dp);
        text.setFakeBoldText(true);
    }

    void showSplit(Bitmap b, float x) {
        bitmap = b;
        split = true;
        at = x;
        place();
    }

    /** list được sửa trực tiếp khi người dùng thêm hoặc bỏ khung. */
    void showRects(Bitmap b, List<float[]> list, Runnable onChange) {
        bitmap = b;
        split = false;
        rects = list;
        changed = onChange;
        place();
    }

    float split() {
        return at;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        place();
    }

    private void place() {
        if (bitmap != null && getWidth() > 0) {
            float s = Math.min((float) getWidth() / bitmap.getWidth(), (float) getHeight() / bitmap.getHeight());
            float w = bitmap.getWidth() * s, h = bitmap.getHeight() * s;
            area.set((getWidth() - w) / 2, (getHeight() - h) / 2, (getWidth() + w) / 2, (getHeight() + h) / 2);
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (bitmap == null) return;
        Matrix m = new Matrix();
        m.setRectToRect(new RectF(0, 0, bitmap.getWidth(), bitmap.getHeight()), area, Matrix.ScaleToFit.FILL);
        c.drawBitmap(bitmap, m, image);
        if (split) {
            float x = area.left + at * area.width();
            c.drawLine(x, area.top, x, area.bottom, line);
            c.drawCircle(x, area.centerY(), 12 * dp, line);
            return;
        }
        for (int i = 0; i < rects.size(); i++) box(c, rects.get(i), String.valueOf(i + 1));
        if (drawing != null) box(c, drawing, "");
    }

    private void box(Canvas c, float[] r, String n) {
        RectF b = new RectF(area.left + r[0] * area.width(), area.top + r[1] * area.height(),
                area.left + r[2] * area.width(), area.top + r[3] * area.height());
        c.drawRect(b, fill);
        c.drawRect(b, line);
        c.drawText(n, b.left + 6 * dp, b.top + 20 * dp, text);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (bitmap == null) return false;
        float x = Math.max(0, Math.min(1, (e.getX() - area.left) / area.width()));
        float y = Math.max(0, Math.min(1, (e.getY() - area.top) / area.height()));
        if (split) {
            at = Math.max(0.1f, Math.min(0.9f, x));
            invalidate();
            return true;
        }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x;
                downY = y;
                drawing = new float[] {x, y, x, y};
                break;
            case MotionEvent.ACTION_MOVE:
                if (drawing != null) {
                    drawing = new float[] {Math.min(x, downX), Math.min(y, downY), Math.max(x, downX), Math.max(y, downY)};
                }
                break;
            case MotionEvent.ACTION_UP:
                if (drawing != null) {
                    boolean tap = drawing[2] - drawing[0] < 0.03f && drawing[3] - drawing[1] < 0.02f;
                    if (tap) {
                        for (int i = rects.size() - 1; i >= 0; i--) {
                            float[] r = rects.get(i);
                            if (x > r[0] && x < r[2] && y > r[1] && y < r[3]) {
                                rects.remove(i);
                                break;
                            }
                        }
                    } else if (drawing[2] - drawing[0] > 0.02f && drawing[3] - drawing[1] > 0.008f) {
                        rects.add(drawing);
                    }
                    changed.run();
                }
                drawing = null;
                break;
            default:
                drawing = null;
                break;
        }
        invalidate();
        return true;
    }
}
