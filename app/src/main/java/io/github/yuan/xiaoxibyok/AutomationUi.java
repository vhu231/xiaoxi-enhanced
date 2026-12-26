package io.github.yuan.xiaoxibyok;

import io.github.yuan.xiaoxibyok.FlymeForm.Keyboard;
import io.github.yuan.xiaoxibyok.FlymePage.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

final class AutomationUi {
  final NativeUi ui;

  AutomationUi(NativeUi ui) {
    this.ui = ui;
  }

  void show() {
    ui.start("定时任务", this::show);
    ui.note("小溪负责按时启动任务。任务开始后，按顺序执行你设置的增强步骤。");
    ui.row("新建原生定时任务", "标题、提示词、执行时间与重复规则", () -> nativeEdit(null));
    ui.row("增强执行历史", "按任务查看步骤输出与错误", this::history);
    ui.section("我的任务");
    Item loading = ui.note("正在加载定时任务…");
    Block target = ui.content;
    ui.work(
        () -> Host.await(Host.services.get("taskStore"), "f"),
        result -> {
          if (!ui.showing(target)) return;
          loading.setVisible(false);
          List<?> tasks = (List<?>) result;
          JSONArray items = new JSONArray();
          for (Object task : tasks) {
            String id = Host.text(task, "a");
            JSONObject config = Store.get("schedule", id);
            int count = steps(config).length();
            items.put(
                Json.o(
                    "id",
                    id,
                    "title",
                    Host.text(task, "b"),
                    "subtitle",
                    repeatSummary(task)
                        + "\n"
                        + (config.optBoolean("enabled") ? "增强已启用" : "使用原生提示词")
                        + " · "
                        + count
                        + " 个步骤",
                    "task",
                    task));
          }
          ui.resultList(
              target,
              "暂无原生定时任务。可在这里新建，或通过小溪语音创建。",
              items,
              "id",
              row -> new String[] {row.optString("title"), row.optString("subtitle")},
              this::edit);
        },
        error -> {
          loading.setVisible(false);
          NativeUi.error(error);
        });
  }

  static String repeatSummary(Object task) {
    Object rule = Host.field(task, "d");
    String type = Host.text(rule, "a");
    String time = String.format("%02d:%02d", Host.field(rule, "b"), Host.field(rule, "c"));
    String result;
    switch (type) {
      case "DAILY":
        result = "每天";
        break;
      case "WORKDAY":
        result = "法定工作日";
        break;
      case "HOLIDAY":
        result = "法定休假日";
        break;
      case "WEEKLY":
        result = FlymeSchedule.weekText((int) Host.field(rule, "e"));
        break;
      case "MONTHLY":
        result = "每月 " + FlymeSchedule.monthText(Host.field(rule, "f"));
        break;
      default:
        Object date = Host.field(rule, "d");
        result = "一次性 " + (date == null ? "" : date);
    }
    return result + " " + time;
  }

  Object taskTools() {
    Object tools = Host.services.get("taskTools");
    if (tools == null) throw new IllegalStateException("原生定时任务服务尚未就绪，请先打开一次小溪对话");
    return tools;
  }

  void nativeEdit(JSONObject row) {
    Object task = row == null ? null : row.opt("task");
    boolean creating = task == null;
    String id = creating ? "" : Host.text(task, "a");
    Object rule = creating ? null : Host.field(task, "d");
    ui.start(creating ? "新建原生任务" : "编辑原生任务", () -> nativeEdit(row));
    ui.section("任务内容");
    Field title = ui.field("任务标题（不超过 10 个字）", creating ? "" : Host.text(task, "b"), false);
    Field prompt = ui.field("原生提示词", creating ? "" : Host.text(task, "e"), true);
    Field description = ui.field("任务简介（不超过 50 个字）", creating ? "" : Host.text(task, "f"), false);
    ui.section("执行时间");
    FlymeSchedule schedule = new FlymeSchedule(ui.content, rule);
    ui.section("执行与提醒");
    // The native create operation always schedules the new task immediately.
    if (creating) ui.note("新建任务保存后自动启用，可以在编辑时停用。");
    Toggle enabled =
        creating ? null : ui.toggle("启用原生任务", (Boolean) Host.field(task, "c"), value -> {});
    Toggle notify = ui.toggle("完成后提醒", creating || (Boolean) Host.field(task, "g"), value -> {});
    Toggle confirm = ui.toggle("执行前确认", !creating && (Boolean) Host.field(task, "h"), value -> {});
    ui.note("工作日与节假日遵循小溪的日历。保存后，小溪将重新安排唤醒时间。");
    boolean[] saving = {false};
    ui.primary(
        "保存原生任务",
        () -> {
          if (saving[0]) return;
          Map<String, Object> args = new HashMap<>();
          schedule.putArguments(args);
          Object preview = args.containsKey("end_date") ? schedule.previewRule() : null;
          args.put("title", ui.value(title).trim());
          args.put("prompt", ui.value(prompt).trim());
          args.put("description", ui.value(description).trim());
          args.put("notify_on_complete", String.valueOf(notify.isChecked()));
          args.put("confirm_before_run", String.valueOf(confirm.isChecked()));
          if (!creating) args.put("task_id", id);
          boolean disableAfterEdit = enabled != null && !enabled.isChecked();
          saving[0] = true;
          ui.work(
              () -> {
                if (preview != null)
                  FlymeSchedule.checkEnd(
                      FlymeSchedule.firstDay(preview), (String) args.get("end_date"));
                if (creating) {
                  String session = ui.sid.isEmpty() ? Host.currentSession() : ui.sid;
                  return TaskToolScope.resultText(Host.await(taskTools(), "E", session, args));
                }
                String result = TaskToolScope.resultText(Host.await(taskTools(), "K", args));
                if (disableAfterEdit)
                  return TaskToolScope.resultText(Host.await(taskTools(), "J", args));
                return result;
              },
              result -> {
                NativeUi.toast(result.toString());
                if (creating) {
                  ui.back();
                  return;
                }
                // The scheduler replaces the immutable task when its schedule changes.
                ui.work(
                    () -> Host.await(Host.services.get("taskStore"), "d", id),
                    updated -> {
                      if (updated != null) Json.put(row, "task", updated);
                      ui.back();
                    },
                    error -> {
                      Xposed.log(error);
                      NativeUi.toast("任务已保存，请返回任务列表查看最新内容");
                      ui.back();
                    });
              },
              error -> {
                saving[0] = false;
                NativeUi.error(error);
              });
        });
  }

  static List<String> csv(String text) {
    List<String> result = new ArrayList<>();
    for (String value : text.split("[,，\\n]"))
      if (!value.trim().isEmpty()) result.add(value.trim());
    return result;
  }

  void edit(JSONObject row) {
    Object task = row.opt("task");
    String id = Host.text(task, "a");
    JSONObject config = Store.get("schedule", id);
    ui.start(Host.text(task, "b"), () -> edit(row));
    ui.note("原生任务：" + id + "\n" + repeatSummary(task) + "\n原生提示词：" + Host.text(task, "e"));
    ui.row("编辑原生任务", "标题、提示词、周期、提醒与启停", () -> nativeEdit(row));
    ui.section("增强执行");
    ui.toggle(
        "启用增强步骤",
        config.optBoolean("enabled"),
        enabled ->
            Store.save("schedule", id, Json.put(Store.get("schedule", id), "enabled", enabled)));
    Choice overlap =
        ui.choice(
            "上次执行未完成时",
            new String[] {"skip", "queue"},
            config.optString("overlapPolicy", "skip"),
            new String[] {"跳过本次", "排队执行"});
    Choice missed =
        ui.choice(
            "错过执行时间时",
            new String[] {"native", "run"},
            config.optString("missedPolicy", "native"),
            new String[] {"跟随小溪", "补执行一次"});
    ui.primary(
        "保存执行策略",
        () -> {
          JSONObject latest = Store.get("schedule", id);
          Json.put(latest, "overlapPolicy", overlap.getSelectedItem());
          Json.put(latest, "missedPolicy", missed.getSelectedItem());
          Store.save("schedule", id, latest);
          ui.saved();
        });
    ui.row("任务模型", modelName(config.optJSONObject("model")), () -> model(id, null));
    ui.row("任务工具白名单", toolsName(config.optJSONArray("tools")), () -> tools(id, null));
    ui.section("增强步骤");
    JSONArray steps = steps(config);
    for (int i = 0; i < steps.length(); i++) {
      int index = i;
      JSONObject step = steps.optJSONObject(i);
      String type = step.optString("type");
      ui.row(
          (i + 1) + " · " + stepType(type),
          step.optString(type.equals("tool") || type.equals("mcp") ? "tool" : "text"),
          () -> editStep(task, index));
    }
    ui.button("添加 Agent 步骤", () -> editStep(task, steps.length(), "agent"));
    ui.button("添加固定工具步骤", () -> editStep(task, steps.length(), "tool"));
    ui.button("添加 MCP 步骤", () -> editStep(task, steps.length(), "mcp"));
    ui.button("添加 TTS 步骤", () -> editStep(task, steps.length(), "tts"));
    ui.button("添加通知步骤", () -> editStep(task, steps.length(), "notification"));
    ui.row("此任务执行历史", "保留的运行快照与逐步输出", () -> history(id));
    ui.note("清空增强配置会恢复原任务的提示词、模型与工具，保留原生定时任务。");
    ui.destructive(
        "清空增强配置",
        () -> {
          Store.delete("schedule", id);
          NativeUi.toast("已恢复原生执行内容");
          ui.back();
        });
  }

  static JSONArray steps(JSONObject config) {
    JSONArray steps = config.optJSONArray("steps");
    return steps == null ? new JSONArray() : steps;
  }

  static String stepType(String type) {
    switch (type) {
      case "agent":
        return "Agent 提示词";
      case "tool":
        return "固定工具";
      case "mcp":
        return "MCP 工具";
      case "tts":
        return "TTS";
      case "notification":
        return "通知";
      default:
        return type;
    }
  }

  void editStep(Object task, int index) {
    editStep(task, index, "agent");
  }

  void editStep(Object task, int index, String initialType) {
    String id = Host.text(task, "a");
    JSONArray steps = steps(Store.get("schedule", id));
    if (index < 0 || index > steps.length()) throw new IllegalStateException("步骤已变更，请重新打开任务");
    boolean adding = index == steps.length();
    JSONObject step = adding ? Json.o("type", initialType) : steps.optJSONObject(index);
    editStep(id, index, step, adding);
  }

  // The model and tool editors share this unsaved step, including before its first insertion.
  void editStep(String id, int index, JSONObject step, boolean adding) {
    ui.start("编辑" + stepType(step.optString("type")), () -> editStep(id, index, step, adding));
    Choice type =
        ui.choice(
            "步骤类型",
            new String[] {"agent", "tool", "mcp", "tts", "notification"},
            step.optString("type", "agent"),
            new String[] {"Agent 提示词", "固定工具", "MCP 工具", "语音合成", "通知"});
    Field text = ui.field("文本（可用 ${previous} 引用上一步）", step.optString("text"), true);
    Field tool = ui.field("工具名称", step.optString("tool"), false);
    Field server = ui.field("MCP serverId", step.optString("serverId"), false);
    Field arguments =
        ui.field(
            "工具参数 JSON（支持 ${previous}）",
            step.optJSONObject("arguments") == null
                ? "{}"
                : Json.pretty(step.optJSONObject("arguments")),
            true);
    Field prompt = ui.field("Agent Prompt 预设 ID（可留空）", step.optString("promptPreset"), false);
    Field tts = ui.field("TTS 预设 ID（可留空）", step.optString("ttsPreset"), false);
    JSONObject ownModel = step.optJSONObject("model");
    Item model =
        ui.actionRow(ownModel == null ? "此步骤模型（跟随任务）" : "此步骤模型（已覆盖）", () -> model(id, step));
    JSONArray ownTools = step.optJSONArray("tools");
    Item tools =
        ui.actionRow(ownTools == null ? "此步骤工具白名单（跟随任务）" : "此步骤工具白名单（已覆盖）", () -> tools(id, step));
    Runnable update =
        () -> {
          String kind = type.getSelectedItem();
          boolean fixedTool = kind.equals("tool"), mcp = kind.equals("mcp");
          text.setVisible(!fixedTool && !mcp);
          tool.setVisible(fixedTool || mcp);
          server.setVisible(mcp);
          arguments.setVisible(fixedTool || mcp);
          prompt.setVisible(kind.equals("agent"));
          tts.setVisible(kind.equals("tts"));
          model.setVisible(kind.equals("agent"));
          tools.setVisible(kind.equals("agent") || fixedTool);
        };
    type.onChange(update);
    update.run();
    ui.primary(
        "保存步骤",
        () -> {
          JSONObject next = Json.obj(step.toString());
          String selected = type.getSelectedItem();
          Json.put(next, "type", selected);
          if (selected.equals("tool") || selected.equals("mcp")) {
            Json.put(next, "tool", ui.value(tool).trim());
            if (next.optString("tool").isEmpty()) throw new IllegalArgumentException("请填写工具名称");
            if (selected.equals("mcp")) {
              Json.put(next, "serverId", ui.value(server).trim());
              if (next.optString("serverId").isEmpty())
                throw new IllegalArgumentException("请填写 MCP serverId");
            }
            Json.put(next, "arguments", Json.obj(ui.value(arguments)));
          } else {
            Json.put(next, "text", ui.value(text));
            if (selected.equals("agent")) Json.put(next, "promptPreset", ui.value(prompt).trim());
            if (selected.equals("tts")) Json.put(next, "ttsPreset", ui.value(tts).trim());
          }
          JSONObject config = Store.get("schedule", id);
          JSONArray steps = steps(config);
          if (adding ? index != steps.length() : index >= steps.length())
            throw new IllegalStateException("步骤已变更，请重新打开任务");
          if (adding) {
            steps.put(next);
            Json.put(config, "steps", steps);
          } else {
            JSONArray updated = new JSONArray();
            for (int i = 0; i < steps.length(); i++) updated.put(i == index ? next : steps.opt(i));
            Json.put(config, "steps", updated);
          }
          Store.save("schedule", id, config);
          ui.saved();
        });
    if (!adding) {
      if (index > 0) ui.command("上移", () -> moveStep(id, index, index - 1));
      if (index + 1 < steps(Store.get("schedule", id)).length())
        ui.command("下移", () -> moveStep(id, index, index + 1));
      ui.destructive(
          "删除步骤",
          () -> {
            JSONObject config = Store.get("schedule", id);
            JSONArray steps = steps(config);
            JSONArray next = new JSONArray();
            for (int i = 0; i < steps.length(); i++) if (i != index) next.put(steps.opt(i));
            Store.save("schedule", id, Json.put(config, "steps", next));
            ui.back();
          });
    }
  }

  static String modelName(JSONObject model) {
    return model == null
        ? "跟随聊天模型"
        : model.optString("model") + " · " + Json.address(model.optString("endpoint"));
  }

  void model(String id, JSONObject step) {
    JSONObject config = Store.get("schedule", id);
    JSONObject initial = step == null ? config.optJSONObject("model") : step.optJSONObject("model");
    if (initial == null) initial = config.optJSONObject("model");
    Profile current = initial == null ? MainHook.profile() : new Profile(initial, "");
    ui.start(step == null ? "任务模型" : "步骤模型", () -> model(id, step));
    ui.section("模型服务");
    Field endpoint = ui.field("API 地址", current.endpoint, false).input(Keyboard.ADDRESS);
    Field model = ui.field("模型 ID", current.model, false);
    Field key =
        ui.field("API Key（同聊天服务可留空继承）", initial == null ? "" : initial.optString("apiKey"), false)
            .input(Keyboard.PASSWORD);
    ui.section("思考与生成");
    Choice format = ui.thinkingFormat(current.format);
    Choice effort = ui.choice("思考等级", Reasoning.optionIds(current), current.effort);
    Field budget =
        ui.field("思考预算（0 沿用）", String.valueOf(current.budget), false).input(Keyboard.INTEGER);
    Field window =
        ui.field("上下文窗口（0 沿用）", String.valueOf(current.window), false).input(Keyboard.INTEGER);
    Field output =
        ui.field("最大输出（0 沿用）", String.valueOf(current.output), false).input(Keyboard.INTEGER);
    Choice outputField =
        ui.choice(
            "输出字段", new String[] {"max_tokens", "max_completion_tokens"}, current.outputField);
    Field extra = ui.field("扩展参数 JSON", current.extra, true);
    ui.note("不同服务必须填写 API Key。思考等级使用固定预设；任务执行时固定本轮模型快照，不修改聊天配置。");
    ui.primary(
        "保存模型覆盖",
        () -> {
          JSONObject next =
              Json.o(
                  "provider",
                  "openai",
                  "enabled",
                  true,
                  "endpoint",
                  ui.value(endpoint).trim(),
                  "model",
                  ui.value(model).trim(),
                  "format",
                  format.getSelectedItem(),
                  "effort",
                  effort.getSelectedItem(),
                  "budget",
                  budget.integer(),
                  "window",
                  window.integer(),
                  "output",
                  output.integer(),
                  "outputField",
                  outputField.getSelectedItem(),
                  "extra",
                  ui.value(extra).trim());
          if (!ui.value(key).trim().isEmpty()) Json.put(next, "apiKey", ui.value(key).trim());
          if (!next.optString("extra").isEmpty()) Json.obj(next.optString("extra"));
          if (next.optString("endpoint").isEmpty() || next.optString("model").isEmpty())
            throw new IllegalArgumentException("请填写 API 地址和模型 ID");
          Profile.validateBudget(
              next.optInt("window"), next.optInt("output"), next.optInt("budget"));
          saveOverride(id, step, "model", next);
        });
    ui.destructive("移除模型覆盖", () -> saveOverride(id, step, "model", null));
  }

  static String toolsName(JSONArray tools) {
    return tools == null ? "不限制原生工具" : String.join("、", Json.strings(tools));
  }

  void tools(String id, JSONObject step) {
    JSONObject config = Store.get("schedule", id);
    JSONArray initial = step == null ? config.optJSONArray("tools") : step.optJSONArray("tools");
    if (initial == null) initial = config.optJSONArray("tools");
    ui.start(step == null ? "任务工具白名单" : "步骤工具白名单", () -> tools(id, step));
    Field tools =
        ui.field(
            step == null ? "允许的原生工具（每行一个，留空不限制）" : "允许的原生工具（每行一个，留空跟随任务）",
            initial == null ? "" : String.join("\n", Json.strings(initial)),
            true);
    ui.note("白名单同时限制 Agent 可见工具和实际调用。固定工具步骤也必须列入允许范围；使用 invoke_tool 时代理目标同样检查。");
    ui.primary(
        "保存工具白名单",
        () -> {
          JSONArray allowed = new JSONArray();
          for (String name : csv(ui.value(tools))) allowed.put(name);
          saveOverride(id, step, "tools", allowed.length() == 0 ? null : allowed);
        });
  }

  void saveOverride(String id, JSONObject step, String key, Object value) {
    JSONObject target = step == null ? Store.get("schedule", id) : step;
    if (value == null) target.remove(key);
    else Json.put(target, key, value);
    if (step == null) {
      Store.save("schedule", id, target);
      ui.saved();
    } else {
      NativeUi.toast("已更新步骤草稿，保存步骤后生效");
      ui.back();
    }
  }

  void moveStep(String id, int from, int to) {
    JSONObject config = Store.get("schedule", id);
    JSONArray steps = steps(config), next = new JSONArray();
    if (from < 0 || to < 0 || from >= steps.length() || to >= steps.length())
      throw new IllegalStateException("步骤已变更，请重新打开任务");
    for (int i = 0; i < steps.length(); i++)
      next.put(i == from ? steps.opt(to) : i == to ? steps.opt(from) : steps.opt(i));
    Store.save("schedule", id, Json.put(config, "steps", next));
    ui.back();
  }

  void history() {
    history("");
  }

  void history(String taskId) {
    ui.start(taskId.isEmpty() ? "增强执行历史" : "任务执行历史", () -> history(taskId));
    JSONArray records = Store.list("scheduleRun"), ordered = new JSONArray();
    for (int i = records.length() - 1; i >= 0; i--) {
      JSONObject record = records.optJSONObject(i);
      if (!taskId.isEmpty() && !record.optString("taskId").equals(taskId)) continue;
      ordered.put(record);
    }
    ui.resultList(
        ui.content,
        "暂无增强步骤执行记录。原生任务的其他执行历史仍由小溪保存。",
        ordered,
        "id",
        row -> {
          JSONArray outputs = row.optJSONArray("outputs");
          return new String[] {
            row.optString("taskId"),
            row.optString("id") + "\n" + (outputs == null ? 0 : outputs.length()) + " 个已完成步骤"
          };
        },
        row -> ui.textPage("执行快照", Json.safePretty(row)));
  }
}
