package com.weekweeks.app;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

/** Deterministic completion/recreation checks in the isolated audit application only. */
final class ImportConcurrencyDeviceChecks {
    private static final String RAW = "数学 | 周一 | 1-2节 | 1-16周 | A101\n尚未输入完成的第二行";
    private static final String FILE_COURSE = "Audit pending file course";
    private final Instrumentation instrumentation;
    private Activity current;

    private ImportConcurrencyDeviceChecks(Instrumentation instrumentation) {
        this.instrumentation = instrumentation;
    }

    static void run(Instrumentation instrumentation) throws Throwable {
        check("com.weekweeks.app.audit".equals(instrumentation.getTargetContext().getPackageName()),
                "Import concurrency checks require the isolated audit application");
        ImportConcurrencyDeviceChecks checks = new ImportConcurrencyDeviceChecks(instrumentation);
        try {
            checks.current = instrumentation.startActivitySync(new Intent(instrumentation.getTargetContext(), MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            checks.settle();
            checks.pendingFilePreservesPasteDraft();
            checks.acceptedPasteSupersedesPendingFile();
        } finally {
            if (checks.current != null) {
                instrumentation.runOnMainSync(checks.current::finish);
                instrumentation.waitForIdleSync();
            }
        }
    }

    private void pendingFilePreservesPasteDraft() throws Throwable {
        ui(() -> {
            DeferredResult<Runnable> delivery = delivery();
            long token = delivery.begin();
            invoke("showPasteImport");
            Object sheet = field(current, "activePasteImport");
            check(sheet != null, "Paste editor failed to open during the pending file request");
            EditText input = (EditText) field(sheet, "activePasteInput");
            input.setText(RAW);
            input.setSelection(3, 8);
            check(delivery.offer(token, fileResult(current)), "Pending file result was rejected unexpectedly");
            invoke("deliverPendingImportResult");
            check(((Dialog) field(sheet, "activePasteDialog")).isShowing(), "File result covered the active paste editor");
            check(showingOwnedDialogs() == 0, "File review overlapped the active paste editor");
        });
        recreate();
        ui(() -> {
            Object sheet = field(current, "activePasteImport");
            check(sheet != null, "File completion while pasting lost the active text draft on Activity recreation");
            EditText input = (EditText) field(sheet, "activePasteInput");
            check(RAW.contentEquals(input.getText()), "File completion changed the restored raw paste text");
            check(input.getSelectionStart() == 3 && input.getSelectionEnd() == 8,
                    "File completion lost the restored paste selection");
            check(showingOwnedDialogs() == 0, "Queued file review covered the restored paste editor");
            ImportFlowState flow = (ImportFlowState) field(current, "importFlow");
            check(flow != null && flow.canSubmit() && FILE_COURSE.equals(flow.items().get(0).name),
                    "Waiting file result was lost while preserving the paste editor");
            ((Dialog) field(sheet, "activePasteDialog")).cancel();
            check(field(sheet, "confirmation") != null, "Restored unfinished text closed without discard confirmation");
        });
        recreate();
        ui(() -> {
            Object sheet = field(current, "activePasteImport");
            check(sheet != null, "Paste draft disappeared while its discard confirmation was open");
            Dialog confirmation = (Dialog) field(sheet, "confirmation");
            check(confirmation != null && confirmation.isShowing(), "Paste discard confirmation did not restore");
            clickText(confirmation, current.getString(R.string.sheet_discard));
        });
        settle();
        ui(() -> {
            check(field(current, "activePasteImport") == null, "Confirmed discard kept the paste editor open");
            check(showingOwnedDialogs() == 1, "Queued file review did not resume after confirmed discard");
            check(FILE_COURSE.equals(((ImportFlowState) field(current, "importFlow")).items().get(0).name),
                    "The resumed review contains the wrong import");
            firstOwnedDialog().cancel();
        });
        settle();
        status("PASS pending file completion preserves paste text, selection and discard confirmation across recreation; queued review resumes after discard");
    }

    private void acceptedPasteSupersedesPendingFile() throws Throwable {
        ui(() -> {
            DeferredResult<Runnable> delivery = delivery();
            long token = delivery.begin();
            Runnable obsolete = fileResult(current);
            invoke("showPasteImport");
            Object sheet = field(current, "activePasteImport");
            check(sheet != null, "Second paste editor failed to open");
            ((EditText) field(sheet, "activePasteInput")).setText("Audit accepted paste | 周一 | 1-2节 | 1-16周 | A101");
            clickText((Dialog) field(sheet, "activePasteDialog"), current.getString(R.string.sheet_recognize));
            check(!delivery.offer(token, obsolete), "Accepted paste allowed the old file worker to overwrite its review");
            Bundle state = new Bundle();
            call(current, "onSaveInstanceState", new Class<?>[]{Bundle.class}, state);
            check(!state.containsKey("paste_import"), "Accepted paste saved an obsolete editor during modal handoff");
            check(state.getBundle("import_flow") != null, "Accepted paste did not save its review payload");
        });
        recreate();
        ui(() -> {
            check(field(current, "activePasteImport") == null, "Accepted paste editor reopened after recreation");
            check(showingOwnedDialogs() == 1, "Accepted paste review failed to restore as a single modal");
            ImportFlowState flow = (ImportFlowState) field(current, "importFlow");
            check(flow != null && flow.canSubmit() && "Audit accepted paste".equals(flow.items().get(0).name),
                    "Accepted paste review restored the obsolete file payload");
            firstOwnedDialog().cancel();
        });
        settle();
        status("PASS accepted paste cancels the obsolete worker and restores only its review");
    }

    private Runnable fileResult(Activity owner) {
        ParsedCourse course = new ParsedCourse();
        course.day = 0; course.period = 1; course.endPeriod = 1;
        course.name = FILE_COURSE; course.weeks = "1-16";
        return () -> {
            try {
                call(owner, "parsedAndShowCourses", new Class<?>[]{List.class, String.class, android.net.Uri.class},
                        Arrays.asList(course), "Text file", null);
            } catch (Exception error) { throw new AssertionError("Could not deliver synthetic parser completion", error); }
        };
    }

    @SuppressWarnings("unchecked") private DeferredResult<Runnable> delivery() throws Exception {
        return (DeferredResult<Runnable>) field(current, "fileImportDelivery");
    }

    @SuppressWarnings("unchecked") private List<Dialog> ownedDialogs() throws Exception {
        return (List<Dialog>) field(current, "ownedDialogs");
    }

    private int showingOwnedDialogs() throws Exception {
        int count = 0;
        for (Dialog dialog : ownedDialogs()) if (dialog.isShowing()) count++;
        return count;
    }

    private Dialog firstOwnedDialog() throws Exception {
        for (Dialog dialog : ownedDialogs()) if (dialog.isShowing()) return dialog;
        throw new AssertionError("No visible owned dialog");
    }

    private void recreate() throws Throwable {
        Activity old = current;
        Instrumentation.ActivityMonitor monitor = instrumentation.addMonitor(MainActivity.class.getName(), null, false);
        try {
            ui(old::recreate);
            Activity restored = instrumentation.waitForMonitorWithTimeout(monitor, 10000);
            check(restored != null && restored != old, "Activity did not recreate");
            current = restored;
            settle();
        } finally { instrumentation.removeMonitor(monitor); }
    }

    private static void clickText(Dialog dialog, String text) {
        View target = findText(dialog.getWindow().getDecorView(), text);
        check(target != null && target.performClick(), "Could not click dialog action: " + text);
    }

    private static View findText(View view, String text) {
        if (view instanceof TextView && text.contentEquals(((TextView) view).getText()) && view.isClickable()) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                View found = findText(group.getChildAt(index), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static Object field(Object owner, String name) throws Exception {
        Field field = owner.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(owner);
    }

    private static Object call(Object owner, String name, Class<?>[] types, Object... arguments) throws Exception {
        Method method = owner.getClass().getDeclaredMethod(name, types); method.setAccessible(true);
        return method.invoke(owner, arguments);
    }

    private Object invoke(String name) throws Exception { return call(current, name, new Class<?>[0]); }
    private interface Checked { void run() throws Exception; }
    private void ui(Checked checked) throws Throwable {
        Throwable[] failure = {null};
        instrumentation.runOnMainSync(() -> { try { checked.run(); } catch (Throwable error) { failure[0] = error; } });
        if (failure[0] != null) throw failure[0];
    }
    private void settle() { instrumentation.waitForIdleSync(); android.os.SystemClock.sleep(450); instrumentation.waitForIdleSync(); }
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    private void status(String message) {
        Bundle result = new Bundle(); result.putString("stream", message + "\n"); instrumentation.sendStatus(0, result);
    }
}
