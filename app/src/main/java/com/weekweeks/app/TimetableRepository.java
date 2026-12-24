package com.weekweeks.app;

import android.content.SharedPreferences;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

import static com.weekweeks.app.StoredTimetableSnapshot.*;

/** One serialization format for edits, backup export and validated restore. */
final class TimetableRepository {
    private static final SecureStorage STORAGE = new SecureStorage("week_weeks_courses_key");
    private TimetableRepository() { }

    static JSONArray courses(List<Course> snapshot) throws Exception {
        JSONArray array = new JSONArray();
        for (Course course : snapshot) {
            if (course.temporary) {
                continue;
            }
            JSONObject object = new JSONObject();
            object.put("id", course.id);
            object.put("day", course.day);
            object.put("period", course.period);
            object.put("endPeriod", course.endPeriod);
            object.put("name", course.name);
            object.put("weeks", course.weeks);
            object.put("room", course.room);
            object.put("teacher", course.teacher);
            object.put("color", course.color);
            StoredTimetableSnapshot.writeLessonChanges(object,course);
            array.put(object);
        }
        return array;
    }

    static JSONArray events(List<PersonalEvent> snapshot) throws Exception {
        JSONArray array = new JSONArray();
        for (PersonalEvent event : snapshot) array.put(writeEvent(event));
        return array;
    }

    static PreferenceTransaction stageCourses(PreferenceTransaction tx, JSONArray courses) throws Exception {
        return tx.put(COURSES_KEY, STORAGE.encrypt(courses.toString())).remove(LEGACY_COURSES_KEY);
    }

    static PreferenceTransaction stageEvents(PreferenceTransaction tx, JSONArray events) throws Exception {
        return tx.put(EVENTS_KEY, STORAGE.encrypt(events.toString()));
    }

    static boolean saveEvents(SharedPreferences prefs, List<PersonalEvent> snapshot) {
        try {
            return SafePreferences.commit(prefs, stageEvents(new PreferenceTransaction(), events(snapshot)));
        } catch (Exception failure) {
            return false;
        }
    }
}
