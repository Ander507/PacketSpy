# PacketSpy

PacketSpy is a **client-side mod for Fabric and NeoForge** for Minecraft that shows every network packet the game sends and receives, live, in a web page. It works in singleplayer and on multiplayer servers, for **Minecraft 1.21 – 1.21.11 and 26.1 – 26.4.1**.

**[Download on Modrinth](https://modrinth.com/mod/packet-spy)** · **[Documentation](https://www.ander507.dev/docs/packetspy)** · [Changelog](CHANGELOG.md) · [Which jar do I need?](SUPPORTED_VERSIONS.md)

![The Items tab with a possible duplicate and the history of the item](screenshots/2.6/1-items-duplicate.png)

In game, press **F12** (or open `http://127.0.0.1:8888`) to open the web UI. There you can search, filter by direction, category and player, sort by time or packet type, open a packet to see all its fields as JSON, mute noisy packets and save what you see as text or as a capture file you can open again. Press **F9** to mark a moment in the list. The **Items** tab follows items with a hidden ID, warns about possible duplicates and compares your items before and after a test.

PacketSpy only looks: it never sends, changes, delays or blocks packets.

| Hidden item ID in the tooltip | Packets about one player |
|---|---|
| ![Tooltip with a hidden item ID](screenshots/2.6/2-tooltip.png) | ![Packet list filtered to one player](screenshots/2.6/3-player-filter.png) |
| **Search inside packets** | **What changed during a test** |
| ![Searching for elytra inside packets](screenshots/2.6/4-search-inside.png) | ![Result of a test recording](screenshots/2.6/5-test-recording.png) |

This README is the main reference for the project, written so that a person or an AI assistant can understand and change the code without reading all of it first. The text of the Modrinth page is in `publish/page.md`; `SUMMARY.md` and `mod_summary.md` are older versions of it and are out of date.

---

## Quick facts

| | |
|---|---|
| Mod id | `packetspy` (client only, `"environment": "client"`) |
| Version | `2.6` (`mod_version` in `gradle.properties`) |
| Minecraft | 1.21 – 1.21.11 and 26.1 – 26.4.1, one jar per version range |
| Loader / API | Fabric Loader + Fabric API, or NeoForge (from 2.6) |
| Java | 21 for the 1.21.x jars, 25 for the 26.x jars |
| Build | Gradle 9.9.4 wrapper, Fabric Loom 1.20.2, **must run on JDK 25** |
| Bundled library | Java-WebSocket 1.6.0 (jar-in-jar) |
| Ports | HTTP (web page) `8888`, WebSocket (packet stream) `8887` |
| Config | `config/packetspy.json` |
| Key binding | F12, `key.packetspy.open_web_ui` |
| Main package | `org.ander507.packetspy` |
| License | MIT for the code; icon and screenshots © Ander507 (see "License and credits") |

---

## How it works

```
Minecraft (Netty pipeline of the client's Connection)
  │  ConnectionMixin adds PacketSpyHandler right before Minecraft's "packet_handler",
  │  only on the client's own (CLIENTBOUND) connection
  ▼
PacketSpyHandler.channelRead / write            ← network thread, must stay cheap and never throw
  │  PacketspyClient.capture(direction, packet)
  │    - returns at once if no browser is connected
  │    - drops ServerboundMovePlayerPacket if "Player movement" is off
  ▼
PacketSpyServer queue (bounded, 10,000; overflow is counted and reported as "dropped")
  ▼
"PacketSpy Sender" thread                        ← all expensive work happens here
  │  format(): packet id, readable class name (NameTable), mute check,
  │            PacketSerializer → JSON of every field
  │  sends up to 500 packets as one JSON array, then sleeps 25 ms
  ▼
WebSocket :8887  ──►  web/index.html in the browser (served by PacketSpyHttpServer on :8888)
```

Settings changed in the browser (mute, movement) go back over the same WebSocket and are saved to `config/packetspy.json`.

---

## Source map

```
build.gradle            Multi-version build (see "Building"), name table generation, verifyJar, prod test tasks
versions.json           Every supported Minecraft version + which jar ("target") covers it
gradle.properties       Loom/loader versions, mod_version, default target for the IDE
build_release.bat       Builds every target into release/
publish_release.bat     Checks, builds, previews and uploads a release to Modrinth (see "Releasing")
update_modrinth_page.bat  Updates the pictures and text on Modrinth from publish\page.json and page.md
publish/                The Gradle build behind both
check_versions.bat      Builds every target, then compiles + binary-checks it against each of its versions

gradle/JarCheck.groovy  The check behind verifyJar, used by both builds

src/fabric/resources/fabric.mod.json          Mod metadata; ${...} placeholders filled per target by build.gradle
src/client/resources/packetspy.client.mixins.json
src/client/resources/assets/packetspy/lang/en_us.json   Key binding names
src/client/resources/web/index.html            The whole web UI (HTML + CSS + JS, no dependencies)

src/client/java/org/ander507/packetspy/
  mixin/client/ConnectionMixin.java    Injects into Connection.channelActive, adds PacketSpyHandler
  client/PacketspyClient.java          init(), called by both loaders: loads config, starts both servers, F12 key, capture() filter
  client/PacketSpyHandler.java         Netty ChannelDuplexHandler; hands packets to capture(), never throws
  client/PacketSpyServer.java          WebSocket server: queue, sender thread, JSON formatting, origin check, settings messages
  client/PacketSpyHttpServer.java      Serves /web/* from the jar; fills the WebSocket port into index.html
  client/PacketSerializer.java         Reflection: any object → JSON (fields, records, lists, maps), with size limits
  client/ItemTracker.java              Follows items by their hidden IDs: where they are, history, possible duplicates
  client/InventorySnapshot.java        The items you have at one moment, for test recordings
  client/ScreenKey.java                The mark key while a screen is open: once per press, not while typing
  client/PlayerNames.java              Which players a packet is about, for the player filter
  client/NameTable.java                Turns obfuscated names (class_1234, field_5678, comp_9012) into readable ones
  client/PacketSpyConfig.java          Reads/writes config/packetspy.json
  client/McpServer.java                Opt-in MCP server for AI tools (127.0.0.1 only, token, read-only)
  client/McpTools.java                 The MCP tools: overview, search, get packet, problems, item UUIDs
  client/PacketHistory.java            The last 5,000 packets, kept for MCP while it is on

src/fabric/java/.../client/PacketspyFabric.java   Where Fabric starts the mod
src/fabric/java/.../client/Platform.java          Everything shared code needs from the loader; NeoForge has its own copy

neoforge/                                     The NeoForge jars: a Gradle build of its own that also compiles src/client
  src/java/.../client/PacketspyNeoForge.java      Where NeoForge starts the mod (client only)
  src/java/.../client/Platform.java               Same methods as the Fabric one
  src/compat/{mc1.21,mc1.21.10,mc1.21.11,mc26}/   Compat.java per API generation, same methods as the Fabric ones
  src/resources/META-INF/neoforge.mods.toml       Mod metadata

src/fabric/compat/<name>/java/org/ander507/packetspy/client/compat/Compat.java
  One small class per API generation, chosen by the target in versions.json:
  mc1.21    1.21 – 1.21.8    KeyMapping with a String category, KeyBindingHelper, displayClientMessage
  mc1.21.9  1.21.9 – 1.21.10 KeyMapping.Category registered with ResourceLocation
  mc1.21.11 1.21.11          Same, but ResourceLocation is now called Identifier
  mc26      26.x             Fabric's KeyMappingHelper, KeyMapping(name, key, category), sendOverlayMessage
```

---

## Code conventions that matter

* **All Java code uses Mojang's official names** (`Connection`, `Minecraft`, `KeyMapping`, `ServerboundMovePlayerPacket`), for every target. 1.21.x targets are compiled with `loom.officialMojangMappings()`; 26.x is unobfuscated and uses these names natively. Do **not** use Yarn names (`ClientConnection`, `MinecraftClient`, `KeyBinding`).
* Code in `src/client` must not use anything from Fabric or NeoForge. Add a method to both `Platform` classes instead.
* To listen on this PC only, use `PacketspyClient.thisPc()`, never `InetAddress.getLoopbackAddress()`: NeoForge makes Java prefer IPv6, so that is `::1` and the page at 127.0.0.1 would not load.
* Code that differs between Minecraft versions goes in `Compat.java` (one copy per `src/fabric/compat/*` folder, all with the same method signatures). Shared code calls `Compat.registerKey(...)` and `Compat.showOverlayMessage(...)`.
* `PacketSpyHandler` runs on Netty's network thread. Anything that throws there disconnects the player, and anything slow lags the game. Keep it to a quick check plus an enqueue.
* Packets are turned into JSON generically by reflection (`PacketSerializer`), never with per-packet code, so Mojang changing a packet can't break the mod.
* In the web UI, packet data is only ever put on the page with `textContent` / text nodes, never `innerHTML`. Servers control chat, sign and item text.
* `.bat` files must keep Windows (CRLF) line endings.

---

## WebSocket protocol (port 8887)

Only browsers whose `Origin` is this page (`http://127.0.0.1:8888`, `http://localhost:8888`, or a LAN IP of this PC when `allowLanAccess` is on) may connect. Clients without an `Origin` header (scripts) are allowed.

### Mod → browser

On connect, a single config object:
```json
{ "type": "config", "modVersion": "2.6+mc26.4", "minecraft": "26.4.1", "logPlayerMovementPackets": true, "silencedPackets": ["keep_alive"] }
```

Packets arrive in batches (a JSON array):
```jsonc
[
  {
    "type": "packet",
    "direction": "OUT",                        // "IN" = from the server, "OUT" = sent by the client
    "name": "move_player_pos",                 // packet id without "minecraft:", same on every version
    "class": "net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket$PositionAndOnGround",
    "time": 1790959605131,                     // ms since epoch, when the mod captured it
    "me": true,                                // sent by you or about you; left out when not
    "chat": true,                              // only on a bundle that has chat in it
    "players": ["Steve"],                      // other players it is about (at most 200); left out when none
    "data": { "x": -3.5, "y": -60.0, "z": -1.5, "onGround": false }
  },
  { "type": "dropped", "count": 42 }           // packets skipped because the queue was full
]
```
`class` uses Yarn-style names on 1.21.x (from the name table) and Mojang names on 26.x (`net.minecraft.network.protocol.game.ServerboundMovePlayerPacket$Pos`).

`data` limits (in `PacketSerializer`): nesting depth 3, 32 items per list/map, strings cut at 2,000 characters, 2,000 values per packet. `byte[]` shows as `"byte[1234]"`, lambdas as `"<lambda>"`, and the int `-999` as `"-999 (Outside Inventory)"`.

`{ "type": "marker", "id": 3, "time": 1798553510721 }` comes between the packets, where F9 was pressed. The numbers start again when the first page opens.

`items` (when a page connects, then at most twice a second and only after a change), `itemHistory` and `testResult`:

```json
{ "type": "items", "since": 1798553510721, "total": 1, "testFrom": 1798553510900, "items": [
    { "id": "0000000b-...", "key": "antidupe:id", "name": "Diamond Sword", "here": true, "where": "hotbar 6 (slot 41)",
      "lastSeen": 1798553511708, "dupe": { "time": 1798553511708, "where": "...", "now": true } } ] }
{ "type": "itemHistory", "id": "0000000b-...", "events": [{ "time": 1798553511708, "direction": "in", "text": "now in ..." }] }
{ "type": "testResult", "from": 0, "to": 0, "gained": [{ "name": "Stick", "count": 3 }], "lost": [], "changed": [],
  "corrected": [{ "time": 0, "where": "inventory slot 21" }], "onlyInventory": true }
```

### Browser → mod
```json
{ "action": "toggleMovement", "value": false }
{ "action": "silencePacket", "packetName": "keep_alive" }
{ "action": "unsilencePacket", "packetName": "keep_alive" }
{ "action": "getItemHistory", "id": "0000000b-..." }     // answered with itemHistory, to this page only
{ "action": "ignoreItemKey", "key": "antidupe:id" }     // never warn about IDs stored under this key
{ "action": "unignoreItemKey", "key": "antidupe:id" }
{ "action": "setDupeMessages", "value": true }          // possible duplicates in game too
{ "action": "mark" }                                    // same as F9 in game
{ "action": "startTest" }                               // remember which items you have
{ "action": "stopTest" }                                // answered with testResult
{ "action": "setMcp", "value": true }                   // only from a page on this PC
{ "action": "newMcpToken" }                             // only from a page on this PC
```
The config message also has `"mcp": {allowedHere, enabled, running, port, error?, token?}`; `token` is only sent to a page on this PC.
After a change the mod saves the config and broadcasts a new `config` message to every open page.

A muted name matches the packet id, the readable class name (full or simple), or the raw class name.

---

## MCP server for AI tools (opt-in)

Off by default. When it is turned on in the page's settings, the mod serves MCP (Streamable HTTP) at `http://127.0.0.1:8889/mcp`, so Claude Code, Cursor or any other MCP app on this PC can read captured packets. The settings panel shows the setup command:

```
claude mcp add --transport http --scope user packetspy http://127.0.0.1:8889/mcp --header "Authorization: Bearer <token>"
```

* **Who can use it**: it listens on 127.0.0.1 only, even with `allowLanAccess` on. Every request needs `Authorization: Bearer <token>`. Requests with an `Origin` header (web pages) or a `Host` other than 127.0.0.1/localhost (DNS rebinding) get 403. Only a page opened on this PC sees the token or can change the setting.
* **Read-only tools**: `packet_overview`, `search_packets` (text or regex, name, direction, paging by sequence number), `get_packet` (full text restored, byte arrays as hex on request, big packets in 80,000-character pages), `find_problems` (disconnect/kick reasons, values PacketSpy could not read, skipped packets), `item_uuids` (UUIDs in item custom data, recorded as packets arrive, so also from packets no longer kept; a UUID in two slots of one inventory at the same time, or twice in one packet, is flagged as a possible dupe. Slots come from `container_set_content`, `container_set_slot` and `set_player_inventory`). Nothing sends packets or acts in game.
* While it is on, the mod captures packets even with no page open and keeps the last 5,000 (`PacketHistory`). Muted packets are not captured.
* Protocol: answers both `2026-07-28` (no handshake, `server/discover`) and older clients that send `initialize` (`2025-11-25`, `2025-06-18`, `2025-03-26`). JSON responses only; no sessions, no server-to-client stream (GET is 405).
* Items in packet data show as `{"item": "1 minecraft:diamond_sword", "components": "{...}"}` (the item's changes from its defaults, which hold custom data), and item lists are not cut at 32 (up to 128, so a whole inventory shows).

---

## Config: `config/packetspy.json`

| Key | Default | Meaning |
|---|---|---|
| `silencedPackets` | `[]` | Muted packet names |
| `logPlayerMovementPackets` | `true` | Capture `ServerboundMovePlayerPacket` |
| `ignoredItemKeys` | `[]` | Kinds of item ID that never count as a duplicate |
| `dupeMessages` | `false` | Show possible duplicates in game too |
| `httpServerPort` | `8888` | Port of the web page |
| `webSocketPort` | `8887` | Port of the packet stream (filled into the page automatically) |
| `allowLanAccess` | `false` | `false`: only this PC can connect. `true`: listen on all interfaces so a phone on the same network can open the page |
| `mcpEnabled` | `false` | Run the MCP server for AI tools (switch in the web page's settings) |
| `mcpPort` | `8889` | Port of the MCP server, always on 127.0.0.1 |
| `mcpToken` | `""` | Secret AI tools must send; made when MCP is first turned on. Treat it like a password |

A broken file is left untouched and defaults are used for that session; the game does not crash.

---

## Building

Requirements: **JDK 25** as the JDK that runs Gradle (it also compiles the Java 21 jars). Everything else is downloaded by the wrapper.

```bat
build_release.bat                                rem all jars → release\
check_versions.bat                               rem build all, then verify every supported version
gradlew releaseJar -Ptarget=1.21.11              rem one jar → release\
gradlew compileClientJava -Ptarget=26.1-26.2 -Pmc=26.2   rem compile a target against another version in its range
gradlew verifyJar -Ptarget=26.1-26.2 -Pmc=26.2   rem binary check of release\<jar> against that version
```

### `versions.json`

```jsonc
{
  "minecraft": {
    "1.21.4": { "fabric_api": "0.119.4+1.21.4", "yarn": "1.21.4+build.8" },
    "26.2":   { "fabric_api": "0.161.0+26.2" }
  },
  "targets": [
    {
      "name": "1.21-1.21.8",        // jar name: PacketSpy-<mod_version>+mc<name>.jar
      "obfuscated": true,           // true: fabric-loom-remap + Mojang mappings; false: fabric-loom (26.x)
      "java": 21,
      "loader": ">=0.15.11",        // fabricloader dependency written into fabric.mod.json
      "compat": ["mc1.21"],         // folders under src/fabric/compat added to the sources
      "versions": ["1.21", "...", "1.21.8"]   // first = version it is compiled against; range goes into fabric.mod.json
    }
  ]
}
```

`-Ptarget` picks the target (default: `target=` in `gradle.properties`, which is also what the IDE loads). `-Pmc` swaps the Minecraft version used for compiling and testing, but only to one listed in that target.

### Current targets

| Jar | Minecraft | Why a new jar starts here |
|---|---|---|
| `PacketSpy-2.6+mc1.21-1.21.8.jar` | 1.21 – 1.21.8 | |
| `PacketSpy-2.6+mc1.21.9-1.21.10.jar` | 1.21.9 – 1.21.10 | Key bindings use registered `KeyMapping.Category` objects |
| `PacketSpy-2.6+mc1.21.11.jar` | 1.21.11 | Mojang renamed `ResourceLocation` to `Identifier` |
| `PacketSpy-2.6+mc26.1-26.2.jar` | 26.1 – 26.2 | No more obfuscation, Java 25, Fabric API renamed to Mojang names (`KeyMappingHelper`) |
| `PacketSpy-2.6+mc26.3.jar` | 26.3 | GLFW replaced by SDL: key codes changed (`InputConstants.KEY_F12` is 301 before, 69 in 26.3) |
| `PacketSpy-2.6+mc26.4.jar` | 26.4 – 26.4.1 | No code change; built against 26.4's own Minecraft and Fabric API |

### NeoForge

`neoforge/` uses ModDevGradle and is separate because Loom and ModDevGradle would fight over one project. It reads `mod_version` from `gradle.properties` and `neoforge_targets` from `versions.json` (the exact NeoForge version is `neoforge` under `minecraft`).

```bat
gradlew -p neoforge releaseJar -Ptarget=26.3
gradlew -p neoforge verifyJar -Ptarget=1.21-1.21.8 -Pmc=1.21.5
```

The jars are in "Supported versions" (`SUPPORTED_VERSIONS.md`). Notes:
* The game runs with Mojang's names on every version, also 1.21.x, so there is no name table.
* 1.21.10 needs its own jar because the key events changed. 26.x wants `iconFile` in `neoforge.mods.toml` and shows a warning screen at every start for `logoFile`, which 1.21.x uses.
* `verifyJar` also checks NeoForge's own classes.

### Readable names on 1.21.x (name table)

1.21.x jars run against obfuscated ("intermediary") names, so a packet would show as `class_2828` with fields like `comp_1563`. The `generateNameTable` task downloads the Yarn mappings (CC0) for **every version in the target**, keeps only classes (`c`), fields (`f`) and record components (`r`), and writes `packetspy/names.tsv.gz` into the jar (about 400 KB). `NameTable` loads it on first use and rewrites names in class names, field names and `toString()` output. 26.x jars don't need it and don't include it.

### Why `verifyJar` exists

"It compiles against version X" does not prove the jar built against the target's *first* version runs on X: intermediary names can change while the Mojang name stays the same. Example: `Packet.type()` is `method_55846` up to 1.21.3 and `method_65080` from 1.21.4. (`PacketSpyServer` now finds that method by its return type for this reason.) `verifyJar` reads the release jar with ASM and checks that every Minecraft class, method, field and mixin target it uses exists in the version given by `-Pmc`. `check_versions.bat` runs it for every version of every target.

Compile-time constants are a second trap. They are copied into the jar at build time, so a value that changes between versions (like `KEY_F12` in 26.3) needs its own target even though everything compiles and verifies.

### Adding a new Minecraft version

1. Add it under `minecraft` in `versions.json` with its Fabric API version (and Yarn build if it's obfuscated). Latest versions: <https://fabricmc.net/develop>, <https://meta.fabricmc.net/v2/versions/game>.
2. Add it to the newest target's `versions` list and run `check_versions.bat`.
3. If it fails, create a new target for it. If an API changed, copy the nearest `src/fabric/compat/*` folder, fix `Compat.java` there, and point the new target's `compat` at it.
4. Run `build_release.bat` and test in game (below).

---

## Testing

Testing means unit tests for the item and player tracking (`gradlew test`), compile and binary checks (`check_versions.bat`) and running the real game.

* **Dev environment:** `gradlew runClient` (Minecraft with readable Mojang names, so the name table isn't used).
* **NeoForge:** put the jar in the `mods` folder of a NeoForge game. The game runs with the same names in development and for players.
* **Real game (production names):** Loom's production run tasks, in two terminals:
  ```bat
  gradlew prodServer -Ptarget=1.21-1.21.8 -Pmc=1.21.8
  gradlew prodClient -Ptarget=1.21-1.21.8 -Pmc=1.21.8 -Pjoin=localhost:25565
  ```
  The server runs in `run/prod-server-<mc>/`. Set `online-mode=false` and `white-list=false` in its `server.properties` (26.3 servers turn the whitelist on by default) and `eula=true` in `eula.txt`. `-PmodJar=path\to\jar` runs another PacketSpy jar instead of the one just built, for example an older release.
* Then open `http://127.0.0.1:8888`, or connect a script to `ws://127.0.0.1:8887` and count the packets.

Already verified: multiplayer capture on 1.21.3, 1.21.8, 1.21.10, 1.21.11 and 26.2, with readable names and foreign origins rejected; singleplayer capture on 26.4.1; the player filter with two extra (simulated) players in a real world on 1.21.8 and 26.4.1. For 2.6 also the release jars on NeoForge 1.21.1 (with a second player) and 26.3, both on a server without the mod. `verifyJar` passes for all 19 versions.

---

## Releasing

1. Set `mod_version` in `gradle.properties`, remove "(in progress)" from that version in `CHANGELOG.md`, and commit.
2. Run `publish_release.bat`. It stops if something is uncommitted, the changelog section is missing or the token is not set. Then it tests, builds and checks every jar, shows what it would upload, and uploads only after you type the version number.
3. For new pictures or page text, change `publish/page.json` (summary and gallery) and `publish/page.md` (description), then run `update_modrinth_page.bat`. It shows what would change and does it after you type `yes`.

**Token:** make one at <https://modrinth.com/settings/pats> with Read projects, Create versions and Read versions, plus Write projects and Write versions for the page, and store it as the user environment variable `MODRINTH_TOKEN`. Never put it in a file here or on a command line. Modrinth can't say beforehand whether such a token still works, so a wrong or expired one only shows at the first upload, before anything is sent.

**If it stops halfway:** `gradlew -p publish upload -PconfirmUpload=<version>` uploads what is missing without building again. Version numbers that are already on Modrinth are skipped.

**The page:** gallery images that are not in `page.json` are removed from Modrinth, after the new ones are there. The page as it was, with the removed images, is saved in `publish/build/page-backup/` first. Images are compared by content (Modrinth names them after their SHA-1). `add_fabric_api_to` lists old versions that should get Fabric API as a required dependency.

How it works: `publish/` is a small Gradle build with one project per jar in `versions.json`, using Modrinth's Minotaur plugin. Fabric jars get Fabric API as a required dependency, NeoForge jars get none. `"type": "beta"` on a target in `versions.json` uploads it as a beta. `gradlew -p publish preview` shows the list without sending anything, and `-PtestApi=http://127.0.0.1:<port>/v2` sends to a stand-in on this PC.

---

## Web UI (`src/client/resources/web/index.html`)

One self-contained file: no frameworks, no web fonts, no network requests besides the WebSocket. `PacketSpyHttpServer` replaces `__PACKETSPY_WS_PORT__` with the configured port when serving it.

* **Virtual list.** Only the rows on screen exist in the page (about 230 elements total at the 5,000-packet cap, instead of one element tree per packet). Rows are reused while scrolling; clicks are handled once on the list (`#rows`).
* **State** lives in `state`: `packets` (newest last, capped at `MAX_PACKETS = 5000`), `view` (packets passing filters), `sorted`/`groups` (type views), `filter`, `selected`, `follow` (stick to newest).
* **Sorting** (`#sort`):
  * `bottom` / `top`: by time, live.
  * `name` / `common`: one row per packet type (direction + name) with totals; click a type to list its packets. Rebuilt at most once a second, and not while the mouse is over the list, so rows don't move under the pointer.
* **Group repeats.** An identical packet (same direction, name and data) right after the previous one increases its `×N` counter instead of adding a row. **Known bug:** this has not grouped anything since 2.4, because `addPacket` compares `in` with `IN`.
* **Categories** come from regex rules on the packet id (`CATEGORY_RULES`, first match wins): Player, Entities, World, Inventory, Chat, Connection, Other.
* **Waveform.** 120 buckets of 500 ms on a canvas: incoming drawn up, outgoing drawn down, square-root scale. It keeps showing traffic while the list is paused.
* **Search** looks at names and class names, or with **Inside packets** also at the packet data (`searchText`, made on first use and kept on the packet). JSON escapes are removed from both sides, so typed text and text copied from the details panel both match. Text the mod shortened is only searched up to the cut until it is loaded; the status line says so.
* **Marks** are entries in `state.packets` with `mark: true`, so they scroll, drop off and save with the packets. They ignore every filter except time, are left out of the two type orders, and are not counted as packets (`packetCount`).
* **Saved captures** (`toCapture`, `parseCapture`). File: `{ "format": "packetspy-capture", "version": 1, "modVersion", "minecraft", "exported", "markers": [{ "time", "name", "at" }], "packets": [{ "time", "direction", "name", "class", "data", "count", "me", "players", "chat", "shortened" }] }`; `count` to `shortened` are left out when they have nothing to say. `at` is how many packets come before the mark. `shortened` lists the values (`text` or `bytes`) that are not complete in the file. Raise `CAPTURE_VERSION` when an older page would read a new file wrong. A file can come from anyone: every field is checked, at most 100 MB and 200,000 packets, and nothing in it is ever used as HTML or to ask the game for data. While a capture is open `state.packets` is the file and `live.packets` keeps collecting; muted packets are not hidden in a capture.
* **Items tab** (`#items`). `ItemTracker` does the work, the page only shows it. The server sends nothing back after a click it agrees with, so the tracker follows your clicks and drops as well; without that every moved item would look like a duplicate. It compares slots of one container only (an open chest shows your inventory a second time), waits 500 ms when the two slots came in separate packets (the server fills the new slot before it empties the old one), and allows for split stacks. When it cannot tell where an item went, it says so and never warns. Muted inventory packets still reach it. `src/test/resources/items-*.jsonl` are recordings of a real game used by the tests.
* **Player filter** (`#player`). The mod decides who a packet is about (`PlayerNames`) and sends `me` and `players` with it; the page only filters on them. Entity ids come from the game once a second and from the packets themselves. Only the packets listed in `ENTITY_FIELDS` are looked at, with the field names of both Yarn and Mojang, so an unrelated `id` is never mistaken for a player. A `login` packet or a new connection clears everything, because ids start over. `system_chat` counts when it contains a known player's name as a whole word. Limits: the "joined the game" line of a player is not matched, because it arrives before the server says who they are; many packets (blocks, sounds) don't say who caused them. Unit tests: `gradlew test`.
* **Details panel.** Builds highlighted JSON from text nodes, with Copy JSON (falls back to `execCommand` on non-secure LAN pages) and Mute.
* **Saved in `localStorage`:** `packetspy.theme`, `packetspy.stack`, `packetspy.cat`, `packetspy.sort`, `packetspy.inside`.
* **Theme colors:** CSS variables on `:root`. Dark is the default; light is set by `data-theme="light"` or by the system setting when the theme is `system`. Color only ever means direction (`--in` cyan, `--out` orange).
* **Keyboard:** `/` focuses search, `Esc` closes settings/details, ↑/↓ move through packets when the list has focus.

---

## Installing (players)

1. Install Fabric Loader and Fabric API, or NeoForge, for your Minecraft version.
2. Download the matching jar from [Modrinth](https://modrinth.com/mod/packet-spy/versions) (NeoForge jars have `neoforge` in the name; your own builds are in `release\`) and put it in `.minecraft/mods` (see `SUPPORTED_VERSIONS.md`; a wrong jar is refused with a clear message).
3. Start the game and press **F12**.

To view from a phone on the same network, set `"allowLanAccess": true` in `config/packetspy.json`, restart, and open the address printed in the game log (`>> Mobile : http://192.168.x.x:8888`).

---

## License and credits

* **Code:** MIT, see `LICENSE.txt`.
* **Icon and screenshots** (`src/client/resources/assets/packetspy/icon.png`, `screenshots/`): © Ander507, all rights reserved. They are not covered by the MIT license.
* **[Java-WebSocket](https://github.com/TooTallNate/Java-WebSocket)** by Nathan Rajlich, MIT. Bundled in the jar; its license is included as `META-INF/licenses/Java-WebSocket-LICENSE.txt`.
* **[Yarn](https://github.com/FabricMC/yarn)** mappings (CC0) are used at build time to create the readable-name table in the 1.21.x jars.
* **How it was made:** idea, direction and testing by Ander507; most of the code was written with an AI assistant (Claude). This is also disclosed on the Modrinth page.
