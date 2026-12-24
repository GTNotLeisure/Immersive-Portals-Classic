# Immersive Portals Classic

[English](README.md) · [简体中文](README_zh_CN.md)

See through, interact across, and seamlessly traverse linked portals in **Minecraft 1.7.10** (built for **GT New Horizons 2.9.2**).

## Installation

Install **Immersive Portals Classic** on both the client and the server.

- **Minecraft**: `1.7.10`
- **Forge**: `10.13.4.1614`
- **Required**: `GTNHLib 0.11.58+`, `UniMixins`
- **Optional Integrations**: Angelica (shaders, animated textures, portal shadows), Roxy & Voxy (distant terrain reuse), JourneyMap, Hodgepodge, Waila, ServerUtilities, GregTech 5, StructureLib, ModularUI 2, Applied Energistics 2, Ender IO, Et Futurum Requiem

## Features

### Obsidian Nether Portals

Light any closed obsidian frame in the Overworld or the Nether to create a seamless two-way portal. Frames can be irregular, vertical, or horizontal, up to **21 × 21 blocks**. Breaking the frame disconnects the portal.

### Custom Portals & Editing Tools

Commands and editing tools require operator permission level 2 by default. Enabling `creativeEditing` allows non-operator Creative players to create and edit their own portal groups. Frame-bound portals can only be inspected or removed; custom portals can be freely moved, resized, reshaped, and rotated.

#### Portal Tuner (`/ipr tuner`)
Unified tool combining custom portal placement/editing and quick door tuning, with a live translucent HUD that can be toggled into interactive cursor mode via an unbound keybind (`Controls → Immersive Portals Classic → Toggle Tuner HUD Cursor`) to click controls or drag the HUD freely.
- **Quick link & editing**: Right-click a block or open air to mark the entrance, move to the destination (even in another dimension), and right-click again to place the exit (ignoring block obstructions on the second end). Right-click an existing portal to tune or edit it; sneak + right-click to open the full editor GUI.
- **Precision modes**: Sneak + left-click to cycle modes (**Quick**, **3 points**, **Drag**, **Copy**); sneak + scroll to adjust grid snapping down to **1/64 block** (or free placement). Left-click during placement to step back, or left-click any portal when idle to open its editor. Middle-click picks an aimed portal's dimensions (sneak + middle-click undoes).
  - **3 points**: Pick bottom-left, bottom-right, and top-left corners at each end; exit width sets scale.
  - **Drag**: Slide an opening in its plane from the center, or resize edges/corners with optional width/height/aspect locks and opposite-handle or center pinning.
  - **Copy**: Create a one-way copy that shares the original exit.
- **Shapes & Borders**: Choose from `rectangle`, `ellipse`, `arch`, `diamond`, `octagon`, `ring` (e.g. `ring=45`), curved `arc` (e.g. `arc=120` or `arc=-120`), closed `cylinder`, or hand-drawn polygons (up to 32 points). Configure borders with `auto`, `off`, `outline`, or `ember`.
- **Undo**: `/ipr undo` reverts your latest custom portal change (including deletion), storing up to 12 steps per player per server session.

#### Portal Command Stick (`/ipr stick`)
Sneak + right-click to cycle presets, then right-click to execute: inspect a portal, toggle teleportation / interaction / two-way / two-sided flags, run a block-passage probe, view server statistics, or list editable portal groups.

#### Portal Anchor & Launcher (`/ipr anchor`, `/ipr launcher`)
- **Portal Anchor**: Place free-standing or surface-mounted openings to another dimension or the current world with a live clearance preview and configuration panel.
- **Portal Launcher**: Fire two shots (including through existing portals) to link openings across walls, floors, ceilings, or open air with a live placement preview, animated vortex reveal, and glowing border. Scroll for height, sneak + scroll for width, and sneak + right-click to clear.

### Interacting Through Portals

- **Blocks & Entities**: Mine blocks (respecting held tool harvest levels and durability, including Tinkers' Construct tools), attack mobs, place blocks, use buckets, milk cows, drink potions, throw splash potions, and middle-click to pick items through portals.
- **Machine Tools & Waila**: Use GregTech wrenches, screwdrivers, soft mallets, and hard hammers across portals. Waila shows remote block names, dimensions, mob health, machine progress, and stored energy (GT and AE2 energy readouts require ownership).
- **Cross-Dimensional Menus**: Open vanilla containers (chests, trapped/Ender chests, hoppers, dispensers, droppers, furnaces, crafting tables, anvils) and Et Futurum Requiem stations across dimensions. Release Sneak and **right-click with an empty hand** to open supported mod machine GUIs (tested on **GTNH 2.9.2**):

| Mod | Tested Remote Menus & Notes |
| --- | --- |
| GregTech | LV Macerator, Compressor, Electric Furnace, Alloy Smelter, Bending Machine, Extractor, Lathe, Wiremill, and Centrifuge (standard ModularUI 2 recipe machines without covers or private access). |
| Ender IO | SAG Mill and Alloy Smelter, including redstone controls, side configuration, and smelting mode. |
| Applied Energistics 2 | Inscriber, Advanced Inscriber, Vibration Chamber, Crystal Growth Chamber, Sky Chest, Matter Condenser, Molecular Assembler, ME Quantum Link Chamber, and Spatial IO Port. ME terminals and cable parts require a locally loaded chunk. |

Server-side validation checks reach, line of sight, loaded chunks, Forge events, PvP rules, and claims along the entire route. Disable remote actions globally via `useThroughPortals` or per portal in the editor.

### Automation & Cross-Dimensional Multiblocks

- **Block Passage, Redstone, Hoppers & Explosions**: Push blocks with pistons through aligned portals (check alignment with `/ipr probe`), relay redstone signals (`redstoneThroughPortals`), pull/push items with hoppers (`hopperThroughPortals`), and propagate blast effects through public openings (`explosionsThroughPortals`).
- **Multiblocks**: Use a flat, public, two-way, block-aligned portal at scale `1` that encloses the full cross-section, with both sides loaded, a single owner, and consistent claim ownership.
  - **GregTech 5 (`5.09.54.277`) + StructureLib (`1.4.47`)**: Supports hollow 3 × 3 × 3 machines such as the Vacuum Freezer, Implosion Compressor, and GT++ Large Scale Auto-Assembler (including 90° exit turns), plus adapters for the Large Chemical Reactor, Electric Blast Furnace, Multi Smelter, legacy Pyrolyse Oven, Large Heat Exchanger, Large Semifluid Burner, and Solid-Oxide Fuel Cells. Stop machines before closing portals.
  - **Applied Energistics 2 (`rv3-beta-1104-GTNH`)**: With `connectMeNetworks` enabled, place ME Controllers directly opposite each other across an opening (respecting the 7 × 7 × 7 limit). Keep each crafting CPU, spatial pylon, and quantum ring in a single dimension.

### Travel, Rendering & Performance

- **Entity Travel**: With `entityTravel` enabled, riders on mounts, boats, or minecarts, leashed animals, projectiles, falling blocks, and primed TNT can cross portals seamlessly.
- **Gravity Rotation**: Enable `gravity` on a rotated portal (with server `rotateGravity` enabled) to smoothly restore gravity and camera roll over **8 ticks**.
- **Configuration**: Open **Mods → Immersive Portals Classic → Config**.
  - Client tuning: adjust `portalResolution`, `maxViews`, `maxDepth`, `renderBudgetMs`, and keep `adaptiveResolution` enabled. Toggle `editorHud`, `editorPreview`, and `portalParticles` independently.
  - Server tuning: adjust `remoteRadius`, `maxChunks`, `loadsPerTick`, and `sectionsPerTick`.
  - Shaders & LODs: configure `shaderPortals`, `dimensionShaders`, `portalShadows`, `maxShaderViews`, `shaderMemoryMiB`, `prepareDimensions`, `reuseTerrainStorage`, and `reuseTerrainAtlas`. In singleplayer, `smoothArrivalGeneration` spreads initial post-arrival chunk generation across ticks with Hodgepodge.

## Command Reference (`/ipr`)

`<...>` required · `[...]` optional · `|` choose one

```text
/ipr help [command]
/ipr tuner
/ipr stick
/ipr anchor
/ipr launcher
/ipr undo
/ipr make <width> <height> <dim> <x> <y> <z> [twoWay] [twoSided]
/ipr move [origin|exit] <x> <y> <z> [id]
/ipr modify size <width> <height> [id]
/ipr modify scale <factor> [id]
/ipr modify rotation <x|y|z> <degrees> [id]
/ipr modify facing <north|south|east|west|up|down> [id]
/ipr modify destination <dim> <x> <y> <z> [id]
/ipr modify shape <rectangle|ellipse|arch|diamond|octagon|ring|arc|cylinder> [id]
/ipr modify edge <auto|off|outline|ember> [id]
/ipr modify <flag> <true|false> [id]
/ipr probe [direction x y z]
/ipr info [id]
/ipr list [page]
/ipr stats
/ipr remove [id]
```

| Subcommand / Option | Description |
| --- | --- |
| `make` / `create` | Spawns the entrance two blocks ahead. Coordinates specify the exit base (`~` is relative to the player). Both booleans default to `true`. |
| `move` / `destination` | Sets the portal center (`~` offsets that end). `move` defaults to the entrance when an ID is provided. |
| `size` / `scale` | Minimum entry size `0.25 × 0.25`; scale `0.0625` to `16`; neither end may exceed `64 × 64` after scaling. |
| `shape` | Supports `ring=45` (inner hole %) and `arc=120` / `arc=-120` (bend angle in degrees, width is arc length). |
| `flag` | `twoway`, `twosided`, `visible`, `teleportable`, `interactable`, `private`, `gravity`. |
| `id` | Unique prefix of at least 4 characters from `/ipr list`. When omitted, targets the aimed portal or the nearest within 16 blocks. |
| `remove` / `delete` | Immediately removes the entire portal group. |

### Example

Create a `2 × 3` portal to the Overworld, raise the exit by one block, and rotate the view 90° around Y (aim at the entrance while editing):

```text
/ipr make 2 3 0 120 70 -40
/ipr move exit ~ ~1 ~
/ipr modify rotation y 90
```

## License & Credits

Licensed under the [Apache License 2.0](LICENSE.txt).

Adapted from [Immersive Portals Reforged](https://github.com/nightsult/Immersive-Portals-Reforged) by nightsult (Apache License 2.0) and inspired by [Immersive Portals](https://github.com/iPortalTeam/ImmersivePortalsMod) by qouteall (Apache License 2.0). See [NOTICE](src/main/resources/META-INF/NOTICE) for full attribution details.
