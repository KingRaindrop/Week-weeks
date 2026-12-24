package com.weekweeks.app;

import android.app.*;
import android.content.*;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import java.lang.reflect.*;
import java.util.*;
import org.json.*;

/** Drives shipping forms against the real encrypted stores in the disposable audit package. */
final class ScheduleChangesDeviceChecks {
    interface Step { void run() throws Throwable; }
    final Instrumentation test; MainActivity a; final android.content.Context context;
    final int monday,tuesday,wednesday,thursday; final List<PersonalEvent> none=Collections.emptyList();
    ScheduleChangesDeviceChecks(Instrumentation test){this.test=test;context=test.getTargetContext();
        monday=ScheduleDay.at(AgendaDates.shift(TimetableRules.weekAnchorMillis(System.currentTimeMillis()),7));
        tuesday=ScheduleDay.shift(monday,1);wednesday=ScheduleDay.shift(monday,2);thursday=ScheduleDay.shift(monday,3);}
    static void run(Instrumentation test) throws Throwable {
        ScheduleChangesDeviceChecks c = new ScheduleChangesDeviceChecks(test);
        ok("com.weekweeks.app.audit".equals(c.context.getPackageName()) && !BuildConfig.ENABLE_TEST_COURSE,
                "Refusing a non-isolated or automatically seeded application");
        test.waitForIdleSync();
        SharedPreferences prefs = c.prefs();
        SharedPreferences diagnostics = c.context.getSharedPreferences("week_weeks_reminder_diagnostics_v1",
                Context.MODE_PRIVATE);
        Map<String, ?> original = new HashMap<>(prefs.getAll());
        Map<String, ?> originalDiagnostics = new HashMap<>(diagnostics.getAll());
        try {
            c.ui(() -> {
                // Cancel the previous alarms while their encrypted plan is still readable.
                ReminderScheduler.clear(c.context);
                replacePreferences(prefs, Collections.emptyMap());
            });
            c.exercise();
        } finally {
            try {
                c.ui(() -> {
                    if (c.a != null && !c.a.isFinishing() && !c.a.isDestroyed()) c.a.finish();
                });
                c.settle();
            } finally {
                c.ui(() -> c.restoreAuditState(prefs, original, diagnostics, originalDiagnostics));
            }
        }
    }

    private void restoreAuditState(SharedPreferences prefs, Map<String, ?> original,
                                   SharedPreferences diagnostics, Map<String, ?> originalDiagnostics) {
        try {
            try {
                ReminderScheduler.clear(context);
            } finally {
                replacePreferences(prefs, original);
                ReminderScheduler.rescheduleStored(context);
            }
        } finally {
            // Alarm registration writes new receipts and diagnostic timestamps.
            try { replacePreferences(prefs, original); }
            finally { replacePreferences(diagnostics, originalDiagnostics); }
        }
    }

    private static void replacePreferences(SharedPreferences store, Map<String, ?> snapshot) {
        PreferenceTransaction tx = new PreferenceTransaction();
        for (String key : store.getAll().keySet()) if (!snapshot.containsKey(key)) tx.remove(key);
        for (Map.Entry<String, ?> entry : snapshot.entrySet()) tx.put(entry.getKey(), entry.getValue());
        ok(SafePreferences.commit(store, tx) && snapshot.equals(store.getAll()),
                "Could not replace isolated schedule test preferences");
    }
    SharedPreferences prefs(){return context.getSharedPreferences(StoredTimetableSnapshot.PREFS_NAME,0);}
    void exercise() throws Throwable {
        Course c=new Course(); c.id=4101;c.name="Fixture lecture";c.room="A";c.day=1;c.period=c.endPeriod=1;
        JSONObject raw=new JSONObject().put("id",c.id).put("name",c.name).put("room","A").put("day",1).put("period",1);
        SecureStorage storage=new SecureStorage("week_weeks_courses_key");
        ok(SafePreferences.commit(prefs(),AcademicCalendarStore.putDates(new PreferenceTransaction(),ScheduleDay.millis(monday),ScheduleDay.millis(ScheduleDay.shift(monday,27)))
                .put("calendar_initialized",true).put(DisplayMode.PREF_KEY,DisplayMode.COMBINED.storedValue)
                .put("calendar_total_weeks",4).put(StoredTimetableSnapshot.COURSES_KEY,storage.encrypt(new JSONArray().put(raw).toString()))
                .put(StoredTimetableSnapshot.PERIOD_TIMES_KEY,"[\"08:00-09:00\",\"10:00-11:00\"]").put("notifications_enabled",true)),"fixture");
        a=(MainActivity)test.startActivitySync(new Intent(context,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK));settle();
        ui(()->{invoke(a,"browsePastelDate",new Class[]{long.class},ScheduleDay.millis(monday));actions().onCourse(c.id);});settle();
        ui(()->click(sheet("activeCourseDetail"),R.string.sheet_edit_course));settle();choose(0);
        ui(()->{LessonChangeDialog edit=lessonEditor();((Button)fld(edit,"date")).performClick();});settle();
        ui(()->pick((DatePickerDialog)fld(lessonEditor(),"picker"),wednesday));settle();
        ui(()->((EditText)fld(lessonEditor(),"room")).setText("B"));recreate();
        ui(()->{ok(((EditText)fld(lessonEditor(),"room")).getText().toString().equals("B"),"lesson draft lost on rotation");
            ok((int)fld(lessonEditor(),"target")==wednesday,"target date lost");lessonEditor().dialog.getButton(-1).performClick();});settle();
        Course moved=stored().courses.items.get(0);ok(moved.changes.get(tuesday).target==wednesday && moved.room.equals("A"),"series was overwritten");
        ui(()->{ok(entryLesson(c.id,wednesday).room.equals("B"),"moved lesson absent");ok(entryLesson(c.id,tuesday)==null,"original day still visible");});
        // Create a daily event from the actual editor, through its real recurrence and cutoff controls.
        ui(()->actions().onAddEventOnDate(ScheduleDay.millis(wednesday)));settle();
        ui(()->{Object form=fld(a,"activeEventEditor");EditText[] fields=(EditText[])fld(form,"activeEventInputs");
            fields[0].setText("Fixture training");fields[1].setText("08:30");fields[2].setText("09:30");
            ((Spinner)root(sheet("activeEventEditor")).findViewWithTag("event:repeat")).setSelection(EventSeries.DAILY);});settle();
        ui(()->root(sheet("activeEventEditor")).findViewWithTag("event:repeat_until").performClick());settle();
        ui(()->pick((DatePickerDialog)fld(fld(a,"activeEventEditor"),"activeEventDatePicker"),ScheduleDay.shift(wednesday,2)));settle();
        ui(()->click(sheet("activeEventEditor"),R.string.sheet_add_event));settle();
        ui(()->{Dialog prompt=confirmEvent();ok(find(root(prompt),"30",true)!=null && find(root(prompt),"Fixture lecture",true)!=null,"missing exact conflict details");click(prompt,R.string.conflict_back);});settle();
        ok(stored().events.items.isEmpty(),"back from conflict persisted event");
        ui(()->click(sheet("activeEventEditor"),R.string.sheet_add_event));settle();recreate();
        ui(()->click(confirmEvent(),R.string.conflict_keep));settle();
        PersonalEvent series=stored().events.items.get(0);ok(series.repeat==EventSeries.DAILY && series.until==ScheduleDay.shift(wednesday,2),"repeat rule/cutoff missing");
        ui(()->{Map<Long,PersonalEvent> shown=events();ok(shown.size()==3,"expected three distinct days");actions().onEvent(handle(thursday));});settle();
        ui(()->click(sheet("activeEventDetail"),R.string.sheet_edit_event));settle();choose(0);
        ui(()->{EditText[] fields=(EditText[])fld(fld(a,"activeEventEditor"),"activeEventInputs");fields[0].setText("Thursday only");fields[1].setText("11:15");fields[2].setText("12:15");});recreate();
        ui(()->click(sheet("activeEventEditor"),R.string.sheet_save_changes));settle();
        series=stored().events.items.get(0);ok(series.title.equals("Fixture training") && series.changes.get(thursday).title.equals("Thursday only"),"edited entire series instead");
        ui(()->{long key=lessonHandle(c.id,wednesday);actions().onEditCourse(key);});settle();choose(0);
        // Verify the other direction: course edit warns about existing events, cancel does not persist.
        String previous=prefs().getString(StoredTimetableSnapshot.COURSES_KEY,null);
        ui(()->{((EditText)fld(lessonEditor(),"room")).setText("C");lessonEditor().dialog.getButton(-1).performClick();});settle();
        ui(()->{AlertDialog prompt=(AlertDialog)fld(lessonEditor(),"confirmation");ok(find(root(prompt),"30",true)!=null,"course conflict missing");prompt.getButton(-2).performClick();});settle();
        ok(previous.equals(prefs().getString(StoredTimetableSnapshot.COURSES_KEY,null)),"cancelled conflict changed course");
        ui(()->lessonEditor().dialog.getButton(-3).performClick());settle();ui(()->((AlertDialog)fld(lessonEditor(),"confirmation")).getButton(-1).performClick());settle();
        ok(stored().courses.items.get(0).changes.get(tuesday).target==0,"cancellation not persisted");
        // Source rebuild and the persisted runtime plan must agree even after closing/reopening.
        ReminderSourceRebuilder.rebuild(context); Object plan=invokeStatic(ReminderScheduler.class,"loadSchedule",new Class[]{android.content.Context.class},context);
        @SuppressWarnings("unchecked") List<ReminderScheduler.Entry> alarms=(List<ReminderScheduler.Entry>)fld(plan,"entries");
        boolean baseAlarm=false,editAlarm=false,courseAlarm=false;
        for(ReminderScheduler.Entry entry:alarms) {
            if(entry.name.equals("Fixture training")){baseAlarm=entry.repeatAlarm!=null && entry.nextAfter(ScheduleDay.millis(thursday))==ScheduleDay.time(ScheduleDay.shift(thursday,1),500);}
            if(entry.name.equals("Thursday only")) editAlarm=entry.nextAfter(0)==ScheduleDay.time(thursday,665);
            if(entry.name.equals(c.name))courseAlarm=entry.room.equals("A")&&entry.nextAfter(0)==ScheduleDay.time(ScheduleDay.shift(tuesday,7),450);
        }
        ok(baseAlarm && editAlarm && courseAlarm,"stored reminders did not match effective courses/events");
        recreate();ui(()->{ok(entryLesson(c.id,wednesday)==null,"cancelled class returned");
            invoke(a,"browsePastelDate",new Class[]{long.class},ScheduleDay.millis(ScheduleDay.shift(monday,7)));
            ok(entryLesson(c.id,ScheduleDay.shift(tuesday,7)).room.equals("A"),"following week changed");});
        // Change the whole course from next week's card. The earlier cancellation must survive.
        ui(()->actions().onEditCourse(lessonHandle(c.id,ScheduleDay.shift(tuesday,7))));settle();choose(1);
        ui(()->{EditText[] fields=(EditText[])fld(fld(a,"activeCourseEditor"),"activeCourseInputs");fields[2].setText("Room D");
            click(sheet("activeCourseEditor"),R.string.sheet_save_changes);});settle();
        Course whole=stored().courses.items.get(0);
        ok(whole.room.equals("Room D") && whole.changes.get(tuesday).target==0,"entire-course save lost a cancelled day");
        ui(()->ok(entryLesson(c.id,ScheduleDay.shift(tuesday,7)).room.equals("Room D"),"following week did not update"));
        // Enter through the actual Mine row, switch from daily to selected weekdays, and keep Thursday's override.
        long seriesId=series.id;
        ui(()->actions().onMine());settle();
        ui(()->{View row=((MyEventsPage.Controller)fld(a,"minePage")).view.findViewWithTag(Long.valueOf(seriesId));
            ok(row!=null && row.performClick(),"missing Mine series row");});settle();
        ui(()->{ok((int)fld(a,"detailEventDate")==wednesday,"Mine opened another date");click(sheet("activeEventDetail"),R.string.sheet_edit_event);});settle();choose(1);
        ui(()->{Dialog d=sheet("activeEventEditor");EditText[] fields=(EditText[])fld(fld(a,"activeEventEditor"),"activeEventInputs");fields[0].setText("Weekly study");
            ((Spinner)root(d).findViewWithTag("event:repeat")).setSelection(EventSeries.WEEKLY);});settle();
        ui(()->{Dialog d=sheet("activeEventEditor");String[] labels=a.getResources().getStringArray(R.array.sheet_weekday_chips);
            View thu=findAction(root(d),labels[3]);ok(thu instanceof CheckBox && thu.isShown(),"Thursday checkbox missing");
            CheckBox choice=(CheckBox)thu;ok(!choice.isChecked(),"Thursday was already selected");
            choice.performClick();ok(choice.isChecked(),"Thursday not selected after tap");
            click(d,R.string.sheet_save_changes);});settle();
        PersonalEvent weekly=stored().events.items.get(0);
        ok(weekly.repeat==EventSeries.WEEKLY && weekly.weekdays==((1<<2)|(1<<3)) && weekly.until==ScheduleDay.shift(wednesday,2),"weekly rule, selected days or cutoff lost");
        ok(EventSeries.occurrence(weekly,wednesday).title.equals("Weekly study") && EventSeries.occurrence(weekly,thursday).title.equals("Thursday only")
                && EventSeries.occurrence(weekly,ScheduleDay.shift(thursday,1))==null,"editing the series changed its exception or kept a deselected day");
        verifyLongConflictReview(c.id, weekly);
    }

    /** A busy week has more than a screenful of conflicts. Review the last one in both editors. */
    void verifyLongConflictReview(long courseId, PersonalEvent weekly) throws Throwable {
        int target=ScheduleDay.shift(tuesday,7);
        List<PersonalEvent> fixture=new ArrayList<>(); fixture.add(weekly);
        for(int i=0;i<25;i++) {
            PersonalEvent e=new PersonalEvent();e.id=55000+i;e.title=String.format(Locale.ROOT,"Overlap %02d", i);
            ScheduleDay.set(e,target);e.startMinutes=495;e.endMinutes=525;fixture.add(e);
        }
        ui(()->{ok(invoke(a,"savePersonalEvents",new Class[]{List.class},fixture)==null,"conflict fixture not written");
            invoke(a,"browsePastelDate",new Class[]{long.class},ScheduleDay.millis(target));
            actions().onEditCourse(lessonHandle(courseId,target));});settle();choose(1);
        ui(()->{EditText[] fields=(EditText[])fld(fld(a,"activeCourseEditor"),"activeCourseInputs");fields[2].setText("Room E");
            click(sheet("activeCourseEditor"),R.string.sheet_save_changes);});settle();
        ui(()->scrollToLast((Dialog)fld(fld(a,"activeCourseEditor"),"confirmation")));settle();
        int[] anchor={-1};ui(()->{Dialog d=(Dialog)fld(fld(a,"activeCourseEditor"),"confirmation");
            ok(find(root(d),"Overlap 24",true)!=null,"last conflict unavailable");anchor[0]=conflictRows(d).getFirstVisiblePosition();ok(anchor[0]>0,"list did not scroll");});
        recreate();ui(()->{Dialog d=(Dialog)fld(fld(a,"activeCourseEditor"),"confirmation");
            ok(conflictRows(d).getFirstVisiblePosition()==anchor[0] && find(root(d),"Overlap 24",true)!=null,"review position lost on rotation");
            click(d,R.string.conflict_back);});settle();
        ok(stored().courses.items.get(0).room.equals("Room D"),"long review persisted on Back");
        ui(()->{Dialog d=sheet("activeCourseEditor");EditText[] fields=(EditText[])fld(fld(a,"activeCourseEditor"),"activeCourseInputs");
            ok(fields[2].getText().toString().equals("Room E"),"Back lost draft");click(d,R.string.sheet_save_changes);});settle();
        ui(()->scrollToLast((Dialog)fld(fld(a,"activeCourseEditor"),"confirmation")));settle();
        ui(()->click((Dialog)fld(fld(a,"activeCourseEditor"),"confirmation"),R.string.conflict_keep));settle();
        ok(stored().courses.items.get(0).room.equals("Room E"),"long review did not save");
        ui(()->actions().onEditCourse(lessonHandle(courseId,target)));settle();choose(0);
        ui(()->lessonEditor().dialog.getButton(-1).performClick());settle();
        ui(()->scrollToLast((Dialog)fld(lessonEditor(),"confirmation")));settle();
        ui(()->{AlertDialog d=(AlertDialog)fld(lessonEditor(),"confirmation");ok(find(root(d),"Overlap 24",true)!=null,"single lesson truncated conflicts");
            d.getButton(-2).performClick();});settle();
    }
    ListView conflictRows(Dialog d){return (ListView)root(d).findViewWithTag("schedule:conflicts");}
    void scrollToLast(Dialog d){ListView rows=conflictRows(d);ok(rows!=null && rows.getCount()==25,"did not list all 25 conflicts");
        rows.setSelectionFromTop(rows.getCount()-1,0);
    }
    void choose(int index)throws Throwable{ui(()->{List<?> owned=(List<?>)fld(a,"ownedDialogs"); AlertDialog d=(AlertDialog)owned.get(owned.size()-1);
        ListView l=d.getListView();ok(l!=null,"scope picker missing");l.performItemClick(l.getChildAt(index),index,l.getAdapter().getItemId(index));});settle();}
    StoredTimetableSnapshot stored(){StoredTimetableSnapshot s=StoredTimetableSnapshot.load(prefs());ok(s.courses.readable&&s.events.readable,"unreadable snapshot");return s;}
    @SuppressWarnings("unchecked") Map<Long,PersonalEvent> events()throws Throwable{return (Map<Long,PersonalEvent>)fld(a,"shownEvents");}
    long handle(int day)throws Throwable{for(Map.Entry<Long,PersonalEvent> e:events().entrySet())if(ScheduleDay.of(e.getValue())==day)return e.getKey();throw new AssertionError("missing event "+day);}
    @SuppressWarnings("unchecked") long lessonHandle(long id,int date)throws Throwable{for(Map.Entry<Long,Course> e:((Map<Long,Course>)fld(a,"shownLessons")).entrySet())if(e.getValue().id==id&&e.getValue().actualDate==date)return e.getKey();return 0;}
    Course entryLesson(long id,int date)throws Throwable{long h=lessonHandle(id,date);return h==0?null:(Course)invoke(a,"shownLesson",new Class[]{long.class},h);}
    Dialog confirmEvent()throws Throwable{return (Dialog)fld(fld(a,"activeEventEditor"),"confirmation");}
    LessonChangeDialog lessonEditor()throws Throwable{return (LessonChangeDialog)fld(a,"activeLessonChange");}
    Dialog sheet(String name)throws Throwable{return (Dialog)fld(fld(a,name),"mainDialog");}
    TimetableView.Actions actions()throws Throwable{return (TimetableView.Actions)fld(fld(a,"pastelTimetable"),"actions");}
    void recreate()throws Throwable{Instrumentation.ActivityMonitor m=test.addMonitor(MainActivity.class.getName(),null,false);try{ui(()->a.recreate());MainActivity fresh=(MainActivity)test.waitForMonitorWithTimeout(m,10000);ok(fresh!=null && fresh!=a,"recreate failed");a=fresh;settle();}finally{test.removeMonitor(m);}}
    static void pick(DatePickerDialog p,int day){p.updateDate(day/10000,day/100%100-1,day%100);p.getButton(-1).performClick();}
    static View root(Dialog d){ok(d!=null&&d.isShowing(),"expected visible dialog");return d.getWindow().getDecorView();}
    void click(Dialog d,int res){View v=findAction(root(d),a.getString(res));ok(v!=null && v.performClick(),"missing clickable action: "+a.getString(res));}
    static View findAction(View v,String text){if(v instanceof TextView && v.isClickable() && text.contentEquals(((TextView)v).getText())) return v; if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){View t=findAction(g.getChildAt(i),text);if(t!=null)return t;}}return null;}
    static View find(View v,String text,boolean partial){if(v instanceof TextView){String value=((TextView)v).getText().toString();if(partial?value.contains(text):value.equals(text))return v;}if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){View f=find(g.getChildAt(i),text,partial);if(f!=null)return f;}}return null;}
    static Object fld(Object o,String n)throws Throwable{Field f=o.getClass().getDeclaredField(n);f.setAccessible(true);return f.get(o);}
    static Object invoke(Object o,String n,Class<?>[] sig,Object...args)throws Throwable{Method m=o.getClass().getDeclaredMethod(n,sig);m.setAccessible(true);return m.invoke(o,args);}
    static Object invokeStatic(Class<?> c,String n,Class<?>[] sig,Object...args)throws Throwable{Method m=c.getDeclaredMethod(n,sig);m.setAccessible(true);return m.invoke(null,args);}
    void ui(Step s)throws Throwable{Throwable[] e={null};test.runOnMainSync(()->{try{s.run();}catch(Throwable ex){e[0]=ex;}});if(e[0]!=null)throw e[0];}
    void settle(){test.waitForIdleSync();SystemClock.sleep(270L);test.waitForIdleSync();}
    static void ok(boolean v,String msg){if(!v)throw new AssertionError(msg);}
}
