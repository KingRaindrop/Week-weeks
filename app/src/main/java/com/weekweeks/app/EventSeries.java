package com.weekweeks.app;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Map;

/** Weekly masks, including all seven days and weekdays. The cutoff is inclusive. */
final class EventSeries {
    static final int ONCE=0, DAILY=1, WORKDAYS=2, WEEKLY=3;
    private EventSeries() { }
    static int mask(PersonalEvent e) { return e.repeat == DAILY ? 127 : e.repeat == WORKDAYS ? 31 : e.weekdays; }
    static boolean scheduled(PersonalEvent e,int date) {
        int start=ScheduleDay.of(e);
        return e.repeat==ONCE ? date==start : date>=start && date<=(e.until==0?ScheduleDay.LAST:e.until)
                && (mask(e) & (1<<ScheduleDay.weekday(date)))!=0;
    }
    static PersonalEvent occurrence(PersonalEvent e,int source) {
        if (!scheduled(e,source)) return null;
        PersonalEvent value = e.changes.get(source);
        if (value==null && e.changes.containsKey(source)) return null;
        PersonalEvent item=(value==null?e:value).copyFields();
        if(value==null) ScheduleDay.set(item,source);
        item.id=e.id; item.sourceDate=e.repeat==ONCE?0:source;
        item.repeat=ONCE; item.weekdays=0; item.until=0;
        return item;
    }

    /** Stage a deletion without mutating the live data. A stale occurrence must never remove its series. */
    static List<PersonalEvent> afterDeletion(List<PersonalEvent> saved, PersonalEvent target) {
        for (int i = 0; i < saved.size(); i++) {
            PersonalEvent series = saved.get(i);
            if (series.id != target.id) continue;
            List<PersonalEvent> next = new ArrayList<>(saved);
            if (target.sourceDate == 0) {
                if (series.repeat != target.repeat) return null;
                next.remove(i);
            } else {
                if (series.repeat == ONCE || occurrence(series, target.sourceDate) == null) return null;
                // A moved occurrence may share its displayed date with another occurrence.
                PersonalEvent updated = series.copy();
                updated.changes.put(target.sourceDate, null);
                next.set(i, updated);
            }
            return next;
        }
        return null;
    }

    static List<PersonalEvent> between(PersonalEvent e,int from,int to) {
        List<PersonalEvent> result=new ArrayList<>();
        if(e.repeat==ONCE) { int date=ScheduleDay.of(e); if(date>=from && date<=to) result.add(e); return result; }
        int first=Math.max(from,ScheduleDay.of(e)), last=Math.min(to,e.until==0?ScheduleDay.LAST:e.until);
        if(first<=last) {
            Calendar c=ScheduleDay.calendar(first);
            for(int day=first;day<=last;c.add(Calendar.DATE,1),day=ScheduleDay.of(c)) {
                if((mask(e)&(1<<((c.get(Calendar.DAY_OF_WEEK)+5)%7)))!=0 && !e.changes.containsKey(day)) {
                    PersonalEvent item=e.copyFields(); ScheduleDay.set(item,day); item.sourceDate=day;
                    item.repeat=ONCE; item.weekdays=0; item.until=0; result.add(item);
                }
            }
        }
        for(Map.Entry<Integer,PersonalEvent> ch:e.changes.entrySet()) if(ch.getValue()!=null) {
            int date=ScheduleDay.of(ch.getValue());
            if(date>=from && date<=to) { PersonalEvent occurrence=occurrence(e,ch.getKey()); if(occurrence!=null) result.add(occurrence); }
        }
        return result;
    }
    /** Next normal occurrence; jumps straight to the requested date, skipping individual edits. */
    static PersonalEvent normalFrom(PersonalEvent e,int date,boolean reverse) {
        int first=ScheduleDay.of(e), last=e.until==0?ScheduleDay.LAST:e.until;
        int day=reverse?Math.min(last,date):Math.max(first,date);
        if(mask(e)==0 || day<first || day>last) return null;
        Calendar c=ScheduleDay.calendar(day);
        for(;day>=first && day<=last;c.add(Calendar.DATE,reverse?-1:1),day=ScheduleDay.of(c)) {
            if((mask(e)&(1<<((c.get(Calendar.DAY_OF_WEEK)+5)%7)))!=0 && !e.changes.containsKey(day)) return occurrence(e,day);
        }
        return null;
    }
    /** Prefer the displayed week, then the earliest visible date. No date means no navigation. */
    static int visibleDateAfterSave(PersonalEvent event, int displayedMonday) {
        if (event.repeat == ONCE) return event.showInTimetable ? ScheduleDay.of(event) : 0;
        int sunday = ScheduleDay.shift(displayedMonday, 6);
        int inWeek = 0, first = 0;
        if (event.showInTimetable) {
            // Seek from the two candidate dates, not through the lifetime of an open-ended series.
            PersonalEvent normal = normalFrom(event, displayedMonday, false);
            if (normal != null && ScheduleDay.of(normal) <= sunday) inWeek = ScheduleDay.of(normal);
            if (inWeek == 0) {
                normal = normalFrom(event, ScheduleDay.of(event), false);
                if (normal != null) first = ScheduleDay.of(normal);
            }
        }
        // A moved occurrence can land before the start or after the cutoff. Only its source is bounded.
        for (Map.Entry<Integer, PersonalEvent> change : event.changes.entrySet()) {
            PersonalEvent moved = change.getValue();
            if (moved == null || !moved.showInTimetable || !scheduled(event, change.getKey())) continue;
            int date = ScheduleDay.of(moved);
            if (date >= displayedMonday && date <= sunday && (inWeek == 0 || date < inWeek)) inWeek = date;
            if (first == 0 || date < first) first = date;
        }
        return inWeek != 0 ? inWeek : first;
    }

    /** My events lists one row per series, showing the next active occurrence or its latest past one. */
    static PersonalEvent representative(PersonalEvent e,long now) {
        if(e.repeat==ONCE) return e;
        int today=ScheduleDay.at(now);
        PersonalEvent next=normalFrom(e,today,false);
        if(next!=null && next.isPast(now)) next=normalFrom(e,ScheduleDay.shift(today,1),false);
        PersonalEvent past=normalFrom(e,today,true);
        for(int source:e.changes.keySet()) {
            PersonalEvent p=occurrence(e,source); if(p==null) continue;
            if(!p.isPast(now) && (next==null || p.startMillis()<next.startMillis())) next=p;
            if(p.isPast(now) && (past==null || p.startMillis()>past.startMillis())) past=p;
        }
        return next!=null?next:past;
    }
    /** One row per series. A template with no occurrence is only an edit target, never a dated row. */
    static final class MineRows {
        final long now;
        final List<PersonalEvent> upcoming = new ArrayList<>();
        final List<PersonalEvent> past = new ArrayList<>();
        final List<PersonalEvent> cancelled = new ArrayList<>();
        long nextChangeAt = Long.MAX_VALUE;

        MineRows(List<PersonalEvent> events, long now) {
            this.now = now;
            for (PersonalEvent series : events) {
                PersonalEvent row = representative(series, now);
                if (row == null) {
                    cancelled.add(series);
                    continue;
                }
                long end = row.endMillis();
                if (end <= now) {
                    past.add(row);
                    continue;
                }
                upcoming.add(row);
                nextChangeAt = Math.min(nextChangeAt, end);
                long reminder = row.triggerAtMillis();
                if (reminder > now) nextChangeAt = Math.min(nextChangeAt, reminder);
            }
        }
    }

    static String validate(PersonalEvent e) {
        if(e.repeat<0 || e.repeat>WEEKLY || e.weekdays<0 || e.weekdays>127 || (e.repeat==WEEKLY && e.weekdays==0))
            return UiLanguage.t("请选择重复的星期", "請選擇重複的星期", "Select at least one weekday");
        if(e.repeat!=ONCE && e.until!=0 && (!ScheduleDay.valid(e.until) || e.until<ScheduleDay.of(e)))
            return UiLanguage.t("截止日期不能早于开始日期", "截止日期不能早於開始日期", "The end date cannot precede the start date");
        if(e.repeat!=ONCE && !hasScheduledDate(e)) return UiLanguage.t("所选日期范围内没有重复日程", "所選日期範圍內沒有重複日程", "No selected weekday falls in this date range");
        return null;
    }
    private static boolean hasScheduledDate(PersonalEvent e) {
        int day=ScheduleDay.of(e), last=e.until==0?ScheduleDay.LAST:e.until;
        for(int i=0;i<7 && day<=last;i++,day=ScheduleDay.shift(day,1)) if(scheduled(e,day)) return true;
        return false;
    }
}
