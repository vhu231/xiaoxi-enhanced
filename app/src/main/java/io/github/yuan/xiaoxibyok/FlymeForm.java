package io.github.yuan.xiaoxibyok;

import java.util.Arrays;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Model settings fields and the single-choice dialog used by tool permissions in 13.2.1. */
final class FlymeForm {
  private static final String UI = "com.flyme.agentos.app.common.ui.";
  private static final String COMPONENTS = UI + "components.";
  private static final String LAYOUT = "androidx.compose.foundation.layout.";
  private static final String MATERIAL = "androidx.compose.material3.";

  private FlymeForm() {}

  // Compose KeyboardType values from the host. Default text fields retain its own options.
  enum Keyboard {
    TEXT(0),
    INTEGER(3),
    ADDRESS(5),
    PASSWORD(7),
    DECIMAL(9);

    final int type;

    Keyboard(int type) {
      this.type = type;
    }
  }

  static void field(
      Object c,
      String label,
      String value,
      boolean multiline,
      Keyboard input,
      Consumer<String> onChange) {
    boolean password = input == Keyboard.PASSWORD;
    Host.call(c, "d0", 0x318a16f2 ^ label.hashCode());
    try {
      Object padded = FlymeCompose.call(LAYOUT + "h", "w", ComposeBridge.modifier(), 16f, 8f);
      Object width = FlymeCompose.call(LAYOUT + "O0", "fillMaxWidth", padded, 1f);
      Object editor =
          FlymeCompose.fn(
              1,
              args -> {
                try {
                  onChange.accept((String) args[0]);
                } catch (Throwable error) {
                  if (password) {
                    // Validation exceptions can contain the entire input.
                    IllegalStateException safe =
                        new IllegalStateException(
                            "密钥修改失败（" + error.getClass().getSimpleName() + "）");
                    safe.setStackTrace(error.getStackTrace());
                    NativeUi.error(safe);
                  } else NativeUi.error(error);
                }
                return Host.unit();
              });
      Object caption =
          FlymeCompose.lambda(
              c,
              0x318a16ef,
              2,
              args -> {
                label(args[0], label);
                return Host.unit();
              });
      // P3.b retains the default-argument bits of the original Kotlin OutlinedTextField.
      int defaults = 0x1dffb8;
      Object transformation = null, keyboard = null;
      if (password) {
        transformation = FlymeCompose.remember(c, 0x318a16f0, FlymeForm::passwordTransformation);
        if (transformation == null) {
          label(c, label + "（安全输入不可用，保留原值）");
          return;
        }
        defaults &= ~0x4000;
      }
      if (input != Keyboard.TEXT) {
        keyboard = Host.make("androidx.compose.foundation.text.p0", input.type, 7, 0x71);
        defaults &= ~0x8000;
      }
      boolean single = password || !multiline;
      // Keep long prompts scrollable within the editor so the following actions stay reachable.
      if (!single) defaults &= ~(0x40000 | 0x80000);
      FlymeCompose.call(
          MATERIAL + "P3",
          "b",
          value,
          editor,
          width,
          true,
          false,
          null,
          caption,
          null,
          null,
          null,
          null,
          transformation,
          keyboard,
          null,
          single,
          single ? 1 : 10,
          single ? 1 : 4,
          FlymeCompose.call(UI + "e", "i"),
          FlymeCompose.call(UI + "e", "h", c),
          c,
          0,
          0,
          defaults);
    } finally {
      Host.call(c, "u");
    }
  }

  private static Object passwordTransformation() {
    // R8 removed the empty constructor. The host itself invokes Object.<init> on this class.
    try {
      return Xposed.module()
          .getInvoker(Object.class.getDeclaredConstructor())
          .newInstanceSpecial(Host.cls("androidx.compose.ui.text.input.t"));
    } catch (ReflectiveOperationException | RuntimeException error) {
      Xposed.log(error);
      return null;
    }
  }

  private static void label(Object c, String label) {
    FlymeCompose.call(
        MATERIAL + "E6",
        "b",
        label,
        null,
        0L,
        0L,
        null,
        null,
        null,
        0L,
        null,
        null,
        0L,
        0,
        false,
        0,
        0,
        null,
        null,
        c,
        0,
        0,
        0x3fffe);
  }

  private static String option(String item) {
    return item == null || item.isEmpty() ? "不指定" : item;
  }

  static void choice(Object c, String title, String[] items, int selected, IntConsumer changed) {
    Host.call(c, "d0", 0x318a16f3 ^ title.hashCode());
    try {
      Object open = FlymeCompose.remember(c, 0x318a16f1, () -> FlymeCompose.state(false));
      int count = items.length;
      String current = selected >= 0 && selected < count ? option(items[selected]) : "暂未指定";
      Object click =
          FlymeCompose.action(
              () -> {
                if (count > 0) FlymeCompose.write(open, true);
              });
      FlymeCompose.call(
          COMPONENTS + "list.i",
          "a",
          title,
          null,
          current,
          null,
          null,
          false,
          false,
          false,
          null,
          click,
          c,
          0,
          0,
          0x3f6);
      if (Boolean.TRUE.equals(FlymeCompose.read(open)) && count > 0) {
        String[] labels = new String[count];
        for (int i = 0; i < count; i++) labels[i] = option(items[i]);
        Object select =
            FlymeCompose.fn(
                2,
                args -> {
                  int index = (Integer) args[0];
                  try {
                    if (index != selected && index >= 0 && index < count) changed.accept(index);
                  } catch (Throwable error) {
                    NativeUi.error(error);
                  } finally {
                    // The second argument starts the host's exit animation, including focus
                    // cleanup.
                    Host.call(args[1], "invoke");
                  }
                  return Host.unit();
                });
        Object mode = Host.make(COMPONENTS + "dialog.X", selected, select);
        Object cancel = Host.make(COMPONENTS + "dialog.p", "取消", null, null, 0x1e);
        Object dismiss = FlymeCompose.action(() -> FlymeCompose.write(open, false));
        FlymeCompose.call(
            COMPONENTS + "dialog.T",
            "l",
            dismiss,
            Arrays.asList(labels),
            mode,
            title,
            null,
            null,
            cancel,
            null,
            null,
            null,
            false,
            null,
            0f,
            c,
            0,
            0,
            0x1fee0);
      }
    } finally {
      Host.call(c, "u");
    }
  }

  static void destructive(Object c, String title, Runnable action) {
    Object open = FlymeCompose.remember(c, 0x318a16f4, () -> FlymeCompose.state(false));
    FlymeKit.command(c, title, () -> FlymeCompose.write(open, true), true);
    if (!Boolean.TRUE.equals(FlymeCompose.read(open))) return;
    Object dismiss = FlymeCompose.action(() -> FlymeCompose.write(open, false));
    Object confirm =
        Host.make(COMPONENTS + "dialog.p", title, FlymeCompose.action(action), null, 0x1c);
    Object cancel = Host.make(COMPONENTS + "dialog.p", "取消", null, null, 0x1e);
    Object red =
        Reflect.getStaticObjectField(Host.cls(COMPONENTS + "dialog.FlymeAlertButtonColor"), "RED");
    FlymeCompose.call(
        COMPONENTS + "dialog.T",
        "c",
        dismiss,
        "确认" + title + "？",
        "此操作无法撤销。",
        null,
        null,
        confirm,
        cancel,
        null,
        red,
        null,
        null,
        false,
        false,
        null,
        c,
        0,
        0,
        0x1fb18);
  }
}
