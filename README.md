# Network Attached Furnace (NAF)

Network-powered smelting for Minecraft 1.21.1 and NeoForge. Install up to 576 furnaces in one block and supply processing patterns from Applied Energistics 2 or Refined Storage 2. NAF smelts the ingredients using network power and returns the results to network storage.

**Target pack:** All the Mods 10 (ATM10). NAF supports AE2 19.2.17–19.2.x and pins RS2 to 2.0.9 for in-flight task persistence. Each network mod is optional. See the [design and roadmap](NAF_Design.md) for furnace rates and integration details.

## Use

1. Build with Java 21 and `./gradlew build`. Install the latest NAF JAR from `build/libs/` on the client and server.
2. Place the NAF and connect it to a powered AE2 or RS2 network. AE2 needs a free channel. Connecting both networks pauses the NAF and shows a conflict in the Status tab.
3. Use the block to open its menu. Add furnaces in the **Furnaces** tab and encoded smelting patterns in **Patterns**. You can also right-click the block with a furnace or pattern in hand. Sneak-use with an empty hand removes an installed pattern or furnace.
4. Request an item through the network. For automatic refills, select an installed pattern in **Stock** and set a minimum and a target. A minimum of zero disables refills. Pattern automation exposes the first page to hoppers and pipes.
5. Use the side buttons to change scheduler and redstone mode. The **Status** tab shows the selected network, in-flight items, estimated throughput at full power, and current energy demand and draw.

## ATM10 smoke tests

Alpha 2 passed an ATM10 launch, AE2 processing, and an in-flight server restart. Alpha 4 returned exactly two raw iron when broken mid-smelt and two ingots when broken with output held.

Alpha 5 passed the ATM10 client and server smoke list. On ATM10 8.6, alpha 6 passed the AE2 limited-power check with one NAF and with two sharing a grid. Each run delivered exactly 32 ingots in 118 seconds, and the grid stayed online in every sample. The full-power two-ingot checks also passed on AE2 and RS2. In the RS2 limited-power run at 240 FE/t of supply, the grid stayed usable after the controller buffer drained and the 64-ingot craft completed with exact counts.

Use a disposable world or a copy of the server world for testing. Use a pickaxe for survival break tests and disable any temporary NAF pickaxe-tag datapack.

- **AE2 throughput and restart.** Run a two-ingot request on two vanilla furnaces. Use a CPU with a co-processor for same-tick handoff. Repeat across a power cut and restart, then block output and verify the exact returned counts.
- **AE2 under limited power.** Run a smelting job with a nearly empty buffer and a fueled vibration chamber that covers idle usage but falls short of NAF demand. Verify the terminal stays online, actual draw falls below demand, and the job delivers the exact count. Repeat with two loaded NAFs on the same grid.
- **Held work and switching.** Start a craft, disconnect its network and connect the other family. Check that Status asks for the original family, progress and counts stay fixed, and the new network receives no patterns. Reconnect the original network and verify exact completion. Repeat in both directions and across a restart. Connect both networks at once and check for a conflict.
- **Short recipes.** With one Awakened Supremium Upgrade and enough queued inputs and power, check that a 100-tick smelting recipe yields two items per tick. Interrupt with storage full and account for both pending output and remaining inputs.
- **Inventory and controls.** Open all four tabs. Add a multi-input pattern, a duplicate on another page, and a stock rule. Check that the duplicate gets marked and the rule refills to its target. Cycle the redstone and scheduler controls, then save and reopen the world.
- **Break recovery.** Break during smelting and while output is held. Check the NAF block, installed items, and exact raw or finished counts. On RS2, also check that any inputs still reserved in the task return to storage or drop. If a non-item resource cannot return, use its recovery capsule on a NAF connected to RS2.

## Operator commands

- `/naf debug <x y z>` reports network, pause reason, power demand and draw, rated capacity, work items and held output in one line.
- `/naf return-work <x y z>` cancels local RS2 tasks and returns their resources, or returns held AE2 work. Reconnect the owning grid first. For AE2, cancel the abandoned request at the CPU before returning its inputs.

## Block art

The [approved NAF textures](art/naf) include RS blue and AE2 purple fronts for idle and smelting, plus animated sides and top. The [preview](art/naf/preview.gif) shows the 7.2-second rainbow cycle. Each frame uses a 16×16 texel grid. The textures are staged for integration in a future alpha. Alpha 7 uses the vanilla furnace model.
