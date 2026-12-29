package org.ander507.packetspy.client;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

/** Everything PacketSpy needs from the mod loader. NeoForge has its own class with the same methods. */
final class Platform {
    private Platform() {
    }

    interface TooltipLines {
        void add(ItemStack stack, TooltipFlag flag, List<Component> lines);
    }

    static Path configDir() {
        return FabricLoader.getInstance().getConfigDir();
    }

    /** The version of a mod, or of the game itself for "minecraft". */
    static String versionOf(String modId) {
        return FabricLoader.getInstance().getModContainer(modId)
                .map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("unknown");
    }

    static void onEndTick(Consumer<Minecraft> action) {
        ClientTickEvents.END_CLIENT_TICK.register(action::accept);
    }

    static void onStopping(Runnable action) {
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> action.run());
    }

    static void onItemTooltip(TooltipLines action) {
        ItemTooltipCallback.EVENT.register((stack, context, flag, lines) -> action.add(stack, flag, lines));
    }
}
