package io.github.yuan.xiaoxibyok;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.view.*;
import android.widget.Toast;
import io.github.yuan.xiaoxibyok.FlymeForm.Keyboard;
import io.github.yuan.xiaoxibyok.FlymePage.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.function.*;
import org.json.*;

final class NativeUi {
  static NativeUi current;
  // Match the new Activity only to its own retained ViewModelStore. Drafts (including
  // credentials) never go into an Intent, Bundle, SavedStateHandle or persistent storage.
  private static final Map<Object, NativeUi> retained = new WeakHashMap<>();
  Activity a;
  FlymeNavigation navigation;
  boolean settings;
  final List<FlymePage> history = new ArrayList<>();
  final Map<String, BaseDraft> baseDrafts = new HashMap<>();
  Block content;
  String sid = "";
  Object pageToken = new Object();
  int restoring = -1;
  boolean active = true, building, failed;

  NativeUi(Activity activity, FlymeNavigation navigation) {
    this.a = activity;
    this.navigation = navigation;
  }

  static void show(Activity activity) {
    open(activity, "", "home");
  }

  static void showSession(Activity activity, String session, String screen) {
    if (session == null || session.isEmpty()) {
      toast("发送首条消息后即可查看本会话");
      return;
    }
    open(activity, session, screen);
  }

  static void open(Activity activity, String session, String screen) {
    FlymeNavigation nav = FlymeNavigation.find(activity, screen.equals("home"));
    if (activity == null || nav == null) {
      toast("请等待小溪页面就绪后再试");
      return;
    }
    if (current != null) {
      if (current.navigation == nav) return;
      current.close();
    }
    NativeUi ui = new NativeUi(activity, nav);
    current = ui;
    ui.sid = session;
    ui.settings = screen.equals("home");
    try {
      if (screen.equals("trajectory")) ui.trajectory(0, "");
      else if (screen.equals("context")) ui.context();
      else if (screen.equals("stats")) ui.statistics();
      else ui.home();
    } catch (Throwable error) {
      error(error);
      ui.dispose();
    }
  }

  static void settingsDestroyed(Activity activity) {
    ComposeBridge.routes.remove(activity);
    FlymeNavigation.destroy(activity);
    if (current != null && current.a == activity) current.detach();
  }

  void detach() {
    if (!a.isChangingConfigurations() || history.isEmpty()) {
      dispose();
      return;
    }
    if (content != null) content.savePosition();
    retained.put(Host.call(a, "getViewModelStore"), this);
    FilesUi.cancel(a);
    active = false;
    building = false;
    pageToken = null;
    content = null;
    navigation = null;
    a = null;
    if (current == this) current = null;
  }

  static void anchorReady(Activity activity, FlymeNavigation nav, boolean settings) {
    if (current != null || retained.isEmpty()) return;
    Object store = Host.call(activity, "getViewModelStore");
    NativeUi ui = retained.get(store);
    if (ui == null || ui.settings != settings) return;
    retained.remove(store);
    current = ui;
    ui.a = activity;
    ui.navigation = nav;
    ui.active = true;
    int top = ui.history.size() - 1;
    try {
      ui.rebuild(top, ui.history.get(top).rebuild);
    } catch (Throwable error) {
      error(error);
      ui.dispose();
    }
  }

  void dispose() {
    active = false;
    pageToken = null;
    FilesUi.cancel(a);
    history.clear();
    baseDrafts.clear();
    content = null;
    if (current == this) current = null;
  }

  static int dp(Context c, float n) {
    return Math.round(n * c.getResources().getDisplayMetrics().density);
  }

  static void toast(String message) {
    if (message == null || message.trim().isEmpty()) return;
    if (current != null && current.a == MainHook.resumedActivity.get()) {
      FlymeCompose.call("com.flyme.agentos.app.common.ui.components.toast.b", "b", message);
    } else {
      Toast.makeText(Host.app(), message, Toast.LENGTH_SHORT).show();
    }
  }

  static void error(Throwable e) {
    if (current != null && current.building) current.failed = true;
    Throwable cause = e;
    while (cause.getCause() != null) cause = cause.getCause();
    // Parser messages may quote the submitted value, including an entire JSON credential.
    if (cause instanceof NumberFormatException) {
      toast("请检查数值格式，数值不能为空");
      return;
    }
    if (cause instanceof JSONException || cause instanceof java.net.URISyntaxException) {
      toast(cause instanceof JSONException ? "请检查 JSON 格式" : "请检查服务地址");
      return;
    }
    if (!(cause instanceof IllegalArgumentException)) Xposed.log(e);
    String message = cause.getMessage();
    toast(
        "操作未完成："
            + (message == null || message.isEmpty() ? cause.getClass().getSimpleName() : message));
  }

  void work(Callable<?> task, Consumer<Object> done) {
    work(task, done, NativeUi::error);
  }

  void work(Callable<?> task, Consumer<Object> done, Consumer<Throwable> failed) {
    Object token = pageToken;
    Host.work(
        task,
        value -> {
          if (active && token == pageToken) done.accept(value);
        },
        error -> {
          if (active && token == pageToken) failed.accept(error);
        });
  }

  boolean showing(Block target) {
    return active && current == this && content == target;
  }

  void close() {
    if (!active) return;
    navigation.close();
    dispose();
  }

  boolean hideKeyboard() {
    WindowInsets insets = a.getWindow().getDecorView().getRootWindowInsets();
    if (insets == null || !insets.isVisible(WindowInsets.Type.ime())) return false;
    WindowInsetsController controller = a.getWindow().getInsetsController();
    if (controller == null) return false;
    controller.hide(WindowInsets.Type.ime());
    return true;
  }

  void back() {
    if (!active || building) return;
    hideKeyboard();
    int parent = history.size() - 2;
    if (parent < 0) close();
    else rebuild(parent, history.get(parent).rebuild);
  }

  void refresh(Runnable update) {
    if (active && !building) rebuild(history.size() - 1, update);
  }

  private void rebuild(int index, Runnable run) {
    restoring = index;
    String previous = sid;
    sid = history.get(index).session;
    try {
      run.run();
    } finally {
      if (!building) sid = previous;
      restoring = -1;
    }
  }

  void start(String name, Runnable rebuild) {
    int index = restoring < 0 ? history.size() : restoring;
    FlymePage page = restoring < 0 ? new FlymePage() : history.get(index);
    Block previous = content;
    if (previous != null) previous.savePosition();
    Block next = new Block(page);
    Object priorToken = pageToken;
    Object token = new Object();
    pageToken = token;
    content = next;
    building = true;
    failed = false;
    // Finish assembling controls before publishing a new target. Outgoing pages remain
    // independently renderable until the host's AnimatedContent transition has finished.
    Host.main.post(
        () -> {
          if (!active || pageToken != token) return;
          building = false;
          if (failed) {
            content = previous;
            if (previous == null) close();
            else {
              pageToken = priorToken;
              sid = previous.page.session;
            }
            return;
          }
          page.rebuild = rebuild;
          page.session = sid;
          while (history.size() > index) history.remove(history.size() - 1);
          history.add(page);
          Runnable back =
              () -> {
                if (showing(next) && !navigation.suspended && !building && !hideKeyboard()) back();
              };
          navigation.show(page, index + 1, c -> FlymeKit.screen(c, name, back, next), back);
        });
  }

  private Runnable guarded(Runnable action) {
    if (action == null) return null;
    Object token = pageToken;
    return () -> {
      if (active && !navigation.suspended && pageToken == token && !building) action.run();
    };
  }

  void section(String text) {
    boolean first = content.items.isEmpty();
    content.add(
        false,
        c -> {
          if (!first) FlymeKit.space(c, 16f);
          FlymeKit.section(c, text);
        });
  }

  Item note(String text) {
    return content.add(false, c -> FlymeKit.note(c, text));
  }

  Item row(String name, String subtitle, Runnable action) {
    Runnable click = guarded(action);
    return content.add(true, c -> FlymeKit.row(c, name, subtitle, click));
  }

  void button(String text, Runnable action) {
    actionRow(text, action);
  }

  Item destructive(String text, Runnable action) {
    Runnable click = guarded(action);
    return content.add(false, c -> FlymeForm.destructive(c, text, click));
  }

  Item primary(String text, Runnable action) {
    Runnable click = guarded(action);
    return content.add(false, c -> FlymeKit.button(c, text, click));
  }

  void command(String text, Runnable action) {
    Runnable click = guarded(action);
    content.add(false, c -> FlymeKit.command(c, text, click, false));
  }

  Item actionRow(String text, Runnable action) {
    Runnable click = guarded(action);
    return content.add(true, c -> FlymeKit.row(c, text, null, click));
  }

  Field field(String name, String value, boolean multiline) {
    return content.add(new Field(content, name, value, multiline));
  }

  Toggle toggle(String name, boolean checked, Consumer<Boolean> changed) {
    return content.add(new Toggle(content, name, checked, changed));
  }

  Choice choice(String name, String[] values, String selected) {
    return choice(name, values, selected, values);
  }

  Choice choice(String name, String[] values, String selected, String[] labels) {
    return content.add(new Choice(content, name, values, selected, labels));
  }

  String value(Field field) {
    return field.value.get();
  }

  void saved() {
    toast("已保存，下次请求生效");
    back();
  }

  void textPage(String name, String text) {
    start(name, () -> textPage(name, text));
    content.add(false, c -> FlymeChat.selectable(c, text));
    command(
        "复制全文",
        () -> {
          ((android.content.ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE))
              .setPrimaryClip(ClipData.newPlainText(name, text));
          toast("已复制");
        });
    button(
        "导出",
        () -> FilesUi.save(a, name + ".txt", "text/plain", text.getBytes(StandardCharsets.UTF_8)));
  }

  void home() {
    start("增强设置", this::home);
    section("模型与提示词");
    row("模型与生成", MainHook.profile().model, this::model);
    row("提示词与预设", "基础提示词、规则与生效预览", this::prompts);
    section("上下文与记忆");
    row("上下文管理", "消息、摘要与保留策略", () -> sessions(this::context));
    row("长期记忆与画像", "记忆、标签、表达风格", this::memories);
    section("语音、工具与自动化");
    row("语音与 TTS", "系统语音、自定义接口与 Vocu 角色", () -> new TtsUi(this).show());
    row("技能与工具", "Skill、MCP 与原生工具包", this::skills);
    row("定时任务", "原生任务、增强步骤与执行历史", () -> new AutomationUi(this).show());
    section("对话与统计");
    row("会话显示与统计", "思考、工具详情与输入框统计", this::display);
    row("轨迹与导出", "请求、工具、压缩与执行时间", () -> sessions(() -> trajectory(0, "")));
    note("小溪增强 " + MainHook.VERSION);
  }

  Choice thinkingFormat(String selected) {
    return choice(
        "思考参数格式",
        new String[] {
          "auto",
          "deepseek",
          "reasoning_effort",
          "thinking_type",
          "enable_thinking",
          "none",
          "native"
        },
        selected,
        new String[] {
          "自动识别",
          "DeepSeek",
          "reasoning_effort",
          "thinking_type",
          "enable_thinking",
          "不发送思考参数",
          "沿用小溪配置"
        });
  }

  Choice role(String selected) {
    return choice(
        "消息角色",
        new String[] {"user", "assistant", "system"},
        selected,
        new String[] {"用户", "助手", "系统"});
  }

  void model() {
    start("模型与生成", this::model);
    Profile p = MainHook.profile();
    section("模型服务");
    note(Json.address(p.endpoint));
    Toggle enabled = toggle("启用此 API 的增强", p.enabled, b -> {});
    Field model = field("模型 ID", p.model, false);
    section("思考与生成");
    Choice format = thinkingFormat(p.format);
    note("可在输入框中调整思考等级，下次请求生效。思考预算仅适用于 enable_thinking。");
    Field budget = field("思考预算（0 沿用）", String.valueOf(p.budget), false).input(Keyboard.INTEGER),
        window = field("上下文窗口（0 沿用）", String.valueOf(p.window), false).input(Keyboard.INTEGER),
        output = field("最大输出（0 沿用）", String.valueOf(p.output), false).input(Keyboard.INTEGER);
    Choice outfield =
        choice("输出字段", new String[] {"max_tokens", "max_completion_tokens"}, p.outputField);
    Field extra = field("扩展参数 JSON", p.extra, true);
    section("图片与读屏");
    VisionConfig vision = new VisionConfig();
    Runnable[] updateVision = {() -> {}};
    Toggle visionEnabled = toggle("覆盖原生读屏接口", vision.enabled, b -> updateVision[0].run());
    note("使用支持图片输入的模型理解截图和图片。截图与本地文字识别仍由小溪处理。");
    Toggle followChat = toggle("图片理解跟随聊天 BYOK", vision.followChat, b -> updateVision[0].run());
    Field visionEndpoint = field("独立视觉 API 地址", vision.endpoint, false).input(Keyboard.ADDRESS);
    Field visionModel = field("独立视觉模型 ID", vision.model, false);
    Field visionKey = field("独立视觉 API Key", vision.key, false).input(Keyboard.PASSWORD);
    Choice detail =
        choice(
            "图片细节",
            new String[] {"", "auto", "low", "high"},
            vision.detail,
            new String[] {"不指定", "自动", "低", "高"});
    Field visionOutput =
        field("视觉输出预算（0 沿用）", String.valueOf(vision.output), false).input(Keyboard.INTEGER);
    Field dimension =
        field("图片最长边（0 保留原图）", String.valueOf(vision.maxDimension), false).input(Keyboard.INTEGER);
    Field quality =
        field("缩放后 JPEG 质量（1–100）", String.valueOf(vision.quality), false).input(Keyboard.INTEGER);
    Field visionPrompt = field("视觉任务附加提示词", vision.prompt, true);
    updateVision[0] =
        () -> {
          boolean on = visionEnabled.isChecked(), follow = followChat.isChecked();
          followChat.setVisible(on);
          for (Field field : new Field[] {visionEndpoint, visionModel, visionKey})
            field.setVisible(on && !follow);
          detail.setVisible(on);
          for (Field field : new Field[] {visionOutput, dimension, quality, visionPrompt})
            field.setVisible(on);
        };
    updateVision[0].run();
    note(
        "当前已保存路由："
            + (vision.enabled
                ? (vision.followChat
                    ? "聊天 BYOK · " + Json.address(p.endpoint) + " · " + p.model
                    : "独立 BYOK · " + Json.address(vision.endpoint) + " · " + vision.model)
                : "原生 IMAGE_ANALYSIS"));
    primary(
        "保存",
        () -> {
          String json = value(extra).trim();
          if (!json.isEmpty()) Json.obj(json);
          int contextWindow = window.integer();
          int outputLimit = output.integer();
          int thinking = budget.integer();
          Profile.validateBudget(contextWindow, outputLimit, thinking);
          boolean override = visionEnabled.isChecked();
          int imageSize = override ? dimension.integer() : vision.maxDimension;
          int imageQuality = override ? quality.integer() : vision.quality;
          int imageOutput = override ? visionOutput.integer() : vision.output;
          if (override
              && (imageSize < 0 || imageOutput < 0 || imageQuality < 1 || imageQuality > 100))
            throw new IllegalArgumentException("图片尺寸和输出预算不能为负数，JPEG 质量范围为 1–100");
          if (visionEnabled.isChecked()
              && !followChat.isChecked()
              && (value(visionEndpoint).trim().isEmpty() || value(visionModel).trim().isEmpty()))
            throw new IllegalArgumentException("请填写独立视觉 API 地址和模型 ID");
          MainHook.prefs()
              .edit()
              .putBoolean("vision.enabled", visionEnabled.isChecked())
              .putBoolean("vision.followChat", followChat.isChecked())
              .putString("vision.endpoint", value(visionEndpoint).trim())
              .putString("vision.model", value(visionModel).trim())
              .putString("vision.key", value(visionKey).trim())
              .putString("vision.detail", detail.getSelectedItem().toString())
              .putString("vision.prompt", value(visionPrompt))
              .putInt("vision.output", imageOutput)
              .putInt("vision.maxDimension", imageSize)
              .putInt("vision.quality", imageQuality)
              .putBoolean(p.prefix + "enabled", enabled.isChecked())
              .putString(p.prefix + "model", value(model))
              .putString(p.prefix + "format", format.getSelectedItem().toString())
              .putInt(p.prefix + "budget", thinking)
              .putInt(p.prefix + "window", contextWindow)
              .putInt(p.prefix + "output", outputLimit)
              .putString(p.prefix + "outputField", outfield.getSelectedItem().toString())
              .putString(p.prefix + "extra", json)
              .apply();
          saved();
        });
  }

  void prompts() {
    start("提示词与预设", this::prompts);
    row("基础提示词", "主聊天设定", () -> base("main"));
    row("快捷语音追加提示词", "屏幕与语音场景", () -> base("voice"));
    row("会话预设", "选择会话单独配置", () -> sessions(this::selectPreset));
    row("预设应用前后预览", "查看片段与有效内容", () -> sessions(this::preview));
    button("新建预设", () -> presetEdit(UUID.randomUUID().toString()));
    button(
        "导入预设",
        () ->
            FilesUi.read(
                a,
                bytes -> {
                  JSONObject p = Json.obj(new String(bytes, StandardCharsets.UTF_8));
                  JSONArray list = p.optJSONArray("presets");
                  if (list == null) list = new JSONArray().put(p);
                  for (int i = 0; i < list.length(); i++) {
                    JSONObject x = list.optJSONObject(i);
                    PromptEngine.apply(new JSONArray(), x.optJSONArray("rules"));
                    Store.save("preset", x.optString("id", UUID.randomUUID().toString()), x);
                  }
                  refresh(this::prompts);
                }));
    button(
        "导出全部预设",
        () ->
            FilesUi.save(
                a,
                "xiaoxi-presets.json",
                "application/json",
                Json.pretty(Json.o("presets", Store.list("preset")))
                    .getBytes(StandardCharsets.UTF_8)));
    JSONArray presets = Store.list("preset");
    for (int i = 0; i < presets.length(); i++) {
      JSONObject item = presets.optJSONObject(i);
      row(
          item.optString("name", "未命名"),
          item.optString("description"),
          () -> presetEdit(item.optString("id")));
    }
  }

  String asset(String name) {
    try (InputStream in = a.getAssets().open("prompts/" + name);
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      byte[] b = new byte[8192];
      int n;
      while ((n = in.read(b)) != -1) out.write(b, 0, n);
      return out.toString("UTF-8");
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  static final class BaseDraft {
    boolean enabled;
    String text, addition = "";

    BaseDraft(JSONObject data, String original) {
      enabled = data.optBoolean("enabled");
      text = data.optString("text", original);
    }
  }

  void base(String target) {
    start(target.equals("main") ? "基础提示词" : "快捷语音提示词", () -> base(target));
    String original =
        asset(target.equals("main") ? "phone-system.md" : "quickvoice-screen-addon.md");
    BaseDraft draft =
        baseDrafts.computeIfAbsent(target, key -> new BaseDraft(Store.get("base", key), original));
    Toggle enabled = toggle("使用自定义内容", draft.enabled, b -> draft.enabled = b);
    Field text = field("提示词", draft.text, true);
    text.changed = value -> draft.text = value;
    note("追加会直接合并到上方提示词中，可继续编辑。点击保存后，下次请求生效。");
    Field addition = field("追加内容", draft.addition, true);
    addition.changed = value -> draft.addition = value;
    for (boolean prepend : new boolean[] {true, false}) {
      command(
          prepend ? "前置追加到基础提示词" : "后置追加到基础提示词",
          () -> {
            String extra = value(addition);
            if (extra.isEmpty()) return;
            String existing = value(text);
            text.setText(
                existing.isEmpty()
                    ? extra
                    : prepend ? extra + "\n\n" + existing : existing + "\n\n" + extra);
            enabled.setChecked(true);
            addition.setText("");
            toast("已合并到提示词，保存后生效");
          });
    }
    button("查看原文", () -> textPage("原始提示词", original));
    button(
        "从文件导入",
        () ->
            FilesUi.read(
                a,
                b -> {
                  text.setText(new String(b, StandardCharsets.UTF_8));
                  enabled.setChecked(true);
                }));
    command("恢复原文", () -> text.setText(original));
    primary(
        "保存",
        () -> {
          Store.save("base", target, Json.o("enabled", enabled.isChecked(), "text", value(text)));
          baseDrafts.remove(target);
          saved();
        });
  }

  void editText(String name, String text, Consumer<String> save) {
    start(name, () -> editText(name, text, save));
    Field e = field(name, text, true);
    // Saving a Skill imports an archive asynchronously. Only leave on a successful result.
    primary("保存", () -> save.accept(value(e)));
  }

  void presetEdit(String id) {
    JSONObject data = Store.get("preset", id);
    start("编辑预设", () -> presetEdit(id));
    Field name = field("名称", data.optString("name", "新预设"), false),
        desc = field("说明", data.optString("description"), false);
    Choice target =
        choice(
            "应用位置",
            new String[] {"完整系统提示词", "仅基础提示词"},
            data.optString("target", "assembled").equals("base") ? "仅基础提示词" : "完整系统提示词");
    note(
        "完整系统提示词：前置追加在所有内容之前，后置追加在记忆、摘要与技能之后。仅基础提示词：只修改基础设定。旧预设保留原来的应用位置。\n"
            + "规则自上而下执行，每条处理上一条的结果；后执行的前置追加会放在更前面。");
    JSONArray rules =
        data.optJSONArray("rules") == null ? new JSONArray() : data.optJSONArray("rules");
    Supplier<JSONObject> draft =
        () ->
            Json.o(
                "name",
                value(name),
                "description",
                value(desc),
                "target",
                target.getSelectedItemPosition() == 0 ? "assembled" : "base",
                "rules",
                rules);
    section("预设规则");
    for (int i = 0; i < rules.length(); i++) {
      final int index = i;
      JSONObject rule = rules.optJSONObject(i);
      row(
          (i + 1)
              + ". "
              + ruleLabel(rule.optString("kind"))
              + (rule.optBoolean("enabled", true) ? "" : "（已停用）"),
          rule.optString("text", rule.optString("pattern")),
          () -> ruleEdit(id, draft.get(), index, "append"));
    }
    for (String operation : new String[] {"prepend", "append"}) {
      button(ruleLabel(operation), () -> ruleEdit(id, draft.get(), rules.length(), operation));
    }
    button("添加其他规则", () -> ruleEdit(id, draft.get(), rules.length(), "append"));
    primary(
        "保存预设",
        () -> {
          Store.save("preset", id, draft.get());
          saved();
        });
    command(
        "设为全局默认",
        () -> {
          Store.save("preset", id, draft.get());
          MainHook.prefs().edit().putString("defaultPreset", id).apply();
          toast("已设为默认");
        });
    button(
        "复制预设",
        () -> {
          String copy = UUID.randomUUID().toString();
          Store.save("preset", copy, Json.put(draft.get(), "name", value(name) + " 副本"));
          presetEdit(copy);
        });
    button(
        "导出预设",
        () -> {
          FilesUi.save(
              a,
              "prompt-preset.json",
              "application/json",
              Json.pretty(Json.put(draft.get(), "id", id)).getBytes(StandardCharsets.UTF_8));
        });
    if (data.length() > 0)
      destructive(
          "删除预设",
          () -> {
            Store.delete("preset", id);
            back();
          });
  }

  static final String[] RULE_CODES = {
    "prepend", "append", "insert_before", "insert", "replace", "remove", "substitute", "literal"
  };
  static final String[] RULE_LABELS = {
    "前置追加", "后置追加", "指定片段前插入", "指定片段后插入", "整体替换", "删除指定片段", "正则替换", "普通文本替换"
  };

  static String ruleLabel(String kind) {
    int index = Arrays.asList(RULE_CODES).indexOf(kind);
    return index < 0 ? kind : RULE_LABELS[index];
  }

  void ruleEdit(String id, JSONObject preset, int index, String initialKind) {
    JSONArray rules = preset.optJSONArray("rules");
    JSONObject rule =
        index < rules.length()
            ? rules.optJSONObject(index)
            : Json.o("kind", initialKind, "enabled", true);
    start("预设规则", () -> ruleEdit(id, preset, index, initialKind));
    Toggle enabled = toggle("启用此规则", rule.optBoolean("enabled", true), b -> {});
    Choice kind = choice("追加 / 修改方式", RULE_LABELS, ruleLabel(rule.optString("kind")));
    note("前置追加：你的内容 → 原提示词；后置追加：原提示词 → 你的内容。\n插入按片段 ID 或章节标题匹配；未找到位置时放到末尾。文本按原文保存，不解析花括号变量。");
    Field text = field("文本", rule.optString("text"), true),
        after = field("目标片段 ID / 章节标题", rule.optString("after"), false),
        sections =
            field(
                "限定片段（逗号分隔）",
                rule.optJSONArray("sections") == null
                    ? ""
                    : String.join(",", Json.strings(rule.optJSONArray("sections"))),
                false),
        pattern = field("匹配文本 / 正则", rule.optString("pattern"), false),
        replacement = field("替换为", rule.optString("replacement"), true),
        flags = field("正则标志", rule.optString("flags", "g"), false);
    Runnable updateFields =
        () -> {
          String op = RULE_CODES[kind.getSelectedItemPosition()];
          text.setVisible(
              Arrays.asList("prepend", "append", "insert", "insert_before", "replace")
                  .contains(op));
          after.setVisible(op.startsWith("insert"));
          sections.setVisible(op.equals("remove") || op.equals("substitute"));
          boolean substitute = op.equals("substitute") || op.equals("literal");
          pattern.setVisible(substitute);
          replacement.setVisible(substitute);
          flags.setVisible(op.equals("substitute"));
        };
    kind.onChange(updateFields);
    updateFields.run();
    primary(
        "保存规则和预设",
        () -> {
          JSONObject next =
              Json.o(
                  "kind",
                  RULE_CODES[kind.getSelectedItemPosition()],
                  "enabled",
                  enabled.isChecked(),
                  "text",
                  value(text),
                  "after",
                  value(after),
                  "sections",
                  new JSONArray(
                      value(sections).isEmpty()
                          ? Collections.emptyList()
                          : Arrays.asList(value(sections).split(","))),
                  "pattern",
                  value(pattern),
                  "replacement",
                  value(replacement),
                  "flags",
                  value(flags));
          JSONArray updated = new JSONArray();
          for (int i = 0; i < rules.length(); i++) updated.put(i == index ? next : rules.opt(i));
          if (index == rules.length()) updated.put(next);
          PromptEngine.apply(PromptEngine.sections("预览"), updated);
          Store.save("preset", id, Json.put(preset, "rules", updated));
          saved();
        });
    if (index < rules.length()) {
      if (index + 1 < rules.length())
        command(
            "下移",
            () -> {
              JSONArray updated = new JSONArray();
              for (int i = 0; i < rules.length(); i++)
                updated.put(
                    i == index && index + 1 < rules.length()
                        ? rules.opt(index + 1)
                        : i == index + 1 ? rules.opt(index) : rules.opt(i));
              Store.save("preset", id, Json.put(preset, "rules", updated));
              back();
            });
      if (index > 0)
        command(
            "上移",
            () -> {
              JSONArray updated = new JSONArray();
              for (int i = 0; i < rules.length(); i++)
                updated.put(
                    i == index - 1
                        ? rules.opt(index)
                        : i == index && index > 0 ? rules.opt(index - 1) : rules.opt(i));
              Store.save("preset", id, Json.put(preset, "rules", updated));
              back();
            });
      destructive(
          "删除规则",
          () -> {
            JSONArray updated = new JSONArray();
            for (int i = 0; i < rules.length(); i++) if (i != index) updated.put(rules.opt(i));
            Store.save("preset", id, Json.put(preset, "rules", updated));
            back();
          });
    }
  }

  // The native conversation list uses the metadata title. Older database entries
  // may have no metadata or a timestamp recorded in seconds.
  static String[] sessionLabels(JSONObject row, String activeSession) {
    String title = "";
    String metadata = row.optString("metadata", "");
    if (metadata.startsWith("{")) {
      try {
        JSONObject info = new JSONObject(metadata);
        if (!info.isNull("title")) title = info.optString("title").trim();
      } catch (JSONException ignored) {
        // Legacy sessions still have a usable date and a stable identifier.
      }
    }
    long time = row.optLong("last_active_at");
    if (time > 0 && time < 10000000000L) time *= 1000;
    String when =
        time > 0 ? android.text.format.DateFormat.format("yyyy/MM/dd HH:mm", time).toString() : "";
    String id = row.optString("session_id");
    String count = row.optInt("message_count") + " 条消息";
    if (title.isEmpty()) {
      title = when.isEmpty() ? "未命名会话" : when;
      when = id.substring(0, Math.min(id.length(), 8));
    }
    if (id.equals(activeSession)) count = "当前会话 · " + count;
    return new String[] {title, when.isEmpty() ? count : count + " · " + when};
  }

  void sessions(Runnable selected) {
    start("选择会话", () -> sessions(selected));
    String activeSession = Host.currentSession();
    Item loading = note("正在读取小溪会话…");
    Block target = content;
    work(
        Host::sessions,
        result -> {
          loading.setVisible(false);
          resultList(
              target,
              "还没有会话",
              (JSONArray) result,
              "session_id",
              row -> sessionLabels(row, activeSession),
              row -> {
                sid = row.optString("session_id");
                selected.run();
              });
        },
        error -> {
          loading.setVisible(false);
          note("会话读取失败");
          command("重试", () -> refresh(() -> sessions(selected)));
        });
  }

  void resultList(
      Block target,
      String empty,
      JSONArray rows,
      String idField,
      Function<JSONObject, String[]> labels,
      Consumer<JSONObject> selected) {
    if (!showing(target)) return;
    Object token = pageToken;
    target.replace(
        empty,
        rows.length(),
        index -> {
          JSONObject row = rows.optJSONObject(index);
          return row == null || row.isNull(idField) ? null : row.optString(idField);
        },
        index -> {
          JSONObject row = rows.optJSONObject(index);
          return row == null ? null : labels.apply(row);
        },
        index -> {
          JSONObject row = rows.optJSONObject(index);
          if (row != null
              && showing(target)
              && pageToken == token
              && !navigation.suspended
              && !building) selected.accept(row);
        });
  }

  void selectPreset() {
    start("会话预设", this::selectPreset);
    note(sid);
    row(
        "跟随全局默认",
        "",
        () -> {
          JSONObject settings = Store.settings(sid);
          settings.remove("preset");
          Store.save("session", sid, settings);
          saved();
        });
    row(
        "原始提示词",
        "不使用预设规则",
        () -> {
          Store.setting(sid, "preset", "");
          saved();
        });
    JSONArray list = Store.list("preset");
    for (int i = 0; i < list.length(); i++) {
      JSONObject p = list.optJSONObject(i);
      row(
          p.optString("name"),
          p.optString("description"),
          () -> {
            Store.setting(sid, "preset", p.optString("id"));
            Store.event(sid, "prompt.selected", p);
            saved();
          });
    }
  }

  void preview() {
    start("提示词生效预览", this::preview);
    JSONObject p = PromptEngine.preset(sid);
    String original = Store.get("baseSnapshot", sid).optString("text", asset("phone-system.md"));
    JSONArray parts =
        p.optString("target", "base").equals("assembled")
            ? Store.get("promptSource", sid).optJSONArray("segments")
            : PromptEngine.sections(original);
    if (parts == null) {
      note("这个会话尚未采集到合并后的 Prompt，请发送一条消息后再查看。");
      return;
    }
    String
        before =
            p.optString("target", "base").equals("assembled")
                ? Store.get("promptSource", sid).optString("rendered", PromptEngine.render(parts))
                : original,
        after =
            p.optString("target", "base").equals("base")
                ? PromptEngine.base(sid, original)
                : PromptEngine.render(
                    PromptEngine.applyPrompt(parts, before, p.optJSONArray("rules")));
    note(
        "修改前约 "
            + PromptEngine.estimate(before)
            + " tokens · 修改后约 "
            + PromptEngine.estimate(after)
            + " tokens");
    row("修改前", "原始片段", () -> textPage("修改前", before));
    row("修改后", "下一次组装使用的规则结果", () -> textPage("修改后", after));
    row("逐行差异", "+ 新增，− 删除", () -> textPage("提示词差异", diff(before, after)));
    row("片段与来源", "", () -> textPage("Prompt 片段", Json.pretty(parts)));
    row(
        "最后一次实际请求",
        "",
        () ->
            textPage(
                "实际请求",
                Json.pretty(Trace.stats(sid).optJSONObject("latest").optJSONObject("request"))));
  }

  void context() {
    start("上下文管理", this::context);
    String session = sid;
    note(session);
    row("会话预设", "为这个会话选择 Prompt", this::selectPreset);
    row(
        "有效上下文预览",
        "最近一次组装的消息与基础提示词",
        () -> textPage("有效上下文", Json.pretty(Store.get("contextEffective", session))));
    row("摘要与保留策略", "", this::summary);
    button("追加上下文", this::addContext);
    row("追加消息管理", "修改、删除或调整顺序", this::additions);
    row("原始上下文快照", "", () -> textPage("原始上下文", Json.pretty(Store.get("contextSource", session))));
    button(
        "导出会话修改",
        () ->
            FilesUi.save(
                a,
                "context-overrides.json",
                "application/json",
                Json.pretty(Store.settings(session)).getBytes(StandardCharsets.UTF_8)));
    button(
        "导入会话修改",
        () ->
            FilesUi.read(
                a,
                bytes -> {
                  Store.save(
                      "session",
                      session,
                      Json.put(
                          Json.obj(new String(bytes, StandardCharsets.UTF_8)), "rebuild", true));
                  refresh(this::context);
                }));
    destructive(
        "恢复全部上下文修改",
        () -> {
          JSONObject s = Store.settings(session);
          s.remove("edits");
          s.remove("additions");
          s.remove("summary");
          Json.put(s, "rebuild", true);
          Store.save("session", session, s);
          toast("已恢复");
        });
    Block target = content;
    work(
        () -> Host.messages(session),
        result ->
            resultList(
                target,
                "暂无消息",
                (JSONArray) result,
                "id",
                row ->
                    new String[] {
                      row.optString("role") + " · " + row.optLong("id"), row.optString("content")
                    },
                this::messageEdit));
  }

  void messageEdit(JSONObject r) {
    String id = r.optString("message_id");
    if (id.isEmpty() || id.equals("null")) id = String.valueOf(r.optLong("timestamp"));
    final String messageId = id;
    JSONObject s = Store.settings(sid), edit = new JSONObject();
    JSONArray edits = s.optJSONArray("edits");
    for (int i = 0; edits != null && i < edits.length(); i++)
      if (edits.optJSONObject(i).optString("messageId").equals(id)) edit = edits.optJSONObject(i);
    final JSONObject initial = edit;
    start("编辑上下文消息", () -> messageEdit(r));
    Toggle excluded = toggle("从模型上下文排除此条及其工具组", initial.optBoolean("exclude"), b -> {});
    Toggle pinned = toggle("固定到系统上下文", initial.optBoolean("pinned"), b -> {});
    Field text = field("内容", initial.optString("content", r.optString("content")), true);
    row("原始消息与工具记录", "", () -> textPage("原始消息", Json.pretty(r)));
    primary(
        "保存上下文修改",
        () -> {
          ContextEditor.edit(
              sid,
              messageId,
              value(text),
              excluded.isChecked(),
              pinned.isChecked(),
              r.optString("role"));
          saved();
        });
    destructive(
        "恢复此条",
        () -> {
          JSONArray next = new JSONArray();
          JSONArray old = Store.settings(sid).optJSONArray("edits");
          for (int i = 0; old != null && i < old.length(); i++)
            if (!old.optJSONObject(i).optString("messageId").equals(messageId))
              next.put(old.opt(i));
          Store.setting(sid, "edits", next);
          Store.setting(sid, "rebuild", true);
          saved();
        });
  }

  void addContext() {
    start("追加上下文", this::addContext);
    Choice role = role("user");
    Field text = field("内容", "", true);
    primary(
        "保存",
        () -> {
          JSONObject s = Store.settings(sid);
          JSONArray list = s.optJSONArray("additions");
          if (list == null) list = new JSONArray();
          list.put(Json.o("role", role.getSelectedItem(), "content", value(text)));
          Store.setting(sid, "additions", list);
          Store.event(
              sid,
              "context.append",
              Json.o("role", role.getSelectedItem(), "content", value(text)));
          saved();
        });
  }

  void summary() {
    start("摘要与保留策略", this::summary);
    JSONObject s = Store.settings(sid);
    Field keep =
        field("保留最近多少轮（0 全部）", String.valueOf(s.optInt("keepTurns")), false)
            .input(Keyboard.INTEGER);
    toggle("禁用自动压缩", s.optBoolean("noCompression"), b -> Store.setting(sid, "noCompression", b));
    Field summary = field("自定义摘要", s.optString("summary"), true);
    row(
        "查看原生摘要快照",
        "",
        () ->
            work(
                () ->
                    Host.query(
                        "agentos_memory.db",
                        "SELECT * FROM session_context_summaries WHERE session_id=?",
                        sid),
                x -> textPage("摘要快照", Json.pretty(x))));
    primary(
        "保存策略与摘要",
        () -> {
          Store.setting(sid, "keepTurns", keep.integer());
          Store.setting(sid, "summary", value(summary));
          saved();
        });
    destructive(
        "清除旧摘要并从消息重建",
        () -> {
          JSONObject settings = Store.settings(sid);
          settings.remove("summary");
          Json.put(settings, "rebuild", true);
          Store.save("session", sid, settings);
          Store.event(sid, "context.rebuild", new JSONObject());
          saved();
        });
  }

  void memories() {
    start("长期记忆与画像", this::memories);
    row("用户画像与表达风格", "", this::profiles);
    button("新增记忆", () -> memory(new JSONObject()));
    button(
        "导入记忆 JSON",
        () ->
            FilesUi.read(
                a,
                b ->
                    work(
                        () -> {
                          JSONArray rows = Json.arr(new String(b, StandardCharsets.UTF_8));
                          for (int i = 0; i < rows.length(); i++) {
                            JSONObject r = rows.optJSONObject(i);
                            Capabilities.memorySave(
                                "",
                                r.optString("title"),
                                r.optString("content"),
                                r.optString("tags"));
                          }
                          return "导入完成";
                        },
                        x -> {
                          toast(x.toString());
                          refresh(this::memories);
                        })));
    button(
        "导出全部记忆",
        () ->
            work(
                () ->
                    Host.query(
                        "agentos_memory.db",
                        "SELECT id,title,content,tags,source,timestamp,metadata FROM"
                            + " memory_fragments ORDER BY timestamp DESC"),
                x ->
                    FilesUi.save(
                        a,
                        "xiaoxi-memories.json",
                        "application/json",
                        Json.pretty(x).getBytes(StandardCharsets.UTF_8))));
    Field search = field("搜索记忆", "", false);
    command("搜索", () -> memoryList(value(search)));
    memoryList(value(search));
  }

  void memoryList(String term) {
    Block target = content;
    work(
        () ->
            Host.query(
                "agentos_memory.db",
                "SELECT id,title,content,tags,source,timestamp,metadata FROM memory_fragments WHERE"
                    + " content LIKE ? OR title LIKE ? ORDER BY timestamp DESC LIMIT 200",
                "%" + term + "%",
                "%" + term + "%"),
        result ->
            resultList(
                target,
                "没有找到匹配的记忆",
                (JSONArray) result,
                "id",
                row -> new String[] {row.optString("title"), row.optString("content")},
                this::memory));
  }

  void memory(JSONObject data) {
    start("编辑记忆", () -> memory(data));
    Field title = field("标题", data.optString("title"), false),
        text = field("内容", data.optString("content"), true),
        tags = field("标签（逗号分隔）", data.optString("tags"), false);
    note("来源：" + data.optString("source", "user"));
    primary(
        "保存记忆",
        () ->
            work(
                () ->
                    Capabilities.memorySave(
                        data.optString("id"), value(title), value(text), value(tags)),
                x -> {
                  toast("记忆与索引已更新");
                  back();
                }));
    if (data.has("id"))
      destructive(
          "删除记忆",
          () ->
              work(
                  () -> Capabilities.memoryDelete(data.optString("id")),
                  x -> {
                    toast("已删除");
                    back();
                  }));
  }

  void profiles() {
    start("画像与表达风格", this::profiles);
    Block target = content;
    work(
        () ->
            Host.query(
                "agentos_profile.db", "SELECT * FROM profile_attributes ORDER BY updated_at DESC"),
        result ->
            resultList(
                target,
                "暂无用户画像",
                (JSONArray) result,
                "attribute_id",
                row ->
                    new String[] {
                      row.optString("category") + " · " + row.optString("key"),
                      row.optString("value_json")
                    },
                row -> profileEdit("profile_attributes", "attribute_id", row)));
    row("表达风格", "语气、详细程度与称呼方式", this::styles);
  }

  void styles() {
    start("表达风格", this::styles);
    Block target = content;
    work(
        () -> Host.query("agentos_profile.db", "SELECT * FROM speech_styles"),
        result ->
            resultList(
                target,
                "暂无表达风格",
                (JSONArray) result,
                "style_id",
                row -> new String[] {row.optString("name"), row.optString("tone")},
                row -> profileEdit("speech_styles", "style_id", row)));
  }

  void profileEdit(String table, String idKey, JSONObject data) {
    start("编辑画像", () -> profileEdit(table, idKey, data));
    Map<String, Field> fields = new LinkedHashMap<>();
    String[] names =
        table.equals("speech_styles")
            ? new String[] {
              "name",
              "tone",
              "verbosity",
              "formality",
              "initiative",
              "address_mode",
              "voice_mode",
              "constraints_json"
            }
            : new String[] {"category", "key", "value_json", "confidence", "status"};
    for (String name : names)
      fields.put(name, field(name, data.optString(name), name.endsWith("json")));
    primary(
        "保存",
        () ->
            work(
                () -> {
                  JSONObject changed = Json.obj(data.toString());
                  for (String name : names) Json.put(changed, name, value(fields.get(name)));
                  Object result = Capabilities.profileSave(table, changed);
                  return "已保存";
                },
                x -> {
                  toast(x.toString());
                  back();
                }));
  }

  void skills() {
    start("技能与工具", this::skills);
    row("原生工具包市场", "进入小溪已有的工具管理", () -> nativeRoute("工具箱"));
    row("MCP 连接器", "原生安装与工具配置", this::mcp);
    button(
        "导入 ZIP（可多选）",
        () ->
            FilesUi.pick(
                a,
                "*/*",
                true,
                uris ->
                    work(
                        () -> {
                          StringBuilder result = new StringBuilder();
                          for (android.net.Uri uri : uris)
                            result
                                .append(
                                    Capabilities.importSkill(FilesUi.name(uri), FilesUi.bytes(uri)))
                                .append('\n');
                          return result.toString();
                        },
                        x -> textPage("导入结果", x.toString()))));
    button(
        "从文件夹导入",
        () ->
            FilesUi.tree(
                a,
                bytes ->
                    work(
                        () -> Capabilities.importSkill("folder.zip", bytes),
                        x -> textPage("导入结果", x.toString()))));
    button(
        "导入 SKILL.md",
        () ->
            FilesUi.read(
                a,
                bytes ->
                    work(
                        () ->
                            Capabilities.importSkill(
                                "skill.zip",
                                FilesUi.zip(null, Collections.singletonMap("SKILL.md", bytes))),
                        x -> textPage("导入结果", x.toString()))));
    button("新建 Skill", this::skillCreate);
    Block target = content;
    work(
        Capabilities::skills,
        result ->
            resultList(
                target,
                "暂无已安装 Skill",
                (JSONArray) result,
                "skillId",
                row ->
                    new String[] {
                      row.optString("skillId"),
                      row.optString("origin") + " · " + (row.optBoolean("enabled") ? "已启用" : "已停用")
                    },
                this::skill));
  }

  void nativeRoute(String title) {
    Object callback = ComposeBridge.route(a, title);
    if (callback == null) {
      toast("请先进入小溪原生设置，让该入口完成加载");
      return;
    }
    navigation.openToolkit(callback);
  }

  void skillCreate() {
    start("新建 Skill", this::skillCreate);
    Field name = field("Skill ID", "my-skill", false),
        doc =
            field("SKILL.md", "---\nname: my-skill\ndescription: 描述用途与触发场景\n---\n\n# 使用说明\n", true);
    primary(
        "安装",
        () ->
            work(
                () ->
                    Capabilities.importSkill(
                        value(name) + ".zip",
                        FilesUi.zip(
                            null,
                            Collections.singletonMap(
                                "SKILL.md", value(doc).getBytes(StandardCharsets.UTF_8)))),
                x -> textPage("安装结果", x.toString())));
  }

  void skill(JSONObject info) {
    String id = info.optString("skillId");
    File dir = Capabilities.skillDir(id);
    start(id, () -> skill(info));
    note(info.optString("origin") + " · " + info.optString("version"));
    toggle(
        "启用",
        (Boolean) Host.call(Host.services.get("enabled"), "c", id),
        on ->
            work(
                () -> {
                  Capabilities.enable(id, on);
                  return "已更新";
                },
                x -> toast(x.toString())));
    row(
        "编辑 SKILL.md",
        "说明、触发示例、元数据与依赖",
        () ->
            work(
                () ->
                    new String(
                        java.nio.file.Files.readAllBytes(new File(dir, "SKILL.md").toPath()),
                        StandardCharsets.UTF_8),
                x ->
                    editText(
                        "SKILL.md",
                        x.toString(),
                        text ->
                            work(
                                () ->
                                    Capabilities.importSkill(
                                        id + ".zip",
                                        FilesUi.zip(
                                            dir,
                                            Collections.singletonMap(
                                                "SKILL.md",
                                                text.getBytes(StandardCharsets.UTF_8)))),
                                result -> refresh(() -> textPage("更新结果", result.toString()))))));
    row("文件与脚本", "", () -> skillFiles(dir, dir));
    row("安装与依赖状态", "", () -> dependency(id, info));
    button("复制为自定义 Skill", () -> skillCopy(id, dir));
    button(
        "导出 ZIP",
        () ->
            work(
                () -> FilesUi.zip(dir, Collections.emptyMap()),
                x -> FilesUi.save(a, id + ".zip", "application/zip", (byte[]) x)));
    destructive(
        "卸载",
        () ->
            work(
                () -> {
                  return Host.await(Host.services.get("uninstaller"), "a", id, "user_requested");
                },
                x -> {
                  toast(x.toString());
                  back();
                }));
  }

  void skillFiles(File rootDir, File dir) {
    start(dir.getName(), () -> skillFiles(rootDir, dir));
    button("新建文件或脚本", () -> newSkillFile(rootDir, dir));
    button(
        "导入文件",
        () ->
            FilesUi.pick(
                a,
                "*/*",
                true,
                uris ->
                    work(
                        () -> {
                          Map<String, byte[]> changes = new LinkedHashMap<>();
                          for (android.net.Uri uri : uris) {
                            String path =
                                rootDir
                                    .toPath()
                                    .relativize(new File(dir, FilesUi.name(uri)).toPath())
                                    .toString()
                                    .replace('\\', '/');
                            changes.put(path, FilesUi.bytes(uri));
                          }
                          return Capabilities.importSkill(
                              rootDir.getName() + ".zip", FilesUi.zip(rootDir, changes));
                        },
                        x -> textPage("更新结果", x.toString()))));
    File[] files = dir.listFiles();
    if (files == null) return;
    for (File file : files) {
      row(
          file.getName(),
          file.isDirectory() ? "文件夹" : file.length() + " bytes",
          () -> {
            if (file.isDirectory()) skillFiles(rootDir, file);
            else
              work(
                  () ->
                      new String(
                          java.nio.file.Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8),
                  x ->
                      editText(
                          file.getName(),
                          x.toString(),
                          text ->
                              work(
                                  () -> {
                                    String path =
                                        rootDir
                                            .toPath()
                                            .relativize(file.toPath())
                                            .toString()
                                            .replace('\\', '/');
                                    return Capabilities.importSkill(
                                        rootDir.getName() + ".zip",
                                        FilesUi.zip(
                                            rootDir,
                                            Collections.singletonMap(
                                                path, text.getBytes(StandardCharsets.UTF_8))));
                                  },
                                  result -> refresh(() -> textPage("更新结果", result.toString())))));
          });
    }
  }

  void mcp() {
    new McpUi(this).show();
  }

  void display() {
    start("会话显示与统计", this::display);
    toggle(
        "输入框上方显示统计",
        MainHook.prefs().getBoolean("stats", true),
        b -> MainHook.prefs().edit().putBoolean("stats", b).apply());
    toggle(
        "展开详细思考与工具调用",
        MainHook.prefs().getBoolean("details", true),
        b -> MainHook.prefs().edit().putBoolean("details", b).apply());
    note("统计条可打开用量详情、轨迹和上下文。≈ 表示估算，— 表示服务端未返回。重新进入会话后生效。");
    row("会话统计", "", () -> sessions(this::statistics));
  }

  void statistics() {
    start("会话统计", this::statistics);
    JSONObject stats = Trace.stats(sid);
    JSONObject last = stats.optJSONObject("latest");
    row("当前请求", Trace.compact(sid, last), null);
    row(
        "会话累计",
        "输入 "
            + Trace.count(stats, "input")
            + " · 输出 "
            + Trace.count(stats, "output")
            + " · 请求 "
            + stats.optInt("requests"),
        null);
    row(
        "首 Token 延迟",
        last.optLong("first") > 0
            ? (last.optLong("first") - last.optLong("start")) + " ms"
            : "未取得流式首 Token",
        null);
    row("分轮统计", "", () -> textPage("各轮用量", Json.pretty(stats.optJSONArray("byTurn"))));
    note(
        "输入用量已返回 "
            + stats.optInt("usageReports")
            + " / "
            + stats.optInt("requests")
            + " 次；输出用量已返回 "
            + stats.optInt("outputReports")
            + " 次；缓存用量已返回 "
            + stats.optInt("cacheReports")
            + " 次。累计数值只包含已上报请求。");
    row("统计明细", "", () -> textPage("用量明细", Json.pretty(stats)));
    row("上下文组成", "", () -> textPage("上下文组成", Json.pretty(Store.get("window", sid))));
    row("轨迹", "", () -> trajectory(0, ""));
    row("上下文管理", "", this::context);
  }

  void trajectory(int offset, String filter) {
    start("会话轨迹", () -> trajectory(offset, filter));
    Field search = field("搜索类型、工具或内容", filter, false);
    command("筛选", () -> refresh(() -> trajectory(0, value(search))));
    JSONArray events = Store.events(sid, 50, offset, filter);
    if (events.length() > 0) content.add(false, c -> TimelineView.show(c, events));
    else note(filter.isEmpty() ? "暂无轨迹记录" : "没有匹配的轨迹");
    for (int i = 0; i < events.length(); i++) {
      JSONObject e = events.optJSONObject(i), d = e.optJSONObject("data");
      String hint =
          android.text.format.DateFormat.format("HH:mm:ss", e.optLong("time")).toString()
              + " · "
              + d.optString("status");
      if (d.has("turn")) hint += " · 第 " + d.optInt("turn") + " 轮 / 第 " + d.optInt("step") + " 步";
      row(e.optString("kind"), hint, () -> eventDetail(e));
    }
    if (events.length() == 50) button("更早记录", () -> trajectory(offset + 50, filter));
    button(
        "导出完整轨迹",
        () ->
            FilesUi.save(
                a,
                "xiaoxi-trajectory.json",
                "application/json",
                Json.pretty(Store.events(sid, Integer.MAX_VALUE, 0, ""))
                    .getBytes(StandardCharsets.UTF_8)));
    button(
        "查看原生历史轨迹",
        () ->
            work(
                () ->
                    Host.query(
                        "agentos_telemetry.db",
                        "SELECT * FROM telemetry_events WHERE session_id=? ORDER BY start_unix_ms"
                            + " DESC LIMIT 200",
                        sid),
                x -> textPage("原生轨迹", Json.pretty(x))));
  }

  void eventDetail(JSONObject event) {
    start(event.optString("kind"), () -> eventDetail(event));
    JSONObject d = event.optJSONObject("data");
    if (d.has("thinking"))
      row(
          "思考内容",
          d.optString("thinking").isEmpty() ? "未返回思考内容" : "点击展开全文",
          () -> textPage("思考内容", d.optString("thinking")));
    if (d.has("content")) row("模型回复", "", () -> textPage("模型回复", d.optString("content")));
    if (d.has("request"))
      row("实际请求与 Prompt", "", () -> textPage("请求", Json.pretty(d.optJSONObject("request"))));
    if (d.has("tools"))
      row("工具调用", "", () -> textPage("工具调用", Json.pretty(d.optJSONArray("tools"))));
    row("完整事件", "时间、状态、参数与用量", () -> textPage("事件详情", Json.pretty(event)));
  }

  void additions() {
    start("追加消息管理", this::additions);
    JSONArray list = Store.settings(sid).optJSONArray("additions");
    if (list == null) return;
    for (int i = 0; i < list.length(); i++) {
      int index = i;
      JSONObject item = list.optJSONObject(i);
      row(
          (i + 1) + " · " + item.optString("role"),
          item.optString("content"),
          () -> addition(index));
    }
  }

  void addition(int index) {
    start("编辑追加消息", () -> addition(index));
    JSONArray list = Store.settings(sid).optJSONArray("additions");
    if (list == null || index < 0 || index >= list.length()) {
      note("这条追加消息已不存在");
      button("返回", this::back);
      return;
    }
    JSONObject item = list.optJSONObject(index);
    Choice role = role(item.optString("role"));
    Field text = field("内容", item.optString("content"), true);
    primary(
        "保存",
        () -> {
          JSONArray next = new JSONArray();
          for (int i = 0; i < list.length(); i++)
            next.put(
                i == index
                    ? Json.o("role", role.getSelectedItem(), "content", value(text))
                    : list.opt(i));
          Store.setting(sid, "additions", next);
          saved();
        });
    if (index > 0)
      command(
          "上移",
          () -> {
            JSONArray next = new JSONArray();
            for (int i = 0; i < list.length(); i++)
              next.put(
                  i == index - 1
                      ? list.opt(index)
                      : i == index ? list.opt(index - 1) : list.opt(i));
            Store.setting(sid, "additions", next);
            back();
          });
    if (index + 1 < list.length())
      command(
          "下移",
          () -> {
            JSONArray next = new JSONArray();
            for (int i = 0; i < list.length(); i++)
              next.put(
                  i == index
                      ? list.opt(index + 1)
                      : i == index + 1 ? list.opt(index) : list.opt(i));
            Store.setting(sid, "additions", next);
            back();
          });
    destructive(
        "删除",
        () -> {
          JSONArray next = new JSONArray();
          for (int i = 0; i < list.length(); i++) if (i != index) next.put(list.opt(i));
          Store.setting(sid, "additions", next);
          back();
        });
  }

  void dependency(String id, JSONObject info) {
    start("安装与依赖", () -> dependency(id, info));
    row("安装元数据", info.optString("origin"), () -> textPage("安装元数据", Json.pretty(info)));
    Object deps = Host.field(Host.services.get("activation"), "c");
    if (deps != null) {
      row("依赖状态", "", () -> textPage("依赖状态", String.valueOf(Host.call(deps, "d", id))));
      primary(
          "安装 / 重新准备依赖",
          () ->
              work(
                  () -> {
                    Object priority =
                        Reflect.getStaticObjectField(
                            Host.cls("com.flyme.agentos.agent.domain.skill.deps.ProvisionPriority"),
                            "BACKGROUND");
                    return Host.await(deps, "r", id, Capabilities.skillDir(id), priority);
                  },
                  x -> textPage("依赖处理结果", x.toString())));
    }
  }

  void newSkillFile(File rootDir, File dir) {
    start("新建文件", () -> newSkillFile(rootDir, dir));
    Field name = field("相对路径", "scripts/main.py", false), text = field("内容", "", true);
    primary(
        "保存到 Skill",
        () ->
            work(
                () -> {
                  String path =
                      rootDir
                          .toPath()
                          .relativize(new File(dir, value(name)).toPath())
                          .toString()
                          .replace('\\', '/');
                  return Capabilities.importSkill(
                      rootDir.getName() + ".zip",
                      FilesUi.zip(
                          rootDir,
                          Collections.singletonMap(
                              path, value(text).getBytes(StandardCharsets.UTF_8))));
                },
                x -> textPage("更新结果", x.toString())));
  }

  void skillCopy(String id, File dir) {
    start("复制为自定义 Skill", () -> skillCopy(id, dir));
    Field name = field("新 Skill 名称", id.replace(':', '-') + "-custom", false);
    primary(
        "创建并安装副本",
        () ->
            work(
                () -> {
                  String doc =
                      new String(
                          java.nio.file.Files.readAllBytes(new File(dir, "SKILL.md").toPath()),
                          StandardCharsets.UTF_8);
                  doc =
                      doc.replaceFirst(
                          "(?m)^name:.*$",
                          "name: " + java.util.regex.Matcher.quoteReplacement(value(name)));
                  Map<String, byte[]> changes = new LinkedHashMap<>();
                  changes.put("SKILL.md", doc.getBytes(StandardCharsets.UTF_8));
                  changes.put("skill.sig", null);
                  return Capabilities.importSkill(value(name) + ".zip", FilesUi.zip(dir, changes));
                },
                x -> textPage("安装结果", x.toString())));
  }

  static String diff(String before, String after) {
    if (before.equals(after)) return "内容未改变";
    String[] a = before.split("\n", -1), b = after.split("\n", -1);
    StringBuilder out = new StringBuilder();
    appendDiff(out, a, 0, a.length, b, 0, b.length);
    return out.toString();
  }

  static void appendDiff(
      StringBuilder out, String[] a, int aStart, int aEnd, String[] b, int bStart, int bEnd) {
    while (aStart < aEnd && bStart < bEnd && a[aStart].equals(b[bStart])) {
      out.append("  ").append(a[aStart++]).append('\n');
      bStart++;
    }
    int suffix = 0;
    while (aEnd - suffix > aStart
        && bEnd - suffix > bStart
        && a[aEnd - suffix - 1].equals(b[bEnd - suffix - 1])) suffix++;
    int aMiddle = aEnd - suffix, bMiddle = bEnd - suffix;
    if (aStart < aMiddle && bStart < bMiddle) {
      if ((long) (aMiddle - aStart) * (bMiddle - bStart) <= 4_000_000L) {
        int[][] lengths = new int[aMiddle - aStart + 1][bMiddle - bStart + 1];
        for (int i = aMiddle - 1; i >= aStart; i--)
          for (int j = bMiddle - 1; j >= bStart; j--)
            lengths[i - aStart][j - bStart] =
                a[i].equals(b[j])
                    ? lengths[i - aStart + 1][j - bStart + 1] + 1
                    : Math.max(
                        lengths[i - aStart + 1][j - bStart], lengths[i - aStart][j - bStart + 1]);
        int i = aStart, j = bStart;
        while (i < aMiddle && j < bMiddle) {
          if (a[i].equals(b[j])) {
            out.append("  ").append(a[i]).append('\n');
            i++;
            j++;
          } else if (lengths[i - aStart + 1][j - bStart] >= lengths[i - aStart][j - bStart + 1])
            out.append("− ").append(a[i++]).append('\n');
          else out.append("+ ").append(b[j++]).append('\n');
        }
        while (i < aMiddle) out.append("− ").append(a[i++]).append('\n');
        while (j < bMiddle) out.append("+ ").append(b[j++]).append('\n');
      } else {
        Map<String, Integer> counts = new HashMap<>(), candidates = new HashMap<>();
        for (int i = aStart; i < aMiddle; i++) counts.put(a[i], counts.getOrDefault(a[i], 0) + 1);
        for (int j = bStart; j < bMiddle; j++)
          candidates.put(b[j], candidates.containsKey(b[j]) ? -1 : j);
        int anchorA = -1, anchorB = -1, middle = (aStart + aMiddle) / 2;
        for (int distance = 0; distance <= aMiddle - aStart && anchorA < 0; distance++) {
          for (int sign : new int[] {-1, 1}) {
            int i = middle + distance * sign;
            if (i < aStart || i >= aMiddle) continue;
            Integer j = candidates.get(a[i]);
            if (counts.get(a[i]) == 1 && j != null && j >= 0) {
              anchorA = i;
              anchorB = j;
              break;
            }
          }
        }
        if (anchorA >= 0) {
          appendDiff(out, a, aStart, anchorA, b, bStart, anchorB);
          out.append("  ").append(a[anchorA]).append('\n');
          appendDiff(out, a, anchorA + 1, aMiddle, b, anchorB + 1, bMiddle);
        } else {
          for (int i = aStart; i < aMiddle; i++) out.append("− ").append(a[i]).append('\n');
          for (int j = bStart; j < bMiddle; j++) out.append("+ ").append(b[j]).append('\n');
        }
      }
    } else {
      for (int i = aStart; i < aMiddle; i++) out.append("− ").append(a[i]).append('\n');
      for (int j = bStart; j < bMiddle; j++) out.append("+ ").append(b[j]).append('\n');
    }
    for (int i = aMiddle; i < aEnd; i++) out.append("  ").append(a[i]).append('\n');
  }

  static final class TimelineView extends View {
    JSONArray events;
    int ink, accent;
    final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    TimelineView(Context context) {
      super(context);
    }

    static void show(Object c, JSONArray events) {
      int ink = FlymeCompose.argb(c, "s"), accent = FlymeCompose.argb(c, "a");
      Object padded =
          FlymeCompose.call(
              "androidx.compose.foundation.layout.h", "w", ComposeBridge.modifier(), 16f, 8f);
      Object wide =
          FlymeCompose.call("androidx.compose.foundation.layout.O0", "fillMaxWidth", padded, 1f);
      ComposeBridge.view(
          c,
          wide,
          FlymeCompose.fn(1, args -> new TimelineView((Context) args[0])),
          FlymeCompose.fn(
              1,
              args -> {
                TimelineView view = (TimelineView) args[0];
                view.events = events;
                view.ink = ink;
                view.accent = accent;
                int count = Math.min(10, events.length());
                view.setMinimumHeight(dp(view.getContext(), Math.max(60, count * 30)));
                view.setContentDescription("最近 " + count + " 条事件时间线");
                view.invalidate();
                return Host.unit();
              }));
    }

    protected void onDraw(Canvas canvas) {
      super.onDraw(canvas);
      int n = Math.min(10, events.length());
      long min = Long.MAX_VALUE, max = 0;
      for (int i = 0; i < n; i++) {
        JSONObject e = events.optJSONObject(i), d = e.optJSONObject("data");
        long start = e.optLong("time"), end = d.optLong("end", start);
        min = Math.min(min, start);
        max = Math.max(max, Math.max(start, end));
      }
      float left = Math.min(dp(getContext(), 128), getWidth() * .42f);
      float width = Math.max(1, getWidth() - left - dp(getContext(), 3));
      for (int i = 0; i < n; i++) {
        JSONObject e = events.optJSONObject(i), d = e.optJSONObject("data");
        float y = dp(getContext(), i * 30 + 19);
        paint.setColor(ink);
        paint.setTextSize(dp(getContext(), 12));
        String name = e.optString("kind");
        float available = left - dp(getContext(), 8);
        if (paint.measureText(name) > available) {
          int chars =
              paint.breakText(name, true, Math.max(0, available - paint.measureText("…")), null);
          name = name.substring(0, chars) + "…";
        }
        canvas.drawText(name, 0, y, paint);
        long start = e.optLong("time"), end = d.optLong("end", start);
        float x = left + (start - min) * width / Math.max(1, max - min);
        paint.setColor(accent);
        canvas.drawRoundRect(
            x,
            y - dp(getContext(), 10),
            x + Math.max(dp(getContext(), 3), (end - start) * width / Math.max(1, max - min)),
            y + dp(getContext(), 2),
            dp(getContext(), 3),
            dp(getContext(), 3),
            paint);
      }
    }
  }
}
