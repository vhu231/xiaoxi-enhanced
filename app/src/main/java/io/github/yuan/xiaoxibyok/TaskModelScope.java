package io.github.yuan.xiaoxibyok;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.json.*;

/** Task-local chat client and budget snapshots, isolated from the saved chat profile. */
final class TaskModelScope implements AutoCloseable {
  // Different model routes can have value-equal capabilities. Tag only this snapshot.
  private static final String MODEL = "xiaoxi.taskModel";
  static final Map<Object, Profile> budgets = Collections.synchronizedMap(new WeakHashMap<>());
  static final Set<String> active = ConcurrentHashMap.newKeySet();

  final String session;
  final Object loop, originalClient, binding, budget;
  final String associationId;
  final Profile profile;

  static JSONObject snapshot(JSONObject configuration) throws JSONException {
    JSONObject copy = new JSONObject(configuration.toString());
    JSONArray steps = copy.getJSONArray("steps");
    for (int i = 0; i < steps.length(); i++) {
      JSONObject step = steps.getJSONObject(i);
      if (!step.optString("type").equals("agent")) continue;
      JSONObject model = step.optJSONObject("model");
      if (model == null) model = copy.optJSONObject("model");
      if (model != null) step.put("modelSnapshot", new JSONObject(model.toString()));
    }
    return copy;
  }

  static Profile configuration(Object clientConfig) {
    return (Profile) Reflect.getAdditionalInstanceField(Host.field(clientConfig, "d"), MODEL);
  }

  static Profile budget(Object planner) {
    return budgets.get(planner);
  }

  TaskModelScope(String session, Object sessionObject, JSONObject snapshot) {
    this.session = session;
    profile = new Profile(snapshot, "");
    if (!profile.active() || profile.model.trim().isEmpty())
      throw new IllegalArgumentException("定时任务模型必须配置 endpoint 和 model");
    if (!active.add(session)) throw new IllegalStateException("该任务会话已有执行中的模型配置");
    String id = UUID.randomUUID().toString();
    Object taskBudget = null;
    boolean installed = false;
    try {
      Object taskLoop = Host.field(sessionObject, "d");
      Object original = Host.field(taskLoop, "a");
      Object taskBinding =
          ModelRoute.bind(original, snapshot, profile, id, "xiaoxi-scheduled-", MODEL);
      Object taskClient = Host.call(taskBinding, "b");
      if (taskClient == null) throw new IllegalStateException("定时任务模型客户端尚未就绪");
      taskBudget = Host.field(Host.field(taskLoop, "e"), "b");
      budgets.put(taskBudget, profile);
      Reflect.setObjectField(taskLoop, "a", taskClient);
      loop = taskLoop;
      originalClient = original;
      binding = taskBinding;
      budget = taskBudget;
      associationId = id;
      installed = true;
    } finally {
      if (!installed) {
        if (taskBudget != null) budgets.remove(taskBudget, profile);
        active.remove(session);
        ModelRoute.release(id);
      }
    }
  }

  public void close() {
    try {
      Reflect.setObjectField(loop, "a", originalClient);
    } finally {
      budgets.remove(budget, profile);
      active.remove(session);
      ModelRoute.release(associationId);
    }
  }
}
