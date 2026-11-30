package io.github.wraithhawit.naf;

import java.util.HashMap;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.function.Predicate;

import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.IItemHandlerModifiable;
import net.neoforged.neoforge.items.ItemStackHandler;

final class NafPatternInventory extends ItemStackHandler {
    static final int PAGE_SIZE = 27;
    static final int MAX_STOCK = 32_000;
    private static final StockRule DISABLED = new StockRule(0, 0, false);

    private final Map<Integer, StockRule> rules = new HashMap<>();
    private final Window automation = new Window(() -> 0);
    private final Predicate<ItemStack> accepts;
    private final Runnable onChange;
    private int revision;

    NafPatternInventory(Predicate<ItemStack> accepts, Runnable onChange) {
        super(PAGE_SIZE);
        this.accepts = accepts;
        this.onChange = onChange;
    }

    @Override
    public int getSlotLimit(int slot) {
        return 1;
    }

    @Override
    public boolean isItemValid(int slot, ItemStack stack) {
        return accepts.test(stack);
    }

    @Override
    protected void onContentsChanged(int slot) {
        revision++;
        rules.remove(slot);
        if (!getStackInSlot(slot).isEmpty() && slot >= getSlots() - PAGE_SIZE) {
            var expanded = NonNullList.withSize(getSlots() + PAGE_SIZE, ItemStack.EMPTY);
            for (int index = 0; index < getSlots(); index++) {
                expanded.set(index, stacks.get(index));
            }
            stacks = expanded;
        }
        onChange.run();
    }

    int revision() {
        return revision;
    }

    int firstFreeSlot() {
        for (int slot = 0; slot < getSlots(); slot++) {
            if (getStackInSlot(slot).isEmpty()) {
                return slot;
            }
        }
        return -1;
    }

    ItemStack extractLast() {
        for (int slot = getSlots() - 1; slot >= 0; slot--) {
            if (!getStackInSlot(slot).isEmpty()) {
                return extractItem(slot, 1, false);
            }
        }
        return ItemStack.EMPTY;
    }

    int installedCount() {
        int count = 0;
        for (int slot = 0; slot < getSlots(); slot++) {
            if (!getStackInSlot(slot).isEmpty()) {
                count++;
            }
        }
        return count;
    }

    StockRule rule(int slot) {
        return rules.getOrDefault(slot, DISABLED);
    }

    boolean setRule(int slot, StockRule rule) {
        if (rule(slot).equals(rule)) {
            return false;
        }
        if (rule.equals(DISABLED)) {
            rules.remove(slot);
        } else {
            rules.put(slot, rule);
        }
        return true;
    }

    ListTag saveRules() {
        ListTag saved = new ListTag();
        for (var ruleEntry : rules.entrySet()) {
            int slot = ruleEntry.getKey();
            StockRule rule = ruleEntry.getValue();
            if (rule.target() > 0) {
                CompoundTag entry = new CompoundTag();
                entry.putInt("slot", slot);
                entry.putInt("minimum", rule.minimum());
                entry.putInt("target", rule.target());
                entry.putBoolean("refilling", rule.refilling());
                saved.add(entry);
            }
        }
        return saved;
    }

    void loadRules(ListTag saved) {
        rules.clear();
        for (Tag tag : saved) {
            CompoundTag entry = (CompoundTag) tag;
            int slot = entry.getInt("slot");
            int minimum = entry.getInt("minimum");
            int target = entry.getInt("target");
            if (slot >= 0 && slot < getSlots() && minimum >= 0 && target >= minimum && target <= MAX_STOCK
                    && !getStackInSlot(slot).isEmpty()) {
                setRule(slot, new StockRule(minimum, target, minimum > 0 && entry.getBoolean("refilling")));
            }
        }
    }

    Window window(IntSupplier page) {
        return new Window(page);
    }

    IItemHandler automation() {
        return automation;
    }

    final class Window implements IItemHandlerModifiable {
        private final IntSupplier page;

        private Window(IntSupplier page) {
            this.page = page;
        }

        private int index(int slot) {
            if (slot < 0 || slot >= PAGE_SIZE) {
                throw new IndexOutOfBoundsException(slot);
            }
            return page.getAsInt() * PAGE_SIZE + slot;
        }

        @Override
        public int getSlots() {
            return PAGE_SIZE;
        }

        @Override
        public ItemStack getStackInSlot(int slot) {
            return NafPatternInventory.this.getStackInSlot(index(slot));
        }

        @Override
        public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            return NafPatternInventory.this.insertItem(index(slot), stack, simulate);
        }

        @Override
        public ItemStack extractItem(int slot, int amount, boolean simulate) {
            return NafPatternInventory.this.extractItem(index(slot), amount, simulate);
        }

        @Override
        public int getSlotLimit(int slot) {
            return 1;
        }

        @Override
        public boolean isItemValid(int slot, ItemStack stack) {
            return NafPatternInventory.this.isItemValid(index(slot), stack);
        }

        @Override
        public void setStackInSlot(int slot, ItemStack stack) {
            NafPatternInventory.this.setStackInSlot(index(slot), stack);
        }
    }

    record StockRule(int minimum, int target, boolean refilling) {
    }
}
