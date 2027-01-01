package cc.jaxy.oos.systemui.cover;

final class CoverState {
    enum Page { OFF, GLANCE, VOLUME, INCOMING_CALL }

    private static final long GLANCE_MILLIS = 7_000;
    private static final long RING_MILLIS = 55_000;

    private boolean lidClosed;
    private boolean ringing;
    private boolean countKnown;
    private boolean notificationsVisible;
    private long glanceUntil;
    private long ringUntil;
    private long volumeUntil;
    private int notificationCount;

    void setLidClosed(boolean closed, long now) {
        if (lidClosed == closed) return;
        lidClosed = closed;
        if (closed) wake(now);
        else {
            glanceUntil = 0;
            volumeUntil = 0;
        }
    }

    void wake(long now) {
        if (lidClosed) glanceUntil = now + GLANCE_MILLIS;
    }

    boolean isClosed() {
        return lidClosed;
    }

    void showVolume(long now) {
        if (!lidClosed || ringing) return;
        wake(now);
        volumeUntil = now + 2_000;
    }

    void setRinging(boolean active, long now) {
        if (ringing == active) return;
        ringing = active;
        volumeUntil = 0;
        ringUntil = active ? now + RING_MILLIS : 0;
        if (!active) wake(now);
    }

    void setNotificationsVisible(boolean visible) {
        notificationsVisible = visible;
    }

    void setNotificationCount(int count, long now) {
        count = Math.max(0, count);
        if (countKnown && notificationsVisible && count > notificationCount) wake(now);
        notificationCount = count;
        countKnown = true;
    }

    int visibleNotificationCount() {
        return notificationsVisible ? notificationCount : 0;
    }

    Page page(long now) {
        if (!lidClosed) return Page.OFF;
        if (ringing && now < ringUntil) return Page.INCOMING_CALL;
        if (now < volumeUntil) return Page.VOLUME;
        return now < glanceUntil ? Page.GLANCE : Page.OFF;
    }

    long nextExpiry(Page page) {
        if (page == Page.VOLUME) return volumeUntil;
        return page == Page.INCOMING_CALL ? ringUntil : glanceUntil;
    }
}
