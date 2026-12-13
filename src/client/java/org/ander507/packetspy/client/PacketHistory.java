package org.ander507.packetspy.client;

import com.google.gson.JsonObject;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The most recent captured packets, kept in the mod while the MCP server is on, so an AI tool can read
 * them even with the web page closed. Holds the same JSON the page gets. Oldest packets are dropped
 * first. Thread-safe; Minecraft-free so it can be unit tested.
 */
final class PacketHistory {
    static final int DEFAULT_MAX_PACKETS = 5000;

    /** One captured packet. data and cuts are never changed after adding. */
    record Entry(long seq, long time, String direction, String name, String className, JsonObject packet) {
    }

    private final int maxPackets;
    private final ArrayDeque<Entry> entries = new ArrayDeque<>();
    private long nextSeq = 1;
    private long dropped;
    private volatile Consumer<Entry> listener;

    PacketHistory(int maxPackets) {
        this.maxPackets = maxPackets;
    }

    /** packet is the message sent to the page: type, direction, name, class, time, data and maybe cuts. */
    Entry add(JsonObject packet) {
        Entry entry;
        synchronized (this) {
            entry = new Entry(nextSeq++, packet.get("time").getAsLong(), packet.get("direction").getAsString(),
                    packet.get("name").getAsString(), packet.get("class").getAsString(), packet);
            entries.addLast(entry);
            while (entries.size() > maxPackets) {
                entries.removeFirst();
            }
        }
        Consumer<Entry> notify = listener;
        if (notify != null) notify.accept(entry);
        return entry;
    }

    /** Told about every packet as it is added (outside the lock). */
    void setListener(Consumer<Entry> listener) {
        this.listener = listener;
    }

    /** Packets PacketSpy could not keep up with (counted, not stored). */
    synchronized void addDropped(long count) {
        dropped += count;
    }

    synchronized long dropped() {
        return dropped;
    }

    /** A copy of the current entries, oldest first. */
    synchronized List<Entry> snapshot() {
        return new ArrayList<>(entries);
    }

    synchronized Entry get(long seq) {
        if (entries.isEmpty() || seq < entries.peekFirst().seq() || seq > entries.peekLast().seq()) return null;
        // Sequence numbers have no gaps, so the position is known
        int index = (int) (seq - entries.peekFirst().seq());
        int i = 0;
        for (Entry entry : entries) {
            if (i++ == index) return entry;
        }
        return null;
    }

    synchronized void clear() {
        entries.clear();
        dropped = 0;
    }
}
