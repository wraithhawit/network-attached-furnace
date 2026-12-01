package io.github.wraithhawit.naf;

import java.util.Locale;

import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.InterModComms;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.InterModEnqueueEvent;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;

@Mod(Naf.ID)
public final class Naf {
    public static final String ID = "naf";
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ID);
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, ID);

    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, ID);

    static final DeferredItem<Item> RS2_RECOVERY = ITEMS.registerSimpleItem("rs2_recovery_capsule",
            new Item.Properties().stacksTo(1));

    private static int recipeRevision;

    static int recipeRevision() {
        return recipeRevision;
    }

    private static void recipesReloaded(OnDatapackSyncEvent event) {
        if (event.getPlayer() == null) {
            recipeRevision++;
        }
    }

    static boolean supportsAe2() {
        return ModList.get().isLoaded("ae2");
    }

    static boolean supportsRs2() {
        return ModList.get().getModContainerById("refinedstorage")
                .map(container -> container.getModInfo().getVersion().toString().equals("2.0.9"))
                .orElse(false);
    }

    static final DeferredHolder<MenuType<?>, MenuType<NafMenu>> MENU = MENUS.register("network_attached_furnace",
            () -> new MenuType<>(NafMenu::new, FeatureFlags.DEFAULT_FLAGS));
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
        MENUS.register(bus);
        bus.addListener(this::registerCapabilities);
        bus.addListener(Naf::registerInventoryTweaksBlacklist);
        NeoForge.EVENT_BUS.addListener(Naf::recipesReloaded);
        NeoForge.EVENT_BUS.addListener(Naf::registerCommands);
    }

    private static void registerCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("naf").requires(source -> source.hasPermission(2))
                .then(Commands.literal("debug").then(Commands.argument("pos", BlockPosArgument.blockPos())
                        .executes(context -> {
                            var source = context.getSource();
                            var pos = BlockPosArgument.getLoadedBlockPos(context, "pos");
                            if (!(source.getLevel().getBlockEntity(pos) instanceof NafBlockEntity block)) {
                                source.sendFailure(Component.literal("No Network Attached Furnace at " + pos.toShortString()));
                                return 0;
                            }
                            var capacity = block.furnaces().capacity();
                            String status = String.format(Locale.ROOT,
                                    "NAF %s | network=%s pause=%s demand=%.2f FE/t draw=%.2f FE/t throughput=%.3f items/s work=%d held_output=%d rs2_tasks=%d rs2_serving=%d",
                                    pos.toShortString(), block.networkState(), block.pauseReason(),
                                    block.demandedPower(), block.suppliedPower(), capacity.workPerTick() / 10,
                                    block.workItems(), block.heldOutput(), block.heldRs2Tasks(), block.servingRs2Tasks());
                            source.sendSuccess(() -> Component.literal(status), false);
                            return 1;
                        })))
                .then(Commands.literal("return-work").then(Commands.argument("pos", BlockPosArgument.blockPos())
                        .executes(context -> {
                            var source = context.getSource();
                            var pos = BlockPosArgument.getLoadedBlockPos(context, "pos");
                            if (!(source.getLevel().getBlockEntity(pos) instanceof NafBlockEntity block)) {
                                source.sendFailure(Component.literal("No Network Attached Furnace at " + pos.toShortString()));
                                return 0;
                            }
                            if (!block.returnWork()) {
                                source.sendFailure(Component.literal("Connect the owning grid and try again while work is held."));
                                return 0;
                            }
                            source.sendSuccess(() -> Component.literal("Returning held work to " + block.networkState()), true);
                            return 1;
                        }))));
    }

    private static void registerInventoryTweaksBlacklist(InterModEnqueueEvent event) {
        // The screen name is also sent on dedicated servers, where the screen class cannot load.
        InterModComms.sendTo(ID, "invtweaks", "blacklist-screen", () -> "io.github.wraithhawit.naf.NafScreen");
        InterModComms.sendTo(ID, "invtweaks", "blacklist-screen", () -> "io.github.wraithhawit.naf.NafMenu");
    }

    private void registerCapabilities(RegisterCapabilitiesEvent event) {
        if (supportsRs2()) {
            NafRs2.registerCapabilities(event);
        }
        if (supportsAe2()) {
            NafAe2.registerCapabilities(event);
        }
        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, BLOCK_ENTITY.get(),
                (furnace, unused) -> furnace.patterns().automation());
    }
}
