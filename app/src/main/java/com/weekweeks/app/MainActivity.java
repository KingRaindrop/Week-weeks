package com.weekweeks.app;

import com.weekweeks.app.TimetableView.SwipeTarget;
import com.weekweeks.app.theme.FontSizeRules;
import com.weekweeks.app.ui.settings.AdaptiveSettingsPanel;
import com.weekweeks.app.ui.settings.SettingsRowContent;

import android.annotation.SuppressLint;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.SwitchCompat;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputFilter;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;

import org.json.JSONArray;

import com.weekweeks.app.importer.TimetableDocument;
import com.weekweeks.app.notification.LegacyAlarms;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;


public class MainActivity extends AppCompatActivity {
    private static final String PREFS_NAME = "week_weeks";
    private static final String LEGACY_COURSES_KEY = "courses";
    private static final String COURSES_KEY = "courses_encrypted_v2";
    private static final String THEME_KEY = "theme_mode";
    private static final String ACCENT_KEY = "accent_preset";
    private static final String SHOW_TEACHER_KEY = "show_teacher_name";
    // Keep existing preset indices stable for saved preferences.
    private static final int[][] ACCENT_PRESETS = UiAccentPalette.COLORS;
    private static final int DEFAULT_ACCENT_PRESET = UiAccentPalette.CORAL_INDEX;
    private static final String REMINDER_CODES_KEY = "class_reminder_codes";
    private static final String NOTIFICATIONS_ENABLED_KEY = "notifications_enabled";
    private static final String PERIOD_TIMES_KEY = "period_times_v1";
    private static final String CALENDAR_START_KEY = "calendar_start_millis";
    private static final String EVENTS_KEY = "personal_events_encrypted_v1";
    private static final String CALENDAR_END_KEY = "calendar_end_millis";
    private static final String CALENDAR_WEEKS_KEY = "calendar_total_weeks";
    private static final String CALENDAR_NAME_KEY = "calendar_name";
    // 首次安装引导：从未保存过校历（且也没有旧版遗留的校历数据）时，强制要求设置开学日/散学日
    private static final String CALENDAR_INITIALIZED_KEY = "calendar_initialized";
    private static final int MAX_FIELD_LENGTH = TimetableRules.MAX_COURSE_FIELD_LENGTH;
    private static final int MAX_COURSES = 200;
    private static final int REQUEST_IMPORT_FILE = 40;
    private static final int MAX_STREAM_BYTES = 2 * 1024 * 1024;
    private static final long PROGRESS_REFRESH_MS = 5000L;
    private static final int REQUEST_POST_NOTIFICATIONS = 61;
    private static final int LONG_CLASS_REMINDER_MINUTES = 30;
    private static final int SHORT_CLASS_REMINDER_MINUTES = 10;
    private static final int FLOATING_START_MINUTES = 20;
    private static final int MAX_PERIODS = 20;
    static final String EXTRA_SHOW_REMINDER_POPUP = "show_reminder_popup";
    static final String EXTRA_REMINDER_COURSE_NAME = "reminder_course_name";
    static final String EXTRA_REMINDER_COURSE_TIME = "reminder_course_time";
    static final String EXTRA_REMINDER_COURSE_ROOM = "reminder_course_room";
    static final String EXTRA_REMINDER_LEAD_MINUTES = "reminder_lead_minutes";
    private static final String EXTRA_SEND_REMINDER_TEST_NOTIFICATION = "send_reminder_test_notification";
    private static final int DAY_SWIPE_MIN_DISTANCE_DP = 72;
    private String[] dayNames;
    private static final String[] DEFAULT_PERIOD_TIMES = StoredTimetableSnapshot.DEFAULT_PERIOD_TIMES;
    static final int[] COURSE_COLORS = CoursePalette.appendColors(new int[]{
            Course.DEFAULT_COLOR,
            Color.rgb(68, 111, 166),
            Color.rgb(91, 126, 84),
            Color.rgb(132, 100, 151),
            Color.rgb(174, 105, 92),
            Color.rgb(172, 126, 58),
            Color.rgb(67, 135, 108),
            Color.rgb(89, 109, 158),
            Color.rgb(145, 91, 119),
            Color.rgb(118, 113, 79)
    });
    private String[] courseColorNames;
    private final List<Course> courses = new ArrayList<>();
    private final List<PersonalEvent> personalEvents = new ArrayList<>();
    /** Survives rotation, not process death. This object never holds a window or Activity. */
    public static final class UndoState extends ViewModel {
        EventUndo pending;
    }
    private UndoState undoState;
    private DataTransfer dataTransfer;
    private DataManagementDialog dataDialog;
    private Snackbar undoBar;
    private final Runnable expireUndo = this::clearEventUndo;
    /** Stored events could not be decrypted: never overwrite them. */
    private boolean eventsLocked = false;
    private final Map<Long,Course> shownLessons = new HashMap<>();
    private final Map<Long,PersonalEvent> shownEvents = new HashMap<>();
    private LessonChangeDialog activeLessonChange;
    private int detailLessonDate, detailEventDate, editEventDate;
    private LessonSchedule lessons() { return new LessonSchedule(calendarStartMillis(),calendarEndMillis()); }
    private Course shownLesson(long id) { Course c=shownLessons.get(id); return c!=null ? c : findCourseById(id); }
    private PersonalEvent shownEvent(long id) { PersonalEvent e=shownEvents.get(id); return e!=null ? e : findPersonalEvent(id); }
    private Course lessonAt(Course base,int date) {
        if(base==null || date==0) return base;
        LessonSchedule.Change change=base.changes.get(date);
        return lessons().active(base,date) && (change==null || change.target!=0) ? LessonSchedule.project(base,date,change) : null;
    }
    // View handles are separate from stored IDs: two occurrences of a series can share the same day.
    private long viewHandle(long base,int source) {
        long value=(base^(0x9e3779b97f4a7c15L*source))*0x632be59bd9b4e019L;
        return value|Long.MIN_VALUE;
    }
    private long lessonHandle(Course c) {
        long handle=c.id;
        if(c.sourceDate!=0) {
            Course previous=shownLessons.get(handle);
            if(coursesHaveChange(c) || previous!=null && previous.sourceDate!=c.sourceDate) {
                handle=viewHandle(c.id,c.sourceDate);
                while(findCourseById(handle)!=null || (shownLessons.containsKey(handle) &&
                        (shownLessons.get(handle).id!=c.id || shownLessons.get(handle).sourceDate!=c.sourceDate))) handle++;
            }
        }
        shownLessons.put(handle,c); return handle;
    }
    private boolean coursesHaveChange(Course c) { Course base=findCourseById(c.id); return base!=null && base.changes.containsKey(c.sourceDate); }
    private long eventHandle(PersonalEvent e) {
        long handle=e.id;
        if(e.sourceDate!=0) { handle=viewHandle(e.id,e.sourceDate);
            while(findPersonalEvent(handle)!=null || shownEvents.containsKey(handle)) handle++;
        }
        shownEvents.put(handle,e); return handle;
    }
    private final List<String> periodTimes = new ArrayList<>();
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Handler minuteHandler = new Handler(Looper.getMainLooper());
    private final Runnable minuteTick = new Runnable() {
        @Override
        public void run() {
            refreshTimedUi();
            scheduleMinuteTick();
        }
    };
    private TimetableView pastelTimetable;
    private long pastelBrowseDate; // 0 follows today; otherwise a date in the browsed week.
    private String browseTimeZoneId = java.util.TimeZone.getDefault().getID();
    private CourseBottomSheet activeEventEditor;
    private long activeEventId;
    private boolean eventFromMine;
    private MyEventsPage.Controller minePage;
    private long nextMineOccurrenceRefresh = Long.MAX_VALUE;
    private Bundle pendingEventRestore;
    private final ModalCoordinator modalCoordinator = new ModalCoordinator();
    private final List<CourseBottomSheet> modalSheets = new ArrayList<>();
    private CourseBottomSheet activeCourseDetail;
    private long activeCourseDetailId;
    private boolean pendingCourseDetailRestore;
    private AlertDialog outsideTermDialog;
    private CourseBottomSheet activeCourseEditor;
    private long activeCourseId;
    private Bundle pendingCourseRestore;
    private CourseBottomSheet activeEventDetail;
    private long activeEventDetailId;
    private Bundle pendingDetailRestore;
    private CourseBottomSheet activePasteImport;
    private Bundle pendingPasteRestore;
    private interface SettingsDraftCapture { Bundle capture(); }
    private SettingsDraftCapture settingsDraftCapture;
    private SettingsDraftCapture periodRuleDraftCapture;
    private AlertDialog activePeriodRuleDialog;
    private Bundle pendingSettingsRestore;
    private Bundle pendingPeriodRuleRestore;
    private View settingsOverlay;
    private ScrollView settingsScroller;
    private boolean settingsReturnPending, activityRecreating;
    private int settingsScrollPosition;
    private String settingsScrollAnchor;
    private float settingsScrollOffsetDp;
    private int selectedDay = 0;
    private int viewingWeek = 0; // 0=跟随真实当前周；非 0=预览该周
    private android.app.Dialog weekPickerDialog;
    private android.app.DatePickerDialog browseDatePickerDialog;
    private android.app.Dialog reminderStatusDialog;
    private final List<android.app.Dialog> ownedDialogs = new ArrayList<>();
    private ImportFlowState importFlow;
    private CalendarSetupDialog.State calendarDraft;
    private CalendarSetupDialog calendarEditor;
    private boolean restoringInteractions = true;
    private boolean destroyingActivity;
    private boolean storageLocked = false;
    private boolean isDarkMode = false;
    private boolean activityResumed = false;
    // Store verified notification data, never an Activity-bound callback, across recreation.
    private final ArrayList<Bundle> pendingReminderPopups = new ArrayList<>();
    private Bundle activeReminderPopup;
    private final DeferredResult<Runnable> fileImportDelivery = new DeferredResult<>();
    private Thread fileImportThread;
    private Uri pendingImportUri;
    private boolean importGrantHeld;
    private static final String STATE_IMPORT_URI = "state_import_uri";
    private String renderedTemporalSignature = "";
    private float daySwipeDownX = 0f;
    private float daySwipeDownY = 0f;
    private SwipeTarget swipeTarget = SwipeTarget.NONE;
    private int daySwipeAxis = 0; // 0=undecided, 1=horizontal, 2=vertical
    private int daySwipePointerId = MotionEvent.INVALID_POINTER_ID;
    private boolean daySwipeChildCancelled = false;
    private MotionEvent daySwipeStartEvent;
    private VelocityTracker daySwipeVelocityTracker;
    private int daySwipeTouchSlop;
    private int daySwipeMinFlingVelocity;
    private int daySwipeMaxFlingVelocity;
    private int themeMode = 1; // 1=浅色, 2=深色
    private DisplayMode displayMode = DisplayMode.COMBINED;
    private static final String STATE_SELECTED_DAY = "state_selected_day";
    private static final String STATE_VIEWING_WEEK = "state_viewing_week";

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(AppFonts.withSize(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        dayNames = getResources().getStringArray(R.array.main_days_short);
        courseColorNames = CoursePalette.appendNames(getResources().getStringArray(R.array.main_course_color_names));
        applyAppNightMode();
        super.onCreate(savedInstanceState);
        dataTransfer = new ViewModelProvider(this).get(DataTransfer.class);
        undoState = new ViewModelProvider(this).get(UndoState.class);
        ViewConfiguration touchConfiguration = ViewConfiguration.get(this);
        daySwipeTouchSlop = touchConfiguration.getScaledTouchSlop();
        daySwipeMinFlingVelocity = Math.max(touchConfiguration.getScaledMinimumFlingVelocity(), dp(420));
        daySwipeMaxFlingVelocity = touchConfiguration.getScaledMaximumFlingVelocity();
        // Deferred windows (import review, reminder popup) wait for real idleness, never overlap.
        modalCoordinator.setIdleListener(() -> uiHandler.post(this::drainDeferredModals));
        loadThemeMode();
        loadDisplayMode();
        AcademicCalendarStore.initializeLegacyZone(getSharedPreferences(PREFS_NAME, MODE_PRIVATE));
        loadPeriodTimes();
        configureWindow();
        selectedDay = currentSchoolDay();
        loadPersonalEvents();
        // Legacy course migration can rebuild reminders; read independent events first.
        loadCourses();
        // Migrate old per-entry colors to one shared color per course name, transactionally.
        List<Course> normalizedColors = copyCourses();
        if (CourseColorRules.synchronize(normalizedColors)) saveCourses(normalizedColors);
        // Keep historical courses: week navigation filters them without deleting data.
        addTemporaryDynamicIslandCourseIfDebug();
        if (savedInstanceState != null) {
            // 主题切换 recreate() / 进程重建后：保留用户当前查看的星期与周次，
            // 避免被 currentSchoolDay() 重置（周六打开色调却跳去周六的问题）
            selectedDay = clamp(
                    savedInstanceState.getInt(STATE_SELECTED_DAY, selectedDay),
                    0,
                    dayNames.length - 1
            );
            viewingWeek = clamp(
                    savedInstanceState.getInt(STATE_VIEWING_WEEK, 0),
                    0,
                    Math.max(0, totalCalendarWeeks())
            );
        }
        if (savedInstanceState != null) {
            pastelBrowseDate = savedInstanceState.getLong("agenda_browse_date", 0L);
            browseTimeZoneId = savedInstanceState.getString("agenda_browse_zone", browseTimeZoneId);
            detailLessonDate=savedInstanceState.getInt("detail_lesson_date");
            detailEventDate=savedInstanceState.getInt("detail_event_date");
            editEventDate=savedInstanceState.getInt("edit_event_date");
            activeCourseDetailId = savedInstanceState.getLong("course_detail_id", 0L);
            pendingCourseDetailRestore = activeCourseDetailId != 0L;
            pendingCourseRestore = savedInstanceState.getBundle("course_editor");
            activeCourseId = savedInstanceState.getLong("course_editor_id", 0L);
            activeEventDetailId = savedInstanceState.getLong("event_detail_id", 0L);
            pendingDetailRestore = savedInstanceState.getBundle("event_detail");
            pendingEventRestore = savedInstanceState.getBundle("event_editor");
            activeEventId = savedInstanceState.getLong("event_editor_id", 0L);
            eventFromMine = savedInstanceState.getBoolean("event_from_mine", false);
            pendingSettingsRestore = savedInstanceState.getBundle("settings_draft");
            if (pendingSettingsRestore != null && "classic_course".equals(pendingSettingsRestore.getString("kind"))) {
                if (pendingCourseRestore == null) {
                    activeCourseId = pendingSettingsRestore.getLong("id", 0L);
                    pendingCourseRestore = CourseBottomSheet.restoreClassicDraft(pendingSettingsRestore);
                }
                pendingSettingsRestore = null;
            }
            Bundle settingsNavigation = savedInstanceState.getBundle("settings_navigation");
            if (settingsNavigation != null) {
                settingsReturnPending = settingsNavigation.getBoolean("open");
                settingsScrollPosition = settingsNavigation.getInt("scroll");
                settingsScrollAnchor = settingsNavigation.getString("anchor");
                settingsScrollOffsetDp = settingsNavigation.getFloat("offset_dp");
            }
            pendingPasteRestore = savedInstanceState.getBundle("paste_import");
            importFlow = ImportFlowStateCodec.restore(savedInstanceState.getBundle("import_flow"));
            calendarDraft = CalendarSetupDialog.State.restore(savedInstanceState.getBundle("calendar_draft"));
            ArrayList<Bundle> reminders = savedInstanceState.getParcelableArrayList("reminder_popups");
            if (reminders != null) pendingReminderPopups.addAll(reminders);

        }
        buildLayout();
        AppFonts.install(getWindow().getDecorView());
        if (pastelTimetable != null && savedInstanceState != null) {
            refreshBrowseTimeZone();
            if (savedInstanceState.getInt("event_week_monday") == ScheduleDay.at(pastelDisplayedStart())) {
                pastelTimetable.restoreFirstVisibleWeekDay(savedInstanceState.getInt("week_first_day", -1));
                pastelTimetable.restoreExpandedEventDays(savedInstanceState.getInt("expanded_event_days"));
                pastelTimetable.restoreListAnchor(savedInstanceState.getBundle("list_anchor"));
            }
            pastelTimetable.restoreUiState(savedInstanceState.getBoolean("agenda_tab", false),
                    savedInstanceState.getInt("agenda_scroll", 0));
            if (savedInstanceState.getBoolean("mine_visible", false)) pastelTimetable.setMineSelected(true);
            int legacyScroll = savedInstanceState.getInt("agenda_scroll", 0);
            pastelTimetable.restorePageScrollPositions(
                    savedInstanceState.getInt("week_scroll", legacyScroll),
                    savedInstanceState.getInt("list_scroll", legacyScroll),
                    savedInstanceState.getInt("mine_scroll", 0));
        }
        if (pastelTimetable != null) {
            getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
                @Override public void handleOnBackPressed() {
                    // System gesture Back and button Back must dismiss the top layer first.
                    if (dismissSettingsOverlay()) return;
                    // 「我的」 is a tab: Back returns to 课表 before leaving the app.
                    if (pastelTimetable != null && pastelTimetable.isMine()) {
                        eventFromMine = false;
                        pastelTimetable.setMineSelected(false);
                        return;
                    }
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                    setEnabled(true);
                }
            });
        }
        render();
        if (pendingPasteRestore != null) {
            uiHandler.post(this::showPasteImport);
        } else if (pendingCourseRestore != null) {
            uiHandler.post(() -> {
                Course course = activeCourseId == 0 ? null : findCourseById(activeCourseId);
                if (activeCourseId != 0 && course == null) {
                    pendingCourseRestore = null;
                    Toast.makeText(this, getString(R.string.main_course_gone), Toast.LENGTH_LONG).show();
                } else {
                    showPastelCourseEditor(course, selectedDay, 1);
                }
            });
        } else if (pendingEventRestore != null) {
            uiHandler.post(() -> {
                PersonalEvent event = eventAt(activeEventId,editEventDate);
                if (activeEventId != 0 && event == null) {
                    pendingEventRestore = null;
                    activeEventId = 0;
                    Toast.makeText(this, getString(R.string.main_event_gone), Toast.LENGTH_LONG).show();
                } else {
                    showPersonalEventEditor(event);
                }
            });
        } else if (pendingCourseDetailRestore) {
            uiHandler.post(() -> {
                pendingCourseDetailRestore = false;
                Course course = lessonAt(findCourseById(activeCourseDetailId),detailLessonDate);
                if (course != null) showPastelCourseDetail(course);
                else activeCourseDetailId = 0;
            });
        } else if (activeEventDetailId != 0) {
            uiHandler.post(() -> {
                PersonalEvent event = eventAt(activeEventDetailId,detailEventDate);
                if (event != null) showPersonalEventDetail(event);
                else {
                    activeEventDetailId = 0;
                    pendingDetailRestore = null;
                    if (eventFromMine) showMineSheet();
                }
            });
        }
        if (pendingSettingsRestore != null) {
            uiHandler.post(() -> {
                if (pendingSettingsRestore == null) return;
                String kind = pendingSettingsRestore.getString("kind", "");
                if ("font".equals(kind)) showFontDialog();
                else if ("theme_mode".equals(kind)) showThemeModeDialog();
                else if ("display_mode".equals(kind)) showDisplayModeDialog();
                else if ("language".equals(kind)) showLanguageDialog();
                else if ("accent".equals(kind)) showAccentColorDialog();
                else if ("week_picker".equals(kind)) showWeekPickerDialog();
                else if ("date_picker".equals(kind)) showPastelDatePicker();
                else if ("change_scope".equals(kind) || "lesson_change".equals(kind)) {
                    Bundle state=pendingSettingsRestore; pendingSettingsRestore=null;
                    if("change_scope".equals(kind)) showChangeScope(state.getBoolean("event"),state.getLong("id"),state.getInt("source"));
                    else showLessonChange(state.getLong("id"),state.getInt("source"),state);
                }
                else if ("overlap_courses".equals(kind)) {
                    long[] ids = pendingSettingsRestore.getLongArray("ids");
                    pendingSettingsRestore = null;
                    if (ids != null) showOverlappingCourses(ids);
                }
                else if ("overlap_events".equals(kind)) {
                    long[] ids = pendingSettingsRestore.getLongArray("ids");
                    boolean deleting = pendingSettingsRestore.getBoolean("deleting");
                    pendingSettingsRestore = null;
                    if (ids != null) showOverlappingEvents(ids, deleting);
                }
                else if ("delete_event".equals(kind)) {
                    Bundle state = pendingSettingsRestore;
                    pendingSettingsRestore = null;
                    confirmEventDeletion(state.getLong("id"), state.getInt("source"), state.getBoolean("entire"));
                }
                else if ("periods".equals(kind)) showPeriodSettingsDialog();
                else pendingSettingsRestore = null;
            });
        }
        // The system can replay the original launch Intent after process death. A saved
        // queue (including an empty acknowledged queue) already accounts for that launch.
        // New notification clicks are still delivered and authenticated by onNewIntent.
        if (savedInstanceState == null || !savedInstanceState.containsKey("reminder_popups"))
            maybeShowReminderPopupFromIntent(getIntent());
        ensureNotificationPermission();
        maybeSendDebugReminderTestNotification(getIntent());
        // onResume owns the initial reminder refresh as well as later foreground checks.
        // Calendar setup belongs to a successful timetable import, not app launch.
        if (savedInstanceState != null) {
            String importUri = savedInstanceState.getString(STATE_IMPORT_URI);
            if (importUri != null && importFlow == null) {
                importGrantHeld = savedInstanceState.getBoolean("import_grant_held");
                importTimetableFile(Uri.parse(importUri));
            }
        }
        // Existing editor/settings restore posts were queued first. Async results must not steal their token.
        uiHandler.post(() -> {
            restoringInteractions = false;
            deliverPendingImportResult();
            drainDeferredModals();
        });
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        cancelPendingDaySwipe();
        super.onSaveInstanceState(outState);
        if (settingsOverlayVisible()) captureSettingsPosition(null);
        Bundle settingsNavigation = new Bundle();
        settingsNavigation.putBoolean("open", settingsOverlayVisible() || settingsReturnPending);
        settingsNavigation.putInt("scroll", settingsScrollPosition);
        settingsNavigation.putString("anchor", settingsScrollAnchor);
        settingsNavigation.putFloat("offset_dp", settingsScrollOffsetDp);
        outState.putBundle("settings_navigation", settingsNavigation);
        ArrayList<Bundle> reminders = new ArrayList<>();
        if (activeReminderPopup != null) reminders.add(new Bundle(activeReminderPopup));
        for (Bundle reminder : pendingReminderPopups) reminders.add(new Bundle(reminder));
        outState.putParcelableArrayList("reminder_popups", reminders);
        if (settingsDraftCapture != null) outState.putBundle("settings_draft", settingsDraftCapture.capture());
        else if (pendingSettingsRestore != null) outState.putBundle("settings_draft", pendingSettingsRestore);
        Bundle pasteDraft = activePasteImport == null ? null : activePasteImport.capturePasteImportState();
        // A file can finish parsing behind an unfinished paste editor; preserve both drafts.
        if (pasteDraft != null) outState.putBundle("paste_import", pasteDraft);
        else if (pendingPasteRestore != null) outState.putBundle("paste_import", pendingPasteRestore);
        outState.putBundle("import_flow", ImportFlowStateCodec.save(importFlow));
        CalendarSetupDialog.State calendarState = calendarEditor != null ? calendarEditor.capture() : calendarDraft;
        if (calendarState != null) outState.putBundle("calendar_draft", calendarState.save());
        outState.putLong("agenda_browse_date", pastelBrowseDate);
        outState.putString("agenda_browse_zone", browseTimeZoneId);
        outState.putBoolean("mine_visible", pastelTimetable != null && pastelTimetable.isMine());
        outState.putBoolean("event_from_mine", eventFromMine);
        outState.putInt("detail_lesson_date",detailLessonDate);
        outState.putInt("detail_event_date",detailEventDate);
        outState.putInt("edit_event_date",editEventDate);
        if (pastelTimetable != null) {
            outState.putBoolean("agenda_tab", pastelTimetable.isAgenda());
            outState.putInt("event_week_monday", pastelTimetable.boundWeekMonday());
            outState.putInt("week_first_day", pastelTimetable.firstVisibleWeekDay());
            outState.putInt("expanded_event_days", pastelTimetable.expandedEventDays());
            outState.putBundle("list_anchor", pastelTimetable.captureListAnchor());
            outState.putInt("agenda_scroll", pastelTimetable.scrollPosition());
            outState.putInt("week_scroll", pastelTimetable.weekScrollPosition());
            outState.putInt("list_scroll", pastelTimetable.listScrollPosition());
            outState.putInt("mine_scroll", pastelTimetable.mineScrollPosition());
        }
        if (activeEventEditor != null) {
            Bundle draft = activeEventEditor.captureEventEditorState();
            if (draft != null) {
                outState.putBundle("event_editor", draft);
                outState.putLong("event_editor_id", activeEventId);
            }
        } else if (pendingEventRestore != null) {
            outState.putBundle("event_editor", pendingEventRestore);
            outState.putLong("event_editor_id", activeEventId);
        }
        if (activeCourseEditor != null) {
            Bundle draft = activeCourseEditor.captureCourseEditorState();
            if (draft != null) {
                outState.putBundle("course_editor", draft);
                outState.putLong("course_editor_id", activeCourseId);
            }
        } else if (pendingCourseRestore != null) {
            outState.putBundle("course_editor", pendingCourseRestore);
            outState.putLong("course_editor_id", activeCourseId);
        }
        if (pendingCourseDetailRestore || (activeCourseDetail != null && activeCourseDetail.isShowing()))
            outState.putLong("course_detail_id", activeCourseDetailId);
        if (activeEventDetail != null && activeEventDetailId != 0) {
            outState.putLong("event_detail_id", activeEventDetailId);
            outState.putBundle("event_detail", activeEventDetail.captureEventDetailState());
        }
        outState.putInt(STATE_SELECTED_DAY, selectedDay);
        outState.putInt(STATE_VIEWING_WEEK, viewingWeek);
        if (pendingImportUri != null) {
            outState.putString(STATE_IMPORT_URI, pendingImportUri.toString());
            outState.putBoolean("import_grant_held", importGrantHeld);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        maybeShowReminderPopupFromIntent(intent);
        maybeSendDebugReminderTestNotification(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityResumed = true;
        if (dataDialog != null) dataDialog.setResumed(true);
        fileImportDelivery.setResumed(true);
        uiHandler.post(this::deliverPendingImportResult);
        render();
        scheduleMinuteTick();
        refreshClassReminderNotifications();
        refreshSettingsReminderStatus();
        if (undoState.pending != null) uiHandler.post(this::showEventUndo);
        uiHandler.post(this::drainDeferredModals);
    }

    @Override
    protected void onPause() {
        activityResumed = false;
        if (dataDialog != null) dataDialog.setResumed(false);
        cancelPendingDaySwipe();
        fileImportDelivery.setResumed(false);
        minuteHandler.removeCallbacks(minuteTick);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        // Invalidate ownership before dismiss callbacks: never open a successor on a dead Activity.
        destroyingActivity = true;
        if (dataDialog != null) dataDialog.dismiss(true);
        dismissUndoBar();
        cancelPendingDaySwipe();
        modalCoordinator.destroy();
        if (activeLessonChange!=null) activeLessonChange.closeChildren();
        if (calendarEditor != null) calendarEditor.closeChild();
        if (outsideTermDialog != null) outsideTermDialog.dismiss();
        if (weekPickerDialog != null) weekPickerDialog.dismiss();
        if (browseDatePickerDialog != null) browseDatePickerDialog.dismiss();
        if (reminderStatusDialog != null) reminderStatusDialog.dismiss();
        for (android.app.Dialog dialog : new ArrayList<>(ownedDialogs)) dialog.dismiss();
        ownedDialogs.clear();
        importFlow = null;
        for (CourseBottomSheet sheet : new ArrayList<>(modalSheets)) sheet.dismissForDestroy();
        modalSheets.clear();
        fileImportDelivery.destroy();
        if (isChangingConfigurations()) importGrantHeld = false; // Pass ownership to the recreated task.
        cancelTimetableImport();
        pendingReminderPopups.clear();
        activeReminderPopup = null;
        uiHandler.removeCallbacksAndMessages(null);
        minuteHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            // Honour a released swipe before a new touch, including a rapid second swipe.
            if (pastelTimetable != null) pastelTimetable.finishReleasedTabTransition();
            cancelPendingDaySwipe();
            resetDaySwipe();
            daySwipeDownX = event.getX();
            daySwipeDownY = event.getY();
            swipeTarget = swipeTargetAt(event);
            daySwipePointerId = event.getPointerId(0);
            if (swipeTarget != SwipeTarget.NONE) {
                daySwipeStartEvent = MotionEvent.obtain(event);
                daySwipeVelocityTracker = VelocityTracker.obtain();
                daySwipeVelocityTracker.addMovement(event);
            }
            return super.dispatchTouchEvent(event);
        }

        if (swipeTarget != SwipeTarget.NONE && !isDaySwipeContextAllowed()) {
            cancelChildTouch(event);
            cancelDaySwipe();
        }
        // Once a child has received CANCEL, it must not receive the remaining pointer/UP events.
        if (swipeTarget == SwipeTarget.NONE && daySwipeChildCancelled) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) resetDaySwipe();
            return true;
        }
        if (daySwipeVelocityTracker != null) daySwipeVelocityTracker.addMovement(event);

        if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) {
            if (swipeTarget == SwipeTarget.WEEK_TITLE) cancelChildTouch(event);
            boolean consumed = daySwipeChildCancelled;
            cancelDaySwipe();
            return consumed || super.dispatchTouchEvent(event);
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            boolean consumed = daySwipeChildCancelled;
            cancelDaySwipe();
            resetDaySwipe();
            return consumed || super.dispatchTouchEvent(event);
        }

        if ((action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) && swipeTarget != SwipeTarget.NONE) {
            int pointerIndex = event.findPointerIndex(daySwipePointerId);
            if (pointerIndex < 0) {
                boolean consumed = daySwipeChildCancelled;
                cancelDaySwipe();
                if (action == MotionEvent.ACTION_UP) resetDaySwipe();
                return consumed || super.dispatchTouchEvent(event);
            } else {
                float distanceX = event.getX(pointerIndex) - daySwipeDownX;
                float distanceY = event.getY(pointerIndex) - daySwipeDownY;
                float absX = Math.abs(distanceX);
                float absY = Math.abs(distanceY);
                int touchSlop = daySwipeTouchSlop;
                if (daySwipeAxis == 0 && Math.max(absX, absY) >= touchSlop) {
                    if (absX >= absY * 1.35f && (swipeTarget == SwipeTarget.WEEK_TITLE
                            || canSwitchDayBySwipe(distanceX))) {
                        daySwipeAxis = 1;
                        cancelChildTouch(event);
                        if (swipeTarget == SwipeTarget.TAB) pastelTimetable.beginTabDrag();
                    } else if (absY >= touchSlop) {
                        daySwipeAxis = 2;
                        recycleDaySwipeVelocity();
                    }
                }
                if (pastelTimetable != null && daySwipeAxis == 1) {
                    boolean week = swipeTarget == SwipeTarget.WEEK_TITLE;
                    if (week) pastelTimetable.dragWeekTitle(distanceX);
                    else pastelTimetable.dragTab(distanceX);
                    if (action == MotionEvent.ACTION_UP) {
                        float velocityX = 0;
                        if (daySwipeVelocityTracker != null) {
                            daySwipeVelocityTracker.computeCurrentVelocity(1000, daySwipeMaxFlingVelocity);
                            velocityX = daySwipeVelocityTracker.getXVelocity(daySwipePointerId);
                        }
                        int minDistance = Math.max(daySwipeTouchSlop * 2, dp(24));
                        if (week) pastelTimetable.endWeekTitleDrag(velocityX, daySwipeMinFlingVelocity, minDistance);
                        else pastelTimetable.endTabDrag(velocityX, daySwipeMinFlingVelocity, minDistance);
                        resetDaySwipe();
                    }
                    return true;
                }
                if (action == MotionEvent.ACTION_UP) {
                    if (swipeTarget == SwipeTarget.TAB && daySwipeAxis != 2 && isDaySwipeGesture(distanceX, distanceY)
                            && canSwitchDayBySwipe(distanceX)) {
                        cancelChildTouch(event);
                        handleDaySwipe(distanceX, distanceY);
                    }
                    boolean consumed = daySwipeChildCancelled;
                    resetDaySwipe();
                    return consumed || super.dispatchTouchEvent(event);
                }
                if (daySwipeAxis == 1) return true;
            }
        }
        if (action == MotionEvent.ACTION_UP) resetDaySwipe();
        return super.dispatchTouchEvent(event);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) cancelPendingDaySwipe();
    }

    private void recycleDaySwipeVelocity() {
        if (daySwipeVelocityTracker != null) {
            daySwipeVelocityTracker.recycle();
            daySwipeVelocityTracker = null;
        }
    }

    private void recycleDaySwipeStartEvent() {
        if (daySwipeStartEvent != null) {
            daySwipeStartEvent.recycle();
            daySwipeStartEvent = null;
        }
    }

    /** A window/overlay interruption also cancels a pending tap or long press underneath it. */
    private void cancelPendingDaySwipe() {
        if (swipeTarget != SwipeTarget.NONE && !daySwipeChildCancelled && daySwipeStartEvent != null)
            cancelChildTouch(daySwipeStartEvent);
        cancelDaySwipe();
    }

    /** Cancels the preview, retaining ownership of an already intercepted touch stream. */
    private void cancelDaySwipe() {
        swipeTarget = SwipeTarget.NONE;
        daySwipeAxis = 2;
        daySwipePointerId = MotionEvent.INVALID_POINTER_ID;
        recycleDaySwipeVelocity();
        recycleDaySwipeStartEvent();
        if (pastelTimetable != null) pastelTimetable.cancelTabTransition();
    }

    private void resetDaySwipe() {
        swipeTarget = SwipeTarget.NONE;
        daySwipeAxis = 0;
        daySwipePointerId = MotionEvent.INVALID_POINTER_ID;
        daySwipeChildCancelled = false;
        recycleDaySwipeVelocity();
        recycleDaySwipeStartEvent();
    }

    private void cancelChildTouch(MotionEvent source) {
        if (daySwipeChildCancelled) {
            return;
        }
        MotionEvent cancel = MotionEvent.obtain(source);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
        daySwipeChildCancelled = true;
    }

    private SwipeTarget swipeTargetAt(MotionEvent event) {
        if (!isDaySwipeContextAllowed() || pastelTimetable == null) return SwipeTarget.NONE;
        if (undoBar != null) {
            android.graphics.Rect bounds = new android.graphics.Rect();
            if (undoBar.getView().getGlobalVisibleRect(bounds) && bounds.contains((int) event.getX(), (int) event.getY()))
                return SwipeTarget.NONE;
        }
        return pastelTimetable.swipeTargetAt(event.getRawX(), event.getRawY());
    }

    private boolean isDaySwipeContextAllowed() {
        return !settingsOverlayVisible() && modalCoordinator.state() == ModalCoordinator.State.IDLE
                && !activityRecreating && !isFinishing() && !isDestroyed();
    }

    private boolean handleDaySwipe(float distanceX, float distanceY) {
        if (!isDaySwipeGesture(distanceX, distanceY)) {
            return false;
        }
        int direction = distanceX < 0 ? 1 : -1;
        if (pastelTimetable == null || !pastelTimetable.canSwipeTab(direction)) return false;
        pastelTimetable.swipeTab(direction);
        return true;
    }

    private boolean canSwitchDayBySwipe(float distanceX) {
        return pastelTimetable != null && pastelTimetable.canSwipeTab(distanceX < 0 ? 1 : -1);
    }

    private boolean isDaySwipeGesture(float distanceX, float distanceY) {
        float absX = Math.abs(distanceX);
        float absY = Math.abs(distanceY);
        if (absX < dp(DAY_SWIPE_MIN_DISTANCE_DP) || absX < absY * 1.35f) {
            return false;
        }
        return true;
    }

    private void applyAppNightMode() {
        int savedMode = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getInt(THEME_KEY, 0);
        int nightMode;
        if (savedMode == 2) {
            nightMode = AppCompatDelegate.MODE_NIGHT_YES;
        } else if (savedMode == 1) {
            nightMode = AppCompatDelegate.MODE_NIGHT_NO;
        } else {
            nightMode = AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        }
        AppCompatDelegate.setDefaultNightMode(nightMode);
    }

    private void loadThemeMode() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        int savedMode = prefs.getInt(THEME_KEY, 0);
        themeMode = (savedMode == 1 || savedMode == 2) ? savedMode : 0;
        applyThemeMode();
    }

    private boolean isSystemDarkMode() {
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    private void applyThemeMode() {
        switch (themeMode) {
            case 1: // 强制浅色
                isDarkMode = false;
                break;
            case 2: // 强制深色
                isDarkMode = true;
                break;
            default: // 跟随系统
                isDarkMode = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
                break;
        }
    }

    private void toggleTheme() {
        themeMode = isDarkMode ? 1 : 2;
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putInt(THEME_KEY, themeMode).apply();
        applyAppNightMode();
        recreateSmoothly();
    }

    private void recreateSmoothly() {
        activityRecreating = true;
        recreate();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    private String themeModeLabel(int mode) {
        if (mode == 1) return getString(R.string.main_theme_light);
        if (mode == 2) return getString(R.string.main_theme_dark);
        return getString(R.string.main_theme_follow_system);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (DataManagementDialog.result(this, dataTransfer, requestCode, resultCode, data)) return;
        if (requestCode == REQUEST_IMPORT_FILE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            cancelTimetableImport();
            importGrantHeld = TimetableDocument.retain(getContentResolver(), data.getData(), data.getFlags());
            importTimetableFile(data.getData());
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_POST_NOTIFICATIONS) {
            return;
        }
        if (grantResults.length > 0
                && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            scheduleClassReminderNotifications();
        } else {
            Toast.makeText(this, getString(R.string.main_notification_permission_denied), Toast.LENGTH_LONG).show();
        }
    }

    private void ensureNotificationPermission() {
        android.app.NotificationManager manager =
                (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) {
            ClassReminderReceiver.ensureChannel(this, manager);
        }
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, REQUEST_POST_NOTIFICATIONS);
        }
    }

    private void refreshClassReminderNotifications() {
        if ((storageLocked && eventsLocked) || !notificationsEnabled()) return;
        // Legacy unversioned alarms still require the normal migration/cancellation path once.
        if (!"[]".equals(getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(REMINDER_CODES_KEY, "[]"))) {
            scheduleClassReminderNotifications();
            return;
        }
        ReminderSourceRebuilder.refresh(this);
    }

    private void scheduleClassReminderNotifications() {
        if ((storageLocked && eventsLocked) || !notificationsEnabled()) {
            return;
        }
        cancelLegacyAlarms();
        ReminderScheduler.updateAfterEdit(this,
                storageLocked ? Collections.emptyList() : courses,
                eventsLocked ? Collections.emptyList() : personalEvents,
                System.currentTimeMillis(),
                ReminderSourceRebuilder.courseDetails(calendarStartMillis(), calendarEndMillis(), periodTimes),
                !storageLocked, !eventsLocked);
    }

    private void cancelLegacyAlarms() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        LegacyAlarms.cancel(this, prefs.getString(REMINDER_CODES_KEY, null));
        prefs.edit().remove(REMINDER_CODES_KEY).apply();
    }

    private boolean notificationsEnabled() {
        return getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(NOTIFICATIONS_ENABLED_KEY, true);
    }

    private void applyNotificationToggle(boolean enabled) {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putBoolean(NOTIFICATIONS_ENABLED_KEY, enabled)
                .apply();
        if (enabled) {
            ensureNotificationPermission();
            scheduleClassReminderNotifications();
        } else {
            cancelLegacyAlarms();
            ReminderScheduler.clear(this);
        }
    }

    private Intent classReminderIntent(Course course) {
        Intent intent = new Intent(this, ClassReminderReceiver.class);
        intent.putExtra(ClassReminderReceiver.EXTRA_COURSE_NAME, course.name);
        intent.putExtra(ClassReminderReceiver.EXTRA_COURSE_TIME, periodRangeTime(course));
        intent.putExtra(ClassReminderReceiver.EXTRA_COURSE_ROOM, course.room);
        intent.putExtra(ClassReminderReceiver.EXTRA_REMINDER_MINUTES, reminderLeadMinutes(course));
        return intent;
    }

    private int reminderLeadMinutes(Course course) {
        int period = course == null ? 0 : course.period;
        return period == 1 || period == 5 || period == 9
                ? LONG_CLASS_REMINDER_MINUTES
                : SHORT_CLASS_REMINDER_MINUTES;
    }

    private long[] reminderTriggerTimes(Course course, long now) {
        return TimetableRules.reminderTriggerTimes(
                calendarStartMillis(),
                calendarEndMillis(),
                calendarTotalWeeks(),
                course.day,
                courseStartMinutes(course),
                reminderLeadMinutes(course),
                parseWeekSet(course.weeks),
                now
        );
    }

    private void configureWindow() {
        Window window = getWindow();
        int bgColor = bgColor();
        window.setStatusBarColor(bgColor);
        window.setNavigationBarColor(bgColor);
        androidx.core.view.WindowInsetsControllerCompat controller =
                new androidx.core.view.WindowInsetsControllerCompat(window, window.getDecorView());
        controller.setAppearanceLightStatusBars(!isDarkMode);
        controller.setAppearanceLightNavigationBars(!isDarkMode);
        if (isDarkMode) {
            window.getDecorView().setSystemUiVisibility(0);
        } else {
            int flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            window.getDecorView().setSystemUiVisibility(flags);
        }
    }

    private void buildLayout() {
        pastelTimetable = new TimetableView(this, isDarkMode, pastelAccent(), new TimetableView.Actions() {
            @Override public void onImport() { showImportChooser(); }
            @Override public void onSettings() { showSettingsDialog(); }
            @Override public void onCycleDisplayMode() {
                if (mayOpenModal() && saveDisplayMode(displayMode.next())) render();
            }
            @Override public void onToggleTheme() { toggleTheme(); }
            @Override public void onAdd(int day, int period) {
                showPastelCourseEditor(null, clamp(day, 0, 6), clamp(period, 1, periodCount()));
            }
            @Override public void onCourse(long id) {
                Course course = shownLesson(id);
                if (course != null) showPastelCourseDetail(course);
            }
            @Override public void onCourses(long[] ids) { showOverlappingCourses(ids); }
            @Override public void onEditCourse(long id) {
                Course course = shownLesson(id);
                if (course != null) chooseLessonEdit(course);
            }
            @Override public void onPreviousWeek() { stepViewingWeek(-1); }
            @Override public void onNextWeek() { stepViewingWeek(1); }
            @Override public void onPickWeek() { showWeekPickerDialog(); }
            @Override public String previewWeek(int direction) {
                long termStart = calendarStartMillis();
                long target = AgendaDates.shift(pastelDisplayedStart(), direction * 7);
                return weekTitle(target, AgendaDates.week(termStart, target),
                        AgendaDates.weekStart(termStart, System.currentTimeMillis()));
            }
            @Override public void onCurrentWeek() { returnToCurrentWeek(); }
            @Override public void onCountdownFinished() { render(); }
            @Override public void onAddEvent() {
                if (!mayOpenModal()) return;
                eventFromMine = false;
                showPersonalEventEditor(null);
            }
            @Override public void onAddEventOnDate(long dateMillis) {
                if (!mayOpenModal()) return;
                eventFromMine = false;
                showPersonalEventEditor(null, dateMillis);
            }
            @Override public void onEvent(long id) {
                if (!mayOpenModal()) return;
                PersonalEvent event = shownEvent(id);
                if (event != null) { eventFromMine = false; showPersonalEventDetail(event); }
            }
            @Override public void onEvents(long[] ids) { showOverlappingEvents(ids, false); }
            @Override public void onRequestEventDelete(long... handles) {
                if (handles.length == 1) {
                    PersonalEvent event = shownEvents.get(handles[0]);
                    if (event != null) confirmEventDeletion(event.id, event.sourceDate, false);
                } else {
                    showOverlappingEvents(handles, true);
                }
            }
            @Override public void onMine() { showMineSheet(); }
            @Override public void onTabChanged(int previous, int current) {
                if (previous == 2 && current != 2) eventFromMine = false;
            }
        });
        minePage = new MyEventsPage(this, isDarkMode, pastelAccent()).create(
                () -> {
                    if (!mayOpenModal()) return;
                    eventFromMine = true;
                    showPersonalEventEditor(null);
                },
                row -> {
                    if (!mayOpenModal()) return;
                    // Open the date the user actually tapped, even at a recurrence boundary.
                    PersonalEvent event = eventAt(row.id, row.sourceDate);
                    if (event != null) {
                        eventFromMine = true;
                        showPersonalEventDetail(event);
                    }
                },
                row -> confirmEventDeletion(row.id, row.sourceDate, false),
                this::showSettingsDialog);
        pastelTimetable.setMinePage(minePage);
        setContentView(pastelTimetable);
    }

    private TimetableView.Entry pastelEntry(Course course, boolean showTeacher) {
        if (course == null) return null;
        TimetableView.Entry entry = new TimetableView.Entry();
        entry.id = lessonHandle(course);
        entry.day = course.day;
        entry.start = course.period;
        entry.end = Math.max(course.period, course.endPeriod);
        entry.name = course.name;
        entry.room = course.room;
        entry.teacherLabel = CourseDisplayRules.teacherLabel(showTeacher, course.teacher);
        entry.color = course.color;
        entry.time = periodRangeTime(course);
        entry.period = course.periodLabel();
        return entry;
    }

    private void renderPastelTimetable() {
        pastelTimetable.updateContent(this::bindPastelTimetable);
    }

    private void bindPastelTimetable() {
        pastelTimetable.setDisplayMode(displayMode);
        long now = System.currentTimeMillis(), termStart = calendarStartMillis();
        long currentStart = AgendaDates.weekStart(termStart, now);
        long start = pastelBrowseDate == 0 ? currentStart : AgendaDates.weekStart(termStart, pastelBrowseDate);
        int week = AgendaDates.week(termStart, start);
        boolean outside = week < 1 || week > calendarTotalWeeks();
        boolean preview = outside || start != currentStart;
        List<TimetableView.Entry> entries = new ArrayList<>();
        shownLessons.clear();
        boolean showTeacher = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getBoolean(SHOW_TEACHER_KEY, false);
        LessonSchedule term = displayMode.showsCourses() && !outside ? new LessonSchedule(termStart, calendarEndMillis()) : null;
        if (term != null) {
            int from = ScheduleDay.at(start), to = ScheduleDay.at(AgendaDates.shift(start, 6));
            for (Course series : courses) for (Course occurrence : term.between(series, from, to)) {
                entries.add(pastelEntry(occurrence, showTeacher));
            }
        }
        Course featured = term != null && !preview ? currentCourseInProgress(term, now) : null;
        String featureStatus = featured != null ? getString(R.string.main_feature_now) : getString(R.string.main_feature_plan);
        long countdownTarget = featured != null
                ? timeOnDateMillis(startOfTodayMillis(), courseEndMinutes(featured)) : -1;
        boolean countdownUntilEnd = featured != null;
        if (term != null && featured == null && !preview) {
            SummaryCourse next = nextUpcomingCourseFromToday(term, now);
            if (next != null) {
                featured = next.course;
                featureStatus = getString(R.string.main_feature_next_day, dayNames[next.day]);
                countdownTarget = next.startAtMillis;
            }
        }
        if (preview) featureStatus = getString(R.string.main_feature_preview);
        String message = outside ? getString(R.string.timetable_notice_outside) : preview ? getString(R.string.timetable_notice_preview) : getString(R.string.timetable_notice_default);
        // Events first: they also set the weekday date order that bind() uses for finished courses.
        bindPastelEvents(start);
        pastelTimetable.bind(entries, new ArrayList<>(periodTimes),
                weekTitle(start, week, currentStart), preview,
                canBrowsePastel(start, -1), canBrowsePastel(start, 1), pastelEntry(featured, showTeacher), featureStatus,
                message, displayMode.showsCourses() && storageLocked, outside);
        pastelTimetable.setCountdown(preview ? -1 : countdownTarget, countdownUntilEnd);
        renderedTemporalSignature = temporalSignature();
    }

    private void render() {
        refreshBrowseTimeZone();
        if (pastelTimetable != null) renderPastelTimetable();
    }

    private int totalCalendarWeeks() {
        return Math.max(1, calendarTotalWeeks());
    }

    private long pastelDisplayedStart() {
        return AgendaDates.weekStart(calendarStartMillis(), pastelBrowseDate == 0 ? System.currentTimeMillis() : pastelBrowseDate);
    }

    private void refreshBrowseTimeZone() {
        java.util.TimeZone local = java.util.TimeZone.getDefault();
        if (local.getID().equals(browseTimeZoneId)) return;
        if (pastelBrowseDate != 0L) {
            pastelBrowseDate = AcademicCalendarStore.rebase(pastelBrowseDate,
                    java.util.TimeZone.getTimeZone(browseTimeZoneId), local);
        }
        browseTimeZoneId = local.getID();
    }

    private boolean canBrowsePastel(long start, int delta) {
        Calendar date = Calendar.getInstance();
        date.setTimeInMillis(AgendaDates.shift(start, delta * 7));
        return date.get(Calendar.YEAR) >= 2000 && date.get(Calendar.YEAR) <= 2100;
    }

    private String weekTitle(long start, int week, long currentStart) {
        return (start == currentStart ? getString(R.string.main_this_week_prefix) : "")
                + pastelRangeLabel(start, week);
    }

    private String pastelRangeLabel(long start, int week) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy.M.d", Locale.CHINA);
        return (week >= 1 && week <= calendarTotalWeeks() ? getString(R.string.main_week_n, week) : getString(R.string.main_outside_term))
                + "\n" + format.format(new java.util.Date(start)) + "–"
                + new SimpleDateFormat("M.d", Locale.CHINA).format(new java.util.Date(AgendaDates.shift(start, 6)));
    }

    /** Locale of the current resource configuration (follows the in-app language override). */
    @SuppressWarnings("deprecation")
    private Locale uiLocale() {
        return getResources().getConfiguration().locale;
    }

    private void browsePastelDate(long date) {
        refreshBrowseTimeZone();
        WeekBrowseRules.Selection selection = WeekBrowseRules.selectDate(calendarStartMillis(),
                calendarTotalWeeks(), date, System.currentTimeMillis());
        pastelBrowseDate = selection.pastelBrowseDate;
        viewingWeek = selection.viewingWeek;
        render();
    }

    private void showPastelDatePicker() {
        refreshBrowseTimeZone();
        if (isFinishing() || isDestroyed()) return;
        ModalCoordinator.Token token = modalCoordinator.tryAcquire("date_picker");
        if (token == null) return;
        Bundle restored = pendingSettingsRestore;
        pendingSettingsRestore = null;
        final Runnable[] clearDraft = {() -> { }};
        Calendar date = Calendar.getInstance();
        date.setTimeInMillis(pastelBrowseDate == 0 ? System.currentTimeMillis() : pastelBrowseDate);
        android.app.DatePickerDialog picker = new android.app.DatePickerDialog(this, (view, year, month, day) -> {
            clearDraft[0].run();
            Calendar chosen = Calendar.getInstance();
            chosen.clear();
            chosen.set(year, month, day);
            browsePastelDate(chosen.getTimeInMillis());
        }, date.get(Calendar.YEAR), date.get(Calendar.MONTH), date.get(Calendar.DAY_OF_MONTH));
        Calendar bound = Calendar.getInstance();
        bound.clear(); bound.set(2000, 0, 1);
        picker.getDatePicker().setMinDate(bound.getTimeInMillis());
        bound.set(2100, 11, 31);
        picker.getDatePicker().setMaxDate(bound.getTimeInMillis());
        picker.setTitle(getString(R.string.main_pick_date_title));
        browseDatePickerDialog = picker;
        clearDraft[0] = beginSettingsDraft(() -> {
            if (!picker.isShowing()) return null;
            Bundle state = new Bundle();
            state.putString("kind", "date_picker");
            state.putBundle("picker", picker.onSaveInstanceState());
            return state;
        });
        picker.setOnCancelListener(d -> clearDraft[0].run());
        picker.setOnDismissListener(d -> {
            clearDraft[0].run();
            modalCoordinator.dismissed(token);
            if (browseDatePickerDialog == picker) browseDatePickerDialog = null;
        });
        try {
            picker.show();
            if (restored != null && restored.getBundle("picker") != null)
                picker.onRestoreInstanceState(restored.getBundle("picker"));
            modalCoordinator.opened(token);
            AppFonts.install(picker);
        } catch (RuntimeException failure) {
            clearDraft[0].run();
            if (browseDatePickerDialog == picker) browseDatePickerDialog = null;
            modalCoordinator.dismissed(token);
            throw failure;
        }
    }

    private void stepViewingWeek(int delta) {
        long start = pastelDisplayedStart();
        if (canBrowsePastel(start, delta)) browsePastelDate(AgendaDates.shift(start, delta * 7));
    }

    private void returnToCurrentWeek() {
        browsePastelDate(System.currentTimeMillis());
    }

    private void showWeekPickerDialog() {
        refreshBrowseTimeZone();
        if (isFinishing() || isDestroyed()) return;
        ModalCoordinator.Token token = modalCoordinator.tryAcquire("week_picker");
        if (token == null) return;
        Bundle restored = pendingSettingsRestore;
        pendingSettingsRestore = null;
        final Runnable[] clearDraft = {() -> { }};
        long browsed = pastelBrowseDate;
        android.app.Dialog dialog = WeekPickerDialog.create(this, isDarkMode, pastelAccent(),
                calendarStartMillis(), calendarTotalWeeks(), browsed, new WeekPickerDialog.Actions() {
                    @Override public void onSelect(WeekBrowseRules.Selection selection) {
                        if (!isFinishing() && !isDestroyed()) browsePastelDate(selection.targetDateMillis);
                    }
                    @Override public void onFindDate() {
                        if (!isFinishing() && !isDestroyed()) showPastelDatePicker();
                    }
                }, dismissed -> {
                    clearDraft[0].run();
                    modalCoordinator.dismissed(token);
                    if (weekPickerDialog == dismissed) weekPickerDialog = null;
                }, restored == null ? -1 : restored.getInt("scroll", -1));
        weekPickerDialog = dialog;
        clearDraft[0] = beginSettingsDraft(() -> {
            if (!dialog.isShowing()) return null;
            Bundle state = new Bundle();
            state.putString("kind", "week_picker");
            state.putInt("scroll", WeekPickerDialog.scrollPosition(dialog));
            return state;
        });
        dialog.setOnCancelListener(d -> clearDraft[0].run());
        try {
            dialog.show();
            modalCoordinator.opened(token);
        } catch (RuntimeException failure) {
            clearDraft[0].run();
            if (weekPickerDialog == dialog) weekPickerDialog = null;
            modalCoordinator.dismissed(token);
            throw failure;
        }
    }

    private void refreshTimedUi() {
        refreshBrowseTimeZone();
        String currentSignature = temporalSignature();
        if (!TextUtils.equals(renderedTemporalSignature, currentSignature)) {
            render();
            return;
        }
        if (pastelTimetable != null) {
            if (pastelTimetable.isMine() && System.currentTimeMillis() >= nextMineOccurrenceRefresh) refreshMinePage();
            pastelTimetable.tick();
        }
    }

    private String temporalSignature() {
        StringBuilder signature = new StringBuilder();
        if (pastelTimetable != null) {
            long now = System.currentTimeMillis();
            int today = ScheduleDay.at(now), seconds = secondsOfDay(now);
            signature.append(pastelDisplayedStart()).append(':').append(viewingWeek).append(':').append(today);
            // Yesterday and tomorrow cannot change state until the date changes. The projected
            // actual date already accounts for cancellations, moved lessons and partial weeks.
            for (Course course : shownLessons.values()) {
                if (course.temporary || course.actualDate == today) {
                    signature.append('|').append(course.id).append('/').append(course.sourceDate)
                            .append('=').append(projectedState(course, seconds).ordinal());
                }
            }
        }
        return signature.toString();
    }

    private void scheduleMinuteTick() {
        minuteHandler.removeCallbacks(minuteTick);
        long delay = PROGRESS_REFRESH_MS - (System.currentTimeMillis() % PROGRESS_REFRESH_MS) + 120L;
        minuteHandler.postDelayed(minuteTick, delay);
    }

    private void addTemporaryDynamicIslandCourseIfDebug() {
        if (!BuildConfig.ENABLE_TEST_COURSE || storageLocked) {
            return;
        }
        for (Course course : courses) {
            if (course.temporary) {
                return;
            }
        }
        int period = currentPeriod();
        if (period < 1) {
            period = nearestDisplayPeriod();
        }
        int start = Math.min(currentMinutes() + 5, 23 * 60 + 58);
        int end = Math.min(start + 45, 23 * 60 + 59);
        Course testCourse = new Course();
        testCourse.id = Long.MIN_VALUE;
        testCourse.day = currentSchoolDay();
        testCourse.period = period;
        testCourse.endPeriod = period;
        testCourse.name = getString(R.string.main_test_course_name);
        testCourse.weeks = getString(R.string.main_test_course_weeks);
        testCourse.room = getString(R.string.main_test_course_room);
        testCourse.teacher = getString(R.string.main_test_course_teacher);
        testCourse.color = Color.rgb(28, 126, 214);
        testCourse.temporary = true;
        testCourse.customStartMinutes = start;
        testCourse.customEndMinutes = end;
        courses.add(testCourse);
        selectedDay = testCourse.day;
    }

    private int upcomingShakeStartMinutes(Course course) {
        return Math.min(FLOATING_START_MINUTES, reminderLeadMinutes(course));
    }

    private int secondsOfDay(long now) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(now);
        return calendar.get(Calendar.HOUR_OF_DAY) * 3600
                + calendar.get(Calendar.MINUTE) * 60
                + calendar.get(Calendar.SECOND);
    }

    private int currentMinutes() {
        Calendar calendar = Calendar.getInstance();
        return calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE);
    }

    private int courseStartSeconds(Course course) {
        int minutes = courseStartMinutes(course);
        return minutes < 0 ? -1 : minutes * 60;
    }

    private int courseEndSeconds(Course course) {
        int minutes = courseEndMinutes(course);
        return minutes < 0 ? -1 : minutes * 60;
    }

    private int courseStartMinutes(Course course) {
        if (course.customStartMinutes >= 0) {
            return course.customStartMinutes;
        }
        return periodStartMinutes(course.period);
    }

    private int courseEndMinutes(Course course) {
        if (course.customEndMinutes >= 0) {
            return course.customEndMinutes;
        }
        return periodEndMinutes(course.endPeriod);
    }

    private int periodCount() {
        if (periodTimes.isEmpty()) {
            periodTimes.addAll(Arrays.asList(DEFAULT_PERIOD_TIMES));
        }
        return periodTimes.size();
    }

    private int currentPeriod() {
        int now = currentMinutes();
        for (int period = 1; period <= periodCount(); period++) {
            int start = periodStartMinutes(period);
            int end = periodEndMinutes(period);
            if (start >= 0 && end >= 0 && now >= start && now <= end) {
                return period;
            }
        }
        return -1;
    }

    private int nearestDisplayPeriod() {
        int now = currentMinutes();
        for (int period = 1; period <= periodCount(); period++) {
            int end = periodEndMinutes(period);
            if (end >= now) {
                return period;
            }
        }
        return periodCount();
    }

    private int periodStartMinutes(int period) {
        int index = period - 1;
        if (index < 0 || index >= periodCount()) {
            return -1;
        }
        String[] parts = periodTimes.get(index).split("-");
        return parts.length == 2 ? clockMinutes(parts[0]) : -1;
    }

    private int periodEndMinutes(int period) {
        int index = period - 1;
        if (index < 0 || index >= periodCount()) {
            return -1;
        }
        String[] parts = periodTimes.get(index).split("-");
        return parts.length == 2 ? clockMinutes(parts[1]) : -1;
    }

    private int clockMinutes(String value) {
        String[] parts = value.split(":");
        if (parts.length != 2) {
            return -1;
        }
        int hour = parseInt(parts[0], -1);
        int minute = parseInt(parts[1], -1);
        if (hour < 0 || hour > 23 || minute < 0 || minute > 59) {
            return -1;
        }
        return hour * 60 + minute;
    }

    private Course findCourseById(long id) {
        for (Course course : courses) {
            if (course.id == id) return course;
        }
        return null;
    }

    private CourseBottomSheet newModalSheet() {
        CourseBottomSheet sheet = new CourseBottomSheet(this, isDarkMode, pastelAccent(), modalCoordinator);
        modalSheets.add(sheet);
        sheet.onDismissed = () -> modalSheets.remove(sheet);
        return sheet;
    }

    private boolean settingsOverlayVisible() {
        return settingsOverlay != null && settingsOverlay.getParent() != null;
    }

    private boolean mayOpenModal() {
        return !isFinishing() && !isDestroyed() && !settingsOverlayVisible() && modalCoordinator.canOpen();
    }

    private ModalCoordinator.Token acquireModal(String key) {
        if (isFinishing() || isDestroyed() || settingsOverlayVisible()) return null;
        return modalCoordinator.tryAcquire(key);
    }

    /**
     * Shows a framework dialog as the single primary window. Do not replace its dismiss
     * listener afterwards; pass {@code cleanup}. {@code successor} opens after it has closed.
     */
    private void showOwnedDialog(ModalCoordinator.Token token, android.app.Dialog dialog, boolean styled,
                                 Runnable cleanup, Runnable successor) {
        ownedDialogs.add(dialog);
        try {
            OwnedDialog.show(modalCoordinator, token, dialog, () -> {
                ownedDialogs.remove(dialog);
                if (cleanup != null) cleanup.run();
            }, successor);
        } catch (RuntimeException failure) {
            ownedDialogs.remove(dialog);
            throw failure;
        }
        if (styled && dialog instanceof AlertDialog) styleDialogWindow((AlertDialog) dialog);
        else AppFonts.install(dialog);
    }

    /** Settings children share the same visual hierarchy while retaining their dialog ownership. */
    private void showOwnedSettingsDialog(ModalCoordinator.Token token, AlertDialog dialog,
                                         Runnable cleanup, Runnable successor) {
        showOwnedDialog(token, dialog, false, cleanup, successor);
        SettingsDialogStyle.of(this).apply(dialog);
    }

    /** All first deliveries and restored flows use the same foreground/overlay gate. */
    private void drainDeferredModals() {
        if (restoringInteractions || activityRecreating || !activityResumed || !mayOpenModal()) return;
        if (dataTransfer.open) {
            showDataManagement();
            return;
        }
        if (settingsReturnPending && pendingSettingsRestore == null
                && (calendarDraft == null || calendarDraft.finished)
                && (importFlow == null || importFlow.stage() == ImportFlowState.Stage.DONE)) {
            showSettingsDialog();
            return;
        }
        if (calendarDraft != null && !calendarDraft.finished) {
            showCalendarImportDialog(calendarDraft.firstRun);
        } else if (importFlow != null && importFlow.stage() != ImportFlowState.Stage.DONE) {
            resumeImportFlow();
        } else if (!pendingReminderPopups.isEmpty()) {
            showNextReminderPopup();
        }
    }

    private void resumeImportFlow() {
        if (restoringInteractions || !activityResumed || !mayOpenModal() || importFlow == null) return;
        switch (importFlow.stage()) {
            case REVIEW: showImportReview(importFlow); break;
            case EDIT: showImportEditor(importFlow); break;
            case PERIODS: showPeriodSettingsDialog(); break;
            case RESULT: showImportResult(importFlow); break;
            case CALENDAR: maybePromptCalendarSetup(); break;
            default: break;
        }
    }

    private void cancelImportWindow(ImportFlowState flow, ImportFlowState.Stage expected) {
        if (!destroyingActivity && importFlow == flow && flow.stage() == expected) {
            flow.finish();
            importFlow = null;
        }
    }

    private void showOverlappingCourses(long[] ids) {
        if (!mayOpenModal()) return;
        List<Course> choices = new ArrayList<>();
        List<Long> handles=new ArrayList<>();
        for (long id : ids) {
            Course course = shownLesson(id);
            if (course != null) { choices.add(course); handles.add(id); }
        }
        if (choices.isEmpty()) return;
        ModalCoordinator.Token token = acquireModal("overlap_courses");
        if (token == null) return;
        CharSequence[] labels = new CharSequence[choices.size()];
        for (int i = 0; i < choices.size(); i++) {
            Course course = choices.get(i);
            labels[i] = course.name + "\n" + course.periodLabel() + " · " + periodRangeTime(course)
                    + (course.room == null || course.room.isEmpty() ? "" : " · " + course.room);
        }
        Runnable draftCleanup = beginSettingsDraft(() -> {
            Bundle state = new Bundle();
            state.putString("kind", "overlap_courses");
            state.putLongArray("ids", ids.clone());
            return state;
        });
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.overlap_courses_title)
                .setItems(labels, (d, which) -> {
                    draftCleanup.run();
                    long id = handles.get(which);
                    modalCoordinator.switchAfterDismiss(token, () -> {
                        Course latest = shownLesson(id);
                        if (latest != null) showPastelCourseDetail(latest);
                    });
                })
                .setNegativeButton(R.string.action_cancel, null).create();
        try {
            showOwnedDialog(token, dialog, true, draftCleanup, null);
        } catch (RuntimeException failure) {
            draftCleanup.run();
            throw failure;
        }
    }

    private void showOverlappingEvents(long[] ids, boolean deleting) {
        if (!mayOpenModal() || !displayMode.showsEvents() || ids == null) return;
        List<PersonalEvent> choices = new ArrayList<>();
        List<Long> handles=new ArrayList<>();
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (long id : ids) {
            PersonalEvent event = deleting ? shownEvents.get(id) : shownEvent(id);
            if (event != null && event.showInTimetable && seen.add(id)) { choices.add(event); handles.add(id); }
        }
        if (choices.isEmpty()) return;
        ModalCoordinator.Token token = acquireModal("overlap_events");
        if (token == null) return;
        eventFromMine = false;
        CharSequence[] labels = eventChoiceLabels(choices);
        long[] choiceIds = new long[choices.size()];
        for (int i = 0; i < choices.size(); i++) {
            choiceIds[i] = handles.get(i);
        }
        Runnable draftCleanup = beginSettingsDraft(() -> {
            Bundle state = new Bundle();
            state.putString("kind", "overlap_events");
            state.putLongArray("ids", choiceIds.clone());
            state.putBoolean("deleting", deleting);
            return state;
        });
        AlertDialog dialog = SettingsDialogStyle.of(this).builder()
                .setTitle(deleting ? R.string.sheet_pick_event_to_delete : R.string.agenda_timeline_events_title)
                .setItems(labels, (d, which) -> {
                    draftCleanup.run();
                    PersonalEvent selected = choices.get(which);
                    modalCoordinator.switchAfterDismiss(token, () -> {
                        if (deleting) {
                            confirmEventDeletion(selected.id, selected.sourceDate, false);
                        } else {
                            PersonalEvent latest = eventAt(selected.id, selected.sourceDate);
                            if (latest != null) showPersonalEventDetail(latest);
                        }
                    });
                })
                .setNegativeButton(R.string.action_cancel, null).create();
        if (!deleting) dialog.getListView().setOnItemLongClickListener((parent, view, position, id) -> {
            PersonalEvent selected = choices.get(position);
            if (modalCoordinator.switchAfterDismiss(token,
                    () -> confirmEventDeletion(selected.id, selected.sourceDate, false))) dialog.dismiss();
            return true;
        });
        try {
            showOwnedSettingsDialog(token, dialog, draftCleanup, null);
        } catch (RuntimeException failure) {
            draftCleanup.run();
            throw failure;
        }
    }

    private void chooseLessonEdit(Course displayed) {
        Course series=findCourseById(displayed.id);
        if(series==null) return;
        if(displayed.sourceDate!=0 && !series.invalidWeeks) showChangeScope(false,series.id,displayed.sourceDate);
        else showPastelCourseEditor(series,series.day,series.period);
    }

    private void showChangeScope(boolean event,long id,int source) {
        Course course=event?null:findCourseById(id);
        PersonalEvent base=event?findPersonalEvent(id):null;
        PersonalEvent item=event?eventAt(id,source):null;
        Course lesson=event?null:lessonAt(course,source);
        if(event?item==null:lesson==null) return;
        int actual=event?ScheduleDay.of(item):lesson.actualDate;
        ModalCoordinator.Token token=acquireModal("change_scope"); if(token==null) return;
        Runnable cleanup=beginSettingsDraft(()->{Bundle b=new Bundle();b.putString("kind","change_scope");
            b.putBoolean("event",event);b.putLong("id",id);b.putInt("source",source);return b;});
        String[] choices={getString(R.string.scope_once,ScheduleDay.label(actual)),getString(event?R.string.scope_event:R.string.scope_lesson)};
        AlertDialog dialog=SettingsDialogStyle.of(this).builder().setTitle(R.string.scope_title).setItems(choices,(d,w)->
            modalCoordinator.switchAfterDismiss(token,()->{
                if(event) showPersonalEventEditor(w==0?item:base);
                else if(w==0) showLessonChange(id,source,null);
                else showPastelCourseEditor(course,course.day,course.period);
            })).setNegativeButton(R.string.action_cancel,null).create();
        showOwnedSettingsDialog(token,dialog,cleanup,null);
    }

    private void showLessonChange(long id,int source,Bundle restored) {
        Course base=findCourseById(id), occurrence=lessonAt(base,source);
        if(occurrence==null || storageLocked || source==0) return;
        ModalCoordinator.Token token=acquireModal("lesson_change"); if(token==null)return;
        LessonSchedule term=lessons();
        LessonChangeDialog editor=new LessonChangeDialog(this,occurrence,term.start,term.end,periodCount(),restored,new LessonChangeDialog.Host(){
            @Override public List<ScheduleConflicts.Hit> review(LessonSchedule.Change change) {
                return ScheduleConflicts.find(Collections.singletonList(LessonSchedule.project(base,source,change)),personalEvents,periodTimes,true);
            }
            @Override public String save(LessonSchedule.Change change) {
                Course latest=findCourseById(id); LessonSchedule current=lessons();
                if(latest==null || !current.active(latest,source)) return getString(R.string.scope_removed);
                if(change.target!=0 && (change.target<current.start || change.target>current.end))return getString(R.string.scope_outside);
                if(change.target!=0 && (change.target!=occurrence.actualDate || change.first!=occurrence.period || change.last!=occurrence.endPeriod)) {
                    Course moved=LessonSchedule.project(latest,source,change);
                    for(Course other:courses) for(Course c:current.between(other,change.target,change.target))
                        if ((c.id != id || c.sourceDate != source) && LessonSchedule.overlaps(c, moved)) return courseConflictMessage(c);
                }
                List<Course> candidate=copyCourses();
                for(Course c:candidate) if(c.id==id){
                    if(change.target==source && change.first==c.period && change.last==c.endPeriod && change.room.equals(c.room)) c.changes.remove(source);
                    else c.changes.put(source,change);
                }
                if(!saveCourses(candidate)) return getString(R.string.main_save_failed_retry);
                if(change.target!=0) browsePastelDate(ScheduleDay.millis(change.target)); else render();
                Toast.makeText(MainActivity.this,R.string.main_changes_saved,Toast.LENGTH_SHORT).show();return null;
            }
        });
        activeLessonChange=editor;
        Runnable cleanup=beginSettingsDraft(editor::capture);
        showOwnedSettingsDialog(token,editor.dialog,()->{cleanup.run();editor.closeChildren(); if(activeLessonChange==editor)activeLessonChange=null;},null); editor.opened(restored);
    }

    private List<ScheduleConflicts.Hit> eventConflicts(PersonalEvent candidate) {
        if(courses.isEmpty())return null;
        LessonSchedule term=lessons();
        int from=candidate.repeat==0?ScheduleDay.of(candidate):term.start, to=candidate.repeat==0?from:term.end;
        List<Course> lessons=new ArrayList<>();for(Course series:courses) lessons.addAll(term.between(series,from,to));
        return ScheduleConflicts.find(lessons,Collections.singletonList(candidate),periodTimes,false);
    }

    private void showPastelCourseDetail(Course course) {
        if (!mayOpenModal()) return;
        CourseBottomSheet.Detail detail = new CourseBottomSheet.Detail();
        detail.name = course.name;
        detail.dayLabel = (course.actualDate==0?"":ScheduleDay.label(course.actualDate)+" · ")+dayNames[clamp(course.day, 0, 6)];
        detail.periodLabel = course.periodLabel();
        detail.time = periodRangeTime(course);
        detail.weeks = course.weeks;
        detail.room = course.room;
        detail.teacher = course.teacher;
        detail.color = course.color;
        final long id = course.id;
        CourseBottomSheet sheet = newModalSheet();
        activeCourseDetail = sheet;
        activeCourseDetailId = id; detailLessonDate=course.sourceDate;
        sheet.showDetail(detail, () -> {
            activeCourseDetail = null;
            activeCourseDetailId = 0;
            Course latest = findCourseById(id);
            if (latest != null) chooseLessonEdit(course);
        }, () -> {
            if (activeCourseDetail == sheet) {
                activeCourseDetail = null;
                activeCourseDetailId = 0;
            }
        });
    }

    private void showPastelCourseEditor(Course editing, int day, int period) {
        if (!mayOpenModal()) return;
        int displayedWeek = AgendaDates.week(calendarStartMillis(), pastelDisplayedStart());
        if (editing == null && pendingCourseRestore == null
                && (displayedWeek < 1 || displayedWeek > calendarTotalWeeks())) {
            ModalCoordinator.Token token = modalCoordinator.tryAcquire("outside_term");
            if (token == null) return;
            AlertDialog prompt = new AlertDialog.Builder(this)
                    .setTitle(getString(R.string.main_outside_term_title))
                    .setMessage(getString(R.string.main_outside_term_message))
                    .setPositiveButton(getString(R.string.main_add_personal_event), (dialog, which) ->
                            modalCoordinator.switchAfterDismiss(token, () -> {
                                eventFromMine = false;
                                showPersonalEventEditor(null);
                            }))
                    .setNeutralButton(getString(R.string.main_add_term_course), (dialog, which) ->
                            modalCoordinator.switchAfterDismiss(token, () -> openPastelCourseEditor(null, day, period)))
                    .setNegativeButton(getString(R.string.action_cancel), null).create();
            outsideTermDialog = prompt;
            prompt.setOnDismissListener(d -> {
                if (outsideTermDialog == prompt) outsideTermDialog = null;
                modalCoordinator.dismissed(token);
            });
            try {
                prompt.show();
                modalCoordinator.opened(token);
                AppFonts.install(prompt);
            } catch (RuntimeException failure) {
                modalCoordinator.dismissed(token);
                throw failure;
            }
            return;
        }
        openPastelCourseEditor(editing, day, period);
    }

    private void openPastelCourseEditor(Course editing, int day, int period) {
        if (!mayOpenModal()) return;
        if (storageLocked) {
            Toast.makeText(this, getString(R.string.main_locked_cannot_save), Toast.LENGTH_LONG).show();
            return;
        }
        final boolean isEditing = editing != null;
        final long id = isEditing ? editing.id : System.currentTimeMillis();
        CourseBottomSheet.Draft draft = new CourseBottomSheet.Draft();
        if (isEditing) {
            draft.day = editing.day;
            draft.start = editing.period;
            draft.end = Math.max(editing.period, editing.endPeriod);
            draft.name = editing.name;
            draft.weeks = editing.weeks;
            draft.room = editing.room;
            draft.teacher = editing.teacher;
            draft.color = safeColor(editing.color);
        } else {
            draft.day = day;
            draft.start = period;
            draft.end = period;
            draft.color = chooseCourseColorForDay(day, id);
        }
        CourseBottomSheet sheet = newModalSheet();
        activeCourseEditor = sheet;
        activeCourseId = isEditing ? id : 0;
        Bundle restored = pendingCourseRestore;
        pendingCourseRestore = null;
        sheet.courseConflicts=d->{
            if(personalEvents.isEmpty() || cleanField(d.name).isEmpty() || !TimetableRules.parseWeeks(d.weeks).valid) return null;
            Course c=editing==null?new Course():editing.copy(); c.day=d.day;c.period=d.start;c.endPeriod=d.end;c.weeks=TimetableRules.normalizeWeeks(d.weeks);c.invalidWeeks=false;
            LessonSchedule term=lessons();
            return ScheduleConflicts.find(term.between(c,term.start,term.end),personalEvents,periodTimes,true);
        };
        sheet.showEditor(isEditing, draft, new ArrayList<>(periodTimes),
                COURSE_COLORS, courseColorNames, calendarTotalWeeks(), currentTeachingWeek(),
                d -> savePastelDraft(editing, id, d),
                isEditing ? () -> deletePastelCourse(id) : null, restored, () -> {
                    if (activeCourseEditor == sheet) {
                        activeCourseEditor = null;
                        activeCourseId = 0;
                    }
                });
    }

    private String savePastelDraft(Course editing, long id, CourseBottomSheet.Draft d) {
        if (storageLocked) return getString(R.string.main_locked_cannot_save);
        String name = cleanField(d.name);
        if (name.isEmpty()) return getString(R.string.main_enter_course_name);
        if (editing == null && courses.size() >= MAX_COURSES) return getString(R.string.main_course_limit);
        Course draft = editing != null ? editing.copy() : new Course();
        draft.id = id;
        draft.day = clamp(d.day, 0, 6);
        draft.period = clamp(d.start, 1, periodCount());
        draft.endPeriod = clamp(d.end, draft.period, periodCount());
        draft.name = name;
        draft.weeks = TimetableRules.normalizeWeeks(d.weeks);
        if (draft.weeks.length() > MAX_FIELD_LENGTH) return getString(R.string.sheet_weeks_too_long, MAX_FIELD_LENGTH);
        TimetableRules.WeekParseResult weekResult = TimetableRules.parseWeeks(draft.weeks);
        if (!weekResult.valid) return weekResult.error;
        draft.invalidWeeks = false;
        draft.room = cleanField(d.room);
        draft.teacher = cleanField(d.teacher);
        draft.color = safeColor(d.color);
        LessonSchedule term = lessons();
        for (java.util.Iterator<Integer> it = draft.changes.keySet().iterator(); it.hasNext();) {
            if (!term.active(draft, it.next())) it.remove();
        }
        List<Course> occurrences = term.inTerm(draft);
        // Metadata-only edits must not be blocked by an existing overlap.
        if (isScheduleChanged(draft, editing)) {
            if (occurrences.isEmpty()) return getString(R.string.main_no_class_dates);
            Course conflict = term.editConflict(draft, occurrences, courses);
            if (conflict != null) return courseConflictMessage(conflict);
        }
        // Keep the viewed week when it contains the course; otherwise jump to its first actual lesson.
        int targetDate = 0;
        int shownStart = ScheduleDay.at(pastelDisplayedStart());
        int shownEnd = ScheduleDay.shift(shownStart, 6);
        for (Course occurrence : occurrences) {
            if (targetDate == 0) targetDate = occurrence.actualDate;
            if (occurrence.actualDate >= shownStart && occurrence.actualDate <= shownEnd) {
                targetDate = occurrence.actualDate;
                break;
            }
        }
        List<Course> candidate = copyCourses();
        upsertCourse(candidate, draft, d.colorManuallySelected);
        if (!saveCourses(candidate)) return getString(R.string.main_save_failed_retry);
        if (displayMode.showsCourses()) selectedDay = targetDate == 0 ? draft.day : ScheduleDay.weekday(targetDate);
        if (displayMode.showsCourses() && targetDate != 0) browsePastelDate(ScheduleDay.millis(targetDate));
        else render();
        Toast.makeText(this, editing != null ? getString(R.string.main_changes_saved) : getString(R.string.main_added_to_timetable), Toast.LENGTH_SHORT).show();
        return null;
    }

    private boolean deletePastelCourse(long id) {
        List<Course> candidate = copyCourses();
        for (int i = candidate.size() - 1; i >= 0; i--) {
            if (candidate.get(i).id == id) candidate.remove(i);
        }
        if (!saveCourses(candidate)) return false;
        render();
        Toast.makeText(this, getString(R.string.main_course_deleted), Toast.LENGTH_SHORT).show();
        return true;
    }

    private boolean dismissSettingsOverlay() {
        if (!settingsOverlayVisible()) return false;
        captureSettingsPosition(null);
        settingsReturnPending = false;
        detachSettingsOverlay();
        return true;
    }

    private void detachSettingsOverlay() {
        View overlay = settingsOverlay;
        if (overlay != null && overlay.getParent() instanceof ViewGroup)
            ((ViewGroup) overlay.getParent()).removeView(overlay);
        settingsOverlay = null;
        settingsScroller = null;
        uiHandler.post(this::drainDeferredModals);
    }

    private void openSettingsChild(String rowKey, Runnable open) {
        captureSettingsPosition("settings:row:" + rowKey);
        settingsReturnPending = true;
        detachSettingsOverlay();
        open.run();
        uiHandler.post(this::drainDeferredModals);
    }

    private int settingsRowTop(View row) {
        ViewGroup content = (ViewGroup) settingsScroller.getChildAt(0);
        android.graphics.Rect bounds = new android.graphics.Rect(0, 0, row.getWidth(), row.getHeight());
        content.offsetDescendantRectToMyCoords(row, bounds);
        return bounds.top;
    }

    private View firstVisibleSettingsRow(View view) {
        Object tag = view.getTag();
        if (tag instanceof String && ((String) tag).startsWith("settings:row:")
                && settingsRowTop(view) + view.getHeight() > settingsScroller.getScrollY()) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View result = firstVisibleSettingsRow(group.getChildAt(i));
                if (result != null) return result;
            }
        }
        return null;
    }

    private void captureSettingsPosition(String preferredTag) {
        if (settingsScroller == null || settingsScroller.getChildCount() == 0) return;
        settingsScrollPosition = settingsScroller.getScrollY();
        View anchor = preferredTag == null ? null : settingsScroller.findViewWithTag(preferredTag);
        if (anchor == null) anchor = firstVisibleSettingsRow(settingsScroller.getChildAt(0));
        settingsScrollAnchor = anchor == null ? null : String.valueOf(anchor.getTag());
        settingsScrollOffsetDp = anchor == null ? 0 : (settingsRowTop(anchor) - settingsScrollPosition)
                / getResources().getDisplayMetrics().density;
    }

    private void restoreSettingsPosition(ScrollView scroller) {
        final boolean[] restored = {false};
        Runnable restore = () -> {
            if (restored[0] || settingsScroller != scroller || scroller.getHeight() <= 0
                    || scroller.getChildAt(0).getHeight() <= 0) return;
            restored[0] = true;
            View anchor = settingsScrollAnchor == null ? null : scroller.findViewWithTag(settingsScrollAnchor);
            int target = anchor == null ? settingsScrollPosition
                    : settingsRowTop(anchor) - Math.round(settingsScrollOffsetDp * getResources().getDisplayMetrics().density);
            scroller.scrollTo(0, Math.max(0, target));
        };
        scroller.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                                 int ol, int ot, int or, int ob) {
                restore.run();
                if (restored[0]) scroller.removeOnLayoutChangeListener(this);
            }
        });
        scroller.post(restore);
    }

    private void showSettingsDialog() {
        if (settingsOverlayVisible()) { settingsOverlay.requestFocus(); return; }
        if (!mayOpenModal() || activityRecreating) return;
        cancelPendingDaySwipe();
        ViewGroup contentRoot = findViewById(android.R.id.content);
        if (contentRoot == null) return;
        UiSemanticPalette colors = semanticColors();
        FrameLayout overlay = new FrameLayout(this);
        overlay.setTag("settings:overlay");
        overlay.setBackgroundColor(isDarkMode ? Color.argb(176, 6, 8, 12) : Color.argb(82, 0, 0, 0));
        overlay.setClickable(true);
        overlay.setFocusable(true);
        overlay.setFocusableInTouchMode(true);
        int outerMargin = dp(14);
        overlay.setPadding(outerMargin, outerMargin, outerMargin, outerMargin);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(overlay, (view, insets) -> {
            androidx.core.graphics.Insets safe = insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.systemBars()
                            | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
            view.setPadding(outerMargin + safe.left, outerMargin + safe.top,
                    outerMargin + safe.right, outerMargin + safe.bottom);
            return insets;
        });
        overlay.setOnClickListener(view -> dismissSettingsOverlay());
        overlay.setOnKeyListener((view, keyCode, event) -> {
            if (keyCode == android.view.KeyEvent.KEYCODE_BACK
                    && event.getAction() == android.view.KeyEvent.ACTION_UP) return dismissSettingsOverlay();
            return false;
        });

        LinearLayout settingsPanel = new AdaptiveSettingsPanel(this);
        settingsPanel.setPadding(dp(16), dp(16), dp(16), dp(12));
        settingsPanel.setBackground(buttonBackground(colors.background, dp(26)));
        settingsPanel.setClickable(true);
        settingsPanel.setElevation(dp(20));
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.setPadding(dp(4), 0, 0, dp(8));
        TextView title = settingsText(getString(R.string.main_settings), 22, colors.text, true);
        titleRow.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        TextView close = settingsText(getString(R.string.action_close), 13, colors.accent, true);
        close.setTag("settings:close");
        close.setGravity(Gravity.CENTER);
        close.setMinWidth(dp(58));
        close.setPadding(dp(12), 0, dp(12), 0);
        close.setBackground(rippleBackground(colors.inset, withAlpha(colors.accent, 36), dp(16), Color.TRANSPARENT));
        close.setOnClickListener(view -> dismissSettingsOverlay());
        titleRow.addView(close, new LinearLayout.LayoutParams(-2, dp(48)));
        settingsPanel.addView(titleRow);

        ScrollView scroller = new ScrollView(this);
        scroller.setTag("settings:scroll");
        scroller.setFillViewport(false);
        scroller.setVerticalScrollBarEnabled(false);
        scroller.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(2), 0, dp(2), dp(4));
        scroller.addView(panel);

        addSettingsGroup(panel, "display", getString(R.string.display_mode_section),
                getString(R.string.settings_display_footer),
                settingsChildRow("display_mode", R.drawable.ic_calendar_outline,
                        getString(R.string.display_mode_title), displayModeLabel(displayMode), this::showDisplayModeDialog));

        View importFile = settingsMenuRow(R.drawable.ic_file_text, getString(R.string.main_import_file), "",
                colors.secondary, view -> { dismissSettingsOverlay(); openTimetableFilePicker(); });
        importFile.setTag("settings:row:import_file");
        View paste = settingsMenuRow(R.drawable.ic_file_text, getString(R.string.main_paste_import), "",
                colors.secondary, view -> { dismissSettingsOverlay(); showPasteImport(); });
        paste.setTag("settings:row:paste");
        addSettingsGroup(panel, "timetable", getString(R.string.main_section_timetable),
                getString(R.string.settings_import_footer), importFile, paste);

        ArrayList<View> reminders = new ArrayList<>();
        reminders.add(settingsChildRow("reminder_status", R.drawable.ic_bell,
                getString(R.string.main_notification_status), notificationStatusText(), this::showReminderStatusDialog));
        View reminderToggle = settingsToggleRow(R.drawable.ic_bell, getString(R.string.main_reminders), "",
                colors.secondary, notificationsEnabled(), (button, checked) -> {
                    applyNotificationToggle(checked);
                    refreshSettingsReminderStatus();
                });
        reminderToggle.setTag("settings:row:reminders");
        reminders.add(reminderToggle);
        if (BuildConfig.ENABLE_TEST_COURSE) {
            View testReminder = settingsMenuRow(R.drawable.ic_bell, getString(R.string.main_test_reminder), "",
                    colors.secondary, view -> { dismissSettingsOverlay(); sendDebugReminderTestNotification(); });
            testReminder.setTag("settings:row:test_reminder");
            reminders.add(testReminder);
        }
        addSettingsGroup(panel, "reminders", getString(R.string.settings_reminders_section),
                getString(R.string.main_reminders_summary), reminders.toArray(new View[0]));

        addSettingsGroup(panel, "time", getString(R.string.main_section_time), getString(R.string.settings_time_footer),
                settingsChildRow("periods", R.drawable.ic_clock_outline, getString(R.string.main_period_settings),
                        getResources().getQuantityString(R.plurals.settings_period_count, periodCount(), periodCount()), this::showPeriodSettingsDialog),
                settingsChildRow("calendar", R.drawable.ic_calendar_outline, getString(R.string.main_calendar_settings),
                        formatDate(calendarStartMillis()) + " – " + formatDate(calendarEndMillis()),
                        () -> showCalendarImportDialog(false)));

        ArrayList<View> appearance = new ArrayList<>();
        appearance.add(settingsChildRow("theme", isDarkMode ? R.drawable.ic_moon_outline : R.drawable.ic_sun_outline,
                getString(R.string.main_theme_mode_title), themeModeLabel(themeMode), this::showThemeModeDialog));
        appearance.add(settingsChildRow("accent", R.drawable.ic_palette_outline, getString(R.string.main_accent_title),
                UiAccentPalette.name(accentPresetIndex()), this::showAccentColorDialog));
        appearance.add(settingsChildRow("font", R.drawable.ic_file_text, getString(R.string.main_font_title),
                getString(R.string.settings_font_value, AppFonts.currentName(this), AppFonts.sizePercent(this)), this::showFontDialog));
        appearance.add(settingsChildRow("language", R.drawable.ic_file_text, getString(R.string.language_title),
                AppLanguage.currentName(this), this::showLanguageDialog));
        View teacher = settingsToggleRow(R.drawable.ic_file_text, getString(R.string.main_show_teacher), "",
                colors.secondary, getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getBoolean(SHOW_TEACHER_KEY, false),
                (button, checked) -> {
                    getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putBoolean(SHOW_TEACHER_KEY, checked).apply();
                    render();
                });
        teacher.setTag("settings:row:teacher");
        appearance.add(teacher);
        appearance.add(settingsChildRow("course_colors", R.drawable.ic_palette_outline,
                getString(R.string.main_randomize_colors), "", this::confirmRandomizeCourseColors));
        addSettingsGroup(panel, "appearance", getString(R.string.main_section_appearance),
                getString(R.string.settings_appearance_footer), appearance.toArray(new View[0]));

        View delete = settingsMenuRow(R.drawable.ic_trash_outline, getString(R.string.main_delete_config), "",
                colors.error, view -> openSettingsChild("delete", this::confirmDeleteCurrentConfiguration));
        delete.setTag("settings:row:delete");
        addSettingsGroup(panel, "data", getString(R.string.main_section_data),
                getString(R.string.main_delete_config_summary),
                settingsChildRow("data_management", R.drawable.ic_file_text, getString(R.string.data_title),
                        getString(R.string.data_subtitle), this::showDataManagement), delete);

        settingsPanel.addView(scroller, new LinearLayout.LayoutParams(-1, -2, 1f));
        overlay.addView(settingsPanel, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        contentRoot.addView(overlay, new ViewGroup.LayoutParams(-1, -1));
        settingsOverlay = overlay;
        settingsScroller = scroller;
        settingsReturnPending = false;
        AppFonts.install(overlay);
        androidx.core.view.ViewCompat.requestApplyInsets(overlay);
        overlay.requestFocus();
        restoreSettingsPosition(scroller);
    }

    private View settingsChildRow(String key, int icon, String title, String value, Runnable open) {
        View row = settingsMenuRow(icon, title, value, semanticColors().secondary,
                view -> openSettingsChild(key, open));
        row.setTag("settings:row:" + key);
        return row;
    }

    private void refreshSettingsReminderStatus() {
        if (settingsOverlay == null) return;
        View row = settingsOverlay.findViewWithTag("settings:row:reminder_status");
        if (row == null) return;
        TextView value = row.findViewWithTag("settings:value");
        String status = notificationStatusText();
        value.setText(status);
        row.setContentDescription(getString(R.string.main_title_subtitle_desc,
                getString(R.string.main_notification_status), status));
    }

    private void addSettingsGroup(LinearLayout parent, String key, String title, String footer, View... rows) {
        parent.addView(settingsSectionLabel(title));
        LinearLayout group = new LinearLayout(this);
        group.setTag("settings:section:" + key);
        group.setOrientation(LinearLayout.VERTICAL);
        group.setBackground(buttonBackground(semanticColors().surface, dp(18)));
        group.setClipToOutline(true);
        for (int i = 0; i < rows.length; i++) {
            if (i > 0) {
                View divider = new View(this);
                divider.setBackgroundColor(semanticColors().divider);
                divider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                LinearLayout.LayoutParams rule = new LinearLayout.LayoutParams(-1,
                        Math.max(1, Math.round(.5f * getResources().getDisplayMetrics().density)));
                rule.leftMargin = dp(44); rule.rightMargin = dp(12);
                group.addView(divider, rule);
            }
            group.addView(rows[i], new LinearLayout.LayoutParams(-1, -2));
        }
        parent.addView(group, new LinearLayout.LayoutParams(-1, -2));
        if (footer != null && !footer.isEmpty()) {
            TextView description = settingsText(footer, 12, semanticColors().secondary, false);
            description.setTag("settings:description");
            description.setPadding(dp(10), dp(7), dp(10), dp(8));
            parent.addView(description, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private void confirmRandomizeCourseColors() {
        boolean hasCourses = false;
        for (Course course : courses) {
            if (!course.temporary && !TimetableRules.normalizedCourseText(course.name).isEmpty()) {
                hasCourses = true;
                break;
            }
        }
        if (!hasCourses) {
            Toast.makeText(this, getString(R.string.main_no_courses_to_color), Toast.LENGTH_LONG).show();
            return;
        }
        ModalCoordinator.Token token = acquireModal("randomize_colors");
        if (token == null) return;
        AlertDialog dialog = SettingsDialogStyle.of(this).builder()
                .setTitle(getString(R.string.main_randomize_colors))
                .setMessage(getString(R.string.main_randomize_message))
                .setNegativeButton(getString(R.string.action_cancel), null)
                .setPositiveButton(getString(R.string.main_randomize_button), (d, which) -> {
                    List<Course> candidate = new ArrayList<>();
                    for (Course course : courses) candidate.add(course.copy());
                    int count = CourseColorRules.randomize(candidate, CoursePalette.RANDOM_COLORS, new java.util.Random());
                    if (!saveCourses(candidate)) return;
                    render();
                    Toast.makeText(this, getResources().getQuantityString(R.plurals.main_randomized_count, count, count), Toast.LENGTH_SHORT).show();
                })
                .create();
        showOwnedSettingsDialog(token, dialog, null, null);
    }

    /** Registers a draft for state saving; run the returned cleanup when its window closes. */
    private Runnable beginSettingsDraft(SettingsDraftCapture capture) {
        settingsDraftCapture = capture;
        return () -> {
            if (settingsDraftCapture == capture) settingsDraftCapture = null;
        };
    }

    private void showFontDialog() {
        ModalCoordinator.Token token = acquireModal("font");
        if (token == null) return;
        Bundle restored = pendingSettingsRestore;
        pendingSettingsRestore = null;
        String current = restored != null ? restored.getString("font", AppFonts.current(this)) : AppFonts.current(this);
        if (!AppFonts.available(this, current)) current = AppFonts.SYSTEM;
        int checked = 0;
        for (int i = 0; i < AppFonts.IDS.length; i++) if (AppFonts.IDS[i].equals(current)) checked = i;
        final int[] selected = {checked};
        final int currentPercent = AppFonts.sizePercent(this);
        SettingsDialogStyle style = SettingsDialogStyle.of(this);
        LinearLayout panel = style.body();
        LinearLayout fontCard = style.group();
        RadioGroup fonts = new RadioGroup(this);
        fonts.setOrientation(RadioGroup.VERTICAL);
        int[][] choiceStates = {{-android.R.attr.state_enabled}, {android.R.attr.state_checked}, {}};
        ColorStateList radioTint = new ColorStateList(choiceStates,
                new int[]{withAlpha(secondaryTextColor(), 130), accentColor(), secondaryTextColor()});
        for (int i = 0; i < AppFonts.IDS.length; i++) {
            RadioButton choice = new RadioButton(this);
            choice.setId(View.generateViewId());
            boolean available = AppFonts.available(this, AppFonts.IDS[i]);
            choice.setText(available ? AppFonts.label(this, i)
                    : getString(R.string.settings_font_unavailable, AppFonts.label(this, i)));
            choice.setEnabled(available);
            choice.setTextColor(available ? style.colors.text : style.colors.secondary);
            choice.setTextSize(15);
            choice.setPadding(dp(4), dp(8), dp(4), dp(8));
            choice.setButtonTintList(radioTint);
            choice.setMinHeight(dp(48));
            fonts.addView(choice, new RadioGroup.LayoutParams(-1, -2));
            if (i == checked) fonts.check(choice.getId());
        }
        // Install the choice listener below, once the preview updater is available.
        fontCard.addView(fonts);
        panel.addView(fontCard, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout sizeCard = style.group();
        LinearLayout.LayoutParams sizeCardParams = new LinearLayout.LayoutParams(-1, -2);
        sizeCardParams.topMargin = dp(12);
        panel.addView(sizeCard, sizeCardParams);
        TextView sizeLabel = new TextView(this);
        sizeLabel.setTextColor(primaryTextColor());
        sizeLabel.setTextSize(15);
        sizeLabel.setPadding(0, 0, 0, dp(4));
        sizeCard.addView(sizeLabel);
        TextView hint = new TextView(this);
        hint.setText(R.string.font_size_hint);
        hint.setTextSize(12);
        hint.setTextColor(secondaryTextColor());
        sizeCard.addView(hint);
        SeekBar slider = new SeekBar(this);
        slider.setMax((FontSizeRules.MAX - FontSizeRules.MIN) / FontSizeRules.STEP);
        slider.setProgress(FontSizeRules.toProgress(restored == null ? currentPercent : restored.getInt("percent", currentPercent)));
        slider.setThumbTintList(ColorStateList.valueOf(accentColor()));
        slider.setProgressTintList(ColorStateList.valueOf(accentColor()));
        slider.setProgressBackgroundTintList(ColorStateList.valueOf(withAlpha(secondaryTextColor(), isDarkMode ? 76 : 56)));
        slider.setMinimumHeight(dp(48));
        sizeCard.addView(slider, new LinearLayout.LayoutParams(-1, dp(48)));
        TextView preview = new TextView(this);
        preview.setText(R.string.font_size_preview);
        preview.setTextColor(primaryTextColor());
        preview.setPadding(dp(12), dp(12), dp(12), dp(12));
        preview.setBackground(buttonBackground(style.colors.inset, dp(12)));
        sizeCard.addView(preview, new LinearLayout.LayoutParams(-1, -2));
        Runnable updatePreview = () -> {
            int percent = FontSizeRules.fromProgress(slider.getProgress());
            String label = getString(R.string.font_size_value, percent);
            sizeLabel.setText(label);
            slider.setContentDescription(label);
            // Resources already include the saved app multiplier: replace, never compound it.
            preview.setTextSize(16f * percent / currentPercent);
            AppFonts.previewTypeface(preview, AppFonts.IDS[selected[0]]);
        };
        fonts.setOnCheckedChangeListener((group, id) -> {
            int index = group.indexOfChild(group.findViewById(id));
            if (index < 0 || index >= AppFonts.IDS.length || !AppFonts.available(this, AppFonts.IDS[index])) return;
            selected[0] = index;
            updatePreview.run();
        });
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) { updatePreview.run(); }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { }
        });
        updatePreview.run();
        ScrollView scroller = style.scrollBody(panel);
        AlertDialog dialog = SettingsDialogStyle.of(this).builder()
                .setTitle(getString(R.string.main_font_title))
                .setView(scroller)
                .setNegativeButton(getString(R.string.action_cancel), null)
                .setNeutralButton(getString(R.string.main_reset_font_size), null)
                .setPositiveButton(getString(R.string.action_ok), null)
                .create();
        Runnable draftCleanup = beginSettingsDraft(() -> {
            Bundle state = new Bundle();
            state.putString("kind", "font");
            state.putString("font", AppFonts.IDS[selected[0]]);
            state.putInt("percent", FontSizeRules.fromProgress(slider.getProgress()));
            return state;
        });
        try {
            showOwnedSettingsDialog(token, dialog, draftCleanup, null);
        } catch (RuntimeException failure) {
            draftCleanup.run();
            throw failure;
        }
        updatePreview.run();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v ->
                slider.setProgress(FontSizeRules.toProgress(FontSizeRules.DEFAULT)));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String id = AppFonts.IDS[selected[0]];
            int percent = FontSizeRules.fromProgress(slider.getProgress());
            if (id.equals(AppFonts.configured(this)) && percent == currentPercent) {
                dialog.dismiss();
                return;
            }
            if (!AppFonts.save(this, id, percent)) {
                Toast.makeText(this, getString(R.string.main_font_save_failed), Toast.LENGTH_LONG).show();
                return;
            }
            dialog.dismiss();
            recreateSmoothly();
        });
    }

    private void showLanguageDialog() {
        ModalCoordinator.Token token = acquireModal("language");
        if (token == null) return;
        Bundle restored = pendingSettingsRestore != null
                && "language".equals(pendingSettingsRestore.getString("kind")) ? pendingSettingsRestore : null;
        if (restored != null) pendingSettingsRestore = null;
        String current = AppLanguage.current(this);
        int checked = 0;
        for (int i = 0; i < AppLanguage.IDS.length; i++) if (AppLanguage.IDS[i].equals(current)) checked = i;
        final int[] selected = {restored == null ? checked
                : clamp(restored.getInt("selected", checked), 0, AppLanguage.IDS.length - 1)};
        AlertDialog dialog = SettingsDialogStyle.of(this).builder()
                .setTitle(R.string.language_title)
                .setSingleChoiceItems(AppLanguage.names(this), selected[0], (d, which) -> selected[0] = which)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_ok, null)
                .create();
        Runnable draftCleanup = beginSettingsDraft(() -> {
            Bundle state = new Bundle();
            state.putString("kind", "language");
            state.putInt("selected", selected[0]);
            return state;
        });
        try {
            showOwnedSettingsDialog(token, dialog, draftCleanup, null);
        } catch (RuntimeException failure) {
            draftCleanup.run();
            throw failure;
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String id = AppLanguage.IDS[selected[0]];
            if (id.equals(AppLanguage.current(this))) {
                draftCleanup.run();
                dialog.dismiss();
                return;
            }
            if (!AppLanguage.save(this, id)) {
                Toast.makeText(this, R.string.language_save_failed, Toast.LENGTH_LONG).show();
                return;
            }
            draftCleanup.run();
            dialog.dismiss();
            recreateSmoothly();
        });
    }

    private void loadDisplayMode() {
        try {
            displayMode = DisplayMode.fromStoredValue(getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .getString(DisplayMode.PREF_KEY, null));
        } catch (ClassCastException invalidPreference) {
            displayMode = DisplayMode.COMBINED;
        }
    }

    private String displayModeLabel(DisplayMode mode) {
        if (mode == DisplayMode.TIMETABLE) return getString(R.string.display_mode_timetable);
        if (mode == DisplayMode.AGENDA) return getString(R.string.display_mode_agenda);
        return getString(R.string.display_mode_combined);
    }

    /** Both display-mode controls save the same preference, without touching timetable data. */
    private boolean saveDisplayMode(DisplayMode chosen) {
        if (chosen == displayMode) return true;
        if (!SafePreferences.commit(getSharedPreferences(PREFS_NAME, MODE_PRIVATE),
                new PreferenceTransaction().put(DisplayMode.PREF_KEY, chosen.storedValue))) {
            Toast.makeText(this, R.string.display_mode_save_failed, Toast.LENGTH_LONG).show();
            return false;
        }
        displayMode = chosen;
        return true;
    }

    private void showDisplayModeDialog() {
        ModalCoordinator.Token token = acquireModal("display_mode");
        if (token == null) return;
        Bundle restored = pendingSettingsRestore != null
                && "display_mode".equals(pendingSettingsRestore.getString("kind")) ? pendingSettingsRestore : null;
        if (restored != null) pendingSettingsRestore = null;
        DisplayMode[] modes = DisplayMode.values();
        int[] selected = {restored == null ? displayMode.ordinal()
                : clamp(restored.getInt("selected", displayMode.ordinal()), 0, modes.length - 1)};
        String[] labels = new String[modes.length];
        for (int i = 0; i < modes.length; i++) labels[i] = displayModeLabel(modes[i]);
        AlertDialog dialog = SettingsDialogStyle.of(this).builder()
                .setTitle(R.string.display_mode_title)
                .setSingleChoiceItems(labels, selected[0], (d, which) -> selected[0] = which)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_ok, null)
                .create();
        Runnable draftCleanup = beginSettingsDraft(() -> {
            Bundle state = new Bundle();
            state.putString("kind", "display_mode");
            state.putInt("selected", selected[0]);
            return state;
        });
        try {
            showOwnedSettingsDialog(token, dialog, draftCleanup, null);
        } catch (RuntimeException failure) {
            draftCleanup.run();
            throw failure;
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            DisplayMode chosen = modes[selected[0]];
            boolean changed = chosen != displayMode;
            if (!saveDisplayMode(chosen)) return;
            dialog.dismiss();
            if (changed) render();
        });
    }

    private void showThemeModeDialog() {
        ModalCoordinator.Token token = acquireModal("theme_mode");
        if (token == null) return;
        Bundle restored = pendingSettingsRestore != null
                && "theme_mode".equals(pendingSettingsRestore.getString("kind"))
                ? pendingSettingsRestore : null;
        if (restored != null) pendingSettingsRestore = null;
        // Compare confirmation against the saved preference, not the restored tentative choice.
        int checked = (themeMode == 1 || themeMode == 2) ? themeMode : 0;
        final int[] selected = {restored == null ? checked
                : clamp(restored.getInt("selected", checked), 0, 2)};
        CharSequence[] options = {
                getString(R.string.main_theme_follow_system),
                getString(R.string.main_theme_light),
                getString(R.string.main_theme_dark)
        };
        AlertDialog dialog = SettingsDialogStyle.of(this).builder()
                .setTitle(R.string.main_theme_mode_title)
                .setSingleChoiceItems(options, selected[0], (d, which) -> selected[0] = which)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_ok, null)
                .create();
        Runnable draftCleanup = beginSettingsDraft(() -> {
            Bundle state = new Bundle();
            state.putString("kind", "theme_mode");
            state.putInt("selected", selected[0]);
            return state;
        });
        try {
            showOwnedSettingsDialog(token, dialog, draftCleanup, null);
        } catch (RuntimeException failure) {
            draftCleanup.run();
            throw failure;
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int chosen = selected[0];
            if (chosen == checked) {
                dialog.dismiss();
                return;
            }
            themeMode = chosen;
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putInt(THEME_KEY, chosen).apply();
            dialog.dismiss();
            applyAppNightMode();
            recreateSmoothly();
        });
    }

    private void showAccentColorDialog() {
        ModalCoordinator.Token token = acquireModal("accent");
        if (token == null) return;
        Bundle restored = pendingSettingsRestore != null
                && "accent".equals(pendingSettingsRestore.getString("kind")) ? pendingSettingsRestore : null;
        if (restored != null) pendingSettingsRestore = null;
        SettingsDialogStyle style = SettingsDialogStyle.of(this);
        LinearLayout panel = style.body();
        int[] selected = {restored == null ? accentPresetIndex()
                : clamp(restored.getInt("selected", accentPresetIndex()), 0, ACCENT_PRESETS.length - 1)};
        ScrollView scroller = style.scrollBody(panel);

        AlertDialog dialog = SettingsDialogStyle.of(this).builder()
                .setTitle(getString(R.string.main_accent_title))
                .setView(scroller)
                .setNegativeButton(getString(R.string.action_cancel), null)
                .setPositiveButton(getString(R.string.action_ok), null)
                .create();
        renderAccentChoices(panel, selected);
        Runnable draftCleanup = beginSettingsDraft(() -> {
            Bundle state = new Bundle();
            state.putString("kind", "accent");
            state.putInt("selected", selected[0]);
            state.putInt("scroll", scroller.getScrollY());
            return state;
        });
        dialog.setOnShowListener(d -> {
            Button confirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (confirm != null) {
                confirm.setOnClickListener(view -> {
                    int index = selected[0];
                    draftCleanup.run();
                    if (index != accentPresetIndex()) {
                        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putInt(ACCENT_KEY, index).apply();
                        dialog.dismiss();
                        recreateSmoothly();
                    } else {
                        dialog.dismiss();
                    }
                });
            }
        });
        try {
            showOwnedSettingsDialog(token, dialog, draftCleanup, null);
        } catch (RuntimeException failure) {
            draftCleanup.run();
            throw failure;
        }
        if (restored != null) scroller.post(() -> {
            if (dialog.isShowing()) scroller.scrollTo(0, Math.max(0, restored.getInt("scroll", 0)));
        });
    }

    private void renderAccentChoices(LinearLayout panel, int[] selected) {
        panel.removeAllViews();
        final int columns = getResources().getConfiguration().screenWidthDp < 360
                || getResources().getConfiguration().fontScale > 1.25f ? 3 : 4;
        TextView hint = new TextView(this);
        hint.setText(getString(R.string.accent_palette_hint, ACCENT_PRESETS.length));
        hint.setTextSize(12);
        hint.setTextColor(secondaryTextColor());
        hint.setPadding(dp(8), 0, dp(8), dp(8));
        panel.addView(hint);
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(columns);
        LinearLayout.LayoutParams gridParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        gridParams.gravity = Gravity.CENTER_HORIZONTAL;
        LinearLayout paletteCard = SettingsDialogStyle.of(this).group();
        paletteCard.setPadding(dp(4), dp(4), dp(4), dp(4));
        paletteCard.addView(grid, gridParams);
        panel.addView(paletteCard, new LinearLayout.LayoutParams(-1, -2));

        for (int i = 0; i < ACCENT_PRESETS.length; i++) {
            final int index = i;
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setClickable(true);
            cell.setFocusable(true);
            cell.setOnClickListener(view -> {
                int previous = selected[0];
                if (previous == index) return;
                selected[0] = index;
                // Keep the actual focused/accessibility node and the scroll position alive.
                updateAccentChoice((LinearLayout) grid.getChildAt(previous), previous, false);
                updateAccentChoice(cell, index, true);
            });

            TextView swatch = new TextView(this);
            swatch.setTextSize(18);
            swatch.setTypeface(appTypeface(Typeface.BOLD));
            swatch.setGravity(Gravity.CENTER);
            swatch.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            cell.addView(swatch, new LinearLayout.LayoutParams(dp(44), dp(44)));

            TextView name = new TextView(this);
            name.setText(UiAccentPalette.name(index));
            name.setTextSize(12);
            name.setMinLines(2);
            name.setMaxLines(2);
            name.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            nameParams.topMargin = dp(5);
            cell.addView(name, nameParams);
            updateAccentChoice(cell, index, index == selected[0]);

            GridLayout.LayoutParams cellParams = new GridLayout.LayoutParams(
                    GridLayout.spec(index / columns),
                    GridLayout.spec(index % columns, GridLayout.FILL, 1f)
            );
            cellParams.width = 0;
            cellParams.setMargins(dp(4), dp(8), dp(4), dp(8));
            grid.addView(cell, cellParams);
        }
    }

    private void updateAccentChoice(LinearLayout cell, int index, boolean selected) {
        int color = ACCENT_PRESETS[index][isDarkMode ? 1 : 0];
        android.graphics.drawable.StateListDrawable background = new android.graphics.drawable.StateListDrawable();
        background.addState(new int[]{android.R.attr.state_pressed},
                buttonBackground(withAlpha(accentColor(), isDarkMode ? 44 : 26), dp(14)));
        background.addState(new int[]{android.R.attr.state_focused},
                roundedSurface(semanticColors().inset, dp(14), accentColor()));
        background.addState(new int[]{},
                buttonBackground(selected ? semanticColors().inset : Color.TRANSPARENT, dp(14)));
        cell.setBackground(background);
        cell.setSelected(selected);
        cell.setContentDescription(UiAccentPalette.name(index)
                + (selected ? getString(R.string.main_selected_short_suffix) : "")
                + getString(R.string.main_tap_to_select_suffix));
        TextView swatch = (TextView) cell.getChildAt(0);
        swatch.setText(selected ? "\u2713" : "");
        swatch.setTextColor(CoursePalette.readableInk(color));
        swatch.setBackground(swatchStateListBackground(color, selected));
        TextView name = (TextView) cell.getChildAt(1);
        name.setTextColor(selected ? accentColor() : secondaryTextColor());
        name.setTypeface(appTypeface(selected ? Typeface.BOLD : Typeface.NORMAL));
    }

    private UiSemanticPalette semanticColors() {
        return UiSemanticPalette.of(isDarkMode, accentColor());
    }

    private TextView settingsText(String value, float size, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setTypeface(appTypeface(bold ? Typeface.BOLD : Typeface.NORMAL));
        text.setIncludeFontPadding(false);
        return text;
    }

    private TextView settingsSectionLabel(String value) {
        TextView label = settingsText(value, 12, semanticColors().secondary, true);
        label.setPadding(dp(10), dp(12), dp(10), dp(7));
        androidx.core.view.ViewCompat.setAccessibilityHeading(label, true);
        return label;
    }

    private LinearLayout settingsRowBase(int iconResId, int iconColor) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(60));
        row.setPadding(dp(12), dp(13), dp(12), dp(13));
        row.setBackground(rippleBackground(Color.TRANSPARENT,
                withAlpha(semanticColors().accent, isDarkMode ? 44 : 24), 0, Color.TRANSPARENT));
        row.setFocusable(true);
        ImageView icon = new ImageView(this);
        icon.setTag("settings:icon");
        icon.setImageResource(iconResId);
        icon.setImageTintList(ColorStateList.valueOf(iconColor));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(20), dp(22));
        iconParams.rightMargin = dp(12);
        row.addView(icon, iconParams);
        return row;
    }

    private SettingsRowContent settingsRowTexts(String titleText, String valueText, boolean destructive) {
        UiSemanticPalette colors = semanticColors();
        TextView title = settingsText(titleText, 15, destructive ? colors.error : colors.text, false);
        title.setTag("settings:title");
        TextView value = settingsText(valueText, 13, colors.secondary, false);
        value.setTag("settings:value");
        if (valueText == null || valueText.isEmpty()) value.setVisibility(View.GONE);
        return new SettingsRowContent(this, title, value);
    }

    private LinearLayout settingsMenuRow(int iconResId, String titleText, String valueText,
                                        int tintColor, View.OnClickListener listener) {
        LinearLayout row = settingsRowBase(iconResId, tintColor);
        row.addView(settingsRowTexts(titleText, valueText, tintColor == semanticColors().error),
                new LinearLayout.LayoutParams(0, -2, 1f));
        ImageView arrow = new ImageView(this);
        arrow.setImageResource(R.drawable.ic_chevron_right);
        arrow.setImageTintList(ColorStateList.valueOf(semanticColors().secondary));
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams arrowParams = new LinearLayout.LayoutParams(dp(16), dp(20));
        arrowParams.leftMargin = dp(8);
        row.addView(arrow, arrowParams);
        row.setContentDescription(valueText == null || valueText.isEmpty() ? titleText
                : getString(R.string.main_title_subtitle_desc, titleText, valueText));
        row.setOnClickListener(listener);
        return row;
    }

    private LinearLayout settingsToggleRow(int iconResId, String titleText, String ignoredDescription,
            int tintColor, boolean checked, android.widget.CompoundButton.OnCheckedChangeListener listener) {
        LinearLayout row = settingsRowBase(iconResId, tintColor);
        SettingsRowContent texts = settingsRowTexts(titleText,
                getString(checked ? R.string.main_state_on : R.string.main_state_off), false);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        SwitchCompat toggle = new SwitchCompat(this);
        int[][] states = {{android.R.attr.state_checked}, {}};
        toggle.setThumbTintList(new ColorStateList(states,
                new int[]{semanticColors().accent, isDarkMode ? 0xFFA2AAB8 : Color.WHITE}));
        toggle.setTrackTintList(new ColorStateList(states,
                new int[]{withAlpha(semanticColors().accent, isDarkMode ? 115 : 130),
                        withAlpha(semanticColors().secondary, isDarkMode ? 76 : 64)}));
        toggle.setChecked(checked);
        toggle.setContentDescription(titleText);
        toggle.setClickable(false);
        toggle.setFocusable(false);
        LinearLayout.LayoutParams switchParams = new LinearLayout.LayoutParams(-2, -2);
        switchParams.leftMargin = dp(8);
        row.addView(toggle, switchParams);
        Runnable update = () -> {
            String state = getString(toggle.isChecked() ? R.string.main_state_on : R.string.main_state_off);
            ((TextView) texts.findViewWithTag("settings:value")).setText(state);
            row.setContentDescription(getString(R.string.main_toggle_desc, titleText, state));
        };
        toggle.setOnCheckedChangeListener((button, value) -> {
            update.run();
            if (listener != null) listener.onCheckedChanged(button, value);
        });
        row.setOnClickListener(view -> toggle.setChecked(!toggle.isChecked()));
        update.run();
        return row;
    }

    private int dangerColor() {
        return semanticColors().error;
    }

    private int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    private int mixColor(int from, int to, float amount) {
        float safeAmount = Math.max(0f, Math.min(1f, amount));
        int red = Math.round(Color.red(from) * (1f - safeAmount) + Color.red(to) * safeAmount);
        int green = Math.round(Color.green(from) * (1f - safeAmount) + Color.green(to) * safeAmount);
        int blue = Math.round(Color.blue(from) * (1f - safeAmount) + Color.blue(to) * safeAmount);
        return Color.rgb(red, green, blue);
    }

    private void styleDialogWindow(AlertDialog dialog) {
        if (isDarkMode && dialog.getWindow() != null) {
            DialogSurfaceStyle.apply(dialog,
                    roundedSurface(DarkUiPalette.DIALOG_SURFACE, dp(24), borderColor()));
        }
        AppFonts.install(dialog);
        Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (positive != null) {
            positive.setTextColor(accentColor());
            positive.setTypeface(appTypeface(Typeface.BOLD));
        }
        Button negative = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
        if (negative != null) {
            negative.setTextColor(positive == null ? accentColor() : secondaryTextColor());
            negative.setTypeface(appTypeface(Typeface.BOLD));
        }
        Button neutral = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (neutral != null) {
            neutral.setTextColor(secondaryTextColor());
            neutral.setTypeface(appTypeface(Typeface.BOLD));
        }
    }

    private void showPeriodSettingsDialog() {
        ModalCoordinator.Token token = acquireModal("period_settings");
        if (token == null) return;
        final ImportFlowState periodImport = importFlow != null
                && importFlow.stage() == ImportFlowState.Stage.PERIODS ? importFlow : null;
        periodCount();
        Bundle restored = pendingSettingsRestore;
        pendingSettingsRestore = null;
        ArrayList<String> restoredRules = restored == null ? null : restored.getStringArrayList("rules");
        List<String> draft = restoredRules == null ? new ArrayList<>(periodTimes) : new ArrayList<>(restoredRules);
        pendingPeriodRuleRestore = restored == null ? null : restored.getBundle("rule_editor");

        SettingsDialogStyle style = SettingsDialogStyle.of(this);
        LinearLayout panel = style.body();
        TextView hint = style.caption(getString(R.string.main_period_rules_hint));
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(-1, -2);
        hintParams.bottomMargin = dp(12);
        panel.addView(hint, hintParams);

        Button addRule = new Button(this);
        addRule.setTag("settings:period_add");
        addRule.setText(R.string.main_add_period_rule);
        style.action(addRule, false);
        panel.addView(addRule, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout list = style.group();
        list.setTag("settings:period_list");
        list.setPadding(0, 0, 0, 0);
        list.setClipToOutline(true);
        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(-1, -2);
        listParams.topMargin = dp(12);
        panel.addView(list, listParams);

        Button resetDefault = new Button(this);
        resetDefault.setTag("settings:period_reset");
        resetDefault.setText(getString(R.string.main_reset_periods, DEFAULT_PERIOD_TIMES.length));
        style.action(resetDefault, false);
        resetDefault.setTextColor(style.colors.secondary);
        LinearLayout.LayoutParams resetParams = new LinearLayout.LayoutParams(-1, -2);
        resetParams.topMargin = dp(12);
        panel.addView(resetDefault, resetParams);
        ScrollView scrollView = style.scrollBody(panel);

        AlertDialog dialog = SettingsDialogStyle.of(this).builder()
                .setTitle(getString(R.string.main_period_settings))
                .setView(scrollView)
                .setNegativeButton(getString(R.string.action_cancel), null)
                .setPositiveButton(getString(R.string.action_save), null)
                .create();

        final Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> renderPeriodRuleList(list, draft, refresh[0]);
        refresh[0].run();

        addRule.setOnClickListener(view -> {
            if (draft.size() >= MAX_PERIODS) {
                Toast.makeText(this, getString(R.string.main_max_periods, MAX_PERIODS), Toast.LENGTH_SHORT).show();
                return;
            }
            showPeriodRuleDialog(draft, -1, refresh[0]);
        });
        resetDefault.setOnClickListener(view -> {
            draft.clear();
            draft.addAll(Arrays.asList(DEFAULT_PERIOD_TIMES));
            refresh[0].run();
        });

        dialog.setOnShowListener(d -> {
            Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            save.setOnClickListener(view -> {
                String error = validatePeriodRules(draft);
                if (error != null) {
                    Toast.makeText(this, error, Toast.LENGTH_LONG).show();
                    return;
                }
                int maxUsedPeriod = maxUsedPeriod();
                if (draft.size() < maxUsedPeriod) {
                    Toast.makeText(this, getString(R.string.main_period_in_use, maxUsedPeriod), Toast.LENGTH_LONG).show();
                    return;
                }
                if (savePeriodTimes(draft)) {
                    if (periodImport != null) {
                        periodImport.periodsSaved();
                        // Do not resurrect a successfully saved period draft during a close/recreate gap.
                        settingsDraftCapture = null;
                        pendingSettingsRestore = null;
                        modalCoordinator.switchAfterDismiss(token, this::resumeImportFlow);
                    }
                    render();
                    scheduleClassReminderNotifications();
                    dialog.dismiss();
                }
            });
        });
        Runnable draftCleanup = beginSettingsDraft(() -> {
            Bundle state = new Bundle();
            state.putString("kind", "periods");
            state.putStringArrayList("rules", new ArrayList<>(draft));
            state.putInt("scroll", scrollView.getScrollY());
            if (periodRuleDraftCapture != null) state.putBundle("rule_editor", periodRuleDraftCapture.capture());
            else if (pendingPeriodRuleRestore != null) state.putBundle("rule_editor", pendingPeriodRuleRestore);
            return state;
        });
        // The per-period editor is a dependent child of this window, like an editor's discard prompt.
        try {
            showOwnedSettingsDialog(token, dialog, () -> {
                draftCleanup.run();
                if (activePeriodRuleDialog != null) activePeriodRuleDialog.dismiss();
                // Back returns to selection so a late class can be edited or unchecked instead.
                if (!destroyingActivity && periodImport != null && periodImport == importFlow
                        && periodImport.stage() == ImportFlowState.Stage.PERIODS) {
                    periodImport.periodsSaved();
                    modalCoordinator.switchAfterDismiss(token, this::resumeImportFlow);
                }
            }, null);
        } catch (RuntimeException failure) {
            draftCleanup.run();
            throw failure;
        }
        if (restored != null) scrollView.post(() -> scrollView.scrollTo(0, Math.max(0, restored.getInt("scroll", 0))));
        if (pendingPeriodRuleRestore != null) {
            int index = pendingPeriodRuleRestore.getInt("index", -1);
            if (index >= -1 && index < draft.size()) showPeriodRuleDialog(draft, index, refresh[0]);
            else pendingPeriodRuleRestore = null;
        }
    }

    private void maybeShowReminderPopupFromIntent(Intent intent) {
        if (intent == null || !intent.getBooleanExtra(EXTRA_SHOW_REMINDER_POPUP, false)) {
            return;
        }
        if (!ClassReminderReceiver.isTrustedPopup(this, intent)) {
            // Forged or stale launch: open the timetable normally, never show caller-supplied text.
            intent.removeExtra(EXTRA_SHOW_REMINDER_POPUP);
            return;
        }
        intent.removeExtra(ClassReminderReceiver.EXTRA_POPUP_TOKEN);
        String name = intent.getStringExtra(EXTRA_REMINDER_COURSE_NAME);
        String time = intent.getStringExtra(EXTRA_REMINDER_COURSE_TIME);
        String room = intent.getStringExtra(EXTRA_REMINDER_COURSE_ROOM);
        int minutes = intent.getIntExtra(EXTRA_REMINDER_LEAD_MINUTES, LONG_CLASS_REMINDER_MINUTES);
        boolean event = ReminderScheduler.KIND_EVENT.equals(intent.getStringExtra(ClassReminderReceiver.EXTRA_KIND));
        intent.removeExtra(EXTRA_SHOW_REMINDER_POPUP);
        long startAt = intent.getLongExtra(ClassReminderReceiver.EXTRA_START_AT, -1L);
        long endAt = intent.getLongExtra(ClassReminderReceiver.EXTRA_END_AT, -1L);
        // Queue immediately after authentication, before any delayed lifecycle work can run.
        showClassReminderPopup(name, time, room, minutes, event, startAt, endAt);
    }

    private void maybeSendDebugReminderTestNotification(Intent intent) {
        if (!BuildConfig.ENABLE_TEST_COURSE
                || intent == null
                || !intent.getBooleanExtra(EXTRA_SEND_REMINDER_TEST_NOTIFICATION, false)) {
            return;
        }
        intent.removeExtra(EXTRA_SEND_REMINDER_TEST_NOTIFICATION);
        uiHandler.postDelayed(
                this::sendDebugReminderTestNotification,
                650L
        );
    }

    private void showClassReminderPopup(String name, String time, String room, int minutes, boolean event) {
        showClassReminderPopup(name, time, room, minutes, event, -1L, -1L);
    }

    private void showClassReminderPopup(String name, String time, String room, int minutes, boolean event, long startAt, long endAt) {
        if (destroyingActivity || isFinishing() || isDestroyed()) return;
        Bundle reminder = new Bundle();
        reminder.putString("name", name);
        reminder.putString("time", time);
        reminder.putString("room", room);
        reminder.putInt("minutes", minutes);
        reminder.putBoolean("event", event);
        reminder.putLong("start_at", startAt);
        reminder.putLong("end_at", endAt);
        pendingReminderPopups.add(reminder);
        uiHandler.post(this::drainDeferredModals);
    }

    private void showNextReminderPopup() {
        if (pendingReminderPopups.isEmpty() || activeReminderPopup != null) return;
        ModalCoordinator.Token token = acquireModal("reminder_popup");
        if (token == null) return;
        Bundle reminder = pendingReminderPopups.remove(0);
        activeReminderPopup = reminder;
        String name = reminder.getString("name");
        String time = reminder.getString("time");
        String room = reminder.getString("room");
        boolean event = reminder.getBoolean("event");
        long startAt = reminder.getLong("start_at", -1L);
        long endAt = reminder.getLong("end_at", -1L);
        String courseName = TextUtils.isEmpty(name) ? (event ? getString(R.string.main_event) : getString(R.string.main_next_class)) : name.trim();
        StringBuilder message = new StringBuilder(ReminderTiming.statusText(event, startAt, endAt, System.currentTimeMillis()));
        if (!TextUtils.isEmpty(time)) {
            message.append("\n").append(getString(R.string.main_popup_time, time.trim()));
        }
        if (!TextUtils.isEmpty(room)) {
            message.append("\n").append(getString(R.string.main_popup_location, room.trim()));
        }
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(courseName)
                .setMessage(message.toString())
                .setPositiveButton(getString(R.string.main_got_it), null)
                .create();
        showOwnedDialog(token, dialog, true, () -> {
            if (activeReminderPopup == reminder) activeReminderPopup = null;
        }, null);
    }

    private void renderPeriodRuleList(LinearLayout list, List<String> draft, Runnable refresh) {
        list.removeAllViews();
        for (int i = 0; i < draft.size(); i++) {
            final int index = i;
            if (i > 0) {
                View divider = new View(this);
                divider.setBackgroundColor(semanticColors().divider);
                divider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                LinearLayout.LayoutParams rule = new LinearLayout.LayoutParams(-1,
                        Math.max(1, Math.round(.5f * getResources().getDisplayMetrics().density)));
                rule.setMargins(dp(44), 0, dp(12), 0);
                list.addView(divider, rule);
            }
            View row = settingsMenuRow(R.drawable.ic_clock_outline,
                    getString(R.string.main_period_n, i + 1), draft.get(i), semanticColors().secondary,
                    view -> showPeriodRuleDialog(draft, index, refresh));
            row.setTag("settings:period:" + i);
            list.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private void showPeriodRuleDialog(List<String> draft, int index, Runnable refresh) {
        // One dependent rule editor at a time above the period list.
        if (activePeriodRuleDialog != null && activePeriodRuleDialog.isShowing()) return;
        boolean editing = index >= 0;
        Bundle restored = pendingPeriodRuleRestore;
        pendingPeriodRuleRestore = null;
        String value = editing ? draft.get(index) : suggestedNextPeriodTime(draft);
        String[] parts = value.split("-");

        SettingsDialogStyle style = SettingsDialogStyle.of(this);
        LinearLayout form = style.body();
        LinearLayout fields = style.group();
        form.addView(fields, new LinearLayout.LayoutParams(-1, -2));

        EditText startInput = input("HH:mm", parts.length == 2 ? parts[0] : "");
        EditText endInput = input("HH:mm", parts.length == 2 ? parts[1] : "");
        startInput.setTag("settings:period_start");
        endInput.setTag("settings:period_end");
        configurePeriodTimeInput(startInput, endInput, android.view.inputmethod.EditorInfo.IME_ACTION_NEXT);
        configurePeriodTimeInput(endInput, startInput, android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        startInput.setNextFocusForwardId(endInput.getId());
        style.field(startInput);
        style.field(endInput);
        if (restored != null) {
            startInput.setText(restored.getString("start", startInput.getText().toString()));
            endInput.setText(restored.getString("end", endInput.getText().toString()));
        }
        TextView startLabel = style.heading(getString(R.string.main_label_start_time));
        startLabel.setLabelFor(startInput.getId());
        fields.addView(startLabel);
        fields.addView(startInput, fieldParams());
        TextView endLabel = style.heading(getString(R.string.main_label_end_time));
        endLabel.setLabelFor(endInput.getId());
        fields.addView(endLabel);
        fields.addView(endInput, fieldParams());

        MaterialAlertDialogBuilder builder = style.builder()
                .setTitle(editing ? getString(R.string.main_period_n, index + 1) : getString(R.string.main_add_period_rule))
                .setView(style.scrollBody(form))
                .setNegativeButton(getString(R.string.action_cancel), null)
                .setPositiveButton(getString(R.string.action_save), null);
        if (editing && draft.size() > 1) {
            builder.setNeutralButton(getString(R.string.action_delete), null);
        }
        AlertDialog dialog = builder.create();
        startInput.setOnEditorActionListener((view, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_NEXT) return false;
            endInput.requestFocus();
            return true;
        });
        endInput.setOnEditorActionListener((view, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_DONE) return false;
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            return true;
        });
        dialog.setOnShowListener(d -> {
            Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            save.setOnClickListener(view -> {
                String range = periodRangeFromInputs(startInput, endInput);
                if (range == null) {
                    return;
                }
                if (editing) {
                    draft.set(index, range);
                } else {
                    draft.add(range);
                }
                refresh.run();
                dialog.dismiss();
            });
            Button delete = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            if (delete != null) {
                delete.setOnClickListener(view -> {
                    int highestUsed = 0;
                    for (Course course : courses) if (!course.temporary) highestUsed = Math.max(highestUsed, usedPeriods(course));
                    if (!PeriodEditRules.canDelete(index, draft.size(), highestUsed)) {
                        Toast.makeText(this, getString(R.string.main_period_delete_blocked), Toast.LENGTH_LONG).show();
                        return;
                    }
                    draft.remove(index);
                    refresh.run();
                    dialog.dismiss();
                });
            }
        });
        SettingsDraftCapture capture = () -> {
            Bundle state = new Bundle();
            state.putInt("index", index);
            state.putString("start", startInput.getText().toString());
            state.putString("end", endInput.getText().toString());
            EditText[] inputs = {startInput, endInput};
            state.putInt("focused_input", -1);
            for (int i = 0; i < inputs.length; i++) {
                if (inputs[i].hasFocus()) state.putInt("focused_input", i);
                state.putInt("selection_start_" + i, inputs[i].getSelectionStart());
                state.putInt("selection_end_" + i, inputs[i].getSelectionEnd());
                state.putCharSequence("error_" + i, inputs[i].getError());
            }
            return state;
        };
        periodRuleDraftCapture = capture;
        activePeriodRuleDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (periodRuleDraftCapture == capture) periodRuleDraftCapture = null;
            if (activePeriodRuleDialog == dialog) activePeriodRuleDialog = null;
        });
        dialog.show();
        style.apply(dialog);
        if (restored != null) {
            EditText[] inputs = {startInput, endInput};
            int focused = restored.getInt("focused_input", -1);
            if (focused >= 0 && focused < inputs.length) inputs[focused].requestFocus();
            for (int i = 0; i < inputs.length; i++) {
                int start = restored.getInt("selection_start_" + i, -1);
                int end = restored.getInt("selection_end_" + i, -1);
                if (start >= 0 && end >= 0)
                    inputs[i].setSelection(Math.min(start, inputs[i].length()), Math.min(end, inputs[i].length()));
                inputs[i].setError(restored.getCharSequence("error_" + i));
            }
        }
        Button deleteBtn = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (deleteBtn != null) deleteBtn.setTextColor(dangerColor());
    }

    private String periodRangeFromInputs(EditText startInput, EditText endInput) {
        startInput.setError(null);
        endInput.setError(null);
        String start = normalizeClock(startInput.getText().toString());
        String end = normalizeClock(endInput.getText().toString());
        if (start == null) {
            startInput.setError(getString(R.string.main_time_format));
            startInput.requestFocus();
            return null;
        }
        if (end == null) {
            endInput.setError(getString(R.string.main_time_format));
            endInput.requestFocus();
            return null;
        }
        if (clockMinutes(end) <= clockMinutes(start)) {
            endInput.setError(getString(R.string.main_end_after_start));
            endInput.requestFocus();
            return null;
        }
        return start + "-" + end;
    }

    private void configurePeriodTimeInput(EditText input, EditText pairedInput, int action) {
        input.setId(View.generateViewId());
        // Advertise a time keyboard while retaining unfinished/raw draft text for validation.
        input.setRawInputType(android.text.InputType.TYPE_CLASS_DATETIME
                | android.text.InputType.TYPE_DATETIME_VARIATION_TIME);
        input.setImeOptions(action);
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(android.text.Editable text) {
                // Range errors depend on both values; a new edit invalidates the previous validation.
                if (input.getError() != null) input.setError(null);
                if (pairedInput.getError() != null) pairedInput.setError(null);
            }
        });
    }

    private String normalizeClock(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        Matcher matcher = Pattern.compile("^(\\d{1,2}):(\\d{2})$").matcher(value);
        if (!matcher.matches()) {
            return null;
        }
        int hour = parseInt(matcher.group(1), -1);
        int minute = parseInt(matcher.group(2), -1);
        if (hour < 0 || hour > 23 || minute < 0 || minute > 59) {
            return null;
        }
        return String.format(Locale.US, "%02d:%02d", hour, minute);
    }

    private String suggestedNextPeriodTime(List<String> draft) {
        if (draft.isEmpty()) {
            return DEFAULT_PERIOD_TIMES[0];
        }
        String[] parts = draft.get(draft.size() - 1).split("-");
        int start = parts.length == 2 ? clockMinutes(parts[1]) + 10 : 8 * 60;
        if (start < 0 || start >= 23 * 60) {
            start = 8 * 60;
        }
        int end = Math.min(start + 45, 23 * 60 + 59);
        return clockText(start) + "-" + clockText(end);
    }

    private String clockText(int minutes) {
        int safe = clamp(minutes, 0, 23 * 60 + 59);
        return String.format(Locale.US, "%02d:%02d", safe / 60, safe % 60);
    }

    private String validatePeriodRules(List<String> rules) {
        if (rules.isEmpty()) {
            return getString(R.string.main_min_one_period);
        }
        if (rules.size() > MAX_PERIODS) {
            return getString(R.string.main_max_periods, MAX_PERIODS);
        }
        int previousEnd = -1;
        for (int i = 0; i < rules.size(); i++) {
            String[] parts = rules.get(i).split("-");
            if (parts.length != 2) {
                return getString(R.string.main_period_format_invalid, i + 1);
            }
            int start = clockMinutes(parts[0]);
            int end = clockMinutes(parts[1]);
            if (start < 0 || end <= start) {
                return getString(R.string.main_period_time_invalid, i + 1);
            }
            if (previousEnd > start) {
                return getString(R.string.main_periods_order);
            }
            previousEnd = end;
        }
        return null;
    }

    private int usedPeriods(Course course) {
        int used=course.endPeriod;
        for(LessonSchedule.Change ch:course.changes.values()) if(ch.target!=0) used=Math.max(used,ch.last);
        return used;
    }
    private int maxUsedPeriod() {
        int max = 1;
        for (Course course : courses) {
            if (!course.temporary) {
                max = Math.max(max, usedPeriods(course));
            }
        }
        return max;
    }

    private void loadPeriodTimes() {
        periodTimes.clear();
        periodTimes.addAll(StoredTimetableSnapshot.readPeriodTimes(getSharedPreferences(PREFS_NAME, MODE_PRIVATE)));
    }

    private boolean savePeriodTimes(List<String> rules) {
        JSONArray array = new JSONArray();
        for (String rule : rules) {
            array.put(rule);
        }
        boolean committed = SafePreferences.commit(getSharedPreferences(PREFS_NAME, MODE_PRIVATE),
                new PreferenceTransaction().put(PERIOD_TIMES_KEY, array.toString()));
        if (!committed) {
            Toast.makeText(this, getString(R.string.main_period_save_failed), Toast.LENGTH_LONG).show();
            return false;
        }
        periodTimes.clear();
        periodTimes.addAll(rules);
        Toast.makeText(this, getString(R.string.main_period_saved), Toast.LENGTH_SHORT).show();
        return true;
    }

    private void sendDebugReminderTestNotification() {
        if (!BuildConfig.ENABLE_TEST_COURSE) {
            return;
        }
        if (!notificationsEnabled()) {
            showRemindersDisabledDialog(this::sendDebugReminderTestNotification);
            return;
        }
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            ensureNotificationPermission();
            Toast.makeText(this, getString(R.string.main_allow_notifications_first), Toast.LENGTH_SHORT).show();
            return;
        }
        android.app.NotificationManager manager =
                (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null && android.os.Build.VERSION.SDK_INT >= 24 && !manager.areNotificationsEnabled()) {
            Toast.makeText(this, getString(R.string.main_app_notifications_off), Toast.LENGTH_LONG).show();
            openNotificationSettings();
            return;
        }
        Course course = new Course();
        int period = currentPeriod();
        if (period < 1) {
            period = nearestDisplayPeriod();
        }
        course.name = getString(R.string.main_test_reminder_course);
        course.period = period;
        course.endPeriod = period;
        course.room = getString(R.string.main_test_reminder_room);
        int minutes = reminderLeadMinutes(course);
        if (!ClassReminderReceiver.sendDebugNotification(this, classReminderIntent(course))) {
            Toast.makeText(this, getString(R.string.main_test_send_failed), Toast.LENGTH_LONG).show();
            return;
        }
        showClassReminderPopup(course.name, periodRangeTime(course), course.room, minutes, false);
        Toast.makeText(this, getString(R.string.main_test_sent), Toast.LENGTH_SHORT).show();
    }

    private void showReminderStatusDialog() {
        if (isFinishing() || isDestroyed()) return;
        ModalCoordinator.Token token = modalCoordinator.tryAcquire("reminder_status");
        if (token == null) return;
        final android.app.Dialog[] holder = new android.app.Dialog[1];
        try {
            android.app.Dialog dialog = ReminderStatusDialog.create(this, () -> {
                modalCoordinator.dismissed(token);
                if (reminderStatusDialog == holder[0]) reminderStatusDialog = null;
            });
            holder[0] = dialog;
            reminderStatusDialog = dialog;
            dialog.show();
            modalCoordinator.opened(token);
        } catch (RuntimeException failure) {
            reminderStatusDialog = null;
            modalCoordinator.dismissed(token);
            throw failure;
        }
    }

    private String notificationStatusText() {
        if (!notificationsEnabled()) {
            return getString(R.string.main_status_reminders_off);
        }
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return getString(R.string.main_status_not_granted);
        }
        android.app.NotificationManager manager =
                (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager == null) {
            return getString(R.string.main_status_service_unavailable);
        }
        if (android.os.Build.VERSION.SDK_INT >= 24 && !manager.areNotificationsEnabled()) {
            return getString(R.string.main_status_blocked);
        }
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            android.app.NotificationChannel channel = manager.getNotificationChannel(ClassReminderReceiver.CHANNEL_ID);
            if (channel != null && channel.getImportance() == android.app.NotificationManager.IMPORTANCE_NONE) {
                return getString(R.string.main_status_channel_off);
            }
        }
        ReminderScheduler.Status status = ReminderScheduler.status(this);
        if (!status.submissionOk) {
            return getString(R.string.main_status_submit_failed);
        }
        if (status.pendingCourses <= 0 || status.nextTriggerAt <= 0L) {
            return getString(R.string.main_status_none_pending);
        }
        String nextTime = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
                .format(new java.util.Date(status.nextTriggerAt));
        String precision = status.exactAlarmAllowed ? getString(R.string.main_precision_exact) : getString(R.string.main_precision_inexact);
        return getString(R.string.main_status_scheduled, status.pendingCourses, nextTime, precision);
    }

    private void openReminderSystemSettings() {
        if (!notificationsEnabled()) {
            // The in-app switch is off; system settings cannot fix that.
            showRemindersDisabledDialog(null);
            return;
        }
        android.app.NotificationManager manager =
                (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        boolean notificationsEnabled = manager != null
                && (android.os.Build.VERSION.SDK_INT < 24 || manager.areNotificationsEnabled());
        boolean permissionGranted = android.os.Build.VERSION.SDK_INT < 33
                || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
        boolean channelEnabled = true;
        if (manager != null && android.os.Build.VERSION.SDK_INT >= 26) {
            android.app.NotificationChannel channel = manager.getNotificationChannel(ClassReminderReceiver.CHANNEL_ID);
            channelEnabled = channel == null
                    || channel.getImportance() != android.app.NotificationManager.IMPORTANCE_NONE;
        }
        ReminderScheduler.Status status = ReminderScheduler.status(this);
        if (permissionGranted && notificationsEnabled && channelEnabled
                && status.pendingCourses > 0
                && !status.exactAlarmAllowed
                && openExactAlarmSettings()) {
            return;
        }
        openNotificationSettings();
    }

    private void showRemindersDisabledDialog(Runnable afterEnable) {
        ModalCoordinator.Token token = acquireModal("reminders_off");
        if (token == null) return;
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.main_reminders_off_title))
                .setMessage(getString(R.string.main_reminders_off_message))
                .setPositiveButton(getString(R.string.main_turn_on_reminders), (d, which) -> {
                    applyNotificationToggle(true);
                    Toast.makeText(this, getString(R.string.main_reminders_on_toast), Toast.LENGTH_SHORT).show();
                    // A follow-up (test reminder popup) may open a window: run it after this one closes.
                    if (afterEnable != null) modalCoordinator.switchAfterDismiss(token, afterEnable);
                })
                .setNegativeButton(getString(R.string.main_not_now), null)
                .create();
        showOwnedDialog(token, dialog, true, null, null);
    }

    private boolean openExactAlarmSettings() {
        if (android.os.Build.VERSION.SDK_INT < 31) {
            return false;
        }
        try {
            startActivity(new Intent(
                    android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.parse("package:" + getPackageName())
            ));
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private void openNotificationSettings() {
        Intent intent;
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            intent = new Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName())
                    .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, ClassReminderReceiver.CHANNEL_ID);
        } else {
            intent = new Intent("android.settings.APP_NOTIFICATION_SETTINGS")
                    .putExtra("app_package", getPackageName())
                    .putExtra("app_uid", getApplicationInfo().uid);
        }
        try {
            startActivity(intent);
        } catch (Exception ignored) {
            Intent details = new Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())
            );
            startActivity(details);
        }
    }

    private void showDataManagement() {
        if (pendingImportUri != null || (importFlow != null && importFlow.stage() != ImportFlowState.Stage.DONE)) {
            Toast.makeText(this, R.string.data_import_busy, Toast.LENGTH_SHORT).show();
            return;
        }
        ModalCoordinator.Token token = acquireModal("data_management");
        if (token == null) return;
        if (!dataTransfer.open) dataTransfer.selectedDate = pastelDisplayedStart();
        dataTransfer.open = true;
        DataManagementDialog child = new DataManagementDialog(this, dataTransfer, this::afterDataRestore);
        dataDialog = child;
        showOwnedSettingsDialog(token, child.build(), () -> {
            child.dismiss(destroyingActivity);
            if (dataDialog == child) dataDialog = null;
        }, null);
        child.setResumed(activityResumed);
        child.start();
    }

    private void afterDataRestore() {
        clearEventUndo();
        pendingReminderPopups.clear();
        viewingWeek = 0;
        pastelBrowseDate = 0;
        settingsReturnPending = false;
        activityRecreating = true;
        cancelLegacyAlarms();
        // Alarm tokens are local to this install. Never import them from a different device.
        ReminderScheduler.clear(this);
        if (notificationsEnabled()) ReminderSourceRebuilder.rebuild(this);
        Toast.makeText(this, R.string.data_restored, Toast.LENGTH_LONG).show();
        recreate();
    }

    private void confirmDeleteCurrentConfiguration() {
        ModalCoordinator.Token token = acquireModal("delete_config");
        if (token == null) return;
        AlertDialog dialog = SettingsDialogStyle.of(this).builder()
                .setTitle(getString(R.string.main_delete_config))
                .setMessage(getString(R.string.main_delete_config_message))
                .setNegativeButton(getString(R.string.action_cancel), null)
                .setPositiveButton(getString(R.string.action_clear_timetable), (d, which) -> deleteCurrentConfiguration())
                .create();
        showOwnedSettingsDialog(token, dialog, null, null);
        styleDeleteButton(dialog);
    }

    private void styleDeleteButton(AlertDialog dialog) {
        Button deletePositive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (deletePositive != null) {
            UiSemanticPalette colors = semanticColors();
            deletePositive.setBackground(rippleBackground(colors.errorContainer, withAlpha(colors.error, 28), dp(12), Color.TRANSPARENT));
            deletePositive.setTextColor(colors.onErrorContainer);
        }
    }

    private void deleteCurrentConfiguration() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String legacyReminderCodes = prefs.getString(REMINDER_CODES_KEY, null);
        boolean committed = SafePreferences.commit(prefs, new PreferenceTransaction()
                .remove(COURSES_KEY)
                .remove(LEGACY_COURSES_KEY)
                .remove(PERIOD_TIMES_KEY)
                .remove(CALENDAR_START_KEY)
                .remove(CALENDAR_END_KEY)
                .remove(AcademicCalendarStore.TIME_ZONE_KEY)
                .remove(CALENDAR_WEEKS_KEY)
                .remove(CALENDAR_NAME_KEY)
                .remove(CALENDAR_INITIALIZED_KEY)
                .remove(REMINDER_CODES_KEY));
        if (!committed) {
            // Nothing was published: courses, calendar and reminders stay as they were.
            Toast.makeText(this, getString(R.string.main_delete_config_failed), Toast.LENGTH_LONG).show();
            return;
        }
        LegacyAlarms.cancel(this, legacyReminderCodes);
        // The differential update below removes only the deleted course reminders.
        courses.clear();
        storageLocked = false;
        loadPeriodTimes();
        selectedDay = currentSchoolDay();
        viewingWeek = 0;
        pastelBrowseDate = 0;
        addTemporaryDynamicIslandCourseIfDebug();
        // Personal events are not part of the timetable configuration; keep their reminders.
        scheduleClassReminderNotifications();
        render();
        Toast.makeText(this, getString(R.string.main_config_deleted), Toast.LENGTH_LONG).show();
    }

    private void showImportChooser() {
        if (!mayOpenModal()) return;
        if (storageLocked) {
            Toast.makeText(this, getString(R.string.main_locked_cannot_import), Toast.LENGTH_LONG).show();
            return;
        }
        newModalSheet().showImportChooser(this::openTimetableFilePicker, this::showPasteImport);
    }

    /** Plain-text import for timetables whose PDF layout the parser cannot read. */
    private void showPasteImport() {
        if (!mayOpenModal()) return;
        if (storageLocked) {
            Toast.makeText(this, getString(R.string.main_locked_cannot_import), Toast.LENGTH_LONG).show();
            return;
        }
        CourseBottomSheet sheet = newModalSheet();
        activePasteImport = sheet;
        Bundle restored = pendingPasteRestore;
        pendingPasteRestore = null;
        sheet.showPasteImport(
                TextTimetableParser.formatHint(), TextTimetableParser.example(), text -> {
                    TextTimetableParser.Result result = TextTimetableParser.parse(text, MAX_PERIODS, MAX_COURSES);
                    if (result.courses.isEmpty()) {
                        return joinImportErrors(result.errors);
                    }
                    if (!result.errors.isEmpty()) {
                        // Partial input is never imported silently: the user fixes the listed lines first.
                        return getResources().getQuantityString(R.plurals.main_paste_lines_need_fix,
                                result.errors.size(), result.errors.size(), joinImportErrors(result.errors));
                    }
                    cancelTimetableImport(); // a prior file worker must not replace this accepted text
                    // Accepted text is now a review, even while the sheet is finishing its close animation.
                    if (activePasteImport == sheet) activePasteImport = null;
                    importFlow = new ImportFlowState(result.courses, getString(R.string.main_pasted_text_source), null);
                    return null;
                }, restored, () -> {
                    if (activePasteImport == sheet) activePasteImport = null;
                }, this::resumeImportFlow);
    }

    private String joinImportErrors(List<String> errors) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < errors.size() && i < 5; i++) {
            if (builder.length() > 0) builder.append('\n');
            builder.append(errors.get(i));
        }
        if (errors.size() > 5) builder.append('\n').append(getString(R.string.main_more_errors, errors.size() - 5));
        return builder.toString();
    }

    private void openTimetableFilePicker() {
        if (storageLocked) {
            Toast.makeText(this, getString(R.string.main_locked_cannot_import), Toast.LENGTH_LONG).show();
            return;
        }
        try {
            startActivityForResult(TimetableDocument.picker(), REQUEST_IMPORT_FILE);
        } catch (android.content.ActivityNotFoundException missing) {
            Toast.makeText(this, R.string.data_picker_error, Toast.LENGTH_LONG).show();
        }
    }

    private void maybePromptCalendarSetup() {
        boolean initialized = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(CALENDAR_INITIALIZED_KEY, containsLegacyCalendar());
        if (!initialized) {
            showCalendarImportDialog(true);
        } else if (importFlow != null && importFlow.stage() == ImportFlowState.Stage.CALENDAR) {
            importFlow.finish();
            importFlow = null;
            uiHandler.post(this::drainDeferredModals);
        }
    }

    private boolean containsLegacyCalendar() {
        android.content.SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        return prefs.contains(CALENDAR_START_KEY) && prefs.contains(CALENDAR_END_KEY);
    }

    private void showCalendarImportDialog(boolean firstRun) {
        if (calendarDraft == null) {
            if (!firstRun && !mayOpenModal()) return;
            calendarDraft = new CalendarSetupDialog.State(firstRun,
                    firstRun ? "" : formatDate(calendarStartMillis()),
                    firstRun ? "" : formatDate(calendarEndMillis()));
        }
        ModalCoordinator.Token token = acquireModal(firstRun ? "calendar_setup" : "calendar_settings");
        if (token == null) return; // draft stays queued, including first-run setup
        final CalendarSetupDialog.State draft = calendarDraft;
        CalendarSetupDialog editor = new CalendarSetupDialog(this, draft,
                input(getString(R.string.sheet_pick_date), draft.start),
                input(getString(R.string.sheet_pick_date), draft.end),
                label(getString(R.string.main_label_term_start)), label(getString(R.string.main_label_term_end)),
                (start, end) -> {
                    if (!saveAcademicCalendar(getString(R.string.main_calendar_manual_name), start, end)) return false;
                    if (importFlow != null && importFlow.stage() == ImportFlowState.Stage.CALENDAR) {
                        importFlow.finish();
                        importFlow = null;
                    }
                    return true;
                });
        calendarEditor = editor;
        showOwnedDialog(token, editor.dialog, false, () -> {
            editor.closeChild();
            if (calendarEditor == editor) calendarEditor = null;
            if (!destroyingActivity && calendarDraft == draft) calendarDraft = null;
        }, null);
    }

    private boolean saveAcademicCalendar(String name, long startMillis, long endMillis) {
        if (endMillis < startMillis) {
            Toast.makeText(this, getString(R.string.main_end_before_start), Toast.LENGTH_LONG).show();
            return false;
        }
        int totalWeeks = Math.max(1, AgendaDates.week(startMillis, endMillis));
        if (totalWeeks > TimetableRules.MAX_WEEK) {
            Toast.makeText(this, getString(R.string.main_calendar_too_long, TimetableRules.MAX_WEEK), Toast.LENGTH_LONG).show();
            return false;
        }
        boolean committed = SafePreferences.commit(getSharedPreferences(PREFS_NAME, MODE_PRIVATE),
                AcademicCalendarStore.putDates(new PreferenceTransaction(), startMillis, endMillis)
                        .put(CALENDAR_WEEKS_KEY, totalWeeks)
                        .put(CALENDAR_NAME_KEY, name)
                        .put(CALENDAR_INITIALIZED_KEY, true));
        if (!committed) {
            Toast.makeText(this, getString(R.string.main_calendar_save_failed), Toast.LENGTH_LONG).show();
            return false;
        }
        viewingWeek = 0;
        pastelBrowseDate = 0;
        render();
        scheduleClassReminderNotifications();
        Toast.makeText(this, getResources().getQuantityString(R.plurals.main_calendar_saved, totalWeeks, totalWeeks), Toast.LENGTH_LONG).show();
        return true;
    }

    private void importTimetableFile(Uri uri) {
        pendingImportUri = uri;
        if (storageLocked) {
            cancelTimetableImport();
            Toast.makeText(this, getString(R.string.main_locked_cannot_import), Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, getString(R.string.main_parsing_file), Toast.LENGTH_SHORT).show();
        // Parse the full supported range first; otherwise courses after the configured
        // last period disappear silently before the user can review the import.
        final int maxPeriods = MAX_PERIODS;
        importFlow = null;
        final long token = fileImportDelivery.begin();
        Thread worker = new Thread(() -> {
            Runnable outcome;
            try {
                byte[] fileBytes = TimetableDocument.read(getContentResolver(), uri);
                String filename = TimetableDocument.filename(getContentResolver(), uri);
                TimetableFileParser.Result result = TimetableFileParser.parse(
                        fileBytes, filename, maxPeriods, MAX_STREAM_BYTES, MAX_COURSES);
                outcome = () -> parsedAndShowCourses(result.courses, result.source, uri, result.issues);
            } catch (ImportException error) {
                outcome = () -> Toast.makeText(this, getString(R.string.main_import_error, error.getMessage()), Toast.LENGTH_LONG).show();
            } catch (SecurityException error) {
                outcome = () -> Toast.makeText(this, getString(R.string.main_file_permission_lost), Toast.LENGTH_LONG).show();
            } catch (TimetableDocument.TooLarge overLimit) {
                outcome = () -> Toast.makeText(this, R.string.main_file_too_large, Toast.LENGTH_LONG).show();
            } catch (IOException unreadable) {
                outcome = () -> Toast.makeText(this, R.string.main_file_unreadable, Toast.LENGTH_LONG).show();
            } catch (Exception unsupported) {
                outcome = () -> Toast.makeText(this, R.string.main_file_import_failed, Toast.LENGTH_LONG).show();
            }
            if (fileImportDelivery.offer(token, outcome)) {
                runOnUiThread(this::deliverPendingImportResult);
            }
        }, "timetable-import");
        fileImportThread = worker;
        worker.start();
    }

    /** Runs on the UI thread; shows the latest import result only while the activity is resumed. */
    private void deliverPendingImportResult() {
        if (restoringInteractions) return;
        Runnable result = fileImportDelivery.take();
        if (result == null || isFinishing() || isDestroyed()) {
            return;
        }
        releaseImportDocument();
        fileImportThread = null;
        result.run();
    }

    private void cancelTimetableImport() {
        fileImportDelivery.cancel();
        if (fileImportThread != null) {
            fileImportThread.interrupt();
            fileImportThread = null;
        }
        releaseImportDocument();
    }

    private void releaseImportDocument() {
        if (importGrantHeld) TimetableDocument.release(getContentResolver(), pendingImportUri);
        importGrantHeld = false;
        pendingImportUri = null;
    }

    private void parsedAndShowCourses(List<ParsedCourse> items, String source, Uri uri,
                                      Map<PdfCourseParser.Issue, Integer> issues) {
        if (isFinishing() || isDestroyed()) return;
        importFlow = new ImportFlowState(items, source, uri == null ? null : uri.toString());
        importFlow.issues.putAll(issues);
        // Even the first result must pass the same overlay/lifecycle gate as restored results.
        resumeImportFlow();
    }

    private void parsedAndShowCourses(List<ParsedCourse> items, String source, Uri uri) {
        parsedAndShowCourses(items, source, uri, Collections.emptyMap());
    }

    private void showImportReview(ImportFlowState flow) {
        if (flow != importFlow || !flow.canSubmit()) return;
        ModalCoordinator.Token token = acquireModal("import_review");
        if (token == null) return;
        boolean calendarSet = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(CALENDAR_INITIALIZED_KEY, containsLegacyCalendar());
        int periods = periodCount();
        long baseId = System.currentTimeMillis();
        ImportReview model = new ImportReview(flow, courses, calendarSet ? lessons() : null, periodTimes,
                eventsLocked ? null : personalEvents,
                MAX_COURSES, MAX_FIELD_LENGTH, staged -> importDefaults(staged, baseId));
        SettingsDialogStyle style = SettingsDialogStyle.of(this);
        if (model.displayRows.isEmpty()) {
            AlertDialog empty = style.builder().setTitle(getString(R.string.main_no_courses_found, flow.sourceLabel))
                    .setMessage(ImportReviewList.issues(this, flow)).setPositiveButton(R.string.action_close, null).create();
            showOwnedSettingsDialog(token, empty, () -> cancelImportWindow(flow, ImportFlowState.Stage.REVIEW), null);
            return;
        }
        AlertDialog review = style.builder().setTitle(R.string.main_import_result_title)
                .setPositiveButton(R.string.main_confirm_import, null)
                .setNegativeButton(R.string.action_cancel, null).create();
        ImportReviewList list = new ImportReviewList(this, flow, model, periods, index -> {
            if (flow != importFlow || !flow.canSubmit() || !modalCoordinator.owns(token)) return;
            flow.edit(index);
            modalCoordinator.switchAfterDismiss(token, this::resumeImportFlow);
            review.dismiss();
        });
        review.setView(list);
        showOwnedSettingsDialog(token, review, () -> cancelImportWindow(flow, ImportFlowState.Stage.REVIEW), null);
        list.opened(review);
        review.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (flow != importFlow || !flow.canSubmit() || !modalCoordinator.owns(token)) return;
            if (model.needsPeriods()) {
                flow.configurePeriods();
                modalCoordinator.switchAfterDismiss(token, this::resumeImportFlow);
                review.dismiss();
                return;
            }
            // A checkbox changes this snapshot; confirmation and retries must not re-plan it.
            ImportPlanner.Plan<Course> plan = model.plan;
            ImportPlanner.Result result = plan.result;
            if (!result.changed()) {
                review.dismiss(); // Already up to date, excluded everything, or at capacity.
                return;
            }
            if (!saveCourses(plan.candidate)) return;
            flow.committed(result); // Erase the payload before rendering, dismissing or saving instance state.
            if (displayMode.showsCourses()) {
                for (ImportPlanner.Decision decision : plan.decisions) {
                    if (decision.action != ImportPlanner.Action.SKIP) { selectedDay = decision.day; break; }
                }
                viewingWeek = 0;
                pastelBrowseDate = 0;
                render();
            }
            modalCoordinator.switchAfterDismiss(token, this::resumeImportFlow);
            review.dismiss();
        });
    }

    private void showImportEditor(ImportFlowState flow) {
        ModalCoordinator.Token token = acquireModal("import_editor");
        if (token == null) return;
        ImportRowEditor editor = new ImportRowEditor(this, flow.draft(), MAX_PERIODS, MAX_FIELD_LENGTH, this::spinner);
        showOwnedSettingsDialog(token, editor.dialog, () -> {
            if (!destroyingActivity && importFlow == flow) flow.endEdit(false);
        }, this::resumeImportFlow);
        editor.dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (flow != importFlow || flow.stage() != ImportFlowState.Stage.EDIT
                    || !modalCoordinator.owns(token) || !editor.validate()) return;
            flow.endEdit(true);
            editor.dialog.dismiss();
        });
    }

    /** RESULT contains counts only, never the payload that could submit courses a second time. */
    private void showImportResult(ImportFlowState flow) {
        ModalCoordinator.Token token = acquireModal("import_result");
        if (token == null) return;
        ImportPlanner.Result result = flow.result();
        StringBuilder skipLog = new StringBuilder();
        if (flow.rejected() > 0) skipLog.append(ImportReviewList.issues(this, flow)).append('\n');
        if (flow.omitted > 0) skipLog.append(getString(R.string.import_review_omitted, flow.omitted)).append('\n');
        for (ImportPlanner.Skip skip : result.skipped) {
            skipLog.append(getString(skip.reason == ImportPlanner.SkipReason.LIMIT
                    ? R.string.main_skip_limit : R.string.main_skip_exists, skip.name)).append('\n');
        }
        String summary = getString(R.string.main_import_result_imported, result.imported)
                + (result.updated > 0 ? getString(R.string.main_import_result_updated, result.updated) : "")
                + getString(R.string.main_import_result_skipped, result.skipped.size() + flow.rejected() + flow.omitted);
        AlertDialog dialog = new MaterialAlertDialogBuilder(this).setTitle(summary)
                .setMessage(skipLog.length() > 0 ? getString(R.string.main_skip_reasons, skipLog.toString()) : null)
                .setPositiveButton(getString(R.string.action_ok), null).create();
        showOwnedDialog(token, dialog, true, () -> {
            if (destroyingActivity || importFlow != flow) return;
            boolean initialized = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .getBoolean(CALENDAR_INITIALIZED_KEY, containsLegacyCalendar());
            flow.resultClosed(initialized);
            if (flow.stage() == ImportFlowState.Stage.DONE) importFlow = null;
        }, this::resumeImportFlow);
    }

    private ImportPlanner.Preparer<Course> importDefaults(List<Course> saved, long baseId) {
        Map<String, Integer> shared = CourseColorRules.colorsByName(saved);
        int[][] used = new int[7][COURSE_COLORS.length];
        java.util.Set<Long> ids = new java.util.HashSet<>();
        for (Course c : saved) {
            ids.add(c.id);
            if (!c.temporary) used[c.day][paletteIndex(c.color)]++;
        }
        return (item, staged, sequence) -> {
            item.id = baseId + sequence;
            while (!ids.add(item.id)) item.id++;
            String key = TimetableRules.normalizedCourseText(item.name);
            Integer color = shared.get(key);
            item.color = color == null ? bestCourseColor(used[item.day]) : color;
            shared.put(key, item.color);
            used[item.day][paletteIndex(item.color)]++;
        };
    }

    private int chooseCourseColorForDay(int day, long ignoredCourseId) {
        int[] used = new int[COURSE_COLORS.length];
        for (Course course : courses) {
            if (!course.temporary && course.id != ignoredCourseId && course.day == day) {
                used[paletteIndex(course.color)]++;
            }
        }
        return bestCourseColor(used);
    }

    // The selectable palette is fixed. Never convert all prior rows to HSV on every checkbox click.
    private static final class PaletteDistances {
        static final float[][] values = new float[COURSE_COLORS.length][COURSE_COLORS.length];
        static {
            for (int i = 0; i < values.length; i++) {
                for (int j = 0; j < i; j++) {
                    values[i][j] = values[j][i] = courseColorDistance(COURSE_COLORS[i], COURSE_COLORS[j]);
                }
            }
        }
    }

    private static int bestCourseColor(int[] used) {
        int bestColor = COURSE_COLORS[0];
        float bestScore = -Float.MAX_VALUE;
        for (int i = 0; i < COURSE_COLORS.length; i++) {
            float minDistance = Float.MAX_VALUE;
            for (int j = 0; j < used.length; j++) {
                if (used[j] > 0) minDistance = Math.min(minDistance, PaletteDistances.values[i][j]);
            }
            if (minDistance == Float.MAX_VALUE) return COURSE_COLORS[0];
            float score = minDistance - used[i] * 220f - i * 0.01f;
            if (score > bestScore) {
                bestScore = score;
                bestColor = COURSE_COLORS[i];
            }
        }
        return bestColor;
    }

    private static float courseColorDistance(int left, int right) {
        float[] leftHsv = new float[3];
        float[] rightHsv = new float[3];
        Color.colorToHSV(left, leftHsv);
        Color.colorToHSV(right, rightHsv);
        float hueDelta = Math.abs(leftHsv[0] - rightHsv[0]);
        hueDelta = Math.min(hueDelta, 360f - hueDelta) / 180f;
        float saturationDelta = Math.abs(leftHsv[1] - rightHsv[1]);
        float valueDelta = Math.abs(leftHsv[2] - rightHsv[2]);
        return hueDelta * 120f + saturationDelta * 38f + valueDelta * 26f;
    }

    private List<Course> copyCourses() {
        List<Course> result = new ArrayList<>();
        for (Course course : courses) {
            result.add(course.copy());
        }
        return result;
    }

    private void upsertCourse(List<Course> candidate, Course draft, boolean colorManuallySelected) {
        Course stored = draft.copy();
        // Adding/renaming without picking a swatch inherits the target name's existing color.
        Integer shared = CourseColorRules.findColor(candidate, stored.name);
        if (!colorManuallySelected && shared != null) stored.color = shared;
        boolean replaced = false;
        for (int i = 0; i < candidate.size(); i++) {
            if (candidate.get(i).id == stored.id) {
                candidate.set(i, stored);
                replaced = true;
                break;
            }
        }
        if (!replaced) candidate.add(stored);
        // Apply on the candidate copies only: failed storage must not recolor live courses.
        CourseColorRules.applyColor(candidate, stored.name, stored.color);
    }

    private boolean isScheduleChanged(Course draft, Course editing) {
        if (editing == null) {
            return true;
        }
        if (draft.day != editing.day
                || draft.period != editing.period
                || draft.endPeriod != editing.endPeriod) {
            return true;
        }
        String draftWeeks = draft.weeks == null ? "" : draft.weeks;
        String editingWeeks = editing.weeks == null ? "" : editing.weeks;
        if (draftWeeks.equals(editingWeeks)) {
            return false;
        }
        // 文本不同但语义相同（如"1-8周"与"1-8"）也视为未改动
        return !TimetableRules.sameWeekExpression(draftWeeks, editingWeeks);
    }

    private String courseConflictMessage(Course conflict) {
        return getString(R.string.main_conflict_with, conflict.name)
                + ScheduleDay.label(conflict.actualDate) + ' ' + dayNames[conflict.day] + ' ' + conflict.periodLabel();
    }

    private boolean[] parseWeekSet(String value) {
        TimetableRules.WeekParseResult result = TimetableRules.parseWeeks(value);
        if (!result.valid) {
            return new boolean[TimetableRules.MAX_WEEK + 1];
        }
        return result.explicit ? result.weeks : null;
    }

    private int currentTeachingWeek() {
        long start = calendarStartMillis();
        long today = startOfTodayMillis();
        if (today > calendarEndMillis()) {
            return calendarTotalWeeks() + 1;
        }
        // 开学日所在的周一到周日都算第1周；更早的日子返回0（未开学）
        return Math.max(0, AgendaDates.week(start, today));
    }

    private int calendarTotalWeeks() {
        long start = calendarStartMillis();
        long end = calendarEndMillis();
        if (end < start) {
            return 20;
        }
        return Math.max(1, AgendaDates.week(start, end));
    }

    private long calendarStartMillis() {
        return AcademicCalendarStore.startMillis(getSharedPreferences(PREFS_NAME, MODE_PRIVATE));
    }

    private long calendarEndMillis() {
        return AcademicCalendarStore.endMillis(getSharedPreferences(PREFS_NAME, MODE_PRIVATE));
    }

    private long startOfTodayMillis() {
        Calendar calendar = Calendar.getInstance();
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar.getTimeInMillis();
    }

    private long dateMillis(int year, int month, int day) {
        Calendar calendar = Calendar.getInstance();
        calendar.set(Calendar.YEAR, year);
        calendar.set(Calendar.MONTH, month);
        calendar.set(Calendar.DAY_OF_MONTH, day);
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar.getTimeInMillis();
    }

    private String formatDate(long millis) {
        return CalendarSetupDialog.formatDate(millis);
    }

    private long timeOnDateMillis(long dateMillis, int minutes) {
        if (minutes < 0) {
            return Long.MAX_VALUE;
        }
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(dateMillis);
        calendar.set(Calendar.HOUR_OF_DAY, minutes / 60);
        calendar.set(Calendar.MINUTE, minutes % 60);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar.getTimeInMillis();
    }

    private SummaryCourse nextUpcomingCourseFromToday(LessonSchedule term, long now) {
        Course next = null;
        long nextStartAt = Long.MAX_VALUE;
        int today = ScheduleDay.at(now), weekday = ScheduleDay.weekday(today);
        for (Course series : courses) {
            if (series.invalidWeeks || (series.temporary && series.day != weekday)) continue;
            int minutes = courseStartMinutes(series);
            long at = series.temporary ? ScheduleDay.time(today, minutes) : term.nextRegularStart(series, today, minutes, now);
            if (at > now && at < nextStartAt) {
                next = series.temporary ? series : LessonSchedule.project(series, ScheduleDay.at(at), null);
                nextStartAt = at;
            }
            // An earlier source can be moved into the future (and vice versa). Compare actual dates.
            for (LessonSchedule.Change change : series.changes.values()) {
                if (change.target < today || change.target < term.start || change.target > term.end
                        || !term.active(series, change.source)) continue;
                Course moved = LessonSchedule.project(series, change.source, change);
                at = ScheduleDay.time(moved.actualDate, courseStartMinutes(moved));
                if (at > now && at < nextStartAt) {
                    next = moved;
                    nextStartAt = at;
                }
            }
        }
        return next == null ? null : new SummaryCourse(next, next.day, nextStartAt);
    }

    private Course currentCourseInProgress(LessonSchedule term, long now) {
        Course current = null;
        int today = ScheduleDay.at(now), weekday = ScheduleDay.weekday(today);
        int seconds = secondsOfDay(now);
        for (Course base : courses) {
            if (base.invalidWeeks || (base.day != weekday && base.changes.isEmpty())) continue;
            List<Course> candidates = base.temporary ? Collections.singletonList(base) : term.between(base, today, today);
            for (Course course : candidates) {
                if (projectedState(course, seconds) != TimetableRules.TemporalState.IN_PROGRESS) continue;
                if (current == null || compareCourseTime(course, current) < 0) current = course;
            }
        }
        return current;
    }

    // Only for effective occurrences already projected onto today's local date.
    private TimetableRules.TemporalState projectedState(Course course, int seconds) {
        return TimetableRules.temporalStateForDateComparison(!course.invalidWeeks, 0, courseStartSeconds(course),
                courseEndSeconds(course), seconds, upcomingShakeStartMinutes(course) * 60);
    }

    private int compareCourseTime(Course left, Course right) {
        int leftStart = courseStartSeconds(left);
        int rightStart = courseStartSeconds(right);
        if (leftStart != rightStart) {
            return Integer.compare(leftStart, rightStart);
        }
        int leftEnd = courseEndSeconds(left);
        int rightEnd = courseEndSeconds(right);
        if (leftEnd != rightEnd) {
            return Integer.compare(leftEnd, rightEnd);
        }
        String leftName = left.name == null ? "" : left.name;
        String rightName = right.name == null ? "" : right.name;
        return leftName.compareTo(rightName);
    }

    private String periodRangeTime(Course course) {
        if (course.customStartMinutes >= 0 && course.customEndMinutes >= 0) {
            return clockText(course.customStartMinutes) + "-" + clockText(course.customEndMinutes);
        }
        int startIndex = clamp(course.period, 1, periodCount()) - 1;
        int endIndex = clamp(course.endPeriod, 1, periodCount()) - 1;
        String[] startParts = periodTimes.get(startIndex).split("-");
        String[] endParts = periodTimes.get(endIndex).split("-");
        if (startParts.length == 2 && endParts.length == 2) {
            return startParts[0] + "-" + endParts[1];
        }
        return periodTime(course.period);
    }

    private String periodTime(int period) {
        int index = period - 1;
        if (index < 0 || index >= periodCount()) {
            return getString(R.string.main_time_not_set);
        }
        return periodTimes.get(index);
    }

    private int currentSchoolDay() {
        int dayOfWeek = Calendar.getInstance().get(Calendar.DAY_OF_WEEK);
        return dayOfWeek == Calendar.SUNDAY ? 6 : dayOfWeek - Calendar.MONDAY;
    }

    private Spinner spinner(String[] values) {
        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, values) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                View view = super.getView(position, convertView, parent);
                styleSpinnerText(view, false);
                return view;
            }

            @Override
            public View getDropDownView(int position, View convertView, ViewGroup parent) {
                View view = super.getDropDownView(position, convertView, parent);
                styleSpinnerText(view, true);
                return view;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setMinimumHeight(dp(52));
        spinner.setPopupBackgroundDrawable(elevatedCardBackground(cardColor(), dp(14)));
        return spinner;
    }

    private void styleSpinnerText(View view, boolean dropdown) {
        if (!(view instanceof TextView)) {
            return;
        }
        TextView text = (TextView) view;
        text.setTextColor(primaryTextColor());
        text.setTextSize(dropdown ? 15 : 16);
        text.setTypeface(appTypeface(Typeface.NORMAL));
        text.setGravity(Gravity.CENTER_VERTICAL);
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setMinHeight(dp(dropdown ? 46 : 52));
        text.setPadding(dp(14), 0, dp(dropdown ? 14 : 42), 0);
        text.setBackground(dropdown
                ? buttonBackground(cardColor(), 0)
                : elevatedCardBackground(cardColor(), dp(14)));
    }

    private TextView label(String text) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(13);
        label.setTypeface(appTypeface(Typeface.BOLD));
        label.setLetterSpacing(0.05f);
        label.setTextColor(secondaryTextColor());
        label.setPadding(0, dp(10), 0, dp(5));
        return label;
    }

    private EditText input(String hint, String value) {
        EditText editText = new EditText(this);
        editText.setHint(hint);
        editText.setText(value == null ? "" : value);
        editText.setSingleLine(true);
        editText.setTextSize(16);
        editText.setTextColor(primaryTextColor());
        editText.setHintTextColor(secondaryTextColor());
        editText.setPadding(dp(14), dp(12), dp(14), dp(12));
        editText.setBackground(elevatedCardBackground(cardColor(), dp(14)));
        editText.setFilters(new InputFilter[]{new InputFilter.LengthFilter(MAX_FIELD_LENGTH)});
        return editText;
    }

    private LinearLayout.LayoutParams fieldParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        params.setMargins(0, 0, 0, dp(4));
        return params;
    }

    private android.graphics.drawable.Drawable rippleBackground(int contentColor, int rippleColor, int radius, int strokeColor) {
        GradientDrawable content = roundedSurface(contentColor, radius, strokeColor);
        GradientDrawable mask = roundedSurface(Color.WHITE, radius, Color.TRANSPARENT);
        return new android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(rippleColor),
                content,
                mask
        );
    }

    private GradientDrawable roundedSurface(int color, int radius, int strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        if (strokeColor != Color.TRANSPARENT) {
            drawable.setStroke(dp(1), strokeColor);
        }
        return drawable;
    }

    private GradientDrawable buttonBackground(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        return drawable;
    }

    private GradientDrawable colorSwatchBackground(int color, boolean selected) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(14));
        drawable.setStroke(dp(selected ? 3 : 1), selected ? Color.WHITE : Color.argb(70, 255, 255, 255));
        return drawable;
    }

    private android.graphics.drawable.StateListDrawable swatchStateListBackground(int color, boolean selected) {
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, colorSwatchBackground(pressedButtonColor(color), selected));
        states.addState(new int[]{}, colorSwatchBackground(color, selected));
        return states;
    }

    private GradientDrawable elevatedCardBackground(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        drawable.setStroke(dp(1), borderColor());
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            // 在支持的设备上添加轻微阴影效果
            drawable.setStroke(dp(1), borderColor());
        }
        return drawable;
    }

    private int bgColor() {
        return isDarkMode ? DarkUiPalette.BACKGROUND : Color.rgb(245, 248, 252);
    }

    private int cardColor() {
        return isDarkMode ? DarkUiPalette.SURFACE : Color.rgb(255, 255, 255);
    }

    private int pressedButtonColor(int color) {
        return mixColor(color, Color.BLACK, isDarkMode ? 0.12f : 0.08f);
    }

    private int primaryTextColor() {
        return isDarkMode ? DarkUiPalette.INK : Color.rgb(18, 24, 33);
    }

    private int secondaryTextColor() {
        return isDarkMode ? DarkUiPalette.SECONDARY : Color.rgb(91, 101, 114);
    }

    private int borderColor() {
        return isDarkMode ? DarkUiPalette.LINE : Color.rgb(221, 228, 238);
    }

    private int accentColor() {
        return ACCENT_PRESETS[accentPresetIndex()][isDarkMode ? 1 : 0];
    }

    private PastelAccent pastelAccent() {
        return PastelAccent.of(accentColor(), isDarkMode);
    }

    private int accentPresetIndex() {
        int saved = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getInt(ACCENT_KEY, DEFAULT_ACCENT_PRESET);
        if (saved < 0 || saved >= ACCENT_PRESETS.length) {
            return DEFAULT_ACCENT_PRESET;
        }
        return saved;
    }

    static int accentColorFor(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        int saved = prefs.getInt(ACCENT_KEY, DEFAULT_ACCENT_PRESET);
        int index = (saved >= 0 && saved < ACCENT_PRESETS.length) ? saved : DEFAULT_ACCENT_PRESET;
        boolean dark = isDarkModeFor(context, prefs);
        return ACCENT_PRESETS[index][dark ? 1 : 0];
    }

    static boolean isDarkModeFor(Context context) {
        return isDarkModeFor(context, context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE));
    }

    private static boolean isDarkModeFor(Context context, SharedPreferences prefs) {
        int mode = prefs.getInt(THEME_KEY, 0);
        if (mode == 2) {
            return true;
        }
        if (mode == 1) {
            return false;
        }
        return (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    private void loadCourses() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        StoredTimetableSnapshot.Courses loaded = StoredTimetableSnapshot.readCourses(prefs, periodCount(), COURSE_COLORS);
        courses.clear();
        courses.addAll(loaded.items);
        storageLocked = !loaded.readable;
        if (storageLocked) {
            Toast.makeText(this, getString("decrypt".equals(loaded.error)
                    ? R.string.main_courses_decrypt_failed : R.string.main_courses_corrupt), Toast.LENGTH_LONG).show();
            return;
        }
        if (loaded.legacyNeedsMigration) saveCourses(courses);
        if (loaded.invalidWeekCount > 0) Toast.makeText(this,
                getResources().getQuantityString(R.plurals.main_invalid_weeks,
                        loaded.invalidWeekCount, loaded.invalidWeekCount), Toast.LENGTH_LONG).show();
    }

    @SuppressLint("ApplySharedPref") // 依赖 commit 返回值判断课程数据写入成败，不能改 apply
    private boolean saveCourses() {
        return saveCourses(courses);
    }

    /** Persists {@code candidate}; publishes it as {@link #courses} only after the commit succeeds. */
    @SuppressLint("ApplySharedPref") // 依赖 commit 返回值判断课程数据写入成败，不能改 apply
    private boolean saveCourses(List<Course> candidate) {
        if (storageLocked) {
            Toast.makeText(this, getString(R.string.main_locked_refuse_save), Toast.LENGTH_LONG).show();
            return false;
        }
        List<Course> normalized = new ArrayList<>();
        for (Course course : candidate) normalized.add(course.copy());
        CourseColorRules.synchronize(normalized);
        boolean saved = ListTransaction.commit(courses, normalized, this::writeCourses);
        if (saved) {
            scheduleClassReminderNotifications();
        }
        return saved;
    }

    @SuppressLint("ApplySharedPref") // 依赖 commit 返回值判断课程数据写入成败，不能改 apply
    private boolean writeCourses(List<Course> snapshot) {
        JSONArray array;
        try {
            array = TimetableRepository.courses(snapshot);
        } catch (Exception ignored) {
            Toast.makeText(this, getString(R.string.main_serialize_failed), Toast.LENGTH_SHORT).show();
            return false;
        }
        try {
            boolean committed = SafePreferences.commit(getSharedPreferences(PREFS_NAME, MODE_PRIVATE),
                    TimetableRepository.stageCourses(new PreferenceTransaction(), array));
            if (!committed) {
                Toast.makeText(this, getString(R.string.main_courses_write_failed), Toast.LENGTH_LONG).show();
            }
            return committed;
        } catch (Exception error) {
            Toast.makeText(this, getString(R.string.main_courses_encrypt_failed), Toast.LENGTH_LONG).show();
            return false;
        }
    }


    private int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value);
        } catch (Exception ignored) {
            return fallback;
        }
    }

    // ---------------------------------------------------------------- personal events

    private void loadPersonalEvents() {
        StoredTimetableSnapshot.Events loaded = StoredTimetableSnapshot.readEvents(
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE));
        personalEvents.clear();
        personalEvents.addAll(loaded.items);
        eventsLocked = !loaded.readable;
        if (eventsLocked) {
            Toast.makeText(this, getString(R.string.main_events_unreadable), Toast.LENGTH_LONG).show();
        }
    }

    @SuppressLint("ApplySharedPref") // 依赖 commit 返回值判断日程写入成败，不能改 apply
    private boolean writePersonalEvents(List<PersonalEvent> snapshot) {
        return TimetableRepository.saveEvents(getSharedPreferences(PREFS_NAME, MODE_PRIVATE), snapshot);
    }

    /** Deletions and bulk replacements keep the current page and week. */
    private String savePersonalEvents(List<PersonalEvent> candidate) {
        return savePersonalEvents(candidate, null);
    }

    /** Publish before navigating; browsePastelDate already renders the new data. */
    private String savePersonalEvents(List<PersonalEvent> next, PersonalEvent candidate) {
        if (eventsLocked) {
            return getString(R.string.main_events_locked_save);
        }
        if (!ListTransaction.commit(personalEvents, next, this::writePersonalEvents)) {
            return getString(R.string.main_events_save_failed);
        }
        clearEventUndo();
        scheduleClassReminderNotifications();
        if (candidate != null && pastelTimetable != null && displayMode.showsEvents() && !eventFromMine && candidate.showInTimetable) {
            refreshBrowseTimeZone();
            int monday = ScheduleDay.at(pastelDisplayedStart());
            int target = EventSeries.visibleDateAfterSave(candidate, monday);
            if (target != 0) {
                // Bind first, then select within the same batch. Otherwise a lazy list renders
                // the previous week just before being replaced by the week that was saved.
                pastelTimetable.updateContent(() -> {
                    if (target < monday || target > ScheduleDay.shift(monday, 6)) {
                        browsePastelDate(ScheduleDay.millis(target));
                    } else {
                        render();
                    }
                    if (displayMode != DisplayMode.AGENDA) pastelTimetable.showAgenda();
                });
                return null;
            }
        }
        render();
        return null;
    }

    private PersonalEvent eventAt(long id,int date) {
        PersonalEvent base=findPersonalEvent(id);
        return base==null || date==0 ? base : EventSeries.occurrence(base,date);
    }

    private PersonalEvent findPersonalEvent(long id) {
        for (PersonalEvent e : personalEvents) {
            if (e.id == id) {
                return e;
            }
        }
        return null;
    }

    /** Only events whose date falls inside the displayed teaching week are shown in 日程. */
    private void bindPastelEvents(long start) {
        if (pastelTimetable == null) {
            return;
        }
        long[] dates = AgendaDates.weekdays(start);
        String[] labels = new String[7];
        SimpleDateFormat format = new SimpleDateFormat(getString(R.string.main_date_pattern_month_day), uiLocale());
        for (int day = 0; day < 7; day++) {
            labels[day] = dates[day] > 0 ? format.format(new java.util.Date(dates[day])) : null;
        }
        List<TimetableView.EventEntry> visible = new ArrayList<>();
        shownEvents.clear();
        if (displayMode.showsEvents()) {
            int[] days = new int[7];
            for (int i = 0; i < days.length; i++) days[i] = ScheduleDay.at(dates[i]);
            for (PersonalEvent series : personalEvents) {
                for (PersonalEvent e : EventSeries.between(series, days[0], days[6])) {
                    if (!e.showInTimetable) continue;
                    int date = ScheduleDay.of(e);
                    int day = java.util.Arrays.binarySearch(days, date);
                    if (day < 0) continue;
                    TimetableView.EventEntry entry = new TimetableView.EventEntry();
                    entry.id = eventHandle(e);
                    entry.day = day;
                    entry.startMinutes = e.startMinutes;
                    entry.endMinutes = e.endMinutes;
                    entry.endMillis = e.endMillis();
                    entry.hasEnd = e.endMinutes != PersonalEvent.NO_END;
                    entry.title = e.title;
                    entry.time = e.timeLabel();
                    entry.location = e.location;
                    visible.add(entry);
                }
            }
        }
        pastelTimetable.setEvents(visible, labels, dates);
        refreshMinePage();
    }

    private void showPersonalEventDetail(PersonalEvent event) {
        if (!mayOpenModal()) return;
        // A series without an occurrence has no detail date. Its management row opens the rule itself.
        if (eventFromMine && event.repeat != EventSeries.ONCE && event.sourceDate == 0) {
            pendingDetailRestore = null;
            activeEventDetailId = 0;
            showPersonalEventEditor(event);
            return;
        }
        if (eventFromMine && pastelTimetable != null) pastelTimetable.setMineSelected(true);
        CourseBottomSheet sheet = newModalSheet();
        activeEventDetail = sheet;
        activeEventDetailId = event.id; detailEventDate=event.sourceDate;
        Bundle restored = pendingDetailRestore;
        pendingDetailRestore = null;
        sheet.showEventDetail(event, System.currentTimeMillis(), () -> {
            activeEventDetail = null;
            activeEventDetailId = 0;
            PersonalEvent latest = findPersonalEvent(event.id);
            if (latest != null && latest.repeat!=0 && event.sourceDate!=0) showChangeScope(true,latest.id,event.sourceDate);
            else if (latest != null) showPersonalEventEditor(latest);
            else if (eventFromMine) showMineSheet();
        }, () -> {
            if (activeEventDetail == sheet) {
                activeEventDetail = null;
                activeEventDetailId = 0;
            }
            if (eventFromMine && !isChangingConfigurations() && !isFinishing() && !isDestroyed()) showMineSheet();
        }, restored);
    }

    private String eventIdentity(PersonalEvent item) {
        String origin = item.sourceDate == 0 ? getString(R.string.repeat_once)
                : getString(R.string.sheet_event_original_date, ScheduleDay.label(item.sourceDate));
        return origin + " · " + PersonalEvent.remindLabel(item.remindMinutes)
                + (TextUtils.isEmpty(item.note) ? "" : "\n" + item.note);
    }

    /** Keep the short label unless two choices would look identical. Never expose a database id. */
    private String[] eventChoiceLabels(List<PersonalEvent> items) {
        String[] labels = new String[items.size()];
        java.util.Set<String> seen = new java.util.HashSet<>(), duplicates = new java.util.HashSet<>();
        for (int i = 0; i < items.size(); i++) {
            PersonalEvent e = items.get(i);
            labels[i] = e.title + "\n" + e.timeLabel() + (TextUtils.isEmpty(e.location) ? "" : " · " + e.location);
            if (!seen.add(labels[i])) duplicates.add(labels[i]);
        }
        Map<String, Integer> first = new HashMap<>();
        for (int i = 0; i < items.size(); i++) {
            if (!duplicates.contains(labels[i])) continue;
            String full = labels[i] + "\n" + eventIdentity(items.get(i));
            Integer previous = first.get(full);
            if (previous == null) {
                first.put(full, i);
                labels[i] = full;
            } else {
                labels[previous] = full + " · #" + (previous + 1);
                labels[i] = full + " · #" + (i + 1);
            }
        }
        return labels;
    }

    private String deletionDetails(PersonalEvent item) {
        String location = TextUtils.isEmpty(item.location) ? "" : " · " + item.location;
        boolean moved = item.sourceDate != 0 && item.sourceDate != ScheduleDay.of(item);
        if (!moved && item.remindMinutes == PersonalEvent.NO_REMINDER && TextUtils.isEmpty(item.note)) return location;
        return location + "\n" + eventIdentity(item);
    }

    /** The dialog always targets the pressed occurrence, even if the next Mine row changes while open. */
    private void confirmEventDeletion(long id, int source, boolean entire) {
        if (!mayOpenModal() || !displayMode.showsEvents()) return;
        if (eventsLocked) {
            Toast.makeText(this, R.string.main_events_locked_edit, Toast.LENGTH_LONG).show();
            return;
        }
        PersonalEvent series = findPersonalEvent(id);
        PersonalEvent item = source == 0 || series == null ? series : EventSeries.occurrence(series, source);
        if (item == null || item.sourceDate != source) {
            Toast.makeText(this, R.string.scope_removed, Toast.LENGTH_SHORT).show();
            return;
        }
        ModalCoordinator.Token token = acquireModal("delete_event");
        if (token == null) return;
        MaterialAlertDialogBuilder builder = SettingsDialogStyle.of(this).builder()
                .setTitle(R.string.sheet_delete_event_title)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_delete, null);
        boolean[] all = {source != 0 && entire};
        if (source != 0) {
            String when = ScheduleDay.label(ScheduleDay.of(item)) + "  " + item.timeLabel();
            String[] choices = {
                    getString(R.string.scope_once, when) + "\n" + item.title + deletionDetails(item),
                    getString(R.string.scope_event) + "\n" + getString(R.string.sheet_delete_series_message, series.title)
            };
            builder.setSingleChoiceItems(choices, all[0] ? 1 : 0, (d, which) -> all[0] = which == 1);
        } else if (series.repeat != EventSeries.ONCE) {
            // A fully canceled series in Mine has no occurrence to delete separately.
            builder.setMessage(getString(R.string.sheet_delete_series_message, series.title));
        } else {
            builder.setMessage(ScheduleDay.label(ScheduleDay.of(item)) + "  " + item.timeLabel() + deletionDetails(item) + "\n"
                    + getString(R.string.sheet_delete_event_message, item.title));
        }
        AlertDialog dialog = builder.create();
        Runnable cleanup = beginSettingsDraft(() -> {
            Bundle state = new Bundle();
            state.putString("kind", "delete_event");
            state.putLong("id", id);
            state.putInt("source", source);
            state.putBoolean("entire", all[0]);
            return state;
        });
        showOwnedSettingsDialog(token, dialog, cleanup, null);
        styleDeleteButton(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (!dialog.isShowing() || !modalCoordinator.owns(token)) return;
            if (deletePersonalEvent(all[0] ? series : item)) {
                cleanup.run();
                dialog.dismiss();
            }
        });
    }

    private boolean deletePersonalEvent(PersonalEvent target) {
        PersonalEvent series = findPersonalEvent(target.id);
        int index = personalEvents.indexOf(series);
        List<PersonalEvent> next = EventSeries.afterDeletion(personalEvents, target);
        String error = next == null ? getString(R.string.main_event_deleted_already) : savePersonalEvents(next);
        if (error != null) {
            Toast.makeText(this, error, Toast.LENGTH_SHORT).show();
            return false;
        }
        int duration = 5000;
        android.view.accessibility.AccessibilityManager accessibility =
                (android.view.accessibility.AccessibilityManager) getSystemService(ACCESSIBILITY_SERVICE);
        if (accessibility != null && android.os.Build.VERSION.SDK_INT >= 29) {
            duration = accessibility.getRecommendedTimeoutMillis(duration,
                    android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT
                            | android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS);
        } else if (accessibility != null && accessibility.isTouchExplorationEnabled()) {
            duration = 15000;
        }
        undoState.pending = new EventUndo(series, index, target, eventRevision(), SystemClock.elapsedRealtime() + duration);
        showEventUndo();
        return true;
    }

    private String eventRevision() {
        try { return getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(EVENTS_KEY, null); }
        catch (ClassCastException unreadable) { return null; }
    }

    private void dismissUndoBar() {
        Snackbar bar = undoBar;
        undoBar = null;
        if (bar != null) bar.dismiss();
        uiHandler.removeCallbacks(expireUndo);
    }

    private void clearEventUndo() {
        undoState.pending = null;
        dismissUndoBar();
    }

    private void showEventUndo() {
        EventUndo undo = undoState.pending;
        if (undo == null || destroyingActivity || !activityResumed) return;
        long remaining = undo.deadline - SystemClock.elapsedRealtime();
        if (remaining <= 0 || eventsLocked) { clearEventUndo(); return; }
        if (undoBar != null) return;
        Snackbar bar = Snackbar.make(findViewById(android.R.id.content),
                getString(R.string.main_event_deleted) + " · " + undo.title, Snackbar.LENGTH_INDEFINITE);
        if (pastelTimetable != null) {
            bar.setAnchorView(pastelTimetable.navigationBar());
            bar.setAnchorViewLayoutListenerEnabled(true);
        }
        bar.setAction(R.string.sheet_undo, v -> {
            if (destroyingActivity || !activityResumed || undoBar != bar || undoState.pending != undo) return;
            List<PersonalEvent> restored = undo.restore(personalEvents, eventRevision(), SystemClock.elapsedRealtime());
            if (restored == null) {
                clearEventUndo();
                Toast.makeText(this, R.string.sheet_undo_unavailable, Toast.LENGTH_SHORT).show();
                return;
            }
            String error = savePersonalEvents(restored);
            Toast.makeText(this, error == null ? getString(R.string.sheet_event_restored) : error, Toast.LENGTH_SHORT).show();
        });
        bar.addCallback(new Snackbar.Callback() {
            @Override public void onDismissed(Snackbar dismissed, int reason) {
                if (undoBar != dismissed) return;
                undoBar = null;
                if (reason == DISMISS_EVENT_ACTION) showEventUndo(); // Failed write: retry within the same deadline.
                else clearEventUndo();
            }
        });
        undoBar = bar;
        uiHandler.postDelayed(expireUndo, remaining);
        bar.show();
    }

    private void showPersonalEventEditor(PersonalEvent editing) {
        showPersonalEventEditor(editing, null);
    }

    private void showPersonalEventEditor(PersonalEvent editing, Long requestedDate) {
        if (!mayOpenModal()) return;
        if (eventFromMine && pastelTimetable != null) pastelTimetable.setMineSelected(true);
        if (eventsLocked) {
            Toast.makeText(this, getString(R.string.main_events_locked_edit), Toast.LENGTH_LONG).show();
            return;
        }
        PersonalEvent draft;
        if (editing != null) {
            draft = editing.copy();
        } else {
            draft = new PersonalEvent();
            Calendar now = Calendar.getInstance();
            draft.year = now.get(Calendar.YEAR);
            draft.month = now.get(Calendar.MONTH) + 1;
            draft.day = now.get(Calendar.DAY_OF_MONTH);
            // Next whole hour; past 23:00 suggest 09:00 tomorrow.
            int hour = now.get(Calendar.HOUR_OF_DAY) + 1;
            if (hour > 23) {
                now.add(Calendar.DAY_OF_YEAR, 1);
                draft.year = now.get(Calendar.YEAR);
                draft.month = now.get(Calendar.MONTH) + 1;
                draft.day = now.get(Calendar.DAY_OF_MONTH);
                hour = 9;
            }
            draft.startMinutes = hour * 60;
            draft.remindMinutes = 10;
            if (!eventFromMine && pastelTimetable != null && pastelBrowseDate != 0) {
                Calendar shown = Calendar.getInstance();
                shown.setTimeInMillis(AgendaDates.weekdays(pastelDisplayedStart())[currentSchoolDay()]);
                draft.year = shown.get(Calendar.YEAR);
                draft.month = shown.get(Calendar.MONTH) + 1;
                draft.day = shown.get(Calendar.DAY_OF_MONTH);
            }
            if (requestedDate != null) {
                Calendar selected = Calendar.getInstance();
                selected.setTimeInMillis(requestedDate);
                draft.year = selected.get(Calendar.YEAR);
                draft.month = selected.get(Calendar.MONTH) + 1;
                draft.day = selected.get(Calendar.DAY_OF_MONTH);
            }
        }
        CourseBottomSheet sheet = newModalSheet();
        activeEventEditor = sheet;
        activeEventId = editing == null ? 0 : editing.id; editEventDate=draft.sourceDate;
        Bundle restored = pendingEventRestore;
        pendingEventRestore = null;
        sheet.eventConflicts=this::eventConflicts;
        sheet.showEventEditor(editing != null, draft, candidate -> {
            List<PersonalEvent> next = new ArrayList<>(personalEvents);
            if (editing == null) {
                if (personalEvents.size() >= PersonalEvent.MAX_EVENTS) {
                    return getString(R.string.main_event_limit, PersonalEvent.MAX_EVENTS);
                }
                long id = System.currentTimeMillis();
                while (id == 0L || findPersonalEvent(id) != null) {
                    id++;
                }
                candidate.id = id;
                next.add(candidate);
            } else {
                boolean replaced = false;
                for (int i = 0; i < next.size(); i++) {
                    if (next.get(i).id == editing.id) {
                        candidate.id = editing.id;
                        if(editing.sourceDate!=0) {
                            PersonalEvent series=next.get(i).copy();
                            if(!EventSeries.scheduled(series,editing.sourceDate)) return getString(R.string.scope_removed);
                            series.changes.put(editing.sourceDate,candidate.copyFields()); next.set(i,series);
                        } else {
                            if(candidate.repeat==0) candidate.changes.clear();
                            else for(java.util.Iterator<Integer> it=candidate.changes.keySet().iterator();it.hasNext();)
                                if(!EventSeries.scheduled(candidate,it.next())) it.remove();
                            next.set(i, candidate);
                        }
                        replaced = true;
                        break;
                    }
                }
                if (!replaced) {
                    return getString(R.string.main_event_deleted_already);
                }
            }
            String error = savePersonalEvents(next, candidate);
            if (error == null) {
                Toast.makeText(this, editing == null ? getString(R.string.main_event_added) : getString(R.string.main_event_saved), Toast.LENGTH_SHORT).show();
            }
            return error;
        }, editing == null ? null : () -> deletePersonalEvent(editing), restored, () -> {
            if (activeEventEditor == sheet) {
                activeEventEditor = null;
                activeEventId = 0;
            }
            if (eventFromMine && !isChangingConfigurations() && !isFinishing() && !isDestroyed()) showMineSheet();
        });
    }

    private void showMineSheet() {
        if (pastelTimetable == null) return;
        pastelTimetable.setMineSelected(true);
        refreshMinePage();
    }

    private void refreshMinePage() {
        if (minePage == null) return;
        minePage.setDisplayMode(displayMode);
        // The page projects whole series at one instant, keeping empty ones out of the dated rows.
        List<PersonalEvent> rows = new ArrayList<>();
        if(displayMode.showsEvents()) for(PersonalEvent series:personalEvents) rows.add(series);
        minePage.setTimeRefresh(this::refreshMinePage);
        minePage.setEvents(rows);
        nextMineOccurrenceRefresh = minePage.nextChangeAt();
    }

    private String cleanField(String value) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        return trimmed.length() <= MAX_FIELD_LENGTH ? trimmed : trimmed.substring(0, MAX_FIELD_LENGTH);
    }

    private int safeColor(int color) { return COURSE_COLORS[paletteIndex(color)]; }

    private int paletteIndex(int color) {
        for (int i = 0; i < COURSE_COLORS.length; i++) if (COURSE_COLORS[i] == color) return i;
        int closest = 0;
        float bestDistance = Float.MAX_VALUE;
        for (int i = 0; i < COURSE_COLORS.length; i++) {
            float distance = rgbDistance(color, COURSE_COLORS[i]);
            if (distance < bestDistance) {
                bestDistance = distance;
                closest = i;
            }
        }
        return closest;
    }

    private float rgbDistance(int left, int right) {
        int red = Color.red(left) - Color.red(right);
        int green = Color.green(left) - Color.green(right);
        int blue = Color.blue(left) - Color.blue(right);
        return red * red + green * green + blue * blue;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private Typeface appTypeface(int style) {
        // System preset: the platform font stack, so the UI follows the system font setting.
        return AppFonts.typeface(this, style);
    }

    private static class SummaryCourse {
        final Course course;
        final int day;
        final long startAtMillis;

        SummaryCourse(Course course, int day, long startAtMillis) {
            this.course = course;
            this.day = day;
            this.startAtMillis = startAtMillis;
        }
    }
}
