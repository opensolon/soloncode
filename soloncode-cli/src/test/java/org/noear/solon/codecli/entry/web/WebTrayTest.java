package org.noear.solon.codecli.entry.web;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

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
    void onlyExactSwitchEnablesTray() {
        System.setProperty(WebTray.PROP_TRAY, "1");
        assertFalse(WebTray.requested());
        System.setProperty(WebTray.PROP_TRAY, "TRUE");
        assertTrue(WebTray.requested());
    }

    @Test
    void trayIconResourceShipsInJar() {
        // 托盘与网页图标共用同一张图，资源改名会让托盘静默消失
        assertNotNull(WebTray.class.getResource("/static/img/soloncode-tray.png"));
    }
}
