package dev.waview.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.view.WindowInsetsController;

enum AppAppearance {
    LIGHT("Light", "CalmTheme", 0xffffffff, 0xffffffff, 0xfff0f2f5, 0xff008069,
            0xff075e54, 0xff25d366, 0xffd9fdd3, 0xffefeae2, 0xff111b21, 0xff54656f,
            0xffe9edef, 0xffb3261e),
    DARK("Dark", "CalmDarkTheme", 0xff0b141a, 0xff111b21, 0xff202c33, 0xff00a884,
            0xff00a884, 0xff00a884, 0xff005c4b, 0xff0b141a, 0xffe9edef, 0xffaebac1,
            0xff2a3942, 0xffffb4ab),
    AMOLED("AMOLED", "CalmAmoledTheme", 0xff000000, 0xff111b21, 0xff202c33, 0xff00a884,
            0xff00a884, 0xff00a884, 0xff005c4b, 0xff000000, 0xffe9edef, 0xffaebac1,
            0xff2a3942, 0xffffb4ab);

    final String label;
    final int background, surface, tint, primary, accent, signal, selection, conversation, text, muted, divider, danger;
    private final String theme;

    AppAppearance(String label, String theme, int background, int surface, int tint, int primary,
                  int accent, int signal, int selection, int conversation, int text, int muted, int divider, int danger) {
        this.label = label;
        this.theme = theme;
        this.background = background;
        this.surface = surface;
        this.tint = tint;
        this.primary = primary;
        this.accent = accent;
        this.signal = signal;
        this.selection = selection;
        this.conversation = conversation;
        this.text = text;
        this.muted = muted;
        this.divider = divider;
        this.danger = danger;
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("appearance", Context.MODE_PRIVATE);
    }

    static AppAppearance selected(Context context) {
        return fromSaved(preferences(context).getString("theme", LIGHT.name()));
    }

    static AppAppearance fromSaved(String value) {
        for (AppAppearance appearance : values()) {
            if (appearance.name().equals(value)) return appearance;
        }
        return LIGHT;
    }

    void save(Context context) {
        preferences(context).edit().putString("theme", name()).apply();
    }

    void apply(Activity activity) {
        int style = activity.getResources().getIdentifier(theme, "style", activity.getPackageName());
        if (style != 0) activity.setTheme(style);
    }

    void applySystemBars(View root) {
        WindowInsetsController bars = root.getWindowInsetsController();
        int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        if (bars != null) bars.setSystemBarsAppearance(this == LIGHT ? mask : 0, mask);
        root.requestApplyInsets();
    }
}
