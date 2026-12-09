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

import org.noear.solon.ai.mcp.McpProtocol;
import org.noear.solon.codecli.config.AgentFlags;
import org.noear.solon.codecli.config.McpTypeResolver;
import org.noear.solon.codecli.config.admin.McpConnectService;
import org.noear.solon.codecli.config.entity.McpServerDo;
import org.noear.solon.core.util.Assert;
import org.noear.solon.lang.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * /mcp 命令：管理 MCP 服务。子命令与 claude-code 的 {@code /mcp} 对齐，
 * {@code add} 的参数与官方 {@code claude mcp add} 一致（-t/--transport、-s/--scope、-e/--env、-H/--header、{@code -- <command>}），
 * MCP 服务说明里的安装命令把 {@code claude mcp add} 换成 {@code /mcp add} 即可直接使用。
 * 另有 {@code --protocol auto|legacy|modern}（MCP 2026-07-28 新协议；缺省 auto，与 opencode、ZCode 一致：先探测新协议，不支持时回退旧协议）。
 *
 * <pre>
 * /mcp [list]
 * /mcp get &lt;name&gt;
 * /mcp status [name]
 * /mcp add [-t http|sse|stdio] [-s user|workspace] [-H "K: V"]... &lt;name&gt; &lt;url&gt;
 * /mcp add [-s user|workspace] [-e KEY=VALUE]... &lt;name&gt; -- &lt;command&gt; [args...]
 * /mcp remove &lt;name&gt;
 * /mcp enable &lt;name&gt;
 * /mcp disable &lt;name&gt;
 * </pre>
 *
 * @author noear 2026/12/9 created
 */
public class McpAdminCommand extends AdminCommand {
    private static final String OPT_TRANSPORT = "transport";
    private static final String OPT_ENV = "env";
    private static final String OPT_HEADER = "header";
    private static final String OPT_DESCRIPTION = "description";
    private static final String OPT_TIMEOUT = "timeout";
    private static final String OPT_DISABLED = "disabled";
    private static final String OPT_PROTOCOL = "protocol";

    private static final CommandArgs.Spec NO_OPTIONS = new CommandArgs.Spec();

    private static final CommandArgs.Spec ADD_SPEC = new CommandArgs.Spec()
            .value(OPT_TRANSPORT, "-t", "--transport", "--type")
            .value(OPT_SCOPE, "-s", "--scope")
            .value(OPT_ENV, "-e", "--env")
            .value(OPT_HEADER, "-H", "--header")
            .value(OPT_DESCRIPTION, "--description")
            .value(OPT_TIMEOUT, "--timeout")
            .value(OPT_PROTOCOL, "--protocol")
            .flag(OPT_DISABLED, "--disabled");

    public McpAdminCommand(AdminHost host) {
        super(host);
        verb("list", false, this::list, "ls", "show");
        verb("get", false, this::get);
        verb("status", false, this::status);
        verb("add", true, this::add);
        verb("remove", true, this::remove, "rm", "delete");
        verb("enable", true, ctx -> toggle(ctx, true));
        verb("disable", true, ctx -> toggle(ctx, false));
    }

    @Override
    public String name() {
        return "mcp";
    }

    @Override
    public String description(@Nullable Locale locale) {
        return isZh(locale) ? "管理 MCP 服务（list/add/remove/enable/disable）" : "Manage MCP servers (list/add/remove/enable/disable)";
    }

    @Override
    public String[] examples(@Nullable Locale locale) {
        return new String[]{
                "/mcp",
                "/mcp add -t http notion https://mcp.notion.com/mcp",
                "/mcp add -e API_KEY=xxx airtable -- npx -y airtable-mcp-server",
                "/mcp remove notion",
                "/mcp help"
        };
    }

    // ==================== 子命令 ====================

    private void list(Ctx ctx) {
        ctx.args(NO_OPTIONS);
        Map<String, McpServerDo> servers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        servers.putAll(ctx.admin().mcpServers());

        ctx.title(ctx.t("MCP 服务", "MCP Servers"));
        if (servers.isEmpty()) {
            ctx.dim(ctx.t("  （未配置）", "  (none configured)"));
            ctx.dim(ctx.t("\n添加：/mcp add -t http <name> <url>  或  /mcp add <name> -- <command> [args...]",
                    "\nAdd one: /mcp add -t http <name> <url>  or  /mcp add <name> -- <command> [args...]"));
            return;
        }

        for (Map.Entry<String, McpServerDo> e : servers.entrySet()) {
            printServer(ctx, e.getKey(), e.getValue(), false);
        }
        ctx.dim(ctx.t("\n详情：/mcp get <name>   状态：/mcp status   帮助：/mcp help",
                "\nDetails: /mcp get <name>   Status: /mcp status   Help: /mcp help"));
    }

    private void get(Ctx ctx) {
        CommandArgs args = ctx.args(NO_OPTIONS);
        requirePositionals(args, 1, 1, "/mcp get <name>");
        String name = args.positional(0);
        McpServerDo server = requireServer(ctx, name);
        printServer(ctx, name, server, true);
    }

    private void status(Ctx ctx) {
        CommandArgs args = ctx.args(NO_OPTIONS);
        requirePositionals(args, 0, 1, "/mcp status [name]");
        Map<String, McpServerDo> servers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

        if (args.positionalCount() == 1) {
            String name = args.positional(0);
            servers.put(name, requireServer(ctx, name));
        } else {
            servers.putAll(ctx.admin().mcpServers());
        }

        ctx.title(ctx.t("MCP 连接状态", "MCP Server Status"));
        if (servers.isEmpty()) {
            ctx.dim(ctx.t("  （未配置）", "  (none configured)"));
            return;
        }

        for (Map.Entry<String, McpServerDo> e : servers.entrySet()) {
            McpConnectService.Status status = ctx.admin().mcpStatus(e.getKey());
            StringBuilder line = new StringBuilder("  ").append(e.getKey()).append(' ').append(stateTag(e.getValue(), status));
            if (status != null && McpConnectService.STATE_CONNECTED.equals(status.getState())) {
                line.append(DIM).append("  ").append(status.getToolCount()).append(" tools");
                if (Assert.isNotEmpty(status.getProtocol())) {
                    line.append(" · ").append(status.getProtocol());
                }
                line.append(RESET);
            }
            ctx.println(line.toString());
            if (status != null && Assert.isNotEmpty(status.getMessage())) {
                ctx.println("    " + RED + status.getMessage() + RESET);
            }
        }
    }

    private void add(Ctx ctx) {
        CommandArgs args = ctx.args(ADD_SPEC);
        String scope = scopeOf(args);

        McpServerDo params = new McpServerDo();
        params.setScope(scope);
        params.setEnabled(args.flag(OPT_DISABLED) == false);

        String description = args.value(OPT_DESCRIPTION);
        if (Assert.isNotEmpty(description)) {
            params.setDescription(description.trim());
        }

        String timeout = args.value(OPT_TIMEOUT);
        if (timeout != null) {
            params.setTimeout(Duration.ofSeconds(parseSeconds(timeout)));
        }

        String protocol = args.value(OPT_PROTOCOL);
        if (protocol != null && McpProtocol.isValid(protocol) == false) {
            throw new CommandArgs.ArgsException("protocol must be auto, legacy or modern: " + protocol);
        }
        params.setProtocol(protocol);

        String rawTransport = args.value(OPT_TRANSPORT);
        String transport = rawTransport == null ? null : McpTypeResolver.standardize(rawTransport.trim());
        if (transport != null && McpTypeResolver.isValid(transport) == false) {
            throw new CommandArgs.ArgsException("unsupported transport: " + rawTransport + " (http|sse|stdio)");
        }

        String name;
        if (args.hasRest()) {
            // 本地进程：/mcp add [options] <name> -- <command> [args...]
            requirePositionals(args, 1, 1, "/mcp add [options] <name> -- <command> [args...]");
            if (transport != null && McpTypeResolver.isStdio(transport) == false) {
                throw new CommandArgs.ArgsException("`-- <command>` is only valid for stdio servers");
            }
            if (args.values(OPT_HEADER).isEmpty() == false) {
                throw new CommandArgs.ArgsException("--header is only valid for remote servers");
            }
            List<String> command = args.rest();
            if (command.isEmpty()) {
                throw new CommandArgs.ArgsException("missing command after `--`");
            }

            name = args.positional(0);
            params.setType(McpTypeResolver.TYPE_STDIO);
            params.setCommand(command.get(0));
            if (command.size() > 1) {
                params.setArgs(new ArrayList<>(command.subList(1, command.size())));
            }
            if (args.values(OPT_ENV).isEmpty() == false) {
                params.setEnv(CommandArgs.parseEnv(args.values(OPT_ENV)));
            }
        } else {
            // 远程服务：/mcp add [options] <name> <url>
            requirePositionals(args, 2, 2, "/mcp add [-t http|sse] [options] <name> <url>");
            if (transport != null && McpTypeResolver.isStdio(transport)) {
                throw new CommandArgs.ArgsException("stdio servers need `-- <command> [args...]`");
            }
            if (args.values(OPT_ENV).isEmpty() == false) {
                throw new CommandArgs.ArgsException("--env is only valid for stdio servers");
            }

            name = args.positional(0);
            String url = args.positional(1);
            if (isHttpUrl(url) == false) {
                throw new CommandArgs.ArgsException("url must start with http:// or https://: " + url);
            }

            // 缺省 http（即 streamable），与 claude mcp add 给出 url 时的行为一致
            params.setType(transport == null ? McpTypeResolver.TYPE_STREAMABLE : transport);
            params.setUrl(url);
            if (args.values(OPT_HEADER).isEmpty() == false) {
                params.setHeaders(CommandArgs.parseHeaders(args.values(OPT_HEADER)));
            }
        }

        ctx.admin().addMcpServer(name, params);

        ctx.ok(ctx.t("已添加 MCP 服务 ", "Added MCP server ") + name
                + " (" + McpTypeResolver.displayName(params.getType()) + ", " + protocolLabel(params.getProtocol()) + ", " + scope + ")");
        ctx.dim(ctx.t("写入：", "Saved to: ") + scopeFile(ctx, scope));
        if (params.isEnabled()) {
            ctx.dim(ctx.t("正在后台连接，查看结果：/mcp status " + name,
                    "Connecting in background, check with: /mcp status " + name));
        }
    }

    private void remove(Ctx ctx) {
        CommandArgs args = ctx.args(NO_OPTIONS);
        requirePositionals(args, 1, 1, "/mcp remove <name>");
        String name = args.positional(0);
        requireServer(ctx, name);

        ctx.admin().removeMcpServer(name);
        ctx.ok(ctx.t("已删除 MCP 服务 ", "Removed MCP server ") + name);
    }

    private void toggle(Ctx ctx, boolean enabled) {
        CommandArgs args = ctx.args(NO_OPTIONS);
        requirePositionals(args, 1, 1, "/mcp " + (enabled ? "enable" : "disable") + " <name>");
        String name = args.positional(0);
        requireServer(ctx, name);

        ctx.admin().setMcpEnabled(name, enabled);
        if (enabled) {
            ctx.ok(ctx.t("已启用 MCP 服务 ", "Enabled MCP server ") + name);
            ctx.dim(ctx.t("正在后台连接，查看结果：/mcp status " + name,
                    "Connecting in background, check with: /mcp status " + name));
        } else {
            ctx.ok(ctx.t("已停用 MCP 服务 ", "Disabled MCP server ") + name);
        }
    }

    @Override
    protected void printHelp(Ctx ctx) {
        ctx.title("/mcp - " + ctx.t("管理 MCP 服务", "Manage MCP servers"));
        ctx.println(DIM + "  /mcp [list]" + RESET + "                  " + ctx.t("列出服务", "List servers"));
        ctx.println(DIM + "  /mcp get <name>" + RESET + "              " + ctx.t("查看详情（密钥脱敏）", "Show details (secrets masked)"));
        ctx.println(DIM + "  /mcp status [name]" + RESET + "           " + ctx.t("连接状态", "Connection status"));
        ctx.println(DIM + "  /mcp add [options] <name> <url>" + RESET + "  " + ctx.t("添加远程服务（http/sse）", "Add a remote server (http/sse)"));
        ctx.println(DIM + "  /mcp add [options] <name> -- <command> [args...]" + RESET);
        ctx.println("                               " + ctx.t("添加本地进程服务（stdio）", "Add a local process server (stdio)"));
        ctx.println(DIM + "  /mcp remove <name>" + RESET + "           " + ctx.t("删除服务", "Remove a server"));
        ctx.println(DIM + "  /mcp enable|disable <name>" + RESET + "   " + ctx.t("启用 / 停用", "Enable / disable"));
        ctx.println("");
        ctx.println(BOLD + ctx.t("add 选项", "add options") + RESET);
        ctx.println(DIM + "  -t, --transport <http|sse|stdio>" + RESET + "  " + ctx.t("传输协议；给 url 时缺省 http，给 -- 时为 stdio", "Transport; defaults to http with a url, stdio with --"));
        ctx.println(DIM + "  -s, --scope <user|workspace>" + RESET + "      " + ctx.t("作用域；缺省 user（全部工作区）", "Scope; defaults to user (all workspaces)"));
        ctx.println(DIM + "  -e, --env KEY=VALUE" + RESET + "               " + ctx.t("环境变量（stdio，可重复）", "Environment variable (stdio, repeatable)"));
        ctx.println(DIM + "  -H, --header \"Name: Value\"" + RESET + "        " + ctx.t("请求头（http/sse，可重复）", "Request header (http/sse, repeatable)"));
        ctx.println(DIM + "  --protocol <auto|legacy|modern>" + RESET + "   " + ctx.t("协议版本；缺省 auto（先探测 2026-07-28 新协议，不支持时回退旧协议）", "Protocol; defaults to auto (probes the 2026-07-28 revision, falls back to legacy)"));
        ctx.println(DIM + "  --description <text>" + RESET + "              " + ctx.t("服务描述", "Server description"));
        ctx.println(DIM + "  --timeout <seconds>" + RESET + "               " + ctx.t("超时秒数", "Timeout in seconds"));
        ctx.println(DIM + "  --disabled" + RESET + "                        " + ctx.t("添加但不启用", "Add without enabling"));
        ctx.println("");
        ctx.println(BOLD + ctx.t("示例", "Examples") + RESET);
        ctx.println(DIM + "  /mcp add --transport http notion https://mcp.notion.com/mcp" + RESET);
        ctx.println(DIM + "  /mcp add -t http secure-api https://api.example.com/mcp -H \"Authorization: Bearer xxx\"" + RESET);
        ctx.println(DIM + "  /mcp add -e AIRTABLE_API_KEY=xxx airtable -- npx -y airtable-mcp-server" + RESET);
        ctx.println("");
        ctx.dim(ctx.t("配置文件：~/.soloncode/settings.json（user）、<工作区>/.soloncode/settings.json（workspace）",
                "Config: ~/.soloncode/settings.json (user), <workspace>/.soloncode/settings.json (workspace)"));
    }

    // ==================== 内部 ====================

    private void printServer(Ctx ctx, String name, McpServerDo server, boolean detail) {
        McpConnectService.Status status = ctx.admin().mcpStatus(name);
        String scope = server.getScope() == null ? AgentFlags.SCOPE_USER : server.getScope();
        ctx.println("  " + BOLD + name + RESET + " " + DIM + "[" + scope + "]" + RESET + " " + stateTag(server, status));

        String type = server.getTypeOrTransport();
        if (McpTypeResolver.isStdio(type) || Assert.isEmpty(type)) {
            ctx.println("    " + DIM + "transport:" + RESET + " stdio   " + DIM + "command:" + RESET + " " + commandLine(server));
            if (server.getEnv() != null && server.getEnv().isEmpty() == false) {
                ctx.println("    " + DIM + "env:" + RESET + " " + (detail ? maskedKeys(server.getEnv()) : server.getEnv().size() + " keys"));
            }
        } else {
            ctx.println("    " + DIM + "transport:" + RESET + " " + McpTypeResolver.displayName(type)
                    + "   " + DIM + "url:" + RESET + " " + server.getUrl());
            if (server.getHeaders() != null && server.getHeaders().isEmpty() == false) {
                ctx.println("    " + DIM + "headers:" + RESET + " " + maskedKeys(server.getHeaders()));
            }
        }

        if (detail) {
            String negotiated = status == null ? null : status.getProtocol();
            ctx.println("    " + DIM + "protocol:" + RESET + " " + protocolLabel(server.getProtocol())
                    + (Assert.isNotEmpty(negotiated) && McpProtocol.isAuto(server.getProtocol())
                    ? " " + DIM + "(" + ctx.t("协商结果：", "negotiated: ") + negotiated + ")" + RESET : ""));
            if (Assert.isNotEmpty(server.getDescription())) {
                ctx.println("    " + DIM + "description:" + RESET + " " + server.getDescription());
            }
            if (server.getTimeout() != null) {
                ctx.println("    " + DIM + "timeout:" + RESET + " " + server.getTimeout().getSeconds() + "s");
            }
            if (status != null && Assert.isNotEmpty(status.getMessage())) {
                ctx.println("    " + DIM + "message:" + RESET + " " + RED + status.getMessage() + RESET);
            }
        }
    }

    private static String stateTag(McpServerDo server, McpConnectService.Status status) {
        if (server.isEnabled() == false) {
            return DIM + "[DISABLED]" + RESET;
        }
        if (status == null) {
            return GREEN + "[ENABLED]" + RESET;
        }

        String state = status.getState();
        if (McpConnectService.STATE_CONNECTED.equals(state)) {
            return GREEN + "[CONNECTED]" + RESET;
        }
        if (McpConnectService.STATE_FAILED.equals(state)) {
            return RED + "[FAILED]" + RESET;
        }
        if (McpConnectService.STATE_DISABLED.equals(state)) {
            return DIM + "[DISABLED]" + RESET;
        }
        return YELLOW + "[" + state.toUpperCase(Locale.ROOT) + "]" + RESET;
    }

    private static String commandLine(McpServerDo server) {
        StringBuilder buf = new StringBuilder(server.getCommand() == null ? "" : server.getCommand());
        if (server.getArgs() != null) {
            for (String arg : server.getArgs()) {
                buf.append(' ').append(arg.indexOf(' ') >= 0 ? "\"" + arg + "\"" : arg);
            }
        }
        return buf.toString();
    }

    private static String protocolLabel(@Nullable String protocol) {
        return McpProtocol.isAuto(protocol) ? McpProtocol.AUTO : protocol.trim().toLowerCase(Locale.ROOT);
    }

    private static McpServerDo requireServer(Ctx ctx, String name) {
        McpServerDo server = ctx.admin().mcpServers().get(name);
        if (server == null) {
            throw new CommandArgs.ArgsException("server not found: " + name + " (see /mcp list)");
        }
        return server;
    }

    private static boolean isHttpUrl(String url) {
        String lower = url == null ? "" : url.toLowerCase(Locale.ROOT);
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

}
