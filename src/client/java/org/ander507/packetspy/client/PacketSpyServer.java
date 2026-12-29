package org.ander507.packetspy.client;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketType;
import org.java_websocket.WebSocket;
import org.java_websocket.drafts.Draft;
import org.java_websocket.exceptions.InvalidDataException;
import org.java_websocket.framing.CloseFrame;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.handshake.ServerHandshakeBuilder;
import org.java_websocket.server.WebSocketServer;

/**
 * Streams captured packets to the web UI. Packets are queued by the network thread and turned into
 * JSON here on a separate thread, then sent in batches, so a busy server can't slow the game down.
 */
@Environment(EnvType.CLIENT)
public class PacketSpyServer extends WebSocketServer {
    private static final Gson GSON = new Gson();
    private static final int QUEUE_CAPACITY = 10_000;
    private static final int BATCH_SIZE = 500;

    private final BlockingQueue<CapturedPacket> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final AtomicInteger clients = new AtomicInteger();
    private final AtomicLong dropped = new AtomicLong();
    private final Thread sender = new Thread(this::sendLoop, "PacketSpy Sender");
    private final int httpPort;
    /** Full text of values that were shortened in packet messages, for the page's "Show full text". */
    private final FullTextStore fullTexts = new FullTextStore(FullTextStore.DEFAULT_MAX_CHARS);
    /** Byte arrays from packets, for the page's "Show bytes". Kept apart so chunk data can't push out text. */
    private final FullTextStore fullBytes = new FullTextStore(FullTextStore.DEFAULT_MAX_BYTES);
    /** Which players a packet is about, for the page's player filter. */
    private final PlayerNames playerNames = new PlayerNames();
    /** Where items with a hidden ID are, for the Items tab and the AI tools. */
    private final ItemTracker items = new ItemTracker(fullTexts::get, PacketSpyConfig.ignoredItemKeys::contains,
            playerNames::isPlayer, PacketspyClient::showItemWarning);
    /** Shortest time between two updates of the Items tab. */
    private static final long ITEMS_PUSH_MS = 500;
    private long itemsPushed;
    private long itemsPushedVersion = -1;
    /** Your items when the test recording started; only used on the client thread. */
    private InventorySnapshot testStart;
    /** Same as the Chat category in index.html. */
    private static final Pattern CHAT_NAME = Pattern.compile("chat|command|title|action_bar|tab_list");
    /** Most names listed on one packet (joining a big server sends everyone at once). */
    private static final int MAX_PLAYERS = 200;
    /** Most ids one getFullText request may ask for (an export of many packets asks for all of theirs). */
    private static final int MAX_FULL_TEXT_IDS = 10_000;

    /** mark is 0, or the number of a mark between the packets (then there is no packet). */
    record CapturedPacket(String direction, Packet<?> packet, long time, int mark) {
        CapturedPacket(String direction, Packet<?> packet, long time) {
            this(direction, packet, time, 0);
        }
    }

    /** Number of the last mark; starts again when the first page opens. */
    private final AtomicInteger marks = new AtomicInteger();

    /** Puts a mark after the packets so far. Returns its number, or 0 if the queue is full. */
    int mark() {
        int number = marks.incrementAndGet();
        if (queue.offer(new CapturedPacket("", null, System.currentTimeMillis(), number))) return number;
        marks.decrementAndGet();
        return 0;
    }

    public PacketSpyServer(InetSocketAddress address, int httpPort) {
        super(address);
        this.httpPort = httpPort;
        setReuseAddr(true);
        setDaemon(true);
        sender.setDaemon(true);
    }

    @Override
    public void start() {
        super.start();
        sender.start();
    }

    /** Recent packets for the MCP server; null while it is off. */
    private volatile PacketHistory history;

    public boolean hasClients() {
        return clients.get() > 0;
    }

    /** True while anyone wants packets: a web page, or the MCP server's history. */
    public boolean isCapturing() {
        return hasClients() || history != null;
    }

    PacketHistory history() {
        return history;
    }

    ItemTracker items() {
        return items;
    }

    PlayerNames playerNames() {
        return playerNames;
    }

    FullTextStore fullTexts() {
        return fullTexts;
    }

    FullTextStore fullBytes() {
        return fullBytes;
    }

    /** Turns keeping packets for MCP on (a new, empty history) or off (null). */
    void setHistory(PacketHistory newHistory) {
        if (newHistory != null && !isCapturing()) items.reset();
        history = newHistory;
        if (newHistory == null && !hasClients()) {
            queue.clear();
            fullTexts.clear();
            fullBytes.clear();
        }
    }

    public void enqueue(CapturedPacket packet) {
        if (!queue.offer(packet)) {
            dropped.incrementAndGet();
        }
    }

    // --- Sending ---

    private void sendLoop() {
        List<CapturedPacket> batch = new ArrayList<>(BATCH_SIZE);
        while (!Thread.currentThread().isInterrupted()) {
            try {
                CapturedPacket first = queue.poll(250, TimeUnit.MILLISECONDS);
                if (first != null) {
                    batch.add(first);
                    queue.drainTo(batch, BATCH_SIZE - 1);
                }
                long lost = dropped.getAndSet(0);
                if (first == null) items.settle(System.currentTimeMillis());
                if (lost > 0) items.reset();   // packets were missed: what is in the slots is a guess
                if (batch.isEmpty() && lost == 0) {
                    pushItems();
                    continue;
                }

                JsonArray messages = new JsonArray();
                for (CapturedPacket packet : batch) {
                    if (packet.mark() > 0) {
                        JsonObject mark = new JsonObject();
                        mark.addProperty("type", "marker");
                        mark.addProperty("id", packet.mark());
                        mark.addProperty("time", packet.time());
                        messages.add(mark);
                        continue;
                    }
                    JsonObject json = format(packet);
                    if (json == null) continue;
                    boolean muted = json.remove("muted") != null;
                    PacketHistory kept = history;
                    items.record(kept != null && !muted ? kept.add(json) : PacketHistory.entry(json));
                    if (!muted) messages.add(json);
                }
                batch.clear();
                if (lost > 0) {
                    PacketHistory kept = history;
                    if (kept != null) kept.addDropped(lost);
                    JsonObject notice = new JsonObject();
                    notice.addProperty("type", "dropped");
                    notice.addProperty("count", lost);
                    messages.add(notice);
                }

                if (!messages.isEmpty() && hasClients()) {
                    broadcast(GSON.toJson(messages));
                }
                pushItems();
                // Let the next batch build up instead of sending thousands of tiny messages
                Thread.sleep(25);
            } catch (InterruptedException e) {
                return;
            } catch (Throwable t) {
                batch.clear();
                PacketspyClient.LOGGER.error("PacketSpy failed to send packets", t);
            }
        }
    }

    private void pushItems() {
        long now = System.currentTimeMillis();
        long version = items.version();
        if (version == itemsPushedVersion || now - itemsPushed < ITEMS_PUSH_MS || !hasClients()) return;
        itemsPushed = now;
        itemsPushedVersion = version;
        broadcast(GSON.toJson(items.state()));
    }

    /** The message for the page, or null to skip the packet. "muted" marks one that is only for the item tracker. */
    private JsonObject format(CapturedPacket captured) {
        Packet<?> packet = captured.packet();
        Class<?> type = packet.getClass();
        String className = NameTable.className(type);
        String name = packetName(packet, className);
        // Before the mute check: a muted packet can still tell us who is who
        PlayerNames.Match match = playersIn(captured.direction(), name, packet);

        List<String> silenced = PacketSpyConfig.silencedPackets;
        boolean muted = silenced.contains(name) || silenced.contains(className) || silenced.contains(NameTable.simpleClassName(type))
                || silenced.contains(type.getName()) || silenced.contains(type.getSimpleName());
        if (muted && !ItemTracker.needs(name)) return null;

        JsonObject json = new JsonObject();
        if (muted) json.addProperty("muted", true);
        json.addProperty("type", "packet");
        json.addProperty("direction", captured.direction());
        json.addProperty("name", name);
        json.addProperty("class", className);
        json.addProperty("time", captured.time());
        if (match.me()) json.addProperty("me", true);
        if (hasChatInside(packet)) json.addProperty("chat", true);
        if (!match.players().isEmpty()) {
            JsonArray players = new JsonArray();
            match.players().stream().limit(MAX_PLAYERS).forEach(players::add);
            json.add("players", players);
        }
        try {
            PacketSerializer.Result result = PacketSerializer.serialize(packet, fullTexts, fullBytes);
            json.add("data", result.data());
            if (!result.cuts().isEmpty()) json.add("cuts", result.cuts());
        } catch (Throwable t) {
            json.addProperty("data", "Error serializing: " + t);
        }
        return json;
    }

    /** A bundle's name does not say what is in it; the page needs to know to leave chat out of saved captures. */
    private static boolean hasChatInside(Packet<?> packet) {
        if (!(packet instanceof ClientboundBundlePacket bundle)) return false;
        for (Packet<?> part : bundle.subPackets()) {
            if (CHAT_NAME.matcher(packetName(part, NameTable.className(part.getClass()))).find()) return true;
        }
        return false;
    }

    private PlayerNames.Match playersIn(String direction, String name, Packet<?> packet) {
        if (!(packet instanceof ClientboundBundlePacket bundle)) return playerNames.match(direction, name, packet);
        boolean me = false;
        Set<String> players = new LinkedHashSet<>();
        for (Packet<?> part : bundle.subPackets()) {
            PlayerNames.Match match = playerNames.match(direction, packetName(part, NameTable.className(part.getClass())), part);
            me |= match.me();
            players.addAll(match.players());
        }
        return new PlayerNames.Match(me, players);
    }

    /**
     * Packet.type() got a new obfuscated name in 1.21.4 (method_55846 -> method_65080), so calling it
     * directly would only work on one side of that change. Finding it by its return type works on all.
     */
    private static final ClassValue<Method> TYPE_METHOD = new ClassValue<>() {
        @Override
        protected Method computeValue(Class<?> type) {
            for (Method method : type.getMethods()) {
                if (method.getParameterCount() == 0 && method.getReturnType() == PacketType.class) {
                    return method;
                }
            }
            return null;
        }
    };

    private static String packetName(Packet<?> packet, String className) {
        try {
            // e.g. "minecraft:move_player_pos" - the same id on every version, obfuscated or not
            Method typeMethod = TYPE_METHOD.get(packet.getClass());
            if (typeMethod != null) {
                String id = ((PacketType<?>) typeMethod.invoke(packet)).id().toString();
                return id.startsWith("minecraft:") ? id.substring("minecraft:".length()) : id;
            }
        } catch (Throwable ignored) {
            // fall back to the class name below
        }
        return className.substring(Math.max(className.lastIndexOf('.'), className.lastIndexOf('$')) + 1);
    }

    // --- WebSocket events ---

    @Override
    public ServerHandshakeBuilder onWebsocketHandshakeReceivedAsServer(WebSocket conn, Draft draft, ClientHandshake request) throws InvalidDataException {
        // Browsers send the page's origin. Without this check any website you visit could connect
        // to ws://localhost and read your packets.
        if (!isAllowedOrigin(request.getFieldValue("Origin"))) {
            throw new InvalidDataException(CloseFrame.POLICY_VALIDATION, "Origin not allowed");
        }
        return super.onWebsocketHandshakeReceivedAsServer(conn, draft, request);
    }

    private boolean isAllowedOrigin(String origin) {
        if (origin == null || origin.isEmpty()) {
            return true; // not a browser
        }
        try {
            URI uri = new URI(origin);
            String host = uri.getHost();
            if (!"http".equals(uri.getScheme()) || uri.getPort() != httpPort || host == null) {
                return false;
            }
            if (host.equals("localhost")) {
                return true;
            }
            // Only IP literals, never resolve names (that would allow DNS rebinding)
            String literal = host.startsWith("[") ? host.substring(1, host.length() - 1) : host;
            if (!literal.matches("[0-9.]+") && !literal.contains(":")) {
                return false;
            }
            InetAddress address = InetAddress.getByName(literal);
            return address.isLoopbackAddress() || (PacketSpyConfig.allowLanAccess && java.net.NetworkInterface.getByInetAddress(address) != null);
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public void onOpen(WebSocket conn, ClientHandshake handshake) {
        // Nobody was watching until now, so packets were missed
        if (!isCapturing()) items.reset();
        if (!hasClients()) marks.set(0);
        clients.incrementAndGet();
        PacketspyClient.LOGGER.info("Web UI connected: {}", conn.getRemoteSocketAddress());
        // Only a page on this PC may see or change the MCP settings (the token gives access to packets)
        InetSocketAddress remote = conn.getRemoteSocketAddress();
        conn.setAttachment(remote != null && remote.getAddress() != null && remote.getAddress().isLoopbackAddress());
        conn.send(configMessage(conn));
        conn.send(GSON.toJson(items.state()));
    }

    @Override
    public void onClose(WebSocket conn, int code, String reason, boolean remote) {
        if (clients.decrementAndGet() <= 0) {
            clients.set(0);
            if (history == null) {   // the MCP server still uses them
                queue.clear();
                fullTexts.clear();
                fullBytes.clear();
            }
        }
        PacketspyClient.LOGGER.info("Web UI disconnected: {}", conn.getRemoteSocketAddress());
    }

    @Override
    public void onMessage(WebSocket conn, String message) {
        try {
            JsonObject json = JsonParser.parseString(message).getAsJsonObject();
            String action = json.has("action") ? json.get("action").getAsString() : "";
            boolean changed = false;
            switch (action) {
                case "toggleMovement" -> {
                    if (json.has("value")) {
                        PacketSpyConfig.logPlayerMovementPackets = json.get("value").getAsBoolean();
                        changed = true;
                    }
                }
                case "toggleDeepInspection" -> {
                    if (json.has("value")) {
                        PacketSpyConfig.deepInspection = json.get("value").getAsBoolean();
                        changed = true;
                    }
                }
                case "toggleItemTooltips" -> {
                    if (json.has("value")) {
                        PacketSpyConfig.itemTooltips = json.get("value").getAsBoolean();
                        changed = true;
                    }
                }
                case "setDupeMessages" -> {
                    if (json.has("value")) {
                        PacketSpyConfig.dupeMessages = json.get("value").getAsBoolean();
                        changed = true;
                    }
                }
                case "ignoreItemKey" -> {
                    String key = json.has("key") ? json.get("key").getAsString() : "";
                    if (!key.isEmpty() && !PacketSpyConfig.ignoredItemKeys.contains(key)) {
                        PacketSpyConfig.ignoredItemKeys.add(key);
                        items.touch();
                        changed = true;
                    }
                }
                case "unignoreItemKey" -> {
                    if (json.has("key")) {
                        changed = PacketSpyConfig.ignoredItemKeys.remove(json.get("key").getAsString());
                        items.touch();
                    }
                }
                case "getItemHistory" -> {
                    if (json.has("id")) conn.send(GSON.toJson(items.history(json.get("id").getAsString())));
                }
                case "mark" -> Minecraft.getInstance().execute(() -> PacketspyClient.mark(Minecraft.getInstance()));
                case "startTest" -> Minecraft.getInstance().execute(this::startTest);
                case "stopTest" -> Minecraft.getInstance().execute(this::stopTest);
                case "silencePacket" -> {
                    if (json.has("packetName")) {
                        String packetName = json.get("packetName").getAsString().trim();
                        if (!packetName.isEmpty() && !PacketSpyConfig.silencedPackets.contains(packetName)) {
                            PacketSpyConfig.silencedPackets.add(packetName);
                            changed = true;
                        }
                    }
                }
                case "unsilencePacket" -> {
                    if (json.has("packetName")) {
                        changed = PacketSpyConfig.silencedPackets.remove(json.get("packetName").getAsString());
                    }
                }
                case "getFullText" -> sendFullText(conn, json);
                case "setMcp" -> {
                    if (isLocal(conn) && json.has("value")) {
                        PacketspyClient.setMcpEnabled(json.get("value").getAsBoolean());
                    }
                }
                case "newMcpToken" -> {
                    if (isLocal(conn)) PacketspyClient.newMcpToken();
                }
                default -> PacketspyClient.LOGGER.warn("Unknown message from web UI: {}", message);
            }
            if (changed) {
                PacketSpyConfig.save();
                sendConfigToAll();
            }
        } catch (Exception e) {
            PacketspyClient.LOGGER.error("Failed to process message: " + message, e);
        }
    }

    /**
     * Answers {"action":"getFullText","req":1,"ids":[12,13],"bytes":[4]} with
     * {"type":"fullText","req":1,"texts":{"12":"..."},"bytes":{"4":"<base64>"}}.
     * An id whose value was dropped (or never kept) maps to null. Any viewer of the page may ask: it is the
     * same packet data the page already gets, only not shortened.
     */
    private void sendFullText(WebSocket conn, JsonObject json) {
        JsonObject reply = new JsonObject();
        reply.addProperty("type", "fullText");
        if (json.has("req")) reply.add("req", json.get("req"));
        JsonObject texts = new JsonObject();
        if (json.has("ids") && json.get("ids").isJsonArray()) {
            int count = 0;
            for (JsonElement element : json.getAsJsonArray("ids")) {
                if (count++ >= MAX_FULL_TEXT_IDS) break;
                long id = element.getAsLong();
                texts.addProperty(Long.toString(id), fullTexts.get(id));
            }
        }
        reply.add("texts", texts);
        JsonObject bytes = new JsonObject();
        if (json.has("bytes") && json.get("bytes").isJsonArray()) {
            int count = 0;
            for (JsonElement element : json.getAsJsonArray("bytes")) {
                if (count++ >= MAX_FULL_TEXT_IDS) break;
                long id = element.getAsLong();
                byte[] value = fullBytes.getBytes(id);
                bytes.addProperty(Long.toString(id), value == null ? null : Base64.getEncoder().encodeToString(value));
            }
        }
        reply.add("bytes", bytes);
        if (conn.isOpen()) conn.send(GSON.toJson(reply));
    }

    /** On the client thread: remember which items you have now. */
    private void startTest() {
        testStart = InventorySnapshot.take(Minecraft.getInstance());
        if (testStart == null) testError("Join a world or a server first");
        else items.startTest(System.currentTimeMillis());
    }

    /** On the client thread: tell the pages what changed since startTest. */
    private void stopTest() {
        InventorySnapshot before = testStart, after = InventorySnapshot.take(Minecraft.getInstance());
        testStart = null;
        JsonObject result = items.stopTest(System.currentTimeMillis());
        if (before == null) return;
        if (after == null) {
            testError("You left the world, so there is nothing to compare");
            return;
        }
        before.compare(after, result);
        result.addProperty("type", "testResult");
        if (hasClients()) broadcast(GSON.toJson(result));
    }

    private void testError(String text) {
        JsonObject message = new JsonObject();
        message.addProperty("error", text);
        if (hasClients()) broadcast(GSON.toJson(message));
    }

    private static boolean isLocal(WebSocket conn) {
        return Boolean.TRUE.equals(conn.getAttachment());
    }

    /** Settings changed (here or by the MCP switch): every open page gets its own copy. */
    void sendConfigToAll() {
        for (WebSocket conn : getConnections()) {
            if (conn.isOpen()) conn.send(configMessage(conn));
        }
    }

    private String configMessage(WebSocket conn) {
        JsonObject state = new JsonObject();
        state.addProperty("type", "config");
        state.addProperty("modVersion", PacketspyClient.modVersion());
        state.addProperty("minecraft", PacketspyClient.minecraftVersion());
        state.addProperty("logPlayerMovementPackets", PacketSpyConfig.logPlayerMovementPackets);
        state.addProperty("deepInspection", PacketSpyConfig.deepInspection);
        state.addProperty("itemTooltips", PacketSpyConfig.itemTooltips);
        state.addProperty("dupeMessages", PacketSpyConfig.dupeMessages);
        state.add("ignoredItemKeys", GSON.toJsonTree(PacketSpyConfig.ignoredItemKeys));
        state.add("silencedPackets", GSON.toJsonTree(PacketSpyConfig.silencedPackets));
        JsonObject mcp = new JsonObject();
        boolean local = isLocal(conn);
        mcp.addProperty("allowedHere", local);
        mcp.addProperty("enabled", PacketSpyConfig.mcpEnabled);
        mcp.addProperty("running", PacketspyClient.mcpRunning());
        mcp.addProperty("port", PacketSpyConfig.mcpPort);
        String error = PacketspyClient.mcpError();
        if (error != null) mcp.addProperty("error", error);
        if (local) mcp.addProperty("token", PacketSpyConfig.mcpToken);
        state.add("mcp", mcp);
        return GSON.toJson(state);
    }

    @Override
    public void onError(WebSocket conn, Exception ex) {
        if (conn == null) {
            PacketspyClient.LOGGER.error("PacketSpy WebSocket server failed on port {} (is another Minecraft running?)", getPort(), ex);
        } else {
            PacketspyClient.LOGGER.error("WebSocket error", ex);
        }
    }

    @Override
    public void onStart() {
        PacketspyClient.LOGGER.info("WebSocket server started on port: {}", getPort());
    }
}
