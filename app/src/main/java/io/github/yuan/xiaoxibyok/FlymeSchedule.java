package io.github.yuan.xiaoxibyok;

import static io.github.yuan.xiaoxibyok.FlymeCompose.call;
import static io.github.yuan.xiaoxibyok.FlymeCompose.fn;

import io.github.yuan.xiaoxibyok.FlymePage.Block;
import io.github.yuan.xiaoxibyok.FlymePage.Field;
import io.github.yuan.xiaoxibyok.FlymePage.Item;
import io.github.yuan.xiaoxibyok.FlymePage.Value;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** RepeatRuleSelector, calendar and wheels from the host's scheduled task editor. */
final class FlymeSchedule {
  private static final String PICKER = "com.flyme.agentos.app.common.ui.scheduler.a0";
  private static final List<String> KINDS =
      Arrays.asList("once", "daily", "workday", "holiday", "weekly", "monthly");
  private static final List<String> REPEAT =
      Arrays.asList("一次性", "每天", "法定工作日", "法定休假日", "每周", "每月");
  private static final List<String> WHEN = Arrays.asList("延后执行", "指定日期和时间");
  private static final List<String> END = Arrays.asList("无限重复", "截止日期", "限定次数");

  enum Picker {
    REPEAT,
    WHEN,
    DATE,
    TIME,
    WEEK,
    MONTH,
    END,
    UNTIL,
    COUNT
  }

  private final Block form;
  private final Object open = FlymeCompose.state(null);
  private final Value<Integer> repeat, when, time, week, end, count;
  private final Value<Object> date, until;
  private final Value<Set<Integer>> month;
  private final Item whenRow, dateRow, timeRow, weekRow, monthRow, endRow, untilRow, countRow;
  private final Field delay;
  private final boolean creating;
  private int request;
  private Object minimum, initialEnd;

  FlymeSchedule(Block form, Object rule) {
    this.form = form;
    creating = rule == null;
    String kind =
        creating ? "once" : ((Enum<?>) Host.field(rule, "a")).name().toLowerCase(Locale.ROOT);
    if (!KINDS.contains(kind)) throw new IllegalArgumentException("未知的重复规则");
    repeat = form.value("schedule.repeat", KINDS.indexOf(kind));
    when = form.value("schedule.when", creating ? 0 : 1);
    time =
        form.value(
            "schedule.time",
            creating ? 540 : (int) Host.field(rule, "b") * 60 + (int) Host.field(rule, "c"));
    date = form.value("schedule.date", creating ? null : Host.field(rule, "d"));
    week = form.value("schedule.week", creating ? 0 : (int) Host.field(rule, "e"));
    month = form.value("schedule.month", days(creating ? null : Host.field(rule, "f")));
    // Editing a task via the native tool replaces its whole rule, including repeatEnd.
    Object limit = creating ? null : Host.field(rule, "g");
    boolean byDate = Host.cls("Y7.i").isInstance(limit),
        byCount = Host.cls("Y7.l").isInstance(limit);
    if (limit != null && !byDate && !byCount && !Host.cls("Y7.m").isInstance(limit))
      throw new IllegalArgumentException("未知的任务结束条件");
    end = form.value("schedule.end", byDate ? 1 : byCount ? 2 : 0);
    until = form.value("schedule.until", byDate ? Host.field(limit, "b") : null);
    count = form.value("schedule.count", byCount ? (int) Host.field(limit, "b") : 3);

    row(Picker.REPEAT, "重复规则", () -> REPEAT.get(repeat.get()));
    whenRow = row(Picker.WHEN, "执行方式", () -> WHEN.get(when.get()));
    dateRow = row(Picker.DATE, "执行日期", () -> dateText(date.get()));
    timeRow =
        row(
            Picker.TIME,
            "时间",
            () -> String.format(Locale.ROOT, "%02d:%02d", time.get() / 60, time.get() % 60));
    weekRow = row(Picker.WEEK, "每周重复日期", () -> weekText(week.get()));
    monthRow = row(Picker.MONTH, "每月重复日期", () -> monthText(month.get()));
    endRow = row(Picker.END, "结束条件", () -> END.get(end.get()));
    untilRow = row(Picker.UNTIL, "截止日期", () -> dateText(until.get()));
    countRow = row(Picker.COUNT, "重复次数", () -> count.get() + " 次");
    delay = form.add(new Field(form, "延后执行（分钟）", "60", false).input(FlymeForm.Keyboard.INTEGER));
    form.add(false, c -> FlymeCompose.inline(c, 0x584b5343, this::sheet));
    visibility();
  }

  private static Set<Integer> days(Object values) {
    Set<Integer> result = new TreeSet<>();
    if (values instanceof Iterable<?>)
      for (Object value : (Iterable<?>) values) result.add((Integer) value);
    return result;
  }

  static String weekText(int mask) {
    if (mask == 0) return "请选择";
    if (mask == 127) return "每天";
    List<String> labels = new ArrayList<>();
    for (int i = 0; i < 7; i++) if ((mask & (1 << i)) != 0) labels.add("周" + "一二三四五六日".charAt(i));
    return String.join("、", labels);
  }

  static String monthText(Object values) {
    List<String> labels = new ArrayList<>();
    for (int day : days(values)) labels.add(day + " 日");
    return labels.isEmpty() ? "请选择" : String.join("、", labels);
  }

  private static String dateText(Object date) {
    return date == null ? "请选择" : date.toString();
  }

  private void visibility() {
    String kind = KINDS.get(repeat.get());
    boolean once = kind.equals("once");
    boolean delayed = once && creating && when.get() == 0;
    whenRow.setVisible(once && creating);
    delay.setVisible(delayed);
    dateRow.setVisible(once && !delayed);
    timeRow.setVisible(!delayed);
    weekRow.setVisible(kind.equals("weekly"));
    monthRow.setVisible(kind.equals("monthly"));
    endRow.setVisible(!once);
    untilRow.setVisible(!once && end.get() == 1);
    countRow.setVisible(!once && end.get() == 2);
  }

  private boolean active() {
    NativeUi ui = NativeUi.current;
    return ui != null && ui.showing(form) && !ui.navigation.suspended;
  }

  private Item row(Picker picker, String title, Supplier<String> summary) {
    return form.add(true, c -> FlymeKit.row(c, title, summary.get(), () -> show(picker)));
  }

  private void show(Picker picker) {
    if (!active()) return;
    NativeUi.current.hideKeyboard();
    int token = ++request;
    if (picker != Picker.UNTIL) {
      FlymeCompose.write(open, picker);
      return;
    }
    Object rule = previewRule();
    NativeUi.current.work(
        () -> firstDay(rule),
        value -> {
          if (request != token || !active()) return;
          LocalDate first = (LocalDate) value;
          LocalDate tomorrow = LocalDate.now().plusDays(1);
          LocalDate floor = first.isAfter(tomorrow) ? first : tomorrow;
          minimum = Host.make("kotlinx.datetime.y", floor);
          LocalDate suggested = suggestEnd(first, floor, until.get());
          initialEnd = Host.make("kotlinx.datetime.y", suggested);
          FlymeCompose.write(open, picker);
        });
  }

  static LocalDate suggestEnd(LocalDate first, LocalDate floor, Object existing) {
    LocalDate date = existing == null ? null : LocalDate.parse(existing.toString());
    return date != null && !date.isBefore(floor) ? date : first.plusDays(1);
  }

  // Capture the rule on the main thread. Ignore the old deadline while looking
  // for the first possible occurrence of the edited rule.
  Object previewRule() {
    String kind = KINDS.get(repeat.get());
    validateDays(kind);
    Object type =
        Reflect.getStaticObjectField(
            Host.cls("com.flyme.agentos.scheduler.model.RepeatType"),
            kind.toUpperCase(Locale.ROOT));
    Object unlimited = Reflect.getStaticObjectField(Host.cls("Y7.m"), "INSTANCE");
    return Host.make(
        "Y7.q", type, time.get() / 60, time.get() % 60, null, week.get(), month.get(), unlimited);
  }

  // Run only on Host.io. The scheduler may load its holiday calendar here.
  // This transient task never enters the task store or an alarm service.
  static LocalDate firstDay(Object rule) {
    Object tools = Host.services.get("taskTools");
    if (tools == null) throw new IllegalStateException("原生定时任务服务尚未就绪");
    Object engine = Host.field(Host.field(tools, "b"), "b");
    Object preview = Host.make("Y7.u", "preview", "预览", rule, "预览", "", false, false, 0L, 0L, 0);
    Long at =
        (Long)
            call(
                "com.flyme.agentos.scheduler.engine.e",
                "b",
                engine,
                preview,
                System.currentTimeMillis());
    if (at == null) throw new IllegalArgumentException("未找到可用的执行日期，请检查重复规则");
    return Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate();
  }

  static void checkEnd(LocalDate first, String endDate) {
    if (LocalDate.parse(endDate).isBefore(first))
      throw new IllegalArgumentException("截止日期不能早于首次执行日 " + first);
  }

  private void validateDays(String kind) {
    if (kind.equals("weekly") && week.get() == 0) throw new IllegalArgumentException("请至少选择一天");
    if (kind.equals("monthly") && month.get().isEmpty())
      throw new IllegalArgumentException("请选择每月重复日期");
  }

  private Object confirm(Picker picker, int arity, Consumer<Object[]> change) {
    return fn(
        arity,
        args -> {
          if (active() && FlymeCompose.read(open) == picker) {
            try {
              change.accept(args);
              visibility();
            } catch (Throwable error) {
              NativeUi.error(error);
            } finally {
              FlymeCompose.write(open, null);
            }
          }
          return Host.unit();
        });
  }

  private void sheet(Object c) {
    Picker picker = (Picker) FlymeCompose.read(open);
    if (picker == null) return;
    Object dismiss =
        FlymeCompose.action(
            () -> {
              if (FlymeCompose.read(open) == picker) FlymeCompose.write(open, null);
            });
    switch (picker) {
      case REPEAT:
      case WHEN:
      case END:
        Value<Integer> selected =
            picker == Picker.REPEAT ? repeat : picker == Picker.END ? end : when;
        String title = picker == Picker.REPEAT ? "重复" : picker == Picker.END ? "结束条件" : "执行方式";
        List<String> options = picker == Picker.REPEAT ? REPEAT : picker == Picker.END ? END : WHEN;
        // Both host repeat and end-condition selectors delegate to this same sheet.
        call(
            PICKER,
            "b",
            selected.get(),
            0,
            c,
            title,
            options,
            dismiss,
            confirm(picker, 1, a -> selected.set((int) a[0])));
        break;
      case DATE:
      case UNTIL:
        Value<Object> value = picker == Picker.DATE ? date : until;
        Object min = picker == Picker.DATE ? null : minimum;
        call(
            PICKER,
            "h",
            picker == Picker.DATE ? value.get() : initialEnd,
            min,
            confirm(picker, 1, a -> value.set(a[0])),
            dismiss,
            c,
            0,
            min == null ? 2 : 0);
        break;
      case TIME:
        call(
            PICKER,
            "p",
            time.get() / 60,
            time.get() % 60,
            confirm(picker, 2, a -> time.set((int) a[0] * 60 + (int) a[1])),
            dismiss,
            c,
            0);
        break;
      case WEEK:
        call(PICKER, "n", week.get(), confirm(picker, 1, a -> week.set((int) a[0])), dismiss, c, 0);
        break;
      case MONTH:
        call(
            PICKER,
            "i",
            month.get(),
            confirm(picker, 1, a -> month.set(days(a[0]))),
            dismiss,
            c,
            0);
        break;
      case COUNT:
        call(
            PICKER,
            "j",
            count.get(),
            confirm(picker, 1, a -> count.set((int) a[0])),
            dismiss,
            c,
            0);
        break;
    }
  }

  void putArguments(Map<String, Object> args) {
    String kind = KINDS.get(repeat.get());
    if (creating && kind.equals("once") && when.get() == 0) {
      int minutes = delay.integer();
      if (minutes < 1) throw new IllegalArgumentException("延后执行至少需要 1 分钟");
      args.put("delay_minutes", String.valueOf(minutes));
      return;
    }
    args.put("repeat_type", kind);
    args.put("hour", String.valueOf(time.get() / 60));
    args.put("minute", String.valueOf(time.get() % 60));
    if (kind.equals("once")) {
      if (date.get() == null) throw new IllegalArgumentException("请选择执行日期");
      args.put("once_date", date.get().toString());
      return;
    }
    validateDays(kind);
    if (kind.equals("weekly")) {
      List<Integer> selected = new ArrayList<>();
      for (int i = 0; i < 7; i++) if ((week.get() & (1 << i)) != 0) selected.add(i + 1);
      args.put("weekdays", selected);
    } else if (kind.equals("monthly")) {
      args.put("month_days", new ArrayList<>(month.get()));
    }
    if (end.get() == 1) {
      if (until.get() == null) throw new IllegalArgumentException("请选择截止日期");
      args.put("end_type", "end_date");
      args.put("end_date", until.get().toString());
    } else if (end.get() == 2) {
      args.put("end_type", "max_count");
      args.put("max_count", count.get());
    } else args.put("end_type", "none");
  }
}
