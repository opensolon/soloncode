
### vNEXT

* 调整 soloncode web 设置「编辑模型」表单去掉「设为默认模型」（改在「大模型」列表行上设置；新增第一个模型时自动设为默认，改名时默认模型跟着新名字走）；统一设置里的测试按钮：模型、供应商、连接器、OpenAPI 的按钮都叫「测试」并带图标（连接器原为「检测」，OpenAPI 原为「测试连接」，供应商原无图标），测试中统一显示转圈与「测试中...」
* 调整 soloncode web 设置「大模型」面板去掉模型搜索框（列表已按供应商分组并有启用筛选，挑模型在对话的模型选择器里），供应商表单勾选模型时的搜索保留；「已启用 / 未启用 / 全部」筛选改为有配置时一直显示
* 调整 soloncode web 设置「大模型」列表：去掉供应商分组底部的「管理模型」行（与编辑进同一表单），已添加数量并入标题说明，编辑提示改为「编辑供应商与模型」；供应商还没有模型时显示「添加模型」，直接定位到表单的模型区，已有密钥或本机地址时自动拉取一次模型目录；本机地址（如 Ollama）不再提示未配置密钥；「添加」菜单说明精简为「供应商：一个密钥，多个模型」「单个模型：本地模型或私有网关」
* 调整 soloncode web 设置「大模型」页合并为一个列表：去掉「供应商」页签，供应商与模型在同一列表按分组管理，标题为「大模型」；新增「已启用 / 未启用 / 全部」筛选（按是否出现在对话的模型选择器划分，记住上次选择；没有未启用的内容时整行隐藏）；在当前筛选里切换开关后该行留在原位并提示去哪儿找；不再显示「已停用」文字，状态只由开关表达，供应商停用时其下模型开关不可操作；「设为默认」与编辑在悬停时出现，点击供应商名即可编辑；默认模型不可用时在顶部提示另选
* 调整 soloncode web 设置「大模型 → 模型」页改为按供应商分组（参考 DeepSeek Harness）：每个供应商一张卡片，显示接口、地址、密钥是否配置与已选模型；不属于供应商的模型归入「直连模型」；行内可设为默认、启用或停用；停用的供应商折叠显示而不消失；模型多于 12 个时出现搜索框
* 调整 soloncode web 大模型添加入口：「+ 添加」菜单与无模型时的两张起步卡片给出「连接供应商（推荐）」与「添加单个模型（直连）」；添加供应商时可选常用预设（DeepSeek、OpenAI、Anthropic、Gemini、OpenRouter、Kimi、GLM、硅基流动、Ollama），预填地址与接口规范；供应商表单新增「测试」（对选中模型发一次真实对话请求，与拉取模型列表区分）与「设为默认模型」（当前没有默认模型时自动预选）；保存后回到模型页并高亮新卡片
* 调整 soloncode web 模型与供应商表单：请求头、超时、并发数、默认选项收进「高级设置」（已有值时自动展开）；供应商生成的模型在编辑页只读地址、密钥、请求头与接口规范，并可跳转到供应商修改，服务端同样以供应商为准
* 修复 soloncode web 大模型设置的数据一致性：在模型编辑页改的上下文长度不再被下次保存供应商覆盖（只在未设置时补上，或采用在供应商表单里显式改的值）；保存供应商后同步模型失败会明确提示；删除、停用供应商前说明受影响的模型数及是否含默认模型
* 修复 soloncode web 大模型设置接口返回明文 API 密钥：模型与供应商的列表、详情只返回是否已配置与脱敏预览，敏感请求头同样脱敏；编辑时密钥留空即沿用原值，拉取模型与测试由服务端补上已存密钥
* 调整 soloncode web 技能市场外链按钮为连接器市场同款图标按钮并移到「安装到」左侧；「其它」面板记住上次选中的标签，下次进入时恢复；web.html 左侧设置标签及「其它」面板标签统一为 34px 高度
* 添加 soloncode web 技能市场中启用魔搭 ModelScope（modelscope.cn）技能中心，与 SkillHub、ClawHub 并列；支持浏览、搜索、详情预览与安装
* 添加 soloncode web 连接器市场「魔搭 ModelScope MCP 广场」并设为默认源：中文、万余条，详情带结构化启动配置（命令、参数、环境变量、请求头、是否必填），不再依赖解析 readme；内置 14 个分类。受魔搭匿名接口配额限制，每个搜索词或分类最多浏览前 100 条
* 添加 soloncode web 连接器市场启用「MCP 官方 Registry」（境外源），市场下拉依次为：魔搭、腾讯云、Smithery、官方 Registry
* 添加 soloncode web 连接器保存/检测前支持预装 uvx（Python）依赖：用与真实启动一致的参数建好 uv 环境，只运行绝对路径的系统空命令，不启动 MCP 服务；是否已预装用 `uvx --offline` 判断，不联网。解决首次检测 uvx 连接器时下载依赖超过 90 秒超时。另识别 `uv tool run`、Windows 的 `cmd /c npx|uvx` 写法；只接受包名与版本，自定义索引、git 源、本地路径等一律跳过预装
* 修复 soloncode web 连接器 docker 预拉镜像只取最后一个参数当镜像名：改为只认 `docker run`，按选项规则取镜像，`docker exec` 等不再误拉镜像
* 调整 soloncode web 连接器保存/检测前的依赖准备：缺少本地依赖时直接安装（不再弹确认框），安装完成或已安装则自动继续保存/检测；npm 包是否已缓存改用 `npm pack --offline --dry-run` 判断，修复带作用域的包装完仍提示未安装；同一表单装过的配置再保存不重复检查
* 调整 soloncode web 连接器市场：每条都有「打开外部页面」按钮（仓库 → 项目主页 → 市场详情页）；没有可导入启动配置的条目改为直接打开手动添加表单并给出文档入口；腾讯云广场列表不再显示不实的「stdio / HTTP」
* 修复 soloncode web 连接器市场依赖准备接口未挂上，保存/检测前不弹安装提示；修复连接器编辑表单打开时残留上次的检测结果

### v2026.12.16

* 调整 soloncode web 用户界面风格

### v2026.12.15

* 调整 soloncode web 消息列表样式：过程行与任务组对齐 GWork 桌面端，收纳连续的思考与工具活动；统一任务状态、插话、错误与过程间距样式；字号跟随全局设置，弱文本适配主题和皮肤
* 添加 soloncode web 消息列表快捷操作：仅作用于当前对话，可一键收起已展开的过程、任务、工具详情和思考内容，待审批操作保持可见；滚动离底部后可快速回到最新消息并恢复流式跟随。按钮为圆形 SVG 图标，支持主题、皮肤与无障碍标签
* 调整 soloncode web 子任务任务组类型标签为「子任务」，保持多语言用词一致
* 修复 soloncode 审查面板「生成摘要」在仅支持流式请求的模型服务上失败：内部改用流式调用，等待智能体完成后提取最终摘要；校验模型错误和异常结束，不再把兜底错误答复当作成功摘要
* 升级 ACP SDK 至 0.84


### v2026.12.12

* 修复 soloncode cli 上下文占用显示偏大甚至超过 100%：改为读取压缩拦截器推送的当前估算值（`ContextSizeEvent`，含系统提示、工具定义等固定开销，窗口长度同口径），不再用跨回合累计的 `promptTokens`（那是同一任务内各回合输入的总和，回合越多越高）；未收到事件时宁可不显示
* 调整 soloncode 设置「通用 → 历史模式」的「精简」说明：为便于命中模型缓存，起点每隔约半个窗口才移动一次，实际带的是 N 到约 1.5N 条（默认 12~17 条）
* 调整 soloncode 界面用词：Agent 统一称「智能体」（主智能体 / 子智能体），「代理」只留给 HTTP 代理；技能工具标签改为「加载技能」，22 个语言包去掉「专家」语义（技能与智能体是两回事）；「子代理并发数」改称「子智能体任务并发数」，并注明是同一会话中同时运行的后台子智能体任务上限、超出排队

最近减少的工具汇总：

| 减少工具                                                                     | 增加工具    | 备注                       |
|------------------------------------------------------------------------------|-------------|----------------------------|
| skilllist,skillsearch,skillread,skillrefresh                                 | skill, rm   |                            |
| memory_search,memory_recall,memory_extract,memory_prune,memory_consolidate   |             | 由 cli 能力替代            |
| lsp                                                                          |             |                            |
|                                                                              |             |                            |
| add_model,add_mcp_server,add_api_server                                      |             | 改为命令 llm、mcp、openapi |

### v2026.12.10

* 调整 soloncode 去掉 CODE.md 机制：不再生成 `.soloncode/CODE.md`、不再改 `.gitignore`，「工具权限」去掉 `code` 选项；已有的 `.soloncode/CODE.md` 可自行删除（**有行为变化**）
* 调整 soloncode AGENTS.md 加载方式：用户级 `~/.soloncode/AGENTS.md` 与项目各层 `AGENTS.md` 现在主代理和子代理都会带上，修改后立即生效；不再加载 `<工作区>/.soloncode/AGENTS.md`，请把内容移到工作区根目录的 `AGENTS.md`（**有行为变化**）
* 调整 soloncode 安装时不再预置 `~/.soloncode/AGENTS.md`，已有的照旧保留（**有行为变化**）
* 调整 soloncode 去掉 LSP（诊断常误报，模型会去“修”不存在的错误）：去掉 `lsp` 工具及相关设置，旧配置自动忽略。需要校验代码时，把编译命令（如 `mvn -q compile`）写进 `AGENTS.md`；旧版留下的 `solon-lsp` 缓存目录可自行删除（**有行为变化**）


### v2026.12.8

* 调整 soloncode 心智记忆改为文件型记忆（参照 ZCode）：每条记忆一个 md 文件，另有一份 `MEMORY.md` 索引；本工作区记忆在 `<工作区>/.soloncode/memory`（模型看到的是 `@workspace-memory`），跨项目记忆在 `~/.soloncode/memory`（`@user-memory`）。模型不再有 `memory_*` 专用工具，改用通用文件工具读写删；每次只把索引放进上下文，正文按需读取。旧记忆（`shared__*.md`）首次打开时原地转换，原文件备份到 `.legacy-<日期>/`（已过期的条目不转；会话隔离留下的条目只备份）。设置页去掉「语义匹配条数 / 重要加载条数 / 摘要控制长度」，新增「每轮结束后后台自动提取记忆」（缺省关；与 ZCode 一样接着本轮对话的上下文提取，可命中提示词缓存）与「提取用模型」（留空则与对话同一模型）；记忆面板改为直接编辑 md 文件（新建时自动在索引里加一行，删除时一并去掉索引行），旧配置里的三个字段加载时忽略（**有行为变化**）
* 添加 soloncode `rm` 工具的接入：桌面审批模式下与 write / edit 一样需要批准（写入或删除 `@workspace-memory` / `@user-memory` 下的文件免审批），ACP 按删除类工具展示，设置页「工具权限」与智能体编辑可勾选
* 调整 soloncode `/memory` 改由记忆插件（solon-ai-harness-memory）内置提供，不再随安装包带 `commands/memory.md`：按新记忆结构整理（对照 `MEMORY.md` 与文件修复索引、合并重复、删除过时、纠正放错目录的条目；与 AGENTS.md / CODE.md 冲突时以它们为准且不修改它们），正文按启用的记忆目录生成、跟随界面语言，可带补充要求（如 `/memory 删掉关于 JDK 的`）；重新安装时会删掉旧版自带且未改过的 `~/.soloncode/commands/memory.md`，改过的保留并提示（内置命令优先，想继续用请改名）
* 调整 soloncode 心智记忆面板：保持原有的单栏列表样式（每行名称 + 「工作区」徽标 + 修改时间，展开即编辑，新建 / 整理 / 清空在面板头部；展开后只编辑正文，不显示 frontmatter 元信息：已有条目保存时原样保留原文件的 name / description / type，新建时按文件名、正文首行与所选作用域自动生成），列表上方新增搜索（文件名与描述）与刷新；索引 `MEMORY.md` 不作为一条记忆显示、也不能在面板里直接改或删（它由模型维护），面板新建记忆时往索引补一行、改了描述时只更新那一行的说明、删除时去掉那一行；索引与实际文件对不上时（有文件没写进索引、索引指向已删文件、超出上限），列表上方出现一行提示（悬停看明细），可点「同步索引」增量修复；清空会同时清空工作区与全局（跨项目）记忆，确认框写明全局记忆影响所有项目；记忆未启用时显示提示而不是空列表；「整理记忆」改为填入 `/memory`（原来的 `/memory clean` 会把 clean 当成补充要求）；副标题、字段名等不再写死中文

### v2026.12.5

* 添加 soloncode 后台子任务完成通知（对齐 Claude Code 的后台子代理）：Web、桌面、CLI 会话里，主代理用 `task_start` 派出的任务在本轮回答结束后继续运行，结束时自动把结果送回主代理并开一轮继续处理；本轮还在进行时，结果在主代理下一步前自动送到，不必干等。Web 对话里这条通知折叠成一行「后台子任务已完成」，可展开查看，不显示成用户消息；桌面端开一条新的助手消息，开头一行提示「后台子任务已完成，继续处理」。无头模式、SDK、ACP 仍是本轮结束即取消。按停止时后台任务照常停下；重启后不恢复（gitee IL057J）
* 修复 soloncode web 本轮结束时还在跑的后台子任务显示为「已中断」（成功后也是警示图标），子任务尚未产生过程时任务组被当空组删掉：本轮没被取消时改为「后台运行中」（时钟图标，悬停提示结果会自动送达，空组保留）；刷新回放同口径（`last-trace` 增 `backgroundRunning`）；完成通知到达时按通知里各任务的成败，把对应的「后台运行中」任务组结算为完成 / 失败 / 已中断（成败取自通知附带的任务报告 `system.user_input.taskReport`，不解析通知正文）；后台任务在用户新发起的一轮里结束、结果在这一轮内送达时，上一轮的任务组原来一直停在「后台运行中」、刷新才对，现在实时结算（新增事件 `task.notice`）
* 调整 soloncode `task_wait` / `task_stop` 在 Web、CLI、ACP、桌面端照常显示工具卡片（原来与 `task` / `task_start` 一起隐藏，长时间等待时像卡住，也看不出调了几次、出错没有提示），卡片里不再放各任务结果原文，改为每个任务一行「任务描述: 状态」（done 成功、failed 失败、stopped 被停止、pending 还没取回，只用 ASCII，Windows 终端也不乱码），Web 卡片头部只显示参数，结果只在展开后显示：展开后每个任务一行「状态词 + 代理名 + 描述」（纯文字，样式同卡片正文，不用彩色文字、图标字体或符号字符），点一行滚到对应的子任务卡片，刷新回放同口径（摘要不受回放结果总额度限制，不再显示「本轮结果体积过大，已省略」）；Web 子任务卡片标题的悬停说明增加这次委派的任务指令（超过 1000 字截断）


### v2026.12.3

* 优化 soloncode 上下文压缩处理
* 修复 soloncode web 同一轮思考内容被拆成多个显示分组的问题：主代理思考期间若有后台子任务（异步 task_start）在执行，子任务事件会把当前展示段切到任务分组，主代理随后的思考流于是落到新的展示段、按「展示段 + 轮次」另建一个思考分组，表现为一句连续的推理被切成几段并列的思考块（切点常落在单词中间）。现在同一轮（reasonId 不变）的思考会回到首次建立的思考分组继续追加，必要时把该分组整体迁移到当前展示段；正文、工具卡与子任务卡的先后顺序不变。子代理的思考仍留在各自的子任务分组内，不与主代理合并；换轮次、子任务续跑（同一任务多次调用）仍各自新建分组
* 修复 soloncode 无头模式把模型调用失败等异常结束报成「回合用尽」退出码的问题：回合用尽只看是否真的超出 `--max-turns`，其它异常结束按错误退出（`is_error` 为 true）
* 调整 soloncode 去掉配置项 `general.maxTurns`（最大回合）与 `general.autoRethink`（自我反思），设置页从未提供这两项，原缺省开着自我反思、回合实际也不受限。现在回合一律不限，也不再每隔约 10 回合插入一条「自我反思」指令；旧配置里的这两个字段加载时忽略、保存时不再写回（手工关过自我反思、把 maxTurns 当硬上限用的，升级后也变为不限）。单次上限保留：无头模式 `--max-turns` 与接口 `max_turns` 现在真正生效（原来被自动续航抵消），超出后停用工具、让模型用文字总结已完成与未完成的工作（参考 opencode），退出码仍为回合用尽
* 调整 soloncode desktop 去掉设置里的「Agent → 最大步数」（`maxSteps`，默认 30）：后端从未读取，改了不生效。同时去掉只为它服务的旧 `config.yml` 读取与 `.soloncode` 目录监听，以及新建工作区默认 settings.json 里的 `ai.maxSteps`
* 调整 soloncode 上下文压缩只按上下文占比（Token 估算）触发：去掉配置项 `general.compressionThresholdMessages`（设置页「压缩触发消息数」，默认 100）。大窗口模型下它会在只用了窗口一小部分时就压缩、反复改写摘要，缓存命中明显下降（gitee IL057J）；旧配置里的这个字段加载时忽略、保存时不再写回。同时 `read` / `grep` 单次最多返回 50KB（原 128KB，超出时模型会分页读），子代理定义里可用 `maxTurns` 单独设回合上限
* 调整 soloncode desktop 去掉设置里的「对话策略 → 压缩触发消息数」（`compressionMaxMessages`，默认 40）：它写入 `general.summaryWindowSize`，后端从未读取，改了不生效

 

### v2026.12.2

* 添加 soloncode ACP 会话历史模式：支持跟随服务端默认、精简、摘要、分层（编码推荐）和完整；仅影响当前会话下一轮发送给模型的历史上下文，不修改全局设置。
* 修复 soloncode web 代码块右上角的复制按钮没有文字、只显示一个空白小框（#IKZQ0G）

### v2026.11.30

* 优化 soloncode web 侧边栏的「搜索聊天记录」不再独占一行：收进「最近对话」标题行最右侧的放大镜（清空按钮移到它左边），点击原地展开成输入框，Esc 或再次点击收起；省下的一行留给对话列表。桌面端两个按钮平时隐藏、鼠标移到标题行时出现，触屏上放大镜常驻；修复没有可清空的对话时清空按钮常驻淡显
* 添加 soloncode web 快速搜索面板（`⌘K` / `Ctrl+K`）：居中浮层按关键词跨会话检索聊天记录，支持上下键选择、Enter 打开、Esc 关闭，与侧栏搜索共用同一接口与结果样式
* 添加 soloncode 遵守 `.gitignore`（默认开启，设置「通用 → 文件显示 → 遵守 .gitignore」可关）：AI 的 ls/grep/glob 递归遍历、代码清单扫描、全文索引与文件搜索跳过被忽略的条目，文件树照常列出、只灰显；显式指定的搜索根（如 `ls target/`）与按路径读写不受影响。规则来源：各层 `.gitignore`（深层覆盖上层）与 `.git/info/exclude`，支持 worktree/子模块，嵌套仓库重新计算，父目录被忽略时取反放不回；不要求位于 git 仓库内（没有 `.git` 时以搜索根为锚点读它及其下各层的规则），已跟踪的文件永不被忽略（与 git 一致），区分大小写，不读全局 `core.excludesFile`。纯 Java 实现（solon-ai `GitIgnores`），不依赖 git 命令或 JGit，开关由 `IgnoreRules.respectGitignore` 承载
* 添加 soloncode web 设置「通用」新增「文件显示」：「显示隐藏项」开关（默认关）；内置排除目录（node_modules、target、dist 等）可逐个勾选是否排除，还可追加自定义排除目录，保存后立即生效（文件树的展示与文件变更推送同时切换，不会出现「看得见但不推送」）。`.files`（附件目录）始终可见；版本库目录（.git、.svn、.hg）始终排除、页面置灰；只接受单个目录名，含路径或通配符的名字保存时报错。该设置同时影响文件树、文件监听、AI 文件工具的搜索范围与代码清单扫描，不改变 AI 或接口按路径直接读写文件的能力。本产品及其他工具的状态目录（.soloncode、.claude、.opencode）不在默认排除表内（与 opencode、deepseek-harness 一致）
* 调整 soloncode 排除规则统一收口到引擎（solon-ai `org.noear.solon.ai.ignore.IgnoreRules`）：终端工具的文件搜索、代码清单生成、技能文件采样、文件面板、文件监听不再各自维护一份互不一致的排除表，各类也不再自加名字（终端工具不再自动排除 harnessHome 顶层目录，其中的会话、记忆等状态仍由受保护路径拒绝读写）；技能文件清单改为按相对路径逐段判定（修复 node_modules、.git 下的文件进清单）；内置排除表新增 .hg、coverage；AI 文件工具显式指定的搜索根（如 `grep path=node_modules/x`）不再按排除表过滤，与 `.gitignore` 同口径，版本库等固定排除项除外；排除表只对目录生效（修复名为 `build`、`dist` 等的文件在文件树、AI 搜索与文件监听里被一并藏掉）


### v2026.11.29

* 添加 soloncode web 设置「通常」新增「历史模式」，决定新一轮对话带上多少往轮内容，按从简到繁可选：精简（默认，只带往轮问答，与原来一致）、摘要（问答 + 工具记录）、分层（编码推荐：最近 3 轮完整、再往前 10 轮只带工具记录、更早只留结论）、完整（回放往轮全部工具过程）；非精简模式按 token 预算自动降档，「历史窗口大小」只对精简模式生效（设为 0 时任何模式都不带历史）；切换后从下一条消息开始生效，旧对话可直接切换；复刻对话时一并复制工具过程记录，复刻后的对话照样能回放
* 添加 soloncode web 模型设置支持自定义请求头（每行一个「名称=值」），测试连接时也会带上
* 优化 soloncode 子代理清单列出每个子代理的可用工具（如 `〔可用工具：ls, read, bash〕`），模型据此判断交给谁，不再为确认能力去读子代理定义文件或另建同职能的子代理
* 调整 soloncode 模型不再自己创建子代理（移除 generate 工具）：需要特定角色时委派给内置的 general，并在任务说明里写明角色、要求和输出格式；要长期使用的子代理，请在设置「智能体」里添加，或在 .soloncode/agents/ 下写 md 文件；旧定义里写了 generate 的会被忽略，不影响其它工具
* 调整 soloncode web 设置「通用」里的「MCP 工具网关」「LSP 代码智能」两个开关并入「工具权限」：取消勾选 mcp / lsp 即关闭；关闭 lsp 时写入后的代码诊断和语言服务也一起关；设置「智能体」的工具新增 lsp 勾选项（只控制该智能体的代码导航）；旧配置里关掉过的开关会自动迁移为禁用对应工具
* 调整 soloncode 内置子代理 explore、plan 可以执行全部 git 命令（包括先 cd 再执行 git）
* 修复 soloncode 模型未配置上下文长度时，缺省值误写成约 10M（应为约 1M），导致上下文压缩几乎不触发、请求容易超长被拒
* 修复 soloncode web 历史回放中被停止的一轮显示与实时不一致：改为在回复气泡里显示「已停止」，与停止当时看到的一样，不再显示一条居中的「已中断」分隔行；停止时回复还没有内容的也会保留这一条
* 修复 soloncode web 子代理任务执行中被停止后，回放时看不到它的子过程（原来被误判为没有启动的委派）

### v2026.11.28

* 添加 soloncode 异步 task
* 添加 soloncode 图片对话识别功能（例：“看下 xxx.jpg”）
* 添加 soloncode web 新建文件
* 添加 soloncode web 新建文件夹
* 修复 soloncode web 手动编辑保存文件失败的问题

### v2026.11.26

* 添加 soloncode web 侧边栏可搜索聊天记录：按关键词跨会话检索消息内容（不区分大小写），最近的对话优先；开启对话隔离时只搜当前用户自己的对话
* 添加 soloncode web 模型供应商支持自定义请求头（每行一个「名称=值」），随该供应商下所有模型的请求一起发送，拉取模型列表时也会带上
* 添加 soloncode cli 显示上下文占用（如 `ctx 12.3k/128k (10%)`，模型未配置上下文长度时不显示），输入提示符 `❯` 后显示当前工作目录名（只取最后一段）
* 优化 soloncode cli 回复中的 Markdown 表格按列对齐显示（中日韩字符按两格宽计算），不再参差错位
* 修复 soloncode Windows 下图片无法推送到飞书的问题
* 修复 soloncode 停止后子代理任务并没有停下：卡在长命令里的子任务会被打断、不再继续下一步，还没开始的不再启动，停止后可以马上接着做（不再报「仍在执行中」）；单个子任务被停止时按「已中断」报失败，不再报成功且结果为空。停止时子任务组的状态在各处一致：实时显示、刷新后的回放、返回给模型的结果、子会话里记下的状态都是同一个结论（子任务在停止前刚好跑完的仍算成功，其余算被中断）；从别的标签页、IM 或程序发起的停止，未结束的子任务组也实时显示为被中断（原来显示绿勾、刷新后才变）；单个子任务被停止后子会话状态能正确写入磁盘（原来停在「成功」）；为新一轮腾位时的停止也能停下单个子任务，主代理不再多跑一步


### v2026.11.25

* 添加 soloncode 子代理任务可由模型接着做（失败后从断点重试，完成后可追问；子任务会话以 task- 开头存在 sessions 下，重启后仍可续，7 天后自动清理）
* 添加 soloncode web 刷新后可还原子代理执行过程
* 优化 soloncode 子代理任务会话改存到所属对话目录下（sessions/<对话>/subtasks/），删除对话时一并删除，不再只靠 7 天过期清理；子任务还在执行时（如刚停止、子任务仍卡在长工具调用里）删除对话会提示「Session is running」，等它结束后再删；旧版平铺在 sessions 下的子任务会话仍可回放与续跑，到期自动清理
* 优化 soloncode web 子代理任务运行中刷新页面，可还原刷新前的子代理过程，之后的实时内容接在同一组里；子任务中途退出后重启，也能看到已保存的子过程，并标为「已中断」（用户停止时，运行中的子任务当场就显示「已中断」，不再画成绿勾；刷新后也是同样显示）
* 优化 soloncode web 运行中刷新时，正在执行的那一步的思考与正文也会还原；刷新瞬间的工具卡不再重复出现两张
* 修复 soloncode web 刷新或重启后恢复会话时，思考块标题有时显示成 "msg.thinking"（语言包还没加载完就先渲染了历史）；切换界面语言后，已有思考块标题也会跟着换
* 添加 soloncode 支持项目里的 AGENTS.md：会话工作目录由近及远到项目根，每层的 AGENTS.md 都会读取，主代理与子代理（explore、general 等）都会遵守；每次运行现读进系统提示词，运行中途改了这些文件，模型会收到一条变更说明（给出最新内容）；读到子目录文件时会自动加载该目录的 AGENTS.md；原有的 .soloncode/AGENTS.md（没有时读 ~/.soloncode/AGENTS.md）照旧

### v2026.11.20

* 优化 soloncode ls,grep,glob 性能

### v2026.11.17

* 修复 soloncode web 技能 / 连接器的选中会跨对话残留
* 优化 soloncode web 连接器（MCP）市场，并增加分类
* 优化 soloncode web 技能（Skill）市场，并增加分类
* 优化 "直接运行" 模式支持自带 jdk

### v2026.11.16

* 添加 soloncode web 连接器（MCP）市场
* 调整 soloncode web 设置面板样式

### v2026.11.15

* 新增 soloncode web 直接运行模式（不需要安装，双击 run.xxx 即可）
* 添加 soloncode web 自动化任务可以选择特定的：技能、连接器
* 添加 soloncode web 可以选择特定的：技能、连接器
* 调整 soloncode web mcp 更名为 “连接器”

### v2026.11.11

* **自动任务编辑器的模型选择器与输入面板对齐（宽度弹性 + 默认值显示）**：用户第三次反馈「体验还是不同」。实测定位到两处对不上的具体原因：① 触发器宽度被 `.auto-select-group .model-name { max-width: 140px }` 定死，长模型名硬截断，不像输入面板（260px 上限 + `flex: 0 1 auto`）那样随内容与可用空间伸缩；② 输入面板首屏显示的是**全局默认值**（`agnes-3.0-flash · on · max`，来自 `/web/chat/models` 顶层的 `thinkingMode` / `reasoningEffort`），而自动任务一律显示「跟随默认模型」且药丸停在 `auto`——因为 `populateSelectors` 只取了 `data.selected` 当默认模型，丢掉了两个维度。现在新增 `effectiveOptions(box, row)` 把「显示值」与「保存值」分开：任务行属性为空串（未表态）时回填全局默认并**按目标模型能力 `clampEffort` 收敛**（换到只支持 low/medium/high 的模型，`max` 会显示成 `high`）；显式点 `auto` 仍保留 `auto`（否则点了 auto 又跳回 max）。保存语义不变——`reasoningEffort` / `thinkingMode` 仍提交 `row` 上的原始值（空串=跟随默认），实测保存后接口返回 `null`，显示层没有污染落库。同时把下拉度量统一到输入面板同值：380px 宽、footer `8px 10px 10px` + `gap 8px`、标签列 `52px`、药丸 `3px 8px` / `var(--fs-xs)`（原来是 340px / `7px 10px 8px` / `44px` / `2px 7px` / `fs-2xs`，看起来比输入面板“小一号”）。新增 `AutomationModelSelectorParityTest` 3 例锁住「不得回到 140px」「度量与输入面板同值」「只有空串才回填默认值且保存不提交显示值」。**

* **自动任务 / 智能体的模型触发器回显修正，设置页标签图标与输入面板统一**：自动任务编辑既有任务时，触发器显示带供应商前缀的完整 `name`（如 `ai2026-ai-deepseek/deepseek-v4.1-flash`），而同一下拉里的候选项却是短名，两边对不上，且 `title` 为空。根因是 `renderSelItems` 建立 `box.__labelMap` 后只填充了列表，**没有回写触发器**：初始 HTML 用完整值打底（`selHtml`），只有手动点选走 `setSel` 才会换成短名，于是「回显」与「选中」两条路径不一致。现在抽出 `syncSelTrigger(box, value, emptyLabel, labelMap)` 收口文案与 `title`，`renderSelItems` 渲染后调用一次，`setSel` 改为委托它（消除重复实现）；`data-model` 仍是完整 `name`（提交与选中锚点不变）。智能体设置页同一根因：`populateModelOptions` 首帧 `modelOptions` 为空，`modelDisplayOf` 只能回退完整 name，列表到达后又不重绘触发器，已在 `render()` 回调补 `renderModelTrigger()`。实测自动任务回显得 `deepseek/deepseek-v4.1-flash`、`title` 为完整值、`data-model` 不变；智能体页冷启动（刷新后首次打开编辑）同样得到短名。另把设置页「技能管理 / MCP 连接器」标签图标换成输入面板同一套 SVG（`app-capabilities.js` 的 `SVG_SKILL_ICON` / `SVG_MCP_ICON`），`web.html` 静态兜底文案「MCP 服务器」一并改为「MCP 连接器」。契约测试 `ModelDisplayNameWebContractTest` 相应加强（断言回写与 title 集中在一处）。

* **模型显示名改用短名，MCP 统一叫「连接器」**：选择器原来显示 `name`（带供应商前缀，如 `xiaomimimo-mimo-v2.5-tts-voicedesign`），长名会把工具栏顶破（实测最长真实模型名让左区溢出 58px，右侧「任务/文件/审查」被挤出）。现在触发器与下拉主标题显示 `model`（`mimo-v2.5-tts-voicedesign`），`name` 只作为选中值、状态判断与 `title` 溯源（**选中值必须是 `name`**：`/web/chat/models/select` 拿它查表，改成 `model` 会让两个供应商的同名模型串号）。短名会撞车（本机 12 个启用模型里 `joker-gpt-6.1-sol` 与 `shidizai-gpt-6.1-sol` 短名完全相同），故下拉项加来源徽标：优先 `provider` 字段，`provider` 为空（直接在设置里添加的模型）时从 `name` 里剥掉 `model` 推导前缀（`joker-gpt-6.1-sol` − `gpt-6.1-sol` → `joker`），搜索键同时汇总完整名、短名与来源三者。`/web/chat/models` 补 `provider` 字段（`ChatWebController`，`provider` 为空时序列化不输出，前端按缺省处理）。同步修掉两处既有缺陷：`app-automation.js` 读 `x.desc` 而接口返回 `description`，导致自动任务页模型描述一直是空；`app.css` 里 `.model-selector-current .model-name` 有 `max-width:180px`（806 行）与 `380px`（901 行）两条冲突规则，后者生效，380 正是溢出的直接原因。**

* **输入面板工具栏窄屏不再溢出**（同上批一起做）：让位顺序固定为「模型名先省略 → 技能/连接器标签退化为纯图标」，`.cap-selector-group` 不参与收缩（图标+内边距是硬最小值，压到 21px 就会溢出 15px），`.toolbar-left` 只保留模型组与智能体组可收缩；视口 ≤1150px 时隐藏能力选择器文案（图标在触发器之外，是兄弟节点，故同时收紧按钮内边距，避免只剩空热区）。实测 1400 / 1280 / 1024 / 900 四档 `scrollWidth == clientWidth`，无溢出；1280 下模型名 159px、技能 54px、连接器 67px，与改造前一致。**注意：`container: name / inline-size` 不能加在 `.toolbar-left` 自身——inline-size 会引入尺寸包含，作为 flex 项时宽度直接塌成 0（本次踩过），窄屏判定改用媒体查询。**

* **「MCP 服务器」→「MCP 连接器」（22 个语言包同步）**：设置页标签、区块标题、空态、删除确认、导入对话框等一律称「连接器」（English `MCP Connectors`），只有描述底层进程连通性的 `mcp.serverOffline` / `mcp.testTimeout` 保留「服务器」；`mcp.jsonHint` 改写成「粘贴 MCP 配置 JSON 字符串（含 mcpServers 段）」，避开与配置里的 `mcpServers` 键名对不上；选择器标签中文「连接器」、英文 `mcp`，搜索占位符同步。

* **技能 / MCP 可与会话（及自动任务）绑定，像模型一样长期生效**：框架侧补上会话级选择层（`session.skill.selected` / `session.mcp.selected`，`SessionSelections` + `HarnessEngine.get/setSessionSkills|Mcps`），优先级固定为**输入显式选择 → 会话选择 → 智能体声明 → 不限制**；会话里失效的 id 会被剔除，全部失效按「不限制」处理（不回退智能体声明，避免卸载一个技能后视野被悄悄换掉）。Web 输入面板在模型选择器旁新增「技能」「MCP」两个多选（新会话与会话中两套工具栏状态同源），选择写 `POST /web/chat/skills/select` 随快照持久化，`WebGate` 一行未改 —— 积压、续发、`/命令` 派生输入都自然继承。自动任务同样可固定技能与 MCP（`AutomationMeta.skills/mcps` 随 `automation` 扩展节点落盘，历史任务无该字段即不限制，无需迁移；`AutomationManager.applySelections` 与模型、智能体写在同一处）。**两处选择器共用同一套渲染**（`app-capabilities.js` 暴露 `icon/label/normalize/itemsHtml`）：同一图标、同一 `.cap-item` 条目标记（勾选列 + 作用域徽标 + 描述 + 失效标签）、同一 340px 弹层与底部「不限制」按钮，不再出现「输入面板没图标、自动任务没不限制」的分叉。智能体设置页里的「声明技能 / MCP」多选按产品口径撤掉（`agent.md` 手写声明仍生效，只作为优先级链的一层）。

* **MCP 硬隔离修正**（`AgentMcpExtension`）：① 构建代理时名字在引擎级注册表里取不到（会话级子代理 `generate` 非持久化的、或运行时同名冲突）不再抛异常——以前会让委派报「定义加载失败」，现在跳过、沿用全局网关（它声明的服务仍由引擎收窄视野）；② 是否挂载 MCP 改用引擎口径（展开 `*` / `**` 分组、看智能体与引擎两级的禁用列表），工具写成 `**` 的智能体不再被漏掉。

* **工具卡片成败改用结构化 `isError`，不再匹配提示文案**：`app-message.js` / `app-streaming.js` 的编辑卡片与工具状态图标改读 `payload.isError`（删掉「成功完成」「edit(s) applied」两处文字判定），失败标红叉、LSP 报错仍为黄色提醒；回放（`LastTraceService`）同步带出 `isError`，刷新页面后结论一致。`fillToolCardBody` / `appendActionEndChunk` 统一改为传 `meta` 对象（后续新增标记不用再改签名）。新增 `ToolEndPayloadJsonContractTest` 锁死序列化字段名 `isError`（若序列化器改为 getter 推导成 `error`，前端会静默全判成功、不报错也不崩溃）。**升级前落库的 trace 没有该字段，旧会话里失败的编辑会显示为成功（一次性回退，不做兼容）。**

* **goal 宿主 DX 收口：停等 / 展示正文 / 执行器注册 / 恢复四类样板收敛进门面**（配套 harness 新增 6 组 API + soloncode-cli 迁移）:
  * **背景**：goal 内核本身封装得好（宿主理论上只碰 `GoalExtension`），但宿主侧仍有大量胶水——`pause + interrupt + 轮询等停` 的 `for` 循环在 Web（20ms×200）与桌面（10ms×200）**各复制一份**；`GoalSpec` 发布后宿主零采用，创建路径仍写 `Math.multiplyExact(minutes, 60_000L)`；桌面端 `attach(执行正文)` → `setCondition(展示正文)` → `commit` 会广播一次携带附件全文的中间态；三处执行器注册都要 `getGoalEngine().addTaskExecutor(...)` 且认领谓词各自内联
  * **harness 新增（全部增量，零签名变更）**：
    * `GoalEngine.awaitRoundStopped(session, timeoutMs)` + `runRound` finally 内 `attrs().notifyAll()`——**锁对象与 CAS 段、清除段完全同一把锁**（`attrs()` 返回稳定实例），唯一清除 `ATTR_RUNNING` 的地方就在该 finally 内，故不存在漏唤醒；取代宿主轮询
    * `GoalExtension.awaitRoundStopped(session|sessionId, timeoutMs)`、`pauseAndAwait(session, gs, interrupter, timeoutMs)`——顺序固定 `pause → 中断 → 停等`（先摘调度再中断，避免中断后立刻被拉起一轮）；中断动作仍由宿主注入（停流是宿主运行时职责）
    * `GoalEngine.attach(..., displayObjective, ...)` / `GoalExtension.attach(spec, displayObjective)` / `attachAndSchedule(spec, displayObjective)`——执行正文与展示正文分离，**同一临界区内一次落盘、只广播一次**
    * `GoalExtension.addTaskExecutor(handler)` 门面直通（返回 `this` 可链式；注册多个时打 debug 提示认领顺序）
    * `GoalExtension.recoverActiveSchedules(sessionIds, statusReader)`——枚举交宿主（目录布局是存储细节）、挂接语义归门面（仅活跃态、`runNow=false`、幂等、返回挂接数）
    * `pause/resume/clear/update` 的 `(sessionId)` 与 `(sessionId, taskId)` 重载（`taskId` 不匹配返回 false，适合混合任务列表分流）
  * **宿主迁移（soloncode-cli）**：`LoopWebController`/`DesktopGoalController` 两处轮询循环删除 → `pauseAndAwait`；创建路径全部改 `GoalSpec`（`Math.multiplyExact` 清零）；`WsGate.startGoalStream` 的「先建后改」三行删除 → `attach(spec, displayedObjective)`；三处执行器注册改走门面，认领谓词集中到新建的 `session/SessionIdOwnership`（CLI=`cli`、Web=`web-|auto-`、桌面=`[0-9]{1,18}`，`DesktopSessionIds.isValid` 改为委托它）；`WebGoalRecovery` 30 行收敛为一次 `recoverActiveSchedules` 调用；控制器读/控路径改 `stateOf`/`find`/`(sessionId,taskId)` 重载
  * **护栏升级**（`InjectedRoundChannelContractTest` 4 → 5 例）：注册点断言改指向门面；新增 `hostDoesNotReimplementGoalFacadeSamples`——全源码禁 `getGoalEngine().addTaskExecutor`、`goal.running(goal.sessionOf`、`Math.multiplyExact(maxDurationMinutes`，防止样板回潮
  * **验证**：harness `GoalExtensionTest` 12 → 20 例全绿（停等即时返回/被唤醒/超时、`pauseAndAwait` 顺序、展示正文单次广播、执行器门面直通、String 重载、恢复空安全）；harness 全量 **890 例 33F+5E**、cli 全量 **1255 例 3F**，均与基线逐项一致（新增用例为净增量，无回归）

* **queue 消费协议迁移：同步收口内核化，CLI/Web 回调改返回值语义，goal 恢复职责归位**（配合 harness 同批改造）:
  * **`CliShell.drainCliQueue`**：删掉「ack 失败必须抛异常」的手写铁律（那条只活在注释里的陷阱：丢弃 `acknowledge()` 返回值编译照过，Stop 被静默击败、任务无限重跑），回调只剩 `handleInput` + `return true`——收口、回滚、循环终止全部归内核。`acknowledge` 一词从宿主代码中消失
  * **`WebQueueDispatcher.drainSessionQueue`**：`return !isBusy(session)` 替代「isBusy 反推同步完成 + 手动 `settleDispatch(session, true)`」——同步命令（如 /status）回调返回时不忙 → true → 内核当场收口；异步 Agent 流必然忙 → false → claim 由流终态收口。忙态从「调收口 API 的依据」降为「报告状态」，不再可写出悬挂 claim
  * **`WebSessionRunner.failStreamTurn`**：「本轮是否队列派发」改用 `turn != null`（订阅前捕获、身份化）；删除对会话态 `hasQueuedDispatch` 的依赖（`WebQueueDispatcher.hasQueuedDispatch` 随之删除，主代码 0 调用）
  * **`WebGoalRecovery` 新建**：`recoverSessionGoals`（内存会话优先/轻读投影/resumeScheduleOnly）从 `WebQueueDispatcher` 拆出——goal 域知识不住在 queue 派发器里；`WebGate.recoverSessionQueues` 统一接线（goal 先于 queue 恢复，与原时序一致）
  * **护栏升级**（`PackageBoundaryTest.hostMustNotOwnQueueDispatchState`）：CliShell/WebQueueDispatcher 禁手写 `claim.acknowledge(`/`claim.rollback(`；CliShell 禁 `settleDispatch(`（Web 的 `finishQueuedTurn` turn==null 兜底为豁免点）；Web 禁 `hasQueuedDispatch` 回潮。反向验证：CLI 写回旧手写 ack，护栏准确报出「手写 claim 收口」
  * **验证**：cli 全量 **1254 例 3F** 与基线逐项一致；`PackageBoundaryTest` 11 例 + `ImBusySteerContractTest` 9 例全绿

* **执行通道分离收尾：CLI / Web 的 goal 轮次恢复「边跑边输出」**（修复前：`/goal` 在这两端只有最终结果、没有过程输出）：
  * **症状与根因**：goal 与 loop 拆开通道后，CLI（`CliShell`）与 Web 工作区（`WorkspaceManager`）从来就没向 `GoalEngine` 注册过执行器——于是 `[0-9]{1,18}` 以外的会话全部落到 `GoalExtension` 的内置缺省执行器（`engine.handle().call()` 同步执行，不推流）。改造前这三端「看起来都走缺省」其实是一个障眼 bug：缺省执行器恒认领且排在列表首位，把宿主的执行器全挡住了；那个 bug 修好后，桌面端恢复推流，而 CLI/Web 的「本来就没注册」才暴露出来
  * **CLI**（`entry/cli/CliShell`）：`performAgentTask` / `dispatchOutcome` / `handleInput` 返回类型 `String` → `RoundResult`；在流回调里就地累加 token（`RunEndEvent.getTrace().getMetrics()`）与工具证据（`ToolCallEndEvent`，排除 `task`/`multitask`/`memory`/`goal` 四类内部工具）；新增 `runInjectedRound` 注册到 `GoalEngine`，认领本引擎的 `cli` 会话，语义与 `safeChatInput` 同构（终端空闲才认领，结束 `raise(INT)` 重现提示符）
  * **Web**（`api/web`）：`WebSessionRunner` 新增 `performAgentTaskSyncRound`（与 `performAgentTaskSync` 同一段执行、只换返回值，事实从 `system.trace` 与 `tool.end` 两事件就地累加）；`WebChatInputHandler` 新增 `safeChatInputAndCaptureRound`；`WorkspaceRuntimePort` 新增 `runGoalRound`（与 `runLoop` **并列而非合并**——两者只需自己那份返回值，合成一个宽返回类型的接口就把两种语义又混回去了）
  * **注册点**：`WorkspaceManager` 新增 `registerWebGoalExecutor`，与 `registerWebLoopExecutor` 并列（各自己引擎、无共享类型、无交叉兜底）；`CliShell` 在 `run()` 装配段注册
  * **验证**：cli 全量 **1254 例，3 失败**（settings/挂载域，与基线逐项一致；1250 → 1254 = 新增 `InjectedRoundChannelContractTest` 4 例）；定向 `InjectedRoundChannelContractTest` + `PackageBoundaryTest` + `LoopSchedulerExecutorTest` **22 例全绿**
  * **新增护栏**：`InjectedRoundChannelContractTest`（4 例）——三个入口都必须向 `GoalEngine` 注册执行器、loop 与 goal 两条通道均不得丢失、`TaskHandler` 签名必须为 `(sessionId, prompt) → RoundResult`、运行时端口必须分别暴露 `runLoop`/`runGoalRound`。反向验证：删掉 CLI 注册点后准确报出「CLI 未向 GoalEngine 注册执行器（/goal 将没有过程输出）」——历史上两次同型事故（兜底抢位、入口不注册）都是静默的，没有异常、没有日志

* **执行通道分离：`ExecutionBridge` 删除，goal / loop 各持自己的宿**（架构主线：执行通道的归属必须跟随执行域；状态判定必须从会话快照单向派生；运行数据随调用栈回流）：
  * **病根**：`ExecutionBridge` 一个类装了五件不相干的事——① 执行投递 ② 忙判定 ③ 轮次度量（token/工具证据）④ session 解析 ⑤ `_loop_*` 键定义。它同时被 harness 的 `GoalEngine` 与 cli 的 `LoopScheduler` 使用，是**唯一横跨两域**的类；两个域都不愿意拥有它，于是它只能不停往自己身上挂东西——这正是通用轮次度量被命名成 `_loop_*` 的原因（昨天刚从 cli 迁过来，今天就该消失，而不是「改名 + 登记 `HarnessAttrs`」再活一轮）
  * **P0 goal 侧内联**（harness 域）：`GoalEngine` 删 `bridge` 字段，自持 `List<TaskHandler>` + `addTaskExecutor` + `hasTaskHandler` + `execute`（包内）+ `sessionOf`（原在桥里的 `engine.getSession` + try/catch）。**`TaskHandler` 改为返回 `RoundResult`** 而非 `String`——这是 `_loop_*` 键的全部存在理由：返回 String 装不下 token 与工具证据，只能写 attrs 再读回来，于是需要一整套无人能强制的时序约定（轮前重置只有桌面调、`toRoundResult` 用 `remove` 读而 `currentRoundHasActionEvidence` 用 `get` 读，靠读取动作的副作用承担轮次收尾）
  * **P1 loop 侧内联**（cli 域）：`LoopScheduler` 自持 `List<LoopExecutor>` + `addExecutor` + `hasExecutor` + `execute`。`LoopExecutor` 返回 `String`（loop 只需最终文本）。**刻意不与 goal 统一签名**：那是「强制统一」造成 `String` + attrs 旁路的起点，各自取所需即可
  * **P2 键消隐**：`_loop_last_total_tokens` / `_loop_last_has_tool_calls`、`reportRoundMetrics` / `reportRoundTokens` / `resetRoundToolEvidence`、`ExecutionBridge`、`BusyChecker` **全部删除**（不是改名）。工具证据改存 `GoalState.lastHasToolCalls`（已有 `lastExecution`，同一处），随轮次提交落投影
  * **P3 busy 判定统一**：删掉三处宿主注册（`WsGate` / `WorkspaceManager` / `CliShell`）。口径统一为 `engine.status(session).isOccupied() || queuedCount > 0`——**顺带修掉一个既有洞**：`WorkspaceManager` 原用 `isBusy()`（不含 HITL），意为着审批挂起时 loop 仍会注入回合，与前几轮修的「新回合顶掉未决 trace」**同型，只是换了入口**
  * **P4 CLI 终端所有权**：`reader.isReading()` 不是会话状态而是终端所有权（主线程跑 `/help`、`/model` 选择器时会话不忙但终端被占），不能由 `SessionStatus` 表达。改为 `LoopScheduler.setInjectionGate(...)` 构造外谓词，**不穿过 harness**，注释明确其性质
  * **修掉一个隐藏的静默故障（拆桥暴露）**：拆桥后 loop 无认领时 `execute` 返回 null → 调用方记 `"ok"` → **定时任务看起来一直在跑、实际什么也没做、无日志无异常**。改为 `LOG.warn` + 返回 null，调用方据此不记 ok、不计迭代（反向验证：改回 `"ok"` 时新用例准确报出）
  * **修掉一个被拆桥放大的真缺陷：内置兜底抢走宿主的执行器**。`GoalExtension` 在 `addExtension` 时装入内置兜底（恒认领），而 `WsGate`/`CliShell` 在构造时才注册宿主执行器——而装配顺序上扩展先于入口，所以兜底排在列表首位，**桌面端的流式投递永远轮不到被调用**。该失败完全静默：轮次照跑、结果照存，只是输出不再推流。修法：兜底改为 `setDefaultTaskExecutor`（单独字段，**只在前面的执行者全不认领时考虑**），不依赖装配顺序。新增 `hostExecutorWinsOverDefaultFallback` 锁定，反向验证：把兜底插回列表首位时准确报出 `expected: <host> but was: <fallback>`
  * **顺带修掉一个跨入口行为不对称**：`TaskHandler` 返回 `String` 时工具证据只有桌面端写（`WsGate`），`CliShell`/`SessionMetricsRecorder` 只写 token——于是 CLI/Web 上 `currentRoundHasActionEvidence` 恒为 null，`Boolean.FALSE.equals(null)` 为 false，**`goal_update(complete)` 的「完成需行动证据」校验在两端等于没有**（退化为「回答够长就算做了事」的文本启发式）。现在四个入口都必须显式提供 `RoundResult`
  * **`LoopScheduler` 无容器可用**：`JobManager.getInstance()` 在纯 JUnit 下 `NoClassDefFoundError`，新增 `resolveJobManager()`（catch → null）+ `hasJobManager()`，与 `GoalExtension.Builder.scheduler(null)` 同一意图（执行通道与调度装配是两件事，测试应能单验前者）
  * **`agentName` 参数彻底移除（两侧同步）**：`TaskHandler` 与 `LoopExecutor` 原本都带 `String agentName`，但两侧共 4 处调用点全部恒传 `null`——宿主的「拼 `@agentName` 前缀」分支从未执行（子代理归属实际一直是 `CTX_AGENT_SELECTED` 会话属性）。删参数后 `WsGate` 的 `selectedAgent = agentName` 也顺势取消（原为恒 null 赋值后立即回退读会话）。新增 `LoopSchedulerExecutorTest.executorSignatureHasNoAgentNameParameter` 反射锁住签名
  * **修掉一处「日志声称已修、代码实际未改」**：`UPDATE_LOG` 已写「无认领时改 `LOG.warn` + 返回 null、不记 ok」，但 `doTrigger` 实际仍是 `updateLastExecution(finalResult != null ? finalResult : "ok")`——**代码与提交说明不符**。已真正改为仅在结果非 null 时记账；新增 `noExecutorMustNotRecordOk` + `claimingExecutorRecordsResultAndCountsIteration`（对照用例防恒真断言），反向验证：改回旧写法时准确报出 `expected: <null> but was: <ok>`
  * **删除死代码**：`SessionMetricsRecorder`（唯一职责是写 `_loop_*`）、`ExecutionBridgeTest` 整个测试类
  * 验证：harness 全量 **868 例，33F+5E**，与基线逐项一致（新增 3 例）；cli `clean test` 全量 **1250 例，3 失败**（settings/挂载域，与基线逐项一致；1241 → 1250 = 新增 7 `LoopSchedulerExecutorTest` + 2 `PackageBoundaryTest`）；`Goal*Test` 定向 **206 例**全绿，`*Loop*Test` 定向 61 例全绿
  * **新增护栏**：`PackageBoundaryTest.domainCodeMustNotReferenceRemovedExecutionBridge`（非注释行不得再出现该类名）、`domainCodeMustNotUseLoopPrefixedSessionKeys`（不得再用 `_loop_*`）——不再等到行为漂移才发现跨域共享被重新引入
  * **两个架构判断被推翻并修正**：① 我曾推荐「一类两实例（方案 C）」，被指出**该类仍横跨两域**，应为各域内联（方案 B）；② 我曾担心「loop 无 handler 会退化」，被指出 `LoopScheduler` 本就在 cli 域、会话必来自已注册入口——**真正的风险不是缺兜底，而是伪成功**，修法随之改变

* 队列派发事务收尾（第二轮审查的四项修正）：
  * **修掉一个会让队列静默失效的残留（真实缺陷）**：`QueueDispatch.settle` 的 javadoc 声称注销是尽力而为，但实现里「注销」只挂在 `claim.acknowledge/rollback` **成功**分支上。用户 Stop（`cancelPending`）之后 in-flight 已被清、`acknowledge()` 必然失败，登记就永远留着——会话此后恒被视为「有未收口派发」，`failStreamTurn` 的跨线程 `hasQueuedDispatch` 据此误认为「这是队列派发」而**静默跳过续发**，队列从此瞎一轮（不报错、不打日志）。修法放在 `QueueHelper.cancelPending` 里注销：Stop 的语义就是「正在跑的这一轮作废」，代际已递增、所有在途 claim 均已失效，不必再看某个具体 claim。新增 `QueueDispatchTest.settleSuccessAfterCancelPendingUnregistersDispatch` 锁定，并做反向验证（撤掉修复后该用例准确报出残留）
  * **两个入口的 HITL 豁免口径收敛**：`onChatInput`（Web）写了四项豁免，`safeChatInput`（IM）只写了一项——IM 侧发 `/resume`、或点审批决策，会被当成「请先处理审批」拒掉，而这两者恰恰是处理审批的手段。抽 `isHitlExempt(wsContext, session, input, hitlAction)` 供两处共用，契约测试 `hitlGateExemptsDecisionDispatchAndBypassCommands` 从断言旧字面量改为断言「方法存在 + 四项豁免齐全 + 两个入口都调用」
  * **终态收口改用捕获的派发事务**：`doFinally` 原先无条件收口「会话当前」的派发。真实时序下它与「这一条流自己的」总是同一条（busy 期间 `isNotOccupied` 挡住任何新派发），但那份安全性来自外部不变量而非 API 保证。改为在订阅前（派发调用栈内）捕获 `QueueDispatch.current(session)`，终态用它收口；`failStreamTurn` 与 `performAgentTaskSync` 同步传递该参数，两条路径同构
  * **覆盖式登记补告警**：`registerDispatch` 若发现旧登记未收口就覆盖，旧 claim 会永久 OPEN 且此前无任何痕迹。加一条 `LOG.warn`（按设计不可能发生，但要能发现）
  * 验证：harness 定向 `*Queue*` **78 例全绿**（`QueueDispatchTest` 10 → 11）；cli `clean test` 全量 **1241 例，3 失败**，stash 对照确认三个失败（`AgentSettingsControllerTest.builtinStillReadableAfterOverrideFileExists`、`GeneralModelDefaultsContractTest.entityDefaultsToZero`、`MountSettingsControllerTest.listsOneInstallTargetPerDirectoryAndMarksWorkspaceScope`）与改动前**逐项一致**，属既有基线；本轮 cli 定向 19 例（`ImBusySteerContractTest` 9 + `SessionActivityTest` 5 + `WebGateRejectedInputTest` 5）全绿
  * README §5.2 补「用户 Stop 本身就意味着本轮作废」一节，说明为何注销不能依赖「收口成功」
* 审查回归修复 + 门面瘦身（上一轮 HITL 受理改造的收尾）：
  * **P0 真回归：HITL 拒收分支漏发终态包，Web 输入面板卡死**（本轮审查发现，上一轮引入）：
    * **症状**：审批挂起时发一条消息 → 错误气泡出现，但 `isStreaming` 仍为 `true`：停止按钮常亮、占位符不消失，**后续所有输入被当成 steer 插话**，用户永远回不到正常发送，只能刷新页面
    * **根因**：前端 `sendWithFormDataGrouped` 在 POST **之前**就把 `sess.isStreaming = true`，只有 `system.done` 走 `finishStream` 复位；`system.error` 只 `appendErrorChunk` **不复位**。而该分支未占位（`ticket` 为 `NONE`），`finally` 的 `if (ticket.isAcquired())` 兜底不会触发
    * **为何是回归不是既有问题**：改动前该输入会开新流（有并发隐患但界面可用）；加了拒绝闸门却没补终态包，等于把「不可见的并发缺陷」换成「可见的卡死」
    * **修复**：`return` 前补 `gate.getEventPublisher().emitDoneGuarded(wsContext, session)`
    * **桌面端不受影响**：桌面的 `error` 本身就是终止帧（`ChatView.tsx` 收到即 `finishSession`），与 Web 的「只有 done 复位」语义不同，无需改
  * **队列坞补「待审批中，队列已暂停」提示**：审批挂起时后端 `canAccept = !isOccupied` 会拦住队列派发（这是不绕过闸门的必然代价），队列里的任务一条也发不出去，而前端只显示「N 条排队」——用户看不到任何停摆线索。`renderQueueDock` 的 hint 分支把 `pendingHitlCount > 0` 排在 `isStreaming` **之前**（审批挂起时 `isStreaming` 为 false，会被后面的排队分支覆盖），新增 `streaming.queuePausedHitl` 文案，22 个前端语言包全部补齐
  * **queued 判定的指向修正**：宿主 `WebQueueDispatcher.isQueueDispatch` / `hasQueuedDispatch` 保留（语义清晰、各只有一个调用点），但 README 与 `PackageBoundaryTest` 的指向从 `QueueExtension#currentDispatch` 改为 `QueueDispatch#current(session)` 静态入口——扩展实例在部分宿主路径上拿不到，静态入口才是「任意线程可读」的正确形态
  * **`drainOne(runner, boolean)` 删除**（harness 内核 + 门面同时收口）：它是上一轮已从门面移除的旧异步路径，但内核还留着、且是那个竞态的「合法用法」（宿主在终态现取代际 → `cancelPending` 已递代 → 恒真 → 被 Stop 的任务复活）。`SessionQueueTest.asyncDrainKeepsItemUntilTerminalAcknowledgement` 随之改写为 `claimNext` + `claim.acknowledge()` 形态，断言从「RUNNING 状态」升级为「派发登记跨线程可见 → 收口后必须注销」
  * **修掉一个真实 API 缺陷（由上面的测试改写暴露）**：`claim.acknowledge()` / `claim.rollback()` **不注销派发登记**，只有 `QueueDispatch.settle()` 会。而 README 的终态示例就是直接确认 claim——该路径会留下永久登记，会话此后恒被视为「有未收口派发」，队列续发被自己的残留挡死。修法：注销**跟着 claim 的状态迁移走，不跟着调用入口走**——`QueueClaim` 两处状态迁移后调 `QueueHelper.unregisterDispatchOf(session, this)`；`QueueDispatch.settle` 去重（改为只委托 claim）。回滚被拒且代际仍有效（队列满）时不注销，任务保持 in-flight 有主
  * 验证：cli `clean test` 全量 **1241 例，3 失败**（settings/挂载域，与基线一致）；新增契约测试 2 例——`ImBusySteerContractTest.hitlRejectBranchEmitsTerminalPacket`（拒收分支必须有 `emitDoneGuarded` 且落在 reject 分支内，防「有 error 无 done」）、`TaskQueueDockWebContractTest.queueDockExplainsHitlPause`（待审批提示须早于 isStreaming 分支 + 22 语言包齐备）。harness 定向 77 例全绿（`QueueDispatchTest` 8 → 10：新增直接 acknowledge / 直接 rollback 都必须注销登记）
  * **测试定位踩坑记录**：`hitl_pending` 字面量在 `onChatInput`（有 WS 事件出口的那个方法），不在 `safeChatInput`（IM 用的那个）；契约测试的代码切片起点必须选对方法，否则断言恒假并与真实实现「看起来矛盾」


* HITL 挂起期受理缺口修复（Web + 桌面同源判定）：
  * **问题（用户要求落地）**：审批挂起时 `pendingHitl > 0`，但引擎里没有运行流，`isBusy()` 返回 false。Web 的受理判定是 `isBusy() || pendingSize > 0`、`safeChatInput()` 只看 `isBusy()`、桌面端同样如此——三处全部漏判 HITL。后果是 `handle()` 在 `pendingHitl > 0` 时不走续流分支，把新输入当成**全新普通回合**：新的运行流与旧的未决 trace 并存，用户随后点「同意」时 `resume(true)` 若被运行态认领拒绝，表现为「审批点了没反应」；若没被拒绝，则是**一个会话两条并发流**、快照互相覆盖。两种都无法诊断
  * **定性**：不是「允许插话」的产品设计，是漏判。入队是更差的选择（审批可能永不处理，输入堆在审批之后，恢复时一次性执行一批过期指令）
  * **建议语义（已落地）**：默认**拒绝并显式提示**，危险工具不会执行，是安全侧默认；「丢弃审批并发送」仍是客户端独立动作，走既有拒绝/中断路径，安全语义可审计
  * 三个判定分开，不混用（`SessionStatus` 早已提供，本轮只是宿主没走对口径）：
    | 判定 | 含义 | 用在哪 |
    |---|---|---|
    | `isBusy()` | 有活跃流 | 流生命周期、事件编排 |
    | `isOccupied()` | 不应开新回合（含 HITL 挂起、受理窗口） | **受理判定** |
    | `hasPendingHitl()` | 有待决策的工具调用 | 提示文案、前端状态 |
  * **Web**：`WebChatInputHandler` 受理块内新增 HITL 闸门，排在忙态分派**之前**（否则普通输入会被插话/入队而非提示先审批）；豁免三类——审批决策本身（`hitlAction` 非空）、`/resume` 续流、`isBusyBypassCommand` 旁路命令（缺一个就会把审批本身也拒掉）；`safeChatInput()` 同步加拦截，IM 通道据此返回 `false` 并投递回执
  * **桌面**：`DesktopInputRouter` 加同一判定，回 `{"type":"error","code":"hitl_pending"}`（桌面无 IM 通道，不发 `ImStatus`）；闸门放在 cwd/模型落值之前——被拒的输入不应改写会话状态
  * **队列续发同口径**（修掉方案自身的漏洞）：`WebQueueDispatcher` 的 `canAccept` 原为 `!isBusy`，而 `isBusy` 不含 HITL——审批挂起时队列会把排队任务派发成新回合，**从队列这条路绕过提交路径上的闸门**。改为 `!isOccupied`，两条路径共用同一判据
  * **新回执状态 `ImStatus.HITL_PENDING` + `ImMessages.HITL_PENDING()`**：与 `REJECTED`（队列满、稍后重发）分开——用户该做的事完全不同，不能共用文案；24 个语言包 + `FALLBACK` 全部补齐
  * **`SessionActivity` 补回 `isOccupied()`**（上一轮因「宿主 0 使用」删除，本轮成为受理判定的唯一正确口径，重新引入并补 javadoc 说明它与 `isBusy()` 的差别正是 HITL）、新增 `hasPendingHitl()`
  * 验证：cli `clean test` 全量 1239 例，3 失败经核对与改动前基线完全一致（settings/挂载域）；定向 `SessionActivityTest` 5 例（新增 HITL 占用判定 + attrs 并发写不丢更新）、`ImBusySteerContractTest` 8 例（新增 3 例：HITL 闸门须早于忙态分派 / 三类豁免口径显式写出 / `im.hitlPending` 24 语言包与 FALLBACK 齐备）、`WebGateRejectedInputTest` 5、`PackageBoundaryTest` 9、`ImageReplyLifecycleTest` 32、`ImageReplyTurnTest` 15、`WebStreamBuilderReplyRouteTest` 14 全绿
  * 文档：harness README §3.6 新增「② HITL 挂起时不要开新回合」（推荐写法 + 三类豁免表 + 三个判定口径对照表），原忙态放行顺延为 ③
  * **未动**：桌面端写 attrs 未加 `synchronized (session.attrs())`——核实 `attrs()` 早已是 `ConcurrentHashMap`（`ChatSession` 实现侧，非本轮引入），单键读写天然安全，复合操作（`InputGate` 占位、`claimNext` 领取、`settle` 收口）都在 harness 内部且已加锁；因此**不补锁**（补的类型学约束必然被后来者遗忘），仅补并发护栏测试锁住「并发写不丢更新」

* queue 域全封装收尾：`QueueDispatch` 派发事务 + 谓词原子化，宿主对队列的 attrs 操作**归零**：
  * **问题（用户提出）**：`WebQueueDispatcher` 仍用 `session.attrs().remove(ATTR_QUEUE_TURN)` 之类直接操作队列状态。定性修正：`cli.queue.turn` 是合规的宿主私有键（非 harness 内部键），但它承载的 `QueuedTurn{QueueClaim, Thread}` 回答的两个问题——「本轮是否队列派发」「该用哪个 claim 收口」——**harness 全都知道**（claim 由 `claimNext` 自己 new，派发线程就是执行它的线程）。harness 在 `claimNext` 的 `finally` 里就把 `QUEUE_CLAIM` 清了（只覆盖调用栈），覆盖不了异步流，于是同一次领取有了两个表示，宿主被迫自管一份。**这不是宿主想自己管，是 harness 中途把状态交还宿主却没给正式接口**
  * **对照已做对的 steer**：`SteerExtension.handover` / `activeRunId` / `InputGate.Ticket` 都把「运行期事务结果」做成返回值对象，宿主零 attrs。queue 缺的正是同形的第三个：**派发事务凭据**
  * harness 新增 **`QueueDispatch`**：`getItem()` / `getOrigin()` / `isOnDispatchThread()`（派发调用栈内）/ `isCurrent()`（跨线程）/ `settle(boolean)`（收口+注销，幂等），登记键 `HarnessAttrs.QUEUE_DISPATCH = "session.queue.dispatch"`（与 `QUEUE_CLAIM` 的差别：后者调用栈内存活，本键活到流终态）
  * harness 新增 **`claimNext(session, canAccept, handler)`**：`canAccept` 在**领取权的同一把会话锁内**求值（false 时不消耗队列项、不占领取权），`drainLoop` 透传。此前宿主必须在 `WebQueueDispatcher` 里再写一层 `synchronized (session.attrs())` + 忙态复核 + `!claim.isValid()` 去堵「判忙与领取之间的窗口」——原子化后这三样全部删除
  * **修掉一个既有缺陷（由线程判定引起）**：`WebSessionRunner.failStreamTurn` 用 `isQueueDispatch`（线程判定）决定启动失败后是否续发，但该方法由 `subscribeAction` 在 `boundedElastic` 上调用，当前线程不是派发线程 → `queued` 恒 false → 回滚后立即 drain → 又领到同一条 → **无限循环**（同步抛出的失败不受影响，`claimNext` 已返回 `START_FAILED`）。改用跨线程的 `hasQueuedDispatch`（= `currentDispatch(session) != null`）后误判消失
  * 宿主改造：删除 `QueuedTurn` 内部类（18 行）、`ATTR_QUEUE_TURN` 常量、2 处 `synchronized (session.attrs())`、5 处 attrs 读写；`finishQueuedTurn` 收缩为 `queue.settleDispatch(...)` 一行；`drainSessionQueue` 回调里不再有任何队列内部知识
  * **非 queue 域同类问题一并收口**（三类「不是命名空间问题、但同样会静默失效」的裸键）：
    * `ExecutionBridge` 轮次指标：宿主重抄 `"_loop_last_total_tokens"` / `"_loop_last_has_tool_calls"` 共 7 处，而常量与读取方都在 harness → 新增 `reportRoundMetrics` / `reportRoundTokens` / `resetRoundToolEvidence` 写入口
    * `HarnessEngine.ATTR_CWD`：宿主当私有状态用且硬编码默认值 `"."`（与 workspace 默认不一致）→ 新增 `getSessionCwd` / `setSessionCwd` / `setSessionCwdIfAbsent`
    * 桌面端 `_agent_selected_tmp` 与引擎 `CTX_AGENT_SELECTED` 同概念两键（桌面选择因此不入引擎会话记忆）→ 桌面改用引擎键，删除私有键
    * `"streamDoneSent"` 无前缀 → `web.streamDoneSent`；`"_desktop_run_mode"` → `desktop.runMode`（均登记 `HostAttrs`）；`"_plan_mode"` 3 处写、0 处读的死键直接删除
  * 架构护栏 +2（`PackageBoundaryTest` 7 → 9 例）：`hostMustNotOwnQueueDispatchState`（禁止自建 `cli.queue*` 键、`QueuedTurn` 类、队列路径上的会话锁）、`hostAttrWritesMustUseRegisteredConstants`（正则扫 `attrs().put/get/remove("` 裸字面量）
  * 验证：harness 定向 119 例全绿（新增 `QueueDispatchTest` 8 例：派发登记跨线程可见 / 线程判定与跨线程判定分离 / settle 幂等 / Stop 后不复活 / 启动失败清理登记 / 谓词 false 不消耗不占位 / 6 线程并发 drainLoop 每条只领一次；`HarnessEngineAccessorTest` 新增 cwd 门面 1 例并登记进 setter 巡检清单）；cli 定向 89 例全绿；cli 全量 1234 例 3 失败，`git stash` 对照确认为既有基线（settings/挂载域）
  * 残留扫描：`cli.queue` / `QueuedTurn` / `_loop_last_*` / `_plan_mode` / `_agent_selected_tmp` / `"streamDoneSent"` / `_desktop_run_mode` / 裸字面量 attrs 键，宿主全部 **0 处**
  * 文档：README §5.2 新增「派发事务 `QueueDispatch`」小节（含两个线程判定的混用后果）、`claimNext(canAccept)` 与门面表补 3 项、attrs 契约表补 `session.queue.dispatch`、命名空间规约补三类裸键反例

* 门面瘦身：删除宿主零使用的 API（双轨残留清理）：
  * **判据**：`grep` 全仓确认宿主实际调用次数为 0 才删；调用过的一律保留。因此删的是「同一能力的第二条路」，不是「没人敢用的新能力」——留着两条路，后来者一定会挑错那条
  * **删 `QueueExtension` 一组旧异步门面**（`drainOne(runner, false)` / `ack(itemId)` / `generation()` / `isGenerationActive()` / `requeueFront()`）：它们是 `QueueClaim` 落地前的旧写法，要求宿主在终态**现取**代际——正是那个「Stop 后被取消任务复活」竞态的源头。保留等于把已知错误的路径继续摆在门面上。`drainOne(runner)` 同步语义保留（CLI 交互循环在用），javadoc 明确「回调返回时任务必须真的跑完，异步请用 `claimNext`」
  * **删 `QueueExtension` 展示/探测冗余**：`size()`（含 in-flight 计数，宿主改用 `viewRows().size()`）、`view()`（返回领域对象 `QueueItem`，会诱导宿主直读，展示统一走 `viewRows()`）、实例方法 `hasPersistedItems()`（被静态 `isPersisted()` 完全取代）
  * **`QueueItem` 封装收紧**：删 3 个 `String source` 平铺构造器（宿主从 `new QueueItem` 入队属绕过 `enqueue` 的校验与去重）、构造器与 `setStatus`/`setClaimedAt`/`toMap`/`fromMap`/`toView` 全部降为**包内可见**（宿主经 `enqueue` 入队、经 `viewRows` 取视图、经 `claim.getItem()` 读任务，不需要构造或改写内部状态）；原 `SessionValueObjectsTest` 中 9 个队列项用例迁为同包的 `QueueItemTest`（10 例，新增 `toViewIsTheDisplayContract`）
  * **删 `QueueClaim.getGeneration()` 的 public**（降包内）：宿主 0 使用，代际由内核在领取瞬间绑定；`QueueClaim.close()` 一并删除——它语义是「未收口即回滚」，而宿主是跨线程长期持有 claim，「好像会兜底」反而掩盖忘记收口的 bug（实测零调用）
  * **删 `SessionActivity.isOccupied()`**：宿主 0 使用（桌面端直接用 `engine.status(session).isOccupied()`），保留会造成「宿主侧有两套口径」的错觉
  * README 同步：`drainOne(runner,false)` 异步路径整段重写为「已移除 + 为什么移除」；回调收尾表格拆分为 `claimNext/drainLoop`（`DrainStatus` 三态）与 `drainOne`（`boolean`）两张；门面一览表去掉 5 个已删项；11 处文中引用（`/queue` 误配表、受控/不受控表、探测建议、坑列表第 12 条等）全部改指新入口
  * 验证：harness 定向 93 例全绿（`QueueItemTest` 10 + `QueueClaimTest` 10 + `QueueExtensionTest` 8 + `SessionQueueTest` 18 + `SessionQueueSteerTest` 16 + `InputGateTest` 9 + `InterruptPlanTest` 9 + `GoalProjectionTest` 8 + `EffectiveAgentMemoryTest` 5）；harness `clean install` BUILD SUCCESS；cli `clean test-compile` 通过、定向 80 例全绿（`PackageBoundaryTest` / `ImageReplyLifecycleTest` 32 / `ImageReplyTurnTest` 15 / `WebStreamBuilderReplyRouteTest` / `WebGateRejectedInputTest` / `SessionActivityTest` 3 / `SteerCommandTest` 4）
  * 残留扫描：宿主对 `hasPersistedItems` / `.view(` / `queue.size(` / `queue.ack(` / `requeueFront` / `isGenerationActive` / `.generation(` / `SessionActivity.isOccupied` 全部 **0 处**

* harness 封装收口三连：`QueueClaim` 一次领取、`GoalProjection` 投影门面、`toMap()` 退回持久化位：
  * **问题（成因）**：宿主侧大量直操作 queue 内部——用会话 attrs 存 `QueueItem` 再 `instanceof` 强转取回、直接 `import QueueHelper` 调内核静态方法、拿 `QueueItem.toMap()`（持久化投影）当 HTTP 响应体；goal 侧更隐蔽，宿主按 `"status"` 字面量读投影、甚至 `GoalDataMigrator` 手拼十余字段再 `put(KEY_GOAL)` 回写。根因不是宿主偷懒，是 harness 缺三个一等概念：「一次领取」「投影级读写门面」「领域对象的视图投影」
  * **已诱发真实竞态（不是风格问题）**：`WebQueueDispatcher.finishQueuedTurn` 在任务终态**现取** `queue.generation(session)`，而 `cancelPending` 会递增代际 → `isGenerationActive` 恒真 → 代际防线完全失效。可达时序：派发领取 → 启动抛异常 → 用户点 Stop（清空队列、递代）→ 回滚通过 → **被取消的任务重新入队并继续执行**，Stop 语义被破坏
  * harness 新增：`QueueClaim`（领取瞬间绑定 item + 代际快照，`acknowledge()`/`rollback()` 收口，`rollback()` 被拒时区分「代际已变→丢弃并清 in-flight」与「代际未变但队列满→保持 in-flight 任务不丢」）、`QueueClaimHandler`、`DrainStatus`（STARTED/NO_TASK/START_FAILED，取代宿主布尔拼装）、`QueueExtension.claimNext()`（命名不可叫 `drainOne` 重载，否则与 `drainOne(QueueTaskRunner)` 单参 lambda 歧义，编译期硬约束）、`QueueItemView` + `viewRows()`（对外展示契约）、`QueueExtension.isPersisted()`（取代宿主直连内核 `QueueHelper`）、`GoalProjection`（goal 投影字段名唯一出处，`GoalState.toMap/fromMap` 改委托它）
  * 宿主改造：三个 `cli.queue.*` 私有键收敛为「存 `QueueClaim` + 派发线程标记」，`instanceof QueueItem` 全仓 0 处；`SessionSnapshots.readGoalStatus` 返回 `GoalState.Status` 枚举而非字符串，`GoalDataMigrator` 改填 `GoalProjection.Builder`；`QueueWebController` 改用 `viewRows`
  * 命名空间漏网清理：`session.input.admitting` → `cli.input.admitting`，`session.im.terminal.sent` → `im.terminal.sent`
  * **架构护栏测试当场抓出 2 处自己漏掉的残留**（`ImageReplyTurn`、`QueueWebController`），新增两条 `PackageBoundaryTest`：禁止触碰 harness 内部实现、禁止占用 `session.*` 命名空间
  * 验证：harness 72 例全绿（`QueueClaimTest` 11 + `GoalProjectionTest` 8 + 既有 53）；cli 定向 109 例全绿；cli 全量 1231 例 3 失败，`git stash` 对照确认为既有基线（settings/挂载域，与本次无关）
  * **未做**：`QueueItem` 的 5 个构造器未清理、`setStatus/setClaimedAt` 未降为包内可见（现有 `SessionQueueTest`/`QueueExtensionTest` 直接依赖，收敛需同批改测试）；`drainOne(runner,false)` 旧异步路径保留兼容，README 已标注新代码用 `claimNext`

* 中断、生效代理、命名空间三项门面化：
  * **两段式中断 `engine.prepareInterrupt(session)` → `InterruptPlan`**：`interrupt()` 的顺序是「停流→补取消消息」，而 Web 要求「写取消消息→发 error 帧→IM 终态→trace→done→**最后才停流**」（停流提前会让本轮流终结，前端提前收尾并丢掉后续帧）。这是**结构性冲突而非宿主偷懒**。`InterruptPlan` 把第一段（清队列+原子认领+推进取消代数）与第二段（补取消消息+停流）拆开，中间是宿主编排窗口；`writeCancelEarly()` 支持窗口内提前落库，与 `commit()` 共用一把原子闩保证**一次中断只落盘一次**；`close()` 兜底防孤儿流。`engine.interrupt` 保留为 `prepare+commit` 合并便捷方法，CLI/Headless 零迁移。Web `interruptSession` 从 5 步手工编排（混用 `SessionRuns`/`InterruptHelper` 两个内部类）收敛为 prepare → 事件编排 → commit
  * **生效代理会话记忆**：契约键 `session.agent.effective`（`HarnessAttrs.AGENT_EFFECTIVE`），`handle` 返回 TASK 时自动写入（主代理归一 `main`），三条路径均写（HITL 真正续流 / 普通 resume / 普通输入），HITL 未续流与空输入不写不覆盖；`resume(true)` 未指定代理时自动回填，解决无状态宿主（Web 跨请求审批）不带 `selectedAgent` 时回落主代理导致「续跑空转」。cli 侧删除私有键 `_agent_selected_tmp` 的 effective-agent 语义
  * **`HarnessAttrs` 命名规约**（harness）/ `HostAttrs` 集中登记（cli）：`session.*` 归引擎，宿主私有键必须用 `cli./im./web./desktop.` 前缀
  * **`InterruptPlan.CANCEL_TEXT`**：取消文案提升为门面契约常量，Web 侧删除最后一个 `InterruptHelper` import
  * **`artifact` 包反向依赖修复（本轮自引入，已修）**：为用 `WebAttrs` 一个常量而新增 `artifact → api.web` 依赖——用一个架构问题换掉一个命名问题。改为把跨包共用键下沉到中立的 `codecli.session.HostAttrs`（`WebAttrs` 随之删除），并新增 `PackageBoundaryTest#artifactMustNotDependOnApiWeb` 锁定
  * **`QueueClaim` API 面收敛**：删除 `isRolledBack()`（与 `DrainStatus.START_FAILED` 是同一事实的两个出口）、去掉 `AutoCloseable` 继承（宿主跨线程长期持有，继承会诱导 try-with-resources 误用导致回调返回即回滚）
  * 验证：harness 89 例全绿（`InterruptPlanTest` 9 + 含并发认领原子性/commit 幂等/落盘恰一次）；cli 定向 104 例全绿（`PackageBoundaryTest` 7 + `ImageReplyLifecycleTest` 32 + `ImageReplyTurnTest` 15 + `WebStreamBuilderReplyRouteTest` 14 + 钉钉 25 + 飞书 3 + `WebGateRejectedInputTest` 5 + `SessionActivityTest` 3）

* 受理层四项引擎化（宿主不再重复实现运行期判定）：
  * **问题**：四个现象——忙态命令穿透判定（parse→find→terminalOnly/runnableWhenBusy）在 Web 侧重复两处、队列续发循环由宿主递归实现、受理窗口（判定空闲+占位）归宿主手写 synchronized、队列派发用两个 attrs 键承载一个事务。前两个**错了不报错**，只表现为命令没反应或队列漏发/死循环
  * **`engine.isBusyBypassCommand(input)` / `resolveCommand(input)`**：命令前缀、大小写、参数切分、启用状态由引擎裁决，宿主只拿布尔。宿主 `WebAdmission` 删除（-44 行）
  * **`QueueExtension.drainLoop(session, canDrain, handler)`**：续发循环 + 终止条件（含 START_FAILED 不重试）归 harness，宿主只回答「现在能不能接单」
  * **`InputGate.tryAcquire(session)` → `Ticket`**：把「判定空闲 + 占位」做成不可分割动作，`close()` 幂等且 `NONE` 空操作，可无条件放进 try-with-resources；`SessionStatus` 增加 `isAdmitting()` 纳入占用判定
    * 刻意口径：**`tryAcquire` 不把 HITL 待审批算作占用**——审批挂起时引擎里没有运行流，是否接受旁路输入是受理策略，由宿主用 `SessionStatus.isOccupied()` 自判。`InputGate` 只保证「两条输入不会同时开流」；`InputGateTest` 用 16 线程并发 `tryAcquire` 锁住「只有 1 个赢家」这个靠 review 看不出来的不变量
  * **队列派发两键合一**：`cli.queue.claim` + `cli.queue.dispatch` → `cli.queue.turn`（值 `QueuedTurn`），两个事实合成一个值后不可能只读到其中一个
  * 验证：harness 89 例全绿（`InputGateTest` 9 + `QueueClaimTest` 11 + 既有 69）；harness 全量 864 例 33F+5E 经 `git stash` 对照与改动前完全一致；cli 定向 60 例全绿

* workspace 文件根统一为 `.files`（附件 + 引擎落盘产物同根，旧目录不迁移——项目未发布）：
  * `.uploads` → `.files/uploads`：`WebAttachmentStore`（web 附件落盘与引用路径）、`DesktopAttachmentSupport`（桌面附件）、`FilerIgnoreRules` 隐藏白名单（`.uploads`→`.files`，入口粒度更粗故 uploads/task 子目录都免配置）、根 `.gitignore`（`.uploads`→`.files`）；三套测试同步（FilerIgnoreRulesTest / WebAttachmentStoreTest / DesktopAttachmentSupportTest）
  * task spill 目录 `workspace/<harnessHome>/task-spill` → `workspace/.files/task/<taskId>/result.txt`（与 harnessHome 脱钩，直接 workspace 根下）：solon-ai-harness `TaskTalent.SPILL_DIR`，不再要求 harnessHome 非空（spillFile 只检查 workspace）
  * **删除 `task_result_read` 工具**：超长结果的召回改交给宿主通用文件工具（CLI/Web 桌面的 read 支持 offset/limit 分页，天然能读 spill 文件）；截断文案从「用 task_result_read 按 task_id 分页读」改为「完整结果已落盘到 <workspace 相对路径>，可用文件读取工具按 offset/limit 分页读取，不要重新委派该任务」（工具无关——harness 不假设宿主有 read；保留防重复委派告诫）。删除 TaskTalent.TOOL_TASK_RESULT_READ 常量与 taskResultRead() 方法（约 50 行），README 工具列表与落盘路径说明同步
  * skin skill（release/skills/soloncode-skin-skill 全套：SKILL.md、references/skin-spec.md、3 个脚本、assets/templates/README.md + 已装副本 ~/.soloncode/skills/）：默认 zip 产出路径与一键安装链接 `file=.uploads/...` 全部改 `.files/uploads/...`（安装端点按任意相对路径解析，无需后端改动）；app-settings-skin.js 注释同步
  * 验证：harness `TaskTalentResultFormatTest` 7 例全绿（含路径穿越防护）；cli 定向 19 例全绿（FilerIgnoreRules 8 + WebAttachmentStore 8 + DesktopAttachmentSupport 3）；全仓 grep 无残留引用（UPDATE_LOG 历史记录、飞书 link.uploads 字段名、solon-ai-core 的 MediaBlock javadoc 示例除外）
  * **抽取 `WorkspaceFiles` 常量类**（`workspace` 包）：`FILES_ROOT = ".files"`、`UPLOADS_DIR = ".files/uploads"`，取代 Java 主代码中 5 处裸字面量；消费方：`WebAttachmentStore`（落盘+引用路径）、`DesktopAttachmentSupport`（同）、`FilerIgnoreRules`（隐藏白名单入口粒度）；测试与文档中的字面量保留（契约锁值）；harness 侧 TaskTalent 自持 `.files/task` 约定不跨仓抽常量（两仓同步靠 javadoc 互指，见类注释）；定向回归 23 例全绿（原 19 例 + PackageBoundaryTest 4 例，确认 api→workspace 方向不踩包边界）


* CLI 受理层收敛为**单一受理接口 + 参数对象**（三端统一契约的第一端落地）：
  * **意图**：每端只有一个接收输入的处理接口，不同输入情况由参数表达，内部一套处理逻辑。CLI 率先落地
  * **改法**：新增 `CliInputSpec`（包内可见，三字段：`text`/`commandAware`/`allowDrain` + `model`，两个工厂：`typed` 手输 / `injected` 队列项与 loop 注入）；`handleInput(session, CliInputSpec)` 成为 CLI 唯一受理入口，原 `handleInput(session, String)` 与 `handleMessageInput(session, text, model)` 两方法合并（两者差异仅 6 个构建参数 + 排水开关，内部本就共用 `dispatchOutcome`）；4 个调用点全部改传 spec（手输 175 / 主循环 252 / loop 注入 263 / 排水 378）
  * **行为不变性**：`HarnessInput` 装配逐字段等价——`commandAware=true` 时才装配 `terminal(true)` 与 `commandContextFactory`（死配置去重，与合并前一致）；排水策略不变（仅手输排水）；`HITL` 审批不属受理层（发生在 `handleHitlRound` 任务执行中循环内，携带的是决策非新文本），`dispatch` 唯一 handle 调用点维持不动
  * 验证：编译通过；定向 25 例全绿（`HelpModeTest` 19 + `PackageBoundaryTest` 4 + `SessionJanitorTest` 2）；全量 1204 例 **4 失败**，与既有基线完全一致（`ImageReplyLifecycleTest` 异常文案、`AgentSettingsControllerTest` 400、`MountSettingsControllerTest` 安装目标数、`SkillhubMarketTest` 联网类）——本次相比上次记录的 3 失败多出的 `SkillhubMarketTest` 为联网测试、与本次改动无关，属环境波动

* 三端「一次 handle + 按 Kind 二次处理」入口收敛**实际落地**（本次，替代 vNEXT 首条的 `CliInputSpec` / `dispatch(HarnessInput)` 设想）：每端只保留一个受理门面，`engine.handle` 调用点全仓 12 → 9
  * **Web**（`WebChatInputHandler.onChatInput`）：HITL 审批与普通消息两次 handle 合并为一次 + 一个 `switch (kind)`
    * 差异全部收敛为参数：正文 `(isHitl || resumeInput) ? null : input`、`resume(isHitl || resumeInput)`、子代理 `isHitl ? ATTR_EFFECTIVE_AGENT : selectedAgent`、`origin`/`attachments` 仅非 HITL 装配、`commandContextFactory` 两者共用（均为 `BufferedCommandContextFactory`）
    * 等价性依据：`HarnessEngine.handle` 第 1 步即 HITL 分支并返回，不读取 `origin` / `attachments` / `commandContextFactory`；`attachments` 的装配会触发落盘，故仍只在非 HITL 分支调用
    * `case TASK` 对 HITL 不会误入 `startCommandTaskTurn`（HITL 路径 `commandName` 恒 null）；`case REPLY` 对 HITL 不可达；原 HITL 分支的 `return` 改为 `break` 落在 try 末尾，`finally` 语义不变
  * **CLI**（`CliShell`）：`handleInput(session, String)` 与 `handleMessageInput(session, text, model)` 合并为 `handleInput(session, text, model, boolean userTurn)`
    * 关键约束：`commandAware` 与「回合结束后排水」必须同源，都严格等于 `userTurn`（手输才识别命令、手输才排水），不可拆成两个独立布尔，否则会出现「手输不排水」或「注入回合识别命令」的错配
    * `terminal(true)` 与 `commandContextFactory` 仅在 `userTurn` 时装配（全仓仅 `dispatchCommand` 读取）；4 个调用点同步改传（`call` / 主循环 / loop 注入 / 队列排水）
  * **桌面**（`DesktopInputRouter`）：不合并前置逻辑，改为「单分发核心 + 两个协议适配器」
    * 新增 `dispatchTurn(socket, session, sessionId, cwd, HarnessInput, reasoningEffort, fallbackModel, hitlResume)`：一次 handle + 一个 switch + 一处起流；`handleChat` 与 `handleHitlAction` 各自保留原有前置（空输入校验、计划模式改写、Goal 拦截、附件落盘、代理校验与 attrs 覆盖、`SESSION_ATTR_SELECTED_AGENT` 写入）
    * **不能合并前置的原因**：HITL 文本恒为 null，过空输入校验会每个审批先报错；计划模式改写与 Goal 拦截会污染审批；`SESSION_ATTR_SELECTED_AGENT` 会被审批时空值覆盖，导致子代理续流取不到 trace
    * 两个必须保留的参数：`fallbackModel`（`REPLY` 分支的 done 报受理时模型名，与迁移前一致，不是 outcome 生效值）、`hitlResume`（决定 `streamHub.begin` 还是 `subscribe`，传错会占屏或漏帧）
    * `Kind.HITL` 的过期卡报错与「推下一张卡」逻辑并入核心，`nextPendingHitlTask` 调用点不变
  * **有意保留的 5 个独立入口**（生命周期或进程形态不同，非同一受理门面）：`PrintMode`（headless 单次）、`AcpLink`（ACP 协议）、`GitService`（提交摘要，`session=null` 一次性）、`WsGate`（Goal 定时触发，`CountDownLatch` 同步等 RunEnd 取权威答复）、`WebChatInputHandler.safeChatInputAndCaptureLoop`（Loop 同步捕获全文，与异步推送模型互斥）；另有 `CommandDispatcher` 的命令二段装配属引擎内部
  * 验证：`soloncode-cli` 编译通过；harness 定向 22 例全绿（`HitlResumeSelfCheckTest` 6 + `InputCommandAwareTest` 6 + `InputHandleTest` 7 + `HitlAgentResolutionTest` 3）；`soloncode-cli` 全量 **1216 例 4 失败**，无一由本次改动引入：
    * `ImageReplyLifecycleTest.abnormalRunEndDiscardsImagesAndNeverLeaksAnswer`、`AgentSettingsControllerTest.builtinStillReadableAfterOverrideFileExists` —— 既有基线
    * `MountSettingsControllerTest.listsOneInstallTargetPerDirectoryAndMarksWorkspaceScope` —— **基线漂移**：harness 提交 `33dc53fb2` 把内置 `@harness-agents` 挂载改为 `.visible(false)`（源码注释「内置挂载不在上层展示」），而该用例仍断言其可见（期望 3 个挂载，实得 2）。单独运行同样失败，与本次三个改动文件无任何引用关系
    * `SkillhubMarketTest.testInstallRealSlug` —— 联网类
    * 用例数 1204 → 1216 系工作区未跟踪的 `GoalLoopEndpointTest`（12 例全绿）所致，非本次新增
  * **未做真机联调**：桌面端批量挂起时序仅代码层验证，`hitlResume` 与批挂起逐卡推送建议实际点一次多卡场景确认

* 三端 `engine.handle` 收敛为**单点调用**（按用户「原则上只应有一处调用，其它只是按不同参数构建 `HarnessInput`」的要求）：
  * **问题**：同一个宿主类里存在多个 `engine.handle(...)` 字面调用点。Web 3 处（HITL 审批 / 普通消息 / Loop 注入）、桌面 2 处（普通消息 / HITL）、CLI 3 处（手输 / 队列与 Loop 注入 / HITL 审批）。虽然各分支互斥、每请求仍只调一次，但调用形态分散会让「续流时机由引擎自检」「命令识别统一口径」有被单个分支绕过的空间——本次 HITL 改造前的多份 `allHitlDecided` 预检正是这样长出来的
  * **改法**：每个宿主类新增唯一入口 `dispatch(HarnessInput)`，内部只有一行 `engine.handle(input)`；差异全部下沉到 `HarnessInput` 构建：
    * `WebChatInputHandler`：新增 `dispatch(wsContext, input)` + `buildHarnessInput(...)`。HITL 与普通输入的差异（正文 `null` / `resume` / 生效子代理）在 builder 内以 if 分支显式展开，`onChatInput` 主流程恢复为单条 `dispatch(...)` 后接 `switch (kind)`；删除 HITL 分支原有的 `if (kind==TASK) performAgentTaskAsync; return;` 早退，改由统一 `switch` 的 `case TASK` 处理（等价：原早退分支只做这一件事）
    * `DesktopInputRouter`：新增 `dispatch(input)`，普通消息与 HITL 两处调用改经它
    * `CliShell`：新增 `dispatch(input)`，`handleInput` / `handleMessageInput` / `handleHitlRound` 三处调用改经它
  * **行为不变性**：只改调用形态，`HarnessInput` 的参数装配逐字段保持原样（含 HITL 路径不装配附件——附件装配会触发落盘，且引擎第 1 步即返回用不上）；`switch (kind)` 的四个分支处理与改造前逐条对应
  * **未合并的调用点**（有意保留，非同宿主多入口）：`PrintMode`（headless 单次执行）、`AcpLink`（ACP 协议）、`GitService`（提交摘要一次性调用）、`WsGate`（Goal 定时触发）、`CommandDispatcher`（命令二段装配，引擎内部）。这些是不同生命周期/不同进程形态的独立入口，各自只有一个调用点
  * 验证：`soloncode-cli` 编译通过；全量 1204 例 **3 失败**（`ImageReplyLifecycleTest` 异常文案、`AgentSettingsControllerTest` 返回 400、`MountSettingsControllerTest` 安装目标数 3≠2）。`MountSettingsControllerTest` 此前未被记录为基线，已用 `git stash` 单独复验：**暂存本次改动后该用例仍失败**，故为既有基线而非本次引入，基线应从「2 失败」更新为「3 失败」

* HITL「决策 + 续流」合并为**一次** `engine.handle` 调用（三端统一，宿主不再自持批齐备判定）：
  * **意图**：把「写决策」与「该不该续流」的判定都收敛进引擎，宿主只需 `switch (outcome.getKind())`，杜绝各端各写一份 `allHitlDecided` / 过期卡预检。
  * **引擎自检**（`HarnessEngine.handle` 的 HITL 分支）：`resume` 实际生效需同时满足三个条件——① 决策真的命中挂起任务（`applyHitlDecision` 改为返回 `boolean`）；② 本批已齐备（新增 `pendingHitlCount`，遍历 `HITL.getPendingTasks` 数未决策项）；③ 宿主显式传 `resume`。任一不满足则返回 `Kind.HITL`，**绝不续流**。
    * ②的必要性：批挂起时过早 resume 会把未决卡一起带走；①的必要性：无命中时续流会因空提示词回落 `trace.getOriginalPrompt()`，把上一轮问题原样重跑。
    * 「无挂起」视为「已齐备」，故 `resume(true)` 单独使用（宿主批量写完全部决策后统一恢复）的既有语义不变，`InputHandleTest` / `InputCommandAwareTest` 原断言保持绿色。
  * **`InputOutcome` 新增两个事实字段**（不改 kind 推导，零兼容风险）：`isHitlInput()`、`isHitlApplied()`（`null` = 非审批输入，`false` = 过期审批卡）、`getPendingHitlCount()`；新增 `task(..., boolean hitlApplied)` 与 `hitl(agent, model, applied, pending)` 两个工厂。`Kind.HITL` 的 javadoc 补全三种进入方式。
  * **Web**（`WebChatInputHandler`）：HITL 分支由「先记 `hadPending` → 写决策 → 再判 `allHitlDecided` → 二次 handle 续流」压缩为一次 `.hitl(...).resume(true)` + `if (kind == TASK)`；删除私有 `allHitlDecided` 与 `HITL`/`HITLTask`/`HITLDecision` 三处失效 import。
  * **桌面**（`DesktopInputRouter.handleHitlAction`）：两次 handle 合并为一次，删除 `handle` 之前的 `getPendingTaskByCallUuid` 预检；`Kind.HITL` 分支按 `isHitlApplied()==false` 回 "No pending HITL task"（与迁移前同口径），否则推送下一张卡并等待再次点击。
  * **CLI**（`CliShell.handleHitlRound`）：改为循环逐卡提问（`nextHitlTask` 优先取首个未决策项），直至本批齐备拿到 `TASK`；与迁移前「拦截器再次挂起后继续问下一张」的观察结果一致。
  * 本次合并**未破坏**批挂起语义：原地语义是「批挂起时一次只展示一张卡、决策后靠再次挂起推下一张」，合并后由引擎拒绝过早续流、宿主推下一张，三端行为等价。
  * **审查补修两处**（引擎拒绝过早续流带来的新责任，宿主 `Kind.HITL` 分支必须跟上）：
    * **桌面重复推卡→死循环**（严重）：`DesktopInputRouter` 与 `DesktopStreamTurn` 推下一张卡时用 `HITL.getPendingTask(session)`（恒为 `tasks.get(0)`，不看是否已决策）。批挂起 [call-1, call-2] 时推 call-1 → 点击后 pending=1 → 再推 call-1（已决策）→ 覆盖决策，call-2 永远问不到。新增 `DesktopStreamTurn.nextPendingHitlTask`（跳过已决策、全已决策时回退首项）与 `hitlEvent(sessionId, task)`（消掉两处重复的 JSON 字段拼装），`DesktopInputRouter` 与 `DesktopStreamTurn.onRunEndEvent` 统一调用
    * **CLI 残留决策分支变死代码**（回归）：`nextUndecidedHitlTask` 只返回未决策项，导致 `handleHitlRound` 里 `existing != null` 的三态透传分支不可达。当 pending 全部已有决策（上轮写入后续流中断、残留未清）时返回 null → 打印「审批未生效」直接返回，而改造前会走三态透传正常续流。改名 `nextHitlTask`：优先未决策，全已决策时回退首项
  * **二次审查订正四处**（仅文档与防御性代码，不改行为）：
    * `HarnessInput.resume` 的 javadoc 原写「返回 `TASK`（单卡同步审批，CLI 即此形态）」，已过时（CLI 现为批挂起循环，且 `resume` 有第三结局）：改为「**尝试**续流，是否真的续流由引擎自检决定，批挂起时宿主应逐张提问直到拿到 `TASK`」，并声明「`resume` 只表达宿主意愿，不保证续流一定发生」
    * 删除 `InputOutcome.hitl(agentName, modelName)` 两参工厂：合并后全仓唯一调用点是引擎的四参版，留下的两参版会让 `isHitlApplied()` 返回 `null`（而非 `false`），宿主 `== FALSE` 判断直接跳过、过期卡被静默放过
    * `CliShell.dispatchOutcome` 的 `case HITL` 注释原写「仅当宿主只写决策不续流时出现」，补全为三种情形，并注明「CLI 正常审批路径不经此处（见 `handleHitlRound`），仅残留快照全已决策却拿不到请求时才会到这里」
    * `CliShell.handleHitlRound` 的审批 `readLine` 补 `EndOfFileException` 捕获与 `null` 判空：原 `.trim()` 直接链在 `readLine` 后，EOF 时 NPE；改造前每轮只调一次，批挂起后调 N 次，暴露面放大（与主循环 `:242` 的 EOF 处理口径一致）
  * **文档同步（三端合并后旧表述全删）**：`solon-ai-harness/README.md` 共 9 处改写——§2.1 决策步骤（“同一次调用**尝试**续流”）、§2.2 `resume` 开关与说明（补“只表达意愿、不保证续流”）、§2.3 switch 示例与 Kind 表、新增「HITL 态三种情形」表（齐备未传 resume / 尚有未决卡 / 过期卡，各列判据与宿主动作）与三个事实成员、§2.3 第三条、§3.1 最小骨架 HITL 分支（改为打印 `isHitlApplied` 与 `getPendingHitlCount`）、§3.2 `decide` 改为一次调用 + `onHitl` 按事实分流（并补 `HITL`/`HITLTask` 两个示例 import）、§3.5 不变量第一条与第四条（新增“不要用 `HITL.getPendingTasks().isEmpty()` 判齐备——该集合含已决策项，会把已齐备的批永远卡住”）、§13 常见坑第 2 条；`@solon-ai-source/UPDATE_LOG.md` 同条目中过时的“批量审批仍分两次”描述已改写
  * 验证（订正后重跑）：harness 定向 22 例（`HitlResumeSelfCheckTest` 6 + `InputCommandAwareTest` 6 + `InputHandleTest` 7 + `HitlAgentResolutionTest` 3）全绿；harness 全量 447 例 20F+8E、`soloncode-cli` 全量 1204 例 2 失败，失败类与基线逐项一致
  * 验证：harness 新增 `HitlResumeSelfCheckTest` 6 例全绿（单卡一次续流 / 批未齐备拒续流并报剩余数 / 过期卡 `applied=false` / 不传 resume 只写决策 / 无挂起仍可 resume / 非审批输入无审批事实）；harness 全量 447 例 20F+8E 与基线一致（`InputCommandAwareTest.hitlDecisionWithResumeReturnsTaskInOneCall` 已补真实挂起任务，因新语义下「无挂起的审批 + resume」不再是 TASK）；`soloncode-cli` 全量 1204 例 2 失败，均为既有基线（`ImageReplyLifecycleTest`、`AgentSettingsControllerTest`）

* `CliShell` 输入链路收敛与三处行为回归修复（对照 `1f8a9b52` 逐条核对）：
  * **队列消费归属收敛（修复回归）**：改造后 `safeChatInput` → `runMessageInput` → `dispatchOutcome` 的 TASK 分支也执行 `drainCliQueue`，而改造前 `safeChatInput → performAgentTask` 不排水。loop 执行器运行在调度线程（`LoopScheduler` 同步回调 `ExecutionBridge.execute`），此时主线程仍阻塞于 `readLine`，会让队列项在调度线程上执行并与主线程争用同一 JLine reader。现 `dispatchOutcome` 增加 `allowDrain`：仅用户手输 / 单次调用为 true，队列项与 loop 注入为 false；主循环回到提示符前统一消费积压（`while` 顶部），主线程被 `terminal.raise(INT)` 唤醒后即排水，积压不会滞留
  * **HITL 审批空结果补可见提示**：`handleHitlRound` 返回 null（无挂起任务 / 续流未生成请求）原为静默 `continue`，随后因无请求直接返回，用户从“等待审批”无交代地回到提示符。现补一行 DIM 提示并显式收尾
  * **等待符 `... ` 消除竞态**：原判据 `!isFirstRound && !isTaskCompleted.get()` 依赖 `doFinally`（`boundedElastic`）与 `waitForTask` 抢跑 `countDown` 的先后，同一动作有时显示有时不显示。`isTaskCompleted` 实为“流是否终结”的异步镜像，而 `waitForTask` 返回后该信息已无用，故删除该标志与等待符打印（与改造前实际观感一致：老代码因 `isTaskCompleted` 不再复位而从不打印），收尾改为“未中断且无挂起审批即返回”
  * **结构整理**：`handleInput(session, input)` / `handleInput(..., 4参)` / `runMessageInput` 三个方法合并为 `handleInput(session, input)`（用户手输，识别命令、带终端能力、排水）与 `handleMessageInput(session, text, model)`（队列项 / loop 注入，不识别命令、不排水、不装配 terminal/factory）。`runMessageInput` 更名为 `handleMessageInput`
  * 注释订正：`addTaskExecutor` 处“由主线程执行 agent 任务”改为“在调度线程执行，主线程此刻仍阻塞于 readLine，两者共用同一 reader”；`handleHitlRound` 残留决策处“如 Web 端预置”改为“上一轮决策残留（CLI 会话 ID 固定为 cli，不与 Web/IM 共用）”
  * 验证：`soloncode-cli` 全量 1204 例 3 失败，其中 `ImageReplyLifecycleTest.abnormalRunEnd…`、`AgentSettingsControllerTest.builtinStillReadable…` 为既有基线；`SkillhubMarketTest.testInstallRealSlug` 为联网类（依赖 slug 缓存，离线环境 surefire 记 0 例执行）

* 跟进 `solon-ai-harness` 的 `HITLAction` 枚举化（决策动作 String → 枚举，转换点在宿主侧）：
  * `CliShell.handleHitlRound`：y/n 交互与外部预置决策（`HITLDecision`）均改写 `HITLAction.APPROVE/REJECT`；**顺带修复预置决策 bug**——原 `existing.isRejected() ? "reject" : "approve"` 漏了 `isSkipped()`，外部预置的 skip 会被升格为 approve 重新提交覆盖原决策，现改三态透传
  * `WebChatInputHandler`：`.hitl(HITLAction.of(hitlAction), hitlCallId)`——协议字符串在交给引擎前解析，脏值由既有 try-catch 显式报错（此前会静默按拒绝执行）
  * `DesktopInputRouter.handleHitlAction`：同模式 `.hitl(HITLAction.of(action), callId)`，脏值异常由既有 catch 回 socket 错误
  * 协议层签名（`WorkspaceRuntimePort.onChatInput` / `WebGate`）保持 String 不动：解析点统一在交给引擎前的最后一站，每端一个转换点
  * 验证：`soloncode-cli` 全量 1204 例 2 失败与基线完全相同（`ImageReplyLifecycleTest`、`AgentSettingsControllerTest`）

* 跟进 `solon-ai-harness` 的 `HarnessInput` 命名收敛（四端同步，仅调用处改名，无行为变更）：
  * `.model(x)` → `.selectedModel(x)`、`.agent(x)` → `.selectedAgent(x)`、`.mentionAware(b)` → `.agentAware(b)`：涉及 `CliShell`、`PrintMode`、`AcpLink`、`GitService`、`WebChatInputHandler`、`WsGate`、`DesktopInputRouter`
  * `engine.handle(input, factory)` 两参形式取消，改为 `HarnessInput.commandContextFactory(x)` + `handle(input)`：CLI 的 `cliCommandFactory()`、Web 的 `webCommandFactory()`、桌面的 `desktopCommandFactory()` 三处从第二参搬进链式调用；`WsGate.runGoalRoundAndCapture` 删掉尾部 `, null`
  * `ExitCommand` / `LoopCommand` 补 `execute(engine, ctx, InputOrigin)` 三参覆写（原先只实现两参，接口瘦身后已无两参抽象，编译期直接暴露）
  * `WebChatInputHandler` 忙态插话的 `SteerInterceptor.steer(...)` 由四元组改为 `InputOrigin.of(...)`（与 `enqueue` 口径对齐）
  * 验证：`soloncode-cli` 全量 1204 例仅 2 失败，均为既有基线（`ImageReplyLifecycleTest` 异常文案、`AgentSettingsControllerTest` 返回 400）

* 修复宿主迁移到 `engine.handle` 后的四处回归（审查发现，测试未覆盖）：
  * **ACP 会话丢失（严重）**：`AcpLink.toInput` 曾返回 `HarnessInput.of(null, text)`，而 `handle` 只认 `input.getSession()`，传 null 会让 `ReActRequest.init()` 回落临时 `InMemoryAgentSession` —— ACP 每轮都是新会话，多轮上下文全丢、快照不落盘。现改为先 `getSession(sessionId)` 再构造 input（`toInput` 增 session 参数），`AcpLinkTest.toInput_bindsSession` 断言 `input.getSession()` 非空
  * **Web HITL 续流代理错源（高危）**：续流曾用 `hitlOutcome.getAgentName()`，而审批请求不带 selectedAgent，会回落主代理 → trace 取不到子代理挂起的 tool_calls，续跑空转。现由引擎侧「显式优先 + 会话级 `CTX_AGENT_SELECTED` 兜底」解析，Web 侧改读本轮生效代理（`WebStreamBuilder.ATTR_EFFECTIVE_AGENT`，与 `WebEventMapper` 同源）
  * **Goal 轮空指针**：`WsGate.runGoalRoundAndCapture` 对 `outcome.getPrompt()` 未判空（原 `Prompt.of(input)` 永不 null，改为 `handle` 后空 objective 会返回 `IGNORED`），补 `prompt == null || !hasRequest()` 短路
  * **桌面命令任务回执越权（行为扩张）**：迁移后 `TASK + isCommand` 分支新增了回执发送（原实现 `if (!ctx.isAgentTask())` 才发），且直接 `socket.send` 绕过 `DesktopStreamHub` 的序号与回放缓冲，并与随后开流形成「回执先于流门复位」的脆弱时序（Web 端曾踩同一坑）。现恢复原语义：命令触发任务不发独立回执，收尾交由任务流
* 修复「过期审批卡触发重跑」回归（本轮审查发现，原实现无此路径）：
  * 桌面 `handleHitlAction` 原靠 `hitlOutcome.getKind() != HITL` 判「无挂起任务」，但 `handle` 对无挂起的审批**同样返回 HITL**（决策写入是空操作），该判据恒为假 → 过期审批卡继续走 resume，因正文为空回落 `trace.getOriginalPrompt()`，把上一轮问题原样重跑一遍。现改为在 `handle` 之前用 `HITL.getPendingTaskByCallUuid/getPendingTask` 判定（与迁移前 `task == null → 报错返回` 完全一致）
  * Web 端同源问题：`allHitlDecided(session)` 在「本来就无挂起」时返回 true（空列表即全已决策）→ 同样会 resume 重跑。现先取 `HITL.getPendingTasks(session)` 快照，要求 `hadPending && allHitlDecided(session)` 才续流
* 行为变更（已确认接受）：桌面端「斜杠命令 + 附件」不再当命令执行，改为普通消息
  * 原实现命令识别（`currentInput.startsWith("/")`）在附件处理之前，带附件的 `/cmd` 仍走命令分发，**附件被静默丢弃**（既不落盘也不提示）
  * 现由引擎统一识别，前置条件含 `!attachments.hasAny()`，与 Web 端既有口径一致（Web 原实现 `startsWith("/") && imageBlocks.isEmpty()`，且 `withFilePrefix` 会把 `/` 挤到第二行，带文件附件的命令本就不会命中）。附件正常落盘并作为多模态输入
  * 代价：桌面端若确需「命令 + 附件」，需先发命令再单独发附件；此为三端口径统一的结果，不作为回归
* 修复 headless（`PrintMode`）迁移后的提及解析漂移：原实现直接取 `getMainAgent()`，不解析输入里的 `@子代理`（子代理走 `--agent` 参数由调用方拼接），迁移后 `HarnessInput` 默认 `mentionAware=true` 会改变行为。现补 `.mentionAware(false)`，与 `commandAware(false)` 同理（文本非用户手输语义）
* 清理：`InputAttachments.isEmpty()` 与 `hasAny()` 二义合并（随 harness 同名变更）、`AcpLink` / `WebStreamBuilder` / `DesktopInputRouter` / `DesktopStreamTurn` / `PrintMode` / `WebChatInputHandler` 中迁移后失效的 import（`ReActAgent`、`Contents`、`TextBlock`、`UserMessage`、`ArrayList`、`Prompt`、`Collectors` 等）、`WebStreamBuilder` 硬编码 attr 名提为 `ATTR_EFFECTIVE_AGENT` 常量
* 测试：`AcpLinkTest` +1（会话绑定）、harness `HitlAgentResolutionTest` +3（HITL 代理来源）、`WebAttachmentStoreTest` 断言跟随 `hasAny()`
* 验证：cli 全量 1204 例 2 失败（`ImageReplyLifecycleTest.abnormalRunEnd…`、`AgentSettingsControllerTest.builtinStillReadable…`，均为既有基线）；harness 全量 364 例 20F+8E 与基线逐项一致

* soloncode-cli 宿主不再直接调用 `agent.prompt` / `engine.prompt` 发起请求，一律 `engine.handle(HarnessInput)` 装配（`HostPromptBoundaryTest` 守卫，白名单仅 ChatModel 连通性探测两处）
  * 桌面：`DesktopStreamTurn.run` 改收 `ReActRequest`（请求主体由 handle 装配，方法内只补请求级 options：模型/协作提示/运行模式/cwd/effort）；HITL 续跑由手工空 Prompt（`Prompt.of().attrPut("start_time")`）改为 `HarnessInput.of(session, null).resume(true)`，与 CLI 同口径（`start_time` 本就读首轮 trace，实测值不变）
  * Web：消除双重装配——原 `handle()` 装配后丢弃 request、`WebStreamBuilder` 再用 `engine.prompt(prompt, agent)` 重装；现 `InputOutcome` 全程直传，`buildStreamFlux` 改收 `outcome`，只补推理强度/steer/图片拦截器/cwd；`performAgentTaskAsync/Sync` 签名从 `(prompt, model, agentName)` 缩为 `outcome`，模型解析下沉 handle 自动处理
  * Web HITL 续跑：原传 null prompt → 空提示词回落续流，改为显式 `.resume(true)`；历史前端以文本 `/resume` 触发续流的口径在入口处前移转换（等价原 buildStreamFlux 里的 /resume 剥离）
  * ACP：`toPrompt`（手工 Contents 多块拼接）改为 `toInput`（文本与图片分流：文本/[path] 内联拼正文，图片走 `InputAttachments.media`）；`agentRuntime.prompt(prompt).session(...)` 改为 `handle(toInput(...).commandAware(false).mentionAware(false))` + `outcome.getRequest().options(cwd)`，行为差异（retry/maxTurns/sessionWindowSize 引擎级生效、纯图片补默认文本、图片后置不交错）已确认接受
  * 测试：`AcpLinkTest` 21 例 toPrompt 适配为 toInput；`ImageReplyLifecycleTest` fixture 增加 `outcome(ReActRequest)` 辅助并复用同一 mock request（测试体对 `request.stream()` 的打桩必须作用于 buildStream 实际使用的实例）；新增 `HostPromptBoundaryTest`（正则拦截 agent/engine 句柄的 prompt 调用）
  * 验证：cli 全量 1181 例（offline）2 失败均为既有基线（`ImageReplyLifecycleTest.abnormalRunEnd…`、`AgentSettingsControllerTest.builtinStillReadable…`）；残留扫描 `engine.prompt/agentRuntime.prompt/targetAgent.prompt` 生产代码零命中

* 附件落盘下沉到宿主，harness `input` 包不再触碰文件系统（`InputAttachment` 删除）
  * 根因：引擎侧 `InputAttachments.save()` 实际只服务 Web 一个宿主——CLI / headless / Git / IM 渠道均不带附件，桌面端本就自己落盘——却把 `.uploads` 目录语义、路径穿越校验与三张 mime 表带进了通用库
  * `harness.input.InputAttachment` **删除**：它是「文件名 + 字节 + 声明类型」的落盘前载荷，与「已装配结果」混用同一个 `Attachment` 词根，反而掩盖了真正的分工
  * `InputAttachments` 改为纯装配器：`of()` + `media(MediaBlock)` + `reference(path)`；字段收敛为 `List<MediaBlock>` + `List<String>`，`mediaTypes` 冗余消除（类型改由块的实际类型推断），`buildAttachmentMeta` 的越界回落随之消失
  * 路径归属到块：`MediaBlock` 新增 `getFilePath()`（`default` 返回 null，`4.2.0`，不破坏 3.9.2 以来的外部实现），`AbsMedia` 以字段覆盖并提供链式 `filePath(...)`。本地副本路径本就是块自身的属性（同一张图落盘了就有、url 形态就没有），因此取消 `MediaItem` 包装——`List<MediaItem>` → `List<MediaBlock>`，`item.getBlock()`/`item.getPath()`/`item.getType()` 分别退化为块自身、`block.getFilePath()` 与 `instanceof` 推断。`filePath` 仅为历史标签元数据，不参与任何 dialect 的请求载荷（`MediaBlockFilePathTest` 锁定往返与请求隔离）
  * `fileAttachments` → `FileReference` → `String`：它本就是工作区相对路径、以 `[附件: path]` 注入提示词，是「引用」而非「附件」；去掉值类型后，原有的拒绝 `..` 与绝对路径校验搬到 `InputAttachments.reference(String)`（该类是往提示词注入文本的唯一通道，`fileReferenceRejectsPathTraversal` 锁死）
  * `HarnessInput`：`attachments`（字节列表）与 `preAttached`（宿主已装配结果）两个近义字段合并为单个 `attachments(InputAttachments)`，删除 `attach/attachAll/attachmentRoot/getAttachmentRoot/preAttached/getPreAttached`
  * `HarnessEngine.handle`：删除附件装配分支（不再判断 `preAttached`、不再调用 `save`），判空与命令短路统一改用 `attachments.isEmpty()/hasAny()`
  * Web：新增 `WebAttachmentStore`（落盘 + `.uploads` 路径穿越校验 + 「声明类型 × 扩展名」双校验 + 图片 mime），承接重构时被并入引擎的 `WebAttachments.saveAttachments`；`WebChatInputHandler` 只留一行转换
  * 桌面：`DesktopInputRouter` 三个平行 list（`imageBlocks`/`savedImageNames`/`fileNames`）与 `ofExisting(...)` 换为 builder，`savedImageNames` 的同序对齐负担消失；已落盘图片改为 `ImageBlock.ofBase64(...).filePath(savedName)`
  * 护栏：`InputBoundaryTest.inputPackageMustNotTouchFileSystem` 扫描 `java.nio.file`/`Files.`/`Paths.`/`java.io.File`，并拦截 `InputAttachment`、`MediaItem`、`FileReference` 三类已取消包装的回潮，锁定「落盘在宿主 + 路径属于块」两个决策
  * 测试：新增 `WebAttachmentStoreTest` 8 例（承接原 `InputAttachmentsTest` 的双校验与路径穿越两条口径，防重构静默丢失）；`InputAttachmentsTest` 保留 16 例（url 形态、`filePath` 为空时元数据跳过、引用拒绝路径穿越）；solon-ai 新增 `MediaBlockFilePathTest` 2 例（JSON 往返保留 `filePath`、请求载荷不含 `filePath`）
  * 验证：`harness.input` 75/75；harness 全量 365 例 20F+8E 与基线逐项一致；cli 全量 1202 例仅 2 失败（`ImageReplyLifecycleTest.abnormalRunEnd…`、`AgentSettingsControllerTest.builtinStillReadable…`，均为既有基线）

* 统一 soloncode CLI / Web / 桌面三端「命令触发 Agent 任务」链路：命令上下文不再持有宿主回调（原 `CliCommandContext`/`WebCommandContext` 各定义一份 `AgentTaskRunner`，并把 sessionCwd/selectedModel/agentName/socket 等端内变量闭包捕获进工厂），改为命令只声明意图、引擎二段装配、宿主按 `kind` 统一消费
  * `CliCommandContext`：删 `AgentTaskRunner` 与构造参，只保留 Terminal/Reader 与意图记录；`cliCommandFactory()` 不再需要 session 参数与 `runMessageInput` 递归闭包
  * `WebCommandContext`：改为继承 harness `BufferedCommandContext`，自身只补 source/sourceUserId/replyTarget/messageId 四个渠道元数据；`webCommandFactory(...)` 从 9 参缩为 4 参
  * `DesktopInputRouter`：`desktopCommandFactory(...)` 从 6 参缩为空参，删 `runFallbackPrompt` 辅助方法；命令回执改为「先发 command 事件、`done` 交给任务流」（此前命令触发任务时直接 return，前端连回执都收不到）
  * `WebChatInputHandler.handleCommandTurn`：新增 命令触发任务分支——回执照发但**不抢发 done**，并把原先藏在命令回调里的忙态防重入（`SessionActivity.hasActiveStream`）前移到开流之前；普通消息与命令触发任务统一用引擎生效的 `outcome.getModelName()/getAgentName()`
    * 该分支内必须先 `beginStreamTurn`（复位前端流门）再发回执：上一轮 done 后前端已置 `_streamClosed` 并丢弃后续 chunk，命令事件不带 runId 用不上自愈判据，顺序颠倒会让回执静默消失
    * 回执的 IM 转发必须按「非终态」发送（`replyToBoundChannel(..., false)`）：`isFinal=true` 会封闭 `ATTR_IM_TERMINAL_SENT` 去重门，随后任务流的最终答复被该门吞掉，IM 端只看得到命令回执
  * `CliShell.handleInput`：`COMMAND_AGENT` 分支由「什么都不做」改为执行 `performAgentTask(session, turn)`（命令声明的任务此前在 CLI 侧根本不跑）
* 修复三端 `/continue` 静默失效（命令做了 trace 手术但任务不启动）、`/continue <sessionId>`、`/rerun <sessionId>` 手术与开流落在不同会话
* 适配 harness 命名定稿：`InputResult` → `InputOutcome`、`engine.input(...)` → `engine.handle(...)`（4.2 未发布，无兼容影响）
  * 三端局部变量统一 `turn` → `outcome`（含 `hitlTurn` → `hitlOutcome`）：`turn` 在本项目专指「一次 agent 执行轮次」（`maxTurns`、`TurnOutcome`、`turnsExecuted`），而 `REPLY`/`IGNORED` 根本不是轮次
  * `CliShell` / `WebChatInputHandler` / `WsGate` / `DesktopInputRouter` / `PrintMode` / `GitService` 共 12 处 `engine.input` 调用改为 `engine.handle`
  * 同步 `docs/HARNESS_INPUT_API.md`：API 签名、`Kind` 与 `stream()` 映射表（`MESSAGE`/`COMMAND`/`COMMAND_AGENT`/`CLI_ONLY_BLOCKED` 六值 → `TASK`/`REPLY`/`HITL`/`IGNORED` 四值）、三端消费表格、流示例

* 适配 harness `InputOutcome.Kind` 收敛为 4 值（`TASK`/`REPLY`/`HITL`/`IGNORED`），三端宿主统一为「一值一动作」的单层 switch：
  * `CliShell.handleInput`：`COMMAND` + `COMMAND_AGENT` → `TASK` + `REPLY`；命令触发的任务与普通消息共用 `TASK` 分支（CLI 侧命令回执由命令自己即时写终端，不需要再渲染一遍）。`runMessageInput` 的 kind 判定同步改为 `TASK`
  * `WebChatInputHandler`：删除 `isCommand()` 外层派发 + `hasRequest()` 二次判断，改为 `switch(turn.getKind())`。原 `handleCommandTurn` 拆为 `startCommandTaskTurn`（命令触发任务：忙态防重入 → `beginStreamTurn` → 非终态回执 → 开流，不发 done）与 `startReplyTurn`（原 `CLI_ONLY_BLOCKED` 与 `COMMAND` 两块合并，二者动作本就相同）
  * `DesktopInputRouter`：删除 `kind != COMMAND_AGENT` 的穿透写法，改为 `switch(turn.getKind())`；`handleCommandResult` 拆为 `handleCommandReceipt`（只发 command/rewind 事件，不发 done）与 `sendDone`
* 行为变更：Web/IM 下执行 CLI 专属命令（如 `/exit`）时，不可用提示现在也会经 `replyToBoundChannel` 转发到 IM（此前仅 Web 前端可见）
* 调整 soloncode `SteerCommandTest`：断言从「回调未被调用」改为「未声明任务意图」（`getAgentTaskIntent()` 为空），并适配 `WebCommandContext` 新构造器

* 扩展 soloncode harness `InputAttachments` 至多媒体：`imageBlocks` → `mediaBlocks`（`List<MediaBlock>`），支持 `AudioBlock`/`VideoBlock`。此前只认图片，mp3/mp4 即使上传也只能落盘成 `[附件: path]` 文本前缀，模型无法直接感知。现按 `declaredType`（image/audio/video）与扩展名双重匹配转块（二者缺一仍按文件处理，与既有口径一致，`imageDeclaredTypeRequiredForImageBlock` 语义未变）；`hasImages()` → `hasMedia()`，另增 `isAllImages()` 供「空文本时的默认提示」区分图片与其他媒体。`ofExisting` 入参放宽为 `List<? extends MediaBlock>`，宿主传 `List<ImageBlock>` 无需改动，多媒体类型由块的实际类型推断
* 优化 soloncode harness `buildAttachmentMeta`：`type` 字段不再写死 `"image"`，按实际媒体类型输出 image/audio/video（前端 `att.type === 'image'` 分支不受影响，非 image 落入文件标签分支）
* 添加 soloncode harness InputAttachmentsTest 5 例：音频转 `AudioBlock`、视频转 `VideoBlock`、声明为 file 的 .mp3 按文件处理、图片+音频混合时 `isAllImages()` 为 false 且元数据按实际类型输出、纯图片时 `isAllImages()` 为 true（共 15 例）
* 补充 soloncode harness `InputAttachment` javadoc：说明该类只是字节载体、不预设内容形态，以及 image/audio/video 转块与其余类型落盘随路径的两条通道

* 简化 soloncode harness：`HarnessEngine` 的两个 4 参 `prompt(...)` 重载（`Prompt` 版与 `String` 版）从 public 降为 private `promptDo(AgentSession, Prompt, String, String)`，对外开放的输入入口收敛为**只有 `handle(...)`**；`handle()` 末行改为直调 `promptDo`，不再依赖自身的公开 API
* 添加 soloncode harness `HarnessInput.resume(boolean)`：续流模式（无新输入，按会话挂起的 `tool_calls` 继续执行，文本与附件均被忽略）。此前 `input(session, null)` 恒返回 `IGNORED`，HITL 决策后的续轮无法用 `input` 表达，只能绕过入口调 `engine.prompt(...)` —— 这是“`input` 作为唯一入口”的最后一个缺口
* 添加 soloncode harness `HarnessInput.mentionAware(boolean)` 与 `AgentMentions.Options.mentionAware`（默认 true）：置 false 时原文原样保留，子代理只取显式指定值与选择器兜底值。用于「文本由程序生成」的路径（如桌面 goal objective）：即使以 `@xxx` 开头也作为普通提示词交给代理自己识别，不被当作提及剥离
* 收编 soloncode CLI 三处残余的 `engine.prompt(...)` 至 `engine.handle(...)`：`CliShell` HITL 续轮改用 `.resume(true)`（模型/子代理沿用首轮生效值）、`WsGate.runGoalRoundAndCapture` 改用 `.commandAware(false).mentionAware(false)` 且 `start_time`/reasoning 改为后置 `attrPut` 到 `turn.getPrompt()`、`GitService` git-summary 子代理改用 `.model(...).agent("git-summary")` + `.getRequest()`。**至此 CLI 全部输入路径只经 `input`**
* 添加 soloncode harness InputStreamTest 3 例：`resume(true)` 无文本也拿到请求且 `getPrompt()` 为 null、resume 模式下文本被忽略、`mentionAware(false)` 时不剥离 `@xxx` 且 `getAgentName()` 为 null（共 8 例）
* 同步更新 `docs/HARNESS_INPUT_API.md`（三处续流写法）与 `InputOutcome`/`InputBoundaryTest` 中对已删 API 的指引
* 重命名 soloncode harness `InputTurn` → `InputOutcome`（当时先定为 `InputResult`，后按「与 `RunOutcome`/`TurnOutcome`/`PollOutcome` 同族」定稿为 `InputOutcome`）：原名 `Turn` 在本仓库专指轮次（`maxTurns`/`getTurnCount`），而该类承载的是一次输入的解析与装配结果、本身不是一轮。改后与 `runtime/RoundResult` 语汇对称（都表示「一次处理的客观产物」，完成与否的解释权在使用方）；`Kind` 枚举、工厂方法与 getter 均未变动，属纯改名

* 收编 soloncode Web 主聊天链路至 `engine.handle(...)`：`WebChatInputHandler.onChatInput` 原自己重做一遍引擎的全部能力（附件落盘、`[附件:]` 前缀、`Contents`/`TextBlock`/`ImageBlock` 拼装、`metadata("source")`、子代理元数据、请求装配），现改为一次 `handle()` 调用；命令回执渲染逻辑抽为 `handleCommandTurn`（保留 `reset…done` 信封、rewind 特判、忙态旁路），命令上下文工厂抽为 `webCommandFactory`（保留 `runnableWhenBusy` 防重入）。**目标达成状态：Web 不再有第二条装配路径**
* 删除 soloncode `WebAttachments`（185 行）：其约 110 行是 harness `InputAttachments` 的逐字副本（`.uploads` 落盘与 `..` 校验、`withFilePrefix`、`buildAttachmentMeta`、`extensionToMime`、`isImageAttachment` 各一份）。Web 现仅保留 `toInputAttachments(UploadedFile[], String[])` 一行类型转换。迁移前已核对 `metadata("source")` 的 null 语义（旧端无条件写、引擎仅非 null 写，`SessionWebController.buildMessageItem` 用 `metaString` 后判非空，产出一致）
* 添加 soloncode harness `HarnessInput.hitlOutput(String)` 与引擎侧改写通道：非空时作为决策 comment 写入（`HITL.approve/reject(session, task, comment)`），由 `HITLInterceptor` 以 `(Note: ...)` 覆写工具返回。桌面端「批准并改写工具结果」原先只能自己调三个重载，现在可声明式表达，因此桌面 HITL 得以迁入 `handle()`
* 收编 soloncode Web / 桌面 HITL 至 `engine.handle(HarnessInput.of(session, null).hitl(...))`：命中任务判定与「批准/拒绝并改写」全部下沉引擎；Web 的 `allHitlDecided` 批量恢复判定与桌面的 `desktopHitlInterceptor` 重挂**刻意留在宿主**（引擎不替任何一端决定续流时机）
* 修复 soloncode harness `handle()` 的 HITL 顺序缺陷：HITL 分支原排在「空输入判空」之后，而审批请求通常不带文本，决策会被静默丢弃返回 `IGNORED`（真机表现：点了批准毫无反应）。现 HITL 为第一步、判空为第二步
* 收编 soloncode headless（`PrintMode.runAgent`）至 `engine.handle(..., commandAware(false)).getRequest()`：装配统一走 input，`maxTurns` 仍以 `options(...)` 追加；该路径本就不支持斜杠命令，用 `commandAware(false)` 保持既有行为不变
* 添加 soloncode harness 测试 2 例：无文本审批不被 `IGNORED` 吞掉（`Kind.HITL`）、`hitlOutput` 不改变 kind；`HarnessInputTest` 链式可读性用例补 `hitlOutput` 断言
* 添加 soloncode harness `InputTurn.stream()`：把本次输入的处理结果忠实映射成一条事件流（`MESSAGE` → `request.stream()` 冷流；`COMMAND`/`COMMAND_AGENT`/`CLI_ONLY_BLOCKED` → `InputTextEvent`，无回执时为空流；`HITL`/`IGNORED` 空流），使 `handle()` 成为唯一入口，宿主不需要 kind 时无需再写 switch。两点刻意不做：**不内置 `subscribeOn`**（Web 端必须先注册 Disposable 再订阅，调度权属于宿主，与 `getRequest().stream()` 同构）、**不对 HITL 自动续流**（Web 整批审批完才 resume、桌面续流要重挂拦截器、CLI 是多轮循环，引擎替任何一端选择都是错的；续流统一显式调用 `engine.prompt(session, null, modelName, agentName)`）
* 添加 soloncode harness `InputTextEvent`：把命令回执这类纯文本结果也放进 AgentEvent 流，使 `InputTurn.stream()` 的调用方只面对一种数据形态
* 删除 soloncode harness `HarnessEngine.chat(...)` 三个重载：能力已完整下沉到 `InputTurn.stream()`。删除理由是实测结论而非口味 —— 三端生产调用点均为 0（CLI 用 `getRequest()` + 四类事件分类渲染、Web 用 `getPrompt()` 喂自有 WebEvent 管道、桌面用 `gate.streamTurn.run(...)` 需要 socket/reasoningEffort/拦截器），且它隐藏了 `subscribeOn`（"三行起步"的示例在阻塞模型下原地阻塞）、吞掉了 HITL 决策（返回空流让调用方以为"批准了但没反应"）
* 改写 soloncode harness `InputBoundaryTest`：原「`InputTurn` 不得出现 `Flux`/`reactor.core`」改为三条窄断言（不 `import HarnessEngine`、不出现 `Schedulers`、不出现 `prompt(`）。禁 Flux 的初衷（三端消费模型不同、担心统一消费口退化为满屏回调）仍成立，但 `stream()` 作为**可选出口**不强迫任何宿主使用；真正不能回退的是「能力靠注入而非反向依赖」「不抢调度权」「不自动续流」三件事
* 裁决 soloncode harness `CommandContext.getSession()` 保留、不搬进 `Command.execute` 参数：方向对（宿主实现的上下文不应承载业务元数据），但只搬 session 会让 `execute` 涨到 3 参，而 `getRawInput`/`getCommandName`/`getArgs`/`argAt`/`argCount`/`getArgsJoined` 六个方法仍是 `ParsedCommand` 的重复投影。正确做法是一次做全（引入 `CommandInput(session + ParsedCommand)` 值对象、工厂退化为 `create()`），单独搬 session 只是把 1 处重复换成 4 处改动、零行为收益
* 简化 soloncode harness `InputTurn`：删除 `getText()` 与 `notCommand()`。前者当初的理由是「桌面端 Goal 拦截与规划模式前缀需要剥提及后的文本」，复核发现桌面端实际是先自己 `AgentMentions.parse` 再用 `explicitAgent` 透传，该方法全仓零调用（仅一条测试在用）；后者让「不是命令」被表达两次且第一次是错的（`Kind.MESSAGE` 但 `getRequest()==null`，宿主易踩空）。现 `CommandDispatcher.dispatch` 非命令一律返回 `null`，`Kind.MESSAGE` 从此只表示「真的有请求」；`InputTurn` 同步去掉 `text` 字段与构造参数

* 添加 soloncode harness `HarnessInput.commandAware` 开关（默认 true）：置 false 时引擎跳过命令分发，输入原样按消息处理。用于「文本来源不是用户手输」的路径 —— 定时任务提示词、已受理的排队输入、命令内部自造提示词。这些文本即使以 `/` 开头也不应被当作命令执行；不加此开关则这类路径只能继续保留内联解析，重复无法清零
* 收敛 soloncode CLI 主链路至 `engine.handle(...)` + `switch(kind)`：原 `isCommand()` 与 `performAgentTask()` 两段手工拼接（普通输入会白跑一遍提及解析与请求装配）合并为 `handleInput` 单入口，命令上下文工厂抽为 `cliCommandFactory`；`call()` 与主循环共用同一入口
* 重构 soloncode `CliShell.performAgentTask` 为 `performAgentTask(AgentSession, InputTurn)`：**入口一次，续轮用字段** —— 首轮直接用 `turn.getRequest()`（模型回退/子代理/Prompt 全由引擎装配），HITL 恢复后的续轮用 `outcome.getModelName()` + `turn.getAgentName()` + `engine.prompt(session, null, ...)` 驱动，不再每轮重新解析提及、重新回退模型；内联的 `AgentMentions.parse` 消失，CLI 侧的 input 包 import 随之清理
* 收敛 soloncode CLI 三条旁路至 `runMessageInput`（队列 drain、loop 定时任务、命令内自造提示词）：统一走 `engine.handle(..., commandAware(false))`，队列项文本里的 `@子代理` 仍按原语义生效，但代码里不再有第二份解析
* 收敛 soloncode Web loop 入口 `safeChatInputAndCaptureLoop` 至 `engine.handle(..., commandAware(false))`：原内联的提及解析与 `ChatMessage.ofUser(...).addMetadata("source", ...)` 手工拼装由引擎完成，返回 `turn.getPrompt()/getModelName()/getAgentName()`
* 添加 soloncode harness 引擎级测试 InputCommandAwareTest 3 例：默认语境下 `/ping` 判为命令并执行、`commandAware(false)` 时同文本按消息处理且原文不被剥离、`dispatchCommand` 的快速判断不受该开关影响
* 添加 soloncode harness HarnessInputTest 2 例：commandAware 默认 true、可显式关闭（共 9 例）

* 添加 soloncode harness 完整输入入口 `HarnessEngine.input(...)`：一次调用完成「命令识别 → 命令执行 → HITL 决策 → 附件装配 → 子代理解析 → Prompt 构建 → 请求装配」，宿主只保留「回执怎么渲染」与「流怎么消费」。返回 `InputTurn`（承载 kind / 命令回执 / 最终文本 / 生效子代理与模型 / 装配好的 ReActRequest）而非 Flux —— 三端消费模型本质不同（CLI 一次输入多轮流 + rawMode 轮询、Web 消费自有 WebEvent 管道、桌面裸 AgentEvent），统一流不可行但「拿到配置好的请求」是三端共同起点
* 添加 soloncode harness 专用输入上下文 `HarnessInput`：文本 / 附件 / 模型 / 选择器兜底子代理 / 请求体显式子代理 / 名字校验 / trim 策略 / 附件落盘根 / 宿主已落盘结果 / HITL 决策 / 回复路由；三端差异全部显式声明，不再靠各写一份
* 添加 soloncode harness 可配置前缀：`Builder.commandPrefix(...)`（默认 `/`）与 `Builder.agentPrefix(...)`（默认 `@`），均支持多字符，空值抛 IllegalArgumentException；改前缀后原前缀自动降级为普通文本（有测试锁定）
* 添加 soloncode harness 附件装配 `InputAttachments`：工作区 `.uploads` 落盘（含 `..`、路径分隔双重校验）、图片转 ImageBlock（Base64 + 按扩展名定 MIME）、非图片写 `[附件: x]` 前缀、元数据 JSON 转义；`ofExisting(...)` 供宿主已自行落盘场景（桌面端的符号链接/大小校验严于引擎，故保留自身写盘）
* 三端接入 `engine.handle(...)`：CliShell.isCommand、WebChatInputHandler.isCommand、DesktopInputRouter.handleChat 改为单一入口，命令分发不再由各端直接调用 CommandDispatcher
* 添加 soloncode harness 输入层单测：HarnessInputTest 7 例（链式字段、HITL 判空、附件累加、preAttached 免二次落盘）、InputPrefixTest 12 例（默认/多字符/自定义前缀互斥、`::` 与 `@` 降级为文本、单独前缀不构成命令）、InputAttachmentsTest 10 例（文件前缀、默认提示、图片块、声明类型必需、JSON 转义、路径穿越跳过、空列表）

* 收敛 soloncode 三端 @子代理 解析至 `AgentMentions`（harness input 包）：原 CLI/Web/桌面端各自内联 indexOf(" ") + hasAgent 判断，桌面端还额外持有 WsGate.firstWhitespaceIndex / removeLeadingAgentMention 两个私有 helper；现统一为「识别 + 剥离 + 兜底」，三端差异（请求体显式 agent 优先、名字格式校验、内容 trim）通过 Options 显式声明，不再靠各写一份维持
* 重构 AgentMentions 为策略式契约：核心 parse 只依赖 `Predicate<String>`（名字是否有效）而非 HarnessEngine，可脱离引擎单测；原 parse(engine, input, selectedAgent) 保留为便利重载，语义不变
* 删除 soloncode WsGate.firstWhitespaceIndex / removeLeadingAgentMention 两个 helper（已被 AgentMentions 覆盖）；WsGate.isValidAgentName 保留，作为 nameValidator 传入
* 添加 soloncode harness AgentMentionsTest 16 例：逐条锁定迁移前三端实际行为（CLI/Web 只吃一个分隔符、无效 @ 整段保留且不阻断兜底、无空格不构成提及、选择器兜底、桌面端显式 agent 剥离与边界不误剥、名字格式校验、trimContent 只影响首尾空白、null/单 @ 边界）
* 收敛 soloncode 各端手拼 request 的重复代码至 `HarnessEngine.prompt(session, prompt, modelName, agentName)`：CliShell（含 HITL 多轮循环）、PrintMode、WsGate Goal 轮次、GitService 摘要四处改为一行装配；WebSessionRunner / WebStreamBuilder / DesktopStreamTurn / DesktopInputRouter 保留原写法（其下游需独立持有 ChatModel 实例做模型名回填与能力探测，替换会使签名退化）
* 添加 soloncode harness 完整输入装配入口：`HarnessEngine.prompt(AgentSession, Prompt, modelName, agentName)`（含文本重载）收敛各端「取模型 → 取子代理 → 手拼 options」的重复代码，模型名空缺时回退会话级选择（CTX_MODEL_SELECTED）再回退默认模型，子代理名空缺时使用主代理；`promptDo` 原有的 retry/maxTurns/sessionWindowSize 保持设置，追加的 options 为累加语义
* 添加 soloncode harness 命令分发层 org.noear.solon.ai.harness.input：ParsedCommand（解析口径，单独输入 `/` 安全返回 null）、CommandContextFactory（宿主实现，isRemote 决定 cliOnly 拦截）、BufferedCommandContext（默认缓冲实现）、CommandDispatcher（解析→查找→渠道限制拦截→执行→回执收集）、InputTurn（分发结果，只承载同步态信息）、AgentMentions（@子代理解析，显式提及优先、selectedAgent 兜底）；三端命令链路改为共用同一套口径，CLI 专属命令的提示文案统一由 harness 生成
* 修复 soloncode 桌面端可直接执行 `/exit` 终止桌面进程：DesktopInputRouter.handleCommand 原只判 command == null，未校验 cliOnly()，现随上条的分发层一并获得拦截（cliOnly 命令只回执提示，不进入 execute）
* 修复 soloncode CLI 输入单个 `/` 抛 IndexOutOfBoundsException：原实现解析后直接 parts.get(0)，现由 ParsedCommand.parse 统一判空返回 null 走普通输入
* 简化 soloncode WebCommandContext：回执缓冲与 agentTask 标记改由 BufferedCommandContext 提供，本类只保留渠道元数据（source/sourceUserId/replyTarget/messageId）；顺带修正其类注释误写为「CLI 命令执行上下文」
* 加固 soloncode input 包架构护栏（InputBoundaryTest）：input 不得 import 宿主 codecli 包（负向验证已确认会真实失败）；InputTurn 不得依赖响应式流库或暴露 Flux —— 三端消费模型本质不同（CLI 一次输入多轮流、Web 消费 WebEvent 管道、桌面消费裸 AgentEvent），统一流消费口不可行
* 添加 soloncode 输入层单测：ParsedCommandTest 五例（非斜杠/单独斜杠/名称小写与参数切分/无参数/引号参数）、CommandDispatcherTest 四例（统一提示文案、缓冲回执、agentTask 标记、无回调不标记）、InputBoundaryTest 三例

* 修复 soloncode /help 在远程渠道泄露 CLI 专属命令：`HelpCommand.formatHelp` 的命令清单分支未按 `cliOnly()` 过滤（此前只处理了 topic 分支且用 `continue` 落到“未找到命令”），导致 Web/IM 端 `/help` 仍列出 `/exit`；现清单分支整条跳过 CLI 专属命令，topic 分支改为明确提示“仅支持 CLI”而非伪装成不存在，抽取 `appendCommandLine` 消除两处重复拼接
* 修复 soloncode Web 端可直接执行 `/exit` 终止服务进程：`WebChatInputHandler.isCommand` 查到命令后未校验 `cliOnly()` 就直接 `command.execute()`（忙态旁路与提示列表两处已有过滤，唯独真正执行这条链路漏了），现拒绝执行并给出“仅支持 CLI”回执，回执仍用 `reset...done` 信封包住以免前端把它当作上一轮尾巴丢弃；同时为 `HelpCommandTest` 补上 `cliOnly()` 覆盖（原测试辅助方法从不设置该值，导致两条用例在实现正确时也必然失败）并新增 CLI 侧正向用例
* 迁移 soloncode goal 域下沉 harness：GoalState/BudgetThresholds/GoalPromptBuilder/GoalEngine/GoalScheduler/GoalTalent/GoalExtension/validate/* 由 codecli.goal 迁至 org.noear.solon.ai.harness.extension.goal（与 session/queue、session/steer 同级），执行桥三件（ErrorClassifier/ExecutionBridge/RoundResult）迁至 harness.runtime，/goal 命令迁至 harness.command.builtin；宿主 codecli.goal 仅保留 GoalDataMigrator（读 tasks.json + 直写 sessions/<id>/<id>.snapshot.json 属 codecli 私有存储知识）。harness 是被多端复用的库，goal 域不新增任何 HarnessEngine 入口，装配仍由宿主完成，HarnessEngine 本轮零改动
* 加固 soloncode 架构护栏（随 goal 下沉重建）：原 PackageBoundaryTest 的 6 条 goal 断言依赖 src/main/java/.../codecli/goal 目录且带 assumeTrue，目录搬走后会静默跳过而非失败；现迁至 harness 的 GoalBoundaryTest，并把「goal 不得 import loop」强化为「goal 不得 import 宿主 codecli 包」，负向验证已确认会真实失败；codecli 侧新增「codecli.goal 只允许保留 GoalDataMigrator」正向锁定，防领域实现回流宿主

* 清理 soloncode goal 与 loop 残余耦合：执行桥（ExecutionBridge）归属上提至组合根，由 WorkspaceManager 创建后同时注入 LoopScheduler 与 GoalEngine，删除 LoopScheduler.getBridge()（本类是桥的使用者而非拥有者，goal 的构造期不再依赖 loop 实例存活）；WorkspaceContext 新增 getExecutionBridge()，CliShell/WsGate/WorkspaceManager 六处注册点改为直接持有桥
* 清理 soloncode 桌面端无价值类型耦合：AbstractDesktopController 删除零读取的 loopScheduler 字段与构造参数，四个子 Controller 与 Configurator 装配同步瘦身；WsGate 改收 ExecutionBridge（原先仅通过 LoopScheduler.getBridge() 取桥，是它持有 loop 的唯一理由），桌面 goal 链从此完全不接触 loop
* 修复 soloncode goal 验证器跨工作区污染缺陷：ValidatorFactory 原为全局静态注册表且 register 只 append 不去重，而每个工作区创建时都会注册一次默认验证器，两个工作区后注册项累积为 4 条并分别携带各自 workspace 路径，goal 完成判定按 AND 语义遍历全部匹配项，导致在 A 工作区跑 goal 会连 B 工作区的 mvn test 一起跑、B 失败则 A 无法完成；现删除 ValidatorFactory，改为 GoalEngine 实例持有注册表（构造期按自身 workspace 注册 TestsPass/BuildPass 两个默认验证器），新增 resolveValidator(condition) 供 GoalTalent 调用，顺带去掉 GoalValidator.validate 中三个实现均未使用的 sessionId 参数
* 修复 soloncode GoalEngine 会话解析的半初始化隐患：删除 volatile sessionResolver 字段与 setSessionResolver 注入点（漏调用时静默返回 null），改为委托 ExecutionBridge.sessionOf()（桥本就持有 HarnessEngine）
* 清理 soloncode goal 包三处重构残留：GoalEngine 死常量 ROUND_INTERVAL_MS 与死 import RunUtil、GoalPromptBuilder 的自包 import
* 加固 soloncode 架构护栏：PackageBoundaryTest 新增「goal 包不得持有 static List 注册表」（锁定验证器实例化）与「goal 包不得引用 LoopScheduler」（锁定执行桥归属）两条断言；新增 GoalValidatorIsolationTest 四例覆盖多工作区注册隔离、验证器只绑定自身工作区、无工作区不注册、无匹配回退 Noop

* 修复 soloncode 启动失败：挂载发现阶段遇到 Windows 目录符号链接（junction / 目录重解析点，NIO 不识别为 SymbolicLink，walkFileTree 会进入其子树）时报 `Symbolic link escapes mount root` 并抛 SecurityException，一路冒泡到 WorkspaceManager 导致默认工作区初始化失败、web 无法启动；现改为发现阶段尽力而为——find 中对越界目录返回 SKIP_SUBTREE、单条目异常（越界/无权限/瞬时消失）与 visitFileFailed 仅跳过、技能与子代理目录扫描对单个来源/单个条目异常只记日志，工作区注册挂载统一走 addMountSafely 兜底，任一挂载点异常都不再阻断启动
* 添加 soloncode 挂载点跟随外部链接能力：本地目录上的符号链接/Junction 视为普通目录（典型场景：C 盘空间紧张，把技能/子代理目录整体放到 D/E 盘再 Junction 链回），启动路径的全部默认挂载、mountPools 配置项、设置界面添加挂载、设置跨工作区同步重放、`--add-dir` 额外目录统一开启；FileMountSource 新增 followExternalLinks 开关（库默认仍为 false，不改变既有安全语义），同时修正 MountManager.checkedLocalPath 不识别该开关导致「发现可列出、显式访问 @alias/path 却拒绝」的不一致；跟随模式下 find 不再解析挂载根真实路径（省一次 toRealPath，且避免根不可解析时整次扫描被跳过）；`..` 与绝对路径的语法级越界拒绝保持不变
* 修复 soloncode web 文件面板与挂载层链接策略不一致：树构建、关键词搜索、文本读取、原始二进制读取、写回、“打开文件夹”等仅按“最后一段是否为符号链接”一律 403/跳过的判定，现统一改为遵循所在挂载来源的 followExternalLinks（FileService.shouldFollowExternalLinks 解析来源策略，默认工作区按挂载侧同口径跟随），消除“文件树里能看见、点开却读不到”的半开半闭状态；严格来源仍完整保留原有拦截，链接目录也不得被当作树展开根（防止绕开列表过滤直读根外内容）；跟随模式下写回先解析到链接目标再原子写，避免把链接本体替换成普通文件
* 精简 soloncode loop/goal 共享层：删除 LoopExecutionResult 死包装（唯一调用方只消费 2/4 字段，doTrigger 直用 RoundResult）；重复的 classifyError/getFullMessage 收敛为 runtime.ErrorClassifier；删除 LoopScheduler 转发接口（TaskHandler/BusyChecker），入口统一经 getBridge() 注册
* 重构 soloncode goal 为会话级能力（包 codecli.goal）：每会话最多一个，状态随会话快照持久化（不再写 tasks.json）；loop 纯化为定时任务体系，二者仅共享执行桥
* 添加 soloncode `/goal` 独立命令（创建/pause/resume/clear/状态查看），`/loop goal` 提示迁移；`/loop pause|resume` 只作用于定时任务
* 添加 soloncode web 循环任务列表合并展示 goal（恒为第一条），删除/启停/立即执行按钮对 goal 行自动分流
* 添加 soloncode goal 重启恢复：快照中 PURSUING 的 goal 自动重新挂调度，PAUSED/BLOCKED 保持静默等用户恢复
* 添加 soloncode goal 配置节点 soloncode.goal.*（兼容旧 soloncode.loop.* 回填）
* 添加 soloncode goal 存量数据迁移（tasks.json 历史条目 → 会话快照，启动时一次性、幂等）
* 修复 soloncode goal job 跨工作区同名会话互相覆盖的问题（job 名加工作区前缀）
* 修复 soloncode 工作区关闭/LRU 释放时 goal job 泄漏在全局调度器的问题；有活跃 goal 的工作区不再被闲置释放
* 修复 soloncode `/loop` 帮助文本残留的 goal 用法（goal 已迁至 `/goal`，帮助内不再教已迁走的命令）
* 修复 soloncode web 循环任务列表中 goal 状态显示错误：resolveTaskState 先判 loop 的 cancelled/enabled，而后端为复用展示契约把 goal 语义映射进了这两个字段（enabled=是否 PURSUING，cancelled=是否终态），导致 ACHIEVED/BUDGET_LIMITED 显示为“已取消”、PAUSED/BLOCKED 显示为“已停用”，goal 分支永远不可达；改为 goal.status 优先判定，并补全 ITERATION_LIMITED 状态与 blocked/limited 样式
* 修复 soloncode web 面板 goal 创建/编辑链路断裂（重构回归）：loop/add 与 loop/update 硬性拒绝 GOAL 后，前端 goal 标签页仍走这两个端点，创建必失败、编辑在 getTaskById 处先返回 404；改为在两端点内按 GoalState.id 分流到 GoalEngine（与桌面版 goals/add、goals/update 同语义），前端零改动
* 清理 soloncode goal 迁移残留：WorkspaceManager 装配段变量 loopCfg→goalCfg 正名，及 WebQueueDispatcher/SessionWebController/WsGate/DesktopInputRouter/Configurator 五处行内全限定名改标准 import

### v2026.10.23

* 优化 soloncode `/model` 命令输出
* 调整 soloncode im 任务异常结束时优先展示实际输出文本，仅在文本为空时使用默认异常提示
* 调整 soloncode 打开目录 更名为 打开文件夹
* 细节优化
* mcp-java-sdk 升为 v2.1.0

### v2026.10.20

* 添加 soloncode web 输出本地链接可点击支持（查看文件内容）
* 添加 soloncode im 图片推送支持
* 优化 soloncode web msg-nav 导航样式
* 细节优化

### v2026.10.19

* 添加 soloncode web 启用实例同端口复用机制
* 优化 soloncode web 心智记忆列表没有记录时的提示
* 修复 soloncode web git-diff 视图不能滚动的问题
* 细节优化

### v2026.10.15

* 添加 soloncode web 隐藏智能体的管理
* 添加 soloncode web 文件编辑功能
* 添加 soloncode web 文件树打开目录菜单
* 修复 soloncode web 在 window 下打开目录选择器后浏览器会被置顶的问题
* 修复 soloncode web 多进程实例登录引起冲突问题
* 细节优化

### v2026.10.7

* 调整 soloncode web im 绑定处理（之前与 session 绑；新版与 app 绑）
* 调整 soloncode web 对话忙时，im 新消息默认转为“插话”
* 修复 soloncode web 由 localStorage 引起的状态失效问题（port 变，状态就失效了）
* 细节优化

### v2026.10.4

* 添加 soloncode web 全局自动任务
* 优化 soloncode web im `插话`与`排队`支持
* 修复 soloncode 非启动目录的工作区的 AGENTS.md 失效问题
* 细节优化

### v2026.9.29

* 添加 soloncode web im `插话`与`排队`支持
* 添加 soloncode classpath 挂载支持
* 细节优化

### v2026.9.25

* 添加 soloncode web 管理控制台
* 添加 soloncode web 多用户管理（之前有，开放出来）
* 细节优化


### v2026.9.23

* 优化 soloncode desktop 「自动编辑」模式完全免审批（write/edit/bash 一律直接放行，不再弹确认）
* 新增 soloncode desktop 「完全访问」执行模式（任何工具调用都不进入审批流程，全自动免打扰；执行模式现为四个：审批执行 / 自动编辑 / 完全访问 / 仅规划）
* 优化 soloncode desktop 编辑总结页文件列表行间距减半，多文件展示更紧凑
* 修复 soloncode-cli MountSettingsControllerTest 因构造器变更导致模块测试无法编译的问题
* 细节优化

### v2026.9.15

* 添加 soloncode web 输入草案隔离
* 优化 soloncode web 浏览本地目录界面 for window
* 细节优化

### v2026.9.14

* 优化 soloncode web 工作区共享设置同步
* 优化 soloncode web 浏览本地目录界面 for window
* 优化 soloncode web `~` 目录启动时弱化文件扫描
* 细节优化

### v2026.9.12

* 优化 soloncode llm 方言适配
* 调整 soloncode web 排队任务面板转到输入面板上方
* 修复 soloncode web 添加文件挂载后，文件树不能展开问题
* 修复 soloncode web 排队任务不能删除问题
* 细节优化

### v2026.9.8

* 添加 soloncode web 选中文本右键菜单功能
* 细节优化

### v2026.9.5

* 添加 soloncode web 设置「配置备份」
* 添加 soloncode web loop llm 自动管理支持
* 添加 soloncode web 文件树手动刷新功能
* 优化 soloncode-sdk-java 模块
* 优化 soloncode 适配 solon-ai ChatEvent 新机制，增加 "thought.done" 新事件
* 优化 soloncode 安装脚本带上 md 命令文件
* 修复 soloncode web IM 通道会收到 delta 数据的问题
* 修复 soloncode web IM 通道（微信、钉钉、飞书）二维码显示失败
* 细节优化 

### v2026.8.30

* 添加 soloncode web 输入超大提示（100K）
* 优化 soloncode web 供应商拉取失败的提示
* 优化 soloncode llm 方言适配
* 优化 soloncode-sdk-java 模块
* 细节优化

### v2026.8.29

* 新增 soloncode-sdk-java 模块
* 修复 soloncode web 子代理任务显示描述丢失问题
* 修复 soloncode web 如果是子代理执行，继续执行会失败的问题
* 细节优化

### v2026.8.28

* 新增 soloncode `~` 启动时锁定工作区面板的设计
* 添加 soloncode help 命令与 `--help`/`-h` 选项（支持 `soloncode help run` 与 `soloncode run --help` 查看无头模式选项）
* 添加 soloncode-sdk-java 传输层抽象：`Transport` 接口 + `StdioTransport` 实现（原 StreamingTransport），builder 的 `cliPath()` 改为 `stdio()`/`stdio(path)`（SDK 未发布，直接替换不留过渡）；预留 `http()` 通道，配套 `/web/run` 方案见 `soloncode-cli/docs/run-headless-mode-http.md`
* 添加 soloncode web 文件树右键菜单
* 优化 soloncode web 提示，统一样式
* 细节优化

### v2026.8.27

* 修复 soloncode run 与 --version 成功时退出码为 1 的问题（改为 0，对齐无头模式退出码约定）
* 添加 soloncode web 更新提示（启动时）
* 优化 soloncode web 最后一条历史消息改用 trace 里获取（显示过程记录）
* 优化 soloncode llm 协议兼容处理
* 优化 soloncode llm 缓存率
* 细节优化

### v2026.8.27

* 添加 soloncode web 对话即时 "插话" 功能（起到，“调整方式”或“补充想法”）
* 优化 soloncode web 对话的最后一条历史消息采用流式风格展示
* 细节优化

### v2026.8.26

* 优化 soloncode 大模型上下文的默认长度配置为 1M（之前是 128K）
* 优化 soloncode lsp 体验（集成在 edit, write 工具中）
* 优化 soloncode glob 工具摘要同时展示匹配模式与搜索路径
* 优化 soloncode web 文件树、Git文件列表深层缩进支持横向滚动，待办文本改为自动换行不再截断省略
* 优化 soloncode code.md 扫描层数
* 细节优化

### v2026.8.24

* 调整 soloncode 工作区本地数据布局，按工作区聚合到 "~/.soloncode/workspaces/{workspaceKey}/" 下面（logs、sessions）
* 调整 soloncode 会话存放位置，转出工作区（旧会话在工作区上下文创建时自动迁移，日志不迁移仅清理）
* 优化 soloncode web 系统打开处理（浏览器，目录，文件）
* 优化 soloncode web 文件树展开效果（之前到第6层就平层展开了）
* 优化 soloncode web 用户侧消息增加子代理标识（方便识别是向谁请求的）
* 优化 soloncode code 引导处理（增加4层扫描和缓存机制）
* 细节优化

### v2026.8.23

* 添加 soloncode web 设置 Manage 工具支持开关（默认开启会占位置）
* 添加 soloncode web 首次使用引导
* 优化 soloncode web bash window 深度体验（之前的体验不好）
* 优化 soloncode web 文件树体验（只有一个目录节点时，自动展开）
* 修复 soloncode web 多语言有些 key 没有翻译的问题
* 细节优化

### v2026.8.22

* 添加 soloncode web .uploads 等隐藏目录白名单使其在文件树中可见并统一目录过滤逻辑
* 修复 soloncode web 有工具调用时输出文本会重复的问题（v2026.8.20 引起的）
* 修复 soloncode web 当前任务列表没有时实同步的问题
* 修复 soloncode web 文件节点名称溢出及箭头图标被压缩问题
* 优化 soloncode llm 测试连接提示方式
* 细节优化

### v2026.8.21

* 优化 soloncode llm 缓存率，并保持1位小数
* 修复 soloncode llm anthropic 缓存率计算错误的问题
* 修复 soloncode web 子代理执行时没有显示子代理名的问题
* 细节优化

### v2026.8.20

* 新增 soloncode web 多工作区支持（一个工作区一个浏览器tab）
* 添加 soloncode web 智能体选择模型支持
* 优化 soloncode web 设置/供应商/模型管理体验
* 重构 soloncode web 流式输出消息格式（SAEP 2.0 更规范）
* 细节优化

### v2026.8.17

* 添加 soloncode web 供应商 google 方言支持
* 优化 soloncode 缓存处理
* 细节优化

### v2026.8.15

* 添加 soloncode web 缓存率显示
* 添加 soloncode web 思考模式开关控制
* 优化 soloncode llm 方言的兼容处理（有些 toolCalls 可能参数格式缺）
* 优化 soloncode llm 思考与强度的兼容处理
* 细节优化

### v2026.8.11

* 优化 soloncode proxy 和 user-agent 的传导（改为全局控制）
* 细节优化

### v2026.8.07

* 添加 soloncode web diff 视图（文件路径）加入对话的功能
* 优化 soloncode proxy 和 user-agent 的传导
* 修复 soloncode websearch 总是失败的问题（默认 ua 被拦截了）
* 修复 soloncode web 设置挂载添加时描述信息丢失的问题
* 修复 soloncode web 初始加载后模型面板失真问题
* 细节优化

### v2026.8.6

* 添加 soloncode web http 代理设置
* 添加 soloncode web Modelscope 技能市场适配 
* 优化 soloncode `/goal` 更新状态时的检测
* 优化 soloncode openai-resposes 方言适配
* 细节优化

### v2026.8.5

* 添加 soloncode http 代理支持
* 添加 soloncode web 技能管理 启用开关
* 优化 soloncode 沙盒处理细节
* 修复 soloncode Windows 环境变量可能识别失误的问题
* 修复 soloncode openapi2 可能无限递归解析的问题
* 细节优化

### v2026.8.4

* 添加 soloncode web 调整字体功能
* 优化 soloncode 心智记忆引导词和搜索能力

### v2026.8.3

* 添加 soloncode web 兼容 `glm-5.2[1m]` 风格的模型名解析
* 优化 soloncode web 国际化多语言支持

### v2026.8.2

* 优化 soloncode run 模式（参考 run-headless-mode.md）
* 添加 soloncode web 国际化多语言支持
* 添加 soloncode web 消息列表消息导航支持
* 修复 soloncode web 文件详情初次显示时语法高亮失效的问题
* 修复 soloncode web 审查详情文件名中文乱码的问题
* 细节优化

### v2026.7.30

* 优化 soloncode acp 模式
* 优化 soloncode run 模式（参考 run-headless-mode.md）
* 添加 soloncode web 文件详情支持图片与视频预览
* 添加 soloncode web 历史消息中的图片附件支持预览
* 添加 soloncode web 审查面板对目录的识别
* 修复 soloncode web 新对话下发 `/goal xx` 可能收不到流消息的问题
* 细节优化

### v2026.7.29

* 添加 soloncode web 对话置顶功能
* 优化 soloncode web 技能管理功能
* 细节优化

### v2026.7.28

* 添加 soloncode web 心智记忆管理作用域功能
* 细节优化

### v2026.7.27

* 添加 soloncode web 长期记忆管理（心智记忆）
* 修复 soloncode grep 使用虚拟路径时返回失真的问题
* 细节优化

### v2026.7.26

* 添加 soloncode  `/goal` 命令作为 `/loop goal` 的简化模式
* 添加 soloncode web 输入面板，输入左键可显示循环任务面板
* 优化 soloncode 上下文压缩算法
* 调整 soloncode 压缩阀值由数值改为比例（默认 75%）
* 细节优化

### v2026.7.25

* 调整 soloncode web 输入面板布局，突出子代理的权限
* 细节优化

### v2026.7.24

* 添加 soloncode web 输入面板 Alt + Enter 换行支持
* 添加 soloncode web 智能体（子代理）管理
* 优化 soloncode web macOS Safari 输入法选词 Enter 时序问题
* 优化 soloncode web 移动任务排队面板至会话任务区域，优化布局结构
* 优化 soloncode web mcp 导入解析
* 优化 soloncode web 流式消息列表取消线框
* 细节优化

### v2026.7.22

* 添加 soloncode web 刷新配置的功能（方便多实例同步）
* 添加 soloncode web 最后条用户消息 rerun 按钮支持
* 添加 soloncode web 在任务运行时，可以添加消息队列
* 添加 soloncode web git 审查面板回滚按钮
* 修复 soloncode web 日志级别设置后，重启失效的问题
* 细节优化

### v2026.7.21

* 修复 soloncode 上下文压缩没有使用会话模型的问题
* 调整 soloncode 日志文件默认级别改为 INFO（减少磁盘写频率）
* 细节优化

### v2026.7.20

* 添加 soloncode web 未跟踪文件按整文件新增生成 Diff 与 stat；
* 优化 soloncode llm 缓存处理
* 细节优化

### v2026.7.19

* 修复 soloncode web 历史消息加载期间缓冲并回放流式chunk，避免DOM重建冲掉内容；
* 修复 soloncode web 浏览器刷新后流状态恢复与迟到包丢弃逻辑

### v2026.7.17

* 添加 soloncode web 皮肤功能（自带生成的 skill），可开启花花世界
* 优化 soloncode web 流式消息处理性能
* 优化 soloncode web 流式消息 done 原子处理
* 改进 solon-development-skill
* 改进 spring-to-solon-skill
* 新增 soloncode-skin-skill
* 细节优化

### v2026.7.16

* 优化 soloncode web 任务全停止时，同时停目当前对话
* 优化 soloncode web 停止任务时，同时停止 loop goal（如果有）
* 修复 soloncode 可能会因为 llm 输出不规范造成 json 流式解析高 cpu 运行
* 细节优化

### v2026.7.14

* 调整 soloncode web 移除思考块计时器功能及时长显示
* 修复 soloncode web 手动停止时，没有提示消息
* 细节优化

### v2026.7.13

* 优化 soloncode web 会话删除逻辑（同时删掉内存）
* 优化 soloncode web 线程配置
* 优化 soloncode web 线程池配置
* 优化 soloncode web 子代理任务分组体验
* 修复 soloncode web 文件树展开后，可能会收回的问题（被刷新了）。新案改为动态删增
* 细节优化

### v2026.7.12

* 添加 soloncode web 模型选择器推理水平（自动/快速/均衡/深入/最强）
* 优化 soloncode web 子代理任务分组体验（收起时，有任务运行状态；展开时，可点左侧边收起）
* 细节优化

### v2026.7.11

* 添加 soloncode web mcp json 字符串导入方式
* 添加 soloncode web 文件详情支持 md 视图模式和全屏模式
* 添加 soloncode web 流式消息分组：思考与工具分组，子代理任务分组
* 添加 soloncode web 输入面板技能搜索
* 细节优化

### v2026.7.9

* 添加 soloncode web 挂载文件监听，实时通知文件变化
* 添加 soloncode web 对话分叉（复制）功能
* 优化 soloncode web 消息渲染，避免 html 输出破坏界面
* 调整 soloncode web 上传文件统一放到 ".uploads" 目录下
* 细节优化

### v2026.7.8

* 添加 soloncode web 多工作区支持（基于文件类型的挂载，实现自然的跨区协同工作）
* 细节优化

### v2026.7.7

* 添加 soloncode web 对话消息删除功能
* 优化 soloncode 上下文压缩算法
* 优化 soloncode hitl 实现
* 优化 soloncode permission 实现
* 优化 soloncode web 跨域处理
* 优化 soloncode web 附件显示
* 细节优化

### v2026.7.3

* 修复 soloncode web mcp 不能检测的问题
* 修复 soloncode 安装通过 Invoke-Expression 绕过执行策略以解决 PowerShell 脚本禁止运行错误

### v2026.7.1

* 添加 soloncode web 设置/供应商 模型“全选”“反选”
* 优化 soloncode web md 链接渲染改为新窗口打开
* 优化 soloncode web 适配studio，优化超链接跳转机制
* 细节优化

### v2026.6.28

* 添加 soloncode web clear 命令执行后的前端清理
* 优化 soloncode web 设置/供应商 同步细节
* 优化 soloncode web 设置/日志选择、接口规范选择器的表单样式
* 优化 soloncode serve 启动时打印
* 细节优化

### v2026.6.27

* 优化 soloncode web 钉钉与微信绑定
* 优化 soloncode web mcp 编辑提示
* 优化 soloncode web 循环任务编辑提示
* 细节优化

### v2026.6.26

* 添加 soloncode web 用户消息来源显示（飞书、Web）
* 优化 soloncode web 钉钉推送标题显示
* 优化 soloncode web 模型选择框架
* 修复 soloncode web 重启后钉钉不能直接收消息的问题
* 细节优化

### v2026.6.25

* 添加 soloncode web 设置/通用/日志保存
* 添加 soloncode web 飞书扫码绑定
* 添加 soloncode web 钉钉扫码绑定
* 优化 soloncode loop goal 完成识别（改为 tool 单一机制，之前还有消息标识）
* 优化 soloncode loop goal 移除 maxIterations 限制（严格使用预算机制）
* 修复 soloncode web 添加供应商时，没有同步输入面板的模型选择
* 修复 soloncode web 附件显示不正常的问题
* 细节优化

### v2026.6.24

* 新增 soloncode /interpret 命令（支持跨会话中断）
* 添加 soloncode /continue 命令 sessionId 参数支持（支持跨会话继续）
* 添加 soloncode StopLoopInterceptor 拦截器（A->A->A 或 A->B->A->B ...频繁做相同的事）
* 添加 soloncode web 输入面板的模型选择添加搜索功能
* 添加 soloncode web 对话消息 mermaid 渲染支持
* 添加 soloncode web WWW-Authenticate 认证
* 添加 soloncode web 技能市场重新安装支持（达到更新升级效果）
* 优化 soloncode WebGate 允许中断命令通过忙碌检查
* 优化 soloncode web 面板拖拽性能；延迟消息流代码高亮；为滚动区域和面板添加contain布局
* 优化 soloncode web 任务面板数据显示
* 优化 soloncode web mac 组合输入法的兼容性
* 优化 soloncode 上下文压缩算法
* 重构 soloncode loop goal 实现
* 细节优化

### v2026.6.21

* 修复 soloncode web 设置/默认模型后没有马上生效的问题
* 添加 soloncode web 设置/供应商管理面板
* 添加 soloncode anthropic 上下文缓存显示支持
* 优化 soloncode web 对话切换性能
* 优化 soloncode web 关闭浏览器密码填充提示
* 细节优化

### v2026.6.20

* 添加 soloncode web 设置 mcp 导入功能
* 添加 soloncode web 设置 供应商功能
* 优化 soloncode web 右侧面板的 emoji 图标改为 svg 图标（跨系统更稳定）
* 优化 soloncode edit 工具匹配算法（同行号可以乎略缩进）
* 细节优化

### v2026.6.18

* 添加 soloncode web 设置/通用/子代理开发
* 添加 soloncode web 设置/工具权限
* 添加 soloncode 命令 `/rerun`
* 优化 soloncode 心智记忆处理
* 优化 soloncode 任务闭合管理
* 优化 soloncode 代码环境版本识别
* 调整 soloncode `/resume` 命令更名为 `/continue`
* 修复 soloncode `/loop goal` 可能重复执行、不能停止等问题
* 细节优化


### v2026.6.17

* 修复 soloncode 安装时，会清掉 `~/.soloncode/skills/` 技能的问题
* 添加 soloncode `/resume` 命令实现，可恢复任何任务（手动中断，异常结束）
* 添加 soloncode web 对话的最后一条消息：重新运行、继续运行按钮
* 细节优化

### v2026.6.16

* 添加 soloncode bash 输出大小限制机制
* 添加 soloncode web 界面效果设置块（支持工具显示展开或收起）
* 添加 soloncode loop 立好执行机制
* 优化 soloncode 上下文压缩算法
* 优化 soloncode edit 匹配算法
* 优化 soloncode web tool 调用显示效果
* 优化 soloncode web edit（git diff） 和 bash（terminal） 显示效果
* 优化 soloncode web 消息列表的复制按钮效果
* 调整 soloncode loop 机制
* 细节优化

### v2026.6.15

* 添加 soloncode web edit 工具（gitdiff 显示）
* 添加 soloncode web write 工具语法亮显显示
* 调整 soloncode loop 任务列表与编辑简化
* 修复 soloncode web 左侧面板 todo 进度（非当前对话）不更新的问题
* 细节优化

### v2026.6.14

* 调整 soloncode 向去 config.yml 过度（当产生 setting.json 后移除 config.yml）
* 修复 soloncode web 新对话发送 command 对话记录没名字的问题
* 修复 soloncode loop maker/checker 模式下无法停止的问题
* 细节优化

### v2026.6.13

* 添加 soloncode web 左侧面板拖动大小的功能（同时取消展开与收起的动画）
* 添加 soloncode loop goal 模式支持
* 优化 soloncode web loop 管理面板
* 修复 soloncode 在用户根目录启动时，配置错乱问题
* 修复 soloncode web 默认模型禁用后，对话列表没有更新的问题
* 细节优化

### v2026.6.12

* 新增 soloncode Loop Engineering 概念支持
* 添加 soloncode web loop 管理面板
* 优化 soloncode web highlight.js 由 cdn 引用，改为本地引用（快多了）
* 优化 soloncode 启动时文件发现扫描改为异步（快多了）
* 细节优化

### v2026.6.11

* 修复 soloncode web 发送消息时，格式被清的问题
* 修复 soloncode web 复制“历史消息”时，格式被清的问题
* 修复 soloncode web 历史记录选对时，格式被清的问题
* 细节优化


### v2026.6.10

* 添加 soloncode web 任务面板（待办事清单）
* 添加 soloncode web 上下文使用情况实时展示
* 添加 soloncode web 大语言模型默认设置
* 添加 soloncode 消盒模式系统内核级支持
* 优化 soloncode ConfigTalent 引导词和参数校验
* 优化 soloncode 上下文压缩算法（增加 tool 计数）
* 细节优化


### v2026.6.9

* 优化 soloncode web json 输出时间段格式
* 优化 soloncode 沙盒模式（减少误伤）
* 修复 soloncode web 设置/大模型检测失败的问题（有些模型需要有 user-agent）
* 修复 soloncode 首次自动添加 npx mcp 后，工具加载失败的问题（超时了）
* 细节优化

### v2026.6.8

* 新增 soloncode 通过提示词自动添加 config 的支持
* 优化 soloncode web 设置体验细节
* 重构 soloncode 沙盒模式
* 修复 soloncode 因 mcp, openapi 配置错误而无法启动的问题
* 细节优化

### v2026.6.6

* 添加 soloncode web 文件树 tooltip
* 优化 soloncode web 设置添加模型时，对话框架模型同步刷新
* 优化 soloncode web 设置作用域选择框样式
* 优化 soloncode web 设置 LSP 样式
* 优化 soloncode web 设置 挂截 样式
* 优化 soloncode OpenAI Responses 接口兼容性
* 优化 soloncode 压缩算法
* 细节优化

### v2026.6.5

* 添加 soloncode web 专门的 trace 显示块
* 添加 soloncode web lsp 管理能力
* 添加 soloncode web 更多通用设置
* 添加 soloncode web 设置 “作用域” 权念（有效结合，全局设置和工作区设置）
* 优化 soloncode web 代码语法高亮看不清的问题（改成了浅底色）
* 优化 soloncode web 挂载点编辑逻辑
* 修复 soloncode web 历史对话里没有代码语法高亮的问题
* 修复 soloncode web 模型列表为空时仍尝试获取选中模型导致的逻辑问题
* 细节优化

### v2026.6.3

* 添加 soloncode web 通用设置“重试策略”功能
* 添加 soloncode web 技能市场“安装到”功能（可选择技能池）
* 添加 soloncode web 技能市场点击查看详情的功能
* 添加 soloncode web 挂载点击内容查看目录的功能
* 添加 soloncode web 挂载启用开关
* 添加 soloncode mcp 服务器权限控制（禁用工具）
* 添加 soloncode openapi 服务器权限控制（禁用工具）
* 优化 soloncode mcp 协议兼容性（兼容更多非规范协议）
* 优化 soloncode 上下文压缩算法
* 细节优化

### v2026.5.31

* 添加 soloncode web 挂载池管理
* 添加 soloncode web 技能市场安装到（挂载池）选择功能
* 优化 soloncode web 设置面板样式
* 调整 soloncode 技能标识由 aliasPath 统一改为 name，并优化技能池加载逻辑及代码格式
* 修复 soloncode 压缩后可能会引起 ToolMessage 无法对齐的问题
* 细节优化

### v2026.5.30

* 添加 soloncode web 对话 “历史” 功能（复用，定位）
* 添加 soloncode web 审查 “生成摘要” 功能
* 添加 soloncode web 设置/大语言模型 配置功能
* 添加 soloncode web 设置/技能市场 功能（查找、安装）
* 添加 soloncode web 设置/MCP 服务器 配置功能
* 添加 soloncode web 设置/OpenApi 服务器 配置功能
* 细节优化

### v2026.5.26

* 优化 soloncode ActionTask 增加原子性（避免单工具失败时，影响整个工作记忆）
* 优化 soloncode skill 提示加去重处理
* 细节优化

### v2026.5.22

* 优化 soloncode mcp 兼容性（有些 mcp server 不完全按 mcp 规范来）
* 升级 mcp sdk 到 v1.1.3

### v2026.5.21

* 添加 soloncode web 文件查看与复制功能
* 添加 soloncode web 文件搜索功能
* 添加 soloncode web 右侧面板的拖动功能
* 添加 soloncode web 技能提示
* 添加 soloncode cli 技能提示

### v2026.5.20

* 添加 soloncode web 文件树功能（方便知道有哪些文件）
* 添加 soloncode web git diff 功能

### v2026.5.19

* 优化 soloncode 压缩时机和压缩算法
* 优化 soloncode edit 组合权限控制
* 细节优化


### v2026.5.15

* 修复 soloncode llm 返空重试的可能卡死问题
* 细节优化

### v2026.5.13

* 修复 soloncode WebfetchTool 超时失效造成卡死的问题
* 细节优化

### v2026.5.12

* 优化 soloncode web 飞书绑定
* 优化 soloncode web 钉钉绑定
* 优化 soloncode ReActAgent 架构（由计算图改为更简单的 while）
* 细节优化

### v2026.5.11

* 新增 soloncode web 飞书链接
* 新增 soloncode web 钉钉链接
* 添加 soloncode 时间显示
* 优化 soloncode web 微信链接体验
* 修复 soloncode web loop 任务失效的问题（只运行了一次）
* 细节优化

### v2026.5.9

* 添加 soloncode `/rewind` 命令（对话回退）
* 添加 soloncode web （输入框空时）上下键选历史任务功能
* 添加 soloncode web 微信通道命令支持
* 添加 soloncode web icon
* 调整 soloncode 心智记忆改为 md 文件保存（之前的会失效）
* 调整 soloncode web 改用 websocket 统一输出
* 修复 soloncode web `/loop` 任务没有用会话选中模型的问题
* 细节优化

### v2026.5.6

* 新增 soloncode web 微信接入
* 添加 soloncode `/loop` cron 表达式支持
* 优化 soloncode acp 输出

```
/loop cron:'0 */5 * * * ? *' check status
```

### v2026.5.5

* 优化 soloncode 启动打印（非 cli 模式，改用 err 通道打印）
* acp-sdk 升为 0.11.0

### v2026.5.4

* 优化 soloncode cli 思考转为灰色
* 优化 soloncode web 取消 thymeleaf 依赖包（缩减 2.5Mb）
* 修复 soloncode mac 安装时，会不断添加新的环境配置记录
* 修复 soloncode 执行恢复命令会出错的问题（v2026.5.3 时出现）

### v2026.5.3

* 添加 soloncode `@agent` 功能

### v2026.5.2

* 优化 soloncode 内置 skill.sh 的 find-skills 专家技能（可以自然语言查找 skill 和安装 skill。先查找再安装）
* 优化 soloncode web 附件上传功能（原附件分为：普通文件，多模态图片文件）
* 优化 soloncode web 语音输入体验，改成微信风格（按住说话，松开结束）
* 优化 soloncode 大模型兼容性（原上下文摘要由系统消息，改为用户消息）
* 调整 soloncode cli 取消回车中断（容易误输）


### v2026.5.1

* 添加 soloncode 心智记忆功能（越用越聪明）

### v2026.4.30

* 新增 soloncode `/loop` 命令支持
* 优化 soloncode `code` skill （增加更多编程语言支持）
* 优化 soloncode 可能意外退出的提示输出

### v2026.4.29

* 添加 soloncode openai baseUrl 配置支持（其它的仍要配置全地址）
* 添加 soloncode commands 命令支持
* 添加 soloncode web 会话缩进支持

### v2026.4.28

* 优化 soloncode web tool-call 打印
* 优化 soloncode cli 安全引导词
* 修复 soloncode 多模态格式拼接错误问题

### v2026.4.27

* 添加 soloncode userAgent 缺省配置（不需要每个 llm 都配置了）
* 优化 soloncode deepseek-v4 适配

### v2026.4.26

* 新增 soloncode web 附件上传功能
* 修复 sololcode 没有加载工作区的 skills 问题（25 引起的）

### v2026.4.25

* 新增 soloncode web 交互界面多模型选择功能
* 新增 soloncode cli 交互界面多模型选择功能

### v2026.4.24

* 新增 soloncode 扩展机制（支持手动配置，与自动装配）
* 其它细节优化

### v2026.4.22

* 新增 soloncode lsp 功能
* 添加 soloncode agentPools（子代理池） 配置支持
* 添加 soloncode chatModel.internalStream 添加流接收超时处理（避免因 llm 服务原因一直卡着）
* 优化 soloncode ExpertSkill 引导词

### v2026.4.20

* 新增 soloncode web 交互模式
* 优化 soloncode-cli 启动时打印主代理模型
* 添加 soloncode 重试次数配置支持
* 添加 新指令 `soloncode web`（默认端口） `soloncode web 1212`（指定端口）
* 调整 soloncode 取消 isCliEnabled, isWebEnabled, isWsEnabled, isAcpEnabled 配置。统一由命令控制：`soloncode server`（启动后端服务，cli 会自动关闭）, 统一由命令控制：`soloncode web`（启动 web 服务）, `soloncode acp`（启动 acp 服务）
* 调整 soloncode-web 合并到 soloncode-cli （作为一个发布包发布）

### v2026.4.18

* 优化 soloncode-cli anthropic, openai-response 方言的异常兼容处理
* 优化 solon-development-skill

### v2026.4.16

* 修复 soloncode-cli 因 snackjson 自动解包引起的部分 llm 不兼容问题

### v2026.4.15

* 优化 soloncode-cli chunk 的打印，不再需要 isNormal 判断了（内部溶进了 ReasonChunk）
* 修复 soloncode-cli 在某些 llm 工具调用时会失败的问题（v2026.4.14 引起的）

### v2026.4.14

* 添加 soloncode-cli 更新检测与提示
* 优化 soloncode-cli agent 日志打印级别
* 修复 soloncode-cli 在 window git bash 环境下 backspace 删除输入文字乱的问题
* 修复 soloncode-cli 因 llm 参数格式问题造成 multitask 工具失败的问题（加了自动修正）
* 其它细节优化

### v2026.4.11

* 添加 soloncode-core subagent 切换模型的能力; 
* 添加 soloncode-core models 配置属性（用于替代 chatModel 单配置）;
* 优化 soloncode-core model 重试条件（改用新的空判断）
* 优化 soloncode-cli ws 通道的输出打印
* 调整 soloncode-core CLAUDE.md 更名为 CODE.md（内部自动生成）
* 调整 soloncode-core restApis 更名为 apiServers；取消 chatModel（由 models 替代）
* 修复 soloncode-core CodeSearchTool 失效的问题（mcp.exa.ai 变了地址）

### v2026.4.6

* 添加 `soloncode --session=test` 指令（启动时指定默认会话id）
* 添加 `soloncode serve` 指令或 `soloncode serve -server.port=4808` 启动无界面服务（作为 http 和 ws 服务）
* 优化 `soloncode-cli` websocket 的消息处理
* 调整 `soloncode-desktop` 更名为 `soloncode-ide`
* 完成 `soloncode-ide` 的上下文功能，通过文件树双击附加上下文
* 取消 `soloncode-ide` 输入框的“#”（由双击取代）和“@”功能（通过自然语言按需调用）
* 取消 `soloncode-ide` 底部栏的 llm 名字显示（由对话框的显示替代）
* 调整 `soloncode` http 端口默认改为：4808（之前是 8080）

### v2026.4.5

* 添加 soloncode-cli pid 打印
* 添加 soloncode-cli skillhub 自动索引
* 优化 soloncode-cli edit 失败时的提示细节
* 优化 java21+ 环境，去除启动时的 System.load() 警告
* 调整 soloncode-cli 日志输出位置到 `.soloncode` 下面（这样，不会产生多余的目录）
* 调整 soloncode-cli TODO 机制，主代理用文件模式（避免开发时冲突，或产生文件太多），次代理用内存模式。次代理定位偏临时性
* 调整 soloncode-core CLAUDE.md 文件位置到 `.soloncode` 下面（这样，不会产生多余的文件）
* 调整 soloncode-core config.yml 和 AGENTS.md 安装位置（从 bin 移到上一级）//与工作区位置相同

### v2026.4.1

* 完成 soloncode-cli “系统命令”化改造（重要）
* 添加 soloncode-code AgentRuntime.createSubagent 方法
* 添加 soloncode-cli `soloncode run xxx` 脚本命令运行支持
* 优化 soloncode-code cwd 动态传递
* 优化 soloncode-code 引入工具网关，解决 mcp 过多时的问题
* 优化 soloncode-web ReActChunk 输出(token 与 sec)
* 调整 soloncode-core 进一步简化代码（合并一部分类）
* 调整 soloncode-cli 取消 init 初始化命令（改为自动了）
* 调整 soloncode-cli 默认会话改为 'default'
* 调整 `solon.code.cli` 配置节，更名为 `soloncode`
* 修复 soloncode-cli 缩放窗口时，User 提示词会多次渲染的问题

### v2026.3.26

* 添加 工作区 skills 目录自动索引
* 优化 explore.md 和 TaskSkill
* 优化 cli 打印添加执行秒数（方便看）
* 移除 ApplyPatchTool，LuceneSkill （减少工具上下文，工件包缩小为：27MB）
* 调整 子代理模式改为弱模式（不再强模式使用，否则会让简单的体务变复杂）
* 调整 子代理增加 code skill 支持

### v2026.3.23

* 优化 子代理模式相关细节（子代理模式下，只做计划与调度）
* 优化 项目结构，成熟的技能转为 `solon-ai-skill-*`
* 优化 上下文摘要压缩处理
* 添加 恢复命令（恢复这前的快照并继续执行）
* 添加 并行子代理支持
* 调整 取消 browser 插件（包可以小100多m，以小优先）
* 调整 取消 agent-team 代码实现，改由自然语言驱动 agent-team（以小优先）
* 调整 general-purpose 更名为 general
* 修复 Windows 下创建中文文件，文件夹及执行中文命令 bat 的乱码问题

### v0.0.23

* 添加 TeamAgent 支持

### v0.0.22

* 添加 KeyInfoExtractionStrategy 处理
* 添加 summaryWindowToken 配置
* 优化 TaskSkill 子代理引导指令

### v0.0.21

* 优化 浏览器能力（不需要下载了，改用系统浏览器的能力）

### v0.0.20

* 添加 子智能体（子代理）流式输出
* 添加 BrowserSkill（浏览器能力。支持通过浏览器测试，或者淘宝买东西）

### v0.0.19

* 添加 沙盒模式对 `~/` （用户根目录）的支持，有些 skill 会要求安装在用户目录下
* 添加 子智能体模式支持（默认启用，可通过配置关闭）

### v0.0.18

* 添加 anthropic 接口兼容支持
* 优化 与 api.minimax.io 平台接口的兼容性

### v0.0.17

* 添加 summaryWindowSize 摘要窗口大小（即，工作上下文压缩时保留几条消息），一般 12 或 15（更吃 token，但保留更多最近交互）
* 添加 sandboxMode 配置。`:true`（沙盒模式，只能访问工作区内的相对路径）, `:false`（开放模式，支持工作区外的绝对路径）
* 添加 thinkPrinted 配置（关闭界面更清爽）
* 优化 CodeSkill 增加三级扫描（之前为二级）

### v0.0.16

* 添加 自动加载工作区下的 `.opencode/skills` 作为 `@opencode_skills` 只读池
* 添加 自动加载工作区下的 `.claude/skills` 作为 `@claude_skills` 只读池
* 优化 TerminalSkill 预置环境变量 `$PYTHON`，`$NODE`
* 优化 TerminalSkill bash 添加超时控制（由 llm 控制），之前只能默认（造成有些脚本执行超时）
* 优化 ExpertSkill skillread 时添加文件在`沙盒`内的别名，并引导使用沙盒别名

### v0.0.15

* 添加 skillPools 配置替代 mountPool 配置（仍可用）
* 添加 TodoSkill（独立出来）
* 添加 AGENTS.md 配置支持
* 优化 CliSkill 拆分为：TerminalSkill + ExpertSkill
* 优化 简化系统提示词，拆散到各工具里
* 调整 工件包 `SolonCodeCLI.jar` 改为 `soloncode-cli.jar`
* 调整 系统目录 `.system` 改为 `.soloncode`（后者更有标识性）
* 调整 配置文件 `cli.yml` 改为 `config.yml`（后都更通用）
* 调整 配置项 `config/nickname` 取消（由 AGENTS.md 替代，更自由全面）
* 调整 配置项 `config/instruction` 取消（由 AGENTS.md 替代，更自由全面）


关于 `AGENTS.md` 的存放位置：

* 放在工作区根目录下，表示工作区内有效
* 放在程序目录下，表示默认（工作区内没有时，会被启用）

关于 `.soloncode` 目录：

* 智能体启动后，工作区根目录会自动创建 `.soloncode` 目录（也可以提前创建）
* `.soloncode/sessoins` 存放会话记录（自动）
* `.soloncode/skills` 存放工作区内技能（手动），技能可以放在此处，也可以外部挂载
* `.soloncode/agents` 预留

### v0.0.14

* 添加 mcpServers 配置支持（支持 mcp 配置）
* 添加 apply_patch 内置工具（支持批量操作文件），替代 diff 工具
* 添加 cli.yaml userAgent 默认配置（用于支持阿里云的 coding plan，它需要 UA） 
* 优化 ssl 处理（方便支持任意证书）
* 优化 codesearch 工具描述（强调是远程查询，避免 llm 错用）
* 优化 init 提示词
* 优化 简化系统提示词
* 优化 取消 ReActAgent 自带的计划模式，改用 TODO.md 纯文件模式（可简化系统提示词）

### v0.0.13

* 添加 codesearch 内置工具
* 添加 websearch 内置工具
* 添加 webfetch 内置工具
* 优化 systemPrompt 引导约束
* 优化 summarizationInterceptor 增加策略机制并内置4个策略
* 修复 ChatModel.stream 过程异常时会破坏流响应的问题
* 修复 ReActAgent.ReasonTask.callWithRetry 网络异常时会中断工作流的问题
* 修复 ReActAgent.stream 流式请求时，可能无法记忆结果内容的问题

### v0.0.12

* 优化 命名（方便画图）
* 修复 HITL 可能会出现2次确认界面的问题

### v0.0.11

* 优化 instruction 机制，开放用户可配置定制