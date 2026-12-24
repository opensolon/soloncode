package org.noear.solon.codecli.workspace;

import org.noear.solon.ai.mount.source.FileMountSource;
import org.noear.solon.ai.mount.source.MountSource;
import org.noear.solon.ai.harness.extension.memory.MemoryMigrator;
import org.noear.solon.codecli.config.AgentFlags;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 记忆来源（文件型记忆的两个作用域，挂载为 {@code @workspace-memory} / {@code @user-memory}）
 *
 * <ul>
 *   <li>本工作区（项目）：{@code <workspace>/<harnessHome>memory}</li>
 *   <li>跨项目（同一用户）：{@code ~/<harnessHome>memory}</li>
 * </ul>
 *
 * <p>目录沿用旧版位置；首次打开时把旧版条目（{@code shared__<key>.md}）原地迁移为新格式（原文件备份到 {@code .legacy-<日期>/}）。
 * 换成 db / http 等来源时，替换这里返回的 {@link MountSource} 即可。</p>
 */
public final class MemoryProvider {
    private static final Logger LOG = LoggerFactory.getLogger(MemoryProvider.class);

    private MemoryProvider() {
    }

    /** 本工作区（项目）记忆来源 */
    public static MountSource workspaceSource(String workspacePath) {
        return open(Paths.get(workspacePath, AgentFlags.getHarnessMemory()), "project");
    }

    /** 跨项目的用户记忆来源 */
    public static MountSource userSource() {
        return open(Paths.get(AgentFlags.getUserHome(), AgentFlags.getHarnessMemory()), "user");
    }

    private static MountSource open(Path dir, String defaultType) {
        try {
            // createDirectories 对指向有效目录的末级符号链接会抛 FileAlreadyExistsException；
            // 先判断 follows-links 的目录状态，允许 memory 目录本身使用链接/Junction。
            if (Files.isDirectory(dir) == false) {
                Files.createDirectories(dir);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to create memory storage directory: " + dir, e);
        }
        // 与工作区其它文件挂载保持一致：挂载根目录已明确限定为该作用域的 memory 目录，
        // 允许目录内通过符号链接/Junction 访问实际文件，避免 FileMountSource 默认拒绝链接后返回 Operation not permitted。
        FileMountSource source = FileMountSource.of(dir, true);
        try {
            MemoryMigrator.migrateIfNeeded(source, defaultType);
        } catch (IOException | RuntimeException e) {
            // 迁移失败不影响使用：旧文件原样留着，新格式照常读写
            LOG.warn("Legacy memory migration failed: {}: {}", dir, e.getMessage());
        }
        return source;
    }
}
