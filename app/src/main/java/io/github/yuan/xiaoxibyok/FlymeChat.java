package io.github.yuan.xiaoxibyok;

import static io.github.yuan.xiaoxibyok.FlymeCompose.action;
import static io.github.yuan.xiaoxibyok.FlymeCompose.call;
import static io.github.yuan.xiaoxibyok.FlymeCompose.color;
import static io.github.yuan.xiaoxibyok.FlymeCompose.disposable;
import static io.github.yuan.xiaoxibyok.FlymeCompose.lambda;
import static io.github.yuan.xiaoxibyok.FlymeCompose.read;
import static io.github.yuan.xiaoxibyok.FlymeCompose.remember;
import static io.github.yuan.xiaoxibyok.FlymeCompose.state;
import static io.github.yuan.xiaoxibyok.FlymeCompose.write;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.res.Configuration;
import android.os.SystemClock;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;

/** Inline content for the phone chat's input Column and each message's execution Column. */
final class FlymeChat {
  private static final String COMPOSE = "androidx.compose.";
  private static final String LAYOUT = COMPOSE + "foundation.layout.";
  private static final String CLICK = COMPOSE + "foundation.w";
  private static final String COMMON = "com.google.android.gms.internal.mlkit_vision_common.";

  private FlymeChat() {}

  private static Object field(String owner, String name) {
    return Reflect.getStaticObjectField(Host.cls(owner), name);
  }

  private static Object wide() {
    return call(LAYOUT + "O0", "fillMaxWidth", ComposeBridge.modifier(), 1f);
  }

  private static Object weight() {
    return Host.call(field(LAYOUT + "K0", "a"), "weight", ComposeBridge.modifier(), 1f, true);
  }

  private static Object padding(Object modifier, float horizontal, float vertical) {
    return call(LAYOUT + "h", "w", modifier, horizontal, vertical);
  }

  private static Object click(Object modifier, Runnable onClick) {
    return call(CLICK, "d", modifier, true, null, null, action(onClick), 0xf);
  }

  private static void row(Object c, Object modifier, Consumer<Object> content) {
    Object policy =
        call(LAYOUT + "G0", "a", field(LAYOUT + "o", "a"), field(COMPOSE + "ui.c", "k"), c, 0);
    FlymeKit.layout(c, modifier, policy, content);
  }

  private static void text(
      Object c, String text, Object modifier, String ink, int size, int maxLines) {
    // Text's default mask in this DEX keeps our line height, overflow and maxLines.
    call(
        COMPOSE + "material3.E6",
        "b",
        text,
        modifier,
        color(c, ink),
        call("Ck.b", "g", size),
        null,
        null,
        null,
        0L,
        null,
        null,
        call("Ck.b", "g", size + 5),
        2,
        true,
        maxLines,
        1,
        null,
        null,
        c,
        0,
        0,
        0x3a7e8);
  }

  static void stats(Object c) {
    FlymeCompose.inline(c, 0x58435310, FlymeChat::statsRow);
  }

  private static void statsRow(Object c) {
    Statistics stats = (Statistics) remember(c, 0x58435312, Statistics::new);
    disposable(c, stats, stats::start);
    String value = (String) read(stats.summary);
    String current = Host.currentSession();
    String summary =
        current.equals(stats.session) ? value : current.isEmpty() ? "等待首条消息" : "正在读取统计…";
    Configuration config =
        (Configuration)
            FlymeCompose.local(c, COMPOSE + "ui.platform.AndroidCompositionLocals_androidKt", "a");
    float width = config.screenWidthDp / Math.max(1f, config.fontScale);
    boolean narrow = width < 350;
    row(
        c,
        padding(wide(), 12f, 0f),
        inner -> {
          text(inner, summary, padding(click(weight(), () -> open("stats")), 4f, 3f), "s", 11, 2);
          link(inner, narrow ? "统计" : "统计详情", "stats");
          link(inner, "轨迹", "trajectory");
          link(inner, "上下文", "context");
        });
  }

  private static void link(Object c, String label, String screen) {
    Object link = click(ComposeBridge.modifier(), () -> open(screen));
    text(c, label, padding(link, 5f, 10f), "a", 12, 1);
  }

  private static void open(String screen) {
    NativeUi.showSession(MainHook.resumedActivity.get(), Host.currentSession(), screen);
  }

  private static final class Statistics implements Runnable {
    final Object summary = state("等待首条消息");
    String session = "";
    long version, nextRefresh;
    boolean loading;

    Runnable start() {
      run();
      return () -> {
        Host.main.removeCallbacks(this);
        version++;
        loading = false;
      };
    }

    public void run() {
      String current = Host.currentSession();
      if (!current.equals(session)) {
        session = current;
        version++;
        nextRefresh = 0;
        loading = false;
        write(summary, current.isEmpty() ? "等待首条消息" : "正在读取统计…");
      }
      long now = SystemClock.uptimeMillis();
      if (!current.isEmpty() && !loading && now >= nextRefresh) {
        long token = ++version;
        loading = true;
        nextRefresh = now + 4000;
        Host.work(
            () -> Trace.compactShort(current),
            result -> update(token, String.valueOf(result)),
            error -> update(token, "统计暂不可用"));
      }
      Host.main.postDelayed(this, 1000);
    }

    void update(long token, String text) {
      if (token != version) return;
      loading = false;
      if (session.equals(Host.currentSession())) write(summary, text);
    }
  }

  static void detail(Object c, Object message, String request, String trace) {
    FlymeCompose.inline(c, 0x58434410, inner -> execution(inner, message, request, trace));
  }

  private static void execution(Object c, Object message, String request, String trace) {
    // A lazy slot can be reused for another message or retry. Compare all three identifiers.
    Object expanded = remember(c, 0x58434412, () -> state(null));
    List<String> identity = Arrays.asList(Host.text(message, "c"), request, trace);
    boolean open = identity.equals(read(expanded));
    String details = open ? details(c, message, request) : "";
    Runnable toggle = () -> write(expanded, open ? null : identity);
    Object header =
        details.isEmpty()
            ? click(wide(), toggle)
            : call(CLICK, "f", wide(), action(() -> copy(details)), action(toggle), 0);
    row(
        c,
        padding(header, 12f, 8f),
        inner -> {
          String label = (open ? "收起" : "展开") + "详细思考与工具调用";
          text(inner, label, ComposeBridge.modifier(), "s", 13, 2);
          // Same ExpandMore / KeyboardArrowRight vectors as the host's execution header.
          Object arrow = call(COMMON + (open ? "w" : "J"), "c");
          Object size = call(LAYOUT + "O0", "n", ComposeBridge.modifier(), 16f);
          call(COMPOSE + "material3.H2", "b", arrow, null, size, color(inner, "s"), inner, 0, 0);
        });
    if (!open) return;
    if (!details.isEmpty()) selectable(c, details, true);
    else text(c, "暂无思考或工具调用记录", padding(wide(), 12f, 6f), "s", 13, 2);
  }

  private static String details(Object c, Object message, String request) {
    Host.call(c, "d0", 0x58434413);
    try {
      StringBuilder text = new StringBuilder();
      for (Object item : (List<?>) Host.field(message, "l")) {
        String type = item.getClass().getSimpleName();
        if (type.equals("O0")) append(text, "思考\n", Host.text(item, "b"));
        else if (type.equals("N0")) append(text, "", Host.text(item, "b"));
        else if (type.equals("P0")) {
          Object tool = Host.field(item, "b");
          String name = Host.text(tool, "c");
          if (name.isEmpty()) name = Host.text(tool, "b");
          append(text, "工具：", name + " · " + Host.text(tool, "d"));
          append(text, "参数\n", Host.text(tool, "e"));
          append(text, "结果\n", Host.text(tool, "f") + Host.text(tool, "g"));
        } else append(text, "", String.valueOf(item));
      }
      if (!request.isEmpty()) {
        // Fetch once on expansion and again when a streaming message becomes final.
        Associated data = (Associated) remember(c, 0x58434414, Associated::new);
        disposable(c, Host.field(message, "e"), () -> data.load(request));
        append(text, "", (String) read(data.text));
      }
      return text.toString();
    } finally {
      Host.call(c, "u");
    }
  }

  private static void append(StringBuilder text, String label, String value) {
    if (value.isEmpty()) return;
    if (text.length() != 0) text.append("\n\n");
    text.append(label).append(value);
  }

  private static final class Associated {
    final Object text = state("正在读取关联请求…");
    long version;

    Runnable load(String request) {
      long token = ++version;
      Host.work(
          () -> requests(request),
          result -> {
            if (version == token) write(text, result);
          },
          error -> {
            if (version == token) write(text, "关联请求暂不可用");
          });
      return () -> version++;
    }

    static String requests(String request) {
      StringBuilder text = new StringBuilder();
      JSONArray events = Store.requests(request);
      for (int i = 0; i < events.length(); i++) {
        JSONObject event = events.optJSONObject(i);
        if (event == null) continue;
        append(text, "思考\n", event.optString("thinking"));
        JSONArray tools = event.optJSONArray("tools");
        if (tools != null && tools.length() > 0) append(text, "工具调用\n", Json.pretty(tools));
      }
      return text.toString();
    }
  }

  static void selectable(Object c, String value) {
    selectable(c, value, false);
  }

  private static void selectable(Object c, String value, boolean compact) {
    Object body =
        lambda(
            c,
            0x58434415,
            2,
            args -> {
              if (compact)
                text(args[0], value, padding(wide(), 12f, 8f), "q", 13, Integer.MAX_VALUE);
              else FlymeKit.text(args[0], value);
              return Host.unit();
            });
    call(COMMON + "F2", "b", ComposeBridge.modifier(), body, c, 0x30);
  }

  private static void copy(String value) {
    Host.app()
        .getSystemService(ClipboardManager.class)
        .setPrimaryClip(ClipData.newPlainText("思考与工具调用", value));
    if (android.os.Build.VERSION.SDK_INT < 33) NativeUi.toast("已复制");
  }
}
