#!/usr/bin/env bash
# Solon Code CLI 启动器：运行同目录下的 bin/soloncode-cli.jar，启动 Web 界面。
#
# 免安装：把整个目录放到任意位置即可运行。

set -u

SCRIPT_DIR=$(cd "$(dirname "$0")" && pwd)
JAR_FILE="$SCRIPT_DIR/bin/soloncode-cli.jar"

if [ ! -f "$JAR_FILE" ]; then
    echo "[Error] JAR not found: $JAR_FILE" >&2
    echo "        Make sure bin/soloncode-cli.jar ships in the same package." >&2
    exit 1
fi

# 按顺序找 Java：
#   1. 与本脚本同级的 jdk 目录（便携 / U 盘自带 JDK，用户自己放的；只读不写）
#   2. ~/.soloncode/jdk（安装脚本复制或下载的，与安装版 soloncode 命令共用）
#   3. PATH 上的 java
#   4. 都没有时调用同包的 bin/jdk.sh ensure，直接下载 Java 25（Temurin JRE）到 ~/.soloncode/jdk
# 每个 jdk 目录都认 bin/java 与 macOS 的 Contents/Home/bin/java；只认 jdk 这个目录名，不做 jdk* 通配。
# 目录里的 JDK 可能与本机架构不符（例如把 Linux 包拷到 macOS），先跑一次 -version 确认可用。
jdk_home_of() {
    if [ -x "$1/bin/java" ]; then
        printf '%s\n' "$1"
    elif [ -x "$1/Contents/Home/bin/java" ]; then
        printf '%s\n' "$1/Contents/Home"
    else
        return 1
    fi
}

JAVA_BIN=""
if PACKAGE_JDK_HOME=$(jdk_home_of "$SCRIPT_DIR/jdk"); then
    if "$PACKAGE_JDK_HOME/bin/java" -version >/dev/null 2>&1; then
        # 自带 JDK 时 JAVA_HOME / PATH 也指向它（便携场景的既有约定）
        JAVA_BIN="$PACKAGE_JDK_HOME/bin/java"
        JAVA_HOME="$PACKAGE_JDK_HOME"
        PATH="$PACKAGE_JDK_HOME/bin:$PATH"
        export JAVA_HOME PATH
    else
        echo "[Warn] $PACKAGE_JDK_HOME cannot be executed, ignoring it." >&2
    fi
fi

# ~/.soloncode/jdk 只用来启动 SolonCode，不导出 JAVA_HOME/PATH（与安装版启动器一致，免得影响替用户执行的 mvn 等命令）
find_user_jdk() {
    local home
    home=$(jdk_home_of "$HOME/.soloncode/jdk") || return 1
    if "$home/bin/java" -version >/dev/null 2>&1; then
        JAVA_BIN="$home/bin/java"
        return 0
    fi
    echo "[Warn] $home cannot be executed, ignoring it." >&2
    return 1
}

if [ -z "$JAVA_BIN" ] && ! find_user_jdk; then
    if command -v java >/dev/null 2>&1; then
        JAVA_BIN="java"
    elif [ -f "$SCRIPT_DIR/bin/jdk.sh" ]; then
        echo "Java was not found. Preparing a Java runtime in ~/.soloncode/jdk ..."
        bash "$SCRIPT_DIR/bin/jdk.sh" ensure && find_user_jdk
    fi
fi

if [ -z "$JAVA_BIN" ]; then
    echo "[Error] java not found. Install Java 8 - 25, or rerun this script to download Java." >&2
    echo "        Or unpack a JDK into the jdk directory next to this script." >&2
    exit 1
fi

# JDK 24+ 起 System.load 属受限制方法（jansi 加载本地库会触发），会打印 “restricted method”
# 的四行 WARNING；加上 --enable-native-access=ALL-UNNAMED 即可消除。
# 参数名和取值在 17/21/24/25 上完全一致，无需按版本分支；17/21 上本就没有这个
# WARNING（JEP 472 从 24 才开始），加了只是无害空转。JDK 16 及更早（含 8/11）
# 不认 ALL-UNNAMED 这个取值，会当未知参数直接启动失败，所以先探测一次再决定是否附加。
JAVA_OPTS="-Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8"
if "$JAVA_BIN" --enable-native-access=ALL-UNNAMED -version >/dev/null 2>&1; then
    JAVA_OPTS="$JAVA_OPTS --enable-native-access=ALL-UNNAMED"
fi

# JAVA_OPTS 需要按空格拆分，不能加引号
exec "$JAVA_BIN" $JAVA_OPTS -jar "$JAR_FILE" web
