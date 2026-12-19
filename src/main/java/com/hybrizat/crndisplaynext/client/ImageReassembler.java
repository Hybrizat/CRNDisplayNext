package com.hybrizat.crndisplaynext.client;

import com.hybrizat.crndisplaynext.network.FetchImagePayload;
import com.hybrizat.crndisplaynext.network.ImageDataPayload;
import net.minecraft.core.BlockPos;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Client main thread. One wire token per URL, separate lifetimes for every view. */
public final class ImageReassembler {
    public static final ImageReassembler CLIENT = new ImageReassembler();
    private static final long IDLE_NS = 30_000_000_000L;
    private final Map<String, Transfer> byUrl = new HashMap<>();
    private final Map<Long, Transfer> byToken = new HashMap<>();
    private final ArrayDeque<Transfer> waiting = new ArrayDeque<>();
    private long nextId;

    private final class Transfer {
        final long id = ++nextId;
        final String url;
        final List<Subscription> views = new ArrayList<>();
        long progress;
        boolean failed;
        byte[][] parts;
        int received;

        Transfer(String url) { this.url = url; }

        void remove() {
            byUrl.remove(url, this);
            if (byToken.remove(id) == null) waiting.remove(this);
            parts = null;
            pump();
        }
    }

    public final class Subscription {
        private final Transfer transfer;
        private final Consumer<byte[]> onReady;

        private Subscription(Transfer transfer, Consumer<byte[]> onReady) {
            this.transfer = transfer;
            this.onReady = onReady;
        }

        public boolean failedOrTimedOut() {
            return transfer.failed || (transfer.progress != 0 && System.nanoTime() - transfer.progress > IDLE_NS);
        }

        public void cancel() {
            transfer.views.remove(this);
            if (transfer.views.isEmpty()) transfer.remove();
        }
    }

    public Subscription request(String url, Consumer<byte[]> onReady) {
        Transfer transfer = byUrl.computeIfAbsent(url, Transfer::new);
        var view = new Subscription(transfer, onReady);
        transfer.views.add(view);
        if (transfer.views.size() == 1) {
            waiting.add(transfer);
            pump();
        }
        return view;
    }

    // Queue large groups of different images locally. Waiting for a free slot
    // does not count towards a view's network timeout.
    private void pump() {
        while (byToken.size() < 4 && !waiting.isEmpty()) {
            Transfer transfer = waiting.remove();
            transfer.progress = System.nanoTime();
            byToken.put(transfer.id, transfer);
            FetchImagePayload.request(BlockPos.of(transfer.id), transfer.url);
        }
    }

    public void onChunk(ImageDataPayload packet) {
        Transfer transfer = byToken.get(packet.pos().asLong());
        int total = packet.total(), seq = packet.seq();
        byte[] data = packet.chunk();
        if (transfer == null) return;
        if (total == 0 && seq == 0 && data.length == 0) {
            transfer.failed = true;
            transfer.remove();
            return;
        }
        if (total < 1 || total > ImageDataPayload.MAX_CHUNKS || seq < 0 || seq >= total
                || data.length == 0 || data.length > ImageDataPayload.CHUNK_SIZE) return;
        if (transfer.parts == null) transfer.parts = new byte[total][];
        byte[][] parts = transfer.parts;
        if (parts.length != total || parts[seq] != null) return;
        parts[seq] = data;
        transfer.progress = System.nanoTime();
        if (++transfer.received < total) return;
        transfer.remove();

        byte[] full = data;
        if (total > 1) {
            int length = 0;
            for (byte[] part : parts) length += part.length;
            full = new byte[length];
            int offset = 0;
            for (byte[] part : parts) {
                System.arraycopy(part, 0, full, offset, part.length);
                offset += part.length;
            }
        }
        for (var view : transfer.views) view.onReady.accept(full);
        transfer.views.clear();
    }

    public void clear() {
        waiting.clear();
        byUrl.clear();
        byToken.clear();
    }
}
