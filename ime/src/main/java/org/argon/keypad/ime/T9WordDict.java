package org.argon.keypad.ime;

import android.content.res.AssetManager;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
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
    private final String[] keys;
    private final String[][] words;
    private final int[][] freqs;

    private T9WordDict(String langId, String[] keys, String[][] words, int[][] freqs) {
        this.langId = langId;
        this.keys = keys;
        this.words = words;
        this.freqs = freqs;
    }

    static T9WordDict load(AssetManager assets, String langId, String assetPath) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(assets.open(assetPath), 16384))) {
            byte[] magic = new byte[4];
            in.readFully(magic);
            if (magic[0] != 'T' || magic[1] != '9' || magic[2] != 'D' || magic[3] != '1') {
                throw new IOException("Invalid T9D1 magic: " + assetPath);
            }
            int count = in.readInt();
            String[] keys = new String[count];
            String[][] words = new String[count][];
            int[][] freqs = new int[count][];
            byte[] buf = new byte[256];
            for (int i = 0; i < count; i++) {
                int kLen = in.readUnsignedByte();
                int wCount = in.readUnsignedShort();
                in.readFully(buf, 0, kLen);
                keys[i] = new String(buf, 0, kLen, StandardCharsets.UTF_8);
                String[] ws = new String[wCount];
                int[] fs = new int[wCount];
                for (int j = 0; j < wCount; j++) {
                    int wLen = in.readUnsignedByte();
                    int freq = in.readUnsignedShort();
                    in.readFully(buf, 0, wLen);
                    ws[j] = new String(buf, 0, wLen, StandardCharsets.UTF_8);
                    fs[j] = freq;
                }
                words[i] = ws;
                freqs[i] = fs;
            }
            return new T9WordDict(langId, keys, words, freqs);
        }
    }

    List<String> query(String key, ImeConfig.UserFreqStore userFreq, boolean learn, int limit) {
        List<Scored> exact = new ArrayList<>();
        List<Scored> prefix = new ArrayList<>();
        int idx = Arrays.binarySearch(keys, key);
        int startPrefix;
        if (idx >= 0) {
            for (int j = 0; j < words[idx].length; j++) {
                int score = freqs[idx][j] + (learn && userFreq != null ? userFreq.boost(langId, words[idx][j]) : 0);
                exact.add(new Scored(words[idx][j], score));
            }
            exact.sort(Comparator.comparingInt((Scored s) -> s.score).reversed());
            startPrefix = idx + 1;
        } else {
            startPrefix = -idx - 1;
        }

        // Prefix completion (e.g. typing 4355 predicts "hello" from 43556)
        if (key.length() >= 2) {
            int scanned = 0;
            for (int i = startPrefix; i < keys.length && scanned < 64; i++) {
                if (!keys[i].startsWith(key)) break;
                scanned++;
                if (words[i].length > 0) {
                    int score = freqs[i][0] + (learn && userFreq != null ? userFreq.boost(langId, words[i][0]) : 0);
                    // Slightly prefer shorter completions
                    score -= (keys[i].length() - key.length()) * 12;
                    prefix.add(new Scored(words[i][0], score));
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
