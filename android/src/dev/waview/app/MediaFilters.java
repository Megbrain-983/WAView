package dev.waview.app;

import android.content.Context;
import android.os.Bundle;
import android.view.Menu;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.PopupMenu;

import java.util.function.IntConsumer;

import static dev.waview.app.MessageStore.AttachmentType;
import static dev.waview.app.MessageStore.Availability;

final class MediaFilters {
    private static final String[] TYPES = {"All types", "Photos", "Videos", "Other files"};
    private static final String[] AVAILABILITY = {"Any availability", "Saved files", "Unavailable"};

    final LinearLayout view;
    private final Button typeButton, availabilityButton;
    private final Runnable changed;
    private final CalmUi ui;
    private AttachmentType type;
    private Availability availability;

    MediaFilters(Context context, CalmUi ui, Bundle state, Runnable changed) {
        this.changed = changed;
        this.ui = ui;
        type = AttachmentType.values()[selection(state, "media_type", TYPES.length)];
        availability = Availability.values()[selection(state, "media_availability", AVAILABILITY.length)];
        view = ui.row();
        ui.pad(view, CalmUi.GUTTER, 8, CalmUi.GUTTER, 4);
        typeButton = addButton(ui);
        availabilityButton = addButton(ui);
        LinearLayout.LayoutParams right = (LinearLayout.LayoutParams) availabilityButton.getLayoutParams();
        right.setMarginStart(ui.dp(8));
        typeButton.setOnClickListener(button -> choose(context, typeButton, TYPES, type.ordinal(),
                i -> select(AttachmentType.values()[i], availability)));
        availabilityButton.setOnClickListener(button -> choose(context, availabilityButton, AVAILABILITY,
                availability.ordinal(), i -> select(type, Availability.values()[i])));
        updateLabels();
    }

    private Button addButton(CalmUi ui) {
        Button button = ui.button("", ui.palette.field);
        button.setCompoundDrawablePadding(ui.dp(4));
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null,
                ui.glyph("Down", ui.palette.accent, 18), null);
        button.setMinimumWidth(0);
        button.setMinWidth(0);
        view.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
        return button;
    }

    private static int selection(Bundle state, String key, int size) {
        int value = state == null ? 0 : state.getInt(key, 0);
        return value >= 0 && value < size ? value : 0;
    }

    private static void choose(Context context, Button button, String[] labels, int selected,
                               IntConsumer selection) {
        PopupMenu popup = new PopupMenu(context, button);
        Menu menu = popup.getMenu();
        for (int i = 0; i < labels.length; i++) menu.add(1, i, i, labels[i]);
        menu.setGroupCheckable(1, true, true);
        menu.findItem(selected).setChecked(true);
        popup.setOnMenuItemClickListener(item -> {
            selection.accept(item.getItemId());
            return true;
        });
        popup.show();
    }

    AttachmentType type() { return type; }
    Availability availability() { return availability; }

    boolean isFiltered() {
        return type != AttachmentType.ALL || availability != Availability.ANY;
    }

    void reset() {
        select(AttachmentType.ALL, Availability.ANY);
    }

    void save(Bundle state) {
        state.putInt("media_type", type.ordinal());
        state.putInt("media_availability", availability.ordinal());
    }

    private void select(AttachmentType type, Availability availability) {
        if (this.type == type && this.availability == availability) return;
        this.type = type;
        this.availability = availability;
        updateLabels();
        changed.run();
    }

    private void updateLabels() {
        String typeLabel = TYPES[type.ordinal()];
        String availabilityLabel = AVAILABILITY[availability.ordinal()];
        typeButton.setBackground(ui.tap(type == AttachmentType.ALL ? ui.palette.field : ui.palette.selection, 6, true));
        availabilityButton.setBackground(ui.tap(availability == Availability.ANY
                ? ui.palette.field : ui.palette.selection, 6, true));
        typeButton.setText(typeLabel);
        typeButton.setContentDescription("Media type, " + typeLabel);
        availabilityButton.setText(availabilityLabel);
        availabilityButton.setContentDescription("File availability, " + availabilityLabel);
    }
}
