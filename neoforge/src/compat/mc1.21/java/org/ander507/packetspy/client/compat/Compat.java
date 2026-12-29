package org.ander507.packetspy.client.compat;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.ander507.packetspy.client.ScreenKey;

/** Minecraft 1.21 - 1.21.8: key categories are plain translation keys. */
public final class Compat {
    private static final List<KeyMapping> KEYS = new ArrayList<>();

    private Compat() {
    }

    public static KeyMapping registerKey(String name, int key) {
        KeyMapping mapping = new KeyMapping(name, InputConstants.Type.KEYSYM, key, "category.packetspy.general");
        KEYS.add(mapping);
        return mapping;
    }

    /** NeoForge asks for the keys a moment after the mod has started. */
    public static void registerKeys(RegisterKeyMappingsEvent event) {
        KEYS.forEach(event::register);
    }

    /** The key on the screen that is open now. */
    private static ScreenKey state;
    private static Screen stateScreen;

    /** Runs the action when the key is pressed while a screen is open. */
    public static void onScreenKey(KeyMapping key, Runnable action) {
        // Pre: NeoForge leaves out Post when the screen has used the key itself
        NeoForge.EVENT_BUS.addListener((ScreenEvent.KeyPressed.Pre event) -> {
            if (!key.matches(event.getKeyCode(), event.getScanCode())) return;
            if (stateScreen != event.getScreen()) {
                stateScreen = event.getScreen();
                state = new ScreenKey(stateScreen, key, action);
            }
            state.pressed();
        });
        NeoForge.EVENT_BUS.addListener((ScreenEvent.KeyReleased.Pre event) -> {
            if (state != null && key.matches(event.getKeyCode(), event.getScanCode())) state.released();
        });
        NeoForge.EVENT_BUS.addListener((ScreenEvent.Closing event) -> {
            state = null;
            stateScreen = null;
        });
    }

    public static void showOverlayMessage(Minecraft client, Component message) {
        if (client.player != null) {
            client.player.displayClientMessage(message, true);
        }
    }
}
