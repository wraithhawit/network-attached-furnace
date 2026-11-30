package io.github.wraithhawit.naf;

import java.util.List;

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

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Containers;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

final class NafBlockEntity extends BlockEntity implements IInWorldGridNodeHost, IActionHost, ICraftingProvider {
    private static final ResourceLocation PROCESSING_PATTERN =
            ResourceLocation.fromNamespaceAndPath("ae2", "processing_pattern");
    private static final double FURNACE_FE_PER_TICK = 25;
    private static final double PROGRESS_EPSILON = 1e-8;

    private final IActionSource actionSource = IActionSource.ofMachine(this);
    private IManagedGridNode gridNode;
    private CompoundTag savedNode = new CompoundTag();
    private boolean advertisedOnline;
    private ItemStack furnace = ItemStack.EMPTY;
    private ItemStack pattern = ItemStack.EMPTY;
    private ItemStack input = ItemStack.EMPTY;
    private ItemStack result = ItemStack.EMPTY;
    private int duration;
    private double progress;

    NafBlockEntity(BlockPos pos, BlockState state) {
        super(Naf.BLOCK_ENTITY.get(), pos, state);
    }

    @Override
    public IGridNode getGridNode(Direction side) {
        return getActionableNode();
    }

    @Override
    public IGridNode getActionableNode() {
        return gridNode == null ? null : gridNode.getNode();
    }

    private boolean online() {
        return gridNode != null && gridNode.isActive();
    }

    private void refreshPatterns() {
        if (gridNode != null) {
            ICraftingProvider.requestUpdate(gridNode);
        }
    }

    boolean acceptsHandItem(ItemStack stack) {
        return stack.is(Items.FURNACE) || (!stack.isEmpty()
                && PROCESSING_PATTERN.equals(BuiltInRegistries.ITEM.getKey(stack.getItem())));
    }

    void install(Player player, ItemStack stack) {
        boolean isFurnace = stack.is(Items.FURNACE);
        if (!(isFurnace ? furnace : pattern).isEmpty()) {
            tell(player, "slot_full");
            return;
        }

        if (isFurnace) {
            furnace = stack.copyWithCount(1);
        } else {
            ItemStack candidate = stack.copyWithCount(1);
            if (patternInput(PatternDetailsHelper.decodePattern(candidate, level)) == null) {
                tell(player, "invalid_pattern");
                return;
            }
            pattern = candidate;
        }

        if (!player.getAbilities().instabuild) {
            stack.shrink(1);
        }
        setChanged();
        refreshPatterns();
        showStatus(player);
    }

    void removeInstalledItem(Player player) {
        ItemStack removed = pattern;
        if (!removed.isEmpty()) {
            pattern = ItemStack.EMPTY;
        } else if (isBusy()) {
            tell(player, "busy");
            return;
        } else {
            removed = furnace;
            furnace = ItemStack.EMPTY;
        }
        if (!removed.isEmpty()) {
            if (!player.addItem(removed) && !removed.isEmpty()) {
                player.drop(removed, false);
            }
            setChanged();
            refreshPatterns();
        }
        showStatus(player);
    }

    void showStatus(Player player) {
        Component work = input.isEmpty()
                ? message(result.isEmpty() ? "idle" : "waiting")
                : message("smelting", (int) (100 * progress / duration));
        tell(player, "status", message(online() ? "online" : "offline"),
                message(furnace.isEmpty() ? "empty" : "installed"),
                message(pattern.isEmpty() ? "empty" : "installed"), work);
    }

    private static Component message(String key, Object... args) {
        return Component.translatable("message.naf." + key, args);
    }

    private static void tell(Player player, String key, Object... args) {
        player.displayClientMessage(message(key, args), true);
    }

    @Override
    public List<IPatternDetails> getAvailablePatterns() {
        if (!online() || furnace.isEmpty() || pattern.isEmpty()) {
            return List.of();
        }
        IPatternDetails details = PatternDetailsHelper.decodePattern(pattern, level);
        return patternInput(details) == null ? List.of() : List.of(details);
    }

    private AEItemKey patternInput(IPatternDetails details) {
        if (details == null || details.getInputs().length != 1) {
            return null;
        }
        var slot = details.getInputs()[0];
        var choices = slot.getPossibleInputs();
        if (slot.getMultiplier() != 1 || choices.length != 1 || choices[0].amount() != 1
                || !(choices[0].what() instanceof AEItemKey key) || recipe(key.toStack()) == null) {
            return null;
        }
        return key;
    }

    private RecipeHolder<SmeltingRecipe> recipe(ItemStack stack) {
        return level.getRecipeManager().getRecipeFor(RecipeType.SMELTING, new SingleRecipeInput(stack), level)
                .orElse(null);
    }

    @Override
    public boolean isBusy() {
        return !input.isEmpty() || !result.isEmpty();
    }

    @Override
    public boolean pushPattern(IPatternDetails requested, KeyCounter[] inputs) {
        if (isBusy() || inputs.length != 1 || !getAvailablePatterns().contains(requested)) {
            return false;
        }
        var supplied = inputs[0].getFirstEntry();
        if (inputs[0].size() != 1 || supplied == null || supplied.getLongValue() != 1
                || !(supplied.getKey() instanceof AEItemKey key)) {
            return false;
        }
        ItemStack stack = key.toStack();
        var recipe = recipe(stack);
        if (recipe == null) {
            return false;
        }
        ItemStack output = recipe.value().assemble(new SingleRecipeInput(stack), level.registryAccess());
        if (output.isEmpty()) {
            return false;
        }
        input = stack;
        result = output;
        duration = Math.max(1, recipe.value().getCookingTime());
        progress = 0;
        setChanged();
        return true;
    }

    void tick() {
        if (gridNode == null) {
            // The server ticker runs only after the block entity's chunk can tick.
            gridNode = GridHelper.createManagedNode(this, (owner, node) -> owner.setChanged())
                    .setTagName("ae2")
                    .setInWorldNode(true)
                    .setFlags(GridFlags.REQUIRE_CHANNEL)
                    .setIdlePowerUsage(1)
                    .setVisualRepresentation(Naf.BLOCK.get())
                    .addService(ICraftingProvider.class, this);
            gridNode.loadFromNBT(savedNode);
            gridNode.create(level, worldPosition);
        }

        boolean active = online();
        if (active != advertisedOnline) {
            advertisedOnline = active;
            refreshPatterns();
        }
        if (!active || !isBusy()) {
            return;
        }

        var grid = gridNode.getGrid();
        if (!input.isEmpty()) {
            double aePerTick = PowerUnit.FE.convertTo(PowerUnit.AE, FURNACE_FE_PER_TICK);
            double draw = aePerTick * Math.min(1, duration - progress);
            double supplied = grid.getEnergyService().extractAEPower(draw, Actionable.MODULATE, PowerMultiplier.ONE);
            if (supplied <= 0) {
                return;
            }
            progress = Math.min(duration, progress + supplied / aePerTick);
            if (duration - progress <= PROGRESS_EPSILON) {
                input = ItemStack.EMPTY;
            }
            setChanged();
        }

        if (input.isEmpty() && !result.isEmpty()) {
            // AE2's crafting storage claims pending CPU outputs before ordinary storage.
            long inserted = grid.getStorageService().getInventory().insert(AEItemKey.of(result),
                    result.getCount(), Actionable.MODULATE, actionSource);
            if (inserted > 0) {
                result.shrink((int) inserted);
                setChanged();
            }
        }
    }

    void dropContents() {
        Containers.dropItemStack(level, worldPosition.getX(), worldPosition.getY(), worldPosition.getZ(), furnace);
        Containers.dropItemStack(level, worldPosition.getX(), worldPosition.getY(), worldPosition.getZ(), pattern);
        // A smelt owns either the original ingredient or the finished output.
        Containers.dropItemStack(level, worldPosition.getX(), worldPosition.getY(), worldPosition.getZ(),
                input.isEmpty() ? result : input);
        furnace = ItemStack.EMPTY;
        pattern = ItemStack.EMPTY;
        input = ItemStack.EMPTY;
        result = ItemStack.EMPTY;
    }

    @Override
    public void onChunkUnloaded() {
        disconnect();
        super.onChunkUnloaded();
    }

    @Override
    public void setRemoved() {
        disconnect();
        super.setRemoved();
    }

    private void disconnect() {
        if (gridNode != null) {
            gridNode.saveToNBT(savedNode);
            gridNode.destroy();
            gridNode = null;
            advertisedOnline = false;
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (gridNode != null) {
            gridNode.saveToNBT(tag);
        } else if (savedNode.contains("ae2")) {
            tag.put("ae2", savedNode.getCompound("ae2").copy());
        }
        tag.put("furnace", furnace.saveOptional(registries));
        tag.put("pattern", pattern.saveOptional(registries));
        tag.put("input", input.saveOptional(registries));
        tag.put("result", result.saveOptional(registries));
        tag.putInt("duration", duration);
        tag.putDouble("progress", progress);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        savedNode = new CompoundTag();
        if (tag.contains("ae2")) {
            savedNode.put("ae2", tag.getCompound("ae2").copy());
        }
        furnace = ItemStack.parseOptional(registries, tag.getCompound("furnace"));
        pattern = ItemStack.parseOptional(registries, tag.getCompound("pattern"));
        input = ItemStack.parseOptional(registries, tag.getCompound("input"));
        result = ItemStack.parseOptional(registries, tag.getCompound("result"));
        duration = tag.getInt("duration");
        progress = tag.getDouble("progress");
    }
}
