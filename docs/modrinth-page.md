# Modrinth page for 2.6

Changed by hand on Modrinth, after the upload. Everything below the line goes in the description.

**Summary:** A client-side mod for Fabric and NeoForge that shows Minecraft's network packets live on a simple web page.

**Gallery** (`screenshots/2.6/`, all taken in the real game with test names):

| File | Title |
|---|---|
| `1-items-duplicate.png` (featured) | Item tracking with a possible duplicate |
| `2-tooltip.png` | Hidden item ID in the tooltip |
| `3-player-filter.png` | Packets about one player |
| `4-search-inside.png` | Search inside packets |
| `5-test-recording.png` | What changed during a test |

Remove "Live packet view", "Sort by packet type" and "Filter and light theme": they show the old page. "Works on your phone" is also the old page, but nothing new replaces it yet.

---

PacketSpy shows the network packets your Minecraft client sends and receives, live, on a web page on your own computer.

Press **F12** in game to open the page. Search and filter packets, open one to see everything in it, and save what you found. It works in singleplayer and multiplayer, and the server does not need it.

PacketSpy only looks. It never sends, changes, delays or blocks packets.

### Features

- **Live view** of incoming and outgoing packets, with every field as readable JSON
- **Search inside packets** for any item, player name, chat text or number
- **Filter** by direction, category, packet type and player
- **Items tab**: item tracking and possible duplicate detection for items with a hidden ID, with the history of each item
- **Test recording**: see what you gained and lost, and which slots the server corrected
- **Hidden item IDs in tooltips**
- **Save and open captures**, to look at them later or share them
- **Mark a moment** with F9 and find it again in the list
- **AI tools (MCP)**: let an AI app on your computer read the captured packets. Off by default
- Mute noisy packets, dark and light theme, and view it from your phone if you allow it

F9 and F12 can be changed in Controls.

### Which file do I need?

- **Fabric**: Minecraft 1.21–1.21.11 and 26.1–26.4.1. Also install [Fabric API](https://modrinth.com/mod/fabric-api) for the same Minecraft version.
- **NeoForge**: Minecraft 1.21, 1.21.1, 1.21.3, 1.21.4, 1.21.5, 1.21.8, 1.21.10, 1.21.11, 26.1.2, 26.2, 26.3, and 26.4–26.4.1 (beta). Nothing else is needed.

### Privacy

The page runs on your own computer, and other devices can't open it unless you turn that on. Packets can contain chat, commands, coordinates and player names, so look through a capture before you share it.
