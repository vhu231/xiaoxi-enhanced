package io.github.yuan.xiaoxibyok;

import android.app.Activity;
import java.lang.ref.WeakReference;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import java.util.function.Consumer;

/** Joins the two AnimatedContent calls in the 13.2.1 phone and settings scaffolds. */
final class FlymeNavigation {
  private static final String UI = "com.flyme.agentos.app.common.ui.";
  private static final String COMPOSE = "androidx.compose.";
  // ScreenOverlayHost attaches the base before its overlays. All use the same
  // "screen" call site and Activity, even while the underlying chat stays mounted.
  private static final Map<Activity, List<WeakReference<FlymeNavigation>>> anchors =
      new WeakHashMap<>();

  private final boolean settings;

  private final Object target = FlymeCompose.state(null);
  private final Object forward = FlymeCompose.state(true);
  private final Object transition = FlymeCompose.fn(1, this::transition);
  private final Object content = FlymeCompose.fn(4, this::content);
  private final Object registration;
  private final Map<Integer, Page> pages = new HashMap<>();
  private Object hostTransition, hostContent, drawer;
  boolean suspended;
  private int attachment;

  static void install() {
    installDrawerGuard();
    Xposed.hookAllMethods(
        Host.cls(COMPOSE + "animation.c"),
        "b",
        new XC_MethodHook() {
          protected void beforeHookedMethod(MethodHookParam p) {
            Object[] args = p.args;
            // Only the caller owns these remember slots. An AnimatedContent restart sets bit 0.
            if (args.length != 10 || (int) args[8] != 0x1861b0 || (int) args[9] != 0x28) return;
            boolean settings = "settings".equals(args[4]);
            if (!settings && !"screen".equals(args[4])) return;
            if (!Host.cls(UI + (settings ? "settings.H" : "p2")).isInstance(args[0])
                || !Host.cls(COMPOSE + "runtime.internal.m").isInstance(args[6])
                || Reflect.getIntField(args[6], "a") != (settings ? 0x0d7436a3 : 0x1aa7fbd9))
              return;

            Object composer = args[7];
            Activity activity = FlymeCompose.activity(composer);
            if (activity == null) return;
            Host.call(composer, "d0", settings ? 0x584e4153 : 0x584e4143);
            try {
              FlymeNavigation nav =
                  (FlymeNavigation)
                      FlymeCompose.remember(
                          composer, 0x584e4156, () -> acquire(activity, settings));
              if (!settings) {
                Object host = Host.field(args[6], "c");
                nav.drawer = Host.field(host, "j");
                trackHostScreen(activity, host);
              }
              nav.bind(args);
            } finally {
              Host.call(composer, "u");
            }
          }
        });
  }

  // The chat drawer lives outside AnimatedContent. For each pointer-down, the host
  // checks visibleExtraScreenId to decide whether swiping can open that drawer.
  // Supply that hint only to its own gesture handler, leaving the actual route, saved
  // state, system back gestures and all other pointer handlers untouched.
  private static void installDrawerGuard() {
    Class<?> state = Host.cls(COMPOSE + "runtime.f0");
    Xposed.hookAllConstructors(
        Host.cls(UI + "b2"),
        new XC_MethodHook() {
          protected void beforeHookedMethod(MethodHookParam p) {
            if (p.args.length != 11 || !Boolean.TRUE.equals(p.args[0])) return;
            Object sidebar = p.args[2], visible = p.args[5];
            if (!state.isInstance(visible) || sidebar == null) return;
            p.args[5] =
                Proxy.newProxyInstance(
                    Host.cl,
                    new Class<?>[] {state},
                    (proxy, method, values) -> {
                      if (method.getName().equals("equals")) return proxy == values[0];
                      if (method.getName().equals("getValue")) {
                        NativeUi ui = NativeUi.current;
                        if (ui != null && ui.navigation.drawer == sidebar) return "enhanced";
                      }
                      return method.invoke(visible, values);
                    });
          }
        });
  }

  // The native toolkit replaces the entire settings scaffold. Reuse the same stack
  // on the way back so the user's entry point, scroll state and drafts survive.
  private static FlymeNavigation acquire(Activity activity, boolean settings) {
    NativeUi ui = NativeUi.current;
    if (settings
        && ui != null
        && ui.a == activity
        && (ui.navigation.suspended || find(activity, true) == ui.navigation)) return ui.navigation;
    return new FlymeNavigation(activity, settings);
  }

  private static void trackHostScreen(Activity activity, Object host) {
    NativeUi ui = NativeUi.current;
    if (ui == null || ui.a != activity || !ui.navigation.suspended) return;
    // p2.a is the local layer (often CHAT under the toolkit). R1.d is the
    // current app route shared by the base and the overlay.
    String route = ((Enum<?>) FlymeCompose.read(Host.field(host, "d"))).name();
    if (route.equals("SETTINGS")) {
      if (find(activity, true) == ui.navigation) ui.navigation.suspended = false;
    } else if (!route.equals("TOOLKIT")) {
      ComposeBridge.routes.remove(activity);
      ui.dispose();
    }
  }

  void openToolkit(Object callback) {
    suspended = true;
    try {
      Host.call(callback, "invoke");
    } catch (RuntimeException | Error error) {
      suspended = false;
      throw error;
    }
  }

  static FlymeNavigation find(Activity activity, boolean settings) {
    List<WeakReference<FlymeNavigation>> layers = anchors.get(activity);
    if (layers == null) return null;
    FlymeNavigation match = null;
    for (WeakReference<FlymeNavigation> layer : layers) {
      FlymeNavigation nav = layer.get();
      if (nav == null || nav.settings != settings) continue;
      // Chat belongs to the base layer. The topmost settings scaffold owns its actions.
      if (!settings) return nav;
      match = nav;
    }
    return match;
  }

  static void destroy(Activity activity) {
    anchors.remove(activity);
  }

  private FlymeNavigation(Activity activity, boolean settings) {
    this.settings = settings;
    registration =
        FlymeCompose.effect(
            () -> {
              int generation = ++attachment;
              suspended = false;
              List<WeakReference<FlymeNavigation>> layers =
                  anchors.computeIfAbsent(activity, key -> new ArrayList<>());
              layers.removeIf(layer -> layer.get() == null || layer.get() == this);
              WeakReference<FlymeNavigation> registration = new WeakReference<>(this);
              layers.add(registration);
              NativeUi.anchorReady(activity, this, settings);
              // The settings scaffold can leave composition while MainActivity stays alive.
              return () -> {
                if (attachment != generation) return;
                if (settings && !suspended && find(activity, true) == this)
                  ComposeBridge.routes.remove(activity);
                layers.remove(registration);
                if (layers.isEmpty() && anchors.get(activity) == layers) anchors.remove(activity);
                if (!suspended && NativeUi.current != null && NativeUi.current.navigation == this)
                  NativeUi.current.detach();
              };
            });
  }

  private void bind(Object[] args) {
    FlymeCompose.call(COMPOSE + "runtime.L", "c", this, registration, args[7]);
    hostTransition = args[2];
    hostContent = args[6];
    // Leave the host enums, screen keys and saveable state untouched.
    Object current = FlymeCompose.read(target);
    if (current != null) args[0] = current;
    args[2] = transition;
    args[6] = content;
  }

  private static int depth(Object key) {
    return key instanceof Page ? ((Page) key).depth : 0;
  }

  private Object transition(Object[] args) {
    Object scope = args[0];
    int from = depth(Host.call(scope, "b"));
    int to = depth(Host.call(scope, "a"));
    if (from == 0 && to == 0) return Host.call(hostTransition, "invoke", scope);
    // Both settings.u and ui.Q1 keep the host z-index state in c.
    float base = ((Number) FlymeCompose.read(Host.field(hostTransition, "c"))).floatValue();
    return FlymeCompose.call(UI + "r2", "a", base + to, to > from);
  }

  private Object content(Object[] args) {
    // AnimatedContent still calls the outgoing page until the transition finishes.
    if (!(args[1] instanceof Page)) return Host.call(hostContent, "invoke", args);
    Page page = (Page) args[1];
    Object composer = args[2];
    Host.call(composer, "d0", 0x584e5047);
    try {
      // Compose installs child back handlers later, so dialogs and sheets keep priority.
      FlymeCompose.call(
          UI + "components.q", "g", 0, 0, composer, page.action, FlymeCompose.read(target) == page);
      // AnimatedContent also recomposes during a transition. Keep the page in its own
      // restart group so those frames update the back handler and scrim, not every row.
      Object content =
          FlymeCompose.call(COMPOSE + "runtime.internal.n", "e", 0x584e4244, page.draw, composer);
      Host.call(content, "invoke", composer, 0);
      FlymeCompose.call(
          UI + "T0",
          "a",
          args[0],
          FlymeCompose.read(forward),
          false,
          composer,
          (int) args[3] & 14,
          2);
    } finally {
      Host.call(composer, "u");
    }
    return Host.unit();
  }

  // Refreshing a page must invalidate content even when the caller reuses the same renderer.
  private static final class Body {
    final Consumer<Object> render;
    final Runnable back;

    Body(Consumer<Object> render, Runnable back) {
      this.render = render;
      this.back = back;
    }
  }

  private final class Page {
    final Object id, body, action;
    final Object draw = FlymeCompose.fn(2, this::draw);
    final int depth;

    Page(Object id, int depth, Body body) {
      this.id = id;
      this.depth = depth;
      this.body = FlymeCompose.state(body);
      action =
          FlymeCompose.action(
              () -> {
                if (!suspended && FlymeCompose.read(target) == this) body().back.run();
              });
    }

    private Object draw(Object[] args) {
      Object composer = args[0];
      int flags = (int) args[1];
      // The host compiler's zero-argument composable check. Compose can still enter
      // this group for a new body, a snapshot write or a composition local change.
      if ((boolean) Host.call(composer, "T", flags & 1, (flags & 3) != 2))
        body().render.accept(composer);
      else Host.call(composer, "W");
      return Host.unit();
    }

    Body body() {
      return (Body) FlymeCompose.read(body);
    }
  }

  void show(Object id, int depth, Consumer<Object> render, Runnable back) {
    Object previous = FlymeCompose.read(target);
    Page page = pages.get(depth);
    Body body = new Body(render, back);
    if (page == null || !Objects.equals(page.id, id)) {
      page = new Page(id, depth, body);
      pages.put(depth, page);
    } else {
      FlymeCompose.write(page.body, body);
    }
    if (previous == page) return;
    pages.keySet().removeIf(level -> level > depth);
    FlymeCompose.write(forward, depth > depth(previous));
    FlymeCompose.write(target, page);
  }

  void close() {
    pages.clear();
    FlymeCompose.write(forward, false);
    FlymeCompose.write(target, null);
  }
}
