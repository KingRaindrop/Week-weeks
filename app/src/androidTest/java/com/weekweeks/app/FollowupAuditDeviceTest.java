package com.weekweeks.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/** Composes focused regression checks in the disposable audit application only. */
public final class FollowupAuditDeviceTest extends Instrumentation {
    private String scenario;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        scenario = args == null ? "core" : args.getString("scenario", "core");
        start();
    }

    @Override public void onStart() {
        Throwable failure = null;
        try {
            if (!"com.weekweeks.app.audit".equals(getTargetContext().getPackageName())
                    || BuildConfig.ENABLE_TEST_COURSE)
                throw new AssertionError("Use an isolated audit build with automatic test courses disabled");
            if ("core".equals(scenario)) {
                runChecks("StoredDataDeviceChecks", "RoundTwoDiagnosticsDeviceChecks",
                        "RoundTwoUiDeviceChecks", "ReminderIsolationDeviceChecks", "TimezoneDeviceChecks",
                        "EventStorageIsolationDeviceChecks", "ModalDeviceChecks", "PasteImportDeviceChecks",
                        "ImportChainDeviceChecks", "ImportRecoveryDeviceChecks", "WeekPickerDeviceChecks");
            } else {
                // Explicit class names allow each new regression to run before and after its fix.
                if (!scenario.matches("[A-Za-z][A-Za-z0-9]*DeviceChecks"))
                    throw new IllegalArgumentException("Unknown scenario: " + scenario);
                runChecks(scenario);
            }
        } catch (Throwable error) { failure = error; }
        Bundle result = new Bundle();
        result.putString("stream", failure == null ? "FOLLOWUP AUDIT PASS: " + scenario + "\n"
                : "FOLLOWUP AUDIT FAILED: " + scenario + "\n" + android.util.Log.getStackTraceString(failure));
        finish(failure == null ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
    }

    private void runChecks(String... classes) throws Throwable {
        for (String name : classes) {
            status("RUN " + name);
            Method run = Class.forName("com.weekweeks.app." + name).getDeclaredMethod("run", Instrumentation.class);
            run.setAccessible(true);
            try { run.invoke(null, this); }
            catch (InvocationTargetException error) { throw error.getCause(); }
            waitForIdleSync();
            status("PASS " + name);
        }
    }

    private void status(String message) {
        Bundle update = new Bundle();
        update.putString("stream", message + "\n");
        sendStatus(0, update);
    }
}
