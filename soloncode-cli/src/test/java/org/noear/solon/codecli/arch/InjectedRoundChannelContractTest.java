/*
 * Copyright 2017-2026 noear.org and authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *   https://www.apache.org/licenses/LICENSE-2.0
 */
package org.noear.solon.codecli.arch;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 后台轮次统一由各入口的 HarnessHost 认领 ProgramInbox 输入，并经同一 handle 链处理。
 * 此测试锁定三个入口归属配置与生产代码不再保留旧 Executor 适配。
 */
class InjectedRoundChannelContractTest {
    private static final Path SRC = Paths.get("src/main/java/org/noear/solon/codecli");

    @Test
    void everyEntryClaimsOnlyItsOwnedSessionsForProgramRuns() throws IOException {
        assertSourceRegisters(SRC.resolve("entry/cli/CliShell.java"),
                ".programRuns(SessionIdOwnership::isCli)", "CLI 未认领自己的后台轮次");
        assertSourceRegisters(SRC.resolve("api/web/WebGate.java"),
                ".programRuns(SessionIdOwnership::isWeb)", "Web 未认领自己的后台轮次");
        assertSourceRegisters(SRC.resolve("api/desktop/WsGate.java"),
                ".programRuns(SessionIdOwnership::isDesktop)", "桌面未认领自己的后台轮次");
    }

    @Test
    void productionCodeDoesNotRetainRemovedRoundExecutorsOrTaskReportAttribute() throws IOException {
        List<String> forbidden = java.util.Arrays.asList(
                "addExecutor(", "defaultExecutor(", "GoalExecutor", "LoopExecutor", "ATTR_TASK_REPORT", "withTaskReport(");
        List<String> violations = new ArrayList<>();
        try (java.util.stream.Stream<Path> files = Files.walk(SRC)) {
            for (Path file : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator) {
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    String trimmed = lines.get(i).trim();
                    if (trimmed.startsWith("*") || trimmed.startsWith("//") || trimmed.startsWith("/*")) continue;
                    for (String token : forbidden) {
                        if (trimmed.contains(token)) violations.add(file + ":" + (i + 1) + ": " + trimmed);
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(), "下游生产代码仍依赖已删除的后台 Executor 协议：" + violations);
    }

    /**
     * 后台轮次通道只用模块常量比较（GoalExtension.SOURCE_GOAL / LoopExtension.SOURCE_LOOP / TaskTalent.SOURCE_TASK_NOTICE），
     * 且入口不得把程序轮来源改写成展示名——否则 getProgramChannel() 在各入口取值不同，按常量比较会静默失效。
     */
    @Test
    void programChannelsAreComparedByConstantsAndNotRewritten() throws IOException {
        List<String> literals = java.util.Arrays.asList("\"goal\"", "\"loop\"", "\"task_notification\"", "\"Goal\"", "\"Loop\"");
        List<String> violations = new ArrayList<>();
        try (java.util.stream.Stream<Path> files = Files.walk(SRC)) {
            for (Path file : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator) {
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    String trimmed = lines.get(i).trim();
                    if (trimmed.startsWith("*") || trimmed.startsWith("//") || trimmed.startsWith("/*")) continue;
                    boolean channelRead = trimmed.contains("getProgramChannel()") || trimmed.contains("getOrigin().getChannel()");
                    if (channelRead) {
                        for (String literal : literals) {
                            if (trimmed.contains(literal)) violations.add(file + ":" + (i + 1) + ": " + trimmed);
                        }
                    }
                    if (trimmed.contains("in.origin(") && trimmed.contains("programLabel(")) {
                        violations.add(file + ":" + (i + 1) + ": " + trimmed);
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(), "后台轮次通道应按模块常量比较、且不得改写来源：" + violations);
    }

    @Test
    void workspaceLoopConfigurationDoesNotToggleAHostExecutorFallback() throws IOException {
        String manager = new String(Files.readAllBytes(SRC.resolve("workspace/WorkspaceManager.java")), StandardCharsets.UTF_8);
        assertTrue(!manager.contains("defaultExecutor(") && !manager.contains("addExecutor("),
                "后台轮次由入口 HarnessHost 的 programRuns 统一认领，不应有 WorkspaceManager 兜底注册");
        assertTrue(manager.contains("extensionAdd(loopExtension)"), "loop 持久化与调度扩展仍应装配");
    }

    private static void assertSourceRegisters(Path file, String snippet, String message) throws IOException {
        assertTrue(Files.exists(file), "源码不存在：" + file);
        boolean found = false;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String trimmed = line.trim();
            if (trimmed.startsWith("*") || trimmed.startsWith("//") || trimmed.startsWith("/*")) continue;
            found |= trimmed.contains(snippet);
        }
        assertTrue(found, message + "（未找到：" + snippet + "，文件：" + file + "）");
    }
}
