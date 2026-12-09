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

import org.noear.solon.ai.harness.AbsHarnessExtension;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.harness.command.Command;
import org.noear.solon.codecli.config.admin.ConfigAdminService;
import org.noear.solon.codecli.workspace.WorkspaceContext;
import org.noear.solon.lang.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

/**
 * 配置管理命令扩展：挂接时注册 /llm、/mcp、/openapi 三个命令（取代原 ManagerTalent 的模型工具）。
 *
 * <p>命令不进模型上下文：用户显式输入才执行，不占每轮请求的工具 schema，因此不设功能开关
 * （与 claude-code 的 /mcp、opencode 的 mcp/auth 子命令、ZCode 的 /mcp、/login 一致，均常驻可用）。
 * 安全边界由渠道闸门承担（IM 渠道只读，见 {@link AdminCommand}）。
 * 所属工作区在上下文建成后由 {@link #bindContext} 绑定，绑定前命令不可用。</p>
 *
 * <p>须在构建期以 {@code Builder.extensionAdd} 挂接：命令先于 Markdown 自定义命令注册，
 * 同名的用户 md 命令（如 mcp.md）会被跳过并告警，避免内置管理命令被静默覆盖。</p>
 *
 * @author noear 2026/12/9 created
 */
public class ConfigExtension extends AbsHarnessExtension implements AdminHost {
    private static final Logger LOG = LoggerFactory.getLogger(ConfigExtension.class);

    private final Supplier<? extends Iterable<WorkspaceContext>> allContexts;
    private volatile WorkspaceContext context;
    private final List<Command> commands = new ArrayList<>();

    /**
     * @param allContexts 全部已加载工作区（变更同步用）
     */
    public ConfigExtension(@Nullable Supplier<? extends Iterable<WorkspaceContext>> allContexts) {
        this.allContexts = allContexts == null ? Collections::emptyList : allContexts;
    }

    /**
     * 绑定所属工作区（工作区上下文晚于引擎建成）
     */
    public void bindContext(WorkspaceContext context) {
        this.context = context;
    }

    @Override
    public void onAttach(HarnessEngine engine) {
        bindEngine(engine);

        commands.clear();
        commands.add(new LlmAdminCommand(this));
        commands.add(new McpAdminCommand(this));
        commands.add(new OpenapiAdminCommand(this));

        for (Command command : commands) {
            Command existing = engine.getCommandRegistry().get(command.name());
            if (existing != null) {
                LOG.warn("[Config] Command /{} already registered by {}, built-in admin command skipped",
                        command.name(), existing.getClass().getSimpleName());
                continue;
            }
            engine.getCommandRegistry().register(command);
        }
    }

    /**
     * 已创建的命令（只读）
     */
    public Collection<Command> getCommands() {
        return Collections.unmodifiableList(commands);
    }

    // ==================== AdminHost ====================

    @Override
    public boolean isAvailable() {
        return isEnabled() && context != null;
    }

    @Override
    public ConfigAdminService admin() {
        WorkspaceContext ctx = context;
        if (ctx == null) {
            throw new IllegalStateException("workspace context is not bound yet");
        }
        return new ConfigAdminService(ctx, allContexts);
    }
}
