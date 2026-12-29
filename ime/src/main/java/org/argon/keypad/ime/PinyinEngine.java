package org.argon.keypad.ime;

import android.content.res.AssetManager;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * High-speed 9-key Chinese Pinyin engine (T9P1 binary dictionary).
 * Supports full-pinyin phrase matching, prefix phrase prediction, initials abbreviation
 * (e.g. 64 -> nh -> 你好), syllable filtering, and partial-commit segmentation.
 */
final class PinyinEngine {
    static final class Candidate {
        final String text;
        final int consumedDigits;
        final String pinyin;
        final int score;

        Candidate(String text, int consumedDigits, String pinyin, int score) {
            this.text = text;
            this.consumedDigits = consumedDigits;
            this.pinyin = pinyin;
            this.score = score;
        }
    }

    static final class Result {
        final List<String> syllables;
        final List<Candidate> candidates;

        Result(List<String> syllables, List<Candidate> candidates) {
            this.syllables = syllables;
            this.candidates = candidates;
        }
    }

    private static final class Syllable {
        final String t9;
        final String pinyin;
        final String[] chars;
        final int[] freqs;

        Syllable(String t9, String pinyin, String[] chars, int[] freqs) {
            this.t9 = t9;
            this.pinyin = pinyin;
            this.chars = chars;
            this.freqs = freqs;
        }
    }

    private static final class PhraseEntry {
        final String pinyin;
        final String word;
        final int freq;

        PhraseEntry(String pinyin, String word, int freq) {
            this.pinyin = pinyin;
            this.word = word;
            this.freq = freq;
        }
    }

    private final Map<String, List<Syllable>> sylByT9;
    private final String[] fullKeys;
    private final PhraseEntry[][] fullItems;
    private final String[] abbrKeys;
    private final PhraseEntry[][] abbrItems;

    private PinyinEngine(Map<String, List<Syllable>> sylByT9,
            String[] fullKeys, PhraseEntry[][] fullItems,
            String[] abbrKeys, PhraseEntry[][] abbrItems) {
        this.sylByT9 = sylByT9;
        this.fullKeys = fullKeys;
        this.fullItems = fullItems;
        this.abbrKeys = abbrKeys;
        this.abbrItems = abbrItems;
    }

    static PinyinEngine load(AssetManager assets, String assetPath) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(assets.open(assetPath), 32768))) {
            byte[] magic = new byte[4];
            in.readFully(magic);
            if (magic[0] != 'T' || magic[1] != '9' || magic[2] != 'P' || magic[3] != '1') {
                throw new IOException("Invalid T9P1 magic");
            }
            byte[] buf = new byte[256];
            int sylCount = in.readInt();
            Map<String, List<Syllable>> sylByT9 = new HashMap<>(256);
            for (int i = 0; i < sylCount; i++) {
                int t9Len = in.readUnsignedByte();
                int pyLen = in.readUnsignedByte();
                int charCount = in.readUnsignedShort();
                in.readFully(buf, 0, t9Len);
                String t9 = new String(buf, 0, t9Len, StandardCharsets.US_ASCII);
                in.readFully(buf, 0, pyLen);
                String py = new String(buf, 0, pyLen, StandardCharsets.US_ASCII);
                String[] chars = new String[charCount];
                int[] freqs = new int[charCount];
                for (int j = 0; j < charCount; j++) {
                    int cLen = in.readUnsignedByte();
                    int f = in.readUnsignedShort();
                    in.readFully(buf, 0, cLen);
                    chars[j] = new String(buf, 0, cLen, StandardCharsets.UTF_8);
                    freqs[j] = f;
                }
                sylByT9.computeIfAbsent(t9, k -> new ArrayList<>()).add(new Syllable(t9, py, chars, freqs));
            }

            int fullCount = in.readInt();
            String[] fullKeys = new String[fullCount];
            PhraseEntry[][] fullItems = new PhraseEntry[fullCount][];
            readPhraseSection(in, buf, fullCount, fullKeys, fullItems);

            int abbrCount = in.readInt();
            String[] abbrKeys = new String[abbrCount];
            PhraseEntry[][] abbrItems = new PhraseEntry[abbrCount][];
            readPhraseSection(in, buf, abbrCount, abbrKeys, abbrItems);

            return new PinyinEngine(sylByT9, fullKeys, fullItems, abbrKeys, abbrItems);
        }
    }

    private static void readPhraseSection(DataInputStream in, byte[] buf, int count,
            String[] keys, PhraseEntry[][] items) throws IOException {
        for (int i = 0; i < count; i++) {
            int kLen = in.readUnsignedByte();
            int n = in.readUnsignedShort();
            in.readFully(buf, 0, kLen);
            keys[i] = new String(buf, 0, kLen, StandardCharsets.US_ASCII);
            PhraseEntry[] arr = new PhraseEntry[n];
            for (int j = 0; j < n; j++) {
                int pLen = in.readUnsignedByte();
                int wLen = in.readUnsignedByte();
                int f = in.readUnsignedShort();
                in.readFully(buf, 0, pLen);
                String py = new String(buf, 0, pLen, StandardCharsets.US_ASCII);
                in.readFully(buf, 0, wLen);
                String word = new String(buf, 0, wLen, StandardCharsets.UTF_8);
                arr[j] = new PhraseEntry(py, word, f);
            }
            items[i] = arr;
        }
    }

    Result query(String digits, String pinnedSyl, ImeConfig.UserFreqStore userFreq, boolean learn) {
        if (digits == null || digits.isEmpty()) {
            return new Result(Collections.emptyList(), Collections.emptyList());
        }
        List<Candidate> all = new ArrayList<>();
        Set<String> sylPills = new LinkedHashSet<>();

        // 1. Exact full-pinyin multi-character phrases
        int fIdx = Arrays.binarySearch(fullKeys, digits);
        if (fIdx >= 0) {
            for (PhraseEntry e : fullItems[fIdx]) {
                if (pinnedSyl != null && !matchesPinned(e.pinyin, pinnedSyl)) continue;
                int boost = learn && userFreq != null ? userFreq.boost("zh", e.word) : 0;
                all.add(new Candidate(e.word, digits.length(), e.pinyin, e.freq + 50000 + boost));
                addFirstSyl(sylPills, e.pinyin);
            }
        }

        // 2. Prefix full-pinyin phrases (for digits >= 3, e.g. 9466 -> zhongguo)
        if (digits.length() >= 3) {
            int start = fIdx >= 0 ? fIdx + 1 : -fIdx - 1;
            int scanned = 0;
            for (int i = start; i < fullKeys.length && scanned < 28; i++) {
                if (!fullKeys[i].startsWith(digits)) break;
                scanned++;
                PhraseEntry top = fullItems[i][0];
                if (pinnedSyl != null && !matchesPinned(top.pinyin, pinnedSyl)) continue;
                int boost = learn && userFreq != null ? userFreq.boost("zh", top.word) : 0;
                all.add(new Candidate(top.word, digits.length(), top.pinyin, top.freq + 20000 + boost));
                addFirstSyl(sylPills, top.pinyin);
            }
        }

        // 3. Initials abbreviation phrases (e.g. 64 -> nh -> 你好, 94 -> zg -> 中国)
        if (digits.length() >= 2 && digits.length() <= 4) {
            int aIdx = Arrays.binarySearch(abbrKeys, digits);
            if (aIdx >= 0) {
                for (PhraseEntry e : abbrItems[aIdx]) {
                    if (pinnedSyl != null && !matchesPinned(e.pinyin, pinnedSyl)) continue;
                    int boost = learn && userFreq != null ? userFreq.boost("zh", e.word) : 0;
                    all.add(new Candidate(e.word, digits.length(), e.pinyin, e.freq + 15000 + boost));
                }
            }
        }

        // 4. First-syllable single characters (longest valid syllable prefix down to 1)
        int maxSylLen = Math.min(digits.length(), 6);
        List<Syllable> matchedFirstSyls = new ArrayList<>();
        for (int len = maxSylLen; len >= 1; len--) {
            String sub = digits.substring(0, len);
            List<Syllable> list = sylByT9.get(sub);
            if (list != null) {
                for (Syllable s : list) {
                    sylPills.add(s.pinyin);
                    if (pinnedSyl == null || s.pinyin.equals(pinnedSyl)) {
                        matchedFirstSyls.add(s);
                    }
                }
            }
        }

        // Add single-character candidates sorted by syllable coverage & frequency
        for (Syllable s : matchedFirstSyls) {
            boolean exactFull = s.t9.length() == digits.length();
            int lenBonus = exactFull ? 32000 : (s.t9.length() * 3500);
            int maxChars = exactFull ? Math.min(s.chars.length, 32) : Math.min(s.chars.length, 10);
            for (int j = 0; j < maxChars; j++) {
                String ch = s.chars[j];
                int boost = learn && userFreq != null ? userFreq.boost("zh", ch) : 0;
                all.add(new Candidate(ch, s.t9.length(), s.pinyin, s.freqs[j] + lenBonus + boost));
            }
        }

        // Sort & deduplicate preserving best score per candidate text
        all.sort(Comparator.comparingInt((Candidate c) -> c.score).reversed());
        Map<String, Candidate> dedup = new LinkedHashMap<>();
        for (Candidate c : all) {
            if (!dedup.containsKey(c.text)) {
                dedup.put(c.text, c);
                if (dedup.size() >= 36) break;
            }
        }

        List<String> pillList = new ArrayList<>(sylPills);
        if (pillList.size() > 8) pillList = pillList.subList(0, 8);
        return new Result(pillList, new ArrayList<>(dedup.values()));
    }

    private static boolean matchesPinned(String phrasePinyin, String pinnedSyl) {
        return phrasePinyin.equals(pinnedSyl) || phrasePinyin.startsWith(pinnedSyl + " ");
    }

    private static void addFirstSyl(Set<String> out, String phrasePinyin) {
        int sp = phrasePinyin.indexOf(' ');
        out.add(sp > 0 ? phrasePinyin.substring(0, sp) : phrasePinyin);
    }
}
