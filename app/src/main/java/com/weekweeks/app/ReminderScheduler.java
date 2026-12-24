package com.weekweeks.app;

import android.annotation.SuppressLint;
import android.app.AlarmManager;
import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;


final class ReminderScheduler {
    static final String EXTRA_REQUEST_CODE = "reminder_request_code";
    static final String EXTRA_TRIGGER_AT = "reminder_trigger_at";
    static final String EXTRA_GENERATION = "reminder_schedule_generation";
    static final String KIND_COURSE = "course";
    static final String KIND_EVENT = "event";

    private static final String PREFS_NAME = "week_weeks";
    private static final String STORE_KEY = "class_reminder_schedule_encrypted_v1";
    private static final String LAST_SUBMISSION_OK_KEY = "class_reminder_last_submission_ok";
    private static final String LAST_SUBMISSION_AT_KEY = "class_reminder_last_submission_at";
    private static final String SUBMITTED_GENERATION_KEY = "class_reminder_submitted_generation";
    private static final String SUBMITTED_EXACT_KEY = "class_reminder_submitted_exact";
    private static final String SUBMITTED_AT_KEY = "class_reminder_submitted_at";
    private static final String KEY_ALIAS = "week_weeks_reminder_schedule_key";
    private static final SecureStorage STORAGE = new SecureStorage(KEY_ALIAS);

    private ReminderScheduler() {
    }

    static void replaceSchedule(Context context, List<Entry> entries) {
        replaceSchedule(context, entries, true, true);
    }

    /** A locked data store is unknown, not empty: retain its last readable reminder plan. */
    static void replaceSchedule(Context context, List<Entry> entries,
            boolean coursesReadable, boolean eventsReadable) {
        replaceSchedule(context, entries, System.currentTimeMillis(), coursesReadable, eventsReadable);
    }

    static void replaceSchedule(Context context, List<Entry> entries, long now,
            boolean coursesReadable, boolean eventsReadable) {
        replaceSchedule(context, entries, now, coursesReadable, eventsReadable,
                ReminderSourceRebuilder.sourceFingerprint(context), loadSchedule(context));
    }

    /** Normal persisted edit: leave unchanged system alarms alone, especially those already due. */
    static void updateAfterEdit(Context context, List<Course> courses, List<PersonalEvent> events,
            long now, ReminderPlanBuilder.CourseDetails details, boolean coursesReadable, boolean eventsReadable) {
        if (!notificationsEnabled(context) || (!coursesReadable && !eventsReadable)) return;
        updateSchedule(context, ReminderPlanBuilder.buildForMatching(courses, events, details), now,
                coursesReadable, eventsReadable, ReminderSourceRebuilder.sourceFingerprint(context), loadSchedule(context));
    }

    static void refreshSchedule(Context context, List<Entry> entries,
            boolean coursesReadable, boolean eventsReadable) {
        refreshSchedule(context, entries, System.currentTimeMillis(), coursesReadable, eventsReadable);
    }

    /** A foreground refresh must not revoke an unchanged alarm awaiting delayed delivery. */
    static void refreshSchedule(Context context, List<Entry> entries, long now,
            boolean coursesReadable, boolean eventsReadable) {
        if (!notificationsEnabled(context)) return;
        String fingerprint = ReminderSourceRebuilder.sourceFingerprint(context);
        ScheduleData previous = loadSchedule(context);
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        if (fingerprint != null && fingerprint.equals(previous.sourceFingerprint) && previous.generation > 0
                && previous.readableSources == readableMask(coursesReadable, eventsReadable)
                && prefs.getLong(SUBMITTED_GENERATION_KEY, Long.MIN_VALUE) == previous.generation
                && prefs.getBoolean(LAST_SUBMISSION_OK_KEY, false)
                && prefs.getBoolean(SUBMITTED_EXACT_KEY, false) == canScheduleExactAlarms(context)
                && systemScheduleRetained(context, previous, prefs.getLong(SUBMITTED_AT_KEY, 0L))) {
            if (coursesReadable && eventsReadable) annotateLegacyEntries(context, previous, entries);
            return;
        }
        replaceSchedule(context, entries, now, coursesReadable, eventsReadable, fingerprint, previous);
    }

    /** Stored receipts survive force-stop even though the system removes the app's alarms. */
    private static boolean systemScheduleRetained(Context context, ScheduleData schedule, long submittedAt) {
        if (submittedAt <= 0L) return false;
        try {
            long now = System.currentTimeMillis();
            for (Entry entry : schedule.entries) {
                if (entry.nextAfter(now) <= 0L) continue;
                if (findPendingAlarm(context, entry) == null) return false;
            }
            if (Build.VERSION.SDK_INT >= 30) {
                // Android R+ can retain PendingIntent records after removing their alarms.
                // Like AndroidX's force-stop check, inspect the process-exit history as well.
                ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
                if (manager == null) return false;
                List<ApplicationExitInfo> exits = manager.getHistoricalProcessExitReasons(null, 0, 0);
                if (exits == null) return false;
                for (ApplicationExitInfo exit : exits) {
                    if (exit.getReason() == ApplicationExitInfo.REASON_USER_REQUESTED
                            && exit.getTimestamp() >= submittedAt) return false;
                }
            }
            return true;
        } catch (RuntimeException unavailable) {
            // A device that cannot report retained state needs a conservative full submission.
            return false;
        }
    }

    private static boolean canPublish(Context context, ScheduleData previous,
            boolean coursesReadable, boolean eventsReadable) {
        if (!coursesReadable && !eventsReadable) return false;
        if ((!coursesReadable || !eventsReadable) && previous.generation == Long.MIN_VALUE) {
            // A partial update cannot safely replace an unreadable mixed plan.
            recordSubmissionResult(context, ReminderDiagnosticRules.Code.STORE_FAILED);
            return false;
        }
        return true;
    }

    private static void replaceSchedule(Context context, List<Entry> entries, long now,
            boolean coursesReadable, boolean eventsReadable, String fingerprint, ScheduleData previous) {
        if (!canPublish(context, previous, coursesReadable, eventsReadable)) return;
        long generation = nextGeneration(previous.generation);
        List<Entry> combined = new ArrayList<>();
        Set<Integer> usedCodes = new HashSet<>();
        for (Entry entry : previous.entries) {
            if (!readable(entry, coursesReadable, eventsReadable)) {
                combined.add(entry.assigned(entry.requestCode, generation));
                usedCodes.add(entry.requestCode);
            }
        }
        addFutureEntries(entries, combined, usedCodes, now, generation, coursesReadable, eventsReadable);
        ScheduleData replacement = new ScheduleData(generation, combined, fingerprint,
                readableMask(coursesReadable, eventsReadable));
        if (!publish(context, replacement, previous.entries)) return;
        ReminderDiagnosticRules.Code result = ReminderDiagnosticRules.Code.NO_FUTURE;
        for (Entry entry : combined) {
            result = ReminderDiagnosticRules.mergeSchedule(result,
                    scheduleFirstFuture(context, entry, Math.max(now, System.currentTimeMillis())));
        }
        recordFullSubmission(context, replacement, result);
    }

    private static void updateSchedule(Context context, List<Entry> entries, long now,
            boolean coursesReadable, boolean eventsReadable, String fingerprint, ScheduleData previous) {
        if (!canPublish(context, previous, coursesReadable, eventsReadable)) return;
        Map<String, Entry> oldBySource = uniqueSources(previous.entries);
        Map<String, Entry> newBySource = uniqueSources(entries);
        List<Entry> retained = new ArrayList<>(), canceled = new ArrayList<>(), added = new ArrayList<>();
        Set<Entry> matched = new HashSet<>();
        Set<Integer> usedCodes = new HashSet<>();
        for (Entry old : previous.entries) {
            Entry candidate = newBySource.get(old.sourceKey);
            Entry keep = null;
            if (!readable(old, coursesReadable, eventsReadable)) {
                keep = old;
            } else if (candidate != null && oldBySource.get(old.sourceKey) == old) {
                if (old.sameRule(candidate)) {
                    keep = old;
                } else if (old.samePendingOccurrence(candidate, now) && hasPendingAlarm(context, old)) {
                    // The queued broadcast belongs to the same occurrence. Keep its identity and
                    // watermark, but use the edited course dates or event exclusions after delivery.
                    keep = candidate.withStateOf(old);
                }
            }
            if (keep != null) {
                retained.add(keep);
                usedCodes.add(old.requestCode);
                if (candidate != null) matched.add(candidate);
            } else {
                canceled.add(old);
            }
        }
        List<Entry> unmatched = new ArrayList<>();
        for (Entry entry : entries) if (!matched.contains(entry)) unmatched.add(entry);
        long generation = nextGeneration(previous.generation);
        addFutureEntries(unmatched, added, usedCodes, now, generation, coursesReadable, eventsReadable);
        List<Entry> combined = new ArrayList<>(retained);
        combined.addAll(added);
        ScheduleData replacement = new ScheduleData(generation, combined, fingerprint,
                readableMask(coursesReadable, eventsReadable));
        if (!publish(context, replacement, canceled)) return;

        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        long submittedAt = System.currentTimeMillis();
        ReminderDiagnosticRules.Code result = ReminderDiagnosticRules.Code.NO_FUTURE;
        for (Entry entry : retained) {
            long after = Math.max(now, System.currentTimeMillis());
            if (entry.nextAfter(after) <= 0L) continue;
            try {
                if (findPendingAlarm(context, entry) != null) {
                    // A token with a future rule might still be waiting to deliver its previous
                    // occurrence. Do not re-arm or update its extras. A new batch receipt must
                    // not hide a force-stop that happened since the retained alarm was set.
                    submittedAt = Math.min(submittedAt, prefs.getLong(SUBMITTED_AT_KEY, 0L));
                    result = ReminderDiagnosticRules.mergeSchedule(result,
                            prefs.getBoolean(SUBMITTED_EXACT_KEY, false) ? ReminderDiagnosticRules.Code.SCHEDULE_EXACT
                                    : ReminderDiagnosticRules.Code.SCHEDULE_INEXACT);
                    continue;
                }
            } catch (RuntimeException unavailable) {
                result = ReminderDiagnosticRules.mergeSchedule(result, ReminderDiagnosticRules.Code.SCHEDULE_ERROR);
                continue;
            }
            // The platform lost this token. Recover only its future occurrence, never a past one.
            result = ReminderDiagnosticRules.mergeSchedule(result, scheduleFirstFuture(context, entry, after));
        }
        for (Entry entry : added) {
            result = ReminderDiagnosticRules.mergeSchedule(result,
                    scheduleFirstFuture(context, entry, Math.max(now, System.currentTimeMillis())));
        }
        recordFullSubmission(context, replacement, result, submittedAt);
    }

    private static Map<String, Entry> uniqueSources(List<Entry> entries) {
        Map<String, Entry> result = new HashMap<>();
        for (Entry entry : entries) if (entry.sourceKey != null) {
            // Ambiguous IDs fail closed; never retain or adopt a token for the wrong source.
            result.put(entry.sourceKey, result.containsKey(entry.sourceKey) ? null : entry);
        }
        return result;
    }

    private static void addFutureEntries(List<Entry> entries, List<Entry> destination, Set<Integer> usedCodes,
            long now, long generation, boolean coursesReadable, boolean eventsReadable) {
        for (Entry entry : entries) {
            if (!readable(entry, coursesReadable, eventsReadable) || entry.nextAfter(now) <= 0L) continue;
            int requestCode = entry.requestCode;
            while (!usedCodes.add(requestCode)) requestCode = requestCode == Integer.MAX_VALUE ? 1 : requestCode + 1;
            destination.add(entry.assigned(requestCode, generation));
        }
    }

    private static boolean publish(Context context, ScheduleData replacement, List<Entry> canceled) {
        // A failed commit must leave the old generations AND system alarms intact.
        if (!saveSchedule(context, replacement)) {
            recordSubmissionResult(context, ReminderDiagnosticRules.Code.STORE_FAILED);
            return false;
        }
        cancelEntries(context, canceled);
        return true;
    }

    /** Before any edit, identical source bytes can safely identify unambiguous pre-upgrade alarms. */
    private static void annotateLegacyEntries(Context context, ScheduleData previous, List<Entry> candidates) {
        List<Entry> oldEntries = previous.entries;
        Map<String, Entry> bySource = uniqueSources(candidates);
        Map<Entry, Entry> matches = new HashMap<>();
        Set<String> seen = new HashSet<>(), ambiguous = new HashSet<>();
        for (Entry old : oldEntries) {
            if (old.sourceKey != null) seen.add(old.sourceKey);
        }
        for (Entry old : oldEntries) {
            if (old.sourceKey != null) continue;
            Entry only = null;
            for (Entry candidate : bySource.values()) {
                if (candidate == null || !old.matchesLegacyRule(candidate)) continue;
                if (only != null) { only = null; break; }
                only = candidate;
            }
            if (only != null) {
                matches.put(old, only);
                if (!seen.add(only.sourceKey)) ambiguous.add(only.sourceKey);
            }
        }
        List<Entry> annotated = new ArrayList<>();
        boolean changed = false;
        for (Entry old : oldEntries) {
            Entry match = matches.get(old);
            if (match != null && !ambiguous.contains(match.sourceKey)) {
                annotated.add(match.withStateOf(old));
                changed = true;
            } else {
                annotated.add(old);
            }
        }
        if (changed && !saveSchedule(context, new ScheduleData(previous.generation, annotated,
                previous.sourceFingerprint, previous.readableSources))) {
            // The old plan is still valid and the alarm receipt remains valid; retry metadata only.
            ReminderDiagnostics.recordSchedule(context, ReminderDiagnosticRules.Code.STORE_FAILED);
        }
    }

    private static boolean readable(Entry entry, boolean coursesReadable, boolean eventsReadable) {
        return KIND_EVENT.equals(entry.kind) ? eventsReadable : coursesReadable;
    }

    private static int readableMask(boolean coursesReadable, boolean eventsReadable) {
        return (coursesReadable ? 1 : 0) | (eventsReadable ? 2 : 0);
    }

    static boolean notificationsEnabled(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean("notifications_enabled", true);
    }

    static void rescheduleStored(Context context) {
        if (!notificationsEnabled(context)) {
            ReminderDiagnostics.recordSchedule(context, ReminderDiagnosticRules.Code.APP_REMINDERS_OFF);
            return;
        }
        ScheduleData schedule = loadSchedule(context);
        if (schedule.generation == Long.MIN_VALUE) {
            recordSubmissionResult(context, ReminderDiagnosticRules.Code.STORE_FAILED);
            return;
        }
        long now = System.currentTimeMillis();
        ReminderDiagnosticRules.Code result = ReminderDiagnosticRules.Code.NO_FUTURE;
        for (Entry entry : schedule.entries) {
            result = ReminderDiagnosticRules.mergeSchedule(result, scheduleFirstFuture(context, entry, now));
        }
        recordFullSubmission(context, schedule, result);
    }

    // Returns whether this delivery is current and may notify, not whether a later alarm exists.
    // A course's final occurrence must still notify, even if there is nothing left to schedule.
    static boolean scheduleNextFromBroadcast(Context context, Intent deliveredIntent) {
        if (!notificationsEnabled(context)) {
            ReminderDiagnostics.recordReceive(context, ReminderDiagnosticRules.Code.APP_REMINDERS_OFF);
            return false;
        }
        if (deliveredIntent == null || !deliveredIntent.hasExtra(EXTRA_REQUEST_CODE)
                || !deliveredIntent.hasExtra(EXTRA_GENERATION)) {
            ReminderDiagnostics.recordReceive(context, ReminderDiagnosticRules.Code.RECEIVE_INVALID);
            return false;
        }
        int requestCode = deliveredIntent.getIntExtra(EXTRA_REQUEST_CODE, 0);
        long generation = deliveredIntent.getLongExtra(EXTRA_GENERATION, Long.MIN_VALUE);
        ScheduleData current = loadSchedule(context);
        if (current.generation == Long.MIN_VALUE) {
            ReminderDiagnostics.recordReceive(context, ReminderDiagnosticRules.Code.STORE_FAILED);
            return false;
        }
        Entry entry = current.entryForRequestCode(requestCode);
        if (generation == Long.MIN_VALUE || generation != (entry == null ? current.generation : entry.generation)) {
            ReminderDiagnostics.recordReceive(context, ReminderDiagnosticRules.Code.RECEIVE_STALE);
            return false;
        }
        if (entry == null) {
            ReminderDiagnostics.recordReceive(context, ReminderDiagnosticRules.Code.RECEIVE_UNKNOWN_ENTRY);
            return false;
        }
        long deliveredAt = deliveredIntent.getLongExtra(EXTRA_TRIGGER_AT, 0L);
        if (deliveredAt <= entry.lastDeliveredAt) {
            ReminderDiagnostics.recordReceive(context, deliveredAt > 0L ? ReminderDiagnosticRules.Code.RECEIVE_STALE
                    : ReminderDiagnosticRules.Code.RECEIVE_INVALID);
            return false;
        }
        if ((entry.pendingTriggerAt > 0L && entry.pendingTriggerAt != deliveredAt)
                || entry.nextAfter(deliveredAt - 1) != deliveredAt) {
            ReminderDiagnostics.recordReceive(context, ReminderDiagnosticRules.Code.RECEIVE_INVALID);
            return false;
        }
        Entry continuation = entry.delivered(deliveredAt);
        ScheduleData consumed = current.replacing(entry, continuation);
        boolean deliveryRecorded = saveSchedule(context, consumed);
        ReminderDiagnostics.recordReceive(context, ReminderDiagnosticRules.Code.RECEIVE_ACCEPTED);
        ReminderDiagnosticRules.Code submitted = scheduleFirstFuture(context, continuation,
                Math.max(System.currentTimeMillis(), deliveredAt));
        if (continuation.triggerChanged && !saveSchedule(context, consumed)) deliveryRecorded = false;
        // Do not drop a valid current reminder if receipt persistence fails, or let a successful
        // continuation hide a failed receipt or another entry's failed alarm submission.
        if (!deliveryRecorded) {
            recordSubmissionResult(context, ReminderDiagnosticRules.Code.STORE_FAILED);
        } else if (ReminderDiagnosticRules.scheduleSucceeded(submitted)) {
            ReminderDiagnostics.recordSchedule(context, submitted);
        } else {
            recordSubmissionResult(context, submitted);
        }
        return true;
    }

    @SuppressLint("ApplySharedPref") // 保存 tombstone 失败时兜底清空，必须同步落盘，避免下次启动恢复旧提醒
    static void clear(Context context) {
        ScheduleData previous = loadSchedule(context);
        ScheduleData tombstone = new ScheduleData(
                nextGeneration(previous.generation),
                new ArrayList<>()
        );
        boolean saved = saveSchedule(context, tombstone);
        if (!saved) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(STORE_KEY, "")
                    .commit();
        }
        cancelEntries(context, previous.entries);
        recordSubmissionResult(context, saved ? ReminderDiagnosticRules.Code.NO_FUTURE : ReminderDiagnosticRules.Code.STORE_FAILED);
    }

    static Status status(Context context) {
        ScheduleData stored = loadSchedule(context);
        List<Entry> entries = stored.entries;
        long now = System.currentTimeMillis();
        long nextTriggerAt = -1L;
        int pendingCourses = 0;
        for (Entry entry : entries) {
            long candidate = entry.nextAfter(now);
            if (candidate <= 0L) {
                continue;
            }
            pendingCourses++;
            if (nextTriggerAt <= 0L || candidate < nextTriggerAt) {
                nextTriggerAt = candidate;
            }
        }
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        boolean submissionOk = prefs.getBoolean(LAST_SUBMISSION_OK_KEY, entries.isEmpty());
        long submittedAt = prefs.getLong(LAST_SUBMISSION_AT_KEY, 0L);
        return new Status(
                pendingCourses,
                nextTriggerAt,
                submissionOk,
                submittedAt,
                canScheduleExactAlarms(context),
                stored.generation != Long.MIN_VALUE
        );
    }

    private static long nextGeneration(long previousGeneration) {
        long candidate = System.currentTimeMillis() * 1024L
                + (android.os.SystemClock.elapsedRealtimeNanos() & 1023L);
        return Math.max(candidate, previousGeneration + 1L);
    }

    private static PendingIntent findPendingAlarm(Context context, Entry entry) {
        return PendingIntent.getBroadcast(context, entry.requestCode, new Intent(context, ClassReminderReceiver.class),
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
    }

    private static boolean hasPendingAlarm(Context context, Entry entry) {
        try {
            return findPendingAlarm(context, entry) != null;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private static void cancelEntries(Context context, List<Entry> entries) {
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        for (Entry entry : entries) {
            PendingIntent pendingIntent = findPendingAlarm(context, entry);
            if (pendingIntent != null) {
                if (alarmManager != null) alarmManager.cancel(pendingIntent);
                pendingIntent.cancel();
            }
        }
    }

    private static ReminderDiagnosticRules.Code scheduleFirstFuture(Context context, Entry entry, long afterMillis) {
        long triggerAt = entry.nextAfter(afterMillis);
        if (triggerAt <= 0L) return ReminderDiagnosticRules.Code.NO_FUTURE;
        ReminderDiagnosticRules.Code result = submitAlarm(context, entry, triggerAt);
        if (ReminderDiagnosticRules.scheduleSucceeded(result)) entry.submitted(triggerAt);
        return result;
    }

    private static ReminderDiagnosticRules.Code submitAlarm(Context context, Entry entry, long triggerAt) {
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null) return ReminderDiagnosticRules.Code.ALARM_UNAVAILABLE;
        PendingIntent pendingIntent = null;
        try {
            Intent intent = entry.toIntent(context);
            intent.putExtra(EXTRA_TRIGGER_AT, triggerAt);
            long startAt = ReminderTiming.startAt(triggerAt, entry.leadMinutes);
            intent.putExtra(ClassReminderReceiver.EXTRA_START_AT, startAt);
            intent.putExtra(ClassReminderReceiver.EXTRA_END_AT, ReminderTiming.endAt(startAt, entry.time));
            pendingIntent = PendingIntent.getBroadcast(context, entry.requestCode, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            if (canScheduleExactAlarms(context)) {
                try {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent);
                    return ReminderDiagnosticRules.Code.SCHEDULE_EXACT;
                } catch (SecurityException permissionChanged) {
                    // Permission may change between inspection and submission; retain a real fallback.
                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent);
                    return ReminderDiagnosticRules.Code.SCHEDULE_INEXACT;
                }
            }
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent);
            return ReminderDiagnosticRules.Code.SCHEDULE_INEXACT;
        } catch (SecurityException denied) {
            discardFailedSubmission(alarmManager, pendingIntent);
            return ReminderDiagnosticRules.Code.SCHEDULE_SECURITY_ERROR;
        } catch (RuntimeException failed) {
            discardFailedSubmission(alarmManager, pendingIntent);
            return ReminderDiagnosticRules.Code.SCHEDULE_ERROR;
        }
    }

    private static void discardFailedSubmission(AlarmManager manager, PendingIntent pending) {
        if (pending != null) {
            // A token created before set() failed is not evidence that an alarm is pending.
            try { manager.cancel(pending); } catch (RuntimeException unavailable) { /* best effort */ }
            try { pending.cancel(); } catch (RuntimeException unavailable) { /* best effort */ }
        }
    }

    static boolean canScheduleExactAlarms(Context context) {
        if (Build.VERSION.SDK_INT < 31) {
            return true;
        }
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        try { return alarmManager != null && alarmManager.canScheduleExactAlarms(); }
        catch (RuntimeException unavailable) { return false; }
    }

    @SuppressLint("ApplySharedPref") // BroadcastReceiver 路径下进程可能被回收，必须同步落盘
    private static void recordSubmissionResult(Context context, ReminderDiagnosticRules.Code result) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(LAST_SUBMISSION_OK_KEY, ReminderDiagnosticRules.scheduleSucceeded(result))
                .putLong(LAST_SUBMISSION_AT_KEY, System.currentTimeMillis())
                .commit();
        ReminderDiagnostics.recordSchedule(context, result);
    }

    /** Persist the receipt only after every alarm in this generation was submitted successfully. */
    private static void recordFullSubmission(Context context, ScheduleData schedule,
            ReminderDiagnosticRules.Code result) {
        recordFullSubmission(context, schedule, result, System.currentTimeMillis());
    }

    private static void recordFullSubmission(Context context, ScheduleData schedule,
            ReminderDiagnosticRules.Code result, long submittedAt) {
        // Batch the exact per-series triggers into one encrypted write. This also covers
        // boot/permission restores and recovery of a missing token during an ordinary edit.
        if (schedule.hasNewTriggers() && !saveSchedule(context, schedule)) {
            recordSubmissionResult(context, ReminderDiagnosticRules.Code.STORE_FAILED);
            return;
        }
        recordSubmissionResult(context, result);
        if (schedule.sourceFingerprint == null || !ReminderDiagnosticRules.scheduleSucceeded(result)) return;
        // A security race may have fallen back to inexact even while the capability query says true.
        // Keep that mismatch visible to the next foreground retry instead of caching it as exact.
        boolean exact = result != ReminderDiagnosticRules.Code.SCHEDULE_INEXACT
                && canScheduleExactAlarms(context);
        if (!SafePreferences.commit(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
                new PreferenceTransaction().put(SUBMITTED_GENERATION_KEY, schedule.generation)
                        .put(SUBMITTED_EXACT_KEY, exact).put(SUBMITTED_AT_KEY, submittedAt))) {
            recordSubmissionResult(context, ReminderDiagnosticRules.Code.STORE_FAILED);
        }
    }

    private static boolean saveSchedule(Context context, ScheduleData schedule) {
        try {
            JSONArray array = new JSONArray();
            for (Entry entry : schedule.entries) {
                array.put(entry.toJson(schedule.generation));
            }
            JSONObject payload = new JSONObject();
            payload.put("generation", schedule.generation);
            if (schedule.sourceFingerprint != null) payload.put("sourceFingerprint", schedule.sourceFingerprint);
            payload.put("readableSources", schedule.readableSources);
            payload.put("entries", array);
            String encrypted = STORAGE.encrypt(payload.toString());
            // A failed SharedPreferences commit still changes its in-memory cache.
            // Restore the previous generation too, otherwise unchanged pending alarms
            // would be rejected as stale after this method reports a save failure.
            return SafePreferences.commit(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
                    new PreferenceTransaction().put(STORE_KEY, encrypted));
        } catch (Exception ignored) {
            return false;
        }
    }

    private static ScheduleData loadSchedule(Context context) {
        List<Entry> entries = new ArrayList<>();
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String encrypted = prefs.getString(STORE_KEY, null);
        if (encrypted == null || encrypted.isEmpty()) {
            return new ScheduleData(0L, entries);
        }
        try {
            String decoded = STORAGE.decrypt(encrypted);
            long generation = 0L;
            String fingerprint = null;
            int readableSources = 0;
            JSONArray array;
            if (decoded.trim().startsWith("[")) {
                array = new JSONArray(decoded);
            } else {
                JSONObject payload = new JSONObject(decoded);
                generation = payload.optLong("generation", 0L);
                fingerprint = payload.optString("sourceFingerprint", null);
                // Previous versions only stored a fingerprint for fully readable sources.
                readableSources = payload.optInt("readableSources", fingerprint == null ? 0 : 3);
                array = payload.optJSONArray("entries");
                if (array == null) {
                    return new ScheduleData(generation, entries);
                }
            }
            for (int i = 0; i < array.length(); i++) {
                Entry entry = Entry.fromJson(array.optJSONObject(i), generation);
                if (entry != null) {
                    entries.add(entry);
                }
            }
            return new ScheduleData(generation, entries, fingerprint, readableSources);
        } catch (Exception ignored) {
            // Keep the encrypted payload intact. Opening the app can rebuild it from course data.
        }
        return new ScheduleData(Long.MIN_VALUE, entries);
    }


    static final class Entry {
        final int requestCode;
        final String name;
        final String time;
        final String room;
        final int leadMinutes;
        final long[] triggerTimes;
        /** {@link #KIND_COURSE} or {@link #KIND_EVENT}; selects the notification wording. */
        final String kind;
        final RepeatAlarm repeatAlarm;
        final String sourceKey; // null for plans written before source identities were stored
        final long generation; // an unchanged entry can outlive multiple plan revisions
        final long lastDeliveredAt; // only occurrences after this instant may deliver again
        // A course date list or repeat rule cannot identify a delayed occurrence. Zero means unknown (legacy)
        // or consumed; only a successful AlarmManager submission supplies a new trigger.
        private long pendingTriggerAt;
        private boolean triggerChanged;

        Entry(int requestCode, String name, String time, String room, int leadMinutes, long[] triggerTimes) {
            this(requestCode, name, time, room, leadMinutes, triggerTimes, KIND_COURSE);
        }

        Entry(int requestCode, String name, String time, String room, int leadMinutes, long[] triggerTimes, String kind) {
            this(requestCode, name, time, room, leadMinutes, triggerTimes, kind, null, null);
        }

        Entry(int requestCode, String name, String time, String room, int leadMinutes, long[] triggerTimes,
                String kind, RepeatAlarm repeatAlarm, String sourceKey) {
            this(requestCode, name, time, room, leadMinutes, triggerTimes, kind, repeatAlarm, sourceKey, Long.MIN_VALUE, 0L);
        }

        private Entry(int requestCode, String name, String time, String room, int leadMinutes, long[] triggerTimes,
                String kind, RepeatAlarm repeatAlarm, String sourceKey, long generation, long lastDeliveredAt) {
            this.repeatAlarm = repeatAlarm;
            this.kind = KIND_EVENT.equals(kind) ? KIND_EVENT : KIND_COURSE;
            this.requestCode = requestCode;
            this.name = name == null ? "" : name;
            this.time = time == null ? "" : time;
            this.room = room == null ? "" : room;
            this.leadMinutes = leadMinutes;
            this.triggerTimes = triggerTimes == null ? new long[0] : triggerTimes.clone();
            Arrays.sort(this.triggerTimes);
            this.sourceKey = sourceKey;
            this.generation = generation;
            this.lastDeliveredAt = lastDeliveredAt;
        }

        Entry assigned(int code, long generation) {
            return new Entry(code, name, time, room, leadMinutes, triggerTimes, kind, repeatAlarm, sourceKey, generation, 0L);
        }

        Entry withStateOf(Entry old) {
            Entry updated = new Entry(old.requestCode, name, time, room, leadMinutes, triggerTimes, kind,
                    repeatAlarm, sourceKey, old.generation, old.lastDeliveredAt);
            updated.pendingTriggerAt = old.pendingTriggerAt;
            return updated;
        }

        Entry delivered(long at) {
            return new Entry(requestCode, name, time, room, leadMinutes, triggerTimes, kind, repeatAlarm, sourceKey, generation, at);
        }

        private boolean tracksPendingTrigger() {
            return KIND_COURSE.equals(kind) || repeatAlarm != null;
        }

        void submitted(long at) {
            if (tracksPendingTrigger() && at != pendingTriggerAt) {
                pendingTriggerAt = at;
                triggerChanged = true;
            }
        }

        long nextAfter(long after) {
            long cutoff = Math.max(after, lastDeliveredAt);
            return repeatAlarm == null ? TimetableRules.nextTriggerAfter(triggerTimes, cutoff)
                    : repeatAlarm.next(cutoff, leadMinutes);
        }

        boolean sameRule(Entry other) {
            return samePayloadAndRepeat(other) && Arrays.equals(triggerTimes, other.triggerTimes);
        }

        boolean matchesLegacyRule(Entry full) {
            if (!samePayloadAndRepeat(full)) return false;
            if (repeatAlarm != null) return Arrays.equals(triggerTimes, full.triggerTimes);
            // Old plans kept only the suffix of triggers after publication time.
            int offset = full.triggerTimes.length - triggerTimes.length;
            if (triggerTimes.length == 0 || offset < 0) return false;
            for (int i = 0; i < triggerTimes.length; i++) if (triggerTimes[i] != full.triggerTimes[offset + i]) return false;
            return true;
        }

        boolean samePendingOccurrence(Entry other, long now) {
            if (pendingTriggerAt <= lastDeliveredAt || !samePayloadAndBaseRule(other)) return false;
            // Course exceptions change the date array itself. For events only the exclusions of
            // a repeating rule may differ. Never infer a legacy alarm from the nearest date.
            if (KIND_EVENT.equals(kind) && (repeatAlarm == null || !Arrays.equals(triggerTimes, other.triggerTimes))) return false;
            // Match the actual trigger (which may be on a different day from the event), not
            // today's date. Restoring an earlier future occurrence must preempt a later alarm.
            return nextAfter(pendingTriggerAt - 1L) == pendingTriggerAt
                    && other.nextAfter(pendingTriggerAt - 1L) == pendingTriggerAt
                    && (pendingTriggerAt <= now || other.nextAfter(Math.max(now, lastDeliveredAt)) == pendingTriggerAt);
        }

        private boolean samePayloadAndRepeat(Entry other) {
            return samePayloadAndBaseRule(other)
                    && (repeatAlarm == null || repeatAlarm.excluded.equals(other.repeatAlarm.excluded));
        }

        private boolean samePayloadAndBaseRule(Entry other) {
            if (!kind.equals(other.kind) || !name.equals(other.name) || !time.equals(other.time)
                    || !room.equals(other.room) || leadMinutes != other.leadMinutes) return false;
            RepeatAlarm a = repeatAlarm, b = other.repeatAlarm;
            if (a == null || b == null) return a == b;
            return a.start == b.start && a.until == b.until && a.mask == b.mask && a.minute == b.minute
                    && a.endMinute == b.endMinute;
        }

        Intent toIntent(Context context) {
            Intent intent = new Intent(context, ClassReminderReceiver.class);
            intent.putExtra(ClassReminderReceiver.EXTRA_COURSE_NAME, name);
            intent.putExtra(ClassReminderReceiver.EXTRA_COURSE_TIME, time);
            intent.putExtra(ClassReminderReceiver.EXTRA_COURSE_ROOM, room);
            intent.putExtra(ClassReminderReceiver.EXTRA_REMINDER_MINUTES, leadMinutes);
            intent.putExtra(ClassReminderReceiver.EXTRA_KIND, kind);
            intent.putExtra(EXTRA_REQUEST_CODE, requestCode);
            intent.putExtra(EXTRA_GENERATION, generation);
            return intent;
        }

        JSONObject toJson(long planGeneration) throws Exception {
            JSONObject object = new JSONObject();
            object.put("requestCode", requestCode);
            object.put("name", name);
            object.put("time", time);
            object.put("room", room);
            object.put("leadMinutes", leadMinutes);
            object.put("kind", kind);
            if (sourceKey != null) object.put("sourceKey", sourceKey);
            if (generation != planGeneration) object.put("generation", generation);
            if (lastDeliveredAt > 0L) object.put("lastDeliveredAt", lastDeliveredAt);
            if (pendingTriggerAt > 0L) object.put("pendingTriggerAt", pendingTriggerAt);
            JSONArray times = new JSONArray();
            for (long triggerTime : triggerTimes) {
                times.put(triggerTime);
            }
            if(repeatAlarm!=null) object.put("repeatAlarm",repeatAlarm.encode());
            object.put("triggerTimes", times);
            return object;
        }

        static Entry fromJson(JSONObject object, long planGeneration) {
            if (object == null) {
                return null;
            }
            JSONArray times = object.optJSONArray("triggerTimes");
            if (times == null) {
                return null;
            }
            long[] triggerTimes = new long[times.length()];
            for (int i = 0; i < times.length(); i++) {
                triggerTimes[i] = times.optLong(i, -1L);
            }
            Entry entry = new Entry(
                    object.optInt("requestCode", 0),
                    object.optString("name", ""),
                    object.optString("time", ""),
                    object.optString("room", ""),
                    object.optInt("leadMinutes", 30),
                    triggerTimes,
                    object.optString("kind", KIND_COURSE), RepeatAlarm.decode(object.optJSONObject("repeatAlarm")),
                    object.optString("sourceKey", null), object.optLong("generation", planGeneration),
                    object.optLong("lastDeliveredAt", 0L)
            );
            if (entry.tracksPendingTrigger()) entry.pendingTriggerAt = object.optLong("pendingTriggerAt", 0L);
            return entry;
        }

    }

    static final class Status {
        final int pendingCourses;
        final long nextTriggerAt;
        final boolean submissionOk;
        final long submittedAt;
        final boolean exactAlarmAllowed;
        final boolean scheduleReadable;

        Status(
                int pendingCourses,
                long nextTriggerAt,
                boolean submissionOk,
                long submittedAt,
                boolean exactAlarmAllowed,
                boolean scheduleReadable
        ) {
            this.pendingCourses = pendingCourses;
            this.nextTriggerAt = nextTriggerAt;
            this.submissionOk = submissionOk;
            this.submittedAt = submittedAt;
            this.exactAlarmAllowed = exactAlarmAllowed;
            this.scheduleReadable = scheduleReadable;
        }
    }

    private static final class ScheduleData {
        final long generation;
        final List<Entry> entries;
        final String sourceFingerprint;
        final int readableSources;

        ScheduleData(long generation, List<Entry> entries) {
            this(generation, entries, null, 0);
        }

        ScheduleData(long generation, List<Entry> entries, String sourceFingerprint, int readableSources) {
            this.generation = generation;
            this.entries = new ArrayList<>(entries);
            this.sourceFingerprint = sourceFingerprint;
            this.readableSources = readableSources;
        }

        boolean hasNewTriggers() {
            for (Entry entry : entries) if (entry.triggerChanged) return true;
            return false;
        }

        ScheduleData replacing(Entry entry, Entry replacement) {
            List<Entry> updated = new ArrayList<>(entries);
            updated.set(updated.indexOf(entry), replacement);
            return new ScheduleData(generation, updated, sourceFingerprint, readableSources);
        }

        Entry entryForRequestCode(int requestCode) {
            for (Entry entry : entries) {
                if (entry.requestCode == requestCode) {
                    return entry;
                }
            }
            return null;
        }
    }
}
