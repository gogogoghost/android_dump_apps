package cc.jaxy.oos.browser;

import android.text.Html;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Zero-WebView ultra-light HTML text & link extractor (~15 MB RAM fast reader mode). */
final class ReaderParser {
    static final class Page {
        final String finalUrl;
        final String title;
        final String body;
        final List<BookmarkStore.Entry> links;

        Page(String finalUrl, String title, String body, List<BookmarkStore.Entry> links) {
            this.finalUrl = finalUrl;
            this.title = title;
            this.body = body;
            this.links = links;
        }
    }

    private static final Pattern STRIP_BLOCKS = Pattern.compile(
            "(?is)<(script|style|noscript|svg|iframe|nav|footer|header|form)[^>]*>.*?</\\1>");
    private static final Pattern TITLE_PAT = Pattern.compile("(?is)<title[^>]*>(.*?)</title>");
    private static final Pattern LINK_PAT = Pattern.compile(
            "(?is)<a\\s+[^>]*href\\s*=\\s*[\"']([^\"'#][^\"']*)[\"'][^>]*>(.*?)</a>");
    private static final Pattern BLOCK_TAGS = Pattern.compile(
            "(?i)</?(p|div|br|li|h[1-6]|tr|blockquote|article|section)[^>]*>");
    private static final Pattern ALL_TAGS = Pattern.compile("(?s)<[^>]+>");
    private static final Pattern CHARSET_PAT = Pattern.compile("(?i)charset\\s*=\\s*[\"']?([a-z0-9_\\-]+)");

    static Page fetch(String rawUrl) throws Exception {
        URL url = new URL(rawUrl);
        HttpURLConnection conn = null;
        int redirects = 0;
        while (redirects < 5) {
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(12000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 8.1.0; Nokia 8110 4G) AppleWebKit/537.36 Chrome/138.0 Mobile Safari/537.36");
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.5");
            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null) break;
                url = new URL(url, loc);
                redirects++;
                continue;
            }
            break;
        }
        try {
            InputStream in = conn.getResponseCode() >= 400 ? conn.getErrorStream() : conn.getInputStream();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            if (in != null) {
                byte[] chunk = new byte[8192];
                int n;
                int total = 0;
                while ((n = in.read(chunk)) > 0 && total < 512 * 1024) {
                    buf.write(chunk, 0, n);
                    total += n;
                }
                in.close();
            }
            byte[] bytes = buf.toByteArray();
            Charset cs = detectCharset(conn.getContentType(), bytes);
            String html = new String(bytes, cs);
            return parseHtml(url.toString(), html);
        } finally {
            conn.disconnect();
        }
    }

    static Page parseHtml(String baseUrl, String html) {
        String title = baseUrl;
        Matcher tm = TITLE_PAT.matcher(html);
        if (tm.find()) {
            String t = decodeEntities(ALL_TAGS.matcher(tm.group(1)).replaceAll("")).trim();
            if (!t.isEmpty()) title = t;
        }

        String cleaned = STRIP_BLOCKS.matcher(html).replaceAll(" ");

        // Extract deduplicated clickable links before stripping tags
        Map<String, BookmarkStore.Entry> linkMap = new LinkedHashMap<>();
        Matcher lm = LINK_PAT.matcher(cleaned);
        URL base = null;
        try { base = new URL(baseUrl); } catch (Exception ignored) { }
        while (lm.find() && linkMap.size() < 40) {
            String href = decodeEntities(lm.group(1)).trim();
            if (href.startsWith("javascript:") || href.startsWith("mailto:") || href.startsWith("tel:")) {
                continue;
            }
            String label = decodeEntities(ALL_TAGS.matcher(lm.group(2)).replaceAll(" "))
                    .replaceAll("\\s+", " ").trim();
            if (label.length() < 2) continue;
            if (label.length() > 42) label = label.substring(0, 42) + "...";
            try {
                String abs = base != null ? new URL(base, href).toString() : href;
                if (abs.startsWith("http") && !linkMap.containsKey(abs)) {
                    linkMap.put(abs, new BookmarkStore.Entry(label, abs));
                }
            } catch (Exception ignored) { }
        }

        String withBreaks = BLOCK_TAGS.matcher(cleaned).replaceAll("\n");
        String plain = decodeEntities(ALL_TAGS.matcher(withBreaks).replaceAll(" "));
        StringBuilder body = new StringBuilder();
        for (String line : plain.split("\n")) {
            String s = line.replaceAll("[ \\t\\r]+", " ").trim();
            if (s.isEmpty()) continue;
            if (body.length() > 0) body.append("\n\n");
            body.append(s);
            if (body.length() > 32000) break;
        }
        return new Page(baseUrl, title, body.length() == 0 ? "(Empty page)" : body.toString(),
                new ArrayList<>(linkMap.values()));
    }

    private static Charset detectCharset(String contentType, byte[] bytes) {
        if (contentType != null) {
            Matcher m = CHARSET_PAT.matcher(contentType);
            if (m.find()) {
                try { return Charset.forName(m.group(1)); } catch (Exception ignored) { }
            }
        }
        int headLen = Math.min(bytes.length, 4096);
        String head = new String(bytes, 0, headLen, StandardCharsets.ISO_8859_1);
        Matcher m = CHARSET_PAT.matcher(head);
        if (m.find()) {
            String name = m.group(1).toLowerCase(Locale.ROOT);
            if ("gb2312".equals(name) || "gbk".equals(name)) name = "GB18030";
            try { return Charset.forName(name); } catch (Exception ignored) { }
        }
        return StandardCharsets.UTF_8;
    }

    private static String decodeEntities(String s) {
        return Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString();
    }
}
