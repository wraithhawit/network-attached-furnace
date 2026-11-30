package io.github.wraithhawit.naf;

import appeng.api.AECapabilities;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;

@Mod(Naf.ID)
public final class Naf {
    public static final String ID = "naf";
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ID);
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, ID);

    static final DeferredBlock<NafBlock> BLOCK = BLOCKS.register("network_attached_furnace",
            () -> new NafBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.STONE)
                    .strength(3.5F)
                    .requiresCorrectToolForDrops()
                    .sound(SoundType.STONE)));
    static final DeferredHolder<BlockEntityType<?>, BlockEntityType<NafBlockEntity>> BLOCK_ENTITY =
            BLOCK_ENTITIES.register("network_attached_furnace",
                    () -> BlockEntityType.Builder.of(NafBlockEntity::new, BLOCK.get()).build(null));

    public Naf(IEventBus bus) {
        ITEMS.registerSimpleBlockItem(BLOCK);
        BLOCKS.register(bus);
        ITEMS.register(bus);
        BLOCK_ENTITIES.register(bus);
        bus.addListener(this::registerCapabilities);
    }

    private void registerCapabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(AECapabilities.IN_WORLD_GRID_NODE_HOST, BLOCK_ENTITY.get(),
                (furnace, unused) -> furnace);
    }
}
