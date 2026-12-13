package dev.waview.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.os.SystemClock;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static dev.waview.app.MessageStore.AttachmentType.VIDEO;
import static dev.waview.app.MessageStore.Availability.*;

final class GalleryProbe {
    private GalleryProbe() {}

    static void run(Instrumentation instrumentation) throws Exception {
        Context context = instrumentation.getTargetContext();
        AppAppearance.LIGHT.save(context);
        CaptureService.STORAGE.submit(() -> {
            seed(context);
            return null;
        }).get(10, TimeUnit.SECONDS);
        UiAutomation automation = instrumentation.getUiAutomation();
        Instrumentation.ActivityMonitor monitor =
                instrumentation.addMonitor(MainActivity.class.getName(), null, false);
        Activity activity = instrumentation.startActivitySync(new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            instrumentation.runOnMainSync(() -> verifyAccessAction((MainActivity) activity));
            await(() -> find(automation, "WAView") != null, "WAView app bar title");
            await(() -> find(automation, "Notification access required") != null, "Permission state");
            press(automation, "Notification access required");
            await(() -> find(automation, "Check setup") != null, "Capture row opens setup");
            verifyDisclosure(instrumentation, automation);
            press(automation, "Back");
            await(() -> findPrefix(automation, "125 saved previews") != null, "Home storage summary");
            instrumentation.runOnMainSync(() -> findView(activity.getWindow().getDecorView(), EditText.class)
                    .setText("Synthetic gallery"));
            await(() -> find(automation, "1 matching conversation") != null, "Home search");
            press(automation, "Media");
            press(automation, "All types");
            press(automation, "Videos");
            press(automation, "Any availability");
            press(automation, "Unavailable");
            await(() -> find(automation, "Saved attachment is missing") != null, "Missing video filter");

            press(automation, "Videos");
            press(automation, "Photos");
            await(() -> find(automation, "No matching attachments") != null, "Filtered empty state");
            press(automation, "Reset filters");
            await(() -> find(automation, "All types") != null, "Reset type");
            await(() -> find(automation, "Any availability") != null, "Reset availability");

            press(automation, "All types");
            press(automation, "Videos");
            press(automation, "Any availability");
            press(automation, "Saved files");
            await(() -> findPrefix(automation, "Gallery clip") != null, "Saved videos");
            await(() -> {
                java.util.concurrent.atomic.AtomicBoolean decoded = new java.util.concurrent.atomic.AtomicBoolean();
                instrumentation.runOnMainSync(() -> decoded.set(hasThumbnail(activity.getWindow().getDecorView())));
                return decoded.get();
            }, "Video thumbnail bitmap");
            AtomicInteger firstPage = new AtomicInteger();
            instrumentation.runOnMainSync(() -> {
                ListView gallery = findView(activity.getWindow().getDecorView(), ListView.class);
                firstPage.set(gallery.getCount());
                gallery.setSelectionFromTop(gallery.getCount() - 2, 0);
            });
            press(automation, "Load more");
            await(() -> listCount(instrumentation, activity) > firstPage.get(), "Gallery did not append older rows");
            instrumentation.runOnMainSync(() -> findView(activity.getWindow().getDecorView(), ListView.class)
                    .setSelectionFromTop(5, 0));
            await(() -> position(instrumentation, activity) > 0, "Gallery scroll");
            instrumentation.runOnMainSync(activity::recreate);
            await(() -> activity.isDestroyed(), "Activity recreation");
            await(() -> find(automation, "Videos") != null && find(automation, "Saved files") != null,
                    "Restored filter labels");
            await(() -> {
                AccessibilityNodeInfo root = automation.getRootInActiveWindow();
                AccessibilityNodeInfo feed = root == null ? null : listNode(root);
                return feed != null && findNode(feed, "Saved attachments", false) == null
                        && findNode(feed, "Gallery clip", true) != null;
            }, "Restored gallery scroll");
            press(automation, "Chats");
            await(() -> find(automation, "1 matching conversation") != null, "Restored search query");
            press(automation, "Media");
            await(() -> find(automation, "Videos") != null && find(automation, "Saved files") != null,
                    "Filters after changing tabs");
            press(automation, "Settings");
            verifyAppearance(instrumentation, automation, monitor.getLastActivity(), AppAppearance.LIGHT);
            verifyScreens(instrumentation, automation, monitor.getLastActivity(), AppAppearance.LIGHT);
            for (AppAppearance choice : new AppAppearance[]{AppAppearance.DARK, AppAppearance.AMOLED,
                    AppAppearance.LIGHT}) {
                Activity previous = monitor.getLastActivity();
                AccessibilityNodeInfo theme = findPrefix(automation, "Theme ·");
                require(theme != null, "Theme setting is missing");
                press(automation, theme.getText().toString());
                press(automation, choice.label);
                await(() -> previous.isDestroyed() && monitor.getLastActivity() != previous
                        && find(automation, "Theme · " + choice.label) != null, "Apply " + choice.label);
                verifyAppearance(instrumentation, automation, monitor.getLastActivity(), choice);
                verifyScreens(instrumentation, automation, monitor.getLastActivity(), choice);
            }
            press(automation, "Media");
            await(() -> find(automation, "Videos") != null && find(automation, "Saved files") != null,
                    "Filters after theme changes");
            press(automation, "Chats");
            await(() -> find(automation, "1 matching conversation") != null, "Search after theme changes");
            press(automation, "Settings");
            Activity settings = monitor.getLastActivity();
            press(automation, "Pause capture");
            await(() -> CapturePrivacy.paused(context) && find(automation, "Resume capture") != null,
                    "Pause control did not update");
            press(automation, "Resume capture");
            await(() -> !CapturePrivacy.paused(context) && find(automation, "Pause capture") != null,
                    "Resume control did not update");
            instrumentation.runOnMainSync(() -> findView(settings.getWindow().getDecorView(), ScrollView.class)
                    .fullScroll(View.FOCUS_DOWN));
            await(() -> findPrefix(automation, "125 saved previews") != null, "Settings storage breakdown");
            press(automation, "Storage retention · Keep forever");
            press(automation, "Keep for 30 days");
            await(() -> {
                AccessibilityNodeInfo detail = findPrefix(automation, "WAView will remove items saved before");
                return detail != null && detail.getText().toString().contains("125 saved previews");
            }, "Retention preview shows the affected rows");
            press(automation, find(automation, "Cancel") != null ? "Cancel" : "CANCEL");
            await(() -> find(automation, "Storage retention · Keep forever") != null, "Cancelled retention choice");
            require(StorageRetention.days(context) == 0 && MessageStore.get(context).find("", 0).size() == 125,
                    "Cancel changed policy or history");
        } finally {
            Activity current = monitor.getLastActivity();
            instrumentation.removeMonitor(monitor);
            instrumentation.runOnMainSync(() -> (current == null ? activity : current).finish());
        }
    }

    private static void verifyDisclosure(Instrumentation instrumentation, UiAutomation automation) {
        Instrumentation.ActivityMonitor settings = instrumentation.addMonitor(
                new IntentFilter(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS), null, true);
        try {
            press(automation, "Enable access");
            await(() -> find(automation, "Allow notification capture?") != null, "Notification disclosure missing");
            pressDialog(automation, "Cancel");
            await(() -> find(automation, "Check setup") != null, "Cancel did not return to setup");
            require(settings.getHits() == 0, "Cancel opened Android settings");

            press(automation, "Enable access");
            pressDialog(automation, "Agree and open settings");
            await(() -> settings.getHits() == 1, "Agree did not open Android settings");
        } finally {
            instrumentation.removeMonitor(settings);
        }
    }

    private static void verifyAccessAction(MainActivity activity) {
        LinearLayout root = new CalmUi(activity).column();
        Dashboard dashboard = new Dashboard(activity, root, new Bundle());
        Button settings = labelledButton(root, "Settings");
        require(settings != null && settings.performClick(), "Cannot open notification settings controls");
        Button enable = labelledButton(root, "Enable access");
        Button revoke = labelledButton(root, "Revoke notification access");
        require(enable != null && revoke != null, "Settings has no notification access controls");
        dashboard.setCapture(false, false);
        require(enable.getVisibility() == View.VISIBLE, "Missing permission did not show the action");
        require(revoke.getVisibility() == View.GONE, "Missing permission displayed a revoke action");
        dashboard.setCapture(true, false);
        require(enable.getVisibility() == View.GONE, "Granted permission still offered to enable access");
        require(revoke.getVisibility() == View.VISIBLE, "Granted permission did not show its revoke action");
        dashboard.setCapture(true, true);
        require(enable.getVisibility() == View.GONE, "Active capture still offered to enable access");
        dashboard.setCapture(false, false);
        require(enable.getVisibility() == View.VISIBLE, "Revoked permission did not restore the action");
    }

    private static Button labelledButton(View view, String label) {
        if (view instanceof Button && label.contentEquals(((TextView) view).getText())) {
            return (Button) view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                Button found = labelledButton(group.getChildAt(index), label);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void verifyAppearance(Instrumentation instrumentation, UiAutomation automation,
                                         Activity activity, AppAppearance theme) {
        require(activity != null, "Theme activity missing");
        instrumentation.runOnMainSync(() -> {
            ViewGroup content = activity.findViewById(android.R.id.content);
            ColorDrawable background = (ColorDrawable) content.getChildAt(0).getBackground();
            require(background.getColor() == theme.background, "Incorrect " + theme.label + " surface");
            ViewGroup root = (ViewGroup) content.getChildAt(0);
            int expectedHeader = theme == AppAppearance.LIGHT ? 0xfffff1cb
                    : theme == AppAppearance.DARK ? 0xff2b2519 : 0xff241e14;
            for (int index : new int[]{0, 1}) {
                ColorDrawable header = (ColorDrawable) root.getChildAt(index).getBackground();
                require(header.getColor() == expectedHeader, "Incorrect " + theme.label + " header");
            }
            TypedValue accent = new TypedValue();
            require(activity.getTheme().resolveAttribute(android.R.attr.colorAccent, accent, true)
                    && accent.data == (theme == AppAppearance.LIGHT ? 0xff008069 : 0xff00a884), "Incorrect native " + theme.label + " accent");
            require(AppAppearance.selected(activity) == theme, "Theme preference was not saved");
        });
        int minimum = Math.round(48 * activity.getResources().getDisplayMetrics().density);
        for (String label : new String[]{"Chats", "Media", "Settings", "Theme · " + theme.label}) {
            Rect bounds = new Rect();
            AccessibilityNodeInfo node = findNode(automation.getRootInActiveWindow(), label, false, true);
            require(node != null, "Missing control " + label);
            node.getBoundsInScreen(bounds);
            require(bounds.height() >= minimum, "Control shorter than 48dp " + label);
            require(bounds.width() >= minimum, "Control narrower than 48dp " + label);
        }
    }

    private static boolean hasThumbnail(View view) {
        if (view instanceof android.widget.ImageView) {
            android.widget.ImageView image = (android.widget.ImageView) view;
            return "Open saved video".contentEquals(image.getContentDescription() == null ? "" : image.getContentDescription())
                    && image.getDrawable() instanceof android.graphics.drawable.BitmapDrawable;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                if (hasThumbnail(group.getChildAt(index))) return true;
            }
        }
        return false;
    }

    private static void verifyScreens(Instrumentation instrumentation, UiAutomation automation,
                                      Activity activity, AppAppearance theme) {
        press(automation, "Chats");
        await(() -> find(automation, "WAView") != null && find(automation, "1 matching conversation") != null,
                "Chats in " + theme.label);
        instrumentation.runOnMainSync(() -> {
            ListView chats = findView(activity.getWindow().getDecorView(), ListView.class);
            require(chats.performItemClick(null, 1, chats.getAdapter().getItemId(1)), "Open matching conversation");
        });
        await(() -> find(automation, "Saved history") != null, "Saved history in " + theme.label);
        await(() -> find(automation, "Gallery clip 222") != null, "Matching history row in " + theme.label);
        instrumentation.runOnMainSync(() -> {
            ListView conversation = findView(activity.getWindow().getDecorView(), ListView.class);
            int expected = theme == AppAppearance.LIGHT ? 0xfffffbef
                    : theme == AppAppearance.DARK ? 0xff1c1a15 : 0xff000000;
            require(((ColorDrawable) conversation.getBackground()).getColor() == expected,
                    "Incorrect conversation surface");
        });
        press(automation, "Back to conversations");
        press(automation, "Media");
        await(() -> find(automation, "Videos") != null && findPrefix(automation, "Gallery clip") != null,
                "Media grid in " + theme.label);
        press(automation, "Settings");
        await(() -> find(automation, "Theme · " + theme.label) != null, "Settings in " + theme.label);
    }

    private static void seed(Context context) throws Exception {
        MessageStore store = MessageStore.get(context);
        File dir = new File(context.getFilesDir(), "media");
        Files.createDirectories(dir.toPath());
        File saved = new File(dir, "media-800001.bin");
        File empty = new File(dir, "media-800002.bin");
        try (java.io.InputStream clip = context.getAssets().open("playback.mp4")) {
            Files.copy(clip, saved.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        Files.write(empty.toPath(), new byte[0]);
        store.save(Arrays.asList(video(30, new File(dir, "media-800003.bin").getPath()),
                video(29, empty.getPath()), video(28, saved.getPath())));
        require(store.attachments(VIDEO, SAVED, null, 1).get(0).messageTime == 28,
                "Saved filter limited candidates before checking their files");
        List<MessageStore.Preview> unavailable = store.attachments(VIDEO, UNAVAILABLE, null, 10);
        require(unavailable.size() == 2
                && unavailable.get(0).mediaState == MediaFiles.State.MISSING
                && unavailable.get(1).mediaState == MediaFiles.State.INCOMPLETE, "Unavailable filter");
        for (int i = 101; i <= 222; i++) store.save(Collections.singletonList(video(i, saved.getPath())));
        MessageStore.StorageSummary summary = store.storageInfo();
        require(summary.previews == 125 && summary.attachmentBytes == saved.length()
                && summary.lastNotification == 222, "Real storage and capture totals");
    }

    private static MessageStore.Preview video(long time, String path) {
        return new MessageStore.Preview("gallery", "com.whatsapp", "Synthetic gallery", "Fixture",
                "Gallery clip " + time, time, time, path, "video/mp4", "notification");
    }

    private static int position(Instrumentation instrumentation, Activity activity) {
        AtomicInteger result = new AtomicInteger();
        instrumentation.runOnMainSync(() ->
                result.set(findView(activity.getWindow().getDecorView(), ListView.class).getFirstVisiblePosition()));
        return result.get();
    }

    private static int listCount(Instrumentation instrumentation, Activity activity) {
        AtomicInteger result = new AtomicInteger();
        instrumentation.runOnMainSync(() ->
                result.set(findView(activity.getWindow().getDecorView(), ListView.class).getCount()));
        return result.get();
    }

    static <T extends View> T findView(View view, Class<T> type) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (type.isInstance(view)) return type.cast(view);
        if (view instanceof TabSwipeLayout) return findView(((TabSwipeLayout) view).selectedPage(), type);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                T result = findView(group.getChildAt(i), type);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static AccessibilityNodeInfo listNode(AccessibilityNodeInfo node) {
        if ("android.widget.ListView".contentEquals(node.getClassName())) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            AccessibilityNodeInfo result = child == null ? null : listNode(child);
            if (result != null) return result;
        }
        return null;
    }

    static void press(UiAutomation automation, String label) {
        boolean[] clicked = {false};
        await(() -> {
            if (clicked[0]) return true;
            AccessibilityNodeInfo root = automation.getRootInActiveWindow();
            AccessibilityNodeInfo node = findNode(root, label, false, true);
            if (node == null) node = findNode(root, label, false);
            while (node != null && !node.isClickable()) node = node.getParent();
            clicked[0] = node != null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            return clicked[0];
        }, "Click " + label);
    }

    static void pressDialog(UiAutomation automation, String label) {
        String uppercase = label.toUpperCase(java.util.Locale.ROOT);
        await(() -> find(automation, label) != null || find(automation, uppercase) != null,
                "Missing dialog control " + label);
        press(automation, find(automation, label) != null ? label : uppercase);
    }

    private static AccessibilityNodeInfo find(UiAutomation automation, String label) {
        return findNode(automation.getRootInActiveWindow(), label, false);
    }

    private static AccessibilityNodeInfo findPrefix(UiAutomation automation, String label) {
        return findNode(automation.getRootInActiveWindow(), label, true);
    }

    private static AccessibilityNodeInfo findNode(AccessibilityNodeInfo node, String label, boolean prefix) {
        return findNode(node, label, prefix, false);
    }

    private static AccessibilityNodeInfo findNode(AccessibilityNodeInfo node, String label,
                                                   boolean prefix, boolean buttonOnly) {
        if (node == null) return null;
        CharSequence text = node.getText();
        if (text == null && !buttonOnly) text = node.getContentDescription();
        if ((!buttonOnly || "android.widget.Button".contentEquals(node.getClassName()))
                && text != null && (prefix ? text.toString().startsWith(label) : label.contentEquals(text))) {
            return node;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo match = findNode(node.getChild(i), label, prefix, buttonOnly);
            if (match != null) return match;
        }
        return null;
    }

    static void await(BooleanSupplier condition, String message) {
        long deadline = SystemClock.elapsedRealtime() + 7000;
        while (!condition.getAsBoolean() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(50);
        require(condition.getAsBoolean(), message);
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
