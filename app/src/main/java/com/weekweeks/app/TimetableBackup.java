package com.weekweeks.app;

import com.weekweeks.app.theme.FontSizeRules;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static com.weekweeks.app.StoredTimetableSnapshot.*;

/** Explicit allowlist. Keystore keys, provider grants, alarm IDs and diagnostics stay on the device. */
final class TimetableBackup {
    private static final String[] SETTINGS = {"theme_mode", "accent_preset", "show_teacher_name",
            "notifications_enabled", "calendar_name", "calendar_initialized",
            AppFonts.KEY, AppFonts.SIZE_KEY, AppLanguage.KEY, DisplayMode.PREF_KEY};
    private static final String START = "calendar_start_millis", END = "calendar_end_millis";
    private static final String TOTAL = "calendar_total_weeks";
    private final JSONObject settings;
    final List<Course> courses;
    final List<PersonalEvent> events;
    final List<String> periods;
    final long start, end;
    final int changes;
    final boolean calendarSet;

    private TimetableBackup(List<Course> courses, List<PersonalEvent> events, List<String> periods,
                            long start, long end, JSONObject settings, boolean calendarSet) {
        this.courses = courses;
        this.events = events;
        this.periods = periods;
        this.start = start;
        this.end = end;
        this.settings = settings;
        this.calendarSet = calendarSet;
        int count = 0;
        for (Course course : courses) count += course.changes.size();
        for (PersonalEvent event : events) count += event.changes.size();
        changes = count;
    }

    static TimetableBackup capture(SharedPreferences prefs, int[] palette, boolean includeEvents) throws Exception {
        List<String> times;
        boolean configured;
        long start, end;
        try {
            times = readPeriodTimesStrict(prefs);
            boolean hasStart = prefs.contains(START), hasEnd = prefs.contains(END);
            configured = prefs.getBoolean("calendar_initialized", hasStart && hasEnd);
            require(hasStart == hasEnd && configured == hasStart);
            start = AcademicCalendarStore.startMillis(prefs);
            end = AcademicCalendarStore.endMillis(prefs);
            require(ScheduleDay.valid(ScheduleDay.at(start)) && ScheduleDay.valid(ScheduleDay.at(end))
                    && start <= end && AgendaDates.week(start, end) <= TimetableRules.MAX_WEEK);
        } catch (Exception invalid) {
            throw new InvalidSchedule(invalid);
        }
        Courses courses = readCourses(prefs, times.size(), palette);
        Events events = includeEvents ? readEvents(prefs) : new Events(new ArrayList<>(), true);
        if (!courses.readable || !events.readable) throw new IOException("Unreadable data");
        JSONObject settings = new JSONObject();
        Map<String, ?> snapshot = prefs.getAll();
        for (String key : SETTINGS) if (snapshot.containsKey(key)) settings.put(key, snapshot.get(key));
        return new TimetableBackup(courses.items, events.items, times, start, end, settings, configured);
    }

    static final class InvalidSchedule extends IOException {
        InvalidSchedule(Exception cause) { super(cause); }
    }

    String serialize() throws Exception {
        return new JSONObject().put("version", 1)
                .put("courses", TimetableRepository.courses(courses))
                .put("events", TimetableRepository.events(events))
                .put("periods", new JSONArray(periods))
                .put("start", ScheduleDay.at(start)).put("end", ScheduleDay.at(end))
                .put("calendarSet", calendarSet).put("settings", settings).toString();
    }

    private static void require(boolean valid) throws IOException {
        if (!valid) throw new IOException("Invalid backup content");
    }

    // Bound nesting before Android's recursive JSON parser touches an external document.
    private static void checkNesting(String json) throws IOException {
        boolean string = false;
        int depth = 0;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (string && c == '\\') i++;
            else if (c == '"') string = !string;
            else if (!string) {
                if (c == '{' || c == '[') require(++depth <= 12);
                else if (c == '}' || c == ']') require(--depth >= 0);
                else require(c != '\'' && c != '/' && c != '#');
            }
        }
        require(!string && depth == 0);
    }

    static TimetableBackup parse(String json, int[] palette) throws Exception {
        checkNesting(json);
        org.json.JSONTokener parser = new org.json.JSONTokener(json);
        JSONObject data = (JSONObject)parser.nextValue();
        require(parser.nextClean() == 0);
        require(data.length() == 8 && Integer.valueOf(1).equals(data.get("version")));
        JSONArray rawTimes = data.getJSONArray("periods");
        require(rawTimes.length() <= MAX_PERIODS);
        List<String> periods = new ArrayList<>();
        for (int i = 0; i < rawTimes.length(); i++) {
            Object value = rawTimes.get(i);
            require(value instanceof String && ((String)value).matches("[0-9]{1,2}:[0-9]{2}-[0-9]{1,2}:[0-9]{2}"));
            periods.add((String)value);
        }
        require(validatePeriods(periods));
        int first = (Integer)data.get("start"), last = (Integer)data.get("end");
        require(ScheduleDay.valid(first) && ScheduleDay.valid(last) && first <= last);
        long start = ScheduleDay.millis(first), end = ScheduleDay.millis(last);
        require(AgendaDates.week(start, end) <= TimetableRules.MAX_WEEK);
        boolean configured = (Boolean)data.get("calendarSet");
        JSONObject settings = data.getJSONObject("settings");
        int count = 0;
        for (String key : SETTINGS) {
            if (!settings.has(key)) continue;
            count++;
            Object value = settings.get(key);
            switch (key) {
                case "theme_mode": require((Integer)value >= 0 && (Integer)value <= 2); break;
                case "accent_preset": require((Integer)value >= 0 && (Integer)value < UiAccentPalette.COLORS.length); break;
                case AppFonts.KEY: require(Arrays.asList(AppFonts.IDS).contains(value)); break;
                case AppFonts.SIZE_KEY: require(FontSizeRules.normalize((Integer)value) == (Integer)value); break;
                case AppLanguage.KEY: require(Arrays.asList(AppLanguage.IDS).contains(value)); break;
                case DisplayMode.PREF_KEY:
                    require(DisplayMode.fromStoredValue((String)value).storedValue.equals(value)); break;
                case "calendar_name": require(value instanceof String && ((String)value).length() <= 1024); break;
                case "calendar_initialized": require(Boolean.valueOf(configured).equals(value)); break;
                default: require(value instanceof Boolean);
            }
        }
        require(count == settings.length());
        JSONArray rawCourses = data.getJSONArray("courses"), rawEvents = data.getJSONArray("events");
        Courses courses = decodeCourses(rawCourses.toString(), periods.size(), palette, true);
        Events events = decodeEvents(rawEvents.toString());
        require(courses.readable && events.readable);
        for (Course c : courses.items) require(!c.invalidWeeks);
        // A migration-tolerant loader may default missing fields. Fail closed for portable snapshots.
        require(equivalent(rawCourses, TimetableRepository.courses(courses.items)));
        require(equivalent(rawEvents, TimetableRepository.events(events.items)));
        return new TimetableBackup(courses.items, events.items, periods, start, end, settings, configured);
    }

    private static boolean equivalent(Object a, Object b) throws Exception {
        if (a instanceof JSONArray && b instanceof JSONArray) {
            JSONArray left = (JSONArray)a, right = (JSONArray)b;
            if (left.length() != right.length()) return false;
            for (int i = 0; i < left.length(); i++) if (!equivalent(left.get(i), right.get(i))) return false;
            return true;
        }
        if (a instanceof JSONObject && b instanceof JSONObject) {
            JSONObject left = (JSONObject)a, right = (JSONObject)b;
            if (left.length() != right.length()) return false;
            java.util.Iterator<String> keys = left.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if (!equivalent(left.get(key), right.get(key))) return false;
            }
            return true;
        }
        if (a instanceof Number && b instanceof Number) return a.toString().equals(b.toString());
        return a.equals(b);
    }

    /** All parsing and encryption precede the only persistent write. */
    PreferenceTransaction prepare() throws Exception {
        PreferenceTransaction tx = new PreferenceTransaction();
        for (String key : SETTINGS) tx.put(key, settings.has(key) ? settings.get(key) : null);
        if (calendarSet) {
            AcademicCalendarStore.putDates(tx, start, end).put(TOTAL, AgendaDates.week(start, end));
        } else {
            tx.remove(START).remove(END).remove(TOTAL).remove(AcademicCalendarStore.TIME_ZONE_KEY);
        }
        tx.put(PERIOD_TIMES_KEY, new JSONArray(periods).toString());
        TimetableRepository.stageCourses(tx, TimetableRepository.courses(courses));
        TimetableRepository.stageEvents(tx, TimetableRepository.events(events));
        return tx;
    }
}
