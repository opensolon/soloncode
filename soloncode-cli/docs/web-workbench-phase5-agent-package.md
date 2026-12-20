# 阶段五：智能体打包导入导出

> 状态：暂缓（2026-12-20 复盘后决定，见 [web-workbench-roadmap.md](web-workbench-roadmap.md) 第 3 节；本期只做其中的缺陷修复部分）
> 总览：[web-workbench-roadmap.md](web-workbench-roadmap.md)

## 1. 目标

WorkBuddy 的「专家」= 能力 + 经验，可以由企业上传岗位说明与知识库构建、在项目空间内共享。soloncode 对应的东西是「智能体」：一个 `.md` 文件已经包含提示词、模型、推理强度、工具、声明的技能与连接器。缺的是把它连同依赖一起分享出去、在别处一键装上。

本阶段只做打包与导入导出，**不改「智能体」称谓**（改称「专家」尚未决定）。

验收标准：

1. 在智能体管理页可以把单个智能体导出为一个 zip 包，可选择是否把它声明的技能一起打进去。
2. 在另一台机器（或另一个工作区）导入该包：先预览（冲突、缺失的技能、需要填写的连接器密钥），确认后写入用户级或工作区级。
3. 导入后智能体立即可用，声明的技能/连接器要么已装好，要么在表单中以失效项（划线）显示，提示用户补齐。
4. 聊天中模型生成的包可以一键安装（同皮肤的做法）。

## 2. 现状（依据）

- 智能体文件：用户级 `~/.soloncode/agents/*.md`、工作区级 `.soloncode/agents/*.md`；文件名等于 name，name 正则 `^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$`，单文件 512KB 上限（`AgentSettingsController.java:48,54,685,701-707`）。front matter 字段见 `AgentDefinition.java:218-263`。
- 管理接口有 list / get / add（支持 sourceName 复制）/ update / remove / toggle / hide / refresh（`AgentSettingsController.java:62-281`），**没有单个导入导出**；`management-agents.js` 也没有对应按钮。
- 技能与连接器只按名字引用；保存时只做格式校验，失效项由引擎运行时剔除，表单里划线保留（既有定论）。
- 可复用的打包设施：
  - `ProfileService`：整包备份，有 manifest + `SCHEMA_VERSION`、`__MASKED__` 密钥占位、上传 64MB 与解压 256MB 上限（`ProfileService.java:63-97`），导入为整目录覆盖。脱敏字段只覆盖 `apiKey` 等少数键，**不含 MCP 的 env / headers**。
  - `SkinService.installZip / exportZip`（`SkinService.java:152-276`）：单项包的安装导出、根目录识别、防穿越、临时目录清理；`/web/settings/skins/install` 支持上传与「工作区相对路径」两种来源（`WebSettingsController.java:875-940`），用于聊天里一键安装。
  - 技能市场 `SkillMarket.install(slug, dir)`；三个市场实现各自私有一份解压代码（Modelscope / Skillhub / Clawhub）。
  - MCP：`/web/settings/mcp/servers/add`、`/web/settings/mcp/import/parse/string`。

## 3. 设计

### 3.1 包格式

文件名 `<name>.agent.zip`：

```
manifest.json
agent.md                     # 原样的智能体文件
skills/<skillName>/**        # 可选：内嵌的技能目录
mcp/servers.json             # 可选：声明的连接器配置（密钥脱敏）
README.md                    # 可选：给人看的说明
```

`manifest.json`：

```json
{
  "schemaVersion": 1,
  "type": "agent",
  "name": "weekly-report",
  "exportedAt": "2026-12-20T10:00:00Z",
  "exportedBy": "soloncode <version>",
  "skills": [
    {"name": "office", "bundled": true},
    {"name": "summarize", "bundled": false, "market": "skillhub", "slug": "summarize"}
  ],
  "mcpServers": [
    {"name": "tencent-docs", "bundled": true, "secrets": ["env.TOKEN"]}
  ]
}
```

- 技能可以内嵌，也可以只记来源（market + slug），导入时从市场安装。来源信息从技能目录内的元数据读取，读不到就只能内嵌或留空。
- 连接器配置中 `env`、`headers` 下的所有值以及 `apiKey` 类字段一律替换为 `__MASKED__`，并在 `secrets` 中列出路径，导入时要求填写。

### 3.2 后端

新增 `AgentPackageService`（api.web.service 包），提取 `SkinService` 与 `ProfileService` 里的 zip 安全读写为公共工具类 `ZipSafety`（上限、防穿越、防符号链接、临时目录清理），本阶段只让新服务使用，旧代码不强制迁移。

接口（放 `AgentSettingsController`）：

```
GET  /web/settings/agents/export?name=&scope=&bundleSkills=true|false
     → application/zip 附件
POST /web/settings/agents/import/parse      (multipart file，或 file=工作区相对路径)
     → {token, manifest, agent:{name, description, model, modelAvailable},
        conflict:{exists, scope}, skills:[{name, status: bundled|installed|market|missing}],
        mcpServers:[{name, status: new|exists, command, secrets:[...] }]}
POST /web/settings/agents/import/commit
     {token, scope: user|workspace, rename?, installSkills:[...], mcp:[{name, action: add|skip, secrets:{...}}]}
```

- parse 把包解到临时目录并返回 token（10 分钟过期），commit 时只认 token，不重新上传。
- 写入：智能体经现有 `buildMarkdown / parseAndValidate` 校验后写入目标目录；冲突时按 `rename` 改名，否则拒绝。
- 技能：bundled 的拷到目标 scope 的 skills 目录（同名已存在则跳过并提示）；market 的调用对应 `SkillMarket.install`。
- 连接器：`action=add` 时走现有 `servers/add` 逻辑写入；`skip` 则保持智能体里的名字引用（显示为失效项）。
- 完成后刷新智能体、技能、MCP 挂载。

### 3.3 前端

- `management-agents.js`：列表每项增加「导出」；页头增加「导入」。导出弹出一个选项：「同时打包声明的技能」（默认勾选）。
- 导入对话框分三段展示 parse 结果：智能体（名称、描述、模型是否可用、冲突与改名输入）、技能（逐项状态与「安装」勾选）、连接器（逐项显示将执行的命令或 URL、密钥输入框、添加/跳过）。状态用文字，不用符号。
- 聊天一键安装：工具结果或回答中出现 `*.agent.zip` 的工作区路径时，提供「安装为智能体」按钮，调用 `import/parse?file=`，再打开同一个导入对话框。具体识别方式参照皮肤包的现有做法。

### 3.4 可选：生成包的技能

参考 `soloncode-skin-skill`，新增一个指导模型生成智能体包的技能（说明格式、manifest、如何引用技能）。是否需要待决策。

## 4. 实施步骤

1. `ZipSafety` 抽取 + `AgentPackageService` 导出；单测：脱敏覆盖 env/headers、内嵌技能、manifest 字段。
2. parse / commit；单测：zip 炸弹、路径穿越、符号链接、name 非法、冲突改名、token 过期、技能三种来源、连接器跳过与添加。
3. 前端导出、导入对话框、聊天一键安装；i18n（22 语言）。
4. 端到端实测：A 工作区导出 → B 工作区导入 → 新会话选中该智能体，声明的技能与连接器生效（工具栏显示锁定选中项）。

## 5. 风险

- 安全：导入连接器等于导入可执行命令（stdio 型 MCP 会在本机启动进程）。导入对话框必须完整显示命令与参数，默认不勾选添加；技能目录里也可能带脚本，同样需要提示来源。
- 团队模式：导入写入用户级目录与 settings.json，按团队模式现有边界处理（实施前确认边界实现位置）；工作区级导入只写当前工作区。
- 引用漂移：只记 market + slug 的技能，市场版本变化后行为可能不同；manifest 暂不记版本，后续需要再加。

## 6. 待决策

1. 导出时技能默认内嵌还是默认只记来源。建议默认内嵌（离线可用、行为确定）。
2. 团队模式下普通成员能否导入带 stdio 连接器的包。建议仅管理员可添加连接器，普通成员只能导入智能体与技能。
3. 是否做「生成智能体包」的技能（3.4）。
4. 将来是否做「智能体市场」（从 URL 导入、浏览列表）。本阶段不做 URL 导入。
5. 「智能体」是否改称「专家」——仍未决定，本阶段不涉及。
