package cc.jaxy.oos.ime;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Curated punctuation, symbol, and full-color Emoji grids for 240x320 feature phones. */
final class SymbolEmojiData {
    private static final String PREFS = "ime_recent_emoji";
    private static final String KEY_RECENT = "recent";

    static final String[] SMART_PUNCT_ZH = {"，", "。", "？", "！", "、", "：", "；", "…"};
    static final String[] SMART_PUNCT_LATIN = {".", ",", "?", "!", "'", "-", ":", ";"};

    static final List<String> PUNCT = Arrays.asList(
            "，", "。", "？", "！", "、", "：", "；", "“", "”",
            "‘", "’", "（", "）", "【", "】", "《", "》", "—",
            "…", "·", "～", "@", "#", "￥", "%", "&", "*"
    );

    static final List<String> SYMBOLS = Arrays.asList(
            ".", ",", "?", "!", ":", ";", "'", "\"", "-",
            "_", "+", "=", "/", "\\", "(", ")", "[", "]",
            "{", "}", "<", ">", "@", "#", "$", "%", "^",
            "&", "*", "|", "~", "`", "€", "£", "¥", "°"
    );

    static final List<String> EMOJI = Arrays.asList(
            "😀", "😂", "🤣", "😊", "😍", "😉", "😘", "🤔", "😅",
            "😭", "😎", "🤩", "😴", "🤯", "😡", "😱", "🤗", "🙄",
            "👍", "👎", "👏", "🙏", "🤝", "💪", "👌", "✌️", "👋",
            "❤️", "🧡", "💛", "💚", "💙", "💜", "💔", "🔥", "✨",
            "⭐", "🎉", "🎁", "🎂", "☀️", "🌙", "🌧️", "❄️", "🌈",
            "🌸", "🍀", "☕", "🍵", "🍜", "🍔", "🍕", "🍎", "🍊",
            "📱", "💻", "📷", "🎵", "🚗", "✈️", "🏠", "⏰", "📅",
            "💡", "🔒", "✅", "❌", "⚠️", "❓", "❗", "💯", "🐱"
    );

    static List<String> emojiWithRecent(Context context) {
        SharedPreferences prefs = context.createDeviceProtectedStorageContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY_RECENT, "");
        List<String> out = new ArrayList<>();
        if (raw != null && !raw.isEmpty()) {
            for (String s : raw.split("\t")) {
                if (!s.isEmpty() && !out.contains(s)) out.add(s);
            }
        }
        for (String e : EMOJI) {
            if (!out.contains(e)) out.add(e);
        }
        return out;
    }

    static void recordEmoji(Context context, String emoji) {
        SharedPreferences prefs = context.createDeviceProtectedStorageContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY_RECENT, "");
        List<String> list = new ArrayList<>();
        list.add(emoji);
        if (raw != null && !raw.isEmpty()) {
            for (String s : raw.split("\t")) {
                if (!s.isEmpty() && !list.contains(s) && list.size() < 9) list.add(s);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append('\t');
            sb.append(list.get(i));
        }
        prefs.edit().putString(KEY_RECENT, sb.toString()).apply();
    }
}
