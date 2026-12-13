package dev.waview.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.Layout;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

final class CalmUi {
    static final int TITLE = 28;
    static final int GUTTER = 20;
    static final int BODY = 16;
    static final int META = 13;
    static final int TARGET = 48;
    static final int ICON = 24;
    private final Context context;
    final AppAppearance palette;

    CalmUi(Context context) {
        this.context = context;
        palette = AppAppearance.selected(context);
    }

    int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    TextView text(String value, int size, int color) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    TextView heading(String value, int size) {
        TextView view = text(value, size, palette.text);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        view.setAccessibilityHeading(true);
        return view;
    }

    TextView medium(String value, int size, int color) {
        TextView view = text(value, size, color);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    LinearLayout column() {
        LinearLayout view = new LinearLayout(context);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    LinearLayout row() {
        LinearLayout view = new LinearLayout(context);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    void pad(View view, int left, int top, int right, int bottom) {
        view.setPaddingRelative(dp(left), dp(top), dp(right), dp(bottom));
    }

    View headerInset(LinearLayout root) {
        View inset = new View(context);
        inset.setBackgroundColor(palette.header);
        inset.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(inset, new LinearLayout.LayoutParams(-1, 0));
        return inset;
    }

    void setInsetHeight(View inset, int height) {
        ViewGroup.LayoutParams params = inset.getLayoutParams();
        if (params.height == height) return;
        params.height = height;
        inset.setLayoutParams(params);
    }

    Drawable navigationTab(boolean selected) {
        Drawable background = tap(palette.navigation, 4, false);
        if (!selected) return background;
        LayerDrawable indicator = new LayerDrawable(new Drawable[]{
                background, new ColorDrawable(palette.accent)
        });
        indicator.setLayerSize(1, dp(28), dp(2));
        indicator.setLayerGravity(1, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        return indicator;
    }

    View divider() {
        View line = new View(context);
        line.setBackgroundColor(palette.divider);
        line.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(1)));
        return line;
    }

    GradientDrawable shape(int color, int radius, boolean border) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        if (border) shape.setStroke(dp(1), palette.divider);
        return shape;
    }

    Drawable tap(int color, int radius, boolean border) {
        return new RippleDrawable(ColorStateList.valueOf((palette.accent & 0x00ffffff) | 0x26000000),
                shape(color, radius, border), shape(palette.surface, radius, false));
    }

    Button button(String label, int surface) {
        Button button = new Button(context, null, android.R.attr.borderlessButtonStyle);
        button.setText(label);
        button.setTextSize(14);
        button.setTextColor(palette.text);
        button.setAllCaps(false);
        button.setGravity(Gravity.CENTER);
        button.setMinimumHeight(dp(TARGET));
        button.setMinimumWidth(dp(TARGET));
        button.setMinHeight(dp(TARGET));
        button.setMinWidth(dp(TARGET));
        button.setBackground(tap(surface, 8, false));
        button.setStateListAnimator(null);
        pad(button, 10, 6, 10, 6);
        return button;
    }

    void centerButtonIconAndText(Button button) {
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            Drawable icon = button.getCompoundDrawablesRelative()[0];
            if (icon == null) return;
            int labelWidth = (int) Math.ceil(Layout.getDesiredWidth(button.getText(), button.getPaint()));
            int contentWidth = icon.getBounds().width() + button.getCompoundDrawablePadding() + labelWidth;
            int inset = Math.max(dp(8), (right - left - contentWidth) / 2);
            if (inset != button.getPaddingStart()) {
                button.setPaddingRelative(inset, button.getPaddingTop(), inset, button.getPaddingBottom());
            }
        });
    }

    ImageButton iconButton(String description, String icon) {
        ImageButton button = new ImageButton(context);
        button.setContentDescription(description);
        button.setImageDrawable(glyph(icon, palette.text));
        button.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        button.setBackground(tap(Color.TRANSPARENT, 8, false));
        pad(button, 0, 0, 0, 0);
        return button;
    }

    Drawable glyph(String name, int color) {
        return glyph(name, color, ICON);
    }

    Drawable glyph(String name, int color, int size) {
        return new Drawable() {
            final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override public int getIntrinsicWidth() { return dp(size); }
            @Override public int getIntrinsicHeight() { return dp(size); }
            @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
            @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }

            @Override public void draw(Canvas canvas) {
                int saved = canvas.save();
                canvas.translate(getBounds().left, getBounds().top);
                canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
                if (("Back".equals(name) || "Next".equals(name)) && getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) {
                    canvas.translate(24, 0);
                    canvas.scale(-1, 1);
                }
                paint.setColor(color);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.8f);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                switch (name) {
                    case "Chats":
                        path(canvas, 3, 5, 21, 5, 21, 17, 10, 17, 5, 21, 5, 17, 3, 17, 3, 5);
                        path(canvas, 8, 9, 16, 9);
                        path(canvas, 8, 12, 14, 12);
                        break;
                    case "Media":
                        canvas.drawRoundRect(3, 4, 21, 20, 3, 3, paint);
                        canvas.drawCircle(9, 9, 1.25f, paint);
                        path(canvas, 4, 17, 9, 13, 12, 15, 16, 11, 20, 15);
                        break;
                    case "Settings":
                        path(canvas, 4, 6, 7, 6);
                        path(canvas, 11, 6, 20, 6);
                        path(canvas, 4, 12, 13, 12);
                        path(canvas, 17, 12, 20, 12);
                        path(canvas, 4, 18, 7, 18);
                        path(canvas, 11, 18, 20, 18);
                        canvas.drawCircle(9, 6, 2, paint);
                        canvas.drawCircle(15, 12, 2, paint);
                        canvas.drawCircle(9, 18, 2, paint);
                        break;
                    case "Shield":
                        path(canvas, 12, 3, 20, 6, 19, 14, 16, 18, 12, 21, 8, 18, 5, 14, 4, 6, 12, 3);
                        path(canvas, 8, 12, 11, 15, 16, 10);
                        break;
                    case "Import":
                    case "Export":
                        path(canvas, 4, 15, 4, 20, 20, 20, 20, 15);
                        if ("Import".equals(name)) path(canvas, 8, 10, 12, 14, 16, 10);
                        else path(canvas, 8, 8, 12, 4, 16, 8);
                        path(canvas, 12, 4, 12, 14);
                        break;
                    case "Theme":
                        canvas.drawCircle(12, 12, 8, paint);
                        canvas.drawLine(12, 4, 12, 20, paint);
                        paint.setStyle(Paint.Style.FILL);
                        canvas.drawArc(4, 4, 20, 20, 90, 180, true, paint);
                        break;
                    case "Bell":
                        path(canvas, 4, 17, 6, 14, 6, 9, 8, 5, 12, 4, 16, 5, 18, 9, 18, 14, 20, 17, 4, 17);
                        path(canvas, 10, 20, 14, 20);
                        break;
                    case "Folder":
                        path(canvas, 3, 19, 3, 5, 10, 5, 12, 8, 21, 8, 21, 19, 3, 19);
                        break;
                    case "Check":
                        canvas.drawCircle(12, 12, 8.5f, paint);
                        path(canvas, 8, 12, 11, 15, 16, 9);
                        break;
                    case "Pause":
                    case "Play":
                        canvas.drawCircle(12, 12, 8.5f, paint);
                        if ("Pause".equals(name)) {
                            path(canvas, 10, 9, 10, 15);
                            path(canvas, 14, 9, 14, 15);
                        } else {
                            path(canvas, 10, 8.5f, 15, 12, 10, 15.5f, 10, 8.5f);
                        }
                        break;
                    case "Lock":
                        canvas.drawRoundRect(5, 10, 19, 20, 2, 2, paint);
                        canvas.drawArc(8, 4, 16, 13, 180, 180, false, paint);
                        path(canvas, 8, 8, 8, 10);
                        path(canvas, 16, 8, 16, 10);
                        path(canvas, 12, 14, 12, 16);
                        break;
                    case "Clock":
                        canvas.drawCircle(12, 12, 8.5f, paint);
                        path(canvas, 12, 7, 12, 12, 15, 14);
                        break;
                    case "Refresh":
                        canvas.drawArc(4, 4, 20, 20, 12, 303, false, paint);
                        path(canvas, 20, 5, 20, 10, 15, 10);
                        break;
                    case "File":
                        path(canvas, 6, 3, 14, 3, 19, 8, 19, 21, 6, 21, 6, 3);
                        path(canvas, 14, 3, 14, 8, 19, 8);
                        break;
                    case "Copy":
                        canvas.drawRoundRect(8, 8, 20, 21, 2, 2, paint);
                        path(canvas, 4, 16, 4, 3, 15, 3);
                        break;
                    case "Storage":
                        canvas.drawRoundRect(3, 5, 21, 19, 3, 3, paint);
                        path(canvas, 4, 13, 20, 13);
                        canvas.drawCircle(16, 16, 0.7f, paint);
                        break;
                    case "Delete":
                        path(canvas, 4, 7, 20, 7);
                        path(canvas, 9, 7, 9, 4, 15, 4, 15, 7);
                        path(canvas, 6, 7, 7, 20, 17, 20, 18, 7);
                        break;
                    case "Video":
                        canvas.drawRoundRect(3, 4, 21, 20, 3, 3, paint);
                        path(canvas, 10, 8, 16, 12, 10, 16, 10, 8);
                        break;
                    case "Search":
                        canvas.drawCircle(10, 10, 5.8f, paint);
                        path(canvas, 14.5f, 14.5f, 20, 20);
                        break;
                    case "Clear":
                        path(canvas, 6, 6, 18, 18);
                        path(canvas, 6, 18, 18, 6);
                        break;
                    case "Back":
                        path(canvas, 11, 5, 4, 12, 11, 19);
                        path(canvas, 4, 12, 20, 12);
                        break;
                    case "Next":
                        path(canvas, 9, 6, 15, 12, 9, 18);
                        break;
                    case "Down":
                        path(canvas, 6, 9, 12, 15, 18, 9);
                        break;
                    default:
                        paint.setStyle(Paint.Style.FILL);
                        for (int y = 5; y <= 19; y += 7) canvas.drawCircle(12, y, 1.55f, paint);
                }
                canvas.restoreToCount(saved);
            }

            private void path(Canvas canvas, float... points) {
                Path path = new Path();
                path.moveTo(points[0], points[1]);
                for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
                canvas.drawPath(path, paint);
            }
        };
    }
}
