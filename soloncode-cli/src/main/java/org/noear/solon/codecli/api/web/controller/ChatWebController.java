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
package org.noear.solon.codecli.api.web.controller;

import org.noear.snack4.ONode;
import org.noear.solon.ai.agent.AgentSession;
import org.noear.solon.ai.chat.ChatConfig;
import org.noear.solon.ai.harness.HarnessResult;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.harness.agent.AgentDefinition;
import org.noear.solon.ai.harness.agent.AgentSelections;
import org.noear.solon.ai.harness.command.Command;
import org.noear.solon.ai.i18n.AiI18n;
import org.noear.solon.ai.mount.catalog.SkillDescriptor;
import org.noear.solon.ai.talents.cli.SkillTalent;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.annotation.Param;
import org.noear.solon.codecli.api.web.AbstractWebController;
import org.noear.solon.codecli.api.web.WebGate;
import org.noear.solon.ai.harness.extension.steer.SteerExtension;
import org.noear.solon.ai.harness.extension.steer.SteerReceipt;
import org.noear.solon.codecli.workspace.WorkspaceManager;
import org.noear.solon.codecli.config.entity.GeneralGroupDo;
import org.noear.solon.codecli.util.ReasoningSupportUtil;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.handle.Result;
import org.noear.solon.core.handle.UploadedFile;
import org.noear.solon.core.util.Assert;
import org.noear.solon.core.util.IoUtil;
import org.noear.solon.server.io.LimitedInputException;
import org.noear.solon.server.io.LimitedInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 聊天交互 Controller（原 WebController 的 chat/model/steer 域）。
 *
 * <p>职责：模型与子代理查询/切换、命令提示（hints）、聊天输入、UI 动作回传、运行中插话（steer）。</p>
 */
public class ChatWebController extends AbstractWebController {
    private static final Logger LOG = LoggerFactory.getLogger(ChatWebController.class);

    public ChatWebController(WorkspaceManager workspaceManager) {
        super(workspaceManager);
    }

    /**
     * 查询可用 AI 模型列表及当前选中模型、推理水平。
     * <p>从引擎配置中获取所有可用模型，若指定了 sessionId 则返回该会话当前选中的模型，
     * 否则返回引擎默认主模型。每项附带 supportsReasoning / reasoningEfforts 等能力字段。</p>
     *
     * @param sessionId 可选的会话 ID，用于获取该会话当前选中的模型
     * @return 包含 list、selected、reasoningEffort 的结果对象
     * @throws Exception 会话查询异常
     */
    @Get
    @Mapping("/web/chat/models")
    public Result<Map> models(@Param(value = "sessionId", required = false) String sessionId) throws Exception {
        Map<String, Object> data = new LinkedHashMap<>();
        List<Map> list = new ArrayList<>();

        HarnessEngine currentEngine = engine();
        for (org.noear.solon.ai.chat.ChatConfig config : currentEngine.getModels()) {
            if (config.isEnabled()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("model", config.getModel());
                item.put("name", config.getNameOrModel());
                item.put("provider", config.getProvider());
                item.put("description", config.getDescriptionOrModel());
                item.put("contextLength", config.getContextLength());
                item.put("standard", config.getStandardOrProvider());
                item.put("provider", config.getProvider());
                ReasoningSupportUtil.ModelCapability cap = ReasoningSupportUtil.resolveCapability(config);
                item.putAll(ReasoningSupportUtil.toCapabilityMap(cap));
                list.add(item);
            }
        }
        // 按 model 排序（不是 name）：同一模型的不同供应商排在一起，一个出错时就近切换。
        // 下拉项第二行显示「provider [standard]」，同名模型靠它区分，不再在名称后标注渠道。
        list.sort(ChatWebController::compareModelItem);

        data.put("list", list);

        String selected = "";
        String reasoningEffort = null;
        String thinkingMode = null;

        //全局默认（设置→通用）：新会话、以及未显式表态的老会话都回填到这一层，
        //让 UI 的 pill 直接画成选中态（否则用户仍会看到 auto，觉得“没记住”）。
        GeneralGroupDo general = currentContext().getSettings() == null
                ? null : currentContext().getSettings().getGeneral();
        String globalThinking = general == null ? null : general.getDefaultThinkingMode();
        String globalEffort = general == null ? null : general.getDefaultReasoningEffort();

        if (Assert.isNotEmpty(list)) {
            if (Assert.isNotEmpty(sessionId)) {
                org.noear.solon.ai.agent.AgentSession session = currentEngine.getSession(sessionId);
                selected = currentEngine.getSessionModel(session);

                if (selected != null) {
                    selected = currentEngine.getModelOrDefault(selected).getNameOrModel();
                } else {
                    selected = currentEngine.getModelOrDefault(null).getNameOrModel();
                }

                reasoningEffort = ReasoningSupportUtil.hasExplicitEffort(session)
                        ? ReasoningSupportUtil.getSessionEffort(session)
                        : ReasoningSupportUtil.normalizeEffort(globalEffort);
                thinkingMode = ReasoningSupportUtil.hasExplicitThinkingMode(session)
                        ? ReasoningSupportUtil.getSessionThinkingMode(session)
                        : ReasoningSupportUtil.normalizeThinkingMode(globalThinking);
            } else {
                selected = currentEngine.getModelOrDefault(null).getNameOrModel();
                reasoningEffort = ReasoningSupportUtil.normalizeEffort(globalEffort);
                thinkingMode = ReasoningSupportUtil.normalizeThinkingMode(globalThinking);
            }

            // 防御：默认模型可能被禁用（getModelOrDef 不校验 isEnabled），导致 selected
            // 不在启用列表 list 中，前端 getCurrentModelMeta() 返回 null 后会把
            // 思考模式/推理强度面板隐藏。此处确保 selected 一定落在 list 内。
            if (!containsModelName(list, selected)) {
                selected = (String) list.get(0).get("name");
            }

            //按选中模型能力 clamp：全局设 max 碰上只支持三档的模型时，不能把错档位发给 UI
            reasoningEffort = ReasoningSupportUtil.clampEffort(reasoningEffort, capabilityOf(list, selected));
        }

        data.put("selected", selected);
        data.put("reasoningEffort", reasoningEffort == null ? "" : reasoningEffort);
        data.put("thinkingMode", thinkingMode == null ? "" : thinkingMode);

        // 读取该会话已选中的子代理
        String selectedAgent = "";
        if (Assert.isNotEmpty(sessionId)) {
            try {
                org.noear.solon.ai.agent.AgentSession session = currentEngine.getSession(sessionId);
                String agentVal = currentEngine.getSessionAgent(session);
                selectedAgent = (agentVal != null) ? agentVal : "";
            } catch (Exception ignored) {
                // 会话不存在或已过期
            }
        }
        data.put("selectedAgent", selectedAgent);

        return Result.succeed(data);
    }

    /**
     * 模型下拉排序：model（为空时用 name，与前端 modelDisplayName 同口径）→ provider → name，均忽略大小写。
     */
    public static int compareModelItem(Map a, Map b) {
        int c = textOf(a, "model", "name").compareToIgnoreCase(textOf(b, "model", "name"));
        if (c == 0) {
            c = textOf(a, "provider", null).compareToIgnoreCase(textOf(b, "provider", null));
        }
        if (c == 0) {
            c = textOf(a, "name", null).compareToIgnoreCase(textOf(b, "name", null));
        }
        return c;
    }

    private static String textOf(Map item, String key, String fallbackKey) {
        Object v = item.get(key);
        String s = v == null ? "" : String.valueOf(v).trim();
        if (s.isEmpty() && fallbackKey != null) {
            return textOf(item, fallbackKey, null);
        }
        return s;
    }

    /**
     * 从已组装的模型列表里取回指定模型的推理能力（避免二次 resolveCapability）。
     */
    @SuppressWarnings("unchecked")
    private static ReasoningSupportUtil.ModelCapability capabilityOf(List<Map> list, String name) {
        ReasoningSupportUtil.ModelCapability cap = new ReasoningSupportUtil.ModelCapability();
        if (name == null || list == null) {
            return cap;
        }
        for (Map item : list) {
            if (name.equals(item.get("name"))) {
                Object supports = item.get("supportsReasoning");
                cap.supportsReasoning = supports instanceof Boolean && (Boolean) supports;
                Object efforts = item.get("reasoningEfforts");
                if (efforts instanceof List) {
                    cap.reasoningEfforts = (List<String>) efforts;
                }
                Object def = item.get("defaultReasoningEffort");
                if (def != null) {
                    cap.defaultReasoningEffort = String.valueOf(def);
                }
                break;
            }
        }
        return cap;
    }

    /**
     * 判断 selected 模型名是否存在于已过滤 enabled 的模型列表中。
     */
    private static boolean containsModelName(List<Map> list, String name) {
        if (name == null || list == null || list.isEmpty()) {
            return false;
        }
        for (Map item : list) {
            if (name.equals(item.get("name"))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 切换指定会话的 AI 模型 / 推理水平 / 思考模式。
     * <p>将选项写入会话上下文并更新快照，后续该会话的 AI 交互将使用新配置。
     * 思考模式（thinkingMode）与推理强度（reasoningEffort）是独立维度。</p>
     *
     * @param sessionId       会话 ID
     * @param modelName       目标模型名称（可选，仅改 effort 时可省略）
     * @param reasoningEffort 推理水平 low|medium|high|max|auto（可选）
     * @param thinkingMode    思考模式 on|off|auto（可选，独立于推理强度）
     * @return 操作结果
     * @throws Exception 会话操作异常
     */
    @Post
    @Mapping("/web/chat/models/select")
    public Result models_select(@Param("sessionId") String sessionId,
                                @Param(value = "modelName", required = false) String modelName,
                                @Param(value = "reasoningEffort", required = false) String reasoningEffort,
                                @Param(value = "thinkingMode", required = false) String thinkingMode) throws Exception {
        String userId = getCurrentUserId();
        org.noear.solon.ai.agent.AgentSession session = sessionManager().getOwnedSession(sessionId, userId);

        if (Assert.isNotEmpty(modelName)) {
            engine().setSessionModel(session, modelName);
        }

        // reasoningEffort 参数出现即写入（含空串表示 auto 清除）
        boolean effortProvided = reasoningEffort != null;
        ReasoningSupportUtil.putSessionEffort(session, reasoningEffort, effortProvided);

        // thinkingMode 参数出现即写入（含空串表示不干预/清除）
        boolean modeProvided = thinkingMode != null;
        ReasoningSupportUtil.putSessionThinkingMode(session, thinkingMode, modeProvided);

        session.updateSnapshot();

        return Result.succeed();
    }

    /**
     * 切换指定会话的子代理选择器状态。
     * <p>将选择写入会话上下文并更新快照，后续请求将使用新配置。</p>
     *
     * @param sessionId 会话 ID
     * @param agentName 目标子代理名称（空值或无效值表示使用主 Agent）
     * @return 操作结果
     */
    @Post
    @Mapping("/web/chat/agents/select")
    public Result agents_select(@Param("sessionId") String sessionId,
                                @Param(value = "agentName", required = false) String agentName) throws Exception {
        String userId = getCurrentUserId();
        org.noear.solon.ai.agent.AgentSession session = sessionManager().getOwnedSession(sessionId, userId);
        engine().setSessionAgent(session, agentName);
        session.updateSnapshot();
        return Result.succeed();
    }

    /**
     * 切换指定会话的技能 / MCP 视野（会话级，长期生效）。
     *
     * <p>只影响有传入的参数：不传 = 不变，传空串 = 清除（回退智能体声明，再回退不限制）。
     * 写入后会随快照持久化，后续该会话的每一轮新消息都自动使用它，包括积压、续发与程序轮次。</p>
     *
     * @param sessionId 会话 ID
     * @param skills    技能标识清单，逗号分隔（可选）
     * @param mcps      MCP 服务名清单，逗号分隔（可选）
     * @return 操作结果
     * @throws Exception 会话操作异常
     */
    @Post
    @Mapping("/web/chat/skills/select")
    public Result skills_select(@Param("sessionId") String sessionId,
                                @Param(value = "skills", required = false) String skills,
                                @Param(value = "mcps", required = false) String mcps) throws Exception {
        String userId = getCurrentUserId();
        AgentSession session = sessionManager().getOwnedSession(sessionId, userId);

        if (skills != null) {
            engine().setSessionSkills(session, splitNames(skills));
        }
        if (mcps != null) {
            engine().setSessionMcps(session, splitNames(mcps));
        }

        session.updateSnapshot();
        return Result.succeed();
    }

    /**
     * 查询指定会话的技能 / MCP 会话级选择（未设置时为 null，表示不限制 / 回退声明）。
     *
     * @param sessionId 会话 ID
     * @return 包含 skills、mcps 的结果对象
     * @throws Exception 会话查询异常
     */
    @Get
    @Mapping("/web/chat/skills")
    public Result<Map> skills(@Param("sessionId") String sessionId) throws Exception {
        String userId = getCurrentUserId();
        AgentSession session = sessionManager().getSessionOrNull(sessionId);

        Map<String, Object> data = new LinkedHashMap<>();
        if (session == null) {
            // 会话尚未建立（例如刚打开的新对话）：查询接口不建会话，避免每切一次对话就多一个空会话目录
            data.put("skills", null);
            data.put("mcps", null);
        } else {
            // 已有会话：沿用归属校验（未认领的顺手认领），再读会话级选择
            session = sessionManager().getOwnedSession(sessionId, userId);
            data.put("skills", engine().getSessionSkills(session));
            data.put("mcps", engine().getSessionMcps(session));
        }
        return Result.succeed(data);
    }

    /** 逗号分隔清单 → 去空去重（顺序保留）；空串返回空集合（语义为清除） */
    private static List<String> splitNames(String text) {
        List<String> names = new ArrayList<>();
        for (String name : text.split(",")) {
            String trimmed = name.trim();
            if (trimmed.isEmpty() == false && names.contains(trimmed) == false) {
                names.add(trimmed);
            }
        }
        return names;
    }

    /**
     * 查询可选的技能与 MCP 服务（输入面板、自动任务选择器共用）。
     *
     * <p>只返回当前可用的：已禁用的技能、未启用的 MCP 服务不进列表（不可选的东西不该出现）。</p>
     * <p>技能给完整 id（兼做前端展示与回传），MCP 只给名字与启用状态（不下发 env / headers）。</p>
     *
     * @return 包含 skills、mcpServers 的结果对象
     */
    @Get
    @Mapping("/web/chat/skills/options")
    public Result<Map> skillsOptions() {
        HarnessEngine harnessEngine = engine();

        List<Map<String, Object>> skills = new ArrayList<>();
        for (SkillDescriptor skill : harnessEngine.getSkills()) {
            boolean allowed = harnessEngine.getSkillCatalog().isAllowed(skill);
            if (allowed == false) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", skill.getId());
            item.put("name", skill.getName());
            item.put("description", skill.getDescription());
            item.put("enabled", allowed);
            skills.add(item);
        }
        Collections.sort(skills, new Comparator<Map<String, Object>>() {
            @Override
            public int compare(Map<String, Object> a, Map<String, Object> b) {
                return String.valueOf(a.get("id")).compareToIgnoreCase(String.valueOf(b.get("id")));
            }
        });

        List<Map<String, Object>> mcpServers = new ArrayList<>();
        for (Map.Entry<String, org.noear.solon.ai.mcp.client.McpServerParameters> entry
                : harnessEngine.getMcpServers().entrySet()) {
            boolean enabled = entry.getValue() != null && entry.getValue().isEnabled();
            if (enabled == false) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", entry.getKey());
            item.put("enabled", enabled);
            mcpServers.add(item);
        }
        Collections.sort(mcpServers, new Comparator<Map<String, Object>>() {
            @Override
            public int compare(Map<String, Object> a, Map<String, Object> b) {
                return String.valueOf(a.get("name")).compareToIgnoreCase(String.valueOf(b.get("name")));
            }
        });

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("skills", skills);
        data.put("mcpServers", mcpServers);
        return Result.succeed(data);
    }

    /**
     * 获取可用的命令和子代理列表。
     * <p>从引擎的命令注册表中获取所有非终端专属的命令，
     * 以及所有已注册的子代理（Agent），合并返回给前端用于命令补全和展示。</p>
     *
     * @return 命令/子代理列表，每项包含 name、description、type（command 或 subagent）
     */
    @Get
    @Mapping("/web/chat/hints")
    public Result<List<Map>> hints(@Param(value = "locale", required = false) String locale) {
        List<Map> data = new ArrayList<>();
        HarnessEngine currentEngine = engine();
        // 命令描述按前端界面语言输出；没传（旧前端、其它调用方）时用引擎语言
        Locale hintLocale = AiI18n.toLocale(locale);
        if (hintLocale == null) {
            hintLocale = currentEngine.getLocale();
        }
        for (Command cmd : currentEngine.getCommandRegistry().all()) {
            if (cmd.terminalOnly()) {
                continue;
            }
            Map<String, String> item = new LinkedHashMap<>();
            item.put("name", cmd.name());
            item.put("description", cmd.description(hintLocale));
            item.put("type", "command");
            data.add(item);
        }

        for (AgentDefinition definition : currentEngine.getAgentManager().getAgents()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", definition.getName());
            // 内置子代理有语言版本，与命令描述同一语言
            item.put("description", currentEngine.getAgentDescription(definition, hintLocale));
            item.put("type", "subagent");
            // 实际生效的声明（已按工具权限与失效项过滤）：选中该智能体时与会话选择累加，工具栏据此展示
            List<String> skills = AgentSelections.skillsOf(currentEngine, definition);
            List<String> mcps = AgentSelections.mcpsOf(currentEngine, definition);
            if (skills != null) {
                item.put("skills", skills);
            }
            if (mcps != null) {
                item.put("mcpServers", mcps);
            }
            // 智能体指定的模型：工具栏选中该智能体时自动切到它并加标识（用户仍可再换）。
            // modelAvailable=false 表示该模型已删除或停用（工具栏不切换，只提示）
            String agentModel = definition.getModel();
            if (Assert.isNotEmpty(agentModel)) {
                ChatConfig agentModelConfig = currentEngine.getModelOrNull(agentModel);
                item.put("model", agentModelConfig == null ? agentModel : agentModelConfig.getNameOrModel());
                item.put("modelAvailable", agentModelConfig != null);
            }
            // 智能体定义的推理强度：工具栏选中该智能体时自动切到它（可再换）
            if (definition.getEffort() != null) {
                item.put("effort", definition.getEffort());
            }
            data.add(item);
        }

        // 每个技能一条（原来按短名去重，同名的第二个在 $ 菜单里选不到）。
        // name 仍是短名（技能市场按它标「已安装」，禁用的也算已安装）；$ 补全插入 ref 并跳过 enabled=false 的：
        // ref 与技能清单同口径（短名唯一时写短名，重名时写完整标识），照抄给 skill 工具就能加载
        for (SkillDescriptor skill : currentEngine.getSkills()) {
            boolean enabled = currentEngine.getSkillCatalog().isAllowed(skill);
            String ref = SkillTalent.referenceName(currentEngine.getSkillCatalog(), skill);

            String desc = skill.getDescription();
            if (desc != null) {
                // 取第一行，并限制最大长度
                int newlineIdx = desc.indexOf('\n');
                if (newlineIdx > 0) {
                    desc = desc.substring(0, newlineIdx);
                }
                if (desc.length() > 30) {
                    desc = desc.substring(0, 30) + "...";
                }
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", skill.getName());
            item.put("ref", ref);
            item.put("enabled", enabled);
            item.put("description", desc);
            String skillId = skill.getId();
            int slash = skillId.indexOf('/');
            item.put("mountAlias", slash > 0 ? skillId.substring(0, slash) : "");
            item.put("type", "skill");
            data.add(item);
        }

        return Result.succeed(data);
    }

    /**
     * 聊天输入入口：解析请求参数后路由到 WebGate 处理。
     * <p>接收用户输入的文本消息、附件文件、模型选择、推理选项和会话标识，
     * 经安全校验后委派给 {@link WebGate#onChatInput} 进行异步 AI 处理。
     * AI 处理结果通过 WebSocket 实时推送到前端，本接口仅返回简单成功响应。</p>
     *
     * @param ctx             Solon 请求上下文，用于读取请求头
     * @param input           用户输入的文本消息
     * @param attachments     上传的附件文件数组，可为 null
     * @param attachmentTypes 附件类型数组，与 attachments 一一对应
     * @param model           指定的 AI 模型名称，可为 null（使用默认模型）
     * @param sessionId       会话 ID，若为空则从请求头 X-Session-Id 获取
     * @param selectedAgent   子代理选择器指定的名称，可为 null 或空（使用主 Agent）
     * @param locale          前端当前界面语言（语言标签，如 en、zh-CN），作为新一轮对话的语言；为空或不合法时用引擎默认语言
     * @return 操作结果（AI 结果通过 WebSocket 推送）
     */
    @Mapping("/web/chat/input")
    public Result chat_input(Context ctx, String input, UploadedFile inputPayload,
                             UploadedFile[] attachments, String attachmentTypes[],
                             String model, String sessionId,
                             @Param(value = "reasoningEffort", required = false) String reasoningEffort,
                             @Param(value = "thinkingMode", required = false) String thinkingMode,
                             @Param(value = "selectedAgent", required = false) String selectedAgent,
                             @Param(value = "locale", required = false) String locale) {
        try {
            // 新版 Web 将长文本作为文件 part 发送，绕开 multipart 普通字段受 readBuffer
            // 大小限制的问题；保留 input 参数以兼容旧页面和其他调用方。
            if (inputPayload != null) {
                try {
                    //不能超过 100k
                    input = IoUtil.transferToString(new LimitedInputStream(inputPayload.getContent(), 100_000));
                } catch (LimitedInputException e) {
                    ctx.status(413);
                    ctx.output(e.getMessage());
                    return null;
                }
            }

            if (sessionId == null || sessionId.isEmpty()) {
                sessionId = ctx.headerOrDefault("X-Session-Id", "web");
            }
            String sessionCwd = ctx.header("X-Session-Cwd");

            if (!isValidSessionId(sessionId)) {
                ctx.status(400);
                ctx.output("Invalid Session ID");
                return null;
            }

            if (Assert.isNotEmpty(sessionCwd)) {
                if (sessionCwd.contains("..")) {
                    ctx.status(400);
                    ctx.output("Invalid Session Cwd");
                    return null;
                }
            }

            if (!canWriteSession(sessionId)) {
                ctx.status(404);
                ctx.output("Session not found");
                return null;
            }
            String hitlAction = ctx.param("hitlAction");
            String hitlCallId = ctx.param("hitlCallId");

            // HITL 审批时，将前端回传的 callUuid 写入 session context，供 WebGate 精确定位决策
            if (Assert.isNotEmpty(hitlAction) && Assert.isNotEmpty(hitlCallId)) {
                String userId = getCurrentUserId();
                sessionManager().getOwnedSession(sessionId, userId).getContext().put(WebGate.CTX_HITL_CALL_ID, hitlCallId);
            }

            // 路由到 WebGate 处理（AI 结果通过 WebSocket 推送到前端）；本轮语言取前端传入的界面语言
            runtimePort().onChatInput(currentContext(), sessionId, sessionCwd, input, model, attachments, attachmentTypes, hitlAction, null,
                    reasoningEffort, thinkingMode, selectedAgent, AiI18n.toLocale(locale));

            // 返回简单 JSON，前端通过 WebSocket 接收 AI 结果
            return Result.succeed();
        } catch (Throwable e) {
            LOG.error("[Web] chat_input error: {}", e.getMessage());
            return Result.failure(500, e.getMessage());
        }
    }

    /**
     * UI 动作回传入口（对应 SAEP 2.0 {@code ui.action}）。
     *
     * <p>前端在 UI 块（{@code ui.render} 渲染）上点击动作时调用本接口，将动作封装为
     * {@code {"__ui_action__":{blockId, actionId, formData}}} 的标准回传结构，并复用既有聊天
     * 输入通道（{@link WebGate#onChatInput}）作为一条用户消息下发，使 Agent 在新一轮中响应该动作。
     * 与 HITL 不同，UI 动作不阻塞原工具：它作为独立的用户回合进入，由 LLM 决定后续行为。</p>
     *
     * @param sessionId  会话 ID，若为空则从请求头 X-Session-Id 获取
     * @param blockId    UI 块实例稳定 ID（与 ui.render 的 blockId 对应），必填
     * @param actionId   动作 ID（与 ui.render 的 actions[].id 对应），必填
     * @param formData   动作附带的表单数据，JSON 对象字符串，可为空
     * @param model      指定的 AI 模型名称，可为 null（使用默认模型）
     * @param selectedAgent 子代理选择器指定的名称，可为 null 或空（使用主 Agent）
     * @param locale     前端当前界面语言，作为新一轮对话的语言；为空或不合法时用引擎默认语言
     * @return 操作结果（Agent 响应通过 WebSocket 推送）
     */
    @Mapping("/web/chat/ui_action")
    public Result chat_ui_action(Context ctx, String sessionId, String blockId, String actionId,
                                 @Param(value = "formData", required = false) String formData,
                                 String model,
                                 @Param(value = "selectedAgent", required = false) String selectedAgent,
                                 @Param(value = "locale", required = false) String locale) {
        try {
            if (sessionId == null || sessionId.isEmpty()) {
                sessionId = ctx.headerOrDefault("X-Session-Id", "web");
            }
            String sessionCwd = ctx.header("X-Session-Cwd");

            if (!isValidSessionId(sessionId)) {
                ctx.status(400);
                ctx.output("Invalid Session ID");
                return null;
            }
            if (Assert.isNotEmpty(sessionCwd) && sessionCwd.contains("..")) {
                ctx.status(400);
                ctx.output("Invalid Session Cwd");
                return null;
            }
            if (Assert.isEmpty(blockId) || Assert.isEmpty(actionId)) {
                ctx.status(400);
                ctx.output("blockId and actionId are required");
                return null;
            }

            if (!canWriteSession(sessionId)) {
                ctx.status(404);
                ctx.output("Session not found");
                return null;
            }

            ONode action = new ONode();
            action.set("blockId", blockId);
            action.set("actionId", actionId);
            if (Assert.isNotEmpty(formData)) {
                try {
                    action.set("formData", ONode.ofJson(formData));
                } catch (Throwable ex) {
                    action.set("formData", new ONode());
                }
            } else {
                action.set("formData", new ONode());
            }
            ONode payload = new ONode();
            payload.set("__ui_action__", action);
            String input = payload.toJson();

            // 复用既有输入通道：作为一条来源为 web 的用户消息下发
            runtimePort().onChatInput(currentContext(), sessionId, sessionCwd, input, model, null, null, null, "web",
                    null, null, selectedAgent, AiI18n.toLocale(locale));

            return Result.succeed();
        } catch (Throwable e) {
            LOG.error("[Web] chat_ui_action error: {}", e.getMessage());
            return Result.failure(500, e.getMessage());
        }
    }

    /**
     * 运行中插话（steer）：向正在运行的会话任务插入一条用户消息。
     *
 * <p>消息存入会话级邮箱（transient，不落快照），由 SteerInterceptor 在下一个推理回合
     * 开始时（onReasonStart 采样边界）注入工作记忆，不打断进行中的模型流与工具调用。
     * 参考方案：docs/steering-inject-plan.md（对齐 Codex steering 三件套）。</p>
     *
     * <p>应答契约：200 STEERED=已接受（下一步生效）；409 NOT_RUNNING=会话空闲，前端回落为普通发送；
     * 409 RUN_CHANGED=runId 与当前运行不符，前端转为排队；409 BOX_FULL=邮箱满；
     * 400 EMPTY_TEXT / TEXT_TOO_LONG=参数非法。</p>
     *
     * @param sessionId 会话 ID
     * @param runId     前端所见的当前运行 ID（可选；来自事件信封 runId，防跨任务错投）
     * @param steerId   前端生成的稳定 ID（可选；旧客户端未传时由后端生成）
     * @param text      插话文本
     * @return 操作结果
     */
    @Post
    @Mapping("/web/chat/steer")
    public Result steerSession(@Param("sessionId") String sessionId,
                               @Param(value = "runId", required = false) String runId,
                               @Param(value = "steerId", required = false) String steerId,
                               @Param("text") String text) {
        if (!isValidSessionId(sessionId)) {
            return Result.failure(400, "Invalid sessionId");
        }
        if (!canWriteSession(sessionId)) return Result.failure(404, "Session not found");
        // 忙态预判保留在宿主侧，因为它是协议语义而非内核判定：
        // 只有「确认在跑」才回 NOT_RUNNING 让前端回落普通发送，与 RUN_CHANGED（转排队）严格区分。
        // 这已经不是"重复判定"——内核的 isBusy 才决定投递是否算数（见下方 steerOnRun 的 offer 后复查）。
        if (!runtimePort().isSessionBusy(engine(), sessionId)) {
            return Result.failure(409, "NOT_RUNNING");
        }

        AgentSession session = engine().getSession(sessionId);
        if (session == null) {
            return Result.failure(409, "NOT_RUNNING");
        }

        // 入参校验、runId 必填、忙判定全部收归内核（SteerExtension.steerOnRun）：
        // 此前这里自己判空/判长/判 runId，与内核的判断完全重叠，
        // 任一上限调整都得改两处。现在宿主只负责把应答码映射成 HTTP 状态。
        SteerExtension steer = steer();
        if (steer == null) {
            // 扩展未装配（能力缺失）与「会话状态不允许」是两回事，不能用 409 混淆
            return Result.failure(503, "STEER_UNAVAILABLE");
        }

        return toSteerResult(steer.steerOnRun(session, runId, steerId, text));
    }

    /**
     * 插话投递 / 撤销结果 → Web 应答（两个端点共用一张码表）。
     *
     * <p>粗码决定 HTTP 状态：INVALID（参数非法，前端提示后不再重试）→ 400，其余失败 → 409；
     * 应答码取细分码（{@code SteerExtension.REASON_*}，与前端约定的 NOT_RUNNING / RUN_CHANGED / BOX_FULL /
     * NOT_PENDING 等同名），没有细分码时取粗码名（DISABLED / NOT_OWNER）。成功时 {@code status} 为
     * {@code okStatus}（投递 STEERED、撤销 CANCELED），字段与旧应答一致。</p>
     */
    private static Result toSteerResult(HarnessResult<SteerReceipt> result, String okStatus) {
        if (result.isOk()) {
            SteerReceipt receipt = result.getValue();
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("status", okStatus);
            if (receipt.getSteerId() != null) {
                data.put("steerId", receipt.getSteerId());
            } else {
                data.put("canceled", receipt.getCanceled());
            }
            data.put("queued", receipt.getPending());
            return Result.succeed(data);
        }
        int status = result.getCode() == HarnessResult.Code.INVALID ? 400 : 409;
        return Result.failure(status, result.getReasonOrCode());
    }

    private static Result toSteerResult(HarnessResult<SteerReceipt> result) {
        return toSteerResult(result, "STEERED");
    }

    /**
     * 撤销一条尚未到达采样边界的运行中插话。
     *
     * <p>只有消息仍在待生效列表时才返回成功；若消费线程已将其取出，则返回 NOT_PENDING，
     * 前端保留待生效项，等待 applied/dropped 终态事件，避免把“已经生效”伪装成“删除成功”。
     * steerId 校验与轮次比对均由内核（{@link SteerExtension#cancelOnRun}）完成，这里只做协议映射。</p>
     */
    @Post
    @Mapping("/web/chat/steer/cancel")
    public Result cancelSteerSession(@Param("sessionId") String sessionId,
                                     @Param(value = "runId", required = false) String runId,
                                     @Param("steerId") String steerId) {
        if (!isValidSessionId(sessionId)) {
            return Result.failure(400, "Invalid sessionId");
        }
        if (!canWriteSession(sessionId)) return Result.failure(404, "Session not found");
        SteerExtension steer = steer();
        if (steer == null) {
            // 与 steerSession 同口径：能力缺失统一 STEER_UNAVAILABLE，前端可用同一判断识别
            return Result.failure(503, "STEER_UNAVAILABLE");
        }

        return toSteerResult(steer.cancelOnRun(engine().getSession(sessionId), runId, steerId), "CANCELED");
    }

    /**
     * 批量撤销待生效插话（前端「清空队列」用）。
     *
     * <p>此前前端逐条调 {@code /web/chat/steer/cancel}：N 轮往返，且中途失败会留下
     * 半截状态（部分已取消、部分还在邮箱）。本端点一次收口，返回实际取消条数。</p>
     *
     * <p>{@code steerIds} 用逗号分隔；省略或为空表示「清空全部待生效插话」。
     * 只有仍在邮箱中的条目计入 {@code canceled}——已被消费的不算取消成功。</p>
     */
    @Post
    @Mapping("/web/chat/steer/cancelAll")
    public Result cancelAllSteerSession(@Param("sessionId") String sessionId,
                                        @Param(value = "steerIds", required = false) String steerIds) {
        if (!isValidSessionId(sessionId)) {
            return Result.failure(400, "Invalid sessionId");
        }
        if (!canWriteSession(sessionId)) return Result.failure(404, "Session not found");

        SteerExtension steer = steer();
        if (steer == null) {
            // 与 steerSession 同口径：能力缺失统一 STEER_UNAVAILABLE，前端可用同一判断识别
            return Result.failure(503, "STEER_UNAVAILABLE");
        }

        org.noear.solon.ai.agent.AgentSession session = engine().getSession(sessionId);
        if (session == null) {
            return Result.failure(409, "NOT_PENDING");
        }

        // 省略 steerIds = 清空全部；空段与前后空白由内核忽略
        List<String> ids = (steerIds == null || steerIds.trim().isEmpty())
                ? null : java.util.Arrays.asList(steerIds.split(","));
        return toSteerResult(steer.cancelPending(session, ids), "CANCELED");
    }

    /**
     * 插话门面（运行中干预统一入口，不再直调静态实现与内部 attrs key）
     */
    private SteerExtension steer() {
        return engine().getExtension(SteerExtension.class).orElse(null);
    }
}
