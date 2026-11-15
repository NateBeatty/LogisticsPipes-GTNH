package logisticspipes.gui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;

import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import cpw.mods.fml.common.registry.GameRegistry;
import logisticspipes.blocks.stats.LogisticsStatisticsTileEntity;
import logisticspipes.blocks.stats.TrackingTask;
import logisticspipes.gui.popup.GuiAddTracking;
import logisticspipes.gui.popup.GuiConfirmPopup;
import logisticspipes.gui.popup.GuiTagPicker;
import logisticspipes.modules.ModuleFluidSink;
import logisticspipes.network.PacketHandler;
import logisticspipes.network.packets.block.CancelCraftingJobPacket;
import logisticspipes.network.packets.block.ClearOverflowFluids;
import logisticspipes.network.packets.block.RemoveAmoundTask;
import logisticspipes.network.packets.block.RequestAmountTaskSubGui;
import logisticspipes.network.packets.block.RequestCraftingJobs;
import logisticspipes.network.packets.block.RequestLabeledCrafters;
import logisticspipes.network.packets.block.RequestOverflowFluids;
import logisticspipes.network.packets.block.RequestRunningCraftingTasks;
import logisticspipes.proxy.MainProxy;
import logisticspipes.renderer.LocateHighlighter;
import logisticspipes.request.LabeledCrafters;
import logisticspipes.request.OverflowFluids;
import logisticspipes.routing.order.CraftingJob;
import logisticspipes.routing.order.CraftingJobInfo;
import logisticspipes.routing.order.CraftingJobs;
import logisticspipes.routing.order.IOrderInfoProvider.ResourceType;
import logisticspipes.utils.Color;
import logisticspipes.utils.gui.GuiGraphics;
import logisticspipes.utils.gui.ItemDisplay;
import logisticspipes.utils.gui.LogisticsBaseGuiScreen;
import logisticspipes.utils.gui.SmallGuiButton;
import logisticspipes.utils.item.ItemIdentifier;
import logisticspipes.utils.item.ItemIdentifierStack;
import logisticspipes.utils.string.StringUtils;
import logisticspipes.utils.tuples.LPPosition;

public class GuiStatistics extends LogisticsBaseGuiScreen {

    private final String PREFIX = "gui.networkstatistics.";

    private final int TAB_COUNT = 5;
    private int current_Tab;

    private final List<GuiButton> TAB_BUTTON_1 = new ArrayList<>();
    private final List<GuiButton> TAB_BUTTON_1_2 = new ArrayList<>();
    private final List<GuiButton> TAB_BUTTON_2 = new ArrayList<>();

    /* Third tab: crafting jobs */

    private static final int JOBS_TAB = 2;
    private static final int JOB_ROWS = 8;
    private static final int JOB_ROW_HEIGHT = 20;
    private static final int WAIT_ROWS = 7;
    private static final int WAIT_ROW_HEIGHT = 18;
    /** Jobs that ended stay listed, greyed, until the table is closed; at most this many. */
    private static final int MAX_ENDED_ROWS = 10;
    /** How often the list is refreshed while the tab is open, in client ticks. */
    private static final int REFRESH_TICKS = 20;
    /** A job idle this long is drawn in red, to stand out as possibly stuck. */
    private static final long STALLED_TICKS = 20 * 60 * 2;

    private enum JobSort {

        OLDEST("Oldest first"),
        NEWEST("Newest first"),
        IDLE("Most idle");

        final String label;

        JobSort(String label) {
            this.label = label;
        }

        JobSort next() {
            return values()[(ordinal() + 1) % values().length];
        }
    }

    /** A job as last reported, plus how it ended once it did. */
    private static final class JobRow {

        CraftingJobInfo info;
        CraftingJob.End ended;
        long endedOrder;

        JobRow(CraftingJobInfo info) {
            this.info = info;
        }
    }

    /**
     * A line of the request list: one request, or several live ones for the same item from the same requester (a
     * supplier topping up) shown as one, which opens to list them.
     */
    private static final class ListEntry {

        final List<JobRow> rows = new ArrayList<>();

        boolean isGroup() {
            return rows.size() > 1;
        }

        JobRow first() {
            return rows.get(0);
        }
    }

    private final List<JobRow> jobRows = new ArrayList<>();
    private JobSort jobSort = JobSort.OLDEST;
    private int jobPage = 0;
    /** The group whose requests are listed (see {@link #groupKeyOf}), or null for the full list. */
    private List<Object> openGroup = null;
    private String openGroupTitle = "";
    /** The full list's page, to go back to when the group is closed. */
    private int pageBeforeGroup = 0;
    private GuiButton groupBackButton;
    private long endedCounter = 0;
    /** The job whose open orders are shown, or -1 for the list. */
    private int detailJobId = -1;
    private List<CraftingJob.WaitingOn> detail = new ArrayList<>();
    private int detailPage = 0;
    private int refreshIn = 0;

    private final List<GuiButton> TAB_BUTTON_3_LIST = new ArrayList<>();
    private final List<GuiButton> TAB_BUTTON_3_DETAIL = new ArrayList<>();
    private final List<GuiButton> TAB_BUTTON_3_PAGES = new ArrayList<>();
    private final GuiButton[] jobCancelButtons = new GuiButton[JOB_ROWS];
    private GuiButton sortButton;
    private GuiButton detailCancelButton;

    /* Fourth tab: chassis pipes with a Label Upgrade */

    private static final int CRAFTERS_TAB = 3;
    private static final int CRAFTER_ROWS = 7;
    private static final int CRAFTER_ROW_HEIGHT = 20;
    private static final int CRAFTERS_TOP = 56;
    /** How often the crafter list is refreshed while the tab is open, in client ticks. */
    private static final int CRAFTER_REFRESH_TICKS = 40;
    /** Crafted items named in a row's tooltip before "+N more". */
    private static final int TOOLTIP_OUTPUTS = 8;

    /** A chassis as last reported, with the text its search matches against. */
    private static final class CrafterRow {

        final LabeledCrafters.Entry entry;
        final String searchText;

        CrafterRow(LabeledCrafters.Entry entry) {
            this.entry = entry;
            StringBuilder text = new StringBuilder(entry.label.getName()).append('\n').append(entry.machineName);
            for (String tag : entry.label.getTags()) {
                text.append('\n').append(tag);
            }
            for (ItemIdentifierStack output : entry.outputs) {
                text.append('\n').append(output.getFriendlyName());
            }
            searchText = text.toString().toLowerCase(Locale.ROOT);
        }

        /** The label's name, else the machine's, else what it is. */
        String title() {
            if (!entry.label.getName().isEmpty()) {
                return entry.label.getName();
            }
            return entry.machineName.isEmpty() ? "Unnamed chassis" : entry.machineName;
        }
    }

    private List<CrafterRow> crafters = new ArrayList<>();
    /** {@link #crafters} after the search and the toggles, in display order. */
    private List<CrafterRow> visibleCrafters = new ArrayList<>();
    private int crafterPage = 0;
    private int crafterRefreshIn = 0;
    private boolean freeOnly = false;
    private boolean namedOnly = false;
    private GuiTextField crafterSearch;
    private GuiButton freeOnlyButton;
    private GuiButton namedOnlyButton;
    private final List<GuiButton> TAB_BUTTON_4 = new ArrayList<>();

    /** The crafter list's search and toggles as a table was left. */
    private static final class SavedCrafterSearch {

        final String search;
        final boolean freeOnly;
        final boolean namedOnly;
        final int page;

        SavedCrafterSearch(String search, boolean freeOnly, boolean namedOnly, int page) {
            this.search = search;
            this.freeOnly = freeOnly;
            this.namedOnly = namedOnly;
            this.page = page;
        }
    }

    /** Per table, by dimension and position; client-side only, so it lasts until the game is closed. */
    private static final Map<String, SavedCrafterSearch> SAVED_SEARCHES = new HashMap<>();

    /* Fifth tab: fluids that went into overflow Fluid Sinks */

    private static final int OVERFLOW_TAB = 4;
    private static final int OVERFLOW_ROWS = 8;
    private static final int OVERFLOW_ROW_HEIGHT = 18;
    private static final int OVERFLOW_TOP = 40;
    /** How often the overflow list is refreshed while the tab is open, in client ticks. */
    private static final int OVERFLOW_REFRESH_TICKS = 40;
    private static final ItemStack OVERFLOW_TAB_ICON = new ItemStack(Items.bucket);

    /** Sender rows under an opened fluid, below its header line. */
    private static final int SOURCE_ROWS = 7;
    private static final int SOURCE_TOP = OVERFLOW_TOP + OVERFLOW_ROW_HEIGHT + 4;

    private List<OverflowFluids.Entry> overflow = new ArrayList<>();
    private int overflowPage = 0;
    private int overflowRefreshIn = 0;
    /** The fluid whose senders are shown, or null for the list. */
    private ItemIdentifier overflowOpen = null;
    private int sourcePage = 0;
    private final GuiButton[] overflowRemoveButtons = new GuiButton[OVERFLOW_ROWS];
    private final GuiButton[] sourceRemoveButtons = new GuiButton[SOURCE_ROWS];
    private GuiButton overflowClearButton;
    private GuiButton overflowBackButton;
    private GuiButton overflowLocateSinkButton;
    private final List<GuiButton> TAB_BUTTON_5 = new ArrayList<>();

    private final LogisticsStatisticsTileEntity tile;

    private ItemDisplay itemDisplay_1;
    private ItemDisplay itemDisplay_2;

    private int move_left;

    public GuiStatistics(final LogisticsStatisticsTileEntity tile) {
        // ItemDisplay lays out 20px slots from x = 2 and only wraps once a slot starts past its width, so the item
        // areas
        // (xSize - 20 wide) need a width that is a multiple of 20 for the last column to fit inside the box.
        super(260, 220, 0, 0);
        this.tile = tile;
    }

    @Override
    public void initGui() {
        super.initGui();
        buttonList.clear();
        TAB_BUTTON_1.add(addButton(new GuiButton(0, guiLeft + 10, guiTop + 70, 20, 20, "<")));
        TAB_BUTTON_1.add(addButton(new GuiButton(1, guiLeft + xSize - 30, guiTop + 70, 20, 20, ">")));
        TAB_BUTTON_1.add(addButton(new GuiButton(2, guiLeft + xSize / 2 - 53, guiTop + 70, 40, 20, "Add")));
        TAB_BUTTON_1.add(addButton(new GuiButton(3, guiLeft + xSize / 2 - 7, guiTop + 70, 60, 20, "Remove")));
        TAB_BUTTON_1_2.add(addButton(new SmallGuiButton(4, guiLeft + xSize / 2 - 6, guiTop + 205, 10, 10, "<")));
        TAB_BUTTON_1_2.add(addButton(new SmallGuiButton(5, guiLeft + xSize / 2 + 6, guiTop + 205, 10, 10, ">")));
        TAB_BUTTON_2.add(
                addButton(
                        new GuiButton(
                                6,
                                guiLeft + 10,
                                guiTop + 40,
                                xSize - 20,
                                20,
                                StringUtils.translate(PREFIX + "gettasks"))));
        TAB_BUTTON_2.add(addButton(new SmallGuiButton(7, guiLeft + xSize - 90, guiTop + 65, 10, 10, "<")));
        TAB_BUTTON_2.add(addButton(new SmallGuiButton(8, guiLeft + xSize - 20, guiTop + 65, 10, 10, ">")));

        TAB_BUTTON_3_LIST.clear();
        TAB_BUTTON_3_DETAIL.clear();
        TAB_BUTTON_3_PAGES.clear();
        sortButton = addButton(new SmallGuiButton(9, guiLeft + xSize - 74, guiTop + 26, 64, 10, jobSort.label));
        TAB_BUTTON_3_LIST.add(sortButton);
        TAB_BUTTON_3_PAGES.add(addButton(new SmallGuiButton(10, guiLeft + xSize - 60, guiTop + 205, 10, 10, "<")));
        TAB_BUTTON_3_PAGES.add(addButton(new SmallGuiButton(11, guiLeft + xSize - 20, guiTop + 205, 10, 10, ">")));
        TAB_BUTTON_3_DETAIL.add(addButton(new SmallGuiButton(12, guiLeft + 10, guiTop + 205, 30, 10, "Back")));
        detailCancelButton = addButton(new SmallGuiButton(13, guiLeft + 45, guiTop + 205, 60, 10, "Cancel"));
        TAB_BUTTON_3_DETAIL.add(detailCancelButton);
        groupBackButton = addButton(new SmallGuiButton(14, guiLeft + 10, guiTop + 205, 30, 10, "Back"));
        for (int i = 0; i < JOB_ROWS; i++) {
            jobCancelButtons[i] = addButton(
                    new SmallGuiButton(20 + i, guiLeft + xSize - 22, guiTop + 45 + i * JOB_ROW_HEIGHT, 10, 10, "x"));
        }

        TAB_BUTTON_4.clear();
        // Full-size text, so these are wider and taller than the other small buttons.
        freeOnlyButton = addButton(new SmallGuiButton(30, guiLeft + xSize - 150, guiTop + 24, 68, 12, ""));
        namedOnlyButton = addButton(new SmallGuiButton(31, guiLeft + xSize - 78, guiTop + 24, 68, 12, ""));
        TAB_BUTTON_4.add(freeOnlyButton);
        TAB_BUTTON_4.add(namedOnlyButton);
        TAB_BUTTON_4.add(addButton(new SmallGuiButton(32, guiLeft + xSize - 60, guiTop + 205, 10, 10, "<")));
        TAB_BUTTON_4.add(addButton(new SmallGuiButton(33, guiLeft + xSize - 20, guiTop + 205, 10, 10, ">")));
        TAB_BUTTON_4.add(addButton(new SmallGuiButton(34, guiLeft + xSize - 66, guiTop + 40, 38, 12, "Tags")));
        TAB_BUTTON_4.add(addButton(new SmallGuiButton(35, guiLeft + xSize - 24, guiTop + 40, 14, 12, "x")));
        String search = crafterSearch != null ? crafterSearch.getText() : "";
        if (crafterSearch == null) {
            // First open: pick up where this table's crafter list was left, until the game is closed.
            SavedCrafterSearch saved = SAVED_SEARCHES.get(tableKey());
            if (saved != null) {
                search = saved.search;
                freeOnly = saved.freeOnly;
                namedOnly = saved.namedOnly;
                crafterPage = saved.page;
            }
        }
        TAB_BUTTON_5.clear();
        overflowClearButton = addButton(new SmallGuiButton(40, guiLeft + 10, guiTop + 205, 50, 10, "Clear all"));
        TAB_BUTTON_5.add(overflowClearButton);
        TAB_BUTTON_5.add(addButton(new SmallGuiButton(41, guiLeft + xSize - 60, guiTop + 205, 10, 10, "<")));
        TAB_BUTTON_5.add(addButton(new SmallGuiButton(42, guiLeft + xSize - 20, guiTop + 205, 10, 10, ">")));
        for (int i = 0; i < OVERFLOW_ROWS; i++) {
            overflowRemoveButtons[i] = addButton(
                    new SmallGuiButton(
                            50 + i,
                            guiLeft + xSize - 22,
                            guiTop + OVERFLOW_TOP + i * OVERFLOW_ROW_HEIGHT + (OVERFLOW_ROW_HEIGHT - 10) / 2,
                            10,
                            10,
                            "x"));
        }
        overflowBackButton = addButton(new SmallGuiButton(43, guiLeft + 10, guiTop + 205, 30, 10, "Back"));
        overflowLocateSinkButton = addButton(new SmallGuiButton(44, guiLeft + 45, guiTop + 205, 60, 10, "Locate sink"));
        for (int i = 0; i < SOURCE_ROWS; i++) {
            sourceRemoveButtons[i] = addButton(
                    new SmallGuiButton(
                            60 + i,
                            guiLeft + xSize - 22,
                            guiTop + SOURCE_TOP + i * OVERFLOW_ROW_HEIGHT + (OVERFLOW_ROW_HEIGHT - 10) / 2,
                            10,
                            10,
                            "x"));
        }

        updateToggleLabels();
        crafterSearch = new GuiTextField(fontRendererObj, guiLeft + 11, guiTop + 40, xSize - 82, 12);
        crafterSearch.setMaxStringLength(200);
        crafterSearch.setText(search);

        if (itemDisplay_1 == null) {
            itemDisplay_1 = new ItemDisplay(
                    null,
                    fontRendererObj,
                    this,
                    null,
                    guiLeft + 10,
                    guiTop + 18,
                    xSize - 20,
                    ySize - 100,
                    new int[] { 1, 10, 64, 64 },
                    true);
        }
        itemDisplay_1.reposition(guiLeft + 10, guiTop + 40, xSize - 20, 20);

        if (itemDisplay_2 == null) {
            itemDisplay_2 = new ItemDisplay(
                    null,
                    fontRendererObj,
                    this,
                    null,
                    guiLeft + 10,
                    guiTop + 18,
                    xSize - 20,
                    ySize - 100,
                    new int[] { 1, 10, 64, 64 },
                    true);
            itemDisplay_2.setItemList(new ArrayList<>());
            // Smart Crafters' fluid orders are listed as fluid containers sized in litres, among the item crafts.
            itemDisplay_2.setMixedFluids(true);
        }
        // A multiple of 20 too: ItemDisplay sizes a page as width * height / 400, so 125 put a few items on a 7th row
        // below the box.
        itemDisplay_2.reposition(guiLeft + 10, guiTop + 80, xSize - 20, 120);

        updateItemList();
    }

    @Override
    public void resetSubGui() {
        super.resetSubGui();
        updateItemList();
    }

    public void updateItemList() {
        List<ItemIdentifierStack> allItems = new ArrayList<>();
        for (TrackingTask task : tile.tasks) {
            allItems.add(task.item.makeStack(1));
        }
        itemDisplay_1.setItemList(allItems);
    }

    @Override
    protected void actionPerformed(GuiButton p_146284_1_) {
        if (p_146284_1_.id == 0) {
            itemDisplay_1.prevPage();
        } else if (p_146284_1_.id == 1) {
            itemDisplay_1.nextPage();
        } else if (p_146284_1_.id == 2) {
            MainProxy.sendPacketToServer(PacketHandler.getPacket(RequestAmountTaskSubGui.class).setTilePos(tile));
        } else if (p_146284_1_.id == 3 && itemDisplay_1.getSelectedItem() != null) {
            MainProxy.sendPacketToServer(
                    PacketHandler.getPacket(RemoveAmoundTask.class).setItem(itemDisplay_1.getSelectedItem().getItem())
                            .setTilePos(tile));
            Iterator<TrackingTask> iter = tile.tasks.iterator();
            while (iter.hasNext()) {
                TrackingTask task = iter.next();
                if (task.item == itemDisplay_1.getSelectedItem().getItem()) {
                    iter.remove();
                    break;
                }
            }
            updateItemList();
        } else if (p_146284_1_.id == 4) {
            move_left++;
            if (move_left >= 24 * 4) {
                move_left--;
            }
        } else if (p_146284_1_.id == 5) {
            move_left--;
            if (move_left < 0) {
                move_left = 0;
            }
        } else if (p_146284_1_.id == 6) {
            MainProxy.sendPacketToServer(PacketHandler.getPacket(RequestRunningCraftingTasks.class).setTilePos(tile));
        } else if (p_146284_1_.id == 7) {
            itemDisplay_2.prevPage();
        } else if (p_146284_1_.id == 8) {
            itemDisplay_2.nextPage();
        } else if (p_146284_1_.id == 9) {
            jobSort = jobSort.next();
            sortButton.displayString = jobSort.label;
            jobPage = 0;
        } else if (p_146284_1_.id == 10 || p_146284_1_.id == 11) {
            turnJobPage(p_146284_1_.id == 11 ? 1 : -1);
        } else if (p_146284_1_.id == 12) {
            showJobList();
        } else if (p_146284_1_.id == 13) {
            JobRow row = findRow(detailJobId);
            if (row != null && row.ended == null) {
                confirmCancel(row.info);
            }
        } else if (p_146284_1_.id == 14) {
            closeGroup();
        } else if (p_146284_1_.id >= 20 && p_146284_1_.id < 20 + JOB_ROWS) {
            List<ListEntry> entries = listEntries();
            int index = jobPage * JOB_ROWS + (p_146284_1_.id - 20);
            if (index < entries.size() && !entries.get(index).isGroup() && entries.get(index).first().ended == null) {
                confirmCancel(entries.get(index).first().info);
            }
        } else if (p_146284_1_.id == 30) {
            freeOnly = !freeOnly;
            updateToggleLabels();
            filterCrafters();
        } else if (p_146284_1_.id == 31) {
            namedOnly = !namedOnly;
            updateToggleLabels();
            filterCrafters();
        } else if (p_146284_1_.id == 32 || p_146284_1_.id == 33) {
            turnCrafterPage(p_146284_1_.id == 33 ? 1 : -1);
        } else if (p_146284_1_.id == 34) {
            setSubGui(new GuiTagPicker(networkTags(), this::isTagSearched, this::toggleTagSearch));
        } else if (p_146284_1_.id == 35) {
            crafterSearch.setText("");
            freeOnly = false;
            namedOnly = false;
            crafterPage = 0;
            updateToggleLabels();
            filterCrafters();
        } else if (p_146284_1_.id == 40) {
            setSubGui(
                    new GuiConfirmPopup(
                            "Clear",
                            () -> clearOverflow(null),
                            "Clear the whole overflow list?",
                            "Only the list is cleared; nothing in",
                            "the overflow tanks is touched."));
        } else if (p_146284_1_.id == 41 || p_146284_1_.id == 42) {
            turnOverflowPage(p_146284_1_.id == 42 ? 1 : -1);
        } else if (p_146284_1_.id == 43) {
            closeOverflowFluid();
        } else if (p_146284_1_.id == 44) {
            OverflowFluids.Entry open = openOverflowEntry();
            if (open != null) {
                locateOverflowSink(open);
            }
        } else if (p_146284_1_.id >= 50 && p_146284_1_.id < 50 + OVERFLOW_ROWS) {
            OverflowFluids.Entry open = openOverflowEntry();
            if (open != null) {
                // Only the header's button shows while a fluid is open: it removes the whole fluid.
                clearOverflow(open);
                closeOverflowFluid();
            } else {
                int index = overflowPage * OVERFLOW_ROWS + (p_146284_1_.id - 50);
                if (index < overflow.size()) {
                    clearOverflow(overflow.get(index));
                }
            }
        } else if (p_146284_1_.id >= 60 && p_146284_1_.id < 60 + SOURCE_ROWS) {
            OverflowFluids.Entry open = openOverflowEntry();
            int index = sourcePage * SOURCE_ROWS + (p_146284_1_.id - 60);
            if (open != null && index < open.sources.size()) {
                clearOverflowSource(open, open.sources.get(index));
            }
        }
    }

    /* Overflow fluids tab */

    public void handleOverflowList(List<OverflowFluids.Entry> entries) {
        overflow = entries;
    }

    /** Clears one fluid from the list on the server and here, or every fluid when {@code entry} is null. */
    private void clearOverflow(OverflowFluids.Entry entry) {
        MainProxy.sendPacketToServer(
                PacketHandler.getPacket(ClearOverflowFluids.class).setFluid(entry == null ? null : entry.fluid)
                        .setTilePos(tile));
        if (entry == null) {
            overflow = new ArrayList<>();
        } else {
            List<OverflowFluids.Entry> kept = new ArrayList<>(overflow);
            kept.remove(entry);
            overflow = kept;
        }
        overflowRefreshIn = OVERFLOW_REFRESH_TICKS;
    }

    /** Forgets one sender of a fluid, on the server and here. The fluid goes too once no sender is left. */
    private void clearOverflowSource(OverflowFluids.Entry entry, OverflowFluids.Source source) {
        MainProxy.sendPacketToServer(
                PacketHandler.getPacket(ClearOverflowFluids.class).setFluid(entry.fluid)
                        .setSource(new ModuleFluidSink.Origin(source.dimension, source.x, source.y, source.z))
                        .setTilePos(tile));
        List<OverflowFluids.Source> kept = new ArrayList<>(entry.sources);
        kept.remove(source);
        entry.sources = kept;
        entry.litres = Math.max(0, entry.litres - source.litres);
        entry.deliveries = Math.max(0, entry.deliveries - source.deliveries);
        if (kept.isEmpty()) {
            List<OverflowFluids.Entry> keptEntries = new ArrayList<>(overflow);
            keptEntries.remove(entry);
            overflow = keptEntries;
            closeOverflowFluid();
        }
        overflowRefreshIn = OVERFLOW_REFRESH_TICKS;
    }

    /** The opened fluid as last reported, or null when the list is shown or the fluid has gone from it. */
    private OverflowFluids.Entry openOverflowEntry() {
        if (overflowOpen == null) {
            return null;
        }
        for (OverflowFluids.Entry e : overflow) {
            if (overflowOpen.equals(e.fluid)) {
                return e;
            }
        }
        return null;
    }

    private void openOverflowFluid(OverflowFluids.Entry entry) {
        overflowOpen = entry.fluid;
        sourcePage = 0;
    }

    private void closeOverflowFluid() {
        overflowOpen = null;
        sourcePage = 0;
    }

    private void turnOverflowPage(int by) {
        OverflowFluids.Entry open = openOverflowEntry();
        if (open != null) {
            int pages = Math.max(1, (open.sources.size() + SOURCE_ROWS - 1) / SOURCE_ROWS);
            sourcePage = Math.floorMod(sourcePage + by, pages);
            return;
        }
        int pages = Math.max(1, (overflow.size() + OVERFLOW_ROWS - 1) / OVERFLOW_ROWS);
        overflowPage = Math.floorMod(overflowPage + by, pages);
    }

    /** Whether the mouse is on the opened fluid's header line, which collapses it when clicked. */
    private boolean isOverOverflowHeader(int mouseX, int mouseY) {
        int x = guiLeft + 10;
        int top = guiTop + OVERFLOW_TOP;
        return overflowOpen != null && mouseX >= x
                && mouseX < x + overflowRowWidth()
                && mouseY >= top
                && mouseY < top + OVERFLOW_ROW_HEIGHT;
    }

    /** The sender row under the mouse in the opened fluid, or null. Excludes the remove buttons. */
    private OverflowFluids.Source sourceRowAt(OverflowFluids.Entry open, int mouseX, int mouseY) {
        int x = guiLeft + 10;
        int top = guiTop + SOURCE_TOP;
        if (open == null || mouseX < x
                || mouseX >= x + overflowRowWidth()
                || mouseY < top
                || mouseY >= top + SOURCE_ROWS * OVERFLOW_ROW_HEIGHT) {
            return null;
        }
        int index = sourcePage * SOURCE_ROWS + (mouseY - top) / OVERFLOW_ROW_HEIGHT;
        return index < open.sources.size() ? open.sources.get(index) : null;
    }

    /** A sender's name: the machine it faces, else the pipe, else why it can't be told, plus its label or ID. */
    private static String sourceTitle(OverflowFluids.Source s) {
        String base;
        if (s.state == OverflowFluids.Source.UNKNOWN) {
            base = "Unknown sender";
        } else if (s.state == OverflowFluids.Source.UNLOADED) {
            base = "Not loaded";
        } else if (s.state == OverflowFluids.Source.GONE) {
            base = "Pipe removed";
        } else if (s.machine != null) {
            base = s.machine.getFriendlyName();
        } else if (s.pipe != null) {
            base = s.pipe.getFriendlyName();
        } else {
            base = "Pipe";
        }
        return s.note == null || s.note.isEmpty() ? base : base + " [" + s.note + "]";
    }

    private String sourceWhere(OverflowFluids.Source s) {
        if (s.state == OverflowFluids.Source.UNKNOWN) {
            return "sent before senders were kept";
        }
        String where = s.x + ", " + s.y + ", " + s.z;
        if (mc.theWorld != null && mc.theWorld.provider.dimensionId != s.dimension) {
            where += " (dim " + s.dimension + ")";
        }
        return where;
    }

    private void drawOverflowRow(OverflowFluids.Entry e, int x, int y, int width, boolean hovered) {
        if (hovered) {
            drawRect(x, y, x + width, y + OVERFLOW_ROW_HEIGHT - 1, Color.LIGHTER_GREY);
        }
        renderItem(e.fluid.makeStack(1), x + 1, y + 1);
        String amount = StringUtils.getFormattedFluidAmount(e.litres);
        int amountWidth = fontRendererObj.getStringWidth(amount);
        fontRendererObj.drawString(amount, x + width - 2 - amountWidth, y, 0xAA0000);
        fontRendererObj.drawString(
                StringUtils.getWithMaxWidth(e.fluid.getFriendlyName(), width - 28 - amountWidth, fontRendererObj),
                x + 20,
                y,
                0x404040);
        String line = "last " + age(e.ticksAgo)
                + " ago | "
                + e.deliveries
                + (e.deliveries == 1 ? " delivery" : " deliveries");
        if (e.sources.size() > 1) {
            line += " | " + e.sources.size() + " senders";
        }
        if (e.sinks > 1) {
            line += " | " + e.sinks + " sinks";
        }
        fontRendererObj
                .drawString(StringUtils.getWithMaxWidth(line, width - 22, fontRendererObj), x + 20, y + 9, 0x808080);
    }

    private void drawSourceRow(OverflowFluids.Source s, int x, int y, int width, boolean hovered) {
        if (hovered) {
            drawRect(x, y, x + width, y + OVERFLOW_ROW_HEIGHT - 1, Color.LIGHTER_GREY);
        }
        ItemIdentifier icon = s.machine != null ? s.machine : s.pipe;
        if (icon != null) {
            renderItem(icon.makeStack(1), x + 1, y + 1);
        } else {
            fontRendererObj.drawString("?", x + 7, y + 5, 0x808080);
        }
        String amount = StringUtils.getFormattedFluidAmount(s.litres);
        int amountWidth = fontRendererObj.getStringWidth(amount);
        fontRendererObj.drawString(amount, x + width - 2 - amountWidth, y, 0xAA0000);
        int titleColor = s.state == OverflowFluids.Source.FOUND ? 0x404040 : 0x808080;
        fontRendererObj.drawString(
                StringUtils.getWithMaxWidth(sourceTitle(s), width - 28 - amountWidth, fontRendererObj),
                x + 20,
                y,
                titleColor);
        String line = sourceWhere(s) + " | "
                + age(s.ticksAgo)
                + " ago | "
                + s.deliveries
                + (s.deliveries == 1 ? " delivery" : " deliveries");
        fontRendererObj
                .drawString(StringUtils.getWithMaxWidth(line, width - 22, fontRendererObj), x + 20, y + 9, 0x808080);
    }

    /** Width of an overflow row, leaving room on the right for its remove button. */
    private int overflowRowWidth() {
        return xSize - 34;
    }

    /** The overflow entry under the mouse, or null. Excludes the remove buttons. */
    private OverflowFluids.Entry overflowRowAt(int mouseX, int mouseY) {
        int x = guiLeft + 10;
        int top = guiTop + OVERFLOW_TOP;
        if (mouseX < x || mouseX >= x + overflowRowWidth()
                || mouseY < top
                || mouseY >= top + OVERFLOW_ROWS * OVERFLOW_ROW_HEIGHT) {
            return null;
        }
        int index = overflowPage * OVERFLOW_ROWS + (mouseY - top) / OVERFLOW_ROW_HEIGHT;
        return index < overflow.size() ? overflow.get(index) : null;
    }

    private void drawOverflowTab(int mouseX, int mouseY) {
        int x = guiLeft + 10;
        int top = guiTop + OVERFLOW_TOP;
        if (overflow.isEmpty()) {
            closeOverflowFluid();
            String empty = "No fluid has gone to an overflow sink.";
            fontRendererObj.drawString(empty, xCenter - fontRendererObj.getStringWidth(empty) / 2, top + 20, 0x404040);
            return;
        }
        int width = overflowRowWidth();
        if (overflowOpen != null) {
            OverflowFluids.Entry open = openOverflowEntry();
            if (open == null) {
                closeOverflowFluid(); // cleared, or gone from the server's list
            } else {
                drawOverflowRow(open, x, top, width, isOverOverflowHeader(mouseX, mouseY) && !hasSubGui());
                drawRect(
                        x,
                        top + OVERFLOW_ROW_HEIGHT + 1,
                        x + xSize - 20,
                        top + OVERFLOW_ROW_HEIGHT + 2,
                        Color.DARKER_GREY);
                int sourceTop = guiTop + SOURCE_TOP;
                if (open.sources.isEmpty()) {
                    fontRendererObj.drawString("No senders recorded.", x + 2, sourceTop + 4, 0x404040);
                    return;
                }
                int pages = Math.max(1, (open.sources.size() + SOURCE_ROWS - 1) / SOURCE_ROWS);
                sourcePage = Math.min(sourcePage, pages - 1);
                OverflowFluids.Source hovered = hasSubGui() ? null : sourceRowAt(open, mouseX, mouseY);
                for (int i = 0; i < SOURCE_ROWS; i++) {
                    int index = sourcePage * SOURCE_ROWS + i;
                    if (index >= open.sources.size()) {
                        break;
                    }
                    OverflowFluids.Source s = open.sources.get(index);
                    drawSourceRow(s, x, sourceTop + i * OVERFLOW_ROW_HEIGHT, width, s == hovered);
                }
                drawPageNumber(sourcePage, pages);
                return;
            }
        }
        int pages = Math.max(1, (overflow.size() + OVERFLOW_ROWS - 1) / OVERFLOW_ROWS);
        overflowPage = Math.min(overflowPage, pages - 1);
        OverflowFluids.Entry hovered = hasSubGui() ? null : overflowRowAt(mouseX, mouseY);
        for (int i = 0; i < OVERFLOW_ROWS; i++) {
            int index = overflowPage * OVERFLOW_ROWS + i;
            if (index >= overflow.size()) {
                break;
            }
            OverflowFluids.Entry e = overflow.get(index);
            drawOverflowRow(e, x, top + i * OVERFLOW_ROW_HEIGHT, width, e == hovered);
        }
        drawPageNumber(overflowPage, pages);
    }

    /** Drawn in the foreground layer, so relative to the GUI. */
    private void drawOverflowTooltip(int mouseX, int mouseY) {
        if (hasSubGui()) {
            return;
        }
        OverflowFluids.Entry open = openOverflowEntry();
        OverflowFluids.Entry e;
        if (open != null) {
            OverflowFluids.Source s = sourceRowAt(open, mouseX, mouseY);
            if (s != null) {
                drawSourceTooltip(open, s, mouseX, mouseY);
                return;
            }
            e = isOverOverflowHeader(mouseX, mouseY) ? open : null;
        } else {
            e = overflowRowAt(mouseX, mouseY);
        }
        if (e == null) {
            return;
        }
        List<String> lines = new ArrayList<>();
        lines.add(e.fluid.getFriendlyName());
        lines.add(
                "§7" + StringUtils.getFormattedFluidAmount(e.litres)
                        + " ("
                        + e.litres
                        + " L) in "
                        + e.deliveries
                        + (e.deliveries == 1 ? " delivery" : " deliveries"));
        lines.add(
                "§7Last " + age(
                        e.ticksAgo) + " ago, at " + e.x + ", " + e.y + ", " + e.z + " (dim " + e.dimension + ")");
        if (e.sinks > 1) {
            lines.add("§7Went to " + e.sinks + " overflow sinks");
        }
        lines.add("§7Give it a real tank to stop it going here.");
        lines.add(open != null ? "§eClick to go back to the list" : "§eClick to see who sent it");
        func_146283_a(lines, mouseX - guiLeft, mouseY - guiTop);
    }

    private void drawSourceTooltip(OverflowFluids.Entry e, OverflowFluids.Source s, int mouseX, int mouseY) {
        List<String> lines = new ArrayList<>();
        lines.add(sourceTitle(s));
        if (s.state == OverflowFluids.Source.FOUND) {
            String pipe = s.pipe == null ? "A pipe" : s.pipe.getFriendlyName();
            lines.add("§7Sent by " + pipe + " at " + sourceWhere(s));
            if (s.hasMachine) {
                lines.add("§7Facing " + s.machineX + ", " + s.machineY + ", " + s.machineZ);
            }
        } else if (s.state == OverflowFluids.Source.UNKNOWN) {
            lines.add("§7Sent before senders were kept, so who sent it is unknown.");
        } else if (s.state == OverflowFluids.Source.UNLOADED) {
            lines.add("§7Sent from " + sourceWhere(s) + ", which isn't loaded.");
        } else {
            lines.add("§7Sent from " + sourceWhere(s) + "; no pipe is there now.");
        }
        lines.add(
                "§7" + StringUtils.getFormattedFluidAmount(s.litres)
                        + " ("
                        + s.litres
                        + " L) of "
                        + e.fluid.getFriendlyName()
                        + " in "
                        + s.deliveries
                        + (s.deliveries == 1 ? " delivery" : " deliveries"));
        lines.add("§7Last " + age(s.ticksAgo) + " ago");
        if (s.state != OverflowFluids.Source.UNKNOWN) {
            lines.add("§eClick to locate the sender");
        }
        func_146283_a(lines, mouseX - guiLeft, mouseY - guiTop);
    }

    private void locateOverflowSource(OverflowFluids.Source s) {
        if (s.state == OverflowFluids.Source.UNKNOWN) {
            return;
        }
        LocateHighlighter.INSTANCE.clear();
        LocateHighlighter.INSTANCE.add(s.x, s.y, s.z, LocateHighlighter.PIPE_COLOR);
        if (s.hasMachine) {
            LocateHighlighter.INSTANCE.add(s.machineX, s.machineY, s.machineZ, LocateHighlighter.MACHINE_COLOR);
        }
        LocateHighlighter.INSTANCE.start(s.dimension);
        mc.thePlayer.addChatMessage(
                new ChatComponentText("Highlighting " + sourceTitle(s) + " at " + sourceWhere(s) + "."));
    }

    private void locateOverflowSink(OverflowFluids.Entry e) {
        LocateHighlighter.INSTANCE.clear();
        LocateHighlighter.INSTANCE.add(e.x, e.y, e.z, LocateHighlighter.PIPE_COLOR);
        LocateHighlighter.INSTANCE.start(e.dimension);
        String where = e.x + ", " + e.y + ", " + e.z;
        if (mc.theWorld != null && mc.theWorld.provider.dimensionId != e.dimension) {
            where += " in dimension " + e.dimension;
        }
        mc.thePlayer.addChatMessage(
                new ChatComponentText(
                        "Highlighting the overflow sink that took " + e.fluid.getFriendlyName()
                                + " at "
                                + where
                                + "."));
    }

    private String tableKey() {
        int dimension = tile.getWorldObj() == null ? 0 : tile.getWorldObj().provider.dimensionId;
        return dimension + ":" + tile.xCoord + ":" + tile.yCoord + ":" + tile.zCoord;
    }

    @Override
    public void onGuiClosed() {
        if (crafterSearch != null) {
            SAVED_SEARCHES
                    .put(tableKey(), new SavedCrafterSearch(crafterSearch.getText(), freeOnly, namedOnly, crafterPage));
        }
        super.onGuiClosed();
    }

    /** Every tag on the listed chassis with how many have it, merging case and spacing variants, A to Z. */
    private List<GuiTagPicker.TagCount> networkTags() {
        Map<String, String> shown = new HashMap<>();
        Map<String, Integer> counts = new HashMap<>();
        for (CrafterRow row : crafters) {
            Set<String> onThisChassis = new HashSet<>();
            for (String tag : row.entry.label.getTags()) {
                String key = squashTag(tag);
                if (onThisChassis.add(key)) {
                    shown.putIfAbsent(key, tag);
                    counts.merge(key, 1, Integer::sum);
                }
            }
        }
        List<GuiTagPicker.TagCount> tags = new ArrayList<>();
        for (Map.Entry<String, String> e : shown.entrySet()) {
            tags.add(new GuiTagPicker.TagCount(e.getValue(), counts.get(e.getKey())));
        }
        tags.sort(Comparator.comparing(t -> t.tag.toLowerCase(Locale.ROOT)));
        return tags;
    }

    private static String squashTag(String tag) {
        return tag.replace(" ", "").toLowerCase(Locale.ROOT);
    }

    /** Whether the search has this tag as a {@code #tag} word. */
    private boolean isTagSearched(String tag) {
        String wanted = squashTag(tag);
        for (String word : crafterSearch.getText().trim().split("\\s+")) {
            if (word.startsWith("#") && squashTag(word.substring(1)).equals(wanted)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Adds {@code #tag} to the search, or removes it if it is there; spaces are dropped, as the filter ignores them.
     */
    private void toggleTagSearch(String tag) {
        String wanted = squashTag(tag);
        List<String> kept = new ArrayList<>();
        boolean removed = false;
        for (String word : crafterSearch.getText().trim().split("\\s+")) {
            if (word.isEmpty()) {
                continue;
            }
            if (word.startsWith("#") && squashTag(word.substring(1)).equals(wanted)) {
                removed = true;
            } else {
                kept.add(word);
            }
        }
        if (!removed) {
            kept.add("#" + tag.replace(" ", ""));
        }
        crafterSearch.setText(String.join(" ", kept));
        crafterPage = 0;
        filterCrafters();
    }

    /* Labeled crafters tab */

    private void updateToggleLabels() {
        freeOnlyButton.displayString = freeOnly ? "Free only" : "Any slots";
        namedOnlyButton.displayString = namedOnly ? "Named only" : "Any name";
    }

    public void handleCrafterList(List<LabeledCrafters.Entry> entries) {
        List<CrafterRow> rows = new ArrayList<>(entries.size());
        for (LabeledCrafters.Entry entry : entries) {
            rows.add(new CrafterRow(entry));
        }
        crafters = rows;
        filterCrafters();
    }

    /**
     * Applies the search and toggles. Search words must all match somewhere in the name, tags, machine or crafted
     * items; a word starting with # must be one of the tags exactly (ignoring case and spaces).
     */
    private void filterCrafters() {
        String[] words = crafterSearch == null ? new String[0]
                : crafterSearch.getText().trim().toLowerCase(Locale.ROOT).split("\\s+");
        List<CrafterRow> visible = new ArrayList<>();
        for (CrafterRow row : crafters) {
            if (freeOnly && row.entry.freeSlots == 0) {
                continue;
            }
            if (namedOnly && row.entry.label.getName().isEmpty()) {
                continue;
            }
            if (matchesSearch(row, words)) {
                visible.add(row);
            }
        }
        // Named ones first, then alphabetically, then by position so the order doesn't jump between refreshes.
        visible.sort(
                Comparator.comparing((CrafterRow r) -> r.entry.label.getName().isEmpty())
                        .thenComparing(r -> r.title().toLowerCase(Locale.ROOT)).thenComparingInt(r -> r.entry.dimension)
                        .thenComparingInt(r -> r.entry.x).thenComparingInt(r -> r.entry.y)
                        .thenComparingInt(r -> r.entry.z));
        visibleCrafters = visible;
    }

    private static boolean matchesSearch(CrafterRow row, String[] words) {
        for (String word : words) {
            if (word.isEmpty()) {
                continue;
            }
            if (word.startsWith("#") && word.length() > 1) {
                if (!row.entry.label.hasTag(word.substring(1))) {
                    return false;
                }
            } else if (!row.searchText.contains(word)) {
                return false;
            }
        }
        return true;
    }

    private void turnCrafterPage(int by) {
        int pages = Math.max(1, (visibleCrafters.size() + CRAFTER_ROWS - 1) / CRAFTER_ROWS);
        crafterPage = Math.floorMod(crafterPage + by, pages);
    }

    /** The visible crafter under the mouse, or null. */
    private CrafterRow crafterRowAt(int mouseX, int mouseY) {
        int x = guiLeft + 10;
        int top = guiTop + CRAFTERS_TOP;
        if (mouseX < x || mouseX >= x + xSize - 20
                || mouseY < top
                || mouseY >= top + CRAFTER_ROWS * CRAFTER_ROW_HEIGHT) {
            return null;
        }
        int index = crafterPage * CRAFTER_ROWS + (mouseY - top) / CRAFTER_ROW_HEIGHT;
        return index < visibleCrafters.size() ? visibleCrafters.get(index) : null;
    }

    /** Outlines the chassis and its machine in the world, the same way the request table's Locate button does. */
    private void locate(CrafterRow row) {
        LabeledCrafters.Entry e = row.entry;
        LocateHighlighter.INSTANCE.clear();
        LocateHighlighter.INSTANCE.add(e.x, e.y, e.z, LocateHighlighter.PIPE_COLOR);
        if (e.hasMachine) {
            LocateHighlighter.INSTANCE.add(e.machineX, e.machineY, e.machineZ, LocateHighlighter.MACHINE_COLOR);
        }
        LocateHighlighter.INSTANCE.start(e.dimension);
        String where = e.x + ", " + e.y + ", " + e.z;
        if (mc.theWorld != null && mc.theWorld.provider.dimensionId != e.dimension) {
            where += " in dimension " + e.dimension;
        }
        mc.thePlayer.addChatMessage(new ChatComponentText("Highlighting " + row.title() + " at " + where + "."));
    }

    private void renderStack(ItemStack stack, int x, int y) {
        if (stack == null) {
            return;
        }
        GL11.glEnable(GL12.GL_RESCALE_NORMAL);
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 240, 240);
        GL11.glEnable(GL11.GL_LIGHTING);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        RenderHelper.enableGUIStandardItemLighting();
        GuiScreen.itemRender.renderItemAndEffectIntoGUI(fontRendererObj, getMC().renderEngine, stack, x, y);
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GuiScreen.itemRender.zLevel = 0.0F;
    }

    private void drawCraftersTab(int mouseX, int mouseY) {
        crafterSearch.drawTextBox();
        int x = guiLeft + 10;
        int top = guiTop + CRAFTERS_TOP;
        int width = xSize - 20;
        if (visibleCrafters.isEmpty()) {
            String empty = crafters.isEmpty() ? "No chassis with a Label Upgrade on this network." : "Nothing matches.";
            fontRendererObj.drawString(empty, xCenter - fontRendererObj.getStringWidth(empty) / 2, top + 20, 0x404040);
            return;
        }
        int pages = Math.max(1, (visibleCrafters.size() + CRAFTER_ROWS - 1) / CRAFTER_ROWS);
        crafterPage = Math.min(crafterPage, pages - 1);
        CrafterRow hovered = hasSubGui() ? null : crafterRowAt(mouseX, mouseY);
        for (int i = 0; i < CRAFTER_ROWS; i++) {
            int index = crafterPage * CRAFTER_ROWS + i;
            if (index >= visibleCrafters.size()) {
                break;
            }
            CrafterRow row = visibleCrafters.get(index);
            LabeledCrafters.Entry e = row.entry;
            int y = top + i * CRAFTER_ROW_HEIGHT;
            if (row == hovered) {
                drawRect(x, y, x + width, y + CRAFTER_ROW_HEIGHT - 1, Color.LIGHTER_GREY);
            }
            renderStack(e.icon, x + 1, y + 2);

            String slots = e.freeSlots > 0 ? e.freeSlots + "/" + e.totalSlots + " free" : "full";
            int slotsWidth = fontRendererObj.getStringWidth(slots);
            fontRendererObj.drawString(slots, x + width - 2 - slotsWidth, y + 1, e.freeSlots > 0 ? 0x207020 : 0x909090);
            int titleColor = e.label.getName().isEmpty() ? 0x808080 : 0x404040;
            fontRendererObj.drawString(
                    StringUtils.getWithMaxWidth(row.title(), width - 28 - slotsWidth, fontRendererObj),
                    x + 20,
                    y + 1,
                    titleColor);

            String position = e.x + ", " + e.y + ", " + e.z;
            int positionWidth = fontRendererObj.getStringWidth(position);
            fontRendererObj.drawString(position, x + width - 2 - positionWidth, y + 10, 0x909090);
            StringBuilder tags = new StringBuilder();
            for (String tag : e.label.getTags()) {
                tags.append(tags.length() == 0 ? "#" : " #").append(tag);
            }
            fontRendererObj.drawString(
                    StringUtils.getWithMaxWidth(tags.toString(), width - 28 - positionWidth, fontRendererObj),
                    x + 20,
                    y + 10,
                    0x3050A0);
        }
        drawPageNumber(crafterPage, pages);
    }

    /** Name, machine, position and what it crafts; drawn in the foreground layer, so relative to the GUI. */
    private void drawCrafterTooltip(int mouseX, int mouseY) {
        CrafterRow row = hasSubGui() ? null : crafterRowAt(mouseX, mouseY);
        if (row == null) {
            return;
        }
        LabeledCrafters.Entry e = row.entry;
        List<String> lines = new ArrayList<>();
        lines.add(row.title());
        if (!e.machineName.isEmpty() && !e.machineName.equals(row.title())) {
            lines.add("§7" + e.machineName);
        }
        lines.add("§7At " + e.x + ", " + e.y + ", " + e.z + " (dim " + e.dimension + ")");
        if (e.outputs.isEmpty()) {
            lines.add("§7Crafts nothing yet");
        } else {
            lines.add("§7Crafts:");
            for (int i = 0; i < e.outputs.size() && i < TOOLTIP_OUTPUTS; i++) {
                lines.add("§7 " + e.outputs.get(i).getFriendlyName());
            }
            if (e.outputs.size() > TOOLTIP_OUTPUTS) {
                lines.add("§7 +" + (e.outputs.size() - TOOLTIP_OUTPUTS) + " more");
            }
        }
        lines.add("§eClick to locate");
        func_146283_a(lines, mouseX - guiLeft, mouseY - guiTop);
    }

    /* Crafting requests tab */

    private static ItemStack requestsTabIcon;
    private static final ItemStack CRAFTERS_TAB_ICON = new ItemStack(Items.name_tag);

    /**
     * IC2's electronic circuit when IC2 is installed, redstone dust otherwise. Looked up by registry name, so there is
     * no dependency on IC2.
     */
    private static ItemStack requestsTabIcon() {
        if (requestsTabIcon == null) {
            Item circuit = GameRegistry.findItem("IC2", "itemPartCircuit");
            requestsTabIcon = new ItemStack(circuit != null ? circuit : Items.redstone);
        }
        return requestsTabIcon;
    }

    /**
     * Asks the server for the job list about once a second, only while this tab is showing. Nothing is sent or kept up
     * to date for a table nobody is looking at.
     */
    @Override
    public void updateScreen() {
        super.updateScreen();
        if (current_Tab == CRAFTERS_TAB) {
            crafterSearch.updateCursorCounter();
            if (--crafterRefreshIn <= 0) {
                crafterRefreshIn = CRAFTER_REFRESH_TICKS;
                MainProxy.sendPacketToServer(PacketHandler.getPacket(RequestLabeledCrafters.class).setTilePos(tile));
            }
            return;
        }
        if (current_Tab == OVERFLOW_TAB) {
            if (--overflowRefreshIn <= 0) {
                overflowRefreshIn = OVERFLOW_REFRESH_TICKS;
                MainProxy.sendPacketToServer(PacketHandler.getPacket(RequestOverflowFluids.class).setTilePos(tile));
            }
            return;
        }
        if (current_Tab != JOBS_TAB) {
            return;
        }
        if (--refreshIn <= 0) {
            refreshIn = REFRESH_TICKS;
            MainProxy.sendPacketToServer(
                    PacketHandler.getPacket(RequestCraftingJobs.class).setInteger(detailJobId).setTilePos(tile));
        }
    }

    public void handleJobList(List<CraftingJobInfo> jobs, List<CraftingJobs.Ended> ended, int forDetail,
            List<CraftingJob.WaitingOn> detailList) {
        Set<Integer> live = new HashSet<>();
        for (CraftingJobInfo info : jobs) {
            live.add(info.getId());
            JobRow row = findRow(info.getId());
            if (row == null) {
                jobRows.add(new JobRow(info));
            } else {
                row.info = info;
                row.ended = null;
            }
        }
        for (JobRow row : jobRows) {
            if (row.ended != null || live.contains(row.info.getId())) {
                continue;
            }
            // Gone from the live list: the server says how it ended if it was recent enough, otherwise it finished.
            row.ended = CraftingJob.End.FINISHED;
            for (CraftingJobs.Ended e : ended) {
                if (e.id == row.info.getId()) {
                    row.ended = e.end;
                    if (e.finalInfo != null) {
                        // Its state at the moment it finished, not the last refresh before that.
                        row.info = e.finalInfo;
                    }
                }
            }
            row.endedOrder = ++endedCounter;
        }
        dropOldEndedRows();
        if (forDetail == detailJobId && detailJobId != -1) {
            detail = detailList;
        }
    }

    private void dropOldEndedRows() {
        List<JobRow> endedRows = new ArrayList<>();
        for (JobRow row : jobRows) {
            if (row.ended != null) {
                endedRows.add(row);
            }
        }
        if (endedRows.size() <= MAX_ENDED_ROWS) {
            return;
        }
        endedRows.sort(Comparator.comparingLong(r -> r.endedOrder));
        jobRows.removeAll(endedRows.subList(0, endedRows.size() - MAX_ENDED_ROWS));
    }

    private JobRow findRow(int id) {
        for (JobRow row : jobRows) {
            if (row.info.getId() == id) {
                return row;
            }
        }
        return null;
    }

    /** Live jobs in the chosen order, then the ended ones, most recently ended first. */
    private List<JobRow> sortedRows() {
        List<JobRow> liveRows = new ArrayList<>();
        List<JobRow> endedRows = new ArrayList<>();
        for (JobRow row : jobRows) {
            (row.ended == null ? liveRows : endedRows).add(row);
        }
        switch (jobSort) {
            case NEWEST:
                liveRows.sort(Comparator.comparingLong(r -> r.info.getQueuedTicksAgo()));
                break;
            case IDLE:
                liveRows.sort((a, b) -> Long.compare(b.info.getIdleTicks(), a.info.getIdleTicks()));
                break;
            default:
                liveRows.sort((a, b) -> Long.compare(b.info.getQueuedTicksAgo(), a.info.getQueuedTicksAgo()));
        }
        endedRows.sort((a, b) -> Long.compare(b.endedOrder, a.endedOrder));
        liveRows.addAll(endedRows);
        return liveRows;
    }

    /**
     * What the list shows, in the chosen order. The full list puts the live requests of a group in one line, where its
     * first request in that order would be; ended requests stay a line each. An open group lists its own requests,
     * ended ones included.
     */
    private List<ListEntry> listEntries() {
        List<ListEntry> entries = new ArrayList<>();
        Map<List<Object>, ListEntry> groups = new HashMap<>();
        for (JobRow row : sortedRows()) {
            List<Object> key = groupKeyOf(row);
            if (openGroup != null) {
                if (openGroup.equals(key)) {
                    entries.add(entryOf(row));
                }
                continue;
            }
            if (key == null || row.ended != null) {
                entries.add(entryOf(row));
                continue;
            }
            ListEntry group = groups.get(key);
            if (group == null) {
                group = new ListEntry();
                groups.put(key, group);
                entries.add(group);
            }
            group.rows.add(row);
        }
        return entries;
    }

    private static ListEntry entryOf(JobRow row) {
        ListEntry entry = new ListEntry();
        entry.rows.add(row);
        return entry;
    }

    /**
     * Requests that are grouped: the same single item asked for by the same pipe. Null for a list request or one with
     * no item or requester, which are never grouped.
     */
    private static List<Object> groupKeyOf(JobRow row) {
        CraftingJobInfo info = row.info;
        ItemIdentifierStack main = info.getMainItem();
        if (main == null || info.getRequested().size() != 1 || info.getRequesterPosition() == null) {
            return null;
        }
        return Arrays.asList(main.getItem(), where(info.getRequesterPosition()));
    }

    private void openGroup(ListEntry group) {
        openGroup = groupKeyOf(group.first());
        openGroupTitle = jobName(group.first().info) + " from " + where(group.first().info.getRequesterPosition());
        pageBeforeGroup = jobPage;
        jobPage = 0;
    }

    private void closeGroup() {
        openGroup = null;
        jobPage = pageBeforeGroup;
    }

    private void showJobList() {
        detailJobId = -1;
        detail = new ArrayList<>();
        refreshIn = 0;
    }

    private void showJobDetail(int jobId) {
        detailJobId = jobId;
        detail = new ArrayList<>();
        detailPage = 0;
        refreshIn = 0; // ask for its orders now rather than in up to a second
    }

    private void turnJobPage(int by) {
        int size = detailJobId == -1 ? listEntries().size() : detail.size();
        int perPage = detailJobId == -1 ? JOB_ROWS : WAIT_ROWS;
        int pages = Math.max(1, (size + perPage - 1) / perPage);
        if (detailJobId == -1) {
            jobPage = Math.floorMod(jobPage + by, pages);
        } else {
            detailPage = Math.floorMod(detailPage + by, pages);
        }
    }

    private void confirmCancel(CraftingJobInfo info) {
        int jobId = info.getId();
        setSubGui(
                new GuiConfirmPopup(
                        "Cancel",
                        () -> MainProxy.sendPacketToServer(
                                PacketHandler.getPacket(CancelCraftingJobPacket.class).setInteger(jobId)
                                        .setTilePos(tile)),
                        "Cancel " + jobName(info) + "?",
                        "Stops " + info.getOpenCrafts()
                                + " craft(s) and "
                                + info.getOpenDeliveries()
                                + " delivery(ies).",
                        "Items already moving will still arrive.",
                        "This can't be undone."));
    }

    private static String jobName(CraftingJobInfo info) {
        ItemIdentifierStack main = info.getMainItem();
        String name = main == null ? "Request #" + info.getId() : main.getFriendlyName();
        int more = info.getRequested().size() - 1;
        return more > 0 ? name + " +" + more + " more" : name;
    }

    /** Ticks as "45s", "14m" or "2h5m". */
    private static String age(long ticks) {
        long seconds = Math.max(0, ticks / 20);
        if (seconds < 60) {
            return seconds + "s";
        }
        long minutes = seconds / 60;
        if (minutes < 60) {
            return minutes + "m";
        }
        return (minutes / 60) + "h" + (minutes % 60) + "m";
    }

    private static String where(LPPosition position) {
        return position == null ? "?" : position.getX() + ", " + position.getY() + ", " + position.getZ();
    }

    private void renderItem(ItemIdentifierStack stack, int x, int y) {
        if (stack == null) {
            return;
        }
        GL11.glEnable(GL12.GL_RESCALE_NORMAL);
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 240, 240);
        GL11.glEnable(GL11.GL_LIGHTING);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        RenderHelper.enableGUIStandardItemLighting();
        GuiScreen.itemRender
                .renderItemAndEffectIntoGUI(fontRendererObj, getMC().renderEngine, stack.makeNormalStack(), x, y);
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GuiScreen.itemRender.zLevel = 0.0F;
    }

    /** Whether the mouse is on the request shown at the top of the detail view, which collapses it when clicked. */
    private boolean isOverDetailHeader(int mouseX, int mouseY) {
        int x = guiLeft + 10;
        int top = guiTop + 40;
        return detailJobId != -1 && mouseX >= x
                && mouseX < x + rowWidth()
                && mouseY >= top
                && mouseY < top + JOB_ROW_HEIGHT;
    }

    /** Width of a request row, leaving room on the right for its cancel button. */
    private int rowWidth() {
        return xSize - 34;
    }

    private void drawJobRow(JobRow row, int x, int y, boolean hovered) {
        if (hovered) {
            drawRect(x, y, x + rowWidth(), y + JOB_ROW_HEIGHT - 1, Color.LIGHTER_GREY);
        }
        CraftingJobInfo info = row.info;
        renderItem(info.getMainItem(), x + 1, y + 2);
        int textColor = row.ended != null ? 0x909090 : 0x404040;
        // Crafted over the whole request, right-aligned on the name's line, like the per-item counts in the detail
        // view.
        int nameWidth = rowWidth() - 22;
        if (info.getCraftedRequired() > 0) {
            String crafted = info.getCraftedDone() + "/" + info.getCraftedRequired() + " crafted";
            int craftedWidth = fontRendererObj.getStringWidth(crafted);
            fontRendererObj.drawString(crafted, x + rowWidth() - 2 - craftedWidth, y + 1, textColor);
            nameWidth -= craftedWidth + 6;
        }
        fontRendererObj.drawString(
                StringUtils.getWithMaxWidth(jobName(info), nameWidth, fontRendererObj),
                x + 20,
                y + 1,
                textColor);
        String status;
        int statusColor = textColor;
        if (row.ended != null) {
            status = row.ended == CraftingJob.End.CANCELLED ? "Cancelled" : "Done";
        } else {
            status = age(info.getQueuedTicksAgo()) + " ago | idle "
                    + age(info.getIdleTicks())
                    + " | "
                    + info.getSent()
                    + "/"
                    + info.getTotal();
            if (info.isReplanShort()) {
                status = "SHORT | " + status;
            }
            if (info.isReplanShort() || info.getIdleTicks() >= STALLED_TICKS) {
                statusColor = 0xAA0000;
            }
        }
        fontRendererObj.drawString(
                StringUtils.getWithMaxWidth(status, rowWidth() - 22, fontRendererObj),
                x + 20,
                y + 10,
                statusColor);
    }

    /**
     * A group of requests as one line: how many there are, who asked, the oldest of them and the longest any has gone
     * without progress (red past the stall time, like a single request, so a stuck one still shows), and sent and
     * crafted added up.
     */
    private void drawGroupRow(ListEntry group, int x, int y, boolean hovered) {
        if (hovered) {
            drawRect(x, y, x + rowWidth(), y + JOB_ROW_HEIGHT - 1, Color.LIGHTER_GREY);
        }
        CraftingJobInfo first = group.first().info;
        renderItem(first.getMainItem(), x + 1, y + 2);
        long oldest = 0;
        long mostIdle = 0;
        long sent = 0;
        long total = 0;
        long craftedDone = 0;
        long craftedRequired = 0;
        boolean shortAny = false;
        for (JobRow row : group.rows) {
            CraftingJobInfo info = row.info;
            oldest = Math.max(oldest, info.getQueuedTicksAgo());
            mostIdle = Math.max(mostIdle, info.getIdleTicks());
            sent += info.getSent();
            total += info.getTotal();
            craftedDone += info.getCraftedDone();
            craftedRequired += info.getCraftedRequired();
            shortAny |= info.isReplanShort();
        }
        int textColor = 0x404040;
        int nameWidth = rowWidth() - 22;
        if (craftedRequired > 0) {
            String crafted = craftedDone + "/" + craftedRequired + " crafted";
            int craftedWidth = fontRendererObj.getStringWidth(crafted);
            fontRendererObj.drawString(crafted, x + rowWidth() - 2 - craftedWidth, y + 1, textColor);
            nameWidth -= craftedWidth + 6;
        }
        String name = group.rows.size() + "x " + jobName(first) + " from " + where(first.getRequesterPosition());
        fontRendererObj
                .drawString(StringUtils.getWithMaxWidth(name, nameWidth, fontRendererObj), x + 20, y + 1, textColor);
        String status = "oldest " + age(oldest) + " | most idle " + age(mostIdle) + " | " + sent + "/" + total;
        if (shortAny) {
            status = "SHORT | " + status;
        }
        int statusColor = shortAny || mostIdle >= STALLED_TICKS ? 0xAA0000 : textColor;
        fontRendererObj.drawString(
                StringUtils.getWithMaxWidth(status, rowWidth() - 22, fontRendererObj),
                x + 20,
                y + 10,
                statusColor);
    }

    private void drawJobsTab(int mouseX, int mouseY) {
        int x = guiLeft + 10;
        int top = guiTop + 40;
        if (detailJobId == -1) {
            List<ListEntry> entries = listEntries();
            if (entries.isEmpty() && openGroup != null) {
                // Every request of the group has gone: back to the full list.
                closeGroup();
                entries = listEntries();
            }
            if (entries.isEmpty()) {
                String empty = "No crafting requests on this network.";
                fontRendererObj
                        .drawString(empty, xCenter - fontRendererObj.getStringWidth(empty) / 2, top + 20, 0x404040);
                return;
            }
            int pages = Math.max(1, (entries.size() + JOB_ROWS - 1) / JOB_ROWS);
            jobPage = Math.min(jobPage, pages - 1);
            for (int i = 0; i < JOB_ROWS; i++) {
                int index = jobPage * JOB_ROWS + i;
                if (index >= entries.size()) {
                    break;
                }
                int y = top + i * JOB_ROW_HEIGHT;
                boolean hovered = mouseX >= x && mouseX < x + rowWidth() && mouseY >= y && mouseY < y + JOB_ROW_HEIGHT;
                ListEntry entry = entries.get(index);
                if (entry.isGroup()) {
                    drawGroupRow(entry, x, y, hovered && !hasSubGui());
                } else {
                    drawJobRow(entry.first(), x, y, hovered && !hasSubGui());
                }
            }
            drawPageNumber(jobPage, pages);
            return;
        }
        JobRow row = findRow(detailJobId);
        if (row == null) {
            showJobList();
            return;
        }
        drawJobRow(row, x, top, isOverDetailHeader(mouseX, mouseY) && !hasSubGui());
        drawRect(x, top + JOB_ROW_HEIGHT + 1, x + xSize - 20, top + JOB_ROW_HEIGHT + 2, Color.DARKER_GREY);
        int waitTop = top + JOB_ROW_HEIGHT + 4;
        if (row.ended != null || detail.isEmpty()) {
            String none = row.ended != null ? "This job has ended." : "Waiting for the server...";
            fontRendererObj.drawString(none, x + 2, waitTop + 4, 0x404040);
            return;
        }
        int pages = Math.max(1, (detail.size() + WAIT_ROWS - 1) / WAIT_ROWS);
        detailPage = Math.min(detailPage, pages - 1);
        for (int i = 0; i < WAIT_ROWS; i++) {
            int index = detailPage * WAIT_ROWS + i;
            if (index >= detail.size()) {
                break;
            }
            CraftingJob.WaitingOn waiting = detail.get(index);
            int y = waitTop + i * WAIT_ROW_HEIGHT;
            renderItem(waiting.getItem(), x + 1, y + 1);
            int textWidth = xSize - 40;
            // Progress on the right of the first line, the item name in what is left of it.
            String progress = waiting.getDone() + "/"
                    + waiting.getRequired()
                    + (waiting.getType() == ResourceType.CRAFTING ? " crafted" : " delivered");
            int progressWidth = fontRendererObj.getStringWidth(progress);
            fontRendererObj.drawString(progress, x + 20 + textWidth - progressWidth, y, 0x404040);
            String what = waiting.getItem() == null ? "?" : waiting.getItem().getItem().getFriendlyName();
            fontRendererObj.drawString(
                    StringUtils.getWithMaxWidth(what, textWidth - progressWidth - 6, fontRendererObj),
                    x + 20,
                    y,
                    0x404040);
            String owner = waiting.getType() == ResourceType.CRAFTING ? "Crafter"
                    : waiting.getType() == ResourceType.PROVIDER ? "Provider" : "Surplus";
            String line = owner + " " + where(waiting.getPosition()) + " | idle " + age(waiting.getIdleTicks());
            int color = waiting.getIdleTicks() >= STALLED_TICKS ? 0xAA0000 : 0x606060;
            fontRendererObj
                    .drawString(StringUtils.getWithMaxWidth(line, textWidth, fontRendererObj), x + 20, y + 9, color);
        }
        drawPageNumber(detailPage, pages);
    }

    private void drawPageNumber(int page, int pages) {
        String text = (page + 1) + "/" + pages;
        fontRendererObj.drawString(
                text,
                guiLeft + xSize - 35 - fontRendererObj.getStringWidth(text) / 2,
                guiTop + 206,
                0x404040);
    }

    @Override
    protected void drawGuiContainerBackgroundLayer(float f, int mouse_x, int mouse_y) {
        GL11.glColor4d(1.0D, 1.0D, 1.0D, 1.0D);
        for (int i = 0; i < TAB_COUNT; i++) {
            GuiGraphics.drawGuiBackGround(
                    mc,
                    guiLeft + (25 * i) + 2,
                    guiTop - 2,
                    guiLeft + 27 + (25 * i),
                    guiTop + 35,
                    zLevel,
                    false,
                    true,
                    true,
                    false,
                    true);
        }
        GuiGraphics.drawGuiBackGround(mc, guiLeft, guiTop + 20, right, bottom, zLevel, true);
        GuiGraphics.drawGuiBackGround(
                mc,
                guiLeft + (25 * current_Tab) + 2,
                guiTop - 2,
                guiLeft + 27 + (25 * current_Tab),
                guiTop + 38,
                zLevel,
                true,
                true,
                true,
                false,
                true);

        // First Tab
        GuiGraphics.drawStatsBackground(mc, guiLeft + 6, guiTop + 3);

        // Second Tab
        GL11.glEnable(GL12.GL_RESCALE_NORMAL);
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 240, 240);
        GL11.glEnable(GL11.GL_LIGHTING);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        RenderHelper.enableGUIStandardItemLighting();
        ItemStack stack = new ItemStack(Blocks.crafting_table, 0);
        GuiScreen.itemRender
                .renderItemAndEffectIntoGUI(fontRendererObj, getMC().renderEngine, stack, guiLeft + 31, guiTop + 3);
        // Third Tab
        GuiScreen.itemRender.renderItemAndEffectIntoGUI(
                fontRendererObj,
                getMC().renderEngine,
                requestsTabIcon(),
                guiLeft + 56,
                guiTop + 3);
        // Fourth Tab
        GuiScreen.itemRender.renderItemAndEffectIntoGUI(
                fontRendererObj,
                getMC().renderEngine,
                CRAFTERS_TAB_ICON,
                guiLeft + 81,
                guiTop + 3);
        // Fifth Tab
        GuiScreen.itemRender.renderItemAndEffectIntoGUI(
                fontRendererObj,
                getMC().renderEngine,
                OVERFLOW_TAB_ICON,
                guiLeft + 106,
                guiTop + 3);
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GuiScreen.itemRender.zLevel = 0.0F;

        if (current_Tab == 0) {
            itemDisplay_1.renderItemArea(zLevel);
            itemDisplay_1.renderPageNumber(right - 40, guiTop + 28);
            if (itemDisplay_1.getSelectedItem() != null) {
                TrackingTask task = null;
                for (TrackingTask taskLoop : tile.tasks) {
                    if (taskLoop.item == itemDisplay_1.getSelectedItem().getItem()) {
                        task = taskLoop;
                        break;
                    }
                }
                if (task != null) {
                    GuiGraphics.drawSlotBackground(mc, guiLeft + 10, guiTop + 99);
                    GL11.glEnable(GL12.GL_RESCALE_NORMAL);
                    OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 240, 240);
                    GL11.glEnable(GL11.GL_LIGHTING);
                    GL11.glEnable(GL11.GL_DEPTH_TEST);
                    RenderHelper.enableGUIStandardItemLighting();
                    GuiScreen.itemRender.renderItemAndEffectIntoGUI(
                            fontRendererObj,
                            getMC().renderEngine,
                            task.item.makeNormalStack(1),
                            guiLeft + 11,
                            guiTop + 100);
                    GL11.glDisable(GL11.GL_LIGHTING);
                    GL11.glDisable(GL11.GL_DEPTH_TEST);
                    GuiScreen.itemRender.zLevel = 0.0F;
                    mc.fontRenderer.drawString(
                            StringUtils.getWithMaxWidth(task.item.getFriendlyName(), xSize - 44, fontRendererObj),
                            guiLeft + 32,
                            guiTop + 104,
                            Color.getValue(Color.DARKER_GREY),
                            false);

                    int xOrigo = xCenter - 68;
                    int yOrigo = yCenter + 90;
                    drawLine(xOrigo, yOrigo, xOrigo + 150, yOrigo, Color.DARKER_GREY);
                    drawLine(xOrigo, yOrigo, xOrigo, yOrigo - 80, Color.DARKER_GREY);
                    for (int k = -4; k < 5; k++) {
                        int begin = -4;
                        if (k == -4) {
                            begin = -1;
                        }
                        if (k == 0) {
                            begin = -1;
                        }
                        if (k == 4) {
                            begin = -1;
                        }
                        drawLine(
                                xOrigo + begin,
                                yCenter + 50 + k * 10,
                                xOrigo + 5,
                                yCenter + 50 + k * 10,
                                Color.DARKER_GREY);
                    }
                    for (int k = 0; k < 16; k++) {
                        drawLine(xOrigo + k * 10, yOrigo - 4, xOrigo + k * 10, yOrigo + 4, Color.DARKER_GREY);
                    }

                    int time_left = 15 + move_left * 15;
                    int time_right = move_left * 15;

                    String right = "";
                    String left = "";
                    if (time_right == 0) {
                        right = "Now";
                    } else {
                        if (time_right / 60 != 0) {
                            right += (time_right / 60) + "h";
                        }
                        if (time_right % 60 != 0) {
                            right += (time_right % 60) + "min";
                        }
                    }
                    if (time_left / 60 != 0) {
                        left += (time_left / 60) + "h";
                    }
                    if (time_left % 60 != 0) {
                        left += (time_left % 60) + "min";
                    }

                    fontRendererObj.drawString(left, xOrigo - 12, yOrigo + 6, 0x404040);
                    fontRendererObj.drawString(
                            right,
                            xOrigo + 153 - fontRendererObj.getStringWidth(right),
                            yOrigo + 6,
                            0x404040);

                    long[] data = new long[task.amountRecorded.length];
                    int pos = 0;
                    for (int i = task.arrayPos - 1; i >= 0; i--) {
                        data[pos++] = task.amountRecorded[i];
                    }
                    for (int i = task.amountRecorded.length - 1; i >= task.arrayPos; i--) {
                        data[pos++] = task.amountRecorded[i];
                    }

                    long lowest = Long.MAX_VALUE;
                    long highest = Long.MIN_VALUE;
                    int first = (15 * move_left);

                    for (int i = first; i <= first + 15 && i < data.length; i++) {
                        long point = data[i];
                        if (point > highest) {
                            highest = point;
                        }
                        if (point < lowest) {
                            lowest = point;
                        }
                    }

                    double averagey = ((double) highest + lowest) / 2;

                    fontRendererObj.drawString(
                            StringUtils.getFormatedStackSize(highest, false),
                            xOrigo - 1
                                    - fontRendererObj.getStringWidth(StringUtils.getFormatedStackSize(highest, false)),
                            guiTop + 117,
                            0x404040);
                    fontRendererObj.drawString(
                            StringUtils.getFormatedStackSize((long) averagey, false),
                            xOrigo - 1
                                    - fontRendererObj
                                            .getStringWidth(StringUtils.getFormatedStackSize((long) averagey, false)),
                            yCenter + 46,
                            0x404040);
                    fontRendererObj.drawString(
                            StringUtils.getFormatedStackSize(lowest, false),
                            xOrigo - 1
                                    - fontRendererObj.getStringWidth(StringUtils.getFormatedStackSize(lowest, false)),
                            bottom - 23,
                            0x404040);

                    float yScale = 80F / Math.max(highest - lowest, 0.5F);
                    int x = xOrigo + 150;
                    double yOff = data[first] - averagey;
                    int y = (yOrigo - 80 / 2) - (int) (yOff * yScale);

                    for (int i = first + 1; i < data.length; i++) {
                        long point = data[i];
                        int x1 = x - 10;
                        // Stop at the graph's own y axis. This used to test the window's left edge, which only
                        // happened to sit at the axis while the table was 180 wide.
                        if (x1 < xOrigo) {
                            break;
                        }
                        yOff = point - averagey;
                        int y1 = (yOrigo - 80 / 2) - (int) (yOff * yScale);

                        drawLine(x1, y1, x, y, Color.RED);
                        drawRect(x - 1, y - 1, x + 2, y + 2, Color.BLACK);

                        x = x1;
                        y = y1;
                    }
                    drawRect(x - 1, y - 1, x + 2, y + 2, Color.BLACK);
                }
            }
        } else if (current_Tab == 1) {
            itemDisplay_2.renderItemArea(zLevel);
            itemDisplay_2.renderPageNumber(right - 50, guiTop + 66);
        } else if (current_Tab == JOBS_TAB) {
            drawJobsTab(mouse_x, mouse_y);
        } else if (current_Tab == CRAFTERS_TAB) {
            drawCraftersTab(mouse_x, mouse_y);
        } else if (current_Tab == OVERFLOW_TAB) {
            drawOverflowTab(mouse_x, mouse_y);
        }

        super.drawGuiContainerBackgroundLayer(f, mouse_x, mouse_y);
    }

    @Override
    protected void keyTyped(char c, int i) {
        if (current_Tab == 0) {
            if (i == 201) { // PgUp
                itemDisplay_1.prevPage();
            } else if (i == 209) { // PgDn
                itemDisplay_1.nextPage();
            } else {
                super.keyTyped(c, i);
            }
        } else if (current_Tab == 1) {
            if (i == 201) { // PgUp
                itemDisplay_2.prevPage();
            } else if (i == 209) { // PgDn
                itemDisplay_2.nextPage();
            } else {
                super.keyTyped(c, i);
            }
        } else if (current_Tab == JOBS_TAB) {
            if (i == 201) { // PgUp
                turnJobPage(-1);
            } else if (i == 209) { // PgDn
                turnJobPage(1);
            } else {
                super.keyTyped(c, i);
            }
        } else if (current_Tab == CRAFTERS_TAB) {
            if (crafterSearch.isFocused() && i != Keyboard.KEY_ESCAPE) {
                if (i == Keyboard.KEY_RETURN || i == Keyboard.KEY_NUMPADENTER) {
                    crafterSearch.setFocused(false);
                } else if (crafterSearch.textboxKeyTyped(c, i)) {
                    crafterPage = 0;
                    filterCrafters();
                }
            } else if (i == 201) { // PgUp
                turnCrafterPage(-1);
            } else if (i == 209) { // PgDn
                turnCrafterPage(1);
            } else {
                super.keyTyped(c, i);
            }
        } else if (current_Tab == OVERFLOW_TAB) {
            if (i == 201) { // PgUp
                turnOverflowPage(-1);
            } else if (i == 209) { // PgDn
                turnOverflowPage(1);
            } else {
                super.keyTyped(c, i);
            }
        } else {
            super.keyTyped(c, i);
        }
    }

    @Override
    protected void mouseClicked(int par1, int par2, int par3) {
        if (par3 == 0 && par1 > guiLeft && par1 < guiLeft + 220 && par2 > guiTop && par2 < guiTop + 20) {
            par1 -= guiLeft + 3;
            int tab = Math.max(0, Math.min(par1 / 25, TAB_COUNT - 1));
            if (tab == JOBS_TAB && current_Tab != JOBS_TAB) {
                refreshIn = 0; // fetch straight away on opening the tab
            }
            if (tab == CRAFTERS_TAB && current_Tab != CRAFTERS_TAB) {
                crafterRefreshIn = 0;
            }
            if (tab == OVERFLOW_TAB && current_Tab != OVERFLOW_TAB) {
                overflowRefreshIn = 0;
            }
            current_Tab = tab;
        } else {
            if (current_Tab == 0) {
                itemDisplay_1.handleClick(par1, par2, par3);
            } else if (current_Tab == 1) {
                itemDisplay_2.handleClick(par1, par2, par3);
            } else if (current_Tab == JOBS_TAB && par3 == 0 && detailJobId == -1) {
                int index = jobRowAt(par1, par2);
                if (index >= 0) {
                    ListEntry entry = listEntries().get(index);
                    if (entry.isGroup()) {
                        openGroup(entry);
                    } else {
                        showJobDetail(entry.first().info.getId());
                    }
                }
            } else if (current_Tab == JOBS_TAB && par3 == 0 && isOverDetailHeader(par1, par2)) {
                // Clicking the request again collapses it, the same as Back.
                showJobList();
            } else if (current_Tab == CRAFTERS_TAB) {
                crafterSearch.mouseClicked(par1, par2, par3);
                CrafterRow row = par3 == 0 && !hasSubGui() ? crafterRowAt(par1, par2) : null;
                if (row != null) {
                    locate(row);
                }
            } else if (current_Tab == OVERFLOW_TAB && par3 == 0 && !hasSubGui()) {
                OverflowFluids.Entry open = openOverflowEntry();
                if (open == null) {
                    OverflowFluids.Entry entry = overflowRowAt(par1, par2);
                    if (entry != null) {
                        openOverflowFluid(entry);
                    }
                } else if (isOverOverflowHeader(par1, par2)) {
                    // Clicking the fluid again collapses it, the same as Back.
                    closeOverflowFluid();
                } else {
                    OverflowFluids.Source source = sourceRowAt(open, par1, par2);
                    if (source != null) {
                        locateOverflowSource(source);
                    }
                }
            }
            super.mouseClicked(par1, par2, par3);
        }
    }

    /** The index into {@link #listEntries()} of the line under the mouse, or -1. Excludes the cancel buttons. */
    private int jobRowAt(int mouseX, int mouseY) {
        int x = guiLeft + 10;
        int top = guiTop + 40;
        if (mouseX < x || mouseX >= x + rowWidth() || mouseY < top || mouseY >= top + JOB_ROWS * JOB_ROW_HEIGHT) {
            return -1;
        }
        int index = jobPage * JOB_ROWS + (mouseY - top) / JOB_ROW_HEIGHT;
        return index < listEntries().size() ? index : -1;
    }

    @Override
    protected void drawGuiContainerForegroundLayer(int par1, int par2) {
        super.drawGuiContainerForegroundLayer(par1, par2);
        if (current_Tab == 0) {
            mc.fontRenderer.drawString(
                    StringUtils.translate(PREFIX + "amount"),
                    10,
                    28,
                    Color.getValue(Color.DARKER_GREY),
                    false);
        } else if (current_Tab == 1) {
            mc.fontRenderer.drawString(
                    StringUtils.translate(PREFIX + "crafting"),
                    10,
                    28,
                    Color.getValue(Color.DARKER_GREY),
                    false);
            GuiGraphics.displayItemToolTip(itemDisplay_2.getToolTip(), this, zLevel, guiLeft, guiTop);
        } else if (current_Tab == JOBS_TAB) {
            String title = detailJobId != -1 ? "Request #" + detailJobId + " is waiting on:"
                    : openGroup != null ? openGroupTitle : StringUtils.translate(PREFIX + "jobs");
            // Room left of the sort button.
            title = StringUtils.getWithMaxWidth(title, xSize - 90, mc.fontRenderer);
            mc.fontRenderer.drawString(title, 10, 28, Color.getValue(Color.DARKER_GREY), false);
        } else if (current_Tab == CRAFTERS_TAB) {
            mc.fontRenderer.drawString(
                    StringUtils.translate(PREFIX + "crafters"),
                    10,
                    28,
                    Color.getValue(Color.DARKER_GREY),
                    false);
            drawCrafterTooltip(par1, par2);
        } else if (current_Tab == OVERFLOW_TAB) {
            mc.fontRenderer.drawString(
                    StringUtils.translate(PREFIX + "overflow"),
                    10,
                    28,
                    Color.getValue(Color.DARKER_GREY),
                    false);
            drawOverflowTooltip(par1, par2);
        }
    }

    @Override
    protected void checkButtons() {
        super.checkButtons();
        for (GuiButton button : (List<GuiButton>) buttonList) {
            if (TAB_BUTTON_1.contains(button)) {
                button.visible = current_Tab == 0;
                if (button.displayString.equals("Remove")) {
                    button.enabled = itemDisplay_1.getSelectedItem() != null;
                }
            }
            if (TAB_BUTTON_1_2.contains(button)) {
                button.visible = current_Tab == 0 && itemDisplay_1.getSelectedItem() != null;
            }
            if (TAB_BUTTON_2.contains(button)) {
                button.visible = current_Tab == 1;
            }
        }
        if (detailCancelButton == null) {
            return; // not initialised yet
        }
        for (GuiButton button : TAB_BUTTON_4) {
            button.visible = current_Tab == CRAFTERS_TAB;
        }
        boolean overflowTab = current_Tab == OVERFLOW_TAB;
        for (GuiButton button : TAB_BUTTON_5) {
            button.visible = overflowTab;
        }
        OverflowFluids.Entry openFluid = overflowTab ? openOverflowEntry() : null;
        overflowClearButton.visible = overflowTab && openFluid == null;
        overflowClearButton.enabled = !overflow.isEmpty();
        overflowBackButton.visible = openFluid != null;
        overflowLocateSinkButton.visible = openFluid != null;
        for (int i = 0; i < OVERFLOW_ROWS; i++) {
            // While a fluid is open only the first one shows, on its header line, and removes the whole fluid.
            overflowRemoveButtons[i].visible = overflowTab
                    && (openFluid != null ? i == 0 : overflowPage * OVERFLOW_ROWS + i < overflow.size());
        }
        for (int i = 0; i < SOURCE_ROWS; i++) {
            sourceRemoveButtons[i].visible = openFluid != null
                    && sourcePage * SOURCE_ROWS + i < openFluid.sources.size();
        }
        boolean jobsTab = current_Tab == JOBS_TAB;
        boolean listView = jobsTab && detailJobId == -1;
        for (GuiButton button : TAB_BUTTON_3_LIST) {
            button.visible = listView;
        }
        for (GuiButton button : TAB_BUTTON_3_DETAIL) {
            button.visible = jobsTab && !listView;
        }
        for (GuiButton button : TAB_BUTTON_3_PAGES) {
            button.visible = jobsTab;
        }
        groupBackButton.visible = listView && openGroup != null;
        JobRow detailRow = findRow(detailJobId);
        detailCancelButton.enabled = detailRow != null && detailRow.ended == null;
        List<ListEntry> entries = listView ? listEntries() : null;
        for (int i = 0; i < JOB_ROWS; i++) {
            int index = jobPage * JOB_ROWS + i;
            // Only live single requests can be cancelled; ended rows and groups stay listed without a button.
            jobCancelButtons[i].visible = listView && index < entries.size()
                    && !entries.get(index).isGroup()
                    && entries.get(index).first().ended == null;
        }
    }

    public void handlePacket_1(List<ItemIdentifierStack> identList) {
        if (hasSubGui() && getSubGui() instanceof GuiAddTracking) {
            ((GuiAddTracking) getSubGui()).handlePacket(identList);
        } else if (!hasSubGui()) {
            GuiAddTracking sub = new GuiAddTracking(tile);
            setSubGui(sub);
            sub.handlePacket(identList);
        }
    }

    public void handlePacket_2(List<ItemIdentifierStack> identList) {
        itemDisplay_2.setItemList(identList);
    }
}
