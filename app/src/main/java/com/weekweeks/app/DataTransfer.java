package com.weekweeks.app;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.lifecycle.ViewModel;
import com.weekweeks.app.data.storage.BackupFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import javax.crypto.BadPaddingException;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One foreground data-management session. File content and passwords never go into a Bundle. */
public final class DataTransfer extends ViewModel {
    enum Format {
        BACKUP("wwbk", "application/octet-stream"), CSV("csv", "text/csv"),
        IMAGE("png", "image/png"), CALENDAR("ics", "text/calendar");
        final String extension, mime;
        Format(String extension, String mime) { this.extension = extension; this.mime = mime; }
    }
    enum Page { HOME, PASSWORD, UNLOCK, PREVIEW, BUSY, CREATE, PICKER }
    private interface Work { Runnable run() throws Exception; }
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private long generation;
    boolean open;
    Page page = Page.HOME;
    Format format;
    long selectedDate;
    int message;
    int problemDay;
    Runnable changed;
    private byte[] document;
    private PreferenceTransaction restore;
    TimetableBackup preview;

    void move(Page next, int feedback) {
        page = next;
        message = feedback;
        if (changed != null) changed.run();
    }

    private void perform(Work task, int error) {
        long request = ++generation;
        move(Page.BUSY, 0);
        worker.execute(() -> {
            Runnable result;
            try {
                result = task.run();
            } catch (TimetableBackup.InvalidSchedule invalid) {
                result = () -> home(R.string.data_bad_schedule);
            } catch (TimetableExport.InvalidLessonTime invalid) {
                result = () -> {
                    problemDay = invalid.date;
                    home(R.string.data_bad_lesson_time);
                };
            } catch (Exception | StackOverflowError failure) {
                result = () -> home(error);
            }
            Runnable delivery = result;
            main.post(() -> {
                if (request == generation && open) delivery.run();
            });
        });
    }

    void export(Context application, Format target, char[] password) {
        format = target;
        long week = selectedDate;
        perform(() -> {
            try {
                SharedPreferences prefs = application.getSharedPreferences(StoredTimetableSnapshot.PREFS_NAME, 0);
                TimetableBackup snapshot = TimetableBackup.capture(prefs, MainActivity.COURSE_COLORS,
                        target == Format.BACKUP);
                for (Course course : snapshot.courses) {
                    if (course.invalidWeeks) return () -> home(R.string.data_bad_weeks);
                }
                byte[] bytes;
                if (target == Format.BACKUP) {
                    String json = snapshot.serialize();
                    TimetableBackup.parse(json, MainActivity.COURSE_COLORS);
                    bytes = BackupFile.encode(json, password);
                } else if (snapshot.courses.isEmpty()) {
                    return () -> home(R.string.data_empty);
                } else if ((target == Format.CALENDAR || target == Format.IMAGE) && !snapshot.calendarSet) {
                    return () -> home(R.string.data_set_term);
                } else if (target == Format.CSV) {
                    bytes = TimetableExport.csv(snapshot.courses);
                } else if (target == Format.CALENDAR) {
                    bytes = TimetableExport.ical(snapshot.courses, snapshot.periods, snapshot.start, snapshot.end);
                } else {
                    LessonSchedule term = new LessonSchedule(snapshot.start, snapshot.end);
                    int monday = ScheduleDay.at(week), sunday = ScheduleDay.shift(monday, 6);
                    boolean any = false;
                    for (Course course : snapshot.courses) {
                        if (!term.between(course, monday, sunday).isEmpty()) { any = true; break; }
                    }
                    if (!any) return () -> home(R.string.data_empty);
                    ByteArrayOutputStream image = new ByteArrayOutputStream();
                    TimetableImage.write(AppLanguage.wrap(application), snapshot.courses, snapshot.periods,
                            snapshot.start, snapshot.end, week, image);
                    bytes = image.toByteArray();
                }
                if (bytes.length == 0) return () -> home(R.string.data_empty);
                return () -> {
                    document = bytes;
                    move(Page.CREATE, 0);
                };
            } finally {
                Arrays.fill(password, '\0');
            }
        }, R.string.data_export_failed);
    }

    void write(ContentResolver resolver, Uri uri) {
        byte[] bytes = document;
        if (bytes == null) { home(R.string.data_export_failed); return; }
        perform(() -> {
            try (OutputStream out = resolver.openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException();
                out.write(bytes);
            }
            return () -> home(R.string.data_saved);
        }, R.string.data_export_failed);
    }

    void read(ContentResolver resolver, Uri uri) {
        format = null;
        perform(() -> {
            byte[] file;
            try (InputStream in = resolver.openInputStream(uri)) {
                if (in == null) throw new IOException();
                file = BackupFile.read(in);
            }
            if (BackupFile.encrypted(file)) return () -> {
                document = file;
                move(Page.UNLOCK, 0);
            };
            return decode(file, new char[0]);
        }, R.string.data_invalid);
    }

    void unlock(char[] password) {
        byte[] file = document;
        perform(() -> decode(file, password), R.string.data_invalid);
    }

    private Runnable decode(byte[] file, char[] password) throws Exception {
        try {
            String json;
            try {
                json = BackupFile.decode(file, password);
            } catch (BadPaddingException badPasswordOrTag) {
                return () -> move(Page.UNLOCK, R.string.data_password_wrong);
            }
            TimetableBackup parsed = TimetableBackup.parse(json, MainActivity.COURSE_COLORS);
            PreferenceTransaction transaction;
            try {
                transaction = parsed.prepare();
            } catch (Exception localFailure) {
                return () -> home(R.string.data_prepare_failed);
            }
            return () -> {
                preview = parsed;
                restore = transaction;
                document = null;
                move(Page.PREVIEW, 0);
            };
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    boolean confirm(SharedPreferences prefs) {
        if (page != Page.PREVIEW || restore == null) return false;
        if (!SafePreferences.commit(prefs, restore)) {
            home(R.string.data_restore_failed);
            return false;
        }
        close();
        return true;
    }

    void home(int feedback) {
        generation++;
        document = null;
        preview = null;
        format = null;
        restore = null;
        move(Page.HOME, feedback);
    }

    void close() {
        changed = null;
        open = false;
        home(0);
    }

    @Override protected void onCleared() {
        close();
        worker.shutdownNow();
    }
}
