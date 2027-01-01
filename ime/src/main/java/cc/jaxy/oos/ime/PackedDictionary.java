package cc.jaxy.oos.ime;

import android.content.res.AssetManager;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Read-only T9D1/T9P1 bytes. Each sorted table needs just one int per key. */
final class PackedDictionary {
    private final byte[] data;

    PackedDictionary(AssetManager assets, String path, String magic) throws IOException {
        try (DataInputStream in = new DataInputStream(assets.open(path))) {
            // AssetInputStream.available() is the remaining uncompressed asset length.
            data = new byte[in.available()];
            in.readFully(data);
        }
        if (data.length < 8 || !text(0, 4).equals(magic)) throw new IOException("Bad header in " + path);
    }

    String text(int offset, int length) {
        return new String(data, offset, length, StandardCharsets.UTF_8);
    }

    int u8(int offset) { return data[offset] & 255; }
    int u16(int offset) { return (u8(offset) << 8) | u8(offset + 1); }
    int count(int offset) throws IOException {
        int count = (u16(offset) << 16) | u16(offset + 2);
        if (count < 0 || count > (data.length - offset - 4) / 3) throw new IOException("Bad key count");
        return count;
    }

    final class Index {
        private final int[] offsets;
        final int end;

        Index(int offset, boolean phrases) throws IOException {
            offsets = new int[count(offset)];
            int pos = offset + 4;
            for (int i = 0; i < offsets.length; ++i) {
                offsets[i] = pos;
                int items = u16(pos + 1);
                pos += 3 + u8(pos);
                for (int j = 0; j < items; ++j) {
                    // Phrase entries also contain a length-prefixed pinyin reading.
                    pos += phrases ? 4 + u8(pos) + u8(pos + 1) : 3 + u8(pos);
                }
                if (pos > data.length) throw new IOException("Truncated dictionary row");
            }
            end = pos;
        }

        int size() { return offsets.length; }
        int items(int index) { return u16(offsets[index] + 1); }
        int first(int index) { return offsets[index] + 3 + u8(offsets[index]); }
        int keyLength(int index) {
            int start = offsets[index];
            int length = u8(start);
            // T9 keys are ASCII. Japanese completion penalties count kana, not bytes.
            return length > 0 && u8(start + 3) >= 128 ? text(start + 3, length).length() : length;
        }

        // Same insertion-point contract as Arrays.binarySearch. The generator sorts
        // digit and Hiragana keys in Unicode code point order, as in unsigned UTF-8.
        int find(byte[] key) {
            int lo = 0, hi = offsets.length - 1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                int result = compare(mid, key, false);
                if (result < 0) lo = mid + 1;
                else if (result > 0) hi = mid - 1;
                else return mid;
            }
            return -lo - 1;
        }

        boolean startsWith(int index, byte[] key) { return compare(index, key, true) == 0; }

        private int compare(int index, byte[] key, boolean prefix) {
            int pos = offsets[index];
            int length = u8(pos);
            int common = Math.min(length, key.length);
            for (int i = 0; i < common; ++i) {
                int diff = u8(pos + 3 + i) - (key[i] & 255);
                if (diff != 0) return diff;
            }
            return prefix && common == key.length ? 0 : length - key.length;
        }
    }
}
