package io.github.yuan.xiaoxibyok;

import java.util.*;
import org.json.*;

/** Independent model route for the native summarizer; follows chat only when no override exists. */
final class SummaryModel {
  private static final String MODEL = "xiaoxi.summaryModel";

  static JSONObject configuration() {
    return Store.get("compression", "default").optJSONObject("model");
  }

  static Profile configuration(Object clientConfig) {
    return (Profile) Reflect.getAdditionalInstanceField(Host.field(clientConfig, "d"), MODEL);
  }

  static Object client(Object originalClient, JSONObject snapshot) {
    Profile profile = new Profile(snapshot, "");
    if (!profile.active() || profile.model.trim().isEmpty())
      throw new IllegalArgumentException("摘要模型必须配置 endpoint 和 model");
    String id = UUID.randomUUID().toString();
    Object client = null;
    try {
      Object binding = ModelRoute.bind(originalClient, snapshot, profile, id, "xiaoxi-summary-", MODEL);
      client = Host.call(binding, "b");
      if (client == null) throw new IllegalStateException("摘要模型客户端尚未就绪");
      return client;
    } finally {
      if (client == null) ModelRoute.release(id);
    }
  }

  static void install() {
    Xposed.hookAllConstructors(
        Host.cls(Compression.PREFIX + "k"),
        new XC_MethodHook() {
          protected void beforeHookedMethod(MethodHookParam p) {
            JSONObject model = configuration();
            if (model != null && p.args.length > 0 && p.args[0] != null)
              p.args[0] = client(p.args[0], model);
          }
        });
  }
}
