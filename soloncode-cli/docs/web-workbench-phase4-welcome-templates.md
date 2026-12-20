# 阶段四：欢迎页场景模板与「办公 / 开发」分组入口

> 状态：暂缓（2026-12-20 复盘后决定，见 [web-workbench-roadmap.md](web-workbench-roadmap.md) 第 3 节；本期只做其中的缺陷修复部分）
> 总览：[web-workbench-roadmap.md](web-workbench-roadmap.md)

## 1. 目标

参考 WorkBuddy 新建任务页的「日常办公 / 代码开发」切换与场景模板，降低不熟悉的用户的上手门槛：欢迎页输入框下方展示一组场景卡片，点一下就把一段写好的任务说明放进输入框（可选同时切换智能体），用户补充内容后发送。

验收标准：

1. 欢迎页输入框下方显示按「办公」「开发」分组的模板卡片，可以收起，收起状态跨刷新保留。
2. 点击卡片：把模板正文填入输入框、光标停在待补充处；模板声明了智能体时，工具栏智能体选择器同步切换（可再改）。
3. 用户和工作区可以自定义模板（放文件即可），同名覆盖内置模板。
4. 不引入新的「模式」或「专家」概念；分组只是模板的分类。

## 2. 现状（依据）

- 欢迎页 `#newChatView`（`web.html:154-254`）：标题由 `_renderGreeting` 按 `newchat.greeting` 渲染（`web-bootstrap.js:136-152`）；输入框下方的 `.newchat-extension-space`（`web.html:253`）是 `aria-hidden` 的空占位，宽度与输入框同为 780px（`app.css:429,433`），无 JS 引用，正好作为挂载点。
- 斜杠命令：`/web/chat/hints` 返回命令、智能体、技能（`ChatWebController.java:431-490`）。用户与工作区的 Markdown 命令放 `.soloncode/commands/*.md`，支持 `$ARGUMENTS`（`MarkdownCommand.java`）。但 `MarkdownCommand` 只保留 name、template、description、model，不保留其它 front matter，无法承载分组、所属智能体等信息。
- 内置智能体只有 general / explore / plan / bash（`solon-ai-harness-core/src/main/resources/META-INF/solon/ai/harness/agents/`，英文版在 `agents-i18n/*_en.md`），没有办公类智能体。
- 智能体选择器 `#newChatAgentSelector`，选中配了模型/推理强度的智能体时工具栏会自动跟随（既有定论，`chat-model-selector.js applyAgentModel`）。

## 3. 设计

### 3.1 模板载体

新增独立的模板文件，不复用斜杠命令（命令是「执行」，模板是「填入输入框让用户改」，语义不同，也避免改框架的 `MarkdownCommand`）。

位置与优先级（同名先到先得，与命令注册一致）：

1. 工作区 `.soloncode/templates/*.md`
2. 用户 `~/.soloncode/templates/*.md`
3. 内置：soloncode-cli classpath `META-INF/soloncode/templates/`，中文为默认文件，英文为 `templates-i18n/<name>_en.md`，其它语言回落英文（与内置智能体的多语言做法一致）。

文件格式：

```markdown
---
title: "周报"
description: "根据本周的提交、文档或要点整理一份周报"
group: "office"          # office | dev | 自定义分组名
agent: ""                # 可选，选中时切换智能体；不存在则忽略
order: 10                # 可选，排序
---
请根据下面的材料帮我写一份本周周报，按「本周完成 / 问题与风险 / 下周计划」三部分组织，输出为 Markdown 文件保存到工作区：

{{cursor}}
```

- `{{cursor}}` 标记填入后光标位置（填入时移除该标记）。
- 文件大小上限 32KB；`title` 缺省用文件名。

### 3.2 后端

- 新增 `TemplateService`（放 `workspace` 包下，按工作区加载并缓存；模板目录不是挂载，不加文件监听，每次请求比对目录与文件 mtime 决定是否重新加载）。工作区路径经 `WorkspaceRuntimePort` 获取，不 import `api.web.*`。
- 接口 `GET /web/chat/templates?locale=` → `[{name, title, description, group, agent, order, body, source}]`，`source` 为 builtin / user / workspace。
- 不提供在线编辑接口（本阶段用户通过文件面板直接编辑模板文件）；管理页的模板编辑放到后续。

### 3.3 前端

- `.newchat-extension-space` 改为模板区（去掉 `aria-hidden`，调整 flex 与移动端高度）：
  - 顶部一行：分组切换（「全部」「办公」「开发」及自定义分组，纯文字标签）+ 右侧「收起」文字按钮。
  - 卡片网格：标题 + 一行描述，最多显示两行 6 张，其余「更多」展开。
  - 收起状态存 `UiState('welcome-templates-collapsed')`；上次选的分组存 `UiState('welcome-templates-group')`。
- 点击卡片：填入 `#newChatInput`，定位光标，触发输入框自适应高度；`agent` 非空且存在时调用智能体选择器的切换方法（走现有自动跟随模型/推理强度的逻辑）。
- 对话中输入框不显示模板区；斜杠补全中也不列模板，避免与命令混淆。
- 新文件 `static/js/chat/chat-templates.js`；i18n 新增分组名、按钮文案（22 语言）。

### 3.4 内置模板（初版建议，待确认）

| 分组 | 模板 |
|---|---|
| 办公 | 周报、会议纪要整理、数据表分析报告、PPT 大纲、资料调研报告、批量整理文件 |
| 开发 | 讲解这个项目、代码审查当前改动、补单元测试、定位并修复报错、写接口文档、重构建议 |

办公类模板产出以文件为主（与阶段一产物页配合）；开发类模板 `agent` 留空，沿用当前智能体。

## 4. 实施步骤

1. `TemplateService` + 接口 + 内置模板文件（中英两版）；单测：三层覆盖顺序、缺省 title、超限跳过、locale 回落。
2. 前端模板区、分组、收起、填入与切换智能体；i18n。
3. 浏览器实测：桌面与移动端布局；无模型时引导遮罩（`#onboardingMask`）与模板区共存；自定义模板放入后刷新可见。

## 5. 风险

- 欢迎页垂直空间有限，模板区不能把输入框挤出首屏；移动端默认收起。
- 内置模板的多语言维护成本：只维护中英两版，其它语言显示英文。

## 6. 待决策

1. 模板用独立的 `templates` 目录（推荐），还是复用斜杠命令并扩展 `MarkdownCommand` 保留额外 front matter（需改框架）。
2. 内置模板清单（第 3.4 节）。
3. 是否同时内置一个办公类智能体（例如面向文档、表格、PPT 的提示词与工具组合），供办公模板引用。建议先不内置，办公模板只靠提示词，观察效果后再定。
4. 分组是否要在工具栏层面体现为「办公 / 开发」切换（WorkBuddy 的做法）。建议不做，只在模板区分组，避免引入第二个「模式」概念（阶段二已有权限档位）。
