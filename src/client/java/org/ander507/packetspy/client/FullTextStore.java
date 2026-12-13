package org.ander507.packetspy.client;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Keeps the full text of values that were shortened before being sent to the web UI, so the page can
 * ask for them later ("Show full text", Copy JSON, Export). The oldest texts are dropped once the total
 * goes over the limit, so a server that sends huge packets all the time can't use up memory.
 * Thread-safe; Minecraft-free so it can be unit tested.
 */
final class FullTextStore {
    /** About 64 MB of chars in total. */
    static final long DEFAULT_MAX_CHARS = 32_000_000L;

    private final long maxChars;
    private final LinkedHashMap<Long, String> texts = new LinkedHashMap<>();
    private long nextId = 1;
    private long totalChars;

    FullTextStore(long maxChars) {
        this.maxChars = maxChars;
    }

    /** Stores the text and returns its id. A text bigger than the whole limit is not kept: returns 0. */
    synchronized long put(String text) {
        if (text.length() > maxChars) return 0;
        long id = nextId++;
        texts.put(id, text);
        totalChars += text.length();
        Iterator<Map.Entry<Long, String>> oldest = texts.entrySet().iterator();
        while (totalChars > maxChars && oldest.hasNext()) {
            totalChars -= oldest.next().getValue().length();
            oldest.remove();
        }
        return id;
    }

    /** The text, or null if it was never stored or has been dropped. */
    synchronized String get(long id) {
        return texts.get(id);
    }

    synchronized void clear() {
        texts.clear();
        totalChars = 0;
    }

    synchronized long totalChars() {
        return totalChars;
    }
}
