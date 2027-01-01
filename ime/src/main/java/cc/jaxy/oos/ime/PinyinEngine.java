package cc.jaxy.oos.ime;

import android.content.res.AssetManager;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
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
        final int first;
        final int count;

        Syllable(String t9, String pinyin, int first, int count) {
            this.t9 = t9;
            this.pinyin = pinyin;
            this.first = first;
            this.count = count;
        }
    }

    private final Map<String, List<Syllable>> sylByT9 = new HashMap<>(256);
    private final PackedDictionary data;
    private final PackedDictionary.Index full;
    private final PackedDictionary.Index abbreviations;

    private PinyinEngine(PackedDictionary data) throws IOException {
        this.data = data;
        int syllables = data.count(4);
        int pos = 8;
        for (int i = 0; i < syllables; i++) {
            int t9Len = data.u8(pos);
            int pyLen = data.u8(pos + 1);
            int count = data.u16(pos + 2);
            String t9 = data.text(pos + 4, t9Len);
            String py = data.text(pos + 4 + t9Len, pyLen);
            pos += 4 + t9Len + pyLen;
            sylByT9.computeIfAbsent(t9, k -> new ArrayList<>()).add(new Syllable(t9, py, pos, count));
            for (int j = 0; j < count; ++j) pos += 3 + data.u8(pos);
        }
        full = data.new Index(pos, true);
        abbreviations = data.new Index(full.end, true);
    }

    static PinyinEngine load(AssetManager assets, String assetPath) throws IOException {
        return new PinyinEngine(new PackedDictionary(assets, assetPath, "T9P1"));
    }

    private void addPhrases(PackedDictionary.Index index, int row, boolean firstOnly, int bonus,
            int consumed, String pinned, ImeConfig.UserFreqStore userFreq,
            List<Candidate> out, Set<String> pills) {
        int pos = index.first(row);
        int count = index.items(row);
        for (int j = 0; j < count && (!firstOnly || j == 0); ++j) {
            int pyLen = data.u8(pos);
            int wordLen = data.u8(pos + 1);
            String py = data.text(pos + 4, pyLen);
            if (pinned == null || matchesPinned(py, pinned)) {
                String word = data.text(pos + 4 + pyLen, wordLen);
                int boost = userFreq == null ? 0 : userFreq.boost("zh", word);
                out.add(new Candidate(word, consumed, py, data.u16(pos + 2) + bonus + boost));
                if (pills != null) addFirstSyl(pills, py);
            }
            pos += 4 + pyLen + wordLen;
        }
    }

    Result query(String digits, String pinnedSyl, ImeConfig.UserFreqStore userFreq, boolean learn) {
        if (digits == null || digits.isEmpty()) {
            return new Result(Collections.emptyList(), Collections.emptyList());
        }
        List<Candidate> all = new ArrayList<>();
        Set<String> sylPills = new LinkedHashSet<>();

        // 1. Exact full-pinyin multi-character phrases
        byte[] key = digits.getBytes(StandardCharsets.UTF_8);
        ImeConfig.UserFreqStore boosts = learn ? userFreq : null;
        int fIdx = full.find(key);
        if (fIdx >= 0) {
            addPhrases(full, fIdx, false, 50000, digits.length(), pinnedSyl, boosts, all, sylPills);
        }

        // 2. Prefix full-pinyin phrases
        if (digits.length() >= 3) {
            int start = fIdx >= 0 ? fIdx + 1 : -fIdx - 1;
            for (int i = start; i < full.size() && i < start + 28; i++) {
                if (!full.startsWith(i, key)) break;
                addPhrases(full, i, true, 20000, digits.length(), pinnedSyl, boosts, all, sylPills);
            }
        }

        // 3. Initials abbreviations do not add syllable pills.
        if (digits.length() >= 2 && digits.length() <= 4) {
            int row = abbreviations.find(key);
            if (row >= 0) addPhrases(abbreviations, row, false, 15000, digits.length(), pinnedSyl, boosts, all, null);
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
            int maxChars = Math.min(s.count, exactFull ? 32 : 10);
            int pos = s.first;
            for (int j = 0; j < maxChars; j++) {
                int length = data.u8(pos);
                String ch = data.text(pos + 3, length);
                int boost = learn && userFreq != null ? userFreq.boost("zh", ch) : 0;
                all.add(new Candidate(ch, s.t9.length(), s.pinyin, data.u16(pos + 1) + lenBonus + boost));
                pos += 3 + length;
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
