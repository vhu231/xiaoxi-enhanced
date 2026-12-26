package io.github.yuan.xiaoxibyok;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

public final class FlymeScheduleTest {
  enum Kind {
    ONCE,
    DAILY,
    WEEKLY,
    MONTHLY,
    WORKDAY,
    HOLIDAY
  }

  static final class Until {
    final Object b = LocalDate.of(2031, 3, 9);
  }

  static final class Count {
    final int b = 7;
  }

  static final class Forever {}

  static final class Rule {
    Kind a = Kind.WEEKLY;
    int b = 23, c = 45;
    Object d;
    int e = 0b1000001;
    Set<Integer> f = new LinkedHashSet<>(Arrays.asList(31, 1, 15));
    Object g = new Count();
  }

  private static void check(boolean ok, String message) {
    if (!ok) throw new AssertionError(message);
  }

  private static Map<String, Object> args(FlymeSchedule schedule) {
    Map<String, Object> args = new HashMap<>();
    schedule.putArguments(args);
    return args;
  }

  private static void invalid(FlymeSchedule schedule) {
    try {
      args(schedule);
      throw new AssertionError("invalid schedule accepted");
    } catch (IllegalArgumentException expected) {
      check(!expected.getMessage().isEmpty(), "missing validation message");
    }
  }

  private static void select(FlymePage page, String name, Object value) {
    FlymeCompose.write(page.drafts.get("schedule." + name + "#1").state, value);
  }

  private static void creation() {
    FlymePage page = new FlymePage();
    FlymeSchedule schedule = new FlymeSchedule(new FlymePage.Block(page), null);
    Map<String, Object> data = args(schedule);
    check(
        data.size() == 1 && "60".equals(data.get("delay_minutes")),
        "relative create mixed absolute fields");
    select(page, "when", 1);
    invalid(schedule);
    select(page, "date", LocalDate.of(2030, 10, 2));
    select(page, "time", 7 * 60 + 5);
    data = args(schedule);
    check(
        data.size() == 4
            && "once".equals(data.get("repeat_type"))
            && "7".equals(data.get("hour"))
            && "5".equals(data.get("minute"))
            && "2030-10-02".equals(data.get("once_date")),
        "one-off date or time");
    select(page, "repeat", 4);
    invalid(schedule);
    select(page, "week", 127);
    select(page, "end", 1);
    invalid(schedule);
    select(page, "until", LocalDate.of(2030, 12, 1));
    FlymeSchedule restored = new FlymeSchedule(new FlymePage.Block(page), null);
    data = args(restored);
    check(
        "weekly".equals(data.get("repeat_type"))
            && "2030-12-01".equals(data.get("end_date"))
            && data.get("weekdays").equals(Arrays.asList(1, 2, 3, 4, 5, 6, 7))
            && !data.containsKey("once_date"),
        "weekly draft");
    select(page, "repeat", 5);
    invalid(restored);
    select(page, "repeat", 0);
    select(page, "when", 0);
    check(args(restored).size() == 1, "hidden end/dates leaked to relative rule");
  }

  private static void editing() {
    Rule rule = new Rule();
    FlymePage page = new FlymePage();
    FlymeSchedule schedule = new FlymeSchedule(new FlymePage.Block(page), rule);
    Map<String, Object> data = args(schedule);
    check(
        Arrays.asList(1, 7).equals(data.get("weekdays"))
            && "max_count".equals(data.get("end_type"))
            && Integer.valueOf(7).equals(data.get("max_count"))
            && "23".equals(data.get("hour"))
            && "45".equals(data.get("minute")),
        "lost repeat count or weekday");
    rule.a = Kind.MONTHLY;
    rule.g = new Until();
    schedule = new FlymeSchedule(new FlymePage.Block(page), rule);
    data = args(schedule);
    check(
        Arrays.asList(1, 15, 31).equals(data.get("month_days"))
            && !data.containsKey("weekdays")
            && "end_date".equals(data.get("end_type"))
            && "2031-03-09".equals(data.get("end_date")),
        "month and end date");
    rule.a = Kind.ONCE;
    rule.d = LocalDate.of(2031, 2, 1);
    data = args(new FlymeSchedule(new FlymePage.Block(page), rule));
    check(
        "2031-02-01".equals(data.get("once_date"))
            && !data.containsKey("delay_minutes")
            && !data.containsKey("end_date")
            && !data.containsKey("end_type"),
        "edit single task");
    rule.g = new Forever();
    for (Kind kind : new Kind[] {Kind.DAILY, Kind.WORKDAY, Kind.HOLIDAY}) {
      rule.a = kind;
      data = args(new FlymeSchedule(new FlymePage.Block(page), rule));
      check("none".equals(data.get("end_type")) && data.size() == 4, "infinite repeat");
    }
    check(
        "周一、周日".equals(FlymeSchedule.weekText(65)) && "每天".equals(FlymeSchedule.weekText(127)),
        "weekday labels");
  }

  private static void deadlines() {
    for (LocalDate first :
        Arrays.asList(
            LocalDate.of(2030, 1, 31),
            LocalDate.of(2032, 2, 29),
            LocalDate.of(2031, 12, 31),
            LocalDate.of(2031, 1, 5))) {
      LocalDate tomorrow = first.plusDays(1);
      check(FlymeSchedule.suggestEnd(first, first, null).equals(tomorrow), "deadline default");
      check(FlymeSchedule.suggestEnd(first, first, first).equals(first), "inclusive deadline");
      check(
          FlymeSchedule.suggestEnd(first, first, first.minusDays(1)).equals(tomorrow),
          "stale date");
      FlymeSchedule.checkEnd(first, first.toString());
      try {
        FlymeSchedule.checkEnd(first, first.minusDays(1).toString());
        throw new AssertionError("deadline before first occurrence");
      } catch (IllegalArgumentException expected) {
        check(expected.getMessage().contains(first.toString()), "missing first possible date");
      }
    }
  }

  public static void main(String[] args) {
    deadlines();
    creation();
    editing();
    System.out.println(
        "FlymeScheduleTest: dates, delays, repeat limits and restored drafts passed");
  }
}
