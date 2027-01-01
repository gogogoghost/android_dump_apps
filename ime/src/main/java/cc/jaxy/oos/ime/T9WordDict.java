package cc.jaxy.oos.ime;

import android.content.res.AssetManager;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Ultra-fast binary T9 dictionary reader (T9D1 format).
 * Supports exact O(log N) lookup and prefix completion with user-frequency boosting.
 */
final class T9WordDict {
    private final String langId;
    private final PackedDictionary data;
    private final PackedDictionary.Index index;

    private T9WordDict(String langId, PackedDictionary data) throws IOException {
        this.langId = langId;
        this.data = data;
        index = data.new Index(4, false);
    }

    static T9WordDict load(AssetManager assets, String langId, String assetPath) throws IOException {
        return new T9WordDict(langId, new PackedDictionary(assets, assetPath, "T9D1"));
    }

    List<String> query(String key, ImeConfig.UserFreqStore userFreq, boolean learn, int limit) {
        List<Scored> exact = new ArrayList<>();
        List<Scored> prefix = new ArrayList<>();
        byte[] encoded = key.getBytes(StandardCharsets.UTF_8);
        int idx = index.find(encoded);
        int startPrefix;
        if (idx >= 0) {
            int pos = index.first(idx);
            for (int j = 0; j < index.items(idx); j++) {
                int length = data.u8(pos);
                String word = data.text(pos + 3, length);
                int score = data.u16(pos + 1) + (learn && userFreq != null ? userFreq.boost(langId, word) : 0);
                exact.add(new Scored(word, score));
                pos += 3 + length;
            }
            exact.sort(Comparator.comparingInt((Scored s) -> s.score).reversed());
            startPrefix = idx + 1;
        } else {
            startPrefix = -idx - 1;
        }

        // Prefix completion (e.g. typing 4355 predicts "hello" from 43556)
        if (key.length() >= 2) {
            int scanned = 0;
            for (int i = startPrefix; i < index.size() && scanned < 64; i++) {
                if (!index.startsWith(i, encoded)) break;
                scanned++;
                if (index.items(i) > 0) {
                    int pos = index.first(i);
                    String word = data.text(pos + 3, data.u8(pos));
                    int score = data.u16(pos + 1) + (learn && userFreq != null ? userFreq.boost(langId, word) : 0);
                    score -= (index.keyLength(i) - key.length()) * 12;
                    prefix.add(new Scored(word, score));
                }
            }
            prefix.sort(Comparator.comparingInt((Scored s) -> s.score).reversed());
        }

        Set<String> seen = new LinkedHashSet<>();
        for (Scored s : exact) {
            if (seen.size() >= limit) break;
            seen.add(s.word);
        }
        for (Scored s : prefix) {
            if (seen.size() >= limit) break;
            seen.add(s.word);
        }
        return new ArrayList<>(seen);
    }

    private static final class Scored {
        final String word;
        final int score;
        Scored(String word, int score) { this.word = word; this.score = score; }
    }
}
