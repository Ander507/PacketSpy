package org.ander507.packetspy.client;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds UUIDs in an item's custom data, given as SNBT text (what {@code CompoundTag.toString()} gives).
 * Vanilla items have no UUID; anti-dupe and other server plugins often stamp one into custom data, either
 * as text ("1b2c3d4e-...") or as Minecraft's four-int form ([I; a, b, c, d]). Working on the text keeps this
 * the same on every Minecraft version (the tag API changed in 1.21.5) and Minecraft-free for tests.
 */
final class ItemDataScan {
    record Found(String key, UUID uuid) {
    }

    private static final Pattern TEXT_UUID = Pattern.compile(
            "\\b([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})\\b");
    private static final Pattern INT_UUID = Pattern.compile(
            "\\[I;\\s*(-?\\d{1,10})\\s*,\\s*(-?\\d{1,10})\\s*,\\s*(-?\\d{1,10})\\s*,\\s*(-?\\d{1,10})\\s*]");
    /** The key right before a value: name: or "quoted name": (the value may start with a quote). */
    private static final Pattern KEY_BEFORE = Pattern.compile(
            "([A-Za-z0-9_.:+-]+|\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*')\\s*:\\s*[\"']?$");

    private ItemDataScan() {
    }

    /** Every distinct UUID in the text, in the order they appear, with the key it is stored under (or null). */
    static List<Found> uuids(String snbt) {
        List<long[]> hits = new ArrayList<>();   // {position, most significant bits, least significant bits}
        Matcher text = TEXT_UUID.matcher(snbt);
        while (text.find()) {
            UUID uuid = UUID.fromString(text.group(1));
            hits.add(new long[] {text.start(), uuid.getMostSignificantBits(), uuid.getLeastSignificantBits()});
        }
        Matcher ints = INT_UUID.matcher(snbt);
        while (ints.find()) {
            try {
                long a = Integer.parseInt(ints.group(1)), b = Integer.parseInt(ints.group(2));
                long c = Integer.parseInt(ints.group(3)), d = Integer.parseInt(ints.group(4));
                hits.add(new long[] {ints.start(), a << 32 | (b & 0xFFFFFFFFL), c << 32 | (d & 0xFFFFFFFFL)});
            } catch (NumberFormatException ignored) {
                // Bigger than an int, so not a UUID
            }
        }
        hits.sort((x, y) -> Long.compare(x[0], y[0]));
        Map<UUID, Found> found = new LinkedHashMap<>();
        for (long[] hit : hits) {
            UUID uuid = new UUID(hit[1], hit[2]);
            if (!found.containsKey(uuid)) found.put(uuid, new Found(keyBefore(snbt, (int) hit[0]), uuid));
        }
        return new ArrayList<>(found.values());
    }

    private static final String CUSTOM_DATA = "minecraft:custom_data=>";

    /**
     * Only the custom data out of an item's components. Other components have UUIDs that say nothing about the
     * item, such as the player on a head. Text that is not a list of components is returned as it is.
     */
    static String customData(String components) {
        int start = components.indexOf(CUSTOM_DATA);
        if (start < 0) return components.contains("=>") || components.startsWith("{!") ? "" : components;
        start += CUSTOM_DATA.length();
        int depth = 0;
        char quote = 0;
        for (int i = start; i < components.length(); i++) {
            char c = components.charAt(i);
            if (quote != 0) {
                if (c == '\\') i++;
                else if (c == quote) quote = 0;
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '{' || c == '[') {
                depth++;
            } else if ((c == '}' || c == ']') && --depth <= 0) {
                return components.substring(start, i + 1);
            }
        }
        return components.substring(start);   // shortened text
    }

    private static String keyBefore(String snbt, int valueStart) {
        Matcher key = KEY_BEFORE.matcher(snbt.substring(Math.max(0, valueStart - 200), valueStart));
        if (!key.find()) return null;
        String name = key.group(1);
        if (name.length() >= 2 && (name.charAt(0) == '"' || name.charAt(0) == '\'')) {
            name = name.substring(1, name.length() - 1);
        }
        return name;
    }

    /** Splits text into lines of at most width chars, at most maxLines lines (the last ends in "…" if cut). */
    static List<String> wrap(String text, int width, int maxLines) {
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < text.length() && lines.size() < maxLines; i += width) {
            lines.add(text.substring(i, Math.min(text.length(), i + width)));
        }
        if ((long) maxLines * width < text.length() && !lines.isEmpty()) {
            String last = lines.get(lines.size() - 1);
            lines.set(lines.size() - 1, last.substring(0, Math.max(0, last.length() - 1)) + "…");
        }
        return lines;
    }
}
