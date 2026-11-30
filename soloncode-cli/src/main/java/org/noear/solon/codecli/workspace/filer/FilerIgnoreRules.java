package org.noear.solon.codecli.workspace.filer;

import org.noear.solon.ai.ignore.IgnoreRules;
import org.noear.solon.codecli.workspace.WorkspaceFiles;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * 应用层的两套排除规则（规则本体在 {@link IgnoreRules}，本类只负责按用途组装）。
 *
 * <ul>
 *   <li><b>排除规则</b>（{@link #compose}）：AI 文件工具（下发给引擎：ls/glob/grep、项目识别、技能文件清单）
 *   与文件面板搜索<b>共用同一套</b>：框架默认（版本库目录）+ .gitignore + 内置清单（{@link #heavyDirs()}，
 *   用户可逐项放行）+ 用户追加。用户只需理解一个「排除目录」概念，不必区分哪一项对谁生效。
 *   代价：未写进 .gitignore 的同名源码目录（如提交入库的 {@code vendor}、{@code build}）也会被 AI 遍历跳过，
 *   需要时在设置页放行；按路径直接读写不受影响。（opencode 的 AI 工具不按名字排除，这里有意不跟。）</li>
 *   <li><b>文件树规则</b>（{@link #treeRules}）：显示全部，只固定排除版本库目录与系统元数据文件
 *   （{@code .DS_Store}、{@code Thumbs.db}，与 VS Code、Zed 一致）；点号项由前端工具栏开关控制，
 *   被 .gitignore 忽略的只灰显。</li>
 * </ul>
 *
 * <p>两套规则都把附件目录 {@link WorkspaceFiles#FILES_ROOT} 登记为固定可见（藏掉会让附件功能失效），
 * 把版本库目录登记为固定排除（设置页置灰、放行无效）。</p>
 *
 * <p><b>本类只影响可见性与遍历范围，不构成任何访问控制。</b>
 * 被排除的目录仍可被 AI 的文件工具、bash、以及 {@code /web/chat/filer/*} 接口按路径直接读写；
 * 真正的读写边界由沙箱与挂载决定。</p>
 *
 * @author noear 2026-9-4
 * @see FileWatchService
 */
public final class FilerIgnoreRules {

    /** 强制可见的目录名（点号开头，但必须展示且必须可搜索） */
    private static final String[] ALWAYS_VISIBLE = {
            WorkspaceFiles.FILES_ROOT
    };

    /**
     * 常见「重目录」：依赖、构建输出、运行时缓存。
     *
     * <p>属于本产品的默认值（框架只排除版本库目录，不提供公共词表）：即设置页「内置排除目录」，
     * 并入排除规则（AI 文件工具与文件搜索），另用于递归监听。参照 deepseek-harness 的搜索默认排除与 VS Code 的 search.exclude。</p>
     */
    private static final String[] HEAVY_DIRS = {
            // 依赖目录
            "node_modules", ".pnpm-store", ".yarn", "vendor", ".venv", "venv",
            // 构建输出
            "target", "build", "dist", "coverage", ".next", ".turbo", ".gradle",
            // 运行时缓存
            "__pycache__", ".pytest_cache"
    };

    private static final Set<String> HEAVY_DIR_SET =
            Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(HEAVY_DIRS)));

    /** 文件树固定排除的系统元数据文件（操作系统写进目录里的，对用户无意义） */
    private static final String[] TREE_SYSTEM_FILES = {
            ".DS_Store", "Thumbs.db"
    };

    private static final IgnoreRules APP_DEFAULTS = compose(IgnoreRules.defaults(), null);

    /**
     * 排除规则的应用层默认（未配置时）：框架默认规则 + 全部内置清单 + 应用层固定项。
     *
     * <p>不追加任何宿主或其他工具的状态目录（{@code .soloncode}、{@code .claude}、{@code .opencode} ……），
     * 它们不由宿主替用户决定。</p>
     */
    public static IgnoreRules appDefaults() {
        return APP_DEFAULTS;
    }

    /**
     * 组装排除规则（AI 文件工具与文件搜索共用）：在给定规则上并入内置清单（扣掉用户放行的），
     * 再叠加应用层固定项。
     *
     * <p>用「少加」而不是「先加再 unignore」：用户在额外排除里写了同名目录时，放行不能把它抹掉。</p>
     *
     * @param base      框架规则（已含 .gitignore 开关与用户追加）；为 null 时从框架默认规则开始
     * @param allowDirs 用户从内置清单放行的名字
     */
    public static IgnoreRules compose(IgnoreRules base, Collection<String> allowDirs) {
        Set<String> heavy = new LinkedHashSet<>(heavyDirs());
        heavy.removeAll(IgnoreRules.normalize(allowDirs));
        return decorate((base == null ? IgnoreRules.defaults() : base).ignore(heavy));
    }

    /**
     * 叠加应用层固定项：附件目录始终可见、版本库目录始终排除。
     *
     * <p>固定项的优先级高于排除表，与调用顺序无关，调用一次即可；规则为 null 时从框架默认规则开始。</p>
     */
    public static IgnoreRules decorate(IgnoreRules rules) {
        IgnoreRules base = (rules == null) ? IgnoreRules.defaults() : rules;
        return base.alwaysVisible(Arrays.asList(ALWAYS_VISIBLE))
                .alwaysIgnored(lockedNames());
    }

    /**
     * 文件树规则：显示全部（含点号项），只固定排除版本库目录与系统元数据文件；.gitignore 只用于灰显标记。
     *
     * @param respectGitignore 是否给被 .gitignore 忽略的条目打灰显标记
     */
    public static IgnoreRules treeRules(boolean respectGitignore) {
        List<String> fixed = new ArrayList<>(lockedNames());
        fixed.addAll(Arrays.asList(TREE_SYSTEM_FILES));
        return IgnoreRules.none()
                .respectGitignore(respectGitignore)
                .alwaysVisible(Arrays.asList(ALWAYS_VISIBLE))
                .alwaysIgnored(fixed);
    }

    /**
     * 内置清单（供设置页渲染勾选框）：常见重目录 + 固定排除项，已排序。与额外排除同样作用于 AI 文件工具与文件搜索。
     *
     * <p>不落盘、不进 settings.json，永远取当前版本的默认值。固定排除项见 {@link #lockedNames()}。</p>
     */
    public static List<String> builtinNames() {
        TreeSet<String> names = new TreeSet<>(heavyDirs());
        names.addAll(lockedNames());
        return new ArrayList<>(names);
    }

    /**
     * 常见重目录（只读，保持声明顺序）：依赖、构建输出、运行时缓存。
     */
    public static List<String> heavyDirs() {
        return Collections.unmodifiableList(Arrays.asList(HEAVY_DIRS));
    }

    /** 名字是否属于常见重目录（递归监听时逐目录调用，用集合查） */
    public static boolean isHeavyDir(String name) {
        return HEAVY_DIR_SET.contains(name);
    }

    /**
     * 固定排除项（版本库目录，即框架默认表；设置页置灰，放行无效），已排序。
     */
    public static List<String> lockedNames() {
        return new ArrayList<>(new TreeSet<>(IgnoreRules.defaultIgnoredNames()));
    }

    private FilerIgnoreRules() {
    }
}
