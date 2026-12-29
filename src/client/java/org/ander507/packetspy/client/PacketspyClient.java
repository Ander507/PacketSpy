package org.ander507.packetspy.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.sounds.SoundEvents;
import org.ander507.packetspy.client.compat.Compat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Environment(EnvType.CLIENT)
public class PacketspyClient implements ClientModInitializer {
	public static final String MOD_ID = "packetspy";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static volatile PacketSpyServer packetSpyServer;
    private static PacketSpyHttpServer httpServer;
    private static volatile McpServer mcpServer;
    private static volatile String mcpError;

	@Override
	public void onInitializeClient() {
        LOGGER.info("Initializing PacketSpy Client");
        PacketSpyConfig.load();

        int httpPort = PacketSpyConfig.httpServerPort;
        int webSocketPort = PacketSpyConfig.webSocketPort;
        packetSpyServer = new PacketSpyServer(bindAddress(webSocketPort), httpPort);
        packetSpyServer.start();

        httpServer = new PacketSpyHttpServer();
        httpServer.start(bindAddress(httpPort), webSocketPort);
        logLanAddresses(httpPort);

        ItemTooltip.register();
        startMcp();

        KeyMapping openWebUIKey = Compat.registerKey("key.packetspy.open_web_ui", InputConstants.KEY_F12);
        KeyMapping markKey = Compat.registerKey("key.packetspy.mark", InputConstants.KEY_F9);
        Compat.onScreenKey(markKey, () -> {
            Minecraft client = Minecraft.getInstance();
            // The open window can hide the message, so you also hear it
            if (mark(client) && client.player != null) client.player.playSound(SoundEvents.UI_BUTTON_CLICK.value(), 0.25F, 1.0F);
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openWebUIKey.consumeClick()) {
                openWebUI(client);
            }
            // A held key clicks again and again; one mark per press
            boolean marked = false;
            while (markKey.consumeClick()) marked = true;
            if (marked && !markWasDown) mark(client);
            markWasDown = markKey.isDown();
            if (++ticks % 20 == 0) updatePlayerNames(client);
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> stopServers());
	}

    private static int ticks;
    private static boolean markWasDown;

    /** Adds a line to the packet list, to find this moment again. On the client thread. False if none was added. */
    static boolean mark(Minecraft client) {
        PacketSpyServer server = packetSpyServer;
        // Marks live on the page, so without one there is nothing to put them in
        if (server == null || !server.hasClients()) {
            message(client, "PacketSpy is not recording, open the page first");
            return false;
        }
        int number = server.mark();
        message(client, number > 0 ? "PacketSpy: Mark " + number : "PacketSpy: too busy, no mark added");
        return number > 0;
    }

    /** Tells the player filter who is around, so it also knows players who joined before the page was opened. */
    private static void updatePlayerNames(Minecraft client) {
        PacketSpyServer server = packetSpyServer;
        if (server == null || !server.isCapturing() || client.level == null || client.player == null || client.getConnection() == null) {
            return;
        }
        Map<Integer, UUID> players = new HashMap<>();
        Map<UUID, String> online = new HashMap<>();
        client.level.players().forEach(player -> players.put(player.getId(), player.getUUID()));
        client.getConnection().getOnlinePlayers().forEach(info -> PlayerNames.addProfile(online, info.getProfile()));
        server.playerNames().update(client.getConnection(), client.player.getId(), client.player.getUUID(), players, online);
    }

    /** Called from the network thread for every packet the client sends or receives. */
    static void capture(String direction, Packet<?> packet) {
        PacketSpyServer server = packetSpyServer;
        // Do nothing at all while no browser is watching and MCP is off
        if (server == null || !server.isCapturing()) {
            return;
        }
        if (!PacketSpyConfig.logPlayerMovementPackets && packet instanceof ServerboundMovePlayerPacket) {
            return;
        }
        server.enqueue(new PacketSpyServer.CapturedPacket(direction, packet, System.currentTimeMillis()));
    }

    // ------------------------------------------------------------------ MCP (opt-in)

    /** Turned on or off from the web page (only a page on this PC may). */
    static synchronized void setMcpEnabled(boolean enabled) {
        if (enabled != PacketSpyConfig.mcpEnabled) {
            PacketSpyConfig.mcpEnabled = enabled;
            PacketSpyConfig.save();
        }
        stopMcp();
        startMcp();
        PacketSpyServer server = packetSpyServer;
        if (server != null) server.sendConfigToAll();
    }

    /** A new secret: AI tools set up with the old one stop working at once. */
    static synchronized void newMcpToken() {
        PacketSpyConfig.mcpToken = makeToken();
        PacketSpyConfig.save();
        PacketSpyServer server = packetSpyServer;
        if (server != null) server.sendConfigToAll();
    }

    static boolean mcpRunning() {
        return mcpServer != null;
    }

    static String mcpError() {
        return mcpError;
    }

    static String modVersion() {
        return versionOf(MOD_ID);
    }

    static String minecraftVersion() {
        return versionOf("minecraft");
    }

    private static String versionOf(String modId) {
        return FabricLoader.getInstance().getModContainer(modId)
                .map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("unknown");
    }

    private static synchronized void startMcp() {
        mcpError = null;
        PacketSpyServer server = packetSpyServer;
        if (!PacketSpyConfig.mcpEnabled || server == null || mcpServer != null) return;
        if (PacketSpyConfig.mcpToken.isEmpty()) {
            PacketSpyConfig.mcpToken = makeToken();
            PacketSpyConfig.save();
        }
        PacketHistory history = new PacketHistory(PacketHistory.DEFAULT_MAX_PACKETS);
        McpTools tools = new McpTools(server::history, server.fullTexts(), server.fullBytes(), PacketspyClient::captureSettings, server.items());
        try {
            mcpServer = McpServer.start(PacketSpyConfig.mcpPort, tools, () -> PacketSpyConfig.mcpToken);
            server.setHistory(history);
            LOGGER.info("PacketSpy MCP server started on http://127.0.0.1:{}/mcp", PacketSpyConfig.mcpPort);
        } catch (IOException e) {
            mcpError = "Could not use port " + PacketSpyConfig.mcpPort + " (" + e.getMessage() + "). Is another Minecraft running? "
                    + "Change mcpPort in config/packetspy.json.";
            LOGGER.error("PacketSpy MCP server could not start on port {}", PacketSpyConfig.mcpPort, e);
        }
    }

    private static synchronized void stopMcp() {
        McpServer mcp = mcpServer;
        mcpServer = null;
        if (mcp != null) mcp.stop();
        PacketSpyServer server = packetSpyServer;
        if (server != null) server.setHistory(null);
    }

    private static String makeToken() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return "psy_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static JsonObject captureSettings() {
        JsonObject settings = new JsonObject();
        settings.addProperty("log_player_movement_packets", PacketSpyConfig.logPlayerMovementPackets);
        settings.addProperty("deep_inspection", PacketSpyConfig.deepInspection);
        settings.add("muted_packets", new com.google.gson.Gson().toJsonTree(PacketSpyConfig.silencedPackets));
        PacketSpyServer server = packetSpyServer;
        settings.addProperty("web_page_open", server != null && server.hasClients());
        settings.addProperty("mod_version", modVersion());
        return settings;
    }

    private static InetSocketAddress bindAddress(int port) {
        // Only this PC can connect unless LAN access is turned on in config/packetspy.json
        return PacketSpyConfig.allowLanAccess ? new InetSocketAddress(port) : new InetSocketAddress(InetAddress.getLoopbackAddress(), port);
    }

    private static void logLanAddresses(int port) {
        if (!PacketSpyConfig.allowLanAccess) {
            LOGGER.info(">> To open the web UI from a phone, set \"allowLanAccess\": true in config/packetspy.json");
            return;
        }
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                for (InetAddress address : Collections.list(ni.getInetAddresses())) {
                    if (address.isSiteLocalAddress()) {
                        LOGGER.info(">> Mobile : http://{}:{}", address.getHostAddress(), port);
                    }
                }
            }
        } catch (IOException e) {
            LOGGER.warn("Could not list network addresses", e);
        }
    }

    private static void openWebUI(Minecraft client) {
        String url = "http://127.0.0.1:" + PacketSpyConfig.httpServerPort;
        try {
            openInBrowser(url);
            message(client, "PacketSpy: Opened Web UI in browser");
        } catch (Exception e) {
            LOGGER.error("Failed to open Web UI", e);
            message(client, "PacketSpy: Failed to open Web UI, go to " + url);
        }
    }

    private static void openInBrowser(String url) throws IOException {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        ProcessBuilder command;
        if (os.contains("win")) {
            command = new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url);
        } else if (os.contains("mac")) {
            command = new ProcessBuilder("open", url);
        } else {
            command = new ProcessBuilder("xdg-open", url);
        }
        command.start();
    }

    /** A possible duplicate was found; shown in game only if the user turned that on. */
    static void showItemWarning(String text) {
        if (!PacketSpyConfig.dupeMessages) return;
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> message(client, "PacketSpy: " + text));
    }

    private static void message(Minecraft client, String text) {
        // Action bar message
        Compat.showOverlayMessage(client, Component.literal(text));
    }

    private static void stopServers() {
        stopMcp();
        PacketSpyServer server = packetSpyServer;
        packetSpyServer = null;
        try {
            if (server != null) {
                server.stop(1000);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (httpServer != null) {
            httpServer.stop();
        }
    }
}
