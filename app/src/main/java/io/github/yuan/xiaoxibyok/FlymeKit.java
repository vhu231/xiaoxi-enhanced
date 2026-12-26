package io.github.yuan.xiaoxibyok;

import static io.github.yuan.xiaoxibyok.FlymeCompose.action;
import static io.github.yuan.xiaoxibyok.FlymeCompose.call;
import static io.github.yuan.xiaoxibyok.FlymeCompose.color;
import static io.github.yuan.xiaoxibyok.FlymeCompose.fn;
import static io.github.yuan.xiaoxibyok.FlymeCompose.lambda;

import java.util.function.Consumer;

/** The settings components and Compose ABI bundled in Xiaoxi 13.2.1. */
final class FlymeKit {
  private static final String LAZY = "androidx.compose.foundation.lazy.";
  private static final String LAYOUT = "androidx.compose.foundation.layout.";
  private static final String UI = "com.flyme.agentos.app.common.ui.";
  private static final String LIST = UI + "components.list.i";
  private static final String NODE = "androidx.compose.ui.node.g";

  private FlymeKit() {}

  private static Object field(String owner, String name) {
    return Reflect.getStaticObjectField(Host.cls(owner), name);
  }

  static void screen(Object c, String title, Runnable back, FlymePage.Block block) {
    Object header =
        lambda(
            c,
            0x584b1001,
            2,
            args -> {
              Object bar = args[0];
              // SettingsContentPage uses the second callback only for the root close icon.
              Object background = Host.make("androidx.compose.ui.graphics.A", color(bar, "n"));
              call(
                  UI + "e",
                  "b",
                  title,
                  action(back),
                  null,
                  null,
                  background,
                  null,
                  null,
                  false,
                  bar,
                  0,
                  0xe8);
              return Host.unit();
            });
    Object body =
        lambda(
            c,
            0x584b1002,
            3,
            args -> {
              Object inner = args[1];
              Object full = call(LAYOUT + "O0", "c", ComposeBridge.modifier());
              Object padded = call(LAYOUT + "h", "u", full, args[0]);
              block.observe();
              FlymePage.Results results = block.results;
              Host.call(inner, "d0", results == null ? 0x584b1010 : 0x584b1020);
              try {
                if (results != null) list(inner, padded, block, results);
                else {
                  Object scrolling =
                      call("androidx.compose.foundation.J", "p", padded, block.scroll(), null, 4);
                  column(inner, scrolling, block::render);
                }
              } finally {
                Host.call(inner, "u");
              }
              return Host.unit();
            });
    // Scaffold supplies the measured app bar height. Union keeps IME and navigation
    // bar padding from being added together while the keyboard is visible.
    Object insets = call(LAYOUT + "g", "e", c);
    Object safe = Host.make(LAYOUT + "R0", Host.field(insets, "g"), Host.field(insets, "b"));
    Object withIme = Host.make(LAYOUT + "R0", safe, Host.field(insets, "c"));
    call(
        "androidx.compose.material3.s4",
        "a",
        null,
        header,
        null,
        null,
        null,
        0,
        color(c, "n"),
        0L,
        withIme,
        body,
        c,
        0x30000030,
        0xbd);
    // The chat overlay is removed when its AnimatedContent leaves composition.
    // Reattach the host's toast layer alongside the scaffold, outside the scrolling column.
    Host.call(field(UI + "components.toast.b", "a"), "a", ComposeBridge.modifier(), c, 0);
  }

  // The host's LazyColumn composes only visible results, plus its prefetch window.
  // Do not mount an empty list while waiting for data on back. That would clamp
  // the restored LazyListState to the first row.
  private static void list(
      Object c, Object padded, FlymePage.Block block, FlymePage.Results results) {
    // A remembered ComposableLambda changes its delegate in place. Give each result
    // set a separate delegate so prefetches can't mix old indices with new rows.
    Object draw =
        fn(
            4,
            args -> {
              int index = (int) args[1];
              Object inner = args[2];
              String[] text = results.count == 0 ? null : results.labels.apply(index);
              if (text == null) note(inner, results.count == 0 ? results.empty : "此条记录无法读取");
              else row(inner, text[0], text[1], () -> results.select(index));
              return Host.unit();
            });
    Object rows = Host.make("androidx.compose.runtime.internal.m", draw, true, 0x584b1021);
    Object header =
        block.hasHeader()
            ? lambda(
                c,
                0x584b1022,
                3,
                args -> {
                  column(args[1], ComposeBridge.modifier(), block::render);
                  return Host.unit();
                })
            : null;
    Object key = fn(1, args -> results.key((int) args[0]));
    Object type = fn(1, ignored -> "row");
    Object content =
        fn(
            1,
            args -> {
              Object scope = args[0];
              if (header != null) call(LAZY + "i", "p", scope, "controls", header, 0);
              Host.call(scope, "q", Math.max(1, results.count), key, type, rows);
              return Host.unit();
            });
    Object padding = Host.make(LAYOUT + "z0", 0f, 0f, 0f, 24f);
    call(
        LAZY + "r",
        "a",
        padded,
        block.listState(),
        padding,
        null,
        null,
        null,
        false,
        null,
        content,
        c,
        0,
        0x1f8);
  }

  // Column is inlined by the host compiler. Emit its layout node with the same
  // measure policy, composition locals, composite key and materialized modifier.
  private static void column(Object c, Object modifier, Consumer<Object> content) {
    Object policy =
        call(
            LAYOUT + "E", "a", field(LAYOUT + "o", "c"), field("androidx.compose.ui.c", "m"), c, 0);
    layout(
        c,
        modifier,
        policy,
        inner -> {
          content.accept(inner);
          space(inner, 24f);
        });
  }

  static void layout(Object c, Object modifier, Object policy, Consumer<Object> content) {
    int key = Long.hashCode(Reflect.getLongField(c, "T"));
    Object locals = Host.call(c, "m");
    Object materialized = call("androidx.compose.ui.a", "c", c, modifier);
    Host.call(c, "h0");
    if (Reflect.getBooleanField(c, "S")) Host.call(c, "l", field(NODE, "b"));
    else Host.call(c, "r0");
    call("androidx.compose.runtime.b", "C", c, policy, field(NODE, "g"));
    call("androidx.compose.runtime.b", "C", c, locals, field(NODE, "f"));
    call("androidx.compose.runtime.b", "C", c, key, field(NODE, "j"));
    call("androidx.compose.runtime.b", "C", c, materialized, field(NODE, "d"));
    content.accept(c);
    Host.call(c, "q", true);
  }

  static void card(Object c, int key, Consumer<Object> children) {
    Object body =
        lambda(
            c,
            key,
            2,
            args -> {
              children.accept(args[0]);
              return Host.unit();
            });
    call(UI + "components.card.a", "a", null, 0f, null, 0L, body, c, 0x6000, 0xf);
  }

  static void section(Object c, String title) {
    call("com.google.android.gms.internal.mlkit_vision_common.T3", "b", title, null, c, 0);
  }

  static void row(Object c, String title, String subtitle, Runnable onClick) {
    if (onClick != null && (subtitle == null || subtitle.isEmpty())) {
      call(
          LIST,
          "a",
          title,
          null,
          null,
          null,
          null,
          false,
          false,
          false,
          null,
          action(onClick),
          c,
          0,
          0,
          0x3fe);
      return;
    }
    // FlymeArrowItem fixes the subtitle to one line. FlymeListItem exposes
    // subtitleMaxLines and a trailing slot for the same 24 dp host drawable.
    Object arrow = onClick == null ? null : lambda(c, 0x584b1003, 3, FlymeKit::arrow);
    call(
        LIST,
        "d",
        title,
        ComposeBridge.modifier(),
        subtitle,
        onClick == null ? Integer.MAX_VALUE : 2,
        true,
        onClick == null ? null : action(onClick),
        0L,
        arrow,
        c,
        0,
        0x84);
  }

  private static Object arrow(Object[] args) {
    Object c = args[1];
    Object painter = call("org.jetbrains.compose.resources.h", "a", call("h.d", "c"), c, 0);
    Object size = call(LAYOUT + "O0", "n", ComposeBridge.modifier(), 24f);
    call("androidx.compose.material3.H2", "a", painter, null, size, color(c, "s"), c, 0, 0);
    return Host.unit();
  }

  static void toggle(Object c, String title, boolean checked, Consumer<Boolean> change) {
    Object callback =
        fn(
            1,
            args -> {
              try {
                change.accept((Boolean) args[0]);
              } catch (Throwable error) {
                NativeUi.error(error);
              }
              return Host.unit();
            });
    call(LIST, "e", title, null, checked, null, false, 0, callback, c, 0, 0x3a);
  }

  private static Object buttonWidth(float vertical) {
    Object padded = call(LAYOUT + "h", "w", ComposeBridge.modifier(), 16f, vertical);
    return call(LAYOUT + "O0", "fillMaxWidth", padded, 1f);
  }

  static void button(Object c, String title, Runnable onClick) {
    call(UI + "components.button.b", "a", 0, c, buttonWidth(12f), title, action(onClick), true);
  }

  static void command(Object c, String title, Runnable onClick, boolean danger) {
    call(
        UI + "components.button.i",
        "a",
        title,
        action(onClick),
        buttonWidth(6f),
        false,
        danger ? color(c, "w") : 0L,
        0L,
        0L,
        null,
        null,
        0f,
        0L,
        0f,
        c,
        0,
        0,
        danger ? 0x1fe8 : 0x1ff8);
  }

  static void note(Object c, String text) {
    paragraph(c, text, "s", 13, 8f);
  }

  static void text(Object c, String text) {
    paragraph(c, text, "q", 16, 12f);
  }

  private static void paragraph(Object c, String text, String ink, int size, float vertical) {
    Object padded = call(LAYOUT + "h", "w", ComposeBridge.modifier(), 16f, vertical);
    Object sp = call("Ck.b", "g", size);
    call(
        "androidx.compose.material3.E6",
        "b",
        text,
        padded,
        color(c, ink),
        sp,
        null,
        null,
        null,
        0L,
        null,
        null,
        call("Ck.b", "g", size + (size == 13 ? 6 : 8)),
        0,
        false,
        0,
        0,
        null,
        null,
        c,
        0,
        0,
        0x3f7e8);
  }

  static void space(Object c, float dp) {
    Object height = call(LAYOUT + "O0", "e", ComposeBridge.modifier(), dp);
    call(LAYOUT + "h", "e", c, height);
  }
}
