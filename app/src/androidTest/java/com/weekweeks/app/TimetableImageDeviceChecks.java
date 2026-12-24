package com.weekweeks.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Synthetic data only. Compare decoded pixels so PNG compression settings do not affect the checks. */
final class TimetableImageDeviceChecks {
    private static final int MONDAY = 20261116, NEXT_SUNDAY = 20261129;
    private static final List<String> PERIODS = Arrays.asList("08:00-08:45", "08:55-09:40");

    private TimetableImageDeviceChecks() { }

    static void run(Context context) throws IOException {
        Course series = new Course();
        series.name = "Signals 信号";
        series.room = "Lab A";
        series.day = 0;
        series.period = series.endPeriod = 1;
        series.weeks = "1";
        series.color = 0xff008759;
        List<Course> courses = Collections.singletonList(series);
        Bitmap empty = render(context, Collections.emptyList(), PERIODS, MONDAY);
        try {
            series.changes.put(MONDAY, new LessonSchedule.Change(MONDAY, 0, 0, 0, ""));
            checkSame(empty, render(context, courses, PERIODS, MONDAY), "Cancelled course leaked into PNG");
            series.changes.put(MONDAY, new LessonSchedule.Change(MONDAY, NEXT_SUNDAY, 2, 2, "Lab B"));
            checkSame(empty, render(context, courses, PERIODS, MONDAY), "Rescheduled course remained on Monday");
        } finally {
            empty.recycle();
        }

        Course sunday = series.copyFields();
        sunday.day = 6;
        sunday.period = sunday.endPeriod = 2;
        sunday.weeks = "2";
        sunday.room = "Lab B";
        Bitmap moved = render(context, courses, PERIODS, NEXT_SUNDAY);
        int standardHeight = moved.getHeight();
        try {
            check(containsCourseColor(moved, series), "The new week's Sunday column lacks the course color");
            checkSame(moved, render(context, Collections.singletonList(sunday), PERIODS, 20261125),
                    "Cross-week move rendered a different date, period, or room");
        } finally {
            moved.recycle();
        }
        sunday.name = "Studio";
        sunday.color = 0xff8e3a97;
        Bitmap overlap = render(context, Arrays.asList(series, sunday), PERIODS, NEXT_SUNDAY);
        try {
            check(overlap.getHeight() > standardHeight && containsCourseColor(overlap, series)
                            && containsCourseColor(overlap, sunday),
                    "Overlapping courses are missing from the PNG legend");
        } finally {
            overlap.recycle();
        }
        Bitmap dense = render(context, Collections.nCopies(120, sunday),
                Collections.nCopies(20, "09:00-09:45"), NEXT_SUNDAY);
        try {
            check((long) dense.getWidth() * dense.getHeight() <= 3 * 1024 * 1024,
                    "Dense PNG exceeded the pixel budget");
        } finally {
            dense.recycle();
        }
    }

    private static Bitmap render(Context context, List<Course> courses, List<String> periods, int day)
            throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        TimetableImage.write(context, courses, periods, ScheduleDay.millis(MONDAY),
                ScheduleDay.millis(NEXT_SUNDAY), ScheduleDay.millis(day), output);
        byte[] bytes = output.toByteArray();
        check(bytes.length > 8 && bytes[0] == (byte) 0x89 && bytes[1] == 'P' && bytes[2] == 'N'
                && bytes[3] == 'G', "Export is not a PNG");
        Bitmap image = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        check(image != null && image.getWidth() > 0 && image.getHeight() > 0, "Cannot decode exported PNG");
        return image;
    }

    private static boolean containsCourseColor(Bitmap image, Course course) {
        int expected = CoursePalette.courseSurface(course.color, false);
        int[] row = new int[image.getWidth()];
        for (int y = 0; y < image.getHeight(); y += 8) {
            image.getPixels(row, 0, row.length, 0, y, row.length, 1);
            for (int pixel : row) if (pixel == expected) return true;
        }
        return false;
    }

    private static void checkSame(Bitmap reference, Bitmap actual, String message) {
        try {
            check(reference.sameAs(actual), message);
        } finally {
            actual.recycle();
        }
    }
    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
