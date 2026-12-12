package dev.waview.app;

import android.animation.ValueAnimator;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

final class Dashboard {
    private static final int HOME = 0, MEDIA = 1, SETTINGS = 2, HISTORY = 3, SETUP = 4;
    private static final int PAGE = 100;
    private final MainActivity activity;
    private final CalmUi ui;
    private final LinearLayout root, nav, searchArea;
    private final HorizontalSwipeLayout content;
    private final Button[] tabs = new Button[3];
    private final View back, overflow, searchAction;
    private final ImageView logo;
    private final TextView title, historyAvatar;
    private EditText searchInput;
    private final int[] positions = new int[4];
    private final int[] offsets = new int[4];
    private final int[] limits = {PAGE, PAGE, PAGE, PAGE};
    private final AttachmentCards attachmentCards;
    private final MediaFilters mediaFilters;
    private final SetupCheck setupCheck;
    private final Runnable searchRefresh = this::refresh;
    private final Runnable showLoadingMessage = this::displayLoading;

    private String query = "";
    private String historySource, historyApp, historyKey, historyFallback, historyTitle;
    private String historyQuery = "";
    private int page = HOME;
    private int setupOrigin = HOME;
    private int generation;
    private boolean active, granted, ready, paused, restoring, imeVisible;
    private ListView list;
    private ScrollView settingsScroll;
    private TextView captureTitle, captureDetail, emptyTitle, emptyDetail, storage, archiveState;
    private Button enableAccess, emptyAction, more;
    private Button retention, pauseAction, revokeAccess;
    private View captureDot, captureCard, accessDivider, revokeDivider;
    private TextView homeHeading, searchSummary, homeStats;
    private TextView mediaSummary;
    private LinearLayout empty;
    private Conversations conversations;
    private List<MessageStore.Preview> visiblePreviews = Collections.emptyList();
    private MessageStore.PageKey nextPage;

    Dashboard(MainActivity activity, LinearLayout root, Bundle state) {
        this.activity = activity;
        this.root = root;
        ui = new CalmUi(activity);
        attachmentCards = new AttachmentCards(activity, ui);
        mediaFilters = new MediaFilters(activity, ui, state, this::applyMediaFilters);
        setupCheck = new SetupCheck(activity, ui, state, () -> {
            mediaFilters.reset();
            positions[MEDIA] = offsets[MEDIA] = 0;
            navigate(MEDIA);
        });
        if (state != null) {
            page = state.getInt("screen", HOME);
            setupOrigin = state.getInt("setup_origin", HOME);
            query = state.getString("search", "");
            historySource = state.getString("history_source");
            historyApp = state.getString("history_app");
            historyKey = state.getString("history_key");
            historyFallback = state.getString("history_fallback");
            historyTitle = state.getString("history_title");
            historyQuery = state.getString("history_query", "");
            if (page == HISTORY && historyKey == null) page = HOME;
            restoreArray(state, "positions", positions);
            restoreArray(state, "offsets", offsets);
            restoreArray(state, "limits", limits);
        }
        LinearLayout bar = ui.row();
        ui.pad(bar, 16, 2, 12, 2);
        back = ui.iconButton("Back to conversations", "Back");
        back.setOnClickListener(view -> goBack());
        bar.addView(back, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        logo = new ImageView(activity);
        logo.setImageResource(activity.getResources().getIdentifier("ic_waview", "drawable", activity.getPackageName()));
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        bar.addView(logo, new LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)));
        historyAvatar = ui.medium("", CalmUi.BODY,
                ui.palette == AppAppearance.LIGHT ? ui.palette.accent : ui.palette.text);
        historyAvatar.setGravity(Gravity.CENTER);
        historyAvatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        historyAvatar.setBackground(ui.shape(ui.palette.selection, 20, false));
        bar.addView(historyAvatar, new LinearLayout.LayoutParams(ui.dp(38), ui.dp(38)));
        title = ui.heading("", CalmUi.TITLE);
        ui.pad(title, 8, 0, 4, 0);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        searchAction = ui.iconButton("Search saved previews", "Search");
        searchAction.setOnClickListener(view -> {
            searchInput.requestFocus();
            activity.getSystemService(InputMethodManager.class).showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT);
        });
        bar.addView(searchAction, new LinearLayout.LayoutParams(ui.dp(CalmUi.TARGET), ui.dp(CalmUi.TARGET)));
        overflow = ui.iconButton("More actions", "More");
        overflow.setOnClickListener(this::menu);
        bar.addView(overflow, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        root.addView(bar);
        root.addView(ui.divider());
        searchArea = ui.column();
        ui.pad(searchArea, 16, 10, 16, 4);
        searchArea.addView(searchField(), new LinearLayout.LayoutParams(-1, -2));
        root.addView(searchArea);
        root.addView(mediaFilters.view);
        content = new HorizontalSwipeLayout(activity, ui.dp(64),
                () -> page <= SETTINGS && !imeVisible, this::swipeTab);
        content.followFinger(page -> true);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(ui.divider());
        nav = ui.row();
        nav.setGravity(Gravity.BOTTOM);
        nav.setBackgroundColor(ui.palette.surface);
        ui.pad(nav, 12, 5, 12, 5);
        buildNav();
        root.addView(nav);
        render();
    }

    private static void restoreArray(Bundle state, String key, int[] destination) {
        int[] values = state.getIntArray(key);
        if (values != null && values.length == destination.length) {
            System.arraycopy(values, 0, destination, 0, values.length);
        }
    }

    void save(Bundle state) {
        rememberPosition();
        state.putInt("screen", page);
        state.putInt("setup_origin", setupOrigin);
        setupCheck.save(state);
        mediaFilters.save(state);
        state.putString("search", query);
        state.putString("history_source", historySource);
        state.putString("history_app", historyApp);
        state.putString("history_key", historyKey);
        state.putString("history_fallback", historyFallback);
        state.putString("history_title", historyTitle);
        state.putString("history_query", historyQuery);
        state.putIntArray("positions", positions);
        state.putIntArray("offsets", offsets);
        state.putIntArray("limits", limits);
    }

    void start() {
        active = true;
        refresh();
    }

    void stop() {
        active = false;
        generation++;
        setupCheck.pause();
        root.removeCallbacks(searchRefresh);
        root.removeCallbacks(showLoadingMessage);
        rememberPosition();
    }

    void setImeVisible(boolean visible) {
        imeVisible = visible;
        nav.setVisibility(visible ? View.GONE : View.VISIBLE);
        updateHomeHeader();
    }

    boolean goBack() {
        if (page == HOME) return false;
        navigate(page == SETUP ? setupOrigin : HOME);
        return true;
    }

    void cleared() {
        attachmentCards.clearCache();
        setupCheck.reset();
        refresh();
    }

    void dropThumbnailCache() {
        attachmentCards.clearCache();
    }

    private void openSetup() {
        setupOrigin = page == SETTINGS ? SETTINGS : HOME;
        navigate(SETUP);
    }

    private void rememberPosition() {
        if (!restoring && list != null && list.getChildCount() > 0) {
            positions[page] = list.getFirstVisiblePosition();
            offsets[page] = list.getChildAt(0).getTop() - list.getPaddingTop();
        } else if (settingsScroll != null) {
            offsets[SETTINGS] = settingsScroll.getScrollY();
        }
    }

    private void navigate(int destination) {
        if (page == destination) return;
        boolean tabs = page <= SETTINGS && destination <= SETTINGS;
        int direction = Integer.compare(destination, page);
        rememberPosition();
        root.removeCallbacks(searchRefresh);
        generation++;
        View focused = activity.getCurrentFocus();
        if (focused instanceof EditText) {
            activity.getSystemService(InputMethodManager.class)
                    .hideSoftInputFromWindow(focused.getWindowToken(), 0);
            focused.clearFocus();
        }
        page = destination;
        render();
        if (tabs) {
            content.revealPage(direction);
        } else if (ValueAnimator.areAnimatorsEnabled()) {
            content.setAlpha(0.88f);
            content.animate().alpha(1f).setDuration(120).start();
        }
        refresh();
    }

    private void swipeTab(int direction) {
        int destination = page + direction;
        if (destination >= HOME && destination <= SETTINGS) navigate(destination);
    }

    private void open(MessageStore.Conversation item) {
        historySource = item.source;
        historyApp = item.app;
        historyKey = item.key;
        historyFallback = item.fallbackChat;
        historyTitle = item.title;
        historyQuery = query.trim();
        positions[HISTORY] = offsets[HISTORY] = 0;
        limits[HISTORY] = PAGE;
        navigate(HISTORY);
    }

    private void menu(View anchor) {
        PopupMenu popup = new PopupMenu(activity, anchor);
        if (page == HOME) popup.getMenu().add("Import ZIP").setOnMenuItemClickListener(item -> {
            activity.chooseImport();
            return true;
        });
        boolean conversation = page == HISTORY;
        popup.getMenu().add(conversation ? "Export this conversation" : "Export all saved previews")
                .setOnMenuItemClickListener(item -> {
            if (conversation) activity.chooseConversationExport(historySource, historyApp, historyKey, historyFallback);
            else activity.chooseExport();
            return true;
        });
        popup.getMenu().add("Refresh").setOnMenuItemClickListener(item -> {
            activity.refreshDashboard();
            return true;
        });
        if (conversation) {
            popup.getMenu().add("Delete saved conversation").setOnMenuItemClickListener(item -> {
                activity.confirmDeleteConversation(historySource, historyApp, historyKey, historyFallback);
                return true;
            });
        }
        popup.show();
    }

    private void render() {
        setupCheck.hide();
        root.removeCallbacks(showLoadingMessage);
        content.animate().cancel();
        content.setAlpha(1f);
        content.removeAllViews();
        list = null;
        nextPage = null;
        visiblePreviews = Collections.emptyList();
        restoring = true;
        settingsScroll = null;
        captureTitle = captureDetail = null;
        captureDot = captureCard = null;
        accessDivider = null;
        pauseAction = revokeAccess = null;
        revokeDivider = null;
        enableAccess = emptyAction = null;
        homeStats = null;
        searchArea.setVisibility(page == HOME ? View.VISIBLE : View.GONE);
        mediaFilters.view.setVisibility(page == MEDIA ? View.VISIBLE : View.GONE);
        back.setVisibility(page == HISTORY || page == SETUP ? View.VISIBLE : View.GONE);
        back.setContentDescription(page == SETUP ? "Back" : "Back to conversations");
        logo.setVisibility(page == HOME ? View.VISIBLE : View.GONE);
        historyAvatar.setVisibility(page == HISTORY ? View.VISIBLE : View.GONE);
        historyAvatar.setText(page == HISTORY && historyTitle != null ? initials(historyTitle) : "");
        searchAction.setVisibility(page == HOME ? View.VISIBLE : View.GONE);
        title.setText(page == SETUP ? "Check setup" : page == HISTORY ? historyTitle
                : page == MEDIA ? "Media" : page == SETTINGS ? "Settings" : "WAView");
        overflow.setVisibility(page == HOME || page == HISTORY ? View.VISIBLE : View.GONE);
        View screen;
        if (page == SETUP) {
            screen = setupCheck.build();
        } else if (page == SETTINGS) {
            screen = settings();
        } else {
            list = feed();
            screen = list;
        }
        screen.setAccessibilityPaneTitle(page == HOME ? "Chats" : title.getText());
        content.addView(screen, new FrameLayout.LayoutParams(-1, -1));
        updateSelectedTab();
    }

    private void buildNav() {
        String[] labels = {"Chats", "Media", "Settings"};
        for (int index = 0; index < labels.length; index++) {
            final int destination = index;
            Button button = ui.button(labels[index], ui.palette.background);
            tabs[index] = button;
            button.setMinWidth(0);
            button.setMinimumWidth(0);
            button.setTextSize(13);
            ui.pad(button, 4, 6, 4, 6);
            button.setCompoundDrawablePadding(ui.dp(2));
            button.setOnClickListener(view -> navigate(destination));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
            params.setMarginStart(ui.dp(3));
            params.setMarginEnd(ui.dp(3));
            nav.addView(button, params);
        }
    }

    private void updateSelectedTab() {
        int selectedTab = page == HISTORY ? HOME : page == SETUP ? setupOrigin : page;
        for (int index = 0; index < tabs.length; index++) {
            Button button = tabs[index];
            boolean selected = index == selectedTab;
            button.setSelected(selected);
            button.setBackground(ui.tap(selected ? ui.palette.selection : ui.palette.surface, 22, false));
            int foreground = selected && ui.palette == AppAppearance.LIGHT ? ui.palette.accent
                    : selected ? ui.palette.text : ui.palette.muted;
            button.setTextColor(foreground);
            button.setCompoundDrawablesRelativeWithIntrinsicBounds(null,
                    ui.glyph(button.getText() + (selected ? " selected" : ""), foreground), null, null);
        }
    }

    private ListView feed() {
        ListView view = new ListView(activity);
        ui.pad(view, 16, 0, 16, 6);
        view.setDivider(null);
        if (page == HISTORY) view.setBackgroundColor(ui.palette.conversation);
        view.setClipToPadding(false);
        view.setItemsCanFocus(true);
        LinearLayout header = ui.column();
        ui.pad(header, 0, 12, 0, 8);
        if (page == HOME) {
            captureCard = buildCaptureCard();
            header.addView(captureCard);
            homeHeading = section(header, "", null);
            searchSummary = ui.text("", 13, ui.palette.muted);
            searchSummary.setVisibility(View.GONE);
            searchSummary.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            header.addView(searchSummary);
            updateHomeHeader();
        } else if (page == MEDIA) {
            mediaSummary = ui.text("No files available to save in this list.", 13, ui.palette.muted);
            ui.pad(mediaSummary, 0, 4, 0, 0);
            mediaSummary.setVisibility(View.GONE);
            header.addView(mediaSummary);
        } else {
            section(header, "Saved history", sourceLabel(historyApp));
            if (!historyQuery.isEmpty()) {
                header.addView(ui.text("Showing messages matching your search", 13, ui.palette.muted));
                Button all = ui.button("Show all messages", ui.palette.tint);
                all.setOnClickListener(v -> {
                    historyQuery = "";
                    limits[HISTORY] = PAGE;
                    positions[HISTORY] = offsets[HISTORY] = 0;
                    render();
                    refresh();
                });
                header.addView(all, new LinearLayout.LayoutParams(-2, -2));
            }
        }
        empty = ui.column();
        empty.setVisibility(View.GONE);
        empty.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        empty.setBackground(ui.shape(ui.palette.surface, 18, true));
        ui.pad(empty, 16, 16, 16, 16);
        emptyTitle = ui.heading("", 17);
        emptyDetail = ui.text("", 14, ui.palette.muted);
        empty.addView(emptyTitle);
        empty.addView(emptyDetail);
        emptyAction = ui.button("", ui.palette.tint);
        empty.addView(emptyAction, new LinearLayout.LayoutParams(-2, -2));
        header.addView(empty);
        view.addHeaderView(header, null, false);
        more = ui.button(page == HISTORY ? "Load older previews" : "Load more", ui.palette.tint);
        more.setVisibility(View.GONE);
        more.setOnClickListener(v -> refresh(true));
        view.addFooterView(more, null, false);
        if (page == HOME) {
            conversations = new Conversations();
            view.setAdapter(conversations);
            view.setOnItemClickListener((parent, child, position, id) -> {
                Object item = parent.getItemAtPosition(position);
                if (item instanceof MessageStore.Conversation) open((MessageStore.Conversation) item);
            });
        } else {
            view.setAdapter(attachmentCards.adapter(page == MEDIA));
        }
        showLoading();
        return view;
    }

    private void applyMediaFilters() {
        if (page != MEDIA) return;
        positions[MEDIA] = offsets[MEDIA] = 0;
        limits[MEDIA] = PAGE;
        restoring = true;
        nextPage = null;
        visiblePreviews = Collections.emptyList();
        attachmentCards.replace(Collections.emptyList());
        more.setVisibility(View.GONE);
        mediaSummary.setVisibility(View.GONE);
        showLoading();
        list.setSelectionFromTop(0, 0);
        refresh();
    }

    private LinearLayout buildCaptureCard() {
        LinearLayout card = ui.row();
        card.setMinimumHeight(ui.dp(CalmUi.TARGET));
        card.setBackground(ui.tap(ui.palette.tint, 16, false));
        ui.pad(card, 12, 6, 12, 6);
        captureDot = new View(activity);
        LinearLayout.LayoutParams dot = new LinearLayout.LayoutParams(ui.dp(8), ui.dp(8));
        dot.setMarginEnd(ui.dp(8));
        card.addView(captureDot, dot);
        LinearLayout labels = ui.column();
        captureTitle = ui.medium("Notification capture", 14, ui.palette.text);
        labels.addView(captureTitle);
        homeStats = ui.text("", CalmUi.META, ui.palette.muted);
        labels.addView(homeStats);
        card.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView next = new ImageView(activity);
        next.setImageDrawable(ui.glyph("Next", ui.palette.muted));
        card.addView(next, new LinearLayout.LayoutParams(ui.dp(CalmUi.ICON), ui.dp(CalmUi.ICON)));
        card.setOnClickListener(view -> openSetup());
        card.setScreenReaderFocusable(true);
        return card;
    }

    private LinearLayout searchField() {
        LinearLayout field = ui.row();
        field.setBackground(ui.shape(ui.palette.tint, 26, false));
        EditText search = new EditText(activity);
        searchInput = search;
        search.setSingleLine(true);
        search.setTextSize(15);
        search.setTextColor(ui.palette.text);
        search.setHintTextColor(ui.palette.muted);
        search.setHint("Search saved previews");
        search.setText(query);
        search.setSelection(search.length());
        search.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        search.setBackground(null);
        search.setMinHeight(ui.dp(52));
        search.setCompoundDrawablesRelativeWithIntrinsicBounds(ui.glyph("Search", ui.palette.muted), null, null, null);
        search.setCompoundDrawablePadding(ui.dp(9));
        ui.pad(search, 14, 6, 0, 6);
        search.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            activity.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(view.getWindowToken(), 0);
            refresh();
            return true;
        });
        field.addView(search, new LinearLayout.LayoutParams(0, -2, 1));
        View clearSearch = ui.iconButton("Clear search", "Clear");
        clearSearch.setVisibility(query.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        clearSearch.setOnClickListener(view -> {
            if (view.hasFocus()) search.requestFocus();
            search.setText("");
        });
        field.addView(clearSearch, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void afterTextChanged(Editable s) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = s.toString();
                clearSearch.setVisibility(query.isEmpty() ? View.INVISIBLE : View.VISIBLE);
                updateHomeHeader();
                searchSummary.setVisibility(View.GONE);
                showLoading();
                more.setVisibility(View.GONE);
                conversations.replace(Collections.emptyList());
                nextPage = null;
                positions[HOME] = offsets[HOME] = 0;
                limits[HOME] = PAGE;
                restoring = true;
                list.setSelectionFromTop(0, 0);
                generation++;
                root.removeCallbacks(searchRefresh);
                root.postDelayed(searchRefresh, 160);
            }
        });
        return field;
    }

    private void updateHomeHeader() {
        if (captureCard == null) return;
        boolean searching = !query.trim().isEmpty();
        captureCard.setVisibility(searching || imeVisible ? View.GONE : View.VISIBLE);
        String heading = searching ? "Search results" : "Recent conversations";
        if (!heading.contentEquals(homeHeading.getText())) homeHeading.setText(heading);
    }

    private TextView section(LinearLayout container, String name, String detail) {
        TextView heading = ui.heading(name, 17);
        ui.pad(heading, 0, 13, 0, 5);
        container.addView(heading);
        if (detail != null && !detail.isEmpty()) container.addView(ui.text(detail, 13, ui.palette.muted));
        return heading;
    }

    private View settings() {
        settingsScroll = new ScrollView(activity);
        LinearLayout content = ui.column();
        ui.pad(content, 16, 5, 16, 14);

        section(content, "Appearance", "Choose a light, dark, or true-black theme.");
        action(settingsCard(content), "Theme · " + ui.palette.label, activity::chooseAppearance);

        section(content, "Capture", null);
        LinearLayout capture = settingsCard(content);
        captureTitle = ui.heading("", 15);
        captureDetail = ui.text("", 13, ui.palette.muted);
        ui.pad(captureTitle, 12, 9, 12, 0);
        ui.pad(captureDetail, 12, 0, 12, 8);
        capture.addView(captureTitle);
        capture.addView(captureDetail);
        capture.addView(ui.divider());
        enableAccess = action(capture, "Enable access", activity::notificationAccess);
        accessDivider = ui.divider();
        capture.addView(accessDivider);
        action(capture, "Check setup", this::openSetup);
        capture.addView(ui.divider());
        action(capture, "Media archive", activity::showArchiveSettings);
        archiveState = ui.text("", 13, ui.palette.muted);
        ui.pad(archiveState, 12, 0, 12, 10);
        capture.addView(archiveState);

        section(content, "Privacy", "Control notification access and automatic capture.");
        LinearLayout privacy = settingsCard(content);
        pauseAction = action(privacy, "Pause capture", activity::toggleCapturePause);
        revokeDivider = ui.divider();
        privacy.addView(revokeDivider);
        revokeAccess = action(privacy, "Revoke notification access", activity::revokeNotificationAccess);
        privacy.addView(ui.divider());
        action(privacy, "Privacy information", activity::showPrivacyInformation);

        section(content, "Import and export", "Transfer saved previews or manage encrypted backups.");
        LinearLayout transfer = settingsCard(content);
        action(transfer, "Import ZIP", activity::chooseImport);
        transfer.addView(ui.divider());
        action(transfer, "Export all saved previews", activity::chooseExport);
        transfer.addView(ui.divider());
        action(transfer, "Create encrypted backup", () -> activity.chooseBackup(false));
        transfer.addView(ui.divider());
        action(transfer, "Restore encrypted backup", () -> activity.chooseBackup(true));
        transfer.addView(ui.divider());
        action(transfer, "Refresh", activity::refreshDashboard);

        section(content, "Storage", null);
        LinearLayout disk = settingsCard(content);
        storage = ui.text("Checking storage…", 14, ui.palette.text);
        ui.pad(storage, 12, 10, 12, 10);
        disk.addView(storage);
        disk.addView(ui.divider());
        retention = action(disk, "Storage retention", () -> new RetentionSettings(activity).show());
        updateRetentionLabel();
        disk.addView(ui.divider());
        Button clear = action(disk, "Clear data", activity::confirmClear);
        clear.setTextColor(ui.palette.danger);
        settingsScroll.addView(content);
        ScrollView restore = settingsScroll;
        restore.post(() -> restore.scrollTo(0, offsets[SETTINGS]));
        return settingsScroll;
    }

    private LinearLayout settingsCard(LinearLayout content) {
        LinearLayout card = ui.column();
        card.setBackground(ui.shape(ui.palette.surface, 16, true));
        content.addView(card);
        return card;
    }

    private Button action(LinearLayout card, String label, Runnable callback) {
        Button button = ui.button(label, ui.palette.surface);
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        ui.pad(button, 12, 6, 12, 6);
        String icon = label.startsWith("Theme") ? "Settings"
                : label.equals("Clear data") ? "Delete"
                : label.startsWith("Storage") || label.contains("archive") ? "Storage"
                : label.contains("access") || label.contains("setup") || label.contains("capture") || label.contains("Privacy") ? "Shield"
                : "Transfer";
        button.setCompoundDrawablePadding(ui.dp(12));
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(
                ui.glyph(icon, label.equals("Clear data") ? ui.palette.danger : ui.palette.accent),
                null, ui.glyph("Next", ui.palette.muted), null);
        button.setOnClickListener(view -> callback.run());
        card.addView(button, new LinearLayout.LayoutParams(-1, -2));
        return button;
    }

    void setCapture(boolean granted, boolean connected) {
        this.granted = granted;
        paused = CapturePrivacy.paused(activity);
        ready = !paused && granted && connected;
        if (page == SETUP) {
            setupCheck.refresh(granted, connected, paused);
            return;
        }
        if (captureTitle == null) return;
        if (captureDot != null) captureDot.setBackground(ui.shape(ready ? ui.palette.signal : ui.palette.muted, 6, false));
        captureTitle.setText(paused ? "Capture paused"
                : ready ? "Capture active" : granted ? "Waiting for Android" : "Notification access required");
        if (captureDetail != null) captureDetail.setText(paused ? "Automatic notification capture and media archive are paused."
                : ready ? "New notification previews are saved on this device."
                : granted ? "Notification access is enabled. The listener is still connecting."
                : "Allow notification access to save WhatsApp previews.");
        int accessVisibility = granted ? View.GONE : View.VISIBLE;
        if (enableAccess != null) enableAccess.setVisibility(accessVisibility);
        if (accessDivider != null) accessDivider.setVisibility(accessVisibility);
        if (pauseAction != null) pauseAction.setText(paused ? "Resume capture" : "Pause capture");
        if (revokeAccess != null) revokeAccess.setVisibility(granted ? View.VISIBLE : View.GONE);
        if (revokeDivider != null) revokeDivider.setVisibility(granted ? View.VISIBLE : View.GONE);
    }

    void refresh() {
        refresh(false);
    }

    private void refresh(boolean append) {
        if (!active) return;
        MessageStore.PageKey before = append ? nextPage : null;
        if (append && before == null) return;
        root.removeCallbacks(searchRefresh);
        activity.updateCaptureStatus();
        if (page == SETUP) return;
        int request = ++generation;
        int screen = page;
        int limit = append ? PAGE : limits[screen];
        if (more != null && screen != SETTINGS) more.setEnabled(false);
        String term = query, historyTerm = historyQuery;
        String source = historySource, app = historyApp, key = historyKey, fallback = historyFallback;
        MessageStore.AttachmentType type = mediaFilters.type();
        MessageStore.Availability availability = mediaFilters.availability();
        if (screen == SETTINGS) {
            archiveState.setText(activity.archiveSummary());
            updateRetentionLabel();
        }
        CaptureService.STORAGE.execute(() -> {
            try {
                MessageStore store = MessageStore.get(activity);
                switch (screen) {
                    case SETTINGS:
                        MessageStore.StorageBreakdown stats = store.storageBreakdown();
                        deliver(request, () -> storage.setText(storageBreakdown(stats)));
                        break;
                    case HOME:
                        List<MessageStore.Conversation> chats = store.conversations(term, before, limit + 1);
                        MessageStore.StorageSummary home = !append && term.trim().isEmpty()
                                ? store.storageInfo() : null;
                        deliver(request, () -> {
                            if (home != null) homeStats.setText(
                                    countLabel(home.previews, "saved preview", "saved previews")
                                            + " · " + activity.archiveSummary());
                            showChats(chats, term, limit, append);
                        });
                        break;
                    default:
                        List<MessageStore.Preview> previews = screen == MEDIA
                                ? store.attachments(type, availability, before, limit + 1)
                                : store.conversationHistory(source, app, key, fallback, historyTerm, before, limit + 1);
                        MediaSequence sequence = screen == MEDIA ? MediaSequence.gallery(type, availability)
                                : MediaSequence.history(source, app, key, fallback, historyTerm);
                        deliver(request, () -> showPreviews(previews, limit, screen, append, sequence));
                }
            } catch (RuntimeException failure) {
                deliver(request, () -> {
                    if (screen == SETTINGS) storage.setText("Storage information unavailable");
                    else if (append) {
                        more.setText("Retry loading more");
                        more.setEnabled(true);
                    } else {
                        if (screen == HOME && term.trim().isEmpty()) homeStats.setText("Saved activity unavailable");
                        empty(screen == MEDIA ? "Unable to read attachments" : "Unable to read saved previews",
                                "", "Retry", () -> {
                                    showLoading();
                                    refresh();
                                });
                    }
                });
            }
        });
    }

    private static String countLabel(long count, String singular, String plural) {
        return count + " " + (count == 1 ? singular : plural);
    }

    private String storageBreakdown(MessageStore.StorageBreakdown stats) {
        return countLabel(stats.summary.previews, "saved preview", "saved previews") + " · "
                + countLabel(stats.summary.archiveEntries, "archive entry", "archive entries") + "\n"
                + "Database · " + Formatter.formatShortFileSize(activity, stats.databaseBytes) + "\n"
                + "Attachments · " + Formatter.formatShortFileSize(activity, stats.summary.attachmentBytes) + "\n"
                + "Cache · " + Formatter.formatShortFileSize(activity, stats.cacheBytes);
    }

    private void updateRetentionLabel() {
        retention.setText("Storage retention · " + StorageRetention.label(StorageRetention.days(activity)));
    }

    private void deliver(int request, Runnable action) {
        activity.runOnUiThread(() -> {
            if (active && generation == request && !activity.isDestroyed()) action.run();
        });
    }

    private void showChats(List<MessageStore.Conversation> rows, String term, int limit, boolean append) {
        root.removeCallbacks(showLoadingMessage);
        rememberPosition();
        List<MessageStore.Conversation> visible = append ? new ArrayList<>(conversations.rows)
                : new ArrayList<>();
        visible.addAll(rows.subList(0, Math.min(rows.size(), limit)));
        updatePage(rows.size() > limit, visible.size(),
                visible.isEmpty() ? null : visible.get(visible.size() - 1).pageKey);
        boolean searching = !term.trim().isEmpty();
        int count = visible.size();
        if (searching && count > 0) {
            String summary = nextPage != null ? "First " + count + " matching conversations"
                    : count == 1 ? "1 matching conversation" : count + " matching conversations";
            if (!summary.contentEquals(searchSummary.getText())) searchSummary.setText(summary);
        }
        searchSummary.setVisibility(searching && count > 0 ? View.VISIBLE : View.GONE);
        conversations.replace(visible);
        if (visible.isEmpty()) {
            boolean offerAccess = !searching && !granted;
            empty(searching ? "No matching previews" : "No saved conversations",
                    searching ? "Try a different chat, sender or message."
                            : paused ? "Resume capture in Settings to save new previews."
                            : ready
                            ? "New WhatsApp notification previews will appear here."
                            : "Saved previews will appear here after capture begins.",
                    offerAccess ? "Enable access" : null,
                    offerAccess ? activity::notificationAccess : null);
        } else {
            empty.setVisibility(View.GONE);
        }
        restoreList();
    }

    private void showPreviews(List<MessageStore.Preview> rows, int limit, int screen, boolean append,
                              MediaSequence sequence) {
        root.removeCallbacks(showLoadingMessage);
        rememberPosition();
        List<MessageStore.Preview> visible = append ? new ArrayList<>(visiblePreviews) : new ArrayList<>();
        visible.addAll(rows.subList(0, Math.min(rows.size(), limit)));
        visiblePreviews = visible;
        updatePage(rows.size() > limit, visible.size(),
                visible.isEmpty() ? null : visible.get(visible.size() - 1).pageKey);
        attachmentCards.replace(visible, sequence);
        if (screen == MEDIA) {
            boolean available = visible.stream().anyMatch(row -> row.mediaPath != null);
            mediaSummary.setVisibility(!available && !visible.isEmpty()
                    && mediaFilters.availability() == MessageStore.Availability.ANY ? View.VISIBLE : View.GONE);
        }
        if (visible.isEmpty()) {
            if (screen == MEDIA && mediaFilters.isFiltered()) {
                empty("No matching attachments", "Try a different media type or availability.",
                        "Reset filters", mediaFilters::reset);
            } else {
                empty(screen == MEDIA ? "No media saved" : "No saved messages",
                        screen == MEDIA ? "Captured, archived and imported attachments will appear here."
                                : "Saved notifications for this conversation will appear here.", null, null);
            }
        } else {
            empty.setVisibility(View.GONE);
        }
        restoreList();
    }

    private void updatePage(boolean hasMore, int count, MessageStore.PageKey last) {
        nextPage = hasMore ? last : null;
        limits[page] = Math.max(PAGE, count);
        more.setText(page == HISTORY ? "Load older previews" : "Load more");
        more.setVisibility(hasMore ? View.VISIBLE : View.GONE);
        more.setEnabled(true);
    }

    private void restoreList() {
        int position = Math.min(positions[page], Math.max(0, list.getCount() - 1));
        if (restoring || list.getFirstVisiblePosition() != position || position > 0 || offsets[page] != 0) {
            list.setSelectionFromTop(position, offsets[page]);
        }
        restoring = false;
    }

    private void showLoading() {
        root.removeCallbacks(showLoadingMessage);
        empty.setVisibility(View.GONE);
        root.postDelayed(showLoadingMessage, 160);
    }

    private void displayLoading() {
        empty(page == MEDIA ? "Loading attachments…" : "Loading saved previews…", "", null, null);
    }

    private void empty(String name, String detail, String buttonLabel, Runnable action) {
        root.removeCallbacks(showLoadingMessage);
        empty.setVisibility(View.VISIBLE);
        emptyTitle.setText(name);
        emptyDetail.setText(detail);
        emptyDetail.setVisibility(detail.isEmpty() ? View.GONE : View.VISIBLE);
        emptyAction.setVisibility(action == null ? View.GONE : View.VISIBLE);
        emptyAction.setText(buttonLabel);
        emptyAction.setOnClickListener(action == null ? null : view -> action.run());
    }

    static String sourceLabel(String app) {
        if ("com.whatsapp.w4b".equals(app)) return "WhatsApp Business";
        if ("com.whatsapp".equals(app)) return "WhatsApp";
        if ("import".equals(app)) return "Imported chat";
        return "";
    }

    static String date(long timestamp) {
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(timestamp));
    }

    private final class Conversations extends BaseAdapter {
        private List<MessageStore.Conversation> rows = new ArrayList<>();

        void replace(List<MessageStore.Conversation> rows) {
            this.rows = rows;
            notifyDataSetChanged();
        }

        @Override public int getCount() { return rows.size(); }
        @Override public MessageStore.Conversation getItem(int position) { return rows.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            ChatRow row = recycled instanceof ChatRow ? (ChatRow) recycled : new ChatRow();
            row.bind(getItem(position));
            return row;
        }
    }

    private final class ChatRow extends LinearLayout {
        final TextView avatar, name, snippet, meta;
        final View actions;

        ChatRow() {
            super(activity);
            setOrientation(VERTICAL);
            setScreenReaderFocusable(true);
            LinearLayout card = ui.row();
            ui.pad(card, 4, 10, 4, 10);
            card.setMinimumHeight(ui.dp(72));
            card.setBackground(ui.tap(ui.palette.background, 12, false));
            card.setDuplicateParentStateEnabled(true);
            avatar = ui.heading("", 15);
            avatar.setAccessibilityHeading(false);
            avatar.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            avatar.setGravity(Gravity.CENTER);
            avatar.setBackground(ui.shape(ui.palette.tint, 22, false));
            card.addView(avatar, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));
            LinearLayout copy = ui.column();
            ui.pad(copy, 11, 0, 8, 0);
            name = ui.medium("", CalmUi.BODY, ui.palette.text);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout heading = ui.row();
            heading.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            meta = ui.text("", 12, ui.palette.muted);
            meta.setGravity(Gravity.END);
            meta.setMaxWidth(ui.dp(104));
            meta.setMaxLines(2);
            meta.setEllipsize(TextUtils.TruncateAt.END);
            ui.pad(meta, 8, 0, 0, 0);
            heading.addView(meta, new LinearLayout.LayoutParams(-2, -2));
            copy.addView(heading);
            snippet = ui.text("", 14, ui.palette.muted);
            snippet.setMaxLines(2);
            snippet.setEllipsize(TextUtils.TruncateAt.END);
            copy.addView(snippet);
            card.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
            actions = ui.iconButton("Conversation actions", "More");
            actions.setFocusable(false);
            card.addView(actions, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
            addView(card, new LinearLayout.LayoutParams(-1, -2));
            View line = ui.divider();
            LinearLayout.LayoutParams inset = new LinearLayout.LayoutParams(-1, ui.dp(1));
            inset.setMarginStart(ui.dp(59));
            addView(line, inset);
        }

        void bind(MessageStore.Conversation item) {
            String chat = item.title.isEmpty() ? "Conversation" : item.title;
            avatar.setText(initials(chat));
            name.setText(chat);
            actions.setContentDescription("Actions for " + chat);
            actions.setOnClickListener(anchor -> {
                PopupMenu popup = new PopupMenu(activity, anchor);
                popup.getMenu().add("Delete saved conversation").setOnMenuItemClickListener(entry -> {
                    activity.confirmDeleteConversation(item.source, item.app, item.key, item.fallbackChat);
                    return true;
                });
                popup.show();
            });
            snippet.setText((item.sender.isEmpty() || item.sender.equals(item.title) ? "" : item.sender + ": ")
                    + item.snippet);
            String source = sourceLabel(item.app);
            meta.setText(android.text.format.DateUtils.getRelativeTimeSpanString(item.timestamp,
                    System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS,
                    android.text.format.DateUtils.FORMAT_ABBREV_RELATIVE));
            if (!source.isEmpty()) snippet.append(" · " + source);
        }
    }

    private static String initials(String title) {
        StringBuilder initials = new StringBuilder();
        for (String word : title.trim().split("\\s+")) {
            if (word.isEmpty()) continue;
            initials.appendCodePoint(word.codePointAt(0));
            if (initials.codePointCount(0, initials.length()) == 2) break;
        }
        return initials.toString().toUpperCase(Locale.getDefault());
    }
}
