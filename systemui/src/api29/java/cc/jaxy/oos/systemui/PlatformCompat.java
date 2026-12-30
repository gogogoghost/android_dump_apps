package cc.jaxy.oos.systemui;

import android.app.IActivityManager;
import android.app.IActivityTaskManager;
import android.os.RemoteException;
import android.os.ServiceManager;
import com.android.internal.policy.IKeyguardStateCallback;
import com.android.internal.statusbar.IStatusBarService;
import com.android.internal.statusbar.NotificationVisibility;
import com.android.internal.statusbar.RegisterStatusBarResult;

final class PlatformCompat {
    private static IActivityTaskManager taskManager() {
        return IActivityTaskManager.Stub.asInterface(ServiceManager.getService("activity_task"));
    }

    static void registerStatusBar(IStatusBarService service, Shell shell) throws RemoteException {
        RegisterStatusBarResult result = service.registerStatusBar(new StatusCallbacks(shell));
        if (result != null) {
            shell.disable(result.mDisabledFlags1, result.mDisabledFlags2);
        }
    }

    static void setLockScreenShown(IActivityManager am, boolean showing) throws RemoteException {
        IActivityTaskManager atm = taskManager();
        if (atm != null) atm.setLockScreenShown(showing, false);
    }

    static void keyguardGoingAway(IActivityManager am, int flags) throws RemoteException {
        IActivityTaskManager atm = taskManager();
        if (atm != null) atm.keyguardGoingAway(flags);
    }

    static void onShowingStateChanged(IKeyguardStateCallback observer, boolean showing, int user)
            throws RemoteException {
        observer.onShowingStateChanged(showing, user);
    }
    static void onNotificationClick(IStatusBarService service, String key) throws RemoteException {
        service.onNotificationClick(key, NotificationVisibility.obtain(key, 0, 1, true));
    }
}
