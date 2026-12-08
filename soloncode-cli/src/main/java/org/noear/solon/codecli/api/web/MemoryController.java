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
import org.noear.solon.ai.harness.agent.HarnessMemory;
import org.noear.solon.ai.mount.source.MountEntry;
import org.noear.solon.ai.mount.source.MountSource;
import org.noear.solon.ai.talents.memory.MemoryManifestEntry;
import org.noear.solon.ai.talents.memory.MemoryScope;
import org.noear.solon.ai.talents.memory.MemoryStore;
import org.noear.solon.ai.talents.memory.MemoryTalent;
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
 * <p>记忆是挂载来源上的 md 文件（每条一个文件，另有一份 {@code MEMORY.md} 索引），本控制器直接读写引擎记忆才能的来源，
 * 与模型用文件工具（{@code @workspace-memory} / {@code @user-memory}）看到的是同一份数据；改动后通知引擎，运行中的会话下一步收到索引更新。</p>
 *
 * <p>条目标识为 {@code <scope>:<path>}，scope 为 {@code workspace}（本项目）或 {@code user}（跨项目）。</p>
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
     * 列表：两个作用域的索引文件与记忆文件（索引在前，其余按修改时间倒序）
     */
    @Mapping("/web/chat/memory/list")
    public Result<List<Map<String, Object>>> list() {
        MemoryStore store = storeOf(currentEngine());
        if (store == null) {
            return Result.failure("记忆存储未配置");
        }

        List<Map<String, Object>> out = new ArrayList<>();
        try {
            for (MemoryScope scope : store.getScopes()) {
                MountSource source = store.getSource(scope);
                MountEntry index = source.stat(MemoryStore.INDEX_FILE);
                if (index != null && index.isDirectory() == false) {
                    out.add(item(scope, MemoryStore.INDEX_FILE, MemoryStore.INDEX_FILE, "", "index", index.getLastModified()));
                }
            }
            for (MemoryScope scope : store.getScopes()) {
                for (MemoryManifestEntry e : store.scanManifest(scope)) {
                    if (e.getPath().contains("/") == false) {
                        out.add(item(scope, e.getPath(), e.getName(), e.getDescription(), e.getType(), e.getLastModified()));
                    }
                }
            }
        } catch (Exception e) {
            LOG.warn("MemoryController list error", e);
            return Result.failure("列表查询失败：" + e.getMessage());
        }
        return Result.succeed(out);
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
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", key);
            m.put("scope", k[0]);
            m.put("path", k[1]);
            m.put("content", text);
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

        HarnessEngine eng = currentEngine();
        MemoryStore store = storeOf(eng);
        MountSource source = store == null ? null : store.getSource(scopeOf(scopeName));
        if (source == null) {
            return Result.failure("记忆存储未配置");
        }

        try {
            if (created && source.exists(path)) {
                return Result.failure("已存在同名记忆：" + path);
            }
            source.writeString(path, content.endsWith("\n") ? content : content + "\n");

            if (created && MemoryStore.INDEX_FILE.equals(path) == false) {
                String index = source.readStringOrNull(MemoryStore.INDEX_FILE);
                if (index == null || index.contains("(" + path + ")") == false) {
                    String description = descriptionOf(store, scopeOf(scopeName), path);
                    String line = "- [" + path.substring(0, path.length() - 3) + "](" + path + ")"
                            + (description.isEmpty() ? "" : " — " + description);
                    String text = index == null || index.trim().isEmpty() ? line : index.replaceAll("\\s+$", "") + "\n" + line;
                    source.writeString(MemoryStore.INDEX_FILE, text + "\n");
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

    private static String descriptionOf(MemoryStore store, MemoryScope scope, String path) {
        for (MemoryManifestEntry e : store.scanManifest(scope)) {
            if (e.getPath().equals(path)) {
                return e.getDescription() == null ? "" : e.getDescription();
            }
        }
        return "";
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
        HarnessEngine eng = currentEngine();
        MountSource source = sourceOf(eng, k[0]);
        if (source == null) {
            return Result.failure("记忆存储未配置");
        }
        try {
            source.deleteIfExists(k[1]);
            if (MemoryStore.INDEX_FILE.equals(k[1]) == false) {
                removeIndexLines(source, k[1]);
            }
            notifyChanged(eng);
            return Result.succeed();
        } catch (Exception e) {
            LOG.error("MemoryController remove error, key={}", key, e);
            return Result.failure("删除失败：" + e.getMessage());
        }
    }

    static void removeIndexLines(MountSource source, String path) throws IOException {
        String index = source.readStringOrNull(MemoryStore.INDEX_FILE);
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
        source.writeString(MemoryStore.INDEX_FILE, sb.toString().replaceAll("\\n+$", "") + "\n");
    }

    /**
     * 清空：删除两个作用域根目录下的全部记忆文件（含 MEMORY.md；隐藏目录里的备份不动）
     */
    @Mapping("/web/chat/memory/clear")
    public Result<Integer> clear() {
        HarnessEngine eng = currentEngine();
        MemoryStore store = storeOf(eng);
        if (store == null) {
            return Result.failure("记忆存储未配置");
        }
        try {
            int removed = 0;
            for (MemoryScope scope : store.getScopes()) {
                MountSource source = store.getSource(scope);
                for (MountEntry e : source.list("")) {
                    if (e.isDirectory() == false && isValidPath(e.getPath()) && source.deleteIfExists(e.getPath())) {
                        removed++;
                    }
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
        MemoryStore store = storeOf(eng);
        return store == null ? null : store.getSource(scopeOf(scope));
    }

    private static MemoryStore storeOf(HarnessEngine eng) {
        MemoryTalent talent = eng.getMemoryTalent();
        return talent == null ? null : talent.getStore();
    }

    private static void notifyChanged(HarnessEngine eng) {
        HarnessMemory memory = eng.getMemory();
        if (memory != null) {
            memory.notifyChanged();
        }
    }
}
