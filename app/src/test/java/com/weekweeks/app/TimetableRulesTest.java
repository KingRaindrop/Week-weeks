package com.weekweeks.app;

import org.junit.Test;

import java.util.Calendar;
import java.util.Collections;
import java.util.TimeZone;

public class TimetableRulesTest {
    @Test
    public void testTemporalStateBoundaries() {
        int start = 8 * 3600;
        int end = start + 45 * 60;
        int lead = 20 * 60;
        expect(TimetableRules.TemporalState.UPCOMING,
                TimetableRules.temporalState(true, 0, 0, start, end, start - lead - 1, lead));
        expect(TimetableRules.TemporalState.REMINDER_WINDOW,
                TimetableRules.temporalState(true, 0, 0, start, end, start - lead, lead));
        expect(TimetableRules.TemporalState.IN_PROGRESS,
                TimetableRules.temporalState(true, 0, 0, start, end, start, lead));
        expect(TimetableRules.TemporalState.COMPLETED,
                TimetableRules.temporalState(true, 0, 0, start, end, end, lead));
        expect(TimetableRules.TemporalState.UNAVAILABLE,
                TimetableRules.temporalState(false, 0, 0, start, end, start, lead));
        expect(TimetableRules.TemporalState.COMPLETED,
                TimetableRules.temporalState(true, 0, 1, start, end, 0, lead));
        expect(TimetableRules.TemporalState.UPCOMING,
                TimetableRules.temporalState(true, 2, 1, start, end, 23 * 3600, lead));
    }

    @Test
    public void testWeekMatching() {
        TimetableRules.WeekParseResult ranges = TimetableRules.parseWeeks("第1-6周，9至17周");
        check(ranges.valid && ranges.explicit, "range expression should be valid");
        check(ranges.weeks[1] && ranges.weeks[6] && !ranges.weeks[7]
                && ranges.weeks[9] && ranges.weeks[17], "range membership is wrong");

        TimetableRules.WeekParseResult odd = TimetableRules.parseWeeks("1-16周单周");
        check(odd.valid && odd.weeks[1] && !odd.weeks[2] && odd.weeks[15] && !odd.weeks[16],
                "odd-week matching is wrong");

        TimetableRules.WeekParseResult even = TimetableRules.parseWeeks("双周 2～16周");
        check(even.valid && even.weeks[2] && !even.weeks[3] && even.weeks[16],
                "even-week matching is wrong");

        check(!TimetableRules.parseWeeks("6-1周").valid, "reverse range must be rejected");
        check(!TimetableRules.parseWeeks("下半学期").valid, "unknown expression must be rejected");
        check(TimetableRules.parseWeeks("1-6周及9-17周").valid,
                "Chinese conjunctions should separate week ranges");
        check(!TimetableRules.parseWeeks("1-16周，双周").valid,
                "a detached odd/even qualifier must be rejected");
        check(!TimetableRules.parseWeeks("1-16周单双周").valid,
                "contradictory odd/even qualifiers must be rejected");
        check(!TimetableRules.parseWeeks("2周单周").valid,
                "an odd-only filter that selects no week must be rejected");
        check(!TimetableRules.parseWeeks("1周双周").valid,
                "an even-only filter that selects no week must be rejected");
        check(TimetableRules.weeksOverlap("1-16周单周", "2-16周双周") == false,
                "odd and even ranges must not conflict");
        check(TimetableRules.weeksOverlap("", "2-16周双周"),
                "blank week expression means every teaching week");
        check(TimetableRules.weeksOverlap("每周", "2-16周双周"),
                "the every-week alias should mean every teaching week");
        check(TimetableRules.weeksOverlap("损坏周次", "2-16周双周"),
                "an unknown legacy week expression must conflict conservatively");
        check(TimetableRules.sameWeekExpression("第1至6周", "1-6周"),
                "equivalent week expressions should match");
    }

    @Test
    public void parityBelongsOnlyToItsOwnWeekRange() {
        for (String expression : new String[]{"[1-4周] [5-8周单周]", "第1-4周 第5-8周(单)",
                "1-4周 5-8周单周", "1-4周第5-8周（单）", "[1-4周][单周 5-8周]"}) {
            check(TimetableRules.sameWeekExpression(expression, "1-5,7"), "wrong weeks: " + expression);
        }
        check(TimetableRules.sameWeekExpression("1-4周(单) 5-8周(双)", "1,3,6,8"), "mixed qualifiers");
        check(TimetableRules.sameWeekExpression("1 - 6 周 (单)", "1,3,5"), "spaces inside a range");
        check(TimetableRules.sameWeekExpression("双周 2 ～ 6 周", "2,4,6"), "spaced prefix");
        check(!TimetableRules.parseWeeks("单周 1-6周(双)").valid, "contradictory qualifiers");
        check(!TimetableRules.parseWeeks("1-6周，(单)").valid, "detached qualifier");
    }

    @Test
    public void groupedWeeksReportTheActualWeekTwoConflictInImportReview() {
        TextTimetableParser.Result text = TextTimetableParser.parse(
                "数学|周一|1|[1-4周] [5-8周单周]\n物理|周一|1|2周\n英语|周一|1|6周", 11, 200);
        check(text.errors.isEmpty() && text.courses.size() == 3, "grouped text import failed");
        LessonSchedule term = new LessonSchedule(ScheduleDay.millis(20260302), ScheduleDay.millis(20260426));
        ImportReview review = new ImportReview(new ImportFlowState(text.courses, "Text", null),
                Collections.emptyList(), term, 11, 200, 60, null);
        check(review.conflicts == 1 && review.displayRows.get(0).firstOverlap.actualDate == 20260309,
                "week two must conflict; week six must remain free");
        review.toggle(1);
        check(review.conflicts == 0, "week six must not conflict after excluding physics");
    }

    @Test
    public void testTextMatching() {
        String left = TimetableRules.normalizedCourseText("Data   Structures");
        String right = TimetableRules.normalizedCourseText(" data structures ");
        check(left.equals(right), "course matching should ignore case and repeated whitespace");
    }

    @Test
    public void testPeriodMatching() {
        TimetableRules.PeriodMatch match = TimetableRules.matchPeriodWeeks("第9至10节 1-16周单周", 11);
        check(match.matched && match.valid && match.startPeriod == 9 && match.endPeriod == 10,
                "period matcher should support Chinese range separators");
        check(match.trailingText.contains("1-16周单周"), "week suffix should be preserved");
        check(!TimetableRules.matchPeriodWeeks("第12节 1-16周", 11).valid,
                "periods outside configured rules must be rejected");
        check(!TimetableRules.matchPeriodWeeks("第10-9节", 11).valid,
                "reverse period ranges must be rejected");
        check(!TimetableRules.matchPeriodWeeks("高等数学", 11).matched,
                "ordinary course names must not match period metadata");
    }

    @Test
    public void testReminderChain() {
        Calendar start = Calendar.getInstance();
        start.set(2026, Calendar.MARCH, 2, 0, 0, 0); // Monday
        start.set(Calendar.MILLISECOND, 0);
        boolean[] weeks = TimetableRules.parseWeeks("1周,3周").weeks;
        long[] triggers = TimetableRules.reminderTriggerTimes(
                start.getTimeInMillis(),
                start.getTimeInMillis() + 20L * 24L * 60L * 60L * 1000L,
                3, 2, 8 * 60, 30, weeks, start.getTimeInMillis() - 1
        );
        check(triggers.length == 2, "week gaps should produce two reminder occurrences");
        check(triggers[1] > triggers[0], "reminders must be ordered");
        check(TimetableRules.nextTriggerAfter(triggers, triggers[0]) == triggers[1],
                "a delivered alarm must advance to the next occurrence");
        check(TimetableRules.nextTriggerAfter(triggers, triggers[1]) == -1L,
                "the chain must terminate after the final occurrence");

        Calendar wednesdayStart = Calendar.getInstance();
        wednesdayStart.set(2026, Calendar.MARCH, 4, 0, 0, 0);
        wednesdayStart.set(Calendar.MILLISECOND, 0);
        long followingMonday = TimetableRules.courseDateMillisForWeek(
                wednesdayStart.getTimeInMillis(), 1, 0
        );
        Calendar monday = Calendar.getInstance();
        monday.setTimeInMillis(followingMonday);
        check(monday.get(Calendar.DAY_OF_MONTH) == 2,
                "week one runs Monday-Sunday around a non-Monday calendar start");
        long[] clipped = TimetableRules.reminderTriggerTimes(
                wednesdayStart.getTimeInMillis(),
                wednesdayStart.getTimeInMillis() + 4L * 24L * 60L * 60L * 1000L,
                1,
                0,
                8 * 60,
                30,
                null,
                wednesdayStart.getTimeInMillis() - 1L
        );
        check(clipped.length == 0,
                "course days after the configured term end must not create reminders");
    }

    @Test
    public void nonexistentLessonTimeIsSkippedWithoutMovingTheFollowingReminder() {
        TimeZone previous = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
            long start = ScheduleDay.millis(20260302), end = ScheduleDay.millis(20260315);
            long[] times = TimetableRules.reminderTriggerTimes(start, end, 2, 6, 150, 30, null, start);
            Course course = new Course();
            course.day = 6;
            long next = new LessonSchedule(start, end).nextRegularStart(course, 20260302, 150, start);
            check(next == ScheduleDay.time(20260315, 150), "next lesson must skip the spring gap");
            check(times.length == 1 && times[0] == next - 30 * 60_000L,
                    "nonexistent 02:30 must not drift to 03:30 or change next week");
        } finally { TimeZone.setDefault(previous); }
    }

    @Test
    public void reminderLeadIsElapsedTimeEvenAcrossTheSpringClockChange() {
        TimeZone previous = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"));
            long start = ScheduleDay.millis(20270322), end = ScheduleDay.millis(20270328);
            check(TimetableRules.reminderTriggerTimes(start, end, 1, 6, 150, 30, null, start).length == 0,
                    "02:30 does not exist on this date");
            long[] times = TimetableRules.reminderTriggerTimes(start, end, 1, 6, 195, 30, null, start);
            check(times.length == 1 && times[0] == ScheduleDay.time(20270328, 105),
                    "03:15 CEST minus 30 elapsed minutes should be 01:45 CET");
        } finally { TimeZone.setDefault(previous); }
    }

    private static void expect(Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("expected " + expected + " but was " + actual);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
