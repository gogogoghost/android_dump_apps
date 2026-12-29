package org.argon.keypad.calendar;

import android.Manifest;
import android.os.Bundle;
import org.argon.keypad.calendar.databinding.EventDetailsBinding;
import org.argon.keypad.common.KeyActivity;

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
        boolean writable = allowed(Manifest.permission.WRITE_CALENDAR);
        actions(R.string.delete, writable ? this::confirmDelete : null,
                org.argon.keypad.common.R.string.keypad_back, this::onBackPressed);
    }

    private void confirmDelete() {
        options(R.string.confirm_delete, new int[]{org.argon.keypad.common.R.string.keypad_cancel, R.string.delete},
                () -> { }, this::delete);
    }

    private void delete() {
        if (deleting) return;
        deleting = true;
        work(() -> getContentResolver().delete(getIntent().getData(), null, null), count -> finish(), () -> {
            deleting = false;
            notice(org.argon.keypad.common.R.string.keypad_error);
        });
    }
}
