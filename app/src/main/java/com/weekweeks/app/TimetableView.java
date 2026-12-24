package com.weekweeks.app;

import com.weekweeks.app.ui.agenda.AgendaWindowLayout;
import com.weekweeks.app.ui.timetable.WeekGridLayout;
import com.weekweeks.app.ui.timetable.WeekTitleSlider;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.provider.Settings;
import android.graphics.Rect;
import android.view.animation.DecelerateInterpolator;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Dependency-free, presentation-only timetable. Days are Monday=0; periods are 1-based. */
public class TimetableView extends FrameLayout {
    public static class Entry implements CourseOverlapLayout.Item {
        long id;
        int day, start, end, color;
        String name, room, time, period, teacherLabel;
        public int overlapDay() { return day; }
        public int overlapStart() { return start; }
        public int overlapEnd() { return end; }
    }

    /** A personal agenda item shown in the list and independent week event strip. */
    public static class EventEntry implements WeekEventLayout.Item, AgendaTimelineLayout.Item {
        long id, endMillis;
        boolean hasEnd;
        int day, startMinutes;
        int endMinutes = -1;
        String title, time, location;
        @Override public int eventDay() { return day; }
        @Override public int eventStartMinutes() { return startMinutes; }
        @Override public int eventEndMinutes() { return endMinutes; }
        @Override public long eventId() { return id; }
    }

    public interface Actions {
        void onImport();
        void onSettings();
        /** Cycle the content filter without switching between week and list. */
        default void onCycleDisplayMode() {}
        /** Switch between light and dark mode. */
        void onToggleTheme();
        void onAdd(int day, int period);
        /** Tap: read-only course details. */
        void onCourse(long id);
        void onCourses(long[] ids);
        /** Long press: open the editor. Kept separate from tap to avoid accidental edits. */
        void onEditCourse(long id);
        void onPreviousWeek();
        void onNextWeek();
        void onPickWeek();
        default String previewWeek(int direction) { return null; }
        void onCurrentWeek();
        /** The hero countdown reached zero: a class just started or ended. Re-bind fresh data. */
        void onCountdownFinished();
        void onAddEvent();
        void onAddEventOnDate(long dateMillis);
        void onEvent(long id);
        /** Choose an event when several visible timeline blocks share a narrow day column. */
        default void onEvents(long[] ids) { if (ids != null && ids.length > 0) onEvent(ids[0]); }
        /** A long press requests confirmation for one event, never bulk deletion. */
        default void onRequestEventDelete(long... handles) {}
        /** 「我的」tab: personal agenda management and settings. */
        void onMine();
        /** Called only after a page selection commits, never for a drag preview. */
        default void onTabChanged(int previous, int current) {}
    }

    private final String[] DAYS = getResources().getStringArray(R.array.view_days);
    private static final Pattern CLOCK = Pattern.compile("(\\d{1,2}):(\\d{2})");
    private final boolean dark;
    private final Actions actions;
    private final int background, surface, ink, muted, line, coral;
    private final UiSemanticPalette uiColors;
    private final int bottomHeight;
    private final PastelAccent theme;
    private final LinearLayout list, bottom;
    private final FrameLayout pageHost;
    private final ScrollView scroll, agendaScroll;
    private AgendaWindow agendaWindow;
    private Bundle pendingListAnchor;
    private int listRestoreGeneration;
    private final PageHeader[] headers;
    // Keep the week header references available to layout diagnostics.
    private final FrameLayout heroFrame;
    private final View importButton;
    private final TextView countdown;
    private final TabNavigationState navigation = new TabNavigationState();
    private ValueAnimator pageAnimator;
    private long transitionGeneration;
    private boolean contentRefreshPending;
    private boolean weekDirty, listDirty, restoringWeekScroll, restoringListScroll;
    private int contentUpdateDepth;
    private long countdownTarget = -1;
    private boolean countdownUntilEnd, countdownFired;
    private Runnable countdownCompletion;
    private final Runnable countdownTick = new Runnable() {
        @Override public void run() {
            if (!canRunCountdown()) return;
            updateCountdown();
            if (canRunCountdown() && !countdownFired && countdownCompletion == null) {
                long now = System.currentTimeMillis();
                long remaining = countdownTarget - now;
                if (remaining <= 0) {
                    // The target may pass while the two headers are being refreshed.
                    updateCountdown();
                    return;
                }
                // mm:ss below one hour: tick on each whole second. Otherwise only minutes are shown,
                // so wake up when the displayed minute changes (or when the one-hour mark is crossed).
                long delay = remaining <= 3_600_000L
                        ? 1000 - (now % 1000)
                        : Math.min(remaining % 60_000L + 1, remaining - 3_600_000L + 1);
                postDelayed(this, Math.max(50, delay));
            }
        }
    };
    private final TextView[] tabLabels = new TextView[3];
    private final IconView[] tabIcons = new IconView[3];
    private final WeekGrid grid;
    private final WeekViewport weekViewport;
    private final TextView gridHint;
    private final List<Entry> entries = new ArrayList<>();
    private final List<EventEntry> events = new ArrayList<>();
    private String[] dayDates;
    private long[] dayDateMillis;
    private boolean outsideSemester;
    /** Display order of weekdays (Mon=0) by actual date. */
    private final int[] dayRank = {0, 1, 2, 3, 4, 5, 6};
    private final List<String> times = new ArrayList<>();
    private boolean listMode, preview, storageLocked, actualWeek;
    private DisplayMode displayMode = DisplayMode.COMBINED;
    private String featureStatus;
    private String suppliedEmptyMessage;
    private Entry featured;
    private final String HINT = s(R.string.view_hint);
    private String emptyMessage = s(R.string.view_empty_default);
    private int selectedTab;

    /** Layout-tool constructor: light theme, no host actions. */
    public TimetableView(Context context) {
        this(context, false, PastelAccent.classic(false), null);
    }

    public TimetableView(Context context, boolean dark, PastelAccent theme, Actions actions) {
        super(context);
        this.dark = dark;
        this.theme = theme == null ? PastelAccent.classic(dark) : theme;
        this.actions = actions;
        uiColors = UiSemanticPalette.of(dark, this.theme.accent);
        background = uiColors.background;
        surface = uiColors.surface;
        ink = uiColors.text;
        muted = uiColors.secondary;
        line = uiColors.divider;
        coral = uiColors.accent;
        float fontScale = Math.max(1f, getResources().getConfiguration().fontScale);
        bottomHeight = dp(Math.max(62, 36 + 25 * fontScale));
        setBackgroundColor(background);
        setClipToPadding(true);
        pageHost = new FrameLayout(context);
        pageHost.setClipChildren(true);
        FrameLayout.LayoutParams pages = new FrameLayout.LayoutParams(-1, -1);
        pages.bottomMargin = bottomHeight;
        addView(pageHost, pages);
        scroll = newPageScroll(context);
        agendaScroll = newPageScroll(context);
        headers = new PageHeader[]{new PageHeader(context, false), new PageHeader(context, true)};
        scroll.addView(headers[0].content, new ScrollView.LayoutParams(-1, -2));
        agendaScroll.addView(headers[1].content, new ScrollView.LayoutParams(-1, -2));
        heroFrame = headers[0].heroFrame;
        importButton = headers[0].importButton;
        countdown = headers[0].countdown;
        grid = new WeekGrid(context);
        gridHint = text(s(R.string.compact_week_scroll_hint), 11, muted, false);
        gridHint.setPadding(dp(3), 0, dp(3), dp(6));
        gridHint.setVisibility(GONE);
        headers[0].content.addView(gridHint, new LinearLayout.LayoutParams(-1, -2));
        weekViewport = new WeekViewport(context);
        weekViewport.addView(grid, new FrameLayout.LayoutParams(-2, dp(34 + 8 * 54)));
        headers[0].content.addView(weekViewport, new LinearLayout.LayoutParams(-1, -2));
        list = column();
        headers[1].content.addView(list, new LinearLayout.LayoutParams(-1, -2));
        agendaScroll.setOnScrollChangeListener((v, x, y, oldX, oldY) -> {
            if (agendaWindow != null) agendaWindow.onPageScroll();
        });
        for (PageHeader header : headers) header.addNotice();
        agendaScroll.setVisibility(INVISIBLE);
        agendaScroll.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);

        bottom = row();
        bottom.setGravity(Gravity.CENTER);
        bottom.setBackground(bottomBarBackground());
        bottom.setElevation(dp(8));
        String[] labels = {s(R.string.timetable_layout_week), s(R.string.timetable_layout_list), s(R.string.view_tab_mine)};
        String[] icons = {"grid", "list", "profile"};
        String[] tabTags = {"nav:week", "nav:list", "nav:mine"};
        for (int i = 0; i < labels.length; i++) {
            final int tab = i;
            LinearLayout item = column();
            item.setGravity(Gravity.CENTER);
            item.setTag(tabTags[i]);
            tabIcons[i] = new IconView(context, icons[i], i == 0 ? coral : muted);
            item.addView(tabIcons[i], new LinearLayout.LayoutParams(dp(24), dp(24)));
            tabLabels[i] = text(labels[i], 10, i == 0 ? coral : muted, i == 0);
            tabLabels[i].setGravity(Gravity.CENTER);
            tabLabels[i].setMaxLines(2);
            tabLabels[i].setEllipsize(TextUtils.TruncateAt.END);
            item.addView(tabLabels[i]);
            item.setContentDescription(labels[i]);
            item.setOnClickListener(v -> selectTab(tab));
            bottom.addView(item, new LinearLayout.LayoutParams(0, -1, 1));
        }
        addView(bottom, new FrameLayout.LayoutParams(-1, bottomHeight, Gravity.BOTTOM));
        setOnApplyWindowInsetsListener((v, insets) -> {
            int left, top, right, bottomInset;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                left = safe.left; top = safe.top; right = safe.right; bottomInset = safe.bottom;
            } else {
                left = insets.getSystemWindowInsetLeft(); top = insets.getSystemWindowInsetTop();
                right = insets.getSystemWindowInsetRight(); bottomInset = insets.getSystemWindowInsetBottom();
            }
            setPadding(left, top, right, bottomInset);
            return insets;
        });
        updateSegments();
    }

    private ScrollView newPageScroll(Context context) {
        ScrollView page = new ScrollView(context);
        page.setFillViewport(true);
        page.setClipToPadding(false);
        page.setVerticalScrollBarEnabled(false);
        page.setBackgroundColor(background);
        pageHost.addView(page, new FrameLayout.LayoutParams(-1, -1));
        return page;
    }

    /** Each content page owns its header and scroll view; navigation never rebuilds them. */
    private final class PageHeader {
        final LinearLayout content, hero;
        final FrameLayout heroFrame;
        final View importButton;
        final TextView status, heroTitle, heroTime, heroRoom, heroPeriod, countdown;
        final TextView modeTitle, weekTitle, previous, next, current, weekSegment, listSegment, modeLabel;
        final WeekTitleSlider weekSlider;
        TextView notice;
        final boolean agenda;

        PageHeader(Context context, boolean agenda) {
            this.agenda = agenda;
            float fontScale = Math.max(1f, getResources().getConfiguration().fontScale);
            content = column();
            content.setPadding(dp(14), 0, dp(14), dp(10));
            LinearLayout heading = row(), buttons = row();
            heading.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout header = new LinearLayout(context) {
                @Override protected void onMeasure(int widthSpec, int heightSpec) {
                    buttons.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED);
                    float titleWidth = modeTitle.getPaint().measureText(modeTitle.getText().toString());
                    boolean stacked = MeasureSpec.getSize(widthSpec) < dp(41) + titleWidth + buttons.getMeasuredWidth();
                    setOrientation(stacked ? VERTICAL : HORIZONTAL);
                    LinearLayout.LayoutParams title = (LinearLayout.LayoutParams) heading.getLayoutParams();
                    title.width = stacked ? LayoutParams.MATCH_PARENT : 0;
                    title.weight = stacked ? 0 : 1;
                    super.onMeasure(widthSpec, heightSpec);
                }
            };
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.setMinimumHeight(dp(52));
            IconView cap = new IconView(context, "cap", ink);
            heading.addView(cap, new LinearLayout.LayoutParams(dp(31), dp(32)));
            modeTitle = text("", 23, ink, true);
            modeTitle.setMaxLines(3);
            modeTitle.setEllipsize(TextUtils.TruncateAt.END);
            modeTitle.setMinHeight(dp(48));
            if (actions != null) {
                modeTitle.setFocusable(true);
                modeTitle.setBackground(new RippleDrawable(ColorStateList.valueOf(withAlpha(coral, dark ? 48 : 32)),
                        null, round(Color.WHITE, 8)));
                modeTitle.setOnClickListener(v -> actions.onCycleDisplayMode());
            }
            updateModeTitle();
            LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, -2, 1);
            titleParams.leftMargin = dp(8);
            heading.addView(modeTitle, titleParams);
            header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
            importButton = iconButton("import", s(R.string.view_import_timetable), () -> {
                if (displayMode.showsCourses() && actions != null) actions.onImport();
            });
            buttons.addView(importButton, new LinearLayout.LayoutParams(dp(44), dp(44)));
            buttons.addView(iconButton(dark ? "sun" : "moon", dark ? s(R.string.view_switch_light) : s(R.string.view_switch_dark),
                    () -> { if (actions != null) actions.onToggleTheme(); }), new LinearLayout.LayoutParams(dp(44), dp(44)));
            buttons.addView(iconButton("settings", s(R.string.view_timetable_settings), () -> { if (actions != null) actions.onSettings(); }), new LinearLayout.LayoutParams(dp(44), dp(44)));
            LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(-2, -2);
            actionsParams.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
            header.addView(buttons, actionsParams);
            content.addView(header, new LinearLayout.LayoutParams(-1, -2));
            modeLabel = text(s(R.string.timetable_content_mode, s(R.string.timetable_mode_combined)), 11, muted, false);
            modeLabel.setTag("timetable:mode_label");
            modeLabel.setPadding(dp(2), 0, dp(2), dp(6));
            modeLabel.setMaxLines(2);
            modeLabel.setEllipsize(TextUtils.TruncateAt.END);
            content.addView(modeLabel, new LinearLayout.LayoutParams(-1, -2));

            heroFrame = new FrameLayout(context);
            GradientDrawable gradient = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{TimetableView.this.theme.heroStart, TimetableView.this.theme.heroEnd});
            gradient.setCornerRadius(dp(24));
            if (dark) gradient.setStroke(dp(1), Color.argb(24, 255, 255, 255));
            heroFrame.setBackground(gradient);
            hero = column();
            hero.setPadding(dp(18), dp(12), dp(92), dp(10));
            heroFrame.addView(hero, new FrameLayout.LayoutParams(-1, -1));
            status = text(s(R.string.view_status_schedule), 10, dark ? coral : color("#55451A"), true);
            status.setPadding(dp(9), dp(3), dp(9), dp(3));
            status.setBackground(round(dark ? TimetableView.this.theme.tint : color("#FFE6A0"), 12));
            LinearLayout statusRow = row();
            statusRow.setGravity(Gravity.CENTER_VERTICAL);
            statusRow.addView(status, new LinearLayout.LayoutParams(-2, -2));
            countdown = text("", 10, dark ? ink : Color.WHITE, true);
            countdown.setSingleLine(true);
            countdown.setPadding(dp(9), dp(3), dp(9), dp(3));
            countdown.setBackground(round(Color.argb(dark ? 32 : 46, 255, 255, 255), 12));
            countdown.setVisibility(GONE);
            LinearLayout.LayoutParams cdp = new LinearLayout.LayoutParams(-2, -2);
            cdp.leftMargin = dp(6);
            statusRow.addView(countdown, cdp);
            hero.addView(statusRow, new LinearLayout.LayoutParams(-2, -2));
            heroTitle = text(s(R.string.view_hero_new_day), 19, dark ? ink : Color.WHITE, true);
            heroTitle.setMaxLines(1);
            heroTitle.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams ht = new LinearLayout.LayoutParams(-1, -2);
            ht.topMargin = dp(7);
            hero.addView(heroTitle, ht);
            heroTime = text(s(R.string.view_hero_add_courses), 11, TimetableView.this.theme.heroText, false);
            heroRoom = text("", 10, TimetableView.this.theme.heroText, false);
            heroPeriod = text("", 10, TimetableView.this.theme.heroText, false);
            heroTime.setSingleLine(true);
            heroTime.setEllipsize(TextUtils.TruncateAt.END);
            heroRoom.setSingleLine(true);
            heroRoom.setEllipsize(TextUtils.TruncateAt.END);
            heroPeriod.setSingleLine(true);
            heroTime.setCompoundDrawablesWithIntrinsicBounds(new SmallIcon("clock", TimetableView.this.theme.heroText), null, null, null);
            heroTime.setCompoundDrawablePadding(dp(4));
            heroRoom.setCompoundDrawablesWithIntrinsicBounds(new SmallIcon("location", TimetableView.this.theme.heroText), null, null, null);
            heroRoom.setCompoundDrawablePadding(dp(4));
            hero.addView(heroTime);
            LinearLayout metadata = row();
            metadata.addView(heroRoom, new LinearLayout.LayoutParams(0, -2, 1));
            metadata.addView(heroPeriod, new LinearLayout.LayoutParams(-2, -2));
            hero.addView(metadata);
            IconView book = new IconView(context, "book", TimetableView.this.theme.heroIcon);
            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(dp(80), dp(80), Gravity.END | Gravity.CENTER_VERTICAL);
            bp.rightMargin = dp(9);
            heroFrame.addView(book, bp);
            LinearLayout.LayoutParams heroParams = new LinearLayout.LayoutParams(-1,
                    dp(112 * Math.max(1f, getResources().getConfiguration().fontScale)));
            heroParams.topMargin = dp(4);
            heroParams.bottomMargin = dp(4);
            content.addView(heroFrame, heroParams);

            LinearLayout navigation = row();
            navigation.setGravity(Gravity.CENTER_VERTICAL);
            int navigationHeight = dp(Math.max(40, 8 + 30 * fontScale));
            previous = nav("‹", s(R.string.view_previous_week), () -> { if (actions != null) actions.onPreviousWeek(); });
            next = nav("›", s(R.string.view_next_week), () -> { if (actions != null) actions.onNextWeek(); });
            weekTitle = weekLabel();
            weekTitle.setTag("week:navigation:title");
            weekTitle.setOnClickListener(v -> { if (actions != null) actions.onPickWeek(); });
            weekSlider = new WeekTitleSlider(weekTitle, weekLabel(), new WeekTitleSlider.Weeks() {
                @Override public CharSequence preview(int direction) {
                    if (actions == null || !(direction < 0 ? previous : next).isEnabled()) return null;
                    String label = actions.previewWeek(direction);
                    return label == null ? null : s(R.string.week_title_picker, label);
                }

                @Override public void step(int direction) {
                    if (direction < 0) actions.onPreviousWeek();
                    else actions.onNextWeek();
                }
            });
            navigation.addView(previous, new LinearLayout.LayoutParams(dp(38), navigationHeight));
            navigation.addView(weekSlider, new LinearLayout.LayoutParams(0, navigationHeight, 1));
            navigation.addView(next, new LinearLayout.LayoutParams(dp(38), navigationHeight));
            current = text(s(R.string.view_this_week_short), 11, coral, true);
            current.setGravity(Gravity.CENTER);
            current.setOnClickListener(v -> {
                if (actions != null) actions.onCurrentWeek();
                weekViewport.centerToday();
            });
            current.setContentDescription(s(R.string.view_back_to_this_week));
            current.setMaxLines(2);
            current.setEllipsize(TextUtils.TruncateAt.END);
            navigation.addView(current, new LinearLayout.LayoutParams(dp(43), navigationHeight));
            content.addView(navigation, new LinearLayout.LayoutParams(-1, navigationHeight));

            LinearLayout segments = row();
            segments.setPadding(dp(3), dp(3), dp(3), dp(3));
            segments.setBackground(round(uiColors.inset, 13));
            weekSegment = text(s(R.string.timetable_layout_week), 12, uiColors.onAccent, true);
            listSegment = text(s(R.string.timetable_layout_list), 12, muted, true);
            weekSegment.setGravity(Gravity.CENTER);
            listSegment.setGravity(Gravity.CENTER);
            weekSegment.setSingleLine(true);
            listSegment.setSingleLine(true);
            weekSegment.setEllipsize(TextUtils.TruncateAt.END);
            listSegment.setEllipsize(TextUtils.TruncateAt.END);
            segments.addView(weekSegment, new LinearLayout.LayoutParams(0, -1, 1));
            segments.addView(listSegment, new LinearLayout.LayoutParams(0, -1, 1));
            weekSegment.setOnClickListener(v -> selectTab(TabNavigationState.WEEK));
            listSegment.setOnClickListener(v -> selectTab(TabNavigationState.LIST));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, dp(14 + 22 * fontScale));
            sp.bottomMargin = dp(9);
            content.addView(segments, sp);

        }

        private TextView weekLabel() {
            TextView label = text(s(R.string.view_this_week), 13, ink, true);
            label.setGravity(Gravity.CENTER);
            label.setMaxLines(2);
            label.setEllipsize(TextUtils.TruncateAt.END);
            return label;
        }

        void updateModeTitle() {
            String label = s(modeTitleResource(displayMode));
            if (!label.contentEquals(modeTitle.getText())) modeTitle.setText(label);
            if (actions != null) {
                String description = s(R.string.view_title_cycle_desc, label, s(modeTitleResource(displayMode.next())));
                if (!TextUtils.equals(description, modeTitle.getContentDescription())) modeTitle.setContentDescription(description);
            }
        }

        void addNotice() {
            notice = text(HINT, 11, muted, false);
            notice.setTag("timetable:notice");
            notice.setPadding(dp(3), dp(3), dp(3), dp(3));
            notice.setClickable(false);
            notice.setFocusable(false);
            LinearLayout.LayoutParams announcementParams = new LinearLayout.LayoutParams(-1, -2);
            announcementParams.topMargin = dp(9);
            content.addView(notice, announcementParams);

        }

        void updateSegment() {
            weekSegment.setBackground(agenda ? null : round(coral, 10));
            listSegment.setBackground(agenda ? round(coral, 10) : null);
            weekSegment.setTextColor(agenda ? muted : uiColors.onAccent);
            listSegment.setTextColor(agenda ? uiColors.onAccent : muted);
            weekSegment.setPadding(dp(6), 0, dp(6), 0);
            listSegment.setPadding(dp(6), 0, dp(6), 0);
            weekSegment.setSelected(!agenda);
            listSegment.setSelected(agenda);
        }
    }

    public void bind(List<Entry> newEntries, List<String> newTimes, String weekLabel,
                     boolean preview, boolean canPrevious, boolean canNext, Entry featured,
                     String featureStatus, String emptyMessage, boolean storageLocked) {
        bind(newEntries, newTimes, weekLabel, preview, canPrevious, canNext, featured,
                featureStatus, emptyMessage, storageLocked, false);
    }

    public void bind(List<Entry> newEntries, List<String> newTimes, String weekLabel,
                     boolean preview, boolean canPrevious, boolean canNext, Entry featured,
                     String featureStatus, String emptyMessage, boolean storageLocked, boolean outsideSemester) {
        this.outsideSemester = outsideSemester;
        entries.clear();
        if (newEntries != null) for (Entry entry : newEntries) if (entry != null) entries.add(entry);
        times.clear();
        if (newTimes != null) times.addAll(newTimes);
        this.preview = preview;
        this.featured = featured;
        this.featureStatus = featureStatus;
        this.suppliedEmptyMessage = emptyMessage;
        this.storageLocked = storageLocked;
        this.emptyMessage = nonempty(emptyMessage, s(R.string.view_empty_default));
        String label = nonempty(weekLabel, s(R.string.view_teaching_week));
        // No date may be invented from a teaching-week number. The host marks the actual week.
        actualWeek = !preview && label.contains(s(R.string.view_this_week));
        for (PageHeader header : headers) {
            header.weekTitle.setText(s(R.string.week_title_picker, label));
            header.weekTitle.setContentDescription(s(R.string.view_pick_week_desc, label));
            header.previous.setEnabled(canPrevious);
            header.previous.setAlpha(canPrevious ? 1f : .3f);
            header.next.setEnabled(canNext);
            header.next.setAlpha(canNext ? 1f : .3f);
        }
        updateModePresentation();
        refreshContent();
    }

    /** Filters presentation without changing the selected layout, backing data or reminders. */
    public void setDisplayMode(DisplayMode mode) {
        DisplayMode nextMode = mode == null ? DisplayMode.COMBINED : mode;
        if (displayMode == nextMode) return;
        displayMode = nextMode;
        updateModePresentation();
        refreshContent();
    }

    private void updateModePresentation() {
        for (PageHeader header : headers) updateModePresentation(header);
        restartCountdown();
    }

    private static int modeTitleResource(DisplayMode mode) {
        switch (mode) {
            case TIMETABLE: return R.string.view_title_timetable;
            case AGENDA: return R.string.view_title_agenda;
            default: return R.string.view_title_combined;
        }
    }

    private void updateModePresentation(PageHeader header) {
        header.updateModeTitle();
        int modeName = displayMode == DisplayMode.TIMETABLE ? R.string.timetable_mode_courses
                : displayMode == DisplayMode.AGENDA ? R.string.timetable_mode_agenda : R.string.timetable_mode_combined;
        header.modeLabel.setText(s(R.string.timetable_content_mode, s(modeName)));
        header.notice.setTextColor(displayMode.showsCourses() && storageLocked ? uiColors.error : muted);
        header.heroFrame.setVisibility(displayMode.showsCourses() ? VISIBLE : GONE);
        boolean hasCourse = displayMode.showsCourses() && featured != null && !storageLocked;
        header.heroFrame.setOnClickListener(hasCourse ? v -> openCourse(featured) : null);
        header.heroFrame.setOnLongClickListener(hasCourse ? v -> { editCourse(v, featured); return true; } : null);
        header.heroFrame.setClickable(hasCourse);
        header.heroFrame.setLongClickable(hasCourse);
        header.heroFrame.setFocusable(hasCourse);
        header.heroFrame.setContentDescription(hasCourse ? s(R.string.view_hero_desc) : null);
        header.heroFrame.setImportantForAccessibility(hasCourse ? IMPORTANT_FOR_ACCESSIBILITY_YES : IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.importButton.setVisibility(displayMode.showsCourses() ? VISIBLE : GONE);
        if (!displayMode.showsCourses()) {
            header.notice.setText(s(R.string.display_mode_agenda_hint));
            return;
        }
        header.status.setText(nonempty(featureStatus, preview ? s(R.string.view_status_preview) : featured == null ? s(R.string.view_status_plan) : s(R.string.view_status_schedule)));
        if (featured == null) {
            header.heroTitle.setText(storageLocked ? s(R.string.view_hero_unavailable) : preview ? s(R.string.view_status_preview) : s(R.string.view_hero_free_time));
            header.heroTime.setText(visibleEmptyMessage());
            header.heroRoom.setText(storageLocked ? s(R.string.view_hero_check_storage)
                    : outsideSemester ? s(displayMode.showsEvents() ? R.string.view_hero_outside_term
                    : R.string.display_mode_course_outside_hint) : s(R.string.view_hero_long_press_add));
            header.heroPeriod.setText("");
        } else {
            header.heroTitle.setText(nonempty(featured.name, s(R.string.view_untitled_course)));
            header.heroTime.setText(nonempty(featured.time, timeRange(featured)));
            header.heroRoom.setText(nonempty(featured.room, s(R.string.view_location_tbd)));
            header.heroPeriod.setText(nonempty(featured.period, featured.end > featured.start
                    ? s(R.string.view_period_range, featured.start, featured.end)
                    : s(R.string.view_period_single, featured.start)));
        }
        header.notice.setText(storageLocked ? s(R.string.view_notice_storage)
                : outsideSemester ? s(displayMode.showsEvents() ? R.string.view_notice_outside_term
                : R.string.display_mode_course_outside_hint)
                : preview ? s(R.string.view_notice_preview)
                : nonempty(suppliedEmptyMessage, entries.isEmpty() ? this.emptyMessage : HINT));
    }

    private String visibleEmptyMessage() {
        if (!displayMode.showsCourses()) return s(R.string.display_mode_agenda_empty);
        if (!displayMode.showsEvents() && outsideSemester && !storageLocked)
            return s(R.string.display_mode_course_outside_empty);
        return emptyMessage;
    }

    /** Refresh the time overlay; rebuild cards only when a class has just ended. */
    public void tick() {
        String key = finishedKey();
        if (!key.equals(renderedFinishedKey)) {
            renderedFinishedKey = key;
            refreshContent();
        } else if (scroll.getVisibility() == VISIBLE) {
            grid.invalidate();
        }
    }
    private String renderedFinishedKey = "";

    /**
     * Shows a live countdown in the hero card. {@code untilEnd} = the featured class is in progress
     * (counts down to its end); otherwise counts down to the next class start. Pass a non-positive
     * target to hide it.
     */
    public void setCountdown(long targetMillis, boolean untilEnd) {
        long target = targetMillis > 0 && targetMillis != Long.MAX_VALUE ? targetMillis : -1;
        // Re-binding the same target (e.g. boundary minute) must not re-trigger the finish callback.
        if (target != countdownTarget || untilEnd != countdownUntilEnd) countdownFired = false;
        countdownTarget = target;
        countdownUntilEnd = untilEnd;
        restartCountdown();
    }

    private boolean canRunCountdown() {
        return displayMode != null && displayMode.showsCourses() && countdownTarget > 0
                && !preview && !storageLocked && isAttachedToWindow()
                && getWindowVisibility() == VISIBLE && isShown();
    }

    private void stopCountdownWork() {
        if (countdownTick != null) removeCallbacks(countdownTick);
        if (countdownCompletion != null) {
            removeCallbacks(countdownCompletion);
            countdownCompletion = null;
        }
    }

    /** Visibility callbacks may precede initialization; otherwise restart at most one chain. */
    private void restartCountdown() {
        stopCountdownWork();
        if (headers == null) return;
        updateCountdown();
        if (canRunCountdown() && !countdownFired && countdownCompletion == null) post(countdownTick);
    }

    private void completeCountdownWhenVisible() {
        if (!canRunCountdown() || countdownFired || countdownCompletion != null) return;
        removeCallbacks(countdownTick);
        if (actions == null) {
            countdownFired = true;
            return;
        }
        final long target = countdownTarget;
        final boolean untilEnd = countdownUntilEnd;
        countdownCompletion = new Runnable() {
            @Override public void run() {
                if (countdownCompletion != this) return;
                countdownCompletion = null;
                if (target != countdownTarget || untilEnd != countdownUntilEnd
                        || countdownFired || !canRunCountdown()) return;
                // Only consume completion when delivered. Hiding a window cancels queued work
                // but leaves an undelivered expiry available when the window returns.
                countdownFired = true;
                actions.onCountdownFinished();
            }
        };
        post(countdownCompletion);
    }

    private void updateCountdown() {
        for (PageHeader header : headers) updateCountdown(header.countdown);
    }

    private void updateCountdown(TextView countdown) {
        if (!displayMode.showsCourses() || countdownTarget <= 0 || preview || storageLocked) {
            countdown.setVisibility(GONE);
            return;
        }
        long remaining = countdownTarget - System.currentTimeMillis();
        if (remaining <= 0) {
            countdown.setText(countdownUntilEnd ? s(R.string.view_countdown_ended) : s(R.string.view_countdown_started));
            countdown.setVisibility(VISIBLE);
            completeCountdownWhenVisible();
            return;
        }
        long seconds = (remaining + 999) / 1000;
        long days = seconds / 86400, hours = seconds % 86400 / 3600, minutes = seconds % 3600 / 60, secs = seconds % 60;
        String value;
        if (days > 0) value = s(R.string.view_countdown_days_hours, days, hours);
        else if (hours > 0) value = s(R.string.view_countdown_hours_minutes, hours, minutes);
        else value = String.format(Locale.getDefault(), "%02d:%02d", minutes, secs);
        String spokenValue = spoken(days, hours, minutes + (secs > 0 ? 1 : 0));
        int format = countdownUntilEnd ? R.string.countdown_until_end : R.string.countdown_until_start;
        countdown.setText(getContext().getString(format, value));
        // Minute granularity for screen readers: avoids an accessibility event every second.
        String description = getContext().getString(format, spokenValue);
        if (!description.contentEquals(countdown.getContentDescription() == null ? "" : countdown.getContentDescription())) {
            countdown.setContentDescription(description);
        }
        countdown.setVisibility(VISIBLE);
    }

    private String spoken(long days, long hours, long minutes) {
        if (days > 0) return s(R.string.view_spoken_pair, unit(R.plurals.view_unit_days, days), unit(R.plurals.view_unit_hours, hours));
        if (hours > 0) return s(R.string.view_spoken_pair, unit(R.plurals.view_unit_hours, hours), unit(R.plurals.view_unit_minutes, minutes));
        return unit(R.plurals.view_unit_minutes, Math.max(1, minutes));
    }

    private String unit(int plural, long value) {
        int quantity = (int) Math.min(Integer.MAX_VALUE, value);
        return getResources().getQuantityString(plural, quantity, value);
    }

    @Override protected void onDetachedFromWindow() {
        cancelTabTransition();
        stopCountdownWork();
        super.onDetachedFromWindow();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        requestApplyInsets();
        restartCountdown();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        restartCountdown();
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        restartCountdown();
    }

    private View minePage;
    private MyEventsPage.Controller mineController;

    private View page(int tab) {
        return tab == TabNavigationState.WEEK ? scroll : tab == TabNavigationState.LIST ? agendaScroll : minePage;
    }

    private void selectTab(int tab) {
        cancelTabTransition();
        int previous = selectedTab;
        navigation.select(tab);
        applySelection(previous, true);
    }

    private void applySelection(int previous, boolean notifyMine) {
        selectedTab = navigation.page();
        if (selectedTab != TabNavigationState.MINE) listMode = selectedTab == TabNavigationState.LIST;
        if (!contentRefreshPending) preparePage(selectedTab);
        resetPageViews();
        updateSegments();
        if (previous != selectedTab && actions != null) {
            actions.onTabChanged(previous, selectedTab);
            if (notifyMine && selectedTab == TabNavigationState.MINE) actions.onMine();
        }
        flushContentRefresh();
    }

    /** Hosts a persistent, independently scrolling third page above the fixed bottom bar. */
    public void setMinePage(MyEventsPage.Controller page) {
        setMinePage(page == null ? null : page.view);
        mineController = page;
    }

    public void setMinePage(View page) {
        cancelTabTransition();
        mineController = null;
        if (minePage != null) pageHost.removeView(minePage);
        minePage = page;
        if (page != null) {
            page.setBackgroundColor(background);
            pageHost.addView(page, new FrameLayout.LayoutParams(-1, -1));
        }
        resetPageViews();
    }

    public boolean isMine() { return selectedTab == TabNavigationState.MINE; }

    View navigationBar() { return bottom; }

    /** Left moves forward, right moves backward, including both ends of the three-page cycle. */
    public boolean canSwipeTab(int direction) {
        return (direction == -1 || direction == 1) && page(TabNavigationState.adjacent(selectedTab, direction)) != null;
    }

    enum SwipeTarget { NONE, TAB, WEEK_TITLE }

    public boolean isTabSwipeStartAllowed(float rawX, float rawY) {
        return swipeTargetAt(rawX, rawY) == SwipeTarget.TAB;
    }

    /** Choose once on DOWN. Moving outside the title must never turn a week drag into a tab drag. */
    SwipeTarget swipeTargetAt(float rawX, float rawY) {
        // getGlobalVisibleRect uses root coordinates, independent of the grid's own scroll offset.
        int[] origin = new int[2];
        getRootView().getLocationOnScreen(origin);
        rawX -= origin[0];
        rawY -= origin[1];
        Rect bounds = new Rect();
        if (selectedTab == TabNavigationState.WEEK && weekViewport.isScrollableGrid()
                && weekViewport.getGlobalVisibleRect(bounds) && bounds.contains((int) rawX, (int) rawY))
            return SwipeTarget.NONE;
        if (!pageHost.getGlobalVisibleRect(bounds)) return SwipeTarget.NONE;
        // Leave the system back gesture at the two screen edges to Android.
        int edge = dp(24);
        if (Build.VERSION.SDK_INT >= 29 && getRootWindowInsets() != null) {
            android.graphics.Insets gestures = getRootWindowInsets().getSystemGestureInsets();
            edge = Math.max(edge, Math.max(gestures.left, gestures.right));
        }
        if (rawX < bounds.left + edge || rawX >= bounds.right - edge
                || rawY < bounds.top || rawY >= bounds.bottom) return SwipeTarget.NONE;
        if (!isMine() && headers[selectedTab].weekSlider.getGlobalVisibleRect(bounds)
                && bounds.contains((int) rawX, (int) rawY)) return SwipeTarget.WEEK_TITLE;
        return SwipeTarget.TAB;
    }

    void dragWeekTitle(float distanceX) {
        if (!isMine()) headers[selectedTab].weekSlider.drag(distanceX);
    }

    void endWeekTitleDrag(float velocityX, float minVelocity, float minDistance) {
        if (!isMine()) headers[selectedTab].weekSlider.release(velocityX, minVelocity, minDistance,
                pageAnimationsEnabled());
    }

    public void beginTabDrag() {
        cancelTabTransition();
        navigation.beginDrag();
    }

    public void dragTab(float distanceX) {
        if (navigation.phase() != TabNavigationState.Phase.DRAGGING || pageHost.getWidth() <= 0) return;
        navigation.drag(distanceX, pageHost.getWidth());
        renderDrag(navigation.offset());
    }

    private void renderDrag(float offset) {
        int origin = navigation.page(), target = navigation.target();
        preparePage(target); // A gesture may reverse or be cancelled before the tab is committed.
        float side = target == TabNavigationState.adjacent(origin, 1) ? pageHost.getWidth() : -pageHost.getWidth();
        for (int i = 0; i < 3; i++) {
            View view = page(i);
            if (view == null) continue;
            boolean showing = i == origin || i == target;
            view.setVisibility(showing ? VISIBLE : INVISIBLE);
            view.setTranslationX(i == origin ? offset : i == target ? side + offset : 0f);
            view.setImportantForAccessibility(i == origin ? IMPORTANT_FOR_ACCESSIBILITY_AUTO
                    : IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }
    }

    public void endTabDrag(float velocityX, float minFlingVelocity, float minFlingDistance) {
        if (navigation.phase() != TabNavigationState.Phase.DRAGGING) return;
        if (pageHost.getWidth() <= 0) { cancelTabTransition(); return; }
        navigation.release(velocityX, minFlingVelocity, minFlingDistance, pageHost.getWidth());
        float start = navigation.offset();
        float end = navigation.commits()
                ? (navigation.target() == TabNavigationState.adjacent(navigation.page(), 1) ? -pageHost.getWidth() : pageHost.getWidth())
                : 0f;
        if (!pageAnimationsEnabled() || Math.abs(end - start) < 1f) {
            finishTabTransition();
            return;
        }
        long generation = ++transitionGeneration;
        pageAnimator = ValueAnimator.ofFloat(start, end);
        pageAnimator.setInterpolator(new DecelerateInterpolator(1.5f));
        float fraction = Math.abs(end - start) / pageHost.getWidth();
        pageAnimator.setDuration((long) (140 + 140 * fraction));
        pageAnimator.addUpdateListener(animation -> {
            if (generation == transitionGeneration) renderDrag((Float) animation.getAnimatedValue());
        });
        pageAnimator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (generation == transitionGeneration) finishTabTransition();
            }
        });
        pageAnimator.start();
    }

    private boolean pageAnimationsEnabled() {
        if (Build.VERSION.SDK_INT >= 26) return ValueAnimator.areAnimatorsEnabled();
        return Settings.Global.getFloat(getContext().getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f;
    }

    private void finishTabTransition() {
        pageAnimator = null;
        int previous = navigation.page();
        navigation.finish();
        applySelection(previous, true);
    }

    /** A new touch starts from the last released decision, so quick successive swipes accumulate. */
    public void finishReleasedTabTransition() {
        if (navigation.phase() != TabNavigationState.Phase.SETTLING) return;
        stopPageAnimator();
        finishTabTransition();
    }

    private void stopPageAnimator() {
        transitionGeneration++;
        if (pageAnimator != null) {
            pageAnimator.removeAllListeners();
            pageAnimator.removeAllUpdateListeners();
            pageAnimator.cancel();
            pageAnimator = null;
        }
    }

    public void cancelTabTransition() {
        if (headers != null) for (PageHeader header : headers) header.weekSlider.reset();
        stopPageAnimator();
        navigation.cancel();
        resetPageViews();
        flushContentRefresh();
    }

    private void resetPageViews() {
        for (int i = 0; i < 3; i++) {
            View view = page(i);
            if (view == null) continue;
            view.setTranslationX(0f);
            view.setAlpha(1f);
            view.setVisibility(i == navigation.page() ? VISIBLE : INVISIBLE);
            view.setImportantForAccessibility(i == navigation.page() ? IMPORTANT_FOR_ACCESSIBILITY_AUTO
                    : IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (oldw != 0 && (w != oldw || h != oldh)) cancelTabTransition();
    }

    public void swipeTab(int direction) {
        if (!canSwipeTab(direction)) return;
        beginTabDrag();
        dragTab(-direction * Math.max(1, pageHost.getWidth()) * .3f);
        endTabDrag(0f, 1f, 0f);
    }

    private void setListMode(boolean value) { selectTab(value ? TabNavigationState.LIST : TabNavigationState.WEEK); }

    private void updateSegments() {
        for (PageHeader header : headers) header.updateSegment();
        for (int i = 0; i < tabLabels.length; i++) if (tabLabels[i] != null) {
            tabLabels[i].setTextColor(i == selectedTab ? coral : muted);
            tabIcons[i].tint = i == selectedTab ? coral : muted;
            tabIcons[i].invalidate();
            ((View) tabLabels[i].getParent()).setSelected(i == selectedTab);
        }
    }

    /** Bind all inputs together. Rebuild visible content once; defer other layouts until needed. */
    public void updateContent(Runnable update) {
        contentUpdateDepth++;
        try {
            update.run();
        } finally {
            contentUpdateDepth--;
            flushContentRefresh();
        }
    }

    private void refreshContent() {
        if (contentUpdateDepth > 0 || navigation.phase() != TabNavigationState.Phase.IDLE) {
            contentRefreshPending = true;
            return;
        }
        contentRefreshPending = false;
        renderedFinishedKey = finishedKey();
        weekDirty = listDirty = true;
        preparePage(selectedTab);
        // Restoring a nonzero scroll needs a measured child even when another tab was on top.
        if (restoringWeekScroll) preparePage(TabNavigationState.WEEK);
        if (restoringListScroll) preparePage(TabNavigationState.LIST);
    }

    private void preparePage(int page) {
        if (page == TabNavigationState.WEEK && weekDirty) {
            weekDirty = false;
            grid.rebuild();
        } else if (page == TabNavigationState.LIST && listDirty) {
            listDirty = false;
            rebuildList();
        }
    }

    private void flushContentRefresh() {
        if (contentRefreshPending) refreshContent();
    }

    private void rebuildList() {
        agendaWindow = null;
        list.removeAllViews();
        if (displayMode.showsEvents()) list.addView(addEventButton(), new LinearLayout.LayoutParams(-1, dp(44)));
        if ((!displayMode.showsCourses() || entries.isEmpty()) && (!displayMode.showsEvents() || events.isEmpty())) {
            TextView empty = text(visibleEmptyMessage(), 14, muted, false);
            empty.setPadding(dp(20), dp(32), dp(20), dp(32));
            empty.setGravity(Gravity.CENTER);
            empty.setBackground(round(surface, 18));
            LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(-1, -2);
            ep.topMargin = dp(10);
            list.addView(empty, ep);
            // The primary add-event button is already above the empty state. Never offer
            // a semester-wide course here while browsing a holiday or another term.
            if (!displayMode.showsCourses() || (outsideSemester && !storageLocked)) return;
            TextView add = text(storageLocked ? s(R.string.view_open_settings) : s(R.string.view_add_course), 13, coral, true);
            add.setGravity(Gravity.CENTER);
            add.setPadding(0, dp(16), 0, dp(16));
            add.setOnClickListener(v -> { if (storageLocked) { if (actions != null) actions.onSettings(); } else addCourse(today(), 1); });
            list.addView(add);
            return;
        }
        // Courses and personal events share one day-by-day agenda, ordered by start time.
        List<Object> items = new ArrayList<>();
        if (displayMode.showsCourses()) items.addAll(entries);
        if (displayMode.showsEvents()) items.addAll(events);
        Collections.sort(items, new Comparator<Object>() {
            @Override public int compare(Object a, Object b) {
                int dayOrder = Integer.compare(rank(dayOf(a)), rank(dayOf(b)));
                if (dayOrder != 0) return dayOrder;
                int timeOrder = Integer.compare(startOf(a), startOf(b));
                return timeOrder != 0 ? timeOrder : Boolean.compare(a instanceof EventEntry, b instanceof EventEntry);
            }
        });
        // Day headings are real rows in both paths. Keep the original hierarchy for short lists.
        List<Object> rows = new ArrayList<>(items.size() + 7);
        int lastDay = -1;
        for (Object item : items) {
            int itemDay = dayOf(item);
            if (itemDay < 0 || itemDay > 6) continue;
            if (itemDay != lastDay) {
                rows.add(itemDay);
                lastDay = itemDay;
            }
            rows.add(item);
        }
        if (items.size() > AgendaWindowLayout.THRESHOLD && !rows.isEmpty()) {
            agendaWindow = new AgendaWindow(rows);
            list.addView(agendaWindow, new LinearLayout.LayoutParams(-1, -2));
            return;
        }
        for (Object item : rows) {
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
            if (!(item instanceof Integer)) cp.bottomMargin = dp(7);
            list.addView(agendaRow(item), cp);
        }
    }

    private View agendaRow(Object item) {
        if (item instanceof Integer) {
            int day = (Integer) item;
            String date = dayDates != null && day < dayDates.length && dayDates[day] != null ? "  " + dayDates[day] : "";
            TextView heading = text(DAYS[day] + date, 13, ink, true);
            heading.setPadding(dp(3), dp(12), 0, dp(8));
            return heading;
        }
        if (item instanceof EventEntry) return eventCard((EventEntry) item);
        Entry entry = (Entry) item;
        CourseRow row = new CourseRow(entry, false);
        row.bind(entry);
        LinearLayout card = row.card;
        card.setBackground(courseBackground(entry, 15));
        card.setOnClickListener(v -> openCourse(entry));
        card.setOnLongClickListener(v -> { editCourse(v, entry); return true; });
        card.setContentDescription(description(entry));
        return card;
    }

    /** The reusable measuring row and the visible cards must wrap exactly the same texts. */
    private final class CourseRow {
        final LinearLayout card = column();
        final TextView name, detail, teacher, badge;

        CourseRow(Entry entry, boolean measureOnly) {
            card.setPadding(dp(15), dp(13), dp(15), dp(13));
            name = text("", 15, courseInk(entry), true);
            card.addView(name);
            detail = text("", 12, courseSecondaryInk(entry), false);
            detail.setPadding(0, dp(5), 0, 0);
            card.addView(detail);
            teacher = measureOnly || !TextUtils.isEmpty(entry.teacherLabel)
                    ? text("", 12, courseSecondaryInk(entry), false) : null;
            if (teacher != null) {
                teacher.setPadding(0, dp(4), 0, 0);
                card.addView(teacher);
            }
            badge = measureOnly || isFinished(entry) ? finishedBadge(entry, false) : null;
            if (badge != null) {
                badge.setGravity(Gravity.START);
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
                bp.topMargin = dp(6);
                card.addView(badge, bp);
            }
        }

        void bind(Entry entry) {
            name.setText(nonempty(entry.name, s(R.string.view_untitled_course)));
            detail.setText(s(R.string.agenda_course_time_location,
                    TextUtils.isEmpty(entry.time) ? timeRange(entry) : entry.time,
                    nonempty(entry.room, s(R.string.view_location_tbd))));
            if (teacher != null) {
                teacher.setVisibility(TextUtils.isEmpty(entry.teacherLabel) ? GONE : VISIBLE);
                teacher.setText(entry.teacherLabel);
            }
            if (badge != null) badge.setVisibility(isFinished(entry) ? VISIBLE : GONE);
        }
    }

    /** The page ScrollView still owns all gestures, the header, the add button and the footer. */
    private final class AgendaWindow extends ViewGroup {
        private final List<Object> rows;
        private final int monday = boundWeekMonday();
        private final int gap = dp(7);
        private AgendaWindowLayout offsets;
        private int first, measuredWidth = -1;

        AgendaWindow(List<Object> rows) {
            super(TimetableView.this.getContext());
            this.rows = rows;
        }

        // Only one event sample (two single-line fields) and one reusable wrapping course row.
        // The probes are never attached. Apply the same font as the Activity before measuring.
        private final class Probe implements AgendaWindowLayout.Height {
            private int eventHeight;
            private CourseRow course;

            @Override public int at(int index) {
                Object item = rows.get(index);
                if (item instanceof EventEntry && eventHeight > 0) return eventHeight;
                View sample;
                if (item instanceof Entry) {
                    if (course == null) {
                        course = new CourseRow((Entry) item, true);
                        AppFonts.install(course.card);
                    }
                    course.bind((Entry) item);
                    sample = course.card;
                } else {
                    sample = agendaRow(item);
                    AppFonts.install(sample);
                }
                sample.measure(MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                int height = sample.getMeasuredHeight() + (item instanceof Integer ? 0 : gap);
                if (item instanceof EventEntry) eventHeight = height;
                return height;
            }
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            if (width != measuredWidth) {
                measuredWidth = width;
                offsets = new AgendaWindowLayout(rows.size(), new Probe());
            }
            setMeasuredDimension(width, resolveSize(offsets.height(), heightSpec));
        }

        private int bodyTop() { return headers[1].content.getTop() + list.getTop() + getTop(); }

        void onPageScroll() {
            if (offsets == null || listDirty || getWidth() <= 0) return;
            int y = agendaScroll.getScrollY() - bodyTop(), viewport = agendaScroll.getHeight();
            if (offsets.needsRows(first, first + getChildCount(), y, viewport)) requestLayout();
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int y = agendaScroll.getScrollY() - bodyTop(), viewport = agendaScroll.getHeight();
            int start = offsets.first(y, viewport), end = offsets.end(y, viewport);
            // Preserve the overlapping children (including accessibility focus and active presses).
            while (getChildCount() > 0 && first < start) {
                removeViewInLayout(getChildAt(0));
                first++;
            }
            while (getChildCount() > 0 && first + getChildCount() > end)
                removeViewInLayout(getChildAt(getChildCount() - 1));
            if (getChildCount() == 0) first = start;
            while (first > start) attachRow(--first, 0);
            while (first + getChildCount() < end) attachRow(first + getChildCount(), -1);
            for (int i = first; i < end; i++) {
                View row = getChildAt(i - first);
                int top = offsets.top(i), bottom = offsets.top(i + 1) - (rows.get(i) instanceof Integer ? 0 : gap);
                row.measure(MeasureSpec.makeMeasureSpec(r - l, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(bottom - top, MeasureSpec.EXACTLY));
                row.layout(0, top, r - l, bottom);
            }
        }

        private void attachRow(int index, int position) {
            addViewInLayout(agendaRow(rows.get(index)), position, new ViewGroup.LayoutParams(-1, -2), true);
        }

        private String key(int index) {
            Object item = rows.get(index);
            if (item instanceof Integer) return "day:" + item;
            if (item instanceof EventEntry) return "event:" + ((EventEntry) item).id;
            return "course:" + ((Entry) item).id;
        }

        Bundle captureAnchor() {
            int y = agendaScroll.getScrollY() - bodyTop();
            if (offsets == null || y < 0 || y >= offsets.height()) return null;
            int row = offsets.rowAt(y);
            Bundle anchor = new Bundle();
            anchor.putInt("monday", monday);
            anchor.putString("key", key(row));
            anchor.putInt("offset", y - offsets.top(row));
            return anchor;
        }

        int restoreAnchor(Bundle saved, int fallback) {
            if (offsets != null && saved.getInt("monday") == monday) {
                String wanted = saved.getString("key");
                for (int i = 0; i < rows.size(); i++) if (key(i).equals(wanted)) {
                    int offset = Math.min(offsets.top(i + 1) - offsets.top(i) - 1, saved.getInt("offset"));
                    return bodyTop() + offsets.top(i) + Math.max(0, offset);
                }
            }
            return fallback;
        }
    }

    private View addEventButton() {
        TextView add = text(s(R.string.view_add_event_button), 14, coral, true);
        add.setGravity(Gravity.CENTER);
        add.setBackground(round(theme.tint, 14));
        add.setContentDescription(s(R.string.view_add_event));
        add.setOnClickListener(v -> {
            // Course and event storage are independent; the host checks the event store.
            if (displayMode.showsEvents() && actions != null) actions.onAddEvent();
        });
        return add;
    }

    private View eventCard(EventEntry event) {
        boolean past = System.currentTimeMillis() >= event.endMillis;
        int textColor = past ? (dark ? DarkUiPalette.HINT : color("#8A93AA")) : ink;
        LinearLayout card = row();
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(12), dp(12), dp(15), dp(12));
        GradientDrawable bg = round(past ? (dark ? DarkUiPalette.RECESSED : color("#ECEEF3")) : surface, 15);
        bg.setStroke(dp(1), past ? (dark ? DarkUiPalette.SUBTLE_LINE : line) : TimetableView.withAlpha(coral, dark ? 96 : 120));
        card.setBackground(bg);
        TextView badge = text(s(R.string.view_event_badge), 10, past ? textColor : coral, true);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(dp(7), dp(3), dp(7), dp(3));
        badge.setBackground(round(past ? line : theme.tint, 8));
        card.addView(badge, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout texts = column();
        texts.setPadding(dp(10), 0, 0, 0);
        TextView title = text(nonempty(event.title, s(R.string.view_untitled_event)), 15, textColor, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(title);
        String where = event.location == null || event.location.trim().isEmpty() ? "" : "  ·  " + event.location;
        TextView detail = text(nonempty(event.time, "") + where + (past ? "  ·  " + (event.hasEnd ? s(R.string.view_event_ended) : s(R.string.view_event_due)) : ""), 12, past ? textColor : muted, false);
        detail.setPadding(0, dp(5), 0, 0);
        detail.setSingleLine(true);
        detail.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(detail);
        card.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        card.setContentDescription(s(R.string.view_event_desc, nonempty(event.title, s(R.string.view_untitled_event)),
                DAYS[Math.max(0, Math.min(6, event.day))], nonempty(event.time, ""),
                (where.isEmpty() ? "" : s(R.string.view_desc_suffix, event.location))
                        + (past ? s(R.string.view_desc_suffix, event.hasEnd ? s(R.string.view_event_ended) : s(R.string.view_event_due)) : "")));
        bindEventActions(card, event);
        return card;
    }

    private void bindEventActions(View card, EventEntry event) {
        card.setOnClickListener(v -> { if (displayMode.showsEvents() && actions != null) actions.onEvent(event.id); });
        bindEventLongPress(card, R.string.sheet_delete_event, v -> {
            if (!displayMode.showsEvents() || actions == null) return false;
            actions.onRequestEventDelete(event.id);
            return true;
        });
    }

    static void bindEventLongPress(View card, int label, View.OnLongClickListener listener) {
        card.setOnLongClickListener(listener);
        ViewCompat.replaceAccessibilityAction(card, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
                card.getContext().getString(label), (view, args) -> view.performLongClick());
    }

    private int rank(int day) { return day >= 0 && day < 7 ? dayRank[day] : day; }

    private int dayOf(Object item) { return item instanceof EventEntry ? ((EventEntry) item).day : ((Entry) item).day; }

    private int startOf(Object item) {
        if (item instanceof EventEntry) return ((EventEntry) item).startMinutes;
        Entry e = (Entry) item;
        if (e.start < 1 || e.start > times.size()) return 24 * 60;
        Matcher m = CLOCK.matcher(times.get(e.start - 1) == null ? "" : times.get(e.start - 1));
        if (!m.find()) return 24 * 60;
        int h = Integer.parseInt(m.group(1)), min = Integer.parseInt(m.group(2));
        return h > 23 || min > 59 ? 24 * 60 : h * 60 + min;
    }

    private static int withAlpha(int c, int alpha) { return Color.argb(alpha, Color.red(c), Color.green(c), Color.blue(c)); }

    int boundWeekMonday() { return dayDateMillis == null ? 0 : ScheduleDay.at(dayDateMillis[0]); }

    int firstVisibleWeekDay() { return weekViewport.firstDay(); }

    void restoreFirstVisibleWeekDay(int day) {
        if (day < 0 || day >= 7) return;
        weekViewport.pendingFirstDay = day;
        weekViewport.requestLayout();
    }

    int expandedEventDays() {
        int mask = 0;
        for (int day = 0; day < 7; day++) if (grid.expandedEvents[day]) mask |= 1 << day;
        return mask;
    }

    /** Restore after the host has checked the saved Monday, before the first event binding. */
    void restoreExpandedEventDays(int mask) {
        for (int day = 0; day < 7; day++) grid.expandedEvents[day] = (mask & (1 << day)) != 0;
    }

    /** Personal events of the displayed week; {@code dates} labels each weekday (Mon=0), may be null. */
    public void setEvents(List<EventEntry> weekEvents, String[] dates, long[] dateMillis) {
        if (dayDateMillis != null && !java.util.Arrays.equals(dayDateMillis, dateMillis)) grid.collapseEvents();
        grid.stripDays = null;
        events.clear();
        if (weekEvents != null) for (EventEntry e : weekEvents) if (e != null) events.add(e);
        dayDates = dates == null ? null : dates.clone();
        dayDateMillis = dateMillis != null && dateMillis.length == 7 ? dateMillis.clone() : null;
        for (int d = 0; d < 7; d++) {
            int r = 0;
            if (dateMillis != null && dateMillis.length == 7) for (int o = 0; o < 7; o++) if (dateMillis[o] < dateMillis[d]) r++;
            dayRank[d] = dateMillis != null && dateMillis.length == 7 ? r : d;
        }
        refreshContent();
    }

    /** Opens the 日程 list, e.g. right after adding an event so the user sees where it went. */
    public void showAgenda() { setListMode(true); }
    public boolean isAgenda() { return listMode; }
    public int scrollPosition() { return listMode ? listScrollPosition() : weekScrollPosition(); }
    public int weekScrollPosition() { return scroll.getScrollY(); }
    public int listScrollPosition() { return agendaScroll.getScrollY(); }
    Bundle captureListAnchor() {
        if (pendingListAnchor != null) return pendingListAnchor;
        return agendaWindow == null ? null : agendaWindow.captureAnchor();
    }
    void restoreListAnchor(Bundle saved) { pendingListAnchor = saved; }
    public int mineScrollPosition() {
        return mineController == null ? 0 : mineController.scrollPosition();
    }
    public void restoreUiState(boolean agenda, int y) {
        setListMode(agenda);
        restoreScroll(agenda ? agendaScroll : scroll, y);
    }
    public void restorePageScrollPositions(int weekY, int listY, int mineY) {
        restoreScroll(scroll, weekY);
        restoreScroll(agendaScroll, listY);
        if (mineController != null) mineController.restoreScrollPosition(mineY);
    }
    private void restoreScroll(ScrollView page, int y) {
        // Legacy restoreUiState and the three per-page positions can arrive in one frame.
        int generation = page == agendaScroll ? ++listRestoreGeneration : 0;
        if (y > 0) {
            if (page == scroll) restoringWeekScroll = true;
            else restoringListScroll = true;
            preparePage(page == scroll ? TabNavigationState.WEEK : TabNavigationState.LIST);
        }
        page.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() {
                if (page.getHeight() <= 0 || page.getChildCount() == 0 || page.getChildAt(0).getHeight() <= 0) return;
                page.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                if (page == agendaScroll && generation != listRestoreGeneration) return;
                int target = y;
                if (page == scroll) restoringWeekScroll = false;
                else {
                    restoringListScroll = false;
                    if (pendingListAnchor != null && agendaWindow != null)
                        target = agendaWindow.restoreAnchor(pendingListAnchor, y);
                    pendingListAnchor = null;
                }
                page.scrollTo(0, Math.max(0, target));
            }
        });
        page.requestLayout();
    }
    public void setMineSelected(boolean selected) {
        cancelTabTransition();
        int previous = selectedTab;
        navigation.select(selected ? TabNavigationState.MINE : listMode ? TabNavigationState.LIST : TabNavigationState.WEEK);
        applySelection(previous, false);
    }
    private void addCourse(int day, int period) {
        if (!displayMode.showsCourses()) return;
        if (outsideSemester) {
            if (!displayMode.showsEvents()) {
                Toast.makeText(getContext(), s(R.string.display_mode_course_outside_hint), Toast.LENGTH_SHORT).show();
                return;
            }
            showAgenda();
            addEventOnDay(day);
        } else if (storageLocked) {
            Toast.makeText(getContext(), s(R.string.view_toast_storage), Toast.LENGTH_SHORT).show();
        } else if (actions != null) actions.onAdd(day, period);
    }

    private void addEventOnDay(int day) {
        if (!displayMode.showsEvents() || actions == null) return;
        if (dayDateMillis != null && day >= 0 && day < dayDateMillis.length)
            actions.onAddEventOnDate(dayDateMillis[day]);
        else actions.onAddEvent();
    }

    private void openCourse(Entry entry) { if (displayMode.showsCourses() && actions != null) actions.onCourse(entry.id); }
    private void editCourse(View source, Entry entry) {
        if (!displayMode.showsCourses()) return;
        source.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        if (storageLocked) {
            Toast.makeText(getContext(), s(R.string.view_toast_storage), Toast.LENGTH_SHORT).show();
        } else if (actions != null) actions.onEditCourse(entry.id);
    }
    private long lastHintAt;
    private void hintLongPress() {
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastHintAt < 2500) return;
        lastHintAt = now;
        if (outsideSemester && displayMode.showsEvents()) {
            showAgenda();
            agendaScroll.post(() -> agendaScroll.smoothScrollTo(0, 0));
        }
        Toast.makeText(getContext(), outsideSemester ? s(displayMode.showsEvents() ? R.string.view_toast_outside_term
                        : R.string.display_mode_course_outside_hint) : s(R.string.view_toast_long_press_add),
                Toast.LENGTH_SHORT).show();
    }
    private String description(Entry e) {
        return s(R.string.view_course_desc, nonempty(e.name, s(R.string.view_untitled_course)),
                DAYS[Math.max(0, Math.min(6, e.day))], e.start, e.end,
                nonempty(e.room, s(R.string.view_location_tbd)), nonempty(e.time, timeRange(e)))
                + (TextUtils.isEmpty(e.teacherLabel) ? "" : s(R.string.view_desc_suffix, e.teacherLabel))
                + (isFinished(e) ? s(R.string.view_desc_suffix, s(R.string.course_finished_label)) : "");
    }
    private String timeRange(Entry e) {
        if (e.start < 1 || e.end < e.start || e.end > times.size()) return s(R.string.view_time_unset);
        String first = times.get(e.start - 1), last = times.get(e.end - 1);
        Matcher a = CLOCK.matcher(first == null ? "" : first), b = CLOCK.matcher(last == null ? "" : last);
        String start = a.find() ? a.group() : "";
        String end = "";
        while (b.find()) end = b.group();
        return start.isEmpty() || end.isEmpty() ? s(R.string.view_time_unset) : start + "–" + end;
    }

    private Drawable courseBackground(Entry entry, int radius) {
        GradientDrawable base = round(courseColor(entry), radius);
        if (dark && !isFinished(entry)) base.setStroke(dp(1), Color.argb(28, 255, 255, 255));
        if (!dark || !isFinished(entry)) return base;
        base.setStroke(dp(1), DarkUiPalette.tintedFinishedStroke(activeCourseColor(entry)));
        return base;
    }

    private TextView finishedBadge(Entry entry, boolean compact) {
        TextView badge = text(compact ? "✓" : "✓ " + s(R.string.course_finished_label), 8.5f, courseSecondaryInk(entry), true);
        badge.setSingleLine(true);
        badge.setIncludeFontPadding(false);
        badge.setGravity(Gravity.CENTER);
        // Width is measured in the actual font: English and enlarged fonts may need icon-only.
        if (!compact) badge.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            String full = "✓ " + s(R.string.course_finished_label);
            String label = badge.getPaint().measureText(full) <= r - l - badge.getPaddingLeft() - badge.getPaddingRight() ? full : "✓";
            if (!label.contentEquals(badge.getText())) badge.setText(label);
        });
        badge.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        return badge;
    }

    private int courseSecondaryInk(Entry entry) {
        if (!dark || !isFinished(entry)) return courseInk(entry);
        int bg = courseColor(entry);
        int baseSecondary = CoursePalette.finishedSecondaryInk(courseColor(entry), dark);
        return DarkUiPalette.tintedFinishedSecondaryInk(activeCourseColor(entry), bg, baseSecondary);
    }

    private int activeCourseColor(Entry entry) {
        int[] fallback = {0xFFDDEEE7, 0xFFE2E9FC, 0xFFF8E5D8, 0xFFEDE1F6, 0xFFF9E3E5};
        int paletteIndex = (int) ((entry.id % fallback.length + fallback.length) % fallback.length);
        int c = entry.color == 0 ? fallback[paletteIndex] : entry.color;
        return CourseBottomSheet.pastelSurface(c, dark);
    }
    private int courseColor(Entry entry) {
        int surfaceColor = activeCourseColor(entry);
        if (!isFinished(entry)) return surfaceColor;
        if (dark) return DarkUiPalette.tintedFinishedFill(surfaceColor);
        return CoursePalette.finishedSurface(surfaceColor, false);
    }
    private int courseInk(Entry entry) {
        // Completion styling has priority over the selected palette, including custom muted shades.
        if (isFinished(entry)) {
            int bg = courseColor(entry);
            int baseInk = CoursePalette.finishedInk(bg, dark);
            return dark ? DarkUiPalette.tintedFinishedInk(activeCourseColor(entry), bg, baseInk) : baseInk;
        }
        return CoursePalette.activeInk(courseColor(entry), dark);
    }
    /** Use the displayed dates, so past/future previews follow the same rule as this week. */
    private boolean isFinished(Entry e) {
        return isFinished(e, Calendar.getInstance());
    }
    private boolean isFinished(Entry e, Calendar now) {
        if (storageLocked || e.day < 0 || e.day > 6) return false;
        if (dayDateMillis != null) {
            long time = now.getTimeInMillis();
            int today = ScheduleDay.of(now);
            now.setTimeInMillis(dayDateMillis[e.day]);
            int day = ScheduleDay.of(now);
            now.setTimeInMillis(time);
            if (day != today) return day < today;
        } else {
            // Legacy/layout callers without actual dates must not invent preview dates.
            if (!actualWeek || preview) return false;
            int today = rank(today());
            if (rank(e.day) < today) return true;
            if (rank(e.day) > today) return false;
        }
        int end = endMinute(e);
        return end >= 0 && now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE) >= end;
    }
    private int endMinute(Entry e) {
        if (e.end < 1 || e.end > times.size()) return -1;
        String interval = times.get(e.end - 1);
        Matcher m = CLOCK.matcher(interval == null ? "" : interval);
        int last = -1;
        while (m.find()) {
            int h = Integer.parseInt(m.group(1)), min = Integer.parseInt(m.group(2));
            last = h > 23 || min > 59 ? -1 : h * 60 + min;
        }
        return last;
    }
    private String finishedKey() {
        StringBuilder key = new StringBuilder();
        Calendar clock = Calendar.getInstance();
        for (Entry e : entries) if (isFinished(e, clock)) key.append(e.id).append(',');
        long now = clock.getTimeInMillis();
        for (EventEntry e : events) if (now >= e.endMillis) key.append('e').append(e.id).append(',');
        return key.toString();
    }
    private int today() { return (Calendar.getInstance().get(Calendar.DAY_OF_WEEK) + 5) % 7; }
    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private int color(String value) { return Color.parseColor(value); }
    private String s(int id, Object... args) { return args.length == 0 ? getContext().getString(id) : getContext().getString(id, args); }
    private static String nonempty(String s, String fallback) { return s == null || s.trim().isEmpty() ? fallback : s; }
    private LinearLayout column() { LinearLayout l = new LinearLayout(getContext()); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout row() { LinearLayout l = new LinearLayout(getContext()); l.setOrientation(LinearLayout.HORIZONTAL); return l; }
    private TextView text(String value, float size, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(value); t.setTextSize(size); t.setTextColor(color); t.setGravity(Gravity.CENTER_VERTICAL);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }
    private GradientDrawable round(int c, float radius) {
        GradientDrawable d = new GradientDrawable(); d.setColor(c); d.setCornerRadius(dp(radius)); return d;
    }
    private Drawable bottomBarBackground() {
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(surface);
        if (!dark) return fill;
        GradientDrawable topLine = new GradientDrawable();
        topLine.setColor(line);
        android.graphics.drawable.LayerDrawable layers = new android.graphics.drawable.LayerDrawable(new Drawable[]{fill, topLine});
        layers.setLayerHeight(1, Math.max(1, dp(0.8f)));
        layers.setLayerGravity(1, Gravity.TOP | Gravity.FILL_HORIZONTAL);
        return layers;
    }
    private View iconButton(String kind, String label, Runnable action) {
        IconView v = new IconView(getContext(), kind, ink);
        v.setPadding(dp(11), dp(11), dp(11), dp(11));
        GradientDrawable buttonBackground = round(uiColors.inset, 16);
        v.setBackground(new android.graphics.drawable.InsetDrawable(buttonBackground, dp(3), dp(3), dp(3), dp(3)));
        v.setContentDescription(label); v.setOnClickListener(w -> action.run()); return v;
    }
    private TextView nav(String label, String description, Runnable action) {
        TextView t = text(label, 27, ink, false); t.setGravity(Gravity.CENTER);
        t.setContentDescription(description); t.setOnClickListener(v -> action.run()); return t;
    }

    /** Use actual Android font/fallback metrics when the estimated title budget is too large. */
    private final class CourseColumn extends LinearLayout {
        TextView title;
        CourseColumn() { super(TimetableView.this.getContext()); setOrientation(VERTICAL); }
        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            super.onMeasure(widthSpec, heightSpec);
            while (title != null && title.getMaxLines() > 1 && clipsText(this)) {
                title.setMaxLines(title.getMaxLines() - 1);
                super.onMeasure(widthSpec, heightSpec);
            }
        }
        private boolean clipsText(ViewGroup parent) {
            for (int i = 0; i < parent.getChildCount(); i++) {
                View child = parent.getChildAt(i);
                if (child instanceof TextView) {
                    TextView text = (TextView) child;
                    android.text.Layout layout = text.getLayout();
                    if (layout != null && layout.getLineCount() > 0) {
                        int lines = Math.min(text.getMaxLines(), layout.getLineCount());
                        if (layout.getLineBottom(lines - 1) > text.getMeasuredHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom()) return true;
                    }
                } else if (child instanceof ViewGroup && clipsText((ViewGroup) child)) return true;
            }
            return false;
        }
    }

    /** Keeps short timeline blocks legible using the actual font's available line budget. */
    private final class TimelineCard extends LinearLayout {
        final TextView time, title;
        private final boolean grouped;
        private final float badgeTextSize;
        private final Paint badgeMetrics = new Paint();
        TimelineCard(String clock, String label, boolean past, boolean grouped) {
            super(TimetableView.this.getContext());
            this.grouped = grouped;
            setOrientation(VERTICAL);
            int horizontalPadding = dp(grouped ? 2 : 3);
            setPadding(horizontalPadding, dp(3), horizontalPadding, dp(3));
            GradientDrawable background = round(past ? surface : uiColors.inset, 7);
            setBackground(background);
            time = text(clock, 8, muted, true);
            time.setSingleLine(true);
            time.setEllipsize(TextUtils.TruncateAt.END);
            time.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(time, new LinearLayout.LayoutParams(-1, -2));
            title = text(label, 9, past ? muted : ink, true);
            title.setGravity(Gravity.TOP | Gravity.START);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
            title.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            badgeTextSize = title.getTextSize();
            LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(grouped ? -2 : -1, -2);
            if (grouped) {
                title.setTag("agenda:group_count");
                title.setGravity(Gravity.CENTER);
                title.setPadding(dp(1), dp(1), dp(1), dp(1));
                title.setBackground(round(surface, 5));
                title.setSingleLine(true);
                titleParams.gravity = Gravity.END;
            }
            addView(title, titleParams);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        }
        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            if (grouped) {
                String count = title.getText().toString();
                Paint metrics = badgeMetrics;
                metrics.set(title.getPaint());
                float minimumSize = 8f * getResources().getDisplayMetrics().density;
                metrics.setTextSize(minimumSize);
                // Window decoration and the selected font both affect the real remaining width.
                // Preserve readable glyphs by giving up horizontal padding before reducing text.
                int cardWidth = Math.max(1, MeasureSpec.getSize(widthSpec));
                int requiredWidth = (int) Math.ceil(metrics.measureText(count)) + 1;
                int paddingBudget = Math.max(0, (cardWidth - requiredWidth) / 2);
                int badgePadding = Math.min(dp(1), paddingBudget);
                int cardPadding = Math.min(dp(2), paddingBudget - badgePadding);
                setPadding(cardPadding, getPaddingTop(), cardPadding, getPaddingBottom());
                title.setPadding(badgePadding, title.getPaddingTop(), badgePadding, title.getPaddingBottom());
                int textWidth = Math.max(1, cardWidth - 2 * (cardPadding + badgePadding) - 1);
                float lower = minimumSize, upper = Math.max(minimumSize, badgeTextSize);
                metrics.setTextSize(upper);
                if (metrics.measureText(count) <= textWidth) lower = upper;
                else {
                    for (int i = 0; i < 10; i++) {
                        float candidate = (lower + upper) / 2f;
                        metrics.setTextSize(candidate);
                        if (metrics.measureText(count) <= textWidth) lower = candidate;
                        else upper = candidate;
                    }
                }
                title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, lower);
            }
            int available = Math.max(0, MeasureSpec.getSize(heightSpec) - getPaddingTop() - getPaddingBottom());
            int titleLine = Math.max(1, title.getLineHeight() + title.getCompoundPaddingTop() + title.getCompoundPaddingBottom());
            int timeLine = Math.max(1, time.getLineHeight());
            boolean showTime = available >= timeLine + titleLine;
            time.setVisibility(showTime ? VISIBLE : GONE);
            int lines = grouped ? 1 : Math.max(1, Math.min(8, (available - (showTime ? timeLine : 0)) / titleLine));
            if (title.getMaxLines() != lines) title.setMaxLines(lines);
            super.onMeasure(widthSpec, heightSpec);
            while (title.getMaxLines() > 1 && clipsTimelineText(available)) {
                title.setMaxLines(title.getMaxLines() - 1);
                super.onMeasure(widthSpec, heightSpec);
            }
            // CJK fallback fonts can be taller than the primary typeface's line-height estimate.
            if (time.getVisibility() == VISIBLE && clipsTimelineText(available)) {
                time.setVisibility(GONE);
                super.onMeasure(widthSpec, heightSpec);
            }
        }
        private boolean clipsTimelineText(int available) {
            int used = 0;
            for (int i = 0; i < getChildCount(); i++) {
                TextView label = (TextView) getChildAt(i);
                if (label.getVisibility() == GONE) continue;
                used += label.getMeasuredHeight();
                android.text.Layout layout = label.getLayout();
                if (layout != null && layout.getLineCount() > 0) {
                    int lines = Math.min(label.getMaxLines(), layout.getLineCount());
                    if (layout.getLineBottom(lines - 1) > label.getMeasuredHeight()
                            - label.getCompoundPaddingTop() - label.getCompoundPaddingBottom()) return true;
                }
            }
            return used > available;
        }
    }

    /** The week's columns share one native horizontal scroller. Vertical dragging stays with the page. */
    private final class WeekViewport extends HorizontalScrollView {
        private final int rulerWidth, fullLabelWidth;
        private final float labelSize;
        private WeekGridLayout plan, positionedPlan;
        private int pendingFirstDay = -1, displayedMonday = -1;

        WeekViewport(Context context) {
            super(context);
            setHorizontalScrollBarEnabled(false);
            setOverScrollMode(OVER_SCROLL_NEVER);
            setBackground(round(surface, 18));
            setClipToOutline(true);
            TextView clock = text("24:00", 8, muted, false);
            clock.setTypeface(AppFonts.typeface(context, Typeface.NORMAL));
            rulerWidth = Math.max(dp(35), (int) Math.ceil(clock.getPaint().measureText("24:00")) + dp(8));
            TextView sample = text("", 10, ink, true);
            sample.setTypeface(AppFonts.typeface(context, Typeface.BOLD));
            labelSize = sample.getTextSize();
            float widest = sample.getPaint().measureText("12/30");
            for (String name : DAYS) widest = Math.max(widest, sample.getPaint().measureText(name));
            fullLabelWidth = (int) Math.ceil(widest) + dp(2);
        }

        boolean isScrollableGrid() { return plan != null && plan.scrollable(); }

        int firstDay() {
            if (pendingFirstDay >= 0) return pendingFirstDay;
            return isScrollableGrid() ? plan.dayAtOffset(getScrollX()) : -1;
        }

        void centerToday() {
            if (isScrollableGrid()) restoreFirstVisibleWeekDay(Math.max(0, today() - plan.visibleDays / 2));
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            if (plan == null || plan.viewportWidth != width) {
                if (isScrollableGrid()) pendingFirstDay = firstDay();
                plan = new WeekGridLayout(width, rulerWidth, labelSize, fullLabelWidth);
            }
            super.onMeasure(widthSpec, heightSpec);
        }

        @Override protected void measureChildWithMargins(View child, int widthSpec, int widthUsed,
                                                         int heightSpec, int heightUsed) {
            child.measure(MeasureSpec.makeMeasureSpec(plan.contentWidth, MeasureSpec.EXACTLY),
                    getChildMeasureSpec(heightSpec, heightUsed, child.getLayoutParams().height));
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            int monday = boundWeekMonday();
            if (displayedMonday != monday || pendingFirstDay >= 0 || positionedPlan != plan) {
                int start = pendingFirstDay >= 0 ? pendingFirstDay : actualWeek ? today() - plan.visibleDays / 2 : 0;
                scrollTo(plan.offsetForDay(start), 0);
                pendingFirstDay = -1;
                displayedMonday = monday;
                positionedPlan = plan;
            }
            // Rebuild outside layout so new children receive a full measurement pass.
            if (grid.builtPlan != plan) post(() -> {
                if (!weekDirty && grid.builtPlan != plan) grid.rebuild();
            });
        }

        @Override protected void onScrollChanged(int x, int y, int oldX, int oldY) {
            super.onScrollChanged(x, y, oldX, oldY);
            grid.pinRuler(x);
        }
    }

    private final class WeekGrid extends FrameLayout {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF clip = new RectF();
        private final String[] compactDays = getResources().getStringArray(R.array.compact_week_days);
        private final List<View> fixedViews = new ArrayList<>();
        private WeekGridLayout builtPlan;
        private float left, columnWidth;
        private final float textScale = Math.max(1f, getResources().getConfiguration().fontScale);
        private final int heading = dp(34 * textScale), rowHeight = dp(54 * textScale);
        private int builtWidth = -1;
        private final boolean[] expandedEvents = new boolean[7];
        private List<List<EventEntry>> stripDays;
        private final int eventCardHeight = dp(58 * textScale);
        private final int eventControlHeight = dp(44 * textScale);
        private final int agendaHourHeight = dp(72 * textScale);
        private AgendaTimelineLayout.Layout<EventEntry> agendaLayout = AgendaTimelineLayout.layout(Collections.emptyList());
        private int agendaVisualEnd;
        private int eventStripHeight;
        private int courseTop() { return heading + eventStripHeight; }
        private int agendaTop() { return heading + eventControlHeight + dp(18 * textScale); }
        private int agendaY(int minute) {
            return agendaTop() + Math.round((minute - agendaLayout.startMinute) * agendaHourHeight / 60f);
        }
        void collapseEvents() { java.util.Arrays.fill(expandedEvents, false); }
        void updateHeight() {
            if (displayMode == DisplayMode.AGENDA) {
                agendaLayout = AgendaTimelineLayout.layout(events);
                agendaVisualEnd = agendaLayout.endMinute;
                for (AgendaTimelineLayout.Group<EventEntry> group : agendaLayout.groups)
                    agendaVisualEnd = Math.max(agendaVisualEnd, group.endMinute);
                eventStripHeight = 0;
                int height = agendaLayout.groups.isEmpty()
                        ? heading + eventControlHeight + dp(8 + 72 * textScale)
                        : agendaY(agendaVisualEnd) + dp(14 * textScale);
                setGridHeight(height);
                return;
            }
            int rowsHeight = 0;
            if (displayMode.showsEvents() && stripDays == null) stripDays = WeekEventLayout.byDay(events);
            for (int day = 0; displayMode.showsEvents() && day < 7; day++) {
                int count = stripDays.get(day).size();
                int height = WeekEventLayout.visibleCount(count, expandedEvents[day]) * eventCardHeight;
                if (count > WeekEventLayout.PREVIEW_COUNT) height += eventControlHeight;
                rowsHeight = Math.max(rowsHeight, height);
            }
            eventStripHeight = rowsHeight == 0 ? 0 : rowsHeight + dp(4);
            setGridHeight(courseTop() + Math.max(1, times.size()) * rowHeight);
        }
        private void setGridHeight(int height) {
            if (getLayoutParams() != null && getLayoutParams().height != height) {
                getLayoutParams().height = height;
                requestLayout();
            }
        }
        WeekGrid(Context context) {
            super(context);
            GradientDrawable gridBg = round(surface, 18);
            if (dark) gridBg.setStroke(dp(1), line);
            setBackground(gridBg);
            setClipToOutline(true);
            setWillNotDraw(false);
        }
        void rebuild() {
            updateHeight();
            if (getWidth() == 0) return;
            builtWidth = getWidth();
            builtPlan = weekViewport.plan;
            gridHint.setVisibility(weekViewport.isScrollableGrid() ? VISIBLE : GONE);
            fixedViews.clear();
            removeAllViews();
            left = builtPlan == null ? dp(35) : builtPlan.rulerWidth;
            columnWidth = (getWidth() - left) / 7f;
            if (displayMode.showsCourses()) {
                TextView periodHeading = text(s(R.string.view_period_heading), 9, muted, false);
                periodHeading.setGravity(Gravity.CENTER);
                place(periodHeading, 0, 0, Math.round(left), heading);
            } else {
                TextView timeHeading = text(s(R.string.agenda_timeline_time_heading), 9, muted, false);
                timeHeading.setGravity(Gravity.CENTER);
                timeHeading.setMaxLines(2);
                timeHeading.setEllipsize(TextUtils.TruncateAt.END);
                place(timeHeading, 0, 0, Math.round(left), heading);
            }
            for (int day = 0; day < 7; day++) {
                boolean highlight = actualWeek && day == today();
                TextView label = text("", 10, highlight ? coral : ink, highlight);
                String dayLabel = builtPlan != null && builtPlan.shortNames ? compactDays[day] : DAYS[day];
                String spoken = DAYS[day];
                if (dayDateMillis != null && dayDateMillis[day] > 0) {
                    Calendar date = Calendar.getInstance();
                    date.setTimeInMillis(dayDateMillis[day]);
                    String number = String.valueOf(date.get(Calendar.DAY_OF_MONTH));
                    String full = (date.get(Calendar.MONTH) + 1) + "/" + number;
                    spoken += " " + full;
                    dayLabel += "\n" + (label.getPaint().measureText(full) + dp(2) <= columnWidth ? full : number);
                }
                label.setText(dayLabel);
                label.setTag("week:day:" + day);
                label.setContentDescription(spoken);
                label.setGravity(Gravity.CENTER);
                label.setMaxLines(2);
                label.setEllipsize(TextUtils.TruncateAt.END);
                place(label, Math.round(left + day * columnWidth), 0,
                        Math.round(left + (day + 1) * columnWidth) - Math.round(left + day * columnWidth), heading);
            }
            if (displayMode == DisplayMode.AGENDA) {
                buildEventAddRow();
                buildAgendaTimeline();
                invalidate();
                return;
            }
            buildEventStrip();
            for (int p = 0; p < times.size(); p++) {
                LinearLayout ruler = column(); ruler.setGravity(Gravity.CENTER);
                TextView number = text(String.valueOf(p + 1), 11, muted, true); number.setGravity(Gravity.CENTER);
                ruler.addView(number);
                String interval = times.get(p);
                Matcher m = CLOCK.matcher(interval == null ? "" : interval);
                while (m.find()) {
                    TextView clock = text(m.group(), 7, muted, false); clock.setGravity(Gravity.CENTER);
                    LinearLayout.LayoutParams c = new LinearLayout.LayoutParams(-1, -2); c.topMargin = dp(2); ruler.addView(clock, c);
                }
                ruler.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                place(ruler, 0, courseTop() + p * rowHeight, Math.round(left), rowHeight);
                for (int day = 0; day < 7; day++) {
                    final int d = day, period = p + 1;
                    View empty = new View(getContext());
                    empty.setContentDescription(outsideSemester
                            ? s(displayMode.showsEvents() ? R.string.view_cell_outside_term_desc
                            : R.string.display_mode_course_outside_cell, DAYS[day])
                            : s(R.string.view_cell_desc, DAYS[day], period));
                    empty.setOnClickListener(v -> hintLongPress());
                    empty.setOnLongClickListener(v -> {
                        v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                        addCourse(d, period);
                        return true;
                    });
                    for (Entry occupied : entries) {
                        if (occupied.day == day && occupied.start <= period && occupied.end >= period) {
                            empty.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                            empty.setFocusable(false);
                            break;
                        }
                    }
                    int x = Math.round(left + day * columnWidth);
                    place(empty, x, courseTop() + p * rowHeight,
                            Math.round(left + (day + 1) * columnWidth) - x, rowHeight);
                }
            }
            for (CourseOverlapLayout.Group<Entry> group : CourseOverlapLayout.group(entries, times.size())) {
                if (group.items.size() > 1) {
                    buildOverlapCard(group);
                    continue;
                }
                Entry entry = group.items.get(0);
                int end = Math.min(entry.end, times.size());
                CourseColumn card = new CourseColumn(); card.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
                card.setPadding(dp(2), dp(5), dp(2), dp(3));
                card.setBackground(courseBackground(entry, 10));
                boolean finished = isFinished(entry);
                boolean compactFinished = finished && end == entry.start;
                int cardHeight = (end - entry.start + 1) * rowHeight - dp(4);
                boolean showTeacher = !TextUtils.isEmpty(entry.teacherLabel);
                TextView name = text(nonempty(entry.name, s(R.string.view_untitled_course)), 10.5f, courseInk(entry), true);
                card.title = name;
                name.setGravity(Gravity.CENTER);
                if (showTeacher) name.setIncludeFontPadding(false);
                name.setMaxLines(Math.max(1, Math.min(8, (cardHeight - dp(((showTeacher ? 38 : 20) + (finished && !compactFinished ? 28 : 0)) * textScale)) / dp(14 * textScale))));
                name.setEllipsize(TextUtils.TruncateAt.END);
                name.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
                if (compactFinished) {
                    LinearLayout titleRow = row();
                    titleRow.setGravity(Gravity.CENTER_VERTICAL);
                    titleRow.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
                    titleRow.addView(finishedBadge(entry, true), new LinearLayout.LayoutParams(-2, -2));
                    card.addView(titleRow, new LinearLayout.LayoutParams(-1, -2));
                } else {
                    card.addView(name, new LinearLayout.LayoutParams(-1, -2));
                }
                TextView room = text(nonempty(entry.room, s(R.string.view_room_tbd_short)), 8.5f, courseSecondaryInk(entry), false);
                room.setGravity(Gravity.CENTER); room.setMaxLines(end == entry.start ? 1 : 2); room.setEllipsize(TextUtils.TruncateAt.END);
                if (showTeacher) {
                    room.setIncludeFontPadding(false);
                    if (end == entry.start) room.setMaxLines(1);
                }
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2); rp.topMargin = dp(3); card.addView(room, rp);
                if (showTeacher) {
                    TextView teacher = text(entry.teacherLabel, 8.5f, courseSecondaryInk(entry), false);
                    teacher.setGravity(Gravity.CENTER);
                    teacher.setIncludeFontPadding(false);
                    teacher.setSingleLine(true);
                    teacher.setEllipsize(TextUtils.TruncateAt.END);
                    teacher.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                    LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
                    tp.topMargin = dp(2);
                    card.addView(teacher, tp);
                }
                if (finished && !compactFinished) {
                    card.addView(new View(getContext()), new LinearLayout.LayoutParams(1, 0, 1));
                    card.addView(finishedBadge(entry, false), new LinearLayout.LayoutParams(-1, dp(13 * textScale)));
                }
                card.setContentDescription(description(entry));
                card.setOnClickListener(v -> openCourse(entry));
                card.setOnLongClickListener(v -> { editCourse(v, entry); return true; });
                card.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
                name.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                room.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                int x = Math.round(left + entry.day * columnWidth) + dp(2);
                place(card, x, courseTop() + (entry.start - 1) * rowHeight + dp(2),
                        Math.max(1, Math.round(left + (entry.day + 1) * columnWidth) - x - dp(2)), cardHeight);
            }
            invalidate();
        }
        private void buildOverlapCard(CourseOverlapLayout.Group<Entry> group) {
            TextView card = text(getResources().getQuantityString(R.plurals.overlap_course_count,
                    group.items.size(), group.items.size()) + "\n" + s(R.string.overlap_pick_course), 10.5f, ink, true);
            card.setGravity(Gravity.CENTER);
            card.setPadding(dp(3), dp(3), dp(3), dp(3));
            card.setMaxLines(4);
            card.setEllipsize(TextUtils.TruncateAt.END);
            GradientDrawable bg = round(theme.tint, 10);
            bg.setStroke(dp(1), coral);
            card.setBackground(bg);
            long[] ids = new long[group.items.size()];
            StringBuilder names = new StringBuilder();
            for (int i = 0; i < group.items.size(); i++) {
                ids[i] = group.items.get(i).id;
                if (i > 0) names.append("、");
                names.append(nonempty(group.items.get(i).name, s(R.string.view_untitled_course)));
            }
            card.setContentDescription(s(R.string.overlap_courses_description, DAYS[group.day],
                    group.start, group.end, names.toString()));
            card.setOnClickListener(v -> { if (displayMode.showsCourses() && actions != null) actions.onCourses(ids.clone()); });
            card.setOnLongClickListener(v -> { card.performClick(); return true; });
            int x = Math.round(left + group.day * columnWidth) + dp(2);
            place(card, x, courseTop() + (group.start - 1) * rowHeight + dp(2),
                    Math.max(1, Math.round(left + (group.day + 1) * columnWidth) - x - dp(2)),
                    (group.end - group.start + 1) * rowHeight - dp(4));
        }
        private void buildEventStrip() {
            if (!displayMode.showsEvents() || eventStripHeight == 0) return;
            if (displayMode.showsCourses()) {
                TextView label = text(s(R.string.week_events_label), 8, muted, true);
                label.setGravity(Gravity.CENTER);
                label.setMaxLines(3);
                place(label, 0, heading, Math.round(left), Math.min(eventStripHeight, eventCardHeight));
            }
            long now = System.currentTimeMillis();
            for (int day = 0; day < 7; day++) {
                final int selectedDay = day;
                List<EventEntry> dayEvents = stripDays.get(day);
                int count = WeekEventLayout.visibleCount(dayEvents.size(), expandedEvents[day]);
                // Use exactly the same rounded column boundaries as the course grid.
                int x = Math.round(left + day * columnWidth) + dp(2);
                int width = Math.max(1, Math.round(left + (day + 1) * columnWidth) - x - dp(2));
                for (int index = 0; index < count; index++) {
                    EventEntry event = dayEvents.get(index);
                    boolean past = now >= event.endMillis;
                    LinearLayout card = column();
                    card.setPadding(dp(3), dp(4), dp(3), dp(3));
                    card.setBackground(round(past ? withAlpha(theme.tint, 120) : theme.tint, 7));
                    String clock = String.format(Locale.getDefault(), "%02d:%02d",
                            event.startMinutes / 60, event.startMinutes % 60);
                    TextView time = text(clock, 8, past ? muted : coral, true);
                    time.setSingleLine(true);
                    time.setEllipsize(TextUtils.TruncateAt.END);
                    card.addView(time, new LinearLayout.LayoutParams(-1, -2));
                    TextView title = text(nonempty(event.title, s(R.string.view_untitled_event)), 9, past ? muted : ink, true);
                    title.setMaxLines(2);
                    title.setEllipsize(TextUtils.TruncateAt.END);
                    card.addView(title, new LinearLayout.LayoutParams(-1, -2));
                    card.setContentDescription(s(R.string.week_event_description, DAYS[day],
                            nonempty(event.time, clock), nonempty(event.title, s(R.string.view_untitled_event))));
                    time.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                    title.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                    bindEventActions(card, event);
                    place(card, x, heading + index * eventCardHeight + dp(2), width, eventCardHeight - dp(4));
                }
                if (dayEvents.size() > WeekEventLayout.PREVIEW_COUNT) {
                    int hidden = WeekEventLayout.hiddenCount(dayEvents.size(), expandedEvents[day]);
                    TextView more = text(expandedEvents[day] ? s(R.string.week_events_collapse)
                            : s(R.string.week_events_more, hidden), 9, coral, true);
                    more.setGravity(Gravity.CENTER);
                    more.setMaxLines(3);
                    more.setEllipsize(TextUtils.TruncateAt.END);
                    more.setContentDescription(s(R.string.week_events_toggle_description, DAYS[day], more.getText()));
                    more.setBackground(round(theme.track, 7));
                    more.setOnClickListener(v -> {
                        expandedEvents[selectedDay] = !expandedEvents[selectedDay];
                        rebuild();
                    });
                    place(more, x, heading + count * eventCardHeight + dp(2), width, eventControlHeight - dp(4));
                }
            }
        }
        private void buildEventAddRow() {
            for (int day = 0; day < 7; day++) {
                final int selectedDay = day;
                IconView add = new IconView(getContext(), "plus", muted);
                add.maxViewportSize = dp(24);
                add.setTag("agenda:add:" + day);
                add.setBackground(round(uiColors.inset, 9));
                String date = dayDates != null && day < dayDates.length && dayDates[day] != null
                        ? " " + dayDates[day] : "";
                add.setContentDescription(s(R.string.display_mode_event_add_on_day, DAYS[day] + date));
                add.setOnClickListener(v -> addEventOnDay(selectedDay));
                int x = Math.round(left + day * columnWidth) + dp(2);
                place(add, x, heading + dp(4),
                        Math.max(1, Math.round(left + (day + 1) * columnWidth) - x - dp(2)), eventControlHeight);
            }
            if (agendaLayout.groups.isEmpty()) {
                TextView empty = text(s(R.string.display_mode_agenda_empty), 13, muted, false);
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(dp(14), dp(8), dp(14), dp(8));
                int width = builtPlan == null ? getWidth() : builtPlan.viewportWidth;
                empty.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED);
                int height = Math.max(dp(72 * textScale), empty.getMeasuredHeight());
                setGridHeight(heading + eventControlHeight + dp(8) + height);
                place(empty, 0, heading + eventControlHeight + dp(8), width, height);
            }
        }
        private void buildAgendaTimeline() {
            if (agendaLayout.groups.isEmpty()) return;
            int labelHeight = dp(16 * textScale);
            for (int minute = agendaLayout.startMinute; minute <= agendaLayout.endMinute; minute += 60) {
                TextView clock = text(agendaClock(minute), 8, muted, false);
                clock.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
                clock.setSingleLine(true);
                clock.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                place(clock, 0, agendaY(minute) - labelHeight / 2, Math.round(left) - dp(5), labelHeight);
            }
            long now = System.currentTimeMillis();
            for (AgendaTimelineLayout.Group<EventEntry> group : agendaLayout.groups) {
                float laneWidth = columnWidth / group.laneCount - dp(4);
                if (group.laneCount > 1 && laneWidth < dp(32 * textScale)) {
                    buildAgendaGroup(group, now);
                    continue;
                }
                float dayLeft = left + group.day * columnWidth;
                for (AgendaTimelineLayout.Placement<EventEntry> placement : group.placements) {
                    EventEntry event = placement.item;
                    TimelineCard card = new TimelineCard(agendaClock(event.startMinutes),
                            nonempty(event.title, s(R.string.view_untitled_event)), now >= event.endMillis, false);
                    card.setContentDescription(s(R.string.week_event_description, DAYS[group.day],
                            agendaEventTime(event), nonempty(event.title, s(R.string.view_untitled_event))));
                    bindEventActions(card, event);
                    int x = Math.round(dayLeft + placement.lane * columnWidth / group.laneCount) + dp(2);
                    int right = Math.round(dayLeft + (placement.lane + 1) * columnWidth / group.laneCount) - dp(2);
                    place(card, x, agendaY(placement.startMinute) + dp(2), Math.max(1, right - x),
                            Math.max(1, agendaY(placement.endMinute) - agendaY(placement.startMinute) - dp(4)));
                }
            }
        }
        private void buildAgendaGroup(AgendaTimelineLayout.Group<EventEntry> group, long now) {
            long[] ids = new long[group.placements.size()];
            StringBuilder descriptions = new StringBuilder();
            boolean allPast = true;
            for (int i = 0; i < group.placements.size(); i++) {
                EventEntry event = group.placements.get(i).item;
                ids[i] = event.id;
                allPast &= now >= event.endMillis;
                if (i > 0) descriptions.append("\n");
                descriptions.append(agendaEventTime(event)).append(" ")
                        .append(nonempty(event.title, s(R.string.view_untitled_event)));
            }
            String count = ids.length > 99 ? s(R.string.timetable_group_count_many)
                    : String.format(Locale.getDefault(), "%d", ids.length);
            TimelineCard card = new TimelineCard(agendaClock(group.startMinute), count, allPast, true);
            card.setTag("agenda:group:" + group.day + ":" + group.startMinute);
            card.title.setContentDescription(getResources().getQuantityString(R.plurals.agenda_timeline_event_count,
                    ids.length, ids.length));
            card.setContentDescription(s(R.string.agenda_timeline_group_description, DAYS[group.day], ids.length, descriptions));
            card.setOnClickListener(v -> { if (displayMode.showsEvents() && actions != null) actions.onEvents(ids.clone()); });
            bindEventLongPress(card, R.string.sheet_pick_event_to_delete, v -> {
                if (!displayMode.showsEvents() || actions == null) return false;
                actions.onRequestEventDelete(ids.clone());
                return true;
            });
            int x = Math.round(left + group.day * columnWidth) + dp(2);
            int right = Math.round(left + (group.day + 1) * columnWidth) - dp(2);
            place(card, x, agendaY(group.startMinute) + dp(2), Math.max(1, right - x),
                    Math.max(1, agendaY(group.endMinute) - agendaY(group.startMinute) - dp(4)));
        }
        private String agendaEventTime(EventEntry event) {
            String fallback = agendaClock(event.startMinutes);
            if (event.endMinutes > event.startMinutes && event.endMinutes <= 1439)
                fallback += "–" + agendaClock(event.endMinutes);
            return nonempty(event.time, fallback);
        }
        private String agendaClock(int minute) {
            return String.format(Locale.getDefault(), "%02d:%02d", minute / 60, minute % 60);
        }
        private void place(View view, int x, int y, int width, int height) {
            if (x == 0) {
                fixedViews.add(view);
                view.setTranslationX(weekViewport.getScrollX());
            }
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(width, height); lp.leftMargin = x; lp.topMargin = y; addView(view, lp);
        }
        private void pinRuler(int x) {
            for (View ruler : fixedViews) ruler.setTranslationX(x);
            invalidate();
        }
        @Override public boolean onInterceptTouchEvent(MotionEvent event) {
            // A covered course or empty cell must not receive a press through the time axis.
            int x = weekViewport.getScrollX();
            if (x > 0 && event.getActionMasked() == MotionEvent.ACTION_DOWN && event.getX() < x + left) return true;
            return super.onInterceptTouchEvent(event);
        }
        @Override protected boolean drawChild(Canvas canvas, View child, long drawingTime) {
            int x = weekViewport.getScrollX();
            if (x == 0 || child.getLeft() == 0) return super.drawChild(canvas, child, drawingTime);
            int save = canvas.save();
            canvas.clipRect(x + left, 0, getWidth(), getHeight());
            boolean more = super.drawChild(canvas, child, drawingTime);
            canvas.restoreToCount(save);
            return more;
        }
        private void drawDayLines(Canvas canvas, int top, int bottom) {
            float start = weekViewport.getScrollX() + left;
            canvas.drawLine(start, top, start, bottom, paint);
            for (int day = 1; day < 7; day++) {
                float x = left + day * columnWidth;
                if (x > start) canvas.drawLine(x, top, x, bottom, paint);
            }
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            paint.setColor(line); paint.setStrokeWidth(dp(1));
            if (displayMode == DisplayMode.AGENDA) {
                canvas.drawLine(0, heading, getWidth(), heading, paint);
                if (agendaLayout.groups.isEmpty()) return;
                drawDayLines(canvas, agendaTop(), agendaY(agendaVisualEnd));
                for (int minute = agendaLayout.startMinute; minute <= agendaLayout.endMinute; minute += 60)
                    canvas.drawLine(weekViewport.getScrollX() + left, agendaY(minute), getWidth(), agendaY(minute), paint);
                return;
            }
            if (eventStripHeight > 0) canvas.drawLine(0, heading, getWidth(), heading, paint);
            drawDayLines(canvas, heading, getHeight());
            for (int p = 0; p <= times.size(); p++) {
                paint.setColor(dark && p > 0 && p < times.size() ? DarkUiPalette.SUBTLE_LINE : line);
                canvas.drawLine(0, courseTop() + p * rowHeight, getWidth(), courseTop() + p * rowHeight, paint);
            }
        }
        @Override protected void dispatchDraw(Canvas canvas) {
            super.dispatchDraw(canvas);
            if (!displayMode.showsCourses() || !actualWeek || preview || storageLocked) return;
            Calendar now = Calendar.getInstance();
            float minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE) + now.get(Calendar.SECOND) / 60f;
            float y = -1;
            int previousEnd = -1;
            for (int p = 0; p < times.size(); p++) {
                Matcher m = CLOCK.matcher(times.get(p) == null ? "" : times.get(p));
                if (!m.find()) { previousEnd = -1; continue; }
                int start = minuteOf(m);
                if (!m.find()) { previousEnd = -1; continue; }
                int end = minuteOf(m);
                if (start < 0 || end <= start) { previousEnd = -1; continue; }
                // Breaks between periods (课间、午休、晚饭) pin the line to the row boundary.
                if (previousEnd >= 0 && minute >= previousEnd && minute < start) { y = courseTop() + p * rowHeight; break; }
                if (minute >= start && minute < end) { y = courseTop() + (p + (minute - start) / (end - start)) * rowHeight; break; }
                previousEnd = end;
            }
            if (y >= 0) {
                int save = canvas.save();
                clip.set(0, courseTop(), getWidth(), getHeight());
                canvas.clipRect(clip);
                paint.setColor(coral); paint.setStrokeWidth(dp(1.5f));
                int offset = weekViewport.getScrollX();
                canvas.drawLine(offset + left, y, getWidth(), y, paint);
                canvas.translate(offset, 0);
                String clock = s(R.string.view_now_clock, now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE));
                float clockTextSize = android.util.TypedValue.applyDimension(
                        android.util.TypedValue.COMPLEX_UNIT_SP, 8f, getResources().getDisplayMetrics());
                paint.setTextSize(clockTextSize);
                paint.setTypeface(AppFonts.typeface(getContext(), Typeface.BOLD));
                float labelScale = clockTextSize / (8f * getResources().getDisplayMetrics().density);
                float paddingX = dp(5) * labelScale;
                float paddingY = dp(3) * labelScale;
                Paint.FontMetrics metrics = paint.getFontMetrics();
                float labelHeight = metrics.bottom - metrics.top + paddingY * 2;
                float w = paint.measureText(clock) + paddingX * 2;
                float labelTop = Math.max(heading, Math.min(getHeight() - labelHeight, y - labelHeight / 2));
                float radius = labelHeight / 2;
                canvas.drawRoundRect(new RectF(0, labelTop, w, labelTop + labelHeight), radius, radius, paint);
                paint.setColor(DarkUiPalette.chipInk(coral, dark));
                canvas.drawText(clock, paddingX, labelTop + paddingY - metrics.top, paint);
                canvas.restoreToCount(save);
            }
        }
        private int minuteOf(Matcher m) {
            int h = Integer.parseInt(m.group(1)), min = Integer.parseInt(m.group(2));
            return h > 23 || min > 59 ? -1 : h * 60 + min;
        }
    }

    /** Canvas-backed compound drawable; uses the same vector paths as the action views. */
    private final class SmallIcon extends Drawable {
        private final IconView icon;
        private int alpha = 255;
        SmallIcon(String kind, int tint) {
            icon = new IconView(getContext(), kind, tint);
            icon.layout(0, 0, dp(14), dp(14));
            setBounds(0, 0, dp(14), dp(14));
        }
        @Override public int getIntrinsicWidth() { return dp(14); }
        @Override public int getIntrinsicHeight() { return dp(14); }
        @Override public void draw(Canvas canvas) {
            int save = canvas.save();
            canvas.translate(getBounds().left, getBounds().top);
            canvas.scale(getBounds().width() / (float) dp(14), getBounds().height() / (float) dp(14));
            int layer = canvas.saveLayerAlpha(0, 0, dp(14), dp(14), alpha);
            icon.draw(canvas);
            canvas.restoreToCount(layer);
            canvas.restoreToCount(save);
        }
        @Override public void setAlpha(int value) { alpha = value; invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { icon.p.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Tiny vector icon set, drawn without fonts, bitmaps, resources, or external libraries. */
    private final class IconView extends View {
        final String kind;
        int tint;
        float maxViewportSize = Float.POSITIVE_INFINITY;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path = new Path();
        final RectF gearRoot = new RectF();
        IconView(Context context, String kind, int tint) { super(context); this.kind = kind; this.tint = tint; }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int save = canvas.save();
            float width = getWidth() - getPaddingLeft() - getPaddingRight();
            float height = getHeight() - getPaddingTop() - getPaddingBottom();
            float scale = Math.min(Math.min(width, height), maxViewportSize) / 24f;
            canvas.translate(getPaddingLeft() + (width - scale * 24) / 2, getPaddingTop() + (height - scale * 24) / 2);
            canvas.scale(scale, scale);
            p.setColor(tint); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.65f);
            p.setStrokeJoin(Paint.Join.ROUND); p.setStrokeCap(Paint.Cap.ROUND);
            path.reset();
            switch (kind) {
                case "plus":
                    canvas.drawLine(4, 12, 20, 12, p);
                    canvas.drawLine(12, 4, 12, 20, p); break;
                case "clock":
                    canvas.drawCircle(12, 12, 9, p);
                    path.moveTo(12, 6); path.lineTo(12, 12); path.lineTo(16, 14); canvas.drawPath(path, p); break;
                case "location":
                    path.moveTo(12, 22); path.cubicTo(9, 18, 4, 13, 4, 9); path.cubicTo(4, -1, 20, -1, 20, 9); path.cubicTo(20, 13, 15, 18, 12, 22); path.close(); canvas.drawPath(path, p);
                    canvas.drawCircle(12, 9, 3, p); break;
                case "list":
                    for (int y = 6; y <= 18; y += 6) { canvas.drawCircle(4, y, .7f, p); canvas.drawLine(9, y, 21, y, p); } break;
                case "megaphone":
                    path.moveTo(3, 9); path.lineTo(9, 9); path.lineTo(20, 4); path.lineTo(20, 19); path.lineTo(9, 14); path.lineTo(3, 14); path.close(); canvas.drawPath(path, p);
                    path.reset(); path.moveTo(7, 14); path.lineTo(9, 21); path.lineTo(13, 21); path.lineTo(11, 15); canvas.drawPath(path, p); break;
                case "chevron":
                    path.moveTo(9, 5); path.lineTo(16, 12); path.lineTo(9, 19); canvas.drawPath(path, p); break;
                case "cap":
                    path.moveTo(2, 8); path.lineTo(12, 3); path.lineTo(22, 8); path.lineTo(12, 13); path.close(); canvas.drawPath(path, p);
                    path.reset(); path.moveTo(6, 11); path.lineTo(6, 16); path.quadTo(12, 21, 18, 16); path.lineTo(18, 11); canvas.drawPath(path, p);
                    canvas.drawLine(22, 8, 22, 16, p); break;
                case "import":
                    // Document with a folded corner and a downward arrow: "import a file".
                    path.moveTo(13.5f, 3); path.lineTo(7.5f, 3); path.quadTo(5, 3, 5, 5.5f);
                    path.lineTo(5, 18.5f); path.quadTo(5, 21, 7.5f, 21);
                    path.lineTo(16.5f, 21); path.quadTo(19, 21, 19, 18.5f);
                    path.lineTo(19, 8.5f); path.close();
                    canvas.drawPath(path, p);
                    path.reset(); path.moveTo(13.5f, 3); path.lineTo(13.5f, 7); path.quadTo(13.5f, 8.5f, 15, 8.5f); path.lineTo(19, 8.5f);
                    canvas.drawPath(path, p);
                    canvas.drawLine(12, 10.5f, 12, 17, p);
                    path.reset(); path.moveTo(9, 14.2f); path.lineTo(12, 17.2f); path.lineTo(15, 14.2f);
                    canvas.drawPath(path, p); break;
                case "settings": {
                    // Gear: 8 tapered teeth joined to the body, with a centre hub.
                    final float outer = 9.6f, root = 7.1f;
                    for (int i = 0; i < 8; i++) {
                        double a = Math.toRadians(i * 45 - 90);
                        double[] angles = {a - Math.toRadians(15), a - Math.toRadians(8.5), a + Math.toRadians(8.5), a + Math.toRadians(15)};
                        float[] radii = {root, outer, outer, root};
                        for (int k = 0; k < 4; k++) {
                            float x = 12 + (float) Math.cos(angles[k]) * radii[k];
                            float y = 12 + (float) Math.sin(angles[k]) * radii[k];
                            if (i == 0 && k == 0) path.moveTo(x, y); else path.lineTo(x, y);
                        }
                        gearRoot.set(12 - root, 12 - root, 12 + root, 12 + root);
                        path.arcTo(gearRoot, (float) Math.toDegrees(a + Math.toRadians(15)), 15, false);
                    }
                    path.close();
                    canvas.drawPath(path, p);
                    canvas.drawCircle(12, 12, 3f, p);
                    break;
                }
                case "sun":
                    canvas.drawCircle(12, 12, 4.2f, p);
                    for (int i = 0; i < 8; i++) { canvas.save(); canvas.rotate(i * 45, 12, 12); canvas.drawLine(12, 2.5f, 12, 4.8f, p); canvas.restore(); } break;
                case "moon":
                    path.moveTo(20, 14.5f); path.cubicTo(17, 20.5f, 8, 21, 4.5f, 15.5f); path.cubicTo(1.5f, 10.5f, 4.5f, 4, 10.5f, 3.2f);
                    path.cubicTo(7.5f, 8.5f, 12.5f, 16.5f, 20, 14.5f); path.close(); canvas.drawPath(path, p); break;
                case "grid":
                    canvas.drawRoundRect(3, 3, 21, 21, 3, 3, p); canvas.drawLine(3, 9, 21, 9, p); canvas.drawLine(3, 15, 21, 15, p);
                    canvas.drawLine(9, 3, 9, 21, p); canvas.drawLine(15, 3, 15, 21, p); break;
                case "calendar":
                    canvas.drawRoundRect(3, 5, 21, 21, 3, 3, p); canvas.drawLine(7, 3, 7, 7, p); canvas.drawLine(17, 3, 17, 7, p);
                    canvas.drawLine(3, 10, 21, 10, p); path.moveTo(8, 15); path.lineTo(11, 18); path.lineTo(17, 13); canvas.drawPath(path, p); break;
                case "profile":
                    canvas.drawCircle(12, 7, 4, p); canvas.drawArc(4, 13, 20, 26, 190, 160, false, p); break;
                case "book":
                    canvas.rotate(-10, 12, 12);
                    p.setStyle(Paint.Style.FILL); p.setColor(theme.bookFill);
                    path.moveTo(2, 7); path.quadTo(7, 5, 12, 8); path.quadTo(17, 5, 22, 7); path.lineTo(22, 20); path.quadTo(17, 18, 12, 21); path.quadTo(7, 18, 2, 20); path.close(); canvas.drawPath(path, p);
                    p.setColor(tint); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(.7f);
                    path.reset(); path.moveTo(2, 5); path.quadTo(7, 3, 12, 6); path.quadTo(17, 3, 22, 5); path.lineTo(22, 18); path.quadTo(17, 16, 12, 19); path.quadTo(7, 16, 2, 18); path.close(); canvas.drawPath(path, p);
                    canvas.drawLine(12, 6, 12, 19, p);
                    for (int j = 0; j < 3; j++) { canvas.drawLine(4, 8 + j * 3, 9, 9 + j * 3, p); canvas.drawLine(15, 9 + j * 3, 20, 8 + j * 3, p); }
                    break;
                default: break;
            }
            canvas.restoreToCount(save);
        }
    }
}
