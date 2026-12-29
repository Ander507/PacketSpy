# Changelog

## Version 2.6 - NeoForge, Item Tracking and Captures

### New
*   **Minecraft 26.4 and 26.4.1**.
*   **NeoForge**, with everything the Fabric version has: Minecraft 1.21, 1.21.1, 1.21.3, 1.21.4, 1.21.5, 1.21.8, 1.21.10, 1.21.11, 26.1.2, 26.2 and 26.3. Also 26.4 and 26.4.1, where NeoForge itself is still in beta. Download the jar with `neoforge` in its name.
*   **Search inside packets**: turn on **Inside packets** next to the search box to find any item, player name, chat text or number in the packet data, not just packet names.
*   **Filter by player**: the new **Player** menu shows only packets about you, or about one other player. Every packet also shows who it is about.
    *   What other players send goes to the server, never to your game. You see what the server tells you about them: moving, gear, effects, chat, joining and leaving. Players far away show very little.
*   **Items tab**: item tracking and duplicate detection for items with a hidden ID (many server plugins add one). It shows where each item is, where it has been, and when the server put a slot back after your click.
    *   **Possible duplicate** warnings when two slots hold the same ID. Moving items, splitting stacks and opening chests do not set it off. If a plugin puts one ID on many items, choose **Ignore this kind of ID**. Switch on Settings > Duplicate warnings in game to see them while you play.
    *   **Test recording**: press Start test, move your items, press Stop test. You see what you gained and lost, which slots the server corrected, and can show only the packets from that time. This works for every item, with or without an ID.
    *   Tracking starts when you open the page (or have the AI tools on) and only knows what the server has sent since then.
*   **Save and open captures**: **Save / Open** (was Export) saves the packets shown as a capture file (`.packetspy.json`) that you or someone else can open again, with search, filters and sorting. Open one with the button or drop it on the page. New packets are still collected; **Back to live** shows them.
    *   **Leave out chat and commands** is on by default for capture files, because commands can hold passwords. The file can still show coordinates, player names and your inventory, so look before you share it.
    *   Saving as text works as before.
*   **Mark a moment**: press **F9** in game (also with a chest or shop open) or **Mark** on the page to add a line such as "Mark 3" to the packet list. Click it to give it a name. Marks are saved in capture files. The key can be changed in Controls, and does nothing while you type in a text box.

### Changed
*   The `item_uuids` AI tool uses the same tracking: it no longer reports items you moved yourself, and only reads IDs from an item's custom data (so the player on a head is not an item ID).

## Version 2.5 - Full Data and AI Tools

### New
*   **See the whole packet**: long text (dialogs, books, big chat messages) is no longer cut at 2,000 characters. Open a packet and click **Show full text**; up to 100,000 characters load by themselves. Copy JSON and Export now contain the full text too.
*   **Byte data viewer**: byte arrays (map pixels, chunk data) can be shown as a hex dump, or as hex inside the JSON.
*   **Item UUIDs in tooltips**: in game, an item's tooltip shows the UUIDs plugins store in its hidden custom data (anti-dupe IDs and similar). F3+H also shows the custom data itself. Switch: Settings > Item data in tooltips.
*   **Item details in packets**: items now show their components (custom name, enchantments, custom data) instead of just `1 minecraft:diamond_sword`, whole inventories are shown instead of the first 32 slots, and equipment shows as slot + item.
*   **Deep inspection** (contributed by johnaqu1no): show nested data such as bundles and entity metadata in full. Off by default because busy servers send much more data with it.
*   **AI tools (MCP), opt-in**: let Claude Code, Cursor or other MCP apps on your PC read the captured packets: search packets, read one in full, list kick reasons and unreadable data, and find item UUIDs that sit in two inventory slots at once (possible duplicated items). Off by default; turn it on in Settings > AI tools, which shows the setup command to copy.
    *   Only reachable from your own PC, needs a secret token, and websites cannot use it. It can only read packets: it cannot send packets or do anything in game.
    *   The packet data the AI reads is sent to that AI's provider, so only turn it on when you want that.

## Version 2.4 - Multi-Version Update

### New
*   **Minecraft 1.21 to 26.3**: one jar per version range, see `SUPPORTED_VERSIONS.md`.
*   **Redesigned web UI**: live traffic waveform, details panel with highlighted JSON and Copy JSON, settings panel, works offline (no web fonts) and on phones.
*   **Sorting**: newest at bottom or top, or grouped by packet type (A–Z or most common first) with totals; click a type to see its packets.
*   **Low memory**: only the rows on screen exist in the page (about 230 elements instead of 40,000 at 5,000 packets).
*   **Readable names in the real game**: packets show as `move_player_pos` with fields like `x`, `y`, `onGround` instead of `class_2828` / `comp_1563`. Works offline, no StackDeobf needed.
*   Web UI language entries for the F12 key binding.
*   `allowLanAccess` option in `config/packetspy.json` for viewing on a phone.

### Fixed
*   Packet names were obfuscated (`class_2743`) outside the dev environment, which made multiplayer look broken.
*   The movement toggle did nothing in the real game.
*   Singleplayer logged every packet twice with swapped directions.
*   The mod claimed to support 1.21.9+ but crashed there (key binding changes).
*   Web UI: server-controlled text (chat, signs, item names) could run as HTML/JS.
*   Any website, or anyone on your network, could connect to the WebSocket and read your packets.
*   A broken `packetspy.json` crashed the game on start.
*   Thread-safety issue with the silenced packet list.
*   "STACK: OFF" merged packets with different data.
*   The web UI ignored the configured WebSocket port.
*   Busy servers could lag the game: packets are now serialized off the network thread, sent in batches, and skipped entirely while no browser is open.
*   The servers are shut down when the game closes; the license file is now included in the jar.

## Version 2.0 - The "Terminal" Update

This is the first major release of the revamped PacketSpy, designed for Minecraft 1.21.x.

### New Features
*   **Web Interface V2.0**: Completely redesigned "Dark Terminal" UI for a better hacking feel.
*   **Real-Time Monitoring**: Watch packets fly by in real-time on `http://localhost:8887`.
*   **Silence Packets**: Added a `[X]` button next to packets to instantly silence them. Manage silenced packets via the "SILENCED" menu.
*   **Smart Filtering**:
    *   Toggle "Movement" packets on/off to reduce spam.
    *   Filter by category: Player, Interface, Entities, World, Misc.
    *   Regex search support.
*   **Export**: Easily export currently visible packets to a text file for analysis.
*   **Multi-Version Support**: Built to work across the entire 1.21.x family (1.21.0 to 1.21.11).

### Technical
*   Injects into `ClientConnection` for robust packet interception.
*   Uses `Java-WebSocket` for the backend server.
*   Configuration saved to `config/packetspy.json`.

