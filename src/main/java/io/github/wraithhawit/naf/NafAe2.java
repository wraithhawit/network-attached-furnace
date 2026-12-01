package io.github.wraithhawit.naf;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;

import appeng.api.AECapabilities;
import appeng.api.config.Actionable;
import appeng.api.config.PowerMultiplier;
import appeng.api.config.PowerUnit;
import appeng.api.crafting.IPatternDetails;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.networking.GridFlags;
import appeng.api.networking.GridHelper;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IInWorldGridNodeHost;
import appeng.api.networking.IManagedGridNode;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.KeyCounter;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

final class NafAe2 implements IInWorldGridNodeHost, IActionHost, ICraftingProvider {
    // Hold one second of idle power so a slowly charging grid can still use its surplus.
    private static final int IDLE_RESERVE_TICKS = 20;

    private final NafBlockEntity block;
    private final IActionSource actionSource = IActionSource.ofMachine(this);
    private IManagedGridNode node;
    private CompoundTag savedNode;
    private List<IPatternDetails> patterns;

    NafAe2(NafBlockEntity block, CompoundTag savedNode) {
        this.block = block;
        this.savedNode = savedNode;
    }

    static void registerCapabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(AECapabilities.IN_WORLD_GRID_NODE_HOST, Naf.BLOCK_ENTITY.get(),
                (block, unused) -> block.ae2());
    }

    void initialize() {
        if (node == null) {
            node = GridHelper.createManagedNode(this, (owner, ignored) -> owner.block.setChanged())
                    .setTagName("ae2")
                    .setInWorldNode(true)
                    .setFlags(GridFlags.REQUIRE_CHANNEL)
                    .setIdlePowerUsage(1)
                    .setVisualRepresentation(Naf.BLOCK.get())
                    .addService(ICraftingProvider.class, this);
            node.loadFromNBT(savedNode);
            node.create(block.getLevel(), block.getBlockPos());
        }
    }

    void disconnect() {
        if (node != null) {
            node.saveToNBT(savedNode);
            node.destroy();
            node = null;
        }
    }

    void save(CompoundTag tag) {
        if (node != null) {
            node.saveToNBT(tag);
        } else if (savedNode.contains("ae2")) {
            tag.put("ae2", savedNode.getCompound("ae2").copy());
        }
    }

    @Override
    public IGridNode getGridNode(Direction side) {
        return getActionableNode();
    }

    @Override
    public IGridNode getActionableNode() {
        return node == null ? null : node.getNode();
    }

    boolean online() {
        return node != null && node.isActive();
    }

    boolean hasNeighbor() {
        var level = block.getLevel();
        for (Direction face : Direction.values()) {
            var pos = block.getBlockPos().relative(face);
            if (level.hasChunkAt(pos) && !(level.getBlockEntity(pos) instanceof NafBlockEntity)) {
                var host = level.getCapability(AECapabilities.IN_WORLD_GRID_NODE_HOST, pos);
                if (host != null) {
                    return true;
                }
            }
        }
        return false;
    }

    void refresh() {
        patterns = null;
        if (node != null) {
            ICraftingProvider.requestUpdate(node);
        }
    }

    @Override
    public List<IPatternDetails> getAvailablePatterns() {
        if (!block.advertises(NafNetwork.AE2) || !online()) {
            return List.of();
        }
        if (patterns == null) {
            var advertised = new LinkedHashSet<IPatternDetails>();
            for (int slot = 0; slot < block.patterns().getSlots(); slot++) {
                var details = decode(block.patterns().getStackInSlot(slot));
                if (details != null) {
                    advertised.add(details);
                }
            }
            patterns = List.copyOf(advertised);
        }
        return patterns;
    }

    Object patternIdentity(ItemStack stack) {
        return decode(stack);
    }

    boolean isPattern(ItemStack stack) {
        return decode(stack) != null;
    }

    private IPatternDetails decode(ItemStack stack) {
        if (!NafBlockEntity.isAePattern(stack)) {
            return null;
        }
        var details = PatternDetailsHelper.decodePattern(stack, block.getLevel());
        if (details == null || details.getInputs().length == 0) {
            return null;
        }
        for (var slot : details.getInputs()) {
            var choices = slot.getPossibleInputs();
            if (choices.length == 0 || slot.getMultiplier() <= 0) {
                return null;
            }
            for (var choice : choices) {
                if (choice.amount() <= 0 || !(choice.what() instanceof AEItemKey key)
                        || !block.hasSmeltingRecipe(key.toStack())) {
                    return null;
                }
            }
        }
        return details;
    }

    @Override
    public boolean isBusy() {
        return !block.canAccept(NafNetwork.AE2);
    }

    @Override
    public boolean pushPattern(IPatternDetails requested, KeyCounter[] inputs) {
        if (isBusy() || inputs.length != requested.getInputs().length || !getAvailablePatterns().contains(requested)) {
            return false;
        }
        var prepared = new ArrayList<NafBlockEntity.CountedInput>();
        for (KeyCounter counter : inputs) {
            for (var entry : counter) {
                if (!(entry.getKey() instanceof AEItemKey item)) {
                    return false;
                }
                prepared.add(new NafBlockEntity.CountedInput(item.toStack(), entry.getLongValue()));
            }
        }
        return block.accept(NafNetwork.AE2, prepared, true);
    }

    NafBlockEntity.StockPattern stockPattern(ItemStack stack) {
        var details = decode(stack);
        if (details == null || !(details.getPrimaryOutput().what() instanceof AEItemKey output)) {
            return null;
        }
        var inputs = new LinkedHashMap<AEItemKey, Long>();
        for (var slot : details.getInputs()) {
            var first = slot.getPossibleInputs()[0];
            if (!(first.what() instanceof AEItemKey item)
                    || slot.getMultiplier() > NafBlockEntity.MAX_ITERATION_INPUTS / first.amount()) {
                return null;
            }
            inputs.merge(item, first.amount() * slot.getMultiplier(), Long::sum);
        }
        return new NafBlockEntity.StockPattern(details, output.toStack(), inputs.entrySet().stream()
                .map(entry -> new NafBlockEntity.CountedInput(entry.getKey().toStack(), entry.getValue())).toList(),
                details.getInputs().length == 1);
    }

    double draw(double requested) {
        var energy = node.getGrid().getEnergyService();
        double requestedAe = PowerUnit.FE.convertTo(PowerUnit.AE, requested);
        double idlePerTick = PowerMultiplier.CONFIG.multiply(energy.getIdlePowerUsage());
        // Leave room for smelting after the next idle charge on a small, fully charged grid.
        double bufferReserveLimit = energy.getMaxStoredPower() - 2 * idlePerTick;
        double idleReserve = Math.clamp(bufferReserveLimit, idlePerTick, idlePerTick * IDLE_RESERVE_TICKS);
        double available = energy.extractAEPower(requestedAe + idleReserve, Actionable.SIMULATE, PowerMultiplier.ONE);
        double drawAe = Math.clamp(available - idleReserve, 0, requestedAe);
        if (drawAe == 0) {
            return 0;
        }
        return PowerUnit.AE.convertTo(PowerUnit.FE, energy.extractAEPower(drawAe, Actionable.MODULATE, PowerMultiplier.ONE));
    }

    NafBlockEntity.StorageAccess storageAccess() {
        var storage = node.getGrid().getStorageService().getInventory();
        return new NafBlockEntity.StorageAccess() {
            @Override
            public long count(ItemStack item) {
                return storage.getAvailableStacks().get(AEItemKey.of(item));
            }

            @Override
            public long insert(ItemStack item, long amount) {
                return storage.insert(AEItemKey.of(item), amount, Actionable.MODULATE, actionSource);
            }

            @Override
            public long extract(ItemStack item, long amount, boolean simulate) {
                return storage.extract(AEItemKey.of(item), amount,
                        simulate ? Actionable.SIMULATE : Actionable.MODULATE, actionSource);
            }
        };
    }
}
