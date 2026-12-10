package dev.waview.app;

public final class DashboardQueries {
    public static void main(String[] args) {
        System.out.println(MessageStore.conversationListSql(false));
        System.out.println(MessageStore.conversationListSql(true));
        System.out.println(MessageStore.historySql(false));
        System.out.println(MessageStore.historySql(true));
        System.out.println(MessageStore.attachmentsSql());
        System.out.println(MessageStore.setupTextSql());
        System.out.println(MessageStore.setupPhotosSql(false));
        System.out.println(MessageStore.setupPhotosSql(true));
        check(SetupCheck.captureStatus(false, true).equals("Notification access is off."));
        check(SetupCheck.captureStatus(true, false).contains("Waiting"));
        check(SetupCheck.captureStatus(true, true).equals("Capture active"));
        check(SetupCheck.archiveStatus(false, false, false, false).equals("Archive off"));
        check(SetupCheck.archiveStatus(true, false, true, false).contains("access lost"));
        check(SetupCheck.archiveStatus(true, true, true, true).contains("access lost"));
        check(SetupCheck.archiveStatus(true, true, false, false).contains("Preparing"));
        check(SetupCheck.archiveStatus(true, true, true, false).equals("Archive active"));
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Incorrect setup status");
    }
}
