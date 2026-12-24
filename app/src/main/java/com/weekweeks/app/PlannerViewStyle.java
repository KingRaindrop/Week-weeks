package com.weekweeks.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Surface, typography and event labels shared by the editor and the personal events page. */
abstract class PlannerViewStyle {
    final Context context;
    final boolean dark;
    final UiSemanticPalette palette;
    final int sheetBg, surface, field, ink, muted, line, coral, lavender, danger;

    PlannerViewStyle(Context context, boolean dark, PastelAccent theme) {
        this.context = context;
        this.dark = dark;
        if (theme == null) theme = PastelAccent.classic(dark);
        palette = UiSemanticPalette.of(dark, theme.accent);
        sheetBg = palette.surface;
        surface = palette.inset;
        field = palette.inset;
        ink = palette.text;
        muted = palette.secondary;
        line = palette.divider;
        coral = palette.accent;
        lavender = theme.tint;
        danger = palette.error;
    }

    static String pastEventLabel(Context context, PersonalEvent event) {
        return context.getString(event.endMinutes == PersonalEvent.NO_END ? R.string.sheet_event_due : R.string.sheet_event_ended);
    }

    String dateLabel(PersonalEvent e) {
        if (!PersonalEvent.validDate(e.year, e.month, e.day)) return s(R.string.sheet_date_invalid);
        String[] months = context.getResources().getStringArray(R.array.sheet_month_labels);
        String[] days = context.getResources().getStringArray(R.array.sheet_weekday_names);
        return s(R.string.sheet_date_label, e.year, months[e.month - 1], e.day, days[e.weekday()]);
    }

    String reminderStatus(PersonalEvent event, long now) {
        String original = PersonalEvent.remindLabel(event.remindMinutes);
        return event.reminderExpired(now) ? s(R.string.sheet_reminder_expired_status, original) : original;
    }

    String s(int resId, Object... args) {
        return args.length == 0 ? context.getString(resId) : context.getString(resId, args);
    }

    TextView quickChip(String label, View.OnClickListener listener) {
        TextView chip = text(label, 12, coral, true);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(12), dp(7), dp(12), dp(7));
        chip.setBackground(ripple(lavender, 15));
        chip.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(32));
        lp.rightMargin = dp(8);
        chip.setLayoutParams(lp);
        return chip;
    }

    Drawable ripple(int fill, float radius) {
        return rippleBordered(fill, radius, Color.TRANSPARENT);
    }

    Drawable rippleBordered(int fill, float radius, int strokeColor) {
        GradientDrawable content = round(fill, radius);
        if (strokeColor != Color.TRANSPARENT) content.setStroke(dp(1), strokeColor);
        return new RippleDrawable(ColorStateList.valueOf(dark ? Color.argb(50, 255, 255, 255) : Color.argb(36, 37, 49, 77)),
                content, round(Color.WHITE, radius));
    }

    static String nonempty(String s, String fallback) { return s == null || s.trim().isEmpty() ? fallback : s; }
    int dp(float v) { return Math.round(v * context.getResources().getDisplayMetrics().density); }
    static int color(String value) { return Color.parseColor(value); }

    LinearLayout column() { LinearLayout l = new LinearLayout(context); l.setOrientation(LinearLayout.VERTICAL); return l; }
    LinearLayout row() { LinearLayout l = new LinearLayout(context); l.setOrientation(LinearLayout.HORIZONTAL); return l; }

    TextView text(String value, float size, int color, boolean bold) {
        TextView t = new TextView(context);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        t.setEllipsize(TextUtils.TruncateAt.END);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    GradientDrawable round(int c, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(c);
        d.setCornerRadius(dp(radius));
        return d;
    }

}
