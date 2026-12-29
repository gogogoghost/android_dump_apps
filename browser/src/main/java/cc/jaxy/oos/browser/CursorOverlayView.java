package cc.jaxy.oos.browser;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

/** Crisp OrangeOS virtual pointer overlay for D-pad browsing on non-touch feature phones. */
public final class CursorOverlayView extends View {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrow = new Path();
    private float cx = -1f;
    private float cy = -1f;
    private boolean pressing;

    public CursorOverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setFocusable(false);
        setClickable(false);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(0xFFFFFFFF);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setStrokeWidth(dp(1.8f));
        stroke.setColor(0xFFFF7A00);
        shadow.setStyle(Paint.Style.FILL);
        shadow.setColor(0x55FF7A00);
    }

    public float cursorX() { return cx < 0 ? getWidth() * 0.5f : cx; }
    public float cursorY() { return cy < 0 ? getHeight() * 0.4f : cy; }

    public void center() {
        if (getWidth() > 0 && getHeight() > 0) {
            cx = getWidth() * 0.5f;
            cy = getHeight() * 0.4f;
            invalidate();
        }
    }

    /** Moves cursor by (dx, dy), returning any clamped overflow so caller can scroll WebView. */
    public float[] move(float dx, float dy) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return new float[]{0f, 0f};
        if (cx < 0 || cy < 0) {
            cx = w * 0.5f;
            cy = h * 0.4f;
        }
        float nx = cx + dx;
        float ny = cy + dy;
        float pad = dp(8f);
        float overX = 0f;
        float overY = 0f;
        if (nx < pad) { overX = nx - pad; nx = pad; }
        else if (nx > w - pad) { overX = nx - (w - pad); nx = w - pad; }
        if (ny < pad) { overY = ny - pad; ny = pad; }
        else if (ny > h - pad) { overY = ny - (h - pad); ny = h - pad; }
        cx = nx;
        cy = ny;
        invalidate();
        return new float[]{overX, overY};
    }

    public void flashPress() {
        pressing = true;
        invalidate();
        postDelayed(() -> {
            pressing = false;
            invalidate();
        }, 160);
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (cx < 0 || cy < 0) {
            cx = w * 0.5f;
            cy = h * 0.4f;
        } else {
            cx = Math.max(dp(8f), Math.min(w - dp(8f), cx));
            cy = Math.max(dp(8f), Math.min(h - dp(8f), cy));
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (cx < 0 || cy < 0) return;
        float s = dp(1f);
        if (pressing) {
            canvas.drawCircle(cx, cy, 10f * s, shadow);
        }
        arrow.reset();
        arrow.moveTo(cx, cy);
        arrow.lineTo(cx, cy + 16f * s);
        arrow.lineTo(cx + 4.5f * s, cy + 12.2f * s);
        arrow.lineTo(cx + 8.0f * s, cy + 18.5f * s);
        arrow.lineTo(cx + 10.6f * s, cy + 17.0f * s);
        arrow.lineTo(cx + 7.2f * s, cy + 10.8f * s);
        arrow.lineTo(cx + 12.5f * s, cy + 10.8f * s);
        arrow.close();
        canvas.drawPath(arrow, fill);
        canvas.drawPath(arrow, stroke);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}
