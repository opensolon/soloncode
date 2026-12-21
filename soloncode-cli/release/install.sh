#!/bin/bash
# =============================================
#  Solon Code Installer (Linux / macOS)
#  支持重复安装，保留已有 AGENTS.md
#  兼容 bash, zsh, sh 等多种 shell
# =============================================

# 有些用户会用 `sh install.sh` 启动；脚本后续使用了 Bash 数组等语法，先切换到 Bash。
if [ -z "${BASH_VERSION:-}" ]; then
    if command -v bash >/dev/null 2>&1; then
        exec bash "$0" "$@"
    fi
    echo "[Error] Bash is required to run this installer"
    exit 1
fi

set -e

# Colors
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[0;33m'
CYAN='\033[0;36m'
NC='\033[0m' # No Color

echo ""
echo "============================================"
echo -e "   Solon Code Installer"
echo "============================================"
echo ""

# 源目录（脚本所在目录）
SOURCE_DIR="$(cd "$(dirname "$0")" && pwd)"

# 目标目录
TARGET_DIR="$HOME/.soloncode"
TARGET_BIN_DIR="$TARGET_DIR/bin"
TARGET_SKILLS_DIR="$TARGET_DIR/skills"
TARGET_COMMANDS_DIR="$TARGET_DIR/commands"

# 源目录
SOURCE_BIN_DIR="$SOURCE_DIR/bin"
SOURCE_SKILLS_DIR="$SOURCE_DIR/skills"
SOURCE_COMMANDS_DIR="$SOURCE_DIR/commands"

# =============================================
# Java 运行环境由 bin/jdk.sh 负责（检测、复制安装包旁的 jdk、下载 Java 到 ~/.soloncode/jdk）。
# 这里只预检一下，真正准备放在 [6/6]：文件先装好，Java 失败也不影响安装。
# =============================================
JDK_SCRIPT="$SOURCE_BIN_DIR/jdk.sh"
echo -e "${YELLOW}[Pre-check]${NC} Verifying Java installation..."
if [ ! -f "$JDK_SCRIPT" ]; then
    echo -e "      ${YELLOW}[Warn]${NC} $JDK_SCRIPT not found; Java will not be set up by this installer"
elif ! bash "$JDK_SCRIPT" check; then
    echo "      SolonCode will still be installed; Java is checked again in step 6."
fi
echo ""

# =============================================
# 检查源目录是否存在
# =============================================
if [ ! -d "$SOURCE_BIN_DIR" ]; then
    echo "[Error] Source bin directory not found: $SOURCE_BIN_DIR"
    exit 1
fi

# =============================================
# [1/6] 检查并备份已有的 AGENTS.md，并迁移旧版本文件
# =============================================
echo "[1/6] Checking for existing configuration..."
AGENTS_BACKUP=""
TARGET_AGENTS="$TARGET_DIR/AGENTS.md"
OLD_TARGET_AGENTS="$TARGET_BIN_DIR/AGENTS.md"

# 迁移旧版本的 AGENTS.md（从 bin/ 目录移动到根目录）
if [ -f "$OLD_TARGET_AGENTS" ] && [ ! -f "$TARGET_AGENTS" ]; then
    mv "$OLD_TARGET_AGENTS" "$TARGET_AGENTS"
    echo "      Migrated AGENTS.md from bin/ to root directory"
fi

# 备份现有的 AGENTS.md
if [ -f "$TARGET_AGENTS" ]; then
    AGENTS_BACKUP=$(mktemp)
    cp "$TARGET_AGENTS" "$AGENTS_BACKUP"
    echo "      Found existing AGENTS.md (will be preserved)"
else
    echo "      No existing AGENTS.md found"
fi

# =============================================
# [2/6] 创建目标目录结构
# =============================================
echo ""
echo "[2/6] Preparing target directory: $TARGET_DIR"

mkdir -p "$TARGET_DIR"
mkdir -p "$TARGET_BIN_DIR"
mkdir -p "$TARGET_SKILLS_DIR"
mkdir -p "$TARGET_COMMANDS_DIR"

echo "      Created directory structure"

# 快捷方式启动的 SolonCode Web 在后台运行，用户往往忘了它还开着：覆盖正在使用的 jar 会让它崩溃，
# 先停掉。用已安装的旧脚本（它知道自己的记录在哪）；只停快捷方式启动的，终端里的、桌面版的不动。
WEB_STOPPED_FOR_UPDATE=false
if [ -f "$TARGET_BIN_DIR/soloncode-web.sh" ]; then
    WEB_STOP_STATUS=0
    bash "$TARGET_BIN_DIR/soloncode-web.sh" stop-shortcut >/dev/null 2>&1 || WEB_STOP_STATUS=$?
    case "$WEB_STOP_STATUS" in
        0)
            WEB_STOPPED_FOR_UPDATE=true
            echo "      Stopped the running SolonCode Web for the update"
            ;;
        3) ;;
        *) echo -e "      ${YELLOW}[Warn]${NC} Could not stop the running SolonCode Web; quit it from its tray icon if the update fails" ;;
    esac
fi

# =============================================
# [3/6] 复制文件
# =============================================
echo ""
echo "[3/6] Copying files..."

# 复制 bin 目录内容
cp -R "$SOURCE_BIN_DIR/"* "$TARGET_BIN_DIR/" 2>/dev/null || true
echo "      Copied bin/ directory"

# 复制 skills 目录（仅同名目录替换，保留用户自行安装的 skill）
if [ -d "$SOURCE_SKILLS_DIR" ]; then
    mkdir -p "$TARGET_SKILLS_DIR"
    # 仅遍历安装包自带的 skill 子目录，逐个替换同名目录
    for SKILL_PATH in "$SOURCE_SKILLS_DIR"/*/; do
        # 防止没有匹配项时 glob 原样返回
        [ -d "$SKILL_PATH" ] || continue
        SKILL_NAME=$(basename "$SKILL_PATH")
        # 删除目标中的同名 skill 目录后再复制（不影响其他用户 skill）
        if [ -d "$TARGET_SKILLS_DIR/$SKILL_NAME" ]; then
            rm -rf "$TARGET_SKILLS_DIR/$SKILL_NAME"
        fi
        cp -R "$SKILL_PATH" "$TARGET_SKILLS_DIR/$SKILL_NAME" 2>/dev/null || true
        echo "      Updated skill: $SKILL_NAME"
    done
else
    echo "      No skills/ directory to copy"
fi

# 复制 commands 目录（仅替换安装包自带的同名命令文件，保留用户自建命令）
if [ -d "$SOURCE_COMMANDS_DIR" ]; then
    mkdir -p "$TARGET_COMMANDS_DIR"
    # 使用普通重定向而非 Bash 专属的进程替换，避免通过 sh 执行时出现语法错误
    COMMAND_LIST=$(mktemp)
    find "$SOURCE_COMMANDS_DIR" -type f -print > "$COMMAND_LIST"
    while IFS= read -r COMMAND_PATH; do
        [ -n "$COMMAND_PATH" ] || continue
        COMMAND_RELATIVE_PATH=${COMMAND_PATH#"$SOURCE_COMMANDS_DIR"/}
        TARGET_COMMAND_PATH="$TARGET_COMMANDS_DIR/$COMMAND_RELATIVE_PATH"
        TARGET_COMMAND_PARENT=$(dirname "$TARGET_COMMAND_PATH")

        mkdir -p "$TARGET_COMMAND_PARENT"
        if [ -d "$TARGET_COMMAND_PATH" ]; then
            echo "[Error] Command target is a directory: $TARGET_COMMAND_PATH"
            rm -f "$COMMAND_LIST"
            exit 1
        fi

        # 先复制到同目录临时文件，再替换目标，避免复制中断破坏已有命令
        COMMAND_TEMP_PATH=$(mktemp "$TARGET_COMMAND_PARENT/.soloncode-command.XXXXXX")
        if ! cp "$COMMAND_PATH" "$COMMAND_TEMP_PATH"; then
            rm -f "$COMMAND_TEMP_PATH" "$COMMAND_LIST"
            exit 1
        fi
        if ! mv -f "$COMMAND_TEMP_PATH" "$TARGET_COMMAND_PATH"; then
            rm -f "$COMMAND_TEMP_PATH" "$COMMAND_LIST"
            exit 1
        fi
        echo "      Updated command: $COMMAND_RELATIVE_PATH"
    done < "$COMMAND_LIST"
    rm -f "$COMMAND_LIST"
else
    echo "      No commands/ directory to copy"
fi

# 清理旧版安装包自带的 commands/memory.md：/memory 已改为记忆扩展的内置命令（按启用的记忆目录生成正文）。
# 只删与旧版自带内容一致的（没改过）；改过的保留并提示——内置命令先注册，同名的 md 命令不会生效
LEGACY_MEMORY_COMMAND="$TARGET_COMMANDS_DIR/memory.md"
if [ -f "$LEGACY_MEMORY_COMMAND" ]; then
    LEGACY_SUM=$(tr -d '\r' < "$LEGACY_MEMORY_COMMAND" | cksum | awk '{print $1" "$2}')
    case "$LEGACY_SUM" in
        "3312558068 505"|"540860780 1347")
            rm -f "$LEGACY_MEMORY_COMMAND"
            echo "      Removed legacy command: memory.md (/memory is now built in)"
            ;;
        *)
            echo "      [Note] commands/memory.md was customized and is kept, but the built-in /memory takes precedence; rename it to keep using it"
            ;;
    esac
fi

# =============================================
# [4/6] 恢复 AGENTS.md（如果之前存在）
# =============================================
echo ""
echo "[4/6] Finalizing installation..."

if [ -n "$AGENTS_BACKUP" ]; then
    cp "$AGENTS_BACKUP" "$TARGET_AGENTS"
    rm -f "$AGENTS_BACKUP"
    echo "      Preserved existing AGENTS.md"
fi

# 清理旧位置的 AGENTS.md（如果还存在）
if [ -f "$OLD_TARGET_AGENTS" ]; then
    rm -f "$OLD_TARGET_AGENTS"
fi

# 检查 jar 文件是否存在
if [ ! -f "$TARGET_BIN_DIR/soloncode-cli.jar" ]; then
    echo "[Error] soloncode-cli.jar not found in $TARGET_BIN_DIR"
    exit 1
fi
echo "      Found soloncode-cli.jar"

# =============================================
# [5/6] 创建 soloncode 命令脚本
# =============================================
echo ""
echo "[5/6] Creating 'soloncode' command..."
cat > "$TARGET_BIN_DIR/soloncode" << 'LAUNCHER_EOF'
#!/bin/bash
# Solon Code CLI Launcher. Web 的端口判断必须发生在启动 Java 之前。
SCRIPT_PATH="$0"
while [ -L "$SCRIPT_PATH" ]; do
    SCRIPT_DIR="$(cd "$(dirname "$SCRIPT_PATH")" && pwd)"
    SCRIPT_PATH="$(readlink "$SCRIPT_PATH")"
    case "$SCRIPT_PATH" in /*) ;; *) SCRIPT_PATH="$SCRIPT_DIR/$SCRIPT_PATH" ;; esac
done
SCRIPT_DIR="$(cd "$(dirname "$SCRIPT_PATH")" && pwd)"

open_existing_web() {
    local port="$1" path="$2" info token body response workspace_id curl_status url deadline=0 now
    while :; do
        info=$(curl --noproxy '*' -fsS --connect-timeout 2 --max-time 2 "http://localhost:${port}/web/instance/info" 2>/dev/null)
        curl_status=$?
        if [ "$curl_status" -ne 0 ]; then
            # 只有连接失败才允许启动；连接或响应超时均不能证明端口空闲。
            case "$curl_status" in 7)
                # 曾确认有实例后，连接失败也不能回退启动另一个 Java。
                if [ "$deadline" -eq 0 ]; then return 2; fi
                echo "[Error] SolonCode became unavailable while waiting; please retry." >&2
                return 1 ;; *)
                echo "[Error] Port ${port} is occupied or could not be verified as SolonCode (curl ${curl_status}); refusing to start another instance." >&2
                return 1 ;;
            esac
        fi
        # 字段顺序和 JSON 排版不属于协议；值必须完整匹配，不能把 protocol:10 当作 1。
        info=$(printf '%s' "$info" | tr '\r\n' '  ')
        if ! printf '%s' "$info" | grep -Eq '[{,][[:space:]]*"product"[[:space:]]*:[[:space:]]*"soloncode"[[:space:]]*[,}]'; then
            echo "[Error] Port ${port} is occupied by another service, not SolonCode." >&2
            return 1
        fi
        if ! printf '%s' "$info" | grep -Eq '[{,][[:space:]]*"protocol"[[:space:]]*:[[:space:]]*1[[:space:]]*[,}]'; then
            echo "[Error] SolonCode on port ${port} uses an incompatible handoff protocol." >&2
            return 1
        fi
        if printf '%s' "$info" | grep -Eq '[{,][[:space:]]*"attachSupported"[[:space:]]*:[[:space:]]*true[[:space:]]*[,}]'; then break; fi
        if ! printf '%s' "$info" | grep -Eq '[{,][[:space:]]*"attachSupported"[[:space:]]*:[[:space:]]*false[[:space:]]*[,}]'; then
            echo "[Error] SolonCode returned an invalid handoff capability." >&2
            return 1
        fi
        now=$(date +%s)
        if [ "$deadline" -eq 0 ]; then
            deadline=$((now + 10))
            echo "SolonCode is not ready yet. Waiting..."
        fi
        if [ "$now" -ge "$deadline" ]; then
            echo "[Error] SolonCode is still not ready after 10 seconds. Please retry shortly; no new instance was started." >&2
            return 1
        fi
        sleep 1
    done
    token=$(sed -n 's/.*"token"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' "$HOME/.soloncode/web-instance-${port}.json" 2>/dev/null)
    [ -n "$token" ] || { echo "[Error] SolonCode is already running on port ${port}, but its local handoff record is unavailable." >&2; return 1; }
    body=$(printf '%s' "$path" | sed 's/\\/\\\\/g; s/"/\\"/g')
    printf 'Using the running SolonCode instance on port %s\n' "$port"
    printf 'Opening workspace: %s\n' "$path"
    # 冷工作区需要同步初始化，不能使用健康探测的短超时；失败也不得回退启动 Java。
    response=$(curl --noproxy '*' -fsS --connect-timeout 2 --max-time 10 -X POST \
        -H "Accept: application/json" -H "Content-Type: application/json" \
        -H "X-Soloncode-Attach-Token: ${token}" \
        --data "{\"path\":\"${body}\"}" \
        "http://localhost:${port}/web/instance/attach" 2>/dev/null)
    curl_status=$?
    if [ "$curl_status" -ne 0 ]; then
        if [ "$curl_status" -eq 28 ]; then
            echo "[Error] Opening the workspace timed out; the result is not confirmed. Please retry shortly." >&2
        else
            echo "[Error] Could not open the current directory in the existing SolonCode instance (curl ${curl_status})." >&2
        fi
        return 1
    fi
    workspace_id=$(printf '%s' "$response" | sed -n 's/.*"workspaceId"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p')
    [ -n "$workspace_id" ] || { echo "[Error] Existing SolonCode returned no workspace id." >&2; return 1; }
    url="http://localhost:${port}/?workspaceId=${workspace_id}"
    printf 'URL: %s\n' "$url"
    if command -v open >/dev/null 2>&1; then
        if open "$url" >/dev/null 2>&1; then
            printf '%s\n' "Browser launch requested."
            return 0
        fi
    elif command -v xdg-open >/dev/null 2>&1; then
        if xdg-open "$url" >/dev/null 2>&1; then
            printf '%s\n' "Browser launch requested."
            return 0
        fi
    fi
    echo "Open this URL in your browser: $url"
    return 0
}

# 帮助请求必须直接交给 CLI，不能先探测或打开已有实例。
web_help=false
for arg in "$@"; do
    case "$arg" in -h|--help|-help|--h) web_help=true ;; esac
done
if [ "${1:-}" = "web" ] && [ "$web_help" = false ]; then
    port="${2:-4808}"
    if [ "$port" != "0" ] && printf '%s' "$port" | grep -Eq '^[0-9]+$' && [ "$port" -gt 0 ] && [ "$port" -le 65535 ]; then
        if ! command -v curl >/dev/null 2>&1; then
            echo "[Error] curl is required to inspect the Web port before starting SolonCode." >&2
            exit 1
        fi
        if open_existing_web "$port" "$PWD"; then exit 0; else status=$?; [ "$status" -eq 1 ] && exit "$status"; fi
        printf '%s\n' "Starting SolonCode..." "Keep this terminal open. Press Ctrl+C to stop."
    fi
fi

# SolonCode 用的 Java：先 ~/.soloncode/jdk（与 bin 同级，安装器复制或下载的），再 PATH 上的 java；
# 都没有时调用同目录的 jdk.sh 准备一份。只用来启动 SolonCode，不导出 JAVA_HOME/PATH，
# 免得影响 SolonCode 替用户执行的 mvn 等命令。
JAVA_OPTS="-Dfile.encoding=UTF-8"
# JDK 24+ 把 System.load 归入受限方法（jansi 加载本地库会触发），会打四行
# “restricted method” WARNING；加 --enable-native-access=ALL-UNNAMED 可消除。
# 参数名和取值在 17/21/24/25 上完全一致，无需按版本分支；17/21 上本就没有这个
# WARNING（JEP 472 从 24 才开始），加了只是无害空转。JDK 16 及更早（含 8/11）
# 不认 ALL-UNNAMED 这个取值，会当未知参数直接启动失败，所以直接探测一次，
# 而不是靠版本号猜测。探测同时确认这个 java 能运行（正常情况下只多跑这一次）。
NATIVE_ACCESS=""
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
    local c sys
    JAVA_BIN=""
    for c in "$SCRIPT_DIR/../jdk/bin/java" "$SCRIPT_DIR/../jdk/Contents/Home/bin/java"; do
        [ -x "$c" ] || continue
        try_java "$c" && return 0
        # 损坏、与本机架构不符等：换下一个
        echo "[Warn] $c cannot be executed, ignoring it." >&2
        break
    done
    sys=$(command -v java 2>/dev/null) || return 1
    # macOS 的 /usr/bin/java 是占位程序：没装 JDK 时一运行就弹安装对话框，先静默确认
    if [ "$sys" = "/usr/bin/java" ] && [ "$(uname -s)" = "Darwin" ]; then
        /usr/libexec/java_home >/dev/null 2>&1 || return 1
    fi
    try_java "$sys"
}
if ! find_java; then
    if [ -f "$SCRIPT_DIR/jdk.sh" ]; then
        echo "Java was not found. Preparing a Java runtime in ~/.soloncode/jdk ..."
        bash "$SCRIPT_DIR/jdk.sh" ensure && find_java
    fi
    if [ -z "$JAVA_BIN" ]; then
        echo "[Error] Java not found. Run '$SCRIPT_DIR/jdk.sh ensure' to download Java, or install Java 8 - 25." >&2
        exit 1
    fi
fi
[ -n "$NATIVE_ACCESS" ] && JAVA_OPTS="$JAVA_OPTS $NATIVE_ACCESS"
if [ -n "$MSYSTEM" ]; then
    JAVA_OPTS="$JAVA_OPTS -Djline.terminal.type=xterm-256color"
    if [ -t 0 ] && [ -t 1 ] && command -v winpty >/dev/null 2>&1; then exec winpty "$JAVA_BIN" $JAVA_OPTS -jar "$SCRIPT_DIR/soloncode-cli.jar" "$@"; fi
fi
exec "$JAVA_BIN" $JAVA_OPTS -jar "$SCRIPT_DIR/soloncode-cli.jar" "$@"
LAUNCHER_EOF
chmod +x "$TARGET_BIN_DIR/soloncode"
echo "      Created: $TARGET_BIN_DIR/soloncode"

# =============================================
# [6/6] 确保 Java 运行环境（失败只告警：SolonCode 已装好，可重跑安装或手动装 Java）
# =============================================
echo ""
echo "[6/6] Checking Java runtime..."
JAVA_SUMMARY=""
if [ -f "$JDK_SCRIPT" ] && bash "$JDK_SCRIPT" ensure; then
    # 与启动器的选择顺序一致：先 ~/.soloncode/jdk，再 PATH 上的 java
    for JAVA_CANDIDATE in "$TARGET_DIR/jdk/bin/java" "$TARGET_DIR/jdk/Contents/Home/bin/java"; do
        if [ -x "$JAVA_CANDIDATE" ] && "$JAVA_CANDIDATE" -version >/dev/null 2>&1; then
            JAVA_SUMMARY="$JAVA_CANDIDATE"
            break
        fi
    done
    [ -n "$JAVA_SUMMARY" ] || JAVA_SUMMARY=$(command -v java 2>/dev/null || true)
fi

# =============================================
# 桌面快捷方式 "SolonCode Web"（失败只告警）。SOLONCODE_SHORTCUT=skip 不创建
# Windows 上的 Git Bash 等由 install.ps1 负责，这里只管 macOS / Linux
# =============================================
SHORTCUT_CREATED=false
case "$(uname -s)" in
    Darwin|Linux)
        echo ""
        echo "Creating 'SolonCode Web' shortcut..."
        if [ "${SOLONCODE_SHORTCUT:-}" = "skip" ]; then
            echo "      Skipped (SOLONCODE_SHORTCUT=skip)"
        elif [ -f "$TARGET_BIN_DIR/shortcut.sh" ]; then
            if bash "$TARGET_BIN_DIR/shortcut.sh" create; then
                SHORTCUT_CREATED=true
            else
                echo -e "      ${YELLOW}[Warn]${NC} Shortcut was not created; run 'soloncode web' instead"
            fi
        fi
        ;;
esac

# =============================================
# 配置 PATH 环境变量（兼容多种 shell 和系统）
# =============================================
echo ""
echo "Configuring PATH..."

# 要添加的 PATH 配置
PATH_LINE='export PATH="$PATH:$HOME/.soloncode/bin"'
PATH_MARKER='# Solon Code CLI'

# 检测当前用户默认 shell
USER_SHELL=$(basename "$SHELL" 2>/dev/null || echo "unknown")

# 定义需要配置的 shell 配置文件（按优先级排序）
declare -a CONFIG_FILES=()

case "$USER_SHELL" in
    zsh)
        # Zsh: 优先 .zshrc
        CONFIG_FILES+=("$HOME/.zshrc")
        ;;
    bash)
        # Bash: 不同系统读取不同文件
        # macOS 默认读取 .bash_profile
        # Linux 通常读取 .bashrc
        if [[ "$(uname -s)" == "Darwin" ]]; then
            # macOS
            CONFIG_FILES+=("$HOME/.bash_profile")
            # 同时也写入 .bashrc 以兼容非登录 shell
            CONFIG_FILES+=("$HOME/.bashrc")
        else
            # Linux
            CONFIG_FILES+=("$HOME/.bashrc")
            # 同时也写入 .bash_profile 以兼容登录 shell
            CONFIG_FILES+=("$HOME/.bash_profile")
        fi
        ;;
    fish)
        # Fish shell
        CONFIG_FILES+=("$HOME/.config/fish/config.fish")
        PATH_LINE='set -gx PATH $PATH $HOME/.soloncode/bin'
        ;;
    *)
        # 未知 shell，尝试写入多个文件
        CONFIG_FILES+=("$HOME/.profile")
        CONFIG_FILES+=("$HOME/.bashrc")
        CONFIG_FILES+=("$HOME/.zshrc")
        ;;
esac

# 写入配置文件
CONFIG_UPDATED=false
for CONFIG_FILE in "${CONFIG_FILES[@]}"; do
    # 确保 Fish 使用正确的配置语法
    if [[ "$USER_SHELL" == "fish" && "$CONFIG_FILE" == *".fish" ]]; then
        PATH_LINE='set -gx PATH $PATH $HOME/.soloncode/bin'
    else
        PATH_LINE='export PATH="$PATH:$HOME/.soloncode/bin"'
    fi
    
    # 检查文件是否已包含配置（使用 .soloncode/bin 作为匹配关键词，避免 $HOME 展开导致匹配失败）
    if [ -f "$CONFIG_FILE" ]; then
        if grep -qF '.soloncode/bin' "$CONFIG_FILE" 2>/dev/null; then
            echo "      PATH already configured in $(basename "$CONFIG_FILE")"
            CONFIG_UPDATED=true
            continue
        fi
    fi
    
    # 创建目录（针对 Fish 等需要子目录的情况）
    CONFIG_DIR=$(dirname "$CONFIG_FILE")
    if [ ! -d "$CONFIG_DIR" ]; then
        mkdir -p "$CONFIG_DIR" 2>/dev/null || continue
    fi
    
    # 追加配置
    echo "" >> "$CONFIG_FILE" 2>/dev/null || continue
    echo "$PATH_MARKER" >> "$CONFIG_FILE" 2>/dev/null || continue
    echo "$PATH_LINE" >> "$CONFIG_FILE" 2>/dev/null || continue
    echo "      Added to PATH in $(basename "$CONFIG_FILE")"
    CONFIG_UPDATED=true
done

# =============================================
# 尝试创建软链接到 /usr/local/bin（可选）
# =============================================
SYMLINK_CREATED=false
if [ ! -e "/usr/local/bin/soloncode" ]; then
    if [ -w "/usr/local/bin" ] 2>/dev/null; then
        # 有写权限，直接创建
        ln -sf "$TARGET_BIN_DIR/soloncode" /usr/local/bin/soloncode 2>/dev/null && SYMLINK_CREATED=true
    elif command -v sudo >/dev/null 2>&1; then
        # 尝试用 sudo（非交互式，静默失败）
        if sudo -n true 2>/dev/null; then
            sudo ln -sf "$TARGET_BIN_DIR/soloncode" /usr/local/bin/soloncode 2>/dev/null && SYMLINK_CREATED=true
        fi
    fi
fi

if [ "$SYMLINK_CREATED" = true ]; then
    echo "      Created symlink: /usr/local/bin/soloncode"
fi

# =============================================
# 完成
# =============================================
echo ""
echo -e "${GREEN}============================================${NC}"
echo -e "${GREEN}   Installation Complete!${NC}"
echo -e "${GREEN}============================================${NC}"
echo ""
echo "  Install path: $TARGET_DIR"
if [ "$WEB_STOPPED_FOR_UPDATE" = true ]; then
    echo -e "  ${YELLOW}SolonCode Web was stopped for the update; open it again from its shortcut.${NC}"
fi
if [ "$SHORTCUT_CREATED" = true ]; then
    if [ "$(uname -s)" = "Darwin" ]; then
        echo "  Shortcut:     'SolonCode Web' in Launchpad / ~/Applications"
    else
        echo "  Shortcut:     'SolonCode Web' in the application menu and on the desktop"
    fi
fi
if [ -n "$JAVA_SUMMARY" ]; then
    echo "  Java runtime: $JAVA_SUMMARY"
else
    echo -e "  Java runtime: ${YELLOW}not available - install Java 8 - 25 (or run ~/.soloncode/bin/jdk.sh ensure) before running soloncode${NC}"
fi
echo ""

if [ "$SYMLINK_CREATED" = true ]; then
    echo -e "  ${CYAN}Symlink created: /usr/local/bin/soloncode${NC}"
    echo -e "  You can run ${CYAN}soloncode${NC} directly now!"
else
    echo -e "  ${CYAN}Usage:${NC}"
    echo "    1. Run: source ~/.${USER_SHELL}rc"
    echo "    2. Or restart your terminal"
    echo "    3. Then run: 'soloncode cli' or 'soloncode web'"
fi

echo ""
echo -e "  ${CYAN}Directory structure:${NC}"
echo "    ~/.soloncode/"
echo "    ├── AGENTS.md       (optional, written by you; preserved if exists)"
echo "    ├── bin/            (executables)"
echo "    │   ├── soloncode-cli.jar"
echo "    │   ├── soloncode       (launcher)"
echo "    │   ├── jdk.sh          (check / set up Java: jdk.sh ensure)"
echo "    │   ├── soloncode-web.sh (used by the 'SolonCode Web' shortcut; 'stop' to quit)"
echo "    │   ├── uninstall.sh    (uninstall script)"
echo "    │   ├── uninstall.mac.command  (uninstall by double-click on macOS)"
echo "    ├── jdk/            (Java for SolonCode, if copied or downloaded)"
echo "    ├── skills/         (skill modules)"
echo "    └── commands/       (custom commands)"
echo ""
echo -e "  ${YELLOW}[Tip]${NC} To use soloncode immediately in current terminal:"
echo "    source ~/.${USER_SHELL}rc"
echo ""

# If not called from setup.sh, wait for user input
if [ -z "$SOLONCODE_SETUP" ]; then
    echo "Press Enter to exit..."
    read -r
fi