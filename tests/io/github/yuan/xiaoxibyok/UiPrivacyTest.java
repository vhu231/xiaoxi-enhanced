package io.github.yuan.xiaoxibyok;

import org.json.JSONArray;
import org.json.JSONObject;

public final class UiPrivacyTest {
  public static void main(String[] args) {
    for (String key :
        new String[] {
          "key",
          "apiKey",
          "API_KEY",
          "x-api-key",
          "accessToken",
          "refresh-token",
          "clientSecret",
          "password",
          "headers",
          "Authorization",
          "Cookie"
        }) {
      if (!Json.credential(key)) throw new AssertionError("unmasked credential field " + key);
    }
    for (String field : new String[] {"input_tokens", "tokens", "output", "model"}) {
      if (Json.credential(field)) throw new AssertionError("lost statistics " + field);
    }
    String host = "https://example.invalid:8443";
    for (String url :
        new String[] {
          host,
          host + "/endpoint",
          host + "?param=value",
          host + "#fragment",
          "https://name:password@example.invalid:8443/path?token=value"
        }) {
      if (!Json.address(url).equals(host)) throw new AssertionError("address disclosure");
    }
    for (String url :
        new String[] {
          "example.invalid:8443/path?param=value",
          "name:password@example.invalid:8443/path",
          "example.invalid:8443?next=https://other.invalid/",
          "  //name:password@example.invalid:8443#fragment  "
        }) {
      if (!Json.address(url).equals("example.invalid:8443"))
        throw new AssertionError("address without scheme disclosed private data");
    }
    if (!Json.address("").isEmpty() || Json.address("name:password@").contains("password"))
      throw new AssertionError("malformed address disclosure");
    System.out.println("UiPrivacyTest: display addresses and protected field names passed");
    // The desktop SDK jar contains stubs. Use app_process on Android for real JSON parsing.
    if (args.length > 0 && "--android-json".equals(args[0])) snapshots();
  }

  private static void snapshots() {
    String sensitive = "private-fixture";
    JSONObject extra = Json.o("temperature", 0.5, "headers", Json.o("Authorization", sensitive));
    JSONObject model = Json.o("extra", extra.toString());
    JSONArray nested = new JSONArray().put(Json.o("apiKey", sensitive, "enabled", true));
    JSONObject snapshot =
        Json.o(
            "modelSnapshot",
            model,
            "steps",
            new JSONArray().put(Json.o("extra", nested.toString())),
            "definition_json",
            Json.o("token", sensitive).toString());
    String original = snapshot.toString();
    String display = Json.safePretty(snapshot);
    if (display.contains(sensitive)
        || !display.contains("temperature")
        || !display.contains("0.5")
        || !display.contains("enabled"))
      throw new AssertionError("embedded task settings were not safely copied");
    if (!original.equals(snapshot.toString())) throw new AssertionError("modified execution data");
    if (Json.safePretty(Json.o("extra", "{" + sensitive)).contains(sensitive))
      throw new AssertionError("unparseable settings were exposed");
    if (!Json.safePretty(Json.o("extra", "")).contains("\"\""))
      throw new AssertionError("empty settings should stay empty");
    System.out.println("UiPrivacyTest: nested JSON and unmodified snapshots passed");
  }
}
