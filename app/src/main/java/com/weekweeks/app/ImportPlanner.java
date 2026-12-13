package com.weekweeks.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Android-free merge rules for a reviewed timetable import. Callers persist the staged candidate copy. */
final class ImportPlanner {
    interface Item {
        int importDay();
        int importStart();
        int importEnd();
        String importName();
        String importWeeks();
        String importRoom();
        String importTeacher();
        void applyImportedLocation(String room, String teacher);
    }

    /** Assigns id/color to a new item; {@code sequence} counts items handled before it. */
    interface Preparer<T> { void prepare(T item, List<T> candidate, int sequence); }

    enum SkipReason { LIMIT, EXISTS }

    static final class Skip {
        final SkipReason reason;
        final String name;
        Skip(SkipReason reason, String name) { this.reason = reason; this.name = name; }
    }

    static final class Result {
        final int imported;
        final int updated;
        final List<Skip> skipped;
        Result(int imported, int updated, List<Skip> skipped) {
            this.imported = imported;
            this.updated = updated;
            this.skipped = Collections.unmodifiableList(skipped);
        }
        boolean changed() { return imported > 0 || updated > 0; }
    }

    private ImportPlanner() { }

    static final class Conflict<T extends Item> {
        final T existing, incoming;
        Conflict(T existing, T incoming) { this.existing = existing; this.incoming = incoming; }
    }

    enum Action { ADD, UPDATE, SKIP }

    /** Immutable row as seen at this step; later duplicate rows can update the same course again. */
    static final class Decision {
        final Action action;
        final SkipReason skipReason;
        final int day, start, end;
        final String name, weeks, room, teacher, beforeRoom, beforeTeacher;

        private Decision(Item incoming, Action action, SkipReason reason, Item before, String room, String teacher) {
            this.action = action;
            skipReason = reason;
            day = incoming.importDay();
            start = incoming.importStart();
            end = incoming.importEnd();
            name = incoming.importName();
            weeks = incoming.importWeeks();
            this.room = room;
            this.teacher = teacher;
            beforeRoom = before == null ? null : before.importRoom();
            beforeTeacher = before == null ? null : before.importTeacher();
        }
    }

    /** Owns an isolated candidate snapshot and the ordered decisions that produced it. */
    static final class Plan<T extends Item> {
        final List<T> candidate;
        final List<Decision> decisions;
        final Result result;
        private final int originalCount;

        private Plan(List<T> candidate, List<Decision> decisions, Result result, int originalCount) {
            this.candidate = Collections.unmodifiableList(candidate);
            this.decisions = Collections.unmodifiableList(decisions);
            this.result = result;
            this.originalCount = originalCount;
        }
    }

    /** The caller transfers ownership of independent copies, never the live timetable or draft. */
    static <T extends Item> Plan<T> plan(List<T> candidate, List<T> parsed, int maxCourses,
                                         int maxFieldLength, Preparer<T> preparer) {
        int originalCount = candidate.size();
        List<Decision> decisions = new ArrayList<>();
        Result result = stage(candidate, parsed, maxCourses, maxFieldLength, preparer, decisions);
        return new Plan<>(candidate, decisions, result, originalCount);
    }

    /** Return the existing course or its actual occurrence on conflict; null otherwise. */
    interface ConflictMatcher<T extends Item> { T overlap(T incoming, T existing); }

    static <T extends Item> List<Conflict<T>> conflicts(Plan<T> plan) {
        return conflicts(plan, ImportPlanner::templateOverlap);
    }

    static <T extends Item> List<Conflict<T>> conflicts(Plan<T> plan, ConflictMatcher<T> matcher) {
        List<Conflict<T>> result = new ArrayList<>();
        visitConflicts(plan, matcher, (incoming, existing, match) -> result.add(new Conflict<>(match, incoming)));
        return result;
    }

    interface ConflictVisitor<T extends Item> { void hit(T incoming, T existing, T match); }

    /** Visit pairs without materializing an O(n²) list. Keep the template identity even for moved lessons. */
    static <T extends Item> void visitConflicts(Plan<T> plan, ConflictMatcher<T> matcher, ConflictVisitor<T> visitor) {
        for (int i = plan.originalCount; i < plan.candidate.size(); i++) {
            T incoming = plan.candidate.get(i);
            for (int j = 0; j < i; j++) {
                T existing = plan.candidate.get(j);
                T match = matcher.overlap(incoming, existing);
                if (match != null) visitor.hit(incoming, existing, match);
            }
        }
    }

    /** Template-only preview for callers that need no staged changes. */
    static <T extends Item> List<Conflict<T>> conflicts(List<T> existing, List<T> parsed,
                                                       int maxCourses, int maxFieldLength) {
        List<T> staged = new ArrayList<>(existing);
        List<Conflict<T>> result = new ArrayList<>();
        Matches<T> matches = new Matches<>(staged, maxFieldLength);
        for (T incoming : parsed) {
            if (matches.find(incoming) != null || staged.size() >= maxCourses) continue;
            collectConflicts(result, incoming, staged, ImportPlanner::templateOverlap);
            staged.add(incoming);
            matches.add(incoming);
        }
        return result;
    }

    private static <T extends Item> void collectConflicts(List<Conflict<T>> result, T incoming,
            List<T> earlier, ConflictMatcher<T> matcher) {
        for (T other : earlier) {
            T match = matcher.overlap(incoming, other);
            if (match != null) result.add(new Conflict<>(match, incoming));
        }
    }

    private static <T extends Item> T templateOverlap(T incoming, T existing) {
        return existing.importDay() == incoming.importDay()
                && existing.importStart() <= incoming.importEnd()
                && incoming.importStart() <= existing.importEnd()
                && TimetableRules.weeksOverlap(existing.importWeeks(), incoming.importWeeks()) ? existing : null;
    }

    /**
     * Same name, day, periods and weeks count as one course: a changed room/teacher updates
     * it in place instead of creating a conflicting duplicate. Blank optional import values
     * preserve saved metadata; clearing a room or teacher is an explicit editor action.
     */
    static <T extends Item> Result merge(List<T> candidate, List<T> parsed, int maxCourses,
                                         int maxFieldLength, Preparer<T> preparer) {
        return stage(candidate, parsed, maxCourses, maxFieldLength, preparer, null);
    }

    private static <T extends Item> Result stage(List<T> candidate, List<T> parsed, int maxCourses,
            int maxFieldLength, Preparer<T> preparer, List<Decision> decisions) {
        int imported = 0;
        int updated = 0;
        List<Skip> skipped = new ArrayList<>();
        Matches<T> matches = new Matches<>(candidate, maxFieldLength);
        for (T item : parsed) {
            // Existing rows do not consume capacity: allow updates and accurate duplicate reasons at the limit.
            T existing = matches.find(item);
            if (existing != null) {
                String room = importedOrSaved(item.importRoom(), existing.importRoom());
                String teacher = importedOrSaved(item.importTeacher(), existing.importTeacher());
                if (sameText(existing.importRoom(), room, maxFieldLength)
                        && sameText(existing.importTeacher(), teacher, maxFieldLength)) {
                    skipped.add(new Skip(SkipReason.EXISTS, item.importName()));
                    if (decisions != null) decisions.add(new Decision(item, Action.SKIP, SkipReason.EXISTS, null,
                            existing.importRoom(), existing.importTeacher()));
                } else {
                    if (decisions != null) decisions.add(new Decision(item, Action.UPDATE, null, existing, room, teacher));
                    existing.applyImportedLocation(room, teacher);
                    updated++;
                }
                continue;
            }
            if (candidate.size() >= maxCourses) {
                skipped.add(new Skip(SkipReason.LIMIT, item.importName()));
                if (decisions != null) decisions.add(new Decision(item, Action.SKIP, SkipReason.LIMIT, null,
                        item.importRoom(), item.importTeacher()));
                continue;
            }
            if (preparer != null) preparer.prepare(item, candidate, imported + updated + skipped.size());
            candidate.add(item);
            matches.add(item);
            if (decisions != null) decisions.add(new Decision(item, Action.ADD, null, null,
                    item.importRoom(), item.importTeacher()));
            imported++;
        }
        return new Result(imported, updated, skipped);
    }

    private static String importedOrSaved(String incoming, String saved) {
        return incoming == null || incoming.trim().isEmpty() ? saved : incoming;
    }

    /** Day, periods, weeks and name are immutable throughout a merge; room/teacher updates need no reindex. */
    private static final class Matches<T extends Item> {
        private final Map<String, T> first = new HashMap<>();
        private final Map<String, Long> weekKeys = new HashMap<>();
        private final int maxLength;

        Matches(List<T> saved, int maxLength) {
            this.maxLength = maxLength;
            for (T item : saved) add(item);
        }
        T find(T item) { return first.get(key(item)); }
        void add(T item) {
            String key = key(item);
            // An invalid week expression must not even match itself. Keep the first existing duplicate.
            if (key != null && !first.containsKey(key)) first.put(key, item);
        }
        private String key(T item) {
            String expression = item.importWeeks();
            Long weeks = weekKeys.get(expression);
            if (weeks == null) weekKeys.put(expression, weeks = TimetableRules.weekKey(expression));
            if (weeks < 0) return null;
            // Only the final component is user text; delimiters in a course title are unambiguous.
            return item.importDay() + ":" + item.importStart() + ":" + item.importEnd() + ":" + weeks + ":"
                    + TimetableRules.normalizedCourseText(clean(item.importName(), maxLength));
        }
    }

    static boolean sameText(String left, String right, int maxFieldLength) {
        return TimetableRules.normalizedCourseText(clean(left, maxFieldLength))
                .equals(TimetableRules.normalizedCourseText(clean(right, maxFieldLength)));
    }

    static String clean(String value, int maxFieldLength) {
        if (value == null) return "";
        String trimmed = value.trim();
        return trimmed.length() <= maxFieldLength ? trimmed : trimmed.substring(0, maxFieldLength);
    }

    static int requiredPeriods(List<PdfCourseParser.ParsedCourse> items) {
        int required = 0;
        for (PdfCourseParser.ParsedCourse item : items) required = Math.max(required, item.endPeriod);
        return required;
    }
}
