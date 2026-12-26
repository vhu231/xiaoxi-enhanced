package io.github.yuan.xiaoxibyok;

import android.app.Activity;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

// JVM-only stand-ins for the two host calls intercepted by FlymeNavigation.
final class Xposed {
  static XC_MethodHook animation, drawer;

  static List<?> hookAllMethods(Class<?> type, String name, XC_MethodHook hook) {
    animation = hook;
    return Collections.emptyList();
  }

  static List<?> hookAllConstructors(Class<?> type, XC_MethodHook hook) {
    drawer = hook;
    return Collections.emptyList();
  }

  static Object invoke(Method method, Object target, Object... args) throws Exception {
    return method.invoke(target, args);
  }
}

final class NativeUi {
  static NativeUi current;
  final Activity a;
  final FlymeNavigation navigation;

  NativeUi(Activity activity, FlymeNavigation nav) {
    a = activity;
    navigation = nav;
  }

  static void anchorReady(Activity activity, FlymeNavigation nav, boolean settings) {}

  void detach() {
    dispose();
  }

  boolean hideKeyboard() {
    return false;
  }

  boolean showing(FlymePage.Block block) {
    return false;
  }

  void dispose() {
    current = null;
  }

  static void error(Throwable cause) {
    throw new AssertionError(cause);
  }
}

// Keep the real FlymeCompose, Reflect and navigation classes on the test classpath.
final class Host {
  static final ClassLoader cl = Host.class.getClassLoader();
  static final Object a = new Object(), b = new Object();

  enum Screen {
    CHAT,
    SETTINGS,
    TOOLKIT
  }

  static final class Route {
    Screen a = Screen.CHAT;
  }

  static final class Settings {}

  static final class Drawer {
    Value d;
    final Object j = new Object();
  }

  static final class Content {
    int a;
    final Drawer c = new Drawer();

    Object invoke(Object scope, Object target, Object composer, int flags) {
      return target;
    }
  }

  interface Value {
    Object getValue();
  }

  interface Effect {
    void dispose();
  }

  static final class State implements Value {
    Object value;

    public Object getValue() {
      return value;
    }

    void setValue(Object next) {
      value = next;
    }
  }

  static final class Composer {
    Activity activity;
    Object slot = a, back;
    Effect cleanup;
    int groups, skipped;
    boolean unchanged, invalidated;

    boolean T(int force, boolean changed) {
      return force != 0 || changed || !unchanged || invalidated;
    }

    void W() {
      skipped++;
    }

    Object k(Object local) {
      return activity;
    }

    Object Q() {
      return slot;
    }

    void o0(Object next) {
      slot = next;
    }

    void d0(int key) {
      groups++;
    }

    void u() {
      groups--;
    }
  }

  static Class<?> cls(String name) {
    if (name.equals("Y7.i")) return FlymeScheduleTest.Until.class;
    if (name.equals("Y7.l")) return FlymeScheduleTest.Count.class;
    if (name.equals("Y7.m")) return FlymeScheduleTest.Forever.class;
    switch (name.substring(name.lastIndexOf('.') + 1)) {
      case "p2":
        return Route.class;
      case "H":
        return Settings.class;
      case "m":
        return Content.class;
      case "f0":
        return Value.class;
      case "I":
        return Effect.class;
      default:
        return Host.class;
    }
  }

  static Object unit() {
    return b;
  }

  static final class Scroll {
    int offset;

    int h() {
      return offset;
    }
  }

  static final class ListState {
    final Position e = new Position();
  }

  static final class Position {
    int index, offset;

    int a() {
      return index;
    }

    int b() {
      return offset;
    }
  }

  static Object make(String name, Object... args) {
    if (name.equals("androidx.compose.foundation.v0")) {
      Scroll state = new Scroll();
      state.offset = (int) args[0];
      return state;
    }
    if (name.equals("androidx.compose.foundation.lazy.LazyListState")) {
      ListState state = new ListState();
      state.e.index = (int) args[0];
      state.e.offset = (int) args[1];
      return state;
    }
    throw new AssertionError("Unexpected host construction: " + name);
  }

  static Object field(Object owner, String key) {
    return Reflect.getObjectField(owner, key);
  }

  interface Callback {
    Object invoke(Object... args);
  }

  static Object function(String name, Function<Object[], Object> fn) {
    return (Callback) fn::apply;
  }

  static Object call(Object owner, String name, Object... args) {
    if (owner instanceof Callback && name.equals("invoke")) return ((Callback) owner).invoke(args);
    return Reflect.callMethod(owner, name, args);
  }

  // Mutable state, DisposableEffect, BackHandler and the transition scrim.
  static State t(Object value) {
    State state = new State();
    state.setValue(value);
    return state;
  }

  static void c(Object key, Callback effect, Composer c) {
    if (c.cleanup == null) c.cleanup = (Effect) effect.invoke();
  }

  static Callback e(int key, Callback block, Composer composer) {
    return args -> block.invoke(args[0], composer.unchanged ? 2 : 4);
  }

  static void g(int flags, int mask, Composer c, Callback back, boolean enabled) {
    c.back = enabled ? back : null;
  }

  static void a(Object scope, boolean forward, boolean flag, Composer c, int flags, int mask) {}
}
