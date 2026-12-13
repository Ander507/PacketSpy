package org.ander507.packetspy.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.network.protocol.Packet;
import net.minecraft.world.item.ItemStack;

/**
 * Turns any packet into JSON by reading its fields with reflection. Works the same on every Minecraft
 * version, so there is no per-packet code that can break when Mojang changes a packet.
 * Output is capped (depth, list length, string length, total size) so huge packets such as
 * registries or tags can't flood the web UI. Deep inspection raises the caps so bundles, entity
 * metadata and other nested data show in full, at the cost of much bigger messages.
 * The full text of every shortened string, and every byte array, is kept in a {@link FullTextStore},
 * and its place in the JSON is listed in {@link Result#cuts()}, so the page can fetch it on request.
 */
@Environment(EnvType.CLIENT)
final class PacketSerializer {
    private static final Limits NORMAL = new Limits(3, 32, 2000, 2000);
    private static final Limits DEEP = new Limits(8, 256, 8000, 20000);

    private record Limits(int depth, int items, int string, int nodes) {
    }

    private static final ClassValue<Field[]> FIELDS = new ClassValue<>() {
        @Override
        protected Field[] computeValue(Class<?> type) {
            List<Field> fields = new ArrayList<>();
            for (Class<?> c = type; c != null && c != Object.class && c != Record.class; c = c.getSuperclass()) {
                for (Field field : c.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers())) continue;
                    try {
                        field.setAccessible(true);
                        fields.add(field);
                    } catch (RuntimeException ignored) {
                        // Not accessible (e.g. JDK internals), skip it
                    }
                }
            }
            return fields.toArray(Field[]::new);
        }
    };

    private static final ClassValue<Boolean> HAS_TO_STRING = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                return type.getMethod("toString").getDeclaringClass() != Object.class;
            } catch (NoSuchMethodException e) {
                return false;
            }
        }
    };

    /**
     * The packet as JSON, plus one entry per shortened string: {@code {"id": 12, "length": 571667,
     * "path": ["dialog", "body", 0, "contents"]}}. The path is the keys and list indexes from the root of
     * {@code data} to the shortened string; id is 0 when the text was too big to keep. Byte arrays are
     * listed the same way with {@code "kind": "bytes"} (length in bytes); in data they stay "byte[N]".
     */
    record Result(JsonObject data, JsonArray cuts) {
    }

    private final Limits limits;
    private final FullTextStore store;
    private final FullTextStore byteStore;
    private final Deque<JsonElement> path = new ArrayDeque<>();
    private final JsonArray cuts = new JsonArray();
    private int nodes;

    private PacketSerializer(Limits limits, FullTextStore store, FullTextStore byteStore) {
        this.limits = limits;
        this.store = store;
        this.byteStore = byteStore;
    }

    /** Either store may be null: shortened text or byte arrays are then not kept. */
    static Result serialize(Object packet, FullTextStore store, FullTextStore byteStore) {
        PacketSerializer serializer = new PacketSerializer(PacketSpyConfig.deepInspection ? DEEP : NORMAL, store, byteStore);
        JsonObject data = serializer.object(packet, 0);
        return new Result(data, serializer.cuts);
    }

    private JsonObject object(Object obj, int depth) {
        JsonObject json = new JsonObject();
        for (Field field : FIELDS.get(obj.getClass())) {
            String key = NameTable.remap(field.getName());
            if (json.has(key)) {
                key = key + " (" + NameTable.simpleClassName(field.getDeclaringClass()) + ")";
            }
            path.addLast(new JsonPrimitive(key));
            try {
                json.add(key, value(field.get(obj), depth + 1));
            } catch (Throwable t) {
                json.addProperty(key, "<error: " + t.getClass().getSimpleName() + ">");
            } finally {
                path.removeLast();
            }
        }
        return json;
    }

    private JsonElement value(Object value, int depth) {
        if (++nodes > limits.nodes()) return new JsonPrimitive("<truncated>");
        if (value == null) return JsonNull.INSTANCE;
        if (value instanceof String s) return new JsonPrimitive(cut(s));
        if (value instanceof Integer i && i == -999) return new JsonPrimitive("-999 (Outside Inventory)");
        if (value instanceof Number n) return new JsonPrimitive(n);
        if (value instanceof Boolean b) return new JsonPrimitive(b);
        if (value instanceof Character c) return new JsonPrimitive(c);
        if (value instanceof Enum<?> e) return new JsonPrimitive(e.name());
        if (value instanceof Optional<?> o) return o.isPresent() ? value(o.get(), depth) : JsonNull.INSTANCE;

        Class<?> type = value.getClass();
        // Packets inside a bundle often have a toString() that is only an identity hash, so read their fields
        if (value instanceof Packet<?> && depth < limits.depth()) return object(value, depth);
        if (value instanceof ItemStack stack) return itemStack(stack);
        // Equipment packets hold (slot, item) pairs; Pair's toString() would hide the item's components
        // (DataFixerUpper is a library, not obfuscated; read by name so the jar doesn't link to it)
        if (PAIR.equals(type.getName()) && depth < limits.depth()) {
            JsonArray json = new JsonArray();
            String[] getters = {"getFirst", "getSecond"};
            for (int i = 0; i < 2; i++) {
                path.addLast(new JsonPrimitive(i));
                try {
                    json.add(value(type.getMethod(getters[i]).invoke(value), depth + 1));
                } catch (ReflectiveOperationException | RuntimeException e) {
                    json.add("<error: " + e.getClass().getSimpleName() + ">");
                } finally {
                    path.removeLast();
                }
            }
            return json;
        }
        if (type.isArray()) return array(value, depth);
        if (value instanceof Map<?, ?> map) return map(map, depth);
        if (value instanceof Collection<?> c) return items(c.iterator(), c.size(), depth);
        if (value instanceof Iterable<?> it && !HAS_TO_STRING.get(type)) return items(it.iterator(), -1, depth);

        if (type.isHidden() || type.isSynthetic()) {
            return new JsonPrimitive("<lambda>"); // e.g. codecs/serializers, nothing useful to show
        }
        boolean opaque = type.isAnonymousClass() || type.getName().startsWith("java.");
        if (depth < limits.depth() && !opaque && (type.isRecord() || !HAS_TO_STRING.get(type))) {
            return object(value, depth);
        }
        return new JsonPrimitive(text(value, true));
    }

    /**
     * An item's toString() is only "1 minecraft:diamond_sword": its components (custom name, enchantments,
     * custom data such as anti-dupe UUIDs) are lost. Shown as {"item": ..., "components": ...} instead;
     * components are only the changes from the item's defaults, so plain items have none.
     */
    private JsonElement itemStack(ItemStack stack) {
        JsonObject json = new JsonObject();
        path.addLast(new JsonPrimitive("item"));
        json.addProperty("item", text(stack, true));
        path.removeLast();
        String components;
        try {
            components = String.valueOf(stack.getComponentsPatch());
        } catch (Throwable t) {
            components = "<error: " + t.getClass().getSimpleName() + ">";
        }
        if (!components.isEmpty() && !components.equals("{}")) {
            path.addLast(new JsonPrimitive("components"));
            json.addProperty("components", cut(NameTable.remap(components)));
            path.removeLast();
        }
        return json;
    }

    private JsonElement array(Object array, int depth) {
        int length = Array.getLength(array);
        Class<?> component = array.getClass().getComponentType();
        if (component == byte.class) {
            byte[] bytes = (byte[]) array;
            if (bytes.length > 0) {
                JsonObject entry = new JsonObject();
                entry.addProperty("kind", "bytes");
                entry.addProperty("id", byteStore == null ? 0 : byteStore.put(bytes));
                entry.addProperty("length", bytes.length);
                JsonArray where = new JsonArray();
                path.forEach(where::add);
                entry.add("path", where);
                cuts.add(entry);
            }
            return new JsonPrimitive("byte[" + bytes.length + "]");
        }
        if (depth >= limits.depth() || (component.isPrimitive() && length > limits.items())) {
            return new JsonPrimitive(component.getSimpleName() + "[" + length + "]");
        }
        JsonArray json = new JsonArray();
        for (int i = 0; i < Math.min(length, limits.items()); i++) {
            path.addLast(new JsonPrimitive(i));
            json.add(value(Array.get(array, i), depth + 1));
            path.removeLast();
        }
        if (length > limits.items()) json.add("... (" + (length - limits.items()) + " more)");
        return json;
    }

    private static final int MAX_ITEM_SLOTS = 128;
    private static final String PAIR = "com.mojang.datafixers.util.Pair";

    private JsonElement items(Iterator<?> it, int size, int depth) {
        if (depth >= limits.depth()) {
            return new JsonPrimitive("<" + (size >= 0 ? size + " items" : "items") + ">");
        }
        JsonArray json = new JsonArray();
        int count = 0;
        int max = limits.items();
        while (count < max && it.hasNext()) {
            Object next = it.next();
            // Inventories are lists of items (46 slots, 90 with a double chest): show them whole
            if (count == 0 && next instanceof ItemStack) max = Math.max(max, MAX_ITEM_SLOTS);
            path.addLast(new JsonPrimitive(count));
            json.add(value(next, depth + 1));
            path.removeLast();
            count++;
        }
        if (size > count) {
            json.add("... (" + (size - count) + " more)");
        } else if (size < 0 && it.hasNext()) {
            json.add("... (more)");
        }
        return json;
    }

    private JsonElement map(Map<?, ?> map, int depth) {
        if (depth >= limits.depth()) {
            return new JsonPrimitive("<" + map.size() + " entries>");
        }
        JsonObject json = new JsonObject();
        int count = 0;
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (count++ >= limits.items()) {
                json.addProperty("...", (map.size() - limits.items()) + " more");
                break;
            }
            String key = text(entry.getKey(), false);
            path.addLast(new JsonPrimitive(key));
            json.add(key, value(entry.getValue(), depth + 1));
            path.removeLast();
        }
        return json;
    }

    /** keep: remember the full text if it gets shortened (not for map keys, those can't be fetched). */
    private String text(Object value, boolean keep) {
        String s;
        try {
            s = String.valueOf(value);
        } catch (Throwable t) {
            return "<error calling toString(): " + t.getClass().getSimpleName() + ">";
        }
        if (s.length() <= limits.string()) return NameTable.remap(s);
        if (!keep) return NameTable.remap(shorten(s));
        // Remap the whole text first, so the full text and the preview read the same
        return cut(NameTable.remap(s));
    }

    private String cut(String s) {
        if (s.length() <= limits.string()) return s;
        JsonObject entry = new JsonObject();
        entry.addProperty("id", store == null ? 0 : store.put(s));
        entry.addProperty("length", s.length());
        JsonArray where = new JsonArray();
        path.forEach(where::add);
        entry.add("path", where);
        cuts.add(entry);
        return shorten(s);
    }

    private String shorten(String s) {
        return s.substring(0, limits.string()) + "... (" + s.length() + " chars)";
    }
}
