package org.ander507.packetspy.client;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/**
 * Adds an item's hidden custom data to its tooltip: any UUIDs in it (what anti-dupe plugins use to tell
 * copies apart: two items with the same UUID are a dupe), and with advanced tooltips (F3+H) the custom
 * data itself. Vanilla items have no custom data, so nothing is added to them.
 */
@Environment(EnvType.CLIENT)
final class ItemTooltip {
    private static final int MAX_UUIDS = 5;
    private static final int DATA_WIDTH = 48;
    private static final int DATA_LINES = 8;

    /**
     * ItemStack.get(component) can't be called directly: in 1.21.5 it moved to a new parent interface and
     * got a new name, so a jar built for 1.21 would crash on 1.21.5-1.21.8. Found by name instead: "get"
     * (26.x and development), method_58694 (1.21.5 and later), method_57824 (1.21 to 1.21.4). Never by
     * its shape: remove(component) has the same one.
     */
    private static final Method GET_COMPONENT = findGet();

    private static Method findGet() {
        for (String name : new String[] {"get", "method_58694", "method_57824"}) {
            try {
                Method method = ItemStack.class.getMethod(name, DataComponentType.class);
                if (method.getReturnType() == Object.class) {
                    PacketspyClient.LOGGER.info("PacketSpy item tooltips read item data with ItemStack.{}", name);
                    return method;
                }
            } catch (NoSuchMethodException ignored) {
                // Not this version's name
            }
        }
        PacketspyClient.LOGGER.warn("PacketSpy: can't read item data on this Minecraft version, item tooltips are off");
        return null;
    }

    /** The tooltip runs every frame while hovering: remember the last item's lines (render thread only). */
    private static CustomData lastData;
    private static boolean lastAdvanced;
    private static List<Component> lastLines = List.of();

    private ItemTooltip() {
    }

    static void register() {
        ItemTooltipCallback.EVENT.register((stack, context, flag, lines) -> {
            if (!PacketSpyConfig.itemTooltips || GET_COMPONENT == null) return;
            try {
                if (!(GET_COMPONENT.invoke(stack, DataComponents.CUSTOM_DATA) instanceof CustomData data) || data.isEmpty()) return;
                boolean advanced = flag.isAdvanced();
                if (data != lastData || advanced != lastAdvanced) {
                    lastLines = linesFor(data.copyTag().toString(), advanced);
                    lastData = data;
                    lastAdvanced = advanced;
                }
                lines.addAll(lastLines);
            } catch (Throwable t) {
                // A tooltip must never crash the game; skip it
            }
        });
    }

    private static List<Component> linesFor(String snbt, boolean advanced) {
        List<Component> out = new ArrayList<>();
        List<ItemDataScan.Found> uuids = ItemDataScan.uuids(snbt);
        for (int i = 0; i < Math.min(uuids.size(), MAX_UUIDS); i++) {
            ItemDataScan.Found found = uuids.get(i);
            Component line = Component.literal("UUID " + found.uuid()).withStyle(ChatFormatting.AQUA);
            if (found.key() != null) {
                line = Component.empty().append(line).append(Component.literal("  " + found.key()).withStyle(ChatFormatting.DARK_GRAY));
            }
            out.add(line);
        }
        if (uuids.size() > MAX_UUIDS) {
            out.add(Component.literal("+" + (uuids.size() - MAX_UUIDS) + " more UUIDs").withStyle(ChatFormatting.DARK_GRAY));
        }
        if (advanced) {
            out.add(Component.literal("Custom data (PacketSpy):").withStyle(ChatFormatting.DARK_GRAY));
            for (String part : ItemDataScan.wrap(snbt, DATA_WIDTH, DATA_LINES)) {
                out.add(Component.literal(part).withStyle(ChatFormatting.DARK_GRAY));
            }
        }
        return List.copyOf(out);
    }
}
