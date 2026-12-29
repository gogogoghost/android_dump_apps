package cc.jaxy.oos.browser;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/** High-contrast dark solid button cursor for D-pad browsing on light and dark webpages. */
public final class CursorOverlayView extends View {
    private final Paint outerHalo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bodyFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint accentRing = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint centerDot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float cx = -1f;
    private float cy = -1f;
    private boolean pressing;

    public CursorOverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setFocusable(false);
        setClickable(false);

        outerHalo.setStyle(Paint.Style.STROKE);
        outerHalo.setStrokeWidth(dp(2.0f));
        outerHalo.setColor(0xEEFFFFFF);

        bodyFill.setStyle(Paint.Style.FILL);
        bodyFill.setColor(0xEB11151E);

        accentRing.setStyle(Paint.Style.STROKE);
        accentRing.setStrokeWidth(dp(1.5f));
        accentRing.setColor(0xFFFF7A00);

        centerDot.setStyle(Paint.Style.FILL);
        centerDot.setColor(0xFFFF7A00);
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
        float pad = dp(9f);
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
            cx = Math.max(dp(9f), Math.min(w - dp(9f), cx));
            cy = Math.max(dp(9f), Math.min(h - dp(9f), cy));
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (cx < 0 || cy < 0) return;
        float r = dp(pressing ? 7.0f : 8.5f);
        bodyFill.setColor(pressing ? 0xE6FF7A00 : 0xEB11151E);
        centerDot.setColor(pressing ? 0xFF11151E : 0xFFFF7A00);

        // Dark solid button + white outer halo (visible on dark backgrounds) + orange rim & pinpoint dot
        canvas.drawCircle(cx, cy, r + dp(1.1f), outerHalo);
        canvas.drawCircle(cx, cy, r, bodyFill);
        canvas.drawCircle(cx, cy, r - dp(0.6f), accentRing);
        canvas.drawCircle(cx, cy, dp(2.0f), centerDot);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}
