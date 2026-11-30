package org.noear.solon.codecli.workspace.filer;

import org.noear.solon.ai.ignore.IgnoreRules;
import org.noear.solon.codecli.workspace.WorkspaceFiles;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

/**
 * 文件面板（展示侧 + 监听侧）的排除规则入口 —— 「树里能看见的目录，必须也在监听范围内」。
 *
 * <p>规则本体已收口到 {@link IgnoreRules}（引擎级唯一来源），本类只负责应用层的两件事：</p>
 * <ul>
 *   <li>把附件目录 {@link WorkspaceFiles#FILES_ROOT} 登记为<b>强制可见</b>（藏掉会让附件功能直接失效）；</li>
 *   <li>把版本库目录（{@code .git .svn .hg}）登记为<b>固定排除</b>：参照 opencode / deepseek-harness，
 *   AI 搜索与文件树都不进版本库内部（对象文件多、对用户无意义），设置页置灰、放行无效。</li>
 * </ul>
 *
 * <p><b>本类不预设任何应用层自有的排除项</b>：{@code .soloncode}、{@code .claude}、{@code .opencode}
 * 这类目录名要是需要隐藏，应当由用户在设置页自行勾选，而不是由宿主替他决定。</p>
 *
 * <p><b>本类只影响可见性与文件监听范围，不构成任何访问控制。</b>
 * 被隐藏的目录仍可被 AI 的文件工具、bash、以及 {@code /web/chat/filer/*} 接口按路径直接读写；
 * 真正的读写边界由沙箱与挂载决定，不属于此处的职责。</p>
 *
 * <p>合成见 {@code WorkspaceManager#resolveIgnoreRules}：框架默认 → 用户配置 → {@link #decorate}（只调一次），
 * 结果下发给引擎与文件监听，消费方直接使用，不再重复叠加。</p>
 *
 * @author noear 2026-9-4
 * @see FileWatchService
 */
public final class FilerIgnoreRules {

    /** 强制可见的目录名（点号开头，但必须展示且必须监听） */
    private static final String[] ALWAYS_VISIBLE = {
            WorkspaceFiles.FILES_ROOT
    };

    /** 固定排除的版本库目录（设置页置灰，放行无效） */
    private static final String[] LOCKED_IGNORED = {
            ".git", ".svn", ".hg"
    };

    private static final IgnoreRules APP_DEFAULTS = decorate(IgnoreRules.defaults());

    /**
     * 应用层默认规则：框架默认规则 + 应用层固定项（附件目录可见、版本库目录排除）。
     *
     * <p><b>不追加任何应用层自有默认项</b>：本产品以及其他工具的状态目录（{@code .soloncode}、
     * {@code .claude}、{@code .opencode} ……）不在这里预先隐藏——排除表只该描述「技术栈通用」的
     * 目录，某个具体产品的目录名轮不到框架或宿主替用户决定。</p>
     *
     * <p>用户配置（放行/追加）应当在此基础上叠加，见 {@code WorkspaceManager#resolveIgnoreRules}。</p>
     */
    public static IgnoreRules appDefaults() {
        return APP_DEFAULTS;
    }

    /**
     * 叠加应用层固定项：附件目录始终可见、版本库目录始终排除。
     *
     * <p>固定项的优先级高于排除表，与调用顺序无关，调用一次即可；规则为 null 时从框架默认规则开始。</p>
     */
    public static IgnoreRules decorate(IgnoreRules rules) {
        IgnoreRules base = (rules == null) ? IgnoreRules.defaults() : rules;
        return base.alwaysVisible(Arrays.asList(ALWAYS_VISIBLE))
                .alwaysIgnored(Arrays.asList(LOCKED_IGNORED));
    }

    /**
     * 内置清单（供设置页渲染勾选框）：框架默认表 + 固定排除项，已排序。
     *
     * <p>不落盘、不进 settings.json，永远取当前版本的默认值。固定排除项见 {@link #lockedNames()}。</p>
     */
    public static List<String> builtinNames() {
        TreeSet<String> names = new TreeSet<>(IgnoreRules.defaultIgnoredNames());
        names.addAll(Arrays.asList(LOCKED_IGNORED));
        return new ArrayList<>(names);
    }

    /**
     * 固定排除项（设置页置灰；放行无效）。
     */
    public static List<String> lockedNames() {
        return new ArrayList<>(new TreeSet<>(Arrays.asList(LOCKED_IGNORED)));
    }

    private FilerIgnoreRules() {
    }
}
