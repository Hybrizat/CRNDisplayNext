package com.hybrizat.crndisplaynext.server;

import com.hybrizat.crndisplaynext.CRNDisplayNextMod;
import com.hybrizat.crndisplaynext.network.FetchImagePayload;
import com.hybrizat.crndisplaynext.network.ImageDataPayload;
import net.minecraft.core.BlockPos;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/** Server thread. Queue tokens, keeping only a bounded number of shared PNGs in memory. */
public final class ImageTransferQueue<P> {
    private static final int MAX_IMAGES = 4;
    private static final int MAX_PENDING = 64;
    private static final int PLAYER_CHUNKS = 8;
    private static final int TOTAL_CHUNKS = 64;
    private final ServerImageCache cache;
    private final Map<String, CompletableFuture<byte[][]>> active = new HashMap<>();
    private final LinkedHashMap<P, Stream> players = new LinkedHashMap<>();

    private static final class Stream {
        final LinkedHashMap<BlockPos, String> requests = new LinkedHashMap<>();
        int next;
        int blockedTicks;
    }

    public ImageTransferQueue(ServerImageCache cache) {
        this.cache = cache;
    }

    public void enqueue(P player, FetchImagePayload request) {
        Stream stream = players.computeIfAbsent(player, ignored -> new Stream());
        if (stream.requests.size() < MAX_PENDING)
            stream.requests.putIfAbsent(request.pos(), request.url());
    }

    public void tick(Predicate<P> connected, Predicate<P> writable, BiConsumer<P, ImageDataPayload> send) {
        if (players.isEmpty() && active.isEmpty()) return;
        int budget = TOTAL_CHUNKS;
        // Rotate after each player, even when the global budget runs out mid-round.
        for (int remaining = players.size(); remaining > 0 && budget > 0; remaining--) {
            var entry = players.pollFirstEntry();
            P player = entry.getKey();
            Stream stream = entry.getValue();
            if (!connected.test(player)) continue;
            if (!writable.test(player)) {
                // A stalled channel must not pin an active image indefinitely.
                if (++stream.blockedTicks < 600) players.put(player, stream);
                continue;
            }
            stream.blockedTicks = 0;
            var request = stream.requests.firstEntry();
            String url = request.getValue();
            var future = active.get(url);
            if (future == null && active.size() < MAX_IMAGES) {
                future = cache.getOrDownload(url)
                    .thenApplyAsync(ImageTransferQueue::split, ServerImageCache.readExecutor())
                    .exceptionally(error -> {
                        CRNDisplayNextMod.LOGGER.warn("Image transfer failed", error);
                        return null;
                    });
                active.put(url, future);
            }
            if (future != null && future.isDone()) {
                byte[][] chunks = future.getNow(null);
                if (chunks == null) {
                    // A zero-length transfer lets new clients release their slot immediately.
                    send.accept(player, new ImageDataPayload(request.getKey(), 0, 0, new byte[0]));
                    budget--;
                } else {
                    int stop = Math.min(chunks.length, stream.next + Math.min(PLAYER_CHUNKS, budget));
                    while (stream.next < stop) {
                        int i = stream.next++;
                        send.accept(player, new ImageDataPayload(request.getKey(), i, chunks.length, chunks[i]));
                        budget--;
                    }
                }
                if (chunks == null || stream.next == chunks.length) {
                    stream.requests.pollFirstEntry();
                    stream.next = 0;
                }
            }
            if (!stream.requests.isEmpty()) players.put(player, stream);
        }
        // Keep unfinished work counted even if the requesting client disconnected.
        active.entrySet().removeIf(entry -> entry.getValue().isDone() && players.values().stream()
            .noneMatch(stream -> entry.getKey().equals(stream.requests.firstEntry().getValue())));
    }

    private static byte[][] split(byte[] png) {
        if (png == null || png.length == 0 || png.length > ServerImageCache.MAX_IMAGE_BYTES) return null;
        int size = ImageDataPayload.CHUNK_SIZE;
        if (png.length <= size) return new byte[][] {png};
        byte[][] chunks = new byte[Math.ceilDiv(png.length, size)][];
        for (int i = 0; i < chunks.length; i++) {
            int start = i * size;
            chunks[i] = Arrays.copyOfRange(png, start, Math.min(start + size, png.length));
        }
        return chunks;
    }
}
