# Network Attached Furnace (NAF)

A planned Minecraft mod for **NeoForge 1.21.1**: a single network-attached smelting block for **Applied Energistics 2** and **Refined Storage 2**. It holds up to **576 installed furnaces** (vanilla, Iron Furnaces tiers including the Allthemodium family and Rainbow, and Mystical Agriculture upgrade items), smelts in aggregate without simulating individual furnaces, and is driven entirely by network autocrafting and stock maintenance.

**Status:** Phase 1 AE2 prototype verified in ATM10 with the alpha 2 smoke-test JAR. The full pack launched, the in-game AE2 smoke tests passed, and an in-flight smelt resumed successfully after a server restart.

- [Design specification and feasibility notes](NAF_Design.md)

Target modpack: All the Mods 10 (ATM10).

## Phase 1 AE2 prototype

The prototype accepts one vanilla furnace and one AE2 processing pattern with a single smeltable input item. The block uses the vanilla furnace model during testing. Use a disposable creative world with AE2 installed.

1. Build with Java 21 and `./gradlew build`. Install the JAR from `build/libs/` in the test instance.
2. Run `/give @s naf:network_attached_furnace`, place the block, and cable it to a powered AE2 grid with a crafting CPU, pattern terminal, and item storage. Right-click the block with a vanilla furnace to install it.
3. Encode a processing pattern for one raw iron into one iron ingot and right-click the block with the encoded pattern. Open the block with an empty hand to see its status. Sneak-right-click with an empty hand to remove the pattern first, then the furnace once idle.
4. Put one raw iron in network storage and request one iron ingot. Confirm the CPU finishes and exactly one ingot comes back to the requester or grid. With several raw iron in storage, request several ingots to exercise successive pushes while the provider is busy.
5. During another smelt, disconnect the grid power. Confirm the block retains its progress. Restore power and confirm it finishes with exactly one ingot. Repeat across a world save and reload.
6. For a blocked output, fill or partition network storage so it cannot take iron ingots. Cancel the CPU job once the NAF shows smelting, so the CPU does not claim the finished ingot before storage. Confirm the block reports that it is waiting to return output. Free storage space and confirm one ingot appears, the block returns to idle, and it can accept a new request.

Phase 1 uses a single in-flight smelt. The aggregated furnace engine, RS2 adapter, and stock maintenance are later roadmap items.
