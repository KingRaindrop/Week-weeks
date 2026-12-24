package com.weekweeks.app;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.*;

/** Prevent the regular build from silently falling back to the legacy interface. */
public class DefaultInterfaceTest {
    @Test
    public void everyBuildUsesTheSameTimetableAndPersonalEventsPage() throws Exception {
        Path root = Path.of("src/main/java/com/weekweeks/app");
        if (!Files.exists(root)) root = Path.of("app/src/main/java/com/weekweeks/app");
        String activity = Files.readString(root.resolve("MainActivity.java"));
        int start = activity.indexOf("private void buildLayout()");
        int end = activity.indexOf("\n    private ", start + 1);
        assertTrue(start >= 0 && end > start);
        String layout = activity.substring(start, end);
        assertFalse(layout.contains("BuildConfig."));
        assertTrue(layout.contains("new TimetableView("));
        assertTrue(layout.contains("pastelTimetable.setMinePage(minePage)"));
        assertTrue(layout.contains("setContentView(pastelTimetable)"));
        assertEquals(activity.indexOf("setContentView("), activity.lastIndexOf("setContentView("));
    }
}
