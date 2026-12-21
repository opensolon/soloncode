#!/bin/bash
# =============================================
#  Solon Code Java runtime helper (Linux / macOS)
#
#  用法：jdk.sh check | ensure
#    check   只报告现状，不改动任何东西：能用哪个 Java；没有时能否自动下载。有可用 Java 返回 0，否则返回 1。
#    ensure  按顺序准备 Java，成功返回 0，失败返回 1：
#              1. 本脚本上一级的 jdk 目录（在安装包里就是包根的 jdk，用户自己放的，只读）：可用则复制到 ~/.soloncode/jdk
#              2. 已有的 ~/.soloncode/jdk 或 PATH 上的 java（版本 8..25）
#              3. 询问后下载 OpenJDK 官方构建（jdk.java.net）到 ~/.soloncode/jdk，带进度条与 sha256 校验
#
#  Java 统一放在 ~/.soloncode/jdk，只给 SolonCode 启动器用，不改系统的 JAVA_HOME / PATH。
#  调用方：install.sh（预检 check、[6/6] ensure）；run.sh 与安装后的 soloncode 启动器（找不到 Java 时 ensure）。
#  结果只看返回码；Java 要么在 ~/.soloncode/jdk，要么是 PATH 上的 java，调用方自己再找一次即可。
#  环境变量：SOLONCODE_JDK=ask（默认）| auto | skip；SOLONCODE_JDK_URL=自定义安装包地址（tar.gz）
# =============================================

# 有些用户会用 `sh jdk.sh` 启动；脚本使用了 local 等 Bash 语法，先切换到 Bash。
if [ -z "${BASH_VERSION:-}" ]; then
    if command -v bash >/dev/null 2>&1; then
        exec bash "$0" "$@"
    fi
    echo "[Error] Bash is required to run this script"
    exit 1
fi

GREEN='\033[0;32m'
YELLOW='\033[0;33m'
NC='\033[0m'

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PACKAGE_PARENT="$(cd "$SCRIPT_DIR/.." && pwd -P)"
PACKAGE_JDK_DIR="$PACKAGE_PARENT/jdk"

JAVA_MIN=8
JAVA_MAX=25
TARGET_DIR="$HOME/.soloncode"
JDK_HOME_DIR="$TARGET_DIR/jdk"
# OpenJDK 官方构建只提供 linux/macos 的 x64、aarch64 与 windows-x64；8..25 范围内最新的是 25.0.2
OPENJDK_VERSION="25.0.2"
OPENJDK_BASE_URL="https://download.java.net/java/GA/jdk25.0.2/b1e0dfa218384cb9959bdcb897162d4e/10/GPL"
# 下载包 + 解压后的 JDK 所需空间（KB），约 600 MB
JDK_REQUIRED_KB=614400

JDK_TMP_DIR=""
DOWNLOAD_PID=""
jdk_cleanup() {
    if [ -n "$DOWNLOAD_PID" ]; then
        kill "$DOWNLOAD_PID" 2>/dev/null || true
    fi
    if [ -n "$JDK_TMP_DIR" ]; then
        rm -rf "$JDK_TMP_DIR"
    fi
}
trap jdk_cleanup EXIT
trap 'exit 130' INT TERM

# 输出 java 的主版本号（1.8.0_x -> 8，17.0.1 -> 17）；跑不起来或解析不了返回 1
java_major() {
    local out line ver
    out=$("$1" -version 2>&1) || return 1
    # 跳过 "Picked up JAVA_TOOL_OPTIONS" 之类的提示行，只认 version "..." 这一行
    line=$(printf '%s\n' "$out" | grep 'version "' | head -n 1)
    [ -n "$line" ] || return 1
    ver=${line#*version \"}
    ver=${ver%%\"*}
    case "$ver" in 1.*) ver=${ver#1.} ;; esac
    ver=${ver%%[!0-9]*}
    [ -n "$ver" ] || return 1
    printf '%s\n' "$ver"
}

# 目录里的 java：Linux 解压后是 bin/java，macOS 的 JDK 包多一层 Contents/Home
jdk_java_bin() {
    if [ -x "$1/bin/java" ]; then
        printf '%s\n' "$1/bin/java"
    elif [ -x "$1/Contents/Home/bin/java" ]; then
        printf '%s\n' "$1/Contents/Home/bin/java"
    else
        return 1
    fi
}

system_java_bin() {
    local bin
    bin=$(command -v java 2>/dev/null) || return 1
    # macOS 的 /usr/bin/java 是占位程序：没装 JDK 时一运行就弹出安装对话框，先用 java_home 静默确认
    if [ "$bin" = "/usr/bin/java" ] && [ "$(uname -s)" = "Darwin" ]; then
        [ -x /usr/libexec/java_home ] || return 1
        /usr/libexec/java_home >/dev/null 2>&1 || return 1
    fi
    printf '%s\n' "$bin"
}

# 依次检查 ~/.soloncode/jdk 与 PATH 上的 java（与启动器的选择顺序一致），
# 找到版本在 JAVA_MIN..JAVA_MAX 内的就设置 JAVA_FOUND_BIN / JAVA_FOUND_MAJOR
detect_java() {
    local bin major
    JAVA_FOUND_BIN=""
    JAVA_FOUND_MAJOR=""
    for bin in "$(jdk_java_bin "$JDK_HOME_DIR" 2>/dev/null)" "$(system_java_bin 2>/dev/null)"; do
        [ -n "$bin" ] || continue
        if ! major=$(java_major "$bin"); then
            [ "$1" = "quiet" ] || echo "      Ignored (cannot run): $bin"
            continue
        fi
        if [ "$major" -ge "$JAVA_MIN" ] && [ "$major" -le "$JAVA_MAX" ]; then
            JAVA_FOUND_BIN="$bin"
            JAVA_FOUND_MAJOR="$major"
            return 0
        fi
        [ "$1" = "quiet" ] || echo "      Ignored Java $major (supported: $JAVA_MIN - $JAVA_MAX): $bin"
    done
    return 1
}

# 识别 OpenJDK 官方构建的平台名，写入 OPENJDK_PLATFORM（linux-x64 / linux-aarch64 / macos-x64 / macos-aarch64）；
# 没有官方构建的平台返回 1，原因写在 OPENJDK_PLATFORM_REASON（不要在 $(...) 子 shell 里调用，变量会丢）
openjdk_platform() {
    local os arch
    OPENJDK_PLATFORM=""
    OPENJDK_PLATFORM_REASON=""
    case "$(uname -s)" in
        Linux) os=linux ;;
        Darwin) os=macos ;;
        *) OPENJDK_PLATFORM_REASON="no official OpenJDK build for $(uname -s)"; return 1 ;;
    esac
    arch=$(uname -m)
    case "$arch" in
        x86_64|amd64) arch=x64 ;;
        aarch64|arm64) arch=aarch64 ;;
        *) OPENJDK_PLATFORM_REASON="no official OpenJDK build for $os/$arch"; return 1 ;;
    esac
    # Rosetta 下 uname -m 报 x86_64，Apple Silicon 上仍然装原生 aarch64 版
    if [ "$os" = "macos" ] && [ "$arch" = "x64" ] && [ "$(sysctl -n hw.optional.arm64 2>/dev/null)" = "1" ]; then
        arch=aarch64
    fi
    if [ "$os" = "linux" ]; then
        # 官方构建依赖 glibc，Alpine 等 musl 系统跑不起来
        if [ -f /etc/alpine-release ] || ls /lib/ld-musl-* >/dev/null 2>&1; then
            OPENJDK_PLATFORM_REASON="musl-based Linux (e.g. Alpine) is not supported by the official OpenJDK build"
            return 1
        fi
        # 64 位内核配 32 位用户态（如 32 位树莓派系统）
        if [ "$(getconf LONG_BIT 2>/dev/null)" = "32" ]; then
            OPENJDK_PLATFORM_REASON="32-bit userland is not supported by the official OpenJDK build"
            return 1
        fi
    fi
    OPENJDK_PLATFORM="$os-$arch"
}

# 官方页面公布的包大小，服务器没返回 Content-Length 时用于进度条
openjdk_package_size() {
    case "$1" in
        linux-x64) echo 222522097 ;;
        linux-aarch64) echo 220266156 ;;
        macos-x64) echo 217744020 ;;
        macos-aarch64) echo 215449592 ;;
        *) echo 0 ;;
    esac
}

# ---------------------------------------------------------------------------
# 下载进度（与 setup/setup.sh 保持一致）
# ---------------------------------------------------------------------------
BAR_WIDTH=30
if sleep 0.2 2>/dev/null; then
    POLL_INTERVAL=0.2
else
    POLL_INTERVAL=1
fi

format_size() {
    awk -v b="$1" 'BEGIN {
        if (b < 0) { printf "?"; }
        else if (b >= 1073741824) { printf "%.2f GB", b / 1073741824; }
        else if (b >= 1048576) { printf "%.2f MB", b / 1048576; }
        else if (b >= 1024) { printf "%.1f KB", b / 1024; }
        else { printf "%d B", b; }
    }'
}

file_size() {
    if [ -f "$1" ]; then
        wc -c < "$1" 2>/dev/null | tr -d '[:space:]'
    else
        echo 0
    fi
}

remote_size() {
    local size=""
    if command -v curl >/dev/null 2>&1; then
        size=$(curl -fsIL --connect-timeout 20 "$1" 2>/dev/null | tr -d '\r' \
            | grep -i '^content-length:' | tail -1 | awk '{print $2}')
    elif command -v wget >/dev/null 2>&1; then
        size=$(wget --spider -S --timeout=20 "$1" 2>&1 | tr -d '\r' \
            | grep -i '^ *content-length:' | tail -1 | awk '{print $2}')
    fi
    case "$size" in
        ''|*[!0-9]*) echo 0 ;;
        *) echo "$size" ;;
    esac
}

draw_bar() {
    local current="$1" total="$2" pct=0 filled=0 bar="" i=0
    if [ "$total" -gt 0 ]; then
        pct=$(( current * 100 / total ))
        [ "$pct" -gt 100 ] && pct=100
        filled=$(( pct * BAR_WIDTH / 100 ))
        while [ "$i" -lt "$BAR_WIDTH" ]; do
            if [ "$i" -lt "$filled" ]; then
                bar="${bar}="
            elif [ "$i" -eq "$filled" ]; then
                bar="${bar}>"
            else
                bar="${bar} "
            fi
            i=$(( i + 1 ))
        done
        printf '\r  [%s] %3d%%  %s / %s   ' \
            "$bar" "$pct" "$(format_size "$current")" "$(format_size "$total")"
    else
        printf '\r  Downloaded %s   ' "$(format_size "$current")"
    fi
}

# download_with_progress <url> <输出文件> [已知大小]
download_with_progress() {
    local url="$1" out="$2" total final
    total=$(remote_size "$url")
    if [ "$total" -le 0 ] && [ -n "${3:-}" ]; then
        total="$3"
    fi

    if command -v curl >/dev/null 2>&1; then
        # 30 秒内平均低于 1 KB/s 视为卡死，避免安装器无限挂起
        curl -fsSL --connect-timeout 20 --speed-limit 1024 --speed-time 30 "$url" -o "$out" &
    elif command -v wget >/dev/null 2>&1; then
        wget -q --timeout=30 "$url" -O "$out" &
    else
        echo "      [Error] curl or wget is required to download Java"
        return 1
    fi

    DOWNLOAD_PID=$!
    draw_bar 0 "$total"
    while kill -0 "$DOWNLOAD_PID" 2>/dev/null; do
        draw_bar "$(file_size "$out")" "$total"
        sleep "$POLL_INTERVAL"
    done

    if ! wait "$DOWNLOAD_PID"; then
        DOWNLOAD_PID=""
        echo ""
        return 1
    fi
    DOWNLOAD_PID=""

    final=$(file_size "$out")
    [ "$total" -le 0 ] && total="$final"
    draw_bar "$final" "$total"
    echo ""
}

fetch_text() {
    if command -v curl >/dev/null 2>&1; then
        curl -fsSL --connect-timeout 20 --max-time 60 "$1" 2>/dev/null
    elif command -v wget >/dev/null 2>&1; then
        wget -q --timeout=30 -O - "$1" 2>/dev/null
    else
        return 1
    fi
}

sha256_of() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$1" | awk '{print $1}'
    elif command -v shasum >/dev/null 2>&1; then
        shasum -a 256 "$1" | awk '{print $1}'
    elif command -v openssl >/dev/null 2>&1; then
        openssl dgst -sha256 "$1" | awk '{print $NF}'
    else
        return 1
    fi
}

# SOLONCODE_JDK=ask（默认）| auto | skip。curl | bash 时 stdin 是脚本本身，回答只能从终端读；
# 没有终端（CI、容器）时按默认的 Y 处理。
confirm_jdk_download() {
    local answer=""
    if [ -e "$JDK_HOME_DIR" ]; then
        echo "      The existing $JDK_HOME_DIR cannot be used and will be replaced."
    fi
    case "${SOLONCODE_JDK:-ask}" in
        auto) return 0 ;;
        skip) return 1 ;;
    esac
    if ( : < /dev/tty ) 2>/dev/null; then
        if [ -n "${SOLONCODE_JDK_URL:-}" ]; then
            printf '      Download Java from %s to %s? [Y/n] ' "$SOLONCODE_JDK_URL" "$JDK_HOME_DIR"
        else
            printf '      Download OpenJDK %s (about %s) to %s? [Y/n] ' "$OPENJDK_VERSION" "$1" "$JDK_HOME_DIR"
        fi
        read -r answer < /dev/tty || answer=""
    fi
    case "$answer" in
        [Nn]*) return 1 ;;
    esac
    return 0
}

# 下载、校验、解压 OpenJDK 到 ~/.soloncode/jdk。先在同级临时目录里装好并试运行，
# 成功后才替换，中途失败或中断不会留下半个 jdk 目录。
install_openjdk() {
    local platform="$1" url size expected actual archive extract_dir home_dir java_bin major dir free_kb
    if [ -n "${SOLONCODE_JDK_URL:-}" ]; then
        url="$SOLONCODE_JDK_URL"
        size=0
    else
        url="$OPENJDK_BASE_URL/openjdk-${OPENJDK_VERSION}_${platform}_bin.tar.gz"
        size=$(openjdk_package_size "$platform")
    fi

    mkdir -p "$TARGET_DIR" || return 1
    # 官方包下载约 210 MB、解压后约 330 MB，下载前确认空间，免得下了几分钟才失败
    if [ -z "${SOLONCODE_JDK_URL:-}" ]; then
        free_kb=$(df -Pk "$TARGET_DIR" 2>/dev/null | awk 'NR==2 {print $4}')
        case "$free_kb" in
            ''|*[!0-9]*) ;;
            *)
                if [ "$free_kb" -lt "$JDK_REQUIRED_KB" ]; then
                    echo "      [Error] Not enough disk space in $TARGET_DIR: about $(format_size $((JDK_REQUIRED_KB * 1024))) is needed, $(format_size $((free_kb * 1024))) available"
                    return 1
                fi
                ;;
        esac
    fi
    JDK_TMP_DIR=$(mktemp -d "$TARGET_DIR/.jdk-install.XXXXXX") || return 1
    archive="$JDK_TMP_DIR/openjdk.tar.gz"
    extract_dir="$JDK_TMP_DIR/extract"

    echo "      Downloading $url"
    if ! download_with_progress "$url" "$archive" "$size"; then
        echo "      [Error] Download failed"
        return 1
    fi

    # 校验和与安装包来自同一官方目录（<包地址>.sha256）
    expected=$(fetch_text "$url.sha256" | tr -d '\r' | grep -oE '[0-9a-fA-F]{64}' | head -n 1 | tr 'A-F' 'a-f')
    if [ -z "$expected" ]; then
        if [ -n "${SOLONCODE_JDK_URL:-}" ]; then
            echo "      [Warn] No checksum at $url.sha256; skipping verification"
        else
            echo "      [Error] Could not fetch the checksum: $url.sha256"
            return 1
        fi
    elif actual=$(sha256_of "$archive") && [ -n "$actual" ]; then
        if [ "$actual" != "$expected" ]; then
            echo "      [Error] Checksum mismatch (expected $expected, got $actual)"
            return 1
        fi
        echo "      Checksum verified (sha256)"
    else
        echo "      [Warn] No sha256 tool (sha256sum/shasum/openssl) found; skipping verification"
    fi

    echo "      Extracting..."
    mkdir -p "$extract_dir" || return 1
    if ! tar -xzf "$archive" -C "$extract_dir"; then
        echo "      [Error] Extraction failed (not enough disk space?)"
        return 1
    fi
    rm -f "$archive"

    # 包里只有一个顶层目录：Linux 为 jdk-x.y.z/，macOS 为 jdk-x.y.z.jdk/Contents/Home
    home_dir=""
    for dir in "$extract_dir"/*/; do
        [ -d "$dir" ] || continue
        dir=${dir%/}
        if java_bin=$(jdk_java_bin "$dir"); then
            home_dir="$dir"
            break
        fi
    done
    if [ -z "$home_dir" ]; then
        echo "      [Error] bin/java not found in the downloaded package"
        return 1
    fi
    if ! major=$(java_major "$java_bin"); then
        echo "      [Error] The downloaded Java cannot run on this machine"
        return 1
    fi
    if [ "$major" -lt "$JAVA_MIN" ] || [ "$major" -gt "$JAVA_MAX" ]; then
        echo "      [Error] The downloaded Java is version $major (supported: $JAVA_MIN - $JAVA_MAX)"
        return 1
    fi

    replace_jdk_home "$home_dir"
}

# 用 JDK_TMP_DIR 里已验证过的目录替换 ~/.soloncode/jdk；失败时放回旧目录，保持原状
replace_jdk_home() {
    if [ -e "$JDK_HOME_DIR" ] || [ -L "$JDK_HOME_DIR" ]; then
        mv "$JDK_HOME_DIR" "$JDK_TMP_DIR/old" || return 1
    fi
    if ! mv "$1" "$JDK_HOME_DIR"; then
        [ -e "$JDK_TMP_DIR/old" ] && mv "$JDK_TMP_DIR/old" "$JDK_HOME_DIR"
        return 1
    fi
    rm -rf "$JDK_TMP_DIR"
    JDK_TMP_DIR=""
    return 0
}

# 安装包旁边 jdk 目录的状态：PKG_JDK_STATE = none（没有）| ok（可用）| broken（跑不起来）| range（版本不在范围内）
check_package_jdk() {
    local bin home_parent
    PKG_JDK_STATE=none
    PKG_JDK_MAJOR=""
    # 从 ~/.soloncode/bin 运行时，上一级的 jdk 就是 ~/.soloncode/jdk 本身，不算“安装包旁边的 jdk”
    home_parent=$(cd "$TARGET_DIR" 2>/dev/null && pwd -P)
    [ -n "$home_parent" ] && [ "$PACKAGE_PARENT" = "$home_parent" ] && return 0
    bin=$(jdk_java_bin "$PACKAGE_JDK_DIR" 2>/dev/null) || return 0
    if ! PKG_JDK_MAJOR=$(java_major "$bin"); then
        PKG_JDK_STATE=broken
    elif [ "$PKG_JDK_MAJOR" -lt "$JAVA_MIN" ] || [ "$PKG_JDK_MAJOR" -gt "$JAVA_MAX" ]; then
        PKG_JDK_STATE=range
    else
        PKG_JDK_STATE=ok
    fi
}

# ~/.soloncode/jdk 是否已经就是安装包旁边的这份 JDK：同一路径，或 release 文件一致且能运行
# （免得每次重装都复制几百 MB）
package_jdk_installed() {
    local a b pkg_bin home_bin
    a=$(cd "$PACKAGE_JDK_DIR" 2>/dev/null && pwd -P) || return 1
    b=$(cd "$JDK_HOME_DIR" 2>/dev/null && pwd -P) || return 1
    [ "$a" = "$b" ] && return 0
    pkg_bin=$(jdk_java_bin "$PACKAGE_JDK_DIR") || return 1
    home_bin=$(jdk_java_bin "$JDK_HOME_DIR") || return 1
    [ -f "${pkg_bin%/bin/java}/release" ] && [ -f "${home_bin%/bin/java}/release" ] || return 1
    [ "$(cat "${pkg_bin%/bin/java}/release")" = "$(cat "${home_bin%/bin/java}/release")" ] || return 1
    java_major "$home_bin" >/dev/null
}

# 把安装包旁边的 jdk 目录复制到 ~/.soloncode/jdk：先复制到临时目录并试运行，成功后才替换
copy_package_jdk() {
    local copy_dir bin
    mkdir -p "$TARGET_DIR" || return 1
    JDK_TMP_DIR=$(mktemp -d "$TARGET_DIR/.jdk-install.XXXXXX") || return 1
    copy_dir="$JDK_TMP_DIR/jdk"
    echo "      Copying $PACKAGE_JDK_DIR -> $JDK_HOME_DIR ..."
    # 复制目录内容（"/." 让顶层是符号链接时也复制真实内容）；目录内部的符号链接原样保留
    if ! mkdir "$copy_dir" || ! cp -R "$PACKAGE_JDK_DIR/." "$copy_dir/"; then
        echo "      [Error] Copy failed (not enough disk space?)"
        return 1
    fi
    if ! bin=$(jdk_java_bin "$copy_dir") || ! java_major "$bin" >/dev/null; then
        echo "      [Error] The copied Java cannot run"
        return 1
    fi
    replace_jdk_home "$copy_dir"
}

print_manual_java_hint() {
    echo "      Please install Java $JAVA_MIN - $JAVA_MAX manually, for example:"
    echo "        - OpenJDK builds:  https://jdk.java.net/"
    echo "        - Debian/Ubuntu:   sudo apt install openjdk-21-jre"
    echo "        - Fedora/RHEL:     sudo dnf install java-21-openjdk"
    echo "        - Alpine:          apk add openjdk21-jre"
    echo "        - macOS Homebrew:  brew install openjdk@21"
    echo "      Or unpack a JDK into ~/.soloncode/jdk, then run 'soloncode'."
}

# 只报告现状，不改动任何东西
check_java() {
    check_package_jdk
    if [ "$PKG_JDK_STATE" = "ok" ]; then
        echo "      Found Java $PKG_JDK_MAJOR in $PACKAGE_JDK_DIR; it will be copied to $JDK_HOME_DIR"
        return 0
    fi
    if detect_java quiet; then
        echo "      Found Java $JAVA_FOUND_MAJOR: $JAVA_FOUND_BIN"
        return 0
    fi
    if ! openjdk_platform && [ -z "${SOLONCODE_JDK_URL:-}" ]; then
        echo -e "      ${YELLOW}[Warn]${NC} No usable Java ($JAVA_MIN - $JAVA_MAX) found, and it cannot be downloaded automatically: $OPENJDK_PLATFORM_REASON"
    else
        echo "      No usable Java ($JAVA_MIN - $JAVA_MAX) found; OpenJDK $OPENJDK_VERSION can be downloaded to $JDK_HOME_DIR"
    fi
    return 1
}

# 准备好 SolonCode 用的 Java，找不到也装不上时返回 1
ensure_java() {
    check_package_jdk
    case "$PKG_JDK_STATE" in
        ok)
            if package_jdk_installed; then
                echo "      Using Java $PKG_JDK_MAJOR: $JDK_HOME_DIR (same as $PACKAGE_JDK_DIR)"
                return 0
            fi
            if copy_package_jdk; then
                echo -e "      ${GREEN}Copied Java $PKG_JDK_MAJOR from $PACKAGE_JDK_DIR:${NC} $JDK_HOME_DIR"
                return 0
            fi
            jdk_cleanup
            JDK_TMP_DIR=""
            echo -e "      ${YELLOW}[Warn]${NC} Could not copy $PACKAGE_JDK_DIR; looking for another Java"
            ;;
        broken) echo "      Ignored $PACKAGE_JDK_DIR (cannot run on this machine)" ;;
        range) echo "      Ignored $PACKAGE_JDK_DIR: Java $PKG_JDK_MAJOR (supported: $JAVA_MIN - $JAVA_MAX)" ;;
    esac

    if detect_java; then
        echo "      Using Java $JAVA_FOUND_MAJOR: $JAVA_FOUND_BIN"
        return 0
    fi
    if ! openjdk_platform && [ -z "${SOLONCODE_JDK_URL:-}" ]; then
        echo -e "      ${YELLOW}[Warn]${NC} No usable Java, and automatic download is unavailable: $OPENJDK_PLATFORM_REASON"
        print_manual_java_hint
        return 1
    fi
    if ! confirm_jdk_download "$(format_size "$(openjdk_package_size "$OPENJDK_PLATFORM")")"; then
        echo "      Skipped Java download."
        print_manual_java_hint
        return 1
    fi
    if install_openjdk "$OPENJDK_PLATFORM"; then
        detect_java quiet || true
        echo -e "      ${GREEN}Installed Java $JAVA_FOUND_MAJOR:${NC} $JDK_HOME_DIR"
        return 0
    fi
    jdk_cleanup
    JDK_TMP_DIR=""
    echo -e "      ${YELLOW}[Warn]${NC} Java was not installed."
    print_manual_java_hint
    return 1
}

case "${1:-}" in
    check) check_java ;;
    ensure) ensure_java ;;
    *)
        echo "Usage: jdk.sh check | ensure"
        echo "  check   report which Java SolonCode would use (exit 1 if none)"
        echo "  ensure  copy, find or download Java 8 - 25 into ~/.soloncode/jdk (exit 1 on failure)"
        exit 2
        ;;
esac
