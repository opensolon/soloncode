# 阶段一：产物页与文件预览增强

> 状态：暂缓（2026-12-20 复盘后决定，见 [web-workbench-roadmap.md](web-workbench-roadmap.md) 第 3 节；本期只做其中的缺陷修复部分）
> 总览：[web-workbench-roadmap.md](web-workbench-roadmap.md)

## 1. 目标

参考 WorkBuddy 结果区的「产物」视图，让用户在不翻对话的情况下看到本会话 AI 生成或修改过的文件，并能直接预览、下载。

验收标准：

1. 右侧工作区面板新增「产物」页，列出当前会话里 write / edit / rm 成功涉及的文件（含子智能体的调用），刷新页面、切换会话后能完整还原。
2. 每个产物可一键预览（复用中央查看器）和下载。
3. 查看器能预览 HTML（沙箱）、CSV（表格）、PDF（浏览器内置）；超过 2MB 的图片也能预览。

## 2. 现状（依据）

- 右侧面板 tab 写死在 `web.html:446-456`（tasks / files / gitDiff），内容区 `#tabContentTasks|Files|GitDiff`。切换逻辑在 `static/js/workspace/workspace-git.js:99-117`，按 `'tabContent' + 首字母大写(data-tab)` 找内容区，并 `UiState.set('workspace-active-tab', ...)`；新 tab 只需补 HTML 和一个刷新钩子。
- 实时事件：`tool.end`（`ToolEndPayload`：callId、name、args、isError、diff）带 `args.file_path`；`ToolPresentationFilter` 会搬走 write 的 content、edit 的 edits，但保留 `file_path`。子智能体事件经 `TaskWrapEvent` 解包后同样下发（`WebEventMapper.java:75-94,131-138`）。
- 历史缺口：会话 `*.messages.ndjson` 只存用户输入与最终回答（`LastTraceService.java:48-49`）；`/web/chat/messages/last-trace` 只能还原最后一轮。因此全会话产物必须新增持久化。
- `system.filer_change` 由 `FileWatchService.buildFrontendJson` 手工拼装、不带 sessionId，且按需监听（只挂展开过的目录），不能用于产物归属。`SystemFilerChangePayload` 类未被引用，不依赖它。
- 预览：`openFileViewer`（`workspace-git.js:549-652`）不分类型先请求 `/web/chat/filer/read`（2MB 上限，超出 413），再用 `read-raw`（10MB 上限）。图片/视频/Markdown 可预览；`BINARY_EXTS`（`:655-688`）把 pdf 与 Office 判为不可预览，只能「系统打开」（`/web/workspace/open-file`）。
- `read-raw`（`FilerWebController.java:168-216`）只认图片/视频 MIME，其余 `application/octet-stream`，没有 `Content-Disposition`，前端也无下载功能。
- `codecli/artifact/` 是 IM 图片回复的发布机制，与本阶段的「文件产物」无关，只借鉴其安全读取思路。
- pom 中无 POI / PDFBox / Tika 等 Office/PDF 依赖。

## 3. 设计

### 3.1 后端：产物记录

新增 `org.noear.solon.codecli.session.ArtifactLog`（放 session 包，不依赖 api.web）：

- 文件：`sessions/<sessionId>/<sessionId>.artifacts.ndjson`，与快照同目录。
- 每行一条：`{ts, runId, callId, tool, mount, path, agentName, taskId}`。`tool` 取 write / edit / rm；`mount` 为空表示工作区根，`path` 为相对路径（由 `file_path` 规范化：去掉 `@mount/` 前缀拆出 mount；绝对路径若落在工作区或挂载根内则转相对，否则丢弃）。
- 写入时机：在 Web 宿主的事件管线里、`ToolCallEndEvent` 映射为 `tool.end` 的位置（`WebEventMapper` 131-138 附近）旁路调用；只记 `isError=false` 的调用。IM 来源的轮次也走同一管线，一并记录。
- 追加写、单文件上限（建议 2 万行，超出只保留最近的），写失败只记日志不影响主流程。
- 生命周期：会话删除时随目录删除（核对 `SessionJanitor`）；fork 时复制；`/clear` 不清（文件仍在磁盘）；rewind 待决策（见第 6 节）。

新增接口（放 `SessionWebController` 或新建 `ArtifactWebController`，经 `runtimePort()` 取会话目录）：

```
GET /web/chat/artifacts?sessionId=web-xxx
→ [{mount, path, name, lastTool, count, firstTs, lastTs, exists, size, lastModified}]
```

- 按 (mount, path) 聚合，按 lastTs 倒序；`exists/size/lastModified` 查询时实时读取文件状态，删除后的文件显示「已删除」。
- 校验 sessionId 格式与 `ownsSession`（`AbstractWebController.java:149-155`）。

### 3.2 后端：下载与 MIME

`/web/chat/filer/read-raw` 增加可选参数 `download`（`@Param(value="download", required=false) Boolean`）：

- `download=true` 时加 `Content-Disposition: attachment; filename*=UTF-8''<编码名>`；否则 `inline`。
- MIME 表补齐：pdf、html、csv、txt、json、svg（已有）、docx/xlsx/pptx。HTML 以 `inline` 返回时加 `Content-Security-Policy: sandbox allow-scripts`，防止直接打开时同源执行。
- 下载的大小上限：建议下载单独放宽到 100MB（流式输出，不读入内存），预览仍保持 10MB。具体数值待决策。

### 3.3 前端：产物页

- `web.html`：在「审查」后新增 `<button class="workspace-tab" data-tab="artifacts" data-i18n="workspace.tab.artifacts">产物</button>` 与 `#tabContentArtifacts`（列表 + 空状态）。
- 新文件 `static/js/workspace/workspace-artifacts.js`：
  - 切到该 tab、切换会话、`soloncode:run-done` 时请求 `/web/chat/artifacts` 全量刷新。
  - 在 `chat-streaming.js` 的事件分发处（处理 todowrite 的同一位置，约 1510 行）挂钩：当前会话收到成功的 write/edit/rm 的 `tool.end` 时增量插入/更新一行，并让 tab 上的计数徽标加一（复用 `#todoBadge` 的样式）。回放链路 `replayTraceEvent` 走同一分发，不会重复计数（按 mount+path 去重）。
  - 每行：文件名、相对路径（灰色）、动作文字「新建或覆盖 / 修改 / 删除」、时间；操作按钮「预览」「下载」「在文件树中定位」。不用彩色圆点或符号。
  - 点击行调用 `window.openFileViewer(path, name, undefined, {mount})`；下载用 `<a href=read-raw?...&download=1 + wsAndSuffix()>`（浏览器直发 URL 必须带 `wsAndSuffix()`，见 `browser-support.js:98-112`）。
- 空状态文案：「本会话还没有生成文件」。

### 3.4 前端：预览增强

`openFileViewer` 先按扩展名分流，再决定是否请求 `/read`：

| 类型 | 方式 | 说明 |
|---|---|---|
| 图片、视频 | 直接 `read-raw` | 不再先走 `/read`，解决 2MB 以上图片 413 |
| HTML / HTM | `iframe sandbox="allow-scripts"` + 源码/预览切换 | 不加 `allow-same-origin`；资源加载方式见下 |
| CSV / TSV | 前端解析成表格，上限 5000 行，超出提示 | 自写轻量解析（处理引号、换行），不引第三方库 |
| PDF | `<iframe src=read-raw(inline, application/pdf)>` | Chrome 不在沙箱 iframe 里渲染 PDF，此处不加 sandbox；PDF 内脚本由浏览器内置查看器隔离 |
| Office | 保持「系统打开」，新增「下载」按钮 | 本期不做渲染（见待决策） |

HTML 中相对路径资源（css/js/图片）的加载有两种做法：

- 方案 A（推荐）：新增路径式只读路由 `GET /web/chat/filer/raw/{workspaceId}/{mount或_}/**`，相对 URL 自然解析；同样走 `FileService` 围栏，响应统一带 `CSP: sandbox allow-scripts`。
- 方案 B：沿用 Markdown 的 srcdoc 做法，前端把 `src/href` 改写成 read-raw URL。实现快，但 JS 里动态拼的路径无法改写。

## 4. 实施步骤

1. 后端 `ArtifactLog` + 管线挂钩 + `GET /web/chat/artifacts`，单测覆盖：路径规范化（相对、`@mount/`、工作区内绝对路径、越界绝对路径）、去重聚合、isError 不记录、子智能体调用被记录、fork 复制。
2. `read-raw` 的 download 参数、MIME 补齐、HTML 的 CSP 头；契约测试 `@Param required=false`。
3. 产物页 HTML/JS/CSS + i18n（22 语言）。
4. 预览分流：图片直读、CSV、PDF、HTML（按决策选 A 或 B）。
5. 浏览器实测：主智能体与子智能体各写一个文件；刷新后还原；切换会话；删除文件后显示「已删除」；下载中文文件名；HTML 内脚本无法读取 `/web/*` 接口（opaque origin）。

## 5. 风险

- 安全：HTML 预览是执行模型生成的脚本。必须保证 iframe 无 `allow-same-origin`，且直接访问路由时也有 `CSP: sandbox`；同时核对 solon-web-cors 配置不会对任意来源放行带凭据请求。
- 团队模式：下载与路径式路由属于新增服务端读文件能力，必须走 `FileService` 的围栏与挂载拦截，实施前确认团队模式边界的实际实现位置。
- 体量：长会话产物日志增长，靠行数上限与按需读取控制。

## 6. 待决策

1. bash / 脚本间接生成的文件（如 python 生成的 pptx、png）是否纳入？可选做法：每轮结束对工作区做一次受限扫描（复用「搜索规则」的忽略目录，只看本轮开始后 mtime 变化的文件，限 200 个、深度 6），结果以 `tool=bash` 记入。建议放到一期之后的小迭代。
2. HTML 资源加载用方案 A 还是 B。
3. 下载大小上限。
4. rewind 后是否从产物页移除被回退轮次的记录（文件本身不会被 rewind 恢复，建议保留并标注）。
5. Office 预览：本期不做；后续可选后端引入 POI（体积约 10MB+）或调用 markitdown 转 Markdown 预览，需单独评估。
