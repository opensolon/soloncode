# Web 消息列表 UI 测试用例

## 目的与范围

验证 `web.html` 新版消息列表在消息结构、交互、状态、主题、内置皮肤、字号、语言和视口变化下保持可读、顺序正确且可操作。消息通过页面现有 `processWebEventNow` / `replayLastTrace` / `ProcessView` 管线渲染，不以手写静态 DOM 代替功能测试。

## 主题、皮肤与字号的组合

主题由 `body[data-theme="light|dark"]` 控制；用户显式切换是浅/暗两态，系统深色仅是未设置主题时的 CSS fallback，不是第三种保存态。皮肤由 `body[data-skin]` 及动态加载的 `skin.css` 提供变量覆盖。内置矩阵：

| 皮肤 | 浅色 | 深色 |
|---|---:|---:|
| default | 测试 | 测试 |
| eyecare | 测试 | 测试 |
| contrast | 测试 | 测试 |

每组再覆盖系统字号比例 0.85 / 1 / 1.5，确认新消息行跟随 `--fs-* × --font-scale`。测试主题/皮肤只操作 `applyTheme`、`applySkin`，不直接写色值模拟。

## 功能用例

| ID | 场景 | 通过条件 |
|---|---|---|
| MSG-01 | 正文 Markdown（段落、链接、代码块） | 正文宽度、代码块与行内过程清楚；代码不横向撑破消息区 |
| MSG-02 | 连续 thinking/tool 事件 | 收为一个执行过程摘要；默认折叠；计数和最近动作准确 |
| MSG-03 | 工具—正文—工具交错 | DOM/视觉顺序严格匹配事件顺序；正文两边为独立摘要 |
| MSG-04 | 单独一张工具卡 | 不额外生成执行过程包装层；详情仍可展开 |
| MSG-05 | 完成、运行中、失败、中断 | 状态文字和状态类一致；正常完成不产生错误状态；中断未完成工具不伪报完成 |
| MSG-06 | task / task_start 与 task_wait | 子任务呈一行摘要；task/task_start 不重复显示工具卡；task_wait 仍是主过程工具卡；并行任务各自独立折叠和结算 |
| MSG-07 | 思考展开 | 可用鼠标和键盘；ARIA 状态正确；用户展开选择在流式刷新后保留 |
| MSG-08 | 工具详情 | 参数/输出/diff/终端代码能访问；内容长时内滚动，不推动整页横向溢出 |
| MSG-09 | HITL 待审批 | 审批操作始终可见，不被相邻过程折叠；批准/拒绝控件可聚焦 |
| MSG-10 | 插话（steer） | 用户气泡样式；分隔前后过程；浅色/暗色与用户气泡变量一致 |
| MSG-11 | 系统错误与用户停止 | 同属 `.chunk-error`，共享样式；真正错误与停止都不被误分类成正文 |
| MSG-12 | 历史回放 / 运行中刷新 | `replayLastTrace` 后摘要与实时一致；顺序、去重、折叠状态正常；无空包装/重复操作行 |
| MSG-13 | 任务异常、后台、未完成回放 | 失败/中断/后台文字正确；错误、审批和任务边界不会被过程摘要吞掉 |
| MSG-14 | 折叠键盘操作 | Tab 聚焦、Enter/Space 切换；`aria-expanded`、`aria-controls` 与成员显隐一致 |
| MSG-15 | reduced motion | `prefers-reduced-motion` 下状态点动画停止；其余状态仍可辨 |
| MSG-16 | 390×844、768×900、1280×860、1920×1080 | 无水平溢出；窄视口摘要优先保留状态和内容，长动作合理截断 |
| MSG-17 | 长会话多轮 | 新旧轮次间距有层次；滚动不闪烁、不丢 DOM、不重复摘要 |
| MSG-18 | 22 语言抽检（zh-CN / en / ar） | 文案已翻译、行不被硬编码英文污染；RTL 方向支持需另行确认 |

## 浏览器断言

1. DOM 语义：消息/过程/任务/错误节点数量、顺序、aria 属性、真实渲染事件数。
2. CSS：检查 computed style 与 token，而不只看截图；抽检正文/摘要/状态/错误/HITL 的颜色和字号。
3. 视口：`document.documentElement.scrollWidth <= innerWidth`；过程头部不遮挡、按钮可点击。
4. 交互：折叠/展开鼠标键盘；用户选择经下一事件和收尾后保留；详情可滚动。
5. 截图：浅/深主题、三种内置皮肤、窄屏、失败与任务展开态，留作人工核对。

## 执行记录

### 本轮执行结果

- 使用 `agent-browser` 打开静态 `web.html`，通过真实 `processWebEventNow` / `finishStream` / `replayLastTrace` 管线注入与 WebSocket envelope 形状一致的事件（正文、thinking、tool.start/end、task.start/done、HITL、插话、停止/错误）。历史回放实际走 `replayLastTrace`，包含未完成工具和同 run 幂等回放。
- 功能与视口：390×844、768×900、1280×860、1920×1080 四种视口各 54/54 断言通过（共 216 次检查）。覆盖 Markdown、连续过程摘要、正文边界、单工具、运行/完成/失败/中断、失败子任务、task_wait、HITL 可见、插话、任务/工具/过程展开、ARIA、键盘 Enter、回放去重、窄屏横向溢出。
- 主题/皮肤：default、eyecare、contrast × light/dark 六组全部渲染。`applyTheme` / `applySkin` 后消息样式无横向溢出；皮肤主题变量实际生效。执行过程摘要文字对 `--bg-main` 的计算对比度为 4.83–12.19；发现默认暗色下 `--text-tertiary` 对背景偏弱，将过程摘要、任务计数/状态等弱文本改用 `--text-secondary`。新 UI 原先若干 11/12/13px 写死字号会绕过系统字号比例，已改用 `--fs-xs/sm/base`；0.85/1/1.5 比例分别得到 11.05/13/19.5px。状态点移除了固定色 shadow，避免皮肤颜色看起来不一致。
- 键盘：对真实折叠按钮聚焦后由浏览器发送 Enter，`aria-expanded` 从 false 变 true，焦点保留、成员可见。
- 语言：zh-CN、en、ar 切换，检查文案不泄漏 i18n key；**Arabic 只检查文字/翻译，应用本身未设置 RTL `dir`，不宣称 RTL 布局通过**。
- 视觉：已人工检查默认浅色、护眼浅/深、高对比深色下的实际渲染；主题矩阵其余组合也核对了 computed style。浏览器自动化对 `prefers-reduced-motion` 的 emulation 未成功生效（查询仍为 false），该项只确认 CSS 有 reduced-motion 规则，未计入通过。

### 尚未覆盖 / 实测边界

- 静态 HTTP 页面没有后端：没有连真实 WebSocket、模型、真实历史接口或审批 API；没有真实用户长会话滚动压力测试。
- 工具详情滚动、任务后台状态、实时用户展开后跨多个流式刷新保留、真实 custom skin 包均未做完整端到端测试；当前主题矩阵覆盖三款内置皮肤。
- 长会话多轮和 RTL 方向需独立实测。后端接入、真人模型输出仍需另行端到端验证。
