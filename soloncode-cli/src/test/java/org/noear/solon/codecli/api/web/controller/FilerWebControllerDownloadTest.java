package org.noear.solon.codecli.api.web.controller;

import org.junit.jupiter.api.Test;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Param;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * /web/chat/filer/download：附件文件名编码与传参契约。
 */
public class FilerWebControllerDownloadTest {

    @Test
    public void chineseAndSpacesAreKeptInFilenameStar() {
        String header = FilerWebController.contentDisposition("周报 v2.pdf");
        assertTrue(header.startsWith("attachment; "));
        // ASCII 兜底：非 ASCII 字符替换为下划线，空格保留
        assertTrue(header.contains("filename=\"__ v2.pdf\""), header);
        // RFC 5987：空格编码为 %20（不是 +）
        assertTrue(header.contains("filename*=UTF-8''%E5%91%A8%E6%8A%A5%20v2.pdf"), header);
    }

    @Test
    public void quotesCannotBreakOutOfHeader() {
        String header = FilerWebController.contentDisposition("a\"b\\c.txt");
        assertTrue(header.contains("filename=\"a_b_c.txt\""), header);
        assertFalse(header.contains("a\"b"));
    }

    @Test
    public void mountIsOptionalPathRequired() throws Exception {
        Method m = null;
        for (Method x : FilerWebController.class.getDeclaredMethods()) {
            Mapping mapping = x.getAnnotation(Mapping.class);
            if (mapping != null && "/web/chat/filer/download".equals(mapping.value())) {
                m = x;
            }
        }
        assertNotNull(m, "download endpoint missing");
        for (Parameter p : m.getParameters()) {
            Param param = p.getAnnotation(Param.class);
            if (param == null) continue;
            if ("mount".equals(param.value())) assertFalse(param.required());
            if ("path".equals(param.value())) assertTrue(param.required());
        }
        assertEquals(3, m.getParameterCount());
    }
}
