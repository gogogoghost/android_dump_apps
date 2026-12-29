package cc.jaxy.oos.browser;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

/** High-contrast dark solid arrow cursor for D-pad browsing on both light and dark webpages. */
public final class CursorOverlayView extends View {
    private final Paint outerHalo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint innerRim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrow = new Path();
    private float cx = -1f;
    private float cy = -1f;
    private boolean pressing;

    public CursorOverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setFocusable(false);
        setClickable(false);

        outerHalo.setStyle(Paint.Style.STROKE);
        outerHalo.setStrokeJoin(Paint.Join.ROUND);
        outerHalo.setStrokeWidth(dp(3.0f));
        outerHalo.setColor(0xF2FFFFFF);

        fill.setStyle(Paint.Style.FILL);
        fill.setColor(0xFF11151E);

        innerRim.setStyle(Paint.Style.STROKE);
        innerRim.setStrokeJoin(Paint.Join.ROUND);
        innerRim.setStrokeWidth(dp(1.2f));
        innerRim.setColor(0xFFFF7A00);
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
        float pad = dp(6f);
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
            cx = Math.max(dp(6f), Math.min(w - dp(6f), cx));
            cy = Math.max(dp(6f), Math.min(h - dp(6f), cy));
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (cx < 0 || cy < 0) return;
        float s = dp(1f);
        fill.setColor(pressing ? 0xFFFF7A00 : 0xFF11151E);

        arrow.reset();
        arrow.moveTo(cx, cy);
        arrow.lineTo(cx, cy + 17.5f * s);
        arrow.lineTo(cx + 4.8f * s, cy + 13.4f * s);
        arrow.lineTo(cx + 8.4f * s, cy + 20.0f * s);
        arrow.lineTo(cx + 11.4f * s, cy + 18.4f * s);
        arrow.lineTo(cx + 7.8f * s, cy + 11.8f * s);
        arrow.lineTo(cx + 13.6f * s, cy + 11.8f * s);
        arrow.close();

        // White outer halo (visible on dark headers) + dark solid arrow fill (visible on white pages) + orange rim
        canvas.drawPath(arrow, outerHalo);
        canvas.drawPath(arrow, fill);
        canvas.drawPath(arrow, innerRim);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}
