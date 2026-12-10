package dev.waview.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.view.WindowInsetsController;

enum AppAppearance {
    LIGHT("Light", "CalmTheme", 0xfff7f8f3, 0xffffffff, 0xffe6eedc,
            0xff527c48, 0xff20352c, 0xff526457, 0xffdce4d8, 0xff8b3937),
    DARK("Dark", "CalmDarkTheme", 0xff151c18, 0xff202923, 0xff2a3b30,
            0xffa7cf9e, 0xffedf5ec, 0xffb0c2b1, 0xff40564a, 0xffffb7ae),
    AMOLED("AMOLED", "CalmAmoledTheme", 0xff000000, 0xff101612, 0xff1b2820,
            0xffa7cf9e, 0xffedf5ec, 0xffb0c2b1, 0xff395044, 0xffffb7ae);

    final String label;
    final int background, surface, tint, accent, text, muted, divider, danger;
    private final String theme;

    AppAppearance(String label, String theme, int background, int surface, int tint,
                  int accent, int text, int muted, int divider, int danger) {
        this.label = label;
        this.theme = theme;
        this.background = background;
        this.surface = surface;
        this.tint = tint;
        this.accent = accent;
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
