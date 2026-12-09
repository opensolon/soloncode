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
import org.noear.solon.codecli.config.entity.ModelDo;
import org.noear.solon.core.util.Assert;
import org.noear.solon.lang.Nullable;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * /llm 命令：管理 LLM 模型配置（增删、启停、默认模型）。动词与 /mcp 一致。
 *
 * <p>与 {@code /model} 分工：{@code /model} 只切换当前会话使用的模型（harness 内置，ACP 也依赖它），
 * {@code /llm} 管理模型配置本身。</p>
 *
 * <p>不接收明文 API Key：密钥不应出现在命令文本里（会进终端回显与聊天记录）。用 {@code --key-env <VAR>}
 * 从本进程的环境变量读取（纯终端模式没有设置页，这是唯一不改文件的途径），或到「设置 → 模型」补充。</p>
 *
 * <pre>
 * /llm [list]
 * /llm get &lt;name&gt;
 * /llm add [-s user|workspace] [--standard openai|ollama|anthropic|...] [--key-env VAR] [--default] [--context &lt;len&gt;] [--timeout &lt;s&gt;] &lt;name&gt; &lt;apiUrl&gt; [model]
 * /llm remove &lt;name&gt;
 * /llm enable|disable &lt;name&gt;
 * /llm default &lt;name&gt;
 * </pre>
 *
 * @author noear 2026/12/9 created
 */
public class LlmAdminCommand extends AdminCommand {
    private static final String OPT_STANDARD = "standard";
    private static final String OPT_DEFAULT = "default";
    private static final String OPT_CONTEXT = "context";
    private static final String OPT_TIMEOUT = "timeout";
    private static final String OPT_DISABLED = "disabled";
    private static final String OPT_KEY_ENV = "keyEnv";

    /**
     * 环境变量读取（测试可替换）
     */
    static Function<String, String> envReader = System::getenv;

    private static final CommandArgs.Spec NO_OPTIONS = new CommandArgs.Spec();

    private static final CommandArgs.Spec ADD_SPEC = new CommandArgs.Spec()
            .value(OPT_SCOPE, "-s", "--scope")
            .value(OPT_STANDARD, "--standard")
            .value(OPT_CONTEXT, "--context")
            .value(OPT_TIMEOUT, "--timeout")
            .value(OPT_KEY_ENV, "--key-env")
            .flag(OPT_DEFAULT, "--default")
            .flag(OPT_DISABLED, "--disabled");

    public LlmAdminCommand(AdminHost host) {
        super(host);
        verb("list", false, this::list, "ls", "show");
        verb("get", false, this::get);
        verb("add", true, this::add);
        verb("remove", true, this::remove, "rm", "delete");
        verb("enable", true, ctx -> toggle(ctx, true));
        verb("disable", true, ctx -> toggle(ctx, false));
        verb("default", true, this::setDefault);
    }

    @Override
    public String name() {
        return "llm";
    }

    @Override
    public String description(@Nullable Locale locale) {
        return isZh(locale) ? "管理模型配置（list/add/remove/enable/disable/default）" : "Manage model configs (list/add/remove/enable/disable/default)";
    }

    @Override
    public String[] examples(@Nullable Locale locale) {
        return new String[]{
                "/llm",
                "/llm add --key-env OPENAI_API_KEY --default gpt-5.5 https://api.openai.com/v1",
                "/llm add --standard ollama qwen3 http://127.0.0.1:11434",
                "/llm default gpt",
                "/llm help"
        };
    }

    // ==================== 子命令 ====================

    private void list(Ctx ctx) {
        ctx.args(NO_OPTIONS);
        Map<String, ModelDo> models = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        models.putAll(ctx.admin().models());
        String defaultModel = ctx.admin().defaultModel();

        ctx.title(ctx.t("模型", "Models"));
        if (models.isEmpty()) {
            ctx.dim(ctx.t("  （未配置）", "  (none configured)"));
            ctx.dim(ctx.t("\n添加：/llm add [--key-env VAR] <name> <apiUrl> [model]",
                    "\nAdd one: /llm add [--key-env VAR] <name> <apiUrl> [model]"));
            return;
        }

        for (Map.Entry<String, ModelDo> e : models.entrySet()) {
            printModel(ctx, e.getKey(), e.getValue(), e.getKey().equals(defaultModel), false);
        }
        ctx.dim(ctx.t("\n* 为默认模型。切换会话模型用 /model <name>；详情：/llm get <name>",
                "\n* marks the default model. Switch the session model with /model <name>; details: /llm get <name>"));
    }

    private void get(Ctx ctx) {
        CommandArgs args = ctx.args(NO_OPTIONS);
        requirePositionals(args, 1, 1, "/llm get <name>");
        String name = args.positional(0);
        ModelDo model = requireModel(ctx, name);
        printModel(ctx, name, model, name.equals(ctx.admin().defaultModel()), true);
    }

    private void add(Ctx ctx) {
        CommandArgs args = ctx.args(ADD_SPEC);
        requirePositionals(args, 2, 3, "/llm add [options] <name> <apiUrl> [model]");
        String scope = scopeOf(args);

        String name = args.positional(0);
        String apiUrl = args.positional(1);
        String lower = apiUrl.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") == false && lower.startsWith("https://") == false) {
            throw new CommandArgs.ArgsException("apiUrl must start with http:// or https://: " + apiUrl);
        }

        ModelDo model = new ModelDo();
        model.setName(name);
        model.setApiUrl(apiUrl);
        // 模型 id 缺省与名字相同（多数情况下用户就用模型 id 当名字）
        model.setModel(args.positionalCount() > 2 ? args.positional(2) : name);
        model.setScope(scope);
        model.setEnabled(args.flag(OPT_DISABLED) == false);

        String standard = args.value(OPT_STANDARD);
        if (Assert.isNotEmpty(standard)) {
            model.setStandard(standard.trim());
        }

        String context = args.value(OPT_CONTEXT);
        if (context != null) {
            model.setContextLength(parseContextLength(context));
        }

        String timeout = args.value(OPT_TIMEOUT);
        if (timeout != null) {
            model.setTimeout(Duration.ofSeconds(parseSeconds(timeout)));
        }

        String keyEnv = args.value(OPT_KEY_ENV);
        if (keyEnv != null) {
            model.setApiKey(readKeyEnv(keyEnv.trim()));
        }

        String added = ctx.admin().addModel(model, args.flag(OPT_DEFAULT), false);

        ctx.ok(ctx.t("已添加模型 ", "Added model ") + added + " (" + scope + ")"
                + (args.flag(OPT_DEFAULT) ? ctx.t("，已设为默认", ", set as default") : ""));
        ctx.dim(ctx.t("写入：", "Saved to: ") + scopeFile(ctx, scope));
        if (keyEnv != null) {
            ctx.dim(ctx.t("API Key 已从环境变量 " + keyEnv.trim() + " 读取并保存",
                    "API key read from environment variable " + keyEnv.trim() + " and saved"));
        } else {
            ctx.warn(ctx.t("未设置 API Key：需要时用 --key-env <环境变量> 重新添加，或到「设置 → 模型」为 " + added + " 补充",
                    "No API key set: re-add with --key-env <VAR> if needed, or set it for " + added + " in Settings → Models"));
        }
    }

    private void remove(Ctx ctx) {
        CommandArgs args = ctx.args(NO_OPTIONS);
        requirePositionals(args, 1, 1, "/llm remove <name>");
        String name = args.positional(0);
        requireModel(ctx, name);
        boolean wasDefault = name.equals(ctx.admin().defaultModel());

        ctx.admin().removeModel(name);
        ctx.ok(ctx.t("已删除模型 ", "Removed model ") + name);
        if (wasDefault) {
            ctx.warn(ctx.t("删除的是默认模型，请用 /llm default <name> 重新指定",
                    "The default model was removed; pick a new one with /llm default <name>"));
        }
    }

    private void toggle(Ctx ctx, boolean enabled) {
        CommandArgs args = ctx.args(NO_OPTIONS);
        requirePositionals(args, 1, 1, "/llm " + (enabled ? "enable" : "disable") + " <name>");
        String name = args.positional(0);
        requireModel(ctx, name);

        ctx.admin().setModelEnabled(name, enabled);
        ctx.ok((enabled ? ctx.t("已启用模型 ", "Enabled model ") : ctx.t("已停用模型 ", "Disabled model ")) + name);
    }

    private void setDefault(Ctx ctx) {
        CommandArgs args = ctx.args(NO_OPTIONS);
        requirePositionals(args, 1, 1, "/llm default <name>");
        String name = args.positional(0);
        requireModel(ctx, name);

        ctx.admin().setDefaultModel(name);
        ctx.ok(ctx.t("默认模型已设为 ", "Default model set to ") + name);
    }

    @Override
    protected void printHelp(Ctx ctx) {
        ctx.title("/llm - " + ctx.t("管理模型配置", "Manage model configs"));
        ctx.println(DIM + "  /llm [list]" + RESET + "                        " + ctx.t("列出模型", "List models"));
        ctx.println(DIM + "  /llm get <name>" + RESET + "                    " + ctx.t("查看详情", "Show details"));
        ctx.println(DIM + "  /llm add [options] <name> <apiUrl> [model]" + RESET);
        ctx.println("                                     " + ctx.t("添加模型（model 缺省与 name 相同）", "Add a model (model defaults to name)"));
        ctx.println(DIM + "  /llm remove <name>" + RESET + "                 " + ctx.t("删除模型", "Remove a model"));
        ctx.println(DIM + "  /llm enable|disable <name>" + RESET + "         " + ctx.t("启用 / 停用", "Enable / disable"));
        ctx.println(DIM + "  /llm default <name>" + RESET + "                " + ctx.t("设为默认模型", "Set the default model"));
        ctx.println("");
        ctx.println(BOLD + ctx.t("add 选项", "add options") + RESET);
        ctx.println(DIM + "  -s, --scope <user|workspace>" + RESET + "   " + ctx.t("作用域；缺省 user（全部工作区）", "Scope; defaults to user (all workspaces)"));
        ctx.println(DIM + "  --standard <name>" + RESET + "              " + ctx.t("接口规范：openai、openai-responses、ollama、anthropic、google…；缺省按 OpenAI 兼容接口", "API standard: openai, openai-responses, ollama, anthropic, google...; defaults to OpenAI-compatible"));
        ctx.println(DIM + "  --key-env <VAR>" + RESET + "                " + ctx.t("从本进程的环境变量读取 API Key（不在命令里写明文）", "Read the API key from an environment variable of this process (no plaintext in the command)"));
        ctx.println(DIM + "  --default" + RESET + "                      " + ctx.t("同时设为默认模型", "Also set as the default model"));
        ctx.println(DIM + "  --context <len>" + RESET + "                " + ctx.t("上下文长度，如 128000、256k、1m（也可写在模型名后：glm-5[1m]）", "Context length, e.g. 128000, 256k, 1m (or suffix the model: glm-5[1m])"));
        ctx.println(DIM + "  --timeout <seconds>" + RESET + "            " + ctx.t("超时秒数", "Timeout in seconds"));
        ctx.println(DIM + "  --disabled" + RESET + "                     " + ctx.t("添加但不启用", "Add without enabling"));
        ctx.println("");
        ctx.dim(ctx.t("不接受明文 API Key：用 --key-env，或在「设置 → 模型」中填写；切换会话模型用 /model <name>",
                "Plaintext API keys are not accepted: use --key-env, or set them in Settings → Models. Switch the session model with /model <name>"));
    }

    // ==================== 内部 ====================

    private void printModel(Ctx ctx, String name, ModelDo model, boolean isDefault, boolean detail) {
        String scope = model.getScope() == null ? AgentFlags.SCOPE_USER : model.getScope();
        String state = model.isEnabled() ? "" : " " + DIM + "[DISABLED]" + RESET;
        String mark = isDefault ? GREEN + "* " + RESET : "  ";
        ctx.println(mark + BOLD + name + RESET + " " + DIM + "[" + scope + "]" + RESET + state);

        String standard = model.getStandardOrProvider();
        ctx.println("    " + DIM + "model:" + RESET + " " + model.getModel()
                + (Assert.isEmpty(standard) ? "" : "   " + DIM + "standard:" + RESET + " " + standard));
        ctx.println("    " + DIM + "url:" + RESET + " " + model.getApiUrl());

        if (detail) {
            ctx.println("    " + DIM + "apiKey:" + RESET + " "
                    + (Assert.isEmpty(model.getApiKey()) ? ctx.t("未设置", "not set") : mask(model.getApiKey())));
            if (model.getHeaders() != null && model.getHeaders().isEmpty() == false) {
                ctx.println("    " + DIM + "headers:" + RESET + " " + maskedKeys(model.getHeaders()));
            }
            if (model.getContextLength() > 0) {
                ctx.println("    " + DIM + "context:" + RESET + " " + model.getContextLength());
            }
            if (model.getTimeout() != null) {
                ctx.println("    " + DIM + "timeout:" + RESET + " " + model.getTimeout().getSeconds() + "s");
            }
        }
    }

    private static ModelDo requireModel(Ctx ctx, String name) {
        ModelDo model = ctx.admin().models().get(name);
        if (model == null) {
            throw new CommandArgs.ArgsException("model not found: " + name + " (see /llm list)");
        }
        return model;
    }

    /**
     * 读取环境变量里的 API Key（变量名只认字母、数字、下划线；未设置或为空时报错）
     */
    static String readKeyEnv(String name) {
        if (name.isEmpty() || name.matches("[A-Za-z_][A-Za-z0-9_]*") == false) {
            throw new CommandArgs.ArgsException("invalid environment variable name: " + name);
        }
        String value = envReader.apply(name);
        if (value == null || value.trim().isEmpty()) {
            throw new CommandArgs.ArgsException("environment variable " + name + " is not set");
        }
        return value.trim();
    }

    /**
     * 解析上下文长度：纯数字，或带 k / m 单位（256k、1m）
     */
    static long parseContextLength(String text) {
        String value = text.trim().toLowerCase(Locale.ROOT);
        try {
            double multiplier = 1;
            if (value.endsWith("k")) {
                multiplier = 1_000;
                value = value.substring(0, value.length() - 1);
            } else if (value.endsWith("m")) {
                multiplier = 1_000_000;
                value = value.substring(0, value.length() - 1);
            }
            long length = Math.round(Double.parseDouble(value) * multiplier);
            if (length <= 0) {
                throw new NumberFormatException();
            }
            return length;
        } catch (NumberFormatException e) {
            throw new CommandArgs.ArgsException("context must be a positive length such as 128000, 256k or 1m: " + text);
        }
    }
}
