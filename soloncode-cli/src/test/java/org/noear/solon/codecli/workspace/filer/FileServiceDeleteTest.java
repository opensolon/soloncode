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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.noear.solon.ai.harness.HarnessEngine;
import org.noear.solon.ai.mount.Mount;
import org.noear.solon.ai.mount.MountType;
import org.noear.solon.ai.mount.source.FileMountSource;
import org.noear.solon.codecli.session.SessionManager;
import org.noear.solon.core.handle.Result;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * FileService.delete 单元测试（文件面板右键「删除」）。
 *
 * <p>覆盖：删文件、递归删文件夹、不能删工作区根、路径越界与 ".." 拒绝、不存在 404、
 * 符号链接只删链接不删目标、只读挂载 403、可写挂载与 @alias/ 前缀。</p>
 */
public class FileServiceDeleteTest {

    private Path tempRoot;
    private Path workspace;
    private FileService fileService;

    @BeforeEach
    public void setUp() throws Exception {
        tempRoot = Files.createTempDirectory("filer-delete-");
        workspace = Files.createDirectories(tempRoot.resolve("ws"));
        fileService = new FileService(workspace.toString(), null);
    }

    @AfterEach
    public void tearDown() throws Exception {
        if (tempRoot != null) {
            Files.walk(tempRoot)
                    .sorted((a, b) -> b.getNameCount() - a.getNameCount())
                    .forEach(p -> {
                        try {
                            Files.deleteIfExists(p);
                        } catch (Exception ignored) {
                        }
                    });
        }
    }

    private FileService serviceWithMount(String alias, Path root, boolean writable) {
        HarnessEngine engine = HarnessEngine.of(workspace.toString(), ".soloncode/")
                .sessionProvider(new SessionManager(workspace.toString()))
                .build();
        engine.addMount(Mount.builder()
                .alias(alias)
                .type(MountType.FILES)
                .source(FileMountSource.of(root, true))
                .writable(writable)
                .build());
        return new FileService(workspace.toString(), engine);
    }

    @Test
    public void delete_file() throws Exception {
        Files.createDirectories(workspace.resolve("src"));
        Files.write(workspace.resolve("src/a.txt"), "x".getBytes(StandardCharsets.UTF_8));

        Result<Map> res = fileService.delete("workspace", "src/a.txt");
        assertEquals(200, res.getCode(), res.getDescription());
        assertEquals("file", res.getData().get("type"));
        assertEquals("a.txt", res.getData().get("name"));
        assertFalse(Files.exists(workspace.resolve("src/a.txt")));
        assertTrue(Files.isDirectory(workspace.resolve("src")), "只删文件，所在目录保留");
    }

    @Test
    public void delete_directoryRecursively() throws Exception {
        Files.createDirectories(workspace.resolve("docs/sub/deep"));
        Files.write(workspace.resolve("docs/a.md"), "a".getBytes(StandardCharsets.UTF_8));
        Files.write(workspace.resolve("docs/sub/deep/b.md"), "b".getBytes(StandardCharsets.UTF_8));

        Result<Map> res = fileService.delete("workspace", "docs");
        assertEquals(200, res.getCode(), res.getDescription());
        assertEquals("directory", res.getData().get("type"));
        assertFalse(Files.exists(workspace.resolve("docs")));
        assertTrue(Files.isDirectory(workspace), "工作区本身保留");
    }

    @Test
    public void delete_workspaceRootIsRejected() throws Exception {
        Files.write(workspace.resolve("keep.txt"), "k".getBytes(StandardCharsets.UTF_8));

        assertEquals(400, fileService.delete("workspace", "").getCode());
        assertEquals(400, fileService.delete("workspace", null).getCode());
        assertEquals(400, fileService.delete("workspace", ".").getCode());
        assertEquals(400, fileService.delete("workspace", "./").getCode());
        assertEquals(400, fileService.delete("workspace", "/").getCode());
        assertTrue(Files.exists(workspace.resolve("keep.txt")));
    }

    @Test
    public void delete_traversalAndOutsideAreRejected() throws Exception {
        Path outside = tempRoot.resolve("outside.txt");
        Files.write(outside, "o".getBytes(StandardCharsets.UTF_8));

        assertEquals(400, fileService.delete("workspace", "../outside.txt").getCode());
        assertEquals(403, fileService.delete("workspace", outside.toString()).getCode());
        assertTrue(Files.exists(outside));
    }

    @Test
    public void delete_missingIsNotFound() throws Exception {
        assertEquals(404, fileService.delete("workspace", "missing.txt").getCode());
    }

    @Test
    public void delete_symlinkRemovesLinkOnly() throws Exception {
        Path outsideDir = Files.createDirectories(tempRoot.resolve("outside-dir"));
        Path outsideFile = outsideDir.resolve("secret.txt");
        Files.write(outsideFile, "s".getBytes(StandardCharsets.UTF_8));
        Path link;
        try {
            link = Files.createSymbolicLink(workspace.resolve("link"), outsideDir);
        } catch (UnsupportedOperationException | java.io.IOException e) {
            Assumptions.abort("symlink not supported: " + e.getMessage());
            return;
        }

        Result<Map> res = fileService.delete("workspace", "link");
        assertEquals(200, res.getCode(), res.getDescription());
        assertFalse(Files.exists(link, LinkOption.NOFOLLOW_LINKS));
        assertTrue(Files.exists(outsideFile), "链接目标不能被删除");
    }

    @Test
    public void delete_inReadonlyMountIsForbidden() throws Exception {
        Path mountRoot = Files.createDirectories(tempRoot.resolve("mount-ro"));
        Files.write(mountRoot.resolve("n.md"), "n".getBytes(StandardCharsets.UTF_8));
        FileService service = serviceWithMount("@ro", mountRoot, false);

        assertEquals(403, service.delete("@ro", "n.md").getCode());
        assertTrue(Files.exists(mountRoot.resolve("n.md")));
    }

    @Test
    public void delete_inWritableMount() throws Exception {
        Path mountRoot = Files.createDirectories(tempRoot.resolve("mount-rw"));
        Files.createDirectories(mountRoot.resolve("sub"));
        Files.write(mountRoot.resolve("sub/n.md"), "n".getBytes(StandardCharsets.UTF_8));
        Files.write(workspace.resolve("n.md"), "w".getBytes(StandardCharsets.UTF_8));
        FileService service = serviceWithMount("@rw", mountRoot, true);

        Result<Map> res = service.delete(null, "@rw/sub/n.md");
        assertEquals(200, res.getCode(), res.getDescription());
        assertFalse(Files.exists(mountRoot.resolve("sub/n.md")));
        assertTrue(Files.exists(workspace.resolve("n.md")), "必须删挂载里的，而不是默认工作区的同名文件");

        assertEquals(400, service.delete("@rw", "").getCode(), "不能删挂载根");
        assertTrue(Files.isDirectory(mountRoot));
    }
}
