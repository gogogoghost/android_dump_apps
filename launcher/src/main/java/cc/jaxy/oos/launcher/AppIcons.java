package cc.jaxy.oos.launcher;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;

final class AppIcons {
    private AppIcons() { }

    static Drawable renderAppIcon(Context context, ResolveInfo app, int sizeDp, float cornerDp) {
        PackageManager pm = context.getPackageManager();
        Drawable raw = app.loadIcon(pm);
        if (raw == null) return null;

        float density = context.getResources().getDisplayMetrics().density;
        int outSize = Math.max(16, Math.round(sizeDp * density));
        float outRadius = cornerDp * density;

        // Render at 2x supersampled resolution so edges & thin lines stay crisp on 120dpi displays.
        int hiSize = outSize * 2;
        Bitmap rawBitmap = Bitmap.createBitmap(hiSize, hiSize, Bitmap.Config.ARGB_8888);
        Canvas rawCanvas = new Canvas(rawBitmap);

        if (raw instanceof AdaptiveIconDrawable) {
            AdaptiveIconDrawable adaptive = (AdaptiveIconDrawable) raw;
            // Standard adaptive icon canvas is 108dp with 72dp viewport -> 18dp inset on each side (25% of viewport).
            int inset = hiSize / 4;
            Drawable bg = adaptive.getBackground();
            if (bg != null) {
                bg.setBounds(-inset, -inset, hiSize + inset, hiSize + inset);
                bg.draw(rawCanvas);
            }
            Drawable fg = adaptive.getForeground();
            if (fg != null) {
                fg.setBounds(-inset, -inset, hiSize + inset, hiSize + inset);
                fg.draw(rawCanvas);
            }
        } else {
            raw.setBounds(0, 0, hiSize, hiSize);
            raw.draw(rawCanvas);
        }

        // Downsample with bilinear filtering + smooth anti-aliased rounded-square mask.
        Bitmap scaled = Bitmap.createScaledBitmap(rawBitmap, outSize, outSize, true);
        if (scaled != rawBitmap) rawBitmap.recycle();

        Bitmap masked = Bitmap.createBitmap(outSize, outSize, Bitmap.Config.ARGB_8888);
        Canvas outCanvas = new Canvas(masked);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        paint.setShader(new BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        outCanvas.drawRoundRect(new RectF(0, 0, outSize, outSize), outRadius, outRadius, paint);
        scaled.recycle();

        return new BitmapDrawable(context.getResources(), masked);
    }
}
