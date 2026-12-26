package io.github.yuan.xiaoxibyok;

import org.json.JSONObject;

/** Resolve and freeze scoped TTS settings before a queued item is synthesized. */
final class TtsPresets {
  static JSONObject resolve(String session, String presetId) {
    String selected = presetId;
    if (selected.isEmpty() && !session.isEmpty())
      selected = Store.get("ttsSession", session).optString("presetId");
    JSONObject preset =
        selected.isEmpty() ? Store.get("tts", "default") : Store.get("ttsPreset", selected);
    if (!selected.isEmpty() && preset.length() == 0)
      throw new IllegalArgumentException("语音预设不存在：" + selected);
    if (preset.optString("provider").equals("custom") && !preset.has("custom"))
      Json.put(preset, "custom", Store.get("ttsCustom", "default"));
    return preset;
  }

  static Object nativeConfig(String session, String presetId) {
    JSONObject preset = resolve(session, presetId);
    boolean nativeProvider = preset.optString("provider", "native").equals("native");
    String voice = preset.optString("voiceId");
    Object current = nativeProvider && voice.isEmpty() ? Host.services.get("ttsConfig") : null;
    if (current != null) voice = Host.text(current, "a");
    float speed = current == null ? 1f : Reflect.getFloatField(current, "b");
    float pitch = current == null ? 1f : Reflect.getFloatField(current, "c");
    String language = current == null ? "auto" : (String) Host.field(current, "d");
    // contextText is specific to the previous utterance. Do not reuse it across sessions.
    Object config =
        Host.make(
            "J8.a0",
            voice.isEmpty() ? "default" : voice,
            nativeProvider ? (float) preset.optDouble("speed", speed) : 1f,
            nativeProvider ? (float) preset.optDouble("pitch", pitch) : 1f,
            preset.optString("language", language),
            null);
    Reflect.setAdditionalInstanceField(config, "xiaoxi.ttsPreset", preset);
    Reflect.setAdditionalInstanceField(config, "xiaoxi.ttsSession", session);
    return config;
  }
}
