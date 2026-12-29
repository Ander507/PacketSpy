package org.ander507.packetspy.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongFunction;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Follows items by the UUIDs plugins hide in their custom data: where each one is, where it has been, and
 * whether the same UUID sits in two slots at once (a possible duplicate). Shared by the page and the AI tools.
 * It works on the JSON of the packets, with field names of both Yarn (1.21.x) and Mojang (26.x).
 *
 * The server does not confirm clicks it agrees with, so its packets alone are not enough: an item you moved
 * would stay in its old slot here and look like a duplicate later. Clicks and drops are followed as well.
 */
@Environment(EnvType.CLIENT)
final class ItemTracker {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    /** Most UUIDs remembered; the least recently seen are dropped first. */
    static final int MAX_UUIDS = 10_000;
    private static final int MAX_ROWS = 300;
    private static final int MAX_EVENTS = 30;
    /** A slot sent again this soon after your click on it counts as corrected by the server. */
    static final long CORRECTED_MS = 1000;
    /** When the server moves an item it sends the new slot before it empties the old one: wait before warning. */
    static final long SETTLE_MS = 500;
    static final long MESSAGE_MS = 60_000;
    private static final int CURSOR = -1;
    private static final int PLAYER_SLOTS = 36;

    /** What is known about the item in a slot. */
    private record Held(Set<UUID> ids, String item, int count) {
    }

    private record Event(long time, String direction, String text) {
    }

    private record Warning(long time, String where) {
    }

    /** Everything known about one UUID. */
    private static final class Sighting {
        final String key;
        final Set<String> items = new LinkedHashSet<>();
        final List<String> places = new ArrayList<>();
        final List<String> duplicateIn = new ArrayList<>();
        final Deque<Event> events = new ArrayDeque<>();
        String name = "";
        String place;
        int count;
        /** Most items with this UUID the server put in one stack: that many can be spread out by splitting it. */
        int biggestStack;
        long lastSeen;
        long lastMessage;
        Warning warning;

        Sighting(String key) {
            this.key = key;
        }
    }

    private final Map<UUID, Sighting> seen = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, Sighting> eldest) {
            return size() > MAX_UUIDS;
        }
    };
    /** Container id to slot to item. 0 is the player's inventory; at most one other container is open. */
    private final Map<Integer, TreeMap<Integer, Held>> containers = new HashMap<>();
    private final Map<Integer, Integer> sizes = new HashMap<>();
    private final Map<Integer, String> titles = new HashMap<>();
    /** "container:slot" to the time you last clicked something that changed it. */
    private final Map<String, Long> clicks = new HashMap<>();
    /** UUIDs that are in two slots, and since when: a warning only if they still are after SETTLE_MS. */
    private final Map<UUID, Long> pending = new LinkedHashMap<>();
    private Held cursor;
    private int heldSlot = -1;
    private long itemsWithUuids;
    private long since;
    private long version;
    private long testFrom = -1;
    private JsonArray corrected = new JsonArray();

    private final LongFunction<String> fullTexts;
    private final Predicate<String> ignoredKey;
    private final Predicate<UUID> isPlayer;
    private final Consumer<String> onWarning;

    /**
     * fullTexts: the full text of a shortened value by its id, or null. ignoredKey: kinds of ID the user never
     * wants warnings for. isPlayer: true for the UUID of a known player. onWarning: gets a message for in game.
     */
    ItemTracker(LongFunction<String> fullTexts, Predicate<String> ignoredKey, Predicate<UUID> isPlayer, Consumer<String> onWarning) {
        this.fullTexts = fullTexts;
        this.ignoredKey = ignoredKey;
        this.isPlayer = isPlayer;
        this.onWarning = onWarning;
    }

    /** Packets that must reach the tracker even when the user muted them, or it would lose track of the slots. */
    static boolean needs(String packetName) {
        return switch (packetName) {
            case "container_set_content", "container_set_slot", "set_player_inventory", "set_cursor_item", "container_click",
                 "container_close", "open_screen", "player_action", "set_carried_item", "set_held_slot",
                 "set_creative_mode_slot", "login", "respawn" -> true;
            default -> false;
        };
    }

    /** Forgets what is in every slot (packets were missed, or another server), but not which items were seen. */
    synchronized void reset() {
        containers.clear();
        sizes.clear();
        titles.clear();
        clicks.clear();
        pending.clear();
        cursor = null;
        heldSlot = -1;
        version++;
    }

    /** Changes whenever state() would give something new. */
    synchronized long version() {
        return version;
    }

    /** The settings that decide what is a warning changed. */
    synchronized void touch() {
        version++;
    }

    // ------------------------------------------------------------------ packets

    /** Called for every packet in the order they arrived, on the thread that formats packets. */
    synchronized void record(PacketHistory.Entry entry) {
        if (since == 0) since = entry.time();
        settle(entry.time());
        JsonElement element = entry.packet().get("data");
        JsonObject data = element != null && element.isJsonObject() ? element.getAsJsonObject() : new JsonObject();
        boolean in = entry.direction().equals("IN");
        List<Item> items = new ArrayList<>();
        collect(element, "", items);
        for (Item item : items) see(entry, item);

        Integer id = number(data, "containerId", "syncId");
        Integer slot = number(data, "slot", "slotNum", "selectedSlot");
        switch (entry.name()) {
            case "container_set_content" -> {
                if (in && id != null && id >= 0) setContent(entry, id, data);
            }
            case "container_set_slot" -> {
                if (!in || id == null || slot == null) return;
                Held held = held(entry, first(data, "itemStack", "stack"));
                if (id == CURSOR) cursor = held;
                else if (id == -2) setSlot(entry, 0, inventoryToMenu(slot), held);   // slot of the inventory itself
                else setSlot(entry, id, slot, held);
            }
            case "set_player_inventory" -> {
                if (in && slot != null) setSlot(entry, 0, inventoryToMenu(slot), held(entry, first(data, "contents")));
            }
            case "set_cursor_item" -> {
                if (in) cursor = held(entry, first(data, "contents"));
            }
            case "set_creative_mode_slot" -> {
                if (!in && slot != null && slot >= 0) put(0, slot, held(entry, first(data, "itemStack", "stack")));
            }
            case "container_click" -> {
                if (!in && id != null) click(entry, id, data);
            }
            case "open_screen" -> {
                if (in && id != null) titles.put(id, title(first(data, "title", "name")));
            }
            case "container_close" -> {
                if (id != null && id != 0) close(entry, id);
            }
            case "set_carried_item", "set_held_slot" -> {
                if (slot != null && slot >= 0 && slot < 9) heldSlot = slot;
            }
            case "player_action" -> {
                if (!in) drop(entry, String.valueOf(string(data, "action")));
            }
            case "login", "respawn" -> {
                if (in) reset();
            }
            default -> elsewhere(entry, items);
        }
        if (!items.isEmpty() || needs(entry.name())) version++;
    }

    /** Remembers the UUIDs of one item in a packet, wherever in the packet it was. */
    private void see(PacketHistory.Entry entry, Item item) {
        List<ItemDataScan.Found> found = uuids(entry, item.json());
        if (found.isEmpty()) return;
        itemsWithUuids++;
        String text = string(item.json(), "item");
        for (ItemDataScan.Found f : found) {
            Sighting s = seen.computeIfAbsent(f.uuid(), u -> new Sighting(f.key()));
            s.count++;
            s.lastSeen = entry.time();
            s.name = pretty(itemId(text));
            if (s.items.size() < 10) s.items.add(text);
            if (s.places.size() < 10) s.places.add(at(entry) + " " + entry.name() + " " + item.path());
        }
    }

    private static String at(PacketHistory.Entry entry) {
        return Instant.ofEpochMilli(entry.time()) + (entry.seq() > 0 ? " seq " + entry.seq() : "");
    }

    private void setContent(PacketHistory.Entry entry, int id, JsonObject data) {
        if (!(first(data, "items", "contents") instanceof JsonArray items)) return;
        // Only one other container can be open, and its window shows the player's own slots as well
        boolean showsInventory = items.size() > PLAYER_SLOTS;
        containers.keySet().removeIf(other -> other != id && (other != 0 || showsInventory));
        TreeMap<Integer, Held> before = containers.getOrDefault(id, new TreeMap<>());
        TreeMap<Integer, Held> now = new TreeMap<>();
        for (int i = 0; i < items.size(); i++) {
            Held held = held(entry, items.get(i));
            if (held != null) now.put(i, held);
        }
        containers.put(id, now);
        JsonElement last = items.isEmpty() ? null : items.get(items.size() - 1);
        boolean cut = last != null && last.isJsonPrimitive();   // "... (12 more)"
        sizes.put(id, cut ? -1 : items.size());
        cursor = held(entry, first(data, "carriedItem", "cursorStack"));

        Set<Integer> changed = new LinkedHashSet<>(before.keySet());
        changed.addAll(now.keySet());
        for (int slot : changed) {
            Set<UUID> old = ids(before.get(slot)), current = ids(now.get(slot));
            boolean fixed = !old.equals(current) && clickedJustNow(id, slot, entry.time());
            if (fixed) addCorrected(entry, id, slot);
            for (UUID uuid : current) {
                String place = place(id, slot);
                Sighting s = seen.get(uuid);
                if (s != null && !place.equals(s.place)) event(entry, uuid, (fixed ? "server corrected: in " : "seen in ") + place);
                setPlace(uuid, place);
            }
            if (fixed) {
                for (UUID uuid : old) if (!current.contains(uuid)) event(entry, uuid, "server corrected: not in " + place(id, slot));
            }
        }
        for (Held held : now.values()) grow(held);
        grow(cursor);
        // One packet shows one moment, so there is nothing to wait for
        Set<UUID> all = new LinkedHashSet<>();
        now.values().forEach(held -> all.addAll(held.ids()));
        for (UUID uuid : all) checkDuplicate(entry.time(), uuid, true, entry);
    }

    private void setSlot(PacketHistory.Entry entry, int id, int slot, Held held) {
        if (slot < 0) return;
        Held before = containers.getOrDefault(id, new TreeMap<>()).get(slot);
        put(id, slot, held);
        grow(held);
        boolean fixed = clickedJustNow(id, slot, entry.time());
        if (fixed) addCorrected(entry, id, slot);
        String place = place(id, slot);
        for (UUID uuid : ids(before)) {
            if (!ids(held).contains(uuid)) event(entry, uuid, (fixed ? "server corrected: not in " : "server took it out of ") + place);
        }
        for (UUID uuid : ids(held)) {
            event(entry, uuid, (fixed ? "server corrected: in " : ids(before).contains(uuid) ? "server updated it in " : "now in ") + place);
            setPlace(uuid, place);
            if (slotsWith(uuid).size() >= 2) pending.putIfAbsent(uuid, entry.time());
        }
    }

    /** A place that takes part in a click, with the item in it. */
    private record Spot(int slot, Held held) {
    }

    /**
     * A click lists every slot it changed with the new item, but since 1.21.5 without its data. So work out which
     * known item went where: the same type, not more of them than there were, and never a guess when it is unclear.
     */
    private void click(PacketHistory.Entry entry, int id, JsonObject data) {
        if (!(first(data, "changedSlots", "modifiedStacks") instanceof JsonObject changes)) return;
        TreeMap<Integer, Held> slots = containers.computeIfAbsent(id, i -> new TreeMap<>());
        List<Spot> from = new ArrayList<>(), to = new ArrayList<>();
        Map<Set<UUID>, Integer> left = new HashMap<>();
        for (Map.Entry<String, JsonElement> change : changes.entrySet()) {
            int slot;
            try {
                slot = Integer.parseInt(change.getKey());
            } catch (NumberFormatException e) {
                continue;   // "... (12 more)"
            }
            clicks.put(id + ":" + slot, entry.time());
            Held old = slots.remove(slot);
            if (old != null) from.add(new Spot(slot, old));
            Held now = shape(entry, change.getValue());
            if (now != null) to.add(new Spot(slot, now));
        }
        Integer clicked = number(data, "slotNum", "slot");
        if (clicked != null && clicked >= 0) clicks.put(id + ":" + clicked, entry.time());
        if (cursor != null) from.add(new Spot(CURSOR, cursor));
        cursor = null;
        Held carried = shape(entry, first(data, "carriedItem", "cursor", "stack"));
        if (carried != null) to.add(new Spot(CURSOR, carried));
        for (Spot spot : from) left.merge(spot.held().ids(), spot.held().count(), Integer::sum);

        Map<Integer, Held> result = new LinkedHashMap<>();
        for (Iterator<Spot> it = to.iterator(); it.hasNext(); ) {
            Spot spot = it.next();
            if (spot.held().ids().isEmpty()) continue;   // 1.21 to 1.21.4 send the whole item
            result.put(spot.slot(), spot.held());
            left.merge(spot.held().ids(), -spot.held().count(), Integer::sum);
            it.remove();
        }
        boolean progress = true;
        while (progress) {
            progress = false;
            for (Iterator<Spot> it = to.iterator(); it.hasNext(); ) {
                Spot spot = it.next();
                Set<Set<UUID>> candidates = new LinkedHashSet<>();
                for (Spot source : from) {
                    // A slot is only listed if it changed, so the same item in the same amount came from elsewhere
                    boolean replaced = source.slot() == spot.slot() && spot.slot() != CURSOR && source.held().count() == spot.held().count();
                    if (!replaced && source.held().item().equals(spot.held().item())
                            && left.get(source.held().ids()) >= spot.held().count()) candidates.add(source.held().ids());
                }
                if (candidates.size() != 1) continue;
                Set<UUID> ids = candidates.iterator().next();
                left.merge(ids, -spot.held().count(), Integer::sum);
                result.put(spot.slot(), new Held(ids, spot.held().item(), spot.held().count()));
                it.remove();
                progress = true;
            }
        }
        result.forEach((slot, held) -> {
            if (slot == CURSOR) cursor = held;
            else slots.put(slot, held);
        });

        boolean out = clicked != null && clicked < 0 || "THROW".equals(string(data, "containerInput", "actionType", "clickType"));
        Set<UUID> moved = new LinkedHashSet<>();
        for (Spot spot : from) moved.addAll(spot.held().ids());
        result.values().forEach(held -> moved.addAll(held.ids()));
        for (UUID uuid : moved) {
            List<String> now = new ArrayList<>();
            result.forEach((slot, held) -> {
                if (held.ids().contains(uuid)) now.add(slot == CURSOR ? "on the cursor" : "in " + place(id, slot));
            });
            if (now.isEmpty()) {
                event(entry, uuid, out ? "you dropped it" : "you clicked it, where it went is unclear");
            } else {
                event(entry, uuid, "you moved it: now " + String.join(" and ", now));
                String place = now.get(now.size() - 1);
                setPlace(uuid, place.startsWith("in ") ? place.substring(3) : place);
            }
        }
    }

    private void close(PacketHistory.Entry entry, int id) {
        TreeMap<Integer, Held> slots = containers.remove(id);
        Integer size = sizes.remove(id);
        if (slots == null) return;
        // Chests, barrels, shulkers and so on: 9 to 54 slots, then the player's own 36
        boolean mapped = isChest(size);
        if (mapped) containers.put(0, new TreeMap<>());
        slots.forEach((slot, held) -> {
            int own = mapped ? slot - (size - PLAYER_SLOTS) : -1;
            for (UUID uuid : held.ids()) {
                if (own >= 0) setPlace(uuid, place(0, own + 9));
                else event(entry, uuid, "closed, last in " + place(id, slot));
            }
            if (own >= 0) containers.get(0).put(own + 9, held);
        });
        clicks.keySet().removeIf(key -> key.startsWith(id + ":"));
        titles.remove(id);
        cursor = null;   // goes back to the inventory, the server says where
    }

    private void drop(PacketHistory.Entry entry, String action) {
        if (!action.equals("DROP_ITEM") && !action.equals("DROP_ALL_ITEMS")) return;
        TreeMap<Integer, Held> slots = containers.get(0);
        if (slots == null) return;
        // The server says nothing about a drop it agrees with
        for (int hotbar = 0; hotbar < 9; hotbar++) {
            if (heldSlot >= 0 && hotbar != heldSlot) continue;
            Held held = slots.remove(36 + hotbar);
            if (held == null) continue;
            if (heldSlot < 0) continue;   // which slot is held is not known yet: only forget
            if (action.equals("DROP_ITEM") && held.count() > 1) slots.put(36 + hotbar, new Held(held.ids(), held.item(), held.count() - 1));
            for (UUID uuid : held.ids()) event(entry, uuid, "you dropped it from " + place(0, 36 + hotbar));
        }
    }

    /** Items in packets that are not about your slots. */
    private void elsewhere(PacketHistory.Entry entry, List<Item> items) {
        if (!entry.direction().equals("IN")) return;
        String place = switch (entry.name()) {
            case "set_equipment" -> "held or worn by someone nearby";
            case "set_entity_data", "bundle", "add_entity" -> "on the ground or on an entity nearby";
            case "merchant_offers" -> "in a trade";
            default -> "in a " + entry.name() + " packet";
        };
        Map<UUID, Integer> times = new LinkedHashMap<>();
        for (Item item : items) {
            for (ItemDataScan.Found found : uuids(entry, item.json())) {
                UUID uuid = found.uuid();
                Sighting s = seen.get(uuid);
                if (s == null) continue;
                if (times.merge(uuid, 1, Integer::sum) == 2 && !isIgnored(uuid, s)) {
                    addDuplicate(s, at(entry) + " " + entry.name() + " " + item.path() + ": twice in this packet");
                }
                if (!slotsWith(uuid).isEmpty() || place.equals(s.place)) continue;
                s.place = place;
                event(entry, uuid, "seen " + place);
            }
        }
    }

    // ------------------------------------------------------------------ duplicates

    /** Decides about items that were in two slots a moment ago. */
    synchronized void settle(long now) {
        if (pending.isEmpty()) return;
        List<UUID> due = new ArrayList<>();
        pending.forEach((uuid, time) -> {
            if (now - time >= SETTLE_MS) due.add(uuid);
        });
        for (UUID uuid : due) {
            checkDuplicate(now, uuid, false, null);
            pending.remove(uuid);
        }
    }

    /** One slot with the UUID: {container, slot}. */
    private List<int[]> slotsWith(UUID uuid) {
        List<int[]> out = new ArrayList<>();
        containers.forEach((id, slots) -> slots.forEach((slot, held) -> {
            if (held.ids().contains(uuid)) out.add(new int[] {id, slot});
        }));
        return out;
    }

    private void checkDuplicate(long time, UUID uuid, boolean withCursor, PacketHistory.Entry entry) {
        Sighting s = seen.get(uuid);
        if (s == null || isIgnored(uuid, s)) return;
        String where = duplicateNow(uuid, s, withCursor);
        if (where == null) return;
        version++;
        boolean isNew = s.warning == null || !s.warning.where().equals(where);
        s.warning = new Warning(isNew ? time : s.warning.time(), where);
        if (isNew) {
            s.events.addLast(new Event(time, "", "possible duplicate: in " + where + " at once"));
            trim(s);
            addDuplicate(s, (entry != null ? at(entry) : Instant.ofEpochMilli(time).toString()) + ": in " + where + " at the same time");
        }
        if (s.lastMessage == 0 || time - s.lastMessage >= MESSAGE_MS) {
            s.lastMessage = time;
            onWarning.accept("possible duplicate, " + s.name);
        }
    }

    /** The slots of one container that hold the UUID right now, or null if that is not a duplicate. */
    private String duplicateNow(UUID uuid, Sighting s, boolean withCursor) {
        for (Map.Entry<Integer, TreeMap<Integer, Held>> container : containers.entrySet()) {
            List<String> where = new ArrayList<>();
            int total = 0;
            for (Map.Entry<Integer, Held> e : container.getValue().entrySet()) {
                if (!e.getValue().ids().contains(uuid)) continue;
                where.add(place(container.getKey(), e.getKey()));
                total += e.getValue().count();
            }
            if (withCursor && cursor != null && cursor.ids().contains(uuid)) {
                where.add("on the cursor");
                total += cursor.count();
            }
            // Splitting one stack also gives two slots with the same UUID
            if (where.size() >= 2 && total > s.biggestStack) return join(where);
        }
        return null;
    }

    private static String join(List<String> parts) {
        int last = parts.size() - 1;
        return last < 1 ? String.join("", parts) : String.join(", ", parts.subList(0, last)) + " and " + parts.get(last);
    }

    private boolean isIgnored(UUID uuid, Sighting s) {
        return s.key != null && ignoredKey.test(s.key) || isPlayer.test(uuid);
    }

    private static void addDuplicate(Sighting s, String text) {
        if (s.duplicateIn.size() < 10) s.duplicateIn.add(text);
    }

    private void grow(Held held) {
        for (UUID uuid : ids(held)) {
            Sighting s = seen.get(uuid);
            if (s != null) s.biggestStack = Math.max(s.biggestStack, held.count());
        }
    }

    // ------------------------------------------------------------------ test recording

    synchronized void startTest(long now) {
        testFrom = now;
        corrected = new JsonArray();
        version++;
    }

    /** The slots the server corrected since startTest: {"from", "to", "corrected": [{"time", "where"}]}. */
    synchronized JsonObject stopTest(long now) {
        JsonObject out = new JsonObject();
        out.addProperty("from", testFrom);
        out.addProperty("to", now);
        out.add("corrected", corrected);
        testFrom = -1;
        corrected = new JsonArray();
        version++;
        return out;
    }

    private boolean clickedJustNow(int id, int slot, long now) {
        Long time = clicks.get(id + ":" + slot);
        return time != null && now - time <= CORRECTED_MS;
    }

    private void addCorrected(PacketHistory.Entry entry, int id, int slot) {
        if (testFrom < 0 || entry.time() < testFrom || corrected.size() >= 200) return;
        JsonObject row = new JsonObject();
        row.addProperty("time", entry.time());
        row.addProperty("where", place(id, slot));
        corrected.add(row);
    }

    // ------------------------------------------------------------------ output

    /** For the page: {"since", "items": [...], "total", "testFrom"}. Possible duplicates first, then the newest. */
    synchronized JsonObject state() {
        JsonObject out = new JsonObject();
        out.addProperty("type", "items");
        out.addProperty("since", since);
        out.addProperty("total", seen.size());
        if (testFrom >= 0) out.addProperty("testFrom", testFrom);
        JsonArray rows = new JsonArray();
        List<Map.Entry<UUID, Sighting>> sorted = new ArrayList<>(seen.entrySet());
        Map<UUID, Boolean> warned = new HashMap<>();
        for (Map.Entry<UUID, Sighting> e : sorted) warned.put(e.getKey(), e.getValue().warning != null && !isIgnored(e.getKey(), e.getValue()));
        sorted.sort((a, b) -> {
            int dupe = Boolean.compare(warned.get(b.getKey()), warned.get(a.getKey()));
            return dupe != 0 ? dupe : Long.compare(b.getValue().lastSeen, a.getValue().lastSeen);
        });
        for (Map.Entry<UUID, Sighting> e : sorted.subList(0, Math.min(MAX_ROWS, sorted.size()))) {
            UUID uuid = e.getKey();
            Sighting s = e.getValue();
            JsonObject row = new JsonObject();
            row.addProperty("id", uuid.toString());
            if (s.key != null) row.addProperty("key", s.key);
            row.addProperty("name", s.name);
            List<String> here = new ArrayList<>();
            for (int[] at : slotsWith(uuid)) here.add(place(at[0], at[1]));
            if (cursor != null && cursor.ids().contains(uuid)) here.add("on the cursor");
            row.addProperty("here", !here.isEmpty());
            row.addProperty("where", here.isEmpty() ? String.valueOf(s.place) : join(here));
            row.addProperty("lastSeen", s.lastSeen);
            if (s.key != null && ignoredKey.test(s.key)) row.addProperty("ignored", true);
            if (warned.get(uuid)) {
                JsonObject dupe = new JsonObject();
                dupe.addProperty("time", s.warning.time());
                dupe.addProperty("where", s.warning.where());
                dupe.addProperty("now", duplicateNow(uuid, s, true) != null);
                row.add("dupe", dupe);
            }
            rows.add(row);
        }
        out.add("items", rows);
        return out;
    }

    /** What happened to one item, oldest first: {"id", "events": [{"time", "direction", "text"}]}. */
    synchronized JsonObject history(String id) {
        JsonObject out = new JsonObject();
        out.addProperty("type", "itemHistory");
        out.addProperty("id", id);
        JsonArray events = new JsonArray();
        Sighting s = null;
        try {
            s = seen.get(UUID.fromString(id));
        } catch (IllegalArgumentException ignored) {
            // not a UUID: no events
        }
        if (s != null) for (Event event : s.events) events.add(GSON.toJsonTree(event));
        out.add("events", events);
        return out;
    }

    /** The answer of the item_uuids AI tool. */
    synchronized JsonObject itemUuids() {
        JsonArray rows = new JsonArray();
        int duplicates = 0;
        // Dupes first, then the most recently seen
        List<Map.Entry<UUID, Sighting>> sorted = new ArrayList<>(seen.entrySet());
        sorted.sort((a, b) -> {
            int dupe = Boolean.compare(!b.getValue().duplicateIn.isEmpty(), !a.getValue().duplicateIn.isEmpty());
            return dupe != 0 ? dupe : Long.compare(b.getValue().lastSeen, a.getValue().lastSeen);
        });
        for (Map.Entry<UUID, Sighting> e : sorted) {
            Sighting s = e.getValue();
            JsonObject row = new JsonObject();
            row.addProperty("uuid", e.getKey().toString());
            if (s.key != null) row.addProperty("key", s.key);
            row.add("items", GSON.toJsonTree(s.items));
            row.addProperty("times_seen", s.count);
            row.add("seen_at", GSON.toJsonTree(s.places));
            if (!s.duplicateIn.isEmpty()) {
                duplicates++;
                row.addProperty("DUPLICATE", "on two items at once: two slots of one inventory, or twice in one packet");
                row.add("duplicate_in", GSON.toJsonTree(s.duplicateIn));
            }
            if (s.items.size() > 1) row.addProperty("different_items", "the same UUID was on different item types or amounts");
            if (rows.size() < MAX_ROWS) rows.add(row);
        }
        JsonObject out = new JsonObject();
        out.addProperty("uuids_found", seen.size());
        out.addProperty("possible_dupes", duplicates);
        out.addProperty("items_with_uuids_seen", itemsWithUuids);
        if (seen.size() > rows.size()) out.addProperty("shown", rows.size() + " (possible dupes first, then the most recently seen)");
        out.add("uuids", rows);
        out.addProperty("note", "Only items the player's client was sent are seen: their inventory, containers they "
                + "opened, equipment and dropped items nearby. The same UUID showing up again in later packets is normal "
                + "(the same item sent again, or moved); the same UUID in two slots of one inventory at the same time, or "
                + "twice in one packet, is not. Moves the player makes and split stacks are taken into account. IDs of known "
                + "players and kinds of ID the user chose to ignore are never flagged. "
                + "Recorded since packets were first captured, also from packets no longer kept; the seq numbers may be gone.");
        return out;
    }

    // ------------------------------------------------------------------ helpers

    private void event(PacketHistory.Entry entry, UUID uuid, String text) {
        Sighting s = seen.get(uuid);
        if (s == null) return;
        s.events.addLast(new Event(entry.time(), entry.direction().toLowerCase(Locale.ROOT), text));
        trim(s);
    }

    private static void trim(Sighting s) {
        while (s.events.size() > MAX_EVENTS) s.events.removeFirst();
    }

    private void setPlace(UUID uuid, String place) {
        Sighting s = seen.get(uuid);
        if (s != null) s.place = place;
    }

    private void put(int id, int slot, Held held) {
        TreeMap<Integer, Held> slots = containers.computeIfAbsent(id, i -> new TreeMap<>());
        if (held == null) slots.remove(slot);
        else slots.put(slot, held);
    }

    private static Set<UUID> ids(Held held) {
        return held == null ? Set.of() : held.ids();
    }

    /** "hotbar 1 (slot 36)": the name people know, and the number that is in the packets. */
    private String place(int id, int slot) {
        if (id == 0) return own(slot, slot);
        Integer size = sizes.get(id);
        if (isChest(size) && slot >= size - PLAYER_SLOTS) return own(slot - (size - PLAYER_SLOTS) + 9, slot);
        return titles.getOrDefault(id, "Container") + ", slot " + slot;
    }

    private static boolean isChest(Integer size) {
        return size != null && size >= 9 + PLAYER_SLOTS && size <= 54 + PLAYER_SLOTS && size % 9 == 0;
    }

    private static String own(int slot, int shown) {
        String name = switch (slot) {
            case 0 -> "crafting result";
            case 1, 2, 3, 4 -> "crafting grid";
            case 5 -> "helmet";
            case 6 -> "chestplate";
            case 7 -> "leggings";
            case 8 -> "boots";
            case 45 -> "offhand";
            default -> slot >= 36 && slot <= 44 ? "hotbar " + (slot - 35) : "inventory slot " + slot;
        };
        return name.endsWith("slot " + shown) ? name : name + " (slot " + shown + ")";
    }

    /** The game numbers the inventory itself differently from the inventory screen. */
    private static int inventoryToMenu(int slot) {
        if (slot >= 0 && slot < 9) return 36 + slot;
        if (slot >= 9 && slot < 36) return slot;
        if (slot >= 36 && slot < 40) return 8 - (slot - 36);
        return slot == 40 ? 45 : -1;
    }

    private static final Pattern TRANSLATED = Pattern.compile("key='([^']+)'");
    private static final Pattern LITERAL = Pattern.compile("literal\\{([^}]+)}");

    private static String title(JsonElement json) {
        if (json == null || !json.isJsonPrimitive()) return "Container";
        String text = json.getAsString();
        Matcher literal = LITERAL.matcher(text);
        StringBuilder out = new StringBuilder();
        while (literal.find()) out.append(literal.group(1));
        if (out.isEmpty()) {
            Matcher key = TRANSLATED.matcher(text);
            if (!key.find()) return "Container";
            out.append(pretty(key.group(1).replaceAll("^.*\\.", "").replaceAll("([a-z])([A-Z])", "$1_$2")));
        }
        String title = out.toString().replaceAll("\u00a7.", "").strip();
        return title.isEmpty() ? "Container" : title.length() > 40 ? title.substring(0, 40) + "\u2026" : title;
    }

    private static final Pattern STACK = Pattern.compile("^(\\d+) (\\S+)$");
    private static final Pattern HOLDER = Pattern.compile(" / ([^\\]]+)]");

    /** "1 minecraft:stick" or "Reference{ResourceKey[minecraft:item / minecraft:stick]=...}" to "minecraft:stick". */
    private static String itemId(String text) {
        if (text == null) return "";
        Matcher stack = STACK.matcher(text);
        if (stack.matches()) return stack.group(2);
        Matcher holder = HOLDER.matcher(text);
        return holder.find() ? holder.group(1) : text;
    }

    /** "minecraft:diamond_sword" to "Diamond Sword". */
    static String pretty(String id) {
        StringBuilder out = new StringBuilder();
        for (String word : id.substring(id.indexOf(':') + 1).split("[_/ ]+")) {
            if (word.isEmpty()) continue;
            if (!out.isEmpty()) out.append(' ');
            out.append(word.substring(0, 1).toUpperCase(Locale.ROOT)).append(word.substring(1));
        }
        return out.toString();
    }

    /** An item in a click: its type and amount, and its UUIDs if the version sends them. Null for no item. */
    private Held shape(PacketHistory.Entry entry, JsonElement json) {
        if (json == null || !json.isJsonObject()) return null;
        JsonObject object = json.getAsJsonObject();
        String text = string(object, "item");
        String id = itemId(text);
        if (id.isEmpty() || id.equals("minecraft:air")) return null;
        Integer count = number(object, "count");
        if (count == null) {
            Matcher stack = STACK.matcher(text);
            count = stack.matches() && stack.group(1).length() < 9 ? Integer.parseInt(stack.group(1)) : 1;
        }
        if (count <= 0) return null;
        Set<UUID> ids = new LinkedHashSet<>();
        for (ItemDataScan.Found found : uuids(entry, object)) ids.add(found.uuid());
        return new Held(ids, id, count);
    }

    /** An item the server sent. Null when there is none, or it has no UUID to follow. */
    private Held held(PacketHistory.Entry entry, JsonElement json) {
        Held held = shape(entry, json);
        return held == null || held.ids().isEmpty() ? null : held;
    }

    /** An item object ({"item": ..., "components": "..."}) and where in the packet it was. */
    private record Item(String path, JsonObject json) {
    }

    private static void collect(JsonElement node, String path, List<Item> out) {
        if (node == null) return;
        if (node.isJsonObject()) {
            JsonObject object = node.getAsJsonObject();
            if (string(object, "item") != null && string(object, "components") != null) {
                out.add(new Item(path.isEmpty() ? "(root)" : path, object));
            }
            for (Map.Entry<String, JsonElement> e : object.entrySet()) {
                collect(e.getValue(), path.isEmpty() ? e.getKey() : path + "." + e.getKey(), out);
            }
        } else if (node.isJsonArray()) {
            JsonArray array = node.getAsJsonArray();
            for (int i = 0; i < array.size(); i++) collect(array.get(i), path + "[" + i + "]", out);
        }
    }

    private List<ItemDataScan.Found> uuids(PacketHistory.Entry entry, JsonObject item) {
        String components = string(item, "components");
        return components == null ? List.of() : ItemDataScan.uuids(ItemDataScan.customData(fullText(entry, components)));
    }

    /** components may be shortened ("... (N chars)"); look up the full text if it was. */
    private String fullText(PacketHistory.Entry entry, String components) {
        if (!components.endsWith(" chars)")) return components;
        JsonElement cuts = entry.packet().get("cuts");
        if (cuts == null || !cuts.isJsonArray()) return components;
        for (JsonElement element : cuts.getAsJsonArray()) {
            JsonObject cut = element.getAsJsonObject();
            JsonArray path = cut.getAsJsonArray("path");
            if (cut.has("kind") || path.isEmpty() || !"components".equals(path.get(path.size() - 1).getAsString())) continue;
            String full = fullTexts.apply(cut.get("id").getAsLong());
            if (full != null && full.startsWith(components.substring(0, Math.min(components.length(), 200)))) return full;
        }
        return components;
    }

    private static JsonElement first(JsonObject data, String... keys) {
        for (String key : keys) {
            JsonElement value = data.get(key);
            if (value != null && !value.isJsonNull()) return value;
        }
        return null;
    }

    private static Integer number(JsonObject data, String... keys) {
        for (String key : keys) {
            JsonElement value = data.get(key);
            if (value == null || !value.isJsonPrimitive()) continue;
            if (value.getAsJsonPrimitive().isNumber()) return value.getAsInt();
            if (value.getAsString().startsWith("-999 ")) return -999;   // "-999 (Outside Inventory)"
        }
        return null;
    }

    private static String string(JsonObject data, String... keys) {
        for (String key : keys) {
            JsonElement value = data.get(key);
            if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) return value.getAsString();
        }
        return null;
    }
}
