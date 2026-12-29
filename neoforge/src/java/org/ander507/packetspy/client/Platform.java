package org.ander507.packetspy.client;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.GameShuttingDownEvent;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

/** Everything PacketSpy needs from the mod loader. Fabric has its own class with the same methods. */
final class Platform {
    private Platform() {
    }

    interface TooltipLines {
        void add(ItemStack stack, TooltipFlag flag, List<Component> lines);
    }

    static Path configDir() {
        return FMLPaths.CONFIGDIR.get();
    }

    /** The version of a mod, or of the game itself for "minecraft". */
    static String versionOf(String modId) {
        return ModList.get().getModContainerById(modId)
                .map(mod -> mod.getModInfo().getVersion().toString()).orElse("unknown");
    }

    static void onEndTick(Consumer<Minecraft> action) {
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> action.accept(Minecraft.getInstance()));
    }

    static void onStopping(Runnable action) {
        NeoForge.EVENT_BUS.addListener((GameShuttingDownEvent event) -> action.run());
    }

    static void onItemTooltip(TooltipLines action) {
        NeoForge.EVENT_BUS.addListener((ItemTooltipEvent event) -> action.add(event.getItemStack(), event.getFlags(), event.getToolTip()));
    }
}
