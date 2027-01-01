#!/usr/bin/env bash
# Golden query output from the original expanded dictionaries, using the bundled assets.
set -euo pipefail
cd "$(dirname "$0")/../ime/src/main"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
cat > "$out/AssetManager.java" <<'JAVA'
package android.content.res;
import java.io.*;
public class AssetManager {
    public InputStream open(String path) throws IOException { return new FileInputStream("assets/" + path); }
}
JAVA
cat > "$out/DictionaryCheck.java" <<'JAVA'
package cc.jaxy.oos.ime;
import android.content.res.AssetManager;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

class ImeConfig {
    static class UserFreqStore {
        int boost(String lang, String word) { return (word.hashCode() & 31) * 75; }
    }
}
public class DictionaryCheck {
    static final AssetManager assets = new AssetManager();
    static final ImeConfig.UserFreqStore freq = new ImeConfig.UserFreqStore();
    static int queries;

    static void rows(DataInputStream in, boolean phrase, Set<String> keys) throws IOException {
        int n = in.readInt();
        for (int i = 0; i < n; i++) {
            int len = in.readUnsignedByte(), count = in.readUnsignedShort();
            String key = new String(in.readNBytes(len), StandardCharsets.UTF_8);
            keys.add(key);
            keys.add(key.substring(0, key.length() / 2));
            for (int j = 0; j < count; j++) {
                int bytes = in.readUnsignedByte();
                if (phrase) bytes += in.readUnsignedByte();
                in.skipNBytes(2 + bytes);
            }
        }
    }
    static void emit(PinyinEngine.Result result) {
        queries++;
        System.out.println(result.syllables);
        for (PinyinEngine.Candidate c : result.candidates)
            System.out.println(c.text + "|" + c.pinyin + "|" + c.consumedDigits + "|" + c.score);
    }
    public static void main(String[] args) throws Exception {
        for (String id : List.of("en", "de", "es", "fr", "ru", "ja", "zh")) {
            boolean zh = id.equals("zh");
            String file = "dicts/" + id + (zh ? ".t9p" : id.equals("ja") ? ".t9j" : ".t9d");
            Set<String> keys = new LinkedHashSet<>(List.of("", "0", "94", "64626", "99999999999"));
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(assets.open(file)))) {
                in.skipNBytes(4);
                if (zh) {
                    int count = in.readInt();
                    for (int i = 0; i < count; i++) {
                        int len = in.readUnsignedByte(), py = in.readUnsignedByte(), n = in.readUnsignedShort();
                        keys.add(new String(in.readNBytes(len), StandardCharsets.UTF_8));
                        in.skipNBytes(py);
                        for (int j = 0; j < n; j++) in.skipNBytes(in.readUnsignedByte() + 2);
                    }
                    rows(in, true, keys);
                }
                rows(in, zh, keys);
                if (in.read() >= 0) throw new IOException("unexpected data");
            }
            if (zh) {
                PinyinEngine pinyin = PinyinEngine.load(assets, file);
                for (String key : keys) {
                    PinyinEngine.Result r = pinyin.query(key, null, freq, false);
                    emit(r);
                    if (!r.syllables.isEmpty()) emit(pinyin.query(key, r.syllables.get(0), freq, true));
                }
            } else {
                T9WordDict dict = T9WordDict.load(assets, id, file);
                for (String key : keys) {
                    System.out.println(dict.query(key, freq, true, 18));
                    System.out.println(dict.query(key, freq, false, 16));
                    queries += 2;
                }
            }
        }
        System.err.println(queries + " dictionary queries");
    }
}
JAVA
javac -encoding UTF-8 -d "$out" "$out"/*.java java/cc/jaxy/oos/ime/{PinyinEngine,T9WordDict,PackedDictionary}.java
actual=$(java -Xmx32m -Dfile.encoding=UTF-8 -cp "$out" cc.jaxy.oos.ime.DictionaryCheck | sha256sum | cut -d ' ' -f 1)
echo "Dictionary output $actual"
test "$actual" = 1430226d702922bf8c4f9de6519f1663c5e9075defdf45a655c4a6bc37299f4a
