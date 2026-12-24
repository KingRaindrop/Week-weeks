# Behavioral regression harness: compile the actual scheduler and both receivers against
# deterministic in-memory Android service doubles. Does not test Android IPC or Keystore.
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
if (-not $env:JAVA_HOME) { throw 'Set JAVA_HOME to JDK 17 or newer.' }
$javac = Join-Path $env:JAVA_HOME 'bin\javac.exe'
$java = Join-Path $env:JAVA_HOME 'bin\java.exe'
$out = Join-Path $root ('build\reminder-regression-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force -Path $out | Out-Null
$sources = @{
'android/annotation/SuppressLint.java' = @'
package android.annotation;
public @interface SuppressLint { String[] value(); }
'@
'android/Manifest.java' = @'
package android;
public class Manifest { public static class permission { public static final String POST_NOTIFICATIONS="post"; } }
'@
'android/os/Build.java' = @'
package android.os;
public class Build { public static class VERSION { public static int SDK_INT=33; } }
'@
'android/os/SystemClock.java' = @'
package android.os;
public class SystemClock { public static long elapsedMillis=864_000_000L; public static long elapsedRealtime(){return elapsedMillis;} public static long elapsedRealtimeNanos() { return System.nanoTime(); } }
'@
'android/content/pm/PackageManager.java' = @'
package android.content.pm;
public class PackageManager { public static final int PERMISSION_GRANTED=0; }
'@
'android/net/Uri.java' = @'
package android.net;
public class Uri { public static Uri parse(String value) { return new Uri(); } }
'@
'android/util/Base64.java' = @'
package android.util;
public class Base64 {
 public static final int NO_WRAP=2, URL_SAFE=8;
 public static String encodeToString(byte[] b,int f){return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(b);}
}
'@
'android/content/Intent.java' = @'
package android.content;
import java.util.*;
public class Intent {
 public static final String ACTION_BOOT_COMPLETED="android.intent.action.BOOT_COMPLETED", ACTION_MY_PACKAGE_REPLACED="android.intent.action.MY_PACKAGE_REPLACED";
 public static final String ACTION_TIME_CHANGED="android.intent.action.TIME_SET", ACTION_TIMEZONE_CHANGED="android.intent.action.TIMEZONE_CHANGED";
 public static final int FLAG_ACTIVITY_NEW_TASK=1, FLAG_ACTIVITY_CLEAR_TOP=2, FLAG_ACTIVITY_SINGLE_TOP=4;
 private final Map<String,Object> extras=new HashMap<>(); private String action;
 public Intent() {} public Intent(Context c,Class<?> cls) {} public Intent(String action) { this.action=action; }
 public String getAction(){return action;}
 public Intent putExtra(String k,String v){extras.put(k,v);return this;}
 public Intent putExtra(String k,int v){extras.put(k,v);return this;}
 public Intent putExtra(String k,long v){extras.put(k,v);return this;}
 public Intent putExtra(String k,boolean v){extras.put(k,v);return this;}
 public boolean hasExtra(String k){return extras.containsKey(k);}
 public void removeExtra(String k){extras.remove(k);}
 public String getStringExtra(String k){return (String)extras.get(k);}
 public int getIntExtra(String k,int d){Object v=extras.get(k);return v instanceof Number?((Number)v).intValue():d;}
 public long getLongExtra(String k,long d){Object v=extras.get(k);return v instanceof Number?((Number)v).longValue():d;}
 public Intent setFlags(int v){return this;} public Intent setData(android.net.Uri v){return this;}
}
'@
'android/content/SharedPreferences.java' = @'
package android.content;
import java.util.*;
public class SharedPreferences {
 private final Map<String,Object> data=new HashMap<>();
 public boolean commitAllowed=true;
 public int failedCommits=0;
 public int commitCalls=0,failAtCommit=-1;
 public String failKeyOnce;
 public Map<String,?> getAll(){return new HashMap<>(data);}
 public String getString(String k,String d){return (String)data.getOrDefault(k,d);}
 public boolean getBoolean(String k,boolean d){return (Boolean)data.getOrDefault(k,d);}
 public long getLong(String k,long d){return ((Number)data.getOrDefault(k,d)).longValue();}
 public Editor edit(){return new Editor();}
 public class Editor {
  private final Map<String,Object> pending=new HashMap<>();
  public Editor putString(String k,String v){pending.put(k,v);return this;}
  public Editor putBoolean(String k,boolean v){pending.put(k,v);return this;}
  public Editor putLong(String k,long v){pending.put(k,v);return this;}
  public Editor putInt(String k,int v){pending.put(k,v);return this;}
  public Editor putFloat(String k,float v){pending.put(k,v);return this;}
  public Editor putStringSet(String k,Set<String> v){pending.put(k,v);return this;}
  public Editor remove(String k){pending.put(k,null);return this;}
  // Android publishes the in-memory map before the disk result, including failed commits.
  public boolean commit(){for(String k:pending.keySet()){if(pending.get(k)==null)data.remove(k);else data.put(k,pending.get(k));}commitCalls++;if(failKeyOnce!=null&&pending.containsKey(failKeyOnce)){failKeyOnce=null;return false;}if(commitCalls==failAtCommit)return false;if(failedCommits>0){failedCommits--;return false;}return commitAllowed;}
 }
}
'@
'android/content/Context.java' = @'
package android.content;
import android.app.*;
public class Context {
 public static final int MODE_PRIVATE=0;
 public static final String ALARM_SERVICE="alarm", NOTIFICATION_SERVICE="notification", ACTIVITY_SERVICE="activity";
 public final SharedPreferences prefs;
 public final AlarmManager alarms;
 public final NotificationManager notifications;
 public final ActivityManager activities;
 public Context(){prefs=new SharedPreferences();alarms=new AlarmManager();notifications=new NotificationManager();activities=new ActivityManager();}
 public Context(Context previous){prefs=previous.prefs;alarms=previous.alarms;notifications=previous.notifications;activities=previous.activities;}
 public int notificationPermission=0;
 public SharedPreferences getSharedPreferences(String name,int mode){return prefs;}
 public Object getSystemService(String name){return ALARM_SERVICE.equals(name)?alarms:ACTIVITY_SERVICE.equals(name)?activities:notifications;}
 public int checkSelfPermission(String p){return notificationPermission;}
 /** Mirrors res/values/strings_view.xml (Simplified, the default) for the ids the checks use. */
 public String getString(int id){
  switch(id){
   case com.weekweeks.app.R.string.view_reminder_default_event: return "日程";
   case com.weekweeks.app.R.string.view_reminder_default_course: return "下一节课";
   case com.weekweeks.app.R.string.view_reminder_title_event: return "日程提醒";
   case com.weekweeks.app.R.string.view_reminder_title_course: return "课程提醒";
   case com.weekweeks.app.R.string.view_channel_name: return "提醒通知";
   case com.weekweeks.app.R.string.view_channel_description: return "课程与个人日程的开始提醒";
   default: return "";
  }
 }
}
'@
'android/content/BroadcastReceiver.java' = @'
package android.content;
public abstract class BroadcastReceiver { public abstract void onReceive(Context c,Intent i); }
'@
'android/app/PendingIntent.java' = @'
package android.app;
import android.content.*; import java.util.*;
public class PendingIntent {
 public static final int FLAG_NO_CREATE=1, FLAG_IMMUTABLE=2, FLAG_UPDATE_CURRENT=4;
 private static final Map<AlarmManager,Map<Integer,PendingIntent>> all=new IdentityHashMap<>();
 public final Context context; public final int code; public Intent intent;
 private PendingIntent(Context c,int code,Intent i){context=c;this.code=code;intent=i;}
 public static PendingIntent getBroadcast(Context c,int code,Intent i,int flags){
  Map<Integer,PendingIntent> map=all.computeIfAbsent(c.alarms,k->new HashMap<>());
  if((flags&FLAG_NO_CREATE)!=0)return map.get(code);
  PendingIntent p=map.computeIfAbsent(code,k->new PendingIntent(c,code,i));p.intent=i;return p;
 }
 public static PendingIntent getActivity(Context c,int code,Intent i,int flags){return new PendingIntent(c,code,i);}
 public void cancel(){all.get(context.alarms).remove(code);}
 public static void simulateForceStop(Context c){all.remove(c.alarms);c.alarms.simulateSystemCancellation();}
}
'@
'android/app/ApplicationExitInfo.java' = @'
package android.app;
public final class ApplicationExitInfo {
 public static final int REASON_USER_REQUESTED=10;
 private final int reason;private final long timestamp;
 public ApplicationExitInfo(int reason,long timestamp){this.reason=reason;this.timestamp=timestamp;}
 public int getReason(){return reason;}public long getTimestamp(){return timestamp;}
}
'@
'android/app/ActivityManager.java' = @'
package android.app;
import java.util.*;
public final class ActivityManager {
 public boolean fail=false;
 public final List<ApplicationExitInfo> exits=new ArrayList<>();
 public List<ApplicationExitInfo> getHistoricalProcessExitReasons(String name,int pid,int count){
  if(fail)throw new SecurityException("Exit information unavailable");return exits;
 }
}
'@
'android/app/AlarmManager.java' = @'
package android.app;
import java.util.*;
public class AlarmManager {
 public static final int RTC_WAKEUP=0,ELAPSED_REALTIME_WAKEUP=2;
 public static final String ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED="android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED";
 public boolean allowed=true, fail=false; public int exactCalls=0, fallbackCalls=0;
 public final Map<Integer,Long> times=new HashMap<>();
 public final Map<Integer,Integer> types=new HashMap<>();
 public final Map<Integer,PendingIntent> pending=new HashMap<>();
 public boolean canScheduleExactAlarms(){return allowed;}
 public void setExactAndAllowWhileIdle(int type,long at,PendingIntent p){if(fail)throw new SecurityException();exactCalls++;times.put(p.code,at);types.put(p.code,type);pending.put(p.code,p);}
 public void setAndAllowWhileIdle(int type,long at,PendingIntent p){if(fail)throw new SecurityException();fallbackCalls++;times.put(p.code,at);types.put(p.code,type);pending.put(p.code,p);}
 public void cancel(PendingIntent p){times.remove(p.code);types.remove(p.code);pending.remove(p.code);}
 public void simulateSystemCancellation(){times.clear();types.clear();pending.clear();}
}
'@
'android/app/Notification.java' = @'
package android.app;
import android.content.Context;
public class Notification {
 public static final String CATEGORY_REMINDER="reminder";
 public static final int DEFAULT_SOUND=1,DEFAULT_VIBRATE=2,PRIORITY_HIGH=1,VISIBILITY_PUBLIC=1,VISIBILITY_PRIVATE=0;
 public String title, text; public PendingIntent contentIntent;
 public static class BigTextStyle { public BigTextStyle bigText(String s){return this;} }
 public static class Builder {
  private final Notification n=new Notification();
  public Builder(Context c){} public Builder(Context c,String channel){}
  public Builder setSmallIcon(int v){return this;} public Builder setContentTitle(String s){n.title=s;return this;}
  public Builder setContentText(String s){n.text=s;return this;} public Builder setStyle(BigTextStyle s){return this;}
  public Builder setContentIntent(PendingIntent p){n.contentIntent=p;return this;} public Builder setAutoCancel(boolean v){return this;}
  public Builder setColor(int v){return this;} public Builder setCategory(String s){return this;}
  public Builder setDefaults(int v){return this;} public Builder setPriority(int v){return this;}
  public Builder setVisibility(int v){return this;} public Builder setPublicVersion(Notification p){return this;} public Notification build(){return n;}
 }
}
'@
'android/app/NotificationChannel.java' = @'
package android.app;
public class NotificationChannel {
 public String name, description; public int importance; public boolean vibration;
 public NotificationChannel(String id,String name,int importance){this.name=name;this.importance=importance;}
 public void setName(CharSequence s){name=s.toString();}
 public void setDescription(String s){description=s;} public void enableVibration(boolean b){vibration=b;}
}
'@
'android/app/NotificationManager.java' = @'
package android.app;
public class NotificationManager {
 public static final int IMPORTANCE_HIGH=4;
 public int count=0; public Notification last;
 public NotificationChannel channel;
 public NotificationChannel getNotificationChannel(String id){return channel;}
 public void createNotificationChannel(NotificationChannel c){channel=c;}
 public void notify(int id,Notification n){count++;last=n;}
}
'@
'org/json/JSONObject.java' = @'
package org.json;
import java.util.*;
// Object-graph codec double, NOT a JSON parser. Only scheduling behavior is under test.
public class JSONObject {
 private static final Map<String,Map<String,Object>> saved=new HashMap<>();
 private final Map<String,Object> data;
 public JSONObject(){data=new HashMap<>();}
 public JSONObject(String s){if(!saved.containsKey(s))throw new IllegalArgumentException("bad payload");data=new HashMap<>(saved.get(s));}
 public JSONObject put(String k,Object v){data.put(k,v);return this;}
 public long optLong(String k,long d){Object v=data.get(k);return v instanceof Number?((Number)v).longValue():d;}
 public int optInt(String k,int d){return (int)optLong(k,d);}
 public String optString(String k,String d){return (String)data.getOrDefault(k,d);}
 public JSONObject optJSONObject(String k){return (JSONObject)data.get(k);}
 public JSONArray optJSONArray(String k){return (JSONArray)data.get(k);}
 public String toString(){String key="{"+UUID.randomUUID()+"}";saved.put(key,new HashMap<>(data));return key;}
}
'@
'org/json/JSONArray.java' = @'
package org.json;
import java.util.*;
public class JSONArray {
 private static final Map<String,List<Object>> saved=new HashMap<>();
 private final List<Object> data;
 public JSONArray(){data=new ArrayList<>();}
 public JSONArray(String s){if(!saved.containsKey(s))throw new IllegalArgumentException("bad payload");data=new ArrayList<>(saved.get(s));}
 public JSONArray put(Object v){data.add(v);return this;} public int length(){return data.size();}
 public JSONObject optJSONObject(int i){return data.get(i) instanceof JSONObject?(JSONObject)data.get(i):null;}
 public long optLong(int i,long d){return data.get(i) instanceof Number?((Number)data.get(i)).longValue():d;}
 public String toString(){String key="["+UUID.randomUUID()+"]";saved.put(key,new ArrayList<>(data));return key;}
}
'@
'com/weekweeks/app/SecureStorage.java' = @'
package com.weekweeks.app;
final class SecureStorage { SecureStorage(String alias){} String encrypt(String s){return s;} String decrypt(String s){return s;} }
'@
'com/weekweeks/app/BuildConfig.java' = @'
package com.weekweeks.app;
final class BuildConfig { static boolean ENABLE_TEST_COURSE=true; }
'@
'com/weekweeks/app/MainActivity.java' = @'
package com.weekweeks.app;
import android.content.Context;
class MainActivity {
 static final String EXTRA_SHOW_REMINDER_POPUP="show", EXTRA_REMINDER_COURSE_NAME="name", EXTRA_REMINDER_COURSE_TIME="time", EXTRA_REMINDER_COURSE_ROOM="room", EXTRA_REMINDER_LEAD_MINUTES="lead";
 static int accentColorFor(Context c){return 0;}
}
'@
'com/weekweeks/app/AppLanguage.java' = @'
package com.weekweeks.app;
import android.content.Context;
/** Test double: the real class only rewrites the locale, which these checks do not exercise. */
final class AppLanguage { static Context wrap(Context base){return base;} }
'@
'com/weekweeks/app/ImportPlanner.java' = @'
package com.weekweeks.app;
/** Only the Course model interface; the import pipeline is irrelevant to reminder tests. */
final class ImportPlanner {
 interface Item {
  int importDay();int importStart();int importEnd();String importName();String importWeeks();
  String importRoom();String importTeacher();void applyImportedLocation(String room,String teacher);
 }
}
'@
'com/weekweeks/app/ReminderSourceRebuilder.java' = @'
package com.weekweeks.app;
/** Compilation bridge for legacy boot/update/grant checks; time-zone rebuilding has device coverage. */
final class ReminderSourceRebuilder {
 static void rebuild(android.content.Context context) {}
 static String sourceFingerprint(android.content.Context context){return context.prefs.getString("test_source","source-v1");}
}
'@
'com/weekweeks/app/R.java' = @'
package com.weekweeks.app;
public class R {
 public static class drawable { public static final int ic_launcher_foreground=1; }
 public static class string {
  public static final int view_reminder_default_event=1, view_reminder_default_course=2,
   view_reminder_title_event=3, view_reminder_title_course=4,
   view_channel_name=5, view_channel_description=6;
 }
}
'@
'com/weekweeks/app/ReminderRegressionTest.java' = @'
package com.weekweeks.app;
import android.app.*; import android.content.*; import android.os.Build; import java.util.*;
import org.json.JSONArray; import org.json.JSONObject;
public final class ReminderRegressionTest {
 private static final String PLAN="class_reminder_schedule_encrypted_v1";
 private static int checks;
 private static void check(boolean value,String name){checks++;if(!value)throw new AssertionError(name);}
 private static ReminderScheduler.Entry entry(int code,long... times){return new ReminderScheduler.Entry(code,"Math","08:00","Room",10,times);}
 private static Context scheduled(int code,long... times){Context c=new Context();ReminderScheduler.replaceSchedule(c,List.of(entry(code,times)));return c;}
 private static Intent alarm(Context c,int code){return c.alarms.pending.get(code).intent;}
 private static void off(Context c){c.prefs.edit().putBoolean("notifications_enabled",false).commit();}
 private static void deliver(Context c,Intent i){new ClassReminderReceiver().onReceive(c,i);}
 private static void boot(Context c,String action){new ReminderBootReceiver().onReceive(c,new Intent(action));}
 private static ReminderScheduler.Entry event(int code,String title,long at){return new ReminderScheduler.Entry(code,title,"10:00","Event room",15,new long[]{at},ReminderScheduler.KIND_EVENT);}
 private static void refresh(Context c,List<ReminderScheduler.Entry> entries,boolean courses,boolean events){
  ReminderScheduler.refreshSchedule(c,entries,courses,events);
 }
 private static Course course(long id,String title){Course c=new Course();c.id=id;c.name=title;return c;}
 private static PersonalEvent eventModel(long id,String title,long at){
  Calendar time=Calendar.getInstance();time.setTimeInMillis(at);
  PersonalEvent e=new PersonalEvent();e.id=id;e.title=title;e.year=time.get(Calendar.YEAR);
  e.month=time.get(Calendar.MONTH)+1;e.day=time.get(Calendar.DAY_OF_MONTH);
  e.startMinutes=time.get(Calendar.HOUR_OF_DAY)*60+time.get(Calendar.MINUTE);e.remindMinutes=0;return e;
 }
 private static ReminderPlanBuilder.CourseDetails details(long... times){
  return new ReminderPlanBuilder.CourseDetails(){
   public long[] triggerTimes(Course c,long after){return Arrays.stream(times).filter(t->t>after).toArray();}
   public String timeLabel(Course c){return "08:00";}
   public int leadMinutes(Course c){return 10;}
  };
 }
 private static void edit(Context c,List<Course> courses,List<PersonalEvent> events,long now,
         ReminderPlanBuilder.CourseDetails details,boolean coursesReadable,boolean eventsReadable){
  ReminderScheduler.updateAfterEdit(c,courses,events,now,details,coursesReadable,eventsReadable);
 }
 private static void editChecks(){
  long now=System.currentTimeMillis(), soon=now+600_000L, later=soon+600_000L;
  PersonalEvent held=eventModel(301,"Held one-shot",soon), repeat=eventModel(302,"Held recurring",soon);
  repeat.repeat=EventSeries.DAILY;
  PersonalEvent changed=eventModel(303,"Original event",soon), deleted=eventModel(304,"Deleted event",soon);
  PersonalEvent unrelatedFuture=eventModel(305,"Future untouched event",later);
  long due=held.triggerAtMillis(), editAt=due+1L;
  Course original=course(7,"Original course"), corrected=course(7,"Corrected course");
  Course untouched=course(8,"Other course");
  ReminderPlanBuilder.CourseDetails details=details(due,later);
  Context c=new Context();c.alarms.allowed=false;
  List<PersonalEvent> old=List.of(held,repeat,changed,deleted,unrelatedFuture);
  edit(c,List.of(original,untouched),old,now,details,true,true);
  int heldCode=ReminderPlanBuilder.eventRequestCode(held), repeatCode=ReminderPlanBuilder.eventRequestCode(repeat);
  int changedCode=ReminderPlanBuilder.eventRequestCode(changed), deletedCode=ReminderPlanBuilder.eventRequestCode(deleted);
  int futureCode=ReminderPlanBuilder.eventRequestCode(unrelatedFuture);
  Intent heldIntent=alarm(c,heldCode),repeatIntent=alarm(c,repeatCode),oldEdited=alarm(c,changedCode),oldDeleted=alarm(c,deletedCode);
  Intent oldCourse=alarm(c,7),otherCourse=alarm(c,8),futureIntent=alarm(c,futureCode);
  int before=c.alarms.fallbackCalls;
  PersonalEvent edited=eventModel(changed.id,"Changed event",due+300_000L);
  PersonalEvent alreadyPast=eventModel(306,"New past event",soon-60_000L);
  int pastCode=ReminderPlanBuilder.eventRequestCode(alreadyPast);
  c.prefs.edit().putString("test_source","after-edit").commit();
  List<Course> newCourses=List.of(corrected,untouched);List<PersonalEvent> newEvents=List.of(held,repeat,edited,unrelatedFuture,alreadyPast);
  // The service double leaves due alarms in its queue. Pass an edit cutoff after their fixed time.
  edit(c,newCourses,newEvents,editAt,details,true,true);
  check(alarm(c,heldCode)==heldIntent&&alarm(c,repeatCode)==repeatIntent&&alarm(c,8)==otherCourse,
        "edit preserves due unrelated one-shot, recurring event and course tokens");
  check(alarm(c,futureCode)==futureIntent&&c.alarms.fallbackCalls==before+2,
        "edit submits only the changed future course and event");
  check(!c.alarms.pending.containsKey(deletedCode)&&!c.alarms.pending.containsKey(pastCode),
        "edit cancels deleted reminders and does not backfill new past reminders");
  check(alarm(c,7)!=oldCourse&&c.alarms.times.get(7)==later&&alarm(c,changedCode)!=oldEdited,
        "changed effective rules replace old alarms strictly after the edit");
  Context cold=new Context(c);
  refresh(cold,ReminderPlanBuilder.buildForMatching(newCourses,newEvents,details),true,true);
  check(alarm(c,heldCode)==heldIntent&&alarm(c,repeatCode)==repeatIntent,"saved source receipt survives foreground refresh");
  before=c.alarms.fallbackCalls;
  deliver(cold,oldEdited);deliver(cold,oldDeleted);deliver(cold,oldCourse);
  check(c.notifications.count==0&&c.alarms.fallbackCalls==before,"queued modified/deleted reminders cannot notify or continue");
  deliver(cold,heldIntent);check(c.notifications.count==1&&c.alarms.fallbackCalls==before,"unrelated delayed one-shot delivers once without a chain");
  deliver(new Context(cold),heldIntent);check(c.notifications.count==1,"delayed one-shot replay is rejected after reloading its receipt");
  long next=RepeatAlarm.from(repeat).next(due,0);
  deliver(cold,repeatIntent);Intent nextIntent=alarm(c,repeatCode);
  check(c.notifications.count==2&&c.alarms.times.get(repeatCode)==next,"delayed recurring delivery schedules the following occurrence");
  check(nextIntent.getLongExtra(ReminderScheduler.EXTRA_GENERATION,-1)==repeatIntent.getLongExtra(ReminderScheduler.EXTRA_GENERATION,-2),
        "continuation uses the retained entry's generation, not the newest batch generation");
  deliver(cold,repeatIntent);
  check(c.notifications.count==2&&alarm(c,repeatCode)==nextIntent,"replayed occurrence cannot reset the subsequent chain");
  c.alarms.simulateSystemCancellation();boot(new Context(cold),Intent.ACTION_BOOT_COMPLETED);
  check(!c.alarms.pending.containsKey(heldCode)&&c.alarms.times.get(repeatCode)==next,
        "boot skips consumed one-shots and restores the next recurring occurrence with its own generation");
  deliver(cold,alarm(c,repeatCode));check(c.notifications.count==3,"restored subsequent recurring alarm can deliver");
 }
 // A fixed 08:00 course with a 30-minute lead. The planner emits a separate entry for
 // each moved lesson; the original chain excludes both moved and cancelled dates.
 private static ReminderPlanBuilder.CourseDetails weeklyDetails(int... mondays){
  return new ReminderPlanBuilder.CourseDetails(){
   public boolean activeChange(Course c,LessonSchedule.Change change){return change.target!=0;}
   public long[] triggerTimes(Course c,long after){
    int[] dates=c.actualDate==0?mondays:new int[]{c.actualDate};
    return Arrays.stream(dates).filter(d->!c.changes.containsKey(d))
            .mapToLong(d->ScheduleDay.time(d,450)).filter(t->t>after).toArray();
   }
   public String timeLabel(Course c){return "08:00-08:45";}
   public int leadMinutes(Course c){return 30;}
  };
 }
 private static Course except(Course original,int source,int target){
  Course copy=original.copy();int period=target==0?0:1;
  copy.changes.put(source,new LessonSchedule.Change(source,target,period,period,original.room));
  return copy;
 }
 private static void courseExceptionChecks(){
  // Keep all fixed dates ahead of the real clock. Only advance the edit cutoff;
  // the alarm double holds the original 07:30 broadcast until explicit delivery.
  int today=ScheduleDay.at(System.currentTimeMillis()),first=ScheduleDay.shift(today,14-ScheduleDay.weekday(today));
  int second=ScheduleDay.shift(first,7),third=ScheduleDay.shift(first,14),tuesday=ScheduleDay.shift(second,1);
  long due=ScheduleDay.time(first,450),next=ScheduleDay.time(second,450),last=ScheduleDay.time(third,450);
  Course course=course(71,"Monday");course.period=1;
  int code=ReminderPlanBuilder.courseRequestCode(course);
  ReminderPlanBuilder.CourseDetails term=weeklyDetails(first,second,third);
  for(String mode:List.of("cancel","move","cancel last")){
   boolean move=mode.equals("move"),finalLesson=mode.equals("cancel last");
   ReminderPlanBuilder.CourseDetails dates=finalLesson?weeklyDetails(first,second):term;
   Course changed=except(course,second,move?tuesday:0);
   for(long delta:new long[]{-1L,0L,1L,300_000L}){
    String test=mode+" at 07:30 + "+delta+"ms";
    Context c=new Context();c.alarms.allowed=false;
    if(move)ReminderScheduler.replaceSchedule(c,ReminderPlanBuilder.buildForMatching(List.of(course),List.of(),dates));
    else edit(c,List.of(course),List.of(),due-1,dates,true,true);
    Intent held=alarm(c,code);c.prefs.edit().putString("test_source",test).commit();
    edit(new Context(c),List.of(changed),List.of(),due+delta,dates,true,true);
    check(c.alarms.pending.containsKey(code)&&alarm(c,code)==held&&c.alarms.times.get(code)==due,
          "editing a later lesson retains the actual first token: "+test);
    check(!c.alarms.times.containsValue(next)&&c.alarms.fallbackCalls==(move?2:1)
          &&(!move||c.alarms.times.containsValue(ScheduleDay.time(tuesday,450))),"only a moved lesson gets a separate alarm: "+test);
    Context cold=new Context(c);refresh(cold,ReminderPlanBuilder.buildForMatching(List.of(changed),List.of(),dates),true,true);
    check(alarm(c,code)==held,"foreground reload retains the pending course: "+test);
    int calls=c.alarms.fallbackCalls;
    deliver(cold,held);deliver(new Context(cold),held);
    check(c.notifications.count==1&&"Monday".equals(c.notifications.last.title),"retained course delivers exactly once: "+test);
    check(finalLesson?c.alarms.fallbackCalls==calls:c.alarms.fallbackCalls==calls+1&&c.alarms.times.get(code)==last,
          "continuation uses the new lesson dates: "+test);
   }
  }
  Context c=new Context();edit(c,List.of(course),List.of(),due-1,term,true,true);
  Intent firstAlarm=alarm(c,code);
  Intent wrong=new Intent().putExtra(ReminderScheduler.EXTRA_REQUEST_CODE,code)
          .putExtra(ReminderScheduler.EXTRA_GENERATION,firstAlarm.getLongExtra(ReminderScheduler.EXTRA_GENERATION,-1))
          .putExtra(ReminderScheduler.EXTRA_TRIGGER_AT,next);
  deliver(c,wrong);check(c.notifications.count==0&&alarm(c,code)==firstAlarm,"eligible but unarmed course date cannot notify");
  deliver(c,firstAlarm);Intent held=alarm(c,code);
  edit(new Context(c),List.of(except(course,third,0)),List.of(),next+1,term,true,true);
  check(c.alarms.pending.containsKey(code)&&alarm(c,code)==held,"second lesson retains its own receipt after delivery of the first");
  deliver(c,firstAlarm);deliver(c,held);deliver(c,held);
  check(c.notifications.count==2&&c.alarms.exactCalls==2,"consumed course dates and cancelled successor are never replayed");

  c=new Context();Course skipped=except(course,second,0);
  edit(c,List.of(skipped),List.of(),due+1,term,true,true);Intent later=alarm(c,code);
  edit(c,List.of(course),List.of(),due+2,term,true,true);
  check(alarm(c,code)!=later&&c.alarms.times.get(code)==next,"restoring an earlier future lesson preempts the later token");
  deliver(c,later);check(c.notifications.count==0,"superseded course alarm cannot notify");

  for(String mode:List.of("cancel current","move current","room","lost token","legacy","restored legacy")){
   c=new Context();edit(c,List.of(course),List.of(),due-1,term,true,true);held=alarm(c,code);
   Course changed=skipped.copy();
   if(mode.equals("cancel current"))changed=except(course,first,0);
   if(mode.equals("move current"))changed=except(course,first,ScheduleDay.shift(first,1));
   if(mode.equals("room"))changed.room="Elsewhere";
   if(mode.equals("lost token"))PendingIntent.simulateForceStop(c);
   if(mode.endsWith("legacy")){
    JSONObject plan=new JSONObject(c.prefs.getString(PLAN,null));
    plan.optJSONArray("entries").optJSONObject(0).put("pendingTriggerAt",null);
    c.prefs.edit().putString(PLAN,plan.toString()).commit();
    if(mode.equals("restored legacy")){
     PendingIntent.simulateForceStop(c);boot(c,Intent.ACTION_BOOT_COMPLETED);held=alarm(c,code);
    }
   }
   edit(c,List.of(changed),List.of(),due+300_000L,term,true,true);
   boolean restored=mode.equals("restored legacy");
   check(restored?alarm(c,code)==held:alarm(c,code)!=held&&c.alarms.times.values().stream().allMatch(t->t>due),
         "only verified system submissions survive an edit, without backfill: "+mode);
   deliver(c,held);check(c.notifications.count==(restored?1:0),"course delivery after "+mode);
  }
 }
 private static Context queueSeries(PersonalEvent series,long after){
  Context c=new Context();c.alarms.allowed=false;
  edit(c,List.of(),List.of(series),after,null,true,true);
  c.prefs.edit().putString("test_source","edited-series").commit();
  return c;
 }
 private static void seriesExceptionChecks(){
  int today=ScheduleDay.at(System.currentTimeMillis());
  int mon=ScheduleDay.shift(today,14-ScheduleDay.weekday(today)),tue=ScheduleDay.shift(mon,1),wed=ScheduleDay.shift(mon,2);
  long due=ScheduleDay.time(mon,590),tuesday=ScheduleDay.time(tue,590),wednesday=ScheduleDay.time(wed,590);
  PersonalEvent series=eventModel(42,"Daily",ScheduleDay.time(mon,600));
  series.repeat=EventSeries.DAILY;series.remindMinutes=10;series.until=wed;
  int code=ReminderPlanBuilder.eventRequestCode(series);
  for(String change:List.of("cancel","move","cancel last")){
   PersonalEvent original=series.copy();if(change.equals("cancel last"))original.until=tue;
   Context c=queueSeries(original,due-1);Intent held=alarm(c,code);
   PersonalEvent edited=original.copy(),moved=null;
   if(change.equals("move")){
    moved=EventSeries.occurrence(original,tue);ScheduleDay.set(moved,wed);moved.startMinutes=660;moved.title="Moved";
   }
   edited.changes.put(tue,moved);
   edit(new Context(c),List.of(),List.of(edited),due+1,null,true,true);
   check(c.alarms.pending.containsKey(code)&&alarm(c,code)==held&&c.alarms.times.get(code)==due,
         "future exception keeps Monday's already-due system token: "+change);
   check(c.alarms.fallbackCalls==(moved==null?1:2)&&!c.alarms.times.containsValue(tuesday),
         "only the independent override may be newly submitted: "+change);
   if(moved!=null)check(c.alarms.times.containsValue(moved.triggerAtMillis()),"moved exception has its own trigger");
   Context cold=new Context(c);refresh(cold,ReminderPlanBuilder.buildForMatching(List.of(),List.of(edited),null),true,true);
   check(alarm(c,code)==held,"foreground reload preserves the matching token: "+change);
   int before=c.alarms.fallbackCalls;
   deliver(cold,held);deliver(new Context(cold),held);
   check(c.notifications.count==1&&"Daily".equals(c.notifications.last.title),"retained Monday notifies exactly once: "+change);
   if(original.until==tue)check(c.alarms.fallbackCalls==before,"retained final occurrence does not need a successor");
   else check(c.alarms.fallbackCalls==before+1&&c.alarms.times.get(code)==wednesday,
         "retained delivery continues using the new Tuesday exclusion: "+change);
  }
  // The armed occurrence can be a continuation rather than the series start.
  Context c=queueSeries(series,due-1);Intent monday=alarm(c,code);deliver(c,monday);
  Intent held=alarm(c,code);PersonalEvent edited=series.copy();edited.changes.put(wed,null);
  edit(c,List.of(),List.of(edited),tuesday+1,null,true,true);
  check(c.alarms.pending.containsKey(code)&&alarm(c,code)==held,"continuation retains its own Tuesday trigger");
  deliver(c,monday);check(c.notifications.count==1,"adopting exceptions preserves the consumed-occurrence watermark");
  deliver(c,held);check(c.notifications.count==2&&c.alarms.fallbackCalls==2,"Tuesday remains the last valid occurrence");

  // Restoring an earlier future occurrence must not leave Wednesday ahead of Tuesday in the queue.
  PersonalEvent skipped=series.copy();skipped.changes.put(tue,null);
  c=queueSeries(skipped,due+1);Intent later=alarm(c,code);
  edit(c,List.of(),List.of(series),due+2,null,true,true);
  check(c.alarms.times.get(code)==tuesday&&alarm(c,code)!=later,"an earlier reinstated future trigger preempts the old one");
  deliver(c,later);check(c.notifications.count==0,"superseded Wednesday generation is rejected");

  // A lead can fall on the preceding local day. A different, still-valid trigger from the
  // same rule is not the one the system submitted and must not advance the chain.
  PersonalEvent midnight=series.copy();midnight.startMinutes=5;long early=midnight.triggerAtMillis();
  c=queueSeries(midnight,early-1);held=alarm(c,code);edited=midnight.copy();edited.changes.put(tue,null);
  edit(c,List.of(),List.of(edited),early,null,true,true);
  check(alarm(c,code)==held,"match a cross-midnight trigger at the exact edit cutoff");
  Intent wrong=new Intent().putExtra(ReminderScheduler.EXTRA_REQUEST_CODE,code)
          .putExtra(ReminderScheduler.EXTRA_GENERATION,held.getLongExtra(ReminderScheduler.EXTRA_GENERATION,-1))
          .putExtra(ReminderScheduler.EXTRA_TRIGGER_AT,ScheduleDay.time(wed,5)-600_000L);
  deliver(c,wrong);check(c.notifications.count==0&&alarm(c,code)==held,"another eligible date cannot impersonate the queued trigger");
  deliver(c,held);check(c.notifications.count==1&&c.alarms.times.get(code)==ScheduleDay.time(wed,5)-600_000L,
        "cross-midnight continuation applies exclusions to occurrence dates");

  // Removing the optional receipt field simulates a pre-upgrade encrypted snapshot.
  for(String mode:List.of("unchanged","changed","restored")){
   c=queueSeries(series,due-1);held=alarm(c,code);
   JSONObject plan=new JSONObject(c.prefs.getString(PLAN,null));
   plan.optJSONArray("entries").optJSONObject(0).put("pendingTriggerAt",null);
   c.prefs.edit().putString(PLAN,plan.toString()).commit();
   if(mode.equals("restored")){
    PendingIntent.simulateForceStop(c);boot(c,Intent.ACTION_BOOT_COMPLETED);held=alarm(c,code);
   }
   edited=series.copy();if(!mode.equals("unchanged"))edited.changes.put(tue,null);
   edit(c,List.of(),List.of(edited),due+1,null,true,true);
   deliver(c,held);
   if(mode.equals("changed"))check(c.notifications.count==0&&c.alarms.times.get(code)==wednesday,
          "unknown pre-upgrade trigger is not guessed across changed exceptions");
   else check(c.notifications.count==1&&c.alarms.times.get(code)==(mode.equals("restored")?wednesday:tuesday),
          "legacy rules remain usable and boot captures a fresh trigger: "+mode);
  }

  c=queueSeries(series,due-1);held=alarm(c,code);String before=c.prefs.getString(PLAN,null);
  c.prefs.failedCommits=1;edited=series.copy();edited.changes.put(tue,null);
  edit(c,List.of(),List.of(edited),due+1,null,true,true);
  check(before.equals(c.prefs.getString(PLAN,null))&&alarm(c,code)==held,"failed exception edit keeps old snapshot and token");
  deliver(c,held);check(c.notifications.count==1&&c.alarms.times.get(code)==tuesday,"rolled-back edit keeps the old continuation");

  c=queueSeries(series,due-1);PendingIntent.simulateForceStop(c);
  edit(c,List.of(),List.of(series),due+1,null,true,true);held=alarm(c,code);
  check(c.alarms.times.get(code)==tuesday,"a missing system token is rearmed only in the future");
  edited=series.copy();edited.changes.put(wed,null);
  edit(c,List.of(),List.of(edited),tuesday+1,null,true,true);
  check(c.alarms.pending.containsKey(code)&&alarm(c,code)==held,"recovery records the actual rearmed trigger for the next edit");
  deliver(c,held);check(c.notifications.count==1,"a recovered and subsequently retained occurrence remains valid");

  for(String change:List.of("cancel current","move current","payload","lost token","ambiguous source","base rule")){
   c=queueSeries(series,due-1);held=alarm(c,code);edited=series.copy();
   if(change.equals("cancel current"))edited.changes.put(mon,null);
   else if(change.equals("move current")){
    PersonalEvent moved=EventSeries.occurrence(series,mon);moved.startMinutes=720;edited.changes.put(mon,moved);
   }else edited.changes.put(tue,null);
   if(change.equals("payload"))edited.location="New room";
   if(change.equals("base rule"))edited.repeat=EventSeries.WORKDAYS;
   if(change.equals("lost token"))PendingIntent.simulateForceStop(c);
   List<PersonalEvent> events=change.equals("ambiguous source")?List.of(edited,edited.copy()):List.of(edited);
   edit(c,List.of(),events,due+1,null,true,true);
   check(alarm(c,code)!=held&&c.alarms.times.values().stream().allMatch(t->t>due),"no obsolete token or backfill: "+change);
   deliver(c,held);check(c.notifications.count==0,"invalidated queued occurrence cannot notify: "+change);
  }
 }
 private static void collisionAndLockEditChecks(){
  long now=System.currentTimeMillis(), future=now+600_000L;
  Course first=course(17L,"Same payload"), collision=course(0x100000010L,"Same payload");
  ReminderPlanBuilder.CourseDetails details=details(future);
  check(ReminderPlanBuilder.courseRequestCode(first)==ReminderPlanBuilder.courseRequestCode(collision),"fixture has same 31-bit code for distinct full IDs");
  Context c=new Context();
  edit(c,List.of(first,collision),List.of(),now,details,true,true);
  int base=ReminderPlanBuilder.courseRequestCode(first);
  Intent removed=alarm(c,base), kept=alarm(c,base+1);
  // Delete the first colliding source and add a new source with identical reminder contents.
  Course newcomer=course(0x200000013L,"Same payload");
  check(ReminderPlanBuilder.courseRequestCode(newcomer)==base,"third source also collides");
  edit(c,List.of(collision,newcomer),List.of(),now,details,true,true);
  check(alarm(c,base+1)==kept&&alarm(c,base)!=removed,"stable identity survives request-code reassignment and reserves original token before allocating new one");
  deliver(c,removed);check(c.notifications.count==0,"deleted colliding source cannot be mistaken for an identical new source");
  deliver(c,kept);check(c.notifications.count==1,"surviving colliding source keeps its valid old generation");

  c=new Context();PersonalEvent event=eventModel(411,"Locked event",future);
  long after=event.triggerAtMillis()+1L;
  details=details(future+600_000L);
  edit(c,List.of(first),List.of(event),now,details,true,true);
  int code=ReminderPlanBuilder.eventRequestCode(event);kept=alarm(c,code);removed=alarm(c,base);
  PersonalEvent untrusted=eventModel(412,"Unreadable partition must be ignored",future+600_000L);
  Course renamed=course(17,"New accessible course");
  c.prefs.edit().putString("test_source","locked-edit").commit();
  edit(c,List.of(renamed),List.of(untrusted),after,details,true,false);
  check(alarm(c,code)==kept&&alarm(c,base)!=removed&&!c.alarms.pending.containsKey(ReminderPlanBuilder.eventRequestCode(untrusted)),
        "editing the readable course partition neither replaces nor accepts inputs for locked event data");
  refresh(new Context(c),ReminderPlanBuilder.buildForMatching(List.of(renamed),List.of(),details),true,false);
  check(alarm(c,code)==kept,"matching partial foreground refresh preserves the locked event alarm awaiting delivery");
  deliver(new Context(c),kept);check(c.notifications.count==1,"saved locked event still delivers independently of the source store");
  String plan=c.prefs.getString(PLAN,null);int calls=c.alarms.exactCalls;
  c.prefs.failedCommits=1;Intent beforeFailed=alarm(c,base);
  edit(c,List.of(first),List.of(),after,details,true,false);
  check(plan.equals(c.prefs.getString(PLAN,null))&&alarm(c,base)==beforeFailed&&c.alarms.exactCalls==calls,
        "failed differential persistence restores original plan, token and generation");
  off(c);edit(c,List.of(),List.of(),after,details,true,true);
  check(plan.equals(c.prefs.getString(PLAN,null))&&c.alarms.exactCalls==calls,"disabled reminders ignore normal plan edits");
  deliver(c,beforeFailed);check(c.notifications.count==1,"disabled reminders cannot deliver retained entries");
 }
 private static JSONObject legacyEntry(int code,String name,long trigger){
  return new JSONObject().put("requestCode",code).put("name",name).put("time","08:00")
        .put("leadMinutes",10).put("triggerTimes",new JSONArray().put(trigger));
 }
 private static void legacyPlanChecks(){
  long now=System.currentTimeMillis(), trigger=now+600_000L;
  Course old=course(21,"Legacy course"), another=course(22,"Unrelated course");
  ReminderPlanBuilder.CourseDetails details=details(trigger-1_200_000L,trigger);
  for(boolean array:new boolean[]{true,false}){
   Context c=new Context();long generation=array?0L:12345L;
   // The object-graph SecureStorage double is a passthrough; Android's AES/GCM isn't mocked as real crypto.
   JSONArray rows=new JSONArray().put(legacyEntry(21,old.name,trigger));
   String plan=array?rows.toString():new JSONObject().put("generation",generation)
        .put("sourceFingerprint","source-v1").put("entries",rows).toString();
   c.prefs.edit().putString(PLAN,plan).commit();
   boot(c,Intent.ACTION_BOOT_COMPLETED);Intent pending=alarm(c,21);
   check(pending.getLongExtra(ReminderScheduler.EXTRA_GENERATION,-1)==generation,"legacy entry inherits its old plan generation");
   if(!array){
    refresh(new Context(c),ReminderPlanBuilder.buildForMatching(List.of(old),List.of(),details),true,true);
    check(alarm(c,21)==pending,"safe legacy source annotation does not cancel or resubmit the alarm");
    c.prefs.edit().putString("test_source","legacy-with-unrelated-edit").commit();
    edit(c,List.of(old,another),List.of(),trigger+1L,details,true,true);
    check(alarm(c,21)==pending&&!c.alarms.pending.containsKey(22),"annotated legacy alarm survives later edits without backfilling a new past course");
   }
   deliver(new Context(c),pending);check(c.notifications.count==1,"legacy plan alarm is accepted after boot and storage reload");
  }
 }
 private static void foregroundRefreshChecks(){
  long due=System.currentTimeMillis()+10_000L;
  Context c=new Context();c.alarms.allowed=false;
  ReminderScheduler.replaceSchedule(c,List.of(event(31,"Held event",due)));
  Intent pending=alarm(c,31);String schedule=c.prefs.getString("class_reminder_schedule_encrypted_v1",null);
  while(System.currentTimeMillis()<=due){try{Thread.sleep(5L);}catch(InterruptedException e){throw new AssertionError(e);}}
  Context cold=new Context(c); // new wrapper, same persisted store and system alarm service
  refresh(cold,List.of(),true,true);
  check(c.alarms.pending.containsKey(31)&&alarm(c,31)==pending,"unchanged cold-start refresh preserves an already-due pending delivery");
  check(schedule.equals(c.prefs.getString("class_reminder_schedule_encrypted_v1",null)),"unchanged refresh preserves the persisted schedule and generation");
  deliver(cold,pending);check(c.notifications.count==1,"held due reminder remains accepted after foreground refresh");
  c.alarms.simulateSystemCancellation();int calls=c.alarms.fallbackCalls;
  refresh(new Context(cold),List.of(),true,true);
  check(c.alarms.pending.isEmpty()&&c.alarms.fallbackCalls==calls&&c.notifications.count==1,"already-delivered expired reminder is never replayed by refresh");

  long future=System.currentTimeMillis()+600_000L;
  c=scheduled(32,future);pending=alarm(c,32);
  c.prefs.edit().putString("test_source","edited-source").commit();
  refresh(c,List.of(),true,true);
  check(c.alarms.pending.isEmpty(),"source deletion still cancels the previous pending alarm");
  deliver(c,pending);check(c.notifications.count==0,"source edit invalidates the old queued generation");
  c=scheduled(32,future);pending=alarm(c,32);
  ReminderScheduler.replaceSchedule(c,List.of(entry(32,future)));
  deliver(c,pending);check(c.notifications.count==0,"explicit force rebuild still invalidates unchanged-source deliveries");

  c=scheduled(33,future);pending=alarm(c,33);c.alarms.allowed=false;
  refresh(c,List.of(entry(33,future)),true,true);
  check(c.alarms.fallbackCalls==1&&alarm(c,33)!=pending,"capability change refreshes the full schedule using inexact fallback");
  c.alarms.allowed=true;calls=c.alarms.exactCalls;
  refresh(c,List.of(entry(33,future)),true,true);
  check(c.alarms.exactCalls==calls+1,"capability restoration retries exact scheduling");

  c=new Context();c.alarms.fail=true;
  refresh(c,List.of(entry(34,future)),true,true);
  check(!c.prefs.getBoolean("class_reminder_last_submission_ok",true),"failed foreground submission stays observable");
  c.alarms.fail=false;refresh(c,List.of(entry(34,future)),true,true);
  check(c.alarms.pending.containsKey(34),"same-source foreground refresh retries a failed submission");
  c=new Context();c.prefs.failKeyOnce="class_reminder_submitted_generation";
  refresh(c,List.of(entry(35,future)),true,true);calls=c.alarms.exactCalls;
  refresh(new Context(c),List.of(entry(35,future)),true,true);
  check(c.alarms.exactCalls==calls+1,"failed full-submission receipt cannot mark the new schedule fresh");

  c=scheduled(36,future);pending=alarm(c,36);c.prefs.failedCommits=1;
  c.prefs.edit().putString("test_source","replacement-source").commit();
  c.prefs.failedCommits=1;
  refresh(c,List.of(entry(37,future)),true,true);
  check(c.alarms.pending.containsKey(36)&&alarm(c,36)==pending&&!c.alarms.pending.containsKey(37),"failed replacement persistence keeps the old pending alarm");
  refresh(c,List.of(entry(37,future)),true,true);
  check(!c.alarms.pending.containsKey(36)&&c.alarms.pending.containsKey(37),"later foreground refresh retries the uncommitted source change");
  c=scheduled(38,future);pending=alarm(c,38);
  refresh(c,List.of(),false,true);
  check(c.alarms.pending.containsKey(38)&&alarm(c,38)!=pending,"unreadable source cannot take the same-source shortcut");

  c=scheduled(39,future,future+600_000L);
  c.alarms.fail=true;deliver(c,alarm(c,39));c.alarms.fail=false;
  check(!c.prefs.getBoolean("class_reminder_last_submission_ok",true),"continuation failure requires a complete recovery");
  calls=c.alarms.exactCalls;refresh(c,List.of(entry(39,future+600_000L)),true,true);
  check(c.alarms.exactCalls==calls+1,"foreground refresh repairs a failed continuation");
 }
 private static void forceStopRefreshChecks(){
  long future=System.currentTimeMillis()+600_000L;
  Context c=scheduled(61,future);Intent obsolete=alarm(c,61);
  c.alarms.simulateSystemCancellation(); // API30+ can retain PendingIntent records after force-stop.
  c.activities.exits.add(new ApplicationExitInfo(ApplicationExitInfo.REASON_USER_REQUESTED,System.currentTimeMillis()));
  refresh(new Context(c),List.of(entry(61,future)),true,true);
  check(c.alarms.pending.containsKey(61),"force-stop with retained PendingIntent must restore the future alarm");
  deliver(c,obsolete);check(c.notifications.count==0,"force-stop recovery rejects the old queued generation");
  int calls=c.alarms.exactCalls;
  c.activities.exits.clear();
  c.activities.exits.add(new ApplicationExitInfo(ApplicationExitInfo.REASON_USER_REQUESTED,1L));
  refresh(new Context(c),List.of(entry(61,future)),true,true);
  check(c.alarms.exactCalls==calls,"old force-stop history cannot cause repeated foreground resubmissions");
  c.activities.fail=true;
  refresh(new Context(c),List.of(entry(61,future)),true,true);
  check(c.alarms.exactCalls==calls+1,"unavailable exit history conservatively rebuilds without crashing");
  c.activities.fail=false;
  c.activities.exits.add(new ApplicationExitInfo(4,System.currentTimeMillis()));
  calls=c.alarms.exactCalls;
  refresh(new Context(c),List.of(entry(61,future)),true,true);
  check(c.alarms.exactCalls==calls,"ordinary process exit retains live system alarms");
  c=scheduled(62,future);c.prefs.edit().remove("class_reminder_submitted_at").commit();calls=c.alarms.exactCalls;
  refresh(c,List.of(entry(62,future)),true,true);
  check(c.alarms.exactCalls==calls+1,"old receipts without a force-stop baseline rebuild once");
  Build.VERSION.SDK_INT=29;
  c=scheduled(63,future);PendingIntent.simulateForceStop(c);
  refresh(new Context(c),List.of(entry(63,future)),true,true);
  check(c.alarms.pending.containsKey(63),"pre30 force-stop clears PendingIntents and future alarms must be restored");
  calls=c.alarms.exactCalls;refresh(new Context(c),List.of(entry(63,future)),true,true);
  check(c.alarms.exactCalls==calls,"pre30 unchanged cold-start preserves an existing future PendingIntent");
  Build.VERSION.SDK_INT=33;
 }
 private static void partialRebuildChecks(){
  long first=System.currentTimeMillis()+600_000L,second=first+600_000L;
  Context c=new Context();ReminderScheduler.replaceSchedule(c,List.of(entry(7,first,second),event(8,"Original event",first)));
  Intent oldCourse=alarm(c,7);
  ReminderScheduler.replaceSchedule(c,List.of(event(7,"New event",second)),false,true);
  check(c.alarms.times.size()==2&&c.alarms.times.get(7)==first&&c.alarms.times.get(8)==second,"locked course plan survives healthy event replacement and code collision");
  check("Math".equals(alarm(c,7).getStringExtra(ClassReminderReceiver.EXTRA_COURSE_NAME))&&"New event".equals(alarm(c,8).getStringExtra(ClassReminderReceiver.EXTRA_COURSE_NAME)),"partial replacement retains course and publishes new event payload");
  deliver(c,oldCourse);check(c.notifications.count==0,"partial rebuild invalidates queued old generation");
  deliver(c,alarm(c,7));check(c.notifications.count==1&&c.alarms.times.get(7)==second,"preserved course chain still delivers and continues");
  deliver(c,alarm(c,8));check(c.notifications.count==2&&"New event".equals(c.notifications.last.title),"renumbered healthy event delivers");
  ReminderScheduler.replaceSchedule(c,List.of(),false,true);
  check(c.alarms.times.size()==1&&c.alarms.pending.containsKey(7),"deleting all healthy events leaves locked course plan");
  c=new Context();ReminderScheduler.replaceSchedule(c,List.of(entry(7,first),event(8,"Locked event",second)));
  ReminderScheduler.replaceSchedule(c,List.of(entry(8,first)),true,false);
  check(c.alarms.times.size()==2&&c.alarms.times.get(8)==second&&c.alarms.times.get(9)==first,"locked event plan survives healthy course replacement and code collision");
  check(ReminderScheduler.KIND_EVENT.equals(alarm(c,8).getStringExtra(ClassReminderReceiver.EXTRA_KIND))&&ReminderScheduler.KIND_COURSE.equals(alarm(c,9).getStringExtra(ClassReminderReceiver.EXTRA_KIND)),"preserved and renumbered kinds stay intact");
  deliver(c,alarm(c,8));check(c.notifications.count==1&&"Locked event".equals(c.notifications.last.title),"preserved event still delivers");
  ReminderScheduler.replaceSchedule(c,List.of(),true,false);check(c.alarms.times.size()==1&&c.alarms.pending.containsKey(8),"deleting healthy courses keeps locked event");
  String stored=c.prefs.getString("class_reminder_schedule_encrypted_v1","");int calls=c.alarms.exactCalls;
  ReminderScheduler.replaceSchedule(c,List.of(entry(1,first),event(2,"Must ignore",first)),false,false);
  check(stored.equals(c.prefs.getString("class_reminder_schedule_encrypted_v1",""))&&calls==c.alarms.exactCalls,"both locked stores leave schedule untouched");
  c.prefs.edit().putString("class_reminder_schedule_encrypted_v1","corrupt").commit();
  ReminderScheduler.replaceSchedule(c,List.of(entry(1,first)),true,false);
  check("corrupt".equals(c.prefs.getString("class_reminder_schedule_encrypted_v1",""))&&calls==c.alarms.exactCalls,"partial rebuild cannot overwrite unreadable mixed schedule");
  check(!c.prefs.getBoolean("class_reminder_last_submission_ok",true),"unreadable partial schedule reports persistence failure");
  ReminderScheduler.replaceSchedule(c,List.of(entry(1,first)),true,true);
  check(!"corrupt".equals(c.prefs.getString("class_reminder_schedule_encrypted_v1",""))&&c.alarms.pending.containsKey(1),"fully readable stores can recover corrupt reminder schedule");
  c=new Context();ReminderScheduler.replaceSchedule(c,List.of(event(Integer.MAX_VALUE,"Locked max",first)));
  ReminderScheduler.replaceSchedule(c,List.of(entry(Integer.MAX_VALUE,second),entry(1,second),event(99,"Ignored locked input",first)),true,false);
  check(c.alarms.times.size()==3&&c.alarms.pending.containsKey(Integer.MAX_VALUE)&&c.alarms.pending.containsKey(1)&&c.alarms.pending.containsKey(2),"partial collision wraps without losing other replacements or accepting locked input");
 }
 private static void failedReplacementChecks(){
  long first=System.currentTimeMillis()+600_000L,second=first+600_000L;
  for(int failures:new int[]{1,2})for(boolean full:new boolean[]{false,true}){
   Context c=new Context();ReminderScheduler.replaceSchedule(c,List.of(entry(7,first,second),event(8,"Retained event",first)));
   String before=c.prefs.getString("class_reminder_schedule_encrypted_v1",null);
   Intent oldCourse=alarm(c,7),oldEvent=alarm(c,8);int calls=c.alarms.exactCalls;
   c.prefs.failedCommits=failures;
   ReminderScheduler.replaceSchedule(c,List.of(event(7,"Uncommitted replacement",second)),full,true);
   check(before.equals(c.prefs.getString("class_reminder_schedule_encrypted_v1",null)),"failed replacement restores cached payload and generation, failures="+failures+", full="+full);
   check(c.alarms.exactCalls==calls&&c.alarms.pending.size()==2&&alarm(c,7)==oldCourse&&alarm(c,8)==oldEvent,"failed persistence leaves existing alarms untouched");
   check(!c.prefs.getBoolean("class_reminder_last_submission_ok",true),"failed replacement remains observable");
   deliver(c,oldCourse);check(c.notifications.count==1&&c.alarms.times.get(7)==second,"old course still delivers and continues after commit rollback");
   deliver(c,oldEvent);check(c.notifications.count==2&&"Retained event".equals(c.notifications.last.title),"old event still delivers after commit rollback");
  }
  Context empty=new Context();empty.prefs.failedCommits=1;
  ReminderScheduler.replaceSchedule(empty,List.of(entry(7,first)));
  check(empty.prefs.getString("class_reminder_schedule_encrypted_v1",null)==null&&empty.alarms.pending.isEmpty(),"failed initial save does not leave a phantom cached schedule");
 }
 private static void timingChecks(){
   long now=System.currentTimeMillis(), start=now+300_000L;
   check(ReminderTiming.startAt(now-1_200_000L,25)==start,"start comes from trigger plus lead, not delivery");
   check(ReminderTiming.startAt(-1L,25)==-1L&&ReminderTiming.startAt(now,-1)==-1L,"unknown and disabled timing rejected");
   check(ReminderTiming.startAt(Long.MAX_VALUE,1)==-1L,"start overflow rejected");
   check("5 分钟后开始".equals(ReminderTiming.statusText(true,start,-1L,now)),"late popup recalculates event lead");
   check("距离上课还有 5 分钟".equals(ReminderTiming.statusText(false,start,-1L,now)),"late course popup recalculates lead");
   check("1 分钟后开始".equals(ReminderTiming.statusText(true,now+1,-1L,now)),"positive sub-minute lead rounds up");
   check("现在开始".equals(ReminderTiming.statusText(true,now,-1L,now)),"exact start event wording");
   check("现在上课".equals(ReminderTiming.statusText(false,now,-1L,now)),"exact start course wording");
   check("已开始".equals(ReminderTiming.statusText(true,now-1,-1L,now)),"event without end is started not finished");
   check("已结束".equals(ReminderTiming.statusText(true,now-600_000,now,now)),"event end boundary");
   check("已下课".equals(ReminderTiming.statusText(false,now-600_000,now,now)),"course end boundary");
   check("日程提醒".equals(ReminderTiming.statusText(true,-1,-1,now))&&"课程提醒".equals(ReminderTiming.statusText(false,-1,-1,now)),"legacy popup neutral wording");
   Calendar clock=Calendar.getInstance();clock.set(2026,8,24,10,0,0);clock.set(Calendar.MILLISECOND,0);long ten=clock.getTimeInMillis();
   check(ReminderTiming.endAt(ten,"10:00–11:30")==ten+5_400_000L,"event range end recovered");
   check(ReminderTiming.endAt(ten,"10:00-11:30")==ten+5_400_000L,"course range end recovered");
   check(ReminderTiming.endAt(ten,"10:00")==-1&&ReminderTiming.endAt(ten,"09:00-11:00")==-1&&ReminderTiming.endAt(ten,"10:00-09:00")==-1,"unknown inconsistent or reversed end never invented");
   long first=now+600_000L;
   Context c=scheduled(7,first,first+600_000L);Intent timed=alarm(c,7);
   check(timed.getLongExtra(ClassReminderReceiver.EXTRA_START_AT,-1)==first+600_000L,"scheduled course carries occurrence start");
   deliver(c,timed);
   check(c.notifications.last.contentIntent.intent.getLongExtra(ClassReminderReceiver.EXTRA_START_AT,-1)==first+600_000L,"notification open carries original occurrence not next occurrence");
   Intent late=new Intent().putExtra(ClassReminderReceiver.EXTRA_KIND,ReminderScheduler.KIND_EVENT)
       .putExtra(ClassReminderReceiver.EXTRA_REMINDER_MINUTES,25).putExtra(ReminderScheduler.EXTRA_TRIGGER_AT,now-1_200_000L);
   c=new Context();ClassReminderReceiver.sendDebugNotification(c,late);
   check(c.notifications.last.text.startsWith("5 分钟后开始"),"legacy pending alarm recalculates delayed delivery using original trigger");
   check(c.notifications.last.contentIntent.intent.getLongExtra(ClassReminderReceiver.EXTRA_START_AT,-1)==start,"legacy pending alarm forwards recovered start");
   Intent ended=new Intent().putExtra(ClassReminderReceiver.EXTRA_START_AT,now-600_000L).putExtra(ClassReminderReceiver.EXTRA_END_AT,now-1L);
   c=new Context();ClassReminderReceiver.sendDebugNotification(c,ended);
   check("已下课".equals(c.notifications.last.text),"delayed delivery after end does not claim future start");
   check(c.notifications.last.contentIntent.intent.getLongExtra(ClassReminderReceiver.EXTRA_END_AT,-1)==now-1L,"open intent preserves known end");
   c=new Context();ClassReminderReceiver.sendDebugNotification(c,new Intent());
   check("课程提醒".equals(c.notifications.last.text),"missing timing falls back to neutral notification");
   check("提醒通知".equals(c.notifications.channel.name)&&c.notifications.channel.description.contains("日程"),"new channel covers courses and events");
   c.notifications.channel.name="课程提醒";c.notifications.channel.importance=1;c.notifications.channel.vibration=false;
   ClassReminderReceiver.ensureChannel(c, c.notifications);
   check("提醒通知".equals(c.notifications.channel.name)&&c.notifications.channel.importance==1&&!c.notifications.channel.vibration,"existing channel renamed without resetting preferences");
  }
  public static void main(String[] args){
  foregroundRefreshChecks();
  long first=System.currentTimeMillis()+600_000L, second=first+600_000L;
  Context c=scheduled(7,first,second); Intent old=alarm(c,7);
  ReminderScheduler.replaceSchedule(c,List.of(entry(7,first,second)));
  int calls=c.alarms.exactCalls; deliver(c,old);
  check(c.notifications.count==0,"old generation must not notify");check(c.alarms.exactCalls==calls,"old generation must not continue chain");
  c=scheduled(7,first);Intent missing=alarm(c,7);missing.putExtra(ReminderScheduler.EXTRA_REQUEST_CODE,999);deliver(c,missing);
  check(c.notifications.count==0,"unknown requestCode must not notify");
  c=scheduled(7,first);Intent noGeneration=alarm(c,7);noGeneration.removeExtra(ReminderScheduler.EXTRA_GENERATION);deliver(c,noGeneration);
  check(c.notifications.count==0,"missing generation is not a debug bypass");
  c=scheduled(0,first);Intent noCode=alarm(c,0);noCode.removeExtra(ReminderScheduler.EXTRA_REQUEST_CODE);deliver(c,noCode);
  check(c.notifications.count==0,"missing requestCode must not default to valid zero");
  c=scheduled(0,first);deliver(c,alarm(c,0));check(c.notifications.count==1,"explicit requestCode zero remains valid");
  c=scheduled(7,first,second);Intent disabled=alarm(c,7);off(c);calls=c.alarms.exactCalls;deliver(c,disabled);
  check(c.notifications.count==0&&c.alarms.exactCalls==calls,"disabled application blocks notification and continuation");
  c=scheduled(7,first);Intent cleared=alarm(c,7);ReminderScheduler.clear(c);deliver(c,cleared);
  check(c.notifications.count==0,"cleared schedule invalidates queued delivery");
  c=scheduled(7,first,second);Intent valid=alarm(c,7);deliver(c,valid);
  check(c.notifications.count==1,"current delivery notifies");check(c.alarms.times.get(7)==second,"current delivery schedules next trigger");
  c=scheduled(7,first);Intent last=alarm(c,7);calls=c.alarms.exactCalls;deliver(c,last);
  check(c.notifications.count==1,"last occurrence still notifies");check(c.alarms.exactCalls==calls,"last occurrence needs no later alarm");
  c=scheduled(7,first,second);c.notificationPermission=-1;deliver(c,alarm(c,7));
  check(c.notifications.count==0,"denied POST_NOTIFICATIONS blocks notification");check(c.alarms.times.get(7)==second,"permission denial cannot break continuation");
  c=scheduled(7,first,second);c.alarms.fail=true;deliver(c,alarm(c,7));
  check(c.notifications.count==1,"continuation failure must not suppress valid current notification");
  check(!c.prefs.getBoolean("class_reminder_last_submission_ok",true),"continuation failure remains observable");
  c=new Context();deliver(c,null);deliver(c,new Intent());check(c.notifications.count==0,"null and unversioned intents fail closed");
  c=scheduled(7,first);Intent corrupt=alarm(c,7);c.prefs.edit().putString("class_reminder_schedule_encrypted_v1","corrupt").commit();deliver(c,corrupt);
  check(c.notifications.count==0,"corrupt schedule rejects delivery");
  c=new Context();Intent debug=new Intent().putExtra(ClassReminderReceiver.EXTRA_COURSE_NAME,"Debug");
  check(ClassReminderReceiver.sendDebugNotification(c,debug)&&c.notifications.count==1,"explicit debug entry works without generation");
  check(c.alarms.exactCalls==0,"debug notification must not change production schedule");
  BuildConfig.ENABLE_TEST_COURSE=false;
  check(!ClassReminderReceiver.sendDebugNotification(c,debug)&&c.notifications.count==1,"release cannot use debug bypass");BuildConfig.ENABLE_TEST_COURSE=true;
  off(c);check(!ClassReminderReceiver.sendDebugNotification(c,debug),"debug respects application switch");
  c=new Context();c.notificationPermission=-1;check(!ClassReminderReceiver.sendDebugNotification(c,debug),"debug reports permission denial");
  c=new Context();String token=ClassReminderReceiver.popupToken(c);
  check(token.length()>=32&&token.equals(ClassReminderReceiver.popupToken(c)),"popup token is stable per install");
  check(!token.equals(ClassReminderReceiver.popupToken(new Context())),"popup token differs between installs");
  check(ClassReminderReceiver.isTrustedPopup(c,new Intent().putExtra(ClassReminderReceiver.EXTRA_POPUP_TOKEN,token)),"own notification popup is trusted");
  check(!ClassReminderReceiver.isTrustedPopup(c,new Intent()),"popup without token is rejected");
  check(!ClassReminderReceiver.isTrustedPopup(c,new Intent().putExtra(ClassReminderReceiver.EXTRA_POPUP_TOKEN,"forged")),"forged popup token is rejected");
  check(!ClassReminderReceiver.isTrustedPopup(c,null),"null popup intent is rejected");
  c=scheduled(7,first);c.alarms.simulateSystemCancellation();calls=c.alarms.exactCalls;
  boot(c,AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED);
  check(c.alarms.exactCalls==calls+1&&c.alarms.times.get(7)==first,"grant broadcast restores future alarm without activity");
  c=scheduled(7,first);c.alarms.simulateSystemCancellation();c.alarms.allowed=false;calls=c.alarms.exactCalls;
  boot(c,AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED);
  check(c.alarms.exactCalls==calls&&c.alarms.fallbackCalls==0,"grant action requires permission still granted");
  c=scheduled(7,first);c.alarms.simulateSystemCancellation();off(c);calls=c.alarms.exactCalls;
  boot(c,AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED);boot(c,Intent.ACTION_BOOT_COMPLETED);boot(c,Intent.ACTION_MY_PACKAGE_REPLACED);
  check(c.alarms.exactCalls==calls,"all restore events respect application switch");
  c=scheduled(7,first);c.alarms.simulateSystemCancellation();c.alarms.allowed=false;boot(c,Intent.ACTION_BOOT_COMPLETED);
  check(c.alarms.fallbackCalls==1,"boot still supports inexact fallback");
  c=scheduled(7,first);c.alarms.simulateSystemCancellation();boot(c,Intent.ACTION_MY_PACKAGE_REPLACED);
  check(c.alarms.times.get(7)==first,"package update still restores alarms");
  c=new Context();ReminderScheduler.replaceSchedule(c,List.of(new ReminderScheduler.Entry(9,"Library","10:00","",30,new long[]{first},ReminderScheduler.KIND_EVENT)));
  Intent ev=alarm(c,9);check(ReminderScheduler.KIND_EVENT.equals(ev.getStringExtra(ClassReminderReceiver.EXTRA_KIND)),"event kind travels with the alarm");
  calls=c.alarms.exactCalls;deliver(c,ev);check(c.notifications.count==1&&"Library".equals(c.notifications.last.title),"event reminder notifies with its title");
  check(c.alarms.exactCalls==calls,"one-off event schedules no follow-up");
  c=new Context();ReminderScheduler.replaceSchedule(c,List.of(new ReminderScheduler.Entry(9,"Library","10:00","",30,new long[]{first},ReminderScheduler.KIND_EVENT)));
  c.alarms.simulateSystemCancellation();boot(c,Intent.ACTION_BOOT_COMPLETED);
  check(c.alarms.times.get(9)==first&&ReminderScheduler.KIND_EVENT.equals(alarm(c,9).getStringExtra(ClassReminderReceiver.EXTRA_KIND)),"boot restores event reminder with its kind");
  c=scheduled(7,first);calls=c.alarms.exactCalls;boot(c,"unknown");new ReminderBootReceiver().onReceive(c,null);
  check(c.alarms.exactCalls==calls,"unknown and null restore actions ignored");
  Build.VERSION.SDK_INT=30;boot(c,AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED);
  check(c.alarms.exactCalls==calls,"grant action ignored before API31");Build.VERSION.SDK_INT=33;
  c=scheduled(7,first,second);c.notificationPermission=-1;c.alarms.simulateSystemCancellation();boot(c,AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED);
  check(c.alarms.times.get(7)==first,"grant restoration independent of notification permission");
  timingChecks();
  forceStopRefreshChecks();
  partialRebuildChecks();
  failedReplacementChecks();
  TimeZone savedZone=TimeZone.getDefault();
  try{
   TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
   editChecks();courseExceptionChecks();seriesExceptionChecks();collisionAndLockEditChecks();legacyPlanChecks();
  }finally{TimeZone.setDefault(savedZone);}
   System.out.println("ReminderRegressionTest: "+checks+" behavioral checks passed (actual scheduler + receivers; Android service doubles).");
 }
}
'@
}
. (Join-Path $PSScriptRoot 'reminder-diagnostic-test-doubles.ps1')
$generated = @()
foreach ($entry in $sources.GetEnumerator()) {
    $path = Join-Path $out $entry.Key
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $path) | Out-Null
    Set-Content -LiteralPath $path -Value $entry.Value -Encoding UTF8
    $generated += $path
}
# Windows PowerShell UTF8 includes a BOM; javac rejects it. Rewrite generated test-only
# files with the explicit UTF8-no-BOM encoder. No production source is touched.
$utf8 = New-Object System.Text.UTF8Encoding($false)
foreach ($entry in $sources.GetEnumerator()) {
    [System.IO.File]::WriteAllText((Join-Path $out $entry.Key), $entry.Value, $utf8)
}
$production = @('TimetableRules.java','ReminderScheduler.java','ReminderPlanBuilder.java','ClassReminderReceiver.java','ReminderBootReceiver.java','ReminderDiagnostics.java','ReminderDiagnosticRules.java','PersonalEvent.java','EventSeries.java','EventReminderRules.java','ScheduleDay.java','RepeatAlarm.java','ReminderTiming.java','UiLanguage.java','SafePreferences.java','PreferenceTransaction.java','Course.java','CourseColorRules.java','CoursePalette.java','LessonSchedule.java','AgendaDates.java') |
    ForEach-Object { Join-Path $root ('app\src\main\java\com\weekweeks\app\' + $_) }
& $javac -encoding UTF-8 --release 17 -d $out @generated @production
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& $java -cp $out com.weekweeks.app.ReminderRegressionTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& $java -cp $out com.weekweeks.app.ReminderDiagnosticRegressionTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
[xml] $manifest = Get-Content -LiteralPath (Join-Path $root 'app\src\main\AndroidManifest.xml') -Raw
$ns = New-Object System.Xml.XmlNamespaceManager($manifest.NameTable)
$ns.AddNamespace('android','http://schemas.android.com/apk/res/android')
$registration = $manifest.SelectSingleNode('//receiver[@android:name=".ReminderBootReceiver"]/intent-filter/action[@android:name="android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"]', $ns)
if ($null -eq $registration) { throw 'Grant broadcast is not registered in AndroidManifest.xml.' }
Write-Host 'Grant broadcast manifest registration passed.'
