package com.weekweeks.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import androidx.core.widget.NestedScrollView;
import java.util.List;

/** The personal events tab, including its clock refresh and scroll restoration. */
final class MyEventsPage extends PlannerViewStyle {
    interface EventOpener { void open(PersonalEvent displayed); }

    MyEventsPage(Context context, boolean dark, PastelAccent theme) {
        super(context, dark, theme);
    }

    private static final class MineScrollState {
        int generation;
        Integer pendingPosition;
        Runnable anchorCancellation;

        void cancelAnchorRestore() {
            Runnable pending = anchorCancellation;
            anchorCancellation = null;
            if (pending != null) pending.run();
        }
    }

    /** At most one callback, only while the page is visible. Handler delays use uptime, not wall time. */
    private static final class MineScrollView extends NestedScrollView {
        private Runnable refresh;
        private long nextChangeAt = Long.MAX_VALUE;
        private boolean enabled;
        private final Runnable deadline = () -> { if (active()) refresh.run(); };
        private final BroadcastReceiver clockChanged = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) { restart(); }
        };

        MineScrollView(Context context) { super(context); }

        private boolean active() {
            return enabled && refresh != null && isAttachedToWindow() && getWindowVisibility() == VISIBLE && isShown();
        }

        void schedule(boolean showEvents, long next) {
            enabled = showEvents;
            nextChangeAt = showEvents ? next : Long.MAX_VALUE;
            removeCallbacks(deadline);
            if (active() && nextChangeAt != Long.MAX_VALUE) {
                postDelayed(deadline, Math.max(0L, nextChangeAt - System.currentTimeMillis()));
            }
        }

        private void restart() {
            if (deadline == null) return; // A visibility callback may run during super-construction.
            removeCallbacks(deadline);
            if (active()) post(deadline);
        }

        @Override public void onAttachedToWindow() {
            super.onAttachedToWindow();
            IntentFilter filter = new IntentFilter(Intent.ACTION_TIME_CHANGED);
            filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
            ContextCompat.registerReceiver(getContext(), clockChanged, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
            restart();
        }

        @Override protected void onDetachedFromWindow() {
            removeCallbacks(deadline);
            getContext().unregisterReceiver(clockChanged);
            super.onDetachedFromWindow();
        }

        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            restart();
        }

        @Override protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            restart();
        }
    }

    private interface MineRenderer { void render(EventSeries.MineRows rows); }

    /** The full-screen 「我的日程」 tab. Event sheets open above it, so it never has to be re-shown. */
    static final class Controller {
        final View view;
        private final List<PersonalEvent> events;
        private final MineScrollView scroll;
        private final Runnable refresh;
        private final View eventSection, hiddenHint;
        private final DisplayMode[] displayMode;
        private final MineScrollState scrollState;
        private android.view.ViewTreeObserver restoreObserver;
        private final android.view.ViewTreeObserver.OnGlobalLayoutListener restoreAfterLayout =
                this::applyPendingScrollPosition;

        private Controller(MineScrollView view, List<PersonalEvent> events, Runnable refresh,
                          View eventSection, View hiddenHint, DisplayMode[] displayMode, MineScrollState scrollState) {
            this.view = view;
            this.scroll = view;
            this.scroll.refresh = refresh;
            this.events = events;
            this.refresh = refresh;
            this.eventSection = eventSection;
            this.hiddenHint = hiddenHint;
            this.displayMode = displayMode;
            this.scrollState = scrollState;
            view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) { observeScrollRestore(); }
                @Override public void onViewDetachedFromWindow(View v) {
                    stopObservingScrollRestore();
                    scrollState.cancelAnchorRestore();
                }
            });
        }

        void setDisplayMode(DisplayMode mode) {
            DisplayMode nextMode = mode == null ? DisplayMode.COMBINED : mode;
            if (displayMode[0] == nextMode) return;
            displayMode[0] = nextMode;
            boolean showEvents = displayMode[0].showsEvents();
            eventSection.setVisibility(showEvents ? View.VISIBLE : View.GONE);
            hiddenHint.setVisibility(showEvents ? View.GONE : View.VISIBLE);
            refresh.run();
        }

        void setTimeRefresh(Runnable action) { scroll.refresh = action; }
        long nextChangeAt() { return scroll.nextChangeAt; }

        void setEvents(List<PersonalEvent> next) {
            events.clear();
            // Own the displayed values: callers may edit their existing event objects in place.
            if (next != null) for (PersonalEvent event : next) if (event != null) events.add(event.copy());
            refresh.run();
        }

        public int scrollPosition() {
            return scrollState.pendingPosition == null ? view.getScrollY() : scrollState.pendingPosition;
        }

        public void restoreScrollPosition(int y) {
            scrollState.pendingPosition = Math.max(0, y);
            scrollState.generation++;
            scrollState.cancelAnchorRestore();
            observeScrollRestore();
        }

        private void observeScrollRestore() {
            if (scrollState.pendingPosition == null) return;
            stopObservingScrollRestore();
            restoreObserver = view.getViewTreeObserver();
            restoreObserver.addOnGlobalLayoutListener(restoreAfterLayout);
            view.post(this::applyPendingScrollPosition);
        }

        private void applyPendingScrollPosition() {
            if (scrollState.pendingPosition == null || !view.isAttachedToWindow() || view.getHeight() == 0
                    || view.isLayoutRequested()) return;
            ViewGroup container = (ViewGroup) view;
            if (container.getChildCount() == 0 || container.getChildAt(0).isLayoutRequested()
                    || container.getChildAt(0).getHeight() == 0) return;
            int y = scrollState.pendingPosition;
            scrollState.pendingPosition = null;
            stopObservingScrollRestore();
            view.scrollTo(0, y);
        }

        private void stopObservingScrollRestore() {
            if (restoreObserver != null && restoreObserver.isAlive())
                restoreObserver.removeOnGlobalLayoutListener(restoreAfterLayout);
            restoreObserver = null;
        }
    }

    /** 「我的日程」: all personal events (upcoming first, finished ones dimmed) plus the settings entry. */
    Controller create(Runnable onAdd, EventOpener onOpen, EventOpener onDelete, Runnable onSettings) {
        List<PersonalEvent> events = new java.util.ArrayList<>();
        DisplayMode[] displayMode = {DisplayMode.COMBINED};
        EventOpener openForward = row -> { if (displayMode[0].showsEvents() && onOpen != null) onOpen.open(row); };
        EventOpener deleteForward = row -> { if (displayMode[0].showsEvents() && onDelete != null) onDelete.open(row); };
        MineScrollView scroll = new MineScrollView(context);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = column();
        body.setPadding(dp(16), 0, dp(16), dp(18));
        scroll.addView(body, new ViewGroup.LayoutParams(-1, -2));

        LinearLayout header = row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(text(s(R.string.sheet_mine_title), 23, ink, true), new LinearLayout.LayoutParams(0, -2, 1));
        body.addView(header, new LinearLayout.LayoutParams(-1, dp(52)));

        LinearLayout eventSection = column();
        body.addView(eventSection, new LinearLayout.LayoutParams(-1, -2));
        TextView hiddenHint = text(s(R.string.display_mode_mine_courses_only), 13, muted, false);
        hiddenHint.setPadding(dp(16), dp(26), dp(16), dp(26));
        hiddenHint.setBackground(round(surface, 16));
        hiddenHint.setVisibility(View.GONE);
        body.addView(hiddenHint, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout titleRow = row();
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.setPadding(dp(2), dp(4), 0, dp(8));
        TextView count = text("", 14, ink, true);
        titleRow.addView(count, new LinearLayout.LayoutParams(0, -2, 1));
        TextView add = quickChip(s(R.string.sheet_add_event_chip), v -> {
            if (displayMode[0].showsEvents() && onAdd != null) onAdd.run();
        });
        add.setContentDescription(s(R.string.sheet_add_event));
        titleRow.addView(add);
        eventSection.addView(titleRow, new LinearLayout.LayoutParams(-1, -2));
        TextView hint = text(s(R.string.sheet_mine_hint), 11, muted, false);
        hint.setPadding(dp(2), 0, 0, dp(10));
        eventSection.addView(hint);

        LinearLayout eventRows = column();
        eventSection.addView(eventRows, new LinearLayout.LayoutParams(-1, -2));
        MineScrollState scrollState = new MineScrollState();
        MineRenderer refreshRows = rows -> {
            scrollState.cancelAnchorRestore();
            int generation = ++scrollState.generation;
            int oldY = scroll.getScrollY();
            Long anchorId = null;
            int anchorOffset = 0;
            for (int i = 0; i < eventRows.getChildCount(); i++) {
                View child = eventRows.getChildAt(i);
                if (child.getTag() instanceof Long && eventSection.getTop() + eventRows.getTop() + child.getBottom() > oldY) {
                    anchorId = (Long) child.getTag();
                    anchorOffset = eventSection.getTop() + eventRows.getTop() + child.getTop() - oldY;
                    break;
                }
            }
            eventRows.removeAllViews();
            List<PersonalEvent> upcoming = rows.upcoming;
            List<PersonalEvent> past = rows.past;
            java.util.Collections.sort(upcoming, (a, b) -> Long.compare(a.startMillis(), b.startMillis()));
            java.util.Collections.sort(past, (a, b) -> Long.compare(b.startMillis(), a.startMillis()));
            String countLabel = s(R.string.sheet_mine_count, upcoming.size());
            count.setText(countLabel);
            if (events.isEmpty()) {
                TextView empty = text(s(R.string.sheet_mine_empty), 13, muted, false);
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(dp(16), dp(26), dp(16), dp(26));
                empty.setBackground(round(surface, 16));
                eventRows.addView(empty, new LinearLayout.LayoutParams(-1, -2));
            }
            for (PersonalEvent e : upcoming) eventRows.addView(mineRow(e, false, openForward, deleteForward, rows.now), mineRowParams());
            if (!past.isEmpty()) {
                TextView label = text(s(R.string.sheet_mine_past_header, past.size()), 12, muted, true);
                label.setPadding(dp(2), dp(14), 0, dp(8));
                eventRows.addView(label);
                for (PersonalEvent e : past) eventRows.addView(mineRow(e, true, openForward, deleteForward, rows.now), mineRowParams());
            }
            if (!rows.cancelled.isEmpty()) {
                TextView label = text(s(R.string.mine_cancelled_series), 12, muted, true);
                label.setPadding(dp(2), dp(14), 0, dp(8));
                eventRows.addView(label);
                for (PersonalEvent series : rows.cancelled) {
                    eventRows.addView(mineRow(series, false, openForward, deleteForward, rows.now), mineRowParams());
                }
            }
            final Long keepId = anchorId;
            final int keepOffset = anchorOffset;
            // New rows have no positions until layout. Explicit page restoration takes precedence.
            if (oldY > 0 && scrollState.pendingPosition == null && scroll.isAttachedToWindow()
                    && eventSection.getVisibility() != View.GONE) {
                android.view.ViewTreeObserver observer = scroll.getViewTreeObserver();
                class RestoreAnchor implements android.view.ViewTreeObserver.OnGlobalLayoutListener,
                        View.OnAttachStateChangeListener, Runnable {
                    private boolean cancelled;

                    @Override public void run() {
                        if (cancelled) return;
                        cancelled = true;
                        if (observer.isAlive()) observer.removeOnGlobalLayoutListener(this);
                        scroll.removeOnAttachStateChangeListener(this);
                        if (scrollState.anchorCancellation == this) scrollState.anchorCancellation = null;
                    }

                    @Override public void onGlobalLayout() {
                        if (cancelled) return;
                        if (scrollState.generation != generation || scrollState.pendingPosition != null
                                || !scroll.isAttachedToWindow() || eventSection.getVisibility() == View.GONE) {
                            run();
                            return;
                        }
                        if (scroll.getHeight() == 0 || scroll.isLayoutRequested() || body.isLayoutRequested()
                                || eventSection.isLayoutRequested() || eventRows.isLayoutRequested()) return;
                        View anchor = keepId == null ? null : eventRows.findViewWithTag(keepId);
                        if (anchor != null && (anchor.isLayoutRequested() || anchor.getHeight() == 0)) return;
                        int y = anchor == null ? oldY
                                : eventSection.getTop() + eventRows.getTop() + anchor.getTop() - keepOffset;
                        run();
                        scroll.scrollTo(0, Math.max(0, y));
                    }

                    @Override public void onViewAttachedToWindow(View v) { }
                    @Override public void onViewDetachedFromWindow(View v) { run(); }
                }
                RestoreAnchor restore = new RestoreAnchor();
                scrollState.anchorCancellation = restore;
                scroll.addOnAttachStateChangeListener(restore);
                observer.addOnGlobalLayoutListener(restore);
            }
        };
        LinearLayout settings = row();
        settings.setGravity(Gravity.CENTER_VERTICAL);
        settings.setPadding(dp(14), dp(14), dp(14), dp(14));
        settings.setBackground(ripple(surface, 16));
        TextView gear = text("⚙", 18, coral, false);
        gear.setGravity(Gravity.CENTER);
        gear.setBackground(round(lavender, 12));
        settings.addView(gear, new LinearLayout.LayoutParams(dp(38), dp(38)));
        LinearLayout texts = column();
        texts.setPadding(dp(12), 0, 0, 0);
        texts.addView(text(s(R.string.sheet_settings), 15, ink, true));
        TextView sub = text(s(R.string.sheet_settings_sub), 12, muted, false);
        sub.setPadding(0, dp(3), 0, 0);
        texts.addView(sub);
        settings.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        settings.setContentDescription(s(R.string.sheet_label_with_sub,
                s(R.string.sheet_settings), s(R.string.sheet_settings_sub)));
        settings.setOnClickListener(v -> { if (onSettings != null) onSettings.run(); });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = dp(16);
        body.addView(settings, sp);
        final String[] lastContentState = {null};
        Runnable update = () -> {
            EventSeries.MineRows rows = new EventSeries.MineRows(events, System.currentTimeMillis());
            String contentState = mineContentState(rows, displayMode[0]);
            if (!contentState.equals(lastContentState[0])) {
                lastContentState[0] = contentState;
                refreshRows.render(rows);
            }
            // A clock/zone adjustment can change the next deadline without changing today's labels.
            scroll.schedule(displayMode[0].showsEvents(), rows.nextChangeAt);
        };
        update.run();
        return new Controller(scroll, events, update, eventSection, hiddenHint, displayMode, scrollState);
    }

    /** Immutable snapshot of row text, ordering, accessibility and the event opened by a click. */
    private String mineContentState(EventSeries.MineRows rows, DisplayMode mode) {
        StringBuilder state = new StringBuilder(mode.name()).append('|');
        appendMineRows(state, rows.upcoming, rows.now);
        appendMineRows(state, rows.past, rows.now);
        for (PersonalEvent series : rows.cancelled) {
            state.append(series.id).append(',');
            appendMineField(state, series.title);
        }
        return state.toString();
    }

    private static void appendMineRows(StringBuilder state, List<PersonalEvent> events, long now) {
        state.append(events.size()).append('|');
        for (PersonalEvent event : events) {
            state.append(event.reminderExpired(now) ? '1' : '0').append(',');
            state.append(event.id).append(',').append(event.sourceDate).append(',').append(event.year).append(',').append(event.month).append(',')
                    .append(event.day).append(',').append(event.startMinutes).append(',').append(event.endMinutes)
                    .append(',').append(event.remindMinutes).append(',').append(event.showInTimetable).append('|');
            appendMineField(state, event.title);
            appendMineField(state, event.location);
            appendMineField(state, event.note);
        }
    }

    private static void appendMineField(StringBuilder target, String value) {
        if (value == null) target.append("-1:");
        else target.append(value.length()).append(':').append(value);
        target.append('|');
    }

    private LinearLayout.LayoutParams mineRowParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(7);
        return lp;
    }

    private View mineRow(PersonalEvent e, boolean past, EventOpener onOpen, EventOpener onDelete, long now) {
        LinearLayout row = column();
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        int rowFill = past ? (dark ? DarkUiPalette.RECESSED : color("#ECEEF3")) : surface;
        row.setBackground(dark
                ? rippleBordered(rowFill, 14, past ? DarkUiPalette.SUBTLE_LINE : line)
                : ripple(rowFill, 14));
        String rowTitle = nonempty(e.title, s(R.string.sheet_untitled_event));
        TextView title = text(rowTitle, 15, past ? muted : ink, true);
        title.setSingleLine(true);
        row.addView(title);
        String subtitle;
        if (e.repeat != EventSeries.ONCE) {
            // Only the management group contains series; all actual occurrences have repeat=ONCE.
            subtitle = s(R.string.mine_edit_cancelled_series);
            row.setContentDescription(s(R.string.mine_cancelled_series_desc, rowTitle));
        } else {
            String rowWhen = dateLabel(e) + " " + e.timeLabel();
            String where = e.location == null || e.location.isEmpty() ? "" : " · " + e.location;
            String remind = e.remindMinutes >= 0 && !past ? " · " + reminderStatus(e, now) : "";
            subtitle = rowWhen + where + remind + (past ? " · " + pastEventLabel(context, e) : "");
            row.setContentDescription(past
                    ? s(R.string.sheet_mine_row_desc_past, rowTitle, rowWhen, pastEventLabel(context, e))
                    : s(R.string.sheet_mine_row_desc, rowTitle, rowWhen));
        }
        TextView detail = text(subtitle, 12, past ? muted : coral, !past);
        detail.setPadding(0, dp(4), 0, 0);
        detail.setSingleLine(true);
        row.addView(detail);
        row.setTag(Long.valueOf(e.id));
        row.setOnClickListener(v -> onOpen.open(e));
        TimetableView.bindEventLongPress(row, R.string.sheet_delete_event, v -> {
            onDelete.open(e);
            return true;
        });
        return row;
    }
}
