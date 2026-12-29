package cc.jaxy.oos.launcher;

import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import cc.jaxy.oos.common.MenuActivity;

public final class ShortcutsActivity extends MenuActivity {
    private static final List<String> SUITE_ORDER = Arrays.asList("phone", "contacts", "messages", "browser",
            "calendar", "clock", "calculator", "files", "camera", "settings");
    private static final int[] SUITE_ICONS = {R.drawable.icon_phone, R.drawable.icon_contacts,
            R.drawable.icon_messages, R.drawable.icon_browser, R.drawable.icon_calendar, R.drawable.icon_clock,
            R.drawable.icon_calculator, R.drawable.icon_files, R.drawable.icon_camera, R.drawable.icon_settings};

    private HomeShortcuts.Slot editingSlot;
    private int mainSelection;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        emptyIcon(cc.jaxy.oos.common.R.drawable.keypad_ic_edit);
        if (state != null) {
            mainSelection = state.getInt("mainSelection", 0);
            int slotOrdinal = state.getInt("editingSlot", -1);
            if (slotOrdinal >= 0 && slotOrdinal < HomeShortcuts.Slot.values().length) {
                editingSlot = HomeShortcuts.Slot.values()[slotOrdinal];
            }
        }
        render();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("mainSelection", editingSlot == null ? selectedPosition() : mainSelection);
        state.putInt("editingSlot", editingSlot == null ? -1 : editingSlot.ordinal());
    }

    @Override public void onBackPressed() {
        if (editingSlot != null) {
            editingSlot = null;
            render();
            selection(mainSelection);
        } else {
            finish();
        }
    }

    private void render() {
        if (editingSlot == null) {
            renderSlots();
        } else {
            renderPicker(editingSlot);
        }
    }

    private void renderSlots() {
        heading(getText(R.string.home_shortcuts));
        menu(cc.jaxy.oos.common.R.string.keypad_options, this::showSlotOptions, this::onBackPressed);
        List<Item> rows = new ArrayList<>();
        for (HomeShortcuts.Slot slot : HomeShortcuts.Slot.values()) {
            String target = HomeShortcuts.get(this, slot);
            rows.add(new Item(iconForSlot(slot), getText(slot.labelRes),
                    HomeShortcuts.labelFor(this, target), () -> openPicker(slot)));
        }
        show(rows, cc.jaxy.oos.common.R.string.keypad_unavailable);
    }

    private void openPicker(HomeShortcuts.Slot slot) {
        mainSelection = selectedPosition();
        editingSlot = slot;
        renderPicker(slot);
    }

    private void renderPicker(HomeShortcuts.Slot slot) {
        heading(getText(slot.labelRes));
        menu(0, null, this::onBackPressed);
        String current = HomeShortcuts.get(this, slot);
        CharSequence activeTag = getText(R.string.shortcut_current);
        List<Item> rows = new ArrayList<>();
        int activeIndex = 0;

        String[] builtInTargets = {
                HomeShortcuts.ACTION_EVENTS,
                HomeShortcuts.ACTION_OPTIONS,
                HomeShortcuts.ACTION_FLASHLIGHT,
                HomeShortcuts.ACTION_SILENT,
                HomeShortcuts.ACTION_LOCK,
                HomeShortcuts.ACTION_NONE
        };
        int[] builtInIcons = {
                cc.jaxy.oos.common.R.drawable.keypad_ic_bell,
                cc.jaxy.oos.common.R.drawable.keypad_ic_apps,
                cc.jaxy.oos.common.R.drawable.keypad_ic_display,
                cc.jaxy.oos.common.R.drawable.keypad_ic_volume,
                cc.jaxy.oos.common.R.drawable.keypad_ic_lock,
                cc.jaxy.oos.common.R.drawable.keypad_ic_info
        };
        for (int i = 0; i < builtInTargets.length; i++) {
            String target = builtInTargets[i];
            if (target.equals(current)) activeIndex = rows.size();
            rows.add(new Item(builtInIcons[i], HomeShortcuts.labelFor(this, target),
                    target.equals(current) ? activeTag : null, () -> pickTarget(slot, target)));
        }

        PackageManager pm = getPackageManager();
        for (ResolveInfo app : HomeShortcuts.queryLaunchableApps(this)) {
            String pkg = app.activityInfo.packageName;
            String target = HomeShortcuts.APP_PREFIX + pkg;
            if (target.equals(current)) activeIndex = rows.size();
            CharSequence label = app.loadLabel(pm);
            CharSequence summary = target.equals(current) ? activeTag : null;
            int suiteIcon = suiteIconFor(pkg);
            if (suiteIcon != 0) {
                rows.add(new Item(suiteIcon, label, summary, () -> pickTarget(slot, target)));
            } else {
                rows.add(new Item(app.loadIcon(pm), label, summary, () -> pickTarget(slot, target)));
            }
        }

        show(rows, cc.jaxy.oos.common.R.string.keypad_unavailable);
        selection(activeIndex);
    }

    private void pickTarget(HomeShortcuts.Slot slot, String target) {
        if (!HomeShortcuts.canChangeSlot(this, slot, target)) {
            notice(R.string.shortcut_keep_options);
            return;
        }
        HomeShortcuts.set(this, slot, target);
        notice(R.string.shortcut_saved);
        editingSlot = null;
        renderSlots();
        selection(mainSelection);
    }

    private void showSlotOptions() {
        CharSequence[] labels = {getText(R.string.shortcuts_reset)};
        options(R.string.options, labels, () -> {
            HomeShortcuts.resetAll(this);
            notice(R.string.shortcuts_reset_done);
            renderSlots();
        });
    }

    private int iconForSlot(HomeShortcuts.Slot slot) {
        switch (slot) {
            case SOFT_LEFT: return R.drawable.ic_softkey_left;
            case SOFT_RIGHT: return R.drawable.ic_softkey_right;
            case DPAD_UP: return R.drawable.arrow_up;
            case DPAD_DOWN: return R.drawable.arrow_down;
            case DPAD_LEFT: return R.drawable.arrow_left;
            case DPAD_RIGHT: return R.drawable.arrow_right;
            default: return cc.jaxy.oos.common.R.drawable.keypad_ic_edit;
        }
    }

    private int suiteIconFor(String pkg) {
        if (!pkg.startsWith(HomeShortcuts.PREFIX)) return 0;
        int idx = SUITE_ORDER.indexOf(pkg.substring(HomeShortcuts.PREFIX.length()));
        return idx >= 0 && idx < SUITE_ICONS.length ? SUITE_ICONS[idx] : 0;
    }
}
