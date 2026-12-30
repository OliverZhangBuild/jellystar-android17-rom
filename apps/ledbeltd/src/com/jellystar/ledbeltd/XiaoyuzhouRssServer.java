package com.jellystar.ledbeltd;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ultra-lightweight localhost (127.0.0.1:8787) Xiaoyuzhou & Chinese Podcast RSS Bridge
 * for Unihertz Jelly Star. Allows official unmodified AntennaPod to subscribe, refresh,
 * and stream/download Chinese podcasts whose feed.xyzfm.space RSS feeds are blocked by
 * Xiaoyuzhou's Tengine IP/UA ACLs.
 */
public final class XiaoyuzhouRssServer {
    public static final int HTTP_PORT = 8787;
    private static final String BASE_URL = "http://127.0.0.1:" + HTTP_PORT;
    private static final String BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 16; Jelly Star) AppleWebKit/537.36 "
        + "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    private static final String QCACHE_PATH = "/data/misc/jellystar_xyz_qcache.properties";
    private static final long FEED_CACHE_TTL_MS = 10 * 60 * 1000L; // 10 min

    private static final Pattern NEXT_DATA_RE = Pattern.compile(
        "<script\\s+id=\"__NEXT_DATA__\"[^>]*>(.*?)</script>", Pattern.DOTALL);
    private static final Pattern XYZ_PID_IN_URL_RE = Pattern.compile(
        "(?:xiaoyuzhoufm\\.com/podcast/|media\\.xyzcdn\\.net/|dts-api\\.xiaoyuzhoufm\\.com/track/)([0-9a-f]{24})");
    private static final Pattern XYZ_EID_IN_URL_RE = Pattern.compile(
        "xiaoyuzhoufm\\.com/episode/([0-9a-f]{24})");
    private static final Pattern APPLE_ID_RE = Pattern.compile(
        "(?:id|/itunes/)(\\d{7,12})");
    private static final Pattern HEX24_RE = Pattern.compile("^[0-9a-f]{24}$");
    private static final Pattern DIGITS_RE = Pattern.compile("^\\d{6,13}$");

    private static final ConcurrentHashMap<String, String> QUERY_TO_CID = new ConcurrentHashMap<>();
    private static final Map<String, CachedFeed> FEED_CACHE = Collections.synchronizedMap(
        new LinkedHashMap<String, CachedFeed>(32, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, CachedFeed> eldest) {
                return size() > 24;
            }
        });

    private static final class CachedFeed {
        final byte[] xmlBytes;
        final long createdAt;

        CachedFeed(byte[] xmlBytes) {
            this.xmlBytes = xmlBytes;
            this.createdAt = System.currentTimeMillis();
        }

        boolean isFresh() {
            return (System.currentTimeMillis() - createdAt) < FEED_CACHE_TTL_MS;
        }
    }

    private static final class EpisodeItem {
        String guid;
        String title;
        String description;
        String audioUrl;
        String mimeType;
        long byteLength;
        long durationSec;
        Instant pubInstant;
        String imageUrl;
        String link;
    }

    private static final class PodcastChannel {
        String title = "Podcast";
        String author = "";
        String description = "";
        String imageUrl = "";
        String link = "https://www.xiaoyuzhoufm.com";
        String selfUrl = BASE_URL;
        final LinkedHashMap<String, EpisodeItem> episodes = new LinkedHashMap<>();
    }

    public static void startAsync() {
        Thread t = new Thread(() -> {
            try {
                runServer();
            } catch (Throwable e) {
                System.err.println("xyzrssd: fatal server error: " + e.getMessage());
            }
        }, "jellystar-xyzrssd");
        t.setDaemon(true);
        t.start();
    }

    public static void main(String[] args) throws Exception {
        runServer();
    }

    public static void runServer() throws Exception {
        loadQueryCache();
        ExecutorService pool = Executors.newFixedThreadPool(4);
        InetAddress lo = InetAddress.getByAddress(new byte[]{127, 0, 0, 1});
        while (true) {
            try (ServerSocket ss = new ServerSocket()) {
                ss.setReuseAddress(true);
                ss.bind(new InetSocketAddress(lo, HTTP_PORT), 32);
                System.out.println("xyzrssd: listening on " + BASE_URL);
                while (true) {
                    try {
                        final Socket client = ss.accept();
                        pool.execute(() -> handleClient(client));
                    } catch (IOException acceptErr) {
                        System.err.println("xyzrssd: accept err: " + acceptErr.getMessage());
                        if (ss.isClosed()) break;
                    }
                }
            } catch (Throwable bindErr) {
                System.err.println("xyzrssd: bind/loop err: " + bindErr.getMessage());
                Thread.sleep(2000);
            }
        }
    }

    private static synchronized void loadQueryCache() {
        File f = new File(QCACHE_PATH);
        if (!f.exists()) return;
        Properties p = new Properties();
        try (FileInputStream fis = new FileInputStream(f)) {
            p.load(fis);
            for (String name : p.stringPropertyNames()) {
                QUERY_TO_CID.put(name, p.getProperty(name));
            }
        } catch (Exception ignored) {}
    }

    private static synchronized void saveQueryCache() {
        Properties p = new Properties();
        p.putAll(QUERY_TO_CID);
        File tmp = new File(QCACHE_PATH + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            p.store(fos, "JellyStar Xiaoyuzhou RSS query cache");
            fos.getFD().sync();
            tmp.renameTo(new File(QCACHE_PATH));
        } catch (Exception ignored) {}
    }

    private static void handleClient(Socket sock) {
        try (Socket s = sock) {
            s.setSoTimeout(15000);
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();

            String reqLine = readLine(in);
            if (reqLine == null || reqLine.isEmpty()) return;
            // Drain headers until empty line
            while (true) {
                String hdr = readLine(in);
                if (hdr == null || hdr.isEmpty()) break;
            }

            String[] parts = reqLine.split(" ");
            if (parts.length < 2) return;
            String method = parts[0].toUpperCase(Locale.US);
            boolean headOnly = "HEAD".equals(method);
            if (!"GET".equals(method) && !headOnly) {
                sendResponse(out, 405, "Method Not Allowed", "text/plain; charset=utf-8",
                    "Method Not Allowed\n".getBytes(StandardCharsets.UTF_8), headOnly);
                return;
            }

            String rawTarget = parts[1];
            int qIdx = rawTarget.indexOf('?');
            String rawPath = (qIdx >= 0) ? rawTarget.substring(0, qIdx) : rawTarget;
            String rawQuery = (qIdx >= 0) ? rawTarget.substring(qIdx + 1) : "";
            Map<String, String> queryMap = parseQuery(rawQuery);
            boolean forceRefresh = "1".equals(queryMap.get("refresh"));

            if ("/".equals(rawPath) || "/index.html".equals(rawPath)) {
                byte[] html = buildHomeHtml().getBytes(StandardCharsets.UTF_8);
                sendResponse(out, 200, "OK", "text/html; charset=utf-8", html, headOnly);
                return;
            }
            if ("/health".equals(rawPath)) {
                byte[] body = "OK jellystar-xyzrssd 1.0\n".getBytes(StandardCharsets.UTF_8);
                sendResponse(out, 200, "OK", "text/plain; charset=utf-8", body, headOnly);
                return;
            }
            if ("/api/search".equals(rawPath)) {
                String q = queryMap.getOrDefault("q", "").trim();
                byte[] json = handleSearchApi(q).getBytes(StandardCharsets.UTF_8);
                sendResponse(out, 200, "OK", "application/json; charset=utf-8", json, headOnly);
                return;
            }
            if ("/opml".equals(rawPath)) {
                String cids = queryMap.getOrDefault("cids", "1886608850,1711052890,1860842507");
                byte[] opml = buildOpml(cids).getBytes(StandardCharsets.UTF_8);
                sendResponse(out, 200, "OK", "text/x-opml; charset=utf-8", opml, headOnly);
                return;
            }

            // RSS routes:
            //   /itunes/<cid>
            //   /xyz/<pid>
            //   /q/<keyword>  or /q?name=<keyword>
            //   /url/<raw-url> or /rss?url=<raw-url>
            byte[] rssBytes = null;
            if (rawPath.startsWith("/itunes/")) {
                String cid = cleanSegment(rawPath.substring("/itunes/".length()));
                if (DIGITS_RE.matcher(cid).matches()) {
                    rssBytes = getOrBuildItunesFeed(cid, BASE_URL + "/itunes/" + cid, forceRefresh);
                }
            } else if (rawPath.startsWith("/xyz/")) {
                String pid = cleanSegment(rawPath.substring("/xyz/".length())).toLowerCase(Locale.US);
                if (HEX24_RE.matcher(pid).matches()) {
                    rssBytes = getOrBuildXyzFeed(pid, BASE_URL + "/xyz/" + pid, forceRefresh);
                }
            } else if (rawPath.equals("/q") || rawPath.startsWith("/q/")) {
                String kw = rawPath.startsWith("/q/")
                    ? urlDecode(rawPath.substring("/q/".length())).trim()
                    : queryMap.getOrDefault("name", queryMap.getOrDefault("q", "")).trim();
                if (!kw.isEmpty()) {
                    String selfUrl = BASE_URL + "/q/" + urlEncode(kw);
                    rssBytes = getOrBuildQueryFeed(kw, selfUrl, forceRefresh);
                }
            } else if (rawPath.startsWith("/url/") || rawPath.equals("/rss")) {
                String targetUrl = rawPath.startsWith("/url/")
                    ? urlDecode(rawPath.substring("/url/".length())).trim()
                    : queryMap.getOrDefault("url", "").trim();
                if (!targetUrl.isEmpty()) {
                    rssBytes = resolveArbitraryUrlToFeed(targetUrl, forceRefresh);
                }
            }

            if (rssBytes == null) {
                byte[] err = "404 Podcast Not Found\n".getBytes(StandardCharsets.UTF_8);
                sendResponse(out, 404, "Not Found", "text/plain; charset=utf-8", err, headOnly);
                return;
            }
            sendResponse(out, 200, "OK", "application/rss+xml; charset=utf-8", rssBytes, headOnly);
        } catch (Exception e) {
            System.err.println("xyzrssd: request err: " + e.getMessage());
        }
    }

    private static String cleanSegment(String s) {
        String d = urlDecode(s).trim();
        int sl = d.indexOf('/');
        if (sl >= 0) d = d.substring(0, sl);
        if (d.endsWith(".xml") || d.endsWith(".rss")) {
            d = d.substring(0, d.length() - 4);
        }
        return d;
    }

    private static byte[] resolveArbitraryUrlToFeed(String targetUrl, boolean forceRefresh) throws Exception {
        Matcher mPid = XYZ_PID_IN_URL_RE.matcher(targetUrl);
        if (mPid.find()) {
            String pid = mPid.group(1);
            return getOrBuildXyzFeed(pid, BASE_URL + "/xyz/" + pid, forceRefresh);
        }
        Matcher mEid = XYZ_EID_IN_URL_RE.matcher(targetUrl);
        if (mEid.find()) {
            String eid = mEid.group(1);
            String pid = fetchPidFromXyzEpisode(eid);
            if (pid != null) {
                return getOrBuildXyzFeed(pid, BASE_URL + "/xyz/" + pid, forceRefresh);
            }
        }
        Matcher mApple = APPLE_ID_RE.matcher(targetUrl);
        if (mApple.find()) {
            String cid = mApple.group(1);
            return getOrBuildItunesFeed(cid, BASE_URL + "/itunes/" + cid, forceRefresh);
        }
        if (HEX24_RE.matcher(targetUrl).matches()) {
            return getOrBuildXyzFeed(targetUrl, BASE_URL + "/xyz/" + targetUrl, forceRefresh);
        }
        if (DIGITS_RE.matcher(targetUrl).matches()) {
            return getOrBuildItunesFeed(targetUrl, BASE_URL + "/itunes/" + targetUrl, forceRefresh);
        }
        return getOrBuildQueryFeed(targetUrl, BASE_URL + "/q/" + urlEncode(targetUrl), forceRefresh);
    }

    private static byte[] getOrBuildQueryFeed(String keyword, String selfUrl, boolean forceRefresh) throws Exception {
        String key = keyword.toLowerCase(Locale.ROOT);
        String cid = QUERY_TO_CID.get(key);
        if (cid == null || forceRefresh) {
            cid = searchBestItunesCid(keyword);
            if (cid != null) {
                QUERY_TO_CID.put(key, cid);
                saveQueryCache();
            }
        }
        if (cid == null) return null;
        return getOrBuildItunesFeed(cid, selfUrl, forceRefresh);
    }

    private static String searchBestItunesCid(String keyword) throws Exception {
        String u = "https://itunes.apple.com/search?media=podcast&country=CN&limit=6&term=" + urlEncode(keyword);
        JSONObject root = new JSONObject(httpGetString(u, 10000));
        JSONArray arr = root.optJSONArray("results");
        if (arr == null || arr.length() == 0) return null;
        String normKw = keyword.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            String name = o.optString("collectionName", "").replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
            if (name.equals(normKw) || name.contains(normKw)) {
                long id = o.optLong("collectionId", 0);
                if (id > 0) return Long.toString(id);
            }
        }
        long firstId = arr.getJSONObject(0).optLong("collectionId", 0);
        return (firstId > 0) ? Long.toString(firstId) : null;
    }

    private static byte[] getOrBuildItunesFeed(String cid, String selfUrl, boolean forceRefresh) throws Exception {
        String cacheKey = "itunes:" + cid + ":" + selfUrl;
        if (!forceRefresh) {
            CachedFeed cf = FEED_CACHE.get(cacheKey);
            if (cf != null && cf.isFresh()) return cf.xmlBytes;
        }

        String lookupUrl = "https://itunes.apple.com/lookup?id=" + cid
            + "&country=CN&media=podcast&entity=podcastEpisode&limit=200";
        JSONObject root = new JSONObject(httpGetString(lookupUrl, 12000));
        JSONArray results = root.optJSONArray("results");
        if (results == null || results.length() == 0) return null;

        PodcastChannel ch = new PodcastChannel();
        ch.selfUrl = selfUrl;
        String detectedPid = null;

        JSONObject meta = results.getJSONObject(0);
        ch.title = meta.optString("collectionName", "Podcast");
        ch.author = meta.optString("artistName", ch.title);
        ch.imageUrl = meta.optString("artworkUrl600", meta.optString("artworkUrl100", ""));
        ch.link = meta.optString("collectionViewUrl", "https://www.xiaoyuzhoufm.com");
        ch.description = ch.title + " · " + ch.author;

        List<EpisodeItem> itunesEps = new ArrayList<>();
        for (int i = 1; i < results.length(); i++) {
            JSONObject eo = results.getJSONObject(i);
            String epUrl = eo.optString("episodeUrl", "");
            if (epUrl.isEmpty()) continue;
            if (detectedPid == null) {
                Matcher m = XYZ_PID_IN_URL_RE.matcher(epUrl);
                if (m.find()) detectedPid = m.group(1);
            }
            EpisodeItem item = new EpisodeItem();
            item.guid = eo.optString("episodeGuid", eo.optString("trackId", epUrl));
            item.title = eo.optString("trackName", "Episode");
            item.description = eo.optString("description", eo.optString("shortDescription", ""));
            item.audioUrl = preferDirectXyzCdn(epUrl);
            item.mimeType = inferMimeType(eo.optString("episodeContentType", ""),
                eo.optString("episodeFileExtension", ""), item.audioUrl);
            item.byteLength = 0L;
            long ms = eo.optLong("trackTimeMillis", 0L);
            item.durationSec = (ms > 0) ? (ms / 1000L) : 0L;
            item.pubInstant = parseIsoInstant(eo.optString("releaseDate", ""));
            item.imageUrl = eo.optString("artworkUrl600", ch.imageUrl);
            item.link = (detectedPid != null && HEX24_RE.matcher(item.guid).matches())
                ? ("https://www.xiaoyuzhoufm.com/episode/" + item.guid)
                : eo.optString("trackViewUrl", ch.link);
            itunesEps.add(item);
        }

        // Enrich with live Xiaoyuzhou __NEXT_DATA__ (latest real-time episodes + full untruncated shownotes!)
        if (detectedPid != null) {
            ch.link = "https://www.xiaoyuzhoufm.com/podcast/" + detectedPid;
            try {
                enrichFromXiaoyuzhouPage(detectedPid, ch);
            } catch (Exception e) {
                System.err.println("xyzrssd: xyz enrich non-fatal (" + detectedPid + "): " + e.getMessage());
            }
        }

        // Merge iTunes up-to-200 historical episodes without overwriting richer Xiaoyuzhou entries
        for (EpisodeItem ie : itunesEps) {
            EpisodeItem existing = ch.episodes.get(ie.guid);
            if (existing == null) {
                ch.episodes.put(ie.guid, ie);
            } else {
                if ((existing.description == null || existing.description.length() < ie.description.length())
                        && ie.description != null) {
                    existing.description = ie.description;
                }
                if (existing.durationSec <= 0 && ie.durationSec > 0) {
                    existing.durationSec = ie.durationSec;
                }
            }
        }

        byte[] xml = renderRssXml(ch).getBytes(StandardCharsets.UTF_8);
        FEED_CACHE.put(cacheKey, new CachedFeed(xml));
        return xml;
    }

    private static byte[] getOrBuildXyzFeed(String pid, String selfUrl, boolean forceRefresh) throws Exception {
        String cacheKey = "xyz:" + pid + ":" + selfUrl;
        if (!forceRefresh) {
            CachedFeed cf = FEED_CACHE.get(cacheKey);
            if (cf != null && cf.isFresh()) return cf.xmlBytes;
        }

        PodcastChannel ch = new PodcastChannel();
        ch.selfUrl = selfUrl;
        ch.link = "https://www.xiaoyuzhoufm.com/podcast/" + pid;
        if (!enrichFromXiaoyuzhouPage(pid, ch)) {
            return null;
        }

        // Also check if iTunes CN mirrors this exact Xiaoyuzhou pid so we get up to 200 historical episodes!
        try {
            String searchUrl = "https://itunes.apple.com/search?media=podcast&country=CN&limit=4&term="
                + urlEncode(ch.title);
            JSONObject sr = new JSONObject(httpGetString(searchUrl, 8000));
            JSONArray sarr = sr.optJSONArray("results");
            if (sarr != null) {
                for (int i = 0; i < sarr.length(); i++) {
                    JSONObject cand = sarr.getJSONObject(i);
                    long cid = cand.optLong("collectionId", 0);
                    if (cid <= 0) continue;
                    String lu = "https://itunes.apple.com/lookup?id=" + cid
                        + "&country=CN&media=podcast&entity=podcastEpisode&limit=200";
                    JSONObject lr = new JSONObject(httpGetString(lu, 10000));
                    JSONArray larr = lr.optJSONArray("results");
                    if (larr == null || larr.length() < 2) continue;
                    String firstEpUrl = larr.getJSONObject(1).optString("episodeUrl", "");
                    if (!firstEpUrl.contains(pid)) continue;
                    for (int j = 1; j < larr.length(); j++) {
                        JSONObject eo = larr.getJSONObject(j);
                        String epUrl = eo.optString("episodeUrl", "");
                        if (epUrl.isEmpty()) continue;
                        String guid = eo.optString("episodeGuid", eo.optString("trackId", epUrl));
                        if (ch.episodes.containsKey(guid)) continue;
                        EpisodeItem item = new EpisodeItem();
                        item.guid = guid;
                        item.title = eo.optString("trackName", "Episode");
                        item.description = eo.optString("description", "");
                        item.audioUrl = preferDirectXyzCdn(epUrl);
                        item.mimeType = inferMimeType(eo.optString("episodeContentType", ""),
                            eo.optString("episodeFileExtension", ""), item.audioUrl);
                        item.byteLength = 0L;
                        long ms = eo.optLong("trackTimeMillis", 0L);
                        item.durationSec = (ms > 0) ? (ms / 1000L) : 0L;
                        item.pubInstant = parseIsoInstant(eo.optString("releaseDate", ""));
                        item.imageUrl = eo.optString("artworkUrl600", ch.imageUrl);
                        item.link = HEX24_RE.matcher(guid).matches()
                            ? ("https://www.xiaoyuzhoufm.com/episode/" + guid)
                            : ch.link;
                        ch.episodes.put(guid, item);
                    }
                    break;
                }
            }
        } catch (Exception ignored) {}

        byte[] xml = renderRssXml(ch).getBytes(StandardCharsets.UTF_8);
        FEED_CACHE.put(cacheKey, new CachedFeed(xml));
        return xml;
    }

    private static boolean enrichFromXiaoyuzhouPage(String pid, PodcastChannel ch) throws Exception {
        String html = httpGetString("https://www.xiaoyuzhoufm.com/podcast/" + pid, 9000);
        Matcher m = NEXT_DATA_RE.matcher(html);
        if (!m.find()) return false;
        JSONObject nd = new JSONObject(m.group(1));
        JSONObject pod = nd.optJSONObject("props") != null
            ? nd.getJSONObject("props").optJSONObject("pageProps") != null
                ? nd.getJSONObject("props").getJSONObject("pageProps").optJSONObject("podcast")
                : null
            : null;
        if (pod == null) return false;

        String title = pod.optString("title", "");
        if (!title.isEmpty()) ch.title = title;

        String author = pod.optString("author", "");
        if (author.isEmpty()) {
            JSONArray pcs = pod.optJSONArray("podcasters");
            if (pcs != null && pcs.length() > 0) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < pcs.length(); i++) {
                    String nick = pcs.getJSONObject(i).optString("nickname", "");
                    if (!nick.isEmpty()) {
                        if (sb.length() > 0) sb.append(" / ");
                        sb.append(nick);
                    }
                }
                author = sb.toString();
            }
        }
        if (!author.isEmpty()) ch.author = author;

        String desc = pod.optString("description", "");
        if (desc.isEmpty()) desc = pod.optString("brief", "");
        if (!desc.isEmpty()) ch.description = desc;

        JSONObject img = pod.optJSONObject("image");
        if (img != null) {
            String pic = img.optString("picUrl", img.optString("largePicUrl", ""));
            if (!pic.isEmpty()) ch.imageUrl = pic;
        }

        JSONArray eps = pod.optJSONArray("episodes");
        if (eps != null) {
            for (int i = 0; i < eps.length(); i++) {
                JSONObject eo = eps.getJSONObject(i);
                String eid = eo.optString("eid", "");
                JSONObject enc = eo.optJSONObject("enclosure");
                JSONObject media = eo.optJSONObject("media");
                String audioUrl = (enc != null) ? enc.optString("url", "") : "";
                if (audioUrl.isEmpty() && media != null && media.optJSONObject("source") != null) {
                    audioUrl = media.getJSONObject("source").optString("url", "");
                }
                if (audioUrl.isEmpty()) continue;

                EpisodeItem item = new EpisodeItem();
                item.guid = eid.isEmpty() ? audioUrl : eid;
                item.title = eo.optString("title", "Episode");
                String sn = eo.optString("shownotes", "");
                String ed = eo.optString("description", "");
                item.description = (sn != null && sn.length() >= ed.length() && !sn.isEmpty()) ? sn : ed;
                item.audioUrl = audioUrl;
                String mime = (media != null) ? media.optString("mimeType", "") : "";
                item.mimeType = inferMimeType(mime, "", audioUrl);
                item.byteLength = (media != null) ? media.optLong("size", 0L) : 0L;
                item.durationSec = eo.optLong("duration", 0L);
                item.pubInstant = parseIsoInstant(eo.optString("pubDate", ""));
                JSONObject eimg = eo.optJSONObject("image");
                item.imageUrl = (eimg != null && !eimg.optString("picUrl", "").isEmpty())
                    ? eimg.optString("picUrl")
                    : ch.imageUrl;
                item.link = eid.isEmpty() ? ch.link : ("https://www.xiaoyuzhoufm.com/episode/" + eid);
                ch.episodes.put(item.guid, item);
            }
        }
        return true;
    }

    private static String fetchPidFromXyzEpisode(String eid) {
        try {
            String html = httpGetString("https://www.xiaoyuzhoufm.com/episode/" + eid, 9000);
            Matcher m = NEXT_DATA_RE.matcher(html);
            if (!m.find()) return null;
            JSONObject nd = new JSONObject(m.group(1));
            JSONObject ep = nd.getJSONObject("props").getJSONObject("pageProps").optJSONObject("episode");
            if (ep == null) return null;
            String pid = ep.optString("pid", "");
            if (HEX24_RE.matcher(pid).matches()) return pid;
            JSONObject pod = ep.optJSONObject("podcast");
            if (pod != null && HEX24_RE.matcher(pod.optString("pid", "")).matches()) {
                return pod.optString("pid");
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static String preferDirectXyzCdn(String url) {
        int idx = url.indexOf("/media.xyzcdn.net/");
        if (idx >= 0) {
            return "https://" + url.substring(idx + 1);
        }
        return url;
    }

    private static String inferMimeType(String contentType, String ext, String url) {
        String ct = (contentType == null) ? "" : contentType.trim().toLowerCase(Locale.US);
        if (ct.startsWith("audio/")) return ct;
        String lower = ((ext == null ? "" : ext) + " " + (url == null ? "" : url)).toLowerCase(Locale.US);
        if (lower.contains(".mp3")) return "audio/mpeg";
        if (lower.contains(".ogg") || lower.contains(".opus")) return "audio/ogg";
        if (lower.contains(".aac")) return "audio/aac";
        return "audio/mp4";
    }

    private static Instant parseIsoInstant(String s) {
        if (s == null || s.isEmpty()) return Instant.now();
        try {
            return Instant.parse(s);
        } catch (Exception ignored) {}
        try {
            return OffsetDateTime.parse(s).toInstant();
        } catch (Exception ignored) {}
        return Instant.now();
    }

    private static String formatRfc1123(Instant inst) {
        ZonedDateTime zdt = ZonedDateTime.ofInstant(inst != null ? inst : Instant.now(), ZoneOffset.UTC);
        return DateTimeFormatter.RFC_1123_DATE_TIME.format(zdt);
    }

    private static String renderRssXml(PodcastChannel ch) {
        List<EpisodeItem> list = new ArrayList<>(ch.episodes.values());
        list.sort(Comparator.comparing((EpisodeItem e) -> e.pubInstant != null ? e.pubInstant : Instant.EPOCH).reversed());

        StringBuilder sb = new StringBuilder(Math.max(8192, list.size() * 768));
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<rss version=\"2.0\" ")
          .append("xmlns:itunes=\"http://www.itunes.com/dtds/podcast-1.0.dtd\" ")
          .append("xmlns:content=\"http://purl.org/rss/1.0/modules/content/\" ")
          .append("xmlns:atom=\"http://www.w3.org/2005/Atom\">\n");
        sb.append("<channel>\n");
        sb.append("  <title>").append(xmlEsc(ch.title)).append("</title>\n");
        sb.append("  <link>").append(xmlEsc(ch.link)).append("</link>\n");
        sb.append("  <atom:link href=\"").append(xmlEsc(ch.selfUrl))
          .append("\" rel=\"self\" type=\"application/rss+xml\"/>\n");
        sb.append("  <language>zh-CN</language>\n");
        sb.append("  <itunes:author>").append(xmlEsc(ch.author)).append("</itunes:author>\n");
        sb.append("  <description>").append(cdata(ch.description)).append("</description>\n");
        if (ch.imageUrl != null && !ch.imageUrl.isEmpty()) {
            sb.append("  <itunes:image href=\"").append(xmlEsc(ch.imageUrl)).append("\"/>\n");
            sb.append("  <image>\n")
              .append("    <url>").append(xmlEsc(ch.imageUrl)).append("</url>\n")
              .append("    <title>").append(xmlEsc(ch.title)).append("</title>\n")
              .append("    <link>").append(xmlEsc(ch.link)).append("</link>\n")
              .append("  </image>\n");
        }

        for (EpisodeItem ep : list) {
            String descHtml = formatShownotesHtml(ep.description);
            sb.append("  <item>\n");
            sb.append("    <title>").append(xmlEsc(ep.title)).append("</title>\n");
            sb.append("    <guid isPermaLink=\"false\">").append(xmlEsc(ep.guid)).append("</guid>\n");
            if (ep.link != null && !ep.link.isEmpty()) {
                sb.append("    <link>").append(xmlEsc(ep.link)).append("</link>\n");
            }
            sb.append("    <pubDate>").append(xmlEsc(formatRfc1123(ep.pubInstant))).append("</pubDate>\n");
            sb.append("    <description>").append(cdata(descHtml)).append("</description>\n");
            sb.append("    <content:encoded>").append(cdata(descHtml)).append("</content:encoded>\n");
            sb.append("    <enclosure url=\"").append(xmlEsc(ep.audioUrl))
              .append("\" length=\"").append(Math.max(0L, ep.byteLength))
              .append("\" type=\"").append(xmlEsc(ep.mimeType)).append("\"/>\n");
            if (ep.durationSec > 0) {
                sb.append("    <itunes:duration>").append(ep.durationSec).append("</itunes:duration>\n");
            }
            if (ep.imageUrl != null && !ep.imageUrl.isEmpty()) {
                sb.append("    <itunes:image href=\"").append(xmlEsc(ep.imageUrl)).append("\"/>\n");
            }
            sb.append("  </item>\n");
        }

        sb.append("</channel>\n</rss>\n");
        return sb.toString();
    }

    private static String formatShownotesHtml(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String clean = stripInvalidXmlChars(raw);
        // If already HTML (<p>, <br>, <div>), keep as-is; otherwise convert newlines to <br/>
        if (clean.contains("<p") || clean.contains("<br") || clean.contains("<div")) {
            return clean;
        }
        return xmlEsc(clean).replace("\r\n", "<br/>").replace("\n", "<br/>");
    }

    private static String stripInvalidXmlChars(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            if (cp == 0x9 || cp == 0xA || cp == 0xD
                    || (cp >= 0x20 && cp <= 0xD7FF)
                    || (cp >= 0xE000 && cp <= 0xFFFD)
                    || (cp >= 0x10000 && cp <= 0x10FFFF)) {
                out.appendCodePoint(cp);
            }
            i += Character.charCount(cp);
        }
        return out.toString();
    }

    private static String xmlEsc(String s) {
        String clean = stripInvalidXmlChars(s);
        StringBuilder sb = new StringBuilder(clean.length() + 16);
        for (int i = 0; i < clean.length(); i++) {
            char c = clean.charAt(i);
            switch (c) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                case '\'': sb.append("&apos;"); break;
                default: sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String cdata(String s) {
        String clean = stripInvalidXmlChars(s);
        return "<![CDATA[" + clean.replace("]]>", "]]]]><![CDATA[>") + "]]>";
    }

    private static String handleSearchApi(String q) {
        try {
            JSONArray items = new JSONArray();
            if (q.isEmpty()) {
                return new JSONObject().put("items", items).toString();
            }

            // Direct Xiaoyuzhou podcast or episode link
            Matcher mPid = XYZ_PID_IN_URL_RE.matcher(q);
            String pid = mPid.find() ? mPid.group(1) : (HEX24_RE.matcher(q).matches() ? q : null);
            if (pid == null) {
                Matcher mEid = XYZ_EID_IN_URL_RE.matcher(q);
                if (mEid.find()) pid = fetchPidFromXyzEpisode(mEid.group(1));
            }
            if (pid != null) {
                PodcastChannel ch = new PodcastChannel();
                if (enrichFromXiaoyuzhouPage(pid, ch)) {
                    JSONObject o = new JSONObject();
                    o.put("title", ch.title);
                    o.put("author", ch.author);
                    o.put("artwork", ch.imageUrl);
                    o.put("count", ch.episodes.size());
                    o.put("source", "小宇宙直连");
                    o.put("rssUrl", BASE_URL + "/xyz/" + pid);
                    items.put(o);
                    return new JSONObject().put("items", items).toString();
                }
            }

            // Apple Podcasts link / ID or general keyword search
            String searchUrl;
            Matcher mApple = APPLE_ID_RE.matcher(q);
            if (mApple.find()) {
                searchUrl = "https://itunes.apple.com/lookup?country=CN&id=" + mApple.group(1);
            } else {
                searchUrl = "https://itunes.apple.com/search?media=podcast&country=CN&limit=10&term=" + urlEncode(q);
            }

            JSONObject root = new JSONObject(httpGetString(searchUrl, 10000));
            JSONArray arr = root.optJSONArray("results");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject r = arr.getJSONObject(i);
                    long cid = r.optLong("collectionId", 0);
                    if (cid <= 0) continue;
                    String origFeed = r.optString("feedUrl", "");
                    boolean isXyz = origFeed.contains("xyzfm.space") || origFeed.contains("xiaoyuzhou");
                    JSONObject o = new JSONObject();
                    o.put("title", r.optString("collectionName", ""));
                    o.put("author", r.optString("artistName", ""));
                    o.put("artwork", r.optString("artworkUrl100", ""));
                    o.put("count", r.optInt("trackCount", 0));
                    o.put("source", isXyz ? "小宇宙源 · 已解锁" : "标准播客源");
                    o.put("rssUrl", (isXyz || origFeed.isEmpty())
                        ? (BASE_URL + "/itunes/" + cid)
                        : origFeed);
                    items.put(o);
                }
            }
            return new JSONObject().put("items", items).toString();
        } catch (Exception e) {
            try {
                return new JSONObject().put("error", e.getMessage()).put("items", new JSONArray()).toString();
            } catch (Exception ignored) {
                return "{\"items\":[]}";
            }
        }
    }

    private static String buildOpml(String cidsCsv) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
          .append("<opml version=\"2.0\">\n")
          .append("  <head><title>Jelly Star Chinese Podcasts</title></head>\n")
          .append("  <body>\n");
        for (String part : cidsCsv.split(",")) {
            String cid = part.trim();
            if (!DIGITS_RE.matcher(cid).matches()) continue;
            String title = "Podcast " + cid;
            try {
                JSONObject r = new JSONObject(httpGetString(
                    "https://itunes.apple.com/lookup?country=CN&id=" + cid, 6000));
                JSONArray arr = r.optJSONArray("results");
                if (arr != null && arr.length() > 0) {
                    title = arr.getJSONObject(0).optString("collectionName", title);
                }
            } catch (Exception ignored) {}
            String xmlUrl = BASE_URL + "/itunes/" + cid;
            sb.append("    <outline type=\"rss\" text=\"").append(xmlEsc(title))
              .append("\" title=\"").append(xmlEsc(title))
              .append("\" xmlUrl=\"").append(xmlEsc(xmlUrl)).append("\"/>\n");
        }
        sb.append("  </body>\n</opml>\n");
        return sb.toString();
    }

    private static String buildHomeHtml() {
        return "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\"/>"
            + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,maximum-scale=1\"/>"
            + "<title>小宇宙本地 RSS 桥接 · Jelly Star</title>"
            + "<style>"
            + ":root{color-scheme:dark;font-family:system-ui,-apple-system,sans-serif}"
            + "body{margin:0;padding:12px;background:#0d1014;color:#eef2f6;font-size:14px}"
            + "h1{font-size:16px;margin:2px 0 6px;color:#3ddb84}"
            + ".sub{font-size:12px;color:#93a1b0;margin-bottom:10px;line-height:1.4}"
            + ".bar{display:flex;gap:6px;margin-bottom:12px}"
            + "input{flex:1;min-width:0;padding:9px 10px;border-radius:8px;border:1px solid #28313b;"
            + "background:#161b22;color:#fff;font-size:14px;outline:none}"
            + "input:focus{border-color:#3ddb84}"
            + "button,.btn{padding:8px 11px;border-radius:8px;border:0;background:#3ddb84;color:#06130c;"
            + "font-weight:700;font-size:13px;text-decoration:none;display:inline-block;cursor:pointer;text-align:center}"
            + ".btn-sec{background:#232c36;color:#d6e0ea;font-weight:600}"
            + ".card{background:#151a21;border:1px solid #222a34;border-radius:10px;padding:10px;margin-bottom:8px}"
            + ".row{display:flex;gap:9px;align-items:center}"
            + ".cov{width:44px;height:44px;border-radius:8px;background:#222;object-fit:cover;flex-shrink:0}"
            + ".meta{flex:1;min-width:0}"
            + ".tit{font-weight:700;font-size:14px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}"
            + ".aut{font-size:12px;color:#95a3b3;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}"
            + ".tag{font-size:11px;color:#3ddb84;margin-top:2px}"
            + ".acts{display:flex;gap:6px;margin-top:8px}"
            + ".acts a,.acts button{flex:1;padding:7px 6px;font-size:12px}"
            + ".tip{font-size:11px;color:#7f8c9a;background:#12171d;border-radius:8px;padding:8px;line-height:1.45;margin-top:10px}"
            + "code{color:#8ce9b5;word-break:break-all}"
            + "</style></head><body>"
            + "<h1>小宇宙 → AntennaPod 本地桥</h1>"
            + "<div class=\"sub\">运行于本机 127.0.0.1:8787 · 不改官方 AntennaPod · 自动合并 200 集历史与完整 Shownotes</div>"
            + "<form class=\"bar\" onsubmit=\"doSearch(event)\">"
            + "<input id=\"q\" placeholder=\"搜播客名 或 粘贴小宇宙链接...\" autocomplete=\"off\"/>"
            + "<button type=\"submit\">搜索</button></form>"
            + "<div id=\"res\"></div>"
            + "<div class=\"card\"><div style=\"display:flex;justify-content:space-between;align-items:center;margin-bottom:6px\">"
            + "<span class=\"tit\">精选快捷订阅</span>"
            + "<a class=\"btn btn-sec\" style=\"padding:4px 8px;font-size:11px\" href=\"intent://127.0.0.1:" + HTTP_PORT
            + "/opml#Intent;scheme=http;action=android.intent.action.VIEW;type=text/x-opml;package=de.danoeh.antennapod;end\">一键导入全部 OPML</a></div>"
            + quickItem("老张酱故事", "1886608850")
            + quickItem("独树不成林", "1711052890")
            + quickItem("怪东西Weird History", "1860842507")
            + "</div>"
            + "<div class=\"tip\">也可以直接在 AntennaPod → 添加播客 → 通过 RSS 地址添加，输入：<br/>"
            + "<code>http://127.0.0.1:8787/q/播客名字</code><br/>或 <code>http://127.0.0.1:8787/xyz/小宇宙播客ID</code></div>"
            + "<script>"
            + "function apLink(u){const noProto=u.replace(/^https?:\\/\\//,'');"
            + "return 'intent://'+noProto+'#Intent;scheme=http;action=android.intent.action.VIEW;type=application/rss+xml;package=de.danoeh.antennapod;end';}"
            + "function cp(u,btn){navigator.clipboard.writeText(u);const t=btn.textContent;btn.textContent='已复制';setTimeout(()=>btn.textContent=t,1200);}"
            + "async function doSearch(e){e.preventDefault();const q=document.getElementById('q').value.trim();if(!q)return;"
            + "const box=document.getElementById('res');box.innerHTML='<div class=\"sub\">正在检索...</div>';"
            + "const r=await fetch('/api/search?q='+encodeURIComponent(q));const d=await r.json();"
            + "if(!d.items||!d.items.length){box.innerHTML='<div class=\"card\">未找到匹配播客</div>';return;}"
            + "box.innerHTML=d.items.map(it=>`<div class=\"card\"><div class=\"row\">"
            + "${it.artwork?`<img class=\"cov\" src=\"${it.artwork}\"/>`:''}"
            + "<div class=\"meta\"><div class=\"tit\">${it.title}</div><div class=\"aut\">${it.author||''} ${it.count?('· '+it.count+'集'):''}</div>"
            + "<div class=\"tag\">${it.source}</div></div></div>"
            + "<div class=\"acts\"><a class=\"btn\" href=\"${apLink(it.rssUrl)}\">在 AntennaPod 订阅</a>"
            + "<button class=\"btn btn-sec\" onclick=\"cp('${it.rssUrl}',this)\">复制 RSS</button></div></div>`).join('');}"
            + "</script></body></html>";
    }

    private static String quickItem(String name, String cid) {
        String rss = BASE_URL + "/itunes/" + cid;
        String intent = "intent://127.0.0.1:" + HTTP_PORT + "/itunes/" + cid
            + "#Intent;scheme=http;action=android.intent.action.VIEW;type=application/rss+xml;package=de.danoeh.antennapod;end";
        return "<div style=\"display:flex;justify-content:space-between;align-items:center;padding:6px 0;border-top:1px solid #1f2730\">"
            + "<span style=\"font-size:13px;font-weight:600\">" + xmlEsc(name) + "</span>"
            + "<span style=\"display:flex;gap:5px\">"
            + "<a class=\"btn\" style=\"padding:5px 9px;font-size:12px\" href=\"" + intent + "\">一键订阅</a>"
            + "<button class=\"btn btn-sec\" style=\"padding:5px 8px;font-size:12px\" onclick=\"cp('" + rss + "',this)\">复制</button>"
            + "</span></div>";
    }

    private static String httpGetString(String urlStr, int timeoutMs) throws IOException {
        String cur = urlStr;
        for (int hop = 0; hop < 4; hop++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(cur).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setRequestProperty("User-Agent", BROWSER_UA);
            conn.setRequestProperty("Accept", "text/html,application/json,application/xml;q=0.9,*/*;q=0.8");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
            try {
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.contains("jellow.site")) {
                        throw new IOException("Blocked redirect to " + loc);
                    }
                    cur = new URL(new URL(cur), loc).toString();
                    continue;
                }
                if (code < 200 || code >= 300) {
                    throw new IOException("HTTP " + code + " for " + cur);
                }
                try (InputStream is = conn.getInputStream()) {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream(32768);
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = is.read(buf)) != -1) {
                        bos.write(buf, 0, n);
                    }
                    return bos.toString("UTF-8");
                }
            } finally {
                conn.disconnect();
            }
        }
        throw new IOException("Too many redirects: " + urlStr);
    }

    private static void sendResponse(OutputStream out, int code, String status, String contentType,
                                     byte[] body, boolean headOnly) throws IOException {
        String hdr = "HTTP/1.1 " + code + " " + status + "\r\n"
            + "Content-Type: " + contentType + "\r\n"
            + "Content-Length: " + body.length + "\r\n"
            + "Cache-Control: no-store\r\n"
            + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        if (!headOnly) {
            out.write(body);
        }
        out.flush();
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(128);
        int b;
        boolean gotAny = false;
        while ((b = in.read()) != -1) {
            gotAny = true;
            if (b == '\n') break;
            if (b != '\r') bos.write(b);
            if (bos.size() > 8192) break;
        }
        if (!gotAny && bos.size() == 0) return null;
        return bos.toString("UTF-8");
    }

    private static Map<String, String> parseQuery(String q) {
        Map<String, String> map = new LinkedHashMap<>();
        if (q == null || q.isEmpty()) return map;
        for (String pair : q.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            if (eq >= 0) {
                map.put(urlDecode(pair.substring(0, eq)), urlDecode(pair.substring(eq + 1)));
            } else {
                map.put(urlDecode(pair), "");
            }
        }
        return map;
    }

    private static String urlDecode(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static String urlEncode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return s;
        }
    }
}
