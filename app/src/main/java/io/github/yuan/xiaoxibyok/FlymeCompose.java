package io.github.yuan.xiaoxibyok;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import java.lang.reflect.Proxy;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** Cross the host class-loader boundary without packaging a second Compose runtime. */
final class FlymeCompose {
  private FlymeCompose() {}

  static Object call(String owner, String name, Object... args) {
    return Reflect.callStaticMethod(Host.cls(owner), name, args);
  }

  static Object fn(int arity, Function<Object[], Object> callback) {
    return Host.function("kotlin.jvm.functions.Function" + arity, callback);
  }

  static Object action(Runnable action) {
    return fn(
        0,
        ignored -> {
          try {
            action.run();
          } catch (Throwable e) {
            NativeUi.error(e);
          }
          return Host.unit();
        });
  }

  static Object lambda(Object c, int key, int arity, Function<Object[], Object> callback) {
    return call("androidx.compose.runtime.internal.n", "e", key, fn(arity, callback), c);
  }

  // Limit snapshot invalidation to the embedded content (a field, statistics or message details).
  static void inline(Object c, int key, Consumer<Object> draw) {
    Host.call(c, "d0", key);
    try {
      Object content =
          lambda(
              c,
              key + 1,
              2,
              args -> {
                draw.accept(args[0]);
                return Host.unit();
              });
      Host.call(content, "invoke", c, 0);
    } finally {
      Host.call(c, "u");
    }
  }

  static Object remember(Object c, int key, Supplier<Object> initialize) {
    Host.call(c, "d0", key);
    try {
      Object value = Host.call(c, "Q");
      if (value == Reflect.getStaticObjectField(Host.cls("androidx.compose.runtime.l"), "a")) {
        value = initialize.get();
        Host.call(c, "o0", value);
      }
      return value;
    } finally {
      Host.call(c, "u");
    }
  }

  static Object effect(Supplier<Runnable> onAttach) {
    return fn(
        1,
        ignored -> {
          Runnable onDispose = onAttach.get();
          return Proxy.newProxyInstance(
              Host.cl,
              new Class<?>[] {Host.cls("androidx.compose.runtime.I")},
              (proxy, method, values) -> {
                switch (method.getName()) {
                  case "dispose":
                    onDispose.run();
                    return null;
                  case "equals":
                    return proxy == values[0];
                  case "hashCode":
                    return System.identityHashCode(proxy);
                  default:
                    return "DisposableEffect";
                }
              });
        });
  }

  static void disposable(Object c, Object key, Supplier<Runnable> onAttach) {
    call("androidx.compose.runtime.L", "c", key, effect(onAttach), c);
  }

  static Object state(Object initial) {
    return call("androidx.compose.runtime.b", "t", initial);
  }

  static Object read(Object state) {
    return Host.call(state, "getValue");
  }

  static void write(Object state, Object value) {
    Host.call(state, "setValue", value);
  }

  static Object local(Object c, String owner, String field) {
    return Host.call(c, "k", Reflect.getStaticObjectField(Host.cls(owner), field));
  }

  static long color(Object c, String key) {
    return Reflect.getLongField(local(c, "androidx.compose.material3.N0", "a"), key);
  }

  static int argb(Object c, String key) {
    return (Integer) call("androidx.compose.ui.graphics.C", "toArgb-8_81llA", color(c, key));
  }

  static Activity activity(Object c) {
    Context context =
        (Context) local(c, "androidx.compose.ui.platform.AndroidCompositionLocals_androidKt", "b");
    while (context instanceof ContextWrapper) {
      if (context instanceof Activity) return (Activity) context;
      Context next = ((ContextWrapper) context).getBaseContext();
      if (next == context) break;
      context = next;
    }
    return null;
  }
}
