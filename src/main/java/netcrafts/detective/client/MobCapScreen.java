package netcrafts.detective.client;

import com.thecsdev.common.math.Point2d;
import com.thecsdev.common.math.UDim2;
import com.thecsdev.commonmc.api.client.gui.TElement;
import com.thecsdev.commonmc.api.client.gui.label.TLabelElement;
import com.thecsdev.commonmc.api.client.gui.panel.TPanelElement;
import com.thecsdev.commonmc.api.client.gui.screen.TScreenPlus;
import com.thecsdev.commonmc.api.client.gui.tooltip.TTooltip;
import com.thecsdev.commonmc.api.client.gui.util.TInputContext;
import com.thecsdev.commonmc.api.client.gui.widget.TButtonWidget;
import com.thecsdev.commonmc.api.client.gui.widget.TCheckboxWidget;
import com.thecsdev.commonmc.api.client.gui.widget.TClickableWidget;
import com.thecsdev.commonmc.api.client.gui.widget.TDropdownWidget;
import com.thecsdev.commonmc.api.client.gui.widget.TScrollBarWidget;
import com.thecsdev.commonmc.api.client.gui.widget.text.TTextFieldWidget;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.MobCategory;
import netcrafts.detective.network.MobCapNetworking;
import netcrafts.detective.network.MobQueryNetworking;
import netcrafts.detective.network.EntitySummaryNetworking;
import netcrafts.detective.network.ProfileNetworking;
import netcrafts.detective.network.AvailableTypeNetworking;
import netcrafts.detective.network.EntityLocateNetworking;
import netcrafts.detective.network.HotspotNetworking;
import netcrafts.detective.network.ItemNetworking;
import netcrafts.detective.network.ChunkLoaderNetworking;
import netcrafts.detective.query.ChunkLoaderQuery.LoaderType;
import netcrafts.detective.query.EntityProfiler;
import netcrafts.detective.query.EntitySummaryOptions;
import netcrafts.detective.query.EntityLocateOptions;
import netcrafts.detective.query.MobQueryOptions;
import netcrafts.detective.query.ProfileOptions;
import netcrafts.detective.query.ProfileRate;
import netcrafts.detective.query.ItemQueryOptions;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.HashSet;
import java.util.Set;

public final class MobCapScreen extends TScreenPlus {
    private static final List<String> CATEGORIES = Arrays.stream(MobCategory.values())
            .filter(category -> category != MobCategory.MISC).map(MobCategory::getName).toList();
    private static final long CLOCK_ORIGIN = System.nanoTime();
    private static long nextRequestId;
    private static MobCapScreen active;
    private final RefreshScheduler scheduler = new RefreshScheduler();
    private final RefreshScheduler typesScheduler = new RefreshScheduler();
    private final AvailableTypeAccumulator availableTypePages = new AvailableTypeAccumulator();
    private List<AvailableTypeNetworking.Entry> availableTypes = List.of();
    private @Nullable TypeFilters typesFilters;
    private long typesRequestId;
    private boolean typesPending;
    private int typesWaitTicks;
    private boolean entityTab;
    private boolean itemTab;
    private boolean chunkTab;
    private ChunkLoaderNetworking.Filter chunkFilter = ChunkLoaderNetworking.Filter.ALL;
    private boolean chunkHasMobs = true;
    private @Nullable ViewState chunkView;
    private @Nullable ChunkLoaderNetworking.Response lastChunks;
    private boolean itemLocateMode;
    private String itemLocateType = "";
    private @Nullable ViewState itemView;
    private @Nullable ViewState itemLocateView;
    private @Nullable ItemNetworking.Response lastItems;
    private @Nullable Component itemTypesMessage;
    private @Nullable TDropdownWidget<Choice<String>> itemTypeDropdown;
    private @Nullable TLabelElement itemTypesLabel;
    private boolean profileMode;
    private boolean locateMode;
    private boolean hotspotTab;
    private long hotspotRequestId;
    private boolean hotspotPending;
    private boolean hotspotRunning;
    private int hotspotAckTicks;
    private Point2d hotspotScroll = Point2d.ZERO;
    private @Nullable List<HotspotAccumulator.Chunk> hotspotResult;
    private final HotspotAccumulator hotspotPages = new HotspotAccumulator();
    private final Set<Integer> expandedHotspots = new HashSet<>();
    private @Nullable Component hotspotMessage;
    private @Nullable TButtonWidget hotspotStartButton;
    private @Nullable TButtonWidget hotspotFallback;
    private String locateType = "";
    private boolean locateBlockOnly;
    private @Nullable EntityProfiler.DashboardKind locateTickKind;
    private @Nullable EntityLocateNetworking.Origin locateOrigin;
    private @Nullable Component locateTypesMessage;
    private @Nullable TDropdownWidget<Choice<LocateType>> locateTypeDropdown;
    private @Nullable TLabelElement locateTypesLabel;
    private @Nullable ViewState locateView;
    private MobQueryOptions.Scope profileScope = MobQueryOptions.Scope.ALL;
    private String profileTicks = "100";
    private String profileRange = "";
    private String profilePlayer = "";
    private long profileRequestId;
    private boolean profilePending;
    private boolean profileRunning;
    private int profileAckTicks;
    private Point2d profileScroll = Point2d.ZERO;
    private @Nullable ProfileOptions startedProfile;
    private String startedProfilePlayer = "";
    private @Nullable EntityLocateNetworking.Origin startedProfileOrigin;
    private @Nullable ProfileNetworking.Response profileResult;
    private @Nullable Component profileMessage;
    private @Nullable TButtonWidget profileStartButton;
    private @Nullable TButtonWidget profileFallback;
    private ProfileTable.Column profileSortColumn = ProfileTable.Column.MSPT;
    private boolean profileSortAscending;
    private int category = -1;
    private MobQueryOptions.Scope scope = MobQueryOptions.Scope.ALL;
    private boolean lazy;
    private boolean persistent;
    private boolean detail;
    private String range = "0";
    private TPanelElement page;
    private TPanelElement results;
    private TScrollBarWidget scrollbar;
    private @Nullable TScrollBarWidget horizontalScrollbar;
    private TButtonWidget fallback;
    private @Nullable TTextFieldWidget rangeField;
    private long requestId;
    private int waitingTicks;
    private boolean refreshOnOpen = true;
    private Point2d savedScroll = Point2d.ZERO;
    private @Nullable Component lastMessage;
    private @Nullable MobCapNetworking.Response lastCap;
    private @Nullable MobQueryNetworking.Response lastMobs;
    private @Nullable ViewState mobView;
    private @Nullable ViewState entityView;

    private record ViewState(int category, MobQueryOptions.Scope scope, boolean lazy, boolean persistent,
                             boolean detail, String range, Point2d scroll, @Nullable Component message,
                             @Nullable MobCapNetworking.Response cap, @Nullable MobQueryNetworking.Response results,
                             @Nullable ItemNetworking.Response items, @Nullable ChunkLoaderNetworking.Response chunks, boolean pending,
                             @Nullable EntityLocateNetworking.Origin origin) {}

    private record Choice<T>(T value, Component label) implements TDropdownWidget.Entry {
        @Override public Component getDisplayName() { return label; }
    }

    static class ProfileLinkWidget extends TClickableWidget {
        private boolean primaryPressed;

        @Override
        public boolean inputCallback(TInputContext.InputDiscoveryPhase phase, TInputContext input) {
            if (phase == TInputContext.InputDiscoveryPhase.MAIN && isFocusable()
                    && input.getMouseButton() != null && input.getMouseButton() == 0) {
                if (input.getInputType() == TInputContext.InputType.MOUSE_PRESS) {
                    primaryPressed = true;
                    return true;
                }
                if (input.getInputType() == TInputContext.InputType.MOUSE_RELEASE && primaryPressed) {
                    primaryPressed = false;
                    if (isHovered()) click();
                    return true;
                }
            }
            return super.inputCallback(phase, input);
        }

        @Override
        protected void focusLostCallback() {
            primaryPressed = false;
            super.focusLostCallback();
        }
    }

    private record LocateType(String id, boolean blockEntity, @Nullable EntityProfiler.DashboardKind tickKind) {}

    private record TypeFilters(boolean items, MobQueryOptions.Scope scope, int range, boolean lazy,
                               @Nullable EntityLocateNetworking.Origin origin) {}

    private MobCapScreen() {
        super(Component.translatable("entity-detective.dashboard.title"));
    }

    public static void registerReceiver() {
        ClientPlayNetworking.registerGlobalReceiver(MobCapNetworking.Response.TYPE, (response, context) -> {
            if (isWaiting(response.id())) active.showCap(response);
        });
        ClientPlayNetworking.registerGlobalReceiver(MobQueryNetworking.Response.TYPE, (response, context) -> {
            if (isWaiting(response.id())) active.showMobs(response);
        });
        ClientPlayNetworking.registerGlobalReceiver(EntitySummaryNetworking.Response.TYPE, (response, context) -> {
            if (isWaiting(response.result().id())) active.showMobs(response.result());
        });
        ClientPlayNetworking.registerGlobalReceiver(EntityLocateNetworking.Response.TYPE, (response, context) -> {
            if (isWaiting(response.result().id())) active.showMobs(response.result());
        });
        ClientPlayNetworking.registerGlobalReceiver(EntityLocateNetworking.ScheduledResponse.TYPE, (response, context) -> {
            if (isWaiting(response.id())) active.handleScheduledLocate(response);
        });
        ClientPlayNetworking.registerGlobalReceiver(ItemNetworking.Response.TYPE, (response, context) -> {
            if (isWaiting(response.id()) && active.itemTab) active.showItems(response);
        });
        ClientPlayNetworking.registerGlobalReceiver(ChunkLoaderNetworking.Response.TYPE, (response, context) -> {
            if (isWaiting(response.id()) && active.chunkTab) active.showChunks(response);
        });
        ClientPlayNetworking.registerGlobalReceiver(AvailableTypeNetworking.Response.TYPE, (response, context) -> {
            if (active != null && active.typesPending && active.typesRequestId == response.id())
                active.handleAvailableTypes(response);
        });
        ClientPlayNetworking.registerGlobalReceiver(ProfileNetworking.Response.TYPE, (response, context) -> {
            if (active != null && active.profilePending && active.profileRequestId == response.id()) {
                active.handleProfileResponse(response);
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(ProfileNetworking.ExtendedResponse.TYPE, (response, context) -> {
            var result = response.response();
            if (active != null && active.profilePending && active.profileRequestId == result.id()) {
                active.handleProfileResponse(result);
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(ProfileNetworking.PlayerStarted.TYPE, (response, context) -> {
            if (active != null && active.profilePending && active.profileRequestId == response.id()
                    && active.startedProfile != null && active.startedProfile.scope() == MobQueryOptions.Scope.RANGE) {
                if (!response.origin().valid()) {
                    active.handleProfileResponse(new ProfileNetworking.Response(response.id(),
                            ProfileNetworking.Status.ERROR, 0, false, false, 0, 0, List.of()));
                    return;
                }
                active.startedProfileOrigin = response.origin();
                active.handleProfileResponse(new ProfileNetworking.Response(response.id(),
                        ProfileNetworking.Status.STARTED, 0, false, false, 0, 0, List.of()));
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(HotspotNetworking.CombinedResponse.TYPE, (response, context) -> {
            if (active != null && active.hotspotPending && active.hotspotRequestId == response.id())
                active.handleHotspotResponse(response);
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> active = null);
    }

    private static boolean isWaiting(long id) {
        return active != null && active.isOpen() && active.waitingTicks > 0 && active.requestId == id;
    }

    public static void open(Minecraft client) {
        if (active == null) active = new MobCapScreen();
        client.gui.setScreen(active.getAsScreen());
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override
    protected void initCallback() {
        page = new TPanelElement();
        add(page);
        boolean horizontal = chunkTab || hotspotTab || (entityTab && profileMode);
        page.setBounds(new UDim2(0, 0, 0, 0), new UDim2(1, -10, 1, horizontal ? -10 : 0));
        anchorScrollOrigin(page);
        scrollbar = new TScrollBarWidget.Flat(page, TScrollBarWidget.ScrollDirection.VERTICAL);
        scrollbar.setBounds(page.getBounds().endX, 0, 10, page.getBounds().height);
        add(scrollbar);
        horizontalScrollbar = null;
        if (horizontal) {
            horizontalScrollbar = new TScrollBarWidget.Flat(page, TScrollBarWidget.ScrollDirection.HORIZONTAL);
            horizontalScrollbar.setBounds(0, page.getBounds().endY, page.getBounds().width, 10);
            add(horizontalScrollbar);
        }

        var refresh = new TButtonWidget();
        refresh.getLabel().setText(Component.literal("\u21bb"));
        refresh.tooltipProperty().set(element -> TTooltip.of(
                Component.translatable("entity-detective.dashboard.refresh")), MobCapScreen.class);
        refresh.setBounds(20, 10, 20, 20);
        refresh.enabledProperty().set(!hotspotTab && (!entityTab || !profileMode), MobCapScreen.class);
        refresh.eClicked.addListener(ignored -> {
            queueAvailableTypes(false, true);
            queueRefresh(false);
        });
        page.addRel(refresh);

        int tabWidth = Math.min(100, Math.max(45, (page.getBounds().width - 64) / 5));
        var tab = new TButtonWidget();
        tab.getLabel().setText(Component.translatable("entity-detective.mob.tab"));
        tab.setBounds(44, 10, tabWidth, 20);
        tab.enabledProperty().set(entityTab || itemTab || chunkTab || hotspotTab, MobCapScreen.class);
        tab.eClicked.addListener(ignored -> switchTab(0));
        page.addRel(tab);

        var entitiesTab = new TButtonWidget();
        entitiesTab.getLabel().setText(Component.translatable("entity-detective.entity.tab"));
        entitiesTab.setBounds(48 + tabWidth, 10, tabWidth, 20);
        entitiesTab.enabledProperty().set(!entityTab, MobCapScreen.class);
        entitiesTab.eClicked.addListener(ignored -> switchTab(1));
        page.addRel(entitiesTab);
        var itemsTab = new TButtonWidget();
        itemsTab.getLabel().setText(Component.translatable("entity-detective.item.tab"));
        itemsTab.setBounds(52 + 2 * tabWidth, 10, tabWidth, 20);
        itemsTab.enabledProperty().set(!itemTab, MobCapScreen.class);
        itemsTab.eClicked.addListener(ignored -> switchTab(2));
        page.addRel(itemsTab);
        var chunksTab = new TButtonWidget();
        chunksTab.getLabel().setText(Component.translatable("entity-detective.chunks.tab"));
        chunksTab.setBounds(56 + 3 * tabWidth, 10, tabWidth, 20);
        chunksTab.enabledProperty().set(!chunkTab, MobCapScreen.class);
        chunksTab.eClicked.addListener(ignored -> switchTab(3));
        page.addRel(chunksTab);
        var hotspotsTab = new TButtonWidget();
        hotspotsTab.getLabel().setText(Component.translatable("entity-detective.hotspot.title"));
        hotspotsTab.setBounds(60 + 4 * tabWidth, 10, tabWidth, 20);
        hotspotsTab.enabledProperty().set(!hotspotTab, MobCapScreen.class);
        hotspotsTab.eClicked.addListener(ignored -> switchTab(4));
        page.addRel(hotspotsTab);

        int dropdownWidth = Math.max(100, (page.getBounds().width - 50) / 2);
        if (hotspotTab) {
            initHotspot();
            return;
        }
        if (chunkTab) {
            initChunks(dropdownWidth);
            return;
        }
        if (itemTab) {
            initItems(dropdownWidth);
            return;
        }
        if (entityTab) {
            addEntityModeDropdown(30 + dropdownWidth, dropdownWidth);
            if (profileMode) {
                initProfile(dropdownWidth);
                return;
            }
            if (locateMode) {
                initLocate(dropdownWidth);
                return;
            }
        }
        if (!entityTab) {
            addLabel(20, 33, "entity-detective.mob.category_label", dropdownWidth);
            var categoryOptions = new ArrayList<Choice<Integer>>();
            categoryOptions.add(new Choice<>(-1, Component.translatable("entity-detective.mob.cap")));
            for (int i = 0; i < CATEGORIES.size(); i++) {
                categoryOptions.add(new Choice<>(i, Component.literal(CATEGORIES.get(i))));
            }
            var categoryDropdown = new TDropdownWidget<>(categoryOptions.get(category + 1));
            categoryDropdown.getEntries().addAll(categoryOptions);
            categoryDropdown.setBounds(20, 46, dropdownWidth, 20);
            categoryDropdown.selectedEntryProperty().addChangeListener((property, previous, selected) -> {
                if (selected == null || selected.value() == category) return;
                category = selected.value();
                savedScroll = Point2d.ZERO;
                clearAndInit();
                changed();
            });
            page.addRel(categoryDropdown);
        }
        int scopeX = entityTab ? 20 : 30 + dropdownWidth;
        addLabel(scopeX, 33, "entity-detective.mob.scope_label", dropdownWidth);
        rangeField = null;
        addScopeDropdown(scopeX, dropdownWidth);
        if (entityTab || category >= 0) addFilters();
        int controlsY = !entityTab && category < 0 ? 74 : 128;
        fallback = new TButtonWidget();
        fallback.getLabel().setText(Component.translatable("entity-detective.dashboard.chat_fallback"));
        fallback.setBounds(20, controlsY, 160, 20);
        fallback.eClicked.addListener(ignored -> runChatFallback());
        page.addRel(fallback);

        initResults(controlsY + 28);
        if (lastCap != null) renderCap(lastCap);
        else if (lastMobs != null) renderMobs(lastMobs);
        else renderMessage(lastMessage != null ? lastMessage : Component.translatable("entity-detective.dashboard.initial"));
        updateFallback();
        page.scrollAmountProperty().set(savedScroll, MobCapScreen.class);
        if (refreshOnOpen) {
            refreshOnOpen = false;
            queueRefresh(false);
        }
    }

    static void anchorScrollOrigin(TPanelElement panel) {
        // Keep the content origin fixed when the panel normalizes its scroll position.
        var scrollOrigin = new TElement();
        scrollOrigin.setBounds(0, 0, 1, 1);
        scrollOrigin.hoverableProperty().set(false, MobCapScreen.class);
        panel.addRel(scrollOrigin);
    }

    private void addLabel(int x, int y, String translation, int width) {
        var label = new TLabelElement(Component.translatable(translation));
        label.setBounds(x, y, width, 12);
        page.addRel(label);
    }

    private void initChunks(int width) {
        addLabel(20, 33, "entity-detective.entity.view", width);
        var choices = new ArrayList<Choice<ChunkLoaderNetworking.Filter>>();
        for (var filter : ChunkLoaderNetworking.Filter.values()) {
            choices.add(new Choice<>(filter, Component.translatable(
                    "entity-detective.chunks.filter." + filter.name().toLowerCase(Locale.ROOT))));
        }
        var dropdown = new TDropdownWidget<>(choices.get(chunkFilter.ordinal()));
        dropdown.getEntries().addAll(choices);
        dropdown.setBounds(20, 46, width, 20);
        dropdown.selectedEntryProperty().addChangeListener((property, previous, selected) -> {
            if (selected != null && selected.value() != chunkFilter) {
                chunkFilter = selected.value();
                queueRefresh(false);
            }
        });
        page.addRel(dropdown);
        addCheckbox(20, 74, "entity-detective.chunks.has_mobs", chunkHasMobs, value -> chunkHasMobs = value);
        fallback = new TButtonWidget();
        fallback.getLabel().setText(Component.translatable("entity-detective.dashboard.chat_fallback"));
        fallback.setBounds(20, 98, 160, 20);
        fallback.eClicked.addListener(ignored -> runChatFallback());
        page.addRel(fallback);
        initResults(126);
        if (lastChunks != null) renderChunks(lastChunks);
        else renderMessage(lastMessage != null ? lastMessage : Component.translatable("entity-detective.dashboard.pending"));
        updateFallback();
        page.scrollAmountProperty().set(savedScroll, MobCapScreen.class);
        if (refreshOnOpen) {
            refreshOnOpen = false;
            queueRefresh(false);
        }
    }

    private void initItems(int width) {
        addLabel(20, 33, "entity-detective.mob.scope_label", width);
        rangeField = null;
        addScopeDropdown(20, width);
        addLabel(30 + width, 33, "entity-detective.entity.view", width);
        var summary = new Choice<>(false, Component.translatable("entity-detective.entity.summary"));
        var locate = new Choice<>(true, Component.translatable("entity-detective.locate.title"));
        var mode = new TDropdownWidget<>(itemLocateMode ? locate : summary);
        mode.getEntries().add(summary);
        mode.getEntries().add(locate);
        mode.setBounds(30 + width, 46, width, 20);
        mode.selectedEntryProperty().addChangeListener((property, previous, selected) -> {
            if (selected != null && selected.value() != itemLocateMode) switchItemMode(selected.value());
        });
        page.addRel(mode);
        int rangeX = itemLocateMode ? 30 + width : 20;
        addLabel(rangeX, 73, "entity-detective.profile.range_label", 60);
        if (itemLocateMode) {
            addLabel(20, 73, "entity-detective.item.type", width);
            var selected = new Choice<>(itemLocateType, itemLocateType.isEmpty()
                    ? Component.translatable("entity-detective.item.select_type") : Component.literal(itemLocateType));
            itemTypeDropdown = new TDropdownWidget<>(selected);
            itemTypeDropdown.setBounds(20, 86, width, 20);
            itemTypeDropdown.selectedEntryProperty().addChangeListener((property, previous, value) -> {
                if (value != null && !value.value().equals(itemLocateType)) {
                    itemLocateType = value.value();
                    setAvailableTypesMessage(null);
                    changed();
                }
            });
            page.addRel(itemTypeDropdown);
            updateItemDropdown();
        }
        rangeField = new TTextFieldWidget();
        rangeField.setBounds(rangeX, 86, 55, 20);
        rangeField.textProperty().set(range, MobCapScreen.class);
        rangeField.textProperty().addChangeListener((property, previous, value) -> {
            range = value;
            changed();
        });
        rangeField.visibleProperty().set(scope == MobQueryOptions.Scope.RANGE, MobCapScreen.class);
        page.addRel(rangeField);
        addCheckbox(20, 114, "entity-detective.mob.lazy", lazy, value -> lazy = value);
        addCheckbox(120, 114, "entity-detective.mob.detail", detail, value -> detail = value);
        int controlsY = 142;
        if (itemLocateMode) {
            itemTypesLabel = new TLabelElement(itemTypesMessage != null ? itemTypesMessage : Component.empty());
            itemTypesLabel.setBounds(20, 136, Math.max(100, page.getBounds().width - 40), 30);
            itemTypesLabel.wrapTextProperty().set(true, MobCapScreen.class);
            page.addRel(itemTypesLabel);
            controlsY = 170;
        }
        fallback = new TButtonWidget();
        fallback.getLabel().setText(Component.translatable("entity-detective.dashboard.chat_fallback"));
        fallback.setBounds(20, controlsY, 160, 20);
        fallback.eClicked.addListener(ignored -> runChatFallback());
        page.addRel(fallback);
        initResults(controlsY + 28);
        if (lastItems != null) renderItems(lastItems);
        else renderMessage(lastMessage != null ? lastMessage : Component.translatable(itemLocateMode
                ? "entity-detective.item.select_type" : "entity-detective.dashboard.pending"));
        updateFallback();
        page.scrollAmountProperty().set(savedScroll, MobCapScreen.class);
        if (itemLocateMode) queueAvailableTypes(false, true);
        if (refreshOnOpen) {
            refreshOnOpen = false;
            queueRefresh(false);
        }
    }

    private void setItemTypesMessage(@Nullable Component message) {
        itemTypesMessage = message;
        if (itemTab && itemLocateMode && itemTypesLabel != null)
            itemTypesLabel.setText(message != null ? message : Component.empty());
    }

    private void updateItemDropdown() {
        if (!itemTab || !itemLocateMode || itemTypeDropdown == null) return;
        var entries = itemTypeDropdown.getEntries();
        entries.clear();
        for (var entry : availableTypes) entries.add(new Choice<>(entry.id(), Component.literal(entry.id())));
    }

    private void addEntityModeDropdown(int x, int width) {
        addLabel(x, 33, "entity-detective.entity.view", width);
        var summary = new Choice<>(0, Component.translatable("entity-detective.entity.summary"));
        var profile = new Choice<>(1, Component.translatable("entity-detective.profile.title"));
        var locate = new Choice<>(2, Component.translatable("entity-detective.locate.title"));
        var dropdown = new TDropdownWidget<>(profileMode ? profile : locateMode ? locate : summary);
        dropdown.getEntries().add(summary);
        dropdown.getEntries().add(profile);
        dropdown.getEntries().add(locate);
        dropdown.setBounds(x, 46, width, 20);
        dropdown.selectedEntryProperty().addChangeListener((property, previous, selected) -> {
            if (selected != null && selected.value() != (profileMode ? 1 : locateMode ? 2 : 0))
                switchEntityMode(selected.value());
        });
        page.addRel(dropdown);
    }

    private void initHotspot() {
        hotspotStartButton = new TButtonWidget();
        hotspotStartButton.setBounds(20, 46, 100, 20);
        hotspotStartButton.getLabel().setText(Component.translatable("entity-detective.profile.start"));
        hotspotStartButton.enabledProperty().set(!hotspotPending, MobCapScreen.class);
        hotspotStartButton.eClicked.addListener(ignored -> startHotspot());
        page.addRel(hotspotStartButton);
        hotspotFallback = new TButtonWidget();
        hotspotFallback.setBounds(130, 46, 160, 20);
        hotspotFallback.getLabel().setText(Component.translatable("entity-detective.dashboard.chat_fallback"));
        hotspotFallback.eClicked.addListener(ignored -> runHotspotFallback());
        page.addRel(hotspotFallback);
        initResults(74);
        renderHotspot();
        updateHotspotFallback();
        page.scrollAmountProperty().set(hotspotScroll, MobCapScreen.class);
    }

    private void updateHotspotFallback() {
        if (hotspotFallback != null) hotspotFallback.visibleProperty().set(
                !ClientPlayNetworking.canSend(HotspotNetworking.CombinedRequest.TYPE)
                        && hasChatCommand("entitydetective hotspot"),
                MobCapScreen.class);
    }

    private void runHotspotFallback() {
        var connection = getClient().getConnection();
        String command = "entitydetective hotspot";
        if (connection != null && hasChatCommand(command)) {
            connection.sendCommand(command);
            close();
        } else {
            hotspotMessage = Component.translatable("entity-detective.dashboard.unavailable");
            hotspotResult = null;
            renderHotspot();
        }
    }

    private void startHotspot() {
        if (hotspotPending) return;
        if (!ClientPlayNetworking.canSend(HotspotNetworking.CombinedRequest.TYPE)) {
            hotspotMessage = Component.translatable("entity-detective.hotspot.unsupported");
            hotspotResult = null;
            renderHotspot();
            updateHotspotFallback();
            return;
        }
        hotspotRequestId = ++nextRequestId;
        hotspotPending = true;
        hotspotRunning = false;
        hotspotAckTicks = 200;
        hotspotResult = null;
        hotspotPages.clear();
        expandedHotspots.clear();
        hotspotMessage = Component.translatable("entity-detective.hotspot.starting");
        if (hotspotStartButton != null) hotspotStartButton.enabledProperty().set(false, MobCapScreen.class);
        renderHotspot();
        ClientPlayNetworking.send(new HotspotNetworking.CombinedRequest(hotspotRequestId));
    }

    private void handleHotspotResponse(HotspotNetworking.CombinedResponse response) {
        if (response.status() == HotspotNetworking.Status.STARTED) {
            hotspotRunning = true;
            hotspotAckTicks = 0;
            hotspotMessage = Component.translatable("entity-detective.hotspot.running");
        } else if (response.status() == HotspotNetworking.Status.OK) {
            try {
                if (!hotspotPages.add(response)) return;
                hotspotResult = hotspotPages.result();
                hotspotMessage = null;
            } catch (IllegalArgumentException e) {
                hotspotResult = null;
                hotspotMessage = Component.translatable("entity-detective.dashboard.error");
            }
            hotspotPending = false;
            hotspotRunning = false;
            hotspotAckTicks = 0;
        } else {
            hotspotPending = false;
            hotspotRunning = false;
            hotspotAckTicks = 0;
            hotspotResult = null;
            hotspotMessage = Component.translatable(switch (response.status()) {
                case BUSY -> "entity-detective.profile.busy";
                case DENIED -> "entity-detective.dashboard.denied";
                case COOLDOWN -> "entity-detective.dashboard.cooldown";
                default -> "entity-detective.dashboard.error";
            });
        }
        if (isOpen() && hotspotTab) {
            if (hotspotStartButton != null) hotspotStartButton.enabledProperty().set(!hotspotPending, MobCapScreen.class);
            renderHotspot();
        }
    }

    private void renderHotspot() {
        Point2d scroll = page.scrollAmountProperty().get();
        clearResults();
        int y = 8;
        if (hotspotResult == null) {
            y = addLine(hotspotMessage != null ? hotspotMessage
                    : Component.translatable("entity-detective.hotspot.initial"), y);
        } else if (hotspotResult.isEmpty()) {
            y = addLine(Component.translatable("entity-detective.hotspot.no_results"), y);
        } else {
            y = addLine(Component.translatable("entity-detective.hotspot.result_header"), y);
            for (int i = 0; i < hotspotResult.size(); i++) {
                var row = hotspotResult.get(i);
                final int index = i;
                boolean expanded = expandedHotspots.contains(index);
                var toggle = new TButtonWidget();
                toggle.setBounds(8, y, 20, 18);
                toggle.getLabel().setText(Component.literal(expanded ? "-" : "+"));
                toggle.eClicked.addListener(ignored -> {
                    if (!expandedHotspots.add(index)) expandedHotspots.remove(index);
                    renderHotspot();
                });
                results.addRel(toggle);
                toggle.clearAndInit();
                String prefix = String.format(Locale.ROOT, "%.3f MSPT  ", row.nanos() / 20_000_000.0);
                String coords = "(" + row.x() + ", " + row.z() + ")";
                int neededWidth = 40 + getClient().font.width(prefix + coords + "  " + row.dimension());
                var bounds = results.getBounds();
                if (neededWidth > bounds.width)
                    results.setBounds(bounds.x, bounds.y, neededWidth, bounds.height);
                boolean sameDimension = getClient().player != null
                        && row.dimension().equals(getClient().player.level().dimension().identifier().toString());
                var label = new TLabelElement(Component.literal(prefix));
                label.setBounds(32, y, getClient().font.width(prefix), 18);
                results.addRel(label);
                int linkX = 32 + getClient().font.width(prefix);
                var linkLabel = new TLabelElement(Component.literal(coords).withStyle(sameDimension
                        ? ChatFormatting.GREEN : ChatFormatting.GRAY));
                linkLabel.setBounds(0, 0, getClient().font.width(coords), 18);
                if (sameDimension) {
                    String tp = String.format(Locale.ROOT, "/tp @s %d ~ %d",
                            row.x() * 16L + 8, row.z() * 16L + 8);
                    var link = new ProfileLinkWidget();
                    link.setBounds(linkX, y, getClient().font.width(coords), 18);
                    link.addRel(linkLabel);
                    link.eClicked.addListener(ignored -> getClient().gui.setScreen(new ChatScreen(tp, false)));
                    results.addRel(link);
                } else {
                    linkLabel.setBounds(linkX, y, getClient().font.width(coords), 18);
                    results.addRel(linkLabel);
                }
                var dim = new TLabelElement(Component.literal("  " + row.dimension()).withStyle(ChatFormatting.GRAY));
                dim.setBounds(linkX + getClient().font.width(coords), y, getClient().font.width("  " + row.dimension()), 18);
                results.addRel(dim);
                y += 20;
                if (expanded) {
                    for (var contributor : row.contributors()) {
                        String category = switch (contributor.kind()) {
                            case BLOCK_ENTITY -> "block_entity";
                            case SCHEDULED_BLOCK -> "scheduled_block";
                            case SCHEDULED_FLUID -> "scheduled_fluid";
                            default -> "entity";
                        };
                        var color = switch (contributor.kind()) {
                            case BLOCK_ENTITY -> ChatFormatting.AQUA;
                            case SCHEDULED_BLOCK -> ChatFormatting.GOLD;
                            case SCHEDULED_FLUID -> ChatFormatting.GREEN;
                            default -> ChatFormatting.LIGHT_PURPLE;
                        };
                        y = addLine(Component.translatable("entity-detective.hotspot.contributor",
                                String.format(Locale.ROOT, "%.3f", contributor.nanos() / 20_000_000.0),
                                Component.translatable("entity-detective.profile.category." + category),
                                contributor.type(), contributor.count()).withStyle(color), y);
                    }
                    if (row.truncated()) y = addLine(Component.translatable("entity-detective.hotspot.truncated"), y);
                }
            }
        }
        finishResults(y);
        page.scrollAmountProperty().set(scroll, MobCapScreen.class);
    }

    private void initLocate(int width) {
        addLabel(20, 33, "entity-detective.mob.scope_label", width);
        rangeField = null;
        addScopeDropdown(20, width);
        addLabel(20, 73, "entity-detective.locate.type", width);
        addLabel(30 + width, 73, "entity-detective.profile.range_label", 60);
        var selectedType = new LocateType(locateType, locateBlockOnly, locateTickKind);
        var selected = new Choice<>(selectedType,
                locateType.isEmpty() ? Component.translatable("entity-detective.locate.select_type")
                        : locateTypeLabel(selectedType));
        locateTypeDropdown = new TDropdownWidget<>(selected);
        locateTypeDropdown.setBounds(20, 86, width, 20);
        locateTypeDropdown.selectedEntryProperty().addChangeListener((property, previous, value) -> {
            if (value != null && (!value.value().id().equals(locateType)
                    || value.value().blockEntity() != locateBlockOnly || value.value().tickKind() != locateTickKind)) {
                locateType = value.value().id();
                locateBlockOnly = value.value().blockEntity();
                locateTickKind = value.value().tickKind();
                setAvailableTypesMessage(null);
                changed();
            }
        });
        page.addRel(locateTypeDropdown);
        updateLocateDropdown();
        rangeField = new TTextFieldWidget();
        rangeField.setBounds(30 + width, 86, 55, 20);
        rangeField.textProperty().set(range, MobCapScreen.class);
        rangeField.textProperty().addChangeListener((property, previous, value) -> {
            range = value;
            locateOrigin = null;
            updateLocateHint();
            changed();
        });
        rangeField.visibleProperty().set(scope == MobQueryOptions.Scope.RANGE, MobCapScreen.class);
        page.addRel(rangeField);
        addCheckbox(20, 114, "entity-detective.mob.lazy", lazy, value -> lazy = value);
        addCheckbox(120, 114, "entity-detective.mob.detail", detail, value -> detail = value);
        locateTypesLabel = new TLabelElement(Component.empty());
        int hintHeight = locateOrigin == null ? 30 : 48;
        locateTypesLabel.setBounds(20, 136, Math.max(100, page.getBounds().width - 40), hintHeight);
        locateTypesLabel.wrapTextProperty().set(true, MobCapScreen.class);
        page.addRel(locateTypesLabel);
        updateLocateHint();
        fallback = new TButtonWidget();
        fallback.getLabel().setText(Component.translatable("entity-detective.dashboard.chat_fallback"));
        fallback.setBounds(20, 140 + hintHeight, 160, 20);
        fallback.eClicked.addListener(ignored -> runChatFallback());
        page.addRel(fallback);
        initResults(168 + hintHeight);
        if (lastMobs != null) renderMobs(lastMobs);
        else renderMessage(lastMessage != null ? lastMessage : Component.translatable("entity-detective.locate.select_type"));
        updateFallback();
        page.scrollAmountProperty().set(savedScroll, MobCapScreen.class);
        queueAvailableTypes(false, true);
        if (refreshOnOpen) {
            refreshOnOpen = false;
            queueRefresh(false);
        }
    }

    private void setLocateTypesMessage(@Nullable Component message) {
        locateTypesMessage = message;
        updateLocateHint();
    }

    private void updateLocateHint() {
        if (!entityTab || !locateMode || locateTypesLabel == null) return;
        Component hint = locateTypesMessage != null ? locateTypesMessage
                : Component.translatable(locateTickKind == null ? "entity-detective.locate.lazy_hint"
                        : "entity-detective.locate.scheduled_hint");
        if (locateOrigin != null) hint = Component.translatable("entity-detective.locate.captured_origin",
                locateOrigin.dimension(), locateOrigin.chunkX(), locateOrigin.chunkZ()).append(" ").append(hint);
        locateTypesLabel.setText(hint);
    }

    private void updateLocateDropdown() {
        if (!entityTab || !locateMode || locateTypeDropdown == null) return;
        var entries = locateTypeDropdown.getEntries();
        entries.clear();
        for (var entry : availableTypes) {
            var type = new LocateType(entry.id(), entry.blockEntity(), null);
            entries.add(new Choice<>(type, locateTypeLabel(type)));
        }
        if (profileResult != null) for (var row : profileResult.rows()) {
            if (row.kind() == EntityProfiler.DashboardKind.SCHEDULED_BLOCK
                    || row.kind() == EntityProfiler.DashboardKind.SCHEDULED_FLUID) {
                var type = new LocateType(row.label(), false, row.kind());
                entries.add(new Choice<>(type, locateTypeLabel(type)));
            }
        }
    }

    private static Component locateTypeLabel(LocateType type) {
        if (type.tickKind() != null) return Component.literal(type.id() + (type.tickKind()
                == EntityProfiler.DashboardKind.SCHEDULED_BLOCK ? " [BT]" : " [FT]"));
        return type.blockEntity() ? Component.translatable("entity-detective.locate.block_type", type.id())
                : Component.literal(type.id());
    }

    private boolean inLocateView() {
        return (itemTab && itemLocateMode) || (entityTab && locateMode);
    }

    private void queueAvailableTypes(boolean debounce, boolean force) {
        if (!inLocateView()) return;
        var filters = new TypeFilters(itemTab, scope, parsedRange(), lazy,
                entityTab ? locateOrigin : null);
        if (!force && filters.equals(typesFilters)) return;
        typesFilters = filters;
        typesPending = false;
        typesWaitTicks = 0;
        typesScheduler.cancel();
        availableTypePages.clear();
        availableTypes = List.of();
        updateAvailableDropdown();
        var request = new AvailableTypeNetworking.Request(0, filters.items(), filters.scope(),
                filters.range(), filters.lazy(), filters.origin());
        if (!request.valid()) {
            setAvailableTypesMessage(Component.translatable("entity-detective.mob.invalid_range"));
        } else if (!ClientPlayNetworking.canSend(AvailableTypeNetworking.Request.TYPE)) {
            setAvailableTypesMessage(Component.translatable("entity-detective.locate.loaded_unavailable"));
        } else {
            setAvailableTypesMessage(Component.translatable("entity-detective.locate.types_loading"));
            typesScheduler.schedule(elapsedMillis(), debounce);
        }
    }

    private void sendAvailableTypes() {
        if (!inLocateView() || typesFilters == null) return;
        typesRequestId = ++nextRequestId;
        typesPending = true;
        typesWaitTicks = 200;
        var filters = typesFilters;
        ClientPlayNetworking.send(new AvailableTypeNetworking.Request(typesRequestId, filters.items(),
                filters.scope(), filters.range(), filters.lazy(), filters.origin()));
    }

    private void handleAvailableTypes(AvailableTypeNetworking.Response response) {
        if (!inLocateView() || typesFilters == null) return;
        if (response.status() == AvailableTypeNetworking.Status.COOLDOWN
                && typesScheduler.retryAfterCooldown(elapsedMillis())) {
            typesPending = false;
            availableTypePages.clear();
            setAvailableTypesMessage(Component.translatable("entity-detective.dashboard.retrying"));
            return;
        }
        if (response.status() != AvailableTypeNetworking.Status.OK) {
            typesPending = false;
            String key = switch (response.status()) {
                case DENIED -> "entity-detective.dashboard.denied";
                case COOLDOWN -> "entity-detective.dashboard.cooldown";
                case INVALID -> "entity-detective.mob.invalid_range";
                case WORLD_UNAVAILABLE -> "entity-detective.mob.world_unavailable";
                case TOO_MANY -> "entity-detective.locate.types_too_many";
                default -> "entity-detective.dashboard.error";
            };
            setAvailableTypesMessage(Component.translatable(key));
            return;
        }
        try {
            if (availableTypePages.add(response, typesFilters.items())) {
                availableTypes = availableTypePages.result();
                availableTypePages.clear();
                typesPending = false;
                boolean hasScheduledTypes = !itemTab && profileResult != null && profileResult.rows().stream()
                        .anyMatch(row -> row.kind() == EntityProfiler.DashboardKind.SCHEDULED_BLOCK
                                || row.kind() == EntityProfiler.DashboardKind.SCHEDULED_FLUID);
                setAvailableTypesMessage(availableTypes.isEmpty() && !hasScheduledTypes
                        ? Component.translatable("entity-detective.locate.no_loaded_types")
                        : selectedTypeMissing() ? Component.translatable("entity-detective.locate.selection_missing") : null);
                updateAvailableDropdown();
            } else typesWaitTicks = 200;
        } catch (IllegalArgumentException e) {
            typesPending = false;
            setAvailableTypesMessage(Component.translatable("entity-detective.dashboard.error"));
        }
    }

    private void updateAvailableDropdown() {
        if (itemTab && itemLocateMode) updateItemDropdown();
        else if (entityTab && locateMode) updateLocateDropdown();
    }

    private void setAvailableTypesMessage(@Nullable Component message) {
        if (itemTab && itemLocateMode) setItemTypesMessage(message);
        else if (entityTab && locateMode) setLocateTypesMessage(message);
    }

    private boolean selectedTypeMissing() {
        if (itemTab) return !itemLocateType.isEmpty()
                && !availableTypes.contains(new AvailableTypeNetworking.Entry(itemLocateType, false));
        return locateTickKind == null && !locateType.isEmpty()
                && !availableTypes.contains(new AvailableTypeNetworking.Entry(locateType, locateBlockOnly));
    }

    private void invalidateAvailableTypes() {
        typesPending = false;
        typesWaitTicks = 0;
        typesFilters = null;
        typesScheduler.cancel();
        availableTypePages.clear();
        availableTypes = List.of();
    }

    private void initResults(int y) {
        results = new TPanelElement() {
            @Override
            public boolean inputCallback(TInputContext.InputDiscoveryPhase phase, TInputContext input) {
                return false;
            }
        };
        results.focusableProperty().set(false, MobCapScreen.class);
        results.setBounds(20, y, Math.max(100, page.getBounds().width - 40), 40);
        page.addRel(results);
    }

    private void initProfile(int width) {
        profileFallback = null;
        boolean playerSelected = !profilePlayer.isEmpty();
        addLabel(20, 33, "entity-detective.mob.scope_label", width);
        var choices = new ArrayList<Choice<MobQueryOptions.Scope>>();
        for (var option : MobQueryOptions.Scope.values()) {
            if (option == MobQueryOptions.Scope.RANGE) continue;
            choices.add(new Choice<>(option, Component.translatable(
                    "entity-detective.mob.scope." + option.name().toLowerCase(Locale.ROOT))));
        }
        var scopes = new TDropdownWidget<>(choices.get(profileScope.ordinal()));
        scopes.getEntries().addAll(choices);
        scopes.setBounds(20, 46, width, 20);
        scopes.enabledProperty().set(!playerSelected, MobCapScreen.class);
        if (playerSelected) {
            scopes.getLabel().setText(Component.translatable("entity-detective.profile.player_scope"));
        } else if (!profileRange.isBlank()) {
            scopes.getLabel().setText(Component.translatable("entity-detective.profile.range_scope"));
        }
        page.addRel(scopes);
        int ticksX = 20;
        int rangeX = 85;
        addLabel(ticksX, 73, "entity-detective.profile.ticks_label", 55);
        addLabel(rangeX, 73, "entity-detective.profile.range_label", 60);
        addLabel(170, 73, "entity-detective.profile.player_label", Math.max(100, page.getBounds().width - 190));
        if (playerSelected) {
            var ticksValue = new TLabelElement(Component.literal(Integer.toString(ProfileNetworking.PLAYER_TICKS)));
            ticksValue.setBounds(ticksX, 86, 55, 20);
            page.addRel(ticksValue);
        } else {
            var ticksInput = new TTextFieldWidget();
            ticksInput.setBounds(ticksX, 86, 55, 20);
            ticksInput.textProperty().set(profileTicks, MobCapScreen.class);
            ticksInput.textProperty().addChangeListener((property, previous, value) -> {
                profileTicks = value;
                updateProfileFallback();
            });
            page.addRel(ticksInput);
        }
        var rangeInput = new TTextFieldWidget();
        rangeInput.setBounds(rangeX, 86, 75, 20);
        rangeInput.placeholderProperty().set(Component.translatable("entity-detective.profile.range_placeholder"),
                MobCapScreen.class);
        rangeInput.textProperty().set(profileRange, MobCapScreen.class);
        rangeInput.textProperty().addChangeListener((property, previous, value) -> {
            profileRange = value;
            if (!value.isBlank()) {
                profileScope = MobQueryOptions.Scope.ALL;
                scopes.selectedEntryProperty().set(choices.getFirst(), MobCapScreen.class);
                scopes.getLabel().setText(Component.translatable("entity-detective.profile.range_scope"));
            } else {
                scopes.getLabel().setText(scopes.selectedEntryProperty().get().getDisplayName());
            }
            updateProfileFallback();
        });
        if (playerSelected) {
            var rangeValue = new TLabelElement(Component.literal(Integer.toString(ProfileNetworking.PLAYER_RANGE)));
            rangeValue.setBounds(rangeX, 86, 75, 20);
            page.addRel(rangeValue);
        } else page.addRel(rangeInput);
        var players = new ArrayList<Choice<String>>();
        players.add(new Choice<>("", Component.translatable("entity-detective.profile.no_player")));
        var connection = getClient().getConnection();
        if (connection != null) {
            connection.getOnlinePlayers().stream().map(info -> info.getProfile().name())
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .forEach(name -> players.add(new Choice<>(name, Component.literal(name))));
        }
        var selectedPlayer = players.stream().filter(choice -> choice.value().equals(profilePlayer)).findFirst()
                .orElse(new Choice<>(profilePlayer, Component.literal(profilePlayer)));
        var playerDropdown = new TDropdownWidget<>(selectedPlayer);
        playerDropdown.getEntries().addAll(players);
        if (!profilePlayer.isEmpty() && players.stream().noneMatch(choice -> choice.value().equals(profilePlayer)))
            playerDropdown.getEntries().add(selectedPlayer);
        playerDropdown.setBounds(170, 86, Math.max(100, page.getBounds().width - 190), 20);
        playerDropdown.selectedEntryProperty().addChangeListener((property, previous, selected) -> {
            if (selected == null || selected.value().equals(profilePlayer)) return;
            profilePlayer = selected.value();
            profileScroll = page.scrollAmountProperty().get();
            clearAndInit();
        });
        page.addRel(playerDropdown);
        scopes.selectedEntryProperty().addChangeListener((property, previous, selected) -> {
            if (selected == null || selected.value() == profileScope) return;
            profileScope = selected.value();
            if (!profileRange.isBlank()) rangeInput.textProperty().set("", MobCapScreen.class);
            updateProfileFallback();
        });
        profileStartButton = new TButtonWidget();
        profileStartButton.setBounds(20, 115, 100, 20);
        profileStartButton.getLabel().setText(Component.translatable("entity-detective.profile.start"));
        profileStartButton.enabledProperty().set(!profilePending, MobCapScreen.class);
        profileStartButton.eClicked.addListener(ignored -> startProfile());
        page.addRel(profileStartButton);
        profileFallback = new TButtonWidget();
        profileFallback.setBounds(130, 115, 160, 20);
        profileFallback.getLabel().setText(Component.translatable("entity-detective.dashboard.chat_fallback"));
        profileFallback.eClicked.addListener(ignored -> runProfileFallback());
        page.addRel(profileFallback);
        initResults(143);
        renderProfile();
        updateProfileFallback();
        page.scrollAmountProperty().set(profileScroll, MobCapScreen.class);
    }

    private ProfileOptions profileOptions() {
        return dashboardProfileOptions(profileTicks, profileScope, profileRange, profilePlayer);
    }

    static ProfileOptions dashboardProfileOptions(String ticks, MobQueryOptions.Scope scope, String range, String player) {
        if (!player.isEmpty())
            return new ProfileOptions("all", ProfileNetworking.PLAYER_TICKS, MobQueryOptions.Scope.RANGE,
                    ProfileNetworking.PLAYER_RANGE, false);
        return dashboardProfileOptions(ticks, scope, range);
    }

    private String profileCommand(ProfileOptions options) {
        return profilePlayer.isEmpty() ? options.command() : "entitydetective nark " + profilePlayer;
    }

    private boolean profileSupported() {
        return profilePlayer.isEmpty() ? ClientPlayNetworking.canSend(ProfileNetworking.Request.TYPE)
                : ClientPlayNetworking.canSend(ProfileNetworking.PlayerRequest.TYPE)
                && ClientPlayNetworking.canSend(EntityLocateNetworking.OriginRequest.TYPE);
    }

    static ProfileOptions dashboardProfileOptions(String ticks, MobQueryOptions.Scope scope, String range) {
        return ProfileOptions.fromFields("all", ticks, scope, range, false);
    }

    private void updateProfileFallback() {
        if (profileFallback == null) return;
        var options = profileOptions();
        boolean available = !profileSupported()
                && options.validationError() == null && hasChatCommand(profileCommand(options));
        profileFallback.visibleProperty().set(available, MobCapScreen.class);
    }

    private void runProfileFallback() {
        var options = profileOptions();
        var connection = getClient().getConnection();
        if (connection != null && options.validationError() == null && hasChatCommand(profileCommand(options))) {
            connection.sendCommand(profileCommand(options));
            close();
        } else {
            profileMessage = Component.translatable("entity-detective.dashboard.unavailable");
            profileResult = null;
            renderProfile();
        }
    }

    private void startProfile() {
        if (profilePending) return;
        var options = profileOptions();
        String error = options.validationError();
        if (error != null) {
            profileMessage = Component.translatable(error);
            profileResult = null;
            renderProfile();
            return;
        }
        if (!profileSupported()) {
            profileMessage = Component.translatable("entity-detective.dashboard.unavailable");
            profileResult = null;
            renderProfile();
            updateProfileFallback();
            return;
        }
        startedProfile = options;
        startedProfilePlayer = profilePlayer;
        startedProfileOrigin = null;
        profileRequestId = ++nextRequestId;
        profilePending = true;
        profileRunning = false;
        profileAckTicks = 200;
        profileResult = null;
        profileMessage = Component.translatable("entity-detective.profile.starting");
        if (profileStartButton != null) profileStartButton.enabledProperty().set(false, MobCapScreen.class);
        renderProfile();
        if (profilePlayer.isEmpty()) ClientPlayNetworking.send(new ProfileNetworking.Request(profileRequestId, options));
        else ClientPlayNetworking.send(new ProfileNetworking.PlayerRequest(profileRequestId, profilePlayer));
    }

    private void handleProfileResponse(ProfileNetworking.Response response) {
        if (response.status() == ProfileNetworking.Status.STARTED) {
            profileRunning = true;
            profileAckTicks = 0;
            profileMessage = Component.translatable("entity-detective.profile.running", startedProfile.ticks());
        } else {
            profilePending = false;
            profileRunning = false;
            profileAckTicks = 0;
            profileResult = response.status() == ProfileNetworking.Status.OK ? response : null;
            profileMessage = response.status() == ProfileNetworking.Status.OK ? null : Component.translatable(switch (response.status()) {
                case BUSY -> "entity-detective.profile.busy";
                case DENIED -> "entity-detective.dashboard.denied";
                case COOLDOWN -> "entity-detective.dashboard.cooldown";
                case INVALID -> "entity-detective.profile.invalid";
                case UNKNOWN_TYPE -> "entity-detective.profile.unknown_type";
                case WORLD_UNAVAILABLE -> "entity-detective.mob.world_unavailable";
                case PLAYER_OFFLINE -> "entity-detective.profile.player_offline";
                default -> "entity-detective.dashboard.error";
            });
        }
        if (isOpen() && entityTab && profileMode) {
            if (profileStartButton != null) profileStartButton.enabledProperty().set(!profilePending, MobCapScreen.class);
            renderProfile();
        }
    }

    private void renderProfile() {
        clearResults();
        int y = 8;
        if (profileResult == null) {
            y = addProfileLine(profileMessage != null ? profileMessage
                    : Component.translatable("entity-detective.profile.initial"), y);
        } else {
            var result = profileResult;
            if (startedProfile != null) {
                y = addProfileLine(startedProfilePlayer.isEmpty()
                        ? Component.translatable("entity-detective.profile.result_header", startedProfile.type(), result.ticks())
                        : Component.translatable("entity-detective.profile.player_result_header",
                                startedProfilePlayer, result.ticks()), y);
            }
            if (!result.debug() && result.totalCount() > 0) {
                boolean scheduled = result.rows().stream().anyMatch(row ->
                        row.kind() == EntityProfiler.DashboardKind.SCHEDULED_BLOCK
                                || row.kind() == EntityProfiler.DashboardKind.SCHEDULED_FLUID);
                y = addProfileLine(Component.translatable("entity-detective.profile.total",
                        String.format(Locale.ROOT, "%.3f", result.totalNanos() / (result.ticks() * 1_000_000.0)),
                        scheduled || result.truncated() ? ProfileRate.format(result.totalCount(), result.ticks())
                                : Long.toString(ProfileTable.roundedCount(result.totalCount(), result.ticks()))), y);
            }
            if (result.debug()) {
                for (var row : result.rows()) {
                    y = addProfileLine(Component.translatable("entity-detective.profile.debug_row",
                            row.label(), row.count()), y);
                }
            } else if (!result.rows().isEmpty()) {
                y = addProfileTable(result, y);
            }
            if (result.rows().isEmpty()) y = addProfileLine(Component.translatable("entity-detective.profile.no_results"), y);
            if (result.truncated()) y = addProfileLine(Component.translatable("entity-detective.mob.truncated"), y);
        }
        finishResults(y);
    }

    private int addProfileTable(ProfileNetworking.Response result, int y) {
        int width = Math.max(248, results.getBounds().width - 16);
        var resultBounds = results.getBounds();
        if (resultBounds.width < width + 16) {
            results.setBounds(resultBounds.x, resultBounds.y, width + 16, resultBounds.height);
        }
        int[] widths = {42, 48, Math.max(50, width - 198), 64, 44};
        String[] headers = {"mspt", "average", "name", "category", "count"};
        int x = 8;
        var columns = ProfileTable.Column.values();
        for (int i = 0; i < columns.length; i++) {
            var column = columns[i];
            var header = new TButtonWidget();
            Component title = Component.translatable("entity-detective.profile.column." + headers[i]);
            if (column == profileSortColumn) {
                title = title.copy().append(profileSortAscending ? " \u2191" : " \u2193");
            }
            header.getLabel().setText(title);
            if (column == ProfileTable.Column.AVERAGE || column == ProfileTable.Column.COUNT) {
                String key = column == ProfileTable.Column.AVERAGE ? "average" : "count";
                header.tooltipProperty().set(element -> TTooltip.of(
                        Component.translatable("entity-detective.profile.column." + key + "_hint")),
                        MobCapScreen.class);
            }
            header.setBounds(x, y, widths[i], 20);
            header.eClicked.addListener(ignored -> {
                if (profileSortColumn == column) profileSortAscending = !profileSortAscending;
                else {
                    profileSortColumn = column;
                    profileSortAscending = column == ProfileTable.Column.NAME || column == ProfileTable.Column.CATEGORY;
                }
                renderProfile();
            });
            addInitialized(results, header);
            x += widths[i];
        }
        y += 22;
        String type = startedProfile != null ? startedProfile.type() : null;
        for (var row : ProfileTable.sorted(result.rows(), profileSortColumn, profileSortAscending, type)) {
            var name = Component.literal(ProfileTable.name(row, type));
            var color = switch (row.kind()) {
                case BLOCK_ENTITY -> ChatFormatting.AQUA;
                case SCHEDULED_BLOCK -> ChatFormatting.GOLD;
                case SCHEDULED_FLUID -> ChatFormatting.GREEN;
                default -> ChatFormatting.LIGHT_PURPLE;
            };
            name.withStyle(color);
            boolean canLocate = startedProfile != null && startedProfile.type().equals("all")
                    && (row.kind() == EntityProfiler.DashboardKind.ENTITY
                    || row.kind() == EntityProfiler.DashboardKind.BLOCK_ENTITY
                    || row.kind() == EntityProfiler.DashboardKind.SCHEDULED_BLOCK
                    || row.kind() == EntityProfiler.DashboardKind.SCHEDULED_FLUID);
            if (canLocate) name.withStyle(ChatFormatting.UNDERLINE);
            Component[] values = {
                    Component.literal(String.format(Locale.ROOT, "%.3f", row.nanos() / (result.ticks() * 1_000_000.0))),
                    Component.literal(String.format(Locale.ROOT, "%.3f", ProfileTable.averageNanos(row) / 1_000_000.0)),
                    name,
                    Component.translatable("entity-detective.profile.category." + switch (row.kind()) {
                        case BLOCK_ENTITY -> "block_entity";
                        case SCHEDULED_BLOCK -> "scheduled_block";
                        case SCHEDULED_FLUID -> "scheduled_fluid";
                        default -> "entity";
                    }).withStyle(color),
                    Component.literal(ProfileTable.count(row, result.ticks()))
            };
            var labels = new ArrayList<TLabelElement>();
            int height = 9;
            x = 8;
            for (int i = 0; i < values.length; i++) {
                var label = new TLabelElement(values[i]);
                label.setBounds(x + 2, y, widths[i] - 4, 9);
                label.wrapTextProperty().set(true, MobCapScreen.class);
                label.lineSpacingProperty().set(0, MobCapScreen.class);
                height = Math.max(height, label.getTextHeight());
                labels.add(label);
                x += widths[i];
            }
            for (int i = 0; i < labels.size(); i++) {
                var label = labels.get(i);
                var bounds = label.getBounds();
                label.setBounds(bounds.x, y, bounds.width, height);
                if (i == 2 && canLocate) {
                    var link = new ProfileLinkWidget();
                    link.setBounds(bounds.x, y, bounds.width, height);
                    link.tooltipProperty().set(element -> TTooltip.of(
                            Component.translatable(ProfileTable.isDroppedItem(row)
                                    ? "entity-detective.item.summary_link_hint"
                                    : "entity-detective.locate.link_hint")), MobCapScreen.class);
                    var source = startedProfile;
                    link.eClicked.addListener(ignored -> {
                        if (ProfileTable.isDroppedItem(row)) openItemSummaryFromProfile();
                        else openLocate(row.label(), source.scope(), source.range(),
                                row.kind() == EntityProfiler.DashboardKind.BLOCK_ENTITY, startedProfileOrigin,
                                row.kind() == EntityProfiler.DashboardKind.SCHEDULED_BLOCK
                                        || row.kind() == EntityProfiler.DashboardKind.SCHEDULED_FLUID ? row.kind() : null);
                    });
                    results.addRel(link);
                    label.setBounds(0, 0, bounds.width, height);
                    link.addRel(label);
                } else results.addRel(label);
            }
            y += height;
        }
        return y;
    }

    static void addInitialized(TPanelElement parent, TElement element) {
        parent.addRel(element);
        element.clearAndInit();
    }

    private int addProfileLine(Component text, int y) {
        int width = Math.max(100, results.getBounds().width - 16);
        var label = new TLabelElement(text);
        label.setBounds(8, y, width, 9);
        label.wrapTextProperty().set(true, MobCapScreen.class);
        label.lineSpacingProperty().set(0, MobCapScreen.class);
        int height = Math.max(1, label.getTextHeight());
        label.setBounds(8, y, width, height);
        results.addRel(label);
        return y + height;
    }

    private void addScopeDropdown(int x, int width) {
        var scopes = new ArrayList<Choice<MobQueryOptions.Scope>>();
        for (var option : MobQueryOptions.Scope.values()) {
            scopes.add(new Choice<>(option, Component.translatable(
                    "entity-detective.mob.scope." + option.name().toLowerCase(Locale.ROOT))));
        }
        var scopeDropdown = new TDropdownWidget<>(scopes.get(scope.ordinal()));
        scopeDropdown.getEntries().addAll(scopes);
        scopeDropdown.setBounds(x, 46, width, 20);
        if (!entityTab && !itemTab && category < 0) {
            scopeDropdown.enabledProperty().set(false, MobCapScreen.class);
            scopeDropdown.getLabel().setText(Component.translatable("entity-detective.mob.scope.current"));
        }
        scopeDropdown.selectedEntryProperty().addChangeListener((property, previous, selected) -> {
            if (selected == null || selected.value() == scope) return;
            scope = selected.value();
            if (entityTab && locateMode) {
                locateOrigin = null;
                updateLocateHint();
            }
            if (rangeField != null) {
                rangeField.visibleProperty().set(scope == MobQueryOptions.Scope.RANGE, MobCapScreen.class);
            }
            changed();
        });
        page.addRel(scopeDropdown);
    }

    private void addFilters() {
        rangeField = new TTextFieldWidget();
        rangeField.setBounds(20, 72, 55, 20);
        rangeField.textProperty().set(range, MobCapScreen.class);
        rangeField.textProperty().addChangeListener((property, previous, value) -> {
            range = value;
            changed();
        });
        rangeField.visibleProperty().set(scope == MobQueryOptions.Scope.RANGE, MobCapScreen.class);
        page.addRel(rangeField);

        addCheckbox(20, 99, "entity-detective.mob.lazy", lazy, value -> lazy = value);
        addCheckbox(120, 99, "entity-detective.mob.persistent", persistent, value -> persistent = value);
        addCheckbox(240, 99, "entity-detective.mob.detail", detail, value -> detail = value);
    }

    private void addCheckbox(int x, int y, String translation, boolean checked, java.util.function.Consumer<Boolean> update) {
        var box = new TCheckboxWidget(checked);
        box.setBounds(x, y, 16, 16);
        box.checkedProperty().addChangeListener((property, previous, value) -> {
            update.accept(value);
            changed();
        });
        page.addRel(box);
        var label = new TLabelElement(Component.translatable(translation));
        label.setBounds(x + 19, y, 90, 16);
        page.addRel(label);
    }

    private void changed() {
        queueAvailableTypes(true, false);
        queueRefresh(true);
    }

    private void switchTab(int tab) {
        if ((tab == 0 && !entityTab && !itemTab && !chunkTab && !hotspotTab) || (tab == 1 && entityTab)
                || (tab == 2 && itemTab) || (tab == 3 && chunkTab) || (tab == 4 && hotspotTab)) return;
        if (entityTab && profileMode) {
            profileScroll = page.scrollAmountProperty().get();
        }
        else if (hotspotTab) hotspotScroll = page.scrollAmountProperty().get();
        else if (entityTab && locateMode) locateView = captureView();
        else if (entityTab) entityView = captureView();
        else if (itemTab && itemLocateMode) itemLocateView = captureView();
        else if (itemTab) itemView = captureView();
        else if (chunkTab) chunkView = captureView();
        else mobView = captureView();
        waitingTicks = 0;
        scheduler.cancel();
        invalidateAvailableTypes();
        entityTab = tab == 1;
        itemTab = tab == 2;
        chunkTab = tab == 3;
        hotspotTab = tab == 4;
        var next = entityTab ? (locateMode ? locateView : entityView)
                : itemTab ? (itemLocateMode ? itemLocateView : itemView) : chunkTab ? chunkView : mobView;
        restoreView(next);
        clearAndInit();
        if (!hotspotTab && (!entityTab || !profileMode) && (next == null || next.pending())) queueRefresh(false);
    }

    private ViewState captureView() {
        return new ViewState(category, scope, lazy, persistent, detail, range,
                page.scrollAmountProperty().get(), lastMessage, lastCap, lastMobs, lastItems, lastChunks,
                waitingTicks > 0 || scheduler.isPending(), entityTab && locateMode ? locateOrigin : null);
    }

    private void switchItemMode(boolean locate) {
        if (itemLocateMode) itemLocateView = captureView();
        else itemView = captureView();
        waitingTicks = 0;
        scheduler.cancel();
        invalidateAvailableTypes();
        itemLocateMode = locate;
        var next = locate ? itemLocateView : itemView;
        restoreView(next);
        clearAndInit();
        if (next == null || next.pending()) queueRefresh(false);
    }

    private void openItemLocate(String type, MobQueryOptions.Scope sourceScope, int sourceRange) {
        itemView = captureView();
        waitingTicks = 0;
        scheduler.cancel();
        invalidateAvailableTypes();
        itemLocateMode = true;
        itemLocateType = type;
        restoreView(null);
        scope = sourceScope;
        range = Integer.toString(sourceRange);
        refreshOnOpen = false;
        clearAndInit();
        queueRefresh(false);
    }

    private void openItemSummaryFromProfile() {
        profileScroll = page.scrollAmountProperty().get();
        waitingTicks = 0;
        scheduler.cancel();
        invalidateAvailableTypes();
        entityTab = false;
        itemTab = true;
        chunkTab = false;
        hotspotTab = false;
        itemLocateMode = false;
        restoreView(null);
        refreshOnOpen = false;
        clearAndInit();
        queueRefresh(false);
    }

    private void switchEntityMode(int mode) {
        if (profileMode) profileScroll = page.scrollAmountProperty().get();
        else if (locateMode) locateView = captureView();
        else entityView = captureView();
        waitingTicks = 0;
        scheduler.cancel();
        invalidateAvailableTypes();
        profileMode = mode == 1;
        locateMode = mode == 2;
        var next = locateMode ? locateView : entityView;
        if (!profileMode) restoreView(next);
        clearAndInit();
        if (!profileMode && (next == null || next.pending())) queueRefresh(false);
    }

    private void openLocate(String type, MobQueryOptions.Scope sourceScope, int sourceRange, boolean blockOnly,
                            @Nullable EntityLocateNetworking.Origin origin) {
        openLocate(type, sourceScope, sourceRange, blockOnly, origin, null);
    }

    private void openLocate(String type, MobQueryOptions.Scope sourceScope, int sourceRange, boolean blockOnly,
                            @Nullable EntityLocateNetworking.Origin origin,
                            @Nullable EntityProfiler.DashboardKind tickKind) {
        if (profileMode) profileScroll = page.scrollAmountProperty().get();
        else entityView = captureView();
        waitingTicks = 0;
        scheduler.cancel();
        invalidateAvailableTypes();
        profileMode = false;
        locateMode = true;
        locateType = type;
        locateBlockOnly = blockOnly;
        locateTickKind = tickKind;
        restoreView(null);
        locateOrigin = origin;
        scope = sourceScope;
        range = Integer.toString(sourceRange);
        refreshOnOpen = false;
        clearAndInit();
        queueRefresh(false);
    }

    private void restoreView(@Nullable ViewState next) {
        if (next == null) {
            category = -1;
            scope = MobQueryOptions.Scope.ALL;
            lazy = false;
            persistent = false;
            detail = false;
            range = "0";
            savedScroll = Point2d.ZERO;
            lastMessage = null;
            lastCap = null;
            lastMobs = null;
            lastItems = null;
            lastChunks = null;
            locateOrigin = null;
        } else {
            category = next.category();
            scope = next.scope();
            lazy = next.lazy();
            persistent = next.persistent();
            detail = next.detail();
            range = next.range();
            savedScroll = next.scroll();
            lastMessage = next.message();
            lastCap = next.cap();
            lastMobs = next.results();
            lastItems = next.items();
            lastChunks = next.chunks();
            locateOrigin = next.origin();
        }
    }

    private int parsedRange() {
        try {
            return scope == MobQueryOptions.Scope.RANGE ? Integer.parseInt(range) : 0;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private MobQueryOptions options() {
        return new MobQueryOptions(CATEGORIES.get(category), scope, parsedRange(), lazy, persistent,
                "all", detail);
    }

    private EntitySummaryOptions entityOptions() {
        return new EntitySummaryOptions(scope, parsedRange(), lazy, persistent, detail);
    }

    private EntityLocateOptions locateOptions() {
        return new EntityLocateOptions(locateType, scope, parsedRange(), locateTickKind == null && lazy, detail);
    }

    private ItemQueryOptions itemOptions() {
        return new ItemQueryOptions(itemLocateMode, itemLocateType, scope, parsedRange(), lazy, detail);
    }

    private @Nullable String selectedCommand() {
        if (chunkTab) return chunkFilter.command(chunkHasMobs);
        if (itemTab) {
            var options = itemOptions();
            return options.validationError() == null ? options.command() : null;
        }
        if (entityTab && locateMode) {
            if (locateBlockOnly || locateOrigin != null || locateTickKind != null) return null;
            var options = locateOptions();
            return options.validationError() == null ? options.command() : null;
        }
        if (entityTab) {
            var options = entityOptions();
            return options.validationError() == null ? options.command() : null;
        }
        if (category < 0) return "entitydetective mob cap";
        var options = options();
        return options.validationError() == null ? options.command() : null;
    }

    private boolean hasChatCommand(@Nullable String command) {
        var connection = getClient().getConnection();
        if (connection == null || command == null) return false;
        var parsed = connection.commandSuggestions().parse(command, connection.getSuggestionsProvider()).parseResults();
        return !parsed.getReader().canRead() && parsed.getExceptions().isEmpty()
                && parsed.getContext().getCommand() != null;
    }

    private void updateFallback() {
        boolean supported = isSupported();
        fallback.visibleProperty().set(!supported && hasChatCommand(selectedCommand()), MobCapScreen.class);
    }

    private boolean isSupported() {
        if (chunkTab) return ClientPlayNetworking.canSend(ChunkLoaderNetworking.Request.TYPE)
                || (!chunkHasMobs && ClientPlayNetworking.canSend(ChunkLoaderNetworking.LegacyRequest.TYPE));
        if (itemTab) return ClientPlayNetworking.canSend(ItemNetworking.Request.TYPE);
        if (entityTab && locateMode && locateTickKind != null)
            return ClientPlayNetworking.canSend(EntityLocateNetworking.ScheduledRequest.TYPE);
        if (entityTab && locateMode && locateOrigin != null)
            return ClientPlayNetworking.canSend(EntityLocateNetworking.OriginRequest.TYPE);
        if (entityTab && locateMode) return locateBlockOnly
                ? ClientPlayNetworking.canSend(EntityLocateNetworking.BlockRequest.TYPE)
                : ClientPlayNetworking.canSend(EntityLocateNetworking.Request.TYPE);
        if (entityTab) return ClientPlayNetworking.canSend(EntitySummaryNetworking.Request.TYPE);
        return category < 0 ? ClientPlayNetworking.canSend(MobCapNetworking.Request.TYPE)
                : ClientPlayNetworking.canSend(MobQueryNetworking.Request.TYPE);
    }

    private void runChatFallback() {
        String command = selectedCommand();
        var connection = getClient().getConnection();
        if (connection != null && hasChatCommand(command)) {
            connection.sendCommand(command);
            close();
        } else {
            showMessage(Component.translatable("entity-detective.dashboard.unavailable"));
        }
    }

    private void queueRefresh(boolean debounce) {
        waitingTicks = 0;
        scheduler.cancel();
        String validationError = chunkTab ? null : itemTab ? itemOptions().validationError()
                : entityTab && locateMode ? locateOptions().validationError()
                : entityTab ? entityOptions().validationError()
                : category < 0 ? null : options().validationError();
        if (validationError != null) {
            showMessage(Component.translatable(validationError));
            updateFallback();
            return;
        }
        if (!isSupported()) {
            showMessage(Component.translatable("entity-detective.dashboard.unavailable"));
            updateFallback();
            return;
        }
        scheduler.schedule(elapsedMillis(), debounce);
        showMessage(Component.translatable("entity-detective.dashboard.pending"));
        updateFallback();
    }

    private void sendRefresh() {
        requestId = ++nextRequestId;
        waitingTicks = 200;
        showMessage(Component.translatable("entity-detective.dashboard.loading"));
        if (chunkTab && ClientPlayNetworking.canSend(ChunkLoaderNetworking.Request.TYPE))
            ClientPlayNetworking.send(new ChunkLoaderNetworking.Request(requestId, chunkFilter, chunkHasMobs));
        else if (chunkTab) ClientPlayNetworking.send(new ChunkLoaderNetworking.LegacyRequest(requestId, chunkFilter));
        else if (itemTab) ClientPlayNetworking.send(new ItemNetworking.Request(requestId, itemOptions()));
        else if (entityTab && locateMode && locateTickKind != null)
            ClientPlayNetworking.send(new EntityLocateNetworking.ScheduledRequest(requestId, locateOptions(),
                    locateTickKind == EntityProfiler.DashboardKind.SCHEDULED_FLUID, locateOrigin));
        else if (entityTab && locateMode && locateOrigin != null)
            ClientPlayNetworking.send(new EntityLocateNetworking.OriginRequest(requestId, locateOptions(), locateBlockOnly, locateOrigin));
        else if (entityTab && locateMode && locateBlockOnly)
            ClientPlayNetworking.send(new EntityLocateNetworking.BlockRequest(requestId, locateOptions()));
        else if (entityTab && locateMode) ClientPlayNetworking.send(new EntityLocateNetworking.Request(requestId, locateOptions()));
        else if (entityTab) ClientPlayNetworking.send(new EntitySummaryNetworking.Request(requestId, entityOptions()));
        else if (category < 0) ClientPlayNetworking.send(new MobCapNetworking.Request(requestId));
        else ClientPlayNetworking.send(new MobQueryNetworking.Request(requestId, options()));
    }

    private void showCap(MobCapNetworking.Response response) {
        waitingTicks = 0;
        if (response.status() != MobCapNetworking.Status.OK) {
            handleStatus(response.status().name());
            return;
        }
        lastCap = response;
        lastMobs = null;
        lastMessage = null;
        renderCap(response);
    }

    private void renderCap(MobCapNetworking.Response response) {
        clearResults();
        int y = addLine(Component.translatable("entity-detective.dashboard.dimension", response.dimension()), 8);
        if (response.rows().isEmpty()) y = addLine(Component.translatable("entity-detective.dashboard.no_data"), y);
        for (var row : response.rows()) {
            String value = row.max() <= 0 ? Component.translatable("entity-detective.dashboard.no_cap").getString()
                    : String.format(Locale.ROOT, "%d / %d (%.0f%%)", row.current(), row.max(), 100.0 * row.current() / row.max());
            y = addLine(Component.literal(row.category() + ": " + value), y);
        }
        finishResults(y);
    }

    private void showMobs(MobQueryNetworking.Response response) {
        waitingTicks = 0;
        if (response.status() != MobQueryNetworking.Status.OK) {
            handleStatus(response.status().name());
            return;
        }

        lastMobs = response;
        lastCap = null;
        lastMessage = null;
        renderMobs(response);
    }

    private void handleScheduledLocate(EntityLocateNetworking.ScheduledResponse response) {
        if (response.status() == EntityLocateNetworking.ScheduledStatus.STARTED) {
            waitingTicks = Integer.MAX_VALUE;
            showMessage(Component.translatable("entity-detective.locate.scheduled_scanning"));
        } else if (response.status() == EntityLocateNetworking.ScheduledStatus.OK
                && response.result() != null && response.result().id() == response.id()
                && response.result().status() == MobQueryNetworking.Status.OK) {
            showMobs(response.result());
        } else {
            waitingTicks = 0;
            if (response.status() == EntityLocateNetworking.ScheduledStatus.BUSY)
                showMessage(Component.translatable("entity-detective.profile.busy"));
            else handleStatus(response.status() == EntityLocateNetworking.ScheduledStatus.OK
                    ? "ERROR" : response.status().name());
        }
    }

    private void showItems(ItemNetworking.Response response) {
        waitingTicks = 0;
        if (response.status() != MobQueryNetworking.Status.OK) {
            handleStatus(response.status().name());
            return;
        }
        lastItems = response;
        lastCap = null;
        lastMobs = null;
        lastMessage = null;
        renderItems(response);
    }

    private void showChunks(ChunkLoaderNetworking.Response response) {
        waitingTicks = 0;
        if (response.status() != MobQueryNetworking.Status.OK) {
            handleStatus(response.status().name());
            return;
        }
        lastChunks = response;
        lastMessage = null;
        renderChunks(response);
    }

    private void renderChunks(ChunkLoaderNetworking.Response response) {
        clearResults();
        int y = 8;
        if (response.rows().isEmpty()) {
            y = addLine(Component.translatable(chunkHasMobs
                    ? "entity-detective.chunks.no_mob_results" : "entity-detective.chunks.no_results"), y);
        } else {
            y = addLine(Component.translatable("entity-detective.chunks.summary",
                    response.portals(), response.stasis()), y);
            y = addLine(Component.translatable("entity-detective.chunks.lazy_summary",
                    response.overworldLazy(), response.netherLazy()), y);
            for (var row : response.rows()) y = addChunkRow(row, y);
        }
        if (response.truncated()) y = addLine(Component.translatable("entity-detective.chunks.truncated"), y);
        finishResults(y);
    }

    record ChunkPart(String text, @Nullable ChunkLoaderNetworking.Endpoint endpoint) {}

    static List<ChunkPart> chunkParts(ChunkLoaderNetworking.Row row) {
        var parts = new ArrayList<ChunkPart>();
        parts.add(new ChunkPart(Component.translatable(row.type() == LoaderType.PORTAL
                ? "entity-detective.chunks.portal" : "entity-detective.chunks.pearl").getString() + " ", null));
        var primary = row.primary();
        var paired = row.paired();
        if (paired != null) {
            if (primary.dimension().endsWith(":the_nether")) {
                parts.add(chunkEndpointPart(primary));
                parts.add(new ChunkPart("  |  ", null));
                parts.add(chunkEndpointPart(paired));
            } else {
                parts.add(chunkEndpointPart(paired));
                parts.add(new ChunkPart("  |  ", null));
                parts.add(chunkEndpointPart(primary));
            }
        } else if (row.type() == LoaderType.PORTAL && primary.dimension().endsWith(":overworld")) {
            parts.add(new ChunkPart(Component.translatable("entity-detective.chunks.unconfirmed_nether").getString(), null));
            parts.add(new ChunkPart("  |  ", null));
            parts.add(chunkEndpointPart(primary));
        } else {
            parts.add(chunkEndpointPart(primary));
            if (row.type() == LoaderType.PORTAL && primary.dimension().endsWith(":the_nether")) {
                parts.add(new ChunkPart("  |  ", null));
                parts.add(new ChunkPart(Component.translatable("entity-detective.chunks.unconfirmed_overworld").getString(), null));
            }
        }
        return parts;
    }

    private static ChunkPart chunkEndpointPart(ChunkLoaderNetworking.Endpoint endpoint) {
        String dimension = switch (endpoint.dimension()) {
            case "minecraft:overworld" -> Component.translatable("entity-detective.chunks.overworld").getString();
            case "minecraft:the_nether" -> Component.translatable("entity-detective.chunks.nether").getString();
            case "minecraft:the_end" -> Component.translatable("entity-detective.chunks.end").getString();
            default -> endpoint.dimension();
        };
        String text = dimension + " (" + endpoint.chunkX() + ", " + endpoint.chunkZ() + ")";
        if (endpoint.lazyMobs() > 0) text += " [" + Component.translatable(
                "entity-detective.chunks.lazy_compact", endpoint.lazyMobs()).getString() + "]";
        return new ChunkPart(text, endpoint);
    }

    private int addChunkRow(ChunkLoaderNetworking.Row row, int y) {
        var parts = chunkParts(row);
        int width = 16;
        for (var part : parts) width += getClient().font.width(part.text());
        var bounds = results.getBounds();
        if (width > bounds.width) results.setBounds(bounds.x, bounds.y, width, bounds.height);
        int x = 8;
        for (var part : parts) {
            int partWidth = getClient().font.width(part.text());
            var endpoint = part.endpoint();
            boolean clickable = endpoint != null && getClient().player != null && sameChunkDimension(endpoint.dimension(),
                    getClient().player.level().dimension().identifier().toString());
            var label = new TLabelElement(clickable
                    ? Component.literal(part.text()).withStyle(ChatFormatting.GREEN, ChatFormatting.UNDERLINE)
                    : Component.literal(part.text()));
            label.setBounds(x, y, partWidth, 12);
            if (clickable) {
                var link = new TClickableWidget();
                link.setBounds(x, y, partWidth, 12);
                link.tooltipProperty().set(element -> TTooltip.of(
                        Component.translatable("entity-detective.mob.tp_hint")), MobCapScreen.class);
                link.eClicked.addListener(ignored -> {
                    String tp = String.format(Locale.ROOT, "/tp @s %d ~ %d",
                            endpoint.chunkX() * 16L + 8, endpoint.chunkZ() * 16L + 8);
                    getClient().gui.setScreen(new ChatScreen(tp, false));
                });
                results.addRel(link);
                label.setBounds(0, 0, partWidth, 12);
                link.addRel(label);
            } else results.addRel(label);
            x += partWidth;
        }
        return y + 12;
    }

    static boolean sameChunkDimension(String target, String current) {
        return target.equals(current);
    }

    private void renderItems(ItemNetworking.Response response) {
        clearResults();
        int y = 8;
        for (var row : response.rows()) {
            if (row.kind() == ItemNetworking.Kind.WORLD) {
                y = addLine(Component.translatable("entity-detective.item.world_count",
                        row.dimension(), row.itemCount(), row.entityCount()), y);
            } else if (row.kind() == ItemNetworking.Kind.TYPE) {
                String prefix = Component.translatable("entity-detective.item.type_prefix",
                        row.itemCount(), row.entityCount()).getString();
                if (getClient().font.width(prefix) > Math.max(100, results.getBounds().width - 16) - 40) {
                    y = addProfileLine(Component.literal(prefix), y);
                    prefix = "  ";
                }
                y = addLinkedLine(prefix, row.type(), "", y,
                        Component.translatable("entity-detective.item.link_hint"),
                        () -> openItemLocate(row.type(), scope, parsedRange()));
            } else {
                boolean sameDimension = getClient().player != null
                        && row.dimension().equals(getClient().player.level().dimension().identifier().toString());
                if (row.kind() == ItemNetworking.Kind.CHUNK) {
                    String coords = "(" + row.chunkX() + ", " + row.chunkZ() + ")";
                    String suffix = Component.translatable("entity-detective.item.chunk_count",
                            row.itemCount(), row.entityCount()).getString();
                    if (itemLocateMode && !detail) suffix += "  " + itemLocateType;
                    if (sameDimension) {
                        String tp = String.format(Locale.ROOT, "/tp @s %d ~ %d",
                                row.chunkX() * 16L + 8, row.chunkZ() * 16L + 8);
                        y = addLinkedLine("Chunk ", coords, suffix, y, tp);
                    } else y = addLine(Component.literal("Chunk " + coords + suffix), y);
                } else {
                    String coords = String.format(Locale.ROOT, "[%.1f, %.1f, %.1f]", row.x(), row.y(), row.z());
                    String suffix = "  " + row.itemCount() + " x " + row.type();
                    if (sameDimension) {
                        String tp = String.format(Locale.ROOT, "/tp @s %.1f %.1f %.1f", row.x(), row.y(), row.z());
                        y = addLinkedLine("  ", coords, suffix, y, tp);
                    } else y = addLine(Component.literal("  " + coords + suffix), y);
                }
            }
        }
        if (response.rows().isEmpty()) y = addLine(Component.translatable("entity-detective.item.no_results"), y);
        if (response.truncated()) y = addLine(Component.translatable("entity-detective.mob.truncated"), y);
        finishResults(y);
    }

    private void renderMobs(MobQueryNetworking.Response response) {
        clearResults();
        int y = 8;
        if (entityTab && locateMode && locateTickKind != null)
            y = addLine(Component.translatable("entity-detective.locate.scheduled_results"), y);
        for (var row : response.rows()) {
            Component text = switch (row.kind()) {
                case WORLD -> Component.translatable(entityTab ? "entity-detective.entity.world_count"
                        : "entity-detective.mob.world_count", row.dimension(), row.count());
                case TYPE -> Component.literal("  " + row.count() + "  " + row.type());
                case CHUNK -> Component.literal("Chunk (" + row.chunkX() + ", " + row.chunkZ() + ")"
                        + chunkDescription(row.count(), locateType, entityTab && locateMode && !detail));
                case ENTITY -> Component.literal(String.format(Locale.ROOT, "  [%.1f, %.1f, %.1f] %s%s%s", row.x(), row.y(), row.z(),
                        row.type(), row.name().isEmpty() ? "" : " \"" + row.name() + "\"",
                        row.reason().isEmpty() ? "" : " (" + row.reason() + ")"));
            };
            String tp = null;
            if (getClient().player != null && row.dimension().equals(getClient().player.level().dimension().identifier().toString())) {
                if (row.kind() == MobQueryNetworking.Kind.CHUNK) {
                    tp = String.format(Locale.ROOT, "/tp @s %d ~ %d", row.chunkX() * 16 + 8, row.chunkZ() * 16 + 8);
                } else if (row.kind() == MobQueryNetworking.Kind.ENTITY) {
                    tp = String.format(Locale.ROOT, "/tp @s %.1f %.1f %.1f", row.x(), row.y(), row.z());
                }
            }
            if (entityTab && !locateMode && row.kind() == MobQueryNetworking.Kind.TYPE) {
                y = addLinkedLine("  " + row.count() + "  ", row.type(), "", y,
                        Component.translatable("entity-detective.locate.link_hint"),
                        () -> openLocate(row.type(), scope, parsedRange(), false, null));
            } else if (tp != null && row.kind() == MobQueryNetworking.Kind.CHUNK) {
                String coordinates = "(" + row.chunkX() + ", " + row.chunkZ() + ")";
                y = addLinkedLine("Chunk ", coordinates,
                        chunkDescription(row.count(), locateType, entityTab && locateMode && !detail), y, tp);
            } else if (tp != null && row.kind() == MobQueryNetworking.Kind.ENTITY) {
                String coordinates = String.format(Locale.ROOT, "[%.1f, %.1f, %.1f]", row.x(), row.y(), row.z());
                String description = " " + row.type() + (row.name().isEmpty() ? "" : " \"" + row.name() + "\"")
                        + (row.reason().isEmpty() ? "" : " (" + row.reason() + ")");
                y = addLinkedLine("  ", coordinates, description, y, tp);
            } else {
                y = addLine(text, y);
            }
        }
        if (response.rows().isEmpty()) y = addLine(Component.translatable(
                entityTab && locateMode && locateTickKind != null ? "entity-detective.locate.scheduled_no_results"
                        : entityTab ? "entity-detective.entity.no_results" : "entity-detective.mob.no_results"), y);
        if (response.truncated()) y = addLine(Component.translatable("entity-detective.mob.truncated"), y);
        finishResults(y);
    }

    static String chunkDescription(long count, String type, boolean showType) {
        return "  -  " + count + (showType ? " " + type : "");
    }

    private void handleStatus(String status) {
        if ("COOLDOWN".equals(status) && scheduler.retryAfterCooldown(elapsedMillis())) {
            showMessage(Component.translatable("entity-detective.dashboard.retrying"));
            return;
        }
        String key = switch (status) {
            case "DENIED" -> "entity-detective.dashboard.denied";
            case "COOLDOWN" -> "entity-detective.dashboard.cooldown";
            case "INVALID" -> itemTab ? "entity-detective.item.unknown_type"
                    : entityTab && locateMode ? "entity-detective.locate.invalid_type"
                    : entityTab ? "entity-detective.entity.invalid_combination" : "entity-detective.mob.invalid_combination";
            case "WORLD_UNAVAILABLE" -> "entity-detective.mob.world_unavailable";
            default -> "entity-detective.dashboard.error";
        };
        showMessage(Component.translatable(key));
    }

    private void clearResults() {
        results.clear();
        if (chunkTab) {
            var bounds = results.getBounds();
            results.setBounds(bounds.x, bounds.y, Math.max(100, page.getBounds().width - 40), bounds.height);
        }
    }

    private void showMessage(Component message) {
        lastMessage = message;
        lastCap = null;
        lastMobs = null;
        lastItems = null;
        lastChunks = null;
        renderMessage(message);
    }

    private void renderMessage(Component message) {
        clearResults();
        finishResults(addLine(message, 8));
    }

    private void finishResults(int height) {
        var bounds = results.getBounds();
        results.setBounds(bounds.x, bounds.y, bounds.width, Math.max(40, height + 8));
        scrollbar.refresh();
        if (horizontalScrollbar != null) horizontalScrollbar.refresh();
    }

    private int addLine(Component text, int y) {
        int width = Math.max(100, results.getBounds().width - 16);
        var label = new TLabelElement(text);
        label.setBounds(8, y, width, 18);
        label.wrapTextProperty().set(true, MobCapScreen.class);
        int height = Math.max(18, label.getTextHeight());
        label.setBounds(8, y, width, height);
        results.addRel(label);
        return y + height + 2;
    }

    private int addLinkedLine(String prefix, String coordinates, String suffix, int y, String teleport) {
        return addLinkedLine(prefix, coordinates, suffix, y,
                Component.translatable("entity-detective.mob.tp_hint"),
                () -> getClient().gui.setScreen(new ChatScreen(teleport, false)));
    }

    private int addLinkedLine(String prefix, String coordinates, String suffix, int y, Component tooltip, Runnable action) {
        int width = Math.max(100, results.getBounds().width - 16);
        int prefixWidth = getClient().font.width(prefix);
        int linkWidth = Math.min(getClient().font.width(coordinates), width - prefixWidth);
        var linkText = new TLabelElement(Component.literal(coordinates)
                .withStyle(ChatFormatting.GREEN, ChatFormatting.UNDERLINE));
        linkText.setBounds(0, 0, linkWidth, 18);
        linkText.wrapTextProperty().set(true, MobCapScreen.class);
        int linkHeight = Math.max(18, linkText.getTextHeight());
        linkText.setBounds(0, 0, linkWidth, linkHeight);
        var link = new TClickableWidget();
        link.setBounds(8 + prefixWidth, y, linkWidth, linkHeight);
        link.tooltipProperty().set(element -> TTooltip.of(tooltip), MobCapScreen.class);
        link.eClicked.addListener(ignored -> action.run());
        results.addRel(link);
        link.addRel(linkText);

        var prefixLabel = new TLabelElement(Component.literal(prefix));
        prefixLabel.setBounds(8, y, prefixWidth, 18);
        results.addRel(prefixLabel);
        int suffixWidth = width - prefixWidth - linkWidth;
        int suffixY = y;
        int suffixX = 8 + prefixWidth + linkWidth;
        if (linkHeight > 18 || suffixWidth < 40) {
            suffixX = 8;
            suffixY += linkHeight;
            suffixWidth = width;
        }
        var suffixLabel = new TLabelElement(Component.literal(suffix));
        suffixLabel.setBounds(suffixX, suffixY, suffixWidth, 18);
        suffixLabel.wrapTextProperty().set(true, MobCapScreen.class);
        int suffixHeight = Math.max(18, suffixLabel.getTextHeight());
        suffixLabel.setBounds(suffixX, suffixY, suffixWidth, suffixHeight);
        results.addRel(suffixLabel);
        return Math.max(y + linkHeight, suffixY + suffixHeight) + 2;
    }

    @Override
    protected void tickCallback() {
        super.tickCallback();
        if (waitingTicks > 0 && --waitingTicks == 0) showMessage(Component.translatable("entity-detective.dashboard.timeout"));
        if (scheduler.takeIfReady(elapsedMillis())) sendRefresh();
        if (profilePending && !profileRunning && profileAckTicks > 0 && --profileAckTicks == 0) {
            profileMessage = Component.translatable("entity-detective.profile.ack_timeout");
            if (entityTab && profileMode) renderProfile();
        }
        if (hotspotPending && !hotspotRunning && hotspotAckTicks > 0 && --hotspotAckTicks == 0) {
            hotspotMessage = Component.translatable("entity-detective.hotspot.ack_timeout");
            if (hotspotTab) renderHotspot();
        }
        if (typesPending && typesWaitTicks > 0 && --typesWaitTicks == 0) {
            typesPending = false;
            setAvailableTypesMessage(Component.translatable("entity-detective.dashboard.timeout"));
        }
        if (typesScheduler.takeIfReady(elapsedMillis())) sendAvailableTypes();
    }

    private static long elapsedMillis() {
        return (System.nanoTime() - CLOCK_ORIGIN) / 1_000_000;
    }

    @Override
    protected void closeCallback() {
        if (entityTab && profileMode) profileScroll = page.scrollAmountProperty().get();
        else if (hotspotTab) hotspotScroll = page.scrollAmountProperty().get();
        else savedScroll = page.scrollAmountProperty().get();
        if (waitingTicks > 0 || scheduler.isPending()) refreshOnOpen = true;
        waitingTicks = 0;
        scheduler.cancel();
        invalidateAvailableTypes();
        super.closeCallback();
    }
}
