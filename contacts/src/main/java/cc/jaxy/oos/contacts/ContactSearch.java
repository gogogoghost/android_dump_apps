package cc.jaxy.oos.contacts;

import android.icu.text.AlphabeticIndex;
import android.telephony.PhoneNumberUtils;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

final class ContactSearch {
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern NUMBER = Pattern.compile("[+0-9() .-]+");
    private AlphabeticIndex.ImmutableIndex<Void> pinyin;

    void index(List<ContactStore.Contact> contacts) {
        for (ContactStore.Contact contact : contacts) {
            contact.searchName = fold(contact.name);
            contact.keypadName = PhoneNumberUtils.convertKeypadLettersToDigits(contact.searchName);
            StringBuilder initials = new StringBuilder();
            for (String word : contact.searchName.split(" +")) {
                if (word.isEmpty()) continue;
                int first = word.codePointAt(0);
                if (Character.UnicodeScript.of(first) != Character.UnicodeScript.HAN) {
                    initials.appendCodePoint(first);
                    continue;
                }
                for (int i = 0; i < word.length();) {
                    int codePoint = word.codePointAt(i);
                    String letter = new String(Character.toChars(codePoint));
                    if (pinyin == null) pinyin = new AlphabeticIndex<Void>(Locale.SIMPLIFIED_CHINESE).buildImmutableIndex();
                    String bucket = pinyin.getBucket(pinyin.getBucketIndex(letter)).getLabel();
                    if (bucket.length() == 1 && bucket.charAt(0) >= 'A' && bucket.charAt(0) <= 'Z') {
                        initials.append(bucket.toLowerCase(Locale.ROOT));
                    }
                    i += Character.charCount(codePoint);
                }
            }
            contact.initials = initials.toString();
            contact.keypadInitials = PhoneNumberUtils.convertKeypadLettersToDigits(contact.initials);
        }
    }

    static String fold(String text) {
        return MARKS.matcher(Normalizer.normalize(text.trim().toLowerCase(Locale.ROOT), Normalizer.Form.NFD)).replaceAll("");
    }

    static boolean matches(ContactStore.Contact contact, String query, boolean numeric, String digits) {
        if (query.isEmpty()) return true;
        if (!numeric) {
            if (contact.searchName.contains(query) || contact.initials.startsWith(query)) return true;
        } else if (contact.keypadName.startsWith(query) || contact.keypadName.contains(" " + query)
                || contact.keypadInitials.startsWith(query)) {
            return true;
        }
        if (digits.isEmpty()) return false;
        for (ContactStore.Number number : contact.numbers) {
            if (number.normalized.contains(digits)) return true;
        }
        return false;
    }

    static String numberQuery(String query) {
        return NUMBER.matcher(query).matches() ? PhoneNumberUtils.normalizeNumber(query) : "";
    }
}
