package dev.waview.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.view.WindowInsetsController;

enum AppAppearance {
    LIGHT("Light", "CalmTheme", 0xfffffdf5, 0xfffffaed, 0xffedf0e4, 0xff008069,
            0xff346245, 0xff346245, 0xffe4ece0, 0xfffffbef, 0xff25281f, 0xff565a4b,
            0xffe8e2d0, 0xffb3261e, 0xfffff1cb, 0xfffff9e9, 0xfffffaf0),
    DARK("Dark", "CalmDarkTheme", 0xff1a1914, 0xff211f18, 0xff292e24, 0xff00a884,
            0xffa4d4ae, 0xffa4d4ae, 0xff2a3b2d, 0xff1c1a15, 0xfff3efe4, 0xffc0bcac,
            0xff3c382d, 0xffffb4ab, 0xff2b2519, 0xff211e17, 0xff1e1c16),
    AMOLED("AMOLED", "CalmAmoledTheme", 0xff000000, 0xff14130f, 0xff20251c, 0xff00a884,
            0xffa4d4ae, 0xffa4d4ae, 0xff233125, 0xff000000, 0xfff3efe4, 0xffc0bcac,
            0xff343127, 0xffffb4ab, 0xff241e14, 0xff19160f, 0xff000000);

    final String label;
    final int background, surface, tint, primary, accent, signal, selection, conversation, text, muted, divider, danger;
    final int header, field, navigation;
    private final String theme;

    AppAppearance(String label, String theme, int background, int surface, int tint, int primary,
                  int accent, int signal, int selection, int conversation, int text, int muted, int divider, int danger,
                  int header, int field, int navigation) {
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
        this.header = header;
        this.field = field;
        this.navigation = navigation;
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
