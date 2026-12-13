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
* Next planned: an opt-in MCP server in the mod (localhost + token, read-only tools: search/list/get packets, stats, errors, item UUIDs with duplicates).

## Verified
* `gradlew build` (default target) passes.
* Scratch Java check (not in the repo, there is no test setup on this commit): all checks pass with deep inspection off (4 values cut at 2,000) and on (1 value cut at 8,000): paths for fields, lists, maps and toString values; store eviction.
* Page against a stand-in WebSocket server in the built-in browser: Show full text, Copy JSON and Export all return the full 571k text; a dropped id shows the "no longer kept" note; no console errors.

## Not done
* Not tested in the real game, and not built for the other versions (`check_versions.bat`).
* Still capped: depth, list length and node count (raised by the deep inspection switch from PR #1).
