package vn.inhaimat;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

/** Khung mép giấy vẽ đè lên hình camera đang phủ kín màn hình. */
public class OutlineView extends View {
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float[] corners;
    private int w = 1, h = 1;

    public OutlineView(Context c, AttributeSet a) {
        super(c, a);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setStrokeWidth(3.5f * getResources().getDisplayMetrics().density);
        line.setColor(0xFF4FE3C4);
        fill.setColor(0x334FE3C4);
    }

    /** 4 góc tính theo tỉ lệ trong ảnh cỡ w x h; null là chưa thấy tờ giấy. */
    void show(float[] q, int w, int h) {
        corners = q;
        this.w = w;
        this.h = h;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (corners == null) return;
        float s = Math.max((float) getWidth() / w, (float) getHeight() / h); // hình camera được phóng cho kín
        float dx = (getWidth() - w * s) / 2, dy = (getHeight() - h * s) / 2;
        Path p = new Path();
        for (int i = 0; i < 4; i++) {
            float x = dx + corners[2 * i] * w * s, y = dy + corners[2 * i + 1] * h * s;
            if (i == 0) p.moveTo(x, y);
            else p.lineTo(x, y);
        }
        p.close();
        c.drawPath(p, fill);
        c.drawPath(p, line);
    }
}
