/*
 * Copyright 2017-2026 noear.org and authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.noear.solon.codecli.workspace.filer;

import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.mount.source.FileMountSource;
import org.noear.solon.ai.mount.Mount;
import org.noear.solon.ai.mount.MountType;
import org.noear.solon.ai.ignore.GitIgnoreMatcher;
import org.noear.solon.ai.ignore.IgnoreRules;
import org.noear.solon.codecli.workspace.filer.FilerIgnoreRules;
import org.noear.solon.codecli.workspace.WorkspaceManager;
import org.noear.solon.core.handle.Result;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

/**
 * 文件服务 —— 封装工作区文件浏览、搜索、读取等操作的核心业务逻辑。
 *
 * <p>提供工作区目录结构的层级化浏览、关键词文件搜索、文件内容读取等能力。</p>
 *
 * <h3>设计说明</h3>
 * <ul>
 *   <li>通过 workspace 路径构造，所有文件操作均基于此路径</li>
 *   <li>内部维护排除目录列表，自动过滤构建产物、IDE 配置等无需展示的目录</li>
 *   <li>支持多工作区：可通过 workspaceId 切换到 FILES 挂载点浏览</li>
 *   <li>供 Web 领域 Controller 直接调用，Controller 层仅做参数解析和结果转发</li>
 * </ul>
 *
 * @author noear 2026-5-30
 * <p>由各 API 入口调用，不依赖具体 Controller。</p>
 */
public class FileService {
    /** 工作区根目录路径 */
    private final String workspace;

    /** AI Agent 执行引擎，用于访问挂载点 */
    private final HarnessEngine engine;

    /**
     * 文件树规则（显示全部，见 {@link FilerIgnoreRules#treeRules}）与文件搜索规则
     * （与 AI 文件工具同一套，见 {@link FilerIgnoreRules#compose}）。
     *
     * <p>由 {@link #reloadRules} 热替换；规则每次请求取一次，一次遍历内传递同一实例。</p>
     */
    private volatile IgnoreRules treeRules = FilerIgnoreRules.treeRules(true);
    private volatile IgnoreRules searchRules = FilerIgnoreRules.appDefaults();

    /** 文件监听（按需模式：列出哪个目录就监听哪个）；可为 null */
    private volatile FileWatchService watchService;

    private static boolean isSkippedName(IgnoreRules rules, File f, boolean directory) {
        return rules.isIgnored(f.getName(), directory);
    }

    /**
     * 热替换文件树与搜索规则（设置页保存后调用）。
     *
     * @param tree   文件树规则；为 null 时保持不变
     * @param search 文件搜索规则；为 null 时保持不变
     */
    public FileService reloadRules(IgnoreRules tree, IgnoreRules search) {
        if (tree != null) {
            this.treeRules = tree;
        }
        if (search != null) {
            this.searchRules = search;
        }
        return this;
    }

    /**
     * 设置文件监听：树接口列出某个目录时，顺手把它登记进按需监听（参照 deepseek-harness 文件树）。
     */
    public FileService watchService(FileWatchService watchService) {
        this.watchService = watchService;
        return this;
    }

    private void watchListed(String workspaceId, Path dir) {
        FileWatchService w = watchService;
        if (w != null) {
            w.watchDir(workspaceId == null || workspaceId.isEmpty() ? "workspace" : workspaceId, dir);
        }
    }

    /**
     * 构造函数。
     *
     * @param workspace 工作区根目录路径
     * @param engine    AI Agent 执行引擎（用于挂载点解析）
     */
    public FileService(String workspace, HarnessEngine engine) {
        this.workspace = workspace;
        this.engine = engine;
    }

    /**
     * 判定指定工作区的文件面板是否跟随指向根外的符号链接 / Windows Junction。
     *
     * <p>与挂载层保持一致：来源开启 {@code followExternalLinks} 时，链接目录按普通目录对待
     * （可列出、可读取、可写入）；来源保持严格模式时，仍按链接拦截。</p>
     *
     * <p>默认工作区（启动目录）不属于挂载来源，按跟随处理——CLI 侧挂载点已统一开启跟随，
     * 两侧策略必须一致，否则会出现「文件树里能看见、点开却被 403」的半开半闭状态。</p>
     *
     * @param workspaceId 工作区标识（"workspace" 或挂载别名）
     * @return true 表示跟随链接
     */
    private boolean shouldFollowExternalLinks(String workspaceId) {
        if (workspaceId == null || workspaceId.isEmpty() || "workspace".equals(workspaceId)) {
            return true;
        }
        Mount mount = engine == null ? null : engine.getMount(workspaceId);
        if (mount != null && mount.getSource() instanceof FileMountSource) {
            return ((FileMountSource) mount.getSource()).isFollowExternalLinks();
        }
        return true;
    }

    // ==================== 公开业务方法 ====================

    /**
     * 从路径字符串中解析工作区标识和相对路径。
     * <p>如果路径以 @xxx/ 开头，则提取 xxx 作为工作区标识，剩余部分为相对路径。
     * 否则返回默认工作区 "workspace"。</p>
     *
     * @param path 可能包含工作区前缀的路径
     * @return 包含两个元素的数组：[workspaceId, relativePath]
     */
    public String[] parseWorkspaceFromPath(String path) {
        if (path != null && path.startsWith("@")) {
            int slashIdx = path.indexOf('/');
            if (slashIdx > 1) {
                return new String[]{path.substring(0, slashIdx), path.substring(slashIdx + 1)};
            }
        }
        return new String[]{"workspace", path};
    }

    /**
     * 解析工作区根路径。
     * <p>当 workspaceId 为空或 "workspace" 时，返回默认工作区路径；
     * 否则从挂载引擎中查找对应别名的 FILES 挂载点，返回其真实路径。</p>
     *
     * @param workspaceId 工作区标识（如 "workspace"、"@solon-ai"）
     * @return 解析后的绝对路径
     * @throws IllegalArgumentException 挂载不存在或不是 FILES 类型
     */
    public Path resolveRoot(String workspaceId) {
        if (workspaceId == null || workspaceId.isEmpty() || "workspace".equals(workspaceId)) {
            return Paths.get(workspace).toAbsolutePath().normalize();
        }
        Mount mount = engine.getMount(workspaceId);
        if (mount == null) {
            throw new IllegalArgumentException("Mount not found: " + workspaceId);
        }
        if (mount.getType() != MountType.FILES || !(mount.getSource() instanceof FileMountSource)) {
            throw new IllegalArgumentException("Mount is not a local FILES mount: " + workspaceId + " (" + mount.getType() + ")");
        }
        return ((FileMountSource) mount.getSource()).getRootPath().toAbsolutePath().normalize();
    }

    /**
     * 列出所有可用的工作区（用于前端选择器）。
     * <p>第一个条目固定为 "当前工作区"，随后是所有 enabled 的 FILES 挂载点。</p>
     *
     * @return 工作区列表，每项包含 id、name、type、writeable、readonly
     */
    public Result<List<Map>> listWorkspaces() {
        List<Map<String, Object>> list = new ArrayList<>();

        // 1. 当前工作区
        Map<String, Object> defaultWs = new LinkedHashMap<>();
        defaultWs.put("id", "workspace");
        defaultWs.put("name", "__current_workspace__");
        defaultWs.put("type", "workspace");
        defaultWs.put("writeable", true);
        defaultWs.put("readonly", false);
        list.add(defaultWs);

        // 2. FILES 类型的挂载点
        for (Mount entry : engine.getMounts()) {
            if (entry.getType() != MountType.FILES || !(entry.getSource() instanceof FileMountSource)) continue;
            if (!entry.isEnabled()) continue;

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", entry.getAlias());
            item.put("name", entry.getAlias());
            item.put("type", "mount");
            item.put("writeable", entry.isWritable());
            item.put("readonly", !entry.isWritable());
            item.put("realPath", ((FileMountSource) entry.getSource()).getRootPath().toString());
            list.add(item);
        }

        return Result.succeed((List) list);
    }

    /**
     * 工作区文件树浏览（默认工作区）。
     *
     * @see #tree(String, String, Integer)
     */
    public Result<List<Map>> tree(String path, Integer depth) {
        return tree("workspace", path, depth);
    }

    /**
     * 工作区文件树浏览（指定工作区）。
     * <p>以指定工作区根目录为基准，按指定路径和深度返回目录结构。
     * 显示全部（含点号项），只排除版本库目录与系统元数据文件，见 {@link FilerIgnoreRules#treeRules}。
     * 列出的目录同时登记进按需监听。</p>
     *
     * @param workspaceId 工作区标识（"workspace" 或挂载别名如 "@solon-ai"）
     * @param path        相对路径，基于工作区根目录；为空时从根目录开始
     * @param depth       展开深度，默认为 1（仅展开第一层）
     * @return 文件树列表，每项包含 name、path、type、expanded、children
     */
    public Result<List<Map>> tree(String workspaceId, String path, Integer depth) {
        if (depth == null || depth < 1) depth = 1;
        if (path == null) path = "";
        if (path.contains("..")) {
            return Result.failure(400, "Invalid path");
        }

        // 如果 workspaceId 未指定，尝试从路径中的 @xxx/ 前缀解析
        if (workspaceId == null || workspaceId.isEmpty()) {
            String[] parsed = parseWorkspaceFromPath(path);
            workspaceId = parsed[0];
            path = parsed[1];
        }

        Path rootPath;
        try {
            rootPath = resolveRoot(workspaceId);
        } catch (IllegalArgumentException e) {
            return Result.failure(404, e.getMessage());
        }
        // 启动在 ~ 时，用户主目录只是受限启动环境，不作为文件树工作区；其子目录工作区正常。
        if ("workspace".equals(workspaceId) && WorkspaceManager.isUserHomePath(rootPath.toString())) {
            return Result.failure(403, "User home cannot be used as workspace");
        }

        Path target = rootPath.resolve(path).toAbsolutePath().normalize();

        if (!target.startsWith(rootPath)) {
            return Result.failure(403, "Access denied");
        }
        boolean followLinks = shouldFollowExternalLinks(workspaceId);
        // 严格来源：链接目录不得作为展开根，否则会绕开列表过滤直接读到根外内容
        if (!followLinks && !path.isEmpty() && Files.isSymbolicLink(target)) {
            return Result.failure(403, "Access denied: symlink");
        }
        if (!target.toFile().exists() || !target.toFile().isDirectory()) {
            return Result.failure(404, "Directory not found");
        }

        // 文件树始终列出节点；.gitignore 与 AI 文件排除规则命中时只打 ignored 标记（前端灰显）。
        // AI 排除规则包含内置目录和用户额外目录，但这里只用于标记，不用于过滤文件树。
        IgnoreRules rules = treeRules;
        IgnoreRules highlightRules = searchRules;
        watchListed(workspaceId, target);
        List<Map> tree = buildTree(workspaceId, target, rootPath, depth, 1, followLinks, rules, highlightRules, rules.gitignoreMatcher(rootPath));
        return Result.succeed(tree);
    }

    /**
     * 工作区文件搜索（默认工作区）。
     *
     * @see #search(String, String)
     */
    public Result<List<Map>> search(String keyword) {
        return search("workspace", keyword);
    }

    /**
     * 工作区文件搜索（指定工作区）。
     * <p>递归扫描指定工作区，返回路径中包含关键词的文件列表。
     * 排除规则见 {@link FilerIgnoreRules#searchRules}：AI 规则再叠加常见重目录。</p>
     *
     * @param workspaceId 工作区标识（"workspace" 或挂载别名如 "@solon-ai"）
     * @param keyword     搜索关键词，匹配文件路径（大小写不敏感）
     * @return 匹配的文件列表，每项包含 name、path、type
     */
    public Result<List<Map>> search(String workspaceId, String keyword) {
        if (keyword == null || keyword.trim().isEmpty()) {
            return Result.failure(400, "Keyword is required");
        }
        if (keyword.contains("..")) {
            return Result.failure(400, "Invalid keyword");
        }

        Path rootPath;
        try {
            rootPath = resolveRoot(workspaceId);
        } catch (IllegalArgumentException e) {
            return Result.failure(404, e.getMessage());
        }

        String kw = keyword.trim().toLowerCase();

        List<Map> results = new ArrayList<>();
        // 搜索遵守 .gitignore（与 deepseek-harness 侧栏搜索默认一致）；设置页可关
        IgnoreRules rules = searchRules;
        searchFiles(rootPath.toFile(), rootPath, kw, results, 0, shouldFollowExternalLinks(workspaceId),
                rules, rules.gitignoreMatcher(rootPath));

        if (results.size() > 200) {
            results = results.subList(0, 200);
        }

        return Result.succeed(results);
    }

    /**
     * 读取工作区文件内容（默认工作区）。
     *
     * @see #read(String, String)
     */
    public Result<Map> read(String path) {
        return read("workspace", path);
    }

    /**
     * 读取工作区文件内容（指定工作区）。
     * <p>以指定工作区根目录为基准，读取指定路径的文件文本内容。
     * 支持安全路径校验和文件大小限制（最大 2MB）。</p>
     *
     * @param workspaceId 工作区标识（"workspace" 或挂载别名如 "@solon-ai"）
     * @param path        相对路径，基于工作区根目录
     * @return 文件信息，包含 content、path、name、size、lastModified
     */
    public Result<Map> read(String workspaceId, String path) {
        if (path == null || path.trim().isEmpty()) {
            return Result.failure(400, "Path is required");
        }
        if (path.contains("..")) {
            return Result.failure(400, "Invalid path");
        }

        // 如果 workspaceId 未指定（null 或空），尝试从路径中的 @xxx/ 前缀解析
        if (workspaceId == null || workspaceId.isEmpty()) {
            String[] parsed = parseWorkspaceFromPath(path);
            workspaceId = parsed[0];
            path = parsed[1];
        }

        Path rootPath;
        try {
            rootPath = resolveRoot(workspaceId);
        } catch (IllegalArgumentException e) {
            return Result.failure(404, e.getMessage());
        }
        boolean followLinks = shouldFollowExternalLinks(workspaceId);

        Path target = rootPath.resolve(path).toAbsolutePath().normalize();

        if (!target.startsWith(rootPath)) {
            return Result.failure(403, "Access denied");
        }
        // 检测符号链接，防止越权读取工作区外部的文件（挂载层开启跟随时不拦截）
        if (!followLinks && Files.isSymbolicLink(target)) {
            return Result.failure(403, "Access denied: symlink");
        }
        if (!target.toFile().exists() || target.toFile().isDirectory()) {
            return Result.failure(404, "File not found");
        }

        File file = target.toFile();
        // 限制文件大小：2MB
        if (file.length() > 2 * 1024 * 1024) {
            return Result.failure(413, "File too large (max 2MB)");
        }

        // 读取文件内容（尝试 UTF-8，失败回退系统默认编码）
        String content;
        try {
            content = new String(Files.readAllBytes(target), "UTF-8");
        } catch (Exception e) {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(file)))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line).append("\n");
                }
                content = sb.toString();
            } catch (Exception ex) {
                return Result.failure(500, "Failed to read file: " + ex.getMessage());
            }
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("content", content);
        data.put("path", path);
        data.put("name", file.getName());
        data.put("size", file.length());
        data.put("lastModified", file.lastModified());

        return Result.succeed(data);
    }

    /**
     * 写入工作区文件内容（默认工作区）。
     *
     * @see #write(String, String, String)
     */
    public Result<Map> write(String path, String content) {
        return write("workspace", path, content);
    }

    /**
     * 写入工作区文件内容（指定工作区）。
     *
     * <p>安全模型与 {@link #read(String, String)} 一致：路径含 ".." 拒绝、
     * 解析后必须落在工作区根目录内、符号链接拒绝；写专属约束：</p>
     * <ul>
     *   <li>挂载点必须 writeable（默认工作区天然可写，挂载需 {@link Mount#isWritable()}）</li>
     *   <li>仅支持覆盖已存在的文本文件，不做新建/删除</li>
     *   <li>内容上限 2MB（与读取一致）</li>
     *   <li>原文件必须为合法 UTF-8（防止把其他编码文件静默转码）</li>
     *   <li>原子写：同目录临时文件 + move，失败自动清理临时文件</li>
     * </ul>
     *
     * @param workspaceId 工作区标识（"workspace" 或挂载别名如 "@solon-ai"）
     * @param path        相对路径，基于工作区根目录
     * @param content     新的文件内容（null 视为清空文件）
     * @return 文件信息，包含 path、name、size、lastModified
     */
    public Result<Map> write(String workspaceId, String path, String content) {
        if (path == null || path.trim().isEmpty()) {
            return Result.failure(400, "Path is required");
        }
        if (path.contains("..")) {
            return Result.failure(400, "Invalid path");
        }

        // 如果 workspaceId 未指定（null 或空），尝试从路径中的 @xxx/ 前缀解析
        if (workspaceId == null || workspaceId.isEmpty()) {
            String[] parsed = parseWorkspaceFromPath(path);
            workspaceId = parsed[0];
            path = parsed[1];
        }

        Path rootPath;
        try {
            rootPath = resolveRoot(workspaceId);
        } catch (IllegalArgumentException e) {
            return Result.failure(404, e.getMessage());
        }

        // 写专属：非默认工作区必须校验挂载可写
        if (!"workspace".equals(workspaceId)) {
            Mount mount = engine.getMount(workspaceId);
            if (mount == null || !mount.isWritable()) {
                return Result.failure(403, "Mount is readonly: " + workspaceId);
            }
        }
        boolean followLinks = shouldFollowExternalLinks(workspaceId);

        Path target = rootPath.resolve(path).toAbsolutePath().normalize();

        if (!target.startsWith(rootPath)) {
            return Result.failure(403, "Access denied");
        }
        if (Files.isSymbolicLink(target)) {
            if (!followLinks) {
                return Result.failure(403, "Access denied: symlink");
            }
            // 跟随模式：写入落到链接目标而非把自己换成普通文件（否则原子写会把链接替掉）
            try {
                target = target.toRealPath();
            } catch (Exception e) {
                return Result.failure(404, "File not found: " + e.getMessage());
            }
        }
        File file = target.toFile();
        if (!file.exists() || file.isDirectory()) {
            return Result.failure(404, "File not found (write only supports existing files)");
        }

        byte[] bytes = content == null ? new byte[0] : content.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (bytes.length > 2 * 1024 * 1024) {
            return Result.failure(413, "Content too large (max 2MB)");
        }

        // 编码防护：原文件无法无损 UTF-8 解码时拒绝写入，避免静默转码破坏内容
        try {
            byte[] original = Files.readAllBytes(target);
            String decoded = new String(original, "UTF-8");
            if (decoded.contains("\uFFFD") || !java.util.Arrays.equals(original, decoded.getBytes("UTF-8"))) {
                return Result.failure(415, "File is not valid UTF-8; edit is not supported");
            }
        } catch (Exception e) {
            return Result.failure(500, "Failed to read original file: " + e.getMessage());
        }

        // 原子写：同目录临时文件 + move，失败时清理现场
        Path tmp = target.resolveSibling(file.getName() + ".soloncode-tmp");
        try {
            Files.write(tmp, bytes);
            Files.move(tmp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            try {
                Files.deleteIfExists(tmp);
            } catch (Exception ignored) {
            }
            return Result.failure(500, "Failed to write file: " + e.getMessage());
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("path", path);
        data.put("name", file.getName());
        data.put("size", bytes.length);
        data.put("lastModified", file.lastModified());

        return Result.succeed(data);
    }

    /** 新建类型：文件 */
    public static final String CREATE_TYPE_FILE = "file";

    /** 新建类型：文件夹 */
    public static final String CREATE_TYPE_DIRECTORY = "directory";

    /** 新建名称中不允许出现的字符（含路径分隔符，保证只建一层） */
    private static final String INVALID_NAME_CHARS = "/\\:*?\"<>|";

    /**
     * 在工作区目录下新建一个空文件或一个文件夹（文件面板右键「新建文件 / 新建文件夹」）。
     *
     * <p>安全模型与 {@link #write(String, String, String)} 一致：目录路径含 ".." 拒绝、
     * 解析后必须落在工作区根目录内、挂载必须可写、严格来源下符号链接目录拒绝。新建专属约束：</p>
     * <ul>
     *   <li>名称只能是单层（不得含路径分隔符等非法字符），不会顺带创建中间目录</li>
     *   <li>所在目录必须已存在且是目录</li>
     *   <li>目标已存在返回 409；由 {@link Files#createFile} / {@link Files#createDirectory}
     *       原子判定，检查与创建之间并发出现同名项也不会覆盖已有内容</li>
     * </ul>
     *
     * @param workspaceId 工作区标识（"workspace" 或挂载别名如 "@solon-ai"）
     * @param dir         所在目录的相对路径，基于工作区根目录；为空表示根目录
     * @param name        新文件或文件夹的名称（单层）
     * @param type        {@link #CREATE_TYPE_FILE} 或 {@link #CREATE_TYPE_DIRECTORY}
     * @return 新建项信息，包含 path、name、type
     */
    public Result<Map> create(String workspaceId, String dir, String name, String type) {
        if (!CREATE_TYPE_FILE.equals(type) && !CREATE_TYPE_DIRECTORY.equals(type)) {
            return Result.failure(400, "Invalid type: " + type);
        }
        if (dir == null) dir = "";
        if (dir.contains("..")) {
            return Result.failure(400, "Invalid path");
        }
        String fileName = name == null ? "" : name.trim();
        if (!isValidCreateName(fileName)) {
            return Result.failure(400, "Invalid name: " + fileName);
        }

        // 如果 workspaceId 未指定（null 或空），尝试从路径中的 @xxx/ 前缀解析
        if (workspaceId == null || workspaceId.isEmpty()) {
            String[] parsed = parseWorkspaceFromPath(dir);
            workspaceId = parsed[0];
            dir = parsed[1];
        }

        Path rootPath;
        try {
            rootPath = resolveRoot(workspaceId);
        } catch (IllegalArgumentException e) {
            return Result.failure(404, e.getMessage());
        }

        // 非默认工作区必须校验挂载可写
        if (!"workspace".equals(workspaceId)) {
            Mount mount = engine.getMount(workspaceId);
            if (mount == null || !mount.isWritable()) {
                return Result.failure(403, "Mount is readonly: " + workspaceId);
            }
        }
        boolean followLinks = shouldFollowExternalLinks(workspaceId);

        Path parent = rootPath.resolve(dir).toAbsolutePath().normalize();
        if (!parent.startsWith(rootPath)) {
            return Result.failure(403, "Access denied");
        }
        // 严格来源：链接目录不得作为新建位置，否则会把内容写到根外
        if (!followLinks && !dir.isEmpty() && Files.isSymbolicLink(parent)) {
            return Result.failure(403, "Access denied: symlink");
        }
        if (!Files.isDirectory(parent)) {
            return Result.failure(404, "Directory not found");
        }

        Path target = parent.resolve(fileName).normalize();
        if (!target.startsWith(parent) || !target.getParent().equals(parent)) {
            return Result.failure(400, "Invalid name: " + fileName);
        }
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            return Result.failure(409, "Already exists: " + fileName);
        }

        try {
            if (CREATE_TYPE_DIRECTORY.equals(type)) {
                Files.createDirectory(target);
            } else {
                Files.createFile(target);
            }
        } catch (FileAlreadyExistsException e) {
            return Result.failure(409, "Already exists: " + fileName);
        } catch (Exception e) {
            return Result.failure(500, "Failed to create: " + e.getMessage());
        }

        String relPath = dir.isEmpty() ? fileName : (dir.replaceAll("[\\\\/]+$", "") + "/" + fileName);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("path", relPath);
        data.put("name", fileName);
        data.put("type", type);
        return Result.succeed(data);
    }

    /**
     * 删除工作区内的文件或文件夹（文件面板右键「删除」，前端须先经用户确认）。
     *
     * <p>安全模型与 {@link #create} 一致：路径含 ".." 拒绝、解析后必须落在工作区根目录内、挂载必须可写。删除专属约束：</p>
     * <ul>
     *   <li>路径不能为空，也不能是工作区根目录本身（不允许删整个工作区）</li>
     *   <li>严格来源下，所在目录经符号链接逃出根目录的拒绝</li>
     *   <li>符号链接只删链接本身，不进入链接目标；文件夹递归删除，遍历同样不跟随链接</li>
     *   <li>直接删除，不进回收站（服务端可能是无桌面环境）</li>
     * </ul>
     *
     * @param workspaceId 工作区标识（"workspace" 或挂载别名如 "@solon-ai"）
     * @param path        相对路径，基于工作区根目录
     * @return 被删除项信息，包含 path、name、type
     */
    public Result<Map> delete(String workspaceId, String path) {
        if (path == null || path.trim().isEmpty()) {
            return Result.failure(400, "Path is required");
        }
        if (path.contains("..")) {
            return Result.failure(400, "Invalid path");
        }

        // 如果 workspaceId 未指定（null 或空），尝试从路径中的 @xxx/ 前缀解析
        if (workspaceId == null || workspaceId.isEmpty()) {
            String[] parsed = parseWorkspaceFromPath(path);
            workspaceId = parsed[0];
            path = parsed[1];
        }
        if (path == null || path.trim().isEmpty() || path.replaceAll("[\\\\/.]", "").isEmpty()) {
            return Result.failure(400, "Cannot delete workspace root");
        }

        Path rootPath;
        try {
            rootPath = resolveRoot(workspaceId);
        } catch (IllegalArgumentException e) {
            return Result.failure(404, e.getMessage());
        }

        // 非默认工作区必须校验挂载可写
        if (!"workspace".equals(workspaceId)) {
            Mount mount = engine.getMount(workspaceId);
            if (mount == null || !mount.isWritable()) {
                return Result.failure(403, "Mount is readonly: " + workspaceId);
            }
        }
        boolean followLinks = shouldFollowExternalLinks(workspaceId);

        Path target = rootPath.resolve(path).toAbsolutePath().normalize();
        if (!target.startsWith(rootPath) || target.equals(rootPath)) {
            return Result.failure(403, "Access denied");
        }
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            return Result.failure(404, "File not found");
        }
        // 严格来源：所在目录（含中间层）经符号链接指向根外时拒绝，避免借链接删到工作区以外
        if (!followLinks) {
            try {
                Path realParent = target.getParent().toRealPath();
                if (!realParent.startsWith(rootPath.toRealPath())) {
                    return Result.failure(403, "Access denied: symlink");
                }
            } catch (Exception e) {
                return Result.failure(404, "File not found: " + e.getMessage());
            }
        }

        boolean directory = Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS);
        try {
            if (directory) {
                deleteRecursively(target);
            } else {
                Files.delete(target);
            }
        } catch (Exception e) {
            return Result.failure(500, "Failed to delete: " + e.getMessage());
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("path", path);
        data.put("name", target.getFileName().toString());
        data.put("type", directory ? CREATE_TYPE_DIRECTORY : CREATE_TYPE_FILE);
        return Result.succeed(data);
    }

    /** 递归删除目录；walkFileTree 默认不跟随符号链接，链接作为普通条目只删自身 */
    private static void deleteRecursively(Path dir) throws IOException {
        Files.walkFileTree(dir, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path d, IOException exc) throws IOException {
                if (exc != null) {
                    throw exc;
                }
                Files.delete(d);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /**
     * 新建名称校验：非空、不是 "." 或含 ".."（读写接口一律拒绝含 ".." 的路径，建出来也打不开），
     * 不含路径分隔符、Windows 非法字符与控制字符。
     */
    static boolean isValidCreateName(String name) {
        if (name == null || name.isEmpty() || ".".equals(name) || name.contains("..")) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c == 0x7F || INVALID_NAME_CHARS.indexOf(c) >= 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * 验证并解析文件路径，返回解析后的 Path 对象（用于原始二进制读取）。
     *
     * <p>安全校验与 {@link #read(String, String)} 一致，但读取上限放宽至 10MB
     * （图片、视频等媒体文件可能较大），返回 Path 而非文本内容。
     * 配合 {@code /web/chat/filer/read-raw} 接口使用，以便输出原始二进制流。</p>
     *
     * @param workspaceId 工作区标识（"workspace" 或挂载别名如 "@solon-ai"）
     * @param path        相对路径
     * @return 解析后的文件 Path
     * @throws IllegalArgumentException 参数校验失败或文件不存在时抛出
     * @throws SecurityException       路径越权时抛出
     */
    public Path resolveFilePath(String workspaceId, String path) {
        return resolveExistingFilePath(workspaceId, path, 10 * 1024 * 1024L);
    }

    /**
     * 验证并解析用于系统默认程序打开的文件路径。
     *
     * <p>与原始二进制读取共用同一套工作区、挂载点、符号链接和路径越权校验，
     * 但不限制文件大小，因为 Office 文档和压缩包通常可能超过 10MB。</p>
     */
    public Path resolveFilePathForOpen(String workspaceId, String path) {
        return resolveExistingFilePath(workspaceId, path, -1);
    }

    private Path resolveExistingFilePath(String workspaceId, String path, long maxBytes) {
        if (path == null || path.trim().isEmpty()) {
            throw new IllegalArgumentException("Path is required");
        }
        if (path.contains("..")) {
            throw new SecurityException("Invalid path");
        }

        if (workspaceId == null || workspaceId.isEmpty()) {
            String[] parsed = parseWorkspaceFromPath(path);
            workspaceId = parsed[0];
            path = parsed[1];
        }

        Path rootPath = resolveRoot(workspaceId);
        boolean followLinks = shouldFollowExternalLinks(workspaceId);
        Path target = rootPath.resolve(path).toAbsolutePath().normalize();

        if (!target.startsWith(rootPath)) {
            throw new SecurityException("Access denied");
        }
        if (!followLinks && Files.isSymbolicLink(target)) {
            throw new SecurityException("Access denied: symlink");
        }
        File file = target.toFile();
        if (!file.exists() || file.isDirectory()) {
            throw new IllegalArgumentException("File not found");
        }
        if (maxBytes >= 0 && file.length() > maxBytes) {
            throw new IllegalArgumentException("File too large (max 10MB)");
        }

        return target;
    }

    // ==================== 内部方法 ====================

    /**
     * 递归构建文件树结构。
     * <p>对指定目录进行扫描，目录排在前面、文件排在后面，均按名称字典序排列。
     * 只跳过文件树规则固定排除的条目（版本库目录、系统元数据文件）。
     * 当达到最大深度时，目录节点不再展开（children 为 null）；展开了的目录登记进按需监听。
     * 被 {@code .gitignore} 忽略的条目与应用内置/用户额外排除目录照常列出，命中任一排除来源时带 {@code ignored: true}（前端灰显）。</p>
     *
     * @param workspaceId  工作区标识（登记监听用）
     * @param dir          当前扫描的目录路径
     * @param rootPath     工作区根路径，用于计算相对路径
     * @param maxDepth     最大展开深度
     * @param currentDepth 当前递归深度
     * @param followLinks  是否跟随符号链接（与挂载层策略一致；不跟随时按越界跳过）
     * @param rules        文件树过滤规则（本次请求取定）
     * @param highlightRules AI 文件排除规则（仅标记，不过滤）
     * @param gitignore    .gitignore 匹配器（只用于打标记，不过滤）
     * @return 当前层级的文件/目录信息列表
     */
    private List<Map> buildTree(String workspaceId, Path dir, Path rootPath, int maxDepth, int currentDepth, boolean followLinks,
                                IgnoreRules rules, IgnoreRules highlightRules, GitIgnoreMatcher gitignore) {
        File[] files = dir.toFile().listFiles();
        if (files == null) return Collections.emptyList();

        Arrays.sort(files, (a, b) -> {
            if (a.isDirectory() && !b.isDirectory()) return -1;
            if (!a.isDirectory() && b.isDirectory()) return 1;
            return a.getName().compareToIgnoreCase(b.getName());
        });

        List<Map> result = new ArrayList<>();
        for (File f : files) {
            boolean isDir = f.isDirectory();
            if (isSkippedName(rules, f, isDir)) continue;
            // 跳过符号链接，防止遍历到工作区外部的文件（挂载层开启跟随时不拦截）
            if (!followLinks && Files.isSymbolicLink(f.toPath())) continue;

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", f.getName());
            item.put("path", rootPath.relativize(f.toPath().toAbsolutePath().normalize()).toString().replace('\\', '/'));
            item.put("type", isDir ? "directory" : "file");
            if (gitignore.isIgnored(f.toPath(), isDir) || highlightRules.isIgnored(f.getName(), isDir)) {
                item.put("ignored", true);
            }

            if (isDir && currentDepth < maxDepth) {
                item.put("expanded", true);
                watchListed(workspaceId, f.toPath());
                item.put("children", buildTree(workspaceId, f.toPath(), rootPath, maxDepth, currentDepth + 1, followLinks, rules, highlightRules, gitignore));
            } else if (isDir) {
                item.put("expanded", false);
                item.put("children", null);
            }
            result.add(item);
        }
        return result;
    }

    /**
     * 递归搜索匹配关键词的文件。
     *
     * @param dir       当前扫描的目录
     * @param rootPath  工作区根路径，用于计算相对路径
     * @param keyword   小写化后的搜索关键词
     * @param results   收集结果的列表
     * @param depth     当前递归深度，超过 20 层停止
     * @param followLinks 是否跟随符号链接（与挂载层策略一致；不跟随时按越界跳过）
     * @param rules       排除规则（本次请求取定）
     * @param gitignore   .gitignore 匹配器（被忽略的条目不进结果，被忽略的目录不再深入）
     */
    private void searchFiles(File dir, Path rootPath, String keyword, List<Map> results, int depth, boolean followLinks,
                             IgnoreRules rules, GitIgnoreMatcher gitignore) {
        if (depth > 20) return;
        File[] files = dir.listFiles();
        if (files == null) return;

        for (File f : files) {
            boolean isDir = f.isDirectory();
            if (isSkippedName(rules, f, isDir)) continue;
            // 跳过符号链接，防止遍历到工作区外部的文件（挂载层开启跟随时不拦截）
            if (!followLinks && Files.isSymbolicLink(f.toPath())) continue;
            if (gitignore.isIgnored(f.toPath(), isDir)) continue;

            String relativePath = rootPath.relativize(f.toPath().toAbsolutePath().normalize()).toString().replace('\\', '/');

            if (relativePath.toLowerCase().contains(keyword)) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("name", f.getName());
                item.put("path", relativePath);
                item.put("type", isDir ? "directory" : "file");
                results.add(item);
            }

            if (isDir) {
                searchFiles(f, rootPath, keyword, results, depth + 1, followLinks, rules, gitignore);
            }
        }
    }
}
