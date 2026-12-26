package io.github.yuan.xiaoxibyok;

import android.app.*;
import java.util.*;

final class ComposeBridge {
  static final Map<Activity, Map<String, Object>> routes =
      Collections.synchronizedMap(new WeakHashMap<>());

  static Object route(Activity activity, String title) {
    Map<String, Object> callbacks = routes.get(activity);
    return callbacks == null ? null : callbacks.get(title);
  }

  // ChatInputBar in 13.2.1 has 66 parameters, a Composer, six change flags and three default masks.
  static final int INPUT_COMPOSER = 66;
  static final int INPUT_CHANGE_FLAGS = 6;
  static final int INPUT_DEFAULT_MASKS = 3;

  static Object modifier() {
    return Reflect.getStaticObjectField(Host.cls("androidx.compose.ui.n"), "a");
  }

  // Only the parent Column may insert a sibling. ChatInputBar restarts set bit 0.
  static boolean parentInput(Object[] input) {
    return input.length == INPUT_COMPOSER + 1 + INPUT_CHANGE_FLAGS + INPUT_DEFAULT_MASKS
        && input[INPUT_COMPOSER + 1] instanceof Integer
        && ((Integer) input[INPUT_COMPOSER + 1] & 1) == 0;
  }

  static void view(Object composer, Object modifier, Object factory, Object update) {
    Reflect.callStaticMethod(
        Host.cls("androidx.compose.ui.viewinterop.g"),
        "a",
        factory,
        modifier,
        update,
        composer,
        0,
        0);
  }

  static void install() {
    Host.capture("com.flyme.agentos.scheduler.store.e", "taskStore");
    Host.capture("com.flyme.agentos.app.common.scheduler.skill.c", "taskTools");
    FlymeNavigation.install();
    ReasoningUi.install();
    Object click =
        Host.function(
            "kotlin.jvm.functions.Function0",
            args -> {
              NativeUi.show(MainHook.resumedActivity.get());
              return Host.unit();
            });
    Class<?> settingsAction = Host.cls("com.flyme.agentos.app.common.ui.settings.b0");
    Xposed.hookAllMethods(
        Host.cls("com.flyme.agentos.app.common.ui.components.list.i"),
        "a",
        new XC_MethodHook() {
          protected void afterHookedMethod(MethodHookParam p) throws Throwable {
            if (p.hasThrowable() || p.args.length != 14 || !settingsAction.isInstance(p.args[9]))
              return;
            // Restrict injection to the actual settings actions, never a user-named row.
            int action = Reflect.getIntField(p.args[9], "a");
            if (action == 6) {
              Activity activity = FlymeCompose.activity(p.args[10]);
              if (activity != null)
                routes.computeIfAbsent(activity, ignored -> new HashMap<>()).put("工具箱", p.args[9]);
            }
            // A local row restart must not insert a second sibling into the parent list.
            if (action != 7 || ((Integer) p.args[11] & 1) != 0) return;
            Object[] row = p.args.clone();
            row[0] = "增强设置";
            row[2] = "模型、提示词、语音与工具";
            row[9] = click;
            row[11] = 3078;
            row[12] = 0;
            Xposed.invokeOriginalMethod(p.method, p.thisObject, row);
          }
        });
    Xposed.hookAllMethods(
        Activity.class,
        "onDestroy",
        new XC_MethodHook() {
          protected void afterHookedMethod(MethodHookParam p) {
            NativeUi.settingsDestroyed((Activity) p.thisObject);
          }
        });
    Xposed.hookAllMethods(
        Host.cls("com.flyme.agentos.app.common.ui.components.input.G"),
        "c",
        new XC_MethodHook() {
          protected void beforeHookedMethod(MethodHookParam p) {
            // Voice quick actions, help and task editing also use ChatInputBar.
            if (!parentInput(p.args)
                || !Host.cls("com.flyme.agentos.app.common.ui.D").isInstance(p.args[17])) return;
            Object c = p.args[INPUT_COMPOSER];
            ReasoningUi.bind(p.args, c);
            if (MainHook.prefs().getBoolean("stats", true)) FlymeChat.stats(c);
          }
        });
    // Chat's outer AnimatedContent stacks siblings. Append inside the execution
    // Column, immediately after its AnimatedVisibility and before that Column closes.
    Class<?> lambda = Host.cls("androidx.compose.runtime.internal.m");
    Class<?> execution = Host.cls("com.flyme.agentos.app.common.ui.chat.Q");
    Xposed.hookAllMethods(
        Host.cls("androidx.compose.animation.l"),
        "d",
        new XC_MethodHook() {
          protected void afterHookedMethod(MethodHookParam p) {
            if (p.hasThrowable()
                || p.args.length != 10
                || ((Integer) p.args[8] & 1) != 0 // AnimatedVisibility restarted on its own
                || !lambda.isInstance(p.args[6])) return;
            Object content = Host.field(p.args[6], "c");
            if (!execution.isInstance(content) || !MainHook.prefs().getBoolean("details", true))
              return;
            Object message = Host.field(content, "a");
            String request = Host.text(message, "n"), trace = Host.text(message, "m");
            List<?> items = (List<?>) Host.field(message, "l");
            if (items.isEmpty() && request.isEmpty()) return;
            FlymeChat.detail(p.args[7], message, request, trace);
          }
        });
  }
}
