# 离线安装说明

### 1、系统要求

* Java 8 到 Java 25。SolonCode 自己用的 Java 统一放在 `~/.soloncode/jdk`，由 `bin/jdk.sh`（Windows 为 `bin\jdk.ps1`）按顺序准备：
    1. 安装包根目录有可用的 `jdk` 目录（见第 3 节）时，复制到 `~/.soloncode/jdk`，离线安装也能带上 Java；已是同一版本则不重复复制。
    2. 否则使用已有的 `~/.soloncode/jdk` 或系统里版本合适的 `java`。
    3. 都没有时，询问后从 OpenJDK 官方下载源（jdk.java.net）下载 OpenJDK 25.0.2 到 `~/.soloncode/jdk`（带进度条与 sha256 校验）。
    * 安装脚本在最后一步调用它；安装版 `soloncode` 命令和免安装启动器找不到 Java 时也会调用它。也可以手动运行：`jdk.sh check` 只查看现状，`jdk.sh ensure` 准备 Java（Windows：`powershell -ExecutionPolicy Bypass -File jdk.ps1 ensure`）。
    * `~/.soloncode/jdk` 只给 SolonCode 启动器用，不改系统的 `JAVA_HOME` / `PATH`；卸载时一并删除。
    * 官方构建只覆盖 Linux x64 / aarch64（glibc）、macOS x64 / aarch64、Windows x64（Windows 11 ARM64 上以 x64 仿真运行）。其他平台（如 32 位 ARM、Alpine/musl、ppc64le）请先自行安装 Java。
    * 环境变量：`SOLONCODE_JDK=ask`（默认，询问）/ `auto`（不问直接下载）/ `skip`（不下载）；`SOLONCODE_JDK_URL` 可改用自己的安装包地址（Linux/macOS 为 tar.gz，Windows 为 zip；同地址加 `.sha256` 存在时会校验）。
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
* 启动器按顺序找 Java：包根的 `jdk` 目录 → `~/.soloncode/jdk` → 系统 `java`。都没有时会调用同包的 `bin/jdk.sh ensure`（Windows 为 `bin\jdk.ps1`），询问后下载 OpenJDK 到 `~/.soloncode/jdk` 再启动；下载的 JDK 不会写进包里。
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
