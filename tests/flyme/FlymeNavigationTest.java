package io.github.yuan.xiaoxibyok;

import android.app.Activity;
import java.util.HashMap;

public final class FlymeNavigationTest {
  private static void check(boolean ok, String message) {
    if (!ok) throw new AssertionError(message);
  }

  private static Object[] intercept(XC_MethodHook hook, Object... args) throws Throwable {
    XC_MethodHook.MethodHookParam p = new XC_MethodHook.MethodHookParam();
    p.args = args;
    hook.beforeHookedMethod(p);
    check(!p.early, "host call suppressed");
    return p.args;
  }

  private static final class Surface {
    final Host.Composer composer = new Host.Composer();
    final Host.Content content = new Host.Content();
    final Object route;
    Object render;

    Surface(Activity activity, Object route) {
      this.route = route;
      composer.activity = activity;
      if (route instanceof Host.Route) content.c.d = () -> ((Host.Route) route).a;
      content.a = route instanceof Host.Settings ? 0x0d7436a3 : 0x1aa7fbd9;
    }

    Object bind() throws Throwable {
      String label = route instanceof Host.Settings ? "settings" : "screen";
      Object[] args =
          intercept(
              Xposed.animation,
              route,
              null,
              null,
              null,
              label,
              null,
              content,
              composer,
              0x1861b0,
              0x28);
      render = args[6];
      check(composer.groups == 0, "unbalanced composition");
      return args[0];
    }

    Host.Callback draw(Object page) {
      composer.back = null;
      Host.call(render, "invoke", null, page, composer, 0);
      check(composer.groups == 0, "unbalanced content");
      return (Host.Callback) composer.back;
    }
  }

  private static Host.Value drawer(Object sidebar, Host.State extra, boolean enabled)
      throws Throwable {
    Object[] args = new Object[11];
    args[0] = enabled;
    args[2] = sidebar;
    args[5] = extra;
    return (Host.Value) intercept(Xposed.drawer, args)[5];
  }

  private static void chat() throws Throwable {
    Activity activity = new Activity();
    Surface chat = new Surface(activity, new Host.Route());
    Host.State extra = Host.t(null);
    Object sidebar = chat.content.c.j;
    Host.Value visible = drawer(sidebar, extra, true);
    check(drawer(sidebar, extra, false) == extra, "disabled drawer changed");
    check(chat.bind() == chat.route && visible.getValue() == null, "native chat blocked");

    FlymeNavigation nav = FlymeNavigation.find(activity, false);
    NativeUi.current = new NativeUi(activity, nav);
    StringBuilder rendered = new StringBuilder();
    StringBuilder backs = new StringBuilder();
    Runnable parentBack = () -> backs.append("P");
    nav.show("parent", 1, c -> rendered.append("a"), () -> backs.append("old"));
    Object parent = chat.bind();
    Host.Callback first = chat.draw(parent);
    chat.composer.unchanged = true;
    check(
        chat.draw(parent) != null && chat.composer.skipped == 1,
        "transition redrew unchanged page or lost back");
    check(visible.getValue() instanceof String && extra.getValue() == null, "drawer took swipe");
    check(drawer(new Object(), extra, true).getValue() == null, "unrelated drawer blocked");

    nav.show("parent", 1, c -> rendered.append("b"), parentBack);
    check(chat.bind() == parent, "refresh started another page");
    // Same function identity, but the body snapshot is now invalidated.
    chat.composer.invalidated = true;
    chat.draw(parent);
    chat.composer.invalidated = false;
    chat.composer.unchanged = false;
    first.invoke();
    check(rendered.toString().equals("ab") && backs.toString().equals("P"), "stale refresh");

    nav.show(
        "child",
        2,
        c -> {},
        () -> {
          backs.append("C");
          nav.show("parent", 1, c -> {}, parentBack);
        });
    Object child = chat.bind();
    check(child != parent && chat.draw(parent) == null, "outgoing parent handles back");
    first.invoke();
    check(backs.toString().equals("P"), "stale parent callback ran");
    Host.Callback second = chat.draw(child);
    second.invoke();
    check(chat.bind() == parent && chat.draw(child) == null, "parent not restored");
    second.invoke();
    chat.draw(parent).invoke();
    check(backs.toString().equals("PCP"), "stale child callback or missing parent back");

    nav.close();
    NativeUi.current.dispose();
    first.invoke();
    check(backs.toString().equals("PCP") && chat.bind() == chat.route, "chat not restored");
    check(
        Host.call(chat.render, "invoke", null, chat.route, chat.composer, 0) == chat.route,
        "native content not delegated");
    check(visible.getValue() == null, "drawer blocked after close");
    extra.setValue("host");
    check("host".equals(visible.getValue()), "native extra screen ignored");
    chat.composer.cleanup.dispose();
    check(FlymeNavigation.find(activity, false) == null, "chat anchor retained");
  }

  private static void overlays() throws Throwable {
    Activity activity = new Activity();
    Surface base = new Surface(activity, new Host.Route());
    base.bind();
    FlymeNavigation original = FlymeNavigation.find(activity, false);
    check(original != null, "missing base navigation");
    for (int i = 0; i < 3; i++) {
      Host.Route route = new Host.Route();
      route.a = Host.Screen.SETTINGS;
      Surface overlay = new Surface(activity, route);
      base.content.c.d = overlay.content.c.d;
      overlay.bind();
      Surface settings = new Surface(activity, new Host.Settings());
      settings.bind();
      if (i == 1) settings.composer.cleanup.dispose();
      overlay.composer.cleanup.dispose();
      if (i != 1) settings.composer.cleanup.dispose();
      route.a = Host.Screen.CHAT;
      check(
          FlymeNavigation.find(activity, false) == original,
          "settings disposal lost chat navigation");
      check(FlymeNavigation.find(activity, true) == null, "disposed settings retained");
      original.show("stats", 1, c -> {}, original::close);
      Object stats = base.bind();
      check(stats != base.route, "statistics opened on wrong layer");
      base.draw(stats).invoke();
      check(base.bind() == base.route, "statistics failed to return to chat");
    }
    base.composer.cleanup.dispose();
    check(FlymeNavigation.find(activity, false) == null, "orphan base navigation");
  }

  private static void toolkit(boolean lateDispose) throws Throwable {
    Activity activity = new Activity();
    Host.Route route = new Host.Route();
    // While an extra screen is visible, the bottom layer still draws CHAT.
    Surface main = new Surface(activity, new Host.Route());
    main.content.c.d = () -> route.a;
    Surface settings = new Surface(activity, new Host.Settings());
    route.a = Host.Screen.SETTINGS;
    main.bind();
    settings.bind();
    FlymeNavigation nav = FlymeNavigation.find(activity, true);
    NativeUi.current = new NativeUi(activity, nav);
    ComposeBridge.routes.put(activity, new HashMap<>());
    nav.show("tools", 2, c -> {}, nav::close);
    Object page = settings.bind();
    Host.Callback back = settings.draw(page);

    Host.Callback open = args -> route.a = Host.Screen.TOOLKIT;
    try {
      nav.openToolkit(
          (Host.Callback)
              args -> {
                throw new IllegalStateException();
              });
      throw new AssertionError("failed navigation ignored");
    } catch (IllegalStateException expected) {
      check(!nav.suspended, "failed navigation blocked settings");
    }
    nav.openToolkit(open);
    main.bind();
    route.a = Host.Screen.SETTINGS;
    main.bind();
    check(!nav.suspended && settings.bind() == page, "fast return left settings suspended");

    nav.openToolkit(open);
    main.bind();
    back.invoke();
    check(nav.suspended, "toolkit did not suspend settings");
    if (!lateDispose) settings.composer.cleanup.dispose();
    route.a = Host.Screen.SETTINGS;
    main.bind();
    Surface restored = new Surface(activity, new Host.Settings());
    check(restored.bind() == page, "toolkit lost the active page");
    if (lateDispose) settings.composer.cleanup.dispose();
    check(
        FlymeNavigation.find(activity, true) == nav
            && !nav.suspended
            && NativeUi.current != null
            && ComposeBridge.routes.containsKey(activity),
        "old settings disposal cleared restored state");

    nav.openToolkit(open);
    main.bind();
    restored.composer.cleanup.dispose();
    route.a = Host.Screen.CHAT;
    main.bind();
    check(
        NativeUi.current == null && !ComposeBridge.routes.containsKey(activity),
        "leaving toolkit for chat retained settings state");
    main.composer.cleanup.dispose();
  }

  private static void drafts() {
    FlymePage page = new FlymePage();
    FlymePage.Block first = new FlymePage.Block(page);
    FlymePage.Field title = first.add(new FlymePage.Field(first, "title", "source", false));
    title.setText("draft");
    String[] before = {"native", "custom"};
    FlymePage.Choice choice =
        first.add(new FlymePage.Choice(first, "mode", before, "native", before));
    choice.value.set("custom");
    int[] calls = {0};
    FlymePage.Toggle toggle =
        first.add(new FlymePage.Toggle(first, "enabled", true, on -> calls[0]++));
    toggle.setChecked(false);
    toggle.setChecked(false);
    check(calls[0] == 1 && !toggle.isChecked(), "duplicate toggle callback");
    title.setVisible(false);
    check(!title.visible && title.value.get().equals("draft"), "hidden editor lost its value");

    FlymePage.Block rebuilt = new FlymePage.Block(page);
    String[] after = {"custom", "native"};
    FlymePage.Choice restored = new FlymePage.Choice(rebuilt, "mode", after, "native", after);
    check(restored.getSelectedItemPosition() == 0, "restored choice by index instead of value");
    check(
        new FlymePage.Field(rebuilt, "title", "source", false).value.get().equals("draft"),
        "reordered fields lost draft");
    FlymePage.Block changed = new FlymePage.Block(page);
    check(
        new FlymePage.Field(changed, "title", "updated", false).value.get().equals("updated"),
        "stale draft overwrote new source");
    FlymePage.Block another = new FlymePage.Block(new FlymePage());
    check(
        new FlymePage.Field(another, "title", "source", false).value.get().equals("source"),
        "leaked draft between pages");
  }

  private static void positions() {
    FlymePage page = new FlymePage();
    FlymePage.Block original = new FlymePage.Block(page);
    Host.Scroll scroll = (Host.Scroll) original.scroll();
    scroll.offset = 143;
    original.add(false, c -> {});
    String[] ids = {"a", "b", "c"};
    int[] clicks = {0};
    original.replace("empty", ids.length, i -> ids[i], i -> null, i -> clicks[0]++);
    FlymePage.Results old = original.results;
    old.select(1);
    Host.ListState before = (Host.ListState) original.listState();
    before.e.index = 2; // header, a, then b
    before.e.offset = 37;
    original.savePosition();
    original.replace("empty", 0, i -> null, i -> null, i -> clicks[0]++);
    old.select(1);
    original.results.select(0);
    check(clicks[0] == 1 && original.results.key(0).equals("empty"), "stale result selected");

    FlymePage.Block next = new FlymePage.Block(page);
    Host.Scroll restored = (Host.Scroll) next.scroll();
    check(restored != scroll && restored.offset == 143, "retained old column or lost position");
    next.add(false, c -> {});
    String[] moved = {"x", "y", "a", "b", "c"};
    next.replace("empty", moved.length, i -> moved[i], i -> null, i -> {});
    Host.ListState after = (Host.ListState) next.listState();
    check(
        after != before && after.e.index == 4 && after.e.offset == 37,
        "reordered list lost anchor");
    check(old.key(1).equals(next.results.key(3)), "same item changed key");
    next.savePosition();

    FlymePage.Block noHeader = new FlymePage.Block(page);
    noHeader.add(false, c -> {}).setVisible(false);
    noHeader.replace("empty", ids.length, i -> ids[i], i -> null, i -> {});
    Host.Position pos = ((Host.ListState) noHeader.listState()).e;
    check(pos.index == 1 && pos.offset == 37, "counted hidden header");
    FlymePage.Block shorter = new FlymePage.Block(page);
    shorter.replace("empty", 1, i -> "x", i -> null, i -> {});
    Host.Position last = ((Host.ListState) shorter.listState()).e;
    check(last.index == 0 && last.offset == 0, "removed anchor out of range");
    shorter.replace("empty", 4, i -> i == 3 ? null : "duplicate", i -> null, i -> {});
    for (int i = 0; i < 4; i++) check(shorter.results.key(i).equals(i), "ambiguous row key");
  }

  public static void main(String[] args) throws Throwable {
    FlymeNavigation.install();
    drafts();
    positions();
    chat();
    overlays();
    toolkit(false);
    toolkit(true);
    System.out.println(
        "FlymeNavigationTest: drafts, positions, refresh, back, overlays, toolkit and drawer"
            + " passed");
  }
}
