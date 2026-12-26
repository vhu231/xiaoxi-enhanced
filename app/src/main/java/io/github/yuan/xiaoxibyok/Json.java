package io.github.yuan.xiaoxibyok;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.*;
import org.json.*;

final class Json {
  static JSONObject obj(String s) {
    try {
      return new JSONObject(s);
    } catch (JSONException e) {
      throw new IllegalArgumentException(e);
    }
  }

  static JSONArray arr(String s) {
    try {
      return new JSONArray(s);
    } catch (JSONException e) {
      throw new IllegalArgumentException(e);
    }
  }

  static JSONObject o(Object... pairs) {
    JSONObject o = new JSONObject();
    for (int i = 0; i < pairs.length; i += 2) put(o, String.valueOf(pairs[i]), pairs[i + 1]);
    return o;
  }

  static JSONObject put(JSONObject o, String k, Object v) {
    try {
      o.put(k, v == null ? JSONObject.NULL : v);
      return o;
    } catch (JSONException e) {
      throw new IllegalArgumentException(e);
    }
  }

  static String pretty(Object o) {
    try {
      return o instanceof JSONObject
          ? ((JSONObject) o).toString(2)
          : o instanceof JSONArray ? ((JSONArray) o).toString(2) : String.valueOf(o);
    } catch (JSONException e) {
      throw new IllegalArgumentException(e);
    }
  }

  // Make a separate display/export copy. The original snapshot must still be usable for execution.
  static String safePretty(Object value) {
    return pretty(displayCopy(value, 0));
  }

  static boolean credential(String key) {
    switch (key.replace("-", "").replace("_", "").toLowerCase(Locale.ROOT)) {
      case "authorization":
      case "proxyauthorization":
      case "apikey":
      case "xapikey":
      case "key":
      case "token":
      case "accesstoken":
      case "refreshtoken":
      case "idtoken":
      case "password":
      case "secret":
      case "clientsecret":
      case "cookie":
      case "setcookie":
      case "headers":
      case "httpheaders":
      case "requestheaders":
        return true;
      default:
        return false;
    }
  }

  static String address(String address) {
    // Treat a bare hostname as an authority too. Never echo parser errors or the original URL.
    String input = address.trim();
    if (input.isEmpty()) return "";
    if (!input.startsWith("//") && !input.matches("[a-zA-Z][a-zA-Z0-9+.-]*://.*"))
      input = "//" + input;
    try {
      URI uri = new URI(input);
      if (uri.getHost() == null) return "（地址已隐藏）";
      String scheme = uri.getScheme() == null ? "" : uri.getScheme() + "://";
      String port = uri.getPort() < 0 ? "" : ":" + uri.getPort();
      return scheme + uri.getHost() + port;
    } catch (URISyntaxException malformed) {
      return "（地址已隐藏）";
    }
  }

  private static Object displayCopy(Object value, int depth) {
    if (depth > 48) return "…";
    if (value instanceof JSONArray) {
      JSONArray source = (JSONArray) value, result = new JSONArray();
      for (int i = 0; i < source.length(); i++) result.put(displayCopy(source.opt(i), depth + 1));
      return result;
    }
    if (!(value instanceof JSONObject)) return value;
    JSONObject source = (JSONObject) value, result = new JSONObject();
    for (Iterator<String> keys = source.keys(); keys.hasNext(); ) {
      String key = keys.next();
      Object item = source.opt(key);
      if (credential(key)) item = "••••";
      else if (item instanceof String && (key.endsWith("_json") || key.equalsIgnoreCase("extra"))) {
        // Task model overrides and MCP definitions store nested JSON as strings.
        String encoded = ((String) item).trim();
        try {
          if (encoded.isEmpty()) item = "";
          else item = encoded.startsWith("[") ? new JSONArray(encoded) : new JSONObject(encoded);
        } catch (JSONException malformed) {
          item = "（无法解析，已隐藏）";
        }
      } else if (item instanceof String
          && (key.equalsIgnoreCase("endpoint") || key.toLowerCase(Locale.ROOT).endsWith("url")))
        item = address((String) item);
      put(result, key, displayCopy(item, depth + 1));
    }
    return result;
  }

  static List<String> strings(JSONArray a) {
    List<String> r = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) r.add(a.optString(i));
    return r;
  }

  static String str(Object o) {
    return o == null ? "" : o.toString();
  }
}
