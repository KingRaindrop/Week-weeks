package com.weekweeks.app;

import java.util.Locale;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class TimetableRules {
    static final int MAX_WEEK = 30;
    static final int MAX_COURSE_FIELD_LENGTH = 60;

    // Consume qualifiers with one range, not the whole comma-delimited field. A bracketed
    // suffix must contain only parity (e.g. “(单)”), not the next range (“[单周 5-8周]”).
    private static final String WEEK_PREFIX = "(?:[单双][ \\t周第()（）\\[\\]]*)?";
    private static final String WEEK_SUFFIX = "(?:[ \\t周次)）\\]]*(?:[单双]+|[(（\\[][ \\t]*[单双]+[ \\t周]*[)）\\]]))?";
    private static final Pattern WEEK_RANGE_PATTERN = Pattern.compile(
            "(?<!\\d)" + WEEK_PREFIX + "(\\d{1,2})(?:\\s*[-~～—–至到]\\s*(?:第\\s*)?(\\d{1,2}))?" + WEEK_SUFFIX
    );
    private static final Pattern ALL_WEEKS = Pattern.compile("(?i)every\\s+week|all\\s+weeks");
    private static final Pattern ENGLISH_WEEK = Pattern.compile("(?i)\\bweeks?\\b");
    private static final Pattern ENGLISH_ODD = Pattern.compile("(?i)\\bodd\\b");
    private static final Pattern ENGLISH_EVEN = Pattern.compile("(?i)\\beven\\b");
    // Capture the entire number before checking limits; matching the tail of "101节" yields a wrong lesson.
    private static final Pattern PERIOD_WEEKS_PATTERN = Pattern.compile(
            "(?<![0-9０-９])(?:第\\s*|[（(]?)([0-9０-９]++)"
                    + "(?:\\s*(?:[节節]\\s*)?[-－﹣~～—–至到]\\s*(?:第\\s*)?([0-9０-９]++))?"
                    // Slashes can separate week ranges. Only the PDF field reader knows where labels begin.
                    + "\\s*[节節]\\s*[）)]?\\s*([^\\r\\n]*)"
    );

    /** Normalize structural fields only: course names, rooms and teachers retain their printed text. */
    static String scheduleNotation(String value) {
        StringBuilder changed = null;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i), mapped = c;
            if (c >= '０' && c <= '９') mapped = (char) ('0' + c - '０');
            else if (c == '－' || c == '﹣') mapped = '-';
            else if (c == '　' || c == '\u00a0') mapped = ' ';
            if (mapped != c && changed == null) changed = new StringBuilder(value);
            if (mapped != c) changed.setCharAt(i, mapped);
        }
        return (changed == null ? value : changed.toString()).trim();
    }

    enum TemporalState {
        UNAVAILABLE,
        UPCOMING,
        REMINDER_WINDOW,
        IN_PROGRESS,
        COMPLETED
    }

    private TimetableRules() {
    }

    static TemporalState temporalState(
            boolean occursThisWeek,
            int courseDay,
            int today,
            int startSeconds,
            int endSeconds,
            int nowSeconds,
            int reminderLeadSeconds
    ) {
        return temporalStateForDateComparison(
                occursThisWeek,
                Integer.compare(courseDay, today),
                startSeconds,
                endSeconds,
                nowSeconds,
                reminderLeadSeconds
        );
    }

    static TemporalState temporalStateForDateComparison(
            boolean occursThisWeek,
            int dateComparison,
            int startSeconds,
            int endSeconds,
            int nowSeconds,
            int reminderLeadSeconds
    ) {
        if (!occursThisWeek || startSeconds < 0 || endSeconds <= startSeconds) {
            return TemporalState.UNAVAILABLE;
        }
        if (dateComparison < 0) {
            return TemporalState.COMPLETED;
        }
        if (dateComparison > 0) {
            return TemporalState.UPCOMING;
        }
        if (nowSeconds >= endSeconds) {
            return TemporalState.COMPLETED;
        }
        if (nowSeconds >= startSeconds) {
            return TemporalState.IN_PROGRESS;
        }
        int reminderStart = Math.max(0, startSeconds - Math.max(0, reminderLeadSeconds));
        return nowSeconds >= reminderStart ? TemporalState.REMINDER_WINDOW : TemporalState.UPCOMING;
    }

    /** All entry points share one syntax. Only the week field goes through these substitutions. */
    static String normalizeWeeks(String value) {
        if (value == null || value.isEmpty()) return "";
        String weeks = scheduleNotation(value).replace('週', '周').replace('單', '单').replace('雙', '双')
                .replace('〜', '～').replace('／', '/');
        if (ALL_WEEKS.matcher(weeks).matches()) return "每周";
        if (weeks.indexOf('w') >= 0 || weeks.indexOf('W') >= 0)
            weeks = ENGLISH_WEEK.matcher(weeks).replaceAll("周");
        if (weeks.indexOf('o') >= 0 || weeks.indexOf('O') >= 0)
            weeks = ENGLISH_ODD.matcher(weeks).replaceAll("单");
        if (weeks.indexOf('e') >= 0 || weeks.indexOf('E') >= 0)
            weeks = ENGLISH_EVEN.matcher(weeks).replaceAll("双");
        return weeks;
    }

    /** Localize saved expressions without changing their meaning or rewriting malformed drafts. */
    static String displayWeeks(String value) {
        String normalized = normalizeWeeks(value);
        if (normalized.isEmpty()) return value == null ? "" : value;
        WeekParseResult parsed = parseNormalizedWeeks(normalized);
        if (!parsed.valid) return value;
        if (UiLanguage.current() == UiLanguage.HANT)
            return normalized.replace('周', '週').replace('单', '單').replace('双', '雙');
        if (!UiLanguage.isEnglish()) return normalized;
        if (!parsed.explicit) return "Every week";

        StringBuilder label = new StringBuilder();
        Matcher ranges = WEEK_RANGE_PATTERN.matcher(normalized);
        while (ranges.find()) {
            if (label.length() != 0) label.append(", ");
            label.append(ranges.group(1));
            if (ranges.group(2) != null) label.append('-').append(ranges.group(2));
            if (ranges.group().contains("单")) label.append(" (odd)");
            if (ranges.group().contains("双")) label.append(" (even)");
        }
        if (label.length() <= MAX_COURSE_FIELD_LENGTH) return label.toString();

        // A long translation can exceed the editor limit. Rebuild from the selected weeks,
        // keeping every range intact, including a possible selection of the last week.
        label.setLength(0);
        for (int week = 1; week <= MAX_WEEK; week++) {
            if (!parsed.weeks[week]) continue;
            int first = week;
            while (week < MAX_WEEK && parsed.weeks[week + 1]) week++;
            if (label.length() != 0) label.append(',');
            label.append(first);
            if (week > first) label.append('-').append(week);
        }
        return label.toString();
    }

    static WeekParseResult parseWeeks(String value) {
        return parseNormalizedWeeks(normalizeWeeks(value));
    }

    private static WeekParseResult parseNormalizedWeeks(String normalized) {
        if (normalized.isEmpty() || "每周".equals(normalized) || "全周".equals(normalized)
                || "全部周".equals(normalized) || "所有周".equals(normalized)) {
            return new WeekParseResult(true, false, new boolean[MAX_WEEK + 1], null);
        }
        boolean[] weeks = new boolean[MAX_WEEK + 1];
        Matcher matcher = WEEK_RANGE_PATTERN.matcher(normalized);
        boolean found = false;
        StringBuilder unmatched = new StringBuilder(normalized);
        while (matcher.find()) {
            int start = parseInt(matcher.group(1));
            int end = matcher.group(2) == null ? start : parseInt(matcher.group(2));
            if (start < 1 || end < 1 || start > MAX_WEEK || end > MAX_WEEK) {
                return WeekParseResult.invalid(UiLanguage.t("周次应在 1-" + MAX_WEEK + " 之间",
                        "週次應在 1-" + MAX_WEEK + " 之間", "Weeks must be between 1 and " + MAX_WEEK));
            }
            if (end < start) {
                return WeekParseResult.invalid(UiLanguage.t("周次范围的结束周不能早于开始周",
                        "週次範圍的結束週不能早於開始週", "End week can't be before the start week"));
            }
            String range = matcher.group();
            boolean oddOnly = range.contains("单");
            boolean evenOnly = range.contains("双");
            if (oddOnly && evenOnly) {
                return WeekParseResult.invalid(UiLanguage.t("同一周次范围不能同时标记为单周和双周",
                        "同一週次範圍不能同時標記為單週和雙週", "A week range can't be both odd weeks and even weeks"));
            }
            boolean tokenSelected = false;
            for (int week = start; week <= end; week++) {
                if (oddOnly && week % 2 == 0) {
                    continue;
                }
                if (evenOnly && week % 2 != 0) {
                    continue;
                }
                weeks[week] = true;
                tokenSelected = true;
            }
            if (!tokenSelected) {
                return WeekParseResult.invalid(UiLanguage.t("周次范围与单周/双周条件不匹配",
                        "週次範圍與單週/雙週條件不符", "Week range has no matching odd/even weeks"));
            }
            for (int i = matcher.start(); i < matcher.end(); i++) {
                unmatched.setCharAt(i, ' ');
            }
            found = true;
        }

        String remainder = unmatched.toString()
                .replaceAll("[\\s,，;；、/|及和()（）\\[\\]第周次]+", "");
        if (!found || !remainder.isEmpty()) {
            return WeekParseResult.invalid(UiLanguage.t("无法识别上课周，请使用如 1-6周、9-17周 或 1-16周单周",
                    "無法識別上課週，請使用如 1-6週、9-17週 或 1-16週單週",
                    "Unrecognized weeks. Try 1-6, 9-17 or 1-16 (odd)"));
        }
        return new WeekParseResult(true, true, weeks, null);
    }

    static PeriodMatch matchPeriodWeeks(String text, int maxPeriods) {
        if (text == null || (text.indexOf('节') < 0 && text.indexOf('節') < 0)) {
            return PeriodMatch.notMatched();
        }
        Matcher matcher = PERIOD_WEEKS_PATTERN.matcher(text);
        if (!matcher.find()) {
            return PeriodMatch.notMatched();
        }
        String first = matcher.group(1), last = matcher.group(2);
        int start = first.length() <= 2 ? parseInt(first) : -1;
        int end = last == null ? start : last.length() <= 2 ? parseInt(last) : -1;
        String trailingText = matcher.group(3) == null ? "" : matcher.group(3);
        boolean valid = start >= 1 && end >= start && end <= maxPeriods;
        return new PeriodMatch(true, valid, start, end, trailingText);
    }

    static boolean weeksOverlap(String left, String right) {
        return selectionsOverlap(parseWeeks(left), parseWeeks(right));
    }

    static boolean selectionsOverlap(WeekParseResult leftResult, WeekParseResult rightResult) {
        if (!leftResult.valid || !rightResult.valid) {
            return true;
        }
        if (!leftResult.explicit || !rightResult.explicit) {
            return true;
        }
        for (int week = 1; week <= MAX_WEEK; week++) {
            if (leftResult.weeks[week] && rightResult.weeks[week]) {
                return true;
            }
        }
        return false;
    }

    static boolean sameWeekExpression(String left, String right) {
        long a = weekKey(left);
        return a >= 0 && a == weekKey(right);
    }

    /** Bit zero distinguishes an explicit selection from an unspecified (every-week) rule. */
    static long weekKey(String expression) {
        WeekParseResult parsed = parseWeeks(expression);
        if (!parsed.valid) return -1L;
        if (!parsed.explicit) return 0L;
        long key = 1L;
        for (int week = 1; week <= MAX_WEEK; week++) if (parsed.weeks[week]) key |= 1L << week;
        return key;
    }

    private static final Pattern SPACES = Pattern.compile("\\s+");

    static String normalizedCourseText(String value) {
        if (value == null) return "";
        return SPACES.matcher(value.trim()).replaceAll(" ").toLowerCase(Locale.ROOT);
    }

    static long[] reminderTriggerTimes(
            long calendarStartMillis,
            long calendarEndMillis,
            int totalWeeks,
            int courseDay,
            int startMinutes,
            int leadMinutes,
            boolean[] explicitWeeks,
            long afterMillis
    ) {
        if (totalWeeks < 1 || courseDay < 0 || courseDay > 6
                || startMinutes < 0 || startMinutes >= 24 * 60) {
            return new long[0];
        }
        int safeWeeks = Math.min(totalWeeks, MAX_WEEK);
        List<Long> triggers = new ArrayList<>();
        for (int week = 1; week <= safeWeeks; week++) {
            if (explicitWeeks != null
                    && (week >= explicitWeeks.length || !explicitWeeks[week])) {
                continue;
            }
            long courseDate = courseDateMillisForWeek(calendarStartMillis, week, courseDay);
            if (courseDate < calendarStartMillis || courseDate > calendarEndMillis) {
                continue;
            }
            // As for moved lessons, skip a nonexistent local start. The lead is elapsed time.
            long start = ScheduleDay.time(ScheduleDay.at(courseDate), startMinutes);
            if (start == -1L) continue;
            long trigger = start - Math.max(0, leadMinutes) * 60_000L;
            if (trigger > afterMillis) {
                triggers.add(trigger);
            }
        }
        long[] result = new long[triggers.size()];
        for (int i = 0; i < triggers.size(); i++) {
            result[i] = triggers.get(i);
        }
        return result;
    }

    static long courseDateMillisForWeek(long calendarStartMillis, int teachingWeek, int courseDay) {
        if (teachingWeek < 1 || courseDay < 0 || courseDay > 6) {
            return -1L;
        }
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(weekAnchorMillis(calendarStartMillis));
        calendar.add(Calendar.DAY_OF_YEAR, (teachingWeek - 1) * 7 + courseDay);
        return calendar.getTimeInMillis();
    }

    /**
     * Monday 00:00 of the calendar week that contains the term start. Teaching weeks run
     * Monday–Sunday, so a Sunday start is week 1 and the next day already begins week 2.
     */
    static long weekAnchorMillis(long calendarStartMillis) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(calendarStartMillis);
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        int startDayOfWeek = calendar.get(Calendar.DAY_OF_WEEK);
        int startSchoolDay = startDayOfWeek == Calendar.SUNDAY
                ? 6
                : startDayOfWeek - Calendar.MONDAY;
        calendar.add(Calendar.DAY_OF_YEAR, -startSchoolDay);
        return calendar.getTimeInMillis();
    }

    static long nextTriggerAfter(long[] triggerTimes, long afterMillis) {
        if (triggerTimes == null) {
            return -1L;
        }
        for (long triggerTime : triggerTimes) {
            if (triggerTime > afterMillis) {
                return triggerTime;
            }
        }
        return -1L;
    }

    private static int parseInt(String value) {
        try {
            return Integer.parseInt(value);
        } catch (Exception ignored) {
            return -1;
        }
    }

    static final class WeekParseResult {
        final boolean valid;
        final boolean explicit;
        final boolean[] weeks;
        final String error;

        WeekParseResult(boolean valid, boolean explicit, boolean[] weeks, String error) {
            this.valid = valid;
            this.explicit = explicit;
            this.weeks = weeks;
            this.error = error;
        }

        static WeekParseResult invalid(String error) {
            return new WeekParseResult(false, false, new boolean[MAX_WEEK + 1], error);
        }
    }

    static final class PeriodMatch {
        final boolean matched;
        final boolean valid;
        final int startPeriod;
        final int endPeriod;
        final String trailingText;

        PeriodMatch(boolean matched, boolean valid, int startPeriod, int endPeriod, String trailingText) {
            this.matched = matched;
            this.valid = valid;
            this.startPeriod = startPeriod;
            this.endPeriod = endPeriod;
            this.trailingText = trailingText;
        }

        static PeriodMatch notMatched() {
            return new PeriodMatch(false, false, -1, -1, "");
        }
    }
}
