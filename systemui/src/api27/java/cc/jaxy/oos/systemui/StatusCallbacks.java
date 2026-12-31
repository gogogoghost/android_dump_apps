package cc.jaxy.oos.systemui;

import android.content.ComponentName;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.IBinder;
import android.view.KeyEvent;
import com.android.internal.statusbar.IStatusBar;
import com.android.internal.statusbar.StatusBarIcon;

final class StatusCallbacks extends IStatusBar.Stub {
    private final Shell shell;

    StatusCallbacks(Shell shell) { this.shell = shell; }

    @Override public void animateExpandNotificationsPanel() { shell.post(shell::showEvents); }
    @Override public void animateExpandSettingsPanel(String panel) { shell.post(shell::showQuickControls); }
    @Override public void animateCollapsePanels() { shell.post(shell::closeEvents); }
    @Override public void togglePanel() { shell.post(shell::toggleEvents); }
    @Override public void disable(int state1, int state2) { shell.post(() -> shell.disable(state1, state2)); }
    @Override public void showGlobalActionsMenu() { shell.post(shell::showPowerMenu); }
    @Override public void handleSystemKey(int key) {
        if (key == KeyEvent.KEYCODE_SYSTEM_NAVIGATION_DOWN) animateExpandNotificationsPanel();
        if (key == KeyEvent.KEYCODE_SYSTEM_NAVIGATION_UP) animateCollapsePanels();
    }

    @Override public void setIcon(String slot, StatusBarIcon icon) { }
    @Override public void removeIcon(String slot) { }
    @Override public void setSystemUiVisibility(int vis, int fullscreen, int docked, int mask, Rect a, Rect b) { }
    @Override public void topAppWindowChanged(boolean visible) { }
    @Override public void setImeWindowStatus(IBinder token, int vis, int back, boolean switcher) { }
    @Override public void setWindowState(int window, int state) { }
    @Override public void showRecentApps(boolean altTab, boolean fromHome) { }
    @Override public void hideRecentApps(boolean altTab, boolean fromHome) { }
    @Override public void toggleRecentApps() { }
    @Override public void toggleSplitScreen() { }
    @Override public void preloadRecentApps() { }
    @Override public void cancelPreloadRecentApps() { }
    @Override public void showScreenPinningRequest(int taskId) { }
    @Override public void dismissKeyboardShortcutsMenu() { }
    @Override public void toggleKeyboardShortcutsMenu(int deviceId) { }
    @Override public void appTransitionPending() { }
    @Override public void appTransitionCancelled() { }
    @Override public void appTransitionStarting(long start, long duration) { }
    @Override public void appTransitionFinished() { }
    @Override public void showAssistDisclosure() { }
    @Override public void startAssist(Bundle args) { }
    @Override public void onCameraLaunchGestureDetected(int source) { }
    @Override public void showPictureInPictureMenu() { }
    @Override public void setTopAppHidesStatusBar(boolean hides) { }
    @Override public void addQsTile(ComponentName tile) { }
    @Override public void remQsTile(ComponentName tile) { }
    @Override public void clickQsTile(ComponentName tile) { }
    @Override public void showShutdownUi(boolean reboot, String reason, boolean custom) {
        shell.post(() -> shell.showShutdownProgress(reboot, reason));
    }
}
