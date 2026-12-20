package org.noear.solon.codecli.api.web;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 模型常在两次工具调用之间只输出一个空格。若为它新建正文节点，节点渲染为空却仍占 padding/margin，
 * 执行过程折叠后这些空节点叠成一段空白（且 finishStream 因带 data-md-raw 不会回收）。
 * 约定：纯空白不开新 text run，先暂存，等有实际文字时原样拼回；转入思考/工具则丢弃。
 */
public class WhitespaceTextRunWebContractTest {
    @Test
    public void whitespaceOnlyChunkDoesNotOpenTextRun() throws IOException {
        String js = resourceText("/static/js/chat/chat-message.js");
        int fn = js.indexOf("function appendContentChunk(");
        int end = js.indexOf("\nfunction ", fn + 1);
        assertTrue(fn >= 0 && end > fn, "缺少 appendContentChunk");
        String body = js.substring(fn, end);

        int guard = body.indexOf("if (!/\\S/.test(clean))");
        int stash = body.indexOf("group.pendingTextWhitespace = (group.pendingTextWhitespace || '') + clean;");
        int prepend = body.indexOf("clean = group.pendingTextWhitespace + clean;");
        int create = body.indexOf("run = { el: $('<div>').addClass('md-content reason-group-text')[0]");
        assertTrue(guard >= 0 && stash > guard && prepend > stash && create > prepend,
                "纯空白必须在新建 text run 之前被暂存，并在有实际文字时拼回（不得 trim 丢弃）");

        int activeCheck = body.indexOf("if (group.activeKind !== 'text' || !run) {");
        assertTrue(activeCheck >= 0 && activeCheck < guard,
                "空白暂存只针对开新 run 的情形，连续正文内部的空白仍需直接追加");
    }

    @Test
    public void stashIsDroppedWhenGroupSwitchesToThinkingOrTool() throws IOException {
        String js = resourceText("/static/js/chat/chat-message.js");
        assertTrue(js.contains("group.pendingTextWhitespace = '';\n    group.activeKind = 'reason';"),
                "转入思考时须丢弃暂存空白");
        assertTrue(js.contains("group.pendingTextWhitespace = '';\n        group.activeKind = 'tool';"),
                "转入工具调用时须丢弃暂存空白");
    }

    private static String resourceText(String path) throws IOException {
        try (InputStream in = WhitespaceTextRunWebContractTest.class.getResourceAsStream(path)) {
            if (in == null) throw new IOException("Missing resource: " + path);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = in.read(buffer)) >= 0; ) out.write(buffer, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
