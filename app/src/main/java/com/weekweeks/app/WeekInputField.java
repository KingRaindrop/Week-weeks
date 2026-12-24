package com.weekweeks.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.text.InputFilter;
import android.widget.Toast;

/** Never turn a long week expression into a shorter, valid but different schedule. */
@SuppressLint("ViewConstructor")
final class WeekInputField extends PasteImportField {
    private final int limit;

    WeekInputField(Context context, int limit) {
        super(context, limit, () -> Toast.makeText(context,
                context.getString(R.string.sheet_weeks_too_long, limit), Toast.LENGTH_LONG).show());
        this.limit = limit;
        setSingleLine(true);
    }

    /** Existing invalid/legacy text must remain visible so the user can correct it. */
    void setInitialWeeks(String text) {
        if (text == null || text.length() <= limit) {
            setText(text);
            return;
        }
        InputFilter[] filters = getFilters();
        setFilters(new InputFilter[0]);
        try {
            setText(text);
        } finally {
            setFilters(filters);
        }
    }

    /** Returns null and keeps the draft intact if saving it would require truncation. */
    String normalizedWeeks() {
        String raw = getText().toString();
        String normalized = TimetableRules.normalizeWeeks(raw);
        if (raw.length() <= limit && normalized.length() <= limit) return normalized;
        setError(getContext().getString(R.string.sheet_weeks_too_long, limit));
        requestFocus();
        return null;
    }
}
