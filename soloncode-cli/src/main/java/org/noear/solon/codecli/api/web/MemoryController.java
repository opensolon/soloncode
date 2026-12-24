/*
 * Copyright 2017-2026 noear.org and authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.noear.solon.codecli.api.web;

import org.noear.solon.Solon;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.harness.extension.memory.MemoryExtension;
import org.noear.solon.ai.harness.extension.memory.MemoryIndex;
import org.noear.solon.ai.harness.extension.memory.MemoryManifestEntry;
import org.noear.solon.ai.harness.extension.memory.MemoryScope;
import org.noear.solon.ai.mount.source.MountEntry;
import org.noear.solon.ai.mount.source.MountSource;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Param;
import org.noear.solon.codecli.workspace.WorkspaceContext;
import org.noear.solon.codecli.workspace.WorkspaceManager;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.handle.Result;
import org.noear.solon.core.util.Assert;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 心智记忆管理控制器 —— 为 Web UI 的「心智记忆」面板提供增删改查。
 *
 * <p>记忆是挂载来源上的 md 文件（每条一个文件，另有一份 {@code MEMORY.md} 索引），本控制器直接读写记忆扩展的来源，
 * 与模型用文件工具（{@code @workspace-memory} / {@code @user-memory}）看到的是同一份数据；改动后通知引擎，运行中的会话下一步收到索引更新。</p>
 *
 * <p>条目标识为 {@code <scope>:<path>}，scope 为 {@code workspace}（本项目）或 {@code user}（跨项目）。</p>
 *
 * <p>索引 {@code MEMORY.md} 由模型维护（与 ZCode 一致），面板不直接编辑或删除它：增删改记忆时只跟着改对应那一行，
 * 列表里给出与模型看到的一致的对账状态，需要时用 {@code reindex} 增量修复（不整份重生成，模型写的行原样保留）。</p>
 *
 * @author noear
 * @since 4.0.0
 */
public class MemoryController {
    private static final Logger LOG = LoggerFactory.getLogger(MemoryController.class);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    static final String SCOPE_WORKSPACE = "workspace";
    static final String SCOPE_USER = "user";

    private final HarnessEngine engine;

    public MemoryController(HarnessEngine engine) {
        this.engine = engine;
    }

    /**
     * 动态解析当前请求所属工作区的引擎（多工作区下构造注入的 engine 恒为默认工作区）。
     */
    private HarnessEngine currentEngine() {
        Context ctx = Context.current();
        WorkspaceContext wctx = null;
        if (ctx != null) {
            wctx = ctx.attr("WORKSPACE_CTX");
        }
        if (wctx == null && Solon.app() != null) {
            WorkspaceManager manager = Solon.context().getBean(WorkspaceManager.class);
            if (manager != null) {
                wctx = manager.getOrCreate(null);
            }
        }
        return wctx != null ? wctx.getEngine() : engine;
    }

    static MemoryScope scopeOf(String scope) {
        return SCOPE_USER.equals(scope) ? MemoryScope.USER : MemoryScope.WORKSPACE;
    }

    static String scopeName(MemoryScope scope) {
        return scope == MemoryScope.USER ? SCOPE_USER : SCOPE_WORKSPACE;
    }

    /** 条目标识 → [scope, path]；格式不对返回 null */
    static String[] parseKey(String key) {
        if (key == null) {
            return null;
        }
        int i = key.indexOf(':');
        if (i <= 0 || i == key.length() - 1) {
            return null;
        }
        return new String[]{key.substring(0, i), key.substring(i + 1)};
    }

    /** 来源内路径只认根目录下的 md 文件（不含子目录、隐藏文件与越界） */
    static boolean isValidPath(String path) {
        return path != null && path.endsWith(".md") && path.length() > 3 && path.contains("/") == false
                && path.contains("\\") == false && path.startsWith(".") == false;
    }

    /** 新建时由名字生成文件名（保留字母数字、中日韩文字、点、下划线、短横线） */
    static String fileNameOf(String name) {
        String n = name.trim();
        if (n.endsWith(".md")) {
            n = n.substring(0, n.length() - 3);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '-' || c == '_' || c == '.') {
                sb.append(c);
            } else if (sb.length() > 0 && sb.charAt(sb.length() - 1) != '-') {
                sb.append('-');
            }
        }
        String s = sb.toString();
        while (s.startsWith(".") || s.startsWith("-")) {
            s = s.substring(1);
        }
        while (s.endsWith("-") || s.endsWith(".")) {
            s = s.substring(0, s.length() - 1);
        }
        return s.isEmpty() ? null : s + ".md";
    }

    private static Map<String, Object> item(MemoryScope scope, String path, String name, String description, String type, Instant time) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", scopeName(scope) + ":" + path);
        m.put("scope", scopeName(scope));
        m.put("path", path);
        m.put("name", name);
        m.put("description", description == null ? "" : description);
        m.put("type", type == null ? "" : type);
        m.put("time", time == null ? "" : TIME.format(time));
        return m;
    }

    /**
     * 列表：按作用域分组（工作区在前、用户在后；只含已启用的作用域）
     *
     * <pre>{
     *   enabled: 记忆扩展是否装配且启用（否则 groups 为空，面板显示未启用提示）,
     *   groups: [{
     *     scope, count（记忆条数，不含索引）,
     *     index: { key, path, exists, lines, time, truncated, maxLines, maxChars,
     *              orphans:[{path,name,description}], orphanTotal, missing:[path] },
     *     items: [{ key, scope, path, name, description, type, time }]（按修改时间倒序）
     *   }]
     * }</pre>
     *
     * <p>索引的对账字段与模型看到的一致（来自 {@link MemoryExtension#loadIndex}）：没写进索引的文件、索引指向但已不存在的文件、超出上限被截断。</p>
     */
    @Mapping("/web/chat/memory/list")
    public Result<Map<String, Object>> list() {
        MemoryExtension memory = memoryOf(currentEngine());
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> groups = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        boolean enabled = memory != null && memory.isEnabled();
        out.put("enabled", enabled);
        out.put("groups", groups);
        out.put("warnings", warnings);
        // 未装配记忆扩展时没有来源可读；已装配但运行时禁用时仍允许管理面板查看/维护磁盘记忆。
        if (memory == null) {
            return Result.succeed(out);
        }
        for (MemoryScope scope : DISPLAY_ORDER) {
            try {
                MountSource source = memory.getSource(scope);
                if (source == null) {
                    continue;
                }
                List<Map<String, Object>> items = new ArrayList<>();
                for (MemoryManifestEntry e : memory.scanManifest(scope)) {
                    if (e.getPath().contains("/") == false) {
                        items.add(item(scope, e.getPath(), e.getName(), e.getDescription(), e.getType(), e.getLastModified()));
                    }
                }
                Map<String, Object> group = new LinkedHashMap<>();
                group.put("scope", scopeName(scope));
                group.put("count", items.size());
                group.put("index", indexOf(memory, scope, source));
                group.put("items", items);
                groups.add(group);
            } catch (Exception e) {
                String warning = scopeName(scope) + " 作用域读取失败：" + e.getMessage();
                warnings.add(warning);
                LOG.warn("MemoryController list error, scope={}", scopeName(scope), e);
            }
        }
        return Result.succeed(out);
    }

    /** 面板上的分组顺序：当前项目最常用，工作区在前 */
    private static final MemoryScope[] DISPLAY_ORDER = {MemoryScope.WORKSPACE, MemoryScope.USER};

    /** 索引行：文件状态 + 与模型看到的一致的对账结果 */
    private static Map<String, Object> indexOf(MemoryExtension memory, MemoryScope scope, MountSource source) throws IOException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", scopeName(scope) + ":" + MemoryExtension.INDEX_FILE);
        m.put("path", MemoryExtension.INDEX_FILE);

        MountEntry entry = source.stat(MemoryExtension.INDEX_FILE);
        boolean exists = entry != null && entry.isDirectory() == false;
        String raw = exists ? source.readStringOrNull(MemoryExtension.INDEX_FILE) : null;
        m.put("exists", exists);
        m.put("lines", countLines(raw));
        m.put("time", exists && entry.getLastModified() != null ? TIME.format(entry.getLastModified()) : "");

        MemoryIndex index = memory.loadIndex(scope);
        m.put("truncated", index.isTruncated());
        m.put("maxLines", index.getMaxLines());
        m.put("maxChars", index.getMaxChars());
        List<Map<String, Object>> orphans = new ArrayList<>();
        for (MemoryManifestEntry e : index.getOrphans()) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("path", e.getPath());
            o.put("name", e.getName());
            o.put("description", e.getDescription() == null ? "" : e.getDescription());
            orphans.add(o);
        }
        m.put("orphans", orphans);
        m.put("orphanTotal", index.getOrphanTotal());
        m.put("missing", new ArrayList<>(index.getMissing()));
        return m;
    }

    /** 非空行数（索引每条一行） */
    static int countLines(String text) {
        if (text == null) {
            return 0;
        }
        int n = 0;
        for (String line : text.split("\n", -1)) {
            if (line.trim().isEmpty() == false) {
                n++;
            }
        }
        return n;
    }

    /**
     * 详情：读取记忆文件原文（含 frontmatter）
     */
    @Mapping("/web/chat/memory/get")
    public Result<Map<String, Object>> get(@Param("key") String key) {
        String[] k = parseKey(key);
        if (k == null || isValidPath(k[1]) == false) {
            return Result.failure("key 不合法");
        }
        MountSource source = sourceOf(k[0]);
        if (source == null) {
            return Result.failure("记忆存储未配置");
        }
        try {
            String text = source.readStringOrNull(k[1]);
            if (text == null) {
                return Result.failure("未找到记忆条目：" + key);
            }
            // 面板只编辑正文：frontmatter（name / description / metadata.type）不给用户看，保存时原样保留
            String[] split = splitFrontmatter(text);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", key);
            m.put("scope", k[0]);
            m.put("path", k[1]);
            m.put("content", split[1]);
            return Result.succeed(m);
        } catch (Exception e) {
            LOG.warn("MemoryController get error, key={}", key, e);
            return Result.failure("查询失败：" + e.getMessage());
        }
    }

    /**
     * 保存：已有条目（key）覆盖原文；新建时按 name 生成文件名，并在同一作用域的 MEMORY.md 里加一行指引。
     */
    @Mapping("/web/chat/memory/save")
    public Result<Map<String, Object>> save(@Param(value = "key", required = false) String key,
                                            @Param(value = "name", required = false) String name,
                                            @Param("content") String content,
                                            @Param(value = "scope", required = false, defaultValue = SCOPE_WORKSPACE) String scope) {
        if (Assert.isEmpty(content)) {
            return Result.failure("content 不能为空");
        }

        String scopeName;
        String path;
        boolean created;
        if (Assert.isNotEmpty(key)) {
            String[] k = parseKey(key);
            if (k == null || isValidPath(k[1]) == false) {
                return Result.failure("key 不合法");
            }
            scopeName = k[0];
            path = k[1];
            created = false;
        } else {
            if (Assert.isEmpty(name)) {
                return Result.failure("名称不能为空");
            }
            path = fileNameOf(name);
            if (path == null || isValidPath(path) == false) {
                return Result.failure("名称不合法");
            }
            scopeName = scopeName(scopeOf(scope));
            created = true;
        }

        if (MemoryExtension.INDEX_FILE.equals(path)) {
            return Result.failure(INDEX_READONLY);
        }

        HarnessEngine eng = currentEngine();
        MemoryExtension memory = memoryOf(eng);
        MemoryScope memoryScope = scopeOf(scopeName);
        MountSource source = memory == null ? null : memory.getSource(memoryScope);
        if (source == null) {
            return Result.failure("记忆存储未配置");
        }

        try {
            if (created && source.exists(path)) {
                return Result.failure("已存在同名记忆：" + path);
            }
            MemoryManifestEntry before = created ? null : entryOf(memory, memoryScope, path);
            String fileText = fileTextOf(content, created ? null : source.readStringOrNull(path), path, memoryScope);
            source.writeString(path, fileText);

            // 索引跟着这条记忆走：新建补一行；改了描述就更新它那一行的钩子。其余行（模型写的）不动
            MemoryManifestEntry after = entryOf(memory, memoryScope, path);
            if (after != null) {
                String index = source.readStringOrNull(MemoryExtension.INDEX_FILE);
                if (index == null || index.contains("(" + path + ")") == false) {
                    String line = indexLineOf(after);
                    String text = index == null || index.trim().isEmpty() ? line : index.replaceAll("\\s+$", "") + "\n" + line;
                    source.writeString(MemoryExtension.INDEX_FILE, text + "\n");
                } else if (before != null && descriptionChanged(before, after)) {
                    String text = replaceHook(index, path, after.getDescription());
                    if (text.equals(index) == false) {
                        source.writeString(MemoryExtension.INDEX_FILE, text);
                    }
                }
            }
            notifyChanged(eng);

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", scopeName + ":" + path);
            return Result.succeed(m);
        } catch (Exception e) {
            LOG.error("MemoryController save error, key={}, scope={}", key, scope, e);
            return Result.failure("保存失败：" + e.getMessage());
        }
    }

    /**
     * 拆出 frontmatter：返回 {frontmatter 块（含首尾 {@code ---} 行与结尾换行；没有时为空串）, 正文（去掉紧随的空行）}
     */
    static String[] splitFrontmatter(String text) {
        String s = text == null ? "" : text.replace("\r\n", "\n");
        if (s.startsWith("\uFEFF")) {
            s = s.substring(1);
        }
        if (s.startsWith("---\n")) {
            int end = s.indexOf("\n---\n", 3);
            int len = 5;
            if (end < 0 && s.endsWith("\n---")) {
                end = s.length() - 4;
                len = 4;
            }
            if (end >= 0) {
                String head = s.substring(0, end + len);
                if (head.endsWith("\n") == false) {
                    head = head + "\n";
                }
                String body = s.substring(Math.min(s.length(), end + len));
                while (body.startsWith("\n")) {
                    body = body.substring(1);
                }
                return new String[]{head, body};
            }
        }
        return new String[]{"", s};
    }

    /**
     * 面板提交的是正文：已有条目沿用原文件的 frontmatter；新建时按文件名、正文首行与作用域生成
     * （name = 文件名，description = 正文首个非空行，type = 跨项目为 user、本项目为 project）。
     * 提交内容本身带 frontmatter 的（如接口调用方给完整文件）原样写入。
     */
    static String fileTextOf(String content, String existing, String path, MemoryScope scope) {
        String body = content.replace("\r\n", "\n");
        if (body.endsWith("\n") == false) {
            body = body + "\n";
        }
        if (splitFrontmatter(body)[0].isEmpty() == false) {
            return body;
        }
        if (existing != null) {
            String head = splitFrontmatter(existing)[0];
            return head.isEmpty() ? body : head + "\n" + body;
        }
        String name = path.substring(0, path.length() - 3);
        String description = firstLineOf(body);
        String type = scope == MemoryScope.USER ? "user" : "project";
        return "---\n"
                + "name: " + yamlString(name) + "\n"
                + (description.isEmpty() ? "" : "description: " + yamlString(description) + "\n")
                + "metadata:\n"
                + "  type: " + type + "\n"
                + "---\n\n"
                + body;
    }

    /** 正文首个非空行（去掉标题符号，最多 150 字） */
    static String firstLineOf(String body) {
        for (String line : body.split("\n")) {
            String t = line.trim();
            while (t.startsWith("#")) {
                t = t.substring(1).trim();
            }
            if (t.isEmpty() == false) {
                return t.length() > 150 ? t.substring(0, 150) + "…" : t;
            }
        }
        return "";
    }

    private static String yamlString(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    /** 面板不直接改索引：索引由模型维护，面板只在增删改记忆时跟着改对应那一行，或用「同步索引」增量修复 */
    static final String INDEX_READONLY = "索引由模型维护，不在面板里直接修改；可用「同步索引」或「整理记忆」";

    private static MemoryManifestEntry entryOf(MemoryExtension memory, MemoryScope scope, String path) {
        for (MemoryManifestEntry e : memory.scanManifest(scope)) {
            if (e.getPath().equals(path)) {
                return e;
            }
        }
        return null;
    }

    /** 一条索引行：{@code - [name](path) — description}（与记忆规则里的格式一致） */
    static String indexLineOf(MemoryManifestEntry e) {
        String title = e.getName() == null ? "" : e.getName().replace('[', ' ').replace(']', ' ').trim();
        String desc = e.getDescription() == null ? "" : e.getDescription().trim();
        return "- [" + (title.isEmpty() ? e.getPath() : title) + "](" + e.getPath() + ")" + (desc.isEmpty() ? "" : " — " + desc);
    }

    private static boolean descriptionChanged(MemoryManifestEntry before, MemoryManifestEntry after) {
        String a = before.getDescription() == null ? "" : before.getDescription().trim();
        String b = after.getDescription() == null ? "" : after.getDescription().trim();
        return b.isEmpty() == false && a.equals(b) == false;
    }

    /** 把指向 path 的索引行的钩子（链接之后的部分）换成新描述；标题与行的位置不变 */
    static String replaceHook(String index, String path, String description) {
        String link = "](" + path + ")";
        StringBuilder sb = new StringBuilder();
        String[] lines = index.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            int at = line.indexOf(link);
            if (at >= 0) {
                line = line.substring(0, at + link.length()) + " — " + description.trim();
            }
            sb.append(line);
            if (i < lines.length - 1) {
                sb.append('\n');
            }
        }
        return sb.toString();
    }

    /**
     * 同步索引：按对账结果增量修复（补上没写进索引的文件、去掉指向已删文件的行，其余行原样保留）
     *
     * @param scope {@code workspace} 或 {@code user}
     */
    @Mapping("/web/chat/memory/reindex")
    public Result<Map<String, Object>> reindex(@Param(value = "scope", required = false) String scope) {
        if (SCOPE_WORKSPACE.equals(scope) == false && SCOPE_USER.equals(scope) == false) {
            return Result.failure("scope 不合法");
        }
        MemoryExtension memory = memoryOf(currentEngine());
        MemoryScope memoryScope = scopeOf(scope);
        if (memory == null || memory.getSource(memoryScope) == null) {
            return Result.failure("记忆存储未配置");
        }
        try {
            MemoryIndex before = memory.loadIndex(memoryScope);
            boolean changed = memory.syncIndex(memoryScope);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("changed", changed);
            m.put("added", before.getOrphanTotal());
            m.put("removed", before.getMissing().size());
            return Result.succeed(m);
        } catch (Exception e) {
            LOG.error("MemoryController reindex error, scope={}", scope, e);
            return Result.failure("同步失败：" + e.getMessage());
        }
    }

    /**
     * 删除：删除记忆文件，并从同一作用域的 MEMORY.md 去掉指向它的行
     */
    @Mapping("/web/chat/memory/remove")
    public Result remove(@Param("key") String key) {
        String[] k = parseKey(key);
        if (k == null || isValidPath(k[1]) == false) {
            return Result.failure("key 不合法");
        }
        if (MemoryExtension.INDEX_FILE.equals(k[1])) {
            return Result.failure(INDEX_READONLY);
        }
        HarnessEngine eng = currentEngine();
        MountSource source = sourceOf(eng, k[0]);
        if (source == null) {
            return Result.failure("记忆存储未配置");
        }
        try {
            source.deleteIfExists(k[1]);
            removeIndexLines(source, k[1]);
            notifyChanged(eng);
            return Result.succeed();
        } catch (Exception e) {
            LOG.error("MemoryController remove error, key={}", key, e);
            return Result.failure("删除失败：" + e.getMessage());
        }
    }

    static void removeIndexLines(MountSource source, String path) throws IOException {
        String index = source.readStringOrNull(MemoryExtension.INDEX_FILE);
        if (index == null || index.contains("(" + path + ")") == false) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (String line : index.split("\n", -1)) {
            if (line.contains("(" + path + ")")) {
                continue;
            }
            sb.append(line).append('\n');
        }
        source.writeString(MemoryExtension.INDEX_FILE, sb.toString().replaceAll("\\n+$", "") + "\n");
    }

    /**
     * 清空：删除一个作用域根目录下的全部记忆文件（含 MEMORY.md；隐藏目录里的备份不动）
     *
     * @param scope {@code workspace} 或 {@code user}（必填：用户层影响所有项目，不与工作区一起清）
     */
    @Mapping("/web/chat/memory/clear")
    public Result<Integer> clear(@Param(value = "scope", required = false) String scope) {
        if (SCOPE_WORKSPACE.equals(scope) == false && SCOPE_USER.equals(scope) == false) {
            return Result.failure("scope 不合法");
        }
        HarnessEngine eng = currentEngine();
        MountSource source = sourceOf(eng, scope);
        if (source == null) {
            return Result.failure("记忆存储未配置");
        }
        try {
            int removed = 0;
            for (MountEntry e : source.list("")) {
                if (e.isDirectory() == false && isValidPath(e.getPath()) && source.deleteIfExists(e.getPath())) {
                    removed++;
                }
            }
            notifyChanged(eng);
            return Result.succeed(removed);
        } catch (Exception e) {
            LOG.error("MemoryController clear error", e);
            return Result.failure("清空失败：" + e.getMessage());
        }
    }

    private MountSource sourceOf(String scope) {
        return sourceOf(currentEngine(), scope);
    }

    private static MountSource sourceOf(HarnessEngine eng, String scope) {
        MemoryExtension memory = memoryOf(eng);
        return memory == null ? null : memory.getSource(scopeOf(scope));
    }

    /** 引擎上的记忆扩展（未装配时为 null） */
    private static MemoryExtension memoryOf(HarnessEngine eng) {
        return eng.getExtension(MemoryExtension.class).orElse(null);
    }

    private static void notifyChanged(HarnessEngine eng) {
        MemoryExtension memory = memoryOf(eng);
        if (memory != null) {
            memory.notifyChanged();
        }
    }
}
