package org.noear.solon.codecli.entry.web;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WebTrayTest {
    @AfterEach
    void clearProperty() {
        System.clearProperty(WebTray.PROP_TRAY);
    }

    @Test
    void terminalWebModeDoesNotInstallTray() {
        // 终端里运行 soloncode web 不带开关：不碰 AWT，也不会执行退出动作
        AtomicBoolean quit = new AtomicBoolean();
        assertFalse(WebTray.requested());
        assertFalse(WebTray.installIfRequested("http://localhost:4808/", () -> quit.set(true)));
        assertFalse(quit.get());
    }

    @Test
    void windowsUsesPowerShellTrayHostInsteadOfAwtPopup() {
        String oldOsName = System.getProperty("os.name");
        try {
            System.setProperty("os.name", "Windows 11");
            System.setProperty(WebTray.PROP_TRAY, "true");
            AtomicBoolean quit = new AtomicBoolean();
            assertFalse(WebTray.installIfRequested("http://localhost:4808/", () -> quit.set(true)));
            assertFalse(quit.get());
        } finally {
            if (oldOsName == null) { System.clearProperty("os.name"); }
            else { System.setProperty("os.name", oldOsName); }
        }
    }

    @Test
    void onlyExactSwitchEnablesTray() {
        System.setProperty(WebTray.PROP_TRAY, "1");
        assertFalse(WebTray.requested());
        System.setProperty(WebTray.PROP_TRAY, "TRUE");
        assertTrue(WebTray.requested());
    }

    @Test
    void trayMenuFollowsChineseOrEnglishSystemLocale() {
        assertEquals("打开", WebTray.menuOpenText(java.util.Locale.SIMPLIFIED_CHINESE));
        assertEquals("退出", WebTray.menuQuitText(java.util.Locale.CHINESE));
        assertEquals("Open", WebTray.menuOpenText(java.util.Locale.US));
        assertEquals("Quit", WebTray.menuQuitText(java.util.Locale.UK));
        // 其他语言使用英文回退，避免未验证字体环境下显示异常。
        assertEquals("Open", WebTray.menuOpenText(java.util.Locale.JAPANESE));
    }

    @Test
    void trayIconResourceShipsInJar() {
        // 托盘与网页图标共用同一张图，资源改名会让托盘静默消失
        assertNotNull(WebTray.class.getResource("/static/img/soloncode-tray.png"));
    }
}
