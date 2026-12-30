package com.android.systemui.keyguard;

import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.os.IBinder;
import android.os.RemoteException;
import com.android.internal.policy.IKeyguardDismissCallback;
import com.android.internal.policy.IKeyguardDrawnCallback;
import com.android.internal.policy.IKeyguardExitCallback;
import com.android.internal.policy.IKeyguardService;
import com.android.internal.policy.IKeyguardStateCallback;
import cc.jaxy.oos.systemui.Shell;

public final class KeyguardService extends Service {
    private Shell shell;

    @Override public void onCreate() {
        super.onCreate();
        shell = Shell.get(this);
    }

    private final IKeyguardService.Stub binder = new IKeyguardService.Stub() {
        @Override public void setOccluded(boolean occluded, boolean animate) {
            shell.post(() -> shell.keyguard().setOccluded(occluded));
        }
        @Override public void addStateMonitorCallback(IKeyguardStateCallback callback) {
            shell.post(() -> shell.keyguard().addObserver(callback));
        }
        @Override public void verifyUnlock(IKeyguardExitCallback callback) {
            shell.post(() -> {
                try { callback.onKeyguardExitResult(!shell.keyguard().isSecure() || !shell.keyguard().isShowing()); }
                catch (RemoteException ignored) { }
            });
        }
        @Override public void dismiss(IKeyguardDismissCallback callback, CharSequence message) {
            shell.post(() -> shell.keyguard().dismiss(callback));
        }
        @Override public void onDreamingStarted() { }
        @Override public void onDreamingStopped() { }
        @Override public void onStartedGoingToSleep(int reason) { }
        @Override public void onFinishedGoingToSleep(int reason, boolean camera) { shell.post(() -> shell.keyguard().sleep()); }
        @Override public void onStartedWakingUp() { shell.post(() -> shell.keyguard().onWakingUp()); }
        @Override public void onFinishedWakingUp() { }
        @Override public void onScreenTurningOn(IKeyguardDrawnCallback callback) {
            shell.post(() -> {
                shell.keyguard().onWakingUp();
                try { callback.onDrawn(); } catch (RemoteException ignored) { }
            });
        }
        @Override public void onScreenTurnedOn() { }
        @Override public void onScreenTurningOff() { }
        @Override public void onScreenTurnedOff() { }
        @Override public void setKeyguardEnabled(boolean enabled) { shell.post(() -> shell.keyguard().setEnabled(enabled)); }
        @Override public void onSystemReady() { shell.post(() -> shell.keyguard().onSystemReady()); }
        @Override public void doKeyguardTimeout(Bundle options) { shell.post(() -> shell.keyguard().onTimeout()); }
        @Override public void setSwitchingUser(boolean switching) { shell.post(() -> shell.keyguard().setSwitching(switching)); }
        @Override public void setCurrentUser(int user) { shell.post(() -> shell.keyguard().setUser(user)); }
        @Override public void onBootCompleted() { }
        @Override public void startKeyguardExitAnimation(long start, long duration) { }
        @Override public void onShortPowerPressedGoHome() { }
    };

    @Override public IBinder onBind(Intent intent) { return binder; }
}
