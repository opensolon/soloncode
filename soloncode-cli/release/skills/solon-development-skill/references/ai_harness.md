# AI Harness — 智能体马具框架

> 适用场景：HarnessEngine、统一受理入口 `handle`、工具权限、子代理与后台任务、扩展、命令、会话插件（goal/queue/steer/loop）、宿主骨架 HarnessHost。
>
> 目标版本：4.2.0（标注「4.3.0」的为下一版变更）。Agent / Talent / Loop 见 `ai_agent.md`；AI UI / ACP / A2A 见 `ai_protocol_ui.md`。

包名：`org.noear.solon.ai.harness`。通过 `solon-ai-talent-*` 才能组合而成的智能体执行框架（默认能力面向编码场景），可嵌入任意 Java 8+ 项目。

综合示例项目：
- [SolonCode（基于 Java 8 实现的 "Claude Code" 或 "OpenCode"）](https://gitee.com/opensolon/soloncode)
- [SolonClaw（基于 Java 8 实现的 "OpenClaw" 或 "Moltbot"）](https://gitee.com/opensolon/solonclaw)

## 模块与依赖（4.2.0 起拆分）

| Artifact | 内容 | 适用 |
|---|---|---|
| `solon-ai-harness-core` | 引擎、输入、命令、权限、作用域、SPI（包名不变） | 只用引擎，或自己写插件（插件只依赖 core） |
| `solon-ai-harness-goal` / `-queue` / `-steer` / `-loop` | 会话插件：目标、忙时排队、运行中插话、定时循环 | 按需挑选 |
| `solon-ai-harness-memory` | 长期记忆插件 `MemoryExtension`（4.3.0 起取代 `solon-ai-talent-memory`）：文件型记忆，隐藏保留挂载 `@workspace-memory` / `@user-memory`，用通用文件工具读写，只挂主代理，自带 `/memory` | 按需挑选 |
| `solon-ai-harness-host` | 宿主骨架 `HarnessHost`（受理 → 开流 → 终态 → 续发积压） | SaaS、IM、HTTP/SSE、多会话推送 |
| `solon-ai-harness` | **聚合包**（无源码，引齐 core + 全部插件 + host） | 想一次引全的应用 |

```xml
<dependency>
    <groupId>org.noear</groupId>
    <artifactId>solon-ai-harness</artifactId>
</dependency>
```

> 聚合包**不自动装配**：插件上了类路径不会生效，必须构建期 `Builder.extensionAdd(...)` 挂上（见「会话插件」）。

## 构建引擎（流式 Builder）

```java
import org.noear.solon.ai.agent.AgentSession;
import org.noear.solon.ai.agent.AgentSessionProvider;
import org.noear.solon.ai.agent.session.InMemoryAgentSession;
import org.noear.solon.ai.chat.ChatConfig;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.harness.agent.ToolName;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

Map<String, AgentSession> sessionMap = new ConcurrentHashMap<>();
// 4.2.0：getSession(sessionId, parentSessionId, createIfAbsent)
// createIfAbsent=false 且不存在时必须返回 null 且无副作用；parentSessionId 非 null 表示子会话（子代理任务），可存在父会话之下
AgentSessionProvider sessionProvider = (id, parentId, create) -> create
        ? sessionMap.computeIfAbsent(id, InMemoryAgentSession::of)
        : sessionMap.get(id);

HarnessEngine engine = HarnessEngine.of("work", ".soloncode/")   // 工作区, 马具主目录
        .systemPrompt("你是一名 AI 编程助手")
        .sessionProvider(sessionProvider)                           // 必填
        .modelAdd(new ChatConfig().then(cfg -> {
            cfg.setName("deepseek");                                // 模型别名
            cfg.setApiUrl("https://api.deepseek.com");
            cfg.setApiKey(System.getenv("DEEPSEEK_API_KEY"));
            cfg.setModel("deepseek-chat");
            cfg.setContextLength(128_000);
            cfg.setConcurrency(5);                                  // 模型级并发上限（4.2.0，影响后台子任务）
        }))
        .defaultModel("deepseek")
        .toolsAdd(ToolName.TOOL_ALL_FULL)                            // 主代理工具权限
        .build();
```

> STANDALONE（缺省）下 `build()` 只硬校验 `sessionProvider`；没配模型只告警，首次 `handle` 时才报 `chatModel is required`。`deployMode(DeployMode.SERVER)` 在构建期即校验。

## 跑一轮：`handle` + `InputOutcome`（4.2.0 统一入口）

`engine.handle(HarnessInput)` 一次处理命令、HITL 审批、附件、`@子代理` 提及、忙时排队/拒绝。**它只装配不启动推理**，拿到 `TASK` 后由调用方订阅：

```java
import org.noear.solon.ai.harness.input.HarnessInput;
import org.noear.solon.ai.harness.input.InputOutcome;

AgentSession session = engine.getSession("demo");          // 不存在则新建

InputOutcome outcome = engine.handle(HarnessInput.of(session, "看下当前项目结构"));
switch (outcome.getKind()) {
    case TASK:      // 有任务：执行请求（isCommand() 为 true 时先渲染 getCommandOutput()）
        outcome.getRequest().stream().blockLast();          // 冷流，订阅时机由你定；不跑则 outcome.discard()
        break;
    case REPLY:     // 命令回执
        System.out.println(outcome.getCommandOutput());
        break;
    case HITL:      // 审批决策已写入但未续流（看 getPendingHitlCount()）
    case DEFERRED:  // 会话忙，已进积压（getBacklogPosition()）
    case REJECTED:  // 未受理（getRejectReason().code()）
    case IGNORED:   // 无事可做
    default:
        break;
}

// 短任务一次拿文本（只在 TASK 上有意义）
String answer = engine.handle(HarnessInput.of(session, "总结一下这个仓库")).call().getContent();
```

`HarnessInput` 常用装配：

| 方法 | 说明 |
|---|---|
| `of(session, text)` | 会话 + 正文 |
| `selectedModel(name)` / `selectedAgent(name)` / `explicitAgent(name)` | 模型、子代理（优先级 `explicitAgent` > 正文 `@提及` > `selectedAgent`） |
| `selectedSkill(...)` / `selectedMcp(...)` | 本轮技能 / MCP 视野（收窄 + 预加载，不是权限边界） |
| `systemPrompt(String)` | 本轮整体替换系统提示词 |
| `attachments(InputAttachments)` | 多媒体块（`media`）与文件引用（`reference`，只拼 `[附件: path]`） |
| `origin(InputOrigin)` / `terminal(boolean)` | 渠道来源；是否有终端能力（CLI 才开） |
| `commandAware(false)` / `agentAware(false)` | 不识别 `/命令`、`@提及`（程序生成的文本用） |
| `whenBusy(BusyPolicy.QUEUE / STEER / REJECT)` | 会话忙时：进积压（需 queue 插件）/ 插话 / 直接拒绝 |
| `hitl(HITLAction, callId)` + `resume(true)` | 写审批决策并尝试续流 |
| `locale(Locale)` / `scope(InputScope)` / `principal(String)` / `attr(k, v)` | 语言、强制边界、提交者主体、宿主属性 |

```java
// HITL 审批：一次调用写决策 + 续流（审批不带正文）
InputOutcome o = engine.handle(HarnessInput.of(session, null)
        .hitl(HITLAction.APPROVE, callId)       // APPROVE / REJECT / SKIP
        .resume(true));
// 单纯续流时必须用本轮生效代理：.selectedAgent(o.getAgentName())
```

取会话：`getSession(id)` 不存在即新建；`getSessionOrNull(id)` 只取不建；`requireSession(id)` 不存在抛异常（外部传入的 ID 用后两个）。会话工作目录用 `engine.setSessionCwd(session, dir)` / `getSessionCwd(session)`（4.2.0）。

> `engine.prompt(...)` / `resume(...)` 4.2.0 起标 `@Deprecated`（无参 `prompt()` 已移除），新代码一律走 `handle`。

### 停止

```java
engine.interrupt(session, InterruptMode.CANCEL_STREAM);  // 只停当前流、保留积压
engine.interrupt(session, InterruptMode.INTERRUPT_ALL);  // 用户级停止：连带清队列、暂停 goal、停后台子任务
```

取消以 `onComplete` 收尾，不走 `onError`；取消的轮次不推 `RunEndEvent`。

## 核心配置

```java
HarnessEngine engine = HarnessEngine.of("work", ".soloncode/")
        .sessionProvider(sessionProvider)
        .systemPrompt("你是一个 AI 助手")
        .sessionWindowSize(12)
        .compressionThreshold(0.8)      // 只按 Token 比例触发压缩（4.3.0 去掉了消息条数参数）
        .maxTurns(0)                    // 0（缺省）不限；超出后停用工具，让模型用文字收尾
        .toolsAdd(ToolName.TOOL_ALL_FULL)
        .build();
```

构建后可运行时调整（`runtimeMutable` 时；SERVER 模式缺省不可变）：

```java
engine.allowTool("websearch");
engine.disallowTool("bash");
engine.toolPermissionReset(tools, disallowedTools);   // 全量重置，只重建一次主代理
engine.setMaxTurns(30);
engine.setCompressionThreshold(0.8);
engine.setSandboxEnabled(true);
engine.addModel(new ChatConfig());
engine.setDefaultModel("deepseek");
engine.removeModel("model-name");
engine.getChatModelOrDefault("model-name");     // 4.3.0：原 getModelOrDefInstance（已弃用）
engine.setSessionModel(session, "gpt-4o");            // 会话级模型选择（随快照持久化）
```

| 配置项 | 默认值 | 描述 |
|---|---|---|
| `systemPrompt` | / | 主代理系统提示词 |
| `projectRulesEnabled` | `true` | 给主代理与所有子代理注入工作区各层 `AGENTS.md`（4.2.0） |
| `projectRulesSourceAdd` | 空 | 登记用户级 `AGENTS.md`：`ProjectRulesSource.ofUser(..)`（4.3.0） |
| `projectRulesMaxBytes` | `65536` | 项目规范一次注入的总预算（UTF-8 字节，`<=0` 不限；4.3.0） |
| `toolsAdd` / `disallowedToolsAdd` | 空 | 主代理工具权限（见下节） |
| `modelAdd` / `defaultModel` | / | 模型（`models` 为 Map，按名字）；不指定默认取第一个 |
| `maxTurns` | `0` | 最大推理回合（0 不限；4.3.0 起缺省改为 0，`autoRethink` 已删除） |
| `sessionWindowSize` | `12` | 历史条数（只对 `simple` 历史策略有效；0=不带历史） |
| `historyPolicy` | `simple` | 会话历史策略（`HistoryPolicies.simple/digest/tiered/full`，4.2.0） |
| `compressionThreshold(ratio)` | `0.8` | 触发压缩的上下文占比 (0, 1] |
| `compressionDefaultContextLength` | `128000` | 模型未配 contextLength 时的估算值 |
| `compressionInterceptor` / `stopLoopInterceptor` / `hitlInterceptor` | 引擎自建 | 替换内置拦截器 |
| `sandboxEnabled` | `true` | 沙盒（禁止访问绝对路径） |
| `sandboxAllowUserHome` | `false` | 沙盒下允许访问用户主目录（4.2.0 起缺省 false） |
| `sandboxSystemRestrict` | `true` | 禁止访问系统路径 |
| `hitlEnabled` | `false` | 人工审批总开关（三条件之一） |
| `taskEnabled` | `true` | 子代理任务总开关；关闭后不提供 `task` / `task_start` / `task_wait` / `task_stop`（4.3.0）。框架层是合法开关，是否允许关由宿主决定 |
| `taskAsyncEnabled` | `true` | 后台子代理任务（`task_start` / `task_wait` / `task_stop`）；关闭后只留同步的 `task`（4.3.0） |
| `taskDefaultConcurrency` | `5` | 子代理默认并发上限（原 `multitaskMaxTasks`→`subagentDefaultConcurrency`，现为真实上限，超出排队；只对后台任务生效） |
| `subagentEnabled` / `subagentDefaultConcurrency` | — | 已弃用（4.3.0）：改用 `taskEnabled` / `taskDefaultConcurrency` |
| `disallowedAgentsAdd(...)` | 空 | 按名字禁用子代理 |
| `bashAsyncEnabled` | `false` | Bash 异步会话（`bash_start` / `bash_wait` / `bash_stop`） |
| `apiRetries` / `mcpRetries` / `modelRetries` | `3` | 重试次数 |
| `userAgent` / `httpProxy` / `httpCustomizeAdd` | / | HTTP 定制 |
| `locale(Locale)` | 全局默认（中文） | 引擎默认语言（4.2.0） |
| `commandPrefix` / `agentPrefix` | `"/"` / `"@"` | 命令与子代理提及前缀 |
| `stateSource(MountSource)` | `<workspace>/<harnessHome>` | harness 自身状态存储（模型不可见） |
| `deployMode(DeployMode)` | `STANDALONE` | `SERVER` 为多租户：构建期强校验、运行期不可变 |
| `scopeResolver` / `sessionOwnership` / `cwdPolicy` / `protectedStatePaths` | / | 服务端边界：输入作用域、多节点归属、工作目录策略、受保护状态路径 |
| `mountAdd` / `mcpServerAdd` / `apiServerAdd` | 空 | 挂载与外部服务（4.3.0：`apiServerAdd(ApiSource)` 以 docUrl 为键） |
| `extensionAdd(HarnessExtension)` | 空 | 扩展（含会话插件） |
| `commandAdd` / `commandLoad(source, dir)` | 空 | 构建期注册命令 |

> v4 更名与移除：`maxSteps`→`maxTurns`；`autoRethink`（原 `maxStepsAutoExtensible`）4.3.0 删除；`compressionMaxMessages`（原 `summaryWindowSize`）4.3.0 删除，`compressionThreshold` 只剩比例参数；`compressionModel` 4.2.0 移除；`sandboxMode`→`sandboxEnabled`；`mountPools`→`mounts`/`mountAdd`；`getModelOrMain`→`getModelOrDefInstance`→`getChatModelOrDefault`（4.3.0，另有 `getModelOrNull` / `getModelOrDefault` / `getChatModelOrNull`，旧 `OrNil` / `OrDef` 名标弃用）；`getHarnessSkills()` 等目录方法→`getHarnessSkillsDir()` 等（4.3.0）；`getMcpServer` / `getApiServer`→`getMcpClient` / `getApiClient`（4.3.0）；`multitaskMaxTasks`→`subagentDefaultConcurrency`→`taskDefaultConcurrency`（4.3.0，`subagentEnabled` / `get`+`setSubagentDefaultConcurrency` 一并改名为 `taskEnabled` / `get`+`setTaskDefaultConcurrency`，各含 Builder 同名方法，旧名标弃用）；`ToolPermission` 4.2.0 移除（用 `ToolName`）。

## 工具权限（ToolName）

| 标识 | 枚举 | 实际展开 |
|---|---|---|
| `pi` | `TOOL_PI` | `read, write, edit, bash` |
| `*` | `TOOL_ALL_PUBLIC` | `read, write, edit, glob, grep, ls, bash, skill, todo, code, codesearch, websearch, webfetch` |
| `**` | `TOOL_ALL_FULL` | `*` + `task, mcp, openapi, hitl` |

- 4.2.0 起 `*` **不再包含 `task`**（`task` 归私域，只在 `**`）。
- 4.3.0 起 harness 不再依赖 `solon-ai-talent-lsp`：去掉 `lsp` 工具与写入后诊断，引擎上的 `lspServerAdd` / `addLspServer` / `getLspTalent` 等已删除；代理定义里的 `lsp` 只告警、不装配。需要校验代码时让模型运行项目的编译/检查命令（写进 `AGENTS.md`）。
- 4.2.0 移除 `generate`（`GenerateTalent`）：模型不能运行时创建子代理，需要特定角色时委派 `general` 并在 prompt 里写明角色。
- 单个工具枚举：`TOOL_` + 大写名（如 `TOOL_WEBSEARCH`、`TOOL_BASH`）；需要字符串时用 `ToolName.TOOL_READ.getName()`。

## 子代理

### 内置子代理

| 代理 | 工具集 | 定位 |
|---|---|---|
| `general` | `*` | 通用，其它不合适时的默认解 |
| `bash` | `list, read, bash` | 命令行执行 |
| `explore` | `code, list, read, grep, glob, bash, skill, webfetch, websearch, codesearch` | 信息探索（bash 只放行只读 git 等命令） |
| `plan` | `code, todo, list, read, grep, glob, bash, ...` | 方案规划（只读） |
| `git-summary` | 无（hidden） | 生成提交摘要 |

```java
// 禁用（构建期；SERVER 模式也生效）
HarnessEngine.of(ws, ".solon/").disallowedAgentsAdd("bash") /* ... */ .build();
// 运行期禁用 / 恢复
engine.getAgentManager().disallowAgent("plan");
engine.getAgentManager().allowAgent("plan");

// 注册自定义子代理（同名优先于内置）；必须注册，否则 explicitAgent("frontend") 会回落主代理
AgentDefinition definition = AgentDefinition.builder()
        .name("frontend")
        .description("前端专家")
        .systemPrompt("你是前端专家")
        .toolsAdd(ToolName.TOOL_READ.getName(), ToolName.TOOL_GREP.getName())  // Builder.toolsAdd 收 String
        .build();
engine.getAgentManager().addAgent(definition);

engine.handle(HarnessInput.of(session, "分析 src/main.js").explicitAgent("frontend"));
```

> 程序化指定子代理前用 `engine.resolveAgent(session, name) != null` 判断可用（不要用 `hasAgent`，它只表示名字被占用）。

### 代码直接构建子代理（绕过 handle）

```java
AgentDefinition definition = new AgentDefinition();
definition.setSystemPrompt("xxx");
definition.getMetadata().addTools(ToolName.TOOL_BASH);

ReActAgent subagent = engine.getAgentBuilder(definition)   // 4.2.0：原 createSubagent
        .defaultToolAdd(new OrderTool())
        .build();

subagent.prompt(prompt)
        .session(session)
        .options(o -> o.toolContextPut(HarnessEngine.ATTR_CWD, "xxx"))
        .call();
```

> 绕过 `handle` 就没有命令识别、附件装配与受理控制，只适用于特例。

### 子代理定义文件

`<harnessHome>/agents/*.md` 或挂载到 `MountType.AGENTS` 的目录：

```markdown
---
name: "reviewer"
description: "代码审查专家：只读不写，专注缺陷识别"
tools: ["read", "grep", "glob"]
disallowedTools: ["bash", "write"]
model: "deepseek"
maxTurns: 20
hidden: false
enabled: true
---

你是一位严格的代码审查专家。只列出真实缺陷，按严重程度排序。
```

字段：`name` / `description` 必需；`tools`（可写 `pi` / `*` / `**`）、`disallowedTools`、`model`、`maxTurns`（4.3.0，正数生效）、`hidden`（不展示但可调）、`enabled`（false 时完全不可用，4.2.0 起生效）、`primary`（只有主代理能用 `hitl`）、`skills` / `mcpServers`（4.2.0 起生效）、`permissionRules`（子代理执行前按规则判定，DENY/ASK 都拒绝）。

### 主代理委派：`task` / `task_start` / `task_wait` / `task_stop`（4.2.0）

| 工具 | 作用 |
|---|---|
| `task` | 前台同步委派，跑完返回结果 |
| `task_start` | 后台启动（参数同 `task`），立即返回 `task_id`；并行就在同一条回复里多次调用 |
| `task_wait` | 取回结果；不带 `task_id` 时等本轮全部未取回的任务结束并一次返回（4.3.0） |
| `task_stop` | 停一个后台任务（可凭 `task_id` 接着做） |

- 原 `multitask` 工具 4.2.0 下线；子任务可带 `task_id` 接着做，子会话挂在父会话之下（`parentSessionId`）。
- 结果包在 `<task_result>` 里（单条 20000 字符上限，超出落盘），失败带 `<failure_kind>`（如 `max_turns` / `cancelled`）；4.3.0 增 `<result_note>`（子代理的话不代表用户）。
- 4.3.0 完成通知：父代理每次推理前自动把已结束、未取回的结果作为一条 user 通知（metadata `source=task_notification`，`TaskTalent.SOURCE_TASK_NOTICE`）追加，并推 `TaskNoticeEvent`。
- 4.3.0 跨轮存活：宿主经 `engine.getTaskTalent().addWakeHandler(channel, claim, handler)` 认领会话后，后台任务在本轮结束后继续运行，完成时开一轮唤醒父代理；未认领（无头、SDK）则本轮结束即取消。`HarnessHost` 开了 `programRuns` 时自动注册。
- 宿主按工具名分流用 `TaskTalent.isTaskTool(name)` / `isTaskStartTool(name)`；子会话判断用 `TaskTalent.isTaskId(id)`。
- 子代理事件经 `TaskWrapEvent` 包装转给父流（`getParentCallId()` / `getTaskId()` / `isBackground()` / `getRealEvent()`）。

## 扩展（HarnessExtension）

`HarnessExtension` 的钩子全部为 default 方法（**不是函数式接口，不能写 lambda**），用匿名类或继承 `AbsHarnessExtension`：

```java
HarnessEngine engine = HarnessEngine.of("work", ".soloncode/")
        .sessionProvider(sessionProvider)
        .extensionAdd(new HarnessExtension() {
            @Override
            public void onAttach(HarnessEngine engine) {
                // 引擎级装配：注册命令 / 挂载 / MCP 等（4.2.0：原 initialize）
            }

            @Override
            public void onAgentBuild(HarnessEngine engine, String agentName, ReActAgent.Builder agentBuilder) {
                // 代理级：每次构建代理（含子代理）时触发（4.2.0：原 configure）
                agentBuilder.defaultToolAdd(new BizTool());
                if (AgentDefinition.AGENT_MAIN.equals(agentName)) {
                    agentBuilder.instruction("你是一个专业的业务助手...");
                }
            }

            @Override
            public void onRequestAssemble(HarnessEngine engine, String agentName,
                                          boolean isDelegated, ReActOptionsAmend o) {
                // 请求级：isDelegated=true 是 task/task_start 委派（临时会话）
                if (isDelegated == false) {
                    o.interceptorAdd(myRequestInterceptor);
                }
            }
        })
        .build();
```

其它钩子：`onDetach`（移除 / shutdown 清理）、`onInput`（受理通过后观察并就地改写输入）、`onSessionInterrupt`、`contributeSessionStatus`、`onSessionRemove`、`isQuiescent`、`getToolNames`。选型：「该代理每次都带」→ `onAgentBuild`；「只挂这一次 / 子代理不挂」→ `onRequestAssemble`。

### 动态添加资源

```java
engine.addApiServer(new ApiSource().then(s -> {
    s.setDocUrl("http://xx.xx.xx/doc");
    s.setApiBaseUrl("http://xx.xx.xx/");
}));
engine.addMcpServer("slack", mcpServerParams);
engine.addMount(Mount.builder().alias("@project-agents").type(MountType.AGENTS)
        .source(FileMountSource.of(Paths.get("project-agents"))).build());   // 包 org.noear.solon.ai.mount
engine.refreshMount("@project-agents");   // 局部刷新挂载（原 refreshSkills / refreshAgents 已移除）

engine.shutdown();   // 幂等：回调各扩展 onDetach，关闭 MCP 连接 / 子代理执行器
```

## 内置拦截器

三个拦截器位不配时构造期自建：

| 拦截器 | 默认实现 |
|---|---|
| 上下文压缩 | `ContextCompressionInterceptor`：单一 `HierarchicalCompressionStrategy`（4.3.0 前为 KeyInfo+Hierarchical 组合），只按 Token 比例触发，压缩后目标 = 阈值 × `tokenTargetRatio`（默认 0.3），单条消息上限封顶 32K |
| 循环刹车 | `StopLoopInterceptor(3, 8).excludeTools("task_wait", "bash_wait")`（4.3.0） |
| HITL | `HITLInterceptor`，默认只把 `BashToolStrategy` 绑到 `bash` 与 `bash_start` |

```java
ContextCompressionInterceptor compression = new ContextCompressionInterceptor(new HierarchicalCompressionStrategy());
compression.setMaxContextLengthRatio(0.8);
compression.setTokenTargetRatio(0.3);

HarnessEngine engine = HarnessEngine.of("work", ".soloncode/")
        .sessionProvider(sessionProvider)
        .compressionInterceptor(compression)        // 带 maxMessages 的旧构造器 4.3.0 起弃用且条数不再生效
        .stopLoopInterceptor(new StopLoopInterceptor(3, 8).excludeTools("task_wait", "bash_wait"))
        .build();

// HITL 绑定其它策略（构造器要传 toolName）
engine.getHitlInterceptor()
        .onTool("write", new WriteToolStrategy("write"))
        .onTool("webfetch", new WebToolStrategy("webfetch"));
```

HITL 生效需三条件同时满足：主代理工具集含 `hitl`（`**` 已含）、`hitlEnabled(true)`、拦截器绑定了工具策略。自定义策略实现 `HITLStrategy`（`evaluate(trace, args)` 返回拦截原因或 null）。

添加普通拦截器：在 `onAgentBuild` 里 `agentBuilder.defaultInterceptorAdd(new ReActInterceptor() { ... })`。

## 命令系统

引擎**不自动注册**任何命令（裸引擎上 `/help` 返回 `TASK`）。内置基础命令在 `command.builtin`：`HelpCommand` / `ClearCommand` / `ModelCommand` / `RewindCommand` / `RerunCommand` / `ContinueCommand` / `InterruptCommand`；插件命令（`/goal` `/queue` `/steer` `/loop`）由各扩展 `onAttach` 注册。

```java
HarnessEngine engine = HarnessEngine.of(ws, ".solon/")
        .sessionProvider(sessionProvider)
        .commandAdd(new HelpCommand())                       // 构建期（SERVER 只能这样）
        .build();

CommandRegistry registry = engine.getCommandRegistry();    // 运行期（仅 runtimeMutable）
registry.register(new ClearCommand());
registry.load(engine.getWorkspaceSource(), engine.getHarnessCommandsDir());   // 4.2.0：load(MountSource, dir)；4.3.0 目录方法加 Dir 后缀
```

自定义命令（4.2.0 接口：`CommandContext` 拆为 `CommandInput` + `CommandOutput`）：

```java
public class StatusCommand implements Command {
    @Override
    public String name() { return "status"; }             // 不含 "/"

    @Override
    public String description(Locale locale) { return "显示当前会话状态"; }

    @Override
    public String[] examples(Locale locale) { return new String[]{"/status"}; }

    @Override
    public boolean runnableWhenBusy() { return true; }    // 任务运行中也可执行

    @Override
    public void execute(HarnessEngine engine, CommandInput input, CommandOutput output) {
        output.println("session = " + input.getSession().getSessionId());
        output.println("args    = " + input.getArgsJoined());
        // 需要交给代理执行时：output.requestAgentTask(prompt, model)
    }
}
```

`cliOnly()` 改为 `terminalOnly()`；`description()` / `examples()` 改为带 `Locale` 参数。Markdown 命令放 `<harnessHome>/commands/*.md`（兼容 Claude Code Custom Commands，front matter 支持 `description` / `argument-hint` / `model`，正文支持 `$ARGUMENTS` 与 `$1`/`$2`；子目录即命名空间：`deploy/staging.md` → `/deploy:staging`）。

## 会话插件（goal / queue / steer / loop，4.2.0）

```java
HarnessEngine engine = HarnessEngine.of(ws, ".solon/")
        .sessionProvider(sessionProvider)
        .extensionAdd(QueueExtension.builder().maxSize(20).build())          // 会话忙时排队
        .extensionAdd(new SteerExtension())                                  // 运行中插话
        .extensionAdd(GoalExtension.builder().roundConcurrency(2).build())   // 长目标
        .extensionAdd(LoopExtension.builder().store("loop").quota(sid -> 20).build())  // 定时循环
        .build();

SessionStatus st = engine.status(session);   // 运行流 / HITL / 受理窗口 + 插件贡献的状态
boolean idle = engine.isIdle(session);         // 不占用且无积压
boolean occupied = st.isOccupied();            // 能否接新输入的唯一正确口径
```

包名 `org.noear.solon.ai.harness.extension.{goal,loop,queue,steer}`。不装 queue 时会话忙直接拒绝（`busy`）；不装 steer 时 `whenBusy(STEER)` 退化为排队。

## 项目规范 AGENTS.md（4.2.0）

`ProjectRulesTalent` 缺省给主代理与所有子代理注入工作区内从本轮工作目录往上到工作区根的各层 `AGENTS.md`（只认这个文件名，不读 `CLAUDE.md`）；`read` / `ls` 访问子目录时按需注入该目录的 `AGENTS.md`；运行中文件变化会追加变更消息。关闭：`Builder.projectRulesEnabled(false)`。

4.3.0 起：用户级规范由宿主用 `Builder.projectRulesSourceAdd(ProjectRulesSource.ofUser(..))` 登记（不要再并入 `systemPrompt`），注入顺序为用户级 → 工作目录由近及远到工作区根（不支持 `.xxx/AGENTS.md` 这类项目内工具目录）；一次注入有总预算（`projectRulesMaxBytes`，缺省 64KB，超出截断并提示读原文）；引擎不提供生成 `AGENTS.md` 的命令（应由人维护、在使用中积累，只写仓库里看不出来的内容）。CODE.md 机制已去掉，harness 不再依赖 `solon-ai-talent-code`，代理定义里的 `code` 工具名只告警、不装配。

## 会话历史策略（4.2.0）

```java
HarnessEngine engine = HarnessEngine.of(ws, ".solon/")
        .historyPolicy(HistoryPolicies.tiered().fullRuns(3).digestRuns(10))   // 编码场景推荐
        /* ... */
        .build();

engine.setHistoryPolicy(HistoryPolicies.of(HistoryMode.of("digest")));         // 运行期改（下一条新消息生效）
```

模式：`simple`（缺省，只带用户消息 + 最终答复）/ `digest` / `tiered` / `full`。只有引擎级配置（没有会话级模式、没有内置 `/history` 命令）；按轮覆盖走 `onRequestAssemble` 或在请求上 `options(o -> o.historyPolicy(...))`。

## 国际化（4.2.0）

```java
HarnessEngine.of(ws, ".solon/").locale(Locale.ENGLISH) /* ... */ .build();      // 引擎默认语言
engine.handle(HarnessInput.of(session, "list the files").locale(Locale.ENGLISH)); // 单次输入
AiI18n.setDefaultLocale(Locale.ENGLISH);                                         // 全局默认
```

内置中英文；工具描述不做国际化。才能取语言：指令用 `prompt.locale()`，工具方法末尾的 `String __locale` 参数由框架注入（直接调用工具方法时传 `null`）。

## 宿主骨架 HarnessHost（solon-ai-harness-host，4.2.0 预览）

把「受理 → 开流 → 终态 → 续发积压」整套编排收进框架，宿主只决定输出怎么呈现：

```java
HarnessHost host = HarnessHost.builder()
        .engines(tenant -> engine)            // 租户 → 引擎（多租户用 HarnessEnginePool::get）
        .build();

host.openSession("default", sid, null);
SubmitResult r = host.submit("default", sid, HarnessInput.of("hello").whenBusy(BusyPolicy.REJECT));
switch (r.getDisposition()) {
    case STARTED:
        RunOutcome o = r.getRun().await(Duration.ofMinutes(5));
        // 先看 o.isAbnormal()（模型报错等 ReAct 异常结束时 getEnd() 仍是 COMPLETED），再取 o.getResultText()
        break;
    case REPLY:
        System.out.println(r.getReplyText());   // 斜杠命令回执
        break;
    default:
        // REJECTED / IGNORED / DEFERRED ...：r.httpStatus()、r.getRejectReason()
}
```

SSE 用 `host.stream(...)`（客户端断开自动停本轮）；推送型宿主实现 `HostSink` / `RunSink`；管理态用 `host.admin(tenant).call(...)`；`programRuns(predicate)` 接管 goal / loop 后台轮次（及 4.3.0 后台子任务唤醒）。

## 常见坑

1. 裸引擎没有命令，需 `commandAdd` / `getCommandRegistry().register(...)`。
2. `handle` 第一段不启动推理：拿到 `TASK` 不订阅会一直占着会话（直到 `admissionTimeoutMs`）；不跑就 `outcome.discard()`。
3. `outcome.call()` / `stream()` 只在 `TASK` 上有效，先判 kind。
4. HITL 续流必须用 `outcome.getAgentName()`（本轮生效代理），换回主代理会取不到挂起的 `tool_calls`。
5. 新建子代理要 `addAgent` 注册，被禁用或未注册的会**静默回落主代理**。
6. `INTERRUPT_ALL` 会连带清队列；只停当前流用 `CANCEL_STREAM`。
7. 外部传入的会话 ID 用 `requireSession` / `getSessionOrNull`（`getSession(id)` 不存在就新建）。
8. 删除会话前看 `engine.status(session).isRemovable()`（不是 `isOccupied()`），再 `engine.removeSession(id)`，最后删存储（连同子会话）。
9. `sessionWindowSize` 只管 `simple` 历史策略。
10. HITL 默认只绑 `bash` / `bash_start`，`Write` / `Web` 策略需自行 `onTool(...)`。

## 依赖索引

| Artifact | Description |
|---|---|
| `solon-ai-harness` | 聚合包（core + 插件 + host） |
| `solon-ai-harness-core` | 引擎核心 |
| `solon-ai-harness-goal` / `-queue` / `-steer` / `-loop` | 会话插件 |
| `solon-ai-harness-memory` | 长期记忆插件（`MemoryExtension`，4.3.0） |
| `solon-ai-harness-host` | 宿主骨架 |
| `solon-ai-agent` | Agent 框架（Simple/ReAct/Team） |
| `solon-ai-mount` | 挂载与通用 IO 抽象（原 `solon-ai-talent-mount`） |
| `solon-ai-talent-*` | 预置才能插件（见 `ai_agent.md`） |
