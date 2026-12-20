# 阶段二：会话级权限档位

> 状态：暂缓（2026-12-20 复盘后决定，见 [web-workbench-roadmap.md](web-workbench-roadmap.md) 第 3 节；本期只做其中的缺陷修复部分）
> 总览：[web-workbench-roadmap.md](web-workbench-roadmap.md)

## 1. 目标

参考 WorkBuddy 的「默认权限」与 CodeBuddy CLI 的 permission-mode，在 Web 输入框工具栏增加按会话生效的权限档位：

| 档位 | 含义 |
|---|---|
| 跟随设置（默认） | 与现状完全一致：由全局工具权限与 `general.hitlEnabled` 决定 |
| 只读规划 | 只能读、搜、规划；write / edit / rm 与非只读 bash 被硬性拒绝（不弹卡） |
| 编辑需确认 | write / edit / rm / bash 每次弹审批卡 |
| 全自动 | 不弹审批卡；引擎内置的危险命令规则仍弹卡（见待决策 3） |

验收标准：

1. 档位按会话保存，切换会话、刷新页面、重启服务后保持。
2. 档位在当轮立即生效，审批续流后仍按同一档位判定；切回其它档位不残留上一档的效果。
3. 「只读规划」下子智能体也不能写文件。
4. 不修改引擎级开关，不影响同一工作区其它会话与 IM 会话。

## 2. 现状（依据）

- 全局工具权限只有启用/禁用勾选（`settings-permission.js:10-38`），保存到 `permission.disallowedTools`，经 `engine.toolPermissionReset` 重建主智能体（`WebSettingsController.java:331-345,1113-1160`）。
- 审批开关 `general.hitlEnabled` 默认 false（`GeneralGroupDo.java:61`），设置页没有入口。
- 引擎 `HITLInterceptor` 默认只给 bash、bash_start（`BashToolStrategy`）和 rm 注册策略（`HarnessEngine.java:1991-2016`），write / edit 不审批；策略返回非空理由即弹卡，`BashToolStrategy` 的 DENY 也表现为弹卡。
- Web 审批卡（`chat-message.js:2079-2194`）只有批准/拒绝，决策经 `/web/chat/input` 的 `hitlAction/hitlCallId` 回到 `WebGate` → `HarnessInput.resume(true).hitl(...)`。
- 桌面端已有同类实现：`api/desktop/DesktopRunModes`（default / auto / plan / goal / full 的纯函数规则，记忆目录写入免审批），`WsGate.desktopHitlInterceptor` 判定时现读会话模式，`DesktopRunSink.applyRunMode`（`:247-262`）按请求 `options.interceptorAdd(...)`，拦截器按类去重从而替换全局 HITL，不碰引擎开关。
- Web 每轮装配点：`WebStreamBuilder.openPipeline` 的 `request.options(o -> {...})`（`WebStreamBuilder.java:468-479`）。
- 会话级选择统一存 `session.getContext()` 并随快照持久化（`SessionSelections.java:41-135`，接口 `/web/chat/models|agents|skills/select`）。
- 子智能体不挂 HITL（`AgentFactory.java:292-299`），也不继承父请求的拦截器与 planningMode（`TaskTalent.java:1833-1849`）；唯一能同时作用于主、子的钩子是 `HarnessExtension.onRequestAssemble(..., isDelegated, o)`（`TaskTalent.java:2233-2254`）。
- 请求选项跨轮沿用：`ReActRequest.init` 复制上一轮 options（`ReActRequest.java:95-99`），因此判定必须「判定时现读会话」，planningMode 必须每轮显式设置。
- IM 入口固定不带 hitlAction，IM 端无法审批；挂起期间新消息以 `HITL_PENDING` 拒收（`SessionControl.java:281-294`）。

## 3. 设计

### 3.1 规则类共享

把 `DesktopRunModes` 的判定规则抽到不依赖 api 层的位置（如 `org.noear.solon.codecli.session.RunModeRules`），桌面与 Web 共用：

- `normalize(mode)`：Web 侧取值 `inherit / plan / ask / auto`；桌面侧原值保持不变，做一张映射（default→ask、auto/full→auto、plan→plan）。未知值：Web 回落 `inherit`（等同现状），桌面保持回落 `default`。
- `decide(mode, toolName, args) → ALLOW | ASK | DENY`：
  - plan：write / edit / rm → DENY；bash / bash_start 用 `BashCommandClassifier` 判只读 → 只读 ALLOW，否则 DENY；其它工具 ALLOW。
  - ask：write / edit / rm / bash / bash_start → ASK；记忆目录（`MemoryScope.of(path) != null`）写入 ALLOW（沿用桌面的产品决定）。
  - auto：ALLOW（内置危险规则另行处理，见待决策 3）。
  - inherit：不介入。

### 3.2 存储与接口

- 会话键：`web.permissionMode`（在 `HostAttrs` 登记），写 `session.getContext()` 后 `updateSnapshot()`。
- `POST /web/chat/permission-mode/select`（sessionId, mode），`GET` 合并进现有会话选择的读取接口（与技能/MCP 选择同一次拉取）。
- 新会话的初始档位：取工具栏当前值（与模型选择一致，首条消息发送前写入）。

### 3.3 执行

在 `WebStreamBuilder.openPipeline` 的 `request.options` 中：

1. 始终加入一个会话感知的 `WebRunModeInterceptor`（同一实例复用）。它在判定时通过 `trace.getSession()` 读取当前档位：
   - inherit：委托给引擎原有 `HITLInterceptor` 的行为（或不注册本拦截器，保持全局实例生效——需按去重规则验证二者如何共存，这是实施第一步的验证项）。
   - ASK：走 HITL 挂起流程，复用现有 `hitl.pending` 事件与审批卡。
   - DENY：不挂起，直接给该工具调用写入拒绝结果（文案：「当前为只读规划档位，已拒绝修改操作」），模型可继续规划。
2. 每轮显式设置 `planningMode(mode == plan)`；plan 档追加一句规划提示（复用桌面 `applyRunMode` 的提示词，i18n 化）。
3. 审批续流：续流请求同样经过 `openPipeline`，判定现读会话，保证批准后执行的仍是同一档位。

### 3.4 子智能体

注册一个 `HarnessExtension`，在 `onRequestAssemble(isDelegated=true)` 时按父会话档位给子请求加守卫（无人值守，不能弹卡）。引擎的 `AgentPermissionGuard` 是包内可见的 `final class`（`solon-ai-harness-core/.../agent/AgentPermissionGuard.java:55`），不能直接复用，在 soloncode-cli 内另写一个继承 `AbsReActInterceptor` 的守卫即可，不改框架：

- plan：DENY 规则同主智能体。
- ask：见待决策 2。
- auto / inherit：不介入（保持现状）。

### 3.5 非 Web 来源

本轮来源为 IM、自动化、goal/loop 程序轮次时，ASK 无人处理会卡住会话。处理：ASK 一律降级为 DENY，并在拒绝结果里写明「需要确认的操作已拒绝，请在 Web 端处理」；IM 端随最终答案收到该说明。

### 3.6 前端

- 两套工具栏（新对话、对话中）在模型选择器右侧加档位选择器，结构与样式复用 `agent-selector`（按钮 + 下拉），图标用内联 SVG（盾形），不用 layui 图标字体。
- 显示：`跟随设置` 时只显示图标与「权限」二字；其它档位显示档位名并用强调色（规则同技能/MCP 选择器）。下拉每项带一行说明。
- 按会话缓存、切会话时拉取、改动 POST 保存、失败回滚，交互与 `chat-capabilities.js` 一致；两套工具栏共用同一状态。
- 审批卡在 ask 档下标题旁显示「编辑需确认」字样，便于用户理解为何弹卡。

## 4. 实施步骤

1. 验证项（先做，决定 3.3 第 1 点的实现）：请求级拦截器与全局 `HITLInterceptor` 的去重/共存行为；`ReActRequest.init` 沿用 options 时本拦截器是否重复加入。
2. 抽取 `RunModeRules`，桌面改为调用新类，桌面相关测试保持全绿。
3. 会话存储与 select 接口；`WebRunModeInterceptor`；planningMode 每轮设置。
4. 子智能体守卫扩展。
5. 非 Web 来源降级。
6. 前端选择器 + i18n（22 语言）。
7. 测试：
   - 单测：规则表全组合；只读 bash 判定；记忆目录豁免。
   - 集成：plan 下 write 被拒且不挂起；ask 下 edit 弹卡、批准后执行、续流仍为 ask；从 ask 切 auto 后下一轮不弹卡；plan 下委派 general 写文件被拒；IM 来源 ask 降级；重启后档位保留。
   - 浏览器实测两套工具栏同步。

## 5. 风险

- 拦截器跨轮沿用与类去重是本方案的关键假设，必须先验证（步骤 1）。
- `PrintMode` 的 `--permission-mode` 修改的是整个引擎，不能照搬到 Web；其 plan 模式对 write/edit 可能并不生效（调研推断，未实测），本方案不复用它。
- 「全自动」降低安全性，需要在下拉说明中写清。

## 6. 待决策

1. 默认档位：建议「跟随设置」（零行为变化）。另一选项是默认「编辑需确认」（更安全，但现有用户会突然看到大量审批卡）。
2. ask 档下子智能体的写操作：A 拒绝（安全，但委派写代码会失败）；B 放行（与现状一致，但「编辑需确认」对子智能体形同虚设）；C 暂按 B，并在说明里写明。建议 C。
3. auto 档是否保留引擎内置危险命令规则（sudo、`../`、注入等）的弹卡。建议保留（与 `/web/run` 永不放行 bypass 的做法一致）。
4. 审批卡是否增加「本会话总是允许此类操作」。建议放到本阶段之后。
5. 设置页是否同时暴露 `general.hitlEnabled`。建议不暴露，由档位取代其用途。
