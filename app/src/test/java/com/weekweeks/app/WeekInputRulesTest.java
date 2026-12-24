package com.weekweeks.app;

import org.junit.After;
import org.junit.Test;

import static org.junit.Assert.*;

public class WeekInputRulesTest {
    private final int originalLanguage = UiLanguage.current();

    @After public void restoreLanguage() { UiLanguage.set(originalLanguage); }

    @Test public void manualEntryAndImportShareWeekSyntaxInEveryLanguage() {
        String[][] examples = {
                {"每周", "每週", "Every week", "ALL  WEEKS"},
                {"1-16周单周", "１－１６週單週", "1-16 weeks odd", "1-16 (odd)", "Odd weeks 1–16"},
                {"2-16周双周", "2-16週雙週", "Even weeks 2-16", "2-16 (EVEN)"},
                {"1-4周/9-12周", "１－４週／９－１２週", "Weeks 1-4 / 9-12"}
        };
        for (String[] group : examples) {
            for (String raw : group) {
                assertTrue(raw, TimetableRules.sameWeekExpression(group[0], raw));
                TextTimetableParser.Result result = TextTimetableParser.parse("Math | Mon | 1 | " + raw, 10, 200);
                assertTrue(result.errors.toString(), result.errors.isEmpty());
                assertEquals(raw, 1, result.courses.size());
                assertEquals(raw, TimetableRules.normalizeWeeks(raw), result.courses.get(0).weeks);
            }
        }
        assertEquals("1-16周单周", TimetableRules.normalizeWeeks("１－１６週單週"));
    }

    @Test public void localizedExamplesAndWeekShortcutsRoundTripWithoutChangingTheSchedule() {
        String mixed = "第1-6周單週，8至14周雙周、30周";
        for (int lang : new int[]{UiLanguage.HANS, UiLanguage.HANT, UiLanguage.EN}) {
            UiLanguage.set(lang);
            for (String stored : new String[]{"", "每周", "1-30周", "1-30周单周", "1-30周双周", mixed}) {
                String label = TimetableRules.displayWeeks(stored);
                assertTrue(label, TimetableRules.sameWeekExpression(stored, label));
                if (lang == UiLanguage.EN) assertFalse(label, label.matches(".*[周週第单双單雙].*"));
                if (lang == UiLanguage.HANT) assertFalse(label, label.matches(".*[周单双].*"));
            }
            TextTimetableParser.Result example = TextTimetableParser.parse(TextTimetableParser.example(), 10, 200);
            assertTrue(example.errors.toString(), example.errors.isEmpty());
            assertEquals(5, example.courses.size());
            assertTrue(TimetableRules.sameWeekExpression("1-16周单周", example.courses.get(1).weeks));
            assertTrue(TimetableRules.sameWeekExpression("2-16周双周", example.courses.get(4).weeks));
        }
    }

    @Test public void expandedEnglishLabelFitsWithoutDroppingTheLastRange() {
        UiLanguage.set(UiLanguage.EN);
        String stored = "1单,3单,5单,7单,9单,11单,13单,15单,17单,19单,21单,23单,25单,27单,30双";
        String label = TimetableRules.displayWeeks(stored);
        assertTrue(stored.length() <= TimetableRules.MAX_COURSE_FIELD_LENGTH);
        assertTrue(label, label.length() <= TimetableRules.MAX_COURSE_FIELD_LENGTH);
        assertTrue(label, TimetableRules.sameWeekExpression(stored, label));
        assertTrue(TimetableRules.parseWeeks(label).weeks[30]);
    }

    @Test public void invalidDraftStaysVerbatimAndCannotBecomeAnEveryWeekRule() {
        UiLanguage.set(UiLanguage.EN);
        for (String raw : new String[]{" 31-52週 ", "1-16週單雙週", "1-8 odd even",
                "1-8, odd", "2 (odd)", "odd", "unknown week", "every week 2"}) {
            assertFalse(raw, TimetableRules.parseWeeks(raw).valid);
            assertEquals(raw, TimetableRules.displayWeeks(raw));
        }
    }

    @Test public void pasteRejectsTheWholePayloadWhenOnlyAValidPrefixWouldFit() {
        int limit = TimetableRules.MAX_COURSE_FIELD_LENGTH;
        String original = "1-8周,10-16周";
        int retained = original.length() - "10-16周".length();
        String validPrefix = "9" + " ".repeat(limit - retained - 1);
        assertTrue(TimetableRules.parseWeeks("1-8周," + validPrefix).valid);
        assertTrue(BoundedPaste.fits(retained, validPrefix.length(), limit));
        assertFalse(BoundedPaste.fits(retained, validPrefix.length() + 1, limit));
        assertNull(BoundedPaste.join(retained, 1, i -> validPrefix + "0", limit));
        assertNull(BoundedPaste.join(retained, 2, i -> i == 0 ? validPrefix : "0", limit));
        assertEquals(validPrefix, BoundedPaste.join(retained, 1, i -> validPrefix, limit));
    }
}
