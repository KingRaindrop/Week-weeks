package com.weekweeks.app;

import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class LessonConflictRulesTest {
    private static final int FIRST_MON = 20300304;
    private static final int FIRST_TUE = 20300305;
    private static final int SECOND_MON = 20300311;
    private static final int THIRD_MON = 20300318;

    private static LessonSchedule term(int start, int end) {
        return new LessonSchedule(ScheduleDay.millis(start), ScheduleDay.millis(end));
    }

    private static Course course(long id, int day, String weeks) {
        Course course = new Course();
        course.id = id;
        course.day = day;
        course.weeks = weeks;
        course.period = 1;
        course.endPeriod = 1;
        return course;
    }

    @Test public void commonWeekBeforeTermStartDoesNotBlockSaving() {
        LessonSchedule term = term(FIRST_TUE, 20300324);
        Course saved = course(1, 0, "1,2");
        Course draft = course(2, 0, "1,3");
        assertNull(term.editConflict(draft, term.inTerm(draft), Collections.singletonList(saved)));
        assertEquals(THIRD_MON, term.inTerm(draft).get(0).actualDate);

        draft.weeks = "1,2,3";
        Course hit = term.editConflict(draft, term.inTerm(draft), Collections.singletonList(saved));
        assertNotNull(hit);
        assertEquals(SECOND_MON, hit.actualDate);
    }

    @Test public void commonWeekAfterTermEndDoesNotBlockSaving() {
        LessonSchedule term = term(FIRST_MON, 20300320);
        Course saved = course(1, 4, "1,3"); // Friday 03-22 is after the semester ends.
        Course draft = course(2, 4, "2,3");
        assertNull(term.editConflict(draft, term.inTerm(draft), Collections.singletonList(saved)));
    }

    @Test public void movedOrCancelledLessonConflictsOnlyAtItsActualSlot() {
        LessonSchedule term = term(FIRST_MON, 20300324);
        Course saved = course(1, 0, "1,2");
        saved.changes.put(FIRST_MON, new LessonSchedule.Change(FIRST_MON, FIRST_TUE, 1, 2, "B"));
        saved.changes.put(SECOND_MON, new LessonSchedule.Change(SECOND_MON, 0, 0, 0, ""));
        Course draft = course(2, 0, "1,2");
        assertNull(term.editConflict(draft, term.inTerm(draft), Collections.singletonList(saved)));

        draft.day = 1;
        draft.period = 2;
        draft.endPeriod = 2;
        Course hit = term.editConflict(draft, term.inTerm(draft), Collections.singletonList(saved));
        assertNotNull(hit);
        assertEquals(FIRST_MON, hit.sourceDate);
        assertEquals(FIRST_TUE, hit.actualDate);
    }

    @Test public void differentLessonsOfOneSeriesCanOverlapAfterANewEdit() {
        LessonSchedule term = term(FIRST_MON, 20300324);
        Course draft = course(1, 0, "1,2");
        draft.changes.put(FIRST_MON, new LessonSchedule.Change(FIRST_MON, SECOND_MON, 2, 2, "B"));
        assertNull(term.editConflict(draft, term.inTerm(draft), Collections.singletonList(draft)));

        draft.period = 2;
        draft.endPeriod = 2;
        Course hit = term.editConflict(draft, term.inTerm(draft), Collections.singletonList(draft));
        assertNotNull(hit);
        assertEquals(SECOND_MON, hit.actualDate);
    }
}
