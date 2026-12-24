#!/bin/bash
# =============================================
#  SolonCode Web 快捷方式（macOS / Linux）
#
#  用法：shortcut.sh create | remove
#    create  macOS：~/Applications/SolonCode Web.app（启动台、聚焦搜索里能找到，可拖到程序坞）
#            Linux：应用菜单（~/.local/share/applications）+ 桌面上各一个 "SolonCode Web"；
#                   没有图形桌面（如服务器）时跳过
#    remove  删除上面创建的快捷方式（只删本脚本创建的，按内容核对）
#
#  快捷方式运行同目录的 soloncode-web.sh：已在运行就打开浏览器，否则后台启动 Web 服务。
#  调用方：install.sh（create，SOLONCODE_SHORTCUT=skip 时不调用）、uninstall.sh（remove）。
# =============================================

if [ -z "${BASH_VERSION:-}" ]; then
    exec bash "$0" "$@"
fi

NAME="SolonCode Web"
BUNDLE_ID="org.noear.soloncode.web"
BIN_DIR="$(cd "$(dirname "$0")" && pwd)"
LAUNCHER="$BIN_DIR/soloncode-web.sh"
ICON_DIR="$BIN_DIR/icons"

MAC_APP="$HOME/Applications/$NAME.app"
LINUX_APPS_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/applications"
LINUX_ENTRY="soloncode-web.desktop"

# Linux 桌面目录：跟随系统语言（如“桌面”），取不到时用 ~/Desktop
linux_desktop_dir() {
    local dir=""
    if command -v xdg-user-dir >/dev/null 2>&1; then
        dir=$(xdg-user-dir DESKTOP 2>/dev/null)
    fi
    # xdg-user-dir 没配置时会返回主目录本身，不能把快捷方式放到主目录
    if [ -z "$dir" ] || [ "$dir" = "$HOME" ]; then
        dir="$HOME/Desktop"
    fi
    printf '%s\n' "$dir"
}

# 有没有图形桌面：服务器、容器、SSH 会话里不创建
linux_has_desktop() {
    [ -n "${DISPLAY:-}" ] || [ -n "${WAYLAND_DISPLAY:-}" ] || [ -n "${XDG_CURRENT_DESKTOP:-}" ] && return 0
    command -v xdg-open >/dev/null 2>&1 && [ -d "$LINUX_APPS_DIR" ] && return 0
    return 1
}

# .desktop 的 Exec 参数：带空格要加引号；引号内的 " ` $ \ 要转义，% 要写成 %%
desktop_exec_arg() {
    local value="$1"
    value=${value//\\/\\\\}
    value=${value//\"/\\\"}
    value=${value//\`/\\\`}
    value=${value//\$/\\\$}
    value=${value//%/%%}
    printf '"%s"' "$value"
}

# 是不是本脚本创建的（remove 只删自己的东西）
is_our_desktop_entry() {
    [ -f "$1" ] && grep -q 'soloncode-web.sh' "$1" 2>/dev/null
}

create_mac() {
    local tmp
    if [ ! -f "$ICON_DIR/soloncode-dock.icns" ]; then
        echo "      [Warn] $ICON_DIR/soloncode-dock.icns not found; the app will use the regular icon"
    fi
    mkdir -p "$HOME/Applications" || return 1
    # 用系统 osacompile 生成真正常驻的 AppleScript applet：Dock 归属 .app，而非退出后残留的 Java 项。
    command -v osacompile >/dev/null 2>&1 || { echo "      [Warn] osacompile is unavailable; cannot create a native macOS app"; return 1; }
    tmp=$(mktemp -d "$HOME/Applications/.soloncode-web.XXXXXX") || return 1
    # run / reopen：启动或打开浏览器（应用已在运行时点 Dock 走 reopen）。
    # idle：每 3 秒查一次服务，服务停了（托盘“退出”、启动失败、被 stop）就跟着退出，Dock 小点消失。
    # 不用 property / global 保存状态：applet 退出时会把它们写回 bundle，破坏签名。
    cat > "$tmp/StayOpen.applescript" <<'APPLESCRIPT_EOF'
on run
    launchWeb()
end run

on reopen
    launchWeb()
end reopen

on launchWeb()
    do shell script "mkdir -p \"$HOME/.soloncode\" && date +%s > \"$HOME/.soloncode/web-app-launch\"; /bin/bash \"$HOME/.soloncode/bin/soloncode-web.sh\" start >/dev/null 2>&1 &"
end launchWeb

on idle
    try
        do shell script "/bin/bash \"$HOME/.soloncode/bin/soloncode-web.sh\" status >/dev/null 2>&1"
    on error
        quit
    end try
    return 3
end idle

on quit
    try
        do shell script "/bin/bash \"$HOME/.soloncode/bin/soloncode-web.sh\" stop-shortcut >/dev/null 2>&1"
    end try
    continue quit
end quit
APPLESCRIPT_EOF
    osacompile -s -o "$tmp/$NAME.app" "$tmp/StayOpen.applescript" >/dev/null 2>&1 || { rm -rf "$tmp"; echo "      [Warn] Could not compile the macOS app launcher"; return 1; }
    rm -f "$tmp/StayOpen.applescript"
    local app="$tmp/$NAME.app"
    mkdir -p "$app/Contents/Resources" || { rm -rf "$tmp"; return 1; }
    local plist="$app/Contents/Info.plist"
    local pb=/usr/libexec/PlistBuddy
    "$pb" -c "Set :CFBundleName $NAME" "$plist" >/dev/null 2>&1 || { rm -rf "$tmp"; echo "      [Warn] Could not configure the macOS app bundle"; return 1; }
    # osacompile sets CFBundleIconName=applet and embeds applet.icns; replace both references so LaunchServices/Dock use our icon.
    "$pb" -c "Delete :CFBundleIconName" "$plist" >/dev/null 2>&1 || true
    "$pb" -c "Set :CFBundleIconFile soloncode-dock.icns" "$plist" >/dev/null 2>&1 || { rm -rf "$tmp"; echo "      [Warn] Could not configure the macOS app icon"; return 1; }
    "$pb" -c "Add :CFBundleIdentifier string $BUNDLE_ID" "$plist" >/dev/null 2>&1 || "$pb" -c "Set :CFBundleIdentifier $BUNDLE_ID" "$plist" >/dev/null 2>&1
    "$pb" -c "Add :CFBundleDisplayName string $NAME" "$plist" >/dev/null 2>&1 || true
    "$pb" -c "Add :CFBundleShortVersionString string 1.0" -c "Add :CFBundleVersion string 1" -c "Add :NSHighResolutionCapable bool true" "$plist" >/dev/null 2>&1 || true
    # macOS 隐私保护（TCC）：osacompile 生成的 applet 只有 AppleEvents 等用途说明，缺少“桌面/文稿/下载”三项。
    # 以 applet 为责任进程启动的后台服务（soloncode web）读取 ~/Desktop 等工作区时会被系统直接拒绝
    # （Operation not permitted，且不弹提示）；补上用途说明后系统才会弹出授权询问，用户允许即可正常访问。
    "$pb" -c "Add :NSDesktopFolderUsageDescription string SolonCode Web needs access to files in your Desktop folder to open workspaces you choose there." "$plist" >/dev/null 2>&1 || "$pb" -c "Set :NSDesktopFolderUsageDescription SolonCode Web needs access to files in your Desktop folder to open workspaces you choose there." "$plist" >/dev/null 2>&1 || true
    "$pb" -c "Add :NSDocumentsFolderUsageDescription string SolonCode Web needs access to files in your Documents folder to open workspaces you choose there." "$plist" >/dev/null 2>&1 || "$pb" -c "Set :NSDocumentsFolderUsageDescription SolonCode Web needs access to files in your Documents folder to open workspaces you choose there." "$plist" >/dev/null 2>&1 || true
    "$pb" -c "Add :NSDownloadsFolderUsageDescription string SolonCode Web needs access to files in your Downloads folder to open workspaces you choose there." "$plist" >/dev/null 2>&1 || "$pb" -c "Set :NSDownloadsFolderUsageDescription SolonCode Web needs access to files in your Downloads folder to open workspaces you choose there." "$plist" >/dev/null 2>&1 || true
    if [ -f "$ICON_DIR/soloncode-dock.icns" ]; then
        cp "$ICON_DIR/soloncode-dock.icns" "$app/Contents/Resources/soloncode-dock.icns"
        # The applet executable/asset catalog can still select its bundled default icon; replace that too.
        cp "$ICON_DIR/soloncode-dock.icns" "$app/Contents/Resources/applet.icns"
    fi
    # 修改 osacompile 生成的 bundle 后重新做临时签名，否则 macOS 可能忽略图标或把它当成损坏 App。
    xattr -cr "$tmp" 2>/dev/null
    if command -v codesign >/dev/null 2>&1; then
        codesign --force --deep --sign - "$app" >/dev/null 2>&1 || {
            rm -rf "$tmp"
            echo "      [Warn] Could not sign the macOS app bundle"
            return 1
        }
    fi

    # 目标路径可能本身是指向用户数据的 symlink：绝不递归跟随，原子替换链接本身。
    if [ -L "$MAC_APP" ]; then
        rm -f "$MAC_APP"
    elif [ -e "$MAC_APP" ] && ! mac_app_is_ours; then
        rm -rf "$tmp"
        echo "      [Warn] $MAC_APP exists and was not created by SolonCode; left unchanged"
        return 1
    elif [ -e "$MAC_APP" ]; then
        # 常驻 applet 可能还在运行：先让它执行 quit handler（停止自启的 Web 服务），再替换 bundle。
        osascript -e "tell application id \"$BUNDLE_ID\" to quit" >/dev/null 2>&1 || true
        rm -rf "$MAC_APP" || { rm -rf "$tmp"; return 1; }
    fi
    mv "$app" "$MAC_APP" || { rm -rf "$tmp"; return 1; }
    rm -rf "$tmp"
    # 让启动台、聚焦搜索立即认出新图标
    local lsregister="/System/Library/Frameworks/CoreServices.framework/Frameworks/LaunchServices.framework/Support/lsregister"
    [ -x "$lsregister" ] && "$lsregister" -f "$MAC_APP" >/dev/null 2>&1
    touch "$MAC_APP"
    echo "      Created: $MAC_APP"
}

mac_app_is_ours() {
    grep -q "$BUNDLE_ID" "$MAC_APP/Contents/Info.plist" 2>/dev/null
}

remove_mac() {
    if [ -d "$MAC_APP" ] && mac_app_is_ours; then
        osascript -e "tell application id \"$BUNDLE_ID\" to quit" >/dev/null 2>&1 || true
        rm -rf "$MAC_APP" && echo "      Removed: $MAC_APP"
    fi
}

write_desktop_entry() {
    local file="$1"
    local exec_line icon
    exec_line="bash $(desktop_exec_arg "$LAUNCHER")"
    icon="$ICON_DIR/soloncode.png"
    cat > "$file" <<DESKTOP_EOF
[Desktop Entry]
Type=Application
Version=1.0
Name=$NAME
GenericName=AI Coding Agent
Comment=Open SolonCode in your browser
Exec=$exec_line start
Icon=$icon
Terminal=false
StartupNotify=false
Categories=Development;IDE;
Keywords=SolonCode;AI;Agent;Code;
Actions=stop;

[Desktop Action stop]
Name=Stop SolonCode Web
Exec=$exec_line stop
DESKTOP_EOF
    chmod 755 "$file"
}

create_linux() {
    local desktop_dir desktop_file
    if ! linux_has_desktop; then
        echo "      No desktop environment detected; skipped"
        return 0
    fi
    mkdir -p "$LINUX_APPS_DIR" || return 1
    if [ -e "$LINUX_APPS_DIR/$LINUX_ENTRY" ] && ! is_our_desktop_entry "$LINUX_APPS_DIR/$LINUX_ENTRY"; then
        echo "      [Warn] $LINUX_APPS_DIR/$LINUX_ENTRY exists and was not created by SolonCode; left unchanged"
    else
        write_desktop_entry "$LINUX_APPS_DIR/$LINUX_ENTRY" || return 1
        if command -v update-desktop-database >/dev/null 2>&1; then
            update-desktop-database "$LINUX_APPS_DIR" >/dev/null 2>&1 || true
        fi
        echo "      Created: $LINUX_APPS_DIR/$LINUX_ENTRY (application menu)"
    fi

    desktop_dir=$(linux_desktop_dir)
    if [ -d "$desktop_dir" ]; then
        desktop_file="$desktop_dir/$LINUX_ENTRY"
        if [ -e "$desktop_file" ] && ! is_our_desktop_entry "$desktop_file"; then
            echo "      [Warn] $desktop_file exists and was not created by SolonCode; left unchanged"
        else
            write_desktop_entry "$desktop_file" || return 1
            # GNOME 桌面上的 .desktop 要标记为可信才能双击运行
            command -v gio >/dev/null 2>&1 && gio set "$desktop_file" metadata::trusted true >/dev/null 2>&1
            echo "      Created: $desktop_file (desktop)"
        fi
    fi
}

remove_linux() {
    local file
    for file in "$LINUX_APPS_DIR/$LINUX_ENTRY" "$(linux_desktop_dir)/$LINUX_ENTRY" "$HOME/Desktop/$LINUX_ENTRY"; do
        if is_our_desktop_entry "$file"; then
            rm -f "$file" && echo "      Removed: $file"
        fi
    done
    if command -v update-desktop-database >/dev/null 2>&1; then
        update-desktop-database "$LINUX_APPS_DIR" >/dev/null 2>&1 || true
    fi
    return 0
}

case "$(uname -s)" in
    Darwin) OS=mac ;;
    Linux) OS=linux ;;
    *) OS=other ;;
esac

case "${1:-}" in
    create)
        if [ ! -f "$LAUNCHER" ]; then
            echo "      [Warn] $LAUNCHER not found; shortcuts were not created"
            exit 1
        fi
        case "$OS" in
            mac) create_mac ;;
            linux) create_linux ;;
            *) echo "      Shortcuts are not supported on $(uname -s); skipped" ;;
        esac
        ;;
    remove)
        case "$OS" in
            mac) remove_mac ;;
            linux) remove_linux ;;
        esac
        exit 0
        ;;
    *)
        echo "Usage: shortcut.sh create | remove"
        exit 2
        ;;
esac
