package cc.jaxy.oos.systemui.cover;

import static cc.jaxy.oos.systemui.cover.CoverState.Page.*;

/** Host-side regression tests, run with scripts/test-cover.sh. */
public final class CoverStateTest {
    private static void expect(CoverState state, long now, CoverState.Page page) {
        if (state.page(now) != page) throw new AssertionError(now + " expected " + page + " got " + state.page(now));
    }

    public static void main(String[] args) {
        CoverState state = new CoverState();
        state.wake(10);
        state.setRinging(true, 11);
        expect(state, 12, OFF);
        state.setLidClosed(true, 13);
        expect(state, 14, INCOMING_CALL);
        state.setLidClosed(false, 15);
        expect(state, 16, OFF);
        state.setRinging(false, 17);
        expect(state, 18, OFF);
        state.setLidClosed(true, 100);
        state.setLidClosed(true, 500);
        expect(state, 7099, GLANCE);
        expect(state, 7100, OFF);
        state.setNotificationCount(1, 7101);
        state.setNotificationCount(2, 7102);
        if (state.visibleNotificationCount() != 0) throw new AssertionError("private count leaked");
        expect(state, 7102, OFF);
        state.setNotificationsVisible(true);
        state.setNotificationCount(3, 7200);
        expect(state, 7200, GLANCE);
        if (state.visibleNotificationCount() != 3) throw new AssertionError("wrong count");
        state.wake(14000);
        expect(state, 20999, GLANCE);
        expect(state, 21000, OFF);
        state.setRinging(true, 22000);
        state.setRinging(true, 23000);
        expect(state, 76999, INCOMING_CALL);
        expect(state, 77000, OFF);
        state.setRinging(false, 78000);
        expect(state, 78000, GLANCE);
        for (int i = 0; i < 50; ++i) {
            long now = 80000 + 50 * i;
            state.setLidClosed(false, now);
            state.wake(now + 1);
            expect(state, now + 2, OFF);
            state.setLidClosed(true, now + 25);
            expect(state, now + 26, GLANCE);
        }
        state.showVolume(90000);
        expect(state, 91999, VOLUME);
        if (state.nextExpiry(VOLUME) != 92000) throw new AssertionError("volume timeout");
        expect(state, 92000, GLANCE);
        expect(state, 97000, OFF);
        state.showVolume(98000);
        state.setRinging(true, 98100);
        state.showVolume(98200);
        expect(state, 98300, INCOMING_CALL);
        state.setRinging(false, 98400);
        expect(state, 98400, GLANCE);
        state.showVolume(98500);
        state.setLidClosed(false, 98600);
        state.showVolume(98700);
        expect(state, 98800, OFF);
        state.setLidClosed(true, 98900);
        expect(state, 98900, GLANCE);
        System.out.println("Cover state checks passed");
    }
}
