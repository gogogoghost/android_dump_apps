package cc.jaxy.oos.browser;

import android.net.Uri;
import android.webkit.WebResourceResponse;
import java.io.ByteArrayInputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Lightweight domain-suffix ad & tracker blocker to save RAM/CPU on 380 MB feature phones. */
final class AdBlocker {
    private static final byte[] EMPTY = new byte[0];
    private static final Set<String> BLOCKED = new HashSet<>(Arrays.asList(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "google-analytics.com", "googletagmanager.com", "googletagservices.com",
            "adservice.google.com", "pagead2.googlesyndication.com", "adnxs.com",
            "taboola.com", "outbrain.com", "criteo.com", "criteo.net", "pubmatic.com",
            "rubiconproject.com", "openx.net", "scorecardresearch.com", "quantserve.com",
            "amazon-adsystem.com", "moatads.com", "adsafeprotected.com", "casalemedia.com",
            "pos.baidu.com", "cpro.baidu.com", "hm.baidu.com", "cbjs.baidu.com",
            "eclick.baidu.com", "duapps.com", "tanx.com", "mmstat.com", "cnzz.com",
            "umeng.com", "51.la", "gdt.qq.com", "e.qq.com", "l.qq.com", "tajs.qq.com",
            "ad.toutiao.com", "pangolin-sdk-toutiao.com", "pangle.io", "sinajs.cn",
            "sax.sina.com.cn", "admaster.com.cn", "miaozhen.com", "mediav.com",
            "360yield.com", "hotjar.com", "mixpanel.com", "segment.io", "amplitude.com",
            "facebook.net", "ads-twitter.com", "analytics.twitter.com", "bat.bing.com"
    ));

    static boolean isBlocked(Uri uri) {
        if (uri == null) return false;
        String host = uri.getHost();
        if (host == null || host.isEmpty()) return false;
        host = host.toLowerCase(Locale.ROOT);
        if (host.startsWith("ad.") || host.startsWith("ads.") || host.startsWith("adservice.")) {
            return true;
        }
        int dot = 0;
        while (true) {
            if (BLOCKED.contains(host)) return true;
            dot = host.indexOf('.');
            if (dot < 0 || dot + 1 >= host.length()) return false;
            host = host.substring(dot + 1);
        }
    }

    static WebResourceResponse emptyResponse() {
        return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(EMPTY));
    }
}
