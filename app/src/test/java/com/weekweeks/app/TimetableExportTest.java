package com.weekweeks.app;

import org.junit.After;
import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TimeZone;
import static org.junit.Assert.*;

public class TimetableExportTest {
    private static final List<String> TIMES = Arrays.asList("08:00-08:45", "08:55-09:40");
    private final TimeZone originalZone = TimeZone.getDefault();
    private final int originalLanguage = UiLanguage.current();

    @After public void restoreDefaults() {
        TimeZone.setDefault(originalZone);
        UiLanguage.set(originalLanguage);
    }

    private static Course course() {
        Course c = new Course();
        c.id = 101;
        c.day = 0;
        c.period = 1;
        c.endPeriod = 2;
        c.name = "Math";
        c.room = "A101";
        c.teacher = "Teacher";
        c.weeks = "1-4";
        return c;
    }

    private static String utf8(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static List<ParsedCourse> read(byte[] csv) throws ImportException {
        return TimetableFileParser.parse(csv, "classes.csv", 20, 1024 * 1024, 200).courses;
    }

    @Test public void csvRoundTripsTemplateFieldsInEveryLanguageWithoutExpandingExceptions() throws Exception {
        Course c = course();
        c.day = 6;
        c.name = "# 文学,\"A\"";
        c.weeks = "1-8周单周,10-16周双周";
        c.room = "A|B;C,南楼";
        c.teacher = "Dr.\nSmith";
        c.changes.put(20300310, new LessonSchedule.Change(20300310, 0, 0, 0, ""));
        for (int lang : new int[]{UiLanguage.HANS, UiLanguage.HANT, UiLanguage.EN}) {
            UiLanguage.set(lang);
            byte[] csv = TimetableExport.csv(Collections.singletonList(c));
            assertTrue(utf8(csv).startsWith("\uFEFF"));
            List<ParsedCourse> rows = read(csv);
            assertEquals(1, rows.size());
            ParsedCourse parsed = rows.get(0);
            assertEquals(c.name, parsed.name);
            assertEquals(c.day, parsed.day);
            assertEquals(c.period, parsed.period);
            assertEquals(c.endPeriod, parsed.endPeriod);
            assertEquals(TimetableRules.weekKey(c.weeks), TimetableRules.weekKey(parsed.weeks));
            assertEquals(c.room, parsed.room);
            assertEquals(c.teacher, parsed.teacher);
        }
    }

    @Test public void spreadsheetFormulaMarkersAreProtectedInsideQuotedCells() throws Exception {
        for (char marker : "=+-@＝＋－＠".toCharArray()) {
            Course c = course();
            c.name = marker + "2";
            c.room = "  " + marker + "3";
            c.teacher = marker + "4\",other";
            byte[] csv = TimetableExport.csv(Collections.singletonList(c));
            String output = utf8(csv);
            assertTrue(output.contains("\"\t" + marker + "2\""));
            assertTrue(output.contains("\"\t  " + marker + "3\""));
            assertTrue(output.contains("\"\t" + marker + "4\"\",other\""));
            ParsedCourse parsed = read(csv).get(0);
            assertEquals(c.name, parsed.name);
            assertEquals(c.room.trim(), parsed.room);
            assertEquals(c.teacher, parsed.teacher);
        }
    }

    @Test public void fullSizeCsvFitsFileLimitWithoutChangingPasteLimit() throws Exception {
        List<Course> courses = new ArrayList<>();
        for (int n = 0; n < 200; n++) {
            Course c = course();
            c.name = "课" + n + "\"".repeat(56);
            c.room = c.teacher = "\"".repeat(60);
            courses.add(c);
        }
        byte[] csv = TimetableExport.csv(courses);
        String text = utf8(csv);
        assertTrue(text.length() > TextTimetableParser.MAX_TEXT_CHARS);
        assertFalse(TextTimetableParser.parse(text, 20, 200).errors.isEmpty());
        assertEquals(200, read(csv).size());
        assertFalse(TextTimetableParser.parseFile("X".repeat(TextTimetableParser.MAX_FILE_CHARS + 1),
                20, 200).errors.isEmpty());
    }

    private static String ical(Course... courses) {
        return utf8(TimetableExport.ical(Arrays.asList(courses), TIMES,
                ScheduleDay.millis(20300304), ScheduleDay.millis(20300331)));
    }

    private static List<String> ids(String calendar) {
        List<String> result = new ArrayList<>();
        for (String line : calendar.split("\r\n")) if (line.startsWith("UID:")) result.add(line);
        return result;
    }

    @Test public void calendarUsesActualDatesUtcTimesAndStableSourceIdentities() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
        Course c = course();
        List<String> all = ids(ical(c));
        assertEquals(4, all.size());
        c.changes.put(20300304, new LessonSchedule.Change(20300304, 20300305, 2, 2, "Lab"));
        c.changes.put(20300311, new LessonSchedule.Change(20300311, 0, 0, 0, ""));
        c.changes.put(20300325, new LessonSchedule.Change(20300325, 20300402, 1, 2, "Outside"));
        String result = ical(c);
        assertEquals(Arrays.asList(all.get(0), all.get(2)), ids(result));
        assertTrue(result.startsWith("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:"));
        assertTrue(result.endsWith("END:VEVENT\r\nEND:VCALENDAR\r\n"));
        assertTrue(result.matches("(?s).*DTSTAMP:\\d{8}T\\d{6}Z\r\n.*"));
        assertTrue(result.contains("DTSTART:20300305T005500Z\r\nDTEND:20300305T014000Z"));
        assertTrue(result.contains("LOCATION:Lab\r\n"));
        assertTrue(result.contains("DTSTART:20300318T000000Z\r\nDTEND:20300318T014000Z"));
        assertFalse(result.contains("DTSTART:20300311"));
        assertFalse(result.contains("Outside"));
        assertEquals(3, c.changes.size());
    }

    @Test public void daylightSavingAndOddEvenWeeksFollowTheDisplayedLocalTimes() {
        TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
        Course c = course();
        c.weeks = "1-4周单周";
        String calendar = ical(c);
        assertEquals(2, ids(calendar).size());
        assertTrue(calendar.contains("DTSTART:20300304T130000Z"));
        assertTrue(calendar.contains("DTSTART:20300318T120000Z"));
    }

    @Test public void missingLocalHourStopsTheWholeCalendarInsteadOfSkippingOneLesson() {
        TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
        Course sunday = course();
        sunday.day = 6;
        sunday.endPeriod = 1;
        TimetableExport.InvalidLessonTime failure = assertThrows(TimetableExport.InvalidLessonTime.class,
                () -> TimetableExport.ical(Arrays.asList(course(), sunday),
                        Arrays.asList("02:30-03:30", "04:00-04:45"),
                        ScheduleDay.millis(20300304), ScheduleDay.millis(20300331)));
        assertEquals(20300310, failure.date);
    }

    @Test public void icalEscapingAndFoldingDoNotSplitUnicodeOrIntroduceProperties() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        Course c = course();
        c.weeks = "1";
        c.name = "课程🌍".repeat(14);
        c.teacher = "Lin\r\nATTENDEE:bad";
        c.room = "A,101;B\\C";
        String calendar = ical(c);
        for (String line : calendar.split("\r\n")) {
            assertTrue(line.getBytes(StandardCharsets.UTF_8).length <= 75);
            assertFalse(line.contains("\uFFFD"));
        }
        assertTrue(calendar.contains("\r\n "));
        String unfolded = calendar.replace("\r\n ", "");
        assertTrue(unfolded.contains("SUMMARY:" + c.name + "\r\n"));
        assertTrue(unfolded.contains("LOCATION:A\\,101\\;B\\\\C\r\n"));
        assertTrue(unfolded.contains("Lin\\nATTENDEE:bad"));
        assertFalse(unfolded.contains("\r\nATTENDEE:"));
    }

    @Test public void emptyOrUnusableSourcesDoNotProduceAnEmptyCalendarFile() {
        Course demo = course(), invalid = course();
        demo.temporary = true;
        invalid.invalidWeeks = true;
        assertEquals(0, TimetableExport.csv(Arrays.asList(demo, invalid)).length);
        assertEquals("", ical(demo, invalid));
        Course outside = course();
        outside.weeks = "7";
        assertEquals("", ical(outside));
        assertEquals(0, TimetableExport.ical(Collections.singletonList(course()), Collections.singletonList("bad"),
                ScheduleDay.millis(20300304), ScheduleDay.millis(20300331)).length);
    }
}
