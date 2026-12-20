# 阶段三：完成通知、会话运行状态与自动化结果推送

> 状态：暂缓（2026-12-20 复盘后决定，见 [web-workbench-roadmap.md](web-workbench-roadmap.md) 第 3 节；本期只做其中的缺陷修复部分）
> 总览：[web-workbench-roadmap.md](web-workbench-roadmap.md)

## 1. 目标

参考 WorkBuddy「下达任务后去做别的事，完成后验收」的体验，让用户不必盯着页面：

1. 任务结束时给出可靠的浏览器通知，区分完成 / 失败 / 已停止，带会话名，点击跳到对应会话。
2. 侧边栏除「运行中」外，还能看出「有新结果未查看」和「失败」；刷新页面后运行状态能恢复。
3. 自动化任务完成后可以推送到已绑定的飞书 / 钉钉 / 微信。

## 2. 现状（依据）

- `static/js/core/task-notifications.js:1-27`：`_requestNotifyPerm()` 已写好但从未被调用，只有用户以前授权过才会弹通知；`_notifyTaskComplete` 页面有焦点就不弹，文案固定「AI 任务已完成」，不带会话名，不区分结果。文件注释写「不播放声音」，调用处 `chat-streaming.js:974` 注释却写「弹通知 + 播放提示音」，不一致。
- 触发点：`finishStream(sess)` 末尾 `setTimeout(window._notifyTaskComplete, 500)`；`finishStream` 来自 `system.done`、发送失败、停止兜底，不区分结果与会话。桌面宿主下被置空（`studio-bridge.js:374`）。
- 侧边栏：`chat-history.js:536-555` 按内存中的 `isStreaming` 显示 spinner 与 `.streaming`；没有未读、失败状态。`/web/chat/sessions`（`SessionWebController.java:92-164`）不返回运行状态，刷新后只能逐个会话经 last-trace 得知；判忙函数 `WebGate.isSessionBusy`（`WebGate.java:222-237`）可复用。
- IM：`WebStreamBuilder.replyRunEnd`（`:147-193`）已把 Web 会话的最终答案推给所有绑定该会话的渠道，失败/取消也会推。
- 自动化：跑在 `auto-<uuid>` 会话（`AutomationManager.java:29,80`），不在侧边栏；`AutomationMeta` 无推送字段；没有为 `auto-` 会话绑定 IM 的入口，所以结果无法推到 IM。
- 设置里没有任何通知开关；相关 i18n 只有 `toast.taskComplete`。

## 3. 设计

### 3.1 浏览器通知

- 偏好：`UiState('notify-on-done')`，取值 `on / off`，缺省 `off`（未授权前不打扰）。
- 开启入口两处：
  1. 设置 > 通用 > 新增「任务完成通知」开关（只写 UiState，不进 settings.json，不参与通用设置保存）。
  2. 首次发送后若偏好未设置且浏览器支持，在输入框上方显示一行文字提示「任务完成时通知我」+「开启」「不再提示」按钮。点「开启」在用户手势内调用 `Notification.requestPermission()`。
- 触发：`finishStream(sess, outcome)` 增加结束原因（done / error / stopped，由 `system.done` 载荷与停止路径传入；`system.done` 是否已带状态需在实施时核对，没有就在 `WebEventMapper` 补字段）。
- 弹出条件：偏好开启、已授权，且（页面不可见 或 结束的不是当前会话）。用户主动停止的不弹。
- 内容：标题为会话名（截 40 字），正文「已完成」或「执行失败」+ 最终回答前 80 字（纯文本）。`tag` 用 sessionId，同一会话只保留最新一条。点击：`window.focus()` 并切换到该会话。
- 不做声音；修正两处注释使其一致。可选：页面不可见时标题前加「(n) 」计数，回到页面清零（只用数字与括号）。

### 3.2 侧边栏状态

前端会话条目三种附加状态（与现有 spinner 并存）：

| 状态 | 条件 | 显示 |
|---|---|---|
| 运行中 | 已有 | 维持现状 |
| 有新结果 | 非当前会话结束且结果为完成 | 标题加粗 |
| 失败 | 非当前会话以失败结束 | 标题后加小号文字「失败」（i18n） |

- 打开该会话即清除。状态只保存在前端内存（刷新后清除），见待决策 2。
- 后端：`/web/chat/sessions` 每项增加 `running`（经 `runtimePort()` 调用判忙，逐个判断的开销按会话数线性，列表本身有分页/上限可接受）。前端加载列表时据此恢复 spinner，并对运行中的会话订阅结束事件（WebSocket 已推送所有会话事件，无需新通道）。

### 3.3 自动化结果推送 IM

- `AutomationMeta` 增加 `notify` 字段：`{targets: [{channel, botId, userKey}], mode: "summary" | "full"}`，缺省为空（不推送，保持现状）。
- 自动化任务表单（`management-automation.js`）增加「完成后推送到」多选，选项来自当前用户已有的 IM 绑定（`ImBindingRegistry` 中的 channel + bot + userKey，列出时显示渠道名与绑定的会话名）。
- 执行：自动化一轮结束时（成功、失败均推），按 targets 调用对应 `Channel` 发送：`summary` 发「自动化任务《名称》已完成/失败」+ 最终回答前 300 字；`full` 发完整最终回答（复用 `ChannelReply` 的 Markdown 转换）。
- 不为 `auto-` 会话建立真正的 IM 绑定，避免 IM 回复反向进入自动化会话。
- 新增服务端能力只发消息，不涉及文件读写。

## 4. 实施步骤

1. 通知：偏好、请求权限的两个入口、`finishStream` 结束原因、内容与点击跳转、注释修正；i18n（22 语言）。
2. 侧边栏状态：前端三态；`/web/chat/sessions` 加 `running` 与刷新后恢复。
3. 自动化推送：`AutomationMeta` 字段（旧数据缺键兼容）、表单、发送逻辑；单测覆盖缺省不推送、summary 截断、渠道未连接时只记日志不影响任务结果。
4. 浏览器实测：后台标签页完成通知、点击跳转；两个会话并行，一个失败；刷新后 spinner 恢复；自动化任务推送到飞书（用测试机器人）。

## 5. 风险

- 浏览器通知需要安全上下文：通过局域网 IP 的 http 访问时 `Notification` 不可用，需要在开关旁提示原因（`window.isSecureContext` 为 false 时禁用开关并说明）。
- 判忙逐个查询在会话很多时有开销；如有问题改为后端维护运行中会话集合。

## 6. 待决策

1. 通知默认关闭 + 首次提示，还是默认开启并在首次完成时请求权限。建议前者。
2. 未读、失败状态是否持久化（存 UiState，跨刷新保留）。建议先只放内存。
3. Web 会话绑定 IM 后目前推完整答案，是否增加按会话的「仅完成通知 / 不推送」选项。建议本阶段不改，后续按反馈再定。
4. 自动化推送的目标选择方式（选已绑定的机器人，还是选「某个已绑定 IM 的 Web 会话」）。建议前者。
