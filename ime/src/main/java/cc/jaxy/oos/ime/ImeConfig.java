package cc.jaxy.oos.ime;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ImeConfig {
    public static final String SECURE_ENABLED_LANGS = "orangeos_ime_langs";
    public static final String SECURE_AUTO_CAP = "orangeos_ime_autocap";
    public static final String SECURE_LEARN = "orangeos_ime_learn";
    public static final String SECURE_VIBRATE = "orangeos_ime_vibrate";
    public static final String ACTION_IME_STATE = "cc.jaxy.oos.action.IME_STATE";
    public static final String DEFAULT_LANGS = "zh,en";

    public static final class Mode {
        public final String id;
        public final String badge;
        public final String label;
        public final boolean predictive;

        Mode(String id, String badge, String label, boolean predictive) {
            this.id = id;
            this.badge = badge;
            this.label = label;
            this.predictive = predictive;
        }
    }

    public static final List<Mode> ALL_LANGUAGES = Arrays.asList(
            new Mode("zh", "拼", "简体中文 (拼音)", true),
            new Mode("en", "EN", "English", true),
            new Mode("fr", "FR", "Français", true),
            new Mode("de", "DE", "Deutsch", true),
            new Mode("es", "ES", "Español", true),
            new Mode("ru", "RU", "Русский", true),
            new Mode("ja", "あ", "日本語 (かな)", true)
    );
    public static final Mode MODE_ABC = new Mode("abc", "Abc", "Abc", false);
    public static final Mode MODE_123 = new Mode("123", "123", "123", false);

    public static List<Mode> enabledModes(Context context) {
        String raw = Settings.Secure.getString(context.getContentResolver(), SECURE_ENABLED_LANGS);
        if (raw == null || raw.trim().isEmpty()) raw = DEFAULT_LANGS;
        List<String> enabledIds = new ArrayList<>();
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) enabledIds.add(trimmed);
        }
        List<Mode> result = new ArrayList<>();
        for (Mode lang : ALL_LANGUAGES) {
            if (enabledIds.contains(lang.id)) result.add(lang);
        }
        if (result.isEmpty()) {
            result.add(ALL_LANGUAGES.get(0));
            result.add(ALL_LANGUAGES.get(1));
        }
        result.add(MODE_ABC);
        result.add(MODE_123);
        return result;
    }

    public static boolean autoCap(Context context) {
        return Settings.Secure.getInt(context.getContentResolver(), SECURE_AUTO_CAP, 1) != 0;
    }

    public static boolean learningEnabled(Context context) {
        return Settings.Secure.getInt(context.getContentResolver(), SECURE_LEARN, 1) != 0;
    }

    public static boolean vibrateEnabled(Context context) {
        return Settings.Secure.getInt(context.getContentResolver(), SECURE_VIBRATE, 0) != 0;
    }

    /** Lightweight LRU user-frequency booster stored in SharedPreferences (max 500 entries). */
    public static final class UserFreqStore {
        private static final String PREFS = "ime_user_freq";
        private static final int MAX_ENTRIES = 500;
        private final SharedPreferences prefs;
        private final LinkedHashMap<String, Integer> map = new LinkedHashMap<>(64, 0.75f, true);

        public UserFreqStore(Context context) {
            Context de = context.createDeviceProtectedStorageContext();
            prefs = de.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
                if (e.getValue() instanceof Integer) {
                    map.put(e.getKey(), (Integer) e.getValue());
                }
            }
        }

        public int boost(String lang, String word) {
            Integer v = map.get(lang + ":" + word);
            return v == null ? 0 : Math.min(20000, v * 4000);
        }

        public void record(String lang, String word) {
            if (word == null || word.isEmpty()) return;
            String key = lang + ":" + word;
            Integer cur = map.get(key);
            int next = cur == null ? 1 : Math.min(100, cur + 1);
            map.put(key, next);
            SharedPreferences.Editor ed = prefs.edit().putInt(key, next);
            while (map.size() > MAX_ENTRIES) {
                String oldest = map.keySet().iterator().next();
                map.remove(oldest);
                ed.remove(oldest);
            }
            ed.apply();
        }
    }
}
