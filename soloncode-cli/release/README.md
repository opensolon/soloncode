# 离线安装说明

### 1、系统要求

* Java 8 到 Java 25。SolonCode 自己用的 Java 统一放在 `~/.soloncode/jdk`，由 `bin/jdk.sh`（Windows 为 `bin\jdk.ps1`）按顺序准备：
    1. 安装包根目录有可用的 `jdk` 目录（见第 3 节）时，复制到 `~/.soloncode/jdk`，离线安装也能带上 Java；已是同一版本则不重复复制。
    2. 否则使用已有的 `~/.soloncode/jdk` 或系统里版本合适的 `java`。
    3. 都没有时，不询问、直接下载 Java 25（Eclipse Temurin JRE，约 60 MB）到 `~/.soloncode/jdk`，带进度条与 sha256 校验。来源依次尝试：清华 TUNA 镜像 → 南京大学镜像 → GitHub（Adoptium 官方），某个来源失败或太慢（20 秒内低于 100 KB/s）就换下一个；都不行时改下 OpenJDK 官方源（jdk.java.net）的 OpenJDK 25.0.2 完整 JDK（约 210 MB）。如果所有来源都只是慢（而不是下不了），最后回头从第一个慢的来源不限速地下完。
    * 镜像上没有校验文件，校验值取自 GitHub 上的 `.sha256.txt` 或 Adoptium 接口；两者都取不到时只提示、照常安装（装完会试运行）。校验值对不上则放弃这个来源。jdk.java.net 的包必须校验通过。
    * 安装脚本在最后一步调用它；安装版 `soloncode` 命令和免安装启动器找不到 Java 时也会调用它。也可以手动运行：`jdk.sh check` 只查看现状，`jdk.sh ensure` 准备 Java（Windows：`powershell -ExecutionPolicy Bypass -File jdk.ps1 ensure`）。
    * `~/.soloncode/jdk` 只给 SolonCode 启动器用，不改系统的 `JAVA_HOME` / `PATH`；卸载时一并删除。
    * 自动下载支持：Linux x64 / aarch64 / ppc64le / s390x / riscv64（glibc）、Alpine 等 musl 系统的 x64 / aarch64、macOS x64 / aarch64、Windows x64（Windows 11 ARM64 上以 x64 仿真运行）。jdk.java.net 兜底只覆盖其中的 Linux x64 / aarch64（glibc）、macOS、Windows x64。其他平台（如 32 位 ARM、32 位 Windows）请先自行安装 Java。
    * 环境变量：`SOLONCODE_JDK=skip` 不自动下载（默认直接下载）；`SOLONCODE_JDK_URL` 可改用自己的安装包地址（Linux/macOS 为 tar.gz，Windows 为 zip；同地址加 `.sha256` 存在时会校验）。
* 支持 macOS、Linux、Windows。

### 2、“安装” 或 “更新”脚本

Mac / Linux / Harmony PC：

```bash
sh install.sh
```

macOS 还可以直接双击 `install.mac.command`（会在“终端”里跑 `install.sh`，装完提示 `Press Enter to exit...`，按回车后脚本结束；窗口是否自动关闭由“终端 → 设置 → 描述文件 → Shell → shell 退出后”这个偏好决定）。

Windows (PowerShell)：

```powershell
& "./install.ps1"
```

Windows 离线安装器及生成的启动器以 Windows PowerShell **2.0～5.1** 为兼容目标；`install.ps1` 是唯一正式实现，`install-ps2.ps1` 仅保留为旧入口，需与它放在同一目录。

* PowerShell 3.0～5.1 使用内置 JSON 支持；PowerShell 2.0 需要能加载 `System.Web.Extensions`（通常由 .NET Framework 3.5 提供），安装器会在修改文件前检查，缺失时明确报错。
* 如果执行策略阻止脚本，可以运行同包的 `install.window.cmd`；安装后重新打开终端。
* 脚本兼容目标不等于产品已通过 Server 2008 认证：JDK、系统组件、浏览器及在线下载链路需另行确认。本次兼容改造不覆盖在线 `setup.ps1` 和卸载器。
* 当前尚未完成 Windows PowerShell 2.0～5.1 实机矩阵验证，不能将静态检查视为兼容性认证。

安装脚本会把程序文件写入 `~/.soloncode/`，并尝试将 `soloncode` 命令注册到 PATH。

#### 桌面快捷方式 “SolonCode Web”

安装时还会创建一个带图标的 “SolonCode Web” 快捷方式，点开就像普通软件一样使用 Web 版：

* 位置：Windows 在桌面和开始菜单；macOS 在 `~/Applications/SolonCode Web.app`（启动台、聚焦搜索里能找到，可拖到程序坞）；Linux 在应用菜单和桌面（没有图形桌面的服务器不创建）。
* 点开后：没在运行就在后台启动（不弹终端窗口）并自动打开浏览器；已在运行就只打开浏览器。启动目录是用户主目录 `~`，首次启动只显示工作区选择面板；主目录不会作为文件树工作区扫描，“启动目录”卡片会置灰不可点。选定项目目录后再进入。
* 退出：右键托盘图标（Windows 右下角、macOS 顶部菜单栏）选 “Quit SolonCode Web”。不支持托盘的 Linux 桌面（如未装扩展的 GNOME）可在应用菜单里右键快捷方式选 “Stop SolonCode Web”，或运行 `~/.soloncode/bin/soloncode-web.sh stop`。
* 使用固定端口 4808；桌面版或终端里的 `soloncode web` 已在运行时，快捷方式直接打开它。
* 不想要快捷方式：安装前设置环境变量 `SOLONCODE_SHORTCUT=skip`。卸载时会停掉后台服务并删除快捷方式。
* 重新安装（升级）时，快捷方式启动的 SolonCode Web 会先被停掉（覆盖正在运行的程序会失败或让它崩溃），装完再从快捷方式打开即可；终端里的 `soloncode web` 和桌面版不受影响。
* macOS 的 SolonCode Web.app 是常驻 AppleScript 应用，由应用本身持有 Dock 身份与 SolonCode 图标；启动过程只记日志，不弹系统通知；从 Dock 退出会停止由快捷方式启动的 Web 服务；反过来，从菜单栏图标选“退出”后，App 也会在几秒内跟着退出，再点 Dock 图标即可重新启动。Windows 使用常驻 WinForms 通知区域图标和现代菜单（中文系统显示“打开 / 退出”，其他系统显示“Open / Quit”）；图标可能被 Windows 收纳到任务栏右侧的隐藏图标区域，这不是任务栏应用按钮。启动期间会短暂显示启动状态图标，不弹系统通知。启动记录在 `~/.soloncode/web-launcher.log`。macOS / Linux 日志包含 Java 输出；Windows 启动失败时，在终端里运行 `soloncode web` 查看完整程序输出。


### 3、免安装运行（便携模式）

不想“安装”也可以直接用发布包里的启动器，它们只做一件事：用 Java 运行同包的 `bin/soloncode-cli.jar`，以 **Web 界面** 模式启动（默认端口 4808，并自动打开浏览器）。

Mac / Linux / Harmony PC：

```bash
sh run.sh
```

Windows：

```bat
run.window.cmd
```

* 两个平台都可以直接双击启动，不用开命令行：Windows 双击 `run.window.cmd`（程序退出后窗口会停住，方便看提示）；macOS 双击 `run.mac.command`（会在“终端”里运行 `run.sh`，因为 Finder 里双击 `.sh` 只会用编辑器打开）。
* 启动器不接受参数，也不会做端口探测或接管已在运行的实例：4808 被占用时会直接报错，先关掉前一个窗口再启动。
* 这个包可以放在 U 盘、网络共享目录等任意位置，换台机器就能跑。
* 启动器按顺序找 Java：包根的 `jdk` 目录 → `~/.soloncode/jdk` → 系统 `java`。都没有时会调用同包的 `bin/jdk.sh ensure`（Windows 为 `bin\jdk.ps1`），直接下载 Java 到 `~/.soloncode/jdk` 再启动（来源见第 1 节）；下载的 JDK 不会写进包里。
* 也可以自带 JDK：把解压好的 JDK 目录改名为 `jdk` 放在包根（与 `run.sh` / `run.window.cmd` 同级），启动器会优先用它，不依赖对方机器预装 Java，也不用联网下载；运行安装脚本时它会被复制到 `~/.soloncode/jdk`。
    * Linux / Windows：`jdk/bin/java`（或 `jdk\bin\java.exe`）。
    * macOS：既可以是 `jdk/bin/java`，也可以是解压后多一层目录的 `jdk/Contents/Home/bin/java`。
    * 只认 `jdk` 这一个目录名，不做通配匹配：带版本号的解压目录（如 `jdk-17`）需要手动改名为 `jdk`。
    * 启动器会先跑一次 `java -version` 确认可用；若这个 JDK 跑不起来（比如把 Linux 版拷到了 macOS），会打一条 Warn 并改用下一个候选。用包根 `jdk` 目录时 `JAVA_HOME` 与 `PATH` 也一并指向它；用 `~/.soloncode/jdk` 时不改这两个变量（与安装版一致）。
* 数据固定写到用户主目录（`~/.soloncode`，Windows 为 `%USERPROFILE%\.soloncode`），和安装版共用同一份配置。
* 注意：包根的 `skills/`、`commands/` 是给安装脚本用的，程序运行时只从 `~/.soloncode/` 读取。想在新环境里预置，把它们复制到该目录下即可。
* 如果 macOS 提示“无法验证开发者”，执行一次：`xattr -d com.apple.quarantine run.mac.command install.mac.command run.sh install.sh`。
* 需要交互式命令行（`cli`）、指定端口（`web 4808`）等用法时，用安装版 `soloncode` 命令，或直接运行 `java -jar bin/soloncode-cli.jar --help`。


### 4、安装后的主要目录

```text
~/.soloncode/
+-- AGENTS.md              # 可选，自己写：用户级规范（所有工作区生效，排在项目各层 AGENTS.md 之前；安装不预置，重装保留）
+-- settings.json          # Web 设置页维护的全局配置
+-- bin/
|   +-- soloncode-cli.jar
|   +-- soloncode
|   +-- soloncode.ps1
|   +-- jdk.sh / jdk.ps1     # 检查或准备 Java（check / ensure）
|   +-- soloncode-web.sh / soloncode-web.ps1   # 快捷方式的启动器（start / stop）
|   +-- shortcut.sh / shortcut.ps1             # 创建或删除快捷方式（create / remove）
|   +-- icons/                 # 快捷方式图标
|   +-- uninstall.sh
|   +-- uninstall.mac.command
|   +-- uninstall.ps1
|   +-- uninstall.window.cmd
+-- jdk/                   # SolonCode 用的 Java（复制或下载时才有）
+-- skills/                # 全局 Skills
+-- agents/                # 全局子代理
+-- commands/              # 全局自定义命令
+-- extensions/            # Java 扩展插件
+-- memory/                # 全局长期记忆（默认）
```


### 5、首次配置模型（使用 Web 设置页）

```bash
soloncode web
```

打开浏览器后进入“设置 -> 大语言模型”，添加模型并测试连接。推荐新用户优先使用这种方式。

使用固定端口时，如果该端口已经运行 SolonCode，命令会复用已有实例，并把当前启动目录打开为一个工作区：

```bash
soloncode web
```

如果固定端口被其他服务占用，命令会明确报错。


### 6、如何卸载

Mac / Linux：

```bash
sh ~/.soloncode/bin/uninstall.sh
```

macOS 也可以直接双击 `~/.soloncode/bin/uninstall.mac.command`（会在“终端”里跑 `uninstall.sh`，卸载完提示 `Press Enter to close this window...`，按回车后脚本结束；窗口是否自动关闭由“终端 → 设置 → 描述文件 → Shell → shell 退出后”这个偏好决定）。卸载前请先关掉正在运行的 Web / CLI 窗口，否则进程会残留。

Windows (PowerShell)：

```powershell
& "$HOME/.soloncode/bin/uninstall.ps1"
```
