package io.github.wraithhawit.naf;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.DoubleUnaryOperator;
import java.util.stream.Collectors;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;

final class NafSmeltingWork {
    private static final String BATCHES_TAG = "work_batches";
    private static final double PROGRESS_EPSILON = 1e-8;

    private final List<Batch> batches = new ArrayList<>();

    boolean isEmpty() {
        return batches.isEmpty();
    }

    int occupiedCapacity() {
        return batches.stream().mapToInt(Batch::occupiedCapacity).sum();
    }

    long heldOutput() {
        return batches.stream().mapToLong(batch -> batch.pendingOutput).sum();
    }

    OptionalInt smeltingProgress() {
        return batches.stream().filter(Batch::isSmelting)
                .mapToInt(batch -> (int) (100 * batch.progress / batch.duration))
                .findFirst();
    }

    void enqueue(ItemStack input, ItemStack result, int duration, int count, boolean stock) {
        enqueue(input, result, duration, count, stock, null);
    }

    void enqueue(ItemStack input, ItemStack result, int duration, int count, boolean stock, UUID rs2Task) {
        for (Batch batch : batches) {
            if (batch.stock == stock && Objects.equals(batch.rs2Task, rs2Task)
                    && batch.canMerge(input, result, duration)) {
                batch.inputsRemaining += count;
                return;
            }
        }
        batches.add(new Batch(input, result, duration, 0, count, 0, stock, rs2Task));
    }

    Set<UUID> rs2Tasks() {
        return batches.stream().map(batch -> batch.rs2Task).filter(Objects::nonNull).collect(Collectors.toSet());
    }

    boolean tick(double perItemLimit, double workLimit, NafSettings.Scheduler scheduler,
            DoubleUnaryOperator supplyWork, OutputSink output) {
        List<Batch> autocrafting = batches.stream().filter(batch -> !batch.stock && batch.canSmelt()).toList();
        List<Batch> stocking = batches.stream().filter(batch -> batch.stock && batch.canSmelt()).toList();
        double autocraftingDemand = demand(autocrafting, perItemLimit);
        double stockDemand = demand(stocking, perItemLimit);
        double requested = Math.min(autocraftingDemand + stockDemand, workLimit);
        double available = requested > 0 ? supplyWork.applyAsDouble(requested) : 0;
        double autocraftingWork = Math.min(available, autocraftingDemand);
        advance(autocrafting, perItemLimit, autocraftingWork, scheduler);
        advance(stocking, perItemLimit, available - autocraftingWork, scheduler);
        boolean changed = available > 0;

        var iterator = batches.iterator();
        while (iterator.hasNext()) {
            Batch batch = iterator.next();
            if (batch.pendingOutput > 0) {
                int inserted = output.insert(batch.result, batch.pendingOutput);
                batch.pendingOutput -= inserted;
                changed |= inserted > 0;
                if (batch.pendingOutput == 0 && !batch.isSmelting()) {
                    iterator.remove();
                }
            }
        }
        return changed;
    }

    int autocraftCapacity() {
        return batches.stream().filter(batch -> !batch.stock).mapToInt(Batch::occupiedCapacity).sum();
    }

    int activeCapacity() {
        return batches.stream().mapToInt(batch -> batch.inputsRemaining).sum();
    }

    int activeAutocraftCapacity() {
        return batches.stream().filter(batch -> !batch.stock).mapToInt(batch -> batch.inputsRemaining).sum();
    }

    int shortestDuration(boolean autocraftOnly) {
        return batches.stream().filter(batch -> batch.canSmelt() && (!autocraftOnly || !batch.stock))
                .mapToInt(batch -> batch.duration).min().orElse(Integer.MAX_VALUE);
    }

    boolean hasHeldOutput(ItemStack item) {
        return batches.stream().anyMatch(batch -> batch.pendingOutput > 0
                && ItemStack.isSameItemSameComponents(item, batch.result));
    }

    long projectedOutput(ItemStack item) {
        return batches.stream().filter(batch -> ItemStack.isSameItemSameComponents(item, batch.result))
                .mapToLong(batch -> (long) batch.inputsRemaining * batch.result.getCount() + batch.pendingOutput)
                .sum();
    }

    private static double demand(List<Batch> batches, double perItemLimit) {
        return batches.stream().mapToDouble(batch -> batch.workDemand(perItemLimit)).sum();
    }

    private static void advance(List<Batch> batches, double perItemLimit, double work,
            NafSettings.Scheduler scheduler) {
        if (work <= 0) {
            return;
        }
        if (scheduler == NafSettings.Scheduler.FAIR_SHARING) {
            batches = batches.stream().sorted(Comparator.comparingDouble(batch -> batch.workDemand(perItemLimit))).toList();
        } else if (scheduler == NafSettings.Scheduler.SHORTEST_FIRST) {
            batches = batches.stream().sorted(Comparator.comparingDouble(Batch::remainingWork)).toList();
        }
        for (int index = 0; index < batches.size() && work > 0; index++) {
            Batch batch = batches.get(index);
            double share = scheduler == NafSettings.Scheduler.FAIR_SHARING ? work / (batches.size() - index) : work;
            double assigned = Math.min(batch.workDemand(perItemLimit), share);
            batch.advance(assigned, perItemLimit);
            work -= assigned;
        }
    }

    boolean returnHeld(OutputSink output) {
        boolean changed = false;
        var iterator = batches.iterator();
        while (iterator.hasNext()) {
            var batch = iterator.next();
            if (batch.isSmelting()) {
                int returned = output.insert(batch.input, batch.inputsRemaining);
                batch.inputsRemaining -= returned;
                changed |= returned > 0;
            }
            if (batch.pendingOutput > 0) {
                int returned = output.insert(batch.result, batch.pendingOutput);
                batch.pendingOutput -= returned;
                changed |= returned > 0;
            }
            if (batch.inputsRemaining == 0 && batch.pendingOutput == 0) {
                iterator.remove();
            }
        }
        return changed;
    }

    void dropContents(Consumer<ItemStack> drop) {
        for (Batch batch : batches) {
            dropStacks(drop, batch.input, batch.inputsRemaining);
            dropStacks(drop, batch.result, batch.pendingOutput);
        }
        batches.clear();
    }

    private static void dropStacks(Consumer<ItemStack> drop, ItemStack item, int remaining) {
        while (remaining > 0) {
            int count = Math.min(remaining, item.getMaxStackSize());
            drop.accept(item.copyWithCount(count));
            remaining -= count;
        }
    }

    void save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag savedBatches = new ListTag();
        for (Batch batch : batches) {
            CompoundTag saved = new CompoundTag();
            saved.put("input", (batch.isSmelting() ? batch.input : ItemStack.EMPTY).saveOptional(registries));
            saved.put("result", batch.result.saveOptional(registries));
            saved.putInt("duration", batch.duration);
            saved.putDouble("progress", batch.progress);
            saved.putInt("inputs_remaining", batch.inputsRemaining);
            saved.putInt("pending_output", batch.pendingOutput);
            saved.putBoolean("stock", batch.stock);
            if (batch.rs2Task != null) {
                saved.putUUID("rs2_task", batch.rs2Task);
            }
            savedBatches.add(saved);
        }
        tag.put(BATCHES_TAG, savedBatches);
    }

    void load(CompoundTag tag, HolderLookup.Provider registries) {
        batches.clear();
        if (tag.contains(BATCHES_TAG, Tag.TAG_LIST)) {
            for (Tag saved : tag.getList(BATCHES_TAG, Tag.TAG_COMPOUND)) {
                loadBatch((CompoundTag) saved, registries);
            }
        } else {
            // Alpha 2 stored its one smelt directly on the block entity.
            loadBatch(tag, registries);
        }
    }

    private void loadBatch(CompoundTag tag, HolderLookup.Provider registries) {
        ItemStack input = ItemStack.parseOptional(registries, tag.getCompound("input"));
        ItemStack result = ItemStack.parseOptional(registries, tag.getCompound("result"));
        int inputsRemaining = tag.contains("inputs_remaining") ? tag.getInt("inputs_remaining") : input.getCount();
        int pendingOutput = tag.contains("pending_output")
                ? tag.getInt("pending_output") : input.isEmpty() ? result.getCount() : 0;
        if (!result.isEmpty() && ((!input.isEmpty() && inputsRemaining > 0) || pendingOutput > 0)) {
            batches.add(new Batch(input, result, tag.getInt("duration"), tag.getDouble("progress"),
                    inputsRemaining, pendingOutput, tag.getBoolean("stock"),
                    tag.hasUUID("rs2_task") ? tag.getUUID("rs2_task") : null));
        }
    }

    @FunctionalInterface
    interface OutputSink {
        int insert(ItemStack item, int amount);
    }

    private static final class Batch {
        private final ItemStack input;
        private final ItemStack result;
        private final int duration;
        private final boolean stock;
        private final UUID rs2Task;
        private double progress;
        private int inputsRemaining;
        private int pendingOutput;

        Batch(ItemStack input, ItemStack result, int duration, double progress, int inputsRemaining,
                int pendingOutput, boolean stock, UUID rs2Task) {
            this.input = input;
            this.result = result;
            this.duration = Math.max(1, duration);
            this.progress = progress;
            this.inputsRemaining = inputsRemaining;
            this.pendingOutput = pendingOutput;
            this.stock = stock;
            this.rs2Task = rs2Task;
        }

        boolean isSmelting() {
            return inputsRemaining > 0;
        }

        boolean canSmelt() {
            return isSmelting() && pendingOutput == 0;
        }

        int occupiedCapacity() {
            return inputsRemaining + Math.ceilDiv(pendingOutput, result.getCount());
        }

        boolean canMerge(ItemStack nextInput, ItemStack nextResult, int nextDuration) {
            return canSmelt() && progress == 0 && duration == nextDuration
                    && ItemStack.isSameItemSameComponents(input, nextInput)
                    && ItemStack.matches(result, nextResult);
        }

        double remainingWork() {
            return inputsRemaining * (duration - progress);
        }

        double workDemand(double perItemLimit) {
            return Math.min(inputsRemaining * perItemLimit, remainingWork());
        }

        void advance(double work, double perItemLimit) {
            if (work <= 0) {
                return;
            }
            if (perItemLimit > duration) {
                // Use the same recipe work units as the parallel path. Complete whole items
                // in bulk and retain the fractional work across ticks and furnace changes.
                double credited = progress * inputsRemaining + work;
                int complete = Math.min(inputsRemaining, (int) Math.floor((credited + PROGRESS_EPSILON) / duration));
                inputsRemaining -= complete;
                pendingOutput = complete * result.getCount();
                progress = inputsRemaining == 0 ? 0 : Math.max(0, credited - (double) complete * duration) / inputsRemaining;
                return;
            }
            progress += work / inputsRemaining;
            if (duration - progress <= PROGRESS_EPSILON) {
                pendingOutput = inputsRemaining * result.getCount();
                inputsRemaining = 0;
            }
        }
    }
}
