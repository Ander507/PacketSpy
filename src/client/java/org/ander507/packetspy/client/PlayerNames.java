package org.ander507.packetspy.client;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tells which players a packet is about, for the page's player filter.
 * Players are learned from the game itself (update, about once a second, so players who were around before the
 * page was opened are known) and from the packets, in the order they arrive.
 * Fields are read by their readable name, Yarn's on 1.21.x and Mojang's on 26.x. No Minecraft classes are used here.
 */
@Environment(EnvType.CLIENT)
final class PlayerNames {
    /** me: about the player running PacketSpy, or sent by them. players: everyone else the packet is about. */
    record Match(boolean me, Set<String> players) {
        static final Match NONE = new Match(false, Set.of());
        static final Match ME = new Match(true, Set.of());
    }

    /** Fields that hold the entity id(s) a packet is about. Only packets listed here are looked at. */
    private static final Map<String, List<String>> ENTITY_FIELDS = new HashMap<>();
    /** Packets the server only sends about the player who receives them. */
    private static final Set<String> ALWAYS_ME = Set.of("set_health", "set_experience", "player_position", "player_rotation",
            "player_abilities", "player_combat_enter", "player_combat_end", "container_set_content", "container_set_slot",
            "container_set_data", "container_close", "open_screen", "mount_screen_open", "horse_screen_open", "merchant_offers",
            "open_book", "set_player_inventory", "set_cursor_item", "set_held_slot", "set_carried_item", "cooldown", "award_stats",
            "login", "respawn", "player_look_at", "update_advancements", "recipe_book_add", "recipe_book_remove",
            "recipe_book_settings");

    static {
        for (String name : List.of("animate", "swing_animation", "hurt_animation", "entity_event", "rotate_head",
                "move_entity_pos", "move_entity_pos_rot", "move_entity_rot", "teleport_entity", "entity_position_sync",
                "set_entity_data", "set_entity_motion", "add_entity_motion", "update_attributes", "update_mob_effect",
                "remove_mob_effect", "block_destruction", "sound_entity")) {
            ENTITY_FIELDS.put(name, List.of("id", "entityId"));
        }
        ENTITY_FIELDS.put("set_equipment", List.of("entity", "entityId"));
        ENTITY_FIELDS.put("set_camera", List.of("cameraId", "entityId"));
        ENTITY_FIELDS.put("remove_entities", List.of("entityIds"));
        ENTITY_FIELDS.put("set_passengers", List.of("vehicle", "entityId", "passengers", "passengerIds"));
        ENTITY_FIELDS.put("set_entity_link", List.of("sourceId", "destId", "attachedEntityId", "holdingEntityId"));
        ENTITY_FIELDS.put("take_item_entity", List.of("playerId", "collectorEntityId"));   // not the item's own id
        ENTITY_FIELDS.put("damage_event", List.of("entityId", "sourceCauseId"));
        ENTITY_FIELDS.put("player_combat_kill", List.of("playerId"));
    }

    /** Real player names (a dot in front: Bedrock players). Leaves out the made-up entries servers use for NPCs and tab lists. */
    private static final Pattern PLAYER_NAME = Pattern.compile("\\.?\\w{2,20}");
    private static final Pattern WORD = Pattern.compile("\\.?\\w{3,20}");
    private static final int MAX_KNOWN = 20_000;

    private final Map<Integer, UUID> entities = new HashMap<>();
    private final Map<UUID, String> names = new HashMap<>();
    private Object connection;
    private UUID ownUuid;
    private int ownId = -1;

    /**
     * What the game knows right now. Adds to what is known instead of replacing it: packets still waiting to be
     * formatted can be about a player who just left. Called on the client thread.
     */
    synchronized void update(Object connection, int ownId, UUID ownUuid, Map<Integer, UUID> players, Map<UUID, String> online) {
        if (connection != this.connection || names.size() > MAX_KNOWN || entities.size() > MAX_KNOWN) {
            forget();
            this.connection = connection;
        }
        this.ownId = ownId;
        this.ownUuid = ownUuid;
        entities.putAll(players);
        online.forEach(this::learn);
    }

    /** True for a player seen on this server, or yourself. */
    synchronized boolean isPlayer(UUID uuid) {
        return uuid.equals(ownUuid) || names.containsKey(uuid);
    }

    /** Who the packet is about. name is the packet's id, such as move_entity_pos. Never throws. */
    synchronized Match match(String direction, String name, Object packet) {
        if (direction.equals("OUT")) return Match.ME;
        try {
            Set<UUID> found = new LinkedHashSet<>();
            boolean me = ALWAYS_ME.contains(name);
            switch (name) {
                case "login" -> {
                    // A new server or world (also behind a proxy, on the same connection): ids start over
                    forget();
                    for (int id : ids(packet, List.of("playerId", "playerEntityId"))) ownId = id;
                }
                case "add_entity" -> {
                    if (value(packet, "uuid") instanceof UUID uuid && names.containsKey(uuid)) {
                        for (int id : ids(packet, List.of("id", "entityId"))) entities.put(id, uuid);
                        found.add(uuid);
                    }
                }
                case "player_info_update" -> {
                    if (value(packet, "entries") instanceof Collection<?> entries) {
                        for (Object entry : entries) {
                            if (!(value(entry, "profileId") instanceof UUID uuid)) continue;
                            if (value(value(entry, "profile"), "name") instanceof String playerName) learn(uuid, playerName);
                            found.add(uuid);
                        }
                    }
                }
                case "player_info_remove" -> {
                    if (value(packet, "profileIds") instanceof Collection<?> ids) {
                        for (Object id : ids) if (id instanceof UUID uuid) found.add(uuid);
                    }
                }
                case "player_chat" -> {
                    if (value(packet, "sender") instanceof UUID uuid) found.add(uuid);
                }
                case "system_chat", "disguised_chat" -> mentioned(packet, found);
                default -> {
                    List<String> fields = ENTITY_FIELDS.get(name);
                    if (fields == null) break;
                    List<Integer> ids = ids(packet, fields);
                    for (int id : ids) {
                        if (id == ownId) me = true;
                        else if (entities.get(id) instanceof UUID uuid) found.add(uuid);
                    }
                    if (name.equals("remove_entities")) ids.forEach(entities::remove);
                }
            }
            if (found.isEmpty()) return me ? Match.ME : Match.NONE;
            if (ownUuid != null && found.remove(ownUuid)) me = true;
            Set<String> players = new LinkedHashSet<>();
            for (UUID uuid : found) {
                String playerName = names.get(uuid);
                if (playerName != null) players.add(playerName);
            }
            return new Match(me, players);
        } catch (Throwable t) {
            return Match.NONE;
        }
    }

    /** Plugin servers send most chat as plain text, so the only trace of the player is their name in it. */
    private void mentioned(Object packet, Set<UUID> found) {
        Object content = value(packet, "content");
        if (content == null) content = value(packet, "message");
        if (content == null) return;
        Map<String, UUID> byName = new HashMap<>();
        names.forEach((uuid, playerName) -> byName.put(playerName, uuid));
        Matcher words = WORD.matcher(content.toString());
        while (words.find()) {
            UUID uuid = byName.get(words.group());
            if (uuid != null) found.add(uuid);
        }
    }

    /** Adds a GameProfile's id and name. Its getters were renamed between versions, its fields were not. */
    static void addProfile(Map<UUID, String> online, Object profile) {
        if (value(profile, "id") instanceof UUID uuid && value(profile, "name") instanceof String name) online.put(uuid, name);
    }

    private void learn(UUID uuid, String name) {
        if (name != null && PLAYER_NAME.matcher(name).matches()) names.put(uuid, name);
    }

    private void forget() {
        entities.clear();
        names.clear();
        ownId = -1;
    }

    // --- Reading fields ---

    private static final ClassValue<Map<String, Field>> FIELDS = new ClassValue<>() {
        @Override
        protected Map<String, Field> computeValue(Class<?> type) {
            Map<String, Field> fields = new HashMap<>();
            for (Class<?> c = type; c != null && c != Object.class && c != Record.class; c = c.getSuperclass()) {
                for (Field field : c.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers())) continue;
                    try {
                        field.setAccessible(true);
                        fields.putIfAbsent(NameTable.remap(field.getName()), field);
                    } catch (RuntimeException ignored) {
                        // not accessible: treated as missing
                    }
                }
            }
            return fields;
        }
    };

    private static Object value(Object owner, String name) {
        if (owner == null) return null;
        Field field = FIELDS.get(owner.getClass()).get(name);
        try {
            return field == null ? null : field.get(owner);
        } catch (IllegalAccessException e) {
            return null;
        }
    }

    /** Every id in the given fields: single numbers, int arrays and lists. */
    private static List<Integer> ids(Object packet, List<String> fields) {
        List<Integer> ids = new ArrayList<>();
        for (String name : fields) {
            Object value = value(packet, name);
            if (value instanceof Integer id) {
                ids.add(id);
            } else if (value instanceof int[] array) {
                for (int id : array) ids.add(id);
            } else if (value instanceof Collection<?> list) {
                for (Object id : list) if (id instanceof Integer i) ids.add(i);
            }
        }
        return ids;
    }
}
