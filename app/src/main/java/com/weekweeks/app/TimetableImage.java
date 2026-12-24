package com.weekweeks.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Draws the complete selected week from a snapshot, independently of the visible viewport. */
final class TimetableImage {
    private static final int WIDTH = 1440, MARGIN = 32, LEFT = 148, DAY = 180;
    private static final int HEADER = 148, TOP = 252, ROW = 150, DETAIL_ROW = 78;
    private static final int BG = 0xfff4f6fb, WHITE = 0xffffffff, LINE = 0xffe2e7f1;
    private static final int INK = 0xff243150, SECONDARY = 0xff536381, NAVY = 0xff314b81;
    private static final Pattern CLOCK = Pattern.compile("\\d{1,2}:\\d{2}");
    private final Context context;
    private final String[] days;
    private final boolean showTeacher;
    private final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface normal, bold;
    private final int monday, week;
    private final List<String> periods;
    private final List<CourseOverlapLayout.Group<Lesson>> groups;
    private final int details, height;

    private static final class Lesson implements CourseOverlapLayout.Item {
        final Course course;
        Lesson(Course course) { this.course = course; }
        @Override public int overlapDay() { return course.day; }
        @Override public int overlapStart() { return course.period; }
        @Override public int overlapEnd() { return Math.max(course.period, course.endPeriod); }
    }

    private TimetableImage(Context context, List<Course> courses, List<String> periods,
                           long termStart, long termEnd, long selectedDate) {
        this.context = context;
        this.periods = periods;
        days = context.getResources().getStringArray(R.array.view_days);
        showTeacher = context.getSharedPreferences(AppLanguage.PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean("show_teacher_name", false);
        normal = AppFonts.typeface(context, Typeface.NORMAL);
        bold = AppFonts.typeface(context, Typeface.BOLD);

        long start = AgendaDates.weekStart(termStart, selectedDate);
        monday = ScheduleDay.at(start);
        int sunday = ScheduleDay.shift(monday, 6);
        LessonSchedule schedule = new LessonSchedule(termStart, termEnd);
        week = sunday < schedule.start || monday > schedule.end ? 0 : AgendaDates.week(termStart, start);
        List<Lesson> lessons = new ArrayList<>();
        for (Course series : courses) {
            for (Course occurrence : schedule.between(series, monday, sunday)) lessons.add(new Lesson(occurrence));
        }
        groups = CourseOverlapLayout.group(lessons, periods.size());
        int count = 0;
        for (CourseOverlapLayout.Group<Lesson> group : groups)
            if (group.items.size() > 1) count += group.items.size();
        details = count;
        height = TOP + periods.size() * ROW + MARGIN
                + (details == 0 ? 0 : 90 + DETAIL_ROW * ((details + 1) / 2));
    }

    /** Call on a worker thread. The caller owns and closes the destination stream. */
    static void write(Context context, List<Course> courses, List<String> periods, long termStart,
                      long termEnd, long selectedDate, OutputStream output) throws IOException {
        Bitmap bitmap = null;
        try {
            TimetableImage image = new TimetableImage(context, courses, periods, termStart, termEnd, selectedDate);
            // At most 12 MiB of ARGB pixels. Dense overlap legends scale down with the whole grid.
            double scale = Math.min(1, Math.sqrt((3 * 1024 * 1024.0) / (WIDTH * (double) image.height)));
            if (scale < .35) throw new IOException(context.getString(R.string.export_image_too_large));
            bitmap = Bitmap.createBitmap((int) (WIDTH * scale), (int) (image.height * scale), Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            canvas.scale((float) scale, (float) scale);
            image.draw(canvas);
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                throw new IOException(context.getString(R.string.export_image_write_error));
        } catch (OutOfMemoryError allocationFailure) {
            throw new IOException(context.getString(R.string.export_image_too_large), allocationFailure);
        } finally {
            if (bitmap != null) bitmap.recycle();
        }
    }

    private void draw(Canvas canvas) {
        canvas.drawColor(BG);
        String title = context.getString(R.string.view_title_timetable);
        if (week > 0) title += "   ·   " + context.getString(R.string.main_week_n, week);
        line(canvas, title, MARGIN, 85, 52, NAVY, true, Paint.Align.LEFT);
        String range = ScheduleDay.label(monday) + "   –   " + ScheduleDay.label(ScheduleDay.shift(monday, 6));
        line(canvas, range, WIDTH - MARGIN, 83, 31, SECONDARY, false, Paint.Align.RIGHT);

        int bottom = TOP + periods.size() * ROW;
        paint.setColor(WHITE);
        canvas.drawRoundRect(MARGIN, HEADER, WIDTH - MARGIN, bottom, 26, 26, paint);
        line(canvas, context.getString(R.string.view_period_heading), (MARGIN + LEFT) / 2, HEADER + 62,
                26, SECONDARY, true, Paint.Align.CENTER);
        for (int day = 0; day < 7; day++) {
            int x = LEFT + DAY * day;
            paint.setColor(LINE);
            canvas.drawRect(x, HEADER + 12, x + 2, bottom, paint);
            int date = ScheduleDay.shift(monday, day);
            line(canvas, days[day], x + DAY / 2, HEADER + 43, 29, INK, true, Paint.Align.CENTER);
            line(canvas, date / 100 % 100 + "/" + date % 100, x + DAY / 2, HEADER + 79,
                    24, SECONDARY, false, Paint.Align.CENTER);
        }
        for (int p = 0; p < periods.size(); p++) {
            int y = TOP + p * ROW, center = (MARGIN + LEFT) / 2;
            paint.setColor(LINE);
            canvas.drawRect(MARGIN, y, WIDTH - MARGIN, y + 2, paint);
            line(canvas, String.valueOf(p + 1), center, y + 48, 29, INK, true, Paint.Align.CENTER);
            Matcher time = CLOCK.matcher(periods.get(p));
            for (int i = 0; i < 2 && time.find(); i++)
                line(canvas, time.group(), center, y + 87 + i * 30, 22, SECONDARY, false, Paint.Align.CENTER);
        }
        int index = 0, detail = 0;
        if (details > 0) line(canvas, context.getString(R.string.overlap_courses_title),
                MARGIN, bottom + 64, 32, NAVY, true, Paint.Align.LEFT);
        for (CourseOverlapLayout.Group<Lesson> group : groups) {
            int x = LEFT + DAY * group.day, y = TOP + (group.start - 1) * ROW;
            int h = (group.end - group.start + 1) * ROW;
            if (group.items.size() == 1) {
                card(canvas, group.items.get(0).course, x, y, h);
                continue;
            }
            // Never paint one lesson over another. The marker links to each actual period and room.
            String marker = "#" + (++index);
            paint.setColor(0xffe5ecfc);
            canvas.drawRoundRect(x + 5, y + 5, x + DAY - 5, y + h - 5, 16, 16, paint);
            line(canvas, marker, x + DAY / 2, y + 57, 31, NAVY, true, Paint.Align.CENTER);
            int n = group.items.size();
            String count = context.getResources().getQuantityString(R.plurals.overlap_course_count, n, n);
            line(canvas, count, x + DAY / 2, y + 100, 22, INK, false, Paint.Align.CENTER);
            for (Lesson lesson : group.items) {
                int dx = MARGIN + detail % 2 * (WIDTH / 2), dy = bottom + 90 + detail / 2 * DETAIL_ROW;
                Course c = lesson.course;
                paint.setColor(CoursePalette.courseSurface(c.color, false));
                canvas.drawRoundRect(dx, dy, dx + 78, dy + 65, 12, 12, paint);
                line(canvas, marker, dx + 39, dy + 42, 23, INK, true, Paint.Align.CENTER);
                String period = c.period == c.endPeriod ? String.valueOf(c.period) : c.period + "–" + c.endPeriod;
                singleLine(canvas, days[c.day] + "  " + period + "   " + c.name, dx + 92, dy + 27, 25, true);
                singleLine(canvas, description(c), dx + 92, dy + 58, 22, false);
                detail++;
            }
        }
    }

    private String description(Course course) {
        String room = course.room == null ? "" : course.room.trim();
        String teacher = CourseDisplayRules.teacherLabel(showTeacher, course.teacher);
        return room.isEmpty() || teacher.isEmpty() ? room + teacher : room + " · " + teacher;
    }

    private void card(Canvas canvas, Course c, int x, int y, int height) {
        int background = CoursePalette.courseSurface(c.color, false);
        paint.setColor(background);
        canvas.drawRoundRect(x + 5, y + 5, x + DAY - 5, y + height - 5, 16, 16, paint);
        int save = canvas.save();
        canvas.clipRect(x + 10, y + 10, x + DAY - 10, y + height - 10);
        canvas.translate(x + 12, y + 15);
        String detail = description(c);
        int rows = Math.min(8, (height - (detail.isEmpty() ? 34 : 85)) / 32);
        int ink = CoursePalette.activeInk(background, false);
        int titleHeight = block(canvas, c.name, 25, ink, true, Math.max(2, rows));
        if (!detail.isEmpty()) {
            canvas.translate(0, titleHeight + 6);
            block(canvas, detail, 21, ink, false, 2);
        }
        canvas.restoreToCount(save);
    }

    private int block(Canvas canvas, String value, int size, int color, boolean strong, int maxLines) {
        style(size, color, strong, Paint.Align.LEFT);
        StaticLayout layout = StaticLayout.Builder.obtain(value, 0, value.length(), paint, DAY - 24)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false)
                .setEllipsize(TextUtils.TruncateAt.END).setMaxLines(maxLines).build();
        layout.draw(canvas);
        return layout.getHeight();
    }

    private void singleLine(Canvas canvas, String text, int x, int y, int size, boolean strong) {
        style(size, strong ? INK : SECONDARY, strong, Paint.Align.LEFT);
        String label = TextUtils.ellipsize(text, paint, WIDTH / 2 - 2 * MARGIN - 92, TextUtils.TruncateAt.END).toString();
        canvas.drawText(label, x, y, paint);
    }

    private void line(Canvas canvas, String text, int x, int y, int size, int color, boolean strong, Paint.Align align) {
        style(size, color, strong, align);
        canvas.drawText(text, x, y, paint);
    }

    private void style(int size, int color, boolean strong, Paint.Align align) {
        paint.setTextSize(size);
        paint.setTextAlign(align);
        paint.setTypeface(strong ? bold : normal);
        paint.setColor(color);
    }
}
