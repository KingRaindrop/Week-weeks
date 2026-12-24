package com.weekweeks.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/** Real Home/return lifecycle coverage for the visible countdown; no stored course fixture. */
final class CountdownVisibilityDeviceChecks {
    private interface Checked { void run() throws Throwable; }
    private interface Condition { boolean get() throws Throwable; }
    private final Instrumentation test;
    private final List<String> failures = new ArrayList<>();
    private Activity activity;
    private TimetableView timetable;
    private Runnable ticker;
    private Handler handler;
    private TextView countdown;
    private long target;
    private int finishedCalls;

    private CountdownVisibilityDeviceChecks(Instrumentation test) { this.test = test; }

    static void run(Instrumentation test) throws Throwable {
        check("com.weekweeks.app.audit".equals(test.getTargetContext().getPackageName())
                        && !BuildConfig.ENABLE_TEST_COURSE,
                "Countdown visibility checks require the isolated unseeded application");
        check(Build.VERSION.SDK_INT >= 29, "Handler callback inspection requires API 29+");
        CountdownVisibilityDeviceChecks checks = new CountdownVisibilityDeviceChecks(test);
        try {
            checks.activity = test.startActivitySync(new Intent(test.getTargetContext(), MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            test.waitForIdleSync();
            checks.ui(() -> {
                // A presentation-only view avoids writing synthetic records or allowing the host's
                // normal course rebinding to replace this deliberately short countdown.
                checks.timetable = new TimetableView(checks.activity, false, PastelAccent.classic(false),
                        checks.countdownActions());
                checks.activity.setContentView(checks.timetable);
                checks.ticker = (Runnable) field(checks.timetable, "countdownTick");
                checks.countdown = (TextView) field(checks.timetable, "countdown");
                checks.target = System.currentTimeMillis() + 10 * 60_000L;
                checks.timetable.setCountdown(checks.target, false);
            });
            checks.waitFor(() -> checks.timetable.isAttachedToWindow()
                    && checks.timetable.getWindowVisibility() == View.VISIBLE
                    && checks.timetable.hasWindowFocus(), "Countdown fixture window did not become visible");
            checks.ui(() -> {
                checks.handler = checks.timetable.getHandler();
                check(checks.handler != null && checks.handler.hasCallbacks(checks.ticker),
                        "Visible countdown fixture has no scheduled callback");
                check(checks.queuedTicks() == 1, "Expected one initial countdown callback chain");
            });
            for (int pass = 0; pass < 2; pass++) checks.homeAndReturn(pass + 1);
            checks.ui(() -> {
                checks.timetable.setDisplayMode(DisplayMode.AGENDA);
                checks.expect(!checks.handler.hasCallbacks(checks.ticker),
                        "Agenda-only mode retained its hidden course countdown");
                checks.timetable.setDisplayMode(DisplayMode.COMBINED);
            });
            test.waitForIdleSync();
            checks.ui(() -> checks.expect(checks.queuedTicks() == 1,
                    "Restoring course display did not leave exactly one countdown callback"));
            checks.expiryWhileHidden();
            checks.supersededCompletion();
            checks.expiryWithoutActions();
            check(checks.failures.isEmpty(), "Countdown visibility regression: " + checks.failures);
            checks.status("COUNTDOWN VISIBILITY PASS: two actual Home/return cycles stop hidden-window "
                    + "callbacks, return with fresh text and one callback chain; hidden expiry fires once on return; "
                    + "replaced targets suppress stale completion; expired targets stop even without actions; no records saved.");
        } finally {
            checks.ui(() -> {
                if (checks.timetable != null) checks.timetable.setCountdown(-1L, false);
                if (checks.activity != null && !checks.activity.isDestroyed()) checks.activity.finish();
            });
            test.waitForIdleSync();
        }
    }

    private void homeAndReturn(int pass) throws Throwable {
        ui(() -> {
            for (int i = 0; i < 8; i++) timetable.setCountdown(target, false);
        });
        test.waitForIdleSync();
        ui(() -> check(queuedTicks() == 1, "Repeated binding duplicated the visible callback chain"));
        home();
        final String[] hiddenText = {null};
        ui(() -> {
            // Prove this is the attached-but-invisible lifecycle boundary, not a detached view.
            check(timetable.isAttachedToWindow(), "Home detached the fixture; this cannot prove the visibility regression");
            hiddenText[0] = countdown.getText().toString();
            int queued = queuedTicks();
            status("OBSERVED Home cycle " + pass + ": windowVisibility=" + timetable.getWindowVisibility()
                    + ", attached=true, countdownCallbacks=" + queued);
            expect(!handler.hasCallbacks(ticker) && queued == 0,
                    "Home cycle " + pass + " kept countdown callbacks in an invisible attached window");
        });
        SystemClock.sleep(1700L);
        ui(() -> {
            expect(hiddenText[0].contentEquals(countdown.getText()),
                    "Home cycle " + pass + " continued changing invisible countdown text");
            expect(!handler.hasCallbacks(ticker), "Home cycle " + pass + " restarted hidden countdown work");
        });
        returnToActivity();
        ui(() -> {
            expect(!hiddenText[0].contentEquals(countdown.getText()),
                    "Return cycle " + pass + " did not immediately refresh elapsed countdown text");
            expect(handler.hasCallbacks(ticker) && queuedTicks() == 1,
                    "Return cycle " + pass + " did not resume exactly one callback chain");
        });
        status("CHECKED Home/return cycle " + pass);
    }

    private void expiryWhileHidden() throws Throwable {
        final int before = finishedCalls;
        ui(() -> {
            target = System.currentTimeMillis() + 3500L;
            timetable.setCountdown(target, true);
        });
        home();
        check(System.currentTimeMillis() < target, "Fixture expired before Home hid the window");
        SystemClock.sleep(Math.max(0L, target - System.currentTimeMillis()) + 300L);
        ui(() -> {
            expect(finishedCalls == before, "Hidden expiry dispatched a host completion while its window was invisible");
            expect(!handler.hasCallbacks(ticker), "Hidden expiry kept a countdown callback chain alive");
        });
        returnToActivity();
        ui(() -> {
            expect(finishedCalls == before + 1, "Returning after expiry did not deliver exactly one completion");
            expect(!handler.hasCallbacks(ticker), "Completed countdown continued scheduling callbacks");
        });
        SystemClock.sleep(1200L);
        ui(() -> {
            expect(finishedCalls == before + 1, "Completed countdown delivered a duplicate completion");
            expect(!handler.hasCallbacks(ticker), "Completed countdown restarted after its callback");
        });
        status("CHECKED countdown expiry while hidden and single completion after return");
    }

    private void supersededCompletion() throws Throwable {
        final int before = finishedCalls;
        ui(() -> {
            timetable.setCountdown(System.currentTimeMillis() - 1L, false);
            // Execute the due tick, then rebind in the same main-thread turn before its posted
            // host callback runs. This models a source update racing with deferred completion.
            ticker.run();
            target = System.currentTimeMillis() + 600_000L;
            timetable.setCountdown(target, false);
        });
        test.waitForIdleSync();
        ui(() -> {
            expect(finishedCalls == before, "A superseded countdown delivered its stale host completion");
            expect(queuedTicks() == 1, "Replacing a due countdown did not retain exactly one new-target chain");
        });
        status("CHECKED superseded countdown completion is not delivered for the replacement target");
    }

    private void expiryWithoutActions() throws Throwable {
        ui(() -> {
            timetable.setCountdown(-1L, false);
            timetable = new TimetableView(activity);
            activity.setContentView(timetable);
            ticker = (Runnable) field(timetable, "countdownTick");
            countdown = (TextView) field(timetable, "countdown");
        });
        waitFor(() -> timetable.isAttachedToWindow() && timetable.getWindowVisibility() == View.VISIBLE,
                "No-action fixture did not attach to its visible window");
        ui(() -> {
            handler = timetable.getHandler();
            timetable.setCountdown(System.currentTimeMillis() - 1L, false);
        });
        test.waitForIdleSync();
        ui(() -> expect(!handler.hasCallbacks(ticker), "Expired countdown without host actions kept rescheduling"));
        status("CHECKED expired countdown without actions stops scheduling");
    }

    private void home() throws Throwable {
        long down = SystemClock.uptimeMillis();
        check(test.getUiAutomation().injectInputEvent(new KeyEvent(down, down,
                KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HOME, 0), true), "Could not press Home");
        check(test.getUiAutomation().injectInputEvent(new KeyEvent(down, SystemClock.uptimeMillis(),
                KeyEvent.ACTION_UP, KeyEvent.KEYCODE_HOME, 0), true), "Could not release Home");
        waitFor(() -> timetable.getWindowVisibility() != View.VISIBLE,
                "Home did not make the actual Activity window invisible");
    }

    private void returnToActivity() throws Throwable {
        test.getTargetContext().startActivity(new Intent(test.getTargetContext(), MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        waitFor(() -> timetable.getWindowVisibility() == View.VISIBLE && timetable.hasWindowFocus(),
                "Returning did not restore the same countdown window");
        test.waitForIdleSync();
    }

    private TimetableView.Actions countdownActions() {
        return new TimetableView.Actions() {
            @Override public void onCountdownFinished() { finishedCalls++; }
            @Override public void onImport() { }
            @Override public void onSettings() { }
            @Override public void onToggleTheme() { }
            @Override public void onAdd(int day, int period) { }
            @Override public void onCourse(long id) { }
            @Override public void onCourses(long[] ids) { }
            @Override public void onEditCourse(long id) { }
            @Override public void onPreviousWeek() { }
            @Override public void onNextWeek() { }
            @Override public void onPickWeek() { }
            @Override public void onCurrentWeek() { }
            @Override public void onAddEvent() { }
            @Override public void onAddEventOnDate(long dateMillis) { }
            @Override public void onEvent(long id) { }
            @Override public void onMine() { }
        };
    }

    private int queuedTicks() {
        String marker = "callback=" + ticker.getClass().getName();
        final int[] count = {0};
        handler.dump(line -> { if (line.contains(marker)) count[0]++; }, "");
        return count[0];
    }

    private void waitFor(Condition condition, String message) throws Throwable {
        long deadline = SystemClock.uptimeMillis() + 10_000L;
        while (SystemClock.uptimeMillis() < deadline) {
            final boolean[] ready = {false};
            ui(() -> ready[0] = condition.get());
            if (ready[0]) return;
            SystemClock.sleep(80L);
        }
        throw new AssertionError(message);
    }

    private void expect(boolean value, String message) {
        if (!value) failures.add(message);
    }

    private void ui(Checked action) throws Throwable {
        Throwable[] error = {null};
        test.runOnMainSync(() -> { try { action.run(); } catch (Throwable failure) { error[0] = failure; } });
        if (error[0] != null) throw error[0];
    }

    private static Object field(Object owner, String name) throws Exception {
        Field member = owner.getClass().getDeclaredField(name);
        member.setAccessible(true);
        return member.get(owner);
    }

    private void status(String message) {
        Bundle bundle = new Bundle();
        bundle.putString("stream", message + "\n");
        test.sendStatus(0, bundle);
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
