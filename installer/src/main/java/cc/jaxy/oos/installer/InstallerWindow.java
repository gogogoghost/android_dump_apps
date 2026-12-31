package cc.jaxy.oos.installer;

import android.app.Activity;
import android.util.Log;
import android.view.Window;
import android.view.WindowManager;

final class InstallerWindow {
    private InstallerWindow() { }

    static void hideOverlays(Activity activity) {
        try {
            int flag = WindowManager.LayoutParams.class
                    .getField("PRIVATE_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS").getInt(null);
            Window.class.getMethod("addPrivateFlags", int.class).invoke(activity.getWindow(), flag);
        } catch (ReflectiveOperationException | SecurityException e) {
            Log.w("KeypadInstaller", "Could not hide overlays on confirmation screen", e);
        }
    }
}
