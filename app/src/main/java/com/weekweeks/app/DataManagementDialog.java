package com.weekweeks.app;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import static com.weekweeks.app.DataTransfer.Page;
import static com.weekweeks.app.DataTransfer.Format;

/** A settings child using the same dialog surface, buttons and type as the existing editors. */
final class DataManagementDialog {
    private static final int CREATE = 82, OPEN = 83;
    private final MainActivity host;
    private final DataTransfer state;
    private final Runnable restored;
    private final SettingsDialogStyle style;
    private final LinearLayout body;
    private final ScrollView scroll;
    private final Runnable onChange = this::render;
    private AlertDialog dialog;
    private boolean resumed;

    DataManagementDialog(MainActivity host, DataTransfer state, Runnable restored) {
        this.host = host;
        this.state = state;
        this.restored = restored;
        style = SettingsDialogStyle.of(host);
        body = style.body();
        scroll = style.scrollBody(body);
    }

    AlertDialog build() {
        dialog = style.builder().setTitle(R.string.data_title).setView(scroll)
                .setNegativeButton(R.string.action_close, null).create();
        return dialog;
    }

    void start() {
        state.changed = onChange;
        render();
    }

    void dismiss(boolean destroying) {
        if (state.changed != onChange) return;
        state.changed = null;
        if (!destroying) state.close();
    }

    void setResumed(boolean value) {
        resumed = value;
        if (value && state.page == Page.CREATE && state.changed == onChange) render();
    }

    static boolean result(MainActivity host, DataTransfer state, int code, int result, Intent data) {
        if (code != CREATE && code != OPEN) return false;
        if (!state.open || state.page != Page.PICKER) {
            // After process death no file or credentials are retained for the pending result.
            if (result == Activity.RESULT_OK) android.widget.Toast.makeText(host,
                    R.string.data_interrupted, android.widget.Toast.LENGTH_LONG).show();
            return true;
        }
        Uri uri = data == null ? null : data.getData();
        if (result != Activity.RESULT_OK || uri == null) state.home(0);
        else if (!"content".equals(uri.getScheme())) state.home(R.string.data_picker_error);
        else if (code == OPEN) state.read(host.getContentResolver(), uri);
        else state.write(host.getContentResolver(), uri);
        return true;
    }

    private void picker(boolean create) {
        Intent intent = new Intent(create ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE);
        if (create) {
            Format fmt = state.format;
            int date = ScheduleDay.at(fmt == Format.IMAGE ? state.selectedDate : System.currentTimeMillis());
            intent.setType(fmt.mime).putExtra(Intent.EXTRA_TITLE,
                    "week-weeks-" + ScheduleDay.label(date) + "." + fmt.extension);
        } else intent.setType("*/*");
        state.move(Page.PICKER, 0);
        try {
            host.startActivityForResult(intent, create ? CREATE : OPEN);
        } catch (RuntimeException failure) {
            state.home(R.string.data_picker_error);
        }
    }

    private void render() {
        if (!state.open || dialog == null || !dialog.isShowing()) return;
        body.removeAllViews();
        scroll.scrollTo(0, 0);
        Button back = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
        back.setText(state.page == Page.HOME ? R.string.action_close : R.string.action_cancel);
        back.setOnClickListener(v -> {
            if (state.page == Page.HOME) dialog.dismiss();
            else state.home(0);
        });
        boolean waiting = state.page == Page.BUSY || state.page == Page.PICKER || state.page == Page.CREATE;
        back.setEnabled(!waiting);
        dialog.setCancelable(!waiting);
        dialog.setCanceledOnTouchOutside(!waiting);
        if (state.message != 0) {
            TextView feedback = style.heading(state.message == R.string.data_bad_lesson_time
                    ? host.getString(R.string.data_bad_lesson_time, ScheduleDay.label(state.problemDay))
                    : host.getString(state.message));
            feedback.setTextColor(state.message == R.string.data_saved ? style.colors.accent : style.colors.error);
            feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            body.addView(feedback);
        }
        switch (state.page) {
            case HOME:
                body.addView(style.heading(host.getString(R.string.data_backup_group)));
                LinearLayout backup = group();
                backup.addView(style.caption(host.getString(R.string.data_backup_info)));
                action(backup, R.string.data_backup, () -> state.move(Page.PASSWORD, 0));
                action(backup, R.string.data_import, () -> picker(false));
                body.addView(style.heading(host.getString(R.string.data_export_group)));
                LinearLayout export = group();
                export.addView(style.caption(host.getString(R.string.data_export_info,
                        ScheduleDay.label(ScheduleDay.at(state.selectedDate)))));
                action(export, R.string.data_csv, () -> export(Format.CSV));
                action(export, R.string.data_png, () -> export(Format.IMAGE));
                action(export, R.string.data_ics, () -> export(Format.CALENDAR));
                break;
            case UNLOCK:
            case PASSWORD:
                boolean unlock = state.page == Page.UNLOCK;
                LinearLayout form = group();
                form.addView(style.caption(host.getString(unlock ? R.string.data_unlock_info : R.string.data_protection)));
                EditText password = password(form, R.string.data_password);
                EditText repeat = unlock ? null : password(form, R.string.data_repeat);
                action(form, unlock ? R.string.data_preview : R.string.data_protect, () -> {
                    if (password.length() == 0 || (!unlock && password.length() < 8)) {
                        password.setError(host.getString(unlock ? R.string.data_password : R.string.data_short));
                        return;
                    }
                    if (repeat != null && !android.text.TextUtils.equals(repeat.getText(), password.getText())) {
                        repeat.setError(host.getString(R.string.data_mismatch));
                        return;
                    }
                    char[] secret = new char[password.length()];
                    password.getText().getChars(0, secret.length, secret, 0);
                    password.getText().clear();
                    if (repeat != null) repeat.getText().clear();
                    if (unlock) state.unlock(secret);
                    else state.export(host.getApplicationContext(), Format.BACKUP, secret);
                });
                if (!unlock) {
                    form.addView(style.caption(host.getString(R.string.data_plain_warning)));
                    action(form, R.string.data_plain, () -> {
                        if (password.length() > 0 || repeat.length() > 0) {
                            password.setError(host.getString(R.string.data_clear_password));
                            return;
                        }
                        export(Format.BACKUP);
                    });
                }
                break;
            case PREVIEW:
                TimetableBackup p = state.preview;
                LinearLayout summary = group();
                summary.addView(style.heading(host.getString(R.string.data_preview)));
                summary.addView(style.caption(host.getString(R.string.data_summary, p.courses.size(),
                        p.events.size(), p.changes, p.periods.size(), p.calendarSet ?
                        ScheduleDay.label(ScheduleDay.at(p.start)) + " – " + ScheduleDay.label(ScheduleDay.at(p.end))
                        : host.getString(R.string.data_no_term))));
                TextView warning = style.caption(host.getString(R.string.data_overwrite));
                warning.setTextColor(style.colors.error);
                summary.addView(warning);
                action(summary, R.string.data_confirm, () -> {
                    if (!resumed || !state.confirm(host.getSharedPreferences(StoredTimetableSnapshot.PREFS_NAME, 0))) return;
                    dialog.dismiss();
                    restored.run();
                });
                break;
            case CREATE:
                if (resumed) picker(true);
                break;
            default:
                body.addView(style.caption(host.getString(R.string.data_wait)));
        }
    }

    private void export(Format format) { state.export(host.getApplicationContext(), format, new char[0]); }
    private LinearLayout group() {
        LinearLayout group = style.group();
        body.addView(group);
        return group;
    }

    private EditText password(LinearLayout group, int label) {
        EditText field = new EditText(host);
        field.setHint(label);
        field.setSaveEnabled(false);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        style.field(field);
        group.addView(field);
        return field;
    }

    private void action(LinearLayout group, int label, Runnable callback) {
        Button button = new Button(host);
        button.setText(label);
        button.setTag("data:" + host.getResources().getResourceEntryName(label));
        style.action(button, label == R.string.data_protect || label == R.string.data_confirm);
        button.setOnClickListener(v -> callback.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Math.round(8 * host.getResources().getDisplayMetrics().density);
        group.addView(button, lp);
    }
}
