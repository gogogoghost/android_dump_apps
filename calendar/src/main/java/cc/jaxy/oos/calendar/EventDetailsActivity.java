package cc.jaxy.oos.calendar;

import android.Manifest;
import android.content.Intent;
import android.os.Bundle;
import cc.jaxy.oos.calendar.databinding.EventDetailsBinding;
import cc.jaxy.oos.common.KeyActivity;

public final class EventDetailsActivity extends KeyActivity {
    private boolean deleting;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        EventDetailsBinding binding = EventDetailsBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        setContentView(binding.getRoot());
        binding.date.setText(getIntent().getStringExtra("date"));
        binding.title.setText(getIntent().getStringExtra("title"));
        binding.time.setText(getIntent().getStringExtra("time"));
        binding.scroll.requestFocus();
        boolean writable = allowed(Manifest.permission.WRITE_CALENDAR) && getIntent().getBooleanExtra("writable", false);
        actions(cc.jaxy.oos.common.R.string.keypad_options, writable ? this::eventOptions : null,
                cc.jaxy.oos.common.R.string.keypad_back, this::onBackPressed);
    }

    private void eventOptions() {
        options(cc.jaxy.oos.common.R.string.keypad_options, new int[]{R.string.edit, R.string.delete},
                () -> startActivityForResult(new Intent(this, EventActivity.class).setData(getIntent().getData())
                        .putExtra("day", getIntent().getStringExtra("day")), 1), this::confirmDelete);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 1 && resultCode == RESULT_OK) finish();
    }

    private void confirmDelete() {
        options(R.string.confirm_delete, new int[]{cc.jaxy.oos.common.R.string.keypad_cancel, R.string.delete},
                () -> { }, this::delete);
    }

    private void delete() {
        if (deleting) return;
        deleting = true;
        work(() -> {
            if (getContentResolver().delete(getIntent().getData(), null, null) != 1) {
                throw new IllegalStateException("Event delete returned no row");
            }
            return true;
        }, deleted -> finish(), () -> {
            deleting = false;
            notice(cc.jaxy.oos.common.R.string.keypad_error);
        });
    }
}
