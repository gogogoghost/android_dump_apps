#!/usr/bin/env python3
"""
Build compact, zero-overhead binary T9 dictionaries for OrangeOS KeypadIME (:ime).

Outputs into ime/src/main/assets/dicts/:
  - en.t9d, fr.t9d, de.t9d, es.t9d, ru.t9d  (T9D1 format from AOSP LatinIME wordlists)
  - zh.t9p                                   (T9P1 format from rime-ice 8105 + base dicts)
  - ja.t9j                                   (T9D1 format keyed by Hiragana from ICU EDICT)
"""
import argparse
import collections
import gzip
import math
import os
import re
import struct
import unicodedata

LATIN_T9 = {
    'a': '2', 'b': '2', 'c': '2',
    'd': '3', 'e': '3', 'f': '3',
    'g': '4', 'h': '4', 'i': '4',
    'j': '5', 'k': '5', 'l': '5',
    'm': '6', 'n': '6', 'o': '6',
    'p': '7', 'q': '7', 'r': '7', 's': '7',
    't': '8', 'u': '8', 'v': '8',
    'w': '9', 'x': '9', 'y': '9', 'z': '9',
}

# Standard Russian 12-key T9 mapping (GOST / Nokia)
CYRILLIC_T9 = {
    'а': '2', 'б': '2', 'в': '2', 'г': '2',
    'д': '3', 'е': '3', 'ё': '3', 'ж': '3', 'з': '3',
    'и': '4', 'й': '4', 'к': '4', 'л': '4',
    'м': '5', 'н': '5', 'о': '5', 'п': '5',
    'р': '6', 'с': '6', 'т': '6', 'у': '6',
    'ф': '7', 'х': '7', 'ц': '7', 'ч': '7',
    'ш': '8', 'щ': '8', 'ъ': '8', 'ы': '8',
    'ь': '9', 'э': '9', 'ю': '9', 'я': '9',
}


def latin_to_t9(word: str) -> str:
    # Strip accents (é -> e, ü -> u, ñ -> n, ß -> ss)
    s = word.lower().replace('ß', 'ss').replace('œ', 'oe').replace('æ', 'ae')
    s = unicodedata.normalize('NFD', s)
    out = []
    for ch in s:
        if unicodedata.category(ch) == 'Mn':
            continue
        if ch in ("'", "-"):
            continue
        d = LATIN_T9.get(ch)
        if not d:
            return ''
        out.append(d)
    return ''.join(out)


def cyrillic_to_t9(word: str) -> str:
    out = []
    for ch in word.lower():
        if ch in ("'", "-"):
            continue
        d = CYRILLIC_T9.get(ch)
        if not d:
            return ''
        out.append(d)
    return ''.join(out)


def write_t9d(path: str, groups: dict):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    sorted_keys = sorted(groups.keys())
    with open(path, 'wb') as f:
        f.write(b'T9D1')
        f.write(struct.pack('>I', len(sorted_keys)))
        for k in sorted_keys:
            kb = k.encode('utf-8')
            if len(kb) > 255:
                continue
            items = groups[k]
            f.write(struct.pack('>BH', len(kb), len(items)))
            f.write(kb)
            for word, freq in items:
                wb = word.encode('utf-8')
                f.write(struct.pack('>BH', len(wb), max(1, min(65535, freq))))
                f.write(wb)


def build_latin_or_cyrillic(src_gz: str, out_path: str, is_cyrillic: bool, max_words: int):
    word_re = re.compile(r'^\s*word=([^,]+),f=(\d+)')
    entries = []
    with gzip.open(src_gz, 'rt', encoding='utf-8', errors='ignore') as f:
        for line in f:
            m = word_re.match(line)
            if not m:
                continue
            word, freq = m.group(1), int(m.group(2))
            if len(word) < 1 or len(word) > 24:
                continue
            if any(c.isdigit() for c in word):
                continue
            t9 = cyrillic_to_t9(word) if is_cyrillic else latin_to_t9(word)
            if not t9 or len(t9) > 24:
                continue
            entries.append((freq, word, t9))
    entries.sort(key=lambda x: -x[0])
    seen = set()
    groups = collections.defaultdict(list)
    kept = 0
    for freq, word, t9 in entries:
        low = word.lower()
        if low in seen:
            continue
        seen.add(low)
        if len(groups[t9]) >= 12:
            continue
        groups[t9].append((word, freq))
        kept += 1
        if kept >= max_words:
            break
    write_t9d(out_path, groups)
    print(f'Built {os.path.basename(out_path)}: {kept} words across {len(groups)} keys ({os.path.getsize(out_path)//1024} KB)')


def norm_freq(weight: int, max_weight: int) -> int:
    if weight <= 0:
        return 1
    # Log-scale into 1..65535 so ordering is preserved without overflow
    v = int(65535.0 * math.log1p(weight) / math.log1p(max(1, max_weight)))
    return max(1, min(65535, v))


def build_zh_pinyin(dict_8105: str, dict_base: str, out_path: str, max_phrases: int = 24000):
    syl_chars = collections.defaultdict(list)  # py -> [(ch, weight)]
    max_char_w = 1
    with open(dict_8105, 'r', encoding='utf-8') as f:
        for line in f:
            if not line or line.startswith('#') or '\t' not in line:
                continue
            parts = line.rstrip('\n').split('\t')
            if len(parts) < 2:
                continue
            ch = parts[0].strip()
            py = parts[1].strip().lower().replace('v', 'v')
            w = int(parts[2]) if len(parts) >= 3 and parts[2].isdigit() else 1
            if len(ch) != 1 or not (0x4E00 <= ord(ch) <= 0x9FFF):
                continue
            if not py.isalpha() or len(py) > 6:
                continue
            syl_chars[py].append((ch, w))
            if w > max_char_w:
                max_char_w = w

    # Deduplicate and sort chars per syllable
    syl_entries = []  # (t9, py, [(ch, norm_f)])
    valid_syls = set()
    for py, items in syl_chars.items():
        best = {}
        for ch, w in items:
            if w > best.get(ch, -1):
                best[ch] = w
        ordered = sorted(best.items(), key=lambda x: -x[1])[:48]
        t9 = latin_to_t9(py)
        if not t9 or not ordered:
            continue
        valid_syls.add(py)
        syl_entries.append((t9, py, [(c, norm_freq(w, max_char_w)) for c, w in ordered]))
    syl_entries.sort(key=lambda x: (x[0], -x[2][0][1], x[1]))

    # Load multi-character phrases from base.dict.yaml
    phrases = []  # (w, word, py_str, t9_full, t9_abbr)
    max_phrase_w = 1
    with open(dict_base, 'r', encoding='utf-8') as f:
        for line in f:
            if not line or line.startswith('#') or '\t' not in line:
                continue
            parts = line.rstrip('\n').split('\t')
            if len(parts) < 3:
                continue
            word = parts[0].strip()
            py_str = parts[1].strip().lower()
            if not parts[2].isdigit():
                continue
            w = int(parts[2])
            if w < 100 or not (2 <= len(word) <= 4):
                continue
            if not all(0x4E00 <= ord(c) <= 0x9FFF for c in word):
                continue
            syls = py_str.split()
            if len(syls) != len(word):
                continue
            if not all(s.isalpha() and len(s) <= 6 for s in syls):
                continue
            t9_full = latin_to_t9(''.join(syls))
            t9_abbr = latin_to_t9(''.join(s[0] for s in syls))
            if not t9_full or not t9_abbr or len(t9_full) > 24:
                continue
            phrases.append((w, word, ' '.join(syls), t9_full, t9_abbr))
            if w > max_phrase_w:
                max_phrase_w = w

    phrases.sort(key=lambda x: -x[0])
    seen_words = set()
    full_groups = collections.defaultdict(list)
    abbr_groups = collections.defaultdict(list)
    kept = 0
    for w, word, py_str, t9_full, t9_abbr in phrases:
        if word in seen_words:
            continue
        seen_words.add(word)
        nf = norm_freq(w, max_phrase_w)
        if len(full_groups[t9_full]) < 10:
            full_groups[t9_full].append((py_str, word, nf))
            kept += 1
        if len(word) <= 3 and len(abbr_groups[t9_abbr]) < 8:
            abbr_groups[t9_abbr].append((py_str, word, nf))
        if kept >= max_phrases:
            break

    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    with open(out_path, 'wb') as f:
        f.write(b'T9P1')
        # Section 1: syllables
        f.write(struct.pack('>I', len(syl_entries)))
        for t9, py, chars in syl_entries:
            t9b, pyb = t9.encode('ascii'), py.encode('ascii')
            f.write(struct.pack('>BBH', len(t9b), len(pyb), len(chars)))
            f.write(t9b)
            f.write(pyb)
            for ch, nf in chars:
                cb = ch.encode('utf-8')
                f.write(struct.pack('>BH', len(cb), nf))
                f.write(cb)
        # Section 2: full phrases
        full_keys = sorted(full_groups.keys())
        f.write(struct.pack('>I', len(full_keys)))
        for k in full_keys:
            kb = k.encode('ascii')
            items = full_groups[k]
            f.write(struct.pack('>BH', len(kb), len(items)))
            f.write(kb)
            for py_str, word, nf in items:
                pb, wb = py_str.encode('ascii'), word.encode('utf-8')
                f.write(struct.pack('>BBH', len(pb), len(wb), nf))
                f.write(pb)
                f.write(wb)
        # Section 3: initials abbreviations
        abbr_keys = sorted(abbr_groups.keys())
        f.write(struct.pack('>I', len(abbr_keys)))
        for k in abbr_keys:
            kb = k.encode('ascii')
            items = abbr_groups[k]
            f.write(struct.pack('>BH', len(kb), len(items)))
            f.write(kb)
            for py_str, word, nf in items:
                pb, wb = py_str.encode('ascii'), word.encode('utf-8')
                f.write(struct.pack('>BBH', len(pb), len(wb), nf))
                f.write(pb)
                f.write(wb)
    print(f'Built {os.path.basename(out_path)}: {len(syl_entries)} syllables, {kept} phrases, '
          f'{len(abbr_keys)} abbr keys ({os.path.getsize(out_path)//1024} KB)')


ROMAJI_KANA = [
    ('kya', 'きゃ'), ('kyu', 'きゅ'), ('kyo', 'きょ'),
    ('sha', 'しゃ'), ('shu', 'しゅ'), ('sho', 'しょ'), ('shi', 'し'),
    ('cha', 'ちゃ'), ('chu', 'ちゅ'), ('cho', 'ちょ'), ('chi', 'ち'),
    ('nya', 'にゃ'), ('nyu', 'にゅ'), ('nyo', 'にょ'),
    ('hya', 'ひゃ'), ('hyu', 'ひゅ'), ('hyo', 'ひょ'),
    ('mya', 'みゃ'), ('myu', 'みゅ'), ('myo', 'みょ'),
    ('rya', 'りゃ'), ('ryu', 'りゅ'), ('ryo', 'りょ'),
    ('gya', 'ぎゃ'), ('gyu', 'ぎゅ'), ('gyo', 'ぎょ'),
    ('ja', 'じゃ'), ('ju', 'じゅ'), ('jo', 'じょ'), ('ji', 'じ'),
    ('bya', 'びゃ'), ('byu', 'びゅ'), ('byo', 'びょ'),
    ('pya', 'ぴゃ'), ('pyu', 'ぴゅ'), ('pyo', 'ぴょ'),
    ('tsu', 'つ'), ('fu', 'ふ'),
    ('ka', 'か'), ('ki', 'き'), ('ku', 'く'), ('ke', 'け'), ('ko', 'こ'),
    ('sa', 'さ'), ('su', 'す'), ('se', 'せ'), ('so', 'そ'),
    ('ta', 'た'), ('te', 'て'), ('to', 'と'),
    ('na', 'な'), ('ni', 'に'), ('nu', 'ぬ'), ('ne', 'ね'), ('no', 'の'),
    ('ha', 'は'), ('hi', 'ひ'), ('he', 'へ'), ('ho', 'ほ'),
    ('ma', 'ま'), ('mi', 'み'), ('mu', 'む'), ('me', 'め'), ('mo', 'も'),
    ('ya', 'や'), ('yu', 'ゆ'), ('yo', 'よ'),
    ('ra', 'ら'), ('ri', 'り'), ('ru', 'る'), ('re', 'れ'), ('ro', 'ろ'),
    ('wa', 'わ'), ('wo', 'を'),
    ('ga', 'が'), ('gi', 'ぎ'), ('gu', 'ぐ'), ('ge', 'げ'), ('go', 'ご'),
    ('za', 'ざ'), ('zu', 'ず'), ('ze', 'ぜ'), ('zo', 'ぞ'),
    ('da', 'だ'), ('de', 'で'), ('do', 'ど'),
    ('ba', 'ば'), ('bi', 'び'), ('bu', 'ぶ'), ('be', 'べ'), ('bo', 'ぼ'),
    ('pa', 'ぱ'), ('pi', 'ぴ'), ('pu', 'ぷ'), ('pe', 'ぺ'), ('po', 'ぽ'),
    ('a', 'あ'), ('i', 'い'), ('u', 'う'), ('e', 'え'), ('o', 'お'),
]


def romaji_to_hiragana(s: str) -> str:
    s = s.lower().strip()
    out = []
    i = 0
    n = len(s)
    while i < n:
        if i + 1 < n and s[i] == s[i + 1] and s[i] in 'kstpgzdbpcrh':
            out.append('っ')
            i += 1
            continue
        if s[i] == 'n':
            if i + 1 == n or s[i + 1] not in 'aiueoy':
                out.append('ん')
                i += 1
                continue
        matched = False
        for rom, kana in ROMAJI_KANA:
            if s.startswith(rom, i):
                out.append(kana)
                i += len(rom)
                matched = True
                break
        if not matched:
            return ''
    return ''.join(out)


def build_ja_edict(edict_path: str, out_path: str, max_entries: int = 5000):
    groups = collections.defaultdict(list)
    seen = set()
    kept = 0
    # Prefer shorter, common 1-4 char Kanji words
    candidates = []
    with open(edict_path, 'r', encoding='utf-8', errors='ignore') as f:
        for line in f:
            if ' < ' not in line or line.startswith('#'):
                continue
            left, right = line.split(' < ', 1)
            kanji = left.strip()
            rom = right.split('\\', 1)[0].split(';', 1)[0].strip()
            if not (1 <= len(kanji) <= 4) or not rom.isalpha() or len(rom) > 12:
                continue
            kana = romaji_to_hiragana(rom)
            if not kana or len(kana) > 8:
                continue
            candidates.append((len(kanji), len(kana), kana, kanji))
    candidates.sort()
    for _, _, kana, kanji in candidates:
        key = (kana, kanji)
        if key in seen or len(groups[kana]) >= 8:
            continue
        seen.add(key)
        groups[kana].append((kanji, 100))
        kept += 1
        if kept >= max_entries:
            break
    write_t9d(out_path, groups)
    print(f'Built {os.path.basename(out_path)}: {kept} entries across {len(groups)} readings ({os.path.getsize(out_path)//1024} KB)')


def main():
    p = argparse.ArgumentParser()
    p.add_argument('--los15', required=True)
    p.add_argument('--rime', required=True)
    p.add_argument('--out', required=True)
    args = p.parse_args()

    latin_dir = os.path.join(args.los15, 'packages/inputmethods/LatinIME/dictionaries')
    build_latin_or_cyrillic(os.path.join(latin_dir, 'en_US_wordlist.combined.gz'),
                            os.path.join(args.out, 'en.t9d'), False, 15000)
    build_latin_or_cyrillic(os.path.join(latin_dir, 'fr_wordlist.combined.gz'),
                            os.path.join(args.out, 'fr.t9d'), False, 12000)
    build_latin_or_cyrillic(os.path.join(latin_dir, 'de_wordlist.combined.gz'),
                            os.path.join(args.out, 'de.t9d'), False, 12000)
    build_latin_or_cyrillic(os.path.join(latin_dir, 'es_wordlist.combined.gz'),
                            os.path.join(args.out, 'es.t9d'), False, 12000)
    build_latin_or_cyrillic(os.path.join(latin_dir, 'ru_wordlist.combined.gz'),
                            os.path.join(args.out, 'ru.t9d'), True, 12000)
    build_zh_pinyin(os.path.join(args.rime, '8105.dict.yaml'),
                    os.path.join(args.rime, 'base.dict.yaml'),
                    os.path.join(args.out, 'zh.t9p'), 24000)
    edict = os.path.join(args.los15, 'external/icu/icu4j/main/shared/data/Transliterator_Han_Latin_EDICT.txt')
    build_ja_edict(edict, os.path.join(args.out, 'ja.t9j'), 5000)


if __name__ == '__main__':
    main()
