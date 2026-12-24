package com.weekweeks.app;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Source-level wiring checks: local JVM tests cannot instantiate the Android activity. */
public class CalendarSetupFlowTest {
    private String activitySource() throws Exception {
        Path source = Path.of("src/main/java/com/weekweeks/app/MainActivity.java");
        if (!Files.exists(source)) {
            source = Path.of("app/src/main/java/com/weekweeks/app/MainActivity.java");
        }
        return Files.readString(source, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    @Test
    public void launchDoesNotPromptForCalendar() throws Exception {
        String source = activitySource();
        String startup = source.substring(0, source.indexOf("protected void onSaveInstanceState"));
        assertFalse(startup.contains("maybePromptCalendarSetup();"));
        assertFalse(startup.contains("showCalendarImportDialog("));
    }

    @Test
    public void importPromptsOnlyAfterChangesAreSaved() throws Exception {
        String source = activitySource();
        String flow = source.substring(source.indexOf("private void showImportReview("),
                source.indexOf("private ImportPlanner.Preparer<Course> importDefaults"));
        int staged = flow.indexOf("ImportReview model = new ImportReview(");
        int preview = flow.indexOf("new ImportReviewList(this, flow, model,");
        int submit = flow.indexOf("review.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener");
        int snapshot = flow.indexOf("ImportPlanner.Plan<Course> plan = model.plan;");
        int save = flow.indexOf("if (!saveCourses(plan.candidate)) return;");
        int committed = flow.indexOf("flow.committed(result)");
        assertTrue(staged >= 0 && staged < preview && preview < submit && submit < snapshot);
        assertTrue(flow.indexOf("if (!result.changed())", snapshot) > snapshot);
        assertTrue(snapshot < save && save < committed);
        assertTrue(flow.indexOf("review.dismiss()", save) > committed);
        assertFalse(flow.substring(submit, save).contains("ImportPlanner.plan("));
        assertTrue(flow.contains("modalCoordinator.switchAfterDismiss(token, this::resumeImportFlow)"));
        assertTrue(flow.contains("flow.resultClosed(initialized)"));
        assertTrue(source.contains("case CALENDAR: maybePromptCalendarSetup();"));
    }

    @Test
    public void configuredCalendarIsNotRequestedAgain() throws Exception {
        String source = activitySource();
        String prompt = source.substring(source.indexOf("private void maybePromptCalendarSetup()"),
                source.indexOf("private boolean containsLegacyCalendar()"));
        assertTrue(prompt.contains("getBoolean(CALENDAR_INITIALIZED_KEY, containsLegacyCalendar())"));
        assertTrue(prompt.contains("if (!initialized)"));
    }
}
