package com.jellystar.ledbeltd;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TimeZone;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.SSLException;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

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
    private static final String YTCFG_PATH = "/data/misc/jellystar_yt_cfg.properties";
    private static final long FEED_CACHE_TTL_MS = 10 * 60 * 1000L; // 10 min fresh
    private static final long FEED_STALE_MAX_MS = 24L * 60L * 60L * 1000L; // 24h stale-while-error fallback
    private static final long PROXY_COOLDOWN_BASE_MS = 15_000L;
    private static final long PROXY_COOLDOWN_MAX_MS = 60_000L;
    private static final int FAST_CONNECT_PROXY_MS = 2_500;
    private static final int FAST_CONNECT_DIRECT_MS = 3_500;
    private static final int FEED_READ_TIMEOUT_MS = 12_000;
    private static final int PLAYER_READ_TIMEOUT_MS = 8_000;
    private static final int ATOM_READ_TIMEOUT_MS = 5_000;
    private static final int IO_RELAY_BUF_BYTES = 32_768;
    private static final int LOCAL_SEND_BUF_BYTES = 65_536;
    private static final int LOCAL_REQ_BUF_BYTES = 4_096;
    private static final char[] HEX_CHARS = "0123456789abcdef".toCharArray();
    private static final DateTimeFormatter RFC1123_UTC =
        DateTimeFormatter.RFC_1123_DATE_TIME.withZone(ZoneOffset.UTC);
    private static final InetAddress LOOPBACK_ADDR;
    private static final DocumentBuilderFactory ATOM_DBF;
    static {
        try {
            LOOPBACK_ADDR = InetAddress.getByAddress(new byte[]{127, 0, 0, 1});
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        dbf.setExpandEntityReferences(false);
        trySetDbfFeature(dbf, "http://apache.org/xml/features/disallow-doctype-decl", true);
        trySetDbfFeature(dbf, "http://xml.org/sax/features/external-general-entities", false);
        trySetDbfFeature(dbf, "http://xml.org/sax/features/external-parameter-entities", false);
        ATOM_DBF = dbf;
    }

    private static final Pattern NEXT_DATA_RE = Pattern.compile(
        "<script\\s+id=\"__NEXT_DATA__\"[^>]*>(.*?)</script>", Pattern.DOTALL);
    private static final Pattern XYZ_PID_IN_URL_RE = Pattern.compile(
        "(?:xiaoyuzhoufm\\.com/podcast/|media\\.xyzcdn\\.net/|dts-api\\.xiaoyuzhoufm\\.com/track/)([0-9a-f]{24})");
    private static final Pattern XYZ_EID_IN_URL_RE = Pattern.compile(
        "xiaoyuzhoufm\\.com/episode/([0-9a-f]{24})");
    private static final Pattern APPLE_ID_RE = Pattern.compile(
        "(?:id|/itunes/)(\\d{7,12})");
    private static final Pattern YT_CHANNEL_ID_RE = Pattern.compile(
        "(?:youtube\\.com/channel/|/yt/)?(UC[A-Za-z0-9_-]{22})");
    private static final Pattern YT_PLAYLIST_ID_RE = Pattern.compile(
        "(?:[?&]list=|/yt/)((?:PL|UU|FL|OLAK5uy_)[A-Za-z0-9_-]{10,48})");
    private static final Pattern YT_HANDLE_RE = Pattern.compile(
        "(?:youtube\\.com/|/yt/)(@[^/?&#\\s]{2,60})");
    private static final Pattern YT_VIDEO_ID_RE = Pattern.compile(
        "(?:youtu\\.be/|youtube\\.com/(?:watch\\?v=|live/|shorts/)|/yt/audio/)([A-Za-z0-9_-]{11})");
    private static final Pattern YT_EXT_CHANNEL_HTML_RE = Pattern.compile(
        "\"(?:externalId|channelId|browseId)\":\"(UC[A-Za-z0-9_-]{22})\"");
    private static final Pattern YT_EXPIRE_RE = Pattern.compile("[?&]expire=(\\d{9,12})");
    private static final Pattern YT_CLEN_RE = Pattern.compile("(?:\\?|&)clen=(\\d+)");
    private static final Pattern YT_CONTENT_RANGE_TOTAL_RE = Pattern.compile(
        "bytes\\s+\\d+-\\d+/(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern YT_UNSATISFIED_RANGE_RE = Pattern.compile(
        "bytes\\s+\\*/(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern YT_EP_TITLE_RE = Pattern.compile(
        "(?i)(?:\\bEP\\s*\\d+|第\\s*\\d+\\s*[集期]|#\\d{2,4}\\b|Vol\\.?\\s*\\d+)");
    private static final Pattern YT_REL_TIME_RE = Pattern.compile(
        "(\\d+)\\s*(秒|分鐘|分钟|小時|小时|天|日|週|周|個月|个月|年|second|minute|hour|day|week|month|year)s?");
    private static final Pattern HEX24_RE = Pattern.compile("^[0-9a-f]{24}$");
    private static final Pattern DIGITS_RE = Pattern.compile("^\\d{6,13}$");
    private static final Pattern YT_VID11_RE = Pattern.compile("^[A-Za-z0-9_-]{11}$");
    private static final Pattern AVATAR_SIZE_RE = Pattern.compile("=s\\d+-");

    private static final String YT_NEGANCHOR_CID = "UCqEzIi3BnHyTis0NW-6-h2A";
    private static final String YT_NEGANCHOR_TITLE = "男子漢進化手冊 | 兩性、事業、生活";
    private static final String YT_NEGANCHOR_AUTHOR = "那個奧客";
    private static final String SOUNDON_TENHAO_RSS =
        "https://feeds.soundon.fm/podcasts/99484d11-b971-4cd4-9365-36f75e4457b0.xml";

    private static volatile String ytCustomProxySpec = "";
    private static volatile String ytUserCookie = "";
    private static volatile String ytLastResolveError = "";
    private static volatile String ytVisitorData = "";

    private static final long RATE_LIMIT_BACKOFF_BASE_MS = 500L;
    private static final long RATE_LIMIT_BACKOFF_MAX_MS = 5000L;
    private static final long CLIENT_REJECTION_TTL_MS = 30L * 60L * 1000L;
    private static final int MAX_TRACKED_REJECTED_VIDEOS = 128;
    private static final long YT_AUDIO_IDLE_TTL_MS = 45L * 60L * 1000L;
    private static final int MAX_YT_AUDIO_CACHE_ENTRIES = 48;
    private static final int IDLE_CACHE_SWEEP_TIMEOUT_MS = 5 * 60 * 1000;
    private static final long OPPORTUNISTIC_PRUNE_INTERVAL_MS = 60_000L;
    private static final AtomicLong LAST_CACHE_PRUNE_MS = new AtomicLong(0L);
    private static final AtomicLong PROXY_GEN = new AtomicLong(1L);
    private static final AtomicBoolean QCACHE_DIRTY = new AtomicBoolean(false);
    private static final Object CACHE_FILE_LOCK = new Object();

    private static final Object[] RESOLVE_LOCKS = new Object[32];
    private static final Object[] FEED_LOCKS = new Object[16];
    static {
        for (int i = 0; i < RESOLVE_LOCKS.length; i++) {
            RESOLVE_LOCKS[i] = new Object();
        }
        for (int i = 0; i < FEED_LOCKS.length; i++) {
            FEED_LOCKS[i] = new Object();
        }
    }

    private static final Map<String, Map<String, Long>> YT_REJECTED_CLIENTS = new LinkedHashMap<>();

    private static final ConcurrentHashMap<String, String> QUERY_TO_CID = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, YtAudioStream> YT_AUDIO_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, CachedFeed> FEED_CACHE = Collections.synchronizedMap(
        new LinkedHashMap<String, CachedFeed>(32, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, CachedFeed> eldest) {
                return size() > 24;
            }
        });

    private static final class YtHttpStatusException extends IOException {
        private static final long serialVersionUID = 1L;
        final int statusCode;
        final long retryAfterMs;

        YtHttpStatusException(int statusCode, long retryAfterMs, String message) {
            super(message);
            this.statusCode = statusCode;
            this.retryAfterMs = retryAfterMs;
        }
    }

    private static final class YtTransportException extends IOException {
        private static final long serialVersionUID = 1L;

        YtTransportException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private static final class YtClientProfile {
        final String profileKey;
        final String clientName;
        final String clientId;
        final String clientVersion;
        final String platform;
        final String userAgent;
        final String deviceMake;
        final String deviceModel;
        final String osName;
        final String osVersion;
        final int androidSdkVersion;
        final boolean authenticated;
        final boolean includeUserAgentInContext;

        YtClientProfile(String profileKey, String clientName, String clientId, String clientVersion,
                        String platform, String userAgent, String deviceMake, String deviceModel,
                        String osName, String osVersion, int androidSdkVersion,
                        boolean authenticated, boolean includeUserAgentInContext) {
            this.profileKey = profileKey;
            this.clientName = clientName;
            this.clientId = clientId;
            this.clientVersion = clientVersion;
            this.platform = platform;
            this.userAgent = userAgent;
            this.deviceMake = deviceMake;
            this.deviceModel = deviceModel;
            this.osName = osName;
            this.osVersion = osVersion;
            this.androidSdkVersion = androidSdkVersion;
            this.authenticated = authenticated;
            this.includeUserAgentInContext = includeUserAgentInContext;
        }
    }

    // Verified direct clients modeled after NeriPlayer (VISIONOS -> ANDROID_VR -> IOS_PRODUCER)
    private static final YtClientProfile PROFILE_VISIONOS = new YtClientProfile(
        "VISIONOS", "VISIONOS", "101", "0.1", "MOBILE",
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 "
            + "(KHTML, like Gecko) Version/18.0 Safari/605.1.15",
        "Apple", "RealityDevice14,1", "visionOS", "1.3.21O771", 0, false, false);

    private static final YtClientProfile PROFILE_ANDROID_VR = new YtClientProfile(
        "ANDROID_VR", "ANDROID_VR", "28", "1.65.10", "MOBILE",
        "com.google.android.apps.youtube.vr.oculus/1.65.10 "
            + "(Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
        "Oculus", "Quest 3", "Android", "12L", 32, false, true);

    private static final YtClientProfile PROFILE_IOS_PRODUCER = new YtClientProfile(
        "IOS_PRODUCER", "IOS_PRODUCER", "92", "0.147.945", "MOBILE",
        "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
        "Apple", "iPhone16,2", "iPhone", "18.3.2.22D82", 0, false, false);

    private static final YtClientProfile PROFILE_TVHTML5 = new YtClientProfile(
        "TVHTML5", "TVHTML5", "7", "7.20260114.12.00", "TV",
        "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold "
            + "(unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)",
        null, null, null, null, 0, true, true);

    private static final YtClientProfile PROFILE_TVHTML5_LEGACY = new YtClientProfile(
        "TVHTML5_LEGACY", "TVHTML5", "7", "5.20260114", "TV",
        "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
        null, null, null, null, 0, true, false);

    private static final class YtAudioCandidate {
        final String url;
        final String mimeType;
        final int mimeScore;
        final int bitrate;
        final int sampleRate;
        final long contentLength;

        YtAudioCandidate(String url, String mimeType, int mimeScore,
                         int bitrate, int sampleRate, long contentLength) {
            this.url = url;
            this.mimeType = mimeType;
            this.mimeScore = mimeScore;
            this.bitrate = bitrate;
            this.sampleRate = sampleRate;
            this.contentLength = contentLength;
        }
    }

    static final class YtAudioStream {
        final String url;
        final String mimeType;
        final long contentLength;
        final long validUntilEpochSec;
        final Proxy proxy;
        final long proxyGen;
        final String userAgent;
        final String clientKey;
        final int bitrateKbps;
        final int sampleRateHz;
        final boolean tailVerified;
        volatile long lastAccessMs;

        YtAudioStream(String url, String mimeType, long contentLength,
                      long validUntilEpochSec, Proxy proxy, long proxyGen, String userAgent,
                      String clientKey, int bitrateKbps, int sampleRateHz, boolean tailVerified) {
            this.url = url;
            this.mimeType = mimeType;
            this.contentLength = contentLength;
            this.validUntilEpochSec = validUntilEpochSec;
            this.proxy = (proxy != null) ? proxy : Proxy.NO_PROXY;
            this.proxyGen = proxyGen;
            this.userAgent = userAgent;
            this.clientKey = clientKey;
            this.bitrateKbps = bitrateKbps;
            this.sampleRateHz = sampleRateHz;
            this.tailVerified = tailVerified;
            this.lastAccessMs = System.currentTimeMillis();
        }

        void touch() {
            this.lastAccessMs = System.currentTimeMillis();
        }

        boolean isFresh() {
            long nowMs = System.currentTimeMillis();
            return (nowMs / 1000L) + 900L < validUntilEpochSec
                && (nowMs - lastAccessMs) < YT_AUDIO_IDLE_TTL_MS;
        }

        YtAudioStream withContentLengthAndTail(long newLen, boolean newTailVerified) {
            return new YtAudioStream(url, mimeType, newLen, validUntilEpochSec, proxy, proxyGen, userAgent,
                clientKey, bitrateKbps, sampleRateHz, newTailVerified);
        }
    }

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

        boolean isWithinStaleLimit() {
            return (System.currentTimeMillis() - createdAt) < FEED_STALE_MAX_MS;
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

    private static boolean hasTransientCacheEntries() {
        if (!FEED_CACHE.isEmpty() || !YT_AUDIO_CACHE.isEmpty()) return true;
        synchronized (YT_REJECTED_CLIENTS) {
            return !YT_REJECTED_CLIENTS.isEmpty();
        }
    }

    private static void pruneExpiredCaches() {
        long now = System.currentTimeMillis();
        LAST_CACHE_PRUNE_MS.set(now);
        synchronized (FEED_CACHE) {
            FEED_CACHE.entrySet().removeIf(e -> e.getValue() == null || !e.getValue().isWithinStaleLimit());
        }
        YT_AUDIO_CACHE.entrySet().removeIf(e -> e.getValue() == null || !e.getValue().isFresh());
        if (YT_AUDIO_CACHE.size() > MAX_YT_AUDIO_CACHE_ENTRIES) {
            String oldestKey = null;
            long oldestTouch = Long.MAX_VALUE;
            for (Map.Entry<String, YtAudioStream> e : YT_AUDIO_CACHE.entrySet()) {
                YtAudioStream s = e.getValue();
                if (s != null && s.lastAccessMs < oldestTouch) {
                    oldestTouch = s.lastAccessMs;
                    oldestKey = e.getKey();
                }
            }
            if (oldestKey != null) {
                YT_AUDIO_CACHE.remove(oldestKey);
            }
        }
        synchronized (YT_REJECTED_CLIENTS) {
            YT_REJECTED_CLIENTS.entrySet().removeIf(entry -> {
                Map<String, Long> perVideo = entry.getValue();
                if (perVideo == null) return true;
                perVideo.entrySet().removeIf(ce -> ce.getValue() == null || ce.getValue() <= now);
                return perVideo.isEmpty();
            });
        }
    }

    private static void pruneExpiredCachesIfDue() {
        long now = System.currentTimeMillis();
        long prev = LAST_CACHE_PRUNE_MS.get();
        if (now - prev >= OPPORTUNISTIC_PRUNE_INTERVAL_MS
                && LAST_CACHE_PRUNE_MS.compareAndSet(prev, now)) {
            pruneExpiredCaches();
        }
    }

    static final class ClientTask implements Runnable {
        private final Socket client;

        ClientTask(Socket client) {
            this.client = client;
        }

        @Override
        public void run() {
            handleClient(client);
        }

        void rejectBusy() {
            try (Socket s = client) {
                s.setSoTimeout(1000);
                byte[] body = "503 Server Busy\n".getBytes(StandardCharsets.UTF_8);
                String hdr = "HTTP/1.1 503 Service Unavailable\r\n"
                    + "Retry-After: 2\r\n"
                    + "Content-Type: text/plain; charset=utf-8\r\n"
                    + "Content-Length: " + body.length + "\r\n"
                    + "Connection: close\r\n\r\n";
                OutputStream out = s.getOutputStream();
                out.write(hdr.getBytes(StandardCharsets.US_ASCII));
                out.write(body);
                out.flush();
            } catch (Exception ignored) {}
        }
    }

    static ThreadPoolExecutor createHttpWorkerPool() {
        // Zero-idle-footprint pool: allowCoreThreadTimeOut(true) terminates all idle workers
        // after 30s, while core=max=16 + bounded queue prevents CallerRunsPolicy from ever
        // blocking ServerSocket.accept() during concurrent AntennaPod downloads/refreshes.
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
            16, 16, 30L, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(64),
            r -> {
                Thread t = new Thread(r, "xyzrssd-worker");
                t.setDaemon(true);
                return t;
            },
            (r, executor) -> {
                if (r instanceof ClientTask) {
                    ((ClientTask) r).rejectBusy();
                }
            }
        );
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    public static void runServer() throws Exception {
        loadQueryCache();
        loadYtConfig();
        ThreadPoolExecutor pool = createHttpWorkerPool();
        while (true) {
            try (ServerSocket ss = new ServerSocket()) {
                ss.setReuseAddress(true);
                ss.bind(new InetSocketAddress(LOOPBACK_ADDR, HTTP_PORT), 64);
                System.out.println("xyzrssd: listening on " + BASE_URL + " (v1.7)");
                boolean sweepArmed = false;
                while (true) {
                    try {
                        ss.setSoTimeout((sweepArmed || hasTransientCacheEntries())
                            ? IDLE_CACHE_SWEEP_TIMEOUT_MS : 0);
                        final Socket client = ss.accept();
                        configureLocalClientSocket(client);
                        sweepArmed = true;
                        pruneExpiredCachesIfDue();
                        pool.execute(new ClientTask(client));
                    } catch (SocketTimeoutException idleSweep) {
                        sweepArmed = false;
                        pruneExpiredCaches();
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

    private static void configureLocalClientSocket(Socket client) {
        try {
            client.setTcpNoDelay(true);
            client.setSendBufferSize(LOCAL_SEND_BUF_BYTES);
        } catch (Exception ignored) {}
    }

    private static boolean putQueryCacheEntry(String key, String value) {
        if (key == null || value == null) return false;
        String prev = QUERY_TO_CID.put(key, value);
        if (!value.equals(prev)) {
            QCACHE_DIRTY.set(true);
            return true;
        }
        return false;
    }

    private static void loadQueryCache() {
        synchronized (CACHE_FILE_LOCK) {
            File f = new File(QCACHE_PATH);
            if (!f.exists()) return;
            Properties p = new Properties();
            try (FileInputStream fis = new FileInputStream(f)) {
                p.load(fis);
                for (String name : p.stringPropertyNames()) {
                    QUERY_TO_CID.put(name, p.getProperty(name));
                }
            } catch (Exception ignored) {}
            QCACHE_DIRTY.set(false);
        }
    }

    private static void saveQueryCache() {
        if (!QCACHE_DIRTY.compareAndSet(true, false)) {
            return;
        }
        synchronized (CACHE_FILE_LOCK) {
            Properties p = new Properties();
            p.putAll(QUERY_TO_CID);
            File tmp = new File(QCACHE_PATH + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                p.store(fos, "JellyStar Xiaoyuzhou RSS query cache");
                fos.getFD().sync();
                if (!tmp.renameTo(new File(QCACHE_PATH))) {
                    QCACHE_DIRTY.set(true);
                    System.err.println("xyzrssd: failed to rename qcache tmp");
                }
            } catch (Exception ignored) {
                QCACHE_DIRTY.set(true);
            }
        }
    }

    private static void loadYtConfig() {
        synchronized (CACHE_FILE_LOCK) {
            File f = new File(YTCFG_PATH);
            if (!f.exists()) return;
            Properties p = new Properties();
            try (FileInputStream fis = new FileInputStream(f)) {
                p.load(fis);
                ytCustomProxySpec = p.getProperty("proxy", "").trim();
                ytUserCookie = p.getProperty("cookie", "").trim();
            } catch (Exception ignored) {}
        }
    }

    private static void saveYtConfig(String proxySpec, String cookieStr) {
        synchronized (CACHE_FILE_LOCK) {
            ytCustomProxySpec = (proxySpec == null) ? "" : proxySpec.trim();
            ytUserCookie = (cookieStr == null) ? "" : cookieStr.trim();
            YT_AUDIO_CACHE.clear();
            clearRejectedClients();
            clearProxyHealth();
            PROXY_GEN.incrementAndGet();
            ytVisitorData = "";
            cachedOpenLocalProxies = Collections.emptyList();
            cachedOpenLocalProxiesAtMs = 0L;
            Properties p = new Properties();
            p.setProperty("proxy", ytCustomProxySpec);
            p.setProperty("cookie", ytUserCookie);
            File tmp = new File(YTCFG_PATH + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                p.store(fos, "JellyStar YouTube bridge config");
                fos.getFD().sync();
                File dst = new File(YTCFG_PATH);
                if (!tmp.renameTo(dst)) {
                    System.err.println("xyzrssd: failed to rename yt_cfg tmp");
                }
                dst.setReadable(false, false);
                dst.setReadable(true, true);
                dst.setWritable(false, false);
                dst.setWritable(true, true);
            } catch (Exception ignored) {}
        }
    }

    private static void handleClient(Socket sock) {
        try (Socket s = sock) {
            configureLocalClientSocket(s);
            s.setSoTimeout(15000);
            InputStream in = new BufferedInputStream(s.getInputStream(), LOCAL_REQ_BUF_BYTES);
            OutputStream out = s.getOutputStream();
            AtomicBoolean committed = new AtomicBoolean(false);
            try {
                handleHttpRequest(s, in, out, committed);
            } catch (Exception e) {
                System.err.println("xyzrssd: request err: " + e.getMessage());
                if (!committed.get()) {
                    try {
                        int status = isTransientUpstreamFailure(e) ? 503 : 502;
                        String statusText = (status == 503) ? "Service Unavailable" : "Bad Gateway";
                        byte[] err = (status + " Upstream Error: " + e.getMessage() + "\n")
                            .getBytes(StandardCharsets.UTF_8);
                        sendResponse(out, status, statusText, "text/plain; charset=utf-8",
                            err, false, (status == 503) ? 5 : 0);
                    } catch (Exception ignored) {}
                }
            }
        } catch (Exception ignored) {}
    }

    private static void handleHttpRequest(Socket s, InputStream in, OutputStream out,
                                          AtomicBoolean committed) throws Exception {
        String reqLine = readLine(in);
        if (reqLine == null || reqLine.isEmpty()) return;
        String rangeHeader = null;
        int contentLength = 0;
        // Read request headers until empty line
        while (true) {
            String hdr = readLine(in);
            if (hdr == null || hdr.isEmpty()) break;
            if (hdr.length() > 6 && hdr.substring(0, 6).equalsIgnoreCase("Range:")) {
                rangeHeader = hdr.substring(6).trim();
            } else if (hdr.length() > 15 && hdr.substring(0, 15).equalsIgnoreCase("Content-Length:")) {
                try {
                    contentLength = Integer.parseInt(hdr.substring(15).trim());
                } catch (NumberFormatException ignored) {}
            }
        }

        int sp1 = reqLine.indexOf(' ');
        if (sp1 <= 0) return;
        int sp2 = reqLine.indexOf(' ', sp1 + 1);
        String rawTarget = (sp2 > sp1) ? reqLine.substring(sp1 + 1, sp2) : reqLine.substring(sp1 + 1);
        if (rawTarget.isEmpty()) return;
        String method = reqLine.substring(0, sp1).toUpperCase(Locale.US);
        boolean headOnly = "HEAD".equals(method);
        boolean isPost = "POST".equals(method);
        if (!"GET".equals(method) && !headOnly && !isPost) {
            sendResponse(out, 405, "Method Not Allowed", "text/plain; charset=utf-8",
                "Method Not Allowed\n".getBytes(StandardCharsets.UTF_8), headOnly);
            return;
        }

        int qIdx = rawTarget.indexOf('?');
        String rawPath = (qIdx >= 0) ? rawTarget.substring(0, qIdx) : rawTarget;
        String rawQuery = (qIdx >= 0) ? rawTarget.substring(qIdx + 1) : "";
        Map<String, String> queryMap = parseQuery(rawQuery);
        boolean forceRefresh = "1".equals(queryMap.get("refresh"));

        if (isPost && "/api/ytcfg".equals(rawPath)) {
            int maxBody = Math.min(Math.max(contentLength, 0), 65536);
            byte[] bodyBuf = new byte[maxBody];
            int got = 0;
            while (got < maxBody) {
                int r = in.read(bodyBuf, got, maxBody - got);
                if (r < 0) break;
                got += r;
            }
            JSONObject jo = new JSONObject(new String(bodyBuf, 0, got, StandardCharsets.UTF_8));
            String px = jo.has("proxy") ? jo.optString("proxy", "") : ytCustomProxySpec;
            String ck = jo.has("cookie") ? jo.optString("cookie", "") : ytUserCookie;
            saveYtConfig(px, ck);
            JSONObject resp = new JSONObject()
                .put("ok", true)
                .put("proxy", ytCustomProxySpec)
                .put("hasCookie", !ytUserCookie.isEmpty());
            sendResponse(out, 200, "OK", "application/json; charset=utf-8",
                resp.toString().getBytes(StandardCharsets.UTF_8), false);
            return;
        }
        if (isPost) {
            sendResponse(out, 405, "Method Not Allowed", "text/plain; charset=utf-8",
                "Method Not Allowed\n".getBytes(StandardCharsets.UTF_8), false);
            return;
        }

        if ("/".equals(rawPath) || "/index.html".equals(rawPath)) {
            byte[] html = buildHomeHtml().getBytes(StandardCharsets.UTF_8);
            sendResponse(out, 200, "OK", "text/html; charset=utf-8", html, headOnly);
            return;
        }
        if ("/health".equals(rawPath)) {
            byte[] body = "OK jellystar-xyzrssd 1.7\n".getBytes(StandardCharsets.UTF_8);
            committed.set(true);
            sendResponse(out, 200, "OK", "text/plain; charset=utf-8", body, headOnly);
            return;
        }
        if ("/api/ytcheck".equals(rawPath)) {
            String vid = queryMap.getOrDefault("v", "fCGFwSSSr8o").trim();
            if (!YT_VID11_RE.matcher(vid).matches()) vid = "fCGFwSSSr8o";
            byte[] json = handleYtCheckApi(vid).getBytes(StandardCharsets.UTF_8);
            committed.set(true);
            sendResponse(out, 200, "OK", "application/json; charset=utf-8", json, headOnly);
            return;
        }
        if (rawPath.startsWith("/yt/audio/")) {
            String seg = cleanSegment(rawPath.substring("/yt/audio/".length()));
            if (seg.endsWith(".m4a")) seg = seg.substring(0, seg.length() - 4);
            else if (seg.endsWith(".webm")) seg = seg.substring(0, seg.length() - 5);
            if (!YT_VID11_RE.matcher(seg).matches()) {
                committed.set(true);
                sendResponse(out, 400, "Bad Request", "text/plain; charset=utf-8",
                    "Invalid YouTube videoId\n".getBytes(StandardCharsets.UTF_8), headOnly);
                return;
            }
            s.setSoTimeout(60000);
            streamYoutubeAudioToClient(out, seg, rangeHeader, headOnly, forceRefresh, committed);
            return;
        }
        if ("/api/search".equals(rawPath)) {
            String q = queryMap.getOrDefault("q", "").trim();
            byte[] json = handleSearchApi(q).getBytes(StandardCharsets.UTF_8);
            sendResponse(out, 200, "OK", "application/json; charset=utf-8", json, headOnly);
            return;
        }
        if ("/opml".equals(rawPath)) {
            String cids = queryMap.getOrDefault("cids", "1886608850,1711052890,1860842507,1793340865");
            byte[] opml = buildOpml(cids).getBytes(StandardCharsets.UTF_8);
            sendResponse(out, 200, "OK", "text/x-opml; charset=utf-8", opml, headOnly);
            return;
        }

        // RSS routes:
        //   /itunes/<cid>
        //   /xyz/<pid>
        //   /yt/<UC...|@handle|PL...>[?mode=noshorts|long|full|ep&min=<minutes>]
        //   /q/<keyword>  or /q?name=<keyword>
        //   /url/<raw-url> or /rss?url=<raw-url>
        byte[] rssBytes = null;
        if (rawPath.startsWith("/yt/")) {
            String target = cleanSegment(rawPath.substring("/yt/".length()));
            String mode = parseYtFilterMode(queryMap);
            long minSec = parseMinMinutesToSec(queryMap.get("min"));
            String customTitle = queryMap.getOrDefault("title", "").trim();
            if (!target.isEmpty()) {
                String selfUrl = BASE_URL + rawPath + (rawQuery.isEmpty() ? "" : ("?" + rawQuery));
                rssBytes = getOrBuildYoutubeFeed(target, selfUrl, customTitle, mode, minSec, forceRefresh);
            }
        } else if (rawPath.startsWith("/itunes/")) {
            String cid = cleanSegment(rawPath.substring("/itunes/".length()));
            if ("1793340865".equals(cid) || "1658428266".equals(cid)) {
                rssBytes = getOrBuildYoutubeFeed(
                    YT_NEGANCHOR_CID, BASE_URL + "/itunes/" + cid, YT_NEGANCHOR_TITLE, "long", 0L, forceRefresh);
            } else if (DIGITS_RE.matcher(cid).matches()) {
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
            committed.set(true);
            sendResponse(out, 404, "Not Found", "text/plain; charset=utf-8", err, headOnly);
            return;
        }
        committed.set(true);
        sendResponse(out, 200, "OK", "application/rss+xml; charset=utf-8", rssBytes, headOnly);
    }

    private static String parseYtFilterMode(Map<String, String> queryMap) {
        String m = queryMap.getOrDefault("mode", "").trim().toLowerCase(Locale.US);
        if ("full".equals(m) || "all".equals(m)) return "full";
        if ("long".equals(m) || "noclips".equals(m) || "podcast".equals(m)) return "long";
        if ("ep".equals(m)) return "ep";
        if ("noshorts".equals(m)) return "noshorts";
        if ("1".equals(queryMap.get("shorts"))) return "full";
        if ("1".equals(queryMap.get("ep"))) return "ep";
        return "noshorts";
    }

    private static long parseMinMinutesToSec(String minParam) {
        if (minParam == null || minParam.trim().isEmpty()) return 0L;
        try {
            long mins = Long.parseLong(minParam.trim());
            return (mins > 0) ? (mins * 60L) : 0L;
        } catch (NumberFormatException ignored) {
            return 0L;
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
        Matcher mYtPl = YT_PLAYLIST_ID_RE.matcher(targetUrl);
        if (mYtPl.find()) {
            String pl = mYtPl.group(1);
            return getOrBuildYoutubeFeed(pl, BASE_URL + "/yt/" + pl, "", "noshorts", 0L, forceRefresh);
        }
        Matcher mYtCh = YT_CHANNEL_ID_RE.matcher(targetUrl);
        if (mYtCh.find()) {
            String uc = mYtCh.group(1);
            return getOrBuildYoutubeFeed(uc, BASE_URL + "/yt/" + uc, "", "noshorts", 0L, forceRefresh);
        }
        Matcher mYtHandle = YT_HANDLE_RE.matcher(targetUrl);
        if (mYtHandle.find()) {
            String handle = mYtHandle.group(1);
            return getOrBuildYoutubeFeed(handle, BASE_URL + "/yt/" + handle, "", "noshorts", 0L, forceRefresh);
        }
        Matcher mYtVid = YT_VIDEO_ID_RE.matcher(targetUrl);
        if (mYtVid.find()) {
            String uc = fetchYoutubeChannelIdFromUrl("https://www.youtube.com/watch?v=" + mYtVid.group(1));
            if (uc != null) {
                return getOrBuildYoutubeFeed(uc, BASE_URL + "/yt/" + uc, "", "noshorts", 0L, forceRefresh);
            }
        }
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
            if ("1793340865".equals(cid) || "1658428266".equals(cid)) {
                return getOrBuildYoutubeFeed(
                    YT_NEGANCHOR_CID, BASE_URL + "/itunes/" + cid, YT_NEGANCHOR_TITLE, "long", 0L, forceRefresh);
            }
            return getOrBuildItunesFeed(cid, BASE_URL + "/itunes/" + cid, forceRefresh);
        }
        if (HEX24_RE.matcher(targetUrl).matches()) {
            return getOrBuildXyzFeed(targetUrl, BASE_URL + "/xyz/" + targetUrl, forceRefresh);
        }
        if (DIGITS_RE.matcher(targetUrl).matches()) {
            if ("1793340865".equals(targetUrl) || "1658428266".equals(targetUrl)) {
                return getOrBuildYoutubeFeed(
                    YT_NEGANCHOR_CID, BASE_URL + "/itunes/" + targetUrl, YT_NEGANCHOR_TITLE, "long", 0L, forceRefresh);
            }
            return getOrBuildItunesFeed(targetUrl, BASE_URL + "/itunes/" + targetUrl, forceRefresh);
        }
        return getOrBuildQueryFeed(targetUrl, BASE_URL + "/q/" + urlEncode(targetUrl), forceRefresh);
    }

    private static byte[] getOrBuildQueryFeed(String keyword, String selfUrl, boolean forceRefresh) throws Exception {
        String key = keyword.toLowerCase(Locale.ROOT);
        if (key.contains("男子漢進化手冊") || key.contains("男子汉进化手册") || key.contains("那個奧客") || key.contains("那个奥客")) {
            return getOrBuildYoutubeFeed(YT_NEGANCHOR_CID, selfUrl, YT_NEGANCHOR_TITLE, "long", 0L, forceRefresh);
        }
        if (keyword.startsWith("@") || keyword.startsWith("UC") && keyword.length() == 24) {
            return getOrBuildYoutubeFeed(keyword, selfUrl, "", "noshorts", 0L, forceRefresh);
        }
        String cid = QUERY_TO_CID.get(key);
        if (cid == null || forceRefresh) {
            cid = searchBestItunesCid(keyword);
            if (cid != null && putQueryCacheEntry(key, cid)) {
                saveQueryCache();
            }
        }
        if (cid == null) return null;
        return getOrBuildItunesFeed(cid, selfUrl, forceRefresh);
    }

    private static String stripWhitespaceLower(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isWhitespace(c)) {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.toString();
    }

    private static String searchBestItunesCid(String keyword) throws Exception {
        String u = "https://itunes.apple.com/search?media=podcast&country=CN&limit=6&term=" + urlEncode(keyword);
        JSONObject root = new JSONObject(httpGetString(u, 10000));
        JSONArray arr = root.optJSONArray("results");
        if (arr == null || arr.length() == 0) return null;
        String normKw = stripWhitespaceLower(keyword);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            String name = stripWhitespaceLower(o.optString("collectionName", ""));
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
        CachedFeed stale = FEED_CACHE.get(cacheKey);
        if (!forceRefresh && stale != null && stale.isFresh()) {
            return stale.xmlBytes;
        }

        Object lock = FEED_LOCKS[(cacheKey.hashCode() & 0x7FFFFFFF) % FEED_LOCKS.length];
        synchronized (lock) {
            stale = FEED_CACHE.get(cacheKey);
            if (!forceRefresh && stale != null && stale.isFresh()) {
                return stale.xmlBytes;
            }

            try {
                String lookupUrl = "https://itunes.apple.com/lookup?id=" + cid
                    + "&country=CN&media=podcast&entity=podcastEpisode&limit=200";
                JSONObject root = new JSONObject(httpGetString(lookupUrl, 12000));
                JSONArray results = root.optJSONArray("results");
                if (results == null || results.length() == 0) {
                    if (!forceRefresh && stale != null && stale.isWithinStaleLimit()) {
                        return stale.xmlBytes;
                    }
                    return null;
                }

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
            } catch (Exception err) {
                if (!forceRefresh && stale != null && stale.isWithinStaleLimit()) {
                    System.err.println("xyzrssd: serving stale itunes feed (" + cid + "): " + err.getMessage());
                    return stale.xmlBytes;
                }
                throw err;
            }
        }
    }

    private static byte[] getOrBuildXyzFeed(String pid, String selfUrl, boolean forceRefresh) throws Exception {
        String cacheKey = "xyz:" + pid + ":" + selfUrl;
        CachedFeed stale = FEED_CACHE.get(cacheKey);
        if (!forceRefresh && stale != null && stale.isFresh()) {
            return stale.xmlBytes;
        }

        Object lock = FEED_LOCKS[(cacheKey.hashCode() & 0x7FFFFFFF) % FEED_LOCKS.length];
        synchronized (lock) {
            stale = FEED_CACHE.get(cacheKey);
            if (!forceRefresh && stale != null && stale.isFresh()) {
                return stale.xmlBytes;
            }

            try {
                PodcastChannel ch = new PodcastChannel();
                ch.selfUrl = selfUrl;
                ch.link = "https://www.xiaoyuzhoufm.com/podcast/" + pid;
                if (!enrichFromXiaoyuzhouPage(pid, ch)) {
                    if (!forceRefresh && stale != null && stale.isWithinStaleLimit()) {
                        return stale.xmlBytes;
                    }
                    return null;
                }

                // Check cached pid -> iTunes cid mapping first to avoid probing 4 search candidates every 10 min
                try {
                    String cidCacheKey = "xyzcid:" + pid;
                    String cachedCid = QUERY_TO_CID.get(cidCacheKey);
                    List<String> candidateCids = new ArrayList<>();
                    if (cachedCid != null && DIGITS_RE.matcher(cachedCid).matches()) {
                        candidateCids.add(cachedCid);
                    } else {
                        String searchUrl = "https://itunes.apple.com/search?media=podcast&country=CN&limit=4&term="
                            + urlEncode(ch.title);
                        JSONObject sr = new JSONObject(httpGetString(searchUrl, 8000));
                        JSONArray sarr = sr.optJSONArray("results");
                        if (sarr != null) {
                            for (int i = 0; i < sarr.length(); i++) {
                                long cid = sarr.getJSONObject(i).optLong("collectionId", 0);
                                if (cid > 0) candidateCids.add(Long.toString(cid));
                            }
                        }
                    }
                    for (String cidStr : candidateCids) {
                        String lu = "https://itunes.apple.com/lookup?id=" + cidStr
                            + "&country=CN&media=podcast&entity=podcastEpisode&limit=200";
                        JSONObject lr = new JSONObject(httpGetString(lu, 10000));
                        JSONArray larr = lr.optJSONArray("results");
                        if (larr == null || larr.length() < 2) continue;
                        String firstEpUrl = larr.getJSONObject(1).optString("episodeUrl", "");
                        if (!firstEpUrl.contains(pid)) continue;
                        if (!cidStr.equals(cachedCid) && putQueryCacheEntry(cidCacheKey, cidStr)) {
                            saveQueryCache();
                        }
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
                } catch (Exception ignored) {}

                byte[] xml = renderRssXml(ch).getBytes(StandardCharsets.UTF_8);
                FEED_CACHE.put(cacheKey, new CachedFeed(xml));
                return xml;
            } catch (Exception err) {
                if (!forceRefresh && stale != null && stale.isWithinStaleLimit()) {
                    System.err.println("xyzrssd: serving stale xyz feed (" + pid + "): " + err.getMessage());
                    return stale.xmlBytes;
                }
                throw err;
            }
        }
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
        return RFC1123_UTC.format(inst != null ? inst : Instant.now());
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
        sb.append("  <title>"); appendXmlEsc(sb, ch.title); sb.append("</title>\n");
        sb.append("  <link>"); appendXmlEsc(sb, ch.link); sb.append("</link>\n");
        sb.append("  <atom:link href=\""); appendXmlEsc(sb, ch.selfUrl);
        sb.append("\" rel=\"self\" type=\"application/rss+xml\"/>\n");
        sb.append("  <language>zh-CN</language>\n");
        sb.append("  <itunes:author>"); appendXmlEsc(sb, ch.author); sb.append("</itunes:author>\n");
        sb.append("  <description>"); appendCdata(sb, ch.description); sb.append("</description>\n");
        if (ch.imageUrl != null && !ch.imageUrl.isEmpty()) {
            sb.append("  <itunes:image href=\""); appendXmlEsc(sb, ch.imageUrl); sb.append("\"/>\n");
            sb.append("  <image>\n    <url>"); appendXmlEsc(sb, ch.imageUrl); sb.append("</url>\n");
            sb.append("    <title>"); appendXmlEsc(sb, ch.title); sb.append("</title>\n");
            sb.append("    <link>"); appendXmlEsc(sb, ch.link); sb.append("</link>\n  </image>\n");
        }

        for (EpisodeItem ep : list) {
            sb.append("  <item>\n");
            sb.append("    <title>"); appendXmlEsc(sb, ep.title); sb.append("</title>\n");
            sb.append("    <guid isPermaLink=\"false\">"); appendXmlEsc(sb, ep.guid); sb.append("</guid>\n");
            if (ep.link != null && !ep.link.isEmpty()) {
                sb.append("    <link>"); appendXmlEsc(sb, ep.link); sb.append("</link>\n");
            }
            sb.append("    <pubDate>").append(formatRfc1123(ep.pubInstant)).append("</pubDate>\n");
            String descHtml = formatShownotesHtml(ep.description);
            sb.append("    <description>"); appendCdata(sb, descHtml); sb.append("</description>\n");
            sb.append("    <content:encoded>"); appendCdata(sb, descHtml); sb.append("</content:encoded>\n");
            sb.append("    <enclosure url=\""); appendXmlEsc(sb, ep.audioUrl);
            sb.append("\" length=\"").append(Math.max(0L, ep.byteLength))
              .append("\" type=\""); appendXmlEsc(sb, ep.mimeType); sb.append("\"/>\n");
            if (ep.durationSec > 0) {
                sb.append("    <itunes:duration>").append(ep.durationSec).append("</itunes:duration>\n");
            }
            if (ep.imageUrl != null && !ep.imageUrl.isEmpty()) {
                sb.append("    <itunes:image href=\""); appendXmlEsc(sb, ep.imageUrl); sb.append("\"/>\n");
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
        StringBuilder sb = new StringBuilder(clean.length() + 32);
        for (int i = 0; i < clean.length(); i++) {
            char c = clean.charAt(i);
            switch (c) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                case '\'': sb.append("&apos;"); break;
                case '\r':
                    if (i + 1 < clean.length() && clean.charAt(i + 1) == '\n') i++;
                    sb.append("<br/>");
                    break;
                case '\n': sb.append("<br/>"); break;
                default: sb.append(c);
            }
        }
        return sb.toString();
    }

    private static boolean isValidXmlCodePoint(int cp) {
        return cp == 0x9 || cp == 0xA || cp == 0xD
            || (cp >= 0x20 && cp <= 0xD7FF)
            || (cp >= 0xE000 && cp <= 0xFFFD)
            || (cp >= 0x10000 && cp <= 0x10FFFF);
    }

    private static String stripInvalidXmlChars(String s) {
        if (s == null || s.isEmpty()) return "";
        int len = s.length();
        int i = 0;
        while (i < len) {
            int cp = s.codePointAt(i);
            if (!isValidXmlCodePoint(cp)) break;
            i += Character.charCount(cp);
        }
        if (i >= len) return s; // Fast path: zero allocation when all chars are valid XML 1.0
        StringBuilder out = new StringBuilder(len);
        out.append(s, 0, i);
        while (i < len) {
            int cp = s.codePointAt(i);
            if (isValidXmlCodePoint(cp)) {
                out.appendCodePoint(cp);
            }
            i += Character.charCount(cp);
        }
        return out.toString();
    }

    private static void appendXmlEsc(StringBuilder sb, String s) {
        if (s == null || s.isEmpty()) return;
        int len = s.length();
        for (int i = 0; i < len; ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (!isValidXmlCodePoint(cp)) continue;
            switch (cp) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                case '\'': sb.append("&apos;"); break;
                default:
                    if (cp < 0x10000) sb.append((char) cp);
                    else sb.appendCodePoint(cp);
            }
        }
    }

    private static String xmlEsc(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(s.length() + 16);
        appendXmlEsc(sb, s);
        return sb.toString();
    }

    private static void appendCdata(StringBuilder sb, String s) {
        sb.append("<![CDATA[");
        if (s != null && !s.isEmpty()) {
            int len = s.length();
            for (int i = 0; i < len; ) {
                int cp = s.codePointAt(i);
                if (!isValidXmlCodePoint(cp)) {
                    i += Character.charCount(cp);
                    continue;
                }
                if (cp == ']' && i + 2 < len && s.charAt(i + 1) == ']' && s.charAt(i + 2) == '>') {
                    sb.append("]]]]><![CDATA[>");
                    i += 3;
                } else {
                    if (cp < 0x10000) sb.append((char) cp);
                    else sb.appendCodePoint(cp);
                    i += Character.charCount(cp);
                }
            }
        }
        sb.append("]]>");
    }

    private static String handleSearchApi(String q) {
        try {
            JSONArray items = new JSONArray();
            if (q.isEmpty()) {
                return new JSONObject().put("items", items).toString();
            }

            String qLower = q.toLowerCase(Locale.ROOT);
            if (qLower.contains("1793340865") || qLower.contains("1658428266")
                    || qLower.contains("男子漢進化手冊") || qLower.contains("男子汉进化手册")
                    || qLower.contains("那個奧客") || qLower.contains("那个奥客")
                    || qLower.contains("neganchor")) {
                JSONObject o = new JSONObject();
                o.put("title", YT_NEGANCHOR_TITLE);
                o.put("author", YT_NEGANCHOR_AUTHOR);
                o.put("artwork", "");
                o.put("count", 0);
                o.put("source", "YouTube 纯音频 · 支持过滤模式");
                o.put("isYoutube", true);
                o.put("rssUrl", BASE_URL + "/yt/" + YT_NEGANCHOR_CID);
                items.put(o);
            }
            if (qLower.contains("李天豪") || qLower.contains("天豪") || qLower.contains("tenhao")) {
                JSONObject o = new JSONObject();
                o.put("title", "天豪公開課 (SoundOn 官方 RSS)");
                o.put("author", "柴Sean你說與李天豪");
                o.put("artwork", "");
                o.put("count", 0);
                o.put("source", "官方直连 RSS · 不走 YouTube");
                o.put("isYoutube", false);
                o.put("rssUrl", SOUNDON_TENHAO_RSS);
                items.put(o);
            }

            Matcher mYtPl = YT_PLAYLIST_ID_RE.matcher(q);
            if (mYtPl.find()) {
                String pl = mYtPl.group(1);
                JSONObject o = new JSONObject();
                o.put("title", "YouTube 播放列表 " + pl);
                o.put("author", "YouTube Audio Bridge");
                o.put("artwork", "");
                o.put("count", 0);
                o.put("source", "YouTube 播放列表音频源");
                o.put("isYoutube", true);
                o.put("rssUrl", BASE_URL + "/yt/" + pl);
                items.put(o);
                return new JSONObject().put("items", items).toString();
            }
            Matcher mYtCh = YT_CHANNEL_ID_RE.matcher(q);
            Matcher mYtHandle = YT_HANDLE_RE.matcher(q);
            boolean hasYtCh = mYtCh.find();
            boolean hasYtHandle = !hasYtCh && mYtHandle.find();
            Matcher mYtVid = YT_VIDEO_ID_RE.matcher(q);
            boolean hasYtVid = !hasYtCh && !hasYtHandle && mYtVid.find();
            if (hasYtCh || hasYtHandle || hasYtVid || (q.startsWith("@") && q.length() > 1)) {
                String uc;
                String label;
                if (hasYtVid) {
                    label = mYtVid.group(1);
                    uc = fetchYoutubeChannelIdFromUrl("https://www.youtube.com/watch?v=" + label);
                } else {
                    label = hasYtCh ? mYtCh.group(1) : (hasYtHandle ? urlDecode(mYtHandle.group(1)) : q);
                    uc = resolveYoutubeChannelOrPlaylistTarget(label);
                }
                if (uc != null) {
                    JSONObject o = new JSONObject();
                    o.put("title", YT_NEGANCHOR_CID.equals(uc) ? YT_NEGANCHOR_TITLE : ("YouTube 频道 " + label));
                    o.put("author", YT_NEGANCHOR_CID.equals(uc) ? YT_NEGANCHOR_AUTHOR : uc);
                    o.put("artwork", "");
                    o.put("count", 0);
                    o.put("source", "YouTube 纯音频 · 含直播回放");
                    o.put("isYoutube", true);
                    o.put("rssUrl", BASE_URL + "/yt/" + uc);
                    items.put(o);
                    return new JSONObject().put("items", items).toString();
                }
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
            boolean isAppleLookup = mApple.find();
            if (isAppleLookup) {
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

            // Also append top matching YouTube channels for general keyword queries!
            if (!isAppleLookup) {
                JSONArray ytChs = searchYoutubeChannels(q, 4);
                for (int i = 0; i < ytChs.length(); i++) {
                    JSONObject yc = ytChs.getJSONObject(i);
                    String ycid = yc.optString("channelId", "");
                    JSONObject o = new JSONObject();
                    o.put("title", yc.optString("title", ycid));
                    String aut = (yc.optString("handle", "") + " " + yc.optString("subCount", "")).trim();
                    o.put("author", aut);
                    o.put("artwork", yc.optString("avatar", ""));
                    o.put("count", 0);
                    o.put("source", "YouTube 频道 · 含直播回放");
                    o.put("isYoutube", true);
                    o.put("rssUrl", BASE_URL + "/yt/" + ycid);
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
        int start = 0;
        int len = cidsCsv.length();
        while (start <= len) {
            int comma = cidsCsv.indexOf(',', start);
            String cid = ((comma >= 0) ? cidsCsv.substring(start, comma) : cidsCsv.substring(start)).trim();
            start = (comma >= 0) ? (comma + 1) : (len + 1);
            if ("1793340865".equals(cid) || YT_NEGANCHOR_CID.equals(cid)) {
                String xmlUrl = BASE_URL + "/yt/" + YT_NEGANCHOR_CID + "?ep=1";
                sb.append("    <outline type=\"rss\" text=\"").append(xmlEsc(YT_NEGANCHOR_TITLE))
                  .append("\" title=\"").append(xmlEsc(YT_NEGANCHOR_TITLE))
                  .append("\" xmlUrl=\"").append(xmlEsc(xmlUrl)).append("\"/>\n");
                continue;
            }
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
        String curProxyEsc = xmlEsc(ytCustomProxySpec);
        String ckPlaceholder = ytUserCookie.isEmpty()
            ? "可选：粘贴已登录的 YouTube Cookie（含 SAPISID）"
            : "已保存 Cookie（留空点清除，或粘贴新 Cookie 覆盖）";
        return "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\"/>"
            + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,maximum-scale=1\"/>"
            + "<title>播客本地 RSS 桥接 · Jelly Star</title>"
            + "<style>"
            + ":root{color-scheme:dark;font-family:system-ui,-apple-system,sans-serif}"
            + "body{margin:0;padding:12px;background:#0d1014;color:#eef2f6;font-size:14px}"
            + "h1{font-size:16px;margin:2px 0 6px;color:#3ddb84}"
            + ".sub{font-size:12px;color:#93a1b0;margin-bottom:10px;line-height:1.4}"
            + ".bar{display:flex;gap:6px;margin-bottom:8px}"
            + "input,textarea{flex:1;min-width:0;padding:9px 10px;border-radius:8px;border:1px solid #28313b;"
            + "background:#161b22;color:#fff;font-size:13px;outline:none;box-sizing:border-box}"
            + "input:focus,textarea:focus{border-color:#3ddb84}"
            + "button,.btn{padding:8px 11px;border-radius:8px;border:0;background:#3ddb84;color:#06130c;"
            + "font-weight:700;font-size:13px;text-decoration:none;display:inline-block;cursor:pointer;text-align:center}"
            + ".btn-sec{background:#232c36;color:#d6e0ea;font-weight:600}"
            + ".pills{display:flex;gap:5px;margin-bottom:10px}"
            + ".pill{flex:1;padding:6px 4px;border-radius:8px;border:1px solid #28313b;background:#151a21;"
            + "color:#9eb0c2;font-size:11px;font-weight:600;text-align:center;cursor:pointer}"
            + ".pill.on{background:#123322;border-color:#3ddb84;color:#6ef0a6}"
            + ".card{background:#151a21;border:1px solid #222a34;border-radius:10px;padding:10px;margin-bottom:8px}"
            + ".row{display:flex;gap:9px;align-items:center}"
            + ".cov{width:44px;height:44px;border-radius:8px;background:#222;object-fit:cover;flex-shrink:0}"
            + ".meta{flex:1;min-width:0}"
            + ".tit{font-weight:700;font-size:14px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}"
            + ".aut{font-size:12px;color:#95a3b3;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}"
            + ".tag{font-size:11px;color:#3ddb84;margin-top:2px}"
            + ".urlprev{font-size:10px;color:#7f93a8;margin-top:6px;word-break:break-all;font-family:monospace}"
            + ".acts{display:flex;gap:6px;margin-top:8px}"
            + ".acts a,.acts button{flex:1;padding:7px 6px;font-size:12px}"
            + ".tip{font-size:11px;color:#7f8c9a;background:#12171d;border-radius:8px;padding:8px;line-height:1.45;margin-top:10px}"
            + "code{color:#8ce9b5;word-break:break-all}"
            + "summary{cursor:pointer;font-size:13px;font-weight:600;color:#b8c7d6}"
            + ".st{font-size:11px;margin-top:6px;line-height:1.45;color:#cbd6e2;word-break:break-word}"
            + "</style></head><body>"
            + "<h1>小宇宙 / YouTube → AntennaPod 本地桥</h1>"
            + "<div class=\"sub\">127.0.0.1:8787 · v1.7 零驻留线程 · 32KB直通流 · 支持小宇宙 200 集、YouTube 精确发布时间/Atom 降级/快速代理故障切换</div>"
            + "<form class=\"bar\" onsubmit=\"doSearch(event)\">"
            + "<input id=\"q\" placeholder=\"搜播客/YouTube名 或 粘贴链接...\" autocomplete=\"off\"/>"
            + "<button type=\"submit\">搜索</button></form>"
            + "<div class=\"pills\" id=\"modeBar\">"
            + "<button type=\"button\" class=\"pill on\" data-m=\"noshorts\" onclick=\"setMode('noshorts')\">过滤 Shorts</button>"
            + "<button type=\"button\" class=\"pill\" data-m=\"long\" onclick=\"setMode('long')\">过滤短视频+切片</button>"
            + "<button type=\"button\" class=\"pill\" data-m=\"full\" onclick=\"setMode('full')\">全部 Full</button>"
            + "</div>"
            + "<div id=\"res\"></div>"
            + "<div class=\"card\"><div style=\"display:flex;justify-content:space-between;align-items:center;margin-bottom:6px\">"
            + "<span class=\"tit\">精选快捷订阅</span>"
            + "<a class=\"btn btn-sec\" style=\"padding:4px 8px;font-size:11px\" href=\"intent://127.0.0.1:" + HTTP_PORT
            + "/opml#Intent;scheme=http;action=android.intent.action.VIEW;type=text/x-opml;package=de.danoeh.antennapod;end\">一键导入 OPML</a></div>"
            + quickItem("老张酱故事", BASE_URL + "/itunes/1886608850")
            + quickItem("独树不成林", BASE_URL + "/itunes/1711052890")
            + quickItem("怪东西Weird History", BASE_URL + "/itunes/1860842507")
            + quickItem("天豪公開課 (SoundOn官方)", SOUNDON_TENHAO_RSS)
            + quickItem("男子漢進化手冊 (过滤切片)", BASE_URL + "/yt/" + YT_NEGANCHOR_CID + "?mode=long")
            + quickItem("李天豪 YouTube (过滤Shorts)", BASE_URL + "/yt/UCOrcp--cu4Egwdc07X44btA?mode=noshorts")
            + "</div>"
            + "<div class=\"card\"><details><summary>YouTube 音轨诊断 / 代理与登录设置</summary>"
            + "<div class=\"sub\" style=\"margin-top:6px\">若能刷出节目列表但无法播放/下载(502/503)，通常是当前代理出口 IP 触发了 YouTube 登录验证或代理端口失效。可在手机 Clash 切干净节点（本服务会自动探测并冷却失效代理），或填入下方设置。</div>"
            + "<button type=\"button\" class=\"btn btn-sec\" style=\"width:100%\" onclick=\"checkYt()\">一键检测 YouTube 音轨连通性</button>"
            + "<div id=\"ytst\" class=\"st\"></div>"
            + "<div style=\"margin-top:8px\"><input id=\"px\" style=\"width:100%;margin-bottom:6px\" value=\"" + curProxyEsc
            + "\" placeholder=\"可选代理如 127.0.0.1:7890（留空自动探测手机Clash）\"/>"
            + "<textarea id=\"ck\" rows=\"2\" style=\"width:100%;margin-bottom:6px\" placeholder=\"" + ckPlaceholder + "\"></textarea>"
            + "<button type=\"button\" class=\"btn\" style=\"width:100%\" onclick=\"saveCfg()\">保存设置</button></div>"
            + "</details></div>"
            + "<div class=\"tip\">手动 RSS 过滤参数（默认保留直播回放）：<br/>"
            + "<code>?mode=noshorts</code> 过滤 Shorts（≤3分钟）<br/>"
            + "<code>?mode=long</code> 过滤 Shorts 与切片（仅≥20分钟长播客/完整直播）<br/>"
            + "<code>?mode=full</code> 全部内容（含 Shorts 与切片）<br/>"
            + "<code>?min=15</code> 自定义最短分钟数</div>"
            + "<script>"
            + "let curMode='noshorts';let lastItems=[];"
            + "function escHtml(s){return String(s==null?'':s).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/\"/g,'&quot;').replace(/'/g,'&#39;');}"
            + "function apLink(u){const isHttps=u.startsWith('https://');const noProto=u.replace(/^https?:\\/\\//,'');"
            + "return 'intent://'+noProto+'#Intent;scheme='+(isHttps?'https':'http')+';action=android.intent.action.VIEW;type=application/rss+xml;package=de.danoeh.antennapod;end';}"
            + "async function cp(u,btn){try{await navigator.clipboard.writeText(u);const t=btn.textContent;btn.textContent='已复制';setTimeout(()=>btn.textContent=t,1200);}catch(e){btn.textContent='复制失败';}}"
            + "function buildUrl(it){if(!it.isYoutube)return it.rssUrl;const sep=it.rssUrl.includes('?')?'&':'?';return it.rssUrl+sep+'mode='+curMode;}"
            + "function modeLabel(){return curMode==='long'?'仅长播客/直播(去切片)':(curMode==='full'?'全部Full(含Shorts)':'去Shorts(含直播回放)');}"
            + "function setMode(m){curMode=m;document.querySelectorAll('#modeBar .pill').forEach(b=>b.classList.toggle('on',b.dataset.m===m));if(lastItems.length)renderItems();}"
            + "function renderItems(){const box=document.getElementById('res');"
            + "box.innerHTML=lastItems.map(it=>{const u=buildUrl(it);const tag=it.isYoutube?(it.source+' · '+modeLabel()):it.source;"
            + "return `<div class=\"card\"><div class=\"row\">${it.artwork?`<img class=\"cov\" src=\"${escHtml(it.artwork)}\"/>`:''}"
            + "<div class=\"meta\"><div class=\"tit\">${escHtml(it.title)}</div><div class=\"aut\">${escHtml(it.author||'')} ${it.count?('· '+escHtml(it.count)+'集'):''}</div>"
            + "<div class=\"tag\">${escHtml(tag)}</div></div></div><div class=\"urlprev\">${escHtml(u)}</div>"
            + "<div class=\"acts\"><a class=\"btn\" href=\"${escHtml(apLink(u))}\">在 AntennaPod 订阅</a>"
            + "<button type=\"button\" class=\"btn btn-sec\" data-u=\"${escHtml(u)}\" onclick=\"cp(this.dataset.u,this)\">复制 RSS</button></div></div>`;}).join('');}"
            + "async function doSearch(e){e.preventDefault();const q=document.getElementById('q').value.trim();if(!q)return;"
            + "const box=document.getElementById('res');box.innerHTML='<div class=\"sub\">正在检索...</div>';"
            + "try{const r=await fetch('/api/search?q='+encodeURIComponent(q));if(!r.ok)throw new Error('HTTP '+r.status);"
            + "const d=await r.json();if(d.error&&(!d.items||!d.items.length)){lastItems=[];box.innerHTML='<div class=\"card\">检索失败: '+escHtml(d.error)+'</div>';return;}"
            + "if(!d.items||!d.items.length){lastItems=[];box.innerHTML='<div class=\"card\">未找到匹配播客</div>';return;}"
            + "lastItems=d.items;renderItems();}catch(err){lastItems=[];box.innerHTML='<div class=\"card\">检索出错: '+escHtml(err.message||err)+'</div>';}}"
            + "async function checkYt(){const el=document.getElementById('ytst');el.textContent='正在检测...';"
            + "try{const r=await fetch('/api/ytcheck');if(!r.ok)throw new Error('HTTP '+r.status);const d=await r.json();"
            + "const lat=d.latencyMs!=null?(d.latencyMs+'ms '):'';"
            + "const pxInfo=d.proxyHealth?(' | 节点健康: '+d.proxyHealth):'';"
            + "el.textContent=(d.ok?'✅ 正常可播 ('+(d.client||'')+' '+d.mime+' '+(d.bitrateKbps?(d.bitrateKbps+'kbps '):'')+lat+Math.round((d.bytes||0)/1048576)+'MB'+(d.tailVerified?' · 尾字节校验通过':'')+')':'❌ '+(d.error||'检测失败'))+' | 代理: '+(d.proxy||'直连/路由')+' | Cookie: '+(d.hasCookie?'已配置':'未配置')+pxInfo;"
            + "}catch(err){el.textContent='❌ 检测请求失败: '+(err.message||err);}}"
            + "async function saveCfg(){const el=document.getElementById('ytst');const body={proxy:document.getElementById('px').value.trim()};"
            + "const ck=document.getElementById('ck').value.trim();if(ck||confirm('Cookie框为空，是否同时清空已保存Cookie?'))body.cookie=ck;"
            + "try{const r=await fetch('/api/ytcfg',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)});"
            + "if(!r.ok)throw new Error('HTTP '+r.status);const d=await r.json();el.textContent=d.ok?'已保存设置，正在重新检测...':'保存失败';if(d.ok)checkYt();"
            + "}catch(err){el.textContent='❌ 保存失败: '+(err.message||err);}}"
            + "</script></body></html>";
    }

    private static String quickItem(String name, String fullRssUrl) {
        boolean isHttps = fullRssUrl.startsWith("https://");
        String noProto = isHttps
            ? fullRssUrl.substring(8)
            : (fullRssUrl.startsWith("http://") ? fullRssUrl.substring(7) : fullRssUrl);
        String intent = "intent://" + noProto
            + "#Intent;scheme=" + (isHttps ? "https" : "http")
            + ";action=android.intent.action.VIEW;type=application/rss+xml;package=de.danoeh.antennapod;end";
        return "<div style=\"display:flex;justify-content:space-between;align-items:center;padding:6px 0;border-top:1px solid #1f2730\">"
            + "<span style=\"font-size:12px;font-weight:600;padding-right:6px\">" + xmlEsc(name) + "</span>"
            + "<span style=\"display:flex;gap:5px;flex-shrink:0\">"
            + "<a class=\"btn\" style=\"padding:5px 8px;font-size:11px\" href=\"" + intent + "\">订阅</a>"
            + "<button class=\"btn btn-sec\" style=\"padding:5px 7px;font-size:11px\" onclick=\"cp('" + fullRssUrl + "',this)\">复制</button>"
            + "</span></div>";
    }

    private static String resolveYoutubeChannelOrPlaylistTarget(String target) {
        if (target == null || target.isEmpty()) return null;
        if (target.startsWith("UC") && target.length() == 24) return target;
        if (target.startsWith("PL") || target.startsWith("UU") || target.startsWith("FL") || target.startsWith("OLAK5uy_")) {
            return target;
        }
        String decoded = urlDecode(target).trim();
        // If user did NOT explicitly pass @handle, search YouTube channels by keyword first to avoid 3-sub @name squatters!
        if (!decoded.startsWith("@")) {
            String searchCacheKey = "ytsearch:" + decoded.toLowerCase(Locale.ROOT);
            String cachedSearch = QUERY_TO_CID.get(searchCacheKey);
            if (cachedSearch != null && cachedSearch.startsWith("UC") && cachedSearch.length() == 24) {
                return cachedSearch;
            }
            JSONArray found = searchYoutubeChannels(decoded, 3);
            JSONObject topObj = found.optJSONObject(0);
            if (topObj != null) {
                String topUc = topObj.optString("channelId", "");
                if (topUc.startsWith("UC") && topUc.length() == 24) {
                    if (putQueryCacheEntry(searchCacheKey, topUc)) {
                        saveQueryCache();
                    }
                    return topUc;
                }
            }
        }
        String handle = decoded.startsWith("@") ? decoded : ("@" + decoded);
        String cacheKey = "ythandle:" + handle.toLowerCase(Locale.ROOT);
        String cached = QUERY_TO_CID.get(cacheKey);
        if (cached != null && cached.startsWith("UC") && cached.length() == 24) {
            return cached;
        }
        String encodedHandle = "@" + urlEncode(handle.substring(1));
        String uc = fetchYoutubeChannelIdFromUrl("https://www.youtube.com/" + encodedHandle);
        if (uc == null) {
            JSONArray found = searchYoutubeChannels(handle.substring(1), 3);
            JSONObject topObj = found.optJSONObject(0);
            if (topObj != null) {
                uc = topObj.optString("channelId", null);
            }
        }
        if (uc != null && putQueryCacheEntry(cacheKey, uc)) {
            saveQueryCache();
        }
        return uc;
    }

    private static JSONArray searchYoutubeChannels(String keyword, int maxItems) {
        JSONArray out = new JSONArray();
        if (keyword == null || keyword.trim().isEmpty()) return out;
        try {
            JSONObject clientObj = new JSONObject()
                .put("clientName", "WEB")
                .put("clientVersion", "2.20260708.00.00")
                .put("hl", "zh-TW");
            String vd = ytVisitorData;
            if (vd != null && !vd.isEmpty()) {
                clientObj.put("visitorData", vd);
            }
            JSONObject req = new JSONObject();
            req.put("query", keyword.trim());
            req.put("params", "EgIQAg=="); // Filter: Channels
            req.put("context", new JSONObject().put("client", clientObj));
            String resp = httpPostJson(
                "https://www.youtube.com/youtubei/v1/search?prettyPrint=false",
                req.toString(),
                BROWSER_UA,
                null,
                null,
                FEED_READ_TIMEOUT_MS);
            JSONObject root = new JSONObject(resp);
            captureVisitorData(root);
            List<JSONObject> renderers = new ArrayList<>();
            collectChannelRenderers(root, renderers);
            for (JSONObject cr : renderers) {
                if (out.length() >= maxItems) break;
                String cid = cr.optString("channelId", "");
                if (!cid.startsWith("UC") || cid.length() != 24) continue;
                String title = extractRunsText(cr.optJSONObject("title"));
                String handle = extractRunsText(cr.optJSONObject("subscriberCountText"));
                String subCount = extractRunsText(cr.optJSONObject("videoCountText"));
                String avatar = "";
                JSONObject thumbObj = cr.optJSONObject("thumbnail");
                JSONArray thumbs = (thumbObj != null) ? thumbObj.optJSONArray("thumbnails") : null;
                if (thumbs != null && thumbs.length() > 0) {
                    avatar = thumbs.getJSONObject(thumbs.length() - 1).optString("url", "");
                    if (avatar.startsWith("//")) avatar = "https:" + avatar;
                }
                JSONObject item = new JSONObject();
                item.put("channelId", cid);
                item.put("title", title.isEmpty() ? cid : title);
                item.put("handle", handle);
                item.put("subCount", subCount);
                item.put("avatar", avatar);
                out.put(item);
            }
        } catch (Exception e) {
            System.err.println("xyzrssd: searchYoutubeChannels err: " + e.getMessage());
        }
        return out;
    }

    private static void collectChannelRenderers(Object node, List<JSONObject> out) {
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            if (obj.has("channelRenderer")) {
                JSONObject cr = obj.optJSONObject("channelRenderer");
                if (cr != null) out.add(cr);
                return;
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    Object child = obj.opt(names.optString(i, ""));
                    if (child instanceof JSONObject || child instanceof JSONArray) {
                        collectChannelRenderers(child, out);
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                Object child = arr.opt(i);
                if (child instanceof JSONObject || child instanceof JSONArray) {
                    collectChannelRenderers(child, out);
                }
            }
        }
    }

    private static String fetchYoutubeChannelIdFromUrl(String url) {
        try {
            String html = httpGetString(url, 12000);
            Matcher m = YT_EXT_CHANNEL_HTML_RE.matcher(html);
            if (m.find()) return m.group(1);
        } catch (Exception e) {
            System.err.println("xyzrssd: fetchYoutubeChannelId err: " + e.getMessage());
        }
        return null;
    }

    static final class AtomEntry {
        final String videoId;
        final String title;
        final String author;
        final long publishedEpochSec;
        final String description;
        final String thumbnailUrl;
        final boolean isShortLink;

        AtomEntry(String videoId, String title, String author, long publishedEpochSec,
                  String description, String thumbnailUrl, boolean isShortLink) {
            this.videoId = videoId;
            this.title = title;
            this.author = author;
            this.publishedEpochSec = publishedEpochSec;
            this.description = description;
            this.thumbnailUrl = thumbnailUrl;
            this.isShortLink = isShortLink;
        }
    }

    static final class AtomFeedResult {
        final String channelTitle;
        final String channelAuthor;
        final LinkedHashMap<String, AtomEntry> entries;

        AtomFeedResult(String channelTitle, String channelAuthor, LinkedHashMap<String, AtomEntry> entries) {
            this.channelTitle = channelTitle;
            this.channelAuthor = channelAuthor;
            this.entries = entries;
        }
    }

    static AtomFeedResult parseYoutubeAtomFeed(String xml) {
        LinkedHashMap<String, AtomEntry> entries = new LinkedHashMap<>();
        if (xml == null || xml.trim().isEmpty()) {
            return new AtomFeedResult("", "", entries);
        }
        String channelTitle = "";
        String channelAuthor = "";
        try {
            DocumentBuilder db;
            synchronized (ATOM_DBF) {
                db = ATOM_DBF.newDocumentBuilder();
            }
            Document doc = db.parse(new InputSource(new StringReader(xml)));
            Element root = doc.getDocumentElement();
            if (root == null) return new AtomFeedResult("", "", entries);

            channelTitle = firstDirectChildText(root, "title");
            Element rootAuthor = firstDirectChildElement(root, "author");
            if (rootAuthor != null) {
                channelAuthor = firstDirectChildText(rootAuthor, "name");
            }

            NodeList entryNodes = root.getElementsByTagNameNS("*", "entry");
            if (entryNodes.getLength() == 0) {
                entryNodes = root.getElementsByTagName("entry");
            }
            for (int i = 0; i < entryNodes.getLength(); i++) {
                if (!(entryNodes.item(i) instanceof Element)) continue;
                Element entry = (Element) entryNodes.item(i);
                String vid = firstTagTextNS(entry, "http://www.youtube.com/xml/schemas/2015", "videoId", "yt:videoId");
                if (!YT_VID11_RE.matcher(vid).matches()) continue;
                String title = firstDirectChildText(entry, "title");
                String author = channelAuthor;
                Element entryAuthor = firstDirectChildElement(entry, "author");
                if (entryAuthor != null) {
                    String ea = firstDirectChildText(entryAuthor, "name");
                    if (!ea.isEmpty()) author = ea;
                }
                String pubStr = firstDirectChildText(entry, "published");
                long pubSec = 0L;
                if (!pubStr.isEmpty()) {
                    try {
                        pubSec = parseIsoInstant(pubStr).getEpochSecond();
                    } catch (Exception ignored) {}
                }
                boolean isShortLink = false;
                NodeList links = entry.getElementsByTagNameNS("*", "link");
                if (links.getLength() == 0) links = entry.getElementsByTagName("link");
                for (int j = 0; j < links.getLength(); j++) {
                    if (!(links.item(j) instanceof Element)) continue;
                    Element le = (Element) links.item(j);
                    String href = le.getAttribute("href");
                    if (href != null && href.contains("/shorts/")) {
                        isShortLink = true;
                    }
                }
                String desc = firstTagTextNS(entry, "http://search.yahoo.com/mrss/", "description", "media:description");
                String thumb = "";
                NodeList thumbs = entry.getElementsByTagNameNS("http://search.yahoo.com/mrss/", "thumbnail");
                if (thumbs.getLength() == 0) thumbs = entry.getElementsByTagName("media:thumbnail");
                if (thumbs.getLength() > 0 && thumbs.item(0) instanceof Element) {
                    thumb = ((Element) thumbs.item(0)).getAttribute("url");
                }
                entries.put(vid, new AtomEntry(vid, title, author, pubSec, desc, thumb, isShortLink));
            }
        } catch (Exception e) {
            System.err.println("xyzrssd: atom parse err: " + e.getMessage());
        }
        return new AtomFeedResult(channelTitle, channelAuthor, entries);
    }

    private static void trySetDbfFeature(DocumentBuilderFactory dbf, String feature, boolean val) {
        try {
            dbf.setFeature(feature, val);
        } catch (Exception ignored) {}
    }

    private static Element firstDirectChildElement(Element parent, String localName) {
        for (org.w3c.dom.Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element) {
                Element el = (Element) n;
                String ln = (el.getLocalName() != null) ? el.getLocalName() : el.getTagName();
                if (localName.equals(ln)) return el;
            }
        }
        return null;
    }

    private static String firstDirectChildText(Element parent, String localName) {
        Element el = firstDirectChildElement(parent, localName);
        return (el != null && el.getTextContent() != null) ? el.getTextContent().trim() : "";
    }

    private static String firstTagTextNS(Element parent, String ns, String localName, String fallbackTag) {
        NodeList nl = parent.getElementsByTagNameNS(ns, localName);
        if (nl.getLength() == 0) nl = parent.getElementsByTagName(fallbackTag);
        if (nl.getLength() > 0 && nl.item(0) != null && nl.item(0).getTextContent() != null) {
            return nl.item(0).getTextContent().trim();
        }
        return "";
    }

    private static String buildYoutubeAtomUrl(String resolved) {
        if (resolved == null || resolved.isEmpty()) return null;
        if (resolved.startsWith("UC") && resolved.length() == 24) {
            return "https://www.youtube.com/feeds/videos.xml?channel_id=" + urlEncode(resolved);
        }
        String pl = resolved.startsWith("VL") ? resolved.substring(2) : resolved;
        if (pl.startsWith("PL") || pl.startsWith("UU") || pl.startsWith("FL") || pl.startsWith("OLAK5uy_")) {
            return "https://www.youtube.com/feeds/videos.xml?playlist_id=" + urlEncode(pl);
        }
        return null;
    }

    private static long resolveYoutubePubEpoch(String vid, String relTimeText, AtomEntry atom,
                                              long nowSec, long[] prevEstimatedSec, boolean[] cacheDirty) {
        String pubCacheKey = "ytpub:" + vid;
        String exactKey = "ytpubx:" + vid;
        if (atom != null && atom.publishedEpochSec > 0L) {
            String prevVal = QUERY_TO_CID.get(pubCacheKey);
            String exactFlag = QUERY_TO_CID.get(exactKey);
            String atomStr = Long.toString(atom.publishedEpochSec);
            if (!"1".equals(exactFlag) || !atomStr.equals(prevVal)) {
                boolean changed = putQueryCacheEntry(pubCacheKey, atomStr);
                changed |= putQueryCacheEntry(exactKey, "1");
                if (changed) cacheDirty[0] = true;
            }
            return atom.publishedEpochSec;
        }
        String savedSec = QUERY_TO_CID.get(pubCacheKey);
        if (savedSec != null) {
            try {
                long parsed = Long.parseLong(savedSec);
                if (parsed > 0L) return parsed;
            } catch (NumberFormatException ignored) {}
        }
        long est = estimateEpochFromRelativeText(relTimeText, nowSec);
        if (est >= prevEstimatedSec[0]) {
            est = prevEstimatedSec[0] - 60L;
        }
        prevEstimatedSec[0] = est;
        if (putQueryCacheEntry(pubCacheKey, Long.toString(est))) {
            cacheDirty[0] = true;
        }
        return est;
    }

    private static long getCachedAudioLength(String videoId) {
        YtAudioStream s = YT_AUDIO_CACHE.get(videoId);
        return (s != null && s.isFresh() && s.contentLength > 0L) ? s.contentLength : 0L;
    }

    private static byte[] getOrBuildYoutubeFeed(String rawTarget, String selfUrl, String customTitle,
                                                String mode, long minSec, boolean forceRefresh) throws Exception {
        return getOrBuildYoutubeFeedInner(rawTarget, selfUrl, customTitle, mode, minSec, forceRefresh, true);
    }

    private static boolean matchesYtFilter(String title, long durSec, String mode, long customMinSec) {
        String lowerTit = (title == null) ? "" : title.toLowerCase(Locale.ROOT);
        boolean taggedShort = lowerTit.contains("#shorts") || lowerTit.contains("#short ");
        if (customMinSec > 0L && durSec < customMinSec) return false;
        if ("full".equals(mode)) {
            return true;
        }
        if ("ep".equals(mode)) {
            if (taggedShort || durSec <= 180L) return false;
            return YT_EP_TITLE_RE.matcher(title).find();
        }
        if ("long".equals(mode)) {
            // Skip Shorts (<=3m) and highlight clips (<20m unless tagged EPxxx / 第x集 and >=10m)
            if (taggedShort || durSec <= 180L) return false;
            if (durSec >= 1200L) return true;
            return durSec >= 600L && YT_EP_TITLE_RE.matcher(title).find();
        }
        // Default "noshorts": keep full videos + livestream VOD history, filter Shorts (<= 3 min or #shorts)
        return !taggedShort && durSec > 180L;
    }

    private static byte[] getOrBuildYoutubeFeedInner(String rawTarget, String selfUrl, String customTitle,
                                                     String mode, long minSec,
                                                     boolean forceRefresh, boolean allowSearchFallback) throws Exception {
        String resolved = resolveYoutubeChannelOrPlaylistTarget(rawTarget);
        if (resolved == null) return null;

        String cacheKey = "yt:" + resolved + ":" + mode + ":" + minSec + ":" + customTitle + ":" + selfUrl;
        CachedFeed stale = FEED_CACHE.get(cacheKey);
        if (!forceRefresh && stale != null && stale.isFresh()) {
            return stale.xmlBytes;
        }

        Object lock = FEED_LOCKS[(cacheKey.hashCode() & 0x7FFFFFFF) % FEED_LOCKS.length];
        synchronized (lock) {
            stale = FEED_CACHE.get(cacheKey);
            if (!forceRefresh && stale != null && stale.isFresh()) {
                return stale.xmlBytes;
            }

            String browseId;
            String channelLink;
            if (resolved.startsWith("UC") && resolved.length() == 24) {
                browseId = "VLUU" + resolved.substring(2);
                channelLink = "https://www.youtube.com/channel/" + resolved;
            } else if (resolved.startsWith("VL")) {
                browseId = resolved;
                channelLink = "https://www.youtube.com/playlist?list=" + resolved.substring(2);
            } else {
                browseId = "VL" + resolved;
                channelLink = "https://www.youtube.com/playlist?list=" + resolved;
            }

            // Fetch official YouTube Atom feed concurrently (short-lived thread -> 0 idle threads!)
            final String atomUrl = buildYoutubeAtomUrl(resolved);
            final AtomFeedResult[] atomHolder = new AtomFeedResult[1];
            Thread atomThread = null;
            if (atomUrl != null) {
                atomThread = new Thread(() -> {
                    try {
                        String xml = httpGetString(atomUrl, FAST_CONNECT_DIRECT_MS, ATOM_READ_TIMEOUT_MS);
                        atomHolder[0] = parseYoutubeAtomFeed(xml);
                    } catch (Exception ignored) {}
                }, "xyzrssd-atom");
                atomThread.setDaemon(true);
                atomThread.start();
            }

            JSONObject root = null;
            Exception browseErr = null;
            try {
                JSONObject clientObj = new JSONObject()
                    .put("clientName", "WEB")
                    .put("clientVersion", "2.20260708.00.00")
                    .put("hl", "zh-TW");
                String vd = ytVisitorData;
                if (vd != null && !vd.isEmpty()) {
                    clientObj.put("visitorData", vd);
                }
                JSONObject req = new JSONObject();
                req.put("browseId", browseId);
                req.put("context", new JSONObject().put("client", clientObj));

                String respStr = httpPostJson(
                    "https://www.youtube.com/youtubei/v1/browse?prettyPrint=false",
                    req.toString(),
                    BROWSER_UA,
                    null,
                    null,
                    FEED_READ_TIMEOUT_MS);
                root = new JSONObject(respStr);
                captureVisitorData(root);
            } catch (Exception err) {
                browseErr = err;
            }

            if (atomThread != null) {
                try {
                    atomThread.join(browseErr != null ? 5500L : 2000L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            }
            AtomFeedResult atomRes = atomHolder[0];
            Map<String, AtomEntry> atomMap = (atomRes != null) ? atomRes.entries : Collections.emptyMap();

            if (root == null) {
                // If InnerTube browse failed, prefer Atom fallback if available, else stale cache!
                if (atomRes != null && !atomMap.isEmpty()) {
                    PodcastChannel fb = buildYoutubeChannelFromAtom(
                        resolved, channelLink, selfUrl, customTitle, mode, atomRes);
                    if (!fb.episodes.isEmpty()) {
                        byte[] xml = renderRssXml(fb).getBytes(StandardCharsets.UTF_8);
                        FEED_CACHE.put(cacheKey, new CachedFeed(xml));
                        return xml;
                    }
                }
                if (!forceRefresh && stale != null && stale.isWithinStaleLimit()) {
                    System.err.println("xyzrssd: serving stale yt feed (" + resolved + "): "
                        + (browseErr != null ? browseErr.getMessage() : "browse failed"));
                    return stale.xmlBytes;
                }
                if (browseErr != null) throw browseErr;
                return null;
            }

            PodcastChannel ch = new PodcastChannel();
            ch.selfUrl = selfUrl;
            ch.link = channelLink;

            JSONObject plMeta = root.optJSONObject("metadata") != null
                ? root.getJSONObject("metadata").optJSONObject("playlistMetadataRenderer")
                : null;
            String rawPlTitle = (plMeta != null) ? plMeta.optString("title", "") : "";
            // Strip「...」上傳的影片 wrapper if present
            String cleanAuthor = rawPlTitle
                .replace("上傳的影片", "")
                .replace("上传的视频", "")
                .replace("Uploads from ", "")
                .replace("「", "")
                .replace("」", "")
                .trim();
            if (cleanAuthor.isEmpty() && atomRes != null && !atomRes.channelTitle.isEmpty()) {
                cleanAuthor = atomRes.channelTitle;
            }
            if (!cleanAuthor.isEmpty()) {
                ch.title = cleanAuthor;
                ch.author = cleanAuthor;
            }

            List<JSONObject> lockups = new ArrayList<>();
            List<JSONObject> legacyVideos = new ArrayList<>();
            List<JSONObject> shortsLockups = new ArrayList<>();
            collectYoutubeRenderers(root, lockups, legacyVideos, shortsLockups);

            long nowSec = System.currentTimeMillis() / 1000L;
            long[] prevEstimatedSec = new long[]{nowSec + 3600L};
            boolean[] cacheDirty = new boolean[]{false};

            for (JSONObject lvm : lockups) {
                String vid = lvm.optString("contentId", "");
                if (!YT_VID11_RE.matcher(vid).matches()) continue;

                JSONObject metaWrap = lvm.optJSONObject("metadata");
                JSONObject lmeta = (metaWrap != null) ? metaWrap.optJSONObject("lockupMetadataViewModel") : null;
                if (lmeta == null) continue;

                JSONObject titObj = lmeta.optJSONObject("title");
                String title = (titObj != null) ? titObj.optString("content", "").trim() : "";
                if (title.isEmpty()) continue;

                String badgeDurText = extractLockupDurationText(lvm);
                long durSec = parseColonDurationSec(badgeDurText);
                // Skip unarchived upcoming/active livestreams (no colon duration)
                if (durSec <= 0) continue;
                if (!matchesYtFilter(title, durSec, mode, minSec)) continue;

                if (ch.imageUrl.isEmpty()) {
                    String avatar = extractLockupAvatarUrl(lmeta);
                    if (!avatar.isEmpty()) {
                        ch.imageUrl = AVATAR_SIZE_RE.matcher(avatar).replaceAll("=s600-");
                    }
                }

                List<String> metaParts = extractLockupMetaParts(lmeta);
                if (!metaParts.isEmpty() && ch.author.isEmpty()) {
                    ch.author = metaParts.get(0);
                }
                if (!metaParts.isEmpty() && "Podcast".equals(ch.title)) {
                    ch.title = metaParts.get(0);
                }

                String relTimeText = "";
                StringBuilder descSb = new StringBuilder();
                descSb.append(title).append("\n\n");
                AtomEntry atom = atomMap.get(vid);
                if (atom != null && atom.description != null && !atom.description.isEmpty()) {
                    descSb.append(atom.description).append("\n\n");
                }
                for (String mp : metaParts) {
                    if (mp == null || mp.isEmpty()) continue;
                    descSb.append("· ").append(mp).append("\n");
                    if (YT_REL_TIME_RE.matcher(mp).find()) {
                        relTimeText = mp;
                    }
                }
                descSb.append("\nYouTube 原片: https://www.youtube.com/watch?v=").append(vid);

                long epEpochSec = resolveYoutubePubEpoch(vid, relTimeText, atom, nowSec, prevEstimatedSec, cacheDirty);

                EpisodeItem ep = new EpisodeItem();
                ep.guid = "yt:" + vid;
                ep.title = title;
                ep.description = descSb.toString();
                ep.audioUrl = BASE_URL + "/yt/audio/" + vid + ".m4a";
                ep.mimeType = "audio/mp4";
                ep.byteLength = getCachedAudioLength(vid);
                ep.durationSec = durSec;
                ep.pubInstant = Instant.ofEpochSecond(epEpochSec);
                ep.imageUrl = "https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg";
                ep.link = "https://www.youtube.com/watch?v=" + vid;
                ch.episodes.put(ep.guid, ep);
            }

            // Fallback for legacy playlistVideoRenderer / gridVideoRenderer / videoRenderer if lockups was empty
            if (ch.episodes.isEmpty() && !legacyVideos.isEmpty()) {
                for (JSONObject pvr : legacyVideos) {
                    String vid = pvr.optString("videoId", "");
                    if (!YT_VID11_RE.matcher(vid).matches()) continue;
                    String title = extractRunsText(pvr.optJSONObject("title"));
                    if (title.isEmpty()) continue;
                    long durSec = pvr.optLong("lengthSeconds", 0L);
                    if (durSec <= 0L) durSec = parseColonDurationSec(extractRunsText(pvr.optJSONObject("lengthText")));
                    if (durSec <= 0L) durSec = parseColonDurationSec(extractLegacyOverlayDuration(pvr));
                    if (durSec <= 0L) continue;
                    if (!matchesYtFilter(title, durSec, mode, minSec)) continue;

                    String relTimeText = extractRunsText(pvr.optJSONObject("publishedTimeText"));
                    AtomEntry atom = atomMap.get(vid);
                    long epEpochSec = resolveYoutubePubEpoch(
                        vid, relTimeText, atom, nowSec, prevEstimatedSec, cacheDirty);

                    StringBuilder descSb = new StringBuilder();
                    descSb.append(title).append("\n\n");
                    if (atom != null && atom.description != null && !atom.description.isEmpty()) {
                        descSb.append(atom.description).append("\n\n");
                    }
                    descSb.append("YouTube: https://www.youtube.com/watch?v=").append(vid);

                    EpisodeItem ep = new EpisodeItem();
                    ep.guid = "yt:" + vid;
                    ep.title = title;
                    ep.description = descSb.toString();
                    ep.audioUrl = BASE_URL + "/yt/audio/" + vid + ".m4a";
                    ep.mimeType = "audio/mp4";
                    ep.byteLength = getCachedAudioLength(vid);
                    ep.durationSec = durSec;
                    ep.pubInstant = Instant.ofEpochSecond(epEpochSec);
                    ep.imageUrl = "https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg";
                    ep.link = "https://www.youtube.com/watch?v=" + vid;
                    ch.episodes.put(ep.guid, ep);
                }
            }

            // Include Shorts items only when user explicitly chooses mode=full
            if ("full".equals(mode) && minSec <= 0L && !shortsLockups.isEmpty()) {
                for (JSONObject sl : shortsLockups) {
                    String vid = extractShortsVideoId(sl);
                    if (vid == null || ch.episodes.containsKey("yt:" + vid)) continue;
                    String title = extractShortsTitle(sl, vid);
                    AtomEntry atom = atomMap.get(vid);
                    long epEpochSec = resolveYoutubePubEpoch(vid, "", atom, nowSec, prevEstimatedSec, cacheDirty);
                    EpisodeItem ep = new EpisodeItem();
                    ep.guid = "yt:" + vid;
                    ep.title = "[Short] " + title;
                    ep.description = title + "\n\nYouTube Shorts: https://www.youtube.com/shorts/" + vid;
                    ep.audioUrl = BASE_URL + "/yt/audio/" + vid + ".m4a";
                    ep.mimeType = "audio/mp4";
                    ep.byteLength = getCachedAudioLength(vid);
                    ep.durationSec = 60L;
                    ep.pubInstant = Instant.ofEpochSecond(epEpochSec);
                    ep.imageUrl = "https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg";
                    ep.link = "https://www.youtube.com/shorts/" + vid;
                    ch.episodes.put(ep.guid, ep);
                }
            }

            if (cacheDirty[0]) {
                saveQueryCache();
            }

            if (YT_NEGANCHOR_CID.equals(resolved)) {
                ch.title = (customTitle != null && !customTitle.isEmpty()) ? customTitle : YT_NEGANCHOR_TITLE;
                ch.author = YT_NEGANCHOR_AUTHOR;
            } else if (customTitle != null && !customTitle.isEmpty()) {
                ch.title = customTitle;
            }
            if (ch.description == null || ch.description.isEmpty()) {
                ch.description = ch.title + " · " + ch.author + " (Jelly Star 本地 YouTube 纯音频播客桥接 · mode=" + mode + ")";
            }
            if (ch.imageUrl.isEmpty() && !ch.episodes.isEmpty()) {
                ch.imageUrl = ch.episodes.values().iterator().next().imageUrl;
            }
            if (ch.episodes.isEmpty()) {
                // If browse returned 0 raw renderers at all (e.g. layout change), fall back to Atom entries if present
                if (lockups.isEmpty() && legacyVideos.isEmpty() && atomRes != null && !atomMap.isEmpty()) {
                    PodcastChannel fb = buildYoutubeChannelFromAtom(
                        resolved, channelLink, selfUrl, customTitle, mode, atomRes);
                    if (!fb.episodes.isEmpty()) {
                        byte[] xml = renderRssXml(fb).getBytes(StandardCharsets.UTF_8);
                        FEED_CACHE.put(cacheKey, new CachedFeed(xml));
                        return xml;
                    }
                }
                // If an @handle squatter channel had 0 long-form videos (e.g. @李天豪 3-sub squatter vs real @Tenhao1978),
                // automatically search YouTube channels by the channel title / rawTarget and retry once!
                if (allowSearchFallback) {
                    String fallbackKw;
                    if (!cleanAuthor.isEmpty()) {
                        fallbackKw = cleanAuthor;
                    } else {
                        String dec = urlDecode(rawTarget);
                        fallbackKw = (dec.startsWith("@") ? dec.substring(1) : dec).trim();
                    }
                    if (!fallbackKw.isEmpty()) {
                        JSONArray alts = searchYoutubeChannels(fallbackKw, 4);
                        for (int i = 0; i < alts.length(); i++) {
                            String altCid = alts.getJSONObject(i).optString("channelId", "");
                            if (!altCid.isEmpty() && !altCid.equals(resolved)) {
                                byte[] fbXml = getOrBuildYoutubeFeedInner(
                                    altCid, selfUrl, customTitle, mode, minSec, forceRefresh, false);
                                if (fbXml != null) return fbXml;
                            }
                        }
                    }
                }
                if (!forceRefresh && stale != null && stale.isWithinStaleLimit()) {
                    return stale.xmlBytes;
                }
                return null;
            }

            byte[] xml = renderRssXml(ch).getBytes(StandardCharsets.UTF_8);
            FEED_CACHE.put(cacheKey, new CachedFeed(xml));
            return xml;
        }
    }

    private static PodcastChannel buildYoutubeChannelFromAtom(String resolved, String channelLink, String selfUrl,
                                                            String customTitle, String mode, AtomFeedResult atomRes) {
        PodcastChannel ch = new PodcastChannel();
        ch.selfUrl = selfUrl;
        ch.link = channelLink;
        String title = (customTitle != null && !customTitle.isEmpty())
            ? customTitle
            : (YT_NEGANCHOR_CID.equals(resolved) ? YT_NEGANCHOR_TITLE
                : (!atomRes.channelTitle.isEmpty() ? atomRes.channelTitle : "YouTube Podcast"));
        String author = YT_NEGANCHOR_CID.equals(resolved) ? YT_NEGANCHOR_AUTHOR
            : (!atomRes.channelAuthor.isEmpty() ? atomRes.channelAuthor : title);
        ch.title = title;
        ch.author = author;
        ch.description = title + " · " + author + " (Atom 降级源 · mode=" + mode + ")";

        for (AtomEntry ae : atomRes.entries.values()) {
            String lowerTit = ae.title.toLowerCase(Locale.ROOT);
            boolean isShort = ae.isShortLink || lowerTit.contains("#shorts") || lowerTit.contains("#short ");
            if (!"full".equals(mode) && isShort) continue;
            EpisodeItem ep = new EpisodeItem();
            ep.guid = "yt:" + ae.videoId;
            ep.title = ae.title.isEmpty() ? ae.videoId : ae.title;
            ep.description = (ae.description != null && !ae.description.isEmpty())
                ? (ae.description + "\n\nYouTube 原片: https://www.youtube.com/watch?v=" + ae.videoId)
                : (ep.title + "\n\nYouTube 原片: https://www.youtube.com/watch?v=" + ae.videoId);
            ep.audioUrl = BASE_URL + "/yt/audio/" + ae.videoId + ".m4a";
            ep.mimeType = "audio/mp4";
            ep.byteLength = getCachedAudioLength(ae.videoId);
            ep.pubInstant = (ae.publishedEpochSec > 0L) ? Instant.ofEpochSecond(ae.publishedEpochSec) : Instant.now();
            ep.imageUrl = (ae.thumbnailUrl != null && !ae.thumbnailUrl.isEmpty())
                ? ae.thumbnailUrl
                : ("https://i.ytimg.com/vi/" + ae.videoId + "/hqdefault.jpg");
            ep.link = "https://www.youtube.com/watch?v=" + ae.videoId;
            ch.episodes.put(ep.guid, ep);
            if (ch.imageUrl.isEmpty()) ch.imageUrl = ep.imageUrl;
        }
        return ch;
    }

    private static String extractLegacyOverlayDuration(JSONObject renderer) {
        try {
            JSONArray overlays = renderer.optJSONArray("thumbnailOverlays");
            if (overlays == null) return "";
            for (int i = 0; i < overlays.length(); i++) {
                JSONObject ov = overlays.optJSONObject(i);
                JSONObject ts = (ov != null) ? ov.optJSONObject("thumbnailOverlayTimeStatusRenderer") : null;
                if (ts != null) {
                    String t = extractRunsText(ts.optJSONObject("text"));
                    if (!t.isEmpty()) return t;
                }
            }
        } catch (Exception ignored) {}
        return "";
    }

    private static void collectYoutubeRenderers(Object node, List<JSONObject> lockups,
                                                List<JSONObject> legacy, List<JSONObject> shorts) {
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            if (obj.has("lockupViewModel")) {
                JSONObject lvm = obj.optJSONObject("lockupViewModel");
                if (lvm != null) lockups.add(lvm);
                return;
            }
            if (obj.has("playlistVideoRenderer")) {
                JSONObject pvr = obj.optJSONObject("playlistVideoRenderer");
                if (pvr != null) legacy.add(pvr);
                return;
            }
            if (obj.has("gridVideoRenderer")) {
                JSONObject gvr = obj.optJSONObject("gridVideoRenderer");
                if (gvr != null) legacy.add(gvr);
                return;
            }
            if (obj.has("videoRenderer")) {
                JSONObject vr = obj.optJSONObject("videoRenderer");
                if (vr != null) legacy.add(vr);
                return;
            }
            if (obj.has("shortsLockupViewModel")) {
                JSONObject sl = obj.optJSONObject("shortsLockupViewModel");
                if (sl != null) shorts.add(sl);
                return;
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String k = names.optString(i, "");
                    Object child = obj.opt(k);
                    if (child instanceof JSONObject || child instanceof JSONArray) {
                        collectYoutubeRenderers(child, lockups, legacy, shorts);
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                Object child = arr.opt(i);
                if (child instanceof JSONObject || child instanceof JSONArray) {
                    collectYoutubeRenderers(child, lockups, legacy, shorts);
                }
            }
        }
    }

    private static String extractShortsVideoId(JSONObject sl) {
        try {
            JSONObject onTap = sl.optJSONObject("onTap");
            JSONObject cmd = (onTap != null) ? onTap.optJSONObject("innertubeCommand") : null;
            JSONObject rwe = (cmd != null) ? cmd.optJSONObject("reelWatchEndpoint") : null;
            String vid = (rwe != null) ? rwe.optString("videoId", "") : "";
            return YT_VID11_RE.matcher(vid).matches() ? vid : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String extractShortsTitle(JSONObject sl, String fallbackVid) {
        try {
            JSONObject om = sl.optJSONObject("overlayMetadata");
            JSONObject pt = (om != null) ? om.optJSONObject("primaryText") : null;
            String c = (pt != null) ? pt.optString("content", "").trim() : "";
            if (!c.isEmpty()) return c;
            String acc = sl.optString("accessibilityText", "").trim();
            if (!acc.isEmpty()) return acc;
        } catch (Exception ignored) {}
        return fallbackVid;
    }

    private static String extractLockupDurationText(JSONObject lvm) {
        try {
            JSONObject ci = lvm.optJSONObject("contentImage");
            JSONObject tvm = (ci != null) ? ci.optJSONObject("thumbnailViewModel") : null;
            JSONArray overlays = (tvm != null) ? tvm.optJSONArray("overlays") : null;
            if (overlays == null) return "";
            for (int i = 0; i < overlays.length(); i++) {
                JSONObject ov = overlays.optJSONObject(i);
                if (ov == null) continue;
                JSONObject tb = ov.optJSONObject("thumbnailBottomOverlayViewModel");
                JSONArray badges = (tb != null) ? tb.optJSONArray("badges") : null;
                if (badges == null) {
                    JSONObject ob = ov.optJSONObject("thumbnailOverlayBadgeViewModel");
                    badges = (ob != null) ? ob.optJSONArray("thumbnailBadges") : null;
                }
                if (badges == null) continue;
                for (int j = 0; j < badges.length(); j++) {
                    JSONObject bg = badges.optJSONObject(j);
                    JSONObject bvm = (bg != null) ? bg.optJSONObject("thumbnailBadgeViewModel") : null;
                    if (bvm != null) {
                        String t = bvm.optString("text", "").trim();
                        if (!t.isEmpty()) return t;
                    }
                }
            }
        } catch (Exception ignored) {}
        return "";
    }

    private static String extractLockupAvatarUrl(JSONObject lmeta) {
        try {
            JSONObject img = lmeta.optJSONObject("image");
            JSONObject dav = (img != null) ? img.optJSONObject("decoratedAvatarViewModel") : null;
            JSONObject avWrap = (dav != null) ? dav.optJSONObject("avatar") : null;
            JSONObject avm = (avWrap != null) ? avWrap.optJSONObject("avatarViewModel") : null;
            JSONObject avImg = (avm != null) ? avm.optJSONObject("image") : null;
            JSONArray sources = (avImg != null) ? avImg.optJSONArray("sources") : null;
            if (sources != null && sources.length() > 0) {
                return sources.getJSONObject(sources.length() - 1).optString("url", "");
            }
        } catch (Exception ignored) {}
        return "";
    }

    private static List<String> extractLockupMetaParts(JSONObject lmeta) {
        List<String> out = new ArrayList<>();
        try {
            JSONObject m = lmeta.optJSONObject("metadata");
            JSONObject cm = (m != null) ? m.optJSONObject("contentMetadataViewModel") : null;
            JSONArray rows = (cm != null) ? cm.optJSONArray("metadataRows") : null;
            if (rows == null) return out;
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                JSONArray parts = (row != null) ? row.optJSONArray("metadataParts") : null;
                if (parts == null) continue;
                for (int j = 0; j < parts.length(); j++) {
                    JSONObject p = parts.optJSONObject(j);
                    JSONObject txt = (p != null) ? p.optJSONObject("text") : null;
                    if (txt != null) {
                        String c = txt.optString("content", "").trim();
                        if (!c.isEmpty()) out.add(c);
                    }
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static String extractRunsText(JSONObject obj) {
        if (obj == null) return "";
        String simple = obj.optString("simpleText", "");
        if (!simple.isEmpty()) return simple;
        JSONArray runs = obj.optJSONArray("runs");
        if (runs == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject r = runs.optJSONObject(i);
            if (r != null) sb.append(r.optString("text", ""));
        }
        return sb.toString().trim();
    }

    private static long parseColonDurationSec(String text) {
        if (text == null) return 0L;
        int start = 0;
        int end = text.length();
        while (start < end && text.charAt(start) <= ' ') start++;
        while (end > start && text.charAt(end - 1) <= ' ') end--;
        if (start >= end) return 0L;
        long total = 0L;
        long cur = 0L;
        int digits = 0;
        int parts = 0;
        boolean spaceAfterDigit = false;
        for (int i = start; i < end; i++) {
            char c = text.charAt(i);
            if (c >= '0' && c <= '9') {
                if (spaceAfterDigit) return 0L;
                cur = cur * 10L + (c - '0');
                digits++;
            } else if (c == ':') {
                if (digits == 0) return 0L;
                total = total * 60L + cur;
                cur = 0L;
                digits = 0;
                spaceAfterDigit = false;
                parts++;
                if (parts > 2) return 0L;
            } else if (c <= ' ') {
                if (digits > 0) spaceAfterDigit = true;
            } else {
                return 0L;
            }
        }
        if (digits == 0 || parts < 1) return 0L;
        return total * 60L + cur;
    }

    private static long estimateEpochFromRelativeText(String text, long nowSec) {
        if (text == null || text.isEmpty()) return nowSec;
        Matcher m = YT_REL_TIME_RE.matcher(text);
        if (!m.find()) return nowSec;
        long n;
        try {
            n = Long.parseLong(m.group(1));
        } catch (NumberFormatException e) {
            return nowSec;
        }
        String unit = m.group(2).toLowerCase(Locale.ROOT);
        long mult = 1L;
        if (unit.startsWith("分") || unit.startsWith("min")) mult = 60L;
        else if (unit.contains("時") || unit.contains("时") || unit.startsWith("hour")) mult = 3600L;
        else if (unit.equals("天") || unit.equals("日") || unit.startsWith("day")) mult = 86400L;
        else if (unit.equals("週") || unit.equals("周") || unit.startsWith("week")) mult = 7L * 86400L;
        else if (unit.contains("月") || unit.startsWith("month")) mult = 30L * 86400L;
        else if (unit.equals("年") || unit.startsWith("year")) mult = 365L * 86400L;
        return nowSec - (n * mult);
    }

    private static void captureVisitorData(JSONObject root) {
        if (root == null) return;
        JSONObject rc = root.optJSONObject("responseContext");
        if (rc == null) return;
        String vd = rc.optString("visitorData", "").trim();
        if (!vd.isEmpty()) {
            ytVisitorData = vd;
        }
    }

    private static void clearRejectedClients() {
        synchronized (YT_REJECTED_CLIENTS) {
            YT_REJECTED_CLIENTS.clear();
        }
    }

    private static void recordRejectedClient(String videoId, String clientKey) {
        if (videoId == null || videoId.isEmpty() || clientKey == null || clientKey.isEmpty()) return;
        long expireAt = System.currentTimeMillis() + CLIENT_REJECTION_TTL_MS;
        synchronized (YT_REJECTED_CLIENTS) {
            Map<String, Long> perVideo = YT_REJECTED_CLIENTS.remove(videoId);
            if (perVideo == null) {
                perVideo = new LinkedHashMap<>();
            }
            perVideo.put(clientKey, expireAt);
            YT_REJECTED_CLIENTS.put(videoId, perVideo);
            while (YT_REJECTED_CLIENTS.size() > MAX_TRACKED_REJECTED_VIDEOS) {
                String oldest = YT_REJECTED_CLIENTS.keySet().iterator().next();
                YT_REJECTED_CLIENTS.remove(oldest);
            }
        }
    }

    private static List<YtClientProfile> orderedYoutubePlayerProfiles(String videoId) {
        List<YtClientProfile> base = new ArrayList<>(5);
        if (!ytUserCookie.isEmpty()) {
            base.add(PROFILE_TVHTML5);
            base.add(PROFILE_TVHTML5_LEGACY);
        }
        base.add(PROFILE_VISIONOS);
        base.add(PROFILE_ANDROID_VR);
        base.add(PROFILE_IOS_PRODUCER);

        long now = System.currentTimeMillis();
        List<String> rejected = new ArrayList<>();
        synchronized (YT_REJECTED_CLIENTS) {
            Map<String, Long> perVideo = YT_REJECTED_CLIENTS.get(videoId);
            if (perVideo != null) {
                perVideo.entrySet().removeIf(e -> e.getValue() <= now);
                if (perVideo.isEmpty()) {
                    YT_REJECTED_CLIENTS.remove(videoId);
                } else {
                    rejected.addAll(perVideo.keySet());
                }
            }
        }
        if (rejected.isEmpty()) return base;

        // Move previously 403-rejected clients for this videoId to the back, keeping them as final fallback
        List<YtClientProfile> preferred = new ArrayList<>(base.size());
        List<YtClientProfile> deprioritized = new ArrayList<>(base.size());
        for (YtClientProfile p : base) {
            if (rejected.contains(p.profileKey)) {
                deprioritized.add(p);
            } else {
                preferred.add(p);
            }
        }
        preferred.addAll(deprioritized);
        return preferred;
    }

    private static long parseRetryAfterMs(String headerValue) {
        if (headerValue == null) return -1L;
        String trimmed = headerValue.trim();
        if (trimmed.isEmpty()) return -1L;
        try {
            long secs = Long.parseLong(trimmed);
            return (secs >= 0L) ? (secs * 1000L) : -1L;
        } catch (NumberFormatException ignored) {
            return -1L;
        }
    }

    private static long computeRateLimitBackoffMs(int statusCode, long retryAfterMs, int priorHits) {
        if (statusCode != 429 && statusCode != 503) return -1L;
        if (retryAfterMs >= 0L) {
            return Math.min(RATE_LIMIT_BACKOFF_MAX_MS, Math.max(0L, retryAfterMs));
        }
        int shift = Math.min(Math.max(priorHits, 0), 3);
        return Math.min(RATE_LIMIT_BACKOFF_MAX_MS, RATE_LIMIT_BACKOFF_BASE_MS << shift);
    }

    private static void sleepQuietly(long ms) {
        if (ms <= 0L) return;
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private static String handleYtCheckApi(String videoId) {
        long t0 = System.currentTimeMillis();
        try {
            Proxy activeProxy = getPreferredYoutubeProxy(true);
            YtAudioStream s = resolveYoutubeAudioStream(videoId, true);
            long latencyMs = Math.max(0L, System.currentTimeMillis() - t0);
            JSONObject o = new JSONObject();
            o.put("ok", s != null);
            o.put("proxy", describeProxy(s != null ? s.proxy : activeProxy));
            o.put("latencyMs", latencyMs);
            o.put("proxyHealth", summarizeProxyHealth());
            o.put("hasCookie", !ytUserCookie.isEmpty());
            o.put("hasVisitorData", !ytVisitorData.isEmpty());
            if (s != null) {
                o.put("client", s.clientKey);
                o.put("mime", s.mimeType);
                o.put("bytes", s.contentLength);
                o.put("bitrateKbps", s.bitrateKbps);
                o.put("sampleRateHz", s.sampleRateHz);
                o.put("tailVerified", s.tailVerified);
            } else {
                o.put("error", ytLastResolveError.isEmpty() ? "无法解析音频流" : ytLastResolveError);
            }
            return o.toString();
        } catch (Exception e) {
            return "{\"ok\":false,\"error\":\"check error\"}";
        }
    }

    private static String describeProxy(Proxy p) {
        if (p == null || p == Proxy.NO_PROXY) return "";
        return p.type().name() + " " + String.valueOf(p.address());
    }

    private static YtAudioStream resolveYoutubeAudioStream(String videoId, boolean forceRefresh) {
        if (!forceRefresh) {
            YtAudioStream cached = YT_AUDIO_CACHE.get(videoId);
            if (cached != null && cached.isFresh()
                    && cached.proxyGen == PROXY_GEN.get()
                    && !isProxyInCooldown(cached.proxy)) {
                cached.touch();
                return cached;
            }
        }
        // Coalesce concurrent HEAD + GET resolves for the same videoId
        Object lock = RESOLVE_LOCKS[(videoId.hashCode() & 0x7FFFFFFF) % RESOLVE_LOCKS.length];
        synchronized (lock) {
            if (!forceRefresh) {
                YtAudioStream cached = YT_AUDIO_CACHE.get(videoId);
                if (cached != null && cached.isFresh()
                        && cached.proxyGen == PROXY_GEN.get()
                        && !isProxyInCooldown(cached.proxy)) {
                    cached.touch();
                    return cached;
                }
            }
            ytLastResolveError = "";
            List<Proxy> proxyChain = buildYoutubeProxyChain(forceRefresh);
            List<YtClientProfile> profiles = orderedYoutubePlayerProfiles(videoId);

            int rateLimitHits = 0;
            for (Proxy px : proxyChain) {
                Proxy effProxy = (px != null) ? px : Proxy.NO_PROXY;
                int unauthTriedOnPx = 0;
                int loginRequiredOnPx = 0;
                boolean succeededOnPx = false;
                for (YtClientProfile profile : profiles) {
                    if (!profile.authenticated) unauthTriedOnPx++;
                    YtAudioStream candidate;
                    try {
                        candidate = queryInnerTubeAudio(videoId, profile, effProxy);
                    } catch (YtTransportException transportErr) {
                        ytLastResolveError = transportErr.getMessage();
                        recordProxyFailure(effProxy, ytLastResolveError);
                        break; // Fail fast: do not retry 4 more clients on a dead/EOF proxy
                    } catch (YtHttpStatusException httpErr) {
                        ytLastResolveError = httpErr.getMessage();
                        long backoff = computeRateLimitBackoffMs(
                            httpErr.statusCode, httpErr.retryAfterMs, rateLimitHits);
                        if (backoff >= 0L) {
                            rateLimitHits++;
                            System.err.println("xyzrssd: rate-limited (" + httpErr.statusCode
                                + ") on " + profile.profileKey + ", backoff=" + backoff + "ms");
                            sleepQuietly(backoff);
                        }
                        continue;
                    }
                    if (candidate == null) {
                        if (!profile.authenticated && ytLastResolveError.startsWith("LOGIN_REQUIRED")) {
                            loginRequiredOnPx++;
                        }
                        continue;
                    }

                    // NeriPlayer-style tail-byte probe: catch 403-after-first-1MB streams BEFORE caching!
                    if (candidate.contentLength > 1L) {
                        int tailCode = probeUpstreamTailByte(candidate);
                        if (tailCode == 403) {
                            System.err.println("xyzrssd: tail probe 403 rejected " + profile.profileKey
                                + " for " + videoId + ", trying next client");
                            recordRejectedClient(videoId, profile.profileKey);
                            ytLastResolveError = profile.profileKey + " tail 403";
                            continue;
                        }
                        if (tailCode == 206 || tailCode == 200) {
                            candidate = candidate.withContentLengthAndTail(candidate.contentLength, true);
                        }
                    }

                    succeededOnPx = true;
                    YT_AUDIO_CACHE.put(videoId, candidate);
                    return candidate;
                }
                if (!succeededOnPx && unauthTriedOnPx > 0 && loginRequiredOnPx >= unauthTriedOnPx) {
                    recordProxyFailure(effProxy, "LOGIN_REQUIRED");
                }
            }
            return null;
        }
    }

    private static int probeUpstreamTailByte(YtAudioStream stream) {
        long lastByte = stream.contentLength - 1L;
        if (lastByte <= 0L) return -1;
        HttpURLConnection conn = null;
        try {
            conn = openUpstreamAudioConn(
                stream.url, "bytes=" + lastByte + "-" + lastByte, false,
                stream.proxy, stream.userAgent, connectTimeoutForProxy(stream.proxy), 7000);
            return conn.getResponseCode();
        } catch (IOException err) {
            if (isTransportFailure(err)) {
                recordProxyFailure(stream.proxy, err.getMessage());
            }
            return -1;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String appendYouTubeConsentCookie(String cookieStr) {
        if (cookieStr == null || cookieStr.trim().isEmpty()) return "SOCS=CAI";
        if (cookieStr.contains("SOCS=")) return cookieStr.trim();
        return cookieStr.trim() + "; SOCS=CAI";
    }

    private static String buildSapisidAuthHeader(String cookieStr, String origin) {
        if (cookieStr == null || cookieStr.isEmpty()) return null;
        String sapisid = extractCookieValue(cookieStr, "SAPISID");
        if (sapisid == null) sapisid = extractCookieValue(cookieStr, "__Secure-3PAPISID");
        if (sapisid == null) sapisid = extractCookieValue(cookieStr, "__Secure-1PAPISID");
        if (sapisid == null) sapisid = extractCookieValue(cookieStr, "APISID");
        String sapisid1P = extractCookieValue(cookieStr, "__Secure-1PAPISID");
        String sapisid3P = extractCookieValue(cookieStr, "__Secure-3PAPISID");
        if ((sapisid == null || sapisid.isEmpty())
                && (sapisid1P == null || sapisid1P.isEmpty())
                && (sapisid3P == null || sapisid3P.isEmpty())) {
            return null;
        }
        long ts = System.currentTimeMillis() / 1000L;
        StringBuilder sb = new StringBuilder(192);
        if (sapisid != null && !sapisid.isEmpty()) {
            appendSidHashScheme(sb, "SAPISIDHASH", sapisid, origin, ts);
        }
        if (sapisid1P != null && !sapisid1P.isEmpty()) {
            appendSidHashScheme(sb, "SAPISID1PHASH", sapisid1P, origin, ts);
        }
        if (sapisid3P != null && !sapisid3P.isEmpty()) {
            appendSidHashScheme(sb, "SAPISID3PHASH", sapisid3P, origin, ts);
        }
        return sb.length() > 0 ? sb.toString() : null;
    }

    private static void appendSidHashScheme(StringBuilder sb, String scheme, String sid,
                                            String origin, long ts) {
        try {
            String input = ts + " " + sid + " " + origin;
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            if (sb.length() > 0) sb.append(' ');
            sb.append(scheme).append(' ').append(ts).append('_');
            for (byte b : digest) {
                sb.append(HEX_CHARS[(b >>> 4) & 0x0F]);
                sb.append(HEX_CHARS[b & 0x0F]);
            }
        } catch (Exception ignored) {}
    }

    private static String extractCookieValue(String cookieStr, String key) {
        int start = 0;
        int len = cookieStr.length();
        int keyLen = key.length();
        while (start <= len) {
            int semi = cookieStr.indexOf(';', start);
            int end = (semi >= 0) ? semi : len;
            int pStart = start;
            while (pStart < end && cookieStr.charAt(pStart) <= ' ') pStart++;
            int eq = cookieStr.indexOf('=', pStart);
            if (eq > pStart && eq < end) {
                int kEnd = eq;
                while (kEnd > pStart && cookieStr.charAt(kEnd - 1) <= ' ') kEnd--;
                if (kEnd - pStart == keyLen && cookieStr.regionMatches(pStart, key, 0, keyLen)) {
                    int vStart = eq + 1;
                    int vEnd = end;
                    while (vStart < vEnd && cookieStr.charAt(vStart) <= ' ') vStart++;
                    while (vEnd > vStart && cookieStr.charAt(vEnd - 1) <= ' ') vEnd--;
                    return cookieStr.substring(vStart, vEnd);
                }
            }
            start = (semi >= 0) ? (semi + 1) : (len + 1);
        }
        return null;
    }

    private static long resolveQueryContentLength(String url) {
        if (url == null || url.isEmpty()) return 0L;
        Matcher m = YT_CLEN_RE.matcher(url);
        if (m.find()) {
            try {
                long v = Long.parseLong(m.group(1));
                if (v > 0L) return v;
            } catch (NumberFormatException ignored) {}
        }
        return 0L;
    }

    private static long parseContentRangeTotal(String contentRange) {
        if (contentRange == null || contentRange.isEmpty()) return 0L;
        Matcher m = YT_CONTENT_RANGE_TOTAL_RE.matcher(contentRange.trim());
        if (m.find()) {
            try {
                long v = Long.parseLong(m.group(1));
                if (v > 0L) return v;
            } catch (NumberFormatException ignored) {}
        }
        return 0L;
    }

    private static long parseUnsatisfiedRangeTotal(String contentRange) {
        if (contentRange == null || contentRange.isEmpty()) return 0L;
        Matcher m = YT_UNSATISFIED_RANGE_RE.matcher(contentRange.trim());
        if (m.find()) {
            try {
                long v = Long.parseLong(m.group(1));
                if (v > 0L) return v;
            } catch (NumberFormatException ignored) {}
        }
        return 0L;
    }

    private static int mimePreferenceScore(String mime) {
        if (mime == null) return 0;
        String m = mime.toLowerCase(Locale.US);
        if ("audio/mp4".equals(m) || "audio/m4a".equals(m) || "audio/aac".equals(m)) return 2;
        if ("audio/webm".equals(m)) return 1;
        return 0;
    }

    private static YtAudioCandidate selectBestAudioCandidate(List<YtAudioCandidate> all) {
        if (all == null || all.isEmpty()) return null;
        List<YtAudioCandidate> m4a = new ArrayList<>();
        List<YtAudioCandidate> others = new ArrayList<>();
        for (YtAudioCandidate c : all) {
            if (c.mimeScore == 2) m4a.add(c);
            else others.add(c);
        }
        // Hard preference for M4A/MP4/AAC for AntennaPod seek & container compatibility
        List<YtAudioCandidate> pool = !m4a.isEmpty() ? m4a : others;
        pool.sort((a, b) -> {
            int cmp = Integer.compare(a.bitrate, b.bitrate);
            if (cmp != 0) return cmp;
            cmp = Integer.compare(a.sampleRate, b.sampleRate);
            if (cmp != 0) return cmp;
            return Long.compare(a.contentLength, b.contentLength);
        });
        // NeriPlayer HIGH tier: prefer smallest candidate >= 128 kbps (standard itag 140 AAC-LC),
        // falling back to highest available below 128 kbps if none reach 128 kbps
        for (YtAudioCandidate c : pool) {
            if (c.bitrate >= 128_000) return c;
        }
        return pool.get(pool.size() - 1);
    }

    private static void collectDirectAudioCandidates(JSONArray fmts, List<YtAudioCandidate> out) {
        if (fmts == null) return;
        for (int i = 0; i < fmts.length(); i++) {
            JSONObject f = fmts.optJSONObject(i);
            if (f == null) continue;
            String url = f.optString("url", "").trim();
            String rawMime = f.optString("mimeType", "").trim();
            if (url.isEmpty() || !rawMime.startsWith("audio/")) continue;
            int semi = rawMime.indexOf(';');
            String mime = (semi > 0) ? rawMime.substring(0, semi).trim() : rawMime;
            int bitrate = f.optInt("bitrate", 0);
            if (bitrate <= 0) bitrate = f.optInt("averageBitrate", 0);
            int sampleRate = 0;
            try {
                String sr = f.optString("audioSampleRate", "0").trim();
                if (!sr.isEmpty()) sampleRate = Integer.parseInt(sr);
            } catch (NumberFormatException ignored) {}
            long len = 0L;
            try {
                String cl = f.optString("contentLength", "0").trim();
                if (!cl.isEmpty()) len = Long.parseLong(cl);
            } catch (NumberFormatException ignored) {}
            if (len <= 0L) {
                len = resolveQueryContentLength(url);
            }
            out.add(new YtAudioCandidate(url, mime, mimePreferenceScore(mime), bitrate, sampleRate, len));
        }
    }

    private static String ensureGfeUserAgent(String ua) {
        if (ua == null || ua.isEmpty()) return "";
        return ua.contains("gzip(gfe)") ? ua : (ua + ",gzip(gfe)");
    }

    private static YtAudioStream queryInnerTubeAudio(String videoId, YtClientProfile profile, Proxy proxy)
            throws YtHttpStatusException, YtTransportException {
        Proxy effProxy = (proxy != null) ? proxy : Proxy.NO_PROXY;
        long t0 = System.currentTimeMillis();
        try {
            int utcOffsetMinutes = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60000;
            JSONObject client = new JSONObject()
                .put("clientName", profile.clientName)
                .put("clientVersion", profile.clientVersion)
                .put("platform", profile.platform)
                .put("hl", "zh-TW")
                .put("gl", "TW")
                .put("utcOffsetMinutes", utcOffsetMinutes);
            String vd = ytVisitorData;
            if (vd != null && !vd.isEmpty()) {
                client.put("visitorData", vd);
            }
            if (profile.includeUserAgentInContext && profile.userAgent != null && !profile.userAgent.isEmpty()) {
                client.put("userAgent", ensureGfeUserAgent(profile.userAgent));
            }
            if (profile.deviceMake != null) client.put("deviceMake", profile.deviceMake);
            if (profile.deviceModel != null) client.put("deviceModel", profile.deviceModel);
            if (profile.osName != null) client.put("osName", profile.osName);
            if (profile.osVersion != null) client.put("osVersion", profile.osVersion);
            if (profile.androidSdkVersion > 0) client.put("androidSdkVersion", profile.androidSdkVersion);

            JSONObject requestCtx = new JSONObject()
                .put("useSsl", true)
                .put("internalExperimentFlags", new JSONArray())
                .put("consistencyTokenJars", new JSONArray());
            JSONObject context = new JSONObject()
                .put("client", client)
                .put("request", requestCtx)
                .put("user", new JSONObject().put("lockedSafetyMode", false));

            JSONObject payload = new JSONObject()
                .put("context", context)
                .put("videoId", videoId)
                .put("contentCheckOk", true)
                .put("racyCheckOk", true);

            String origin = "https://www.youtube.com";
            String cookieHdr = (profile.authenticated && !ytUserCookie.isEmpty())
                ? appendYouTubeConsentCookie(ytUserCookie) : null;
            String authHdr = (profile.authenticated && !ytUserCookie.isEmpty())
                ? buildSapisidAuthHeader(ytUserCookie, origin) : null;

            String resp = httpPostJsonVia(
                origin + "/youtubei/v1/player?prettyPrint=false&id=" + videoId,
                payload.toString(),
                profile.userAgent,
                profile.clientId,
                profile.clientVersion,
                vd,
                cookieHdr,
                authHdr,
                true,
                connectTimeoutForProxy(effProxy),
                PLAYER_READ_TIMEOUT_MS,
                effProxy);
            recordProxySuccess(effProxy, System.currentTimeMillis() - t0);
            JSONObject root = new JSONObject(resp);
            captureVisitorData(root);

            JSONObject ps = root.optJSONObject("playabilityStatus");
            if (ps != null) {
                String st = ps.optString("status", "");
                if (!"OK".equals(st)) {
                    String reason = ps.optString("reason", "");
                    ytLastResolveError = st + (reason.isEmpty() ? "" : (": " + reason));
                    System.err.println("xyzrssd: InnerTube " + profile.profileKey + " playability=" + ytLastResolveError);
                }
            }
            JSONObject sd = root.optJSONObject("streamingData");
            if (sd == null) return null;

            List<YtAudioCandidate> candidates = new ArrayList<>();
            collectDirectAudioCandidates(sd.optJSONArray("adaptiveFormats"), candidates);
            if (candidates.isEmpty()) {
                collectDirectAudioCandidates(sd.optJSONArray("formats"), candidates);
            }
            YtAudioCandidate best = selectBestAudioCandidate(candidates);
            if (best == null) return null;

            long validUntil = (System.currentTimeMillis() / 1000L) + 7200L;
            Matcher mExp = YT_EXPIRE_RE.matcher(best.url);
            if (mExp.find()) {
                try {
                    validUntil = Long.parseLong(mExp.group(1));
                } catch (NumberFormatException ignored) {}
            }
            int bitrateKbps = (best.bitrate > 0) ? ((best.bitrate + 500) / 1000) : 0;
            return new YtAudioStream(
                best.url, best.mimeType, best.contentLength, validUntil, effProxy, PROXY_GEN.get(),
                profile.userAgent, profile.profileKey, bitrateKbps, best.sampleRate, false);
        } catch (YtHttpStatusException httpErr) {
            if (httpErr.statusCode == 502 || httpErr.statusCode == 503 || httpErr.statusCode == 407) {
                throw new YtTransportException(httpErr.getMessage(), httpErr);
            }
            throw httpErr;
        } catch (IOException ioErr) {
            if (isTransportFailure(ioErr)) {
                throw new YtTransportException(
                    describeProxy(effProxy) + " " + ioErr.getClass().getSimpleName() + ": " + ioErr.getMessage(),
                    ioErr);
            }
            ytLastResolveError = ioErr.getMessage();
            System.err.println("xyzrssd: InnerTube " + profile.profileKey + " ioErr (" + videoId + "): " + ioErr.getMessage());
            return null;
        } catch (Exception e) {
            ytLastResolveError = e.getMessage();
            System.err.println("xyzrssd: InnerTube " + profile.profileKey + " err (" + videoId + "): " + e.getMessage());
            return null;
        }
    }

    // {port, type(0=HTTP, 1=SOCKS), familyId}
    private static final int[][] LOCAL_PROXY_CANDIDATES = new int[][]{
        {7890, 0, 1}, {10809, 0, 2}, {2080, 0, 3}, {7893, 0, 1},
        {7891, 1, 1}, {10808, 1, 2}, {7892, 1, 1}, {1080, 1, 4}
    };
    private static volatile List<Proxy> cachedOpenLocalProxies = Collections.emptyList();
    private static volatile long cachedOpenLocalProxiesAtMs = 0L;

    static final class ProxyHealthState {
        volatile long cooldownUntilMs;
        volatile long lastSuccessMs;
        volatile long lastLatencyMs;
        volatile int consecutiveFailures;
        volatile String lastError = "";
    }

    private static final ConcurrentHashMap<String, ProxyHealthState> PROXY_HEALTH = new ConcurrentHashMap<>();

    static String proxyKey(Proxy p) {
        if (p == null || p == Proxy.NO_PROXY) return "DIRECT";
        if (p.address() instanceof InetSocketAddress) {
            InetSocketAddress isa = (InetSocketAddress) p.address();
            return p.type().name() + ":" + isa.getHostString() + ":" + isa.getPort();
        }
        return p.type().name() + ":" + String.valueOf(p.address());
    }

    static boolean isTransportFailure(Throwable t) {
        Throwable cur = t;
        while (cur != null) {
            if (cur instanceof ConnectException
                    || cur instanceof SocketTimeoutException
                    || cur instanceof UnknownHostException
                    || cur instanceof SSLException
                    || cur instanceof EOFException
                    || cur instanceof SocketException
                    || cur instanceof YtTransportException) {
                return true;
            }
            String msg = cur.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase(Locale.US);
                if (lower.contains("unable to tunnel")
                        || lower.contains("unexpected end of file")
                        || lower.contains("connection reset")
                        || lower.contains("broken pipe")
                        || lower.contains("timed out")
                        || lower.contains("http 502")
                        || lower.contains("http 503")
                        || lower.contains("http post 502")
                        || lower.contains("http post 503")
                        || lower.contains("http 407")) {
                    return true;
                }
            }
            cur = cur.getCause();
        }
        return false;
    }

    static boolean isTransientUpstreamFailure(Throwable t) {
        if (isTransportFailure(t)) return true;
        if (t instanceof YtHttpStatusException) {
            int sc = ((YtHttpStatusException) t).statusCode;
            return sc == 429 || sc == 503 || sc == 502 || sc == 504;
        }
        return false;
    }

    private static int connectTimeoutForProxy(Proxy p) {
        return (p == null || p == Proxy.NO_PROXY) ? FAST_CONNECT_DIRECT_MS : FAST_CONNECT_PROXY_MS;
    }

    static void recordProxySuccess(Proxy p, long latencyMs) {
        ProxyHealthState st = PROXY_HEALTH.computeIfAbsent(proxyKey(p), k -> new ProxyHealthState());
        st.cooldownUntilMs = 0L;
        st.consecutiveFailures = 0;
        st.lastSuccessMs = System.currentTimeMillis();
        st.lastLatencyMs = Math.max(0L, latencyMs);
        st.lastError = "";
    }

    static void recordProxyFailure(Proxy p, String reason) {
        long now = System.currentTimeMillis();
        ProxyHealthState st = PROXY_HEALTH.computeIfAbsent(proxyKey(p), k -> new ProxyHealthState());
        int fails = Math.min(st.consecutiveFailures + 1, 8);
        st.consecutiveFailures = fails;
        long cooldownMs = Math.min(PROXY_COOLDOWN_MAX_MS, PROXY_COOLDOWN_BASE_MS << Math.min(fails - 1, 2));
        st.cooldownUntilMs = now + cooldownMs;
        st.lastError = (reason == null) ? "failed" : reason;
        if (p != null && p != Proxy.NO_PROXY && reason != null
                && reason.toLowerCase(Locale.US).contains("connect")) {
            cachedOpenLocalProxiesAtMs = 0L;
            PROXY_GEN.incrementAndGet();
        }
    }

    static boolean isProxyInCooldown(Proxy p) {
        ProxyHealthState st = PROXY_HEALTH.get(proxyKey(p));
        return st != null && st.cooldownUntilMs > System.currentTimeMillis();
    }

    static void clearProxyHealth() {
        PROXY_HEALTH.clear();
    }

    private static String summarizeProxyHealth() {
        long now = System.currentTimeMillis();
        if (PROXY_HEALTH.isEmpty()) return "未记录";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, ProxyHealthState> e : PROXY_HEALTH.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            ProxyHealthState st = e.getValue();
            sb.append(e.getKey());
            if (st.cooldownUntilMs > now) {
                long remSec = Math.max(1L, (st.cooldownUntilMs - now + 999L) / 1000L);
                sb.append("(冷却").append(remSec).append("s");
                if (st.lastError != null && !st.lastError.isEmpty()) {
                    sb.append(":").append(st.lastError.length() > 28
                        ? st.lastError.substring(0, 28) : st.lastError);
                }
                sb.append(")");
            } else if (st.lastSuccessMs > 0L) {
                sb.append("(正常 ").append(st.lastLatencyMs).append("ms)");
            } else {
                sb.append("(待检)");
            }
        }
        return sb.toString();
    }

    private static Proxy parseCustomProxySpec(String spec) {
        if (spec == null || spec.trim().isEmpty()) return null;
        String s = spec.trim();
        Proxy.Type type = Proxy.Type.HTTP;
        if (s.startsWith("socks5://") || s.startsWith("socks://")) {
            type = Proxy.Type.SOCKS;
            s = s.substring(s.indexOf("://") + 3);
        } else if (s.startsWith("http://") || s.startsWith("https://")) {
            s = s.substring(s.indexOf("://") + 3);
        }
        int slash = s.indexOf('/');
        if (slash >= 0) s = s.substring(0, slash);
        int col = s.lastIndexOf(':');
        if (col <= 0) return null;
        String host = s.substring(0, col).trim();
        try {
            int port = Integer.parseInt(s.substring(col + 1).trim());
            if (port > 0 && port <= 65535) {
                return new Proxy(type, new InetSocketAddress(host, port));
            }
        } catch (NumberFormatException ignored) {}
        return null;
    }

    private static Proxy getPreferredYoutubeProxy(boolean forceProbe) {
        List<Proxy> chain = buildYoutubeProxyChain(forceProbe);
        return chain.isEmpty() ? Proxy.NO_PROXY : chain.get(0);
    }

    private static List<Proxy> detectOpenLocalProxies(boolean forceProbe) {
        long now = System.currentTimeMillis();
        if (!forceProbe && (now - cachedOpenLocalProxiesAtMs) < 15_000L) {
            return cachedOpenLocalProxies;
        }
        List<Proxy> open = new ArrayList<>(3);
        boolean[] seenFamilies = new boolean[8];
        for (int[] cand : LOCAL_PROXY_CANDIDATES) {
            int port = cand[0];
            Proxy.Type type = (cand[1] == 0) ? Proxy.Type.HTTP : Proxy.Type.SOCKS;
            int family = cand[2];
            if (family < seenFamilies.length && seenFamilies[family]) continue;
            try (Socket probe = new Socket()) {
                probe.connect(new InetSocketAddress(LOOPBACK_ADDR, port), 120);
                open.add(new Proxy(type, new InetSocketAddress(LOOPBACK_ADDR, port)));
                if (family < seenFamilies.length) seenFamilies[family] = true;
                if (open.size() >= 3) break;
            } catch (IOException ignored) {}
        }
        List<Proxy> snapshot = Collections.unmodifiableList(open);
        cachedOpenLocalProxies = snapshot;
        cachedOpenLocalProxiesAtMs = now;
        return snapshot;
    }

    static List<Proxy> buildYoutubeProxyChain(boolean forceProbe) {
        List<Proxy> candidates = new ArrayList<>(4);
        Proxy custom = parseCustomProxySpec(ytCustomProxySpec);
        if (custom != null) {
            candidates.add(custom);
        }
        for (Proxy local : detectOpenLocalProxies(forceProbe)) {
            if (!candidates.contains(local)) {
                candidates.add(local);
            }
        }
        candidates.add(Proxy.NO_PROXY);
        return sortProxiesByHealth(candidates);
    }

    static List<Proxy> sortProxiesByHealth(List<Proxy> candidates) {
        long now = System.currentTimeMillis();
        Map<String, Integer> baseOrder = new LinkedHashMap<>();
        for (int i = 0; i < candidates.size(); i++) {
            baseOrder.put(proxyKey(candidates.get(i)), i);
        }
        List<Proxy> sorted = new ArrayList<>(candidates);
        sorted.sort((a, b) -> {
            String ka = proxyKey(a);
            String kb = proxyKey(b);
            ProxyHealthState sa = PROXY_HEALTH.get(ka);
            ProxyHealthState sb = PROXY_HEALTH.get(kb);
            int ta = proxyHealthTier(sa, now);
            int tb = proxyHealthTier(sb, now);
            if (ta != tb) return Integer.compare(ta, tb);
            if (ta == 0 && sa != null && sb != null) {
                int latCmp = Long.compare(sa.lastLatencyMs, sb.lastLatencyMs);
                if (latCmp != 0) return latCmp;
            }
            if (ta == 2 && sa != null && sb != null) {
                int cdCmp = Long.compare(sa.cooldownUntilMs, sb.cooldownUntilMs);
                if (cdCmp != 0) return cdCmp;
            }
            return Integer.compare(
                baseOrder.getOrDefault(ka, 99),
                baseOrder.getOrDefault(kb, 99));
        });
        return sorted;
    }

    private static int proxyHealthTier(ProxyHealthState st, long now) {
        if (st == null) return 1; // Untested
        if (st.cooldownUntilMs > now) return 2; // Cooled down (last resort)
        return (st.lastSuccessMs > 0L) ? 0 : 1; // Proven healthy first
    }

    private static HttpURLConnection openYoutubeConnection(String urlStr, Proxy explicitProxy) throws IOException {
        URL u = new URL(urlStr);
        return (HttpURLConnection) (explicitProxy != null ? u.openConnection(explicitProxy) : u.openConnection());
    }

    private static String httpPostJson(String urlStr, String jsonBody, String ua,
                                       String ytClientNameId, String ytClientVersion, int readTimeoutMs) throws IOException {
        List<Proxy> chain = buildYoutubeProxyChain(false);
        IOException lastErr = null;
        int maxTries = Math.min(chain.size(), 3);
        for (int i = 0; i < maxTries; i++) {
            Proxy px = chain.get(i);
            long t0 = System.currentTimeMillis();
            try {
                String res = httpPostJsonVia(
                    urlStr, jsonBody, ua, ytClientNameId, ytClientVersion, ytVisitorData,
                    null, null, false, connectTimeoutForProxy(px), readTimeoutMs, px);
                recordProxySuccess(px, System.currentTimeMillis() - t0);
                return res;
            } catch (IOException err) {
                lastErr = err;
                if (isTransportFailure(err)) {
                    recordProxyFailure(px, err.getMessage());
                } else if (err instanceof YtHttpStatusException) {
                    int code = ((YtHttpStatusException) err).statusCode;
                    if (code != 429 && code != 503 && code != 502 && code != 504 && code != 407) {
                        throw err;
                    }
                    if (code == 502 || code == 503 || code == 407) {
                        recordProxyFailure(px, err.getMessage());
                    }
                }
            }
        }
        throw (lastErr != null) ? lastErr : new IOException("No proxy route available");
    }

    private static String httpPostJsonVia(String urlStr, String jsonBody, String ua,
                                          String ytClientNameId, String ytClientVersion,
                                          String visitorData, String cookieHdr, String authHdr,
                                          boolean isPlayerApi, int connectTimeoutMs, int readTimeoutMs,
                                          Proxy proxy) throws IOException {
        HttpURLConnection conn = openYoutubeConnection(urlStr, proxy);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(connectTimeoutMs);
        conn.setReadTimeout(readTimeoutMs);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("Accept-Language", "zh-TW,zh;q=0.9,en-US;q=0.8,en;q=0.7");
        conn.setRequestProperty("Origin", "https://www.youtube.com");
        conn.setRequestProperty("Referer", "https://www.youtube.com/");
        conn.setRequestProperty("Connection", "close");
        conn.setRequestProperty("User-Agent", ua);
        if (ytClientNameId != null) {
            conn.setRequestProperty("X-YouTube-Client-Name", ytClientNameId);
        }
        if (ytClientVersion != null) {
            conn.setRequestProperty("X-YouTube-Client-Version", ytClientVersion);
        }
        if (isPlayerApi) {
            conn.setRequestProperty("X-Goog-Api-Format-Version", "2");
        }
        if (visitorData != null && !visitorData.isEmpty()) {
            conn.setRequestProperty("X-Goog-Visitor-Id", visitorData);
        }
        if (cookieHdr != null && !cookieHdr.isEmpty()) {
            conn.setRequestProperty("Cookie", cookieHdr);
            conn.setRequestProperty("X-Goog-AuthUser", "0");
            conn.setRequestProperty("X-Youtube-Bootstrap-Logged-In", "true");
        }
        if (authHdr != null && !authHdr.isEmpty()) {
            conn.setRequestProperty("Authorization", authHdr);
            conn.setRequestProperty("X-Origin", "https://www.youtube.com");
        }
        byte[] outBytes = jsonBody.getBytes(StandardCharsets.UTF_8);
        conn.setFixedLengthStreamingMode(outBytes.length);
        try {
            try (OutputStream os = conn.getOutputStream()) {
                os.write(outBytes);
            }
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                long retryAfterMs = parseRetryAfterMs(conn.getHeaderField("Retry-After"));
                drainErrorSnippet(conn);
                throw new YtHttpStatusException(code, retryAfterMs, "HTTP POST " + code + " for " + urlStr);
            }
            try (InputStream is = conn.getInputStream()) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream(IO_RELAY_BUF_BYTES);
                byte[] buf = new byte[IO_RELAY_BUF_BYTES];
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

    private static void drainErrorSnippet(HttpURLConnection conn) {
        try (InputStream es = conn.getErrorStream()) {
            if (es == null) return;
            byte[] buf = new byte[512];
            es.read(buf);
        } catch (Exception ignored) {}
    }

    // Resumable Range streaming: starts at 1 MB for fast TTFB, ramps up to 4 MB on healthy chunks,
    // and halves down to 128 KB on drops/416.
    private static final long YT_DEFAULT_CHUNK_BYTES = 1024L * 1024L;
    private static final long YT_MAX_CHUNK_BYTES = 4L * 1024L * 1024L;
    private static final long YT_MIN_CHUNK_BYTES = 128L * 1024L;

    static boolean isBytesRangeHeader(String rangeHeader) {
        if (rangeHeader == null) return false;
        int start = 0;
        int len = rangeHeader.length();
        while (start < len && rangeHeader.charAt(start) <= ' ') start++;
        return rangeHeader.regionMatches(true, start, "bytes=", 0, 6);
    }

    static long[] parseClientRange(String rangeHeader, long totalLen) {
        if (!isBytesRangeHeader(rangeHeader) || totalLen <= 0L) return null;
        String trimmed = rangeHeader.trim();
        String spec = trimmed.substring(6).trim();
        int comma = spec.indexOf(',');
        if (comma >= 0) spec = spec.substring(0, comma).trim();
        int dash = spec.indexOf('-');
        if (dash < 0) return null;
        String sStart = spec.substring(0, dash).trim();
        String sEnd = spec.substring(dash + 1).trim();
        try {
            long start;
            long end;
            if (sStart.isEmpty()) {
                if (sEnd.isEmpty()) return null;
                long suffix = Long.parseLong(sEnd);
                if (suffix <= 0L) return null;
                start = Math.max(0L, totalLen - suffix);
                end = totalLen - 1L;
            } else {
                start = Long.parseLong(sStart);
                end = sEnd.isEmpty() ? (totalLen - 1L) : Math.min(totalLen - 1L, Long.parseLong(sEnd));
            }
            if (start < 0L || start > end || start >= totalLen) return null;
            return new long[]{start, end};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static boolean canSpliceStream(YtAudioStream next, long expectedTotalLen, String expectedMime) {
        if (next == null || next.url == null || next.url.isEmpty()) return false;
        if (expectedTotalLen > 0L && next.contentLength > 0L && next.contentLength != expectedTotalLen) {
            return false;
        }
        if (expectedMime != null && !expectedMime.isEmpty()
                && next.mimeType != null && !next.mimeType.isEmpty()
                && !expectedMime.equalsIgnoreCase(next.mimeType)) {
            return false;
        }
        return true;
    }

    private static void sendRangeNotSatisfiable(OutputStream out, long totalLen, boolean headOnly) throws IOException {
        String hdr = "HTTP/1.1 416 Range Not Satisfiable\r\n"
            + "Content-Range: bytes */" + Math.max(0L, totalLen) + "\r\n"
            + "Accept-Ranges: bytes\r\n"
            + "Content-Length: 0\r\n"
            + "Cache-Control: no-store\r\n"
            + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static long probeTotalContentLength(YtAudioStream stream) {
        long fromQuery = resolveQueryContentLength(stream.url);
        if (fromQuery > 0L) return fromQuery;
        HttpURLConnection conn = null;
        try {
            conn = openUpstreamAudioConn(stream.url, "bytes=0-0", false, stream.proxy, stream.userAgent,
                connectTimeoutForProxy(stream.proxy), 8000);
            int code = conn.getResponseCode();
            if (code == 206) {
                long total = parseContentRangeTotal(conn.getHeaderField("Content-Range"));
                if (total > 0L) return total;
            } else if (code == 200) {
                String cl = conn.getHeaderField("Content-Length");
                if (cl != null && !cl.trim().isEmpty()) {
                    long total = Long.parseLong(cl.trim());
                    if (total > 0L) return total;
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return 0L;
    }

    private static void streamYoutubeAudioToClient(OutputStream out, String videoId,
                                                   String rangeHeader, boolean headOnly,
                                                   boolean forceRefresh,
                                                   AtomicBoolean committed) throws IOException {
        YtAudioStream stream = resolveYoutubeAudioStream(videoId, forceRefresh);
        if (stream == null || stream.url == null || stream.url.isEmpty()) {
            String msg = ytLastResolveError.isEmpty()
                ? "Failed to resolve YouTube audio stream\n"
                : ("YouTube blocked: " + ytLastResolveError + "\n");
            committed.set(true);
            boolean transientErr = ytLastResolveError.contains("timed out")
                || ytLastResolveError.contains("429")
                || ytLastResolveError.contains("503");
            sendResponse(out, transientErr ? 503 : 502,
                transientErr ? "Service Unavailable" : "Bad Gateway",
                "text/plain; charset=utf-8",
                msg.getBytes(StandardCharsets.UTF_8), headOnly, transientErr ? 5 : 0);
            return;
        }

        // If JSON and URL clen= did not provide contentLength, probe 0-0 once so we can still run chunked Range streaming
        if (stream.contentLength <= 0L) {
            long discovered = probeTotalContentLength(stream);
            if (discovered > 0L) {
                stream = stream.withContentLengthAndTail(discovered, stream.tailVerified);
                YT_AUDIO_CACHE.put(videoId, stream);
            }
        }

        boolean clientRequestedRange = isBytesRangeHeader(rangeHeader);

        // Fast path for HEAD when we already know exact contentLength & mimeType
        if (headOnly && stream.contentLength > 0L) {
            long[] rng = clientRequestedRange ? parseClientRange(rangeHeader, stream.contentLength) : null;
            if (clientRequestedRange && rng == null) {
                committed.set(true);
                sendRangeNotSatisfiable(out, stream.contentLength, true);
                return;
            }
            StringBuilder hdr = new StringBuilder(256);
            if (rng != null) {
                hdr.append("HTTP/1.1 206 Partial Content\r\n");
                hdr.append("Content-Length: ").append(rng[1] - rng[0] + 1L).append("\r\n");
                hdr.append("Content-Range: bytes ").append(rng[0]).append('-').append(rng[1])
                   .append('/').append(stream.contentLength).append("\r\n");
            } else {
                hdr.append("HTTP/1.1 200 OK\r\n");
                hdr.append("Content-Length: ").append(stream.contentLength).append("\r\n");
            }
            hdr.append("Content-Type: ").append(stream.mimeType).append("\r\n");
            hdr.append("Accept-Ranges: bytes\r\n");
            hdr.append("Cache-Control: no-store\r\n");
            hdr.append("Connection: close\r\n\r\n");
            committed.set(true);
            out.write(hdr.toString().getBytes(StandardCharsets.US_ASCII));
            out.flush();
            return;
        }

        // Adaptive resumable chunked Range streaming (1 MB -> 2 MB -> 4 MB, stepping down to 128 KB on drops/416)
        if (stream.contentLength > 0L) {
            long totalLen = stream.contentLength;
            long[] rng = clientRequestedRange ? parseClientRange(rangeHeader, totalLen) : null;
            if (clientRequestedRange && rng == null) {
                committed.set(true);
                sendRangeNotSatisfiable(out, totalLen, headOnly);
                return;
            }
            boolean isPartial = (rng != null);
            long reqStart = isPartial ? rng[0] : 0L;
            long reqEnd = isPartial ? rng[1] : (totalLen - 1L);
            long outContentLen = reqEnd - reqStart + 1L;

            long pos = reqStart;
            long currentChunkSize = YT_DEFAULT_CHUNK_BYTES;
            boolean headersSent = false;
            int zeroProgressFailures = 0;
            int rateLimitHits = 0;
            boolean sawTransientFailure = false;
            IOException lastErr = null;
            byte[] buf = new byte[IO_RELAY_BUF_BYTES];

            while (pos <= reqEnd) {
                if (zeroProgressFailures >= 4) {
                    if (!headersSent) {
                        int st = sawTransientFailure ? 503 : 502;
                        String stTxt = (st == 503) ? "Service Unavailable" : "Bad Gateway";
                        String msg = st + " Upstream Error: "
                            + (lastErr != null ? lastErr.getMessage() : "connection closed") + "\n";
                        committed.set(true);
                        sendResponse(out, st, stTxt, "text/plain; charset=utf-8",
                            msg.getBytes(StandardCharsets.UTF_8), false, (st == 503) ? 5 : 0);
                    }
                    return;
                }

                long chunkEnd = Math.min(reqEnd, pos + currentChunkSize - 1L);
                String chunkRange = "bytes=" + pos + "-" + chunkEnd;
                HttpURLConnection conn = null;
                try {
                    conn = openUpstreamAudioConn(
                        stream.url, chunkRange, false, stream.proxy, stream.userAgent,
                        connectTimeoutForProxy(stream.proxy), 15000);
                    int code = conn.getResponseCode();

                    if (code == 416) {
                        long unsatisfiedTotal = parseUnsatisfiedRangeTotal(conn.getHeaderField("Content-Range"));
                        if (unsatisfiedTotal > 0L && pos >= unsatisfiedTotal) {
                            break;
                        }
                        lastErr = new IOException("Upstream HTTP 416 at " + pos);
                        currentChunkSize = Math.max(YT_MIN_CHUNK_BYTES, currentChunkSize / 2L);
                        zeroProgressFailures++;
                        continue;
                    }
                    if (code == 429 || code == 503) {
                        sawTransientFailure = true;
                        long retryAfterMs = parseRetryAfterMs(conn.getHeaderField("Retry-After"));
                        long backoff = computeRateLimitBackoffMs(code, retryAfterMs, rateLimitHits++);
                        lastErr = new IOException("Upstream HTTP " + code);
                        currentChunkSize = Math.max(YT_MIN_CHUNK_BYTES, currentChunkSize / 2L);
                        zeroProgressFailures++;
                        sleepQuietly(backoff);
                        continue;
                    }
                    if (code == 401 || code == 403) {
                        lastErr = new IOException("Upstream HTTP " + code + " (" + stream.clientKey + ")");
                        recordRejectedClient(videoId, stream.clientKey);
                        YT_AUDIO_CACHE.remove(videoId);
                        YtAudioStream refreshed = resolveYoutubeAudioStream(videoId, true);
                        if (refreshed != null && refreshed.url != null) {
                            if (headersSent && !canSpliceStream(refreshed, totalLen, stream.mimeType)) {
                                return; // Avoid splicing bytes from a different container/encoding
                            }
                            stream = refreshed;
                            if (!headersSent && refreshed.contentLength > 0L && refreshed.contentLength != totalLen) {
                                totalLen = refreshed.contentLength;
                                rng = clientRequestedRange ? parseClientRange(rangeHeader, totalLen) : null;
                                if (clientRequestedRange && rng == null) {
                                    committed.set(true);
                                    sendRangeNotSatisfiable(out, totalLen, false);
                                    return;
                                }
                                isPartial = (rng != null);
                                reqStart = isPartial ? rng[0] : 0L;
                                reqEnd = isPartial ? rng[1] : (totalLen - 1L);
                                outContentLen = reqEnd - reqStart + 1L;
                                pos = reqStart;
                            }
                        }
                        zeroProgressFailures++;
                        continue;
                    }
                    if (code >= 500) {
                        sawTransientFailure = true;
                        lastErr = new IOException("Upstream HTTP " + code);
                        currentChunkSize = Math.max(YT_MIN_CHUNK_BYTES, currentChunkSize / 2L);
                        zeroProgressFailures++;
                        if (!headersSent || zeroProgressFailures >= 2) {
                            YT_AUDIO_CACHE.remove(videoId);
                            YtAudioStream refreshed = resolveYoutubeAudioStream(videoId, true);
                            if (refreshed != null && refreshed.url != null
                                    && (!headersSent || canSpliceStream(refreshed, totalLen, stream.mimeType))) {
                                stream = refreshed;
                            }
                        }
                        continue;
                    }
                    if (code != 200 && code != 206) {
                        if (!headersSent) {
                            committed.set(true);
                            sendResponse(out, 502, "Bad Gateway", "text/plain; charset=utf-8",
                                ("Upstream HTTP " + code + "\n").getBytes(StandardCharsets.UTF_8), false, 0);
                        }
                        return;
                    }
                    // Guard against a proxy stripping Range and returning full 200 from byte 0 when pos > 0
                    if (code == 200 && pos > 0L) {
                        lastErr = new IOException("Proxy ignored Range header at byte " + pos);
                        zeroProgressFailures++;
                        YT_AUDIO_CACHE.remove(videoId);
                        YtAudioStream refreshed = resolveYoutubeAudioStream(videoId, true);
                        if (refreshed != null && refreshed.url != null
                                && (!headersSent || canSpliceStream(refreshed, totalLen, stream.mimeType))) {
                            stream = refreshed;
                        }
                        continue;
                    }

                    if (!headersSent) {
                        String rawCt = conn.getHeaderField("Content-Type");
                        String ct = (rawCt != null && rawCt.regionMatches(true, 0, "audio/", 0, 6))
                            ? rawCt : stream.mimeType;
                        StringBuilder hdr = new StringBuilder(256);
                        hdr.append("HTTP/1.1 ").append(isPartial ? "206 Partial Content" : "200 OK").append("\r\n");
                        hdr.append("Content-Type: ").append(ct).append("\r\n");
                        hdr.append("Accept-Ranges: bytes\r\n");
                        hdr.append("Content-Length: ").append(outContentLen).append("\r\n");
                        if (isPartial) {
                            hdr.append("Content-Range: bytes ").append(reqStart).append('-').append(reqEnd)
                               .append('/').append(totalLen).append("\r\n");
                        }
                        hdr.append("Cache-Control: no-store\r\n");
                        hdr.append("Connection: close\r\n\r\n");
                        committed.set(true);
                        out.write(hdr.toString().getBytes(StandardCharsets.US_ASCII));
                        out.flush();
                        headersSent = true;
                    }

                    long expectedChunkBytes = chunkEnd - pos + 1L;
                    long copiedInChunk = 0L;
                    try (InputStream is = conn.getInputStream()) {
                        int n;
                        while (copiedInChunk < expectedChunkBytes && (n = is.read(buf)) != -1) {
                            int toWrite = (int) Math.min((long) n, expectedChunkBytes - copiedInChunk);
                            try {
                                out.write(buf, 0, toWrite);
                            } catch (IOException clientClosed) {
                                // Client (e.g. ExoPlayer seek or download cancel) closed socket normally
                                return;
                            }
                            copiedInChunk += toWrite;
                            pos += toWrite;
                        }
                        out.flush();
                    }

                    if (copiedInChunk > 0L) {
                        zeroProgressFailures = 0;
                        rateLimitHits = 0;
                        if (copiedInChunk == expectedChunkBytes) {
                            currentChunkSize = Math.min(YT_MAX_CHUNK_BYTES, currentChunkSize * 2L);
                        } else if (pos <= chunkEnd) {
                            // Short read mid-chunk: step down chunk size for stability and resume seamlessly
                            currentChunkSize = Math.max(YT_MIN_CHUNK_BYTES, currentChunkSize / 2L);
                        }
                    } else {
                        sawTransientFailure = true;
                        lastErr = new IOException("Zero-byte EOF on chunk at byte " + pos);
                        currentChunkSize = Math.max(YT_MIN_CHUNK_BYTES, currentChunkSize / 2L);
                        zeroProgressFailures++;
                        if (!headersSent || zeroProgressFailures >= 2) {
                            YT_AUDIO_CACHE.remove(videoId);
                            YtAudioStream refreshed = resolveYoutubeAudioStream(videoId, true);
                            if (refreshed != null && refreshed.url != null
                                    && (!headersSent || canSpliceStream(refreshed, totalLen, stream.mimeType))) {
                                stream = refreshed;
                            }
                        }
                    }
                } catch (IOException upstreamErr) {
                    sawTransientFailure = true;
                    lastErr = upstreamErr;
                    if (isTransportFailure(upstreamErr)) {
                        recordProxyFailure(stream.proxy, upstreamErr.getMessage());
                    }
                    currentChunkSize = Math.max(YT_MIN_CHUNK_BYTES, currentChunkSize / 2L);
                    zeroProgressFailures++;
                    if (!headersSent || zeroProgressFailures >= 2) {
                        YT_AUDIO_CACHE.remove(videoId);
                        YtAudioStream refreshed = resolveYoutubeAudioStream(videoId, true);
                        if (refreshed != null && refreshed.url != null
                                && (!headersSent || canSpliceStream(refreshed, totalLen, stream.mimeType))) {
                            stream = refreshed;
                        }
                    }
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
            return;
        }

        // Fallback single-pass streaming if upstream did not advertise contentLength
        for (int attempt = 0; attempt < 2; attempt++) {
            if (attempt > 0) {
                stream = resolveYoutubeAudioStream(videoId, true);
                if (stream == null || stream.url == null) break;
            }
            HttpURLConnection conn = null;
            try {
                conn = openUpstreamAudioConn(
                    stream.url, rangeHeader, headOnly, stream.proxy, stream.userAgent,
                    connectTimeoutForProxy(stream.proxy), 15000);
                int code = conn.getResponseCode();
                if ((code == 401 || code == 403) && attempt == 0) {
                    recordRejectedClient(videoId, stream.clientKey);
                    YT_AUDIO_CACHE.remove(videoId);
                    continue;
                }
                committed.set(true);
                pipeUpstreamAudio(conn, code, stream, out, headOnly);
                return;
            } catch (IOException err) {
                if (isTransportFailure(err)) {
                    recordProxyFailure(stream.proxy, err.getMessage());
                }
                if (attempt == 1) throw err;
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        committed.set(true);
        sendResponse(out, 503, "Service Unavailable", "text/plain; charset=utf-8",
            "Upstream YouTube audio unavailable\n".getBytes(StandardCharsets.UTF_8), headOnly, 5);
    }

    private static HttpURLConnection openUpstreamAudioConn(String url, String rangeHeader,
                                                           boolean headOnly, Proxy proxy,
                                                           String userAgent,
                                                           int connectTimeoutMs,
                                                           int readTimeoutMs) throws IOException {
        HttpURLConnection conn = openYoutubeConnection(url, proxy);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestMethod(headOnly ? "HEAD" : "GET");
        conn.setConnectTimeout(connectTimeoutMs);
        conn.setReadTimeout(readTimeoutMs);
        // googlevideo media requests: never attach YouTube cookies/auth; disable gzip so Range byte offsets stay exact
        conn.setRequestProperty("Accept-Encoding", "identity");
        conn.setRequestProperty("Origin", "https://www.youtube.com");
        conn.setRequestProperty("Referer", "https://www.youtube.com/");
        conn.setRequestProperty("Connection", "close");
        conn.setRequestProperty("User-Agent",
            (userAgent != null && !userAgent.isEmpty())
                ? userAgent
                : PROFILE_VISIONOS.userAgent);
        if (rangeHeader != null && !rangeHeader.isEmpty()) {
            conn.setRequestProperty("Range", rangeHeader);
        }
        return conn;
    }

    private static void pipeUpstreamAudio(HttpURLConnection conn, int code, YtAudioStream stream,
                                          OutputStream out, boolean headOnly) throws IOException {
        String statusText = (code == 206) ? "Partial Content" : ((code == 200) ? "OK" : "Upstream");
        String rawCt = conn.getHeaderField("Content-Type");
        String ct = (rawCt != null && rawCt.regionMatches(true, 0, "audio/", 0, 6))
            ? rawCt : stream.mimeType;
        String cl = conn.getHeaderField("Content-Length");
        String cr = conn.getHeaderField("Content-Range");

        StringBuilder hdr = new StringBuilder(256);
        hdr.append("HTTP/1.1 ").append(code).append(' ').append(statusText).append("\r\n");
        hdr.append("Content-Type: ").append(ct).append("\r\n");
        hdr.append("Accept-Ranges: bytes\r\n");
        if (cl != null && !cl.isEmpty()) {
            hdr.append("Content-Length: ").append(cl).append("\r\n");
        } else if (code == 200 && stream.contentLength > 0) {
            hdr.append("Content-Length: ").append(stream.contentLength).append("\r\n");
        }
        if (cr != null && !cr.isEmpty()) {
            hdr.append("Content-Range: ").append(cr).append("\r\n");
        }
        hdr.append("Cache-Control: no-store\r\n");
        hdr.append("Connection: close\r\n\r\n");
        out.write(hdr.toString().getBytes(StandardCharsets.US_ASCII));
        out.flush();

        if (headOnly) return;
        try (InputStream is = (code >= 400) ? conn.getErrorStream() : conn.getInputStream()) {
            if (is == null) return;
            byte[] buf = new byte[IO_RELAY_BUF_BYTES];
            int n;
            while ((n = is.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            out.flush();
        }
    }

    private static String httpGetString(String urlStr, int readTimeoutMs) throws IOException {
        boolean isYt = urlStr.contains("youtube.com") || urlStr.contains("youtu.be");
        int connectMs = isYt ? FAST_CONNECT_DIRECT_MS : 4500;
        return httpGetString(urlStr, connectMs, readTimeoutMs);
    }

    private static String httpGetString(String urlStr, int connectTimeoutMs, int readTimeoutMs) throws IOException {
        boolean isYt = urlStr.contains("youtube.com") || urlStr.contains("youtu.be");
        if (!isYt) {
            return httpGetStringVia(urlStr, connectTimeoutMs, readTimeoutMs, null);
        }
        List<Proxy> chain = buildYoutubeProxyChain(false);
        IOException lastErr = null;
        int maxTries = Math.min(chain.size(), 3);
        for (int i = 0; i < maxTries; i++) {
            Proxy px = chain.get(i);
            long t0 = System.currentTimeMillis();
            try {
                String res = httpGetStringVia(urlStr, connectTimeoutForProxy(px), readTimeoutMs, px);
                recordProxySuccess(px, System.currentTimeMillis() - t0);
                return res;
            } catch (IOException err) {
                lastErr = err;
                if (isTransportFailure(err)) {
                    recordProxyFailure(px, err.getMessage());
                }
            }
        }
        throw (lastErr != null) ? lastErr : new IOException("No proxy route available");
    }

    private static String httpGetStringVia(String urlStr, int connectTimeoutMs, int readTimeoutMs,
                                           Proxy proxy) throws IOException {
        String cur = urlStr;
        for (int hop = 0; hop < 4; hop++) {
            HttpURLConnection conn = openYoutubeConnection(cur, proxy);
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setRequestProperty("User-Agent", BROWSER_UA);
            conn.setRequestProperty("Accept", "text/html,application/json,application/xml;q=0.9,*/*;q=0.8");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
            conn.setRequestProperty("Connection", "close");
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
                    drainErrorSnippet(conn);
                    throw new IOException("HTTP " + code + " for " + cur);
                }
                try (InputStream is = conn.getInputStream()) {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream(IO_RELAY_BUF_BYTES);
                    byte[] buf = new byte[IO_RELAY_BUF_BYTES];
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
        sendResponse(out, code, status, contentType, body, headOnly, 0);
    }

    private static void sendResponse(OutputStream out, int code, String status, String contentType,
                                     byte[] body, boolean headOnly, int retryAfterSec) throws IOException {
        StringBuilder hdr = new StringBuilder(192);
        hdr.append("HTTP/1.1 ").append(code).append(' ').append(status).append("\r\n");
        if (retryAfterSec > 0) {
            hdr.append("Retry-After: ").append(retryAfterSec).append("\r\n");
        }
        hdr.append("Content-Type: ").append(contentType).append("\r\n");
        hdr.append("Content-Length: ").append(body.length).append("\r\n");
        hdr.append("Cache-Control: no-store\r\n");
        hdr.append("Connection: close\r\n\r\n");
        out.write(hdr.toString().getBytes(StandardCharsets.US_ASCII));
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
        int start = 0;
        int len = q.length();
        while (start <= len) {
            int amp = q.indexOf('&', start);
            int end = (amp >= 0) ? amp : len;
            if (end > start) {
                int eq = q.indexOf('=', start);
                if (eq >= start && eq < end) {
                    map.put(urlDecode(q.substring(start, eq)), urlDecode(q.substring(eq + 1, end)));
                } else {
                    map.put(urlDecode(q.substring(start, end)), "");
                }
            }
            start = (amp >= 0) ? (amp + 1) : (len + 1);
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
