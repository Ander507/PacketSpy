package org.ander507.packetspy.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * The read-only tools the MCP server offers: look through the packets PacketSpy captured. Nothing here
 * sends packets or changes anything in the game. Minecraft-free so it can be unit tested.
 */
final class McpTools {
    /** Claude Code warns above about 25,000 tokens per tool result; stay well under it. */
    static final int MAX_OUTPUT_CHARS = 80_000;
    private static final int PREVIEW_CHARS = 240;
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final Gson PRETTY = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();

    private final Supplier<PacketHistory> history;
    private final FullTextStore texts;
    private final FullTextStore bytes;
    private final Supplier<JsonObject> status;

    /** status: capture settings to report (muted packets, movement, deep inspection, ...). */
    McpTools(Supplier<PacketHistory> history, FullTextStore texts, FullTextStore bytes, Supplier<JsonObject> status) {
        this.history = history;
        this.texts = texts;
        this.bytes = bytes;
        this.status = status;
    }

    // ------------------------------------------------------------------ tool list

    JsonArray list() {
        JsonArray tools = new JsonArray();
        tools.add(tool("packet_overview", "Packet overview",
                "Start here. How many packets PacketSpy holds, the time span, the most common packet types per "
                        + "direction, and the capture settings (muted packets, movement logging, deep inspection).",
                schema()));
        JsonObject search = schema();
        prop(search, "query", "string", "Text to look for in the packet name, class or data (case-insensitive). Leave out to list packets.");
        prop(search, "regex", "boolean", "Treat query as a regular expression.");
        prop(search, "name", "string", "Only packets with exactly this name, e.g. container_set_slot or system_chat.");
        JsonObject direction = prop(search, "direction", "string", "in = from the server, out = sent by the player.");
        direction.add("enum", array("in", "out"));
        prop(search, "after_seq", "integer", "Only packets newer than this sequence number (for paging forward).");
        prop(search, "before_seq", "integer", "Only packets older than this sequence number (for paging back).");
        prop(search, "limit", "integer", "Most packets to return, 1-200 (default 50).");
        tools.add(tool("search_packets", "Search packets",
                "Find captured packets, newest first. Returns sequence number, time, direction, name and a short "
                        + "preview of the data; use get_packet with the seq for all of it.",
                search));
        JsonObject get = schema();
        prop(get, "seq", "integer", "The packet's sequence number from search_packets.");
        prop(get, "include_bytes", "boolean", "Also show byte arrays (chunk data, map pixels, ...) as hex. Default false.");
        prop(get, "offset", "integer", "Character offset into the packet's JSON, to read a big packet in pages (default 0).");
        get.add("required", array("seq"));
        tools.add(tool("get_packet", "Get one packet",
                "One packet's full data as JSON, with long text restored in full. Big packets come in pages of "
                        + MAX_OUTPUT_CHARS + " characters: call again with the next_offset it gives.",
                get));
        tools.add(tool("find_problems", "Find problems",
                "Disconnect and kick messages, packets PacketSpy could not read, and packets that were skipped "
                        + "because they arrived too fast. Use it when something went wrong on a server.",
                schema()));
        tools.add(tool("item_uuids", "Item UUIDs",
                "UUIDs stored in item custom data (anti-dupe and other plugins put them there) in every captured "
                        + "packet, with the item, the key and where they were seen. Flags the same UUID on two items in "
                        + "one packet (for example two inventory slots): a sign of a duplicated item. Vanilla items have "
                        + "no UUID, so on servers without such plugins this finds nothing.",
                schema()));
        return tools;
    }

    private static JsonObject tool(String name, String title, String description, JsonObject inputSchema) {
        JsonObject tool = new JsonObject();
        tool.addProperty("name", name);
        tool.addProperty("title", title);
        tool.addProperty("description", description);
        tool.add("inputSchema", inputSchema);
        JsonObject annotations = new JsonObject();
        annotations.addProperty("title", title);
        annotations.addProperty("readOnlyHint", true);
        annotations.addProperty("destructiveHint", false);
        annotations.addProperty("idempotentHint", true);
        annotations.addProperty("openWorldHint", false);
        tool.add("annotations", annotations);
        return tool;
    }

    private static JsonObject schema() {
        JsonObject schema = new JsonObject();
        schema.addProperty("type", "object");
        schema.add("properties", new JsonObject());
        schema.addProperty("additionalProperties", false);
        return schema;
    }

    private static JsonObject prop(JsonObject schema, String name, String type, String description) {
        JsonObject prop = new JsonObject();
        prop.addProperty("type", type);
        prop.addProperty("description", description);
        schema.getAsJsonObject("properties").add(name, prop);
        return prop;
    }

    private static JsonArray array(String... values) {
        JsonArray array = new JsonArray();
        for (String value : values) array.add(value);
        return array;
    }

    // ------------------------------------------------------------------ calling

    /** A CallToolResult. Bad arguments come back as isError results (so the AI can correct itself). */
    JsonObject call(String name, JsonObject args) {
        PacketHistory packets = history.get();
        if (packets == null) return error("PacketSpy is not keeping packets right now (the MCP setting was turned off).");
        try {
            return switch (name) {
                case "packet_overview" -> result(overview(packets));
                case "search_packets" -> search(packets, args);
                case "get_packet" -> getPacket(packets, args);
                case "find_problems" -> result(problems(packets));
                case "item_uuids" -> result(itemUuids());
                default -> null;
            };
        } catch (IllegalArgumentException e) {
            return error(e.getMessage());
        }
    }

    static JsonObject result(JsonObject structured) {
        String text = PRETTY.toJson(structured);
        if (text.length() > MAX_OUTPUT_CHARS) text = GSON.toJson(structured);
        if (text.length() > MAX_OUTPUT_CHARS) {
            text = text.substring(0, MAX_OUTPUT_CHARS) + "\n... (cut at " + MAX_OUTPUT_CHARS + " characters, ask for less)";
        }
        JsonObject result = textResult(text, false);
        if (text.length() <= MAX_OUTPUT_CHARS) result.add("structuredContent", structured);
        return result;
    }

    static JsonObject error(String message) {
        return textResult(message, true);
    }

    private static JsonObject textResult(String text, boolean isError) {
        JsonObject block = new JsonObject();
        block.addProperty("type", "text");
        block.addProperty("text", text);
        JsonArray content = new JsonArray();
        content.add(block);
        JsonObject result = new JsonObject();
        result.addProperty("resultType", "complete");
        result.add("content", content);
        if (isError) result.addProperty("isError", true);
        return result;
    }

    // ------------------------------------------------------------------ packet_overview

    private JsonObject overview(PacketHistory packets) {
        List<PacketHistory.Entry> all = packets.snapshot();
        JsonObject out = new JsonObject();
        out.addProperty("packets_kept", all.size());
        out.addProperty("max_kept", PacketHistory.DEFAULT_MAX_PACKETS);
        out.addProperty("skipped_too_fast", packets.dropped());
        if (!all.isEmpty()) {
            out.addProperty("oldest_seq", all.get(0).seq());
            out.addProperty("newest_seq", all.get(all.size() - 1).seq());
            out.addProperty("from", Instant.ofEpochMilli(all.get(0).time()).toString());
            out.addProperty("to", Instant.ofEpochMilli(all.get(all.size() - 1).time()).toString());
        }
        out.add("most_common", counts(all, 40));
        out.add("capture_settings", status.get());
        out.addProperty("note", "Packets are kept only while the MCP setting is on, newest " + PacketHistory.DEFAULT_MAX_PACKETS
                + ". Muted packets are not captured. Long text is shortened in previews; get_packet restores it.");
        return out;
    }

    private static JsonArray counts(List<PacketHistory.Entry> all, int top) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (PacketHistory.Entry entry : all) counts.merge(dir(entry) + " " + entry.name(), 1, Integer::sum);
        JsonArray out = new JsonArray();
        counts.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(top).forEach(e -> {
            JsonObject row = new JsonObject();
            String[] parts = e.getKey().split(" ", 2);
            row.addProperty("direction", parts[0]);
            row.addProperty("name", parts[1]);
            row.addProperty("count", e.getValue());
            out.add(row);
        });
        return out;
    }

    private static String dir(PacketHistory.Entry entry) {
        return "IN".equals(entry.direction()) ? "in" : "out";
    }

    // ------------------------------------------------------------------ search_packets

    private JsonObject search(PacketHistory packets, JsonObject args) {
        String query = string(args, "query");
        boolean regex = bool(args, "regex", false);
        String name = string(args, "name");
        String direction = string(args, "direction");
        if (direction != null && !direction.equals("in") && !direction.equals("out")) {
            throw new IllegalArgumentException("direction must be \"in\" or \"out\"");
        }
        Long after = longArg(args, "after_seq");
        Long before = longArg(args, "before_seq");
        int limit = (int) Math.max(1, Math.min(200, longArg(args, "limit") == null ? 50 : longArg(args, "limit")));
        Pattern pattern = null;
        String needle = null;
        if (query != null && !query.isEmpty()) {
            if (regex) {
                try {
                    pattern = Pattern.compile(query, Pattern.CASE_INSENSITIVE);
                } catch (PatternSyntaxException e) {
                    throw new IllegalArgumentException("Not a valid regular expression: " + e.getDescription());
                }
            } else {
                needle = query.toLowerCase(Locale.ROOT);
            }
        }

        List<PacketHistory.Entry> all = packets.snapshot();
        JsonArray found = new JsonArray();
        int matched = 0;
        for (int i = all.size() - 1; i >= 0; i--) {
            PacketHistory.Entry entry = all.get(i);
            if (after != null && entry.seq() <= after) break;
            if (before != null && entry.seq() >= before) continue;
            if (name != null && !name.equals(entry.name())) continue;
            if (direction != null && !direction.equals(dir(entry))) continue;
            String data = null;
            if (needle != null || pattern != null) {
                data = GSON.toJson(entry.packet().get("data"));
                String hay = entry.name() + " " + entry.className() + " " + data;
                if (needle != null ? !hay.toLowerCase(Locale.ROOT).contains(needle) : !pattern.matcher(hay).find()) continue;
            }
            matched++;
            if (found.size() < limit) {
                if (data == null) data = GSON.toJson(entry.packet().get("data"));
                JsonObject row = summary(entry);
                row.addProperty("preview", data.length() <= PREVIEW_CHARS ? data : data.substring(0, PREVIEW_CHARS) + "...");
                found.add(row);
            }
        }
        JsonObject out = new JsonObject();
        out.addProperty("matched", matched);
        out.addProperty("returned", found.size());
        out.add("packets", found);
        if (matched > found.size()) {
            long oldest = found.get(found.size() - 1).getAsJsonObject().get("seq").getAsLong();
            out.addProperty("more", "Call again with before_seq " + oldest + " for older matches.");
        }
        return result(out);
    }

    private static JsonObject summary(PacketHistory.Entry entry) {
        JsonObject row = new JsonObject();
        row.addProperty("seq", entry.seq());
        row.addProperty("time", Instant.ofEpochMilli(entry.time()).toString());
        row.addProperty("direction", dir(entry));
        row.addProperty("name", entry.name());
        return row;
    }

    // ------------------------------------------------------------------ get_packet

    private JsonObject getPacket(PacketHistory packets, JsonObject args) {
        Long seq = longArg(args, "seq");
        if (seq == null) throw new IllegalArgumentException("seq is required (a sequence number from search_packets)");
        PacketHistory.Entry entry = packets.get(seq);
        if (entry == null) {
            throw new IllegalArgumentException("No packet " + seq + " is kept (it may have been dropped as too old, newest "
                    + PacketHistory.DEFAULT_MAX_PACKETS + " are kept). Use search_packets to find current ones.");
        }
        boolean withBytes = bool(args, "include_bytes", false);
        long offset = Math.max(0, longArg(args, "offset") == null ? 0 : longArg(args, "offset"));

        JsonElement data = entry.packet().get("data").deepCopy();
        List<String> notes = new ArrayList<>();
        JsonElement cuts = entry.packet().get("cuts");
        if (cuts != null && cuts.isJsonArray()) {
            for (JsonElement element : cuts.getAsJsonArray()) {
                JsonObject cut = element.getAsJsonObject();
                boolean isBytes = cut.has("kind") && "bytes".equals(cut.get("kind").getAsString());
                long id = cut.get("id").getAsLong();
                String where = cut.get("path").toString();
                if (isBytes) {
                    if (!withBytes) continue;
                    byte[] value = id > 0 ? bytes.getBytes(id) : null;
                    if (value == null) notes.add("Bytes at " + where + " are no longer kept.");
                    else setAt(data, cut.getAsJsonArray("path"), HexFormat.of().formatHex(value));
                } else {
                    String value = id > 0 ? texts.get(id) : null;
                    if (value == null) notes.add("Text at " + where + " is shortened: the full text is no longer kept.");
                    else setAt(data, cut.getAsJsonArray("path"), value);
                }
            }
        }

        JsonObject packet = summary(entry);
        packet.addProperty("class", entry.className());
        if (!notes.isEmpty()) packet.add("notes", GSON.toJsonTree(notes));
        packet.add("data", data);
        String text = PRETTY.toJson(packet);
        if (offset == 0 && text.length() <= MAX_OUTPUT_CHARS) return result(packet);
        // Big: hand out the JSON text in pages
        if (offset >= text.length()) throw new IllegalArgumentException("offset " + offset + " is past the end (" + text.length() + " characters)");
        int end = (int) Math.min(text.length(), offset + MAX_OUTPUT_CHARS);
        String page = text.substring((int) offset, end);
        String footer = end < text.length()
                ? "\n\n[PacketSpy: characters " + offset + "-" + end + " of " + text.length() + ". Call get_packet with seq " + seq + " and offset " + end + " for the next page.]"
                : "\n\n[PacketSpy: characters " + offset + "-" + end + " of " + text.length() + ", end of packet.]";
        return textResult(page + footer, false);
    }

    private static void setAt(JsonElement root, JsonArray path, String value) {
        JsonElement node = root;
        for (int i = 0; i < path.size() - 1; i++) {
            node = step(node, path.get(i));
            if (node == null) return;
        }
        JsonElement last = path.get(path.size() - 1);
        if (node.isJsonObject() && last.getAsJsonPrimitive().isString()) {
            node.getAsJsonObject().addProperty(last.getAsString(), value);
        } else if (node.isJsonArray() && last.getAsJsonPrimitive().isNumber() && last.getAsInt() < node.getAsJsonArray().size()) {
            node.getAsJsonArray().set(last.getAsInt(), new JsonPrimitive(value));
        }
    }

    private static JsonElement step(JsonElement node, JsonElement key) {
        if (node.isJsonObject()) return node.getAsJsonObject().get(key.getAsString());
        if (node.isJsonArray() && key.getAsJsonPrimitive().isNumber()) {
            int i = key.getAsInt();
            return i < node.getAsJsonArray().size() ? node.getAsJsonArray().get(i) : null;
        }
        return null;
    }

    // ------------------------------------------------------------------ find_problems

    private JsonObject problems(PacketHistory packets) {
        JsonArray disconnects = new JsonArray();
        JsonArray unreadable = new JsonArray();
        for (PacketHistory.Entry entry : packets.snapshot()) {
            String name = entry.name().toLowerCase(Locale.ROOT);
            String data = GSON.toJson(entry.packet().get("data"));
            if (name.contains("disconnect") || name.contains("kick")) {
                JsonObject row = summary(entry);
                row.addProperty("data", data.length() <= 4000 ? data : data.substring(0, 4000) + "...");
                disconnects.add(row);
            }
            if (data.startsWith("\"Error serializing") || data.contains("<error")) {
                JsonObject row = summary(entry);
                int at = Math.max(0, data.indexOf("<error"));
                int end = data.indexOf('>', at);
                row.addProperty("error", data.substring(at, end > at ? end + 1 : Math.min(data.length(), at + 300)));
                unreadable.add(row);
            }
        }
        JsonObject out = new JsonObject();
        out.add("disconnects_and_kicks", last(disconnects, 20));
        out.add("unreadable_packets", last(unreadable, 50));
        out.addProperty("skipped_too_fast", packets.dropped());
        out.addProperty("note", "Unreadable means PacketSpy could not turn a field into JSON (shown as <error: ...>); the game "
                + "itself handled the packet. Skipped packets arrived faster than PacketSpy could process them.");
        return out;
    }

    private static JsonArray last(JsonArray rows, int max) {
        JsonArray out = new JsonArray();
        for (int i = Math.max(0, rows.size() - max); i < rows.size(); i++) out.add(rows.get(i));
        return out;
    }

    // ------------------------------------------------------------------ item_uuids

    /** Where one UUID was seen. */
    private static final class Sighting {
        final String key;
        final Set<String> items = new LinkedHashSet<>();
        final List<String> places = new ArrayList<>();
        final List<String> duplicateIn = new ArrayList<>();
        int count;
        long lastSeen;

        Sighting(String key) {
            this.key = key;
        }
    }

    /** Most UUIDs remembered; the least recently seen are dropped first. */
    static final int MAX_UUIDS = 10_000;
    /**
     * Item UUIDs are recorded as packets arrive (see record), not looked up in the packet history: on a busy
     * server the 5,000 kept packets cover only seconds, and the inventory packet sent on join would be long gone.
     */
    private final Map<UUID, Sighting> seen = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, Sighting> eldest) {
            return size() > MAX_UUIDS;
        }
    };
    private long itemsWithUuids;
    /** What the client was last told is in each slot: "container:slot" -> UUID (only items that have one). */
    private final Map<String, UUID> slots = new HashMap<>();
    private static final Pattern LIST_INDEX = Pattern.compile("^[A-Za-z_]+\\[(\\d+)\\]$");

    /** Called for every packet added to the history, on the thread that formats packets. */
    void record(PacketHistory.Entry entry) {
        List<Object[]> items = new ArrayList<>();   // {path, item, components}
        collectItems(entry.packet().get("data"), "", items);
        boolean inventoryPacket = switch (entry.name()) {
            case "container_set_content", "container_set_slot", "set_player_inventory" -> true;
            default -> false;
        };
        if (items.isEmpty() && !inventoryPacket) return;
        Map<UUID, Integer> inThisPacket = new LinkedHashMap<>();
        JsonElement dataElement = entry.packet().get("data");
        JsonObject data = dataElement != null && dataElement.isJsonObject() ? dataElement.getAsJsonObject() : new JsonObject();
        // Inventory packets: which container and slot each item is in. Field names: Yarn on 1.21.x, Mojang on 26.x
        String container = switch (entry.name()) {
            case "container_set_content", "container_set_slot" -> {
                Long id = number(data, "containerId", "syncId");
                yield id == null || id < 0 ? null : "container " + id;   // -1: the item on the mouse cursor
            }
            case "set_player_inventory" -> "player inventory";
            default -> null;
        };
        Long packetSlot = number(data, "slot");
        synchronized (seen) {
            if (container != null && entry.name().equals("container_set_content")) {
                slots.keySet().removeIf(key -> key.startsWith(container + ":"));
            } else if (container != null && packetSlot != null) {
                slots.remove(container + ":" + packetSlot);   // the new item may be empty or plain (not in items)
            }
            Set<UUID> touched = new LinkedHashSet<>();
            for (Object[] item : items) {
                String slotKey = null;
                if (container != null) {
                    java.util.regex.Matcher m = LIST_INDEX.matcher((String) item[0]);
                    if (entry.name().equals("container_set_content") && m.matches()) slotKey = container + ":" + m.group(1);
                    else if (!entry.name().equals("container_set_content") && packetSlot != null && packetSlot >= 0) slotKey = container + ":" + packetSlot;
                }
                if (slotKey != null) slots.remove(slotKey);
                String components = fullText(entry, (String) item[2]);
                List<ItemDataScan.Found> uuids = ItemDataScan.uuids(components);
                if (!uuids.isEmpty()) itemsWithUuids++;
                for (ItemDataScan.Found found : uuids) {
                    Sighting sighting = seen.computeIfAbsent(found.uuid(), u -> new Sighting(found.key()));
                    sighting.count++;
                    sighting.lastSeen = entry.time();
                    if (sighting.items.size() < 10) sighting.items.add((String) item[1]);
                    String place = Instant.ofEpochMilli(entry.time()) + " seq " + entry.seq() + " " + entry.name() + " " + item[0];
                    if (sighting.places.size() < 10) sighting.places.add(place);
                    if (inThisPacket.merge(found.uuid(), 1, Integer::sum) == 2 && sighting.duplicateIn.size() < 10) {
                        sighting.duplicateIn.add(place + ": twice in this packet");
                    }
                    if (slotKey != null) {
                        slots.put(slotKey, found.uuid());
                        touched.add(found.uuid());
                    }
                }
            }
            // The same UUID in two slots of one container at once, even when sent in separate packets
            if (container != null) {
                for (UUID uuid : touched) {
                    List<String> where = new ArrayList<>();
                    for (Map.Entry<String, UUID> e : slots.entrySet()) {
                        if (e.getValue().equals(uuid) && e.getKey().startsWith(container + ":")) where.add(e.getKey().substring(container.length() + 1));
                    }
                    Sighting sighting = seen.get(uuid);
                    if (where.size() >= 2 && sighting != null && sighting.duplicateIn.size() < 10) {
                        where.sort(java.util.Comparator.comparingInt(Integer::parseInt));
                        sighting.duplicateIn.add(Instant.ofEpochMilli(entry.time()) + " seq " + entry.seq() + ": in " + container
                                + " slots " + String.join(", ", where) + " at the same time");
                    }
                }
            }
        }
    }

    private static Long number(JsonObject data, String... keys) {
        for (String key : keys) {
            JsonElement value = data.get(key);
            if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) return value.getAsLong();
        }
        return null;
    }

    private JsonObject itemUuids() {
        JsonArray rows = new JsonArray();
        int duplicates = 0;
        int total;
        long withUuids;
        synchronized (seen) {
            total = seen.size();
            withUuids = itemsWithUuids;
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
                if (s.items.size() > 1) row.addProperty("different_items", "the same UUID was on different item types");
                if (rows.size() < 300) rows.add(row);
            }
        }
        JsonObject out = new JsonObject();
        out.addProperty("uuids_found", total);
        out.addProperty("possible_dupes", duplicates);
        out.addProperty("items_with_uuids_seen", withUuids);
        if (total > rows.size()) out.addProperty("shown", rows.size() + " (possible dupes first, then the most recently seen)");
        out.add("uuids", rows);
        out.addProperty("note", "Only items the player's client was sent are seen: their inventory, containers they "
                + "opened, equipment and dropped items nearby. The same UUID showing up again in later packets is normal "
                + "(the same item sent again, or moved); the same UUID in two slots of one inventory at the same time, or "
                + "twice in one packet, is not. Slots are tracked from container_set_content / container_set_slot / "
                + "set_player_inventory. "
                + "Recorded since MCP was turned on, also from packets no longer kept; the seq numbers may be gone.");
        return out;
    }

    /** Finds item objects ({"item": ..., "components": ...}) anywhere in a packet's data. */
    private static void collectItems(JsonElement node, String path, List<Object[]> out) {
        if (node == null) return;
        if (node.isJsonObject()) {
            JsonObject object = node.getAsJsonObject();
            if (object.has("item") && object.has("components") && object.get("components").isJsonPrimitive()) {
                out.add(new Object[] {path.isEmpty() ? "(root)" : path, object.get("item").getAsString(), object.get("components").getAsString()});
            }
            for (Map.Entry<String, JsonElement> e : object.entrySet()) {
                collectItems(e.getValue(), path.isEmpty() ? e.getKey() : path + "." + e.getKey(), out);
            }
        } else if (node.isJsonArray()) {
            JsonArray array = node.getAsJsonArray();
            for (int i = 0; i < array.size(); i++) collectItems(array.get(i), path + "[" + i + "]", out);
        }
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
            String full = texts.get(cut.get("id").getAsLong());
            if (full != null && full.startsWith(components.substring(0, Math.min(components.length(), 200)))) return full;
        }
        return components;
    }

    // ------------------------------------------------------------------ arguments

    private static String string(JsonObject args, String name) {
        if (args == null || !args.has(name) || args.get(name).isJsonNull()) return null;
        if (!args.get(name).isJsonPrimitive()) throw new IllegalArgumentException(name + " must be a string");
        return args.get(name).getAsString();
    }

    private static boolean bool(JsonObject args, String name, boolean fallback) {
        if (args == null || !args.has(name) || args.get(name).isJsonNull()) return fallback;
        JsonElement value = args.get(name);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) throw new IllegalArgumentException(name + " must be true or false");
        return value.getAsBoolean();
    }

    private static Long longArg(JsonObject args, String name) {
        if (args == null || !args.has(name) || args.get(name).isJsonNull()) return null;
        JsonElement value = args.get(name);
        try {
            return value.getAsJsonPrimitive().isNumber() ? value.getAsLong() : Long.parseLong(value.getAsString().trim());
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(name + " must be a whole number");
        }
    }
}
