package com.weekweeks.app;

import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import static org.junit.Assert.*;

public class ImportReviewTest {
    private static PdfCourseParser.ParsedCourse row(String title, String room, int period) {
        PdfCourseParser.ParsedCourse item = new PdfCourseParser.ParsedCourse();
        item.day = 0; item.period = item.endPeriod = period;
        item.name = title; item.room = room; item.weeks = "1-4周/9-12周";
        return item;
    }
    private static ImportReview review(ImportFlowState flow) {
        return new ImportReview(flow, Collections.emptyList(), null, 10, 200, 60, null);
    }

    @Test public void deselectionReplaysSourceOrderWithoutMutatingRowsOrEarlierPlans() {
        ImportFlowState flow = new ImportFlowState(Arrays.asList(row("A", "First", 1),
                row("A", "Second", 1), row("A", "Second", 1)), "PDF", null);
        ImportReview model = review(flow);
        ImportPlanner.Plan<Course> original = model.plan;
        assertEquals(1, original.result.imported);
        assertEquals(1, original.result.updated);
        assertEquals(1, model.duplicates);
        model.toggle(1);
        assertEquals(1, model.plan.result.updated);
        assertEquals(0, model.duplicates);
        model.toggle(2);
        assertEquals("First", model.plan.candidate.get(0).room);
        assertEquals("Second", original.candidate.get(0).room);
        assertEquals(2, flow.omitted);
        assertEquals("First", flow.items().get(0).room);
        model.toggle(0);
        assertTrue(model.plan.candidate.isEmpty());
        assertFalse(model.allDuplicates());
        assertEquals(0, model.requiredPeriods);
        model.toggle(2);
        assertEquals("Second", model.plan.candidate.get(0).room);
        assertEquals(1, model.plan.result.imported);
    }

    @Test public void conflictPriorityDoesNotChangeMergeOrderOrRetainUnselectedLateClasses() {
        ImportFlowState flow = new ImportFlowState(Arrays.asList(row("Intro", "", 1),
                row("C/C++", "A/1", 12), row("Lab", "B/2", 12)), "Text", null);
        ImportReview model = review(flow);
        assertEquals(1, model.conflicts);
        assertEquals(1, model.displayRows.get(0).index);
        assertEquals(1, model.displayRows.get(0).conflicts);
        assertEquals(1, model.displayRows.get(1).conflicts);
        assertEquals("Intro", model.plan.candidate.get(0).name);
        assertTrue(model.needsPeriods());
        model.toggle(1);
        assertEquals(0, model.conflicts);
        assertEquals(0, model.displayRows.get(1).conflicts);
        model.toggle(2);
        assertFalse(model.needsPeriods());
        assertEquals(1, model.plan.candidate.size());
        flow.configurePeriods(); flow.periodsSaved();
        ImportReview reopened = review(flow);
        assertEquals(1, reopened.plan.candidate.size());
        assertEquals(1, reopened.displayRows.get(0).index);
        assertFalse(reopened.displayRows.get(0).attention());
        assertEquals(2, reopened.displayRows.get(1).index);
    }

    @Test public void invalidDraftDoesNotLeakAndExcludedEditRemainsExcluded() {
        ImportFlowState flow = new ImportFlowState(Arrays.asList(row("Draft", "", 1)), "PDF", null);
        flow.edit(0);
        flow.draft().weeks = "1-4/31";
        assertFalse(flow.canSubmit());
        assertEquals("1-4周/9-12周", flow.items().get(0).weeks);
        flow.endEdit(false);
        assertNull(flow.draft());
        flow.select(0, false);
        flow.edit(0);
        flow.draft().name = "R&D";
        flow.endEdit(true);
        assertFalse(flow.selected(0));
        ImportReview model = review(flow);
        assertFalse(model.plan.result.changed());
        model.toggle(0);
        assertEquals("R&D", model.plan.candidate.get(0).name);
        flow.committed(model.plan.result);
        assertTrue(flow.items().isEmpty());
        assertNull(flow.draft());
        flow.edit(0);
        assertFalse(flow.canSubmit());
    }

    @Test public void distinguishesDuplicatesRejectionsAndCapacityAndDoesNotEditLiveCourses() {
        Course saved = new Course();
        saved.day = 0; saved.period = saved.endPeriod = 1;
        saved.name = "Intro"; saved.room = "1"; saved.teacher = "TA"; saved.weeks = "1-4,9-12";
        ImportFlowState flow = new ImportFlowState(Collections.singletonList(row("Intro", "1", 1)), "PDF", null);
        assertTrue(new ImportReview(flow, Collections.singletonList(saved), null, 10, 1, 60, null).allDuplicates());
        flow.issues.put(PdfCourseParser.Issue.NAME, 2);
        assertFalse(new ImportReview(flow, Collections.singletonList(saved), null, 10, 1, 60, null).allDuplicates());
        flow = new ImportFlowState(Arrays.asList(row("Over", "", 20), row("Intro", "2", 1)), "PDF", null);
        ImportReview model = new ImportReview(flow, Collections.singletonList(saved), null, 10, 1, 60, null);
        assertEquals(1, model.limited);
        assertFalse(model.needsPeriods());
        assertEquals(1, model.plan.result.updated);
        assertEquals("TA", model.plan.candidate.get(0).teacher);
        assertEquals("1", saved.room);
        model.toggle(1);
        assertEquals("1", model.plan.candidate.get(0).room);
        assertFalse(model.allDuplicates());
    }

    @Test public void movedLessonsAndPartialTermAreCheckedAtActualDates() {
        LessonSchedule term = new LessonSchedule(ScheduleDay.millis(20300304), ScheduleDay.millis(20300306));
        Course saved = new Course();
        saved.day = 1; saved.period = saved.endPeriod = 3;
        saved.name = "Moved";
        saved.changes.put(20300305, new LessonSchedule.Change(20300305, 20300304, 1, 1, "Lab"));
        PdfCourseParser.ParsedCourse outside = row("Later", "", 5);
        outside.weeks = "9-10";
        ImportFlowState flow = new ImportFlowState(Arrays.asList(row("A", "", 1), row("B", "", 1), outside), "PDF", null);
        ImportReview model = new ImportReview(flow, Collections.singletonList(saved), term, 10, 200, 60, null);
        assertEquals(3, model.conflicts);
        assertEquals(20300304, model.displayRows.get(0).firstOverlap.actualDate);
        assertTrue(model.displayRows.get(2).outsideTerm);
        model.toggle(0); model.toggle(0);
        assertEquals(3, model.conflicts);
        assertEquals(20300304, model.displayRows.get(1).firstOverlap.actualDate);
    }
}
