package cc.jaxy.oos.messages;

import android.content.Context;
import android.content.SharedPreferences;
import android.telephony.SubscriptionManager;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

final class MessageDrafts {
    static final String GENERAL = "draft";
    static final String EXTRA_KEY = "draft_key";

    static final class Draft {
        final String key;
        final String address;
        final String text;
        final int subscription;
        final long updated;

        Draft(String key, SharedPreferences prefs) {
            this.key = key;
            address = prefs.getString(addressKey(key), key.startsWith("reply:") ? key.substring(6) : "");
            text = prefs.getString(key, "");
            subscription = prefs.getInt("sim/" + key, SubscriptionManager.INVALID_SUBSCRIPTION_ID);
            updated = prefs.getLong("updated/" + key, 0);
        }
    }

    private MessageDrafts() { }

    static Draft read(Context context, String key) { return new Draft(key, prefs(context)); }

    static String fromText(Context context, String text) {
        String key = "share:" + UUID.randomUUID();
        save(context, key, "", text, SubscriptionManager.INVALID_SUBSCRIPTION_ID);
        return key;
    }

    static List<Draft> list(Context context) {
        SharedPreferences prefs = prefs(context);
        Set<String> keys = new LinkedHashSet<>();
        keys.add(GENERAL);
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith("reply:") || key.startsWith("share:")) keys.add(key);
        }
        List<Draft> drafts = new ArrayList<>();
        for (String key : keys) {
            Draft draft = new Draft(key, prefs);
            if (!draft.address.isEmpty() || !draft.text.isEmpty()) drafts.add(draft);
        }
        drafts.sort(Comparator.comparingLong((Draft draft) -> draft.updated).reversed()
                .thenComparing(draft -> draft.key));
        return drafts;
    }

    static void save(Context context, String key, String address, String text, int subscription) {
        if (text.isEmpty() && (address.isEmpty() || key.equals("reply:" + address))) {
            remove(context, key);
            return;
        }
        prefs(context).edit().putString(key, text).putString(addressKey(key), address)
                .putInt("sim/" + key, subscription).putLong("updated/" + key, System.currentTimeMillis()).apply();
    }

    static void remove(Context context, String key) {
        prefs(context).edit().remove(key).remove(addressKey(key)).remove("sim/" + key)
                .remove("updated/" + key).apply();
    }

    private static String addressKey(String key) { return GENERAL.equals(key) ? "address" : "address/" + key; }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("ComposeActivity", Context.MODE_PRIVATE);
    }
}
