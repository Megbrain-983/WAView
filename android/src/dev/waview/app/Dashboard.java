package dev.waview.app;

import android.animation.ValueAnimator;
import android.content.res.ColorStateList;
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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicIntegerArray;

final class Dashboard {
    private static final int HOME = 0, MEDIA = 1, SETTINGS = 2, HISTORY = 3, SETUP = 4;
    private static final int PAGE = 100;
    private final MainActivity activity;
    private final CalmUi ui;
    private final LinearLayout root, nav, searchArea;
    private final FrameLayout content, details, navContainer;
    private final TabSwipeLayout pager;
    private final View navIndicator;
    private final Feed[] feeds = new Feed[4];
    private final AtomicIntegerArray requests = new AtomicIntegerArray(4);
    private final ArrayDeque<Runnable> afterSwipe = new ArrayDeque<>();
    private final Button[] tabs = new Button[3];
    private final View back, overflow;
    private final TextView title, historyAvatar;
    private final int[] positions = new int[4];
    private final int[] offsets = new int[4];
    private final int[] limits = {PAGE, PAGE, PAGE, PAGE};
    private final AttachmentCards attachmentCards;
    private final MediaFilters mediaFilters;
    private final SetupCheck setupCheck;
    private final Runnable searchRefresh = () -> requestScreen(HOME, false);

    private String query = "";
    private String historySource, historyApp, historyKey, historyFallback, historyTitle;
    private String historyQuery = "";
    private int page = HOME;
    private int setupOrigin = HOME;
    private boolean active, granted, connected, ready, paused, imeVisible, refreshPending, capturePending;
    private ScrollView settingsScroll;
    private TextView homeCaptureTitle, settingsCaptureTitle, captureDetail, storage, archiveState;
    private Button enableAccess, retention, pauseAction, revokeAccess;
    private View captureCard, accessDivider, revokeDivider;
    private ImageView captureIcon;
    private TextView homeHeading, searchSummary, homeStats;
    private int highlightedTab = -1;
    private float navProgress;

    Dashboard(MainActivity activity, LinearLayout root, Bundle state) {
        this.activity = activity;
        this.root = root;
        ui = new CalmUi(activity);
        attachmentCards = new AttachmentCards(activity, ui, this::whenTabsIdle);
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
        bar.setBackgroundColor(ui.palette.header);
        bar.setMinimumHeight(ui.dp(68));
        ui.pad(bar, CalmUi.GUTTER, 4, 12, 4);
        back = ui.iconButton("Back to conversations", "Back");
        back.setOnClickListener(view -> goBack());
        bar.addView(back, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        historyAvatar = ui.medium("", 14, ui.palette.accent);
        historyAvatar.setGravity(Gravity.CENTER);
        historyAvatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        historyAvatar.setBackground(ui.shape(ui.palette.selection, 6, false));
        bar.addView(historyAvatar, new LinearLayout.LayoutParams(ui.dp(32), ui.dp(32)));
        title = ui.heading("", CalmUi.TITLE);
        ui.pad(title, 0, 0, 4, 0);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        overflow = ui.iconButton("More actions", "More");
        overflow.setOnClickListener(this::menu);
        bar.addView(overflow, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        root.addView(bar);
        root.addView(ui.divider());
        searchArea = ui.column();
        ui.pad(searchArea, CalmUi.GUTTER, 8, CalmUi.GUTTER, 0);
        searchArea.addView(searchField(), new LinearLayout.LayoutParams(-1, -2));
        content = new FrameLayout(activity);
        pager = new TabSwipeLayout(activity, () -> page <= SETTINGS && !imeVisible, new TabSwipeLayout.Listener() {
            @Override public void progress(float tab) { updateNavigation(tab); }
            @Override public void settled(int tab) { finishSwipe(tab); }
        });
        content.addView(pager, new FrameLayout.LayoutParams(-1, -1));
        details = new FrameLayout(activity);
        content.addView(details, new FrameLayout.LayoutParams(-1, -1));
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(ui.divider());

        navContainer = new FrameLayout(activity);
        nav = ui.row();
        nav.setGravity(Gravity.BOTTOM);
        nav.setBackgroundColor(ui.palette.navigation);
        ui.pad(nav, 4, 0, 4, 0);
        buildNav();
        navContainer.addView(nav, new FrameLayout.LayoutParams(-1, -2));
        navIndicator = new View(activity);
        navIndicator.setBackgroundColor(ui.palette.accent);
        navIndicator.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        navContainer.addView(navIndicator, new FrameLayout.LayoutParams(ui.dp(28), ui.dp(2), Gravity.TOP | Gravity.LEFT));
        nav.addOnLayoutChangeListener((view, l, t, r, b, oldL, oldT, oldR, oldB) -> placeIndicator());
        root.addView(navContainer);

        for (int tab = HOME; tab <= SETTINGS; tab++) {
            LinearLayout pane = ui.column();
            pane.setAccessibilityPaneTitle(tab == HOME ? "Chats" : tab == MEDIA ? "Media" : "Settings");
            if (tab == HOME) pane.addView(searchArea);
            if (tab == MEDIA) pane.addView(mediaFilters.view);
            if (tab == SETTINGS) {
                pane.addView(settings(), new LinearLayout.LayoutParams(-1, -1));
            } else {
                Feed feed = new Feed(tab);
                feeds[tab] = feed;
                pane.addView(feed.list, new LinearLayout.LayoutParams(-1, 0, 1));
            }
            pager.addView(pane, new FrameLayout.LayoutParams(-1, -1));
        }
        pager.showImmediately(page <= SETTINGS ? page : page == SETUP ? setupOrigin : HOME);
        render();
    }

    private static void restoreArray(Bundle state, String key, int[] destination) {
        int[] values = state.getIntArray(key);
        if (values != null && values.length == destination.length) {
            System.arraycopy(values, 0, destination, 0, values.length);
        }
    }

    void save(Bundle state) {
        savePositions();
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
        setupCheck.pause();
        root.removeCallbacks(searchRefresh);
        for (int screen = HOME; screen <= HISTORY; screen++) {
            requests.incrementAndGet(screen);
            if (feeds[screen] != null) feeds[screen].hideLoading();
        }
        afterSwipe.clear();
        capturePending = refreshPending = false;
        pager.showImmediately(page <= SETTINGS ? page : page == SETUP ? setupOrigin : HOME);
        savePositions();
    }

    void setImeVisible(boolean visible) {
        if (imeVisible == visible) return;
        imeVisible = visible;
        navContainer.setVisibility(visible ? View.GONE : View.VISIBLE);
        whenTabsIdle(this::updateHomeHeader);
    }

    boolean goBack() {
        if (page == HOME) {
            if (!pager.isMoving()) return false;
            pager.moveTo(HOME);
            return true;
        }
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

    private void savePositions() {
        for (Feed feed : feeds) if (feed != null) feed.rememberPosition();
        offsets[SETTINGS] = settingsScroll.getScrollY();
    }

    private void navigate(int destination) {
        if (page == destination && !pager.isMoving()) return;
        View focused = activity.getCurrentFocus();
        if (focused instanceof EditText) {
            activity.getSystemService(InputMethodManager.class)
                    .hideSoftInputFromWindow(focused.getWindowToken(), 0);
            focused.clearFocus();
        }
        if (page <= SETTINGS && destination <= SETTINGS) {
            pager.moveTo(destination);
            return;
        }
        if (pager.isMoving()) {
            pager.showImmediately(page);
            finishSwipe(page);
        }
        if (page == HISTORY) requests.incrementAndGet(HISTORY);
        page = destination;
        if (page <= SETTINGS) pager.showImmediately(page);
        render();
        if (page > SETTINGS) {
            if (ValueAnimator.areAnimatorsEnabled()) {
                details.setAlpha(0.88f);
                details.animate().alpha(1f).setDuration(120).start();
            }
            if (page == SETUP) activity.updateCaptureStatus();
            else requestScreen(HISTORY, false);
        }
    }

    private void finishSwipe(int tab) {
        if (page <= SETTINGS) {
            if (page != tab) {
                page = tab;
                updateHeader();
            }
            if (capturePending) {
                capturePending = false;
                updateCaptureUi();
            }
            while (!afterSwipe.isEmpty()) afterSwipe.removeFirst().run();
            if (refreshPending) {
                refreshPending = false;
                refresh();
            }
        }
    }

    private void whenTabsIdle(Runnable action) {
        if (pager.isMoving()) afterSwipe.addLast(action);
        else action.run();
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
        details.animate().cancel();
        details.setAlpha(1f);
        details.removeAllViews();
        feeds[HISTORY] = null;
        pager.setVisibility(page <= SETTINGS ? View.VISIBLE : View.INVISIBLE);
        details.setVisibility(page <= SETTINGS ? View.GONE : View.VISIBLE);
        updateHeader();
        if (page == HISTORY) {
            Feed history = new Feed(HISTORY);
            feeds[HISTORY] = history;
            history.list.setAccessibilityPaneTitle(historyTitle);
            details.addView(history.list, new FrameLayout.LayoutParams(-1, -1));
        } else if (page == SETUP) {
            View screen = setupCheck.build();
            screen.setAccessibilityPaneTitle("Check setup");
            details.addView(screen, new FrameLayout.LayoutParams(-1, -1));
        }
    }

    private void updateHeader() {
        back.setVisibility(page == HISTORY || page == SETUP ? View.VISIBLE : View.GONE);
        back.setContentDescription(page == SETUP ? "Back" : "Back to conversations");
        historyAvatar.setVisibility(page == HISTORY ? View.VISIBLE : View.GONE);
        historyAvatar.setText(page == HISTORY && historyTitle != null ? initials(historyTitle) : "");
        title.setTextSize(page == HISTORY || page == SETUP ? 24 : CalmUi.TITLE);
        ui.pad(title, page == HISTORY ? 8 : 0, 0, 4, 0);
        title.setText(page == SETUP ? "Check setup" : page == HISTORY ? historyTitle
                : page == MEDIA ? "Media" : page == SETTINGS ? "Settings" : "WAView");
        overflow.setVisibility(page == HOME || page == HISTORY ? View.VISIBLE : View.GONE);
        if (page > SETTINGS) updateNavigation(page == HISTORY ? HOME : setupOrigin);
    }

    private void buildNav() {
        String[] labels = {"Chats", "Media", "Settings"};
        ColorStateList colors = new ColorStateList(new int[][]{
                {android.R.attr.state_selected}, {}
        }, new int[]{ui.palette.accent, ui.palette.muted});
        for (int index = 0; index < labels.length; index++) {
            final int destination = index;
            Button button = ui.button(labels[index], ui.palette.navigation);
            tabs[index] = button;
            button.setMinWidth(0);
            button.setMinimumWidth(0);
            button.setTextSize(13);
            button.setMinHeight(ui.dp(56));
            button.setMinimumHeight(ui.dp(56));
            ui.pad(button, 8, 5, 8, 4);
            button.setCompoundDrawablePadding(ui.dp(6));
            button.setTextColor(colors);
            button.setCompoundDrawablesRelativeWithIntrinsicBounds(ui.glyph(labels[index], colors, 20), null, null, null);
            ui.centerButtonIconAndText(button);
            button.setOnClickListener(view -> navigate(destination));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
            params.setMarginStart(ui.dp(3));
            params.setMarginEnd(ui.dp(3));
            nav.addView(button, params);
        }
    }

    private void updateNavigation(float progress) {
        navProgress = progress;
        int selected = Math.round(progress);
        if (highlightedTab != selected) {
            if (highlightedTab >= 0) tabs[highlightedTab].setSelected(false);
            tabs[selected].setSelected(true);
            highlightedTab = selected;
        }
        placeIndicator();
    }

    private void placeIndicator() {
        int first = (int) navProgress;
        int next = Math.min(SETTINGS, first + 1);
        float from = tabs[first].getLeft() + tabs[first].getWidth() / 2f;
        float to = tabs[next].getLeft() + tabs[next].getWidth() / 2f;
        navIndicator.setTranslationX(from + (to - from) * (navProgress - first) - ui.dp(14));
    }

    private void applyMediaFilters() {
        if (feeds[MEDIA] == null) return;
        feeds[MEDIA].reset();
        requestScreen(MEDIA, false);
    }

    private LinearLayout buildCaptureCard() {
        LinearLayout card = ui.row();
        card.setMinimumHeight(ui.dp(CalmUi.TARGET));
        card.setBackground(ui.tap(ui.palette.background, 6, false));
        ui.pad(card, 0, 6, 0, 6);
        captureIcon = new ImageView(activity);
        captureIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams status = new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20));
        status.setMarginEnd(ui.dp(8));
        card.addView(captureIcon, status);
        LinearLayout labels = ui.column();
        homeCaptureTitle = ui.medium("Notification capture", 14, ui.palette.text);
        labels.addView(homeCaptureTitle);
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
        field.setBackground(ui.shape(ui.palette.field, 6, true));
        EditText search = new EditText(activity);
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
        search.setMinHeight(ui.dp(CalmUi.TARGET));
        search.setCompoundDrawablesRelativeWithIntrinsicBounds(ui.glyph("Search", ui.palette.muted, 20), null, null, null);
        search.setCompoundDrawablePadding(ui.dp(9));
        ui.pad(search, 14, 6, 0, 6);
        search.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            activity.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(view.getWindowToken(), 0);
            requestScreen(HOME, false);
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
                int request = requests.incrementAndGet(HOME);
                whenTabsIdle(() -> {
                    if (requests.get(HOME) == request) feeds[HOME].reset();
                });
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

    private TextView section(LinearLayout container, String name, String detail, boolean banded) {
        TextView heading = ui.heading(name, 16);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = ui.dp(8);
        if (banded) {
            heading.setBackgroundColor(ui.palette.field);
            ui.pad(heading, 8, 8, 8, 8);
        } else {
            ui.pad(heading, 0, 6, 0, 5);
        }
        container.addView(heading, params);
        if (detail != null && !detail.isEmpty()) container.addView(ui.text(detail, 13, ui.palette.muted));
        return heading;
    }

    private View settings() {
        settingsScroll = new ScrollView(activity);
        LinearLayout content = ui.column();
        ui.pad(content, CalmUi.GUTTER, 4, CalmUi.GUTTER, 16);

        section(content, "Appearance", "Choose a light, dark, or true-black theme.", true);
        action(settingsCard(content), "Theme · " + ui.palette.label, "Theme", activity::chooseAppearance);

        section(content, "Capture", null, true);
        LinearLayout capture = settingsCard(content);
        settingsCaptureTitle = ui.heading("", 15);
        captureDetail = ui.text("", 13, ui.palette.muted);
        ui.pad(settingsCaptureTitle, 12, 9, 12, 0);
        ui.pad(captureDetail, 12, 0, 12, 8);
        capture.addView(settingsCaptureTitle);
        capture.addView(captureDetail);
        capture.addView(ui.divider());
        enableAccess = action(capture, "Enable access", "Bell", activity::notificationAccess);
        accessDivider = ui.divider();
        capture.addView(accessDivider);
        action(capture, "Check setup", "Check", this::openSetup);
        capture.addView(ui.divider());
        action(capture, "Media archive", "Folder", activity::showArchiveSettings);
        archiveState = ui.text("", 13, ui.palette.muted);
        ui.pad(archiveState, 12, 0, 12, 10);
        capture.addView(archiveState);

        section(content, "Privacy", "Control notification access and automatic capture.", true);
        LinearLayout privacy = settingsCard(content);
        pauseAction = action(privacy, "Pause capture", "Pause", activity::toggleCapturePause);
        revokeDivider = ui.divider();
        privacy.addView(revokeDivider);
        revokeAccess = action(privacy, "Revoke notification access", "Lock", activity::revokeNotificationAccess);
        privacy.addView(ui.divider());
        action(privacy, "Privacy information", "Shield", activity::showPrivacyInformation);

        section(content, "Import and export", "Transfer saved previews or manage encrypted backups.", true);
        LinearLayout transfer = settingsCard(content);
        action(transfer, "Import ZIP", "Import", activity::chooseImport);
        transfer.addView(ui.divider());
        action(transfer, "Export all saved previews", "Export", activity::chooseExport);
        transfer.addView(ui.divider());
        action(transfer, "Create encrypted backup", "Lock", () -> activity.chooseBackup(false));
        transfer.addView(ui.divider());
        action(transfer, "Restore encrypted backup", "Import", () -> activity.chooseBackup(true));
        transfer.addView(ui.divider());
        action(transfer, "Refresh", "Refresh", activity::refreshDashboard);

        section(content, "Storage", null, true);
        LinearLayout disk = settingsCard(content);
        storage = ui.text("Checking storage…", 14, ui.palette.text);
        ui.pad(storage, 8, 10, 8, 10);
        storage.setCompoundDrawablePadding(ui.dp(12));
        storage.setCompoundDrawablesRelativeWithIntrinsicBounds(
                ui.glyph("Storage", ui.palette.accent, 20), null, null, null);
        disk.addView(storage);
        disk.addView(ui.divider());
        retention = action(disk, "Storage retention", "Clock", () -> new RetentionSettings(activity).show());
        updateRetentionLabel();
        disk.addView(ui.divider());
        Button clear = action(disk, "Clear data", "Delete", activity::confirmClear);
        clear.setTextColor(ui.palette.danger);
        settingsScroll.addView(content);
        settingsScroll.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View view, int l, int t, int r, int b,
                                                  int oldL, int oldT, int oldR, int oldB) {
                view.removeOnLayoutChangeListener(this);
                view.scrollTo(0, offsets[SETTINGS]);
            }
        });
        return settingsScroll;
    }

    private LinearLayout settingsCard(LinearLayout content) {
        LinearLayout card = ui.column();
        content.addView(card);
        return card;
    }

    private Button action(LinearLayout card, String label, String icon, Runnable callback) {
        Button button = ui.button(label, ui.palette.background);
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        ui.pad(button, 8, 6, 8, 6);
        setActionIcon(button, icon, label.equals("Clear data") ? ui.palette.danger : ui.palette.accent);
        button.setCompoundDrawablePadding(ui.dp(12));
        button.setOnClickListener(view -> callback.run());
        card.addView(button, new LinearLayout.LayoutParams(-1, -2));
        return button;
    }

    private void setActionIcon(Button button, String icon, int color) {
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(
                ui.glyph(icon, color, 20), null, ui.glyph("Next", ui.palette.muted, 20), null);
    }

    void setCapture(boolean granted, boolean connected) {
        this.granted = granted;
        this.connected = connected;
        paused = CapturePrivacy.paused(activity);
        ready = !paused && granted && connected;
        if (pager.isMoving()) capturePending = true;
        else updateCaptureUi();
    }

    private void updateCaptureUi() {
        if (page == SETUP) {
            setupCheck.refresh(granted, connected, paused);
        }
        String status = paused ? "Capture paused"
                : ready ? "Capture active" : granted ? "Waiting for Android" : "Notification access required";
        if (!status.contentEquals(homeCaptureTitle.getText())) {
            homeCaptureTitle.setText(status);
            captureIcon.setImageDrawable(ui.glyph(ready ? "Check" : "Bell",
                    ready ? ui.palette.signal : ui.palette.muted, 20));
        }
        if (!status.contentEquals(settingsCaptureTitle.getText())) settingsCaptureTitle.setText(status);
        if (captureDetail != null) captureDetail.setText(paused ? "Automatic notification capture and media archive are paused."
                : ready ? "New notification previews are saved on this device."
                : granted ? "Notification access is enabled. The listener is still connecting."
                : "Allow notification access to save WhatsApp previews.");
        int accessVisibility = granted ? View.GONE : View.VISIBLE;
        if (enableAccess != null) enableAccess.setVisibility(accessVisibility);
        if (accessDivider != null) accessDivider.setVisibility(accessVisibility);
        String pauseLabel = paused ? "Resume capture" : "Pause capture";
        if (pauseAction != null && !pauseLabel.contentEquals(pauseAction.getText())) {
            pauseAction.setText(pauseLabel);
            setActionIcon(pauseAction, paused ? "Play" : "Pause", ui.palette.accent);
        }
        if (revokeAccess != null) revokeAccess.setVisibility(granted ? View.VISIBLE : View.GONE);
        if (revokeDivider != null) revokeDivider.setVisibility(granted ? View.VISIBLE : View.GONE);
    }

    void refresh() {
        if (!active) return;
        if (pager.isMoving()) {
            refreshPending = true;
            return;
        }
        root.removeCallbacks(searchRefresh);
        activity.updateCaptureStatus();
        if (page != SETUP) requestScreen(page, false);
        for (int tab = HOME; tab <= SETTINGS; tab++) {
            if (tab != page) requestScreen(tab, false);
        }
    }

    private void requestScreen(int screen, boolean append) {
        if (!active) return;
        if (pager.isMoving()) {
            whenTabsIdle(() -> requestScreen(screen, append));
            return;
        }
        Feed feed = feeds[screen];
        MessageStore.PageKey before = append ? feed.nextPage : null;
        if (append && before == null) return;
        int request = requests.incrementAndGet(screen);
        int limit = append ? PAGE : limits[screen];
        if (feed != null) feed.more.setEnabled(false);
        String term = query, historyTerm = historyQuery;
        String source = historySource, app = historyApp, key = historyKey, fallback = historyFallback;
        MessageStore.AttachmentType type = mediaFilters.type();
        MessageStore.Availability availability = mediaFilters.availability();
        if (screen == SETTINGS) {
            archiveState.setText(activity.archiveSummary());
            updateRetentionLabel();
        }
        CaptureService.STORAGE.execute(() -> {
            // Superseded reads should not hold up capture on the shared executor.
            if (requests.get(screen) != request) return;
            try {
                MessageStore store = MessageStore.get(activity);
                switch (screen) {
                    case SETTINGS:
                        MessageStore.StorageBreakdown stats = store.storageBreakdown();
                        deliver(screen, request, () -> storage.setText(storageBreakdown(stats)));
                        break;
                    case HOME:
                        List<MessageStore.Conversation> chats = store.conversations(term, before, limit + 1);
                        MessageStore.StorageSummary home = !append && term.trim().isEmpty()
                                ? store.storageInfo() : null;
                        deliver(screen, request, () -> {
                            if (home != null) homeStats.setText(
                                    countLabel(home.previews, "saved preview", "saved previews")
                                            + " · " + activity.archiveSummary());
                            feed.showChats(chats, term, limit, append);
                        });
                        break;
                    default:
                        List<MessageStore.Preview> previews = screen == MEDIA
                                ? store.attachments(type, availability, before, limit + 1)
                                : store.conversationHistory(source, app, key, fallback, historyTerm, before, limit + 1);
                        MediaSequence sequence = screen == MEDIA ? MediaSequence.gallery(type, availability)
                                : MediaSequence.history(source, app, key, fallback, historyTerm);
                        deliver(screen, request, () -> feed.showPreviews(previews, limit, append, sequence));
                }
            } catch (RuntimeException failure) {
                deliver(screen, request, () -> {
                    if (screen == SETTINGS) storage.setText("Storage information unavailable");
                    else if (append) {
                        feed.more.setText("Retry loading more");
                        feed.more.setEnabled(true);
                    } else {
                        if (screen == HOME && term.trim().isEmpty()) homeStats.setText("Saved activity unavailable");
                        feed.empty(screen == MEDIA ? "Unable to read attachments" : "Unable to read saved previews",
                                "", "Retry", () -> {
                                    feed.showLoading();
                                    requestScreen(screen, false);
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

    private void deliver(int screen, int request, Runnable action) {
        activity.runOnUiThread(() -> whenTabsIdle(() -> {
            if (active && requests.get(screen) == request && !activity.isDestroyed()) action.run();
        }));
    }

    private final class Feed {
        final int screen;
        final ListView list;
        final TextView emptyTitle, emptyDetail;
        final LinearLayout empty;
        final Button emptyAction, more;
        final Conversations conversations;
        final AttachmentCards.Adapter attachments;
        private final Runnable showLoadingMessage = () -> whenTabsIdle(this::displayLoading);
        private boolean loading;
        private TextView mediaSummary;
        private boolean restoring = true;
        private List<MessageStore.Preview> visiblePreviews = Collections.emptyList();
        private MessageStore.PageKey nextPage;

        Feed(int screen) {
            this.screen = screen;
            list = new ListView(activity);
            ui.pad(list, CalmUi.GUTTER, 0, CalmUi.GUTTER, 8);
            list.setDivider(null);
            if (screen == HISTORY) list.setBackgroundColor(ui.palette.conversation);
            list.setClipToPadding(false);
            list.setItemsCanFocus(true);
            LinearLayout header = ui.column();
            ui.pad(header, 0, 8, 0, 4);
            if (screen == HOME) {
                captureCard = buildCaptureCard();
                header.addView(captureCard);
                homeHeading = section(header, "", null, false);
                searchSummary = ui.text("", 13, ui.palette.muted);
                searchSummary.setVisibility(View.GONE);
                searchSummary.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
                header.addView(searchSummary);
                updateHomeHeader();
            } else if (screen == MEDIA) {
                mediaSummary = ui.text("No files available to save in this list.", 13, ui.palette.muted);
                ui.pad(mediaSummary, 0, 4, 0, 0);
                mediaSummary.setVisibility(View.GONE);
                header.addView(mediaSummary);
            } else {
                section(header, "Saved history", sourceLabel(historyApp), false);
                if (!historyQuery.isEmpty()) {
                    header.addView(ui.text("Showing messages matching your search", 13, ui.palette.muted));
                    Button all = ui.button("Show all messages", ui.palette.tint);
                    all.setOnClickListener(v -> {
                        historyQuery = "";
                        limits[HISTORY] = PAGE;
                        positions[HISTORY] = offsets[HISTORY] = 0;
                        render();
                        requestScreen(HISTORY, false);
                    });
                    header.addView(all, new LinearLayout.LayoutParams(-2, -2));
                }
            }
            empty = ui.column();
            empty.setVisibility(View.GONE);
            empty.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            empty.setBackgroundColor(ui.palette.surface);
            ui.pad(empty, 16, 16, 16, 16);
            emptyTitle = ui.heading("", 17);
            emptyDetail = ui.text("", 14, ui.palette.muted);
            empty.addView(emptyTitle);
            empty.addView(emptyDetail);
            emptyAction = ui.button("", ui.palette.tint);
            empty.addView(emptyAction, new LinearLayout.LayoutParams(-2, -2));
            header.addView(empty);
            list.addHeaderView(header, null, false);
            more = ui.button(screen == HISTORY ? "Load older previews" : "Load more", ui.palette.tint);
            more.setVisibility(View.GONE);
            more.setOnClickListener(v -> requestScreen(screen, true));
            list.addFooterView(more, null, false);
            if (screen == HOME) {
                conversations = new Conversations();
                attachments = null;
                list.setAdapter(conversations);
                list.setOnItemClickListener((parent, child, position, id) -> {
                    Object item = parent.getItemAtPosition(position);
                    if (item instanceof MessageStore.Conversation) open((MessageStore.Conversation) item);
                });
            } else {
                conversations = null;
                attachments = attachmentCards.adapter(screen == MEDIA);
                list.setAdapter(attachments);
            }
            showLoading();
        }

        private void rememberPosition() {
            if (!restoring && list.getChildCount() > 0) {
                positions[screen] = list.getFirstVisiblePosition();
                offsets[screen] = list.getChildAt(0).getTop() - list.getPaddingTop();
            }
        }

        private void reset() {
            positions[screen] = offsets[screen] = 0;
            limits[screen] = PAGE;
            restoring = true;
            nextPage = null;
            more.setVisibility(View.GONE);
            if (screen == HOME) {
                searchSummary.setVisibility(View.GONE);
                conversations.replace(Collections.emptyList());
            } else {
                visiblePreviews = Collections.emptyList();
                attachments.replace(visiblePreviews, null);
                mediaSummary.setVisibility(View.GONE);
            }
            showLoading();
            list.setSelectionFromTop(0, 0);
        }

        private void hideLoading() {
            loading = false;
            list.removeCallbacks(showLoadingMessage);
        }

        private void showChats(List<MessageStore.Conversation> rows, String term, int limit, boolean append) {
            hideLoading();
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

        private void showPreviews(List<MessageStore.Preview> rows, int limit, boolean append,
                                  MediaSequence sequence) {
            hideLoading();
            rememberPosition();
            List<MessageStore.Preview> visible = append ? new ArrayList<>(visiblePreviews) : new ArrayList<>();
            visible.addAll(rows.subList(0, Math.min(rows.size(), limit)));
            visiblePreviews = visible;
            updatePage(rows.size() > limit, visible.size(),
                    visible.isEmpty() ? null : visible.get(visible.size() - 1).pageKey);
            attachments.replace(visible, sequence);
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
            limits[screen] = Math.max(PAGE, count);
            more.setText(screen == HISTORY ? "Load older previews" : "Load more");
            more.setVisibility(hasMore ? View.VISIBLE : View.GONE);
            more.setEnabled(true);
        }

        private void restoreList() {
            int position = Math.min(positions[screen], Math.max(0, list.getCount() - 1));
            if (restoring || list.getFirstVisiblePosition() != position || position > 0 || offsets[screen] != 0) {
                list.setSelectionFromTop(position, offsets[screen]);
            }
            restoring = false;
        }

        private void showLoading() {
            hideLoading();
            loading = true;
            empty.setVisibility(View.GONE);
            list.postDelayed(showLoadingMessage, 160);
        }

        private void displayLoading() {
            if (!loading) return;
            empty(screen == MEDIA ? "Loading attachments…" : "Loading saved previews…", "", null, null);
        }

        private void empty(String name, String detail, String buttonLabel, Runnable action) {
            hideLoading();
            empty.setVisibility(View.VISIBLE);
            emptyTitle.setText(name);
            emptyDetail.setText(detail);
            emptyDetail.setVisibility(detail.isEmpty() ? View.GONE : View.VISIBLE);
            emptyAction.setVisibility(action == null ? View.GONE : View.VISIBLE);
            emptyAction.setText(buttonLabel);
            emptyAction.setOnClickListener(action == null ? null : view -> action.run());
        }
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
            ui.pad(card, 0, 8, 0, 8);
            card.setMinimumHeight(ui.dp(72));
            card.setBackground(ui.tap(ui.palette.background, 4, false));
            card.setDuplicateParentStateEnabled(true);
            avatar = ui.medium("", 13, ui.palette.accent);
            avatar.setAccessibilityHeading(false);
            avatar.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            avatar.setGravity(Gravity.CENTER);
            avatar.setBackground(ui.shape(ui.palette.tint, 6, false));
            card.addView(avatar, new LinearLayout.LayoutParams(ui.dp(32), ui.dp(32)));
            LinearLayout copy = ui.column();
            ui.pad(copy, 12, 0, 0, 0);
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
            addView(ui.divider());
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
            if (!source.isEmpty() && !"com.whatsapp".equals(item.app)) snippet.append(" · " + source);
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
