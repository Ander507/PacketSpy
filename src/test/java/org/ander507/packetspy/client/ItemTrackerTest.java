package org.ander507.packetspy.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemTrackerTest {
    static final String A = "0000000b-0000-0016-0000-002100000001", B = "0000000b-0000-0016-0000-002100000002";
    static final String AIR = "{\"item\":\"0 minecraft:air\"}";

    final Set<String> ignored = new HashSet<>();
    final Set<UUID> players = new HashSet<>();
    final List<String> messages = new ArrayList<>();
    ItemTracker tracker;
    long now = 100_000;

    @BeforeEach
    void setUp() {
        tracker = new ItemTracker(id -> null, ignored::contains, players::contains, messages::add);
    }

    static String item(String name, int count, String id) {
        return "{\"item\":\"" + count + " minecraft:" + name + "\",\"components\":\"{minecraft:custom_data=>{item_id:\\\"" + id + "\\\"}}\"}";
    }

    static String sword(String id) {
        return item("diamond_sword", 1, id);
    }

    void packet(String direction, String name, String data) {
        JsonObject json = new JsonObject();
        json.addProperty("direction", direction);
        json.addProperty("name", name);
        json.addProperty("time", now);
        json.add("data", JsonParser.parseString(data));
        tracker.record(new PacketHistory.Entry(0, now, direction, name, "", json));
    }

    void slot(int container, int slot, String item) {
        packet("IN", "container_set_slot", "{\"containerId\":" + container + ",\"stateId\":1,\"slot\":" + slot + ",\"itemStack\":" + item + "}");
    }

    void content(int container, int size, Map<Integer, String> items) {
        List<String> all = new ArrayList<>();
        for (int i = 0; i < size; i++) all.add(items.getOrDefault(i, AIR));
        packet("IN", "container_set_content", "{\"containerId\":" + container + ",\"stateId\":1,\"items\":" + all + ",\"carriedItem\":" + AIR + "}");
    }

    static String hashed(String name, int count, int hash) {
        return "{\"item\":\"Reference{ResourceKey[minecraft:item / minecraft:" + name + "]=minecraft:" + name + "}\",\"count\":" + count
                + ",\"components\":\"HashedPatchMap[addedComponents={minecraft:custom_data=" + hash + "}, removedComponents=[]]\"}";
    }

    void click(int container, int slot, String type, String changed, String carried) {
        packet("OUT", "container_click", "{\"containerId\":" + container + ",\"stateId\":1,\"slotNum\":" + slot
                + ",\"buttonNum\":0,\"containerInput\":\"" + type + "\",\"changedSlots\":" + changed + ",\"carriedItem\":" + carried + "}");
    }

    /** Time passes, so anything half finished is decided. */
    void later(long ms) {
        now += ms;
        tracker.settle(now);
    }

    JsonObject row(String id) {
        for (JsonElement e : tracker.state().getAsJsonArray("items")) {
            if (e.getAsJsonObject().get("id").getAsString().equals(id)) return e.getAsJsonObject();
        }
        return null;
    }

    String where(String id) {
        JsonObject row = row(id);
        assertNotNull(row, id);
        return row.get("here").getAsBoolean() ? row.get("where").getAsString() : "gone";
    }

    boolean warned(String id) {
        JsonObject row = row(id);
        return row != null && row.has("dupe");
    }

    String history(String id) {
        StringBuilder text = new StringBuilder();
        for (JsonElement e : tracker.history(id).getAsJsonArray("events")) text.append(e.getAsJsonObject().get("text").getAsString()).append('\n');
        return text.toString();
    }

    // --- Duplicates ---

    @Test void twoSlotsOfOneContainerInSeparatePackets() {
        slot(0, 36, sword(A));
        slot(0, 37, sword(A));
        later(600);
        assertTrue(warned(A));
        assertEquals("hotbar 1 (slot 36) and hotbar 2 (slot 37)", row(A).getAsJsonObject("dupe").get("where").getAsString());
        assertEquals(1, messages.size());
        assertEquals(1, tracker.itemUuids().get("possible_dupes").getAsInt());
    }

    @Test void twoSlotsInOnePacketWarnsAtOnce() {
        content(1, 63, Map.of(3, sword(A), 5, sword(A)));
        assertTrue(warned(A));
    }

    @Test void inventoryAndOpenChestAreNeverCompared() {
        slot(0, 36, sword(A));
        content(1, 63, Map.of(54, sword(A)));   // the same slot, now seen as part of the chest window
        later(600);
        assertFalse(warned(A));
        assertEquals("hotbar 1 (slot 54)", where(A));
    }

    @Test void theServerMovingAnItemIsNotADuplicate() {
        slot(0, 36, sword(A));
        later(5000);
        slot(0, 20, sword(A));   // the new slot is sent first
        slot(0, 36, AIR);
        later(600);
        assertFalse(warned(A));
        assertEquals("inventory slot 20", where(A));
    }

    @Test void movingAnItemYourselfIsNotADuplicate() {
        slot(0, 36, sword(A));
        click(0, 36, "PICKUP", "{\"36\":\"<empty>\"}", hashed("diamond_sword", 1, 7));
        assertEquals("on the cursor", where(A));
        click(0, 20, "PICKUP", "{\"20\":" + hashed("diamond_sword", 1, 7) + "}", "\"<empty>\"");
        assertEquals("inventory slot 20", where(A));
        now += 3000;
        slot(0, 20, sword(A));
        later(600);
        assertFalse(warned(A));
    }

    @Test void swappingTwoSwordsNeverMixesThemUpIntoADuplicate() {
        slot(0, 36, sword(A));
        slot(0, 20, sword(B));
        click(0, 36, "PICKUP", "{\"36\":\"<empty>\"}", hashed("diamond_sword", 1, 7));
        click(0, 20, "PICKUP", "{\"20\":" + hashed("diamond_sword", 1, 7) + "}", hashed("diamond_sword", 1, 8));
        click(0, 36, "PICKUP", "{\"36\":" + hashed("diamond_sword", 1, 8) + "}", "\"<empty>\"");
        now += 3000;
        slot(0, 20, sword(A));
        slot(0, 36, sword(B));
        later(600);
        assertFalse(warned(A));
        assertFalse(warned(B));
        assertEquals("inventory slot 20", where(A));
        assertEquals("hotbar 1 (slot 36)", where(B));
    }

    @Test void anUnknownItemInTheSwapIsNotTakenForACopy() {
        slot(0, 36, sword(A));
        // Slot 20 holds a sword we were never told about
        click(0, 20, "SWAP", "{\"20\":" + hashed("diamond_sword", 1, 7) + ",\"36\":" + hashed("diamond_sword", 1, 9) + "}", "\"<empty>\"");
        slot(0, 20, sword(A));
        later(600);
        assertFalse(warned(A));
    }

    @Test void oldVersionsSendTheWholeItemInAClick() {   // 1.21 to 1.21.4, Yarn names
        packet("IN", "container_set_slot", "{\"syncId\":0,\"revision\":1,\"slot\":36,\"stack\":" + sword(A) + "}");
        packet("OUT", "container_click", "{\"syncId\":0,\"revision\":1,\"slot\":36,\"button\":0,\"actionType\":\"PICKUP\",\"stack\":"
                + sword(A) + ",\"modifiedStacks\":{\"36\":" + AIR + "}}");
        assertEquals("on the cursor", where(A));
        packet("OUT", "container_click", "{\"syncId\":0,\"revision\":1,\"slot\":20,\"button\":0,\"actionType\":\"PICKUP\",\"stack\":"
                + AIR + ",\"modifiedStacks\":{\"20\":" + sword(A) + "}}");
        assertEquals("inventory slot 20", where(A));
        later(600);
        assertFalse(warned(A));
    }

    @Test void splittingAStackIsNotADuplicateButASecondStackIs() {
        slot(0, 36, item("apple", 5, A));
        slot(0, 36, item("apple", 2, A));
        slot(0, 20, item("apple", 3, A));
        later(600);
        assertFalse(warned(A));
        slot(0, 21, item("apple", 5, A));
        later(600);
        assertTrue(warned(A));
    }

    @Test void droppingAnItemForgetsItsSlot() {
        packet("OUT", "set_carried_item", "{\"slot\":2}");
        slot(0, 38, sword(A));
        packet("OUT", "player_action", "{\"action\":\"DROP_ITEM\",\"sequence\":0}");
        assertEquals("gone", where(A));
        assertTrue(history(A).contains("you dropped it"), history(A));
        slot(0, 40, sword(A));   // picked up again
        later(600);
        assertFalse(warned(A));
    }

    @Test void droppingWithoutKnowingTheHeldSlotStillNeverWarns() {
        slot(0, 38, sword(A));
        packet("OUT", "player_action", "{\"action\":\"DROP_ALL_ITEMS\",\"sequence\":0}");
        slot(0, 40, sword(A));
        later(600);
        assertFalse(warned(A));
    }

    @Test void itemsPutInAChestAndTakenOutLater() {
        slot(0, 36, sword(A));
        packet("IN", "open_screen", "{\"containerId\":1,\"title\":\"translation{key='container.chest', args=[]}\"}");
        content(1, 63, Map.of(54, sword(A)));
        click(1, 54, "QUICK_MOVE", "{\"54\":\"<empty>\",\"0\":" + hashed("diamond_sword", 1, 7) + "}", "\"<empty>\"");
        assertEquals("Chest, slot 0", where(A));
        packet("OUT", "container_close", "{\"containerId\":1}");
        assertEquals("gone", where(A));
        assertEquals("Chest, slot 0", row(A).get("where").getAsString());
        content(2, 63, Map.of(0, sword(A)));
        click(2, 0, "QUICK_MOVE", "{\"0\":\"<empty>\",\"62\":" + hashed("diamond_sword", 1, 7) + "}", "\"<empty>\"");
        packet("OUT", "container_close", "{\"containerId\":2}");
        assertEquals("hotbar 9 (slot 44)", where(A));   // chest window slot 62 is inventory slot 44
        slot(0, 44, sword(A));
        later(600);
        assertFalse(warned(A));
    }

    @Test void ignoredKeysPlayersAndHeadsNeverWarn() {
        ignored.add("item_id");
        content(0, 46, Map.of(36, sword(A), 37, sword(A)));
        assertFalse(warned(A));
        assertTrue(messages.isEmpty());
        ignored.clear();
        players.add(UUID.fromString(B));
        content(0, 46, Map.of(36, sword(B), 37, sword(B)));
        assertFalse(warned(B));
        String head = "{\"item\":\"1 minecraft:player_head\",\"components\":\"{minecraft:profile=>ProfileComponent[id=Optional[" + A + "]]}\"}";
        tracker = new ItemTracker(id -> null, ignored::contains, players::contains, messages::add);
        content(0, 46, Map.of(36, head, 37, head));
        assertEquals(0, tracker.state().getAsJsonArray("items").size());
    }

    @Test void aWarningIsRepeatedInGameAtMostOnceAMinute() {
        for (int i = 0; i < 5; i++) {
            content(0, 46, Map.of(36, sword(A), 37, sword(A)));
            now += 10_000;
        }
        assertEquals(1, messages.size());
        now += 20_000;
        content(0, 46, Map.of(36, sword(A), 37, sword(A)));
        assertEquals(2, messages.size());
    }

    // --- Forgetting ---

    @Test void resetLoginAndRespawnForgetSlots() {
        for (String how : List.of("reset", "login", "respawn")) {
            setUp();
            slot(0, 36, sword(A));
            if (how.equals("reset")) tracker.reset();
            else packet("IN", how, "{}");
            assertEquals("gone", where(A), how);
            slot(0, 37, sword(A));
            later(600);
            assertFalse(warned(A), how);
        }
    }

    // --- Server corrected ---

    @Test void aSlotSentBackWithinASecondOfAClickIsCorrected() {
        for (long[] c : new long[][]{{1000, 1}, {1001, 0}}) {
            setUp();
            slot(0, 36, sword(A));
            now += 5000;
            tracker.startTest(now);
            click(0, 36, "PICKUP", "{\"36\":\"<empty>\"}", hashed("diamond_sword", 1, 7));
            now += c[0];
            slot(0, 36, sword(A));
            assertEquals(c[1], tracker.stopTest(now).getAsJsonArray("corrected").size(), c[0] + " ms");
            assertEquals(c[1] == 1, history(A).contains("server corrected"), history(A));
        }
    }

    @Test void aSlotYouDidNotClickIsNotCorrected() {
        tracker.startTest(now);
        slot(0, 36, sword(A));
        click(0, 36, "PICKUP", "{\"36\":\"<empty>\"}", hashed("diamond_sword", 1, 7));
        slot(0, 40, sword(B));
        assertEquals(0, tracker.stopTest(now).getAsJsonArray("corrected").size());
    }

    // --- Odd input ---

    @Test void otherPacketsAndBrokenDataAreHarmless() {
        packet("IN", "set_equipment", "{\"entity\":5,\"slots\":[[\"MAINHAND\"," + sword(A) + "]]}");
        assertEquals("gone", where(A));
        assertEquals("held or worn by someone nearby", row(A).get("where").getAsString());
        for (String name : List.of("container_set_content", "container_set_slot", "container_click", "container_close", "open_screen",
                "set_player_inventory", "set_cursor_item", "player_action", "set_carried_item", "login", "system_chat")) {
            for (String data : List.of("null", "\"Error serializing: x\"", "{}", "[]", "{\"containerId\":\"x\",\"slot\":{},\"items\":3,\"changedSlots\":[1]}")) {
                packet("IN", name, data);
                packet("OUT", name, data);
            }
        }
        assertEquals(0, tracker.history("not a uuid").getAsJsonArray("events").size());
    }

    // --- Recorded in the real game ---

    @ParameterizedTest
    @ValueSource(strings = {"26.4.1", "1.21.8"})
    void recordedSession(String version) throws Exception {
        List<String> warnedAt = new ArrayList<>();
        List<String> places = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                getClass().getResourceAsStream("/items-" + version + ".jsonl"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                JsonObject json = JsonParser.parseString(line).getAsJsonObject();
                if (json.has("mark")) {
                    tracker.settle(now + 700);
                    if (warned(A) || warned(B)) warnedAt.add(json.get("mark").getAsString());
                    if (row(A) != null) places.add(where(A));
                    continue;
                }
                now = json.get("time").getAsLong();
                tracker.record(new PacketHistory.Entry(0, now, json.get("direction").getAsString(), json.get("name").getAsString(), "", json));
            }
        }
        assertEquals("REAL second A in 41 (must warn if first is known)", warnedAt.get(0));
        assertTrue(warned(A));
        assertFalse(warned(B));
        assertFalse(warned("0000000a-0000-000b-0000-000c0000000d"), "split apples");
        assertEquals(List.of("hotbar 1 (slot 36)", "hotbar 1 (slot 36)", "hotbar 1 (slot 36)", "on the cursor", "inventory slot 20",
                "inventory slot 20", "hotbar 3 (slot 38)", "hotbar 3 (slot 38)", "hotbar 3 (slot 38)", "inventory slot 9",
                "inventory slot 9 (slot 27)", "Chest, slot 0", "hotbar 9 (slot 62)", "hotbar 9 (slot 44)"), places.subList(0, 14));
    }

    @Test void inventoryDifference() {
        assertEquals(Map.of("sword", 1, "apple", -3), InventorySnapshot.difference(
                Map.of("apple", 5, "stick", 2), Map.of("apple", 2, "stick", 2, "sword", 1)));
    }
}
