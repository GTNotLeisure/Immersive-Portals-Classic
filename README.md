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

Hover over a tool in your inventory to see its current settings. Hold **Shift** to show one action and its shortcut per line. The hints follow your bindings for attack, use, pick block and sneak.

Commands and editing tools require operator permission level 2 by default. Enabling `creativeEditing` allows non-operator Creative players to create and edit their own portal groups. Frame-bound portals can only be inspected or removed; custom portals can be freely moved, resized, reshaped, and rotated.

#### Portal Tuner (`/ipr tuner`)
Use the tuner to create, edit and pair portals. To click or drag the HUD, bind `Controls → Immersive Portals Classic → Toggle Tuner HUD Cursor`. Press the same key again to resume movement.

When the tuner has no pending action, **sneak + left-click** to cycle modes. The creative tab also offers each mode as a preset. Left-click to step back during placement or to edit an existing portal when idle. Middle-click copies the targeted portal's dimensions. Sneak + middle-click undoes an edit.

| Tuner mode | How to use it |
| --- | --- |
| Quick | Right-click a block or open air to mark the entrance. Right-click again to place the exit, even across dimensions. The second placement ignores obstructions. Right-click an existing portal to tune or edit it, or sneak + right-click for the full editor. |
| 3 points | Right-click bottom left, bottom right, then top left. Repeat at the exit, which can be in another dimension. The exit width sets the scale while preserving the original proportions. |
| Drag | Hold the right mouse button and drag, or right-click twice. Drag the center to move the opening in its plane or grab an edge or corner to resize both ends. Hold Alt when grabbing to move from anywhere. The panel can lock width, height or proportions and pin the opposite handle or center. |
| Copy | Right-click an editable portal face, then right-click the new location. The one-way copy shares the original exit. |

Sneak + scroll changes snapping. For fine snapping outside Quick mode, enter a denominator from 3 to 64 in the Tool page's `1/` field. Sneak + scroll then changes the denominator. For placement adjustments, Ctrl + middle-click cycles Move, Rotate and Scale. Alt + scroll selects a handle, Ctrl + scroll adjusts it and sneaking gives smaller steps.

- **Shapes & Borders** include `rectangle`, `ellipse`, `arch`, `diamond`, `octagon`, `ring` (e.g. `ring=45`), curved `arc` (e.g. `arc=120` or `arc=-120`) and closed `cylinder`. Configure borders with `auto`, `off`, `outline` or `ember`.
- **Pen** is in the tuner's shape editor. Click to draw straight segments, drag to draw cubic Bézier curves, click a segment to insert an anchor, and click the first anchor to close. Ctrl-drag an anchor or handle. Shift constrains angles to 45° steps. Alt-click an anchor to make a corner, Alt-drag it to restore both handles, or Alt-drag one handle to adjust it independently.
- **Intersecting paths** share a budget of 32 anchors. Press `N` after closing a contour to draw another opening or a hole. Paths can touch at an anchor. Press `F` to switch between even-odd fill (default, double overlaps are empty) and nonzero fill (same-direction overlaps remain open). Right-click an anchor to remove it. Use `Ctrl+Z` to undo and `P` to preview in the world when enabled.
- **Undo**: `/ipr undo` reverts your latest custom portal change (including deletion), storing up to 12 steps per player per server session.

#### Portal Command Stick (`/ipr stick`)
Sneak + right-click to cycle presets, then right-click to execute: inspect a portal, toggle teleportation / interaction / two-way / two-sided flags, run a block-passage probe, view server statistics, or list editable portal groups.

#### Portal Anchor & Launcher (`/ipr anchor`, `/ipr launcher`)
**Left-click to open settings** on either tool. Each item stores its own width, height and snap mode. Center is the default. Choose Free or Edge, or enter 3 to 64 after `1/` for a finer grid. Wall placement snaps along the wall and keeps the supporting height.

Choose **Surface** to follow a wall, floor or ceiling. Choose **Floating** to place a portal along your line of sight. Set the distance (1–64 blocks) and adjust yaw, pitch and roll relative to your aim. A block in the way or a shorter launcher range limits the distance.

Both tools show hints above the hotbar. The anchor has no separate side panel.

- **Portal Anchor** opens a creation and pairing screen on right-click. It uses the tuner's visual style and lets you choose the destination dimension. To close a pair you opened with an anchor, aim at either end and **sneak + right-click** (Shift + right-click by default). Both ends close together. To clear a pending endpoint, aim into empty space and use the same shortcut.
- **Portal Launcher** fires on right-click. Each shot sets its own orientation. Shoot a wall and then the floor or ceiling, or reverse the order. You can also aim through existing portals. The preview shows where each shot will land. Each opening forms with a swirling effect and a glowing border. Sneak + right-click clears the launcher's portals.

With the launcher equipped, scrolling switches hotbar slots. Hold either **Alt** key to change launcher settings. The first shot locks the size until you finish or clear the pair. You can still adjust range.

| Launcher controls | Change per wheel step |
| --- | --- |
| Alt + scroll | Height by 1 block, from 3 to 12 |
| Alt + sneak (default Shift) + scroll | Width by 2 blocks, odd sizes from 3 to 15 |
| Alt + Ctrl + scroll | Range by 8 blocks, from 8 to the server limit |

### Interacting Through Portals

- **Blocks & Entities**: Mine blocks (respecting held tool harvest levels and durability, including Tinkers' Construct tools), attack mobs, place blocks, use buckets, milk cows, drink potions, throw splash potions, and middle-click to pick items through portals.
- **Machine Tools & Waila**: Use GregTech wrenches, screwdrivers, soft mallets, and hard hammers across portals. Waila shows remote block names, dimensions, mob health, machine progress, and stored energy (GT and AE2 energy readouts require ownership).
- **Cross-Dimensional Menus**: Open vanilla containers (chests, trapped/Ender chests, hoppers, dispensers, droppers, furnaces, crafting tables, anvils) and Et Futurum Requiem stations across dimensions. Release Sneak and **right-click with an empty hand** to open supported mod machine GUIs (tested on **GTNH 2.9.2**):

| Mod | Tested Remote Menus & Notes |
| --- | --- |
| GregTech | LV Macerator, Compressor, Electric Furnace, Alloy Smelter, Bending Machine, Extractor, Lathe, Wiremill, and Centrifuge (standard ModularUI 2 recipe machines without covers or private access). |
| Ender IO | SAG Mill and Alloy Smelter, including redstone controls, side configuration, and smelting mode. |
| Applied Energistics 2 | Inscriber, Advanced Inscriber, Vibration Chamber, Crystal Growth Chamber, Sky Chest, Matter Condenser, Molecular Assembler, ME Quantum Link Chamber, and Spatial IO Port. ME terminals and cable parts require a locally loaded chunk. |

#### Conduit interfaces and waystones

- **Ender IO 2.10.55–2.10.56 with EnderCore 0.5.15**. Right-click the external connector through the portal to configure that side. To choose a side, sneak and left-click the bundle with a compatible wrench. A single external connection opens directly. Settings and filter edits apply to the selected side in the destination world.
- **Waystones-X**. Right-click either half of the waystone. Name an unnamed stone first. The first click on a named stone activates it. Right-click again to select a destination, or sneak and right-click to open the list immediately. Keep the source in reach through the same portal path while choosing. Waystones-X handles destination rules, XP and cooldowns.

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
