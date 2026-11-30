package io.github.wraithhawit.naf;

import java.util.Map;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.ItemStackHandler;

final class NafFurnaceInventory extends ItemStackHandler {
    static final int SLOT_COUNT = 9;

    private static final Map<String, Tier> TIERS = Map.ofEntries(
            Map.entry("minecraft:furnace", new Tier(1, 200, 25)),
            iron("copper", 2, 180, 1),
            iron("iron", 2, 160, 1),
            iron("silver", 4, 140, 1),
            iron("gold", 4, 120, 1),
            iron("diamond", 6, 80, 1),
            iron("emerald", 6, 40, 1),
            iron("crystal", 6, 40, 1),
            iron("obsidian", 6, 20, 1),
            iron("netherite", 6, 5, 1),
            iron("allthemodium", 6, 5, 16),
            iron("vibranium", 6, 3, 32),
            iron("unobtainium", 6, 1, 64),
            iron("million", 6, 20, 64),
            mystical("inferium", 166.6, 40),
            mystical("prudentium", 125, 80),
            mystical("tertium", 80, 120),
            mystical("imperium", 25, 320),
            mystical("supremium", 5, 960),
            mystical("awakened_supremium", 1, 1920));

    private final Runnable onChange;

    NafFurnaceInventory(Runnable onChange) {
        super(SLOT_COUNT);
        this.onChange = onChange;
    }

    static boolean accepts(ItemStack stack) {
        return tier(stack) != null;
    }

    @Override
    public boolean isItemValid(int slot, ItemStack stack) {
        return accepts(stack);
    }

    @Override
    protected void onContentsChanged(int slot) {
        onChange.run();
    }

    boolean insertOne(ItemStack stack) {
        ItemStack item = stack.copyWithCount(1);
        for (int slot = 0; slot < getSlots(); slot++) {
            if (ItemStack.isSameItemSameComponents(getStackInSlot(slot), item)
                    && insertItem(slot, item, false).isEmpty()) {
                return true;
            }
        }
        for (int slot = 0; slot < getSlots(); slot++) {
            if (getStackInSlot(slot).isEmpty() && insertItem(slot, item, false).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    ItemStack extractOne() {
        for (int slot = getSlots() - 1; slot >= 0; slot--) {
            if (!getStackInSlot(slot).isEmpty()) {
                return extractItem(slot, 1, false);
            }
        }
        return ItemStack.EMPTY;
    }

    Capacity capacity() {
        int furnaces = 0;
        int parallelItems = 0;
        double workPerTick = 0;
        double energyPerTick = 0;
        for (int slot = 0; slot < getSlots(); slot++) {
            ItemStack stack = getStackInSlot(slot);
            Tier tier = tier(stack);
            if (tier != null) {
                int count = stack.getCount();
                int items = count * tier.parallelItems;
                furnaces += count;
                parallelItems += items;
                workPerTick += items * 200.0 / tier.recipeTicks;
                energyPerTick += count * tier.energyPerTick;
            }
        }
        return new Capacity(furnaces, parallelItems, workPerTick, energyPerTick);
    }

    private static Tier tier(ItemStack stack) {
        return stack.isEmpty() ? null : TIERS.get(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
    }

    private static Map.Entry<String, Tier> iron(String name, int slots, int ticks, int batch) {
        return Map.entry("ironfurnaces:" + name + "_furnace", new Tier(slots * batch, ticks, slots * (4000 / ticks)));
    }

    private static Map.Entry<String, Tier> mystical(String name, double ticks, int energy) {
        return Map.entry("mysticalagriculture:" + name + "_upgrade", new Tier(1, ticks, energy));
    }

    record Capacity(int furnaces, int parallelItems, double workPerTick, double energyPerTick) {
        double workPerItem() {
            return parallelItems == 0 ? 0 : workPerTick / parallelItems;
        }

        double energyPerWork() {
            return workPerTick == 0 ? 0 : energyPerTick / workPerTick;
        }

        int queueCapacity(int recipeTicks, int ticksBuffered) {
            if (workPerItem() <= recipeTicks) {
                return parallelItems;
            }
            return (int) Math.min(NafBlockEntity.MAX_ITERATION_INPUTS,
                    Math.ceil(workPerTick * ticksBuffered / recipeTicks));
        }
    }

    private record Tier(int parallelItems, double recipeTicks, int energyPerTick) {
    }
}
