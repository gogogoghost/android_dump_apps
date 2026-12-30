package cc.jaxy.oos.systemui;

import android.app.IActivityManager;
import android.graphics.Rect;
import android.os.IBinder;
import android.os.RemoteException;
import com.android.internal.policy.IKeyguardStateCallback;
import com.android.internal.statusbar.IStatusBarService;
import com.android.internal.statusbar.StatusBarIcon;
import java.util.ArrayList;

final class PlatformCompat {
    static void registerStatusBar(IStatusBarService service, Shell shell) throws RemoteException {
        int[] switches = new int[9];
        service.registerStatusBar(new StatusCallbacks(shell), new ArrayList<String>(),
                new ArrayList<StatusBarIcon>(), switches, new ArrayList<IBinder>(), new Rect(), new Rect());
        shell.disable(switches[0], switches[6]);
    }

    static void setLockScreenShown(IActivityManager am, boolean showing) throws RemoteException {
        am.setLockScreenShown(showing, -1);
    }

    static void keyguardGoingAway(IActivityManager am, int flags) throws RemoteException {
        am.keyguardGoingAway(flags);
    }

    static void onShowingStateChanged(IKeyguardStateCallback observer, boolean showing, int user)
            throws RemoteException {
        observer.onShowingStateChanged(showing);
    }
    static void onNotificationClick(IStatusBarService service, String key) throws RemoteException {
        service.onNotificationClick(key);
    }
}
