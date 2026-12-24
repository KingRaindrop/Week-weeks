package com.weekweeks.app;

import android.content.Context;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;

/** Edits only a detached import draft. A valid save returns to review, never writes the timetable. */
final class ImportRowEditor {
    interface Choices { Spinner create(String[] values); }
    private final Context context;
    private final SettingsDialogStyle style;
    private final LinearLayout fields;
    private final ParsedCourse draft;
    private final int limit;
    private final EditText name, room, teacher;
    private final WeekInputField weeks;
    private final String storedWeeks, displayedWeeks;
    private final Spinner day, first, last;
    final AlertDialog dialog;

    ImportRowEditor(Context context, ParsedCourse draft, int maxPeriods, int limit, Choices choices) {
        this.context = context;
        this.draft = draft;
        this.limit = limit;
        style = SettingsDialogStyle.of(context);
        LinearLayout body = style.body();
        fields = style.group();
        body.addView(fields);
        name = input(R.string.sheet_course_name, "name", draft.name);
        day = choices.create(context.getResources().getStringArray(R.array.main_days_short));
        String[] options = new String[maxPeriods];
        for (int i = 0; i < options.length; i++) options[i] = context.getString(R.string.main_period_n, i + 1);
        first = choices.create(options);
        last = choices.create(options);
        select(day, R.string.main_label_day, draft.day);
        select(first, R.string.main_label_start_period, draft.period - 1);
        select(last, R.string.main_label_end_period, draft.endPeriod - 1);
        storedWeeks = draft.weeks;
        displayedWeeks = TimetableRules.displayWeeks(storedWeeks);
        weeks = new WeekInputField(context, limit);
        style.field(weeks);
        weeks.setTag("import:edit:weeks");
        weeks.setInitialWeeks(displayedWeeks);
        observe(weeks);
        add(R.string.main_label_weeks, weeks);
        fields.addView(style.caption(context.getString(R.string.sheet_weeks_hint)));
        room = input(R.string.main_label_room, "room", draft.room);
        teacher = input(R.string.main_label_teacher, "teacher", draft.teacher);
        fields.addView(style.caption(context.getString(R.string.import_review_fields)));
        dialog = style.builder().setTitle(R.string.sheet_edit_course).setView(style.scrollBody(body))
                .setNegativeButton(R.string.action_cancel, null).setPositiveButton(R.string.action_save, null).create();
    }

    private void add(int title, View control) {
        control.setId(View.generateViewId());
        TextView heading = style.heading(context.getString(title));
        heading.setLabelFor(control.getId());
        fields.addView(heading);
        fields.addView(control);
    }

    private EditText input(int title, String tag, String value) {
        EditText field = new EditText(context);
        field.setSingleLine(true);
        style.field(field);
        field.setTag("import:edit:" + tag);
        field.setText(value);
        // A partial paste can turn invalid weeks into a different, valid expression. Reject it as a unit.
        field.setFilters(new InputFilter[]{(source, start, end, dest, from, to) -> {
            if (dest.length() - (to - from) + end - start <= limit) return null;
            Toast.makeText(context, context.getString(R.string.sheet_paste_too_long, limit), Toast.LENGTH_LONG).show();
            return dest.subSequence(from, to);
        }});
        observe(field);
        add(title, field);
        return field;
    }

    private void observe(EditText field) {
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable value) {
                if (field == name) draft.name = value.toString();
                else if (field == weeks) draft.weeks = value.toString();
                else if (field == room) draft.room = value.toString();
                else if (field == teacher) draft.teacher = value.toString();
            }
        });
    }

    private void select(Spinner spinner, int title, int value) {
        spinner.setSelection(value);
        add(title, spinner);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onNothingSelected(AdapterView<?> parent) { }
            @Override public void onItemSelected(AdapterView<?> parent, View item, int position, long id) {
                captureSelections();
            }
        });
    }

    private void captureSelections() {
        draft.day = day.getSelectedItemPosition();
        draft.period = first.getSelectedItemPosition() + 1;
        draft.endPeriod = last.getSelectedItemPosition() + 1;
    }

    boolean validate() {
        captureSelections();
        if (name.getText().toString().trim().isEmpty()) {
            name.setError(context.getString(R.string.main_enter_course_name));
            name.requestFocus();
            return false;
        }
        if (draft.endPeriod < draft.period) {
            Toast.makeText(context, R.string.scope_period_order, Toast.LENGTH_LONG).show();
            last.requestFocus();
            return false;
        }
        String normalized = weeks.normalizedWeeks();
        if (normalized == null) return false;
        TimetableRules.WeekParseResult parsed = TimetableRules.parseWeeks(normalized);
        if (!parsed.valid) {
            weeks.setError(parsed.error);
            weeks.requestFocus();
            return false;
        }
        draft.name = name.getText().toString().trim();
        draft.weeks = displayedWeeks.contentEquals(weeks.getText()) && storedWeeks != null
                && storedWeeks.length() <= limit ? storedWeeks : normalized;
        draft.room = room.getText().toString().trim();
        draft.teacher = teacher.getText().toString().trim();
        return true;
    }
}
