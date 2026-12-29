package org.argon.keypad.systemui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

public final class StatusGlyph extends View {
    private static final int WHITE = 0xFFF7F7F7;
    private static final int MUTED = 0xFF646C7A;
    private static final int CHARGING = 0xFF22C55E;
    private static final int LOW_BATTERY = 0xFFDC5A45;
    private static final int STRIP = 0xFF0D1016;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path bolt = new Path();
    private boolean battery;
    private boolean charging;
    private int level = -1;

    public StatusGlyph(Context context, AttributeSet attributes) {
        super(context, attributes);
        paint.setStrokeCap(Paint.Cap.ROUND);
        bolt.moveTo(11.7f, 2.9f);
        bolt.lineTo(8.2f, 9.6f);
        bolt.lineTo(11.0f, 9.6f);
        bolt.lineTo(10.4f, 14.4f);
        bolt.lineTo(14.7f, 7.6f);
        bolt.lineTo(11.8f, 7.6f);
        bolt.close();
    }

    void showWifi(int signal) {
        if (!battery && level == signal) return;
        battery = false;
        level = signal;
        invalidate();
    }

    void showBattery(int percentage, boolean isCharging) {
        if (battery && level == percentage && charging == isCharging) return;
        battery = true;
        level = percentage;
        charging = isCharging;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (level < 0) return;
        canvas.save();
        canvas.scale(getWidth() / (battery ? 24f : 20f), getHeight() / 18f);
        if (battery) drawBattery(canvas);
        else drawWifi(canvas);
        canvas.restore();
    }

    private void drawWifi(Canvas canvas) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.8f);
        for (int band = 1; band <= 3; band++) {
            float radius = 4f * band;
            paint.setColor(level > band ? WHITE : MUTED);
            canvas.drawArc(10f - radius, 14.6f - radius, 10f + radius, 14.6f + radius,
                    227f, 86f, false, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(WHITE);
        canvas.drawCircle(10f, 14.6f, 1.45f, paint);
    }

    private void drawBattery(Canvas canvas) {
        paint.setColor(WHITE);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.5f);
        canvas.drawRoundRect(1.1f, 3.7f, 21f, 14.3f, 2f, 2f, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawRoundRect(22f, 6.7f, 23.6f, 11.3f, 0.7f, 0.7f, paint);
        paint.setColor(charging ? CHARGING : level <= 15 ? LOW_BATTERY : WHITE);
        if (level > 0) canvas.drawRoundRect(3.3f, 5.9f, 3.3f + 15.5f * level / 100f, 12.1f, 0.7f, 0.7f, paint);
        if (charging) {
            paint.setColor(STRIP);
            paint.setStyle(Paint.Style.FILL_AND_STROKE);
            paint.setStrokeWidth(1.5f);
            canvas.drawPath(bolt, paint);
            paint.setColor(WHITE);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawPath(bolt, paint);
        }
    }
}
