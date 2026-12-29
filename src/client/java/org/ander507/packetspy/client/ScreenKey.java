package org.ander507.packetspy.client;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.client.gui.screens.inventory.BookEditScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;

/**
 * A hotkey on one open screen. The game's own key bindings do nothing while a screen is open. Runs once per press
 * (the game repeats a held key), and not while you are typing.
 */
@Environment(EnvType.CLIENT)
public final class ScreenKey {
    private final Screen screen;
    private final KeyMapping key;
    private final Runnable action;
    private boolean down;

    public ScreenKey(Screen screen, KeyMapping key, Runnable action) {
        this.screen = screen;
        this.key = key;
        this.action = action;
    }

    public void pressed() {
        if (down) return;
        down = true;
        if (!isTyping()) action.run();
    }

    public void released() {
        down = false;
    }

    private boolean isTyping() {
        if (screen instanceof AbstractSignEditScreen || screen instanceof BookEditScreen) return true;
        // Keys that type something: only these are blocked by the recipe book, which hides its search box from us
        String name = key.getTranslatedKeyMessage().getString();
        boolean letter = name.codePointCount(0, name.length()) == 1;
        for (GuiEventListener child : screen.children()) {
            if (child instanceof EditBox box && box.canConsumeInput()) return true;
            if (child instanceof MultiLineEditBox box && box.isFocused()) return true;
            if (letter && child instanceof RecipeBookComponent book && book.isVisible()) return true;
        }
        return false;
    }
}
