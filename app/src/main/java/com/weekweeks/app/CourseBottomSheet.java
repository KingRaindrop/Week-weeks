package com.weekweeks.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.core.widget.NestedScrollView;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import java.util.List;
import java.util.Locale;

/**
 * Pastel-style bottom sheets for course details, editing and confirmations.
 * Presentation only: validation and persistence stay with the host through {@link Saver}.
 */
final class CourseBottomSheet extends PlannerViewStyle {
    static final class Draft {
        int day, start = 1, end = 1, color;
        boolean colorManuallySelected;
        String name = "", weeks = "", room = "", teacher = "";
    }

    static final class Detail {
        String name, dayLabel, periodLabel, time, weeks, room, teacher;
        int color;
    }

    /** Returns null when saved, otherwise a message shown inline while the sheet stays open. */
    interface Saver { String save(Draft draft); }
    interface ConflictCheck<T> { List<ScheduleConflicts.Hit> review(T value); }
    ConflictCheck<Draft> courseConflicts;
    ConflictCheck<PersonalEvent> eventConflicts;
    private <T> void reviewSave(T value,ConflictCheck<T> check,Runnable save) {
        List<ScheduleConflicts.Hit> hits = check == null ? null : check.review(value);
        if (hits == null || hits.isEmpty()) save.run();
        else confirmChoice("time_conflict", ConflictListView.title(context, hits), null,
                s(R.string.conflict_keep), s(R.string.conflict_back), false, save, hits);
    }

    /** Returns true when the course was removed. */
    interface Deleter { boolean delete(); }

    private static final int MAX_FIELD_LENGTH = TimetableRules.MAX_COURSE_FIELD_LENGTH;

    private final ModalCoordinator coordinator;
    private ManagedSheet mainDialog;
    private BottomSheetDialog confirmation;
    private String confirmationKind;
    private ConflictListView conflictList;
    private Bundle restoredConflictAnchor;
    Runnable onDismissed;
    boolean isShowing() { return mainDialog != null && mainDialog.isShowing(); }

    CourseBottomSheet(Context context, boolean dark, PastelAccent theme) {
        this(context, dark, theme, null);
    }

    CourseBottomSheet(Context context, boolean dark, PastelAccent theme, ModalCoordinator coordinator) {
        super(context, dark, theme);
        this.coordinator = coordinator;
    }

    // ---------------------------------------------------------------- details

    void showDetail(Detail detail, Runnable onEdit) {
        showDetail(detail, onEdit, null);
    }

    void showDetail(Detail detail, Runnable onEdit, Runnable onClosed) {
        BottomSheetDialog dialog = new ManagedSheet(context);
        dialog.setOnDismissListener(d -> { if (onClosed != null) onClosed.run(); });
        LinearLayout root = sheetRoot();

        LinearLayout hero = column();
        hero.setPadding(dp(18), dp(16), dp(18), dp(18));
        hero.setBackground(round(pastel(detail.color), 20));
        int badgeSurface = CoursePalette.detailBadgeSurface(pastel(detail.color), dark);
        TextView when = text(detail.dayLabel + " · " + detail.periodLabel, 12,
                CoursePalette.activeInk(badgeSurface, dark), true);
        when.setPadding(dp(10), dp(4), dp(10), dp(4));
        when.setBackground(round(badgeSurface, 12));
        hero.addView(when, new LinearLayout.LayoutParams(-2, -2));
        TextView name = text(nonempty(detail.name, s(R.string.sheet_untitled_course)), 21,
                CoursePalette.activeInk(pastel(detail.color), dark), true);
        name.setPadding(0, dp(10), 0, 0);
        hero.addView(name);
        LinearLayout.LayoutParams heroParams = new LinearLayout.LayoutParams(-1, -2);
        heroParams.setMargins(dp(18), dp(6), dp(18), dp(12));
        root.addView(hero, heroParams);

        LinearLayout info = column();
        info.setBackground(round(surface, 18));
        info.setPadding(dp(14), dp(4), dp(14), dp(4));
        infoRow(info, "clock", s(R.string.sheet_class_time), nonempty(detail.time, s(R.string.sheet_time_unset)), true);
        infoRow(info, "calendar", s(R.string.sheet_weeks),
                nonempty(TimetableRules.displayWeeks(detail.weeks), s(R.string.sheet_every_week)), true);
        infoRow(info, "pin", s(R.string.sheet_location), nonempty(detail.room, s(R.string.sheet_location_tbd)), true);
        infoRow(info, "person", s(R.string.sheet_teacher), nonempty(detail.teacher, s(R.string.sheet_not_filled)), false);
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(-1, -2);
        infoParams.setMargins(dp(18), 0, dp(18), 0);
        root.addView(info, infoParams);

        TextView hint = text(s(R.string.sheet_detail_hint), 11, muted, false);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(dp(18), dp(12), dp(18), 0);
        root.addView(hint, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout buttons = row();
        buttons.setPadding(dp(18), dp(14), dp(18), dp(18));
        TextView close = secondaryButton(s(R.string.action_close));
        close.setOnClickListener(v -> dialog.dismiss());
        TextView edit = primaryButton(s(R.string.sheet_edit_course), coral);
        edit.setOnClickListener(v -> switchSheet(dialog, onEdit));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, dp(48), 1);
        cp.rightMargin = dp(10);
        buttons.addView(close, cp);
        buttons.addView(edit, new LinearLayout.LayoutParams(0, dp(48), 2));
        root.addView(buttons, new LinearLayout.LayoutParams(-1, -2));

        present(dialog, root, true);
    }

    private TextView infoRow(LinearLayout parent, String icon, String label, String value, boolean divider) {
        LinearLayout row = row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(11), 0, dp(11));
        View badge = new View(context);
        badge.setBackground(new IconBadge(icon));
        row.addView(badge, new LinearLayout.LayoutParams(dp(34), dp(34)));
        LinearLayout texts = column();
        texts.setPadding(dp(12), 0, 0, 0);
        texts.addView(text(label, 11, muted, false));
        TextView v = text(value, 15, ink, true);
        v.setPadding(0, dp(4), 0, 0);
        texts.addView(v);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
        if (divider) {
            View d = new View(context);
            d.setBackgroundColor(line);
            LinearLayout.LayoutParams dpm = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1) / 2 + 1));
            dpm.leftMargin = dp(46);
            parent.addView(d, dpm);
        }
        return v;
    }

    // ---------------------------------------------------------------- editor

    private BottomSheetDialog activeCourseDialog;
    private Draft activeCourseDraft;
    private EditText[] activeCourseInputs;
    private NestedScrollView activeCourseScroll;
    private String activeCourseInitial;
    private View activeTemporaryRow;
    private int[] activeTemporaryCount;
    private int activeTemporaryWeek;

    /** Migrate an unsaved course from the former dialog, including its discard-check baseline. */
    static Bundle restoreClassicDraft(Bundle saved) {
        Bundle state = new Bundle();
        state.putInt("day", saved.getInt("day"));
        state.putInt("start", saved.getInt("period", 1));
        state.putInt("end", saved.getInt("end_period", 1));
        state.putInt("color", saved.getInt("color"));
        state.putBoolean("colorManuallySelected", saved.getBoolean("manual_color"));
        state.putInt("scroll", saved.getInt("scroll"));
        String[] fields = {"name", "weeks", "room", "teacher"};
        for (int i = 0; i < fields.length; i++)
            state.putString("input" + i, saved.getString(fields[i], ""));
        String[] initial = saved.getStringArray("initial_fields");
        if (initial != null && initial.length == fields.length) {
            Draft original = new Draft();
            original.day = saved.getInt("initial_day");
            // The former dialog saved zero-based spinner positions alongside one-based drafts.
            original.start = saved.getInt("initial_period") + 1;
            original.end = saved.getInt("initial_end_period") + 1;
            original.color = saved.getInt("initial_color");
            original.name = initial[0];
            original.weeks = initial[1];
            original.room = initial[2];
            original.teacher = initial[3];
            state.putString("initial", snapshot(original));
        }
        return state;
    }

    Bundle captureCourseEditorState() {
        if (activeCourseDialog == null || !activeCourseDialog.isShowing()) return null;
        readInputs(activeCourseDraft, activeCourseInputs);
        Bundle state = new Bundle();
        state.putInt("day", activeCourseDraft.day);
        state.putInt("start", activeCourseDraft.start);
        state.putInt("end", activeCourseDraft.end);
        state.putInt("color", activeCourseDraft.color);
        state.putBoolean("colorManuallySelected", activeCourseDraft.colorManuallySelected);
        state.putString("initial", activeCourseInitial);
        state.putInt("scroll", activeCourseScroll.getScrollY());
        state.putBoolean("temporary_visible", activeTemporaryRow.getVisibility() == View.VISIBLE);
        state.putInt("temporary_count", activeTemporaryCount[0]);
        state.putInt("temporary_week", activeTemporaryWeek);
        captureConfirmation(state);
        captureEditorInputs(state, activeCourseInputs);
        return state;
    }

    private static void captureEditorInputs(Bundle state, EditText[] inputs) {
        state.putInt("input_focus", -1);
        for (int i = 0; i < inputs.length; i++) {
            EditText input = inputs[i];
            state.putString("input" + i, input.getText().toString());
            state.putInt("input_selection_start_" + i, input.getSelectionStart());
            state.putInt("input_selection_end_" + i, input.getSelectionEnd());
            if (input.hasFocus()) state.putInt("input_focus", i);
        }
    }

    /** Restore parent view focus before reopening child windows; never request the keyboard. */
    private static void restoreEditorInputs(Bundle state, EditText[] inputs) {
        if (state == null) return;
        int focused = state.getInt("input_focus", -1);
        if (focused >= 0 && focused < inputs.length) inputs[focused].requestFocus();
        for (int i = 0; i < inputs.length; i++) {
            int start = state.getInt("input_selection_start_" + i, -1);
            int end = state.getInt("input_selection_end_" + i, -1);
            if (start < 0 || end < 0) continue;
            int length = inputs[i].length();
            inputs[i].setSelection(Math.min(start, length), Math.min(end, length));
        }
    }

    void showEditor(boolean editing, Draft draft, List<String> periodTimes, int[] colors, String[] colorNames,
                    int totalWeeks, int currentWeek, Saver saver, Deleter deleter) {
        showEditor(editing, draft, periodTimes, colors, colorNames, totalWeeks, currentWeek, saver, deleter, null, null);
    }

    void showEditor(boolean editing, Draft draft, List<String> periodTimes, int[] colors, String[] colorNames,
                    int totalWeeks, int currentWeek, Saver saver, Deleter deleter,
                    Bundle restoredState, Runnable onClosed) {
        // Compare the visible text for dirty checks. Rotation restores the exact draft and selection.
        String storedWeeks = draft.weeks;
        String displayedWeeks = TimetableRules.displayWeeks(storedWeeks);
        draft.weeks = displayedWeeks;
        final String baseline = snapshot(draft);
        if (restoredState != null) {
            draft.day = restoredState.getInt("day", draft.day);
            draft.start = restoredState.getInt("start", draft.start);
            draft.end = restoredState.getInt("end", draft.end);
            draft.color = restoredState.getInt("color", draft.color);
            draft.colorManuallySelected = restoredState.getBoolean("colorManuallySelected", false);
            draft.name = restoredState.getString("input0", draft.name);
            draft.weeks = restoredState.getString("input1", draft.weeks);
            draft.room = restoredState.getString("input2", draft.room);
            draft.teacher = restoredState.getString("input3", draft.teacher);
        }
        final int periods = Math.max(1, periodTimes.size());
        draft.day = clamp(draft.day, 0, 6);
        draft.start = clamp(draft.start, 1, periods);
        draft.end = clamp(Math.max(draft.end, draft.start), draft.start, periods);
        final String initial = restoredState == null ? snapshot(draft) : restoredState.getString("initial", baseline);
        final boolean[] allowClose = {false};

        final EditText[] inputs = new EditText[4];
        final BottomSheetDialog[] holder = new BottomSheetDialog[1];
        BottomSheetDialog dialog = new ManagedSheet(context) {
            @Override public void cancel() {
                readInputs(draft, inputs);
                if (allowClose[0] || snapshot(draft).equals(initial)) { super.cancel(); return; }
                confirm("discard", s(R.string.sheet_discard_course_title), s(R.string.sheet_discard_message),
                        s(R.string.action_discard_changes), true,
                        () -> { allowClose[0] = true; holder[0].cancel(); });
            }
        };
        holder[0] = dialog;
        LinearLayout root = sheetRoot();

        LinearLayout header = row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(2), dp(12), dp(8));
        TextView title = text(s(editing ? R.string.sheet_edit_course : R.string.sheet_add_course), 19, ink, true);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        View close = new View(context);
        close.setBackground(new IconBadge("close"));
        close.setContentDescription(s(R.string.action_close));
        close.setOnClickListener(v -> dialog.cancel());
        header.addView(close, new LinearLayout.LayoutParams(dp(36), dp(36)));
        root.addView(header, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout form = column();
        form.setPadding(dp(20), 0, dp(20), dp(12));
        NestedScrollView scroll = boundedScroll();
        scroll.setClipToPadding(false);
        scroll.addView(form);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, -2));

        // Name
        form.addView(sectionLabel(s(R.string.sheet_course_name), null));
        inputs[0] = input(s(R.string.sheet_course_name_hint), draft.name);
        form.addView(inputs[0], fieldParams());

        // Day
        form.addView(sectionLabel(s(R.string.sheet_weekday), null));
        LinearLayout dayRow = row();
        final TextView[] dayChips = new TextView[7];
        String[] dayChipLabels = context.getResources().getStringArray(R.array.sheet_weekday_chips);
        String[] dayNames = context.getResources().getStringArray(R.array.sheet_weekday_names);
        for (int i = 0; i < 7; i++) {
            final int day = i;
            dayChips[i] = chip(dayChipLabels[i], null);
            dayChips[i].setContentDescription(dayNames[i]);
            dayChips[i].setOnClickListener(v -> { draft.day = day; refreshChoices(dayChips, day, -1); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), 1);
            if (i < 6) lp.rightMargin = dp(6);
            dayRow.addView(dayChips[i], lp);
        }
        refreshChoices(dayChips, draft.day, -1);
        form.addView(dayRow, new LinearLayout.LayoutParams(-1, -2));

        // Periods
        TextView periodSummary = text("", 12, coral, true);
        form.addView(sectionLabel(s(R.string.sheet_periods), periodSummary));
        final TextView[] startChips = new TextView[periods];
        final TextView[] endChips = new TextView[periods];
        final Runnable[] refreshPeriods = new Runnable[1];
        refreshPeriods[0] = () -> {
            refreshChoices(startChips, draft.start - 1, -1);
            refreshChoices(endChips, draft.end - 1, draft.start - 1);
            String startClock = clock(periodTimes.get(draft.start - 1), true);
            String endClock = clock(periodTimes.get(draft.end - 1), false);
            String range = draft.end > draft.start ? draft.start + "–" + draft.end : String.valueOf(draft.start);
            periodSummary.setText(startClock.isEmpty() || endClock.isEmpty()
                    ? context.getString(R.string.period_summary, range)
                    : context.getString(R.string.period_summary_with_time, range, startClock, endClock));
        };
        form.addView(periodRow(s(R.string.sheet_period_start), true, startChips, periodTimes, index -> {
            draft.start = index + 1;
            if (draft.end < draft.start) draft.end = draft.start;
            refreshPeriods[0].run();
        }), new LinearLayout.LayoutParams(-1, -2));
        form.addView(periodRow(s(R.string.sheet_period_end), false, endChips, periodTimes, index -> {
            if (index + 1 < draft.start) return;
            draft.end = index + 1;
            refreshPeriods[0].run();
        }), new LinearLayout.LayoutParams(-1, -2));
        refreshPeriods[0].run();

        // Weeks
        form.addView(sectionLabel(s(R.string.sheet_weeks), null));
        WeekInputField weeks = new WeekInputField(context, MAX_FIELD_LENGTH);
        styleInput(weeks, s(R.string.sheet_weeks_hint), "");
        weeks.setInitialWeeks(draft.weeks);
        inputs[1] = weeks;
        form.addView(inputs[1], fieldParams());
        HorizontalScrollView weekScroll = new HorizontalScrollView(context);
        weekScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout weekChips = row();
        weekChips.setPadding(0, dp(8), 0, 0);
        weekScroll.addView(weekChips);
        // Older configurations may exceed the parser's supported range. Never insert invalid weeks.
        final int total = Math.max(1, Math.min(totalWeeks, TimetableRules.MAX_WEEK));
        final int temporaryWeek = restoredState == null ? currentWeek
                : restoredState.getInt("temporary_week", currentWeek);
        final int[] temporaryCount = {clamp(restoredState == null ? 1
                : restoredState.getInt("temporary_count", 1), 1, Math.max(1, total - temporaryWeek + 1))};
        LinearLayout tempRow = row();
        String range = "1-" + total + "周";
        weekChips.addView(quickChip(s(R.string.sheet_weeks_all_chip, total),
                v -> setText(weeks, TimetableRules.displayWeeks(range))));
        weekChips.addView(quickChip(s(R.string.sheet_odd_weeks),
                v -> setText(weeks, TimetableRules.displayWeeks(range + "单周"))));
        TextView evenWeeks = quickChip(s(R.string.sheet_even_weeks), v -> {
            if (total >= 2) setText(weeks, TimetableRules.displayWeeks(range + "双周"));
        });
        evenWeeks.setEnabled(total >= 2);
        if (total < 2) evenWeeks.setAlpha(0.5f);
        weekChips.addView(evenWeeks);
        TextView temporaryChip = quickChip(s(R.string.sheet_temporary_chip), v -> {
            if (temporaryWeek <= 0 || temporaryWeek > total) {
                android.widget.Toast.makeText(context, s(R.string.sheet_temporary_unavailable),
                        android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            tempRow.setVisibility(tempRow.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        });
        temporaryChip.setEnabled(temporaryWeek <= TimetableRules.MAX_WEEK);
        if (temporaryWeek > TimetableRules.MAX_WEEK) temporaryChip.setAlpha(0.5f);
        weekChips.addView(temporaryChip);
        form.addView(weekScroll, new LinearLayout.LayoutParams(-1, -2));
        if (temporaryWeek > TimetableRules.MAX_WEEK)
            form.addView(text(s(R.string.sheet_temporary_week_limit, TimetableRules.MAX_WEEK), 11, muted, false));
        buildTemporaryRow(tempRow, inputs[1], temporaryWeek, total, temporaryCount);
        tempRow.setVisibility(restoredState != null && restoredState.getBoolean("temporary_visible", false)
                && temporaryWeek > 0 && temporaryWeek <= total ? View.VISIBLE : View.GONE);
        form.addView(tempRow, new LinearLayout.LayoutParams(-1, -2));

        // Room + teacher
        LinearLayout pair = row();
        LinearLayout roomCol = column();
        roomCol.addView(sectionLabel(s(R.string.sheet_location), null));
        inputs[2] = input(s(R.string.sheet_room_hint), draft.room);
        roomCol.addView(inputs[2], fieldParams());
        LinearLayout teacherCol = column();
        teacherCol.addView(sectionLabel(s(R.string.sheet_teacher), null));
        inputs[3] = input(s(R.string.sheet_teacher), draft.teacher);
        teacherCol.addView(inputs[3], fieldParams());
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, -2, 1);
        half.rightMargin = dp(10);
        pair.addView(roomCol, half);
        pair.addView(teacherCol, new LinearLayout.LayoutParams(0, -2, 1));
        form.addView(pair, new LinearLayout.LayoutParams(-1, -2));

        // Colour
        form.addView(sectionLabel(s(R.string.sheet_color), null));
        form.addView(text(s(R.string.sheet_color_hint_shared), 11, muted, false));
        form.addView(text(s(R.string.sheet_color_hint_presets), 11, muted, false));
        LinearLayout colorGrid = column();
        renderSwatches(colorGrid, colors, colorNames, draft);
        form.addView(colorGrid, new LinearLayout.LayoutParams(-1, -2));

        // Delete, kept away from the save button to avoid accidental taps.
        Runnable requestDelete = editing && deleter != null ? () -> confirm("delete",
                s(R.string.sheet_delete_course_title),
                s(R.string.sheet_delete_course_message, nonempty(draft.name, s(R.string.sheet_untitled_course))),
                s(R.string.action_delete), true, () -> {
                    if (deleter.delete()) { allowClose[0] = true; dialog.dismiss(); }
                }) : null;
        if (requestDelete != null) {
            TextView delete = text(s(R.string.sheet_delete_course), 14, palette.onErrorContainer, true);
            delete.setGravity(Gravity.CENTER);
            delete.setPadding(0, dp(14), 0, dp(14));
            delete.setBackground(ripple(palette.errorContainer, 14));
            delete.setOnClickListener(v -> requestDelete.run());
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, -2);
            dlp.topMargin = dp(22);
            form.addView(delete, dlp);
        }

        // Footer
        LinearLayout footer = column();
        footer.setPadding(dp(20), dp(10), dp(20), dp(16));
        footer.setBackgroundColor(sheetBg);
        View divider = new View(context);
        divider.setBackgroundColor(line);
        root.addView(divider, new LinearLayout.LayoutParams(-1, Math.max(1, dp(1) / 2 + 1)));
        TextView error = text("", 12, danger, true);
        error.setPadding(dp(2), 0, dp(2), dp(8));
        error.setVisibility(View.GONE);
        footer.addView(error, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout buttons = row();
        TextView cancel = secondaryButton(s(R.string.action_cancel));
        cancel.setOnClickListener(v -> dialog.cancel());
        TextView save = primaryButton(s(editing ? R.string.sheet_save_changes : R.string.sheet_add_to_timetable), coral);
        save.setOnClickListener(v -> {
            readInputs(draft, inputs);
            String normalized = weeks.normalizedWeeks();
            if (normalized == null) return;
            // A localized label can be shorter than the stored expression. Preserve an unchanged
            // spelling when another field is edited, even after viewing it in another language.
            draft.weeks = displayedWeeks.equals(draft.weeks) && storedWeeks != null
                    && storedWeeks.length() <= MAX_FIELD_LENGTH ? storedWeeks : normalized;
            reviewSave(draft,courseConflicts,() -> {
            String message = saver == null ? null : saver.save(draft);
            if (message == null) {
                allowClose[0] = true;
                dialog.dismiss();
            } else {
                error.setText(message);
                error.setVisibility(View.VISIBLE);
                error.animate().translationX(dp(6)).setDuration(50).withEndAction(() ->
                        error.animate().translationX(0).setDuration(80).start()).start();
            }
            });
        });
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, dp(48), 1);
        cp.rightMargin = dp(10);
        buttons.addView(cancel, cp);
        buttons.addView(save, new LinearLayout.LayoutParams(0, dp(48), 2));
        footer.addView(buttons, new LinearLayout.LayoutParams(-1, -2));
        root.addView(footer, new LinearLayout.LayoutParams(-1, -2));

        TextWatcher clearError = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { error.setVisibility(View.GONE); }
            @Override public void afterTextChanged(Editable s) { }
        };
        for (EditText input : inputs) input.addTextChangedListener(clearError);
        activeCourseDialog = dialog;
        activeCourseDraft = draft;
        activeCourseInputs = inputs;
        activeCourseInitial = initial;
        activeCourseScroll = scroll;
        activeTemporaryRow = tempRow;
        activeTemporaryCount = temporaryCount;
        activeTemporaryWeek = temporaryWeek;
        dialog.setOnDismissListener(d -> {
            if (activeCourseDialog == dialog) {
                activeCourseDialog = null;
                activeCourseDraft = null;
                activeCourseInputs = null;
                activeCourseScroll = null;
                activeCourseInitial = null;
                activeTemporaryRow = null;
                activeTemporaryCount = null;
            }
            if (onClosed != null) onClosed.run();
        });
        present(dialog, root, false);
        restoreEditorInputs(restoredState, inputs);
        if (restoredState != null) scroll.post(() -> scroll.scrollTo(0, restoredState.getInt("scroll", 0)));
        if(restoredState!=null && "time_conflict".equals(restoredState.getString("confirmation"))) {
            restoredConflictAnchor = restoredState.getBundle("conflict_anchor");
            save.performClick();
        }
        else restoreEditorConfirmation(restoredState, dialog, requestDelete);
    }

    private interface IndexListener { void onIndex(int index); }

    private View periodRow(String label, boolean useStart, TextView[] chips, List<String> periodTimes, IndexListener listener) {
        LinearLayout row = row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(4), 0, dp(4));
        TextView name = text(label, 12, muted, true);
        row.addView(name, new LinearLayout.LayoutParams(dp(36), -2));
        HorizontalScrollView scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout list = row();
        scroll.addView(list);
        for (int i = 0; i < chips.length; i++) {
            final int index = i;
            String start = clock(periodTimes.get(i), useStart);
            chips[i] = chip(String.valueOf(i + 1), start.isEmpty() ? null : start);
            chips[i].setContentDescription(start.isEmpty()
                    ? s(R.string.sheet_period_chip_desc, label, i + 1)
                    : s(R.string.sheet_period_chip_desc_time, label, i + 1, start));
            chips[i].setOnClickListener(v -> listener.onIndex(index));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(50), dp(48));
            lp.rightMargin = dp(6);
            list.addView(chips[i], lp);
        }
        row.addView(scroll, new LinearLayout.LayoutParams(0, -2, 1));
        return row;
    }

    private void buildTemporaryRow(LinearLayout row, EditText weeks, int currentWeek, int total, int[] count) {
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(8), dp(8), dp(8));
        row.setBackground(round(lavender, 14));
        TextView label = text("", 13, ink, false);
        TextView minus = stepButton("−");
        TextView value = text("1", 15, ink, true);
        value.setGravity(Gravity.CENTER);
        TextView plus = stepButton("+");
        TextView apply = text(s(R.string.sheet_apply), 13, coral, true);
        apply.setGravity(Gravity.CENTER);
        apply.setPadding(dp(12), dp(8), dp(12), dp(8));
        Runnable refresh = () -> {
            value.setText(String.valueOf(count[0]));
            label.setText(context.getString(R.string.temporary_from_week, currentWeek));
        };
        minus.setOnClickListener(v -> { count[0] = Math.max(1, count[0] - 1); refresh.run(); });
        plus.setOnClickListener(v -> { count[0] = Math.min(Math.max(1, total - currentWeek + 1), count[0] + 1); refresh.run(); });
        apply.setOnClickListener(v -> {
            int end = Math.min(total, currentWeek + count[0] - 1);
            String expression = currentWeek == end ? currentWeek + "周" : currentWeek + "-" + end + "周";
            setText(weeks, TimetableRules.displayWeeks(expression));
            row.setVisibility(View.GONE);
        });
        refresh.run();
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(minus, new LinearLayout.LayoutParams(dp(34), dp(34)));
        row.addView(value, new LinearLayout.LayoutParams(dp(34), dp(34)));
        row.addView(plus, new LinearLayout.LayoutParams(dp(34), dp(34)));
        row.addView(text(s(R.string.sheet_week_unit), 13, ink, false));
        row.addView(apply);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        row.setLayoutParams(lp);
    }

    private void renderSwatches(LinearLayout grid, int[] colors, String[] names, Draft draft) {
        grid.removeAllViews();
        final int columns = 4;
        LinearLayout lineRow = null;
        for (int i = 0; i < colors.length; i++) {
            if (i % columns == 0) {
                lineRow = row();
                grid.addView(lineRow, new LinearLayout.LayoutParams(-1, -2));
            }
            final int value = colors[i];
            String name = names != null && i < names.length ? names[i] : s(R.string.sheet_color_fallback, i + 1);
            String hex = String.format(Locale.ROOT, "#%06X", value & 0xFFFFFF);
            boolean selected = value == draft.color;
            LinearLayout cell = column();
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(dp(4), dp(5), dp(4), dp(5));
            cell.setClickable(true);
            cell.setFocusable(true);
            cell.setSelected(selected);
            cell.setContentDescription(s(selected ? R.string.sheet_swatch_desc_selected : R.string.sheet_swatch_desc, name, hex));
            cell.setOnClickListener(v -> {
                draft.color = value;
                draft.colorManuallySelected = true;
                renderSwatches(grid, colors, names, draft);
            });
            int background = pastel(value);
            TextView swatch = text(selected ? "✓" : "", 18, CoursePalette.readableInk(background), true);
            swatch.setGravity(Gravity.CENTER);
            GradientDrawable bg = round(background, 10);
            bg.setStroke(dp(selected ? 2.5f : 1), selected ? coral : withAlpha(value, dark ? 90 : 110));
            swatch.setBackground(bg);
            swatch.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            if (dark) {
                FrameLayout swatchBox = new FrameLayout(context);
                swatchBox.addView(swatch, new FrameLayout.LayoutParams(-1, -1));
                View pigmentDot = new View(context);
                GradientDrawable dotBg = round(value | 0xFF000000, 4);
                dotBg.setStroke(Math.max(1, dp(0.8f)), Color.argb(90, 0, 0, 0));
                pigmentDot.setBackground(dotBg);
                pigmentDot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(dp(8), dp(8), Gravity.TOP | Gravity.END);
                dotLp.setMargins(0, dp(4), dp(4), 0);
                swatchBox.addView(pigmentDot, dotLp);
                cell.addView(swatchBox, new LinearLayout.LayoutParams(-1, dp(36)));
            } else {
                cell.addView(swatch, new LinearLayout.LayoutParams(-1, dp(36)));
            }
            TextView label = text(name, 11, selected && dark ? coral : ink, selected);
            label.setGravity(Gravity.CENTER);
            label.setPadding(0, dp(3), 0, 0);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            cell.addView(label, new LinearLayout.LayoutParams(-1, -2));
            if (!dark) {
                TextView code = text(hex, 9, muted, false);
                code.setGravity(Gravity.CENTER);
                code.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                cell.addView(code, new LinearLayout.LayoutParams(-1, -2));
            }
            lineRow.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        }
        if (lineRow != null) {
            for (int i = colors.length % columns; i > 0 && i < columns; i++) {
                lineRow.addView(new View(context), new LinearLayout.LayoutParams(0, 1, 1));
            }
        }
    }

    // ---------------------------------------------------------------- confirm

    private void confirm(String kind, String title, String message, String action, boolean destructive, Runnable onConfirm) {
        confirmChoice(kind, title, message, action, s(destructive ? R.string.sheet_think_again : R.string.action_cancel), destructive, onConfirm);
    }

    private void captureConfirmation(Bundle state) {
        if (confirmation != null && confirmation.isShowing()) {
            state.putString("confirmation", confirmationKind);
            if (conflictList != null) state.putBundle("conflict_anchor", conflictList.anchor());
        }
    }

    private void restoreEditorConfirmation(Bundle state, BottomSheetDialog dialog, Runnable requestDelete) {
        if (state == null || !dialog.isShowing()) return;
        String kind = state.getString("confirmation", "");
        if ("discard".equals(kind)) dialog.cancel();
        else if ("delete".equals(kind) && requestDelete != null) requestDelete.run();
    }

    private BottomSheetDialog confirmChoice(String kind, String title, String message, String action, String cancelLabel,
                                            boolean destructive, Runnable onConfirm) {
        return confirmChoice(kind, title, message, action, cancelLabel, destructive, onConfirm, null);
    }

    private BottomSheetDialog confirmChoice(String kind, String title, String message, String action, String cancelLabel,
                                            boolean destructive, Runnable onConfirm, List<ScheduleConflicts.Hit> hits) {
        if (confirmation != null && confirmation.isShowing()) return confirmation;
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        confirmation = dialog;
        confirmationKind = kind;
        dialog.setOnDismissListener(d -> {
            if (confirmation == dialog) { confirmation = null; confirmationKind = null; conflictList = null; }
        });
        LinearLayout root = sheetRoot();
        LinearLayout body = column();
        body.setPadding(dp(22), dp(4), dp(22), 0);
        body.addView(text(title, 18, ink, true));
        if (hits != null) {
            root.addView(body);
            conflictList = new ConflictListView(context, hits, muted, restoredConflictAnchor);
            restoredConflictAnchor = null;
            root.addView(conflictList, new LinearLayout.LayoutParams(-1, -2));
        } else {
            TextView msg = text(message, 14, muted, false);
            msg.setPadding(0, dp(10), 0, 0);
            msg.setLineSpacing(dp(3), 1f);
            body.addView(msg);
            NestedScrollView reviewScroll = boundedScroll();
            reviewScroll.addView(body);
            root.addView(reviewScroll, new LinearLayout.LayoutParams(-1, -2));
        }
        LinearLayout buttons = row();
        buttons.setPadding(dp(22), dp(20), dp(22), dp(18));
        TextView cancel = secondaryButton(cancelLabel);
        cancel.setOnClickListener(v -> dialog.dismiss());
        TextView ok = primaryButton(action, destructive ? danger : coral);
        ok.setOnClickListener(v -> {
            if (!dialog.isShowing()) return;
            dialog.dismiss();
            onConfirm.run();
        });
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, dp(48), 1);
        cp.rightMargin = dp(10);
        buttons.addView(cancel, cp);
        buttons.addView(ok, new LinearLayout.LayoutParams(0, dp(48), 1));
        root.addView(buttons, new LinearLayout.LayoutParams(-1, -2));
        present(dialog, root, true);
        return dialog;
    }

    // ---------------------------------------------------------------- import

    /** File import and editable list-style text import share the same review flow. */
    void showImportChooser(Runnable onPdf, Runnable onPaste) {
        BottomSheetDialog dialog = new ManagedSheet(context);
        LinearLayout root = sheetRoot();
        LinearLayout body = column();
        body.setPadding(dp(18), dp(2), dp(18), dp(18));
        TextView title = text(s(R.string.sheet_import_title), 20, ink, true);
        title.setPadding(dp(4), 0, 0, dp(12));
        body.addView(title);
        body.addView(importOption("import", s(R.string.import_file_cta), s(R.string.sheet_import_file_sub), () -> {
            switchSheet(dialog, onPdf);
        }), fieldParams());
        View gap = new View(context);
        body.addView(gap, new LinearLayout.LayoutParams(-1, dp(10)));
        body.addView(importOption("paste", s(R.string.sheet_paste_title), s(R.string.sheet_import_paste_sub), () -> {
            switchSheet(dialog, onPaste);
        }), fieldParams());
        root.addView(body, new LinearLayout.LayoutParams(-1, -2));
        present(dialog, root, true);
    }

    private View importOption(String icon, String label, String sub, Runnable action) {
        LinearLayout row = row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(14), dp(14), dp(14));
        row.setBackground(ripple(surface, 18));
        TextView badge = new TextView(context);
        badge.setBackground(round(lavender, 13));
        badge.setGravity(Gravity.CENTER);
        badge.setText(s("import".equals(icon) ? R.string.sheet_file_badge : R.string.sheet_text_badge));
        badge.setTextColor(coral);
        badge.setTextSize(12);
        badge.setTypeface(AppFonts.typeface(context, Typeface.BOLD));
        row.addView(badge, new LinearLayout.LayoutParams(dp(42), dp(42)));
        LinearLayout texts = column();
        texts.setPadding(dp(12), 0, 0, 0);
        texts.addView(text(label, 15, ink, true));
        TextView desc = text(sub, 12, muted, false);
        desc.setPadding(0, dp(3), 0, 0);
        texts.addView(desc);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        row.setContentDescription(s(R.string.sheet_label_with_sub, label, sub));
        row.setOnClickListener(v -> action.run());
        return row;
    }

    /** Returns null when the pasted text was accepted (dialog closes), otherwise an inline error. */
    interface TextImporter { String submit(String text); }

    private BottomSheetDialog activePasteDialog;
    private EditText activePasteInput;
    private NestedScrollView activePasteScroll;

    Bundle capturePasteImportState() {
        if (activePasteDialog == null || !activePasteDialog.isShowing()) return null;
        Bundle state = new Bundle();
        state.putString("text", activePasteInput.getText().toString());
        state.putInt("selectionStart", activePasteInput.getSelectionStart());
        state.putInt("selectionEnd", activePasteInput.getSelectionEnd());
        state.putInt("scroll", activePasteScroll.getScrollY());
        captureConfirmation(state);
        return state;
    }

    void showPasteImport(String formatHint, String example, TextImporter importer) {
        showPasteImport(formatHint, example, importer, null, null, null);
    }

    /** {@code onAccepted} opens the review window only after this sheet has fully closed. */
    void showPasteImport(String formatHint, String example, TextImporter importer,
                         Bundle restoredState, Runnable onClosed, Runnable onAccepted) {
        SettingsDialogStyle style = SettingsDialogStyle.of(context);
        UiSemanticPalette colors = style.colors;
        final EditText[] inputHolder = new EditText[1];
        final boolean[] allowClose = {false};
        final BottomSheetDialog[] holder = new BottomSheetDialog[1];
        BottomSheetDialog dialog = new ManagedSheet(context) {
            @Override public void cancel() {
                // Back / outside tap must not silently discard a pasted timetable.
                String typed = inputHolder[0] == null ? "" : inputHolder[0].getText().toString().trim();
                if (allowClose[0] || typed.isEmpty()) { super.cancel(); return; }
                confirm("discard", s(R.string.sheet_discard_paste_title), s(R.string.sheet_discard_paste_message),
                        s(R.string.sheet_discard), true,
                        () -> { allowClose[0] = true; holder[0].cancel(); });
            }
        };
        holder[0] = dialog;
        LinearLayout root = sheetRoot();
        GradientDrawable background = new GradientDrawable();
        background.setColor(colors.background);
        float corner = dp(26);
        background.setCornerRadii(new float[]{corner, corner, corner, corner, 0, 0, 0, 0});
        root.setBackground(background);
        root.getChildAt(0).setBackground(round(colors.divider, 3));
        NestedScrollView scroll = boundedScroll();
        LinearLayout body = style.body();
        scroll.addView(body);

        TextView title = text(s(R.string.sheet_paste_title), 22, colors.text, true);
        androidx.core.view.ViewCompat.setAccessibilityHeading(title, true);
        body.addView(title);
        TextView intro = style.caption(s(R.string.sheet_paste_intro));
        intro.setPadding(0, dp(8), 0, 0);
        intro.setLineSpacing(dp(2), 1f);
        body.addView(intro);

        LinearLayout guidance = style.group();
        LinearLayout.LayoutParams guidanceParams = new LinearLayout.LayoutParams(-1, -2);
        guidanceParams.topMargin = dp(12);
        body.addView(guidance, guidanceParams);
        TextView format = style.caption(formatHint);
        format.setPadding(dp(12), dp(10), dp(12), dp(10));
        format.setBackground(round(colors.inset, 12));
        guidance.addView(format, new LinearLayout.LayoutParams(-1, -2));

        guidance.addView(style.heading(s(R.string.sheet_example)));
        TextView exampleView = text(example, 13, colors.text, false);
        exampleView.setTypeface(Typeface.MONOSPACE);
        exampleView.setTextIsSelectable(true);
        exampleView.setLineSpacing(dp(3), 1f);
        exampleView.setPadding(dp(12), dp(10), dp(12), dp(10));
        exampleView.setBackground(round(colors.inset, 12));
        guidance.addView(exampleView, new LinearLayout.LayoutParams(-1, -2));
        TextView rules = style.caption(s(R.string.sheet_paste_rules));
        rules.setLineSpacing(dp(2), 1f);
        rules.setPadding(0, dp(8), 0, 0);
        guidance.addView(rules);

        LinearLayout inputGroup = style.group();
        LinearLayout.LayoutParams inputGroupParams = new LinearLayout.LayoutParams(-1, -2);
        inputGroupParams.topMargin = dp(12);
        body.addView(inputGroup, inputGroupParams);
        inputGroup.addView(style.heading(s(R.string.sheet_your_timetable)));

        TextView error = style.caption("");
        error.setTextColor(colors.error);
        error.setPadding(dp(16), dp(6), dp(16), 0);
        error.setVisibility(View.GONE);
        error.setMaxLines(6);
        error.setEllipsize(TextUtils.TruncateAt.END);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        PasteImportField input = new PasteImportField(context, () -> error.post(() -> {
            error.setText(s(R.string.sheet_paste_too_long, TextTimetableParser.MAX_TEXT_CHARS));
            error.setVisibility(View.VISIBLE);
        }));
        styleInput(input, s(R.string.sheet_paste_input_hint), "");
        style.field(input);
        input.setSingleLine(false);
        input.setMinLines(6);
        input.setMaxLines(14);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setContentDescription(s(R.string.sheet_paste_input_desc));
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable editable) { error.setVisibility(View.GONE); }
        });
        inputHolder[0] = input;
        if (restoredState != null) {
            input.setText(restoredState.getString("text", ""));
            int length = input.length();
            input.setSelection(clamp(restoredState.getInt("selectionStart", length), 0, length),
                    clamp(restoredState.getInt("selectionEnd", length), 0, length));
        }
        inputGroup.addView(input, new LinearLayout.LayoutParams(-1, -2));

        android.widget.Button useExample = new android.widget.Button(context);
        useExample.setText(R.string.sheet_use_example);
        useExample.setOnClickListener(v -> setText(input, example));
        android.widget.Button paste = new android.widget.Button(context);
        paste.setText(R.string.sheet_paste_clipboard);
        paste.setOnClickListener(v -> input.pasteClipboard(true));
        android.widget.Button copyExample = new android.widget.Button(context);
        copyExample.setText(R.string.sheet_copy_example);
        copyExample.setOnClickListener(v -> {
            android.content.ClipboardManager clipboard =
                    (android.content.ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText(s(R.string.sheet_clip_label), example));
                android.widget.Toast.makeText(context, s(R.string.sheet_example_copied), android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout chips = row();
        chips.setPadding(0, dp(10), 0, 0);
        for (android.widget.Button action : new android.widget.Button[]{paste, useExample, copyExample}) {
            style.action(action, false);
            LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(-2, -2);
            actionParams.rightMargin = dp(8);
            chips.addView(action, actionParams);
        }
        HorizontalScrollView chipScroll = new HorizontalScrollView(context);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.addView(chips);
        inputGroup.addView(chipScroll, new LinearLayout.LayoutParams(-1, -2));

        root.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        root.addView(error, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout buttons = row();
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        buttons.setPadding(dp(16), dp(10), dp(16), dp(16));
        android.widget.Button cancel = new android.widget.Button(context);
        cancel.setText(R.string.action_cancel);
        style.action(cancel, false);
        cancel.setOnClickListener(v -> dialog.cancel());
        android.widget.Button submit = new android.widget.Button(context);
        submit.setText(R.string.sheet_recognize);
        style.action(submit, true);
        submit.setOnClickListener(v -> {
            if (allowClose[0]) return; // accepted: do not replace the saveable review during closing animation
            String message = importer.submit(input.getText().toString());
            if (message == null) {
                allowClose[0] = true;
                if (onAccepted != null) switchSheet(dialog, onAccepted);
                else dialog.dismiss();
            } else {
                error.setText(message);
                error.setVisibility(View.VISIBLE);
            }
        });
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, -2, 1);
        cp.rightMargin = dp(10);
        buttons.addView(cancel, cp);
        buttons.addView(submit, new LinearLayout.LayoutParams(0, -2, 2));
        root.addView(buttons, new LinearLayout.LayoutParams(-1, -2));
        activePasteDialog = dialog;
        activePasteInput = input;
        activePasteScroll = scroll;
        dialog.setOnDismissListener(d -> {
            if (activePasteDialog == dialog) {
                activePasteDialog = null;
                activePasteInput = null;
                activePasteScroll = null;
            }
            if (onClosed != null) onClosed.run();
        });
        present(dialog, root, false);
        if (dialog.getWindow() != null) dialog.getWindow().setNavigationBarColor(colors.background);
        if (restoredState != null) scroll.post(() -> scroll.scrollTo(0, restoredState.getInt("scroll", 0)));
        restoreEditorConfirmation(restoredState, dialog, null);
    }

    // ---------------------------------------------------------------- personal events

    /** Returns null when saved, otherwise an inline message. */
    interface EventSaver { String save(PersonalEvent event); }


    private static final int[] REMIND_PRESETS = {PersonalEvent.NO_REMINDER, 0, 10, 30, 60, 1440};

    private BottomSheetDialog activeEventDialog;
    private android.app.DatePickerDialog activeEventDatePicker;
    private boolean pickingUntil, conflictNoReminder;
    private BottomSheetDialog activeReminderConfirmation;
    private EditText[] activeEventInputs;
    private NestedScrollView activeEventScroll;
    private PersonalEvent activeEventDraft;
    private boolean[] activeCustomReminder;
    private String activeEventInitial;

    /** Raw UI state, including invalid/empty input. The host owns editing mode and original id. */
    Bundle captureEventEditorState() {
        if (activeEventDialog == null || !activeEventDialog.isShowing()) return null;
        Bundle state = new Bundle();
        state.putInt("year", activeEventDraft.year);
        state.putInt("month", activeEventDraft.month);
        state.putInt("day", activeEventDraft.day);
        state.putInt("remind", activeEventDraft.remindMinutes);
        state.putInt("repeat",activeEventDraft.repeat); state.putInt("weekdays",activeEventDraft.weekdays);
        state.putInt("until",activeEventDraft.until); state.putBoolean("picking_until",pickingUntil);
        state.putBoolean("showInTimetable", activeEventDraft.showInTimetable);
        state.putBoolean("custom", activeCustomReminder[0]);
        state.putString("initial", activeEventInitial);
        state.putInt("scroll", activeEventScroll.getScrollY());
        captureConfirmation(state);
        if (activeEventDatePicker != null && activeEventDatePicker.isShowing())
            state.putBundle("date_picker", activeEventDatePicker.onSaveInstanceState());
        state.putBoolean("conflict_no_reminder",conflictNoReminder);
        captureEditorInputs(state, activeEventInputs);
        return state;
    }

    void showEventDetail(PersonalEvent event, long now, Runnable onEdit) {
        showEventDetail(event, now, onEdit, null);
    }

    private BottomSheetDialog activeDetailDialog;
    private NestedScrollView activeDetailScroll;

    Bundle captureEventDetailState() {
        if (activeDetailDialog == null || !activeDetailDialog.isShowing()) return null;
        Bundle state = new Bundle();
        state.putInt("scroll", activeDetailScroll.getScrollY());
        return state;
    }

    /** onBack runs only on closing/cancelling, not when navigating forward to edit. */
    void showEventDetail(PersonalEvent event, long now, Runnable onEdit, Runnable onBack) {
        showEventDetail(event, now, onEdit, onBack, null);
    }

    void showEventDetail(PersonalEvent event, long now, Runnable onEdit, Runnable onBack, Bundle restoredState) {
        BottomSheetDialog dialog = new ManagedSheet(context);
        final boolean[] forward = {false};
        LinearLayout root = sheetRoot();
        NestedScrollView scroll = boundedScroll();
        LinearLayout body = column();
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout hero = column();
        hero.setPadding(dp(18), dp(16), dp(18), dp(18));
        TextView when = text("", 12, coral, true);
        hero.addView(when);
        TextView name = text(nonempty(event.title, s(R.string.sheet_untitled_event)), 21, ink, true);
        name.setPadding(0, dp(10), 0, 0);
        hero.addView(name);
        LinearLayout.LayoutParams heroParams = new LinearLayout.LayoutParams(-1, -2);
        heroParams.setMargins(dp(18), dp(6), dp(18), dp(12));
        body.addView(hero, heroParams);
        LinearLayout info = column();
        info.setBackground(round(surface, 18));
        info.setPadding(dp(14), dp(4), dp(14), dp(4));
        infoRow(info, "clock", s(R.string.sheet_time), event.timeLabel(), true);
        if(event.sourceDate!=0 || event.repeat!=0) infoRow(info,"calendar",s(R.string.repeat_title),s(R.string.repeat_scope_label),true);
        infoRow(info, "pin", s(R.string.sheet_location), nonempty(event.location, s(R.string.sheet_not_filled)), true);
        TextView reminder = infoRow(info, "calendar", s(R.string.sheet_reminder), reminderStatus(event, now), true);
        infoRow(info, "person", s(R.string.sheet_note), nonempty(event.note, s(R.string.sheet_none)), false);
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(-1, -2);
        infoParams.setMargins(dp(18), 0, dp(18), 0);
        body.addView(info, infoParams);

        LinearLayout buttons = row();
        buttons.setPadding(dp(18), dp(16), dp(18), dp(18));
        TextView close = secondaryButton(s(R.string.action_close));
        close.setOnClickListener(v -> dialog.dismiss());
        TextView edit = primaryButton(s(R.string.sheet_edit_event), coral);
        edit.setOnClickListener(v -> { forward[0] = true; switchSheet(dialog, onEdit); });
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, dp(48), 1);
        cp.rightMargin = dp(10);
        buttons.addView(close, cp);
        buttons.addView(edit, new LinearLayout.LayoutParams(0, dp(48), 2));
        root.addView(buttons, new LinearLayout.LayoutParams(-1, -2));
        final boolean[] lastPast = {event.isPast(now)};
        final boolean[] lastExpired = {event.reminderExpired(now)};
        Runnable refresh = () -> {
            boolean past = event.isPast(System.currentTimeMillis());
            lastPast[0] = past;
            lastExpired[0] = event.reminderExpired(System.currentTimeMillis());
            reminder.setText(reminderStatus(event, System.currentTimeMillis()));
            hero.setBackground(round(past ? line : lavender, 20));
            when.setTextColor(past ? muted : coral);
            String whenLabel = dateLabel(event) + " · " + event.timeLabel() + (past ? " · " + pastEventLabel(context, event) : "");
            when.setText(whenLabel);
        };
        refresh.run();
        Runnable ticker = new Runnable() {
            @Override public void run() {
                if (!dialog.isShowing()) return;
                long current = System.currentTimeMillis();
                if (lastPast[0] != event.isPast(current) || lastExpired[0] != event.reminderExpired(current)) refresh.run();
                root.postDelayed(this, 1000);
            }
        };
        dialog.setOnDismissListener(d -> {
            root.removeCallbacks(ticker);
            if (activeDetailDialog == dialog) { activeDetailDialog = null; activeDetailScroll = null; }
            if (!forward[0] && onBack != null) onBack.run();
        });
        cancelOnDetach(root, ticker);
        activeDetailDialog = dialog;
        activeDetailScroll = scroll;
        present(dialog, root, true);
        root.post(ticker);
        if (restoredState != null) scroll.post(() -> scroll.scrollTo(0, restoredState.getInt("scroll", 0)));
    }

    void showEventEditor(boolean editing, PersonalEvent draft, EventSaver saver, Deleter deleter) {
        showEventEditor(editing, draft, saver, deleter, null, null);
    }

    /** restoredState is from captureEventEditorState(); onClosed runs after every actual dismissal. */
    void showEventEditor(boolean editing, PersonalEvent draft, EventSaver saver, Deleter deleter,
                         Bundle restoredState, Runnable onClosed) {
        // Delete targets the saved item, not a temporarily changed recurrence in the editor.
        boolean wholeSeries = draft.sourceDate == 0 && draft.repeat != EventSeries.ONCE;
        if (restoredState != null) {
            draft.year = restoredState.getInt("year", draft.year);
            draft.month = restoredState.getInt("month", draft.month);
            draft.day = restoredState.getInt("day", draft.day);
            draft.remindMinutes = restoredState.getInt("remind", draft.remindMinutes);
            draft.repeat=restoredState.getInt("repeat",draft.repeat); draft.weekdays=restoredState.getInt("weekdays",draft.weekdays);
            draft.until=restoredState.getInt("until",draft.until);
            draft.showInTimetable = restoredState.getBoolean("showInTimetable", draft.showInTimetable);
        }
        final EditText[] inputs = new EditText[6]; // title, start, end, location, note, custom minutes
        boolean presetReminder = false;
        for (int value : REMIND_PRESETS) presetReminder |= value == draft.remindMinutes;
        final boolean[] customReminder = {restoredState != null
                ? restoredState.getBoolean("custom", !presetReminder) : !presetReminder};
        final boolean[] changingReminder = {false};
        final boolean[] allowClose = {false};
        final BottomSheetDialog[] holder = new BottomSheetDialog[1];
        final String[] initial = {null};
        BottomSheetDialog dialog = new ManagedSheet(context) {
            @Override public void cancel() {
                if (allowClose[0] || eventSnapshot(inputs, draft, customReminder[0]).equals(initial[0])) { super.cancel(); return; }
                confirm("discard", s(R.string.sheet_discard_event_title), s(R.string.sheet_discard_message),
                        s(R.string.action_discard_changes), true,
                        () -> { allowClose[0] = true; holder[0].cancel(); });
            }
        };
        holder[0] = dialog;
        dialog.setOnDismissListener(d -> {
            closeEventDatePicker();
            if (activeReminderConfirmation != null) {
                activeReminderConfirmation.dismiss();
                activeReminderConfirmation = null;
            }
            if (activeEventDialog == dialog) {
                activeEventDialog = null;
                activeEventInputs = null;
                activeEventScroll = null;
                activeEventDraft = null;
                activeCustomReminder = null;
                activeEventInitial = null;
            }
            if (onClosed != null) onClosed.run();
        });
        LinearLayout root = sheetRoot();

        LinearLayout header = row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(2), dp(12), dp(8));
        header.addView(text(s(editing ? R.string.sheet_edit_event : R.string.sheet_add_event), 19, ink, true), new LinearLayout.LayoutParams(0, -2, 1));
        View close = new View(context);
        close.setBackground(new IconBadge("close"));
        close.setContentDescription(s(R.string.action_close));
        close.setOnClickListener(v -> dialog.cancel());
        header.addView(close, new LinearLayout.LayoutParams(dp(36), dp(36)));
        root.addView(header, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout form = column();
        form.setPadding(dp(20), 0, dp(20), dp(12));
        NestedScrollView scroll = boundedScroll();
        scroll.setClipToPadding(false);
        scroll.addView(form);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, -2));

        form.addView(sectionLabel(s(R.string.sheet_event), null));
        inputs[0] = input(s(R.string.sheet_event_title_hint), draft.title);
        inputs[0].setFilters(new InputFilter[]{new InputFilter.LengthFilter(PersonalEvent.MAX_TITLE)});
        form.addView(inputs[0], fieldParams());

        // Date: quick chips plus the system date picker for any other day.
        TextView dateValue = text("", 12, coral, true);
        form.addView(sectionLabel(s(R.string.sheet_date), dateValue));
        LinearLayout dateRow = row();
        final TextView[] dateChips = new TextView[4];
        String[] dateNames = {s(R.string.sheet_today), s(R.string.sheet_tomorrow),
                s(R.string.sheet_day_after_tomorrow), s(R.string.sheet_pick_date)};
        final Runnable[] refreshDate = new Runnable[1];
        refreshDate[0] = () -> {
            dateValue.setText(dateLabel(draft));
            refreshChoices(dateChips, EventEditorState.quickDateIndex(draft, ScheduleDay.at(System.currentTimeMillis())), -1);
        };
        for (int i = 0; i < dateChips.length; i++) {
            final int index = i;
            dateChips[i] = chip(dateNames[i], null);
            dateChips[i].setOnClickListener(v -> {
                if (index < 3) {
                    ScheduleDay.set(draft, ScheduleDay.shift(ScheduleDay.at(System.currentTimeMillis()), index));
                    refreshDate[0].run();
                } else {
                    showEventDatePicker(draft, refreshDate[0], null);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), i == 3 ? 1.6f : 1f);
            if (i < 3) lp.rightMargin = dp(6);
            dateRow.addView(dateChips[i], lp);
        }
        form.addView(dateRow, new LinearLayout.LayoutParams(-1, -2));
        refreshDate[0].run();

        Runnable refreshRepeat=draft.sourceDate==0 ? repeatControls(form,draft) : () -> { };
        if(draft.sourceDate!=0) form.addView(text(s(R.string.scope_once,ScheduleDay.label(draft.sourceDate)),13,coral,true));

        // Time
        LinearLayout timePair = row();
        LinearLayout startCol = column();
        startCol.addView(sectionLabel(s(R.string.sheet_start_time), null));
        inputs[1] = input(s(R.string.sheet_start_time_hint), PersonalEvent.formatTime(draft.startMinutes));
        inputs[1].setTag("event:start");
        inputs[1].setInputType(android.text.InputType.TYPE_CLASS_DATETIME | android.text.InputType.TYPE_DATETIME_VARIATION_TIME);
        startCol.addView(inputs[1], fieldParams());
        LinearLayout endCol = column();
        endCol.addView(sectionLabel(s(R.string.sheet_end_time_optional), null));
        inputs[2] = input(s(R.string.sheet_end_time_hint), PersonalEvent.formatTime(draft.endMinutes));
        inputs[2].setTag("event:end");
        inputs[2].setInputType(android.text.InputType.TYPE_CLASS_DATETIME | android.text.InputType.TYPE_DATETIME_VARIATION_TIME);
        endCol.addView(inputs[2], fieldParams());
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, -2, 1);
        half.rightMargin = dp(10);
        timePair.addView(startCol, half);
        timePair.addView(endCol, new LinearLayout.LayoutParams(0, -2, 1));
        form.addView(timePair, new LinearLayout.LayoutParams(-1, -2));
        TextView timeFeedback = text("", 12, muted, false);
        timeFeedback.setTag("event:time-feedback");
        timeFeedback.setPadding(dp(12), dp(10), dp(12), dp(10));
        timeFeedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout.LayoutParams feedbackParams = new LinearLayout.LayoutParams(-1, -2);
        feedbackParams.topMargin = dp(8);
        form.addView(timeFeedback, feedbackParams);
        TextWatcher timeWatcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                updateEventTimeFeedback(inputs[1], inputs[2], timeFeedback);
            }
        };
        inputs[1].addTextChangedListener(timeWatcher);
        inputs[2].addTextChangedListener(timeWatcher);

        form.addView(sectionLabel(s(R.string.sheet_location_optional), null));
        inputs[3] = input(s(R.string.sheet_event_location_hint), draft.location);
        inputs[3].setFilters(new InputFilter[]{new InputFilter.LengthFilter(PersonalEvent.MAX_LOCATION)});
        form.addView(inputs[3], fieldParams());

        form.addView(sectionLabel(s(R.string.sheet_note_optional), null));
        inputs[4] = input(s(R.string.sheet_note_hint), draft.note);
        inputs[4].setSingleLine(false);
        inputs[4].setMinLines(2);
        inputs[4].setMaxLines(5);
        inputs[4].setGravity(Gravity.TOP | Gravity.START);
        inputs[4].setFilters(new InputFilter[]{new InputFilter.LengthFilter(PersonalEvent.MAX_NOTE)});
        form.addView(inputs[4], fieldParams());

        com.google.android.material.switchmaterial.SwitchMaterial showInTimetable =
                new com.google.android.material.switchmaterial.SwitchMaterial(context);
        showInTimetable.setUseMaterialThemeColors(false);
        styleSwitch(showInTimetable);
        showInTimetable.setText(s(R.string.event_show_in_timetable));
        showInTimetable.setTextColor(ink);
        showInTimetable.setTextSize(14);
        showInTimetable.setPadding(dp(2), dp(12), 0, dp(8));
        showInTimetable.setChecked(draft.showInTimetable);
        showInTimetable.setOnCheckedChangeListener((button, checked) -> draft.showInTimetable = checked);
        form.addView(showInTimetable, new LinearLayout.LayoutParams(-1, -2));
        TextView visibilityHint = text(s(R.string.event_show_in_timetable_hint), 11, muted, false);
        visibilityHint.setPadding(dp(2), 0, 0, dp(8));
        form.addView(visibilityHint);

        // Reminder: presets, or any N minutes typed by the user.
        TextView remindMode = text("", 11, coral, true);
        form.addView(sectionLabel(s(R.string.sheet_reminder), remindMode));
        HorizontalScrollView remindScroll = new HorizontalScrollView(context);
        remindScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout remindRow = row();
        remindScroll.addView(remindRow);
        final TextView[] remindChips = new TextView[REMIND_PRESETS.length];
        LinearLayout customRow = row();
        customRow.setGravity(Gravity.CENTER_VERTICAL);
        customRow.setPadding(0, dp(8), 0, 0);
        customRow.addView(text(s(R.string.sheet_custom_before), 13, ink, false));
        inputs[5] = input("N", "");
        inputs[5].setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        inputs[5].setGravity(Gravity.CENTER);
        inputs[5].setFilters(new InputFilter[]{new InputFilter.LengthFilter(5)});
        inputs[5].setContentDescription(s(R.string.sheet_custom_minutes_desc));
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(dp(86), -2);
        np.setMargins(dp(8), 0, dp(8), 0);
        customRow.addView(inputs[5], np);
        customRow.addView(text(s(R.string.sheet_minutes_unit), 13, ink, false));
        final Runnable[] refreshRemind = new Runnable[1];
        refreshRemind[0] = () -> {
            int selected = -1;
            if (!customReminder[0]) {
                for (int i = 0; i < REMIND_PRESETS.length; i++) if (REMIND_PRESETS[i] == draft.remindMinutes) selected = i;
            }
            refreshChoices(remindChips, selected, -1);
            remindMode.setText(customReminder[0]
                    ? s(inputs[5].getText().toString().trim().isEmpty() ? R.string.sheet_custom_pending : R.string.sheet_custom_reminder)
                    : PersonalEvent.remindLabel(draft.remindMinutes));
            customRow.setSelected(customReminder[0]);
        };
        for (int i = 0; i < REMIND_PRESETS.length; i++) {
            final int value = REMIND_PRESETS[i];
            String label = value == PersonalEvent.NO_REMINDER ? s(R.string.sheet_remind_none)
                    : value == 0 ? s(R.string.sheet_remind_at_start)
                    : value >= 1440 ? context.getResources().getQuantityString(R.plurals.sheet_remind_days, value / 1440, value / 1440)
                    : value >= 60 ? context.getResources().getQuantityString(R.plurals.sheet_remind_hours, value / 60, value / 60)
                    : s(R.string.sheet_remind_minutes, value);
            remindChips[i] = chip(label, null);
            remindChips[i].setPadding(dp(14), 0, dp(14), 0);
            remindChips[i].setContentDescription(PersonalEvent.remindLabel(value));
            remindChips[i].setOnClickListener(v -> {
                changingReminder[0] = true;
                customReminder[0] = false;
                draft.remindMinutes = value;
                setText(inputs[5], "");
                changingReminder[0] = false;
                refreshRemind[0].run();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(40));
            lp.rightMargin = dp(6);
            remindRow.addView(remindChips[i], lp);
        }
        boolean preset = false;
        for (int value : REMIND_PRESETS) preset |= value == draft.remindMinutes;
        if (!preset) setText(inputs[5], String.valueOf(draft.remindMinutes));
        inputs[5].addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                if (changingReminder[0]) return;
                customReminder[0] = true;
                String typed = s.toString().trim();
                // Empty/invalid custom input must never silently keep the previous valid reminder.
                try { draft.remindMinutes = Integer.parseInt(typed); }
                catch (NumberFormatException e) { draft.remindMinutes = Integer.MAX_VALUE; }
                refreshRemind[0].run();
            }
        });
        refreshRemind[0].run();
        form.addView(remindScroll, new LinearLayout.LayoutParams(-1, -2));
        form.addView(customRow, new LinearLayout.LayoutParams(-1, -2));
        TextView remindHint = text(s(R.string.sheet_remind_hint), 11, muted, false);
        remindHint.setPadding(dp(2), dp(8), 0, 0);
        form.addView(remindHint);

        Runnable requestDelete = editing && deleter != null ? () -> confirm("delete",
                s(R.string.sheet_delete_event_title),
                draft.sourceDate != 0 ? s(R.string.repeat_delete_one_msg)
                        : s(wholeSeries ? R.string.sheet_delete_series_message : R.string.sheet_delete_event_message,
                                nonempty(draft.title, s(R.string.sheet_untitled_event))),
                s(R.string.action_delete), true, () -> {
                    if (deleter.delete()) { allowClose[0] = true; dialog.dismiss(); }
                }) : null;
        if (requestDelete != null) {
            TextView delete = text(s(draft.sourceDate==0?R.string.sheet_delete_event:R.string.repeat_delete_one), 14, palette.onErrorContainer, true);
            delete.setGravity(Gravity.CENTER);
            delete.setPadding(0, dp(14), 0, dp(14));
            delete.setBackground(ripple(palette.errorContainer, 14));
            delete.setOnClickListener(v -> requestDelete.run());
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, -2);
            dlp.topMargin = dp(22);
            form.addView(delete, dlp);
        }

        View divider = new View(context);
        divider.setBackgroundColor(line);
        root.addView(divider, new LinearLayout.LayoutParams(-1, Math.max(1, dp(1) / 2 + 1)));
        LinearLayout footer = column();
        footer.setPadding(dp(20), dp(10), dp(20), dp(16));
        footer.setBackgroundColor(sheetBg);
        TextView error = text("", 12, danger, true);
        error.setPadding(dp(2), 0, dp(2), dp(8));
        error.setVisibility(View.GONE);
        footer.addView(error, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout buttons = row();
        TextView cancel = secondaryButton(s(R.string.action_cancel));
        cancel.setOnClickListener(v -> dialog.cancel());
        TextView save = primaryButton(s(editing ? R.string.sheet_save_changes : R.string.sheet_add_event), coral);
        EventSaveAction saveAction = restoreExpiredConfirmation -> {
            PersonalEvent candidate = draft.copy();
            EventEditorState.InputError issue = EventEditorState.readEvent(eventFields(inputs), customReminder[0], candidate);
            String message = issue == null ? candidate.validateForEditing() : eventInputError(issue);
            if (message != null) {
                error.setText(message);
                error.setVisibility(View.VISIBLE);
                return;
            }
            Runnable persist = () -> {
                if (!dialog.isShowing()) return;
                String saveError = saver == null ? null : saver.save(candidate);
                if (saveError == null) {
                    allowClose[0] = true;
                    dialog.dismiss();
                } else {
                    error.setText(saveError);
                    error.setVisibility(View.VISIBLE);
                }
            };
            // A restored conflict must remember a preceding explicit “save without reminder”.
            if (restoredState != null && "time_conflict".equals(restoredState.getString("confirmation"))
                    && restoredState.getBoolean("conflict_no_reminder")) {
                candidate.remindMinutes = PersonalEvent.NO_REMINDER;
                conflictNoReminder = true;
                restoredState.remove("conflict_no_reminder");
            } else {
                conflictNoReminder = false;
            }
            Runnable reviewedPersist = () -> reviewSave(candidate, eventConflicts, () -> {
                // While a time-conflict review is open, the last trigger can become due.
                if (!confirmNoUpcomingReminder(candidate, persist)) persist.run();
            });
            if (confirmNoUpcomingReminder(candidate, reviewedPersist)) return;
            // If the restored reminder prompt no longer applies, leave the editor open.
            if (!restoreExpiredConfirmation) reviewedPersist.run();
        };
        save.setOnClickListener(v -> saveAction.run(false));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, dp(48), 1);
        cp.rightMargin = dp(10);
        buttons.addView(cancel, cp);
        buttons.addView(save, new LinearLayout.LayoutParams(0, dp(48), 2));
        footer.addView(buttons, new LinearLayout.LayoutParams(-1, -2));
        root.addView(footer, new LinearLayout.LayoutParams(-1, -2));

        TextWatcher clearError = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { error.setVisibility(View.GONE); }
            @Override public void afterTextChanged(Editable s) { }
        };
        for (EditText input : inputs) input.addTextChangedListener(clearError);
        // Keep the original baseline: restored dirty input must still ask before discarding.
        initial[0] = eventSnapshot(inputs, draft, customReminder[0]);
        if (restoredState != null) {
            changingReminder[0] = true;
            for (int i = 0; i < inputs.length; i++) {
                String raw = restoredState.getString("input" + i);
                if (raw != null) inputs[i].setText(raw);
            }
            changingReminder[0] = false;
            initial[0] = restoredState.getString("initial", initial[0]);
            refreshDate[0].run();
            refreshRemind[0].run();
        }
        updateEventTimeFeedback(inputs[1], inputs[2], timeFeedback);
        activeEventDialog = dialog;
        activeEventInputs = inputs;
        activeEventScroll = scroll;
        activeEventDraft = draft;
        activeCustomReminder = customReminder;
        activeEventInitial = initial[0];
        present(dialog, root, false);
        restoreEditorInputs(restoredState, inputs);
        if (restoredState != null) restoreEventScrollAfterLayout(scroll, restoredState.getInt("scroll", 0));
        if (restoredState != null && restoredState.getBundle("date_picker") != null && dialog.isShowing())
            showEventDatePicker(draft, restoredState.getBoolean("picking_until")?refreshRepeat:refreshDate[0],
                    restoredState.getBundle("date_picker"),restoredState.getBoolean("picking_until"));
        else if (restoredState != null && "expired_reminder".equals(restoredState.getString("confirmation")))
            saveAction.run(true);
        else if(restoredState!=null && "time_conflict".equals(restoredState.getString("confirmation"))) {
            restoredConflictAnchor = restoredState.getBundle("conflict_anchor");
            saveAction.run(false);
        }
        else restoreEditorConfirmation(restoredState, dialog, requestDelete);
    }

    private boolean confirmNoUpcomingReminder(PersonalEvent candidate, Runnable onConfirm) {
        if (!EventReminderRules.needsNoReminderConfirmation(candidate, System.currentTimeMillis())) return false;
        boolean repeating = candidate.repeat != EventSeries.ONCE;
        activeReminderConfirmation = confirmChoice("expired_reminder",
                s(repeating ? R.string.sheet_no_future_repeat_reminder_title : R.string.sheet_reminder_passed_title),
                s(repeating ? R.string.sheet_no_future_repeat_reminder_message : R.string.sheet_reminder_passed_message),
                s(R.string.sheet_save_without_reminder), s(R.string.sheet_go_back_edit), false, () -> {
                    candidate.remindMinutes = PersonalEvent.NO_REMINDER;
                    conflictNoReminder = true;
                    onConfirm.run();
                });
        return true;
    }

    private interface EventSaveAction { void run(boolean restoreExpiredConfirmation); }

    private void updateEventTimeFeedback(EditText startInput, EditText endInput, TextView feedback) {
        String startText = startInput.getText().toString().trim();
        String endText = endInput.getText().toString().trim();
        int start = PersonalEvent.parseTime(startText);
        int end = PersonalEvent.parseTime(endText);
        int error = startText.isEmpty() ? R.string.event_time_error_start_required
                : start < 0 ? R.string.event_time_error_start_invalid
                : !endText.isEmpty() && end < 0 ? R.string.event_time_error_end_invalid
                : !endText.isEmpty() && end <= start ? R.string.event_time_error_order : 0;
        String message;
        if (error != 0) {
            message = s(error);
        } else if (endText.isEmpty()) {
            message = s(R.string.event_time_summary_no_end, PersonalEvent.formatTime(start));
        } else {
            int duration = end - start;
            String durationText = duration < 60 ? s(R.string.event_time_duration_minutes, duration)
                    : duration % 60 == 0 ? s(R.string.event_time_duration_hours, duration / 60)
                    : s(R.string.event_time_duration_hours_minutes, duration / 60, duration % 60);
            message = s(R.string.event_time_summary, PersonalEvent.formatTime(start),
                    PersonalEvent.formatTime(end), durationText);
        }
        if (!message.contentEquals(feedback.getText())) feedback.setText(message);
        feedback.setTextColor(error == 0 ? palette.secondary : palette.onErrorContainer);
        feedback.setBackground(round(error == 0 ? palette.inset : palette.errorContainer, 12));
    }

    private static void restoreEventScrollAfterLayout(NestedScrollView scroll, int position) {
        // A posted callback can precede the first measured frame after a configuration change.
        scroll.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() {
                if (scroll.getHeight() <= 0 || scroll.getChildCount() == 0
                        || scroll.getChildAt(0).getHeight() <= 0) return;
                scroll.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                scroll.scrollTo(0, Math.max(0, position));
            }
        });
    }

    private Runnable repeatControls(LinearLayout form,PersonalEvent draft) {
        form.addView(sectionLabel(s(R.string.repeat_title),null));
        android.widget.Spinner modes=new android.widget.Spinner(context); modes.setTag("event:repeat");
        String[] names={s(R.string.repeat_once),s(R.string.repeat_daily),s(R.string.repeat_work),s(R.string.repeat_weekly)};
        android.widget.ArrayAdapter<String> adapter=new android.widget.ArrayAdapter<>(context,android.R.layout.simple_spinner_dropdown_item,names);
        modes.setAdapter(adapter); modes.setSelection(draft.repeat); form.addView(modes,fieldParams());
        LinearLayout days=row(); form.addView(days); android.widget.CheckBox[] boxes=new android.widget.CheckBox[7];
        String[] labels=context.getResources().getStringArray(R.array.sheet_weekday_chips);
        String[] spoken=context.getResources().getStringArray(R.array.sheet_weekday_names);
        // Wrap weekdays over two rows to keep full-size tap targets even on narrow screens.
        days.setOrientation(LinearLayout.VERTICAL); LinearLayout group=null;
        for(int i=0;i<7;i++) { if(i%4==0){group=row();days.addView(group);} final int day=i;
            android.widget.CheckBox box=new android.widget.CheckBox(context); boxes[i]=box;
            box.setText(labels[i]); box.setContentDescription(spoken[i]); box.setTextColor(ink); box.setMinimumHeight(dp(48));
            box.setOnCheckedChangeListener((b,on)->{if(on) draft.weekdays|=1<<day; else draft.weekdays&=~(1<<day);});
            group.addView(box,new LinearLayout.LayoutParams(0,-2,1));
        }
        LinearLayout end=column(); form.addView(end); end.addView(sectionLabel(s(R.string.repeat_until),null));
        TextView pick=secondaryButton(""); pick.setTag("event:repeat_until"); end.addView(pick,fieldParams());
        TextView clear=quickChip(s(R.string.repeat_end_clear),null); end.addView(clear);
        Runnable update=()->{
            days.setVisibility(draft.repeat==EventSeries.WEEKLY?View.VISIBLE:View.GONE);
            end.setVisibility(draft.repeat==0?View.GONE:View.VISIBLE);
            for(int i=0;i<7;i++) boxes[i].setChecked((draft.weekdays&(1<<i))!=0);
            pick.setText(draft.until==0?s(R.string.repeat_no_end)+" · "+s(R.string.repeat_pick):ScheduleDay.label(draft.until));
            clear.setVisibility(draft.until==0?View.GONE:View.VISIBLE);
        };
        pick.setOnClickListener(v->showEventDatePicker(draft,update,null,true));
        clear.setOnClickListener(v->{draft.until=0;update.run();});
        modes.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            @Override public void onItemSelected(android.widget.AdapterView<?> p,View v,int pos,long id){
                int old=draft.repeat; draft.repeat=pos;
                if(pos==EventSeries.WEEKLY && old!=pos && draft.weekdays==0) draft.weekdays=1<<draft.weekday();
                update.run();
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> p) { }
        });
        update.run(); return update;
    }

    private void showEventDatePicker(PersonalEvent draft, Runnable refresh, Bundle restored) {
        showEventDatePicker(draft,refresh,restored,false);
    }
    private void showEventDatePicker(PersonalEvent draft,Runnable refresh,Bundle restored,boolean until) {
        if (activeEventDialog == null || !activeEventDialog.isShowing() || activeEventDatePicker != null) return;
        pickingUntil=until; int date=until && draft.until!=0?draft.until:ScheduleDay.of(draft);
        android.app.DatePickerDialog picker = new android.app.DatePickerDialog(context,
                (view, year, month, day) -> {
                    if (activeEventDialog == null || !activeEventDialog.isShowing()) return;
                    if(until) draft.until=ScheduleDay.of(year,month+1,day); else {draft.year = year; draft.month = month + 1; draft.day = day;}
                    refresh.run();
                }, date/10000, date/100%100-1, date%100);
        picker.getDatePicker().setMinDate(ScheduleDay.millis(until?ScheduleDay.of(draft):20000101));
        picker.getDatePicker().setMaxDate(ScheduleDay.millis(ScheduleDay.LAST));
        activeEventDatePicker = picker;
        picker.setOnDismissListener(d -> { if (activeEventDatePicker == picker) activeEventDatePicker = null; });
        try {
            picker.show();
            if (restored != null) picker.onRestoreInstanceState(restored);
            stylePickerButtons(picker);
            AppFonts.install(picker);
        } catch (RuntimeException failure) {
            closeEventDatePicker();
            throw failure;
        }
    }

    private void closeEventDatePicker() {
        android.app.DatePickerDialog picker = activeEventDatePicker;
        activeEventDatePicker = null;
        if (picker != null) picker.dismiss();
    }

    private String eventInputError(EventEditorState.InputError issue) {
        switch (issue) {
            case MISSING_START: return s(R.string.sheet_error_start_empty);
            case INVALID_START: return s(R.string.sheet_error_start_format);
            case INVALID_END: return s(R.string.sheet_error_end_format);
            case MISSING_REMINDER: return s(R.string.sheet_error_custom_empty);
            case INVALID_REMINDER: return s(R.string.sheet_error_custom_invalid);
            default: throw new AssertionError(issue);
        }
    }

    private static String[] eventFields(EditText[] inputs) {
        String[] fields = new String[inputs.length];
        for (int i = 0; i < inputs.length; i++)
            fields[i] = inputs[i] == null ? "" : inputs[i].getText().toString();
        return fields;
    }

    private static String eventSnapshot(EditText[] inputs, PersonalEvent draft, boolean customReminder) {
        return EventEditorState.snapshot(eventFields(inputs), draft, customReminder);
    }

    // ---------------------------------------------------------------- helpers

    /** Activity teardown may detach a dialog without a user dismissal. Never retain a timer then. */
    private void cancelOnDetach(View view, Runnable callback) {
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { }
            @Override public void onViewDetachedFromWindow(View v) { v.removeCallbacks(callback); }
        });
    }

    /** Scrolls the form while the footer buttons stay visible, also above the keyboard. */
    private NestedScrollView boundedScroll() {
        return new NestedScrollView(context) {
            private final Rect frame = new Rect();
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                getWindowVisibleDisplayFrame(frame);
                int screen = getResources().getDisplayMetrics().heightPixels;
                int visible = frame.height() > 0 ? frame.height() : screen;
                int max = Math.max(0, Math.min(Math.round(screen * 0.66f), visible - dp(200)));
                if (MeasureSpec.getMode(heightSpec) != MeasureSpec.UNSPECIFIED)
                    max = Math.min(max, MeasureSpec.getSize(heightSpec));
                super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST));
            }
        };
    }

    /** Dismissal listeners are composed rather than replacing host draft cleanup. */
    private class ManagedSheet extends GuardedBottomSheetDialog {
        ModalCoordinator.Token token;
        android.content.DialogInterface.OnDismissListener cleanup;
        Runnable fallbackNext;
        ManagedSheet(Context context) {
            super(context);
            super.setOnDismissListener(d -> {
                if (mainDialog == this) mainDialog = null;
                if (confirmation != null) confirmation.dismiss();
                if (cleanup != null) cleanup.onDismiss(d);
                if (onDismissed != null) onDismissed.run();
                if (coordinator != null) coordinator.dismissed(token);
                else if (fallbackNext != null) { Runnable next = fallbackNext; fallbackNext = null; next.run(); }
            });
        }
        @Override public void setOnDismissListener(android.content.DialogInterface.OnDismissListener listener) {
            cleanup = listener;
        }
        @Override public void dismiss() {
            if (coordinator != null) coordinator.closing(token);
            super.dismiss();
        }
    }

    private void switchSheet(BottomSheetDialog dialog, Runnable next) {
        ManagedSheet managed = (ManagedSheet) dialog;
        if (coordinator != null) {
            if (!coordinator.switchAfterDismiss(managed.token, next)) return;
        } else {
            if (managed.fallbackNext != null) return;
            managed.fallbackNext = next;
        }
        dialog.dismiss();
    }

    void dismissForDestroy() {
        closeEventDatePicker();
        if (confirmation != null) confirmation.dismiss();
        if (mainDialog != null) mainDialog.dismiss();
    }

    private void present(BottomSheetDialog dialog, View content, boolean draggable) {
        if (dialog instanceof ManagedSheet) {
            ManagedSheet managed = (ManagedSheet) dialog;
            if (coordinator != null) {
                managed.token = coordinator.tryAcquire("sheet");
                if (managed.token == null) return;
            }
            mainDialog = managed;
        }
        dialog.setContentView(content);
        if (content.getParent() instanceof View) {
            ((View) content.getParent()).setBackgroundColor(Color.TRANSPARENT);
        }
        BottomSheetBehavior<?> behavior = dialog.getBehavior();
        behavior.setSkipCollapsed(true);
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        behavior.setDraggable(draggable);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            window.setNavigationBarColor(sheetBg);
            WindowInsetsControllerCompat controller = new WindowInsetsControllerCompat(window, window.getDecorView());
            controller.setAppearanceLightNavigationBars(!dark);
        }
        try {
            dialog.show();
            if (dialog instanceof ManagedSheet && coordinator != null) {
                ModalCoordinator.Token token = ((ManagedSheet) dialog).token;
                content.post(() -> coordinator.opened(token));
            }
            AppFonts.install(dialog);
        } catch (RuntimeException error) {
            if (dialog instanceof ManagedSheet && coordinator != null)
                coordinator.dismissed(((ManagedSheet) dialog).token);
            throw error;
        }
    }

    private LinearLayout sheetRoot() {
        LinearLayout root = column();
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(sheetBg);
        float r = dp(26);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        if (dark) {
            GradientDrawable rim = new GradientDrawable();
            rim.setColor(Color.TRANSPARENT);
            rim.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
            rim.setStroke(dp(1), Color.argb(26, 255, 255, 255));
            LayerDrawable layered = new LayerDrawable(new Drawable[]{bg, rim});
            layered.setLayerInset(1, 0, 0, 0, -dp(2));
            root.setBackground(layered);
        } else {
            root.setBackground(bg);
        }
        View handle = new View(context);
        handle.setBackground(round(dark ? DarkUiPalette.HANDLE : color("#D5D9E8"), 3));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(38), dp(5));
        hp.gravity = Gravity.CENTER_HORIZONTAL;
        hp.setMargins(0, dp(10), 0, dp(12));
        root.addView(handle, hp);
        return root;
    }

    private View sectionLabel(String label, TextView trailing) {
        LinearLayout row = row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(2), dp(16), dp(2), dp(8));
        row.addView(text(label, 13, muted, true), new LinearLayout.LayoutParams(0, -2, 1));
        if (trailing != null) row.addView(trailing);
        return row;
    }

    private EditText input(String hint, String value) {
        EditText edit = new EditText(context);
        styleInput(edit, hint, value);
        edit.setSingleLine(true);
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(MAX_FIELD_LENGTH)});
        return edit;
    }

    private void styleInput(EditText edit, String hint, String value) {
        edit.setHint(hint);
        edit.setText(value == null ? "" : value);
        edit.setTextSize(15);
        edit.setTextColor(ink);
        edit.setHintTextColor(muted);
        // Cursor and selection follow the chosen accent instead of the Material default purple.
        edit.setHighlightColor(withAlpha(coral, 90));
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            GradientDrawable cursor = new GradientDrawable();
            cursor.setColor(coral);
            cursor.setSize(dp(2), dp(20));
            edit.setTextCursorDrawable(cursor);
        }
        edit.setPadding(dp(14), dp(12), dp(14), dp(12));
        edit.setMinHeight(dp(48));
        StateListDrawable states = new StateListDrawable();
        GradientDrawable focused = round(field, 14);
        focused.setStroke(dp(1.5f), coral);
        GradientDrawable normal = round(field, 14);
        normal.setStroke(dp(1), line);
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{}, normal);
        edit.setBackground(states);
    }

    private LinearLayout.LayoutParams fieldParams() {
        return new LinearLayout.LayoutParams(-1, -2);
    }

    private TextView chip(String label, String sub) {
        TextView chip = new TextView(context);
        chip.setGravity(Gravity.CENTER);
        chip.setIncludeFontPadding(false);
        if (sub == null) {
            chip.setText(label);
            chip.setTextSize(14);
        } else {
            android.text.SpannableString text = new android.text.SpannableString(label + "\n" + sub);
            text.setSpan(new android.text.style.AbsoluteSizeSpan(15, true), 0, label.length(), 0);
            text.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), 0, label.length(), 0);
            text.setSpan(new android.text.style.AbsoluteSizeSpan(9, true), label.length() + 1, text.length(), 0);
            chip.setText(text);
            chip.setLineSpacing(dp(2), 1f);
        }
        return chip;
    }

    /** Selected chip: coral fill with contrast-safe ink. Chips before {@code disabledBefore} are dimmed and inert. */
    private void refreshChoices(TextView[] chips, int selected, int disabledBefore) {
        int selectedInk = DarkUiPalette.chipInk(coral, dark);
        for (int i = 0; i < chips.length; i++) {
            boolean on = i == selected;
            boolean disabled = i < disabledBefore;
            GradientDrawable bg = round(on ? coral : surface, 13);
            if (!on) bg.setStroke(dp(1), line);
            chips[i].setBackground(bg);
            chips[i].setTextColor(on ? selectedInk : ink);
            if (!on && chips[i].getText() instanceof android.text.Spanned) chips[i].setTextColor(ink);
            chips[i].setTypeface(Typeface.DEFAULT, on ? Typeface.BOLD : Typeface.NORMAL);
            chips[i].setAlpha(disabled ? 0.32f : 1f);
            chips[i].setEnabled(!disabled);
            chips[i].setSelected(on);
        }
    }

    private TextView stepButton(String label) {
        TextView b = text(label, 17, coral, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(ripple(surface, 17));
        return b;
    }

    private TextView primaryButton(String label, int fill) {
        TextView b = text(label, 15, fill == coral ? palette.onAccent : CoursePalette.readableInk(fill), true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(ripple(fill, 15));
        return b;
    }

    private TextView secondaryButton(String label) {
        TextView b = text(label, 15, ink, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(ripple(palette.inset, 15));
        return b;
    }

    private void styleSwitch(androidx.appcompat.widget.SwitchCompat toggle) {
        int[][] states = {{android.R.attr.state_checked}, {}};
        toggle.setThumbTintList(new ColorStateList(states,
                new int[]{coral, dark ? 0xFFA2AAB8 : Color.WHITE}));
        toggle.setTrackTintList(new ColorStateList(states,
                new int[]{withAlpha(coral, dark ? 115 : 130), withAlpha(muted, dark ? 76 : 64)}));
    }

    private void stylePickerButtons(android.app.DatePickerDialog picker) {
        android.widget.Button ok = picker.getButton(android.content.DialogInterface.BUTTON_POSITIVE);
        if (ok != null) ok.setTextColor(coral);
        android.widget.Button cancel = picker.getButton(android.content.DialogInterface.BUTTON_NEGATIVE);
        if (cancel != null) cancel.setTextColor(muted);
    }

    private void readInputs(Draft draft, EditText[] inputs) {
        if (inputs[0] != null) draft.name = inputs[0].getText().toString().trim();
        if (inputs[1] != null) draft.weeks = inputs[1].getText().toString().trim();
        if (inputs[2] != null) draft.room = inputs[2].getText().toString().trim();
        if (inputs[3] != null) draft.teacher = inputs[3].getText().toString().trim();
    }

    private static String snapshot(Draft d) {
        StringBuilder result = new StringBuilder(d.day + "|" + d.start + "|" + d.end + "|" + d.color
                + "|" + d.colorManuallySelected);
        for (String value : new String[]{d.name, d.weeks, d.room, d.teacher}) {
            String raw = value == null ? "" : value;
            result.append('|').append(raw.length()).append(':').append(raw);
        }
        return result.toString();
    }

    private static void setText(EditText edit, String value) {
        edit.setText(value);
        edit.setSelection(edit.getText().length());
    }

    /** First or last HH:mm of a period interval such as "08:00-08:50". */
    private static String clock(String interval, boolean first) {
        if (interval == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,2}):(\\d{2})").matcher(interval);
        String found = "";
        while (m.find()) {
            found = String.format(Locale.ROOT, "%02d:%s", Integer.parseInt(m.group(1)), m.group(2));
            if (first) break;
        }
        return found;
    }

    /** Same pastel mapping as the timetable cards, so the swatch matches what the grid shows. */
    private int pastel(int c) { return pastelSurface(c, dark); }

    /** All stored presets share the same tonal range; storage retains the original HEX. */
    static int pastelSurface(int c, boolean dark) {
        return CoursePalette.courseSurface(c, dark);
    }

    private static int withAlpha(int c, int alpha) { return Color.argb(alpha, Color.red(c), Color.green(c), Color.blue(c)); }
    private static int clamp(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }
    /** Small line icon on a lavender rounded square, drawn on a 24-unit grid. */
    private final class IconBadge extends Drawable {
        private final String kind;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        IconBadge(String kind) { this.kind = kind; }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(lavender);
            float radius = "close".equals(kind) ? b.width() / 2f : dp(10);
            canvas.drawRoundRect(b.left, b.top, b.right, b.bottom, radius, radius, paint);
            canvas.save();
            float size = Math.min(b.width(), b.height()) * 0.56f;
            canvas.translate(b.exactCenterX() - size / 2f, b.exactCenterY() - size / 2f);
            canvas.scale(size / 24f, size / 24f);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor("close".equals(kind) ? ink : coral);
            path.reset();
            switch (kind) {
                case "clock":
                    canvas.drawCircle(12, 12, 9, paint);
                    path.moveTo(12, 7); path.lineTo(12, 12); path.lineTo(15.5f, 14); canvas.drawPath(path, paint);
                    break;
                case "calendar":
                    canvas.drawRoundRect(3, 5, 21, 21, 3, 3, paint);
                    canvas.drawLine(3, 10, 21, 10, paint);
                    canvas.drawLine(8, 3, 8, 7, paint);
                    canvas.drawLine(16, 3, 16, 7, paint);
                    break;
                case "pin":
                    path.moveTo(12, 21);
                    path.cubicTo(6, 15, 5, 12, 5, 9.5f);
                    path.cubicTo(5, 5.5f, 8.2f, 3, 12, 3);
                    path.cubicTo(15.8f, 3, 19, 5.5f, 19, 9.5f);
                    path.cubicTo(19, 12, 18, 15, 12, 21);
                    canvas.drawPath(path, paint);
                    canvas.drawCircle(12, 9.5f, 2.5f, paint);
                    break;
                case "person":
                    canvas.drawCircle(12, 8, 4, paint);
                    canvas.drawArc(4.5f, 13.5f, 19.5f, 27, 200, 140, false, paint);
                    break;
                case "close":
                    canvas.drawLine(7, 7, 17, 17, paint);
                    canvas.drawLine(17, 7, 7, 17, paint);
                    break;
                default:
                    break;
            }
            canvas.restore();
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
