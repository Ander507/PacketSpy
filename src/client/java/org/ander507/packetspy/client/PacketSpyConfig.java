package org.ander507.packetspy.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.loader.api.FabricLoader;

@Environment(EnvType.CLIENT)
public class PacketSpyConfig {
    private static final Gson GSON = (new GsonBuilder()).setPrettyPrinting().create();
    private static final Path CONFIG_FILE = FabricLoader.getInstance().getConfigDir().resolve("packetspy.json");

    // Read on the network thread, changed from the WebSocket thread
    public static final List<String> silencedPackets = new CopyOnWriteArrayList<>();
    public static volatile boolean logPlayerMovementPackets = true;
    /** Serialize nested data (bundles, entity metadata) in full. Off by default because it makes busy servers send far more data. */
    public static volatile boolean deepInspection = false;
    /** Show UUIDs from an item's custom data in its tooltip (and the custom data itself with F3+H). */
    public static volatile boolean itemTooltips = true;
    /** Kinds of item ID (the key they are stored under) that never count as a duplicate. */
    public static final List<String> ignoredItemKeys = new CopyOnWriteArrayList<>();
    /** Also show possible duplicates in game. */
    public static volatile boolean dupeMessages = false;
    public static int httpServerPort = 8888;
    public static int webSocketPort = 8887;
    /** When false the web UI is only reachable from this PC. Set to true to open it from a phone on the same network. */
    public static boolean allowLanAccess = false;
    /** Opt-in: lets AI tools (Claude Code, Cursor, ...) read captured packets over MCP, on this PC only. */
    public static volatile boolean mcpEnabled = false;
    public static int mcpPort = 8889;
    /** Secret the AI tool must send; made when MCP is first turned on. */
    public static volatile String mcpToken = "";

    public static void load() {
        if (Files.exists(CONFIG_FILE)) {
            try (Reader reader = Files.newBufferedReader(CONFIG_FILE, StandardCharsets.UTF_8)) {
                ConfigData data = GSON.fromJson(reader, ConfigData.class);
                if (data != null) {
                    if (data.silencedPackets != null) {
                        silencedPackets.clear();
                        silencedPackets.addAll(data.silencedPackets);
                    }
                    logPlayerMovementPackets = data.logPlayerMovementPackets;
                    deepInspection = data.deepInspection;
                    itemTooltips = data.itemTooltips;
                    if (data.ignoredItemKeys != null) {
                        ignoredItemKeys.clear();
                        ignoredItemKeys.addAll(data.ignoredItemKeys);
                        ignoredItemKeys.removeIf(java.util.Objects::isNull);
                    }
                    dupeMessages = data.dupeMessages;
                    httpServerPort = validPort(data.httpServerPort, 8888);
                    webSocketPort = validPort(data.webSocketPort, 8887);
                    allowLanAccess = data.allowLanAccess;
                    mcpEnabled = data.mcpEnabled;
                    mcpPort = validPort(data.mcpPort, 8889);
                    mcpToken = data.mcpToken == null ? "" : data.mcpToken.trim();
                }
            } catch (Exception e) {
                // Broken JSON must not crash the game; keep the file so the user can fix it
                // Only the error type: the message could quote the file, which holds the MCP token
                PacketspyClient.LOGGER.error("Failed to load config/packetspy.json ({}), using defaults", e.getClass().getSimpleName());
                return;
            }
        }
        // Creates the file on first start and adds options that are new in this version
        save();
    }

    public static synchronized void save() {
        try (Writer writer = Files.newBufferedWriter(CONFIG_FILE, StandardCharsets.UTF_8)) {
            ConfigData data = new ConfigData();
            data.silencedPackets = new ArrayList<>(silencedPackets);
            data.logPlayerMovementPackets = logPlayerMovementPackets;
            data.deepInspection = deepInspection;
            data.itemTooltips = itemTooltips;
            data.ignoredItemKeys = new ArrayList<>(ignoredItemKeys);
            data.dupeMessages = dupeMessages;
            data.httpServerPort = httpServerPort;
            data.webSocketPort = webSocketPort;
            data.allowLanAccess = allowLanAccess;
            data.mcpEnabled = mcpEnabled;
            data.mcpPort = mcpPort;
            data.mcpToken = mcpToken;
            GSON.toJson(data, writer);
        } catch (IOException e) {
            PacketspyClient.LOGGER.error("Failed to save config", e);
        }
    }

    private static int validPort(int port, int fallback) {
        return port > 0 && port <= 65535 ? port : fallback;
    }

    private static class ConfigData {
        List<String> silencedPackets = new ArrayList<>();
        boolean logPlayerMovementPackets = true;
        boolean deepInspection = false;
        boolean itemTooltips = true;
        List<String> ignoredItemKeys = new ArrayList<>();
        boolean dupeMessages = false;
        int httpServerPort = 8888;
        int webSocketPort = 8887;
        boolean allowLanAccess = false;
        boolean mcpEnabled = false;
        int mcpPort = 8889;
        String mcpToken = "";
    }
}
