#!/bin/bash
# =============================================
#  SolonCode Web launcher (macOS / Linux)，桌面快捷方式与应用菜单调用它。
#
#  用法：soloncode-web.sh [start | stop | stop-shortcut | status]
#    start（默认）  4808 上已有 SolonCode：只打开浏览器；没有：在后台启动 Web 服务（带托盘图标），
#                   服务就绪后由它自己打开浏览器。工作目录是用户主目录，启动时只显示工作区选择面板。
#    stop           停止 4808 上的 SolonCode Web（托盘不可用的桌面环境、卸载时用）。
#    stop-shortcut  只停由快捷方式启动的那个（升级安装前用，免得覆盖正在使用的 jar；
#                   终端里的 soloncode web、桌面版不动）。返回 0 = 已停止，3 = 没有要停的，1 = 失败。
#
#  从图形界面启动时没有终端：提示走系统通知 / 对话框，Java 的输出写到 ~/.soloncode/web-launcher.log。
#  Java 的选择与安装版 soloncode 命令一致：~/.soloncode/jdk，再系统 java，都没有时调用 jdk.sh 准备。
# =============================================

if [ -z "${BASH_VERSION:-}" ]; then
    exec bash "$0" "$@"
fi

PORT=4808
URL="http://localhost:$PORT/"
BIN_DIR="$(cd "$(dirname "$0")" && pwd)"
HOME_DIR="$(cd "$BIN_DIR/.." && pwd)"
JAR_FILE="$BIN_DIR/soloncode-cli.jar"
LOG_FILE="$HOME_DIR/web-launcher.log"
LOCK_DIR="$HOME_DIR/web-launch.lock"
RECORD_FILE="$HOME_DIR/web-instance-$PORT.json"
TITLE="SolonCode Web"
# 等服务就绪的最长时间（秒）：首次启动要初始化工作区，慢机器可能要半分钟以上
START_TIMEOUT=120

# 从 Finder / 应用菜单启动时 PATH 很短，补上常见位置（Homebrew、/usr/local）
PATH="$PATH:/usr/local/bin:/opt/homebrew/bin:/usr/bin:/bin:/usr/sbin:/sbin"
export PATH

IS_MAC=false
[ "$(uname -s)" = "Darwin" ] && IS_MAC=true

log() {
    printf '[%s] %s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$*" >> "$LOG_FILE" 2>/dev/null
}

# AppleScript 字符串里的 \ 与 " 要转义
applescript_quote() {
    printf '%s' "$1" | sed 's/\\/\\\\/g; s/"/\\"/g'
}

# 常规状态只写日志，不弹系统通知；错误仍由 alert 显示可见对话框。
notify() {
    log "$1"
}

# 需要用户看到的错误：对话框（macOS / zenity / kdialog），没有就退到通知
alert() {
    log "[Error] $1"
    echo "[Error] $1" >&2
    if [ "$IS_MAC" = true ]; then
        osascript -e "display dialog \"$(applescript_quote "$1")\" with title \"$TITLE\" buttons {\"OK\"} default button \"OK\" with icon caution" >/dev/null 2>&1 && return
    elif command -v zenity >/dev/null 2>&1; then
        zenity --error --title="$TITLE" --text="$1" >/dev/null 2>&1 && return
    elif command -v kdialog >/dev/null 2>&1; then
        kdialog --title "$TITLE" --error "$1" >/dev/null 2>&1 && return
    fi
    notify "$1"
}

open_url() {
    if [ "$IS_MAC" = true ]; then
        open "$1" >/dev/null 2>&1
    elif command -v xdg-open >/dev/null 2>&1; then
        xdg-open "$1" >/dev/null 2>&1
    else
        return 1
    fi
}

# 端口上是什么：0 = SolonCode，2 = 没有服务在听，1 = 别的服务或无法确认
probe() {
    local info rc
    if command -v curl >/dev/null 2>&1; then
        info=$(curl --noproxy '*' -fsS --connect-timeout 2 --max-time 3 "http://127.0.0.1:$PORT/web/instance/info" 2>/dev/null)
        rc=$?
        [ "$rc" -eq 7 ] && return 2
        [ "$rc" -ne 0 ] && return 1
        printf '%s' "$info" | tr '\r\n' '  ' | grep -Eq '"product"[[:space:]]*:[[:space:]]*"soloncode"' && return 0
        return 1
    fi
    # 没有 curl：只能看端口开没开，开着就当作 SolonCode
    if (exec 3<>"/dev/tcp/127.0.0.1/$PORT") 2>/dev/null; then
        return 0
    fi
    return 2
}

# ---------------------------------------------------------------------------
# Java：与安装版 soloncode 命令一致（先 ~/.soloncode/jdk，再系统 java），并探测 --enable-native-access
# ---------------------------------------------------------------------------
NATIVE_ACCESS=""
JAVA_BIN=""
try_java() {
    if "$1" --enable-native-access=ALL-UNNAMED -version >/dev/null 2>&1; then
        JAVA_BIN="$1"
        NATIVE_ACCESS="--enable-native-access=ALL-UNNAMED"
        return 0
    fi
    if "$1" -version >/dev/null 2>&1; then
        JAVA_BIN="$1"
        NATIVE_ACCESS=""
        return 0
    fi
    return 1
}

find_java() {
    local c sys home
    JAVA_BIN=""
    for c in "$HOME_DIR/jdk/bin/java" "$HOME_DIR/jdk/Contents/Home/bin/java"; do
        [ -x "$c" ] || continue
        try_java "$c" && return 0
        log "[Warn] $c cannot be executed, ignoring it."
        break
    done
    if [ "$IS_MAC" = true ]; then
        # /usr/bin/java 是占位程序，没装 JDK 时会弹安装框；用 java_home 静默找已装的 JDK
        home=$(/usr/libexec/java_home 2>/dev/null) && [ -x "$home/bin/java" ] && try_java "$home/bin/java" && return 0
        for c in /opt/homebrew/opt/openjdk/bin/java /usr/local/opt/openjdk/bin/java; do
            [ -x "$c" ] && try_java "$c" && return 0
        done
        return 1
    fi
    sys=$(command -v java 2>/dev/null) || return 1
    try_java "$sys"
}

ensure_java() {
    find_java && return 0
    if [ ! -f "$BIN_DIR/jdk.sh" ]; then
        alert "Java was not found. Install Java 8 - 25, then open SolonCode Web again."
        return 1
    fi
    notify "Preparing Java for the first launch (about 60 MB). SolonCode Web will open when it is ready."
    if bash "$BIN_DIR/jdk.sh" ensure >> "$LOG_FILE" 2>&1 && find_java; then
        return 0
    fi
    alert "Could not prepare Java. Install Java 8 - 25, or run '$BIN_DIR/jdk.sh ensure' in a terminal. Details: $LOG_FILE"
    return 1
}

# ---------------------------------------------------------------------------
# 防重复点击：启动要几秒，这期间再点一次不能再起一个 Java（会抢同一个端口）
# ---------------------------------------------------------------------------
# 锁里记着持有者的进程号：首次启动要下载 Java，可能远超几分钟，不能只按时间判断失效
take_lock() {
    mkdir "$LOCK_DIR" 2>/dev/null || return 1
    echo "$$" > "$LOCK_DIR/pid"
    trap 'rm -rf "$LOCK_DIR"' EXIT
    return 0
}

lock_is_stale() {
    local holder
    holder=$(cat "$LOCK_DIR/pid" 2>/dev/null)
    if [ -n "$holder" ]; then
        # 持有者已退出（被强杀、断电），或者进程号早已被复用（超过 15 分钟）
        kill -0 "$holder" 2>/dev/null || return 0
        [ -n "$(find "$LOCK_DIR" -maxdepth 0 -mmin +15 2>/dev/null)" ]
        return
    fi
    # 刚建目录还没写进程号的瞬间不算失效
    [ -n "$(find "$LOCK_DIR" -maxdepth 0 -mmin +1 2>/dev/null)" ]
}

acquire_lock() {
    take_lock && return 0
    if lock_is_stale; then
        rm -rf "$LOCK_DIR"
        take_lock && return 0
    fi
    return 1
}

# App 发起启动时写的时间戳只用来兜住“启动器还没拿到锁”的几秒空档；
# 启动器一旦判明状态（服务已在跑 / 已拿到锁 / 别人在启动 / 端口被占）就删掉，
# 否则刚启动就点“退出”时，Dock 上的 App 要等时间戳过期才退。
clear_app_launch_mark() {
    rm -f "$HOME_DIR/web-app-launch" 2>/dev/null
}

start_web() {
    local pid status waited=0
    mkdir -p "$HOME_DIR" 2>/dev/null

    probe
    status=$?
    if [ "$status" -eq 0 ]; then
        clear_app_launch_mark
        open_url "$URL" || alert "SolonCode Web is running. Open $URL in your browser."
        return 0
    fi
    if [ "$status" -eq 1 ]; then
        clear_app_launch_mark
        alert "Port $PORT is used by another program, so SolonCode Web cannot start. Close that program and try again."
        return 1
    fi

    if ! acquire_lock; then
        clear_app_launch_mark
        notify "SolonCode Web is starting, please wait..."
        return 0
    fi
    # 已拿到锁：之后由锁标明“正在启动”，时间戳不再需要
    clear_app_launch_mark

    notify "Starting SolonCode Web. This may take a little while; the browser will open when ready."
    log "Launcher: OS=$(uname -s), arch=$(uname -m), installHome=$HOME_DIR, workingDirectory=$HOME"
    log "Java selection started"

    if [ ! -f "$JAR_FILE" ]; then
        alert "SolonCode is not installed completely: $JAR_FILE is missing. Please reinstall."
        return 1
    fi
    ensure_java || return 1

    : > "$LOG_FILE"
    log "Starting SolonCode Web with $JAVA_BIN"
    local opts=(-Dfile.encoding=UTF-8 -Djava.awt.headless=false -Dsoloncode.tray=true)
    [ -n "$NATIVE_ACCESS" ] && opts+=("$NATIVE_ACCESS")
    # macOS：Dock 身份由常驻 SolonCode Web.app 承担。Java AWT 只保留托盘，不单独创建 Java Dock 项。
    if [ "$IS_MAC" = true ]; then
        opts+=(-Dapple.awt.UIElement=true)
    fi

    # 工作目录必须是用户主目录 ~；HOME_DIR 只是 ~/.soloncode 的安装数据目录。
    cd "$HOME" || cd /

    if command -v setsid >/dev/null 2>&1; then
        # Linux：脱离启动它的会话，关掉启动器不会连带结束服务
        nohup setsid "$JAVA_BIN" "${opts[@]}" -jar "$JAR_FILE" web < /dev/null >> "$LOG_FILE" 2>&1 &
    else
        nohup "$JAVA_BIN" "${opts[@]}" -jar "$JAR_FILE" web < /dev/null >> "$LOG_FILE" 2>&1 &
    fi
    pid=$!

    # 等到服务就绪（浏览器由服务自己打开）；进程提前退出就报错
    while [ "$waited" -lt "$START_TIMEOUT" ]; do
        sleep 1
        waited=$((waited + 1))
        if probe; then
            log "SolonCode Web is ready (${waited}s); browser is opened by the application"
            return 0
        fi
        if ! kill -0 "$pid" 2>/dev/null; then
            log "Java process $pid exited before the Web endpoint became ready"
            alert "SolonCode Web failed to start. Details: $LOG_FILE"
            return 1
        fi
    done
    alert "SolonCode Web is taking too long to start. Details: $LOG_FILE"
    return 1
}

# stop 的错误不弹对话框（卸载脚本在终端里调用，模态框会卡住它），只打印并发一条通知
stop_failed() {
    echo "[Error] $1" >&2
    notify "$1"
}

# 进程的完整命令行：Linux 读 /proc（busybox 的 ps 不支持 -p/-o），macOS 用 ps
process_cmdline() {
    if [ -r "/proc/$1/cmdline" ]; then
        tr '\0' ' ' < "/proc/$1/cmdline"
    else
        ps -p "$1" -o command= 2>/dev/null
    fi
}

# stop_web [shortcut-only]
stop_web() {
    local pid cmdline waited=0 only_shortcut="${1:-}"
    if ! probe; then
        [ -n "$only_shortcut" ] && return 3
        echo "SolonCode Web is not running on port $PORT."
        return 0
    fi
    pid=$(sed -n 's/.*"pid"[[:space:]]*:[[:space:]]*\([0-9][0-9]*\).*/\1/p' "$RECORD_FILE" 2>/dev/null | head -n 1)
    if [ -z "$pid" ] || [ "$pid" -le 1 ]; then
        stop_failed "SolonCode Web is running, but its process could not be identified ($RECORD_FILE)."
        return 1
    fi
    # 记录里的进程号可能已被别的程序复用：只停 java 进程
    cmdline=$(process_cmdline "$pid")
    case "$cmdline" in
        *java*) ;;
        *)
            stop_failed "Process $pid is not SolonCode Web; nothing was stopped."
            return 1
            ;;
    esac
    if [ -n "$only_shortcut" ]; then
        case "$cmdline" in
            *soloncode.tray=true*) ;;
            *) return 3 ;;
        esac
    fi
    kill -TERM "$pid" 2>/dev/null
    while kill -0 "$pid" 2>/dev/null && [ "$waited" -lt 15 ]; do
        sleep 1
        waited=$((waited + 1))
    done
    if kill -0 "$pid" 2>/dev/null; then
        stop_failed "SolonCode Web (process $pid) did not stop within 15 seconds."
        return 1
    fi
    echo "SolonCode Web stopped."
    return 0
}

# status：给 macOS 常驻 SolonCode Web.app 轮询用。
#   0 = Web 服务在运行，或正在启动（启动锁有效 / App 刚发起启动）；1 = 已停止。
#   App 据此在服务停止后（如托盘“退出”）同步退出，Dock 上的运行小点随之消失。
status_web() {
    local ts now
    probe && return 0
    if [ -d "$LOCK_DIR" ] && ! lock_is_stale; then
        return 0
    fi
    # App 发起启动到启动器拿到锁之间有一小段空档，用 App 写下的时间戳兜住
    ts=$(cat "$HOME_DIR/web-app-launch" 2>/dev/null)
    now=$(date +%s)
    case "$ts" in
        ''|*[!0-9]*) ;;
        *) [ $((now - ts)) -lt 20 ] && return 0 ;;
    esac
    return 1
}

case "${1:-start}" in
    start) start_web ;;
    stop) stop_web ;;
    stop-shortcut) stop_web shortcut-only ;;
    status) status_web ;;
    *)
        echo "Usage: soloncode-web.sh [start | stop | stop-shortcut | status]"
        exit 2
        ;;
esac
