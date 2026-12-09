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

import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.harness.command.AbsCommand;
import org.noear.solon.ai.harness.command.CommandInput;
import org.noear.solon.ai.harness.command.CommandOutput;
import org.noear.solon.ai.harness.input.InputOrigin;
import org.noear.solon.codecli.config.AgentFlags;
import org.noear.solon.codecli.config.admin.ConfigAdminException;
import org.noear.solon.codecli.config.admin.ConfigAdminService;
import org.noear.solon.lang.Nullable;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 配置管理命令基类（/llm、/mcp、/openapi），命令组织方式对齐 claude-code 的 {@code /mcp}、{@code /skills}：
 * 一个资源一个命令，子命令为 list / get / add / remove / enable / disable / help，无子命令时等同 list。
 *
 * <ul>
 *   <li>可用性：常驻（命令不进模型上下文，无需功能开关）；仅在所属工作区未就绪时停用；</li>
 *   <li>渠道闸门：改配置的子命令只在本地终端、Web、桌面执行；IM 渠道（微信、钉钉、飞书）只能查看。
 *       stdio 类 MCP 会在宿主机上拉起进程，不能交给远程聊天渠道；</li>
 *   <li>不碰会话：无会话也可执行，会话忙时也可执行（与设置页随时可改一致）。</li>
 * </ul>
 *
 * @author noear 2026/12/9 created
 */
public abstract class AdminCommand extends AbsCommand {
    protected static final String BOLD = "\033[1m";
    protected static final String DIM = "\033[2m";
    protected static final String GREEN = "\033[32m";
    protected static final String YELLOW = "\033[33m";
    protected static final String RED = "\033[31m";
    protected static final String RESET = "\033[0m";

    /**
     * 作用域选项（对齐 claude mcp add 的 -s/--scope；本项目只有 user 与 workspace 两种）
     */
    protected static final String OPT_SCOPE = "scope";

    private final AdminHost host;
    private final Map<String, Verb> verbs = new LinkedHashMap<>();

    protected AdminCommand(AdminHost host) {
        this.host = host;
        verb("help", false, this::printHelp);
    }

    /**
     * 子命令处理器
     */
    @FunctionalInterface
    protected interface Handler {
        void handle(Ctx ctx) throws Exception;
    }

    private static final class Verb {
        final boolean mutating;
        final Handler handler;

        Verb(boolean mutating, Handler handler) {
            this.mutating = mutating;
            this.handler = handler;
        }
    }

    /**
     * 注册子命令
     *
     * @param name     子命令名
     * @param mutating 是否修改配置（受渠道闸门约束）
     * @param handler  处理器
     * @param aliases  别名（如 ls、rm）
     */
    protected final void verb(String name, boolean mutating, Handler handler, String... aliases) {
        Verb verb = new Verb(mutating, handler);
        verbs.put(name, verb);
        for (String alias : aliases) {
            verbs.put(alias, verb);
        }
    }

    // ==================== Command ====================

    @Override
    public boolean isEnabled() {
        return super.isEnabled() && host.isAvailable();
    }

    @Override
    public boolean requiresSession() {
        return false;
    }

    @Override
    public boolean runnableWhenBusy() {
        return true;
    }

    @Override
    public void execute(HarnessEngine engine, CommandInput input, CommandOutput output) throws Exception {
        List<CommandArgs.Token> tokens = CommandArgs.tokenize(CommandArgs.argsText(input.getRawInput(), input.getArgs()));
        String verbName = tokens.isEmpty() ? "list" : tokens.get(0).text.toLowerCase(Locale.ROOT);
        List<CommandArgs.Token> rest = tokens.isEmpty() ? tokens : new ArrayList<>(tokens.subList(1, tokens.size()));

        Ctx ctx = new Ctx(input, output, rest);

        Verb verb = verbs.get(verbName);
        if (verb == null) {
            ctx.error(ctx.t("未知子命令：", "Unknown subcommand: ") + verbName);
            ctx.dim(ctx.t("用法见 /", "See /") + name() + " help");
            return;
        }

        if (verb.mutating && isMutableChannel(input) == false) {
            ctx.error(ctx.t(
                    "/" + name() + " " + verbName + " 只能在本地终端、Web 或桌面端执行（聊天渠道只能查看）",
                    "/" + name() + " " + verbName + " is only available in the terminal, Web or desktop (chat channels are read-only)"));
            return;
        }

        try {
            verb.handler.handle(ctx);
        } catch (ConfigAdminException | CommandArgs.ArgsException e) {
            ctx.error(ctx.t("错误：", "Error: ") + e.getMessage());
            ctx.dim(ctx.t("用法见 /", "See /") + name() + " help");
        }
    }

    /**
     * 是否允许修改配置：本地终端、无渠道来源（桌面、headless）、Web 允许；其它渠道（IM 等）一律只读。
     */
    static boolean isMutableChannel(CommandInput input) {
        if (input.isTerminal()) {
            return true;
        }

        InputOrigin origin = input.getOrigin();
        if (origin == null || origin.getChannel() == null || origin.getChannel().isEmpty()) {
            // 本地无渠道来源（桌面、headless、未带 source 的 Web 请求）
            return true;
        }

        if (origin.isIm()) {
            return false;
        }

        // 允许名单：未知渠道按只读处理，新接入的远程渠道不会自动获得改配置的能力
        return origin.channelIs("web") || origin.channelIs("cli");
    }

    /**
     * 打印帮助（子类实现）
     */
    protected abstract void printHelp(Ctx ctx);

    // ==================== 公共片段 ====================

    /**
     * 解析并校验作用域：缺省 user，只接受 user / workspace
     */
    protected static String scopeOf(CommandArgs args) {
        String scope = args.value(OPT_SCOPE);
        if (scope == null) {
            return AgentFlags.SCOPE_USER;
        }
        scope = scope.trim().toLowerCase(Locale.ROOT);
        if (ConfigAdminService.isValidScope(scope) == false) {
            throw new CommandArgs.ArgsException("scope must be user or workspace: " + scope);
        }
        return scope;
    }

    /**
     * 作用域对应的配置文件（回执里告诉用户写到了哪里）
     */
    protected static String scopeFile(Ctx ctx, String scope) {
        if (AgentFlags.SCOPE_LOCAL.equals(scope)) {
            Path workspace = Paths.get(ctx.admin().workspace().getMeta().getPath()).toAbsolutePath().normalize();
            Path home = Paths.get(AgentFlags.getUserHome()).toAbsolutePath().normalize();
            // 在用户目录下启动时工作区配置与全局配置是同一个文件
            if (workspace.equals(home) == false) {
                return workspace.resolve(".soloncode").resolve("settings.json").toString();
            }
        }
        return "~/.soloncode/settings.json";
    }

    /**
     * 值脱敏：只露出有无，不露出内容
     */
    protected static String mask(@Nullable String value) {
        return value == null || value.isEmpty() ? "" : "****";
    }

    /**
     * 键值表脱敏展示：K1=****, K2=****
     */
    protected static String maskedKeys(@Nullable Map<String, String> map) {
        if (map == null || map.isEmpty()) {
            return "";
        }
        StringBuilder buf = new StringBuilder();
        for (Map.Entry<String, String> e : map.entrySet()) {
            if (buf.length() > 0) {
                buf.append(", ");
            }
            buf.append(e.getKey()).append('=').append(mask(e.getValue()));
        }
        return buf.toString();
    }

    /**
     * 语言是否为中文（未指定语言时按中文，与宿主默认语言一致）
     */
    protected static boolean isZh(@Nullable Locale locale) {
        return locale == null || "zh".equalsIgnoreCase(locale.getLanguage());
    }

    /**
     * 解析正整数秒
     */
    protected static long parseSeconds(String text) {
        try {
            long seconds = Long.parseLong(text.trim());
            if (seconds <= 0) {
                throw new NumberFormatException();
            }
            return seconds;
        } catch (NumberFormatException e) {
            throw new CommandArgs.ArgsException("timeout must be a positive number of seconds: " + text);
        }
    }

    /**
     * 要求给出的位置参数个数在范围内
     */
    protected static void requirePositionals(CommandArgs args, int min, int max, String usage) {
        if (args.positionalCount() < min || args.positionalCount() > max) {
            throw new CommandArgs.ArgsException("usage: " + usage);
        }
    }

    // ==================== 执行上下文 ====================

    /**
     * 一次执行的上下文：参数、输出、语言与配置管理服务
     */
    protected final class Ctx {
        private final CommandInput input;
        private final CommandOutput output;
        private final List<CommandArgs.Token> tokens;
        private final boolean zh;
        private ConfigAdminService admin;

        Ctx(CommandInput input, CommandOutput output, List<CommandArgs.Token> tokens) {
            this.input = input;
            this.output = output;
            this.tokens = tokens;
            this.zh = isZh(input.getLocale());
        }

        public CommandInput input() {
            return input;
        }

        /**
         * 子命令之后的参数，按声明解析
         */
        public CommandArgs args(CommandArgs.Spec spec) {
            return CommandArgs.parse(tokens, spec);
        }

        public ConfigAdminService admin() {
            if (admin == null) {
                admin = host.admin();
            }
            return admin;
        }

        public boolean zh() {
            return zh;
        }

        public String t(String zhText, String enText) {
            return zh ? zhText : enText;
        }

        public void println(String text) {
            output.println(output.color(text));
        }

        public void title(String text) {
            println(BOLD + text + RESET);
        }

        public void dim(String text) {
            println(DIM + text + RESET);
        }

        public void ok(String text) {
            println(GREEN + text + RESET);
        }

        public void warn(String text) {
            println(YELLOW + text + RESET);
        }

        public void error(String text) {
            println(RED + text + RESET);
        }
    }
}
