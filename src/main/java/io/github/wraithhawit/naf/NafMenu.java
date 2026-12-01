package io.github.wraithhawit.naf;

import java.util.HashMap;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.SlotItemHandler;

final class NafMenu extends AbstractContainerMenu {
    static final int FURNACES = 0;
    static final int PATTERNS = 1;
    static final int STOCK = 2;
    static final int STATUS = 3;
    static final int CYCLE_SCHEDULER = 4;
    static final int CYCLE_REDSTONE = 5;
    static final int PREVIOUS_PATTERN = 6;
    static final int NEXT_PATTERN = 7;
    static final int FIRST_STOCK_ADJUSTMENT = 8;
    static final int LAST_STOCK_ADJUSTMENT = 15;
    static final int PREVIOUS_PAGE = 16;
    static final int NEXT_PAGE = 17;

    static final int SCHEDULER = 0;
    static final int REDSTONE = 1;
    static final int ONLINE = 2;
    static final int PAUSED = 3;
    static final int PROGRESS = 4;
    static final int WORK_ITEMS = 5;
    static final int INSTALLED = 6;
    static final int MAX_POWER = 7;
    static final int POWER_DEMAND = 8;
    static final int POWER_DRAW = 9;
    static final int STOCK_SLOT = 10;
    static final int MINIMUM = 11;
    static final int TARGET = 12;
    static final int REFILLING = 13;
    static final int PAGE = 14;
    static final int PAGE_COUNT = 15;
    private static final int WORK_ITEMS_HIGH = 16;
    private static final int MAX_POWER_HIGH = 17;
    private static final int POWER_DEMAND_HIGH = 18;
    private static final int POWER_DRAW_HIGH = 19;
    static final int THROUGHPUT = 20;
    private static final int THROUGHPUT_HIGH = 21;
    private static final int DUPLICATES = 22;
    private static final int DUPLICATES_HIGH = 23;
    static final int SWITCH_BLOCKER = 24;
    private static final int DATA_COUNT = 25;

    private static final int PATTERN_START = NafFurnaceInventory.SLOT_COUNT;
    private static final int PLAYER_START = PATTERN_START + NafPatternInventory.PAGE_SIZE;

    private final NafBlockEntity block;
    private final NafFurnaceInventory furnaces;
    private final IItemHandler patterns;
    private final ContainerData data;
    private int tab = FURNACES;
    private int stockSlot = -1;
    private int patternPage;
    private int duplicateMask;
    private int duplicatePage = -1;
    private int duplicateInventoryRevision;
    private int duplicateRecipeRevision;

    NafMenu(int id, Inventory inventory) {
        this(id, inventory, null);
    }

    NafMenu(int id, Inventory inventory, NafBlockEntity block) {
        super(Naf.MENU.get(), id);
        this.block = block;
        furnaces = block == null ? new NafFurnaceInventory(() -> {}) : block.furnaces();
        patterns = block == null
                ? new NafPatternInventory(NafBlockEntity::isPatternItem, () -> {}).window(() -> 0)
                : block.patterns().window(() -> patternPage);
        data = block == null ? new SimpleContainerData(DATA_COUNT) : serverData();
        for (int index = 0; index < NafFurnaceInventory.SLOT_COUNT; index++) {
            addSlot(new UpgradeSlot(furnaces, index, 70 + 18 * (index % 3), 33 + 18 * (index / 3), FURNACES));
        }
        for (int index = 0; index < NafPatternInventory.PAGE_SIZE; index++) {
            addSlot(new UpgradeSlot(patterns, index, 16 + 18 * (index % 9), 33 + 18 * (index / 9), PATTERNS));
        }
        for (int index = 0; index < 27; index++) {
            addSlot(new Slot(inventory, index + 9, 16 + 18 * (index % 9), 120 + 18 * (index / 9)));
        }
        for (int index = 0; index < 9; index++) {
            addSlot(new Slot(inventory, index, 16 + 18 * index, 178));
        }
        addDataSlots(data);
    }

    private ContainerData serverData() {
        return new ContainerData() {
            @Override
            public int get(int index) {
                int selected = selectedPattern();
                return switch (index) {
                    case SCHEDULER -> block.scheduler().ordinal();
                    case REDSTONE -> block.redstone().ordinal();
                    case ONLINE -> block.networkState().ordinal();
                    case PAUSED -> block.isPaused() ? 1 : 0;
                    case SWITCH_BLOCKER -> block.switchBlocker().ordinal();
                    case PROGRESS -> block.progress();
                    case WORK_ITEMS -> (short) block.workItems();
                    case WORK_ITEMS_HIGH -> block.workItems() >>> 16;
                    case INSTALLED -> block.furnaces().capacity().furnaces();
                    case MAX_POWER -> (short) maxPower();
                    case MAX_POWER_HIGH -> maxPower() >>> 16;
                    case POWER_DEMAND -> (short) demand();
                    case POWER_DEMAND_HIGH -> demand() >>> 16;
                    case POWER_DRAW -> (short) draw();
                    case POWER_DRAW_HIGH -> draw() >>> 16;
                    case THROUGHPUT -> (short) throughput();
                    case THROUGHPUT_HIGH -> throughput() >>> 16;
                    case DUPLICATES -> (short) duplicates();
                    case DUPLICATES_HIGH -> duplicates() >>> 16;
                    case STOCK_SLOT -> selected;
                    case PAGE -> patternPage;
                    case PAGE_COUNT -> pages();
                    case MINIMUM -> selected < 0 ? 0 : block.patterns().rule(selected).minimum();
                    case TARGET -> selected < 0 ? 0 : block.patterns().rule(selected).target();
                    case REFILLING -> selected >= 0 && block.patterns().rule(selected).refilling() ? 1 : 0;
                    default -> 0;
                };
            }

            @Override
            public void set(int index, int value) {
            }

            @Override
            public int getCount() {
                return DATA_COUNT;
            }
        };
    }

    private int maxPower() {
        return (int) Math.round(block.furnaces().capacity().energyPerTick());
    }

    private int demand() {
        return (int) Math.round(block.demandedPower());
    }

    private int draw() {
        return (int) Math.round(block.suppliedPower());
    }

    private int throughput() {
        // The engine budgets work in ticks of a standard 200-tick recipe.
        return (int) Math.round(block.furnaces().capacity().workPerTick() * 100);
    }

    private int pages() {
        return block.patterns().getSlots() / NafPatternInventory.PAGE_SIZE;
    }

    int data(int index) {
        int high = switch (index) {
            case WORK_ITEMS -> WORK_ITEMS_HIGH;
            case MAX_POWER -> MAX_POWER_HIGH;
            case POWER_DEMAND -> POWER_DEMAND_HIGH;
            case POWER_DRAW -> POWER_DRAW_HIGH;
            case THROUGHPUT -> THROUGHPUT_HIGH;
            case DUPLICATES -> DUPLICATES_HIGH;
            default -> -1;
        };
        return high < 0 ? data.get(index) : (data.get(high) << 16) | (data.get(index) & 0xffff);
    }

    int tab() {
        return tab;
    }

    void selectTab(int tab) {
        this.tab = tab;
    }

    ItemStack pattern(int index) {
        return patterns.getStackInSlot(index);
    }

    boolean isDuplicate(int index) {
        return (data(DUPLICATES) & (1 << index)) != 0;
    }

    private int duplicates() {
        var fullInventory = block.patterns();
        if (duplicatePage == patternPage && duplicateInventoryRevision == fullInventory.revision()
                && duplicateRecipeRevision == Naf.recipeRevision()) {
            return duplicateMask;
        }
        var counts = new HashMap<Object, Integer>();
        var pageIdentities = new Object[NafPatternInventory.PAGE_SIZE];
        int pageStart = patternPage * NafPatternInventory.PAGE_SIZE;
        for (int slot = 0; slot < fullInventory.getSlots(); slot++) {
            Object identity = block.patternIdentity(fullInventory.getStackInSlot(slot));
            if (identity != null) {
                counts.merge(identity, 1, Integer::sum);
            }
            if (slot >= pageStart && slot < pageStart + pageIdentities.length) {
                pageIdentities[slot - pageStart] = identity;
            }
        }
        duplicateMask = 0;
        for (int index = 0; index < pageIdentities.length; index++) {
            if (counts.getOrDefault(pageIdentities[index], 0) > 1) {
                duplicateMask |= 1 << index;
            }
        }
        duplicatePage = patternPage;
        duplicateInventoryRevision = fullInventory.revision();
        duplicateRecipeRevision = Naf.recipeRevision();
        return duplicateMask;
    }

    private int selectedPattern() {
        if (stockSlot >= 0 && !block.patterns().getStackInSlot(stockSlot).isEmpty()) {
            return stockSlot;
        }
        stockSlot = -1;
        moveStockSelection(1);
        if (stockSlot >= 0 && tab == STOCK) {
            patternPage = stockSlot / NafPatternInventory.PAGE_SIZE;
        }
        return stockSlot;
    }

    private void moveStockSelection(int direction) {
        int slots = block.patterns().getSlots();
        for (int offset = 1; offset <= slots; offset++) {
            int index = Math.floorMod(stockSlot + direction * offset, slots);
            if (!block.patterns().getStackInSlot(index).isEmpty()) {
                stockSlot = index;
                return;
            }
        }
    }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (block == null || !stillValid(player)) {
            return false;
        }
        if (id >= FURNACES && id <= STATUS) {
            selectTab(id);
            if (tab == STOCK && selectedPattern() >= 0) {
                patternPage = stockSlot / NafPatternInventory.PAGE_SIZE;
            }
            return true;
        }
        switch (id) {
            case CYCLE_SCHEDULER -> block.cycleScheduler();
            case CYCLE_REDSTONE -> block.cycleRedstone();
            case PREVIOUS_PATTERN, NEXT_PATTERN -> {
                if (tab != STOCK) {
                    return false;
                }
                moveStockSelection(id == PREVIOUS_PATTERN ? -1 : 1);
                if (stockSlot >= 0) {
                    patternPage = stockSlot / NafPatternInventory.PAGE_SIZE;
                }
            }
            case PREVIOUS_PAGE, NEXT_PAGE -> {
                if (tab != PATTERNS) {
                    return false;
                }
                patternPage = Math.clamp(patternPage + (id == PREVIOUS_PAGE ? -1 : 1), 0, pages() - 1);
            }
            default -> {
                if (tab != STOCK || id < FIRST_STOCK_ADJUSTMENT || id > LAST_STOCK_ADJUSTMENT) {
                    return false;
                }
                int slot = selectedPattern();
                if (slot < 0) {
                    return false;
                }
                int command = id - FIRST_STOCK_ADJUSTMENT;
                int amount = (command & 2) == 0 ? 1 : 64;
                block.adjustStock(slot, (command & 4) != 0, (command & 1) == 0 ? -amount : amount);
            }
        }
        return true;
    }

    @Override
    public boolean stillValid(Player player) {
        return block == null || (block.getLevel().getBlockEntity(block.getBlockPos()) == block
                && player.distanceToSqr(block.getBlockPos().getCenter()) <= 64);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        Slot source = slots.get(index);
        if (!source.isActive() || !source.hasItem() || !source.mayPickup(player)) {
            return ItemStack.EMPTY;
        }
        ItemStack original = source.getItem().copy();
        ItemStack remaining = original.copy();
        if (index < PLAYER_START) {
            if (!moveItemStackTo(remaining, PLAYER_START, slots.size(), true)) {
                return ItemStack.EMPTY;
            }
        } else if (tab == FURNACES) {
            remaining = furnaces.insertStack(remaining);
        } else if (tab == PATTERNS) {
            var destination = patterns;
            for (int pass = 0; pass < 2 && !remaining.isEmpty(); pass++) {
                for (int slot = 0; slot < destination.getSlots() && !remaining.isEmpty(); slot++) {
                    if (destination.getStackInSlot(slot).isEmpty() == (pass == 1)) {
                        remaining = destination.insertItem(slot, remaining, false);
                    }
                }
            }
        }
        if (remaining.getCount() == original.getCount()) {
            return ItemStack.EMPTY;
        }
        source.setByPlayer(remaining);
        return original;
    }

    private final class UpgradeSlot extends SlotItemHandler {
        private final int ownerTab;

        UpgradeSlot(IItemHandler handler, int index, int x, int y, int ownerTab) {
            super(handler, index, x, y);
            this.ownerTab = ownerTab;
        }

        @Override
        public boolean isActive() {
            return tab == ownerTab;
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            return isActive() && super.mayPlace(stack);
        }

        @Override
        public boolean mayPickup(Player player) {
            return isActive() && super.mayPickup(player);
        }
    }
}
