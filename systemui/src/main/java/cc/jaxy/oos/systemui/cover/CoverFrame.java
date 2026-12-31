package cc.jaxy.oos.systemui.cover;

import java.util.Objects;

final class CoverFrame {
    final CoverState.Page page;
    final String time;
    final String date;
    final String callTitle;
    final String notifications;
    final int batteryLevel;
    final boolean charging;

    CoverFrame(CoverState.Page page, String time, String date, String callTitle, String notifications,
            int batteryLevel, boolean charging) {
        this.page = page;
        this.time = time;
        this.date = date;
        this.callTitle = callTitle;
        this.notifications = notifications;
        this.batteryLevel = batteryLevel;
        this.charging = charging;
    }

    @Override public boolean equals(Object other) {
        if (!(other instanceof CoverFrame)) return false;
        CoverFrame frame = (CoverFrame) other;
        return page == frame.page && batteryLevel == frame.batteryLevel && charging == frame.charging
                && time.equals(frame.time) && date.equals(frame.date) && callTitle.equals(frame.callTitle)
                && notifications.equals(frame.notifications);
    }

    @Override public int hashCode() {
        return Objects.hash(page, time, date, callTitle, notifications, batteryLevel, charging);
    }
}
