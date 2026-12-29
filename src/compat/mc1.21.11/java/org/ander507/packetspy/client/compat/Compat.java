package org.ander507.packetspy.client.compat;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.ander507.packetspy.client.ScreenKey;

/** Minecraft 1.21.11: Mojang renamed ResourceLocation to Identifier. */
public final class Compat {
    private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("packetspy", "general"));

    private Compat() {
    }

    public static KeyMapping registerKey(String name, int key) {
        return KeyBindingHelper.registerKeyBinding(new KeyMapping(name, InputConstants.Type.KEYSYM, key, CATEGORY));
    }

    /** Runs the action when the key is pressed while a screen is open. */
    public static void onScreenKey(KeyMapping key, Runnable action) {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            ScreenKey state = new ScreenKey(screen, key, action);
            ScreenKeyboardEvents.afterKeyPress(screen).register((s, event) -> {
                if (key.matches(event)) state.pressed();
            });
            ScreenKeyboardEvents.afterKeyRelease(screen).register((s, event) -> {
                if (key.matches(event)) state.released();
            });
        });
    }

    public static void showOverlayMessage(Minecraft client, Component message) {
        if (client.player != null) {
            client.player.displayClientMessage(message, true);
        }
    }
}
