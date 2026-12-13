package org.ander507.packetspy.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * A small MCP server (Streamable HTTP, JSON responses only, no sessions) so AI tools such as Claude Code or
 * Cursor can read the packets PacketSpy captured. Off unless turned on in the web page's settings.
 *
 * Who may use it: it listens on 127.0.0.1 only (never the LAN, whatever allowLanAccess says), every request
 * must carry the secret token, and requests from web pages (an Origin header, or a Host other than this PC)
 * are refused, so a website open in a browser cannot read packets through it.
 */
final class McpServer {
    /** Newest first. 2026-07-28 clients send the version with every request; older ones use initialize. */
    static final List<String> VERSIONS = List.of("2026-07-28", "2025-11-25", "2025-06-18", "2025-03-26");
    private static final String NEW_PROTOCOL = "2026-07-28";
    private static final int MAX_BODY = 1 << 20;
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().serializeNulls().create();
    private static final String INSTRUCTIONS = """
            PacketSpy is a Minecraft client mod. These tools read the network packets the player's game client \
            sent ("out") and received ("in") while this MCP setting is on; they cannot send packets or change \
            anything in the game. Start with packet_overview, then search_packets to find packets and get_packet \
            for one packet in full. find_problems lists disconnect/kick reasons and packets PacketSpy could not \
            read. item_uuids lists UUIDs that plugins store in item custom data and flags the same UUID on two \
            items at once (possible duplicated items). The client only sees what the server sends it: its own \
            inventory, containers it opened and things nearby, never other players' inventories.""";

    private final HttpServer server;
    private final ExecutorService executor;
    private final McpTools tools;
    private final Supplier<String> token;
    private final int port;

    private McpServer(HttpServer server, ExecutorService executor, McpTools tools, Supplier<String> token, int port) {
        this.server = server;
        this.executor = executor;
        this.tools = tools;
        this.token = token;
        this.port = port;
    }

    /** token is read on every request, so a new token works at once. */
    static McpServer start(int port, McpTools tools, Supplier<String> token) throws IOException {
        HttpServer http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        ExecutorService executor = Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "PacketSpy MCP");
            thread.setDaemon(true);
            return thread;
        });
        http.setExecutor(executor);
        McpServer mcp = new McpServer(http, executor, tools, token, port);
        http.createContext("/mcp", mcp::handle);
        http.start();
        return mcp;
    }

    void stop() {
        server.stop(0);
        executor.shutdownNow();
    }

    int port() {
        return port;
    }

    // ------------------------------------------------------------------ HTTP

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            // DNS rebinding: a website could point its own name at 127.0.0.1. Then Host is not ours.
            if (!allowedHost(exchange.getRequestHeaders().getFirst("Host"))) {
                send(exchange, 403, error(null, -32600, "Forbidden: unexpected Host header"));
                return;
            }
            // AI tools send no Origin; a browser always does on a POST from a web page
            if (exchange.getRequestHeaders().containsKey("Origin")) {
                send(exchange, 403, error(null, -32600, "Forbidden: requests from web pages are not allowed"));
                return;
            }
            if (!authorized(exchange.getRequestHeaders().getFirst("Authorization"))) {
                exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer realm=\"PacketSpy\"");
                send(exchange, 401, error(null, -32600, "Unauthorized: send the token from PacketSpy's settings as "
                        + "\"Authorization: Bearer <token>\""));
                return;
            }
            if (!"POST".equals(exchange.getRequestMethod())) {
                // No server-to-client stream: everything is answered in the POST response
                exchange.getResponseHeaders().set("Allow", "POST");
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            String body = readBody(exchange);
            if (body == null) {
                send(exchange, 413, error(null, -32600, "Request too large"));
                return;
            }
            JsonObject request;
            try {
                JsonElement parsed = JsonParser.parseString(body);
                if (!parsed.isJsonObject()) {
                    send(exchange, 400, error(null, -32600, "Expected one JSON-RPC message (batches are not supported)"));
                    return;
                }
                request = parsed.getAsJsonObject();
            } catch (RuntimeException e) {
                send(exchange, 400, error(null, -32700, "Parse error"));
                return;
            }
            respond(exchange, request);
        } catch (Throwable t) {
            PacketspyClient.LOGGER.error("PacketSpy MCP request failed", t);
        }
    }

    private void respond(HttpExchange exchange, JsonObject request) throws IOException {
        JsonElement id = request.get("id");
        boolean notification = id == null || id.isJsonNull();
        String method = request.has("method") && request.get("method").isJsonPrimitive() ? request.get("method").getAsString() : null;
        if (method == null) {
            // A response to something we sent: we never send requests
            send(exchange, 400, error(id, -32600, "Invalid request: no method"));
            return;
        }
        JsonObject params = request.has("params") && request.get("params").isJsonObject() ? request.getAsJsonObject("params") : new JsonObject();

        // Protocol version: the header, and for new clients the same value in params._meta
        String header = exchange.getRequestHeaders().getFirst("MCP-Protocol-Version");
        String inBody = metaVersion(params);
        String version = header != null ? header.trim() : inBody;
        if (version != null && !VERSIONS.contains(version)) {
            JsonObject data = new JsonObject();
            data.add("supported", GSON.toJsonTree(VERSIONS));
            data.addProperty("requested", version);
            send(exchange, 400, error(id, -32022, "Unsupported protocol version", data));
            return;
        }
        if (header != null && inBody != null && !header.trim().equals(inBody)) {
            send(exchange, 400, error(id, -32020, "Header mismatch: MCP-Protocol-Version header '" + header.trim()
                    + "' does not match the request's protocol version '" + inBody + "'"));
            return;
        }

        if (notification) {
            exchange.sendResponseHeaders(202, -1);
            return;
        }
        boolean newProtocol = NEW_PROTOCOL.equals(version);
        JsonObject result;
        switch (method) {
            case "initialize" -> result = initialize(params);
            case "server/discover" -> result = discover();
            case "ping" -> result = complete(new JsonObject());
            case "tools/list" -> {
                result = complete(new JsonObject());
                result.add("tools", tools.list());
                result.addProperty("ttlMs", 3_600_000);
                result.addProperty("cacheScope", "private");
            }
            case "tools/call" -> {
                String name = params.has("name") && params.get("name").isJsonPrimitive() ? params.get("name").getAsString() : null;
                JsonObject args = params.has("arguments") && params.get("arguments").isJsonObject() ? params.getAsJsonObject("arguments") : new JsonObject();
                result = name == null ? null : tools.call(name, args);
                if (result == null) {
                    send(exchange, 200, error(id, -32602, "Unknown tool: " + name));
                    return;
                }
            }
            default -> {
                // The 2026-07-28 transport wants 404 here; older clients read 404 as "session expired"
                send(exchange, newProtocol ? 404 : 200, error(id, -32601, "Method not found: " + method));
                return;
            }
        }
        JsonObject response = new JsonObject();
        response.addProperty("jsonrpc", "2.0");
        response.add("id", id);
        response.add("result", result);
        send(exchange, 200, response);
    }

    private static JsonObject initialize(JsonObject params) {
        String asked = params.has("protocolVersion") && params.get("protocolVersion").isJsonPrimitive()
                ? params.get("protocolVersion").getAsString() : null;
        // Answer with the client's version if we know it, otherwise our newest version that uses initialize
        String chosen = asked != null && VERSIONS.contains(asked) && !NEW_PROTOCOL.equals(asked) ? asked : VERSIONS.get(1);
        JsonObject result = complete(new JsonObject());
        result.addProperty("protocolVersion", chosen);
        result.add("capabilities", capabilities());
        result.add("serverInfo", serverInfo());
        result.addProperty("instructions", INSTRUCTIONS);
        return result;
    }

    private static JsonObject discover() {
        JsonObject result = complete(new JsonObject());
        result.add("supportedVersions", GSON.toJsonTree(VERSIONS));
        result.add("capabilities", capabilities());
        JsonObject meta = new JsonObject();
        meta.add("io.modelcontextprotocol/serverInfo", serverInfo());
        result.add("_meta", meta);
        result.addProperty("instructions", INSTRUCTIONS);
        result.addProperty("ttlMs", 3_600_000);
        result.addProperty("cacheScope", "private");
        return result;
    }

    private static JsonObject capabilities() {
        JsonObject capabilities = new JsonObject();
        capabilities.add("tools", new JsonObject());
        return capabilities;
    }

    private static JsonObject serverInfo() {
        JsonObject info = new JsonObject();
        info.addProperty("name", "packetspy");
        info.addProperty("title", "PacketSpy");
        info.addProperty("version", PacketspyClient.modVersion());
        return info;
    }

    private static JsonObject complete(JsonObject result) {
        result.addProperty("resultType", "complete");
        return result;
    }

    private static String metaVersion(JsonObject params) {
        if (!params.has("_meta") || !params.get("_meta").isJsonObject()) return null;
        JsonElement value = params.getAsJsonObject("_meta").get("io.modelcontextprotocol/protocolVersion");
        return value != null && value.isJsonPrimitive() ? value.getAsString() : null;
    }

    private boolean allowedHost(String host) {
        if (host == null) return false;
        String h = host.trim().toLowerCase(Locale.ROOT);
        return h.equals("127.0.0.1:" + port) || h.equals("localhost:" + port) || h.equals("[::1]:" + port)
                || h.equals("127.0.0.1") || h.equals("localhost");
    }

    private boolean authorized(String header) {
        String expected = token.get();
        if (expected == null || expected.isEmpty() || header == null) return false;
        String prefix = "bearer ";
        if (header.length() <= prefix.length() || !header.substring(0, prefix.length()).equalsIgnoreCase(prefix)) return false;
        byte[] given = header.substring(prefix.length()).trim().getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(given, expected.getBytes(StandardCharsets.UTF_8));
    }

    private static String readBody(HttpExchange exchange) throws IOException {
        try (InputStream in = exchange.getRequestBody()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                if (out.size() > MAX_BODY) return null;
            }
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    private static JsonObject error(JsonElement id, int code, String message) {
        return error(id, code, message, null);
    }

    private static JsonObject error(JsonElement id, int code, String message, JsonObject data) {
        JsonObject error = new JsonObject();
        error.addProperty("code", code);
        error.addProperty("message", message);
        if (data != null) error.add("data", data);
        JsonObject response = new JsonObject();
        response.addProperty("jsonrpc", "2.0");
        if (id != null && !id.isJsonNull()) response.add("id", id);
        response.add("error", error);
        return response;
    }

    private static void send(HttpExchange exchange, int status, JsonObject body) throws IOException {
        byte[] bytes = GSON.toJson(body).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
