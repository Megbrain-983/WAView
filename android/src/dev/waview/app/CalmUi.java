package dev.waview.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

final class CalmUi {
    static final int TITLE = 22;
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
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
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
        button.setBackground(tap(surface, 14, false));
        button.setStateListAnimator(null);
        pad(button, 10, 6, 10, 6);
        return button;
    }

    ImageButton iconButton(String description, String icon) {
        ImageButton button = new ImageButton(context);
        button.setContentDescription(description);
        button.setImageDrawable(glyph(icon, palette.text));
        if ("Back".equals(icon)) button.getDrawable().setAutoMirrored(true);
        button.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        button.setBackground(tap(palette.background, 14, false));
        pad(button, 0, 0, 0, 0);
        return button;
    }

    Drawable glyph(String name, int color) {
        return new Drawable() {
            final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override public int getIntrinsicWidth() { return dp(ICON); }
            @Override public int getIntrinsicHeight() { return dp(ICON); }
            @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
            @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }

            @Override public void draw(Canvas canvas) {
                int saved = canvas.save();
                canvas.translate(getBounds().left, getBounds().top);
                canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
                paint.setColor(color);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.8f);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                switch (name) {
                    case "Chats":
                    case "Chats selected":
                        if (name.endsWith(" selected")) paint.setStyle(Paint.Style.FILL);
                        canvas.drawRoundRect(3, 4, 21, 17, 4, 4, paint);
                        path(canvas, 6, 16, 6, 21, 12, 16);
                        if (name.endsWith(" selected")) paint.setColor(palette.selection);
                        paint.setStyle(Paint.Style.STROKE);
                        path(canvas, 8, 9, 16, 9);
                        path(canvas, 8, 12, 14, 12);
                        break;
                    case "Media":
                    case "Media selected":
                        if (name.endsWith(" selected")) paint.setStyle(Paint.Style.FILL);
                        canvas.drawRoundRect(3, 4, 21, 20, 3, 3, paint);
                        if (name.endsWith(" selected")) paint.setColor(palette.selection);
                        paint.setStyle(Paint.Style.STROKE);
                        canvas.drawCircle(9, 9, 1.25f, paint);
                        path(canvas, 4, 17, 9, 13, 12, 15, 16, 11, 20, 15);
                        break;
                    case "Settings":
                    case "Settings selected":
                        path(canvas, 4, 6, 20, 6);
                        path(canvas, 4, 12, 20, 12);
                        path(canvas, 4, 18, 20, 18);
                        if (name.endsWith(" selected")) paint.setStyle(Paint.Style.FILL);
                        canvas.drawCircle(9, 6, 2.5f, paint);
                        canvas.drawCircle(15, 12, 2.5f, paint);
                        canvas.drawCircle(9, 18, 2.5f, paint);
                        break;
                    case "Shield":
                        path(canvas, 12, 3, 20, 6, 19, 14, 16, 18, 12, 21, 8, 18, 5, 14, 4, 6, 12, 3);
                        path(canvas, 8, 12, 11, 15, 16, 10);
                        break;
                    case "Transfer":
                        path(canvas, 7, 4, 7, 18, 3, 14);
                        path(canvas, 7, 18, 11, 14);
                        path(canvas, 17, 20, 17, 6, 13, 10);
                        path(canvas, 17, 6, 21, 10);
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
