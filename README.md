# Entity Detective

[![Build](https://github.com/netcrafts/Entity-Detective/actions/workflows/build.yml/badge.svg)](https://github.com/netcrafts/Entity-Detective/actions/workflows/build.yml)
[![GitHub downloads](https://img.shields.io/github/downloads/netcrafts/Entity-Detective/total?label=Downloads&logo=github)](https://github.com/netcrafts/Entity-Detective/releases)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

A [Fabric](https://fabricmc.net/) mod for Minecraft that gives admins server-side commands to locate, audit, diagnose, and **profile** entity accumulation, and detect active chunk loaders. An optional client dashboard provides graphical views of these diagnostics.

> Replaces the limited `/execute as @e[type=...]` datapack approach. Works cross-dimension, respects LuckPerms, and shows live mob cap data. Use `/ed` as a shorthand alias for `/entitydetective`.

## Command overview

```
/entitydetective
├── mob <category>              — Type-count summary per dimension
│   │   (monster | creature | ambient | axolotls | water_creature | water_ambient)
│   │   Flags: --lazy-only, --world, --persistent, --detail
│   │   Range: --range <chunks> [--lazy-only] [--persistent] [--detail]
│   └── cap                    — Live mob cap: current vs max, colour-coded saturation
│
├── entity                      — Summary of all entity types by count, per dimension
│   │   Flags: --lazy-only, --persistent, --world, --detail
│   │   Range: --range <chunks>
│   ├── locate <type>          — Locate entities or block entities by type ID (tab-complete from live world)
│   │       Flags: --lazy-only (entities only), --world, --detail, --ticking-only (block entities only)
│   │       Range: --range <chunks> [--lazy-only] [--detail] [--ticking-only]
│   ├── locate --bt <type>     — Observe scheduled block tick positions
│   ├── locate --ft <type>     — Observe scheduled fluid tick positions
│   │       Flags: --world <dim> or --range <chunks>, plus --detail
│   ├── --range <chunks>       — Census of every entity type within range (instant)
   ├── profile <type> [ticks] — MSPT profiling of one entity or block entity type
   │       Accepts: entity type IDs (e.g. minecraft:zombie) or block entity type IDs (e.g. minecraft:hopper)
   │       Default: 100 ticks (5 s) | Min: 20 | Max: 6000
   │       Flags: --world <dim>, --debug (block entities only)
   │       Range: --range <chunks> (snapshots player position at start)
   └── profile all [ticks]    — Profile entities, block entities, and scheduled block/fluid ticks by MSPT
│           Bare: all dimensions | --world <dim>: one dimension | --range <chunks>: chunk square
│
└── item                       — Dropped item summary per dimension
    │   Flags: --lazy-only, --world, --detail
    │   Range: --range <chunks> [--detail]
    └── locate <item_id>       — Find chunks with a specific dropped item type
            Flags: --lazy-only, --world, --detail
            Range: --range <chunks> [--lazy-only] [--detail]

├── hotspot                    — 20-tick scan across all loaded dimensions; reports up to 5 entity-cost
│                                chunks sorted by MSPT, with dominant entity type and average count
│                                Colour-coded green (<5 ms) / yellow (5–15 ms) / red (≥15 ms)
│                                Chunks below 2 ms are filtered out. Chunk coords are clickable /tp links.
│
└── chunks [loaders|stasis] [--hasmobs] — Detect active chunk loaders across all dimensions
        Portal loaders shown as paired OW ↔ Nether lines; stasis chambers listed separately
        Coordinates are clickable /tp suggestions when you are in the matching dimension
```

---

## Installation

1. Install [Fabric Loader](https://fabricmc.net/use/) and [Fabric API](https://modrinth.com/mod/fabric-api) for Minecraft 26.4
2. Drop `entity-detective-<version>.jar` into your `mods/` folder  
3. No client mod is required for chat commands

`/ed` is available as a shorthand alias for `/entitydetective`.

**Permissions:** Op level 2 is required by default. In singleplayer, cheats must be enabled (or the world opened to LAN with commands allowed). With [LuckPerms](https://luckperms.net/), grant `entitydetective.command` to allow access without op, or deny it to block access. If the node is unset, the op level applies.

### Optional client dashboard

Install Entity Detective and [TCDCommons API 5.11.0 for Minecraft 26.4](https://modrinth.com/project/Eldc1g37) on the client, and Entity Detective on the server. TCDCommons is not required on a dedicated server. Press **F10** to open the dashboard; change the binding in Controls if needed. Earlier dashboard builds may retain their saved binding.

- **Mobs:** View mob caps and filtered mob counts.
- **Entities:** Browse summaries, locate entities and block entities, profile ticking costs, or run a hotspot scan. Profiling supports a dimension, range, or selected player. Hotspots rank each chunk by its dominant entity type, not its combined cost.
- **Items:** Summarize or locate dropped items by type and dimension.
- **Chunks:** View portal loaders and stasis chambers. **Has lazy mobs** is enabled by default; turn it off to see all loaders, or use `--hasmobs` with chunk commands in chat.

Use the controls to filter results, and the circular arrow to refresh. Locate dropdowns show matching entity and block-entity types currently loaded on the server, plus scheduled tick types from the latest profile. Clicking a summary or profile result opens its Locate view. Clicking `minecraft:item` in a profile opens the Items summary instead. Highlighted coordinates in your current dimension suggest a teleport command.

The dashboard uses the same permissions and cooldowns as chat commands. Profiling and hotspot scans start only when requested and continue if the dashboard closes.  Chat commands also work without the client mod.

---

## Flags

| Flag | Description |
|------|-------------|
| `--lazy-only` | Filter to non-persistent entities in **lazy chunks** — loaded chunks where entities are not ticking. Returns a type-count table; add `--detail` to see individual entities. |
| `--persistent` | Filter to persistent mobs: name-tagged, holding a picked-up item, leashed, or riding a vehicle. Returns a type-count table. |
| `--world <dim>` | Scope to one dimension: `overworld`, `nether`, or `end`. |
| `--range <chunks>` | Scope to a (2N+1)×(2N+1) chunk square centred on your position (0–32). `--range 0` targets the single chunk you are standing in. Player source required; mutually exclusive with `--world`. |
| `--detail` | Expand output to a chunk-grouped list; each line is a clickable `/tp`. When combined with `--persistent`, shows the persistence reason per entity. **Must be the last flag.** |
| `--ticking-only` | *(block entity locate only)* Runs a short observation window and returns only positions that actually ticked — useful for finding which block entities in a large farm are still active. |
| `--debug` | *(block entity profile only)* Reports per-position tick counts instead of aggregate MSPT — useful for diagnosing uneven load across many instances of the same type. |
| `--hasmobs` | *(chunks only)* Show only loaders with attributed lazy mobs at either endpoint. Works with `/ed chunks`, `/ed chunks loaders`, and `/ed chunks stasis`. |

---

## Examples

**Quick census at your base:**
```
/entitydetective entity --range 10
```

**Find lazy monsters accumulating in the overworld:**
```
/entitydetective mob monster --lazy-only --world overworld
```
```
-- lazy monster [overworld]: 45 entities --
  minecraft:zombie      28
  minecraft:skeleton    12
  minecraft:creeper      5
Total: 45 entities across 3 types
```

**Locate those zombies (clickable `/tp` links per entity):**
```
/entitydetective mob monster --lazy-only --world overworld --detail
```
```
-- monster [overworld] (lazy, --detail): 45 entities in 2 chunks --
  Chunk (12, -4)  ×  31  →  /tp @s 192 ~ -64
    [196, 63, -61]  —  minecraft:zombie
    [191, 64, -68]  —  minecraft:skeleton "Bob"  (name tagged)
    ...
```

**What is costing the most MSPT at my base?**
```
/entitydetective entity profile all --range 10
```
```
-- Base Profile: 10-chunk range (100 ticks) --
  0.847mspt  avg:   0.003ms  item_frame ×312
  0.214mspt  avg:   0.012ms  armor_stand ×18
  0.182mspt  avg:   0.023ms  [be] hopper ×8
  0.109mspt  avg:   0.018ms  villager ×6
  1.352mspt  TOTAL ×344
```
Drill in: `/entitydetective entity profile minecraft:item_frame 200 --range 10`

**Detect active chunk loaders:**
```
/entitydetective chunks
```
```
-- chunk loaders: 3 portal loaders, 1 stasis chamber --
  Portal  OW (596, -4)   |  Nether (74, -1)
  Portal  OW (346, 674)  |  Nether (43, 84)
  Portal  Nether (21, -24)  (unconfirmed)
  Pearl   OW (-80, 128)
```
Coordinates are **green and clickable** when you are in the matching dimension, **red** (non-clickable) otherwise. Entries that could not be paired to a counterpart are marked `(unconfirmed)`.

---

## What's new in Entity Detective 3.0.0

- The optional client dashboard adds Mobs, Entities, Items and Chunks tabs, with filtering, profiling, hotspot scans, loaded-type lookup and teleport suggestions.
- Press **F10** to open the dashboard; the key is configurable in Controls. Install Entity Detective and TCDCommons API on the client and Entity Detective on the server.
- Use `--hasmobs` with chunk commands to filter for loaders with lazy mobs. The dashboard enables this filter by default.
- Server-side chat commands remain available without a client mod or TCDCommons.

---

## What's new in Entity Detective 2.6.1

### `/entitydetective hotspot` — Entity cost hotspot scanner

New command that identifies the most expensive entity chunks across all loaded dimensions in one shot:

- Runs a **20-tick sample** covering all entities in all loaded dimensions simultaneously
- Reports up to **5 chunks** sorted by MSPT cost, each showing the dominant entity type and average count
- **Colour-coded** output: green <5 ms, yellow 5–15 ms, red ≥15 ms per tick
- Chunks below 2 ms are filtered out to reduce noise
- Chunk coordinates are **clickable `/tp` suggestions**

```
/entitydetective hotspot
```
```
-- Entity Hotspots (20 tick sample) --
  [  12,  -4]  overworld      312 x  minecraft:item           8.3 ms
  [ -80, 128]  overworld       18 x  minecraft:armor_stand    4.1 ms
  [  74,  -1]  nether           6 x  minecraft:piglin          2.7 ms
```

---

## What's new in Entity Detective 2.6.0 / 2.5.4

### `/entitydetective chunks` — Chunk loader detection

New command that scans all dimensions for active portal chunk loaders and ender pearl stasis chambers:

- **Portal loaders** are shown as paired `OW (x, z) | Nether (x, z)` lines
- Coordinates are **green and clickable** as `/tp` suggestions when you are in the matching dimension; **red** (non-clickable) when you are not
- Entries that could not be paired to a counterpart in the other dimension are marked `(unconfirmed)` — they may be real loaders or the result of a brief player portal transit
- **Stasis chambers** (`Pearl`) are listed with their dimension and a tp link

### `entity locate <be_type> --ticking-only`

Adds `--ticking-only` to block entity locate. Runs a short observation window and returns only the positions that actually ticked — useful for finding which hoppers or comparators in a large farm are still active.

### `entity profile <be_type> --debug`

New `--debug` flag for block entity profiling. Instead of aggregate MSPT, reports how many times each individual position ticked during the window — useful for diagnosing uneven load across a large pool of the same block entity type.

### `entity profile <type> --world <dim>`

Profile a single entity or block entity type scoped to one dimension, without requiring a player source.

### `/ed` alias

`/ed` is now a registered alias for `/entitydetective`.

### Mod attribution in profiler output

Profile results for modded entity and block entity types now show a `[modid]` prefix in gold so third-party mod types are clearly distinguished from vanilla.

---

## Concepts

### Profiling passenger entities

Entity and block-entity profiling measures server-side ticks only, including in singleplayer.

Entity Detective times server-side entity `tick` and passenger `rideTick` calls separately, including overrides. Passenger traversal is outside the vehicle's measured call, so its time is not counted twice. The measurements do not include surrounding work such as `commonTick` or passenger traversal.

In the inspected fabric-carpet v26.1 source, the per-entity profiler instead includes passenger work in the vehicle's measurement; this comparison does not necessarily apply to later Carpet versions.

### Scheduled block and fluid ticks

All-types profiles also report scheduled block and fluid updates, with separate categories and their contribution to the measured total MSPT. Random ticks are not included. The average is milliseconds per update, while the fractional count is updates per server tick; entity counts remain rounded average ticking counts. Single-type profiles continue to cover entities and block entities only. The dashboard requires an updated client to show the new categories.

Click a block tick (BT) or fluid tick (FT) profile result to locate positions, or use `/ed entity locate --bt minecraft:repeater --detail` and `/ed entity locate --ft minecraft:lava --detail`. Both commands accept `--world <dim>` or `--range <chunks>` before `--detail`. Locate observes matching scheduled updates for 100 server ticks; refresh starts a new observation. Results show distinct positions seen during that scan, not positions retained from the profile. Infrequent updates may be missed, and no results do not prove inactivity. The scan does not load chunks and reports when results are truncated.

### Chunk loaders

Minecraft loads chunks around active nether portals via `PORTAL` chunk tickets, and keeps chunks loaded for ender pearl stasis chambers via `ENDER_PEARL` tickets. `/entitydetective chunks` reads these tickets directly from the server's distance manager across all loaded dimensions. Portal loader entries are paired OW↔Nether where possible (based on the 1:8 coordinate scale). Unpaired entries are shown with an `(unconfirmed)` tag since a player simply walking through a portal creates the same ticket type briefly.

### Lazy chunks

**Lazy chunks** are loaded chunks where entities are not ticking. Entities there never move, never breed, and despawn logic never fires, so they can accumulate silently. `--lazy-only` checks the world's entity-ticking status, not player distance. Mobs in a chunkloader's entity-ticking core are excluded even when no player is nearby; mobs in its non-entity-ticking outer chunks remain eligible.

### Persistent mobs

A mob **won't naturally despawn** if it has been name-tagged, has picked up a ground item, is leashed, or is riding a vehicle. By default `mob <category>` excludes persistent mobs (they don't contribute to mob cap). Use `--persistent` to see only them. Combine `--lazy-only --persistent` to find persistent mobs in non-entity-ticking chunks.

### Range search

`--range N` covers a (2N+1)×(2N+1) chunk square centred on your position — `--range 10` = 21×21 chunks, matching a simulation distance of 10. Range requires a player source, is mutually exclusive with `--world`, and for profiling commands your position is captured at command-issue time.

---

## Permissions

| Node | Default | Description |
|------|---------|-------------|
| `entitydetective.command` | op level 2 | Access to all `/entitydetective` commands. |

The same permission applies to `/ed`. Fabric's permission identifier is `entitydetective:command`; LuckPerms maps it to the dotted node above. LuckPerms is optional.

---

## Compatibility

| Dependency | Version |
|------------|---------|
| Minecraft | 26.4 |
| Fabric Loader | ≥ 0.20.1 |
| Fabric API | ≥ 0.169.3+26.4 |
| LuckPerms | optional |

---

## Building from source

```bash
git clone https://github.com/netcrafts/Entity-Detective.git
cd Entity-Detective
./gradlew build
# Output: build/libs/entity-detective-<version>.jar
```

---

## Credits

The entity tick profiling feature (`entity profile`) uses a mixin approach adapted from [fabric-carpet](https://github.com/gnembon/fabric-carpet) by gnembon and contributors, specifically `CarpetProfiler` and `Level_tickMixin`. fabric-carpet is licensed under LGPL-3.0.

---

## License

MIT — see [LICENSE](LICENSE)
