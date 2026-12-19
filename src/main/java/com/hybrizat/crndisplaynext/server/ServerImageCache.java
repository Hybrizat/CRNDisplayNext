package com.hybrizat.crndisplaynext.server;

import com.hybrizat.crndisplaynext.CRNDisplayNextMod;
import com.hybrizat.crndisplaynext.util.ImageUrlPolicy;
import com.hybrizat.crndisplaynext.network.CacheListPayload;
import com.hybrizat.crndisplaynext.network.ImageDataPayload;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Server-side image cache. Downloads images from URLs on a dedicated worker
 * thread, stores them to disk, and provides a listing for client browsing.
 *
 * <p>Thread model: HTTP I/O and image decoding run on the "crn-image-download"
 * thread. A separate worker reads and splits cached files. The server tick
 * drains completed transfers without blocking on either worker.</p>
 */
public class ServerImageCache {

    /** Max image bytes transferred to a client (16 MiB). */
    public static final int MAX_IMAGE_BYTES = ImageDataPayload.CHUNK_SIZE * ImageDataPayload.MAX_CHUNKS;
    private static final int MAX_DIM = 4096;

    private static final HttpClient HTTP = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build();

    /** Dedicated download thread — keeps HTTP I/O off the server main thread. */
    private static final ExecutorService DOWNLOAD_EXEC =
        Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "crn-image-download");
            t.setDaemon(true);
            return t;
        });

    // Cached displays should not wait behind an unrelated slow HTTP response.
    private static final ExecutorService READ_EXEC =
        Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("crn-image-read").factory());

    public record CacheEntry(String id, String url, int width, int height, long timestamp) {}

    private final Path cacheDir;
    private volatile CompletableFuture<List<String>> listing;
    private long listedAt;

    /** Deduplicates concurrent downloads of the same URL (single-threaded executor
     *  would otherwise re-download the same image once per requesting player). */
    private final Map<String, CompletableFuture<CacheEntry>> inFlight = new java.util.concurrent.ConcurrentHashMap<>();

    public ServerImageCache(Path worldDir) {
        this.cacheDir = worldDir.resolve("crndisplaynext").resolve("cache");
        try { Files.createDirectories(cacheDir); } catch (IOException e) {}
    }

    // Per-server singleton: the per-instance "in-flight" dedup map below would
    // silently stop working if get() created a fresh instance per call (old
    // instances are dropped as their server is garbage-collected).
    private static final Map<MinecraftServer, ServerImageCache> INSTANCES =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    public static ServerImageCache get(MinecraftServer server) {
        synchronized (INSTANCES) {
            return INSTANCES.computeIfAbsent(server, s ->
                new ServerImageCache(s.getWorldPath(LevelResource.ROOT)));
        }
    }

    static ExecutorService readExecutor() { return READ_EXEC; }

    /** Hash URL to a cache ID */
    public static String hash(String url) {
        try {
            var md = MessageDigest.getInstance("SHA-256");
            byte[] h = md.digest(url.getBytes());
            StringBuilder sb = new StringBuilder();
            for (byte b : h) sb.append(String.format("%02x", b));
            return sb.toString().substring(0, 16);
        } catch (Exception e) { return Integer.toHexString(url.hashCode()); }
    }

    /** @return true if the URL passed the image-format policy gate. */
    private static boolean isDownloadable(String url) {
        if (!ImageUrlPolicy.isPlausibleImageUrl(url)) {
            CRNDisplayNextMod.LOGGER.warn("[Cache] refusing non-image URL: {}", url);
            return false;
        }
        return true;
    }

    /** Download image from URL and cache to disk (async). Returns cache entry or null. */
    public synchronized CompletableFuture<CacheEntry> downloadAndCache(String url) {
        if (!isDownloadable(url)) return CompletableFuture.completedFuture(null);
        String id = hash(url);
        Path imgFile = cacheDir.resolve(id + ".png");
        Path metaFile = cacheDir.resolve(id + ".meta");

        // Reuse a download that is already running for this URL instead of
        // starting a second one (players hammering "Load" / many displays).
        CompletableFuture<CacheEntry> existing = inFlight.get(url);
        if (existing != null) return existing;

        CompletableFuture<CacheEntry> future = supplyDownload(url, imgFile, metaFile, id);
        inFlight.put(url, future);
        future.whenComplete((r, ex) -> inFlight.remove(url, future));
        return future;
    }

    private CompletableFuture<CacheEntry> supplyDownload(String url, Path imgFile, Path metaFile, String id) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                if (Files.exists(imgFile) && Files.exists(metaFile)) {
                    try { return readMeta(metaFile); }
                    catch (IOException | NumberFormatException ignored) { /* rebuild metadata */ }
                }
                var req = HttpRequest.newBuilder().uri(URI.create(url))
                    .timeout(Duration.ofSeconds(15)).GET().build();
                var resp = HTTP.send(req, HttpResponse.BodyHandlers.ofInputStream());
                BufferedImage img;
                try (var body = resp.body()) {
                    if (resp.statusCode() != 200) {
                        CRNDisplayNextMod.LOGGER.warn("[Cache] HTTP {} for {}", resp.statusCode(), url);
                        return null;
                    }
                    img = ImageIO.read(body);
                }
                if (img == null || img.getWidth() > MAX_DIM || img.getHeight() > MAX_DIM) {
                    CRNDisplayNextMod.LOGGER.warn("[Cache] undecodable or oversized image ({}x{}): {}",
                        img == null ? 0 : img.getWidth(), img == null ? 0 : img.getHeight(), url);
                    return null;
                }

                // Readers run independently. Publish only a complete, size-checked PNG.
                Path temp = Files.createTempFile(cacheDir, id, ".tmp");
                try {
                    if (!ImageIO.write(img, "PNG", temp.toFile()) || Files.size(temp) > MAX_IMAGE_BYTES)
                        return null;
                    Files.move(temp, imgFile, StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(temp);
                }
                CRNDisplayNextMod.LOGGER.info("[Cache] Saved: {} ({}x{})", id, img.getWidth(), img.getHeight());

                // Save thumbnail (64×64 max)
                int tw = Math.min(64, img.getWidth());
                int th = Math.min(64, img.getHeight());
                BufferedImage thumb = new BufferedImage(tw, th, BufferedImage.TYPE_INT_RGB);
                var g2 = thumb.createGraphics();
                g2.drawImage(img.getScaledInstance(tw, th, java.awt.Image.SCALE_SMOOTH), 0, 0, null);
                g2.dispose();
                Path thumbFile = cacheDir.resolve(id + "_thumb.png");
                ImageIO.write(thumb, "PNG", thumbFile.toFile());

                // Save metadata
                CacheEntry entry = new CacheEntry(id, url, img.getWidth(), img.getHeight(),
                    System.currentTimeMillis());
                writeMeta(metaFile, entry);
                listing = null;
                return entry;
            } catch (Exception e) { CRNDisplayNextMod.LOGGER.error("[Cache] Download failed for {}: {}", url, e.toString()); return null; }
        }, DOWNLOAD_EXEC);
    }

    /** Cache-first: return cached bytes or download+return (async). */
    public CompletableFuture<byte[]> getOrDownload(String url) {
        if (!ImageUrlPolicy.isPlausibleImageUrl(url)) return CompletableFuture.completedFuture(null);
        String id = hash(url);
        Path imgFile = cacheDir.resolve(id + ".png");
        return CompletableFuture.supplyAsync(() -> {
            if (!Files.exists(imgFile)) return null;
            try { return getImageBytes(id); }
            catch (IOException e) { return null; }
        }, READ_EXEC).thenCompose(bytes -> {
            if (bytes != null) return CompletableFuture.completedFuture(bytes);
            return downloadAndCache(url).thenApplyAsync(entry -> {
                if (entry == null) return null;
                try { return getImageBytes(entry.id()); }
                catch (IOException e) { return null; }
            }, READ_EXEC);
        });
    }

    /** Get image bytes from cache */
    public byte[] getImageBytes(String id) throws IOException {
        Path file = cacheDir.resolve(id + ".png");
        if (Files.size(file) > MAX_IMAGE_BYTES) throw new IOException("Oversized cached image");
        return Files.readAllBytes(file);
    }

    /** Get thumbnail bytes */
    public byte[] getThumbBytes(String id) throws IOException {
        return Files.readAllBytes(cacheDir.resolve(id + "_thumb.png"));
    }

    /** Share the scan and Base64 encoding across players opening the picker together. */
    public synchronized CompletableFuture<List<String>> listing() {
        long now = System.nanoTime();
        var current = listing;
        if (current != null && !current.isCompletedExceptionally()
                && (!current.isDone() || now - listedAt < 2_000_000_000L)) return current;
        listedAt = now;
        return listing = CompletableFuture.supplyAsync(() -> {
            List<String> rows = new ArrayList<>();
            for (var e : listEntries(CacheListPayload.VISIBLE_ENTRIES)) {
                String thumb = "";
                try { thumb = Base64.getEncoder().encodeToString(getThumbBytes(e.id())); }
                catch (IOException ignored) {}
                String row = e.id() + "\t" + e.url() + "\t" + e.width() + "\t" + e.height() + "\t" + thumb;
                if (row.length() <= 32767) rows.add(row);
            }
            return List.copyOf(rows);
        }, READ_EXEC);
    }

    /** List all cached entries */
    public List<CacheEntry> listEntries() {
        return listEntries(Integer.MAX_VALUE);
    }

    /** List the newest cached entries, at most {@code limit} of them. */
    public List<CacheEntry> listEntries(int limit) {
        List<CacheEntry> list = new ArrayList<>();
        try (var stream = Files.newDirectoryStream(cacheDir, "*.meta")) {
            for (Path p : stream) {
                try { list.add(readMeta(p)); } catch (Exception e) {}
            }
        } catch (IOException e) {}
        list.sort((a, b) -> Long.compare(b.timestamp(), a.timestamp()));
        if (limit < list.size()) list = list.subList(0, Math.max(0, limit));
        return list;
    }

    private CacheEntry readMeta(Path p) throws IOException {
        var props = new java.util.Properties();
        try (var in = Files.newInputStream(p)) { props.load(in); }
        return new CacheEntry(
            p.getFileName().toString().replace(".meta", ""),
            props.getProperty("url", ""),
            Integer.parseInt(props.getProperty("w", "0")),
            Integer.parseInt(props.getProperty("h", "0")),
            Long.parseLong(props.getProperty("ts", "0"))
        );
    }

    private void writeMeta(Path p, CacheEntry e) throws IOException {
        var props = new java.util.Properties();
        props.setProperty("url", e.url());
        props.setProperty("w", String.valueOf(e.width()));
        props.setProperty("h", String.valueOf(e.height()));
        props.setProperty("ts", String.valueOf(e.timestamp()));
        try (var out = Files.newOutputStream(p)) { props.store(out, "CRN Display Next cache"); }
    }
}