package io.github.yuan.xiaoxibyok;

import java.util.ArrayList;
import org.json.JSONArray;
import org.json.JSONObject;

final class ReasoningUi {
  private static final ThreadLocal<Boolean> panel = new ThreadLocal<>();

  // The native panel passes this list unchanged to its content, including during recomposition.
  private static final class Levels extends ArrayList<Object> {}

  private final String session, endpoint, model, protocol;
  private final long draftVersion = Reasoning.draftVersion;
  private final Object expanded, open, dismiss, select;
  private Object chip;
  private Levels options;

  private ReasoningUi(String session, Profile profile) {
    this.session = session;
    endpoint = profile.endpoint;
    model = profile.model;
    protocol = profile.protocol();
    update(Reasoning.selected(session, endpoint, model));
    expanded = Reflect.callStaticMethod(Host.cls("androidx.compose.runtime.b"), "t", false);
    open = visibility(true);
    dismiss = visibility(false);
    select =
        Host.function(
            "kotlin.jvm.functions.Function1",
            args -> {
              try {
                String id = (String) args[0];
                Reasoning.select(session, endpoint, model, id);
                update(id);
                // The native panel animates out and invokes dismiss after onSelect.
              } catch (Throwable error) {
                NativeUi.error(error);
              }
              return Host.unit();
            });
  }

  private Object visibility(boolean value) {
    return Host.function(
        "kotlin.jvm.functions.Function0",
        args -> {
          Host.call(expanded, "setValue", value);
          return Host.unit();
        });
  }

  private void update(String selected) {
    JSONArray levels = Reasoning.options(endpoint, model);
    options = new Levels();
    String label = selected;
    for (int i = 0; i < levels.length(); i++) {
      JSONObject level = levels.optJSONObject(i);
      boolean current = selected.equals(level.optString("id"));
      if (current) label = level.optString("name", selected);
      options.add(option(level, current));
    }
    chip = Host.make("com.flyme.agentos.app.common.ui.components.input.B0", label, true);
  }

  private boolean matches(String current, Profile profile) {
    return draftVersion == Reasoning.draftVersion
        && session.equals(current)
        && endpoint.equals(profile.endpoint)
        && model.equals(profile.model)
        && protocol.equals(profile.protocol());
  }

  static void bind(Object[] input, Object composer) {
    Profile profile = MainHook.profile();
    if (!MainHook.chatEnabled(profile) || !Reasoning.supports(profile)) return;

    // In 13.2.1 native tier selection can be locked after the first message. Keep the BYOK
    // chooser in this chat's composition so it never invokes the model-switch callback.
    String session = Host.currentSession();
    Host.call(composer, "d0", 0x58424f4b);
    try {
      Object slot = Host.call(composer, "Q");
      ReasoningUi ui = slot instanceof ReasoningUi ? (ReasoningUi) slot : null;
      if (ui == null || !ui.matches(session, profile)) {
        ui = new ReasoningUi(session, profile);
        Host.call(composer, "o0", ui);
      }
      input[16] = ui.chip;
      input[17] = ui.open;
      if (Boolean.TRUE.equals(Host.call(ui.expanded, "getValue")))
        Reflect.callStaticMethod(
            Host.cls("com.flyme.agentos.app.common.ui.components.input.y0"),
            "d",
            ui.options,
            input[2],
            ui.select,
            ui.dismiss,
            composer,
            0);
    } finally {
      Host.call(composer, "u");
    }
  }

  static void install() {
    Class<?> sending =
        Host.cls("com.flyme.agentos.app.common.viewmodel.ChatViewModel$sendMessage$streamingJob$1");
    Xposed.hookAllMethods(
        Host.cls("com.flyme.agentos.app.common.viewmodel.K0"),
        "W1",
        new XC_MethodHook() {
          protected void beforeHookedMethod(MethodHookParam p) {
            // W1 receives the persisted session id before assembling the first chat request.
            // Z$0 snapshots whether there was no session at the start of this send.
            Object continuation = p.args[2];
            if (sending.isInstance(continuation)
                && Reflect.getIntField(continuation, "label") == 5
                && Reflect.getBooleanField(continuation, "Z$0"))
              Reasoning.attachDraft(p.thisObject, (String) p.args[0]);
          }
        });
    Xposed.hookAllMethods(
        Host.cls("com.flyme.agentos.app.common.ui.components.input.y0"),
        "c",
        new XC_MethodHook() {
          protected void beforeHookedMethod(MethodHookParam p) {
            panel.set(p.args[0] instanceof Levels);
          }

          protected void afterHookedMethod(MethodHookParam p) {
            panel.remove();
          }
        });
    Xposed.hookAllMethods(
        Host.cls("androidx.compose.material3.E6"),
        "b",
        new XC_MethodHook() {
          protected void beforeHookedMethod(MethodHookParam p) {
            if (Boolean.TRUE.equals(panel.get()) && p.args.length > 0 && "选择模型".equals(p.args[0]))
              p.args[0] = "思考等级";
          }
        });
  }

  static Object option(JSONObject level, boolean selected) {
    return Host.make(
        "com.flyme.agentos.app.common.viewmodel.y4",
        level.optString("id"),
        level.optString("name", level.optString("id")),
        "",
        level.optString("description"),
        false,
        selected,
        true);
  }
}
