# Supported Minecraft Versions

PacketSpy is built as one jar per range of Minecraft versions. Pick the jar whose name covers your version:

| Jar | Minecraft versions | Java |
|-----|--------------------|------|
| `PacketSpy-2.6+mc1.21-1.21.8.jar` | 1.21, 1.21.1, 1.21.2, 1.21.3, 1.21.4, 1.21.5, 1.21.6, 1.21.7, 1.21.8 | 21+ |
| `PacketSpy-2.6+mc1.21.9-1.21.10.jar` | 1.21.9, 1.21.10 | 21+ |
| `PacketSpy-2.6+mc1.21.11.jar` | 1.21.11 | 21+ |
| `PacketSpy-2.6+mc26.1-26.2.jar` | 26.1, 26.1.1, 26.1.2, 26.2 | 25+ |
| `PacketSpy-2.6+mc26.3.jar` | 26.3 | 25+ |
| `PacketSpy-2.6+mc26.4.jar` (from 2.6) | 26.4, 26.4.1 | 25+ |

These jars need Fabric Loader and Fabric API. Use the Fabric API made for your exact Minecraft version (for example `0.119.4+1.21.4` on 1.21.4); PacketSpy accepts any of them, and launchers that install dependencies from Modrinth can pick the right one.

## NeoForge (from 2.6)

| Jar | Minecraft versions | Java |
|-----|--------------------|------|
| `PacketSpy-2.6+mc1.21-1.21.8-neoforge.jar` | 1.21, 1.21.1, 1.21.3, 1.21.4, 1.21.5, 1.21.8 | 21+ |
| `PacketSpy-2.6+mc1.21.10-neoforge.jar` | 1.21.10 | 21+ |
| `PacketSpy-2.6+mc1.21.11-neoforge.jar` | 1.21.11 | 21+ |
| `PacketSpy-2.6+mc26.1.2-26.2-neoforge.jar` | 26.1.2, 26.2 | 25+ |
| `PacketSpy-2.6+mc26.3-neoforge.jar` | 26.3 | 25+ |
| `PacketSpy-2.6+mc26.4-neoforge.jar` | 26.4, 26.4.1 (NeoForge is in beta there) | 25+ |

These need only NeoForge. Left out because NeoForge only ever had beta versions for them: 1.21.2, 1.21.6, 1.21.7, 1.21.9, 26.1 and 26.1.1.

Each jar refuses to load on a version it was not built for, so the game tells you if you picked the wrong one.

## Why several jars?

A new jar starts wherever the code had to change:

* **1.21.9** – key bindings got registered categories instead of plain text categories.
* **1.21.11** – Mojang renamed `ResourceLocation` to `Identifier`.
* **26.1** – Minecraft is no longer obfuscated and needs Java 25; Fabric API renamed its key binding helper.
* **26.3** – Minecraft switched from GLFW to SDL for input, so key codes (F12) changed.
* **26.4** – same code as 26.3, but built against 26.4 itself.

## Readable names on 1.21.x

Minecraft 1.21.x is obfuscated (`class_2828`, `field_12345`, `comp_1563`). Each 1.21.x jar contains a small table built from the Yarn mappings for every version it covers, so packets show up with readable class and field names, offline. From 26.1 on, Minecraft ships with real names.

## Adding a new Minecraft version

For NeoForge: add its version as `neoforge` and use `neoforge_targets` and `neoforge/src/compat/` instead.

1. Add the version (and its Fabric API version) to `versions.json`, under `minecraft` and in the newest target's `versions` list.
2. Run `check_versions.bat`. If it compiles, run `build_release.bat`.
3. If it doesn't compile, make a new target for it with its own folder in `src/fabric/compat/`.
