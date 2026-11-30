package io.github.wraithhawit.naf;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

final class NafScreen extends AbstractContainerScreen<NafMenu> {
    private static final int TEXT = 0xffece6d7;
    private static final int MUTED = 0xffbeb8aa;
    private static final int DUPLICATE = 0xffff796f;

    private Button scheduler;
    private Button redstone;
    private Button previousPage;
    private Button nextPage;
    private final Button[] stockButtons = new Button[6];

    NafScreen(NafMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 194;
        imageHeight = 204;
        inventoryLabelX = 16;
        inventoryLabelY = 109;
    }

    @Override
    protected void init() {
        super.init();
        leftPos = Math.max(0, (width - imageWidth - 106) / 2);
        String[] tabs = {"furnaces", "patterns", "stock", "status"};
        int[] tabWidths = {54, 54, 31, 37};
        int tabX = 6;
        for (int index = 0; index < tabs.length; index++) {
            int tab = index;
            button(tabX, 6, tabWidths[index], label(tabs[index]), () -> {
                menu.selectTab(tab);
                send(tab);
                updateButtons();
            });
            tabX += tabWidths[index] + 2;
        }

        scheduler = button(imageWidth + 4, 32, 102, Component.empty(), () -> send(NafMenu.CYCLE_SCHEDULER));
        scheduler.setTooltip(Tooltip.create(label("scheduler_help")));
        redstone = button(imageWidth + 4, 54, 102, Component.empty(), () -> send(NafMenu.CYCLE_REDSTONE));
        redstone.setTooltip(Tooltip.create(label("redstone_help")));
        previousPage = button(16, 84, 18, Component.literal("<"), () -> send(NafMenu.PREVIOUS_PAGE));
        nextPage = button(160, 84, 18, Component.literal(">"), () -> send(NafMenu.NEXT_PAGE));
        stockButtons[0] = button(143, 32, 18, Component.literal("<"), () -> send(NafMenu.PREVIOUS_PATTERN));
        stockButtons[1] = button(163, 32, 18, Component.literal(">"), () -> send(NafMenu.NEXT_PATTERN));
        for (int index = 0; index < 4; index++) {
            int adjustment = index;
            stockButtons[index + 2] = button(143 + (index % 2) * 20, 54 + (index / 2) * 22, 18,
                    Component.literal(index % 2 == 0 ? "−" : "+"), () -> adjust(adjustment));
            stockButtons[index + 2].setTooltip(Tooltip.create(label("stock_step")));
        }
        updateButtons();
    }

    private Button button(int x, int y, int width, Component text, Runnable onPress) {
        return addRenderableWidget(Button.builder(text, button -> onPress.run())
                .bounds(leftPos + x, topPos + y, width, 18).build());
    }

    private void adjust(int button) {
        int target = button >= 2 ? 4 : 0;
        int size = hasShiftDown() ? 2 : 0;
        send(NafMenu.FIRST_STOCK_ADJUSTMENT + target + size + (button % 2));
    }

    private void send(int action) {
        if (minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, action);
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (menu.tab() == NafMenu.PATTERNS && vertical != 0
                && mouseX >= leftPos + 8 && mouseX < leftPos + imageWidth - 8
                && mouseY >= topPos + 28 && mouseY < topPos + 103) {
            send(vertical > 0 ? NafMenu.PREVIOUS_PAGE : NafMenu.NEXT_PAGE);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        updateButtons();
    }

    private void updateButtons() {
        scheduler.setMessage(NafSettings.Scheduler.load(menu.data(NafMenu.SCHEDULER)).label());
        redstone.setMessage(NafSettings.Redstone.load(menu.data(NafMenu.REDSTONE)).label());
        previousPage.visible = nextPage.visible = menu.tab() == NafMenu.PATTERNS;
        previousPage.active = menu.data(NafMenu.PAGE) > 0;
        nextPage.active = menu.data(NafMenu.PAGE) + 1 < menu.data(NafMenu.PAGE_COUNT);
        for (Button button : stockButtons) {
            button.visible = menu.tab() == NafMenu.STOCK;
            button.active = menu.data(NafMenu.STOCK_SLOT) >= 0;
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, 0xff302c27);
        graphics.renderOutline(leftPos, topPos, imageWidth, imageHeight, 0xff837862);
        graphics.fill(leftPos + 8, topPos + 28, leftPos + imageWidth - 8, topPos + 103, 0xff25221e);
        for (var slot : menu.slots) {
            if (slot.isActive()) {
                int x = leftPos + slot.x - 1;
                int y = topPos + slot.y - 1;
                graphics.fill(x, y, x + 18, y + 18, 0xff151411);
                graphics.renderOutline(x, y, 18, 18, 0xff6b6150);
            }
        }
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, TEXT, false);
        switch (menu.tab()) {
            case NafMenu.FURNACES -> graphics.drawCenteredString(font,
                    label("installed", menu.data(NafMenu.INSTALLED)), imageWidth / 2, 91, MUTED);
            case NafMenu.PATTERNS -> {
                graphics.drawCenteredString(font, label("pattern_page", menu.data(NafMenu.PAGE) + 1,
                        Math.max(1, menu.data(NafMenu.PAGE_COUNT))), imageWidth / 2, 89, MUTED);
                for (int index = 0; index < NafPatternInventory.PAGE_SIZE; index++) {
                    if (menu.isDuplicate(index)) {
                        graphics.drawString(font, "!", 27 + (index % 9) * 18, 33 + (index / 9) * 18, DUPLICATE);
                    }
                }
            }
            case NafMenu.STOCK -> renderStock(graphics);
            case NafMenu.STATUS -> renderStatus(graphics);
            default -> {
            }
        }
    }

    private void renderStock(GuiGraphics graphics) {
        int slot = menu.data(NafMenu.STOCK_SLOT);
        if (slot < 0) {
            line(graphics, label("no_patterns"), 42);
            return;
        }
        var pattern = menu.pattern(slot % NafPatternInventory.PAGE_SIZE);
        graphics.renderItem(pattern, 16, 33);
        graphics.drawString(font, label("stock_pattern", slot + 1), 36, 38, TEXT, false);
        line(graphics, label("minimum", menu.data(NafMenu.MINIMUM)), 59);
        line(graphics, label("refill_to", menu.data(NafMenu.TARGET)), 81);
        if (menu.data(NafMenu.REFILLING) != 0) {
            graphics.drawString(font, label("refilling"), 16, 93, MUTED, false);
        }
    }

    private void renderStatus(GuiGraphics graphics) {
        int progress = menu.data(NafMenu.PROGRESS);
        int blocker = menu.data(NafMenu.SWITCH_BLOCKER);
        String state = menu.data(NafMenu.PAUSED) != 0 ? "paused" : progress >= 0 ? "smelting"
                : menu.data(NafMenu.WORK_ITEMS) > 0 ? "waiting" : "idle";
        String network = switch (NafNetwork.values()[Math.clamp(menu.data(NafMenu.ONLINE), 0, NafNetwork.values().length - 1)]) {
            case AE2 -> blocker == 0 ? "network_ae2" : "family_ae2";
            case RS2 -> blocker == 0 ? "network_rs2" : "family_rs2";
            case CONFLICT -> "network_conflict";
            case NONE -> "network_offline";
        };
        line(graphics, label("network", label(network)), 34);
        line(graphics, label("work", label(state, progress), menu.data(NafMenu.WORK_ITEMS)), 47);
        int throughput = menu.data(NafMenu.THROUGHPUT);
        String rate = String.format(java.util.Locale.ROOT, "%.2f", throughput / 1000.0);
        line(graphics, label("throughput", rate), 59);
        line(graphics, label("power_demand", menu.data(NafMenu.POWER_DEMAND)), 71);
        line(graphics, label("power_draw", menu.data(NafMenu.POWER_DRAW), menu.data(NafMenu.MAX_POWER)), 83);
        if (blocker != 0) {
            var family = label(blocker == NafNetwork.AE2.ordinal() ? "family_ae2" : "family_rs2");
            graphics.drawString(font, label("switch_blocked", family), 16, 94, DUPLICATE, false);
        } else if (menu.data(NafMenu.POWER_DRAW) < menu.data(NafMenu.POWER_DEMAND)) {
            graphics.drawString(font, label("power_shortfall"), 16, 94, DUPLICATE, false);
        }
    }

    private void line(GuiGraphics graphics, Component text, int y) {
        graphics.drawString(font, text, 16, y, TEXT, false);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
        if (menu.tab() == NafMenu.STOCK && menu.data(NafMenu.STOCK_SLOT) >= 0
                && mouseX >= leftPos + 16 && mouseX < leftPos + 32 && mouseY >= topPos + 33 && mouseY < topPos + 49) {
            var pattern = menu.pattern(menu.data(NafMenu.STOCK_SLOT) % NafPatternInventory.PAGE_SIZE);
            if (!pattern.isEmpty()) {
                graphics.renderTooltip(font, pattern, mouseX, mouseY);
            }
        }
        if (menu.tab() == NafMenu.PATTERNS && hoveredSlot != null && hoveredSlot.index >= NafFurnaceInventory.SLOT_COUNT
                && hoveredSlot.index < NafFurnaceInventory.SLOT_COUNT + NafPatternInventory.PAGE_SIZE
                && menu.isDuplicate(hoveredSlot.index - NafFurnaceInventory.SLOT_COUNT)
                && mouseX >= leftPos + hoveredSlot.x + 11 && mouseY <= topPos + hoveredSlot.y + 8) {
            graphics.renderTooltip(font, label("duplicate"), mouseX, mouseY);
        }
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("gui.naf." + key, args);
    }
}
