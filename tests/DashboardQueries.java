package dev.waview.app;

public final class DashboardQueries {
    public static void main(String[] args) {
        System.out.println(MessageStore.conversationListSql(false, false, false));
        System.out.println(MessageStore.conversationListSql(true, false, false));
        System.out.println(MessageStore.historySql(false, false));
        System.out.println(MessageStore.historySql(true, false));
        for (MessageStore.AttachmentType type : MessageStore.AttachmentType.values()) {
            System.out.println(MessageStore.attachmentsSql(type, false));
        }
        System.out.println(MessageStore.storageSummarySql());
        System.out.println(MessageStore.setupTextSql());
        System.out.println(MessageStore.setupPhotosSql(false));
        System.out.println(MessageStore.setupPhotosSql(true));
        System.out.println(MessageStore.historySql(false, true));
        System.out.println(MessageStore.historySql(true, true));
        System.out.println(MessageStore.conversationListSql(true, true, false));
        System.out.println(MessageStore.attachmentsSql(MessageStore.AttachmentType.ALL, true));
        System.out.println(MessageStore.conversationListSql(false, true, false));
        System.out.println(MessageStore.conversationListSql(true, false, true));
        System.out.println(MessageStore.conversationListSql(true, true, true));
        System.out.println(MessageStore.CHAT_INDEX);
        System.out.println(MessageStore.MEDIA_INDEX);
        check(SetupCheck.captureStatus(false, true, false).equals("Notification access is off."));
        check(SetupCheck.captureStatus(true, false, false).contains("Waiting"));
        check(SetupCheck.captureStatus(true, true, false).equals("Capture active"));
        check(SetupCheck.captureStatus(true, true, true).equals("Capture paused"));
        check(SetupCheck.archiveStatus(false, false, false, false).equals("Archive off"));
        check(SetupCheck.archiveStatus(true, false, true, false).contains("access lost"));
        check(SetupCheck.archiveStatus(true, true, true, true).contains("access lost"));
        check(SetupCheck.archiveStatus(true, true, false, false).contains("Preparing"));
        check(SetupCheck.archiveStatus(true, true, true, false).equals("Archive active"));
        check(AppAppearance.fromSaved("missing") == AppAppearance.LIGHT);
        check(AppAppearance.AMOLED.background == 0xff000000);
        for (AppAppearance appearance : AppAppearance.values()) {
            check(AppAppearance.fromSaved(appearance.name()) == appearance);
            for (int surface : new int[]{appearance.background, appearance.surface, appearance.tint, appearance.conversation}) {
                requireContrast(appearance.text, surface, 4.5);
                requireContrast(appearance.muted, surface, 4.5);
                requireContrast(appearance.accent, surface, 3);
            }
            requireContrast(appearance == AppAppearance.LIGHT ? appearance.accent : appearance.text, appearance.selection, 4.5);
            requireContrast(appearance.accent, appearance.surface, 4.5);
            requireContrast(appearance.danger, appearance.surface, 4.5);
        }
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Incorrect setup status");
    }

    private static void requireContrast(int foreground, int background, double minimum) {
        double a = luminance(foreground), b = luminance(background);
        if ((Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05) < minimum) {
            throw new AssertionError("Theme contrast below " + minimum);
        }
    }

    private static double luminance(int color) {
        return 0.2126 * linear(color >> 16) + 0.7152 * linear(color >> 8) + 0.0722 * linear(color);
    }

    private static double linear(int component) {
        double value = (component & 255) / 255.0;
        return value <= 0.04045 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
    }
}
