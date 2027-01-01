package cc.jaxy.oos.systemui.cover;

import java.util.Objects;

final class CoverFrame {
    final CoverState.Page page;
    final String primary;
    final String secondary;
    final String callTitle;
    final String notifications;
    final int batteryLevel;
    final boolean charging;

    CoverFrame(CoverState.Page page, String primary, String secondary, String callTitle, String notifications,
            int batteryLevel, boolean charging) {
        this.page = page;
        this.primary = primary;
        this.secondary = secondary;
        this.callTitle = callTitle;
        this.notifications = notifications;
        this.batteryLevel = batteryLevel;
        this.charging = charging;
    }

    @Override public boolean equals(Object other) {
        if (!(other instanceof CoverFrame)) return false;
        CoverFrame frame = (CoverFrame) other;
        return page == frame.page && batteryLevel == frame.batteryLevel && charging == frame.charging
                && primary.equals(frame.primary) && secondary.equals(frame.secondary) && callTitle.equals(frame.callTitle)
                && notifications.equals(frame.notifications);
    }

    @Override public int hashCode() {
        return Objects.hash(page, primary, secondary, callTitle, notifications, batteryLevel, charging);
    }
}
