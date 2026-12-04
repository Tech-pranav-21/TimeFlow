package com.timeflow.controller;

import com.timeflow.entity.*;
import com.timeflow.repository.DesignatedHolidayDateRepository;
import com.timeflow.repository.WorkingDayRepository;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

@RestController
@Transactional
public class ProfileController extends ApiSupport {
  private final EntityManager em;
  private final DesignatedHolidayDateRepository designatedHolidayDates;
  private final WorkingDayRepository workingDaysRepo;
  // Exposed read-only on GET /api/settings (never accepted by PUT below) so the
  // frontend can compute "today"/date boundaries the same way the backend does
  // (see TimetableController, TimeTrackingController, InsightsController)
  // instead of relying on the browser's own timezone, which can disagree with
  // the app's configured one (Issue 24).
  private final String appTimezone;
  public ProfileController(EntityManager em, DesignatedHolidayDateRepository holidayDates, WorkingDayRepository workingDays, @Value("${app.timezone}") String appTimezone) { this.em = em; this.designatedHolidayDates = holidayDates; this.workingDaysRepo = workingDays; this.appTimezone = appTimezone; }
  @GetMapping("/api/profile") Map<String,Object> getProfile(@AuthenticationPrincipal AppUser user) { return profile(attachedUser(user)); }
  @PutMapping("/api/profile") Map<String,Object> updateProfile(@AuthenticationPrincipal AppUser user, @RequestBody Map<String,Object> r) {
    Profile p = findProfile(attachedUser(user));
    if (r.containsKey("fullName")) p.fullName = nonNullText(r,"fullName");
    if (r.containsKey("position")) p.position = nonNullText(r,"position");
    if (r.containsKey("role")) p.role = text(r,"role");
    if (r.containsKey("primaryGoals")) {
      Object raw = r.get("primaryGoals");
      if (raw == null) {
        p.mainGoal = "";
      } else if (raw instanceof List<?> list) {
        String joined = list.stream()
            .filter(Objects::nonNull)
            .map(item -> item.toString().trim())
            .filter(s -> !s.isBlank())
            .collect(java.util.stream.Collectors.joining("\n"));
        if (joined.length() > 2000) {
          throw new IllegalArgumentException("Primary goals must not exceed 2000 characters");
        }
        p.mainGoal = joined;
      } else {
        throw new IllegalArgumentException("primaryGoals must be a list of strings");
      }
    } else if (r.containsKey("mainGoal")) {
      String mg = nonNullText(r,"mainGoal");
      if (mg.length() > 2000) {
        throw new IllegalArgumentException("Primary goals must not exceed 2000 characters");
      }
      p.mainGoal = mg;
    }
    if (r.containsKey("typicalDayStartTime")) p.dayStart = nonNullText(r,"typicalDayStartTime"); if (r.containsKey("typicalDayEndTime")) p.dayEnd = nonNullText(r,"typicalDayEndTime"); if (r.containsKey("workStyle")) p.workStyle = text(r,"workStyle"); if (r.containsKey("avatarUrl")) p.avatarUrl = text(r,"avatarUrl"); if (r.containsKey("dailyProductivityGoalHours")) p.dailyGoalHours = number(r.get("dailyProductivityGoalHours"),p.dailyGoalHours); if (r.containsKey("weeklyTargetHours")) p.weeklyTargetHours=number(r.get("weeklyTargetHours"),0); p.updatedAt=Instant.now(); return profile(p);
  }
  @GetMapping("/api/settings") Map<String,Object> getSettings(@AuthenticationPrincipal AppUser user) { AppUser u = attachedUser(user); UserSettings s=findSettings(u); return settings(s, holidayDateStrings(u.id), workingDayInts(s)); }
  @PutMapping("/api/settings") Map<String,Object> updateSettings(@AuthenticationPrincipal AppUser user,@RequestBody Map<String,Object> r) { AppUser u = attachedUser(user); UserSettings s=findSettings(u); if(r.containsKey("timetableReminders"))s.timetableReminders=bool(r.get("timetableReminders"),s.timetableReminders);if(r.containsKey("taskReminders"))s.taskReminders=bool(r.get("taskReminders"),s.taskReminders);if(r.containsKey("deadlineReminders"))s.deadlineReminders=bool(r.get("deadlineReminders"),s.deadlineReminders);if(r.containsKey("incompleteReminders"))s.incompleteReminders=bool(r.get("incompleteReminders"),s.incompleteReminders);if(r.containsKey("askBeforeApplyingHolidaySchedule"))s.askBeforeApplyingHolidaySchedule=bool(r.get("askBeforeApplyingHolidaySchedule"),s.askBeforeApplyingHolidaySchedule);if(r.containsKey("reminderTimingMinutes"))s.reminderTimingMinutes=number(r.get("reminderTimingMinutes"),s.reminderTimingMinutes);if(r.containsKey("defaultWorkDurationMinutes"))s.defaultWorkDurationMinutes=number(r.get("defaultWorkDurationMinutes"),60);if(r.containsKey("deadlineReminderTiming"))s.deadlineReminderTiming=text(r,"deadlineReminderTiming");if(r.containsKey("timeFormat"))s.timeFormat=text(r,"timeFormat");if(r.containsKey("firstDayOfWeek"))s.firstDayOfWeek=text(r,"firstDayOfWeek");if(r.containsKey("theme"))s.theme=text(r,"theme");if(r.containsKey("notificationsEnabled"))s.notificationsEnabled=bool(r.get("notificationsEnabled"),true);
    if(r.containsKey("holidayDates")){
      designatedHolidayDates.deleteByUserId(u.id);
      designatedHolidayDates.flush();
      Object raw=r.get("holidayDates");
      if(raw instanceof List<?> list){
        for(Object o: list){
          if(o!=null) designatedHolidayDates.save(new DesignatedHolidayDate(u, LocalDate.parse(o.toString())));
        }
      }
    }
    if(r.containsKey("workingDays")){
      workingDaysRepo.deleteByUserId(u.id);
      workingDaysRepo.flush();
      s.workingDaysConfigured=true;
      Object raw=r.get("workingDays");
      if(raw instanceof List<?> list){
        for(Object o: list){
          if(o!=null) workingDaysRepo.save(new WorkingDay(u, ((Number)o).intValue()));
        }
      }
    }
    return settings(s, holidayDateStrings(u.id), workingDayInts(s)); }
  private AppUser attachedUser(AppUser user){return em.find(AppUser.class,me(user).id);} private Profile findProfile(AppUser u){Profile p=em.find(Profile.class,u.id);if(p==null){p=new Profile(u);em.persist(p);}return p;} private UserSettings findSettings(AppUser u){UserSettings s=em.find(UserSettings.class,u.id);if(s==null){s=new UserSettings(u);em.persist(s);}return s;} private Map<String,Object>profile(AppUser u){return profile(findProfile(u));}private Map<String,Object>profile(Profile p){return m("userId",id(p.userId),"fullName",p.fullName,"username",p.user.username,"email",p.user.email,"position",p.position,"role",p.role,"mainGoal",p.mainGoal,"primaryGoals",parsePrimaryGoals(p.mainGoal),"typicalDayStartTime",p.dayStart,"typicalDayEndTime",p.dayEnd,"dailyProductivityGoalHours",p.dailyGoalHours,"weeklyTargetHours",p.weeklyTargetHours,"workStyle",p.workStyle,"avatarUrl",p.avatarUrl,"updatedAt",iso(p.updatedAt));}private Map<String,Object>settings(UserSettings s,List<String> holidayDates,List<Integer> workingDays){return m("userId",id(s.userId),"timetableReminders",s.timetableReminders,"taskReminders",s.taskReminders,"deadlineReminders",s.deadlineReminders,"incompleteReminders",s.incompleteReminders,"reminderTimingMinutes",s.reminderTimingMinutes,"deadlineReminderTiming",s.deadlineReminderTiming,"timeFormat",s.timeFormat,"firstDayOfWeek",s.firstDayOfWeek,"askBeforeApplyingHolidaySchedule",s.askBeforeApplyingHolidaySchedule,"theme",s.theme,"defaultWorkDurationMinutes",s.defaultWorkDurationMinutes,"notificationsEnabled",s.notificationsEnabled,"holidayDates",holidayDates,"workingDays",workingDays,"appTimezone",appTimezone);}private List<String> holidayDateStrings(UUID userId){return designatedHolidayDates.findByUserId(userId).stream().map(h->h.date.toString()).sorted().toList();}private List<Integer> workingDayInts(UserSettings s){if(!s.workingDaysConfigured) return null; return workingDaysRepo.findByUserId(s.userId).stream().map(w->w.dayOfWeek).sorted().toList();}private static String text(Map<String,Object>r,String k){return r.get(k)==null?null:r.get(k).toString();}private static String nonNullText(Map<String,Object>r,String k){return r.get(k)==null?"":r.get(k).toString();}private static List<String> parsePrimaryGoals(String mainGoal){if(mainGoal==null||mainGoal.isBlank())return List.of();return Arrays.stream(mainGoal.split("\\r?\\n")).map(String::trim).filter(s->!s.isBlank()).toList();}
}
