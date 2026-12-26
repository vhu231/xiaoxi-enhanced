package io.github.yuan.xiaoxibyok;

import io.github.yuan.xiaoxibyok.FlymePage.*;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class McpUi {
  private static final Pattern HTTP_STATUS =
      Pattern.compile("(?i)\\bHTTP(?:/\\d(?:\\.\\d)?)?\\s*[:=]?\\s*([45]\\d{2})\\b");

  final NativeUi ui;

  McpUi(NativeUi ui) {
    this.ui = ui;
  }

  void show() {
    ui.start("MCP 连接器", this::show);
    ui.row("原生安装与授权管理", "市场连接器、账号授权和原生工具包", () -> ui.nativeRoute("工具箱"));
    ui.button("新建 HTTP 连接器", () -> edit(""));
    ui.button(
        "导入 mcpServers JSON",
        () -> FilesUi.read(ui.a, bytes -> edit(new String(bytes, StandardCharsets.UTF_8))));
    ui.note("自定义连接器支持 Streamable HTTP 和 SSE。市场连接器的安装与授权由小溪管理。");
    ui.section("已安装");
    Block target = ui.content;
    Item loading = ui.note("正在加载连接器…");
    ui.work(
        () ->
            Host.query(
                "mcp_store.db",
                "SELECT"
                    + " account_id,mcp_slug,install_origin,connector_status,definition_json,tools_json,extensions_json"
                    + " FROM mcp_connector_installation ORDER BY mcp_slug"),
        result -> {
          if (!ui.showing(target)) return;
          loading.setVisible(false);
          JSONArray rows = (JSONArray) result;
          if (rows.length() == 0) ui.note("暂无已安装连接器");
          for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            ui.row(
                row.optString("mcp_slug"),
                row.optString("connector_status") + " · " + row.optString("install_origin"),
                () -> server(row));
          }
        },
        error -> {
          loading.setVisible(false);
          NativeUi.error(error);
        });
  }

  void edit(String imported) {
    ui.start(imported.isEmpty() ? "新建 HTTP 连接器" : "导入 MCP", () -> edit(imported));
    Field account =
        ui.field("账号作用域（留空使用原生默认）", MainHook.prefs().getString("mcp.account", ""), false);
    Field json =
        ui.field(
            "mcpServers JSON",
            imported.isEmpty()
                ? Json.pretty(
                    Json.o(
                        "mcpServers",
                        Json.o(
                            "my-server",
                            Json.o(
                                "type",
                                "streamable",
                                "url",
                                "https://example.com/mcp",
                                "headers",
                                new JSONObject()))))
                : imported,
            true);
    ui.note("每个服务器可设置 type、url、headers、description 和 disabled。暂不支持 command 或 STDIO。");
    boolean[] installing = {false};
    ui.primary(
        "校验、安装并连接",
        () -> {
          if (installing[0]) return;
          String scope = ui.value(account).trim();
          String body = ui.value(json);
          installing[0] = true;
          ui.work(
              () -> {
                JSONArray results;
                try {
                  results = McpBridge.importServers(scope, body);
                } catch (JSONException invalid) {
                  // Host.work logs before dispatching failures. Never retain the parser's input.
                  throw new IllegalArgumentException("请检查 mcpServers JSON 的格式和必填字段");
                } catch (URISyntaxException invalid) {
                  throw new IllegalArgumentException("请检查连接器的 HTTP 或 HTTPS 地址");
                } catch (IllegalArgumentException invalid) {
                  throw new IllegalArgumentException(
                      "请使用 HTTP 或 HTTPS 地址和 Streamable HTTP 或 SSE 传输");
                }
                MainHook.prefs().edit().putString("mcp.account", scope).apply();
                return results;
              },
              result -> ui.textPage("MCP 安装结果", installReport((JSONArray) result)),
              error -> {
                installing[0] = false;
                NativeUi.error(error);
              });
        });
  }

  // The host flattens setup instructions and server errors into strings that can contain secrets.
  private static String installReport(JSONArray results) {
    JSONArray report = new JSONArray();
    for (int i = 0; i < results.length(); i++) {
      JSONObject row = results.optJSONObject(i);
      String status = row.optString("status");
      JSONObject item =
          Json.o("id", row.optString("id"), "name", row.optString("name"), "status", status);
      if (status.equals("failed") || status.equals("error")) {
        String raw = row.optString("result", row.optString("error"));
        Matcher code = HTTP_STATUS.matcher(raw);
        if (code.find()) Json.put(item, "httpStatus", Integer.parseInt(code.group(1)));
        Json.put(item, "error", failureHint(raw, item.optInt("httpStatus")));
      }
      report.put(item);
    }
    return Json.safePretty(report);
  }

  private static String failureHint(String raw, int status) {
    if (raw.startsWith("CredentialRequired(")
        || raw.contains(", error=AUTH_FAILED,")
        || status == 401
        || status == 403) return "请检查授权和请求头";
    if (raw.contains(", error=INVALID_URL,") || raw.contains(", error=NOT_FOUND,") || status == 404)
      return "请检查连接器地址";
    if (raw.contains(", error=INVALID_PARAMS,")) return "请检查连接参数";
    if (raw.contains(", error=TIMEOUT,") || raw.contains(", error=NETWORK_UNREACHABLE,"))
      return "连接失败，请检查网络或稍后重试";
    if (raw.contains(", error=SERVER_ERROR,") || status >= 500) return "服务端错误，请稍后重试";
    return "安装失败，请检查连接器配置和服务状态";
  }

  void server(JSONObject installation) {
    String account = installation.optString("account_id"), id = installation.optString("mcp_slug");
    ui.start(id, () -> server(installation));
    ui.row("状态", installation.optString("connector_status"), null);
    ui.row("来源与账号", installation.optString("install_origin") + " · " + account, null);
    JSONObject extensions = Json.obj(installation.optString("extensions_json", "{}"));
    boolean custom = extensions.optBoolean("xiaoxiCustom");
    Actions actions = new Actions();
    if (custom) {
      actions.remoteToggle(
          "启用连接器",
          installation.optString("connector_status").equals("ACTIVE"),
          enabled -> {
            McpBridge.setEnabled(account, id, enabled);
            return Host.query(
                "mcp_store.db",
                "SELECT"
                    + " account_id,mcp_slug,install_origin,connector_status,definition_json,tools_json,extensions_json"
                    + " FROM mcp_connector_installation WHERE account_id=? AND mcp_slug=? LIMIT 1",
                account,
                id);
          },
          result -> {
            JSONObject updated = ((JSONArray) result).optJSONObject(0);
            if (updated == null) {
              ui.back();
              return;
            }
            ui.refresh(() -> server(updated));
            if (updated
                .optString("connector_status")
                .equals(installation.optString("connector_status")))
              NativeUi.toast("连接器状态未改变，请检查连接和授权");
            else NativeUi.toast("连接器状态已更新");
          });
      actions.destructive(
          "卸载自定义连接器",
          () ->
              actions.work(
                  () -> McpBridge.disconnect(account, id, true),
                  result -> {
                    NativeUi.toast("已卸载");
                    ui.back();
                  }));
    } else {
      ui.note("这是市场或原生连接器。安装、授权和卸载请使用原生管理页。");
    }
    actions.row("工具与调用", "查看 schema、暴露状态和手动调用", () -> tools(installation));
    actions.row(
        "安装定义",
        "原生 definition、tools 与 extensions",
        () -> ui.textPage("MCP 定义", Json.safePretty(installation)));
  }

  private interface Update {
    Object apply(boolean enabled) throws Exception;
  }

  // Keep navigation and mutations on the same page from racing one another. Back stays available.
  private final class Actions {
    final Block page = ui.content;
    final List<Item> controls = new ArrayList<>();
    final Item progress = ui.note("正在更新…");
    boolean busy;

    Actions() {
      progress.setVisible(false);
    }

    void setBusy(boolean pending) {
      busy = pending;
      progress.setVisible(pending);
      for (Item item : controls) item.setVisible(!pending);
    }

    Runnable guarded(Runnable click) {
      return () -> {
        if (!busy && ui.showing(page)) click.run();
      };
    }

    void row(String title, String description, Runnable click) {
      controls.add(ui.row(title, description, guarded(click)));
    }

    void primary(String title, Runnable click) {
      controls.add(ui.primary(title, guarded(click)));
    }

    void destructive(String title, Runnable click) {
      controls.add(ui.destructive(title, guarded(click)));
    }

    void work(Callable<?> task, Consumer<Object> done) {
      if (busy || !ui.showing(page)) return;
      setBusy(true);
      ui.work(
          task,
          result -> {
            setBusy(false);
            done.accept(result);
          },
          error -> {
            setBusy(false);
            NativeUi.error(error);
          });
    }

    void remoteToggle(String title, boolean initial, Update update, Consumer<Object> done) {
      class Change implements Consumer<Boolean> {
        Toggle control;

        public void accept(Boolean enabled) {
          if (enabled == initial) return;
          // Restore the accepted value before the request can outlive this page's draft.
          control.setChecked(initial);
          work(() -> update.apply(enabled), done);
        }
      }
      Change change = new Change();
      change.control = ui.toggle(title, initial, change);
      change.control.setChecked(initial);
      controls.add(change.control);
    }
  }

  void tools(JSONObject installation) {
    String account = installation.optString("account_id"), id = installation.optString("mcp_slug");
    ui.start("MCP 工具", () -> tools(installation));
    Block target = ui.content;
    Item loading = ui.note("正在加载工具…");
    ui.work(
        () -> McpBridge.tools(account, id),
        result -> {
          if (!ui.showing(target)) return;
          loading.setVisible(false);
          JSONArray tools = (JSONArray) result;
          if (tools.length() == 0) ui.note("连接器尚未返回工具，请先检查连接与授权状态。");
          for (int i = 0; i < tools.length(); i++) {
            JSONObject tool = tools.optJSONObject(i);
            ui.row(
                tool.optString("name"),
                tool.optString("description", tool.optString("title")),
                () -> tool(installation, tool));
          }
        },
        error -> {
          loading.setVisible(false);
          NativeUi.error(error);
        });
  }

  void tool(JSONObject installation, JSONObject tool) {
    String account = installation.optString("account_id"),
        server = installation.optString("mcp_slug");
    String name = tool.optString("name");
    ui.start(name, () -> tool(installation, tool));
    ui.note(tool.optString("description", tool.optString("title")));
    Actions actions = new Actions();
    actions.remoteToggle(
        "允许 Agent 使用此工具",
        tool.optBoolean("enabled", true),
        enabled -> {
          McpBridge.setToolEnabled(account, server, name, enabled);
          return enabled;
        },
        result -> {
          Json.put(tool, "enabled", result);
          ui.refresh(() -> tool(installation, tool));
          NativeUi.toast("工具权限已更新");
        });
    actions.row(
        "输入 schema", "", () -> ui.textPage("工具 schema", Json.pretty(tool.opt("inputSchema"))));
    Field arguments = ui.field("手动调用参数 JSON", "{}", true);
    actions.primary(
        "手动调用",
        () -> {
          JSONObject args;
          try {
            args = new JSONObject(ui.value(arguments));
          } catch (JSONException invalid) {
            throw new IllegalArgumentException("调用参数需要有效的 JSON 对象");
          }
          String session = ui.sid;
          actions.work(
              () -> McpBridge.call(server, name, args, session),
              result -> ui.textPage("MCP 调用结果", String.valueOf(result)));
        });
  }
}
