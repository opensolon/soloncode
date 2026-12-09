/*
 * Copyright 2017-2026 noear.org and authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.noear.solon.codecli.command.admin;

import org.noear.solon.codecli.config.AgentFlags;
import org.noear.solon.codecli.config.entity.ApiSourceDo;
import org.noear.solon.core.util.Assert;
import org.noear.solon.lang.Nullable;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * /openapi 命令：管理 OpenApi 源（把 OpenAPI 规范文档里的接口导入为工具）。动词与 /mcp 一致。
 *
 * <pre>
 * /openapi [list]
 * /openapi get &lt;name&gt;
 * /openapi add [-s user|workspace] [--base &lt;apiBaseUrl&gt;] [-H "K: V"]... &lt;name&gt; &lt;docUrl&gt;
 * /openapi remove &lt;name&gt;
 * /openapi enable|disable &lt;name&gt;
 * </pre>
 *
 * @author noear 2026/12/9 created
 */
public class OpenapiAdminCommand extends AdminCommand {
    private static final String OPT_BASE = "base";
    private static final String OPT_HEADER = "header";
    private static final String OPT_TIMEOUT = "timeout";
    private static final String OPT_DISABLED = "disabled";

    private static final CommandArgs.Spec NO_OPTIONS = new CommandArgs.Spec();

    private static final CommandArgs.Spec ADD_SPEC = new CommandArgs.Spec()
            .value(OPT_SCOPE, "-s", "--scope")
            .value(OPT_BASE, "--base", "--api-base-url")
            .value(OPT_HEADER, "-H", "--header")
            .value(OPT_TIMEOUT, "--timeout")
            .flag(OPT_DISABLED, "--disabled");

    public OpenapiAdminCommand(AdminHost host) {
        super(host);
        verb("list", false, this::list, "ls", "show");
        verb("get", false, this::get);
        verb("add", true, this::add);
        verb("remove", true, this::remove, "rm", "delete");
        verb("enable", true, ctx -> toggle(ctx, true));
        verb("disable", true, ctx -> toggle(ctx, false));
    }

    @Override
    public String name() {
        return "openapi";
    }

    @Override
    public String description(@Nullable Locale locale) {
        return isZh(locale) ? "管理 OpenApi 源（list/add/remove/enable/disable）" : "Manage OpenApi sources (list/add/remove/enable/disable)";
    }

    @Override
    public String[] examples(@Nullable Locale locale) {
        return new String[]{
                "/openapi",
                "/openapi add petstore https://petstore3.swagger.io/api/v3/openapi.json",
                "/openapi add --base https://api.example.com -H \"X-Api-Key: xxx\" demo https://api.example.com/openapi.json",
                "/openapi help"
        };
    }

    // ==================== 子命令 ====================

    private void list(Ctx ctx) {
        ctx.args(NO_OPTIONS);
        Map<String, ApiSourceDo> sources = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        sources.putAll(ctx.admin().apiServers());

        ctx.title(ctx.t("OpenApi 源", "OpenApi Sources"));
        if (sources.isEmpty()) {
            ctx.dim(ctx.t("  （未配置）", "  (none configured)"));
            ctx.dim(ctx.t("\n添加：/openapi add [--base <apiBaseUrl>] <name> <docUrl>",
                    "\nAdd one: /openapi add [--base <apiBaseUrl>] <name> <docUrl>"));
            return;
        }

        for (Map.Entry<String, ApiSourceDo> e : sources.entrySet()) {
            printSource(ctx, e.getKey(), e.getValue(), false);
        }
        ctx.dim(ctx.t("\n详情：/openapi get <name>   帮助：/openapi help",
                "\nDetails: /openapi get <name>   Help: /openapi help"));
    }

    private void get(Ctx ctx) {
        CommandArgs args = ctx.args(NO_OPTIONS);
        requirePositionals(args, 1, 1, "/openapi get <name>");
        String name = args.positional(0);
        printSource(ctx, name, requireSource(ctx, name), true);
    }

    private void add(Ctx ctx) {
        CommandArgs args = ctx.args(ADD_SPEC);
        requirePositionals(args, 2, 2, "/openapi add [options] <name> <docUrl>");
        String scope = scopeOf(args);

        String name = args.positional(0);
        ApiSourceDo source = new ApiSourceDo();
        source.setDocUrl(args.positional(1));
        source.setScope(scope);
        source.setEnabled(args.flag(OPT_DISABLED) == false);

        String base = args.value(OPT_BASE);
        if (Assert.isNotEmpty(base)) {
            source.setApiBaseUrl(base.trim());
        }
        if (args.values(OPT_HEADER).isEmpty() == false) {
            source.setHeaders(CommandArgs.parseHeaders(args.values(OPT_HEADER)));
        }
        String timeout = args.value(OPT_TIMEOUT);
        if (timeout != null) {
            source.setTimeout(Duration.ofSeconds(parseSeconds(timeout)));
        }

        ctx.admin().addApiServer(name, source);

        ctx.ok(ctx.t("已添加 OpenApi 源 ", "Added OpenApi source ") + name + " (" + scope + ")");
        ctx.dim(ctx.t("写入：", "Saved to: ") + scopeFile(ctx, scope));
        if (Assert.isEmpty(source.getApiBaseUrl())) {
            ctx.dim(ctx.t("未指定 --base，接口地址取文档中的 servers 声明",
                    "No --base given: the servers declared in the document are used"));
        }
    }

    private void remove(Ctx ctx) {
        CommandArgs args = ctx.args(NO_OPTIONS);
        requirePositionals(args, 1, 1, "/openapi remove <name>");
        String name = args.positional(0);
        requireSource(ctx, name);

        ctx.admin().removeApiServer(name);
        ctx.ok(ctx.t("已删除 OpenApi 源 ", "Removed OpenApi source ") + name);
    }

    private void toggle(Ctx ctx, boolean enabled) {
        CommandArgs args = ctx.args(NO_OPTIONS);
        requirePositionals(args, 1, 1, "/openapi " + (enabled ? "enable" : "disable") + " <name>");
        String name = args.positional(0);
        requireSource(ctx, name);

        ctx.admin().setApiEnabled(name, enabled);
        ctx.ok((enabled ? ctx.t("已启用 OpenApi 源 ", "Enabled OpenApi source ") : ctx.t("已停用 OpenApi 源 ", "Disabled OpenApi source ")) + name);
    }

    @Override
    protected void printHelp(Ctx ctx) {
        ctx.title("/openapi - " + ctx.t("管理 OpenApi 源", "Manage OpenApi sources"));
        ctx.println(DIM + "  /openapi [list]" + RESET + "                      " + ctx.t("列出 OpenApi 源", "List sources"));
        ctx.println(DIM + "  /openapi get <name>" + RESET + "                  " + ctx.t("查看详情（请求头脱敏）", "Show details (headers masked)"));
        ctx.println(DIM + "  /openapi add [options] <name> <docUrl>" + RESET + "  " + ctx.t("添加（docUrl 指向 OpenAPI JSON/YAML）", "Add (docUrl points to an OpenAPI JSON/YAML)"));
        ctx.println(DIM + "  /openapi remove <name>" + RESET + "               " + ctx.t("删除", "Remove"));
        ctx.println(DIM + "  /openapi enable|disable <name>" + RESET + "       " + ctx.t("启用 / 停用", "Enable / disable"));
        ctx.println("");
        ctx.println(BOLD + ctx.t("add 选项", "add options") + RESET);
        ctx.println(DIM + "  -s, --scope <user|workspace>" + RESET + "   " + ctx.t("作用域；缺省 user（全部工作区）", "Scope; defaults to user (all workspaces)"));
        ctx.println(DIM + "  --base <apiBaseUrl>" + RESET + "            " + ctx.t("接口基础地址（覆盖文档里的 servers）", "API base URL (overrides servers in the document)"));
        ctx.println(DIM + "  -H, --header \"Name: Value\"" + RESET + "     " + ctx.t("请求头（可重复）", "Request header (repeatable)"));
        ctx.println(DIM + "  --timeout <seconds>" + RESET + "            " + ctx.t("超时秒数", "Timeout in seconds"));
        ctx.println(DIM + "  --disabled" + RESET + "                     " + ctx.t("添加但不启用", "Add without enabling"));
    }

    // ==================== 内部 ====================

    private void printSource(Ctx ctx, String name, ApiSourceDo source, boolean detail) {
        String scope = source.getScope() == null ? AgentFlags.SCOPE_USER : source.getScope();
        String state = source.isEnabled() ? "" : " " + DIM + "[DISABLED]" + RESET;
        ctx.println("  " + BOLD + name + RESET + " " + DIM + "[" + scope + "]" + RESET + state);
        ctx.println("    " + DIM + "doc:" + RESET + " " + (source.getDocUrl() == null ? "" : source.getDocUrl()));
        if (Assert.isNotEmpty(source.getApiBaseUrl())) {
            ctx.println("    " + DIM + "base:" + RESET + " " + source.getApiBaseUrl());
        }
        if (source.getHeaders() != null && source.getHeaders().isEmpty() == false) {
            ctx.println("    " + DIM + "headers:" + RESET + " " + maskedKeys(source.getHeaders()));
        }

        if (detail) {
            if (source.getTimeout() != null) {
                ctx.println("    " + DIM + "timeout:" + RESET + " " + source.getTimeout().getSeconds() + "s");
            }
            if (source.getDisallowedTools() != null && source.getDisallowedTools().isEmpty() == false) {
                ctx.println("    " + DIM + "disallowedTools:" + RESET + " " + String.join(", ", source.getDisallowedTools()));
            }
        }
    }

    private static ApiSourceDo requireSource(Ctx ctx, String name) {
        ApiSourceDo source = ctx.admin().apiServers().get(name);
        if (source == null) {
            throw new CommandArgs.ArgsException("source not found: " + name + " (see /openapi list)");
        }
        return source;
    }
}
