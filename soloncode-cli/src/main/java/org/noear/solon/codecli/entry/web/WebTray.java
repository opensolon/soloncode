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
package org.noear.solon.codecli.entry.web;

import org.noear.solon.codecli.util.OsOpenUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.GraphicsEnvironment;
import java.awt.Image;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.io.InputStream;
import java.net.URL;

/**
 * 桌面快捷方式启动的 Web 版托盘图标：后台运行没有窗口，托盘是用户打开界面与退出的入口。
 *
 * <p>只在启动器传入 {@code -Dsoloncode.tray=true}（桌面快捷方式）时启用；终端里运行
 * {@code soloncode web} 用 Ctrl+C 退出，不加托盘。没有图形界面或系统不支持托盘
 * （如未装扩展的 GNOME）时静默跳过，不影响 Web 服务。</p>
 *
 * <p>菜单语言跟随系统默认语言：中文显示简短中文菜单，其他语言使用简短英文，减少不同桌面环境下的字体显示问题。</p>
 */
public final class WebTray {
    private static final Logger LOG = LoggerFactory.getLogger(WebTray.class);

    /** 启动器传入的开关（系统属性） */
    public static final String PROP_TRAY = "soloncode.tray";

    static final String TOOLTIP = "SolonCode Web";
    static final String MENU_OPEN = menuOpenText(java.util.Locale.getDefault());
    static final String MENU_QUIT = menuQuitText(java.util.Locale.getDefault());

    // 与 soloncode-desktop 的 128x128 应用图标一致，单独作为 tray resource 打进 jar。
    private static final String ICON_RESOURCE = "/static/img/soloncode-tray.png";

    private WebTray() {
    }

    static String menuOpenText(java.util.Locale locale) {
        return isChineseLocale(locale) ? "打开" : "Open";
    }

    static String menuQuitText(java.util.Locale locale) {
        return isChineseLocale(locale) ? "退出" : "Quit";
    }

    private static boolean isChineseLocale(java.util.Locale locale) {
        return locale != null && "zh".equalsIgnoreCase(locale.getLanguage());
    }

    /** 启动器是否要求托盘 */
    static boolean requested() {
        return "true".equalsIgnoreCase(System.getProperty(PROP_TRAY));
    }

    /**
     * 按需安装托盘图标。
     *
     * @param url  “打开”菜单与双击图标时打开的地址
     * @param quit “退出”菜单的动作（在后台线程里执行，应结束进程）
     * @return 是否真的装上了托盘
     */
    public static boolean installIfRequested(String url, Runnable quit) {
        if (requested() == false) {
            return false;
        }

        try {
            // Windows 由发布包中的 WinForms NotifyIcon 承载常驻托盘和现代 Unicode 菜单；
            // Java AWT PopupMenu 在部分 Windows 字体/区域设置下会乱码且样式陈旧。
            if (System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).startsWith("windows")) {
                return false;
            }
            if (GraphicsEnvironment.isHeadless() || SystemTray.isSupported() == false) {
                LOG.info("System tray is not available; quit SolonCode Web with 'soloncode-web.sh stop' or the task manager");
                return false;
            }

            Image image = loadIcon();
            if (image == null) {
                LOG.warn("Tray icon resource not found: {}", ICON_RESOURCE);
                return false;
            }

            PopupMenu menu = new PopupMenu();
            MenuItem openItem = new MenuItem(MENU_OPEN);
            openItem.addActionListener(e -> open(url));
            MenuItem quitItem = new MenuItem(MENU_QUIT);
            menu.add(openItem);
            menu.addSeparator();
            menu.add(quitItem);

            TrayIcon icon = new TrayIcon(image, TOOLTIP, menu);
            icon.setImageAutoSize(true);
            // Windows 上双击托盘图标触发
            icon.addActionListener(e -> open(url));

            SystemTray tray = SystemTray.getSystemTray();
            quitItem.addActionListener(e -> {
                tray.remove(icon);
                // 退出会停止容器，不能占用 AWT 事件线程
                Thread thread = new Thread(quit, "soloncode-tray-quit");
                thread.setDaemon(false);
                thread.start();
            });

            tray.add(icon);
            LOG.info("System tray icon installed: right-click it to open or quit SolonCode Web");
            return true;
        } catch (Throwable e) {
            // 托盘只是便利入口，任何失败都不能影响 Web 服务
            LOG.warn("Failed to install the system tray icon: {}", e.getMessage());
            return false;
        }
    }

    private static Image loadIcon() throws Exception {
        URL resource = WebTray.class.getResource(ICON_RESOURCE);
        if (resource == null) {
            return null;
        }
        try (InputStream in = resource.openStream()) {
            return ImageIO.read(in);
        }
    }

    private static void open(String url) {
        try {
            OsOpenUtil.openBrowser(url);
        } catch (Throwable e) {
            LOG.warn("Failed to open browser: {}", e.getMessage());
        }
    }
}
