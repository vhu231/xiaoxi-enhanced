package io.github.yuan.xiaoxibyok;

import java.lang.ref.WeakReference;
import java.util.*;
import org.json.JSONObject;

/** Build a host binding without replacing the user's saved model or credentials. */
final class ModelRoute {
  // The native binding retains its id. Releasing a summary client can release its route too.
  private static final Map<String, Association> associations =
      Collections.synchronizedMap(new WeakHashMap<>());

  static final class Association {
    final WeakReference<Object> owner, binding;
    final Object snapshot, capabilities;
    final String tag;

    Association(Object owner, Object binding, Object snapshot, Object capabilities, String tag) {
      this.owner = new WeakReference<>(owner);
      // A strong binding here would retain the key of the WeakHashMap.
      this.binding = new WeakReference<>(binding);
      this.snapshot = snapshot;
      this.capabilities = capabilities;
      this.tag = tag;
    }
  }

  static Object snapshot(Object original, Object route, Object capabilities) {
    // Validation belongs to the new profile, even when the original one was incomplete.
    Object validation =
        Reflect.callStaticMethod(Host.cls("com.flyme.agentos.llm.impl.routing.n"), "b", route);
    return Host.make(
        "Z6.h",
        route,
        Host.field(original, "b"),
        Host.field(original, "c"),
        Host.field(original, "d"),
        validation,
        capabilities);
  }

  static Object bind(
      Object client, JSONObject settings, Profile profile, String id, String prefix, String tag) {
    Object originalBinding = Host.field(client, "a");
    Object owner = Host.field(originalBinding, "e");
    Object original = Host.call(originalBinding, "c");
    Object source = Host.field(original, "a");
    boolean sameEndpoint = Profile.normalize(Host.text(source, "d")).equals(profile.endpoint);
    String key =
        settings.has("apiKey")
            ? settings.optString("apiKey")
            : sameEndpoint ? Host.text(source, "f") : "";
    Object previous = Host.field(original, "f");
    Object window =
        Profile.inputCap(profile.window, profile.output) > 0
            ? Integer.valueOf(profile.window)
            : previous == null ? null : Host.field(previous, "a");
    Object modalities = Host.field(source, "h"), limits = Host.field(source, "i");
    Object capabilities = Host.make("c7.c0", window, modalities, limits);
    Object route =
        Host.make(
            "F6.K",
            prefix + UUID.randomUUID(),
            Host.field(source, "b"),
            settings.optString("provider", "openai"),
            profile.endpoint,
            profile.model,
            key,
            window,
            modalities,
            limits);
    Object snapshot = snapshot(original, route, capabilities);
    Object binding =
        Host.make("com.flyme.agentos.llm.impl.routing.l", owner, Host.field(originalBinding, "a"), id);
    Reflect.setAdditionalInstanceField(capabilities, tag, profile);
    associations.put(id, new Association(owner, binding, snapshot, capabilities, tag));
    // If the host drops the association, do not silently dispatch to the saved chat provider.
    if (Host.call(binding, "c") != snapshot)
      throw new IllegalStateException("未能绑定独立模型配置");
    return binding;
  }

  static void release(String id) {
    Association association = associations.remove(id);
    if (association == null) return;
    Reflect.setAdditionalInstanceField(association.capabilities, association.tag, null);
    Object binding = association.binding.get();
    if (binding == null) return;
    try {
      Host.call(binding, "invalidate");
    } catch (Throwable error) {
      Xposed.log(error);
    }
  }

  static void install() {
    Xposed.hookAllMethods(
        Host.cls("com.flyme.agentos.llm.impl.routing.o"),
        "c",
        new XC_MethodHook() {
          protected void beforeHookedMethod(MethodHookParam p) {
            if (p.args.length < 2 || !(p.args[1] instanceof String)) return;
            Association association = associations.get(p.args[1]);
            if (association == null || association.owner.get() != p.thisObject) return;
            p.setResult(association.snapshot);
          }
        });
  }
}
