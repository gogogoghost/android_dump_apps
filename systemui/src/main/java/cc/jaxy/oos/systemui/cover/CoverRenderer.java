package cc.jaxy.oos.systemui.cover;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import java.nio.ByteBuffer;

/** Draws a compact secondary-display card to a reusable RGB565 buffer. */
final class CoverRenderer {
    private static final int BACKGROUND = 0xff0d1016;
    private static final int ON_ACCENT = 0xff171008;
    private static final int ACCENT = 0xffff7a00;
    private static final int FOREGROUND = 0xfff3f6fc;
    private static final int SECONDARY = 0xffbdc6d5;
    private static final int RULE = 0xff303743;

    private final Bitmap bitmap;
    private final Canvas canvas;
    private final ByteBuffer pixels;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path glyph = new Path();
    private final Typeface regular = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    CoverRenderer(int width, int height) {
        bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565);
        canvas = new Canvas(bitmap);
        pixels = ByteBuffer.allocate(bitmap.getRowBytes() * height);
    }

    byte[] render(CoverFrame frame) {
        canvas.drawColor(BACKGROUND);
        float scale = Math.min(bitmap.getWidth() / 128f, bitmap.getHeight() / 160f);
        canvas.save();
        canvas.translate((bitmap.getWidth() - 128 * scale) / 2f, (bitmap.getHeight() - 160 * scale) / 2f);
        canvas.scale(scale, scale);
        drawStatus(frame);
        if (frame.page == CoverState.Page.INCOMING_CALL) drawIncoming(frame);
        else if (frame.page == CoverState.Page.VOLUME) {
            centered(frame.secondary, 69, 17, FOREGROUND, medium);
            centered(frame.primary, 109, 28, ACCENT, medium);
        } else drawGlance(frame);
        canvas.restore();
        pixels.clear();
        bitmap.copyPixelsToBuffer(pixels);
        return pixels.array();
    }

    void close() { bitmap.recycle(); }

    private void drawStatus(CoverFrame frame) {
        if (frame.batteryLevel < 0) return;
        fill(RULE);
        canvas.drawRect(10, 28, 118, 29, paint);
        paint.setColor(SECONDARY);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.2f);
        canvas.drawRoundRect(99, 10, 115, 20, 1, 1, paint);
        fill(SECONDARY);
        canvas.drawRect(116, 13, 118, 17, paint);
        fill(frame.batteryLevel <= 15 ? ACCENT : FOREGROUND);
        canvas.drawRect(101, 12, 101 + 12 * frame.batteryLevel / 100f, 18, paint);
        if (frame.charging) {
            fill(ACCENT);
            glyph.reset();
            glyph.moveTo(94, 9);
            glyph.lineTo(88, 16);
            glyph.lineTo(92, 16);
            glyph.lineTo(90, 22);
            glyph.lineTo(96, 14);
            glyph.lineTo(92, 14);
            glyph.close();
            canvas.drawPath(glyph, paint);
        }
    }

    private void drawGlance(CoverFrame frame) {
        centered(frame.primary, 82, 37, FOREGROUND, medium);
        centered(frame.secondary, 104, 13, SECONDARY, regular);
        if (frame.notifications.isEmpty()) return;
        text.setTypeface(medium);
        text.setTextSize(13);
        float pillWidth = 43 + text.measureText(frame.notifications);
        float left = (128 - pillWidth) / 2;
        fill(ACCENT);
        canvas.drawRoundRect(left, 120, left + pillWidth, 145, 12.5f, 12.5f, paint);
        paint.setColor(ON_ACCENT);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.3f);
        canvas.drawRoundRect(left + 10, 128, left + 24, 137, 1, 1, paint);
        canvas.drawLine(left + 10, 128.5f, left + 17, 133, paint);
        canvas.drawLine(left + 17, 133, left + 24, 128.5f, paint);
        text.setColor(ON_ACCENT);
        text.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(frame.notifications, left + 30, 137, text);
    }

    private void drawIncoming(CoverFrame frame) {
        fill(ACCENT);
        canvas.drawCircle(64, 62, 21, paint);
        fill(ON_ACCENT);
        glyph.reset();
        glyph.moveTo(57, 51);
        glyph.cubicTo(53, 52, 52, 55, 54, 60);
        glyph.cubicTo(57, 67, 64, 73, 71, 73);
        glyph.cubicTo(74, 73, 76, 70, 76, 68);
        glyph.lineTo(70, 64);
        glyph.lineTo(67, 67);
        glyph.cubicTo(63, 65, 60, 62, 59, 59);
        glyph.lineTo(62, 56);
        glyph.close();
        canvas.drawPath(glyph, paint);
        centered(frame.callTitle, 107, 19, FOREGROUND, medium);
        centered(frame.primary, 133, 16, SECONDARY, regular);
    }

    private void centered(String value, float baseline, float size, int color, Typeface type) {
        float maxWidth = 108;
        text.setTypeface(type);
        text.setTextSize(size);
        float width = text.measureText(value);
        if (width > maxWidth) text.setTextSize(Math.max(11, size * maxWidth / width));
        CharSequence fitted = TextUtils.ellipsize(value, text, maxWidth, TextUtils.TruncateAt.END);
        text.setTextAlign(Paint.Align.CENTER);
        text.setColor(color);
        canvas.drawText(fitted, 0, fitted.length(), 64, baseline, text);
    }

    private void fill(int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
    }
}
