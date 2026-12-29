package org.ander507.packetspy.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The items the game believes you have at one moment, for test recordings: inventory, armor, offhand, cursor and
 * the open container. Taken on the client thread.
 */
@Environment(EnvType.CLIENT)
record InventorySnapshot(Map<Key, Integer> own, Map<Key, Integer> container, int containerId) {

    /** Items that are the same apart from the amount: same type and same data. */
    record Key(ItemStack stack) {
        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && ItemStack.isSameItemSameComponents(stack, key.stack);
        }

        @Override
        public int hashCode() {
            return stack.getItem().hashCode();
        }
    }

    /** Null when not in a world. */
    static InventorySnapshot take(Minecraft client) {
        if (client.player == null) return null;
        Map<Key, Integer> own = new LinkedHashMap<>(), open = new LinkedHashMap<>();
        Inventory inventory = client.player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) add(own, inventory.getItem(i));
        AbstractContainerMenu menu = client.player.containerMenu;
        add(own, menu.getCarried());
        // Id 0 is the inventory itself, or the creative screen, whose slots list every item in the game
        if (menu.containerId != 0) {
            for (Slot slot : menu.slots) {
                // A crafting result is only a preview until it is taken
                if (slot.container != inventory && !(slot.container instanceof ResultContainer)) add(open, slot.getItem());
            }
        }
        return new InventorySnapshot(own, open, menu.containerId);
    }

    private static void add(Map<Key, Integer> items, ItemStack stack) {
        if (!stack.isEmpty()) items.merge(new Key(stack.copy()), stack.getCount(), Integer::sum);
    }

    /** What changed: how many more (or, below zero, fewer) there are of everything that is not the same. */
    static <K> Map<K, Integer> difference(Map<K, Integer> before, Map<K, Integer> after) {
        Map<K, Integer> out = new LinkedHashMap<>(after);
        before.forEach((key, count) -> out.merge(key, -count, Integer::sum));
        out.values().removeIf(count -> count == 0);
        return out;
    }

    /** Adds "gained", "lost" and "changed" (same type, other data, like damage) from this moment to the later one. */
    void compare(InventorySnapshot later, JsonObject out) {
        Map<Key, Integer> before = new LinkedHashMap<>(own), after = new LinkedHashMap<>(later.own);
        // Another container, or none: its items would all look gained or lost
        boolean sameContainer = containerId == later.containerId;
        if (sameContainer) {
            container.forEach((key, count) -> before.merge(key, count, Integer::sum));
            later.container.forEach((key, count) -> after.merge(key, count, Integer::sum));
        } else {
            out.addProperty("onlyInventory", true);
        }
        Map<Key, Integer> difference = difference(before, after);
        Map<Object, int[]> perType = new HashMap<>();   // {gained, lost}
        difference.forEach((key, count) -> perType.computeIfAbsent(key.stack().getItem(), i -> new int[2])[count > 0 ? 0 : 1] += Math.abs(count));
        JsonArray gained = new JsonArray(), lost = new JsonArray(), changed = new JsonArray();
        perType.forEach((type, counts) -> {
            int both = Math.min(counts[0], counts[1]);
            if (both > 0) changed.add(row(type, both, null));
            // How many of each side are left after pairing them up
            int[] rest = {counts[0] - both, counts[1] - both};
            difference.forEach((key, count) -> {
                if (key.stack().getItem() != type) return;
                int side = count > 0 ? 0 : 1;
                int shown = Math.min(rest[side], Math.abs(count));
                rest[side] -= shown;
                if (shown > 0) (side == 0 ? gained : lost).add(row(type, shown, key.stack()));
            });
        });
        out.add("gained", gained);
        out.add("lost", lost);
        out.add("changed", changed);
    }

    private static JsonObject row(Object type, int count, ItemStack stack) {
        JsonObject row = new JsonObject();
        row.addProperty("name", ItemTracker.pretty(type.toString()));
        row.addProperty("count", count);
        if (stack != null) {
            List<ItemDataScan.Found> ids = ItemDataScan.uuids(ItemDataScan.customData(String.valueOf(stack.getComponentsPatch())));
            if (!ids.isEmpty()) row.addProperty("id", ids.get(0).uuid().toString());
        }
        return row;
    }
}
