package org.ander507.packetspy.client;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Keeps values that were shortened (long text) or left out (byte arrays) of the packet messages sent to
 * the web UI, so the page can ask for them later ("Show full text", "Show bytes", Copy JSON, Export).
 * The oldest values are dropped once the total size goes over the limit, so a server that sends huge
 * packets all the time can't use up memory. Holds Strings (size = chars) or byte arrays (size = bytes);
 * byte arrays are kept by reference, not copied. Thread-safe; Minecraft-free so it can be unit tested.
 */
final class FullTextStore {
    /** About 64 MB of chars in total. */
    static final long DEFAULT_MAX_CHARS = 32_000_000L;
    /** 16 MB of bytes: chunk data alone could fill any limit, so bytes get a store of their own. */
    static final long DEFAULT_MAX_BYTES = 16_000_000L;

    private final long maxSize;
    private final LinkedHashMap<Long, Object> values = new LinkedHashMap<>();
    private long nextId = 1;
    private long totalSize;

    FullTextStore(long maxSize) {
        this.maxSize = maxSize;
    }

    /** Stores the text and returns its id. A value bigger than the whole limit is not kept: returns 0. */
    synchronized long put(String text) {
        return add(text, text.length());
    }

    /** Stores the array (not a copy) and returns its id, or 0 if it is bigger than the whole limit. */
    synchronized long put(byte[] bytes) {
        return add(bytes, bytes.length);
    }

    private long add(Object value, int size) {
        if (size > maxSize) return 0;
        long id = nextId++;
        values.put(id, value);
        totalSize += size;
        Iterator<Map.Entry<Long, Object>> oldest = values.entrySet().iterator();
        while (totalSize > maxSize && oldest.hasNext()) {
            totalSize -= sizeOf(oldest.next().getValue());
            oldest.remove();
        }
        return id;
    }

    private static int sizeOf(Object value) {
        return value instanceof byte[] bytes ? bytes.length : ((String) value).length();
    }

    /** The text, or null if it was never stored, has been dropped or is not text. */
    synchronized String get(long id) {
        return values.get(id) instanceof String s ? s : null;
    }

    /** The bytes, or null if they were never stored, have been dropped or are not bytes. */
    synchronized byte[] getBytes(long id) {
        return values.get(id) instanceof byte[] b ? b : null;
    }

    synchronized void clear() {
        values.clear();
        totalSize = 0;
    }

    synchronized long totalChars() {
        return totalSize;
    }
}
