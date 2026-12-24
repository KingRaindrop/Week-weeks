package com.weekweeks.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import java.util.Map;

/** Virtualized preview. The adapter always refers to source indices, never display or selection indices. */
@android.annotation.SuppressLint("ViewConstructor")
final class ImportReviewList extends ListView {
    interface Editor { void open(int index); }
    private final ImportFlowState flow;
    private final ImportReview model;
    private final Editor editor;
    private final SettingsDialogStyle style;
    private final String[] days;
    private final int periods;
    private final TextView totals, checks, warnings, distribution;
    private final Button details;
    private final Rows rows = new Rows();
    private final Rect frame = new Rect();
    private AlertDialog dialog;

    ImportReviewList(Context context, ImportFlowState flow, ImportReview model, int periods, Editor editor) {
        super(context);
        this.flow = flow;
        this.model = model;
        this.periods = periods;
        this.editor = editor;
        style = SettingsDialogStyle.of(context);
        days = getResources().getStringArray(R.array.main_days_short);
        setTag("import:review");
        setItemsCanFocus(true);
        setDivider(null);
        setPadding(dp(16), 0, dp(16), dp(4));
        LinearLayout header = style.body();
        header.setPadding(dp(4), 0, dp(4), dp(8));
        totals = style.caption("");
        totals.setTag("import:totals");
        totals.setTextSize(15);
        totals.setTextColor(style.colors.text);
        totals.setTypeface(AppFonts.typeface(context, Typeface.BOLD));
        totals.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        header.addView(totals);
        checks = style.caption("");
        checks.setTag("import:checks");
        checks.setPadding(0, dp(4), 0, 0);
        header.addView(checks);
        warnings = style.caption("");
        warnings.setTag("import:warnings");
        warnings.setTextColor(style.colors.error);
        warnings.setPadding(0, dp(6), 0, dp(6));
        header.addView(warnings);
        details = new Button(context);
        style.action(details, false);
        details.setOnClickListener(v -> { flow.expanded = !flow.expanded; updateDetails(); });
        header.addView(details);
        distribution = style.caption("");
        header.addView(distribution);
        TextView hint = style.caption(text(R.string.import_preview_order));
        hint.setPadding(0, dp(8), 0, 0);
        header.addView(hint);
        addHeaderView(header, null, false);
        setAdapter(rows);
        setOnScrollListener(new OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) { }
            @Override public void onScroll(AbsListView view, int first, int count, int total) {
                if (count == 0 || getChildAt(0) == null || !flow.canSubmit()) return;
                flow.anchor = first == 0 ? -1 : rows.getItem(first - 1).index;
                flow.offset = getChildAt(0).getTop() - getPaddingTop();
            }
        });
        updateSummary();
        int first = 0;
        for (int i = 0; i < rows.getCount(); i++) if (rows.getItem(i).index == flow.anchor) first = i + 1;
        setSelectionFromTop(first, flow.offset);
    }

    void opened(AlertDialog owner) { dialog = owner; updateActions(); }
    private void updateActions() {
        Button primary = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        primary.setText(model.needsPeriods() ? R.string.main_set_periods : model.plan.result.changed()
                ? R.string.main_confirm_import : R.string.action_close);
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setVisibility(model.plan.result.changed() ? VISIBLE : GONE);
    }

    static String issues(Context context, ImportFlowState flow) {
        if (flow.issues.isEmpty()) return "";
        StringBuilder detail = new StringBuilder(context.getString(R.string.import_review_rejected, flow.rejected()));
        appendIssues(detail, context, flow);
        return detail.toString();
    }

    private static void appendIssues(StringBuilder detail, Context context, ImportFlowState flow) {
        for (Map.Entry<PdfCourseParser.Issue, Integer> entry : flow.issues.entrySet()) {
            int label;
            switch (entry.getKey()) {
                case PERIOD: label = R.string.import_review_period; break;
                case WEEKDAY: label = R.string.import_review_weekday; break;
                case NAME: label = R.string.import_review_name; break;
                case WEEKS: label = R.string.import_review_weeks; break;
                case TOO_LONG: label = R.string.import_review_long; break;
                default: throw new AssertionError(entry.getKey());
            }
            detail.append("\n• ").append(context.getString(label, entry.getValue()));
        }
    }

    private String eventSummary() {
        if (!model.canCheckEvents()) return text(R.string.import_events_unreadable);
        if (model.pendingEventChecks == 0) return text(R.string.import_event_count, model.eventConflicts);
        if (model.checkedEventCourses == 0) return text(R.string.import_events_pending_periods);
        return text(R.string.import_events_partial, model.eventConflicts, model.pendingEventChecks);
    }

    private void updateSummary() {
        ImportPlanner.Result result = model.plan.result;
        String title = text(R.string.import_preview_totals, result.imported, result.updated, model.duplicates);
        if (model.allDuplicates()) title = text(R.string.import_review_current) + "\n" + title;
        if (flow.omitted > 0) title += "\n" + text(R.string.import_review_omitted, flow.omitted);
        totals.setText(title);
        if (model.hasCalendar()) {
            String pairs = getResources().getQuantityString(R.plurals.import_overlap_count,
                    model.conflicts, model.conflicts);
            checks.setText(text(R.string.import_checks, pairs, eventSummary(), model.outsideTerm, flow.rejected()));
        } else {
            checks.setText(text(R.string.import_checks_no_calendar, model.conflicts, flow.rejected(),
                    text(R.string.import_overlap_pending_calendar)));
        }
        StringBuilder notice = new StringBuilder();
        appendIssues(notice, getContext(), flow);
        if (model.limited > 0) notice.append('\n').append(text(R.string.import_review_limit, model.limited));
        if (model.needsPeriods()) notice.append('\n').append(text(R.string.main_need_more_periods_message,
                flow.sourceLabel, model.plan.decisions.size(), model.requiredPeriods, periods));
        if (model.conflicts > 0) notice.append('\n').append(text(R.string.import_overlap_explanation));
        if (model.eventConflicts > 0) notice.append('\n').append(text(R.string.import_events_kept));
        warnings.setVisibility(notice.length() == 0 ? GONE : VISIBLE);
        warnings.setText(notice.toString().trim());
        updateDetails();
    }

    private void updateDetails() {
        details.setText(text(R.string.main_preview_parsed, rows.getCount(),
                text(flow.expanded ? R.string.week_events_collapse : R.string.import_review_stats)));
        distribution.setVisibility(flow.expanded && !model.plan.decisions.isEmpty() ? VISIBLE : GONE);
        if (distribution.getVisibility() != VISIBLE) return;
        int[] byDay = new int[7], byPeriod = new int[StoredTimetableSnapshot.MAX_PERIODS + 1];
        for (ImportPlanner.Decision decision : model.plan.decisions) {
            byDay[decision.day]++;
            for (int p = decision.start; p <= decision.end; p++) byPeriod[p]++;
        }
        StringBuilder summary = new StringBuilder(text(R.string.main_preview_days)).append('\n');
        for (int i = 0; i < byDay.length; i++) if (byDay[i] > 0)
            summary.append(text(R.string.main_preview_per_day, days[i], byDay[i]));
        summary.append('\n').append(text(R.string.main_preview_periods)).append('\n');
        for (int i = 1; i < byPeriod.length; i++) if (byPeriod[i] > 0)
            summary.append(text(R.string.main_preview_per_period, i, byPeriod[i]));
        distribution.setText(summary.toString());
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return model.displayRows.size(); }
        @Override public ImportReview.Row getItem(int position) { return model.displayRows.get(position); }
        @Override public long getItemId(int position) { return getItem(position).index; }
        @Override public boolean hasStableIds() { return true; }
        @Override public View getView(int position, View recycled, ViewGroup parent) {
            Card card = recycled == null ? new Card() : (Card) recycled.getTag();
            card.bind(getItem(position));
            return card.root;
        }
    }

    private final class Card {
        final LinearLayout root = style.group();
        final CheckBox check = new CheckBox(getContext());
        final TextView action = style.caption("");
        final TextView course = style.caption("");
        final TextView warning = style.caption("");
        int index;

        Card() {
            root.setTag(this);
            root.setPadding(dp(4), dp(4), dp(10), dp(12));
            LinearLayout top = new LinearLayout(getContext());
            top.setGravity(Gravity.CENTER_VERTICAL);
            check.setButtonTintList(ColorStateList.valueOf(style.colors.accent));
            check.setGravity(Gravity.CENTER);
            check.setOnClickListener(v -> {
                if (!flow.canSubmit()) return;
                model.toggle(index);
                updateSummary();
                updateActions();
                rows.notifyDataSetChanged();
            });
            top.addView(check, new LinearLayout.LayoutParams(dp(48), dp(48)));
            action.setTextSize(14);
            top.addView(action, new LinearLayout.LayoutParams(0, -2, 1));
            TextView edit = style.caption(text(R.string.import_review_edit));
            edit.setGravity(Gravity.CENTER);
            edit.setTextColor(style.colors.accent);
            edit.setMinimumWidth(dp(48));
            edit.setMinHeight(dp(48));
            top.addView(edit);
            root.addView(top);
            course.setTextColor(style.colors.text);
            course.setTextSize(15);
            course.setPadding(dp(12), 0, 0, 0);
            root.addView(course);
            warning.setPadding(dp(12), dp(5), 0, 0);
            warning.setTextColor(style.colors.error);
            root.addView(warning);
            root.setOnClickListener(v -> { if (flow.canSubmit()) editor.open(index); });
        }

        void bind(ImportReview.Row row) {
            index = row.index;
            ParsedCourse item = row.source;
            ImportPlanner.Decision d = row.decision;
            check.setTag("import:check:" + index);
            check.setContentDescription(text(R.string.import_review_toggle, item.name));
            check.setChecked(d != null);
            boolean update = d != null && d.action == ImportPlanner.Action.UPDATE;
            action.setText(d == null ? R.string.import_review_excluded : update ? R.string.import_preview_update
                    : d.action == ImportPlanner.Action.ADD ? R.string.import_preview_add
                    : row.limited() ? R.string.import_preview_skip_limit : R.string.import_preview_skip_exists);
            action.setTextColor(row.limited() ? style.colors.error : style.colors.secondary);
            course.setTag("import:row:" + index);
            String room = d == null ? item.room : d.room, teacher = d == null ? item.teacher : d.teacher;
            String label = text(R.string.main_preview_item, index + 1, item.name, days[item.day], item.period,
                    item.endPeriod, row.missingWeeks ? text(R.string.sheet_every_week) : TimetableRules.displayWeeks(item.weeks));
            if (!TextUtils.isEmpty(room) || update) label += text(R.string.import_preview_room,
                    field(update ? d.beforeRoom : null, room, update)) + "\n";
            if (!TextUtils.isEmpty(teacher) || update) label += text(R.string.import_preview_teacher,
                    field(update ? d.beforeTeacher : null, teacher, update));
            course.setText(label.trim());
            course.setTextColor(d == null ? style.colors.secondary : style.colors.text);
            StringBuilder message = new StringBuilder();
            if (row.needsPeriods) message.append(text(R.string.main_need_more_periods_title)).append('\n');
            if (d != null && d.action == ImportPlanner.Action.ADD && row.missingWeeks)
                message.append(text(R.string.import_review_blank_weeks)).append('\n');
            if (row.outsideTerm) message.append(text(R.string.main_no_class_dates)).append('\n');
            if (row.conflicts > 0) {
                Course other = row.firstOverlap;
                message.append(text(model.hasCalendar() ? R.string.import_actual_overlap_pair : R.string.import_overlap_pair,
                        item.name, other.name, model.hasCalendar() ? ScheduleDay.label(other.actualDate) : days[item.day],
                        Math.max(item.period, other.period), Math.min(item.endPeriod, other.endPeriod)));
                if (row.conflicts > 1) message.append('\n').append(getResources().getQuantityString(
                        R.plurals.import_overlap_more, row.conflicts - 1, row.conflicts - 1));
            }
            if (row.missingEventTimes) message.append('\n').append(text(R.string.import_events_pending_periods));
            if (row.eventOverlaps != null && row.eventOverlaps.first != null) {
                ScheduleConflicts.Hit hit = row.eventOverlaps.first;
                String date = ScheduleDay.label(hit.date), start = PersonalEvent.formatTime(hit.start);
                String detail = hit.end < 0 ? text(R.string.conflict_point, date, start, hit.name)
                        : text(R.string.conflict_row, date, start + "–" + PersonalEvent.formatTime(hit.end),
                                hit.name, hit.minutes);
                message.append('\n').append(text(R.string.import_event_detail, row.eventOverlaps.count, detail));
            }
            warning.setText(message.toString().trim());
            warning.setVisibility(message.length() > 0 ? VISIBLE : GONE);
        }
    }

    private String field(String before, String after, boolean update) {
        String empty = text(R.string.import_preview_empty_field);
        String value = TextUtils.isEmpty(after) ? empty : after;
        return !update || TextUtils.equals(before, after) ? value : text(R.string.import_preview_value_change,
                TextUtils.isEmpty(before) ? empty : before, value);
    }

    @Override protected void onMeasure(int width, int height) {
        getWindowVisibleDisplayFrame(frame);
        int available = frame.height() > 0 ? frame.height() : getResources().getDisplayMetrics().heightPixels;
        int limit = Math.max(dp(48), Math.min(available * 2 / 3, available - dp(186)));
        if (MeasureSpec.getMode(height) != MeasureSpec.UNSPECIFIED) limit = Math.min(limit, MeasureSpec.getSize(height));
        super.onMeasure(width, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
    }

    private String text(int id, Object... args) { return getContext().getString(id, args); }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
}
