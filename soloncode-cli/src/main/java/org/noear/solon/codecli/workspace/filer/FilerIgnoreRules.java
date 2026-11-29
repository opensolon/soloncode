package org.noear.solon.codecli.workspace.filer;

import org.noear.solon.ai.util.IgnoreRules;
import org.noear.solon.codecli.workspace.WorkspaceFiles;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

/**
 * 文件面板（展示侧 + 监听侧）的排除规则入口 —— 「树里能看见的目录，必须也在监听范围内」。
 *
 * <p>规则本体已收口到 {@link IgnoreRules}（引擎级唯一来源），本类只负责应用层的一件事：
 * 把附件目录 {@link WorkspaceFiles#FILES_ROOT} 登记为<b>强制可见</b>（藏掉会让附件功能直接失效）。</p>
 *
 * <p><b>本类不预设任何应用层自有的排除项</b>：{@code .soloncode}、{@code .claude}、{@code .opencode}
 * 这类目录名要是需要隐藏，应当由用户在设置页自行勾选，而不是由宿主替他决定。</p>
 *
 * <p><b>本类只影响可见性与文件监听范围，不构成任何访问控制。</b>
 * 被隐藏的目录仍可被 AI 的文件工具、bash、以及 {@code /web/chat/filer/*} 接口按路径直接读写；
 * 真正的读写边界由沙箱与挂载决定，不属于此处的职责。</p>
 *
 * <p>合成顺序是「框架默认 → 用户配置」，因此用户在设置页取消勾选（放行）时以用户选择为准。</p>
 *
 * @author noear 2026-9-4
 * @see FileWatchService
 */
public final class FilerIgnoreRules {

    /** 强制可见的目录名（点号开头，但必须展示且必须监听） */
    private static final String[] ALWAYS_VISIBLE = {
            WorkspaceFiles.FILES_ROOT
    };

    /**
     * 应用层默认规则：框架默认表 + 附件目录强制可见。
     *
     * <p><b>不追加任何应用层自有默认项</b>：本产品以及其他工具的状态目录（{@code .soloncode}、
     * {@code .claude}、{@code .opencode} ……）不在这里预先隐藏——排除表只该描述「技术栈通用」的
     * 目录，某个具体产品的目录名轮不到框架或宿主替用户决定。</p>
     *
     * <p>用户配置（放行/追加）应当在此基础上叠加，见 {@code WorkspaceManager#resolveIgnoreRules}。</p>
     */
    public static IgnoreRules appDefaults() {
        return IgnoreRules.defaults()
                .alwaysVisible(Arrays.asList(ALWAYS_VISIBLE));
    }

    /**
     * 兜底叠加：确保附件目录始终可见。
     *
     * <p>用于拿到的规则可能来自引擎之外（或为 null）的场景；重复调用无副作用。</p>
     */
    public static IgnoreRules decorate(IgnoreRules rules) {
        IgnoreRules base = (rules == null) ? appDefaults() : rules;
        return base.alwaysVisible(Arrays.asList(ALWAYS_VISIBLE));
    }

    /**
     * 内置清单（供设置页渲染勾选框）：就是框架默认表，已排序。
     *
     * <p>不落盘、不进 settings.json，永远取当前版本的默认值。
     * 不叠加任何应用层自有项，保证「页面上看到的每一项都来自统一排除表」。</p>
     */
    public static List<String> builtinNames() {
        return new ArrayList<>(new TreeSet<>(IgnoreRules.defaultIgnoredNames()));
    }

    /**
     * 与旧接口兼容的名称判定（不区分节点类型；监听侧删除事件拿不到类型）。
     *
     * @param name 单个路径段名称
     */
    public static boolean isIgnoredName(String name) {
        return isIgnoredName(name, true);
    }

    /**
     * 名称是否忽略（使用应用层默认规则，仅供无引擎上下文的场景兜底）。
     *
     * @param name      单个路径段名称
     * @param directory 是否目录节点（强制可见名单只对目录生效）
     */
    public static boolean isIgnoredName(String name, boolean directory) {
        return appDefaults().isIgnored(name, directory);
    }

    /**
     * 相对路径是否忽略（使用应用层默认规则，仅供无引擎上下文的场景兜底）。
     *
     * @param relative 相对于根的路径
     */
    public static boolean isIgnoredPath(Path relative) {
        return appDefaults().isIgnoredPath(relative);
    }

    private FilerIgnoreRules() {
    }
}
