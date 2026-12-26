package io.github.yuan.xiaoxibyok;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/** One navigation entry. Only the entry and its drafts survive a rebuild, never a Composer. */
final class FlymePage {
  // A LazyListState retains measured nodes. Only numeric positions survive a window change.
  private int scrollY, listIndex, listOffset;
  private String listAnchor;
  final Map<String, Value<?>> drafts = new HashMap<>();
  Runnable rebuild;
  String session;

  // Keep edits when a child just closes. A changed source (e.g. a selected voice) wins.
  static final class Value<T> {
    final T source;
    final Object state;

    Value(T source) {
      this.source = source;
      state = FlymeCompose.state(source);
    }

    @SuppressWarnings("unchecked")
    T get() {
      return (T) FlymeCompose.read(state);
    }

    void set(T value) {
      FlymeCompose.write(state, value);
    }
  }

  // Capture an immutable result per composition. Outgoing or prefetched rows must
  // never index a newer, potentially shorter search result.
  static final class Results {
    final Block owner;
    final String empty;
    final int count;
    final IntFunction<String[]> labels;
    final String[] keys;
    private final IntConsumer selected;

    Results(
        Block owner,
        String empty,
        int count,
        IntFunction<String> id,
        IntFunction<String[]> labels,
        IntConsumer selected) {
      this.owner = owner;
      this.empty = empty;
      this.count = count;
      this.labels = labels;
      this.selected = selected;
      // LazyColumn rejects duplicate keys. Keep positions for missing or ambiguous IDs.
      keys = new String[count];
      Map<String, Integer> first = new HashMap<>();
      for (int i = 0; i < count; i++) {
        String key = id.apply(i);
        if (key == null || key.isEmpty()) continue;
        Integer prior = first.putIfAbsent(key, i);
        if (prior == null) keys[i] = key;
        else keys[prior] = null;
      }
    }

    Object key(int index) {
      if (count == 0) return "empty";
      return keys[index] == null ? index : "row:" + keys[index];
    }

    void select(int index) {
      if (owner.results == this && index >= 0 && index < count) selected.accept(index);
    }
  }

  /** Controls followed by an optional list, loaded independently of the page. */
  static final class Block {
    final FlymePage page;
    final List<Item> items = new ArrayList<>();
    final Map<String, Integer> names = new HashMap<>();
    Results results;
    private Object scroll, listState;
    Object revision;
    int version;

    Block(FlymePage page) {
      this.page = page;
    }

    @SuppressWarnings("unchecked")
    <T> Value<T> value(String name, T source) {
      String id = name + "#" + names.merge(name, 1, Integer::sum);
      Value<?> old = page.drafts.get(id);
      if (old != null && Objects.equals(old.source, source)) return (Value<T>) old;
      Value<T> next = new Value<>(source);
      page.drafts.put(id, next);
      return next;
    }

    void invalidate() {
      if (revision != null) FlymeCompose.write(revision, ++version);
    }

    <T extends Item> T add(T item) {
      items.add(item);
      invalidate();
      return item;
    }

    Item add(boolean grouped, Consumer<Object> draw) {
      return add(new Item(this, grouped, draw));
    }

    void replace(
        String empty,
        int count,
        IntFunction<String> id,
        IntFunction<String[]> labels,
        IntConsumer selected) {
      results = new Results(this, empty, count, id, labels, selected);
      invalidate();
    }

    Object scroll() {
      if (scroll == null) scroll = Host.make("androidx.compose.foundation.v0", page.scrollY);
      return scroll;
    }

    boolean hasHeader() {
      for (Item item : items) if (item.visible) return true;
      return false;
    }

    Object listState() {
      if (listState == null) {
        int index = page.listIndex;
        if (page.listAnchor != null) {
          int current = Arrays.asList(results.keys).indexOf(page.listAnchor);
          if (current >= 0) index = current + (hasHeader() ? 1 : 0);
        }
        int last = Math.max(0, results.count - 1) + (hasHeader() ? 1 : 0);
        listState =
            Host.make(
                "androidx.compose.foundation.lazy.LazyListState",
                Math.min(index, last),
                index > last ? 0 : page.listOffset);
      }
      return listState;
    }

    void savePosition() {
      if (scroll != null) page.scrollY = (int) Host.call(scroll, "h");
      if (listState != null) {
        Object position = Host.field(listState, "e");
        page.listIndex = (int) Host.call(position, "a");
        page.listOffset = (int) Host.call(position, "b");
        int row = page.listIndex - (hasHeader() ? 1 : 0);
        page.listAnchor = row >= 0 && row < results.count ? results.keys[row] : null;
      }
    }

    void observe() {
      if (revision == null) revision = FlymeCompose.state(0);
      FlymeCompose.read(revision);
    }

    void render(Object c) {
      for (int i = 0; i < items.size(); ) {
        Item item = items.get(i);
        if (!item.grouped) {
          item.render(c);
          i++;
          continue;
        }
        int first = i;
        boolean visible = false;
        while (i < items.size() && items.get(i).grouped) visible |= items.get(i++).visible;
        if (!visible) continue;
        int end = i;
        Host.call(c, "d0", item.key ^ 0x10000000);
        try {
          FlymeKit.card(
              c,
              item.key,
              inner -> {
                for (int j = first; j < end; j++) items.get(j).render(inner);
              });
        } finally {
          Host.call(c, "u");
        }
      }
    }
  }

  static class Item {
    final Block parent;
    final int key;
    final boolean grouped;
    boolean visible = true;
    Consumer<Object> draw;

    Item(Block parent, boolean grouped, Consumer<Object> draw) {
      this.parent = parent;
      key = 0x58490000 + parent.items.size();
      this.grouped = grouped;
      this.draw = draw;
    }

    void setVisible(boolean value) {
      if (visible == value) return;
      visible = value;
      parent.invalidate();
    }

    void render(Object c) {
      Host.call(c, "d0", key);
      try {
        if (visible) draw.accept(c);
      } finally {
        Host.call(c, "u");
      }
    }
  }

  static final class Field extends Item {
    final Value<String> value;
    final String label;
    FlymeForm.Keyboard keyboard = FlymeForm.Keyboard.TEXT;
    Consumer<String> changed;

    Field(Block block, String name, String initial, boolean multiline) {
      super(block, false, null);
      label = name;
      value = block.value("field:" + name, initial == null ? "" : initial);
      draw =
          c ->
              FlymeCompose.inline(
                  c,
                  key,
                  editor ->
                      FlymeForm.field(
                          editor, name, value.get(), multiline, keyboard, this::setText));
    }

    Field input(FlymeForm.Keyboard type) {
      keyboard = type;
      return this;
    }

    int integer() {
      try {
        return Integer.parseInt(value.get().trim());
      } catch (NumberFormatException invalid) {
        throw new IllegalArgumentException("请检查“" + label + "”，需要填写整数");
      }
    }

    void setText(String text) {
      value.set(text);
      if (changed != null) changed.accept(text);
    }
  }

  static final class Toggle extends Item {
    final Value<Boolean> value;
    final Consumer<Boolean> changed;

    Toggle(Block block, String name, boolean initial, Consumer<Boolean> changed) {
      super(block, true, null);
      value = block.value("toggle:" + name, initial);
      this.changed = changed;
      draw =
          c ->
              FlymeKit.toggle(
                  c,
                  name,
                  isChecked(),
                  checked -> {
                    NativeUi owner = NativeUi.current;
                    if (owner != null && owner.showing(parent) && !owner.navigation.suspended)
                      setChecked(checked);
                  });
    }

    boolean isChecked() {
      return value.get();
    }

    void setChecked(boolean checked) {
      if (checked == isChecked()) return;
      value.set(checked);
      changed.accept(checked);
    }
  }

  static final class Choice extends Item {
    final List<String> options;
    final Value<String> value;
    Runnable changed;

    Choice(Block block, String name, String[] items, String selected, String[] labels) {
      super(block, true, null);
      if (items.length != labels.length) throw new IllegalArgumentException("选项与标签数不一致");
      options = Arrays.asList(items);
      String first = items.length == 0 ? "" : items[0];
      value = block.value("choice:" + name, options.contains(selected) ? selected : first);
      if (!options.contains(value.get())) value.set(value.source);
      draw =
          c ->
              FlymeForm.choice(
                  c,
                  name,
                  labels,
                  getSelectedItemPosition(),
                  index -> {
                    if (index < 0 || index >= options.size()) return;
                    value.set(options.get(index));
                    if (changed != null) changed.run();
                  });
    }

    int getSelectedItemPosition() {
      return options.indexOf(value.get());
    }

    String getSelectedItem() {
      return value.get();
    }

    void onChange(Runnable callback) {
      changed = callback;
    }
  }
}
