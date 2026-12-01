# Network Attached Furnace (NAF): Design

> **Status:** Alpha 5 implements the aggregated furnace engine, the AE2 and RS2 adapters, stock rules, and the four-tab menu. See the README for in-game coverage and remaining ATM10 checks.

## What it is

The Network Attached Furnace is a single block that gives an **Applied Energistics 2** or **Refined Storage 2** network a very large smelting capacity, without placing hundreds of furnaces in the world.

You install furnaces *into* it as upgrades: up to **576** of them, from vanilla furnaces to Iron Furnaces' Unobtainium tier. You give it patterns, and your network's autocrafting (or the NAF's own stock keeping) does the rest. Ingredients come out of network storage and smelted results go back in. There are no input or output slots to pipe into.

Under the hood the NAF doesn't simulate 576 furnaces. It adds up what the installed furnaces could do and runs **one aggregated smelting engine**, so a full NAF costs about the same server time as a nearly empty one.

## Contents

1. [Networks](#1-networks)
2. [Furnaces](#2-furnaces)
3. [Power](#3-power)
4. [Patterns](#4-patterns)
5. [Stock maintenance](#5-stock-maintenance)
6. [Scheduling](#6-scheduling)
7. [Batching](#7-batching)
8. [Interruptions and item safety](#8-interruptions-and-item-safety)
9. [Interface and settings](#9-interface-and-settings)
10. [Compatibility](#10-compatibility)
11. [Known limits and open questions](#11-known-limits-and-open-questions)
12. [Roadmap](#12-roadmap)

---

## 1. Networks

**One block, either network.** There's a single NAF block. It detects whether it's touching AE2 or RS2 and joins that network.

- **One network family at a time.** If it's touching AE2 *and* RS2, it pauses and shows a *connection conflict*. It never bridges the two. With no network attached, it pauses.
- **Any face works.** Network connections work on all six sides, and there's no side configuration.
- **Several NAFs on one network** work independently, each with its own furnaces, patterns, jobs, stock rules and settings. If two NAFs keep stock of the same item, the GUI warns you, but they don't coordinate.

**On AE2** the NAF behaves like a normal AE2 machine block:
- it **uses 1 channel**, like a pattern provider does;
- it **passes channels through** to its neighbours like any ordinary block, so it carries 8 channels, not 32.

*Why:* it should drop into an existing AE2 build without special cabling, and it shouldn't act as a dense-cable shortcut.

**On RS2** the NAF connects on all sides, and cables touching it **join one network** through it, like any other RS2 device.

**Switching networks.** A NAF with accepted inputs, unfinished smelts, held output or an RS2 task waits for the network family that owns the work. Status names that family. Reconnect it to resume the job. Once the work has cleared, the NAF can serve the other network.

## 2. Furnaces

The NAF has a **3×3 grid of furnace slots**. Each slot holds a stack of up to 64 furnaces, so **576 furnaces** at most. Tiers can be mixed freely, and their capacity and power demand add up. Changing furnaces takes effect on the next tick without losing progress, and with no furnaces installed the NAF pauses.

**Only normal smelting** (`minecraft:smelting`) recipes are used, including modded recipes registered as smelting. Blasting and smoking aren't supported. *Why:* every supported furnace can smelt, but not all of them can blast or smoke, so keeping to one recipe type keeps furnaces interchangeable.

### Furnace stats

All figures are for a normal 200-tick smelting recipe. Recipes with other cook times scale in proportion.

**Vanilla furnace:** 1 slot, 200 ticks per item, **25 FE/t** while working (half what an Iron Furnace uses).

**Iron Furnaces**, always treated as if fitted with the factory augment and with no other augments:
- Factory mode gives several parallel smelting slots: 2, 4 or 6 depending on the furnace's tier.
- Each active slot costs `floor(4000 / ticks)` FE/t.
- The Allthemodium family and the Rainbow Furnace also smelt many items per operation.

*Why factory mode:* it's the Iron Furnaces mode that actually runs on FE, so it gives each tier a real energy cost to copy.

| Furnace | Slots | Ticks per op | Items per op | Items/tick (per furnace) | FE/t (per furnace) |
|---|---|---|---|---|---|
| Copper | 2 | 180 | 1 | 0.011 | 44 |
| Iron | 2 | 160 | 1 | 0.0125 | 50 |
| Silver | 4 | 140 | 1 | 0.029 | 112 |
| Gold | 4 | 120 | 1 | 0.033 | 132 |
| Diamond | 6 | 80 | 1 | 0.075 | 300 |
| Emerald | 6 | 40 | 1 | 0.15 | 600 |
| Crystal | 6 | 40 | 1 | 0.15 | 600 |
| Obsidian | 6 | 20 | 1 | 0.3 | 1,200 |
| Netherite | 6 | 5 | 1 | 1.2 | 4,800 |
| Allthemodium | 6 | 5 | 16 | 19.2 | 4,800 |
| Vibranium | 6 | 3 | 32 | 64 | 7,998 |
| Unobtainium | 6 | 1 | 64 | 384 | 24,000 |
| Rainbow (`million_furnace`) | 6 | 20 | 64 | 19.2 | 1,200 |

These use the Iron Furnaces defaults that ATM10 ships with, from `ironfurnaces-common.toml` and the mod's factory-mode logic. The NAF uses Iron Furnaces' *numbers* only and copies none of its code.

**Mystical Agriculture.** In Minecraft 1.21, Mystical Agriculture has a single Essence Furnace whose speed comes from the upgrade item placed in it. NAF accepts the machine upgrade items. Each upgrade counts as one furnace. The NAF applies the exact time multiplier to the recipe. An effective duration of 0.5 ticks produces two items per tick with enough queued inputs and power. Fractional work carries across ticks.

| Upgrade item | Ticks per item | Items/tick (per item) | FE/t (per item) |
|---|---|---|---|
| Inferium Upgrade | 166.6 | 0.006 | 40 |
| Prudentium Upgrade | 125 | 0.008 | 80 |
| Tertium Upgrade | 80 | 0.0125 | 120 |
| Imperium Upgrade | 25 | 0.04 | 320 |
| Supremium Upgrade | 5 | 0.2 | 960 |
| Awakened Supremium Upgrade | 1 | 1.0 | 1,920 |

Values come from Mystical Agriculture's own tier multipliers: a base of 200 ticks and 20 FE/t, scaled by each upgrade tier.

## 3. Power

**The NAF runs on network power**, like any other AE2 or RS2 device. It doesn't take FE from cables and has no energy buffer of its own. *Why:* it's a network machine, so it should be powered the way the rest of the network is.

- It has a small fixed upkeep like other devices, and draws smelting power **on demand** for whatever is actually smelting. Idle or paused, it draws no smelting power.
- Smelting advances in proportion to the power drawn. With no smelting power available, progress pauses.
- Partial smelting progress is kept through power loss, server restarts and chunk unloads.
- On AE2, NAF leaves up to 20 ticks of idle energy for devices and channels between bursts of generation. Each NAF checks the energy available before drawing, so several NAFs share the same reserve. On small grids the reserve shrinks to leave room for smelting when the buffer is full. In ATM10, 2 FE = 1 AE.

- On RS2, NAF leaves one tick of energy for the connected nodes' upkeep. Each NAF draws from the controller energy above that reserve. Several NAFs on the same grid share the reserve and the available surplus.

## 4. Patterns

The NAF does **network-only smelting**: there are no ingredient or output slots. What it can make is defined by **patterns you insert**: AE2 processing patterns on AE2 and RS2 patterns on RS2.

- **Pattern storage.** A built-in, effectively unlimited, scrollable pattern inventory, with three empty rows always shown after the last used one. You can insert by hand, by shift-click, or with hoppers and pipes, which move *patterns* only, never smelting items. Automation may use a fixed window of slots if the item-handling API requires it.
- **Multi-input patterns** work. Every input must be smeltable, or the whole pattern is rejected when inserted, and a rejected pattern is never consumed, even from automation. Each input is smelted independently, in parallel.
- **Outputs aren't validated.** The NAF smelts by the *real* recipe, not the pattern's claim. A pattern promising 64 ingots from one raw iron still gives one ingot, so the crafting job waits for output that never comes. There's no warning, and it's up to the player to encode patterns correctly. *Why:* checking every pattern against every recipe gains little and blocks unusual but valid setups.
- **Duplicate patterns** are allowed. Each duplicate shows a small red "!" with a tooltip, and duplicates don't block processing.
- **Removing a pattern** immediately stops it being offered to the network and stops its stock keeping. Batches already **accepted** still finish. "Accepted" means the NAF has taken responsibility for that work, not just that the pattern was on offer.
- **Recipe reloads** (`/reload`, datapack changes): a pattern that stops being valid stays installed but inactive until it's valid again or removed.

## 5. Stock maintenance

Any pattern can also keep an item in stock, independently of autocrafting requests. You set a **minimum** and a **refill target** for each pattern.

- Refilling starts only when network stock drops **strictly below** the minimum. It continues until stock plus production already in progress reaches the target.
- It uses only the pattern's exact inputs already in storage. **It never orders ingredients from autocrafting.**
- A refill in progress survives restarts and chunk unloads, and is reconciled against actual stock when the NAF reconnects.
- **Duplicate patterns in one NAF** merge into one stock task, using the highest minimum and highest target, with no double-counted production. Each copy's settings stay editable. Different patterns that make the same output stay separate tasks.
- **Partial batches** run when only some ingredients are available. Multi-input patterns need complete sets of inputs for each partial batch. Once stock plus in-progress production reaches the target, no new work is scheduled, but anything already committed finishes.

## 6. Scheduling

When several jobs compete for the furnaces, a per-machine **scheduler mode** decides who gets capacity:

- **Fair Sharing** (default): capacity is split across active jobs.
- **Oldest First**: earlier jobs get priority.
- **Shortest First**: the smallest remaining jobs get priority.

All modes allow different recipes to run in parallel from one shared capacity pool. A job that's blocked (missing inputs, or nowhere for output to go) gives up its capacity immediately and resumes later. **Autocrafting requests always come before stock maintenance**, and stock maintenance uses whatever capacity is left, scheduled by the same mode.

**Redstone control**, per machine: *Ignore* (default), *Active with signal*, or *Active without signal*. When redstone disables the NAF, it pauses smelting, keeps all jobs and progress, and draws no smelting power. Its patterns **stay visible to the network**, so jobs can still queue up.

## 7. Batching

**The goal:** however much work arrives, it's handled as one batch. If 12 smelts are delivered in a tick, the NAF processes 12. If 12,000 arrive, it processes 12,000, in one batch. There is no throughput cap.

**The constraint:** neither AE2 nor RS2 lets a machine take a variable-size batch in a single handoff. Both deliver work one pattern iteration at a time, and the network decides how many iterations arrive per tick. On AE2, a crafting CPU delivers at most (co-processors + 1) per tick. **The chosen approach** has two steps:

- **Now: public dispatch APIs.** The NAF merges compatible deliveries into one engine batch. AE2 CPU co-processors set handoff speed. On RS2, the task uses free capacity across NAFs offering the same pattern layout to set its step count. The network still sends each pattern iteration separately.
- **Later: an optional fast-path module.** Hooks (mixins) into AE2's crafting CPU, AdvancedAE's Quantum Computer and RS2's task stepping hand the NAF *all* pending iterations in one call. Because these hooks rely on internal code, the module **turns itself on only when it detects the exact AE2, AdvancedAE and RS2 versions it was built for**, and there's no config switch. On any other version, the NAF falls back to the public-API path.

## 8. Interruptions and item safety

The rule throughout: **items are never voided and never duplicated.**

- **Output blocked** (storage full): the affected work pauses. There's no normal output inventory, but results the NAF has already committed to are held in a small safe holding area until they can be delivered.
- **Power loss:** smelting pauses and keeps its progress, then resumes when power returns.
- **Chunk unload:** the NAF stops, with no chunk-loading and no catch-up afterwards, and keeps all progress and stock state. Its patterns disappear from the network while unloaded and come back when it loads. Jobs the network cancelled in the meantime are reconciled.
- **Breaking the block** follows each network's normal behaviour when a crafting device is removed, but nothing the NAF holds is lost. It never waits for active work to finish.
  - Furnaces and patterns drop as items.
  - Ingredients and finished results the NAF had accepted are recovered exactly once.
  - **On RS2**, breaking a NAF cancels its own tasks and requests cancellation of any shared task for which it still holds work. Locally held task ingredients return to the network or drop. A shared task's owner returns its undispatched ingredients through normal RS2 cancellation. Surviving NAFs finish and deliver items they already hold.
  - RS2 2.0.9 task stepping supplies the task ID for each new handoff. Legacy in-flight batches without an ID still resume normally. A task stranded by breaking a NAF that holds one of those legacy batches can be cancelled in the RS2 monitor.

## 9. Interface and settings

**Tabs:**
- **Furnaces:** the 3×3 upgrade grid.
- **Patterns:** the expanding pattern inventory, with duplicate markers.
- **Stock:** minimum and refill target per pattern.
- **Status:** network type and conflicts, throughput, power demand versus actual draw, jobs, and the network-drain warning.

**Always-visible side buttons** cycle the scheduler mode and redstone mode, with tooltips.

**Settings are per machine only:** scheduler, redstone, patterns, stock settings and furnaces. There's **no global config** in the first release: no server-wide defaults, limits or caps. *Why:* every NAF is self-contained, and what you see in its GUI is the whole story.

## 10. Compatibility

The first target is the **All the Mods 10** modpack:

| Dependency | Version | Role |
|---|---|---|
| Minecraft / Java | 1.21.1 / 21 | |
| NeoForge | 21.1.249 | Mod loader |
| Applied Energistics 2 | 19.2.17 | Supported network ([source](https://github.com/AppliedEnergistics/Applied-Energistics-2/tree/neoforge/v19.2.17)) |
| Refined Storage 2 | 2.0.9 | Supported network ([source](https://github.com/refinedmods/refinedstorage2/tree/v2.0.9)) |
| Iron Furnaces | 4.3.2 | Optional: furnace tiers |
| Mystical Agriculture (+ Cucumber) | 8.0.27 (8.0.16) | Optional: upgrade items as furnaces ([source](https://github.com/BlakeBr0/MysticalAgriculture/tree/e39b0e2a)) |
| AdvancedAE / ExtendedAE / MEGA Cells | 1.6.12 / 2.2.35 / 4.11 | Present in ATM10; relevant to the later fast-path module |

AE2 and RS2 are each optional: the NAF works with either one installed. Iron Furnaces and Mystical Agriculture are optional too, and their furnaces only appear if the mod is present.

## 11. Known limits and open questions

- **AE2 throughput depends on your CPUs.** Until the fast-path module exists, an AE2 crafting CPU hands over at most (co-processors + 1) pattern iterations per tick. Big NAFs need big CPUs.
- **AE2 power reserve.** The reserve covers the local grid's idle cost. Active devices can still compete for the available energy. See [Power](#3-power).
- **RS2 task snapshots are version-pinned.** The RS2 2.0.9 adapter uses its native task snapshot codec to restore in-flight tasks. On break, it tries returning task-held resources to RS2, drops leftover items, and puts leftover non-item resources in a recovery capsule. The capsule can be used on an RS2-connected NAF.
- **AE2 task cancellation.** AE2's provider handoff gives NAF the inputs and pattern. Cancel an abandoned job at the original CPU, then use the operator command to return held work while the original grid is connected.
- **Automating the pattern inventory:** an inventory that grows without limit doesn't fit neatly into Minecraft's fixed-slot item handling, so pipes and hoppers may see a fixed window.

## 12. Roadmap

| Phase | Goal |
|---|---|
| 0. Feasibility ✅ | Pin versions, read the AE2/RS2/furnace sources, settle the design. |
| 1. AE2 proof of concept | One NAF, one vanilla furnace, one player pattern, network power: an AE2 crafting job completes with correct item counts, including retry and full-storage cases. |
| 2. Aggregated engine | All 576 slots, mixed tiers, power throttling, progress saving, and step one of the batching approach. |
| 3. Networks, lifecycle, scheduling and stock | RS2 support, AE2 channel relay, RS2 cable joining, network conflicts and switching, breaking, unload/reload, and item recovery. Add the three scheduler modes, autocraft priority, stock maintenance, duplicate handling, and partial batches. |
| 4. Interface and automation | All four tabs, status and drain reporting, side buttons, pattern automation. |
| 5. Benchmark and release | Stress tests at 1/64/576 furnaces, many patterns, multiple NAFs, outages and restarts, all with no-loss checks. |
| Later | The optional version-locked fast-path batching module. |
