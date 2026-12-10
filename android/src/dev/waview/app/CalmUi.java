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
    static final int BG = 0xfff7f8f3, WHITE = 0xffffffff, SAGE = 0xffe6eedc;
    static final int ACCENT = 0xff527c48, INK = 0xff20352c, MUTED = 0xff66756b;
    static final int LINE = 0xffdce4d8;
    private final Context context;

    CalmUi(Context context) {
        this.context = context;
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
        TextView view = text(value, size, INK);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setAccessibilityHeading(true);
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
        line.setBackgroundColor(LINE);
        line.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(1)));
        return line;
    }

    GradientDrawable shape(int color, int radius, boolean border) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        if (border) shape.setStroke(dp(1), LINE);
        return shape;
    }

    Drawable tap(int color, int radius, boolean border) {
        return new RippleDrawable(ColorStateList.valueOf(0x26527c48),
                shape(color, radius, border), shape(WHITE, radius, false));
    }

    Button button(String label, int surface) {
        Button button = new Button(context, null, android.R.attr.borderlessButtonStyle);
        button.setText(label);
        button.setTextSize(14);
        button.setTextColor(INK);
        button.setAllCaps(false);
        button.setGravity(Gravity.CENTER);
        button.setMinimumHeight(dp(48));
        button.setMinimumWidth(dp(48));
        button.setMinHeight(dp(48));
        button.setMinWidth(dp(48));
        button.setBackground(tap(surface, 14, false));
        button.setStateListAnimator(null);
        pad(button, 10, 6, 10, 6);
        return button;
    }

    ImageButton iconButton(String description, String icon) {
        ImageButton button = new ImageButton(context);
        button.setContentDescription(description);
        button.setImageDrawable(glyph(icon, INK));
        if ("Back".equals(icon)) button.getDrawable().setAutoMirrored(true);
        button.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        button.setBackground(tap(BG, 14, false));
        pad(button, 0, 0, 0, 0);
        return button;
    }

    Drawable glyph(String name, int color) {
        return new Drawable() {
            final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override public int getIntrinsicWidth() { return dp(21); }
            @Override public int getIntrinsicHeight() { return dp(21); }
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
                    case "Home":
                        path(canvas, 3, 11, 12, 4, 21, 11, 21, 20, 15, 20, 15, 15,
                                9, 15, 9, 20, 3, 20, 3, 11);
                        break;
                    case "Media":
                        canvas.drawRoundRect(3, 4, 21, 20, 3, 3, paint);
                        canvas.drawCircle(9, 9, 1.25f, paint);
                        path(canvas, 4, 17, 9, 13, 12, 15, 16, 11, 20, 15);
                        break;
                    case "Settings":
                        path(canvas, 4, 6, 20, 6);
                        path(canvas, 4, 12, 20, 12);
                        path(canvas, 4, 18, 20, 18);
                        paint.setStyle(Paint.Style.FILL);
                        canvas.drawCircle(9, 6, 2.5f, paint);
                        canvas.drawCircle(15, 12, 2.5f, paint);
                        canvas.drawCircle(9, 18, 2.5f, paint);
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
