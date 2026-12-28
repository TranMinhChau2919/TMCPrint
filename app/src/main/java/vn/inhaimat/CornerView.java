package vn.inhaimat;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/** Ảnh chụp với 4 góc kéo được. Kéo ở đâu cũng được, góc gần nhất sẽ đi theo tay. */
public class CornerView extends View {
    private final Paint image = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix fit = new Matrix();
    private final float dp = getResources().getDisplayMetrics().density;
    private Bitmap bitmap;
    private float[] corners = new float[8];
    private float scale = 1, lastX, lastY;
    private int active = -1;
    private boolean rectangle;

    public CornerView(Context c, AttributeSet a) {
        super(c, a);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2.5f * dp);
        line.setColor(0xFF00C2A0);
        knob.setColor(0xFF00C2A0);
    }

    /** Kéo một góc thì các góc kề đi theo, luôn là hình chữ nhật. */
    void keepRectangle() {
        rectangle = true;
    }

    void set(Bitmap b, float[] q) {
        bitmap = b;
        corners = q;
        layoutImage();
        invalidate();
    }

    Bitmap bitmap() {
        return bitmap;
    }

    float[] corners() {
        return corners.clone();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        layoutImage();
    }

    private void layoutImage() {
        if (bitmap == null || getWidth() == 0) return;
        float pad = 20 * dp;
        scale = Math.min((getWidth() - 2 * pad) / bitmap.getWidth(), (getHeight() - 2 * pad) / bitmap.getHeight());
        fit.setScale(scale, scale);
        fit.postTranslate((getWidth() - bitmap.getWidth() * scale) / 2, (getHeight() - bitmap.getHeight() * scale) / 2);
    }

    @Override
    protected void onDraw(Canvas c) {
        if (bitmap == null) return;
        c.drawBitmap(bitmap, fit, image);
        float[] p = corners.clone();
        fit.mapPoints(p);
        Path path = new Path();
        path.moveTo(p[0], p[1]);
        for (int i = 1; i < 4; i++) path.lineTo(p[2 * i], p[2 * i + 1]);
        path.close();
        c.drawPath(path, line);
        for (int i = 0; i < 4; i++) {
            c.drawCircle(p[2 * i], p[2 * i + 1], (i == active ? 14 : 10) * dp, i == active ? line : knob);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (bitmap == null) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                float[] p = corners.clone();
                fit.mapPoints(p);
                double best = Double.MAX_VALUE;
                for (int i = 0; i < 4; i++) {
                    double d = Math.hypot(p[2 * i] - e.getX(), p[2 * i + 1] - e.getY());
                    if (d < best) {
                        best = d;
                        active = i;
                    }
                }
                break;
            case MotionEvent.ACTION_MOVE:
                if (active >= 0) {
                    int i = 2 * active;
                    corners[i] = Math.max(0, Math.min(bitmap.getWidth(), corners[i] + (e.getX() - lastX) / scale));
                    corners[i + 1] = Math.max(0, Math.min(bitmap.getHeight(), corners[i + 1] + (e.getY() - lastY) / scale));
                    if (rectangle) {
                        corners[2 * (3 - active)] = corners[i];        // góc cùng cạnh dọc
                        corners[2 * (active ^ 1) + 1] = corners[i + 1]; // góc cùng cạnh ngang
                    }
                }
                break;
            default:
                active = -1;
                break;
        }
        lastX = e.getX();
        lastY = e.getY();
        invalidate();
        return true;
    }
}
