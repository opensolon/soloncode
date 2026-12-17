package org.noear.solon.codecli.api.web;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertTrue;

class NavigationTabHeightWebContractTest {
    @Test
    void settingsAndOtherTabsUseConsistent34PixelHeight() throws IOException {
        String settingsCss = resource("/static/css/settings.css");
        String appCss = resource("/static/css/app.css");

        assertTrue(settingsCss.contains(".settings-tab { width: 100%; height: 34px; min-height: 34px;"),
                "设置侧栏 tab 高度应统一为 34px");
        assertTrue(appCss.contains(".other-tab {\n    flex: 0 0 auto;\n    height: 34px;"),
                "其它面板的 tab 高度也应统一为 34px");
        assertTrue(appCss.contains(".other-tab { padding: 0 8px; font-size: var(--fs-sm); }"),
                "移动端其它面板 tab 不能因垂直 padding 撑高");
    }

    private String resource(String path) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(path)) {
            if (in == null) throw new IOException("Missing resource: " + path);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int length;
            while ((length = in.read(buffer)) >= 0) out.write(buffer, 0, length);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
