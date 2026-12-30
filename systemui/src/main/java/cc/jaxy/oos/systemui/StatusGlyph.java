package cc.jaxy.oos.systemui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

public final class StatusGlyph extends View {
    private static final int MODE_WIFI = 0;
    private static final int MODE_BATTERY = 1;
    private static final int MODE_CELL = 2;
    private static final int MODE_AIRPLANE = 3;

    private static final int WHITE = 0xFFF7F7F7;
    private static final int MUTED = 0xFF5A6270;
    private static final int CHARGING = 0xFF22C55E;
    private static final int LOW_BATTERY = 0xFFDC5A45;
    private static final int ACCENT = 0xFFFF8A1F;
    private static final int STRIP = 0xFF0D1016;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path bolt = new Path();
    private final Path plane = new Path();
    private int mode = MODE_WIFI;
    private boolean flag; // charging for battery, inService for cell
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

        // Compact silhouette airplane on 20x18 canvas
        plane.moveTo(10f, 2.2f);
        plane.lineTo(11.3f, 2.2f);
        plane.lineTo(11.3f, 7.2f);
        plane.lineTo(17.5f, 10.6f);
        plane.lineTo(17.5f, 12.1f);
        plane.lineTo(11.3f, 10.3f);
        plane.lineTo(11.3f, 14.2f);
        plane.lineTo(13.8f, 15.6f);
        plane.lineTo(13.8f, 16.8f);
        plane.lineTo(10f, 15.8f);
        plane.lineTo(6.2f, 16.8f);
        plane.lineTo(6.2f, 15.6f);
        plane.lineTo(8.7f, 14.2f);
        plane.lineTo(8.7f, 10.3f);
        plane.lineTo(2.5f, 12.1f);
        plane.lineTo(2.5f, 10.6f);
        plane.lineTo(8.7f, 7.2f);
        plane.lineTo(8.7f, 2.2f);
        plane.close();
    }

    void showWifi(int signal) {
        if (mode == MODE_WIFI && level == signal) return;
        mode = MODE_WIFI;
        level = signal;
        flag = false;
        invalidate();
    }

    void showBattery(int percentage, boolean isCharging) {
        if (mode == MODE_BATTERY && level == percentage && flag == isCharging) return;
        mode = MODE_BATTERY;
        level = percentage;
        flag = isCharging;
        invalidate();
    }

    void showCell(int bars, boolean inService) {
        int clamped = Math.max(0, Math.min(4, bars));
        if (mode == MODE_CELL && level == clamped && flag == inService) return;
        mode = MODE_CELL;
        level = clamped;
        flag = inService;
        invalidate();
    }

    void showAirplane() {
        if (mode == MODE_AIRPLANE && level == 1) return;
        mode = MODE_AIRPLANE;
        level = 1;
        flag = false;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (level < 0) return;
        canvas.save();
        canvas.scale(getWidth() / (mode == MODE_BATTERY ? 24f : 20f), getHeight() / 18f);
        switch (mode) {
            case MODE_BATTERY:
                drawBattery(canvas);
                break;
            case MODE_CELL:
                drawCell(canvas);
                break;
            case MODE_AIRPLANE:
                drawAirplane(canvas);
                break;
            default:
                drawWifi(canvas);
                break;
        }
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

    private void drawCell(Canvas canvas) {
        paint.setStyle(Paint.Style.FILL);
        float bottom = 15.5f;
        float barW = 2.8f;
        float gap = 1.6f;
        float startX = 2.0f;
        float[] heights = {4.2f, 7.0f, 9.8f, 12.8f};
        for (int i = 0; i < 4; i++) {
            float x = startX + i * (barW + gap);
            paint.setColor(flag && i < level ? WHITE : MUTED);
            canvas.drawRoundRect(x, bottom - heights[i], x + barW, bottom, 1.0f, 1.0f, paint);
        }
        if (!flag) {
            // Small X indicator when out of service / searching
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.6f);
            paint.setColor(ACCENT);
            canvas.drawLine(2.2f, 3.0f, 6.8f, 7.6f, paint);
            canvas.drawLine(6.8f, 3.0f, 2.2f, 7.6f, paint);
        }
    }

    private void drawAirplane(Canvas canvas) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(WHITE);
        canvas.drawPath(plane, paint);
    }

    private void drawBattery(Canvas canvas) {
        paint.setColor(WHITE);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.5f);
        canvas.drawRoundRect(1.1f, 3.7f, 21f, 14.3f, 2f, 2f, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawRoundRect(22f, 6.7f, 23.6f, 11.3f, 0.7f, 0.7f, paint);
        paint.setColor(flag ? CHARGING : level <= 15 ? LOW_BATTERY : WHITE);
        if (level > 0) canvas.drawRoundRect(3.3f, 5.9f, 3.3f + 15.5f * level / 100f, 12.1f, 0.7f, 0.7f, paint);
        if (flag) {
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
