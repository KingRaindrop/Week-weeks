package com.weekweeks.app;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;
import java.util.regex.Pattern;

/** Course-only exchange formats. A full backup also preserves overrides, settings and events. */
final class TimetableExport {
    private static final String[] ENGLISH_DAYS = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};
    private static final Pattern CONTROL = Pattern.compile("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F]");

    private TimetableExport() { }

    static final class InvalidLessonTime extends IllegalArgumentException {
        final int date;
        InvalidLessonTime(int date) { this.date = date; }
    }

    /** The same seven columns as the import template. One row per original course series. */
    static byte[] csv(List<Course> courses) {
        StringBuilder table = new StringBuilder("\uFEFF");
        table.append(UiLanguage.t("课程名称,星期,开始节次,结束节次,上课周,教室,教师",
                "課程名稱,星期,開始節次,結束節次,上課週,教室,教師",
                "Course,Day,Start period,End period,Weeks,Room,Teacher")).append("\r\n");
        int header = table.length();
        for (Course c : courses) {
            if (!exportable(c)) continue;
            String day = UiLanguage.isEnglish() ? ENGLISH_DAYS[c.day]
                    : UiLanguage.t("周", "週", "") + "一二三四五六日".charAt(c.day);
            table.append(cell(c.name)).append(',').append(day).append(',')
                    .append(c.period).append(',').append(c.endPeriod).append(',')
                    .append(cell(TimetableRules.displayWeeks(c.weeks))).append(',')
                    .append(cell(c.room)).append(',').append(cell(c.teacher)).append("\r\n");
        }
        return table.length() == header ? new byte[0] : table.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String cell(String value) {
        String text = clean(value);
        // Spreadsheet formula markers can be disguised with whitespace or formatting characters.
        // A tab inside the quotes keeps these cells textual. The importer trims that protective tab.
        int i = 0;
        while (i < text.length()) {
            char ch = text.charAt(i);
            if (!Character.isWhitespace(ch) && !Character.isSpaceChar(ch)
                    && Character.getType(ch) != Character.FORMAT) break;
            i++;
        }
        boolean protect = i < text.length() && "=+-@＝＋－＠".indexOf(text.charAt(i)) >= 0;
        return (protect ? "\"\t" : "\"") + text.replace("\"", "\"\"") + "\"";
    }

    /** RFC 5545. Expand each actual lesson once, retaining the source date as its identity. */
    static byte[] ical(List<Course> courses, List<String> periods, long termStart, long termEnd) {
        if (termEnd < termStart || !StoredTimetableSnapshot.validatePeriods(periods)) return new byte[0];
        int[] starts = new int[periods.size() + 1], ends = new int[periods.size() + 1];
        for (int p = 1; p <= periods.size(); p++) {
            String[] range = periods.get(p - 1).split("-");
            starts[p] = StoredTimetableSnapshot.clockMinutes(range[0]);
            ends[p] = StoredTimetableSnapshot.clockMinutes(range[1]);
        }
        LessonSchedule term = new LessonSchedule(termStart, termEnd);
        SimpleDateFormat utc = new SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT);
        utc.setTimeZone(TimeZone.getTimeZone("UTC"));
        String stamp = "DTSTAMP:" + utc.format(new Date());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        line(out, "BEGIN:VCALENDAR");
        line(out, "VERSION:2.0");
        line(out, "PRODID:-//Week weeks//Timetable//EN");
        int header = out.size();
        int index = 0;
        for (Course c : courses) {
            index++;
            if (!exportable(c)) continue;
            String id = c.id == 0 ? "row-" + index : Long.toString(c.id);
            for (Course lesson : term.inTerm(c)) {
                if (lesson.period < 1 || lesson.endPeriod < lesson.period || lesson.endPeriod >= ends.length)
                    throw new InvalidLessonTime(lesson.actualDate);
                int startMinutes = lesson.customStartMinutes >= 0 ? lesson.customStartMinutes : starts[lesson.period];
                int endMinutes = lesson.customEndMinutes >= 0 ? lesson.customEndMinutes : ends[lesson.endPeriod];
                // Resolve each local date independently so a DST transition does not shift later classes.
                long start = ScheduleDay.time(lesson.actualDate, startMinutes);
                long end = ScheduleDay.time(lesson.actualDate, endMinutes);
                if (start == -1L || end == -1L || end <= start) throw new InvalidLessonTime(lesson.actualDate);
                String key = "com.weekweeks.app/" + id + "/" + lesson.sourceDate;
                line(out, "BEGIN:VEVENT");
                line(out, "UID:" + UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)));
                line(out, stamp);
                line(out, "DTSTART:" + utc.format(new Date(start)));
                line(out, "DTEND:" + utc.format(new Date(end)));
                line(out, "SUMMARY:" + escape(lesson.name));
                if (lesson.room != null && !lesson.room.isEmpty()) line(out, "LOCATION:" + escape(lesson.room));
                if (lesson.teacher != null && !lesson.teacher.isEmpty())
                    line(out, "DESCRIPTION:" + UiLanguage.t("教师：", "教師：", "Teacher: ") + escape(lesson.teacher));
                line(out, "END:VEVENT");
            }
        }
        if (out.size() == header) return new byte[0];
        line(out, "END:VCALENDAR");
        return out.toByteArray();
    }

    private static boolean exportable(Course c) {
        return !c.temporary && c.name != null && !c.name.trim().isEmpty() && c.day >= 0 && c.day < 7
                && c.period >= 1 && c.endPeriod >= c.period && c.endPeriod <= StoredTimetableSnapshot.MAX_PERIODS
                && !c.invalidWeeks && TimetableRules.parseWeeks(c.weeks).valid;
    }

    private static String clean(String value) {
        return value == null ? "" : CONTROL.matcher(value).replaceAll("");
    }

    private static String escape(String value) {
        return clean(value).replace("\\", "\\\\").replace("\r\n", "\n").replace('\r', '\n')
                .replace("\n", "\\n").replace(";", "\\;").replace(",", "\\,");
    }

    /** Fold at UTF-8 character boundaries. The continuation space counts toward the 75-byte limit. */
    private static void line(ByteArrayOutputStream out, String content) {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        for (int offset = 0; offset < bytes.length;) {
            if (offset > 0) out.write(' ');
            int end = Math.min(bytes.length, offset + (offset == 0 ? 75 : 74));
            while (end < bytes.length && (bytes[end] & 0xC0) == 0x80) end--;
            out.write(bytes, offset, end - offset);
            out.write('\r');
            out.write('\n');
            offset = end;
        }
    }
}
