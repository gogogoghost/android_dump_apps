package cc.jaxy.oos.calendar;

import android.Manifest;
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
        boolean writable = allowed(Manifest.permission.WRITE_CALENDAR);
        actions(R.string.delete, writable ? this::confirmDelete : null,
                cc.jaxy.oos.common.R.string.keypad_back, this::onBackPressed);
    }

    private void confirmDelete() {
        options(R.string.confirm_delete, new int[]{cc.jaxy.oos.common.R.string.keypad_cancel, R.string.delete},
                () -> { }, this::delete);
    }

    private void delete() {
        if (deleting) return;
        deleting = true;
        work(() -> getContentResolver().delete(getIntent().getData(), null, null), count -> finish(), () -> {
            deleting = false;
            notice(cc.jaxy.oos.common.R.string.keypad_error);
        });
    }
}
