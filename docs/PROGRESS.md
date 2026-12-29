# Progress: PacketSpy 2.6 (branch `packetspy-2.6`)

Last updated 2026-12-29. Design: `docs/superpowers/specs/2026-12-29-packetspy-2.6-design.md`. Plan: `docs/superpowers/plans/2026-12-29-packetspy-2.6.md`. Not pushed.

* **Task 1 done: 26.4 and 26.4.1.** Target `26.4` (compat `mc26`), Loom 1.20.2, Gradle 9.9.4, Loader 0.20.1. All 19 versions compile and pass `verifyJar`. `KEY_F9` (66) and `KEY_F12` (69) are the same in 26.3, 26.4 and 26.4.1. Real game on 26.4.1: singleplayer capture works, 64 packet types in both directions.
* Not checked: multiplayer on 26.4.1; the older versions in the real game since the build tool update.
* **Task 2 done: search inside packets.** The switch is called **Inside packets** (the plan said Names / Everything). Checked on live 26.4.1 packets and with made-up ones: item, custom data ID, chat, regex, bad regex, new packets during a search, text loaded later, 5,000 packets of 19 KB (under 50 ms), phone width.
* **Task 3 done: player filter.** `PlayerNames` (mod) matches packets to players and sends `me` / `players`; the page has a Player menu, names on rows and in the details. It reads the packet's own fields, not the JSON from the plan's sketch: the JSON is cut at 32 list items, so big `remove_entities` lists would lose players. First unit tests in the project: `gradlew test` (14). Checked in the real game on 1.21.8 and 26.4.1 with two simulated players in a singleplayer world: joined before the page opened, joined later, move, damage, chat, and on 1.21.8 also ride, leave and a second world (nothing leaked).
* Not checked for Task 3: a real server with real second clients, and proxies (BungeeCord/Velocity). Gear changes (`set_equipment`) are only covered by a unit test, the simulated players did not send any.
* **Task 4 done: Items tab.** `ItemTracker` and `InventorySnapshot` (mod), tab, warnings, history and test recording (page). 21 new tests, two of them replay recordings of a real game. All 19 versions compile and pass `verifyJar`. Real game on 26.4.1 and 1.21.8: the real duplicate is flagged; moving, swapping, splitting, chests, F and player heads are not; test recording, server correction, ignore and muted packets work. In-game message seen on 26.4.1, page checked on a desktop and a phone size.
* Different from the plan: clicks and drops are followed too (the server does not confirm them), a warning waits 500 ms when the slots came in separate packets, and only IDs in an item's custom data count.
* Known limits of Task 4: if the page is opened mid-game and you drop an item before changing hotbar slot, the hotbar is forgotten until the server sends it again (no false warning). Modded containers whose window is not 9 to 54 slots plus the inventory are forgotten when closed. Not checked: a real server with an anti-dupe plugin, creative mode, and versions other than the two above in a real game. The shorter in-game text was only compiled, not looked at again.
* **Task 5 done: save and open captures.** All in the page, plus `modVersion`, `minecraft` and `chat` (bundles) from the mod. Export is now **Save / Open**. Checked with a real 26.4.1 game: a saved file opens to the same 425 packets, chat and `/login` are left out by default, live packets keep collecting, the capture stays open when the game closes. Checked with made-up files: cut off, other formats, version 2, over 100 MB, wrong fields, 50,000 levels deep, HTML in names, 100,000 packets (0.2 s). All 19 versions compile and pass `verifyJar`.
* Not checked for Task 5: a bundle with chat in it from a real server, the browser's own file window (the test handed the files over from code), and Firefox or Safari.
* `markers` is saved as an empty list and read by `parseCapture`, ready for Task 6.
* **Task 6 done: F9 marks.** `Compat.onScreenKey` (Fabric screen events) and `ScreenKey`; `mark` on the page. Real game on 26.4.1 and 1.21.8: works in the world, chest, inventory and an empty anvil, once per press; nothing in chat or while the anvil's name box is active. With a window open the message is hidden behind it, so there is also a soft click only you hear. Rename, search, text and capture files checked in the browser. All 19 versions compile and pass `verifyJar`.
* Not checked for Task 6: signs, books, the recipe book search with a letter as the key, and the sound by ear. If the key is set to a mouse button it only works while no window is open.
* `SimpleSoundInstance.forUI` and `SoundManager.play` differ between versions (1.21.6, 26.4); `LocalPlayer.playSound` is the same everywhere.
* **Found, not fixed: "Group repeats" never groups** (since 2.4). `addPacket` in `index.html` compares `last.dir` (`in`) with `m.direction` (`IN`). Ask the owner first: it is on by default, so fixing it changes how the list looks.
* **Changed by the owner (2026-12-29): 2.6 waits for NeoForge, Minecraft 1.21 to newest**, and both loaders are released together. The plan is updated: NeoForge is now Task 7, the upload script Task 8, the release Task 9.
* **Task 7 done: NeoForge, 13 versions in 6 jars** (`neoforge/`, own Gradle build; see "NeoForge" in README). Fabric code moved to `src/fabric/`; shared code only calls `Platform` and `Compat`.
* Checked: `check_versions.bat` for all 19 Fabric and 13 NeoForge versions; every NeoForge jar in a real game joined to a real server (1.21.1, 1.21.8, 1.21.10, 1.21.11, 26.2, 26.3 on a server without the mod, 26.4.1) and 1.21.8 in singleplayer: page, tooltip, F9 everywhere, Items tab with a possible duplicate. Fabric in a real game on 1.21.8 and 26.4.1 after the split.
* Two things only the real game showed: NeoForge makes Java prefer IPv6, so the page didn't load until the servers were tied to 127.0.0.1 (`thisPc()`); and 26.x shows a warning screen at start for `logoFile`.
* Not checked for Task 7: a second player, other mods installed next to it, the AI tools (MCP), the NeoForge launcher install (tests used NeoForge's development launcher with the real jar in `mods`), pressing F12 itself.
* **Task 8 done: `publish_release.bat`** uploads both loaders (see "Releasing" in README). Tested in a copy with version 2.6 and small stand-in jars, against a stand-in Modrinth on this PC: every stop condition, refused token, failure halfway, running again, and what is sent for all 12 jars. Nothing was sent to the real Modrinth.
* Not checked for Task 8: a real upload, the owner's token, and the whole script with the real build in one go (the stand-in run skipped `check_versions.bat`, which passed on its own in Task 7).
* A token that may only read projects and create versions can't be checked before the first upload: Modrinth answers public pages even with a wrong one.
* **Task 9 done: 2.6 is ready to upload.** `mod_version` is 2.6, all 12 jars are built in `release\`.
* Checked for 2.6: unit tests, `check_versions.bat` (12 jars, 32 versions), and the real game on NeoForge 26.3 and 1.21.1 (the release jars, the second with another player for the player filter) and Fabric 26.4.1 and 1.21.8 (the same code, built with the test steps in it).
* New pictures are in `screenshots/2.6/`, the text for the Modrinth page in `publish/page.md` and `page.json`.
* Fabric API: the jars accept any version (`"fabric-api": "*"`) and Modrinth lists the project, not one version, so launchers can pick the one for the player's Minecraft. Don't pin a version there.
* **2.6 is on Modrinth** (2026-12-29, 12 versions, uploaded by the owner with `publish_release.bat`).
* `update_modrinth_page.bat` updates the gallery, the text and Fabric API on the 2.5 versions. Tested against a stand-in copy of the page (stopping, refused token, failure halfway, running again) and run for real on 2026-12-29: the page has the 2.6 pictures and text, and 2.5 requires Fabric API. Modrinth shows changes after a short delay, so the first run can stop before it removes old images; running it again finishes it.
* The branch is merged into `master`. The player docs are on ander507.dev (repository `ander507-studio`, `content/docs/packetspy/`).
* **Testing without touching the PC:** a throwaway copy with `fabric-client-gametest-api-v1` (in `implementation` and `productionRuntimeMods`), `-Dfabric.client.gametest` and a `fabric-client-gametest` entrypoint can create a world and run commands from code, with `prodClient`. Use this instead of clicking in the game. A second player: `new ServerPlayer` + `Connection` in an `EmbeddedChannel` + `PlayerList.placeNewPlayer`; older versions then also need `-Dfabric.client.gametest.disableNetworkSynchronizer=true`. `--quickPlaySingleplayer` with the 1.21.8 world stopped before loading it.
* Found: the 2.5 versions on Modrinth (`packet-spy`) don't list Fabric API as a required dependency, the 2.4 ones do. The owner has to fix that on the site.
* `gradlew build` does not refresh `release\`: run `releaseJar` before `verifyJar`, or it checks an old jar. All 19 versions pass with the Task 3 jars.

---

# Progress: full text of long packet values

Last updated 2026-12-13. Committed on `master` on top of the merged PR Ander507/PacketSpy#1 (deep inspection, merge `2f47ad2`). Not pushed. `master` was reset to `9939b09` on 2026-12-13 before this; the 2.5 AI-helper commits are still reachable at `44b806f`.

## Problem (GitHub issue)
Long text in a packet (e.g. a `show_dialog` body of 571,667 chars) was cut to 2,000 chars by `PacketSerializer` before it reached the page, so the details view, Copy JSON and Export all showed `... (N chars)`.

## Fix
* `FullTextStore` (new): keeps the full text of every shortened value, about 32 million chars in total, oldest dropped first; cleared when the last page disconnects.
* `PacketSerializer.serialize(packet, store)` returns `Result(data, cuts)`; each cut is `{id, length, path}` (keys and list indexes from the root of `data`). Map keys are not kept.
* `PacketSpyServer`: packet messages carry `cuts`; new action `getFullText {req, ids}` answers `{type: "fullText", req, texts: {id: text|null}}` (at most 10,000 ids per request).
* `index.html`: details panel shows "A long value is shortened here" plus a **Show full text** button; Copy JSON and Export load the full text first and say when some text is no longer kept.

## Follow-up: bytes and auto-load
* Byte arrays (`byte[]` fields: chunk/light data, map pixels, mod packets) are kept in a second `FullTextStore` (16 MB, apart so chunk data can't push out text); cuts with `"kind": "bytes"`; `getFullText` also takes `bytes: [ids]` and answers base64. Page: "Show bytes", a hex dump view (first 1 MB per array) and a JSON view with the bytes as hex.
* Not covered: unknown plugin-channel data. The game itself drops those bytes (`DiscardedPayload` keeps only the channel id) before PacketSpy sees the packet; getting them would mean reading the raw network stream.
* Full text up to 100,000 chars in total loads by itself when a packet is opened; bigger values keep the button.

## Follow-up: item data in tooltips
* `ItemTooltip` (Fabric `ItemTooltipCallback`) shows UUIDs found in an item's custom data (`ItemDataScan`: text UUIDs and the four-int form, with the key they sit under); F3+H also shows the custom data. Setting `itemTooltips` (default on) and a switch in the web page.
* `ItemStack.get(component)` is looked up by name at startup: `get` (26.x), `method_58694` (1.21.5+), `method_57824` (1.21-1.21.4), confirmed from the Yarn mappings; never by shape (`remove` has the same one).
* Checked: `check_versions.bat` all 17 versions OK; real game start (`prodClient`, title screen) logs the right name on 1.21.4, 1.21.8 and 26.3. Not checked: hovering an item with custom data in game.

## Follow-up: MCP server for AI tools (opt-in)
* `McpServer` (Streamable HTTP on 127.0.0.1:`mcpPort`, default 8889, path `/mcp`), `McpTools` (five read-only tools), `PacketHistory` (last 5,000 packet messages, kept while MCP is on). Config `mcpEnabled` (default off), `mcpPort`, `mcpToken` (made on first use). README section "MCP server for AI tools" has the details.
* Security: loopback only; Bearer token compared in constant time; any `Origin` header or a foreign `Host` gets 403; only a WebSocket client on a loopback address gets the token in its config message or may send `setMcp` / `newMcpToken`. The config load error no longer logs the exception message (it could quote the file, which holds the token).
* `PacketspyClient.capture()` now runs while a page is open OR MCP is on (`PacketSpyServer.isCapturing()`); the stores are kept while MCP is on.
* `PacketSerializer`: `ItemStack` becomes `{item, components}` (components = `getComponentsPatch()` toString, cut like other text), DFU `Pair` becomes `[first, second]` (equipment), lists of items show up to 128 entries instead of 32.
* Page: "AI tools (MCP)" section in settings: switch, status, Claude Code command and Cursor `mcp.json` with copy buttons, New token.
* Checked: official MCP Python SDK 2.0.0 as client against the real classes with fake packets, in both modes (2026-07-28 and the legacy `initialize` handshake): every tool, paging, include_bytes, bad arguments as isError, unknown tool as error. curl: no/wrong token 401, Origin 403, foreign Host 403, GET 405, bad version 400 (-32022), header mismatch 400 (-32020), notification 202, unknown method 404 (new protocol). The LAN address refuses the connection. Serializer stand-in check: 46 inventory slots, components and cut paths, equipment pairs, other lists still cut at 32; the earlier cut checks still pass. Page in the browser against a stand-in server: all panel states. `check_versions.bat`: see below.
* Real game (1.21.8 `prodServer` + `prodClient`, a test datapack in the ignored `run/` folder gives two swords with the same `antidupe:id` int array and an apple with a text UUID): the MCP server starts, the SDK client reads it, `item_uuids` reports "in container 0 slots 36, 37 at the same time". Found there: a busy area filled the 5,000 packets in 5 seconds, so `item_uuids` now records UUIDs as packets arrive (`PacketHistory` listener -> `McpTools.record`, up to 10,000 UUIDs) instead of scanning the kept packets; and the two swords came in separate `container_set_slot` packets, so slots are now tracked per container ("same packet" alone missed it; a move to another slot is not flagged).
* Not checked: Claude Code or Cursor as the client (only the official Python SDK), 26.x in a real game (field names `containerId`/`itemStack` tested only with fake packets), a real plugin server.

## Verified
* `gradlew build` (default target) passes.
* Scratch Java check (not in the repo, there is no test setup on this commit): all checks pass with deep inspection off (4 values cut at 2,000) and on (1 value cut at 8,000): paths for fields, lists, maps and toString values; store eviction.
* Page against a stand-in WebSocket server in the built-in browser: Show full text, Copy JSON and Export all return the full 571k text; a dropped id shows the "no longer kept" note; no console errors.

## Not done
* Not tested in the real game, and not built for the other versions (`check_versions.bat`).
* Still capped: depth, list length and node count (raised by the deep inspection switch from PR #1).

## Release 2.5 (prepared 2026-12-13)
* `mod_version=2.5`, CHANGELOG section "Version 2.5 - Full Data and AI Tools", jar names in README and SUPPORTED_VERSIONS updated. Commit `37dfaa8`, not pushed yet when written.
* `build_release.bat` built the five jars into `release\` (ignored by git): `PacketSpy-2.5+mc1.21-1.21.8.jar`, `...mc1.21.9-1.21.10.jar`, `...mc1.21.11.jar`, `...mc26.1-26.2.jar`, `...mc26.3.jar`; each checked for version, Minecraft range and the new classes.
* Next (owner): upload to Modrinth, one version per jar (Fabric, Fabric API required, the game versions from `versions.json`), changelog from CHANGELOG.md.
* Note: the dropped AI-helper work (`44b806f`) also used 2.5; it was never on `master` after the reset.

