package io.github.wraithhawit.naf;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Containers;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

final class NafBlockEntity extends BlockEntity {
    static final int MAX_ITERATION_INPUTS = Integer.MAX_VALUE / 128;
    private static final int STOCK_CHECK_TICKS = 20;
    private static final ResourceLocation PROCESSING_PATTERN =
            ResourceLocation.fromNamespaceAndPath("ae2", "processing_pattern");

    private NafAe2 ae2;
    private CompoundTag savedNode = new CompoundTag();
    private static final ResourceLocation RS2_PATTERN = ResourceLocation.fromNamespaceAndPath("refinedstorage", "pattern");
    private NafNetwork advertisedNetwork = NafNetwork.NONE;
    private NafRs2 rs2;
    private ListTag savedRs2Tasks = new ListTag();
    private NafNetwork network = NafNetwork.NONE;
    private boolean returnAeWork;
    private boolean returnRsWork;
    private boolean cancelRsTasks;
    private int recipeRevision = Naf.recipeRevision();
    private final NafFurnaceInventory furnaces = new NafFurnaceInventory(this::inventoryChanged);
    private final NafPatternInventory patterns = new NafPatternInventory(this::isValidPattern, this::inventoryChanged);
    private final NafSmeltingWork work = new NafSmeltingWork();
    private final NafSmeltingWork rsWork = new NafSmeltingWork();
    private NafSettings.Scheduler scheduler = NafSettings.Scheduler.FAIR_SHARING;
    private NafSettings.Redstone redstone = NafSettings.Redstone.IGNORE;
    private double demandedPower;
    private double suppliedPower;
    private int stockCooldown;
    private int rsStockCooldown;

    NafBlockEntity(BlockPos pos, BlockState state) {
        super(Naf.BLOCK_ENTITY.get(), pos, state);
    }

    NafAe2 ae2() {
        if (ae2 == null) {
            ae2 = new NafAe2(this, savedNode);
        }
        return ae2;
    }

    private boolean aeOnline() {
        return ae2 != null && ae2.online();
    }

    private void refreshPatterns() {
        if (ae2 != null) {
            ae2.refresh();
        }
        if (rs2 != null) {
            rs2.refresh(advertises(NafNetwork.RS2));
        }
    }

    private void inventoryChanged() {
        setChanged();
        refreshPatterns();
    }

    static boolean isPatternItem(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return PROCESSING_PATTERN.equals(id) || RS2_PATTERN.equals(id);
    }

    static boolean isAePattern(ItemStack stack) {
        return !stack.isEmpty() && PROCESSING_PATTERN.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    private boolean isValidPattern(ItemStack stack) {
        if (!isPatternItem(stack) || level == null) {
            return false;
        }
        if (RS2_PATTERN.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()))) {
            return Naf.supportsRs2() && rs2().isPattern(stack);
        }
        return Naf.supportsAe2() && ae2().isPattern(stack);
    }

    Object patternIdentity(ItemStack stack) {
        if (isAePattern(stack)) {
            return Naf.supportsAe2() ? ae2().patternIdentity(stack) : null;
        }
        return !stack.isEmpty() && Naf.supportsRs2() ? rs2().patternIdentity(stack) : null;
    }

    NafRs2 rs2() {
        if (rs2 == null) {
            rs2 = new NafRs2(this, savedRs2Tasks);
            savedRs2Tasks = new ListTag();
        }
        return rs2;
    }

    boolean hasSmeltingRecipe(ItemStack stack) {
        return recipe(stack) != null;
    }

    boolean advertises(NafNetwork family) {
        return network == family && furnaces.capacity().furnaces() > 0 && switch (family) {
            case AE2 -> !returnAeWork && !holdsRsWork();
            case RS2 -> !returnRsWork && work.isEmpty();
            default -> false;
        };
    }

    boolean canAccept(NafNetwork family) {
        return freeAutocraftCapacity(family, Integer.MAX_VALUE) > 0;
    }

    int freeAutocraftCapacity(NafNetwork family, int recipeTicks) {
        if (!isOnline() || !advertises(family)) {
            return 0;
        }
        var work = family == NafNetwork.AE2 ? this.work : rsWork;
        int shortest = Math.min(recipeTicks, work.shortestDuration(true));
        return Math.max(0, furnaces.capacity().queueCapacity(shortest, 1) - work.activeAutocraftCapacity());
    }

    int recipeTicks(ItemStack stack) {
        var recipe = recipe(stack);
        return recipe == null ? Integer.MAX_VALUE : Math.max(1, recipe.value().getCookingTime());
    }

    boolean accept(NafNetwork family, List<CountedInput> inputs, boolean execute) {
        return accept(family, inputs, execute, null);
    }

    boolean accept(NafNetwork family, List<CountedInput> inputs, boolean execute, UUID rs2Task) {
        if (!canAccept(family)) {
            return false;
        }
        var work = family == NafNetwork.AE2 ? this.work : rsWork;
        List<PreparedSmelt> smelts = prepare(inputs, work, true);
        if (smelts.isEmpty()) {
            return false;
        }
        if (execute) {
            enqueue(work, smelts, 1, false, rs2Task);
        }
        return true;
    }

    void useRecovery(Player player, ItemStack capsule) {
        if (network != NafNetwork.RS2 || !isOnline() || switchBlocker() != NafNetwork.NONE) {
            tell(player, "recovery_needs_rs2");
            return;
        }
        CompoundTag remaining = rs2.recoverCapsule(capsule.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag());
        if (isRecoveryEmpty(remaining)) {
            capsule.shrink(1);
            tell(player, "recovery_complete");
        } else {
            capsule.set(DataComponents.CUSTOM_DATA, CustomData.of(remaining));
            tell(player, "recovery_pending");
        }
        setChanged();
    }

    void dropRecovery(CompoundTag data) {
        if (!isRecoveryEmpty(data)) {
            ItemStack capsule = Naf.RS2_RECOVERY.toStack();
            capsule.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
            dropItem(capsule);
        }
    }

    private static boolean isRecoveryEmpty(CompoundTag data) {
        return data.getList("resources", Tag.TAG_COMPOUND).isEmpty() && data.getList("tasks", Tag.TAG_COMPOUND).isEmpty();
    }

    boolean acceptsHandItem(ItemStack stack) {
        return NafFurnaceInventory.accepts(stack) || isPatternItem(stack) || stack.is(Naf.RS2_RECOVERY.get());
    }

    void install(Player player, ItemStack stack) {
        if (stack.is(Naf.RS2_RECOVERY.get())) {
            useRecovery(player, stack);
            return;
        }
        int installed = 1;
        if (NafFurnaceInventory.accepts(stack)) {
            installed = stack.getCount() - furnaces.insertStack(stack).getCount();
            if (installed == 0) {
                tell(player, "slot_full");
                return;
            }
        } else {
            int slot = patterns.firstFreeSlot();
            if (slot < 0) {
                tell(player, "slot_full");
                return;
            }
            if (!patterns.insertItem(slot, stack.copyWithCount(1), false).isEmpty()) {
                tell(player, "invalid_pattern");
                return;
            }
        }
        if (!player.getAbilities().instabuild) {
            stack.shrink(installed);
        }
        showStatus(player);
    }

    void removeInstalledItem(Player player) {
        ItemStack removed = patterns.extractLast();
        if (removed.isEmpty()) {
            removed = furnaces.extractOne();
        }
        if (!removed.isEmpty() && !player.addItem(removed) && !removed.isEmpty()) {
            player.drop(removed, false);
        }
        showStatus(player);
    }

    void showStatus(Player player) {
        int progress = progress();
        Component workStatus = progress >= 0 ? message("smelting", progress)
                : message(workItems() == 0 ? "idle" : "waiting");
        tell(player, "status", message(networkState().name().toLowerCase(java.util.Locale.ROOT)),
                furnaces.capacity().furnaces(), NafFurnaceInventory.SLOT_COUNT * 64,
                patterns.installedCount(), workStatus);
    }

    NafFurnaceInventory furnaces() {
        return furnaces;
    }

    NafPatternInventory patterns() {
        return patterns;
    }

    NafSettings.Scheduler scheduler() {
        return scheduler;
    }

    NafSettings.Redstone redstone() {
        return redstone;
    }

    void cycleScheduler() {
        scheduler = scheduler.next();
        setChanged();
    }

    void cycleRedstone() {
        redstone = redstone.next();
        setChanged();
    }

    int progress() {
        NafNetwork held = switchBlocker();
        return (held == NafNetwork.RS2 || (held == NafNetwork.NONE && network == NafNetwork.RS2)
                ? rsWork : work).smeltingProgress().orElse(-1);
    }

    boolean isOnline() {
        return (network == NafNetwork.AE2 && aeOnline())
                || (network == NafNetwork.RS2 && rs2 != null && rs2.online());
    }

    NafNetwork networkState() {
        return isOnline() || network == NafNetwork.CONFLICT || switchBlocker() != NafNetwork.NONE
                ? network : NafNetwork.NONE;
    }

    boolean isPaused() {
        return switchBlocker() != NafNetwork.NONE || redstonePaused();
    }

    boolean redstonePaused() {
        return !redstone.allowsWork(level.hasNeighborSignal(worldPosition));
    }

    NafNetwork switchBlocker() {
        // Older saves can contain both queues. Let each owner drain its own queue on reconnection.
        if (network == NafNetwork.AE2 && work.isEmpty() && holdsRsWork()) {
            return NafNetwork.RS2;
        }
        if (network == NafNetwork.RS2 && !work.isEmpty() && !holdsRsWork()) {
            return NafNetwork.AE2;
        }
        return NafNetwork.NONE;
    }

    private boolean holdsRsWork() {
        return !rsWork.isEmpty() || !savedRs2Tasks.isEmpty() || (rs2 != null && rs2.hasHeldWork());
    }

    int workItems() {
        return work.occupiedCapacity() + rsWork.occupiedCapacity();
    }

    long heldOutput() {
        return work.heldOutput() + rsWork.heldOutput();
    }

    int heldRs2Tasks() {
        return rs2 == null ? savedRs2Tasks.size() : rs2.heldTaskCount();
    }

    int servingRs2Tasks() {
        return rsWork.rs2Tasks().size();
    }

    String pauseReason() {
        NafNetwork held = switchBlocker();
        if (held != NafNetwork.NONE) {
            return "held_work_" + held;
        }
        if (network == NafNetwork.CONFLICT) {
            return "network_conflict";
        }
        if (!isOnline()) {
            return "offline";
        }
        if (network == NafNetwork.AE2 ? returnAeWork : returnRsWork) {
            return "returning_held_work";
        }
        if (redstonePaused()) {
            return "redstone";
        }
        return furnaces.capacity().furnaces() == 0 ? "no_furnaces" : "none";
    }

    boolean returnWork() {
        if (!isOnline() || switchBlocker() != NafNetwork.NONE) {
            return false;
        }
        if (network == NafNetwork.AE2 && !work.isEmpty()) {
            returnAeWork = true;
        } else if (network == NafNetwork.RS2 && (!rsWork.isEmpty() || rs2.hasTasks())) {
            rs2.cancelDispatchedTasks(rsWork.rs2Tasks(), false);
            rs2.cancelTasks();
            returnRsWork = true;
        } else {
            return false;
        }
        setChanged();
        refreshPatterns();
        return true;
    }

    double demandedPower() {
        return demandedPower;
    }

    double suppliedPower() {
        return suppliedPower;
    }

    private static Component message(String key, Object... args) {
        return Component.translatable("message.naf." + key, args);
    }

    private static void tell(Player player, String key, Object... args) {
        player.displayClientMessage(message(key, args), true);
    }

    private RecipeHolder<SmeltingRecipe> recipe(ItemStack stack) {
        return level.getRecipeManager().getRecipeFor(RecipeType.SMELTING, new SingleRecipeInput(stack), level)
                .orElse(null);
    }

    private List<PreparedSmelt> prepare(List<CountedInput> inputs, NafSmeltingWork target, boolean autocrafting) {
        var smelts = new ArrayList<PreparedSmelt>();
        int limit = MAX_ITERATION_INPUTS - target.autocraftCapacity();
        int accepted = 0;
        for (CountedInput entry : inputs) {
            if (entry.input().isEmpty() || entry.count() <= 0 || entry.count() > limit - accepted) {
                return List.of();
            }
            var recipe = recipe(entry.input());
            if (recipe == null) {
                return List.of();
            }
            ItemStack result = recipe.value().assemble(new SingleRecipeInput(entry.input()), level.registryAccess());
            if (result.isEmpty() || (autocrafting && target.hasHeldOutput(result))) {
                return List.of();
            }
            accepted += (int) entry.count();
            smelts.add(new PreparedSmelt(entry.input(), result, (int) entry.count(), recipe.value().getCookingTime()));
        }
        return smelts;
    }

    private void enqueue(NafSmeltingWork target, List<PreparedSmelt> smelts, int iterations, boolean stock, UUID rs2Task) {
        for (PreparedSmelt smelt : smelts) {
            target.enqueue(smelt.input(), smelt.result(), Math.max(1, smelt.ticks()), iterations * smelt.count(), stock, rs2Task);
        }
        setChanged();
    }

    record CountedInput(ItemStack input, long count) {
    }

    private record PreparedSmelt(ItemStack input, ItemStack result, int count, int ticks) {
    }

    void adjustStock(int slot, boolean target, int adjustment) {
        if (patterns.getStackInSlot(slot).isEmpty()) {
            return;
        }
        var rule = patterns.rule(slot);
        int minimum = target ? rule.minimum() : Math.clamp(rule.minimum() + adjustment, 0, NafPatternInventory.MAX_STOCK);
        int refill = target ? Math.clamp(rule.target() + adjustment, minimum, NafPatternInventory.MAX_STOCK)
                : Math.max(minimum, rule.target());
        if (patterns.setRule(slot, new NafPatternInventory.StockRule(minimum, refill, minimum > 0 && rule.refilling()))) {
            stockCooldown = 0;
            rsStockCooldown = 0;
            setChanged();
        }
    }

    private void maintainStock(StorageAccess storage, NafFurnaceInventory.Capacity capacity, NafSmeltingWork work,
            boolean refined) {
        if (work.activeCapacity() >= capacity.queueCapacity(work.shortestDuration(false), STOCK_CHECK_TICKS)
                || (refined ? rsStockCooldown-- : stockCooldown--) > 0) {
            return;
        }
        if (refined) {
            rsStockCooldown = STOCK_CHECK_TICKS - 1;
        } else {
            stockCooldown = STOCK_CHECK_TICKS - 1;
        }
        var duplicates = new LinkedHashMap<Object, List<Integer>>();
        var planned = new LinkedHashMap<Object, StockPattern>();
        for (int slot = 0; slot < patterns.getSlots(); slot++) {
            if (patterns.rule(slot).minimum() > 0) {
                ItemStack stack = patterns.getStackInSlot(slot);
                StockPattern plan = refined ? rs2.stockPattern(stack) : ae2.stockPattern(stack);
                if (plan != null) {
                    duplicates.computeIfAbsent(plan.identity(), ignored -> new ArrayList<>()).add(slot);
                    planned.putIfAbsent(plan.identity(), plan);
                }
            }
        }
        for (var entry : duplicates.entrySet()) {
            refill(storage, planned.get(entry.getKey()), entry.getValue(), capacity, work);
            if (work.activeCapacity() >= capacity.queueCapacity(work.shortestDuration(false), STOCK_CHECK_TICKS)) {
                break;
            }
        }
    }

    private void refill(StorageAccess storage, StockPattern plan, List<Integer> slots, NafFurnaceInventory.Capacity capacity,
            NafSmeltingWork work) {
        ItemStack output = plan.output();
        var inputs = plan.allowPartial() ? List.of(new CountedInput(plan.inputs().getFirst().input(), 1)) : plan.inputs();
        var smelts = prepare(inputs, work, false);
        int shortest = smelts.stream().mapToInt(PreparedSmelt::ticks).min().orElse(Integer.MAX_VALUE);
        int room = capacity.queueCapacity(Math.max(1, shortest), STOCK_CHECK_TICKS) - work.activeCapacity();
        if (room <= 0) {
            return;
        }
        long desiredPerIteration = 0;
        int inputsPerIteration = 0;
        for (PreparedSmelt smelt : smelts) {
            if (work.hasHeldOutput(smelt.result())) {
                return;
            }
            inputsPerIteration += smelt.count();
            if (ItemStack.isSameItemSameComponents(output, smelt.result())) {
                desiredPerIteration += (long) smelt.count() * smelt.result().getCount();
            }
        }
        if (desiredPerIteration == 0) {
            return;
        }
        int minimum = 0;
        int target = 0;
        boolean refilling = false;
        for (int slot : slots) {
            var rule = patterns.rule(slot);
            minimum = Math.max(minimum, rule.minimum());
            target = Math.max(target, rule.target());
            refilling |= rule.refilling();
        }
        long stored = storage.count(output);
        long projected = Math.min(stored, target) + Math.min(work.projectedOutput(output), target);
        refilling = (refilling || stored < minimum) && projected < target;
        for (int slot : slots) {
            var rule = patterns.rule(slot);
            if (patterns.setRule(slot, new NafPatternInventory.StockRule(rule.minimum(), rule.target(), refilling))) {
                setChanged();
            }
        }
        if (!refilling) {
            return;
        }
        int iterations = (int) Math.min(Math.max(1, room / inputsPerIteration),
                Math.ceilDiv(target - projected, desiredPerIteration));
        for (PreparedSmelt smelt : smelts) {
            long inStorage = storage.extract(smelt.input(), (long) iterations * smelt.count(), true);
            iterations = (int) Math.min(iterations, inStorage / smelt.count());
        }
        if (iterations == 0) {
            return;
        }
        var extracted = new LinkedHashMap<ItemStack, Long>();
        for (PreparedSmelt smelt : smelts) {
            var item = smelt.input();
            long wanted = (long) iterations * smelt.count();
            long received = storage.extract(item, wanted, false);
            extracted.put(item, received);
            if (received != wanted) {
                extracted.forEach((key, count) -> returnUncommitted(storage, key, count));
                return;
            }
        }
        enqueue(work, smelts, iterations, true, null);
    }

    private void returnUncommitted(StorageAccess storage, ItemStack item, long amount) {
        long remaining = amount == 0 ? 0 : amount - storage.insert(item, amount);
        while (remaining > 0) {
            int count = (int) Math.min(remaining, item.getMaxStackSize());
            dropItem(item.copyWithCount(count));
            remaining -= count;
        }
    }

    interface StorageAccess {
        long count(ItemStack item);

        long insert(ItemStack item, long amount);

        long extract(ItemStack item, long amount, boolean simulate);
    }

    record StockPattern(Object identity, ItemStack output, List<CountedInput> inputs, boolean allowPartial) {
    }

    void tick() {
        if (ae2 != null || Naf.supportsAe2()) {
            ae2().initialize();
        }
        if (rs2 != null || Naf.supportsRs2()) {
            rs2().initialize();
        }
        updateNetwork();
        if (recipeRevision != Naf.recipeRevision()) {
            recipeRevision = Naf.recipeRevision();
            refreshPatterns();
        }
        demandedPower = 0;
        suppliedPower = 0;
        if (!isOnline() || switchBlocker() != NafNetwork.NONE) {
            return;
        }
        var capacity = furnaces.capacity();
        if (network == NafNetwork.RS2) {
            var storage = rs2.storageAccess();
            if (returnRsWork) {
                if (rsWork.isEmpty()) {
                    rs2.tickTasks();
                    if (!rs2.hasTasks()) {
                        returnRsWork = false;
                        setChanged();
                    }
                } else {
                    returnHeld(storage, rsWork);
                }
            } else {
                rs2.tickTasks();
                tickNetwork(rsWork, storage, capacity, rs2::draw, true, work.isEmpty());
            }
            return;
        }
        var storage = ae2.storageAccess();
        if (returnAeWork) {
            returnHeld(storage, work);
            if (work.isEmpty()) {
                returnAeWork = false;
                setChanged();
            }
        } else {
            tickNetwork(work, storage, capacity, ae2::draw, false, !holdsRsWork());
        }
    }

    private void updateNetwork() {
        boolean ae = ae2 != null && (ae2.online() || ae2.hasNeighbor());
        boolean refined = rs2 != null && (rs2.powered() || rs2.hasNeighbor());
        NafNetwork previous = network;
        network = ae ? (refined ? NafNetwork.CONFLICT : NafNetwork.AE2) : (refined ? NafNetwork.RS2 : NafNetwork.NONE);
        if (rs2 != null && cancelRsTasks && network == NafNetwork.RS2) {
            rs2.cancelTasks();
            cancelRsTasks = false;
            returnRsWork = true;
            setChanged();
        }
        NafNetwork eligible = advertises(network) && (network != NafNetwork.AE2 || aeOnline())
                ? network : NafNetwork.NONE;
        if (eligible != advertisedNetwork || network != previous) {
            advertisedNetwork = eligible;
            refreshPatterns();
        }
        if (rs2 != null) {
            rs2.updateActiveness(network == NafNetwork.RS2 && switchBlocker() == NafNetwork.NONE);
        }
    }

    private void returnHeld(StorageAccess storage, NafSmeltingWork target) {
        if (target.returnHeld((item, amount) -> (int) storage.insert(item, amount))) {
            setChanged();
        }
    }

    private void tickNetwork(NafSmeltingWork work, StorageAccess storage, NafFurnaceInventory.Capacity capacity,
            java.util.function.DoubleUnaryOperator draw, boolean refined, boolean allowStock) {
        if (isPaused()) {
            return;
        }
        if (allowStock) {
            maintainStock(storage, capacity, work, refined);
        }
        if (work.isEmpty()) {
            return;
        }
        double fePerWork = capacity.energyPerWork();
        if (work.tick(capacity.workPerItem(), capacity.workPerTick(), scheduler, demand -> {
            demandedPower = demand * fePerWork;
            suppliedPower = draw.applyAsDouble(demandedPower);
            return suppliedPower / fePerWork;
        }, (item, amount) -> (int) storage.insert(item, amount))) {
            setChanged();
        }
    }

    void dropContents() {
        for (int slot = 0; slot < furnaces.getSlots(); slot++) {
            dropItem(furnaces.getStackInSlot(slot));
        }
        for (int slot = 0; slot < patterns.getSlots(); slot++) {
            dropItem(patterns.getStackInSlot(slot));
        }
        if (rs2 != null) {
            rs2.cancelDispatchedTasks(rsWork.rs2Tasks(), true);
            rs2.recoverOnBreak();
        } else if (!savedRs2Tasks.isEmpty()) {
            CompoundTag recovery = new CompoundTag();
            recovery.put("tasks", savedRs2Tasks.copy());
            dropRecovery(recovery);
        }
        work.dropContents(this::dropItem);
        rsWork.dropContents(this::dropItem);
    }

    void dropItem(ItemStack stack) {
        Containers.dropItemStack(level, worldPosition.getX(), worldPosition.getY(), worldPosition.getZ(), stack);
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
        if (rs2 != null) {
            rs2.disconnect();
        }
        if (ae2 != null) {
            ae2.disconnect();
        }
        advertisedNetwork = NafNetwork.NONE;
        network = NafNetwork.NONE;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (ae2 != null) {
            ae2.save(tag);
        } else if (savedNode.contains("ae2")) {
            tag.put("ae2", savedNode.getCompound("ae2").copy());
        }
        tag.put("furnace_inventory", furnaces.serializeNBT(registries));
        tag.put("pattern_inventory", patterns.serializeNBT(registries));
        tag.put("stock_rules", patterns.saveRules());
        tag.putInt("scheduler", scheduler.ordinal());
        tag.putInt("redstone", redstone.ordinal());
        work.save(tag, registries);
        CompoundTag savedRsWork = new CompoundTag();
        rsWork.save(savedRsWork, registries);
        tag.put("rs_work", savedRsWork);
        tag.put("rs2_tasks", rs2 == null ? savedRs2Tasks.copy() : rs2.saveTasks());
        tag.putBoolean("return_ae_work", returnAeWork);
        tag.putBoolean("return_rs_work", returnRsWork);
        tag.putBoolean("cancel_rs_tasks", cancelRsTasks);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        savedNode = new CompoundTag();
        if (tag.contains("ae2")) {
            savedNode.put("ae2", tag.getCompound("ae2").copy());
        }
        if (tag.contains("furnace_inventory", Tag.TAG_COMPOUND)) {
            furnaces.deserializeNBT(registries, tag.getCompound("furnace_inventory"));
        } else if (tag.contains("furnaces", Tag.TAG_LIST)) {
            ListTag saved = tag.getList("furnaces", Tag.TAG_COMPOUND);
            for (int slot = 0; slot < Math.min(saved.size(), furnaces.getSlots()); slot++) {
                furnaces.setStackInSlot(slot, ItemStack.parseOptional(registries, saved.getCompound(slot)));
            }
        } else {
            furnaces.setStackInSlot(0, ItemStack.parseOptional(registries, tag.getCompound("furnace")));
        }
        if (tag.contains("pattern_inventory", Tag.TAG_COMPOUND)) {
            patterns.deserializeNBT(registries, tag.getCompound("pattern_inventory"));
        } else {
            patterns.setStackInSlot(0, ItemStack.parseOptional(registries, tag.getCompound("pattern")));
        }
        patterns.loadRules(tag.getList("stock_rules", Tag.TAG_COMPOUND));
        scheduler = NafSettings.Scheduler.load(tag.getInt("scheduler"));
        redstone = NafSettings.Redstone.load(tag.getInt("redstone"));
        work.load(tag, registries);
        rsWork.load(tag.getCompound("rs_work"), registries);
        savedRs2Tasks = tag.getList("rs2_tasks", Tag.TAG_COMPOUND).copy();
        returnAeWork = tag.getBoolean("return_ae_work");
        returnRsWork = tag.getBoolean("return_rs_work");
        cancelRsTasks = tag.getBoolean("cancel_rs_tasks") || returnRsWork;
    }
}
