#!/bin/bash
# =============================================
#  Solon Code Java runtime helper (Linux / macOS)
#
#  用法：jdk.sh check | ensure
#    check   只报告现状，不改动任何东西：能用哪个 Java；没有时能否自动下载。有可用 Java 返回 0，否则返回 1。
#    ensure  按顺序准备 Java，成功返回 0，失败返回 1：
#              1. 本脚本上一级的 jdk 目录（在安装包里就是包根的 jdk，用户自己放的，只读）：可用则复制到 ~/.soloncode/jdk
#              2. 已有的 ~/.soloncode/jdk 或 PATH 上的 java（版本 8..25）
#              3. 直接下载 Java 25 到 ~/.soloncode/jdk（不询问），带进度条与 sha256 校验。来源依次尝试：
#                 Eclipse Temurin JRE：清华 TUNA 镜像 -> 南京大学镜像 -> GitHub（Adoptium 官方）；
#                 都失败时改下 jdk.java.net 的 OpenJDK 25.0.2 完整 JDK（仅 linux/macos 的 x64、aarch64）
#
#  Java 统一放在 ~/.soloncode/jdk，只给 SolonCode 启动器用，不改系统的 JAVA_HOME / PATH。
#  调用方：install.sh（预检 check、[6/6] ensure）；run.sh 与安装后的 soloncode 启动器（找不到 Java 时 ensure）。
#  结果只看返回码；Java 要么在 ~/.soloncode/jdk，要么是 PATH 上的 java，调用方自己再找一次即可。
#  环境变量：SOLONCODE_JDK=skip 不下载（默认直接下载）；SOLONCODE_JDK_URL=自定义安装包地址（tar.gz）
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
# 自动下载的 Java 主版本：Eclipse Temurin JRE（约 60 MB，长期支持版持续出安全更新）
JAVA_FEATURE=25
# 国内镜像只保留最新版、没有校验文件：从目录页找出当前文件名，校验值取 GitHub 上的 .sha256.txt
TEMURIN_MIRRORS="https://mirrors.tuna.tsinghua.edu.cn/Adoptium https://mirror.nju.edu.cn/adoptium"
TEMURIN_GITHUB="https://github.com/adoptium/temurin${JAVA_FEATURE}-binaries"
TEMURIN_API="https://api.adoptium.net/v3/binary/latest/${JAVA_FEATURE}/ga"
TEMURIN_ASSETS_API="https://api.adoptium.net/v3/assets/latest/${JAVA_FEATURE}/hotspot"
# 兜底：jdk.java.net 的 OpenJDK 官方构建（完整 JDK，约 210 MB；只有 linux/macos 的 x64、aarch64）
OPENJDK_VERSION="25.0.2"
OPENJDK_BASE_URL="https://download.java.net/java/GA/jdk25.0.2/b1e0dfa218384cb9959bdcb897162d4e/10/GPL"
# 下载包 + 解压后所需空间（KB）：JRE 约 300 MB，JDK 约 600 MB
JRE_REQUIRED_KB=307200
JDK_REQUIRED_KB=614400
# 低速放弃：前面的来源 20 秒内持续低于 100 KB/s 就换下一个；最后一个来源只防卡死（30 秒低于 1 KB/s）
FAST_MIN_SPEED=102400
FAST_SPEED_TIME=20
SLOW_MIN_SPEED=1024
SLOW_SPEED_TIME=30

JDK_TMP_DIR=""
DOWNLOAD_PID=""
SUM_PID=""
jdk_cleanup() {
    if [ -n "$DOWNLOAD_PID" ]; then
        kill "$DOWNLOAD_PID" 2>/dev/null || true
    fi
    if [ -n "$SUM_PID" ]; then
        kill "$SUM_PID" 2>/dev/null || true
    fi
    DOWNLOAD_PID=""
    SUM_PID=""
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

# 识别下载平台（不要在 $(...) 子 shell 里调用，变量会丢）：
#   TEMURIN_OS / TEMURIN_ARCH：Temurin 的平台名（linux|alpine-linux|mac，x64|aarch64|ppc64le|s390x|riscv64）
#   OPENJDK_PLATFORM：jdk.java.net 兜底的平台名（linux-x64 / linux-aarch64 / macos-x64 / macos-aarch64），没有则为空
# 不能自动下载时返回 1，原因写在 PLATFORM_REASON
detect_platform() {
    local os arch
    TEMURIN_OS=""
    TEMURIN_ARCH=""
    OPENJDK_PLATFORM=""
    PLATFORM_REASON=""
    case "$(uname -s)" in
        Linux) os=linux ;;
        Darwin) os=mac ;;
        *) PLATFORM_REASON="no Java $JAVA_FEATURE download for $(uname -s)"; return 1 ;;
    esac
    arch=$(uname -m)
    case "$arch" in
        x86_64|amd64) arch=x64 ;;
        aarch64|arm64) arch=aarch64 ;;
        ppc64le|s390x|riscv64) ;;
        *) PLATFORM_REASON="no Java $JAVA_FEATURE download for $os/$arch"; return 1 ;;
    esac
    # Rosetta 下 uname -m 报 x86_64，Apple Silicon 上仍然装原生 aarch64 版
    if [ "$os" = "mac" ] && [ "$arch" = "x64" ] && [ "$(sysctl -n hw.optional.arm64 2>/dev/null)" = "1" ]; then
        arch=aarch64
    fi
    if [ "$os" = "linux" ]; then
        # 64 位内核配 32 位用户态（如 32 位树莓派系统）：Java 25 没有 32 位 ARM 版
        if [ "$(getconf LONG_BIT 2>/dev/null)" = "32" ]; then
            PLATFORM_REASON="no Java $JAVA_FEATURE download for 32-bit Linux"
            return 1
        fi
        # Alpine 等 musl 系统用 alpine-linux 构建（只有 x64、aarch64）。
        # 不看 /lib/ld-musl-*：glibc 发行版装了 musl 包也会有它
        if [ -f /etc/alpine-release ] || ldd --version 2>&1 | grep -qi musl; then
            case "$arch" in
                x64|aarch64) os=alpine-linux ;;
                *) PLATFORM_REASON="no Java $JAVA_FEATURE download for musl-based Linux on $arch"; return 1 ;;
            esac
        fi
    fi
    TEMURIN_OS="$os"
    TEMURIN_ARCH="$arch"
    case "$os-$arch" in
        linux-x64|linux-aarch64) OPENJDK_PLATFORM="$os-$arch" ;;
        mac-x64|mac-aarch64) OPENJDK_PLATFORM="macos-$arch" ;;
    esac
    return 0
}

# jdk.java.net 官方页面公布的包大小，服务器没返回 Content-Length 时用于进度条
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
        # 要有总超时：连上之后卡住的连接（国内访问 GitHub 常见）不能拖住安装
        size=$(curl -fsIL --connect-timeout 15 --max-time 20 "$1" 2>/dev/null | tr -d '\r' \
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

# download_with_progress <url> <输出文件> <已知大小> <最低速度 B/s> <持续秒数>
# 低于最低速度持续这么久就放弃（curl 返回 28）：慢源不拖住安装，也不会无限挂起
download_with_progress() {
    local url="$1" out="$2" total final rc
    total=$(remote_size "$url")
    if [ "$total" -le 0 ] && [ -n "${3:-}" ]; then
        total="$3"
    fi

    if command -v curl >/dev/null 2>&1; then
        curl -fsSL --connect-timeout 20 --speed-limit "${4:-$SLOW_MIN_SPEED}" --speed-time "${5:-$SLOW_SPEED_TIME}" "$url" -o "$out" &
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

    wait "$DOWNLOAD_PID"
    rc=$?
    DOWNLOAD_PID=""
    if [ "$rc" -ne 0 ]; then
        echo ""
        return "$rc"
    fi

    final=$(file_size "$out")
    [ "$total" -le 0 ] && total="$final"
    draw_bar "$final" "$total"
    echo ""
}

# 取小文本（镜像目录页、校验文件、接口 JSON）：超时短，卡住就换下一个（国内访问 GitHub 时好时坏）
fetch_quick() {
    if command -v curl >/dev/null 2>&1; then
        curl -fsSL --connect-timeout 10 --max-time 20 "$1" 2>/dev/null
    elif command -v wget >/dev/null 2>&1; then
        wget -q --timeout=20 -O - "$1" 2>/dev/null
    else
        return 1
    fi
}

# checksum_from <地址> <包文件名>：输出 sha256。支持两种来源：
#   纯文本的 .sha256 / .sha256.txt（取第一个 64 位十六进制）；
#   Adoptium assets 接口的 JSON（包对象里 checksum 在 name 之前，按文件名对上那一个）
checksum_from() {
    local text
    text=$(fetch_quick "$1") || return 1
    case "$text" in
        *'"checksum"'*)
            printf '%s\n' "$text" | tr ',{}' '\n\n\n' | awk -v f="\"$2\"" '
                /"checksum" *:/ { c = $0; sub(/^[^:]*: *"/, "", c); sub(/".*$/, "", c) }
                /"name" *:/ && index($0, f) { print c; exit }'
            ;;
        *) printf '%s\n' "$text" ;;
    esac | tr -d '\r' | grep -oE '[0-9a-fA-F]{64}' | head -n 1 | tr 'A-F' 'a-f'
}

# 只取一次跳转的目标地址（不下载内容）；拿不到时输出为空
redirect_location() {
    if command -v curl >/dev/null 2>&1; then
        curl -sS -o /dev/null --connect-timeout 15 --max-time 30 -w '%{redirect_url}' "$1" 2>/dev/null
    elif command -v wget >/dev/null 2>&1; then
        wget -S --spider --max-redirect=0 --timeout=30 "$1" 2>&1 | tr -d '\r' \
            | awk '/^ *Location: / {print $2}' | tail -n 1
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

# 不询问（多数用户不懂 Java，拒绝了 SolonCode 也启动不了），只说明要下载什么、下到哪。
# SOLONCODE_JDK=skip 时不下载，其他值（含未设置）都直接下载。
announce_jdk_download() {
    if [ "${SOLONCODE_JDK:-}" = "skip" ]; then
        return 1
    fi
    if [ -e "$JDK_HOME_DIR" ]; then
        echo "      The existing $JDK_HOME_DIR cannot be used and will be replaced."
    fi
    if [ -n "${SOLONCODE_JDK_URL:-}" ]; then
        echo "      No usable Java found. Downloading Java from $SOLONCODE_JDK_URL to $JDK_HOME_DIR"
    else
        echo "      No usable Java found. Downloading Java $JAVA_FEATURE (Eclipse Temurin JRE, about 60 MB) to $JDK_HOME_DIR"
    fi
    echo "      (used only by SolonCode; set SOLONCODE_JDK=skip to disable)"
    return 0
}

# install_archive <包地址> <已知大小> <所需空间 KB> <最低速度> <持续秒数> <必须校验 0|1> [校验文件地址...]
# 下载、校验、解压到 ~/.soloncode/jdk。先在同级临时目录里装好并试运行，成功后才替换，
# 中途失败或中断不会留下半个 jdk 目录；失败时清掉临时目录，调用方可以换下一个来源。
install_archive() {
    if install_archive_into_tmp "$@"; then
        return 0
    fi
    jdk_cleanup
    JDK_TMP_DIR=""
    return 1
}

install_archive_into_tmp() {
    local url="$1" size="$2" required_kb="$3" min_speed="$4" speed_time="$5" require_sum="$6"
    local expected="" actual archive extract_dir home_dir java_bin major dir free_kb rc file
    shift 6
    LAST_FAIL_SLOW=0

    mkdir -p "$TARGET_DIR" || return 1
    # 下载前确认空间，免得下了几分钟才失败
    if [ "$required_kb" -gt 0 ]; then
        free_kb=$(df -Pk "$TARGET_DIR" 2>/dev/null | awk 'NR==2 {print $4}')
        case "$free_kb" in
            ''|*[!0-9]*) ;;
            *)
                if [ "$free_kb" -lt "$required_kb" ]; then
                    echo "      [Error] Not enough disk space in $TARGET_DIR: about $(format_size $((required_kb * 1024))) is needed, $(format_size $((free_kb * 1024))) available"
                    return 1
                fi
                ;;
        esac
    fi
    JDK_TMP_DIR=$(mktemp -d "$TARGET_DIR/.jdk-install.XXXXXX") || return 1
    archive="$JDK_TMP_DIR/java.tar.gz"
    extract_dir="$JDK_TMP_DIR/extract"

    # 校验值在后台边下边取，慢或失败都不拖慢下载；按顺序试各个地址，拿到一个就停
    file=${url##*/}
    file=${file%%\?*}
    (
        for sum_url in "$@"; do
            sum=$(checksum_from "$sum_url" "$file")
            if [ -n "$sum" ]; then
                printf '%s\n' "$sum"
                break
            fi
        done > "$JDK_TMP_DIR/sha256"
    ) &
    SUM_PID=$!

    echo "      Downloading $url"
    download_with_progress "$url" "$archive" "$size" "$min_speed" "$speed_time"
    rc=$?
    if [ "$rc" -eq 28 ]; then
        LAST_FAIL_SLOW=1
        echo "      [Warn] Download too slow, trying the next source"
        return 1
    elif [ "$rc" -ne 0 ]; then
        echo "      [Warn] Download failed"
        return 1
    fi

    wait "$SUM_PID" 2>/dev/null
    SUM_PID=""
    expected=$(head -n 1 "$JDK_TMP_DIR/sha256" 2>/dev/null)
    if [ -z "$expected" ]; then
        if [ "$require_sum" = "1" ]; then
            echo "      [Warn] Could not fetch the checksum: $*"
            return 1
        fi
        echo "      [Warn] Could not fetch the checksum; skipping verification (the Java will still be test-run)"
    elif actual=$(sha256_of "$archive") && [ -n "$actual" ]; then
        if [ "$actual" != "$expected" ]; then
            echo "      [Warn] Checksum mismatch (expected $expected, got $actual)"
            return 1
        fi
        echo "      Checksum verified (sha256)"
    else
        echo "      [Warn] No sha256 tool (sha256sum/shasum/openssl) found; skipping verification"
    fi

    echo "      Extracting..."
    mkdir -p "$extract_dir" || return 1
    if ! tar -xzf "$archive" -C "$extract_dir"; then
        echo "      [Warn] Extraction failed (not enough disk space?)"
        return 1
    fi
    rm -f "$archive"

    # 包里只有一个顶层目录：Linux 为 jdk-x/，macOS 为 jdk-x/Contents/Home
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
        echo "      [Warn] bin/java not found in the downloaded package"
        return 1
    fi
    if ! major=$(java_major "$java_bin"); then
        echo "      [Warn] The downloaded Java cannot run on this machine"
        return 1
    fi
    if [ "$major" -lt "$JAVA_MIN" ] || [ "$major" -gt "$JAVA_MAX" ]; then
        echo "      [Warn] The downloaded Java is version $major (supported: $JAVA_MIN - $JAVA_MAX)"
        return 1
    fi

    replace_jdk_home "$home_dir"
}

# Adoptium 接口里本平台最新 JRE 的信息（含校验值），GitHub 上的 .sha256.txt 取不到时用
temurin_assets_url() {
    printf '%s?os=%s&architecture=%s&image_type=jre&vendor=eclipse\n' "$TEMURIN_ASSETS_API" "$TEMURIN_OS" "$TEMURIN_ARCH"
}

# Temurin JRE 文件名的版本前缀，如 OpenJDK25U-jre_x64_linux_hotspot_
temurin_file_prefix() {
    printf 'OpenJDK%sU-jre_%s_%s_hotspot_' "$JAVA_FEATURE" "$TEMURIN_ARCH" "$TEMURIN_OS"
}

# 镜像目录页里版本最高的 tar.gz 文件名（镜像通常只留一个；版本按数字比较）
latest_listed_file() {
    local prefix
    prefix=$(temurin_file_prefix)
    fetch_quick "$1" | grep -oE "${prefix}[0-9][0-9._]*\.tar\.gz" | sort -u \
        | awk -v p="$prefix" '{
            # 25.0.10_3 -> 版本 25.0.10、构建号 3；版本补齐到 5 段再接构建号（25_36 排在 25.0.10_3 前）
            v = substr($0, length(p) + 1); sub(/\.tar\.gz$/, "", v)
            b = v; sub(/^.*_/, "", b); sub(/_[^_]*$/, "", v)
            n = split(v, a, /\./); key = ""
            for (i = 1; i <= 5; i++) key = key sprintf("%08d", (i <= n ? a[i] : 0))
            print key sprintf("%08d", b), $0
        }' | sort | tail -n 1 | awk '{print $2}'
}

# 镜像文件在 GitHub 上的对应地址：文件名里的 25.0.5.1_2 对应发布标签 jdk-25.0.5.1+2（URL 里 + 写作 %2B）
temurin_github_url_of() {
    local prefix ver
    prefix=$(temurin_file_prefix)
    ver=${1#"$prefix"}
    ver=${ver%.tar.gz}
    printf '%s/releases/download/jdk-%s%%2B%s/%s\n' "$TEMURIN_GITHUB" "${ver%_*}" "${ver##*_}" "$1"
}

# GitHub 上本平台最新 JRE 的地址：先问 Adoptium 接口（按平台精确跳转），再看 GitHub 最新发布标签，
# 都拿不到时用镜像目录页里看到的文件名推出来
temurin_github_url() {
    local loc tag ver
    loc=$(redirect_location "$TEMURIN_API/$TEMURIN_OS/$TEMURIN_ARCH/jre/hotspot/normal/eclipse")
    case "$loc" in
        https://github.com/*/OpenJDK*) printf '%s\n' "$loc"; return 0 ;;
    esac
    loc=$(redirect_location "$TEMURIN_GITHUB/releases/latest")
    case "$loc" in
        */releases/tag/jdk-*+*|*/releases/tag/jdk-*%2B*)
            tag=${loc##*/releases/tag/}
            tag=${tag//%2B/+}
            ver=${tag#jdk-}
            temurin_github_url_of "$(temurin_file_prefix)${ver%+*}_${ver##*+}.tar.gz"
            return 0
            ;;
    esac
    if [ -n "$TEMURIN_LISTED_FILE" ]; then
        temurin_github_url_of "$TEMURIN_LISTED_FILE"
        return 0
    fi
    return 1
}

# 依次尝试各个来源，任何一个装好就返回 0
# try_source <包地址> <已知大小> <所需空间 KB> <必须校验 0|1> [校验地址...]
# 按“太慢就换”的门槛试一个来源。只是因为慢而放弃的，记下第一个，所有来源都不行时回头慢慢下它
# （全线都慢的网络，慢慢下 60 MB 的 JRE 比换成 210 MB 的 JDK 划算）。
try_source() {
    local url="$1" size="$2" required_kb="$3" require_sum="$4"
    shift 4
    if install_archive "$url" "$size" "$required_kb" "$FAST_MIN_SPEED" "$FAST_SPEED_TIME" "$require_sum" "$@"; then
        return 0
    fi
    if [ "$LAST_FAIL_SLOW" = "1" ] && [ ${#SLOW_RETRY[@]} -eq 0 ]; then
        SLOW_RETRY=("$url" "$size" "$required_kb" "$SLOW_MIN_SPEED" "$SLOW_SPEED_TIME" "$require_sum" "$@")
    fi
    return 1
}

# 依次尝试各个来源，任何一个装好就返回 0：
#   Temurin JRE：各镜像 -> GitHub；再 jdk.java.net 的完整 JDK；
#   都不行但有来源只是太慢时，回头不限速地下第一个太慢的来源（只防卡死）
download_java() {
    local base dir file url
    if [ -n "${SOLONCODE_JDK_URL:-}" ]; then
        install_archive "$SOLONCODE_JDK_URL" 0 0 "$SLOW_MIN_SPEED" "$SLOW_SPEED_TIME" 0 \
            "$SOLONCODE_JDK_URL.sha256" "$SOLONCODE_JDK_URL.sha256.txt"
        return
    fi

    SLOW_RETRY=()
    TEMURIN_LISTED_FILE=""
    for base in $TEMURIN_MIRRORS; do
        dir="$base/$JAVA_FEATURE/jre/$TEMURIN_ARCH/$TEMURIN_OS/"
        echo "      Trying mirror ${base#https://}"
        file=$(latest_listed_file "$dir")
        if [ -z "$file" ]; then
            echo "      [Warn] Java $JAVA_FEATURE JRE for $TEMURIN_OS/$TEMURIN_ARCH not found on this mirror"
            continue
        fi
        TEMURIN_LISTED_FILE="$file"
        try_source "$dir$file" 0 "$JRE_REQUIRED_KB" 0 \
            "$(temurin_github_url_of "$file").sha256.txt" "$(temurin_assets_url)" && return 0
    done

    echo "      Trying GitHub (Adoptium)"
    if url=$(temurin_github_url); then
        try_source "$url" 0 "$JRE_REQUIRED_KB" 0 "$url.sha256.txt" "$(temurin_assets_url)" && return 0
    else
        echo "      [Warn] Could not find the Java $JAVA_FEATURE JRE on GitHub"
    fi

    if [ -n "$OPENJDK_PLATFORM" ]; then
        echo "      Falling back to OpenJDK $OPENJDK_VERSION (full JDK, about $(format_size "$(openjdk_package_size "$OPENJDK_PLATFORM")")) from jdk.java.net"
        url="$OPENJDK_BASE_URL/openjdk-${OPENJDK_VERSION}_${OPENJDK_PLATFORM}_bin.tar.gz"
        # 官方源的校验文件与安装包在同一目录，拿不到就不装
        try_source "$url" "$(openjdk_package_size "$OPENJDK_PLATFORM")" "$JDK_REQUIRED_KB" 1 "$url.sha256" && return 0
    fi

    [ ${#SLOW_RETRY[@]} -gt 0 ] || return 1
    echo "      All sources were slow; downloading from the first one without the speed limit"
    install_archive "${SLOW_RETRY[@]}"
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
    echo "        - Eclipse Temurin: https://adoptium.net/"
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
    if ! detect_platform && [ -z "${SOLONCODE_JDK_URL:-}" ]; then
        echo -e "      ${YELLOW}[Warn]${NC} No usable Java ($JAVA_MIN - $JAVA_MAX) found, and it cannot be downloaded automatically: $PLATFORM_REASON"
    else
        echo "      No usable Java ($JAVA_MIN - $JAVA_MAX) found; Java $JAVA_FEATURE will be downloaded to $JDK_HOME_DIR"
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
    if ! detect_platform && [ -z "${SOLONCODE_JDK_URL:-}" ]; then
        echo -e "      ${YELLOW}[Warn]${NC} No usable Java, and automatic download is unavailable: $PLATFORM_REASON"
        print_manual_java_hint
        return 1
    fi
    if ! announce_jdk_download; then
        echo "      Skipped Java download."
        print_manual_java_hint
        return 1
    fi
    if download_java; then
        detect_java quiet || true
        echo -e "      ${GREEN}Installed Java $JAVA_FOUND_MAJOR:${NC} $JDK_HOME_DIR"
        return 0
    fi
    echo -e "      ${YELLOW}[Warn]${NC} Java was not installed (all download sources failed)."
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
