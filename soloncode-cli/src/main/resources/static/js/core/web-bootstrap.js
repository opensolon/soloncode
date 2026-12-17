    (function() {
        var urlParams = new URLSearchParams(window.location.search);
        // 统一：只认 workspaceId（多工作区ID，如 ws-xxx；特殊值 launch = 启动目录/默认工作区）；旧参数 workspace 已废弃
        var workspace = urlParams.get('workspaceId');
        // 是否由用户显式指定了工作区：用于区分「~ 下裸启动」与「明知故犯地选择启动目录」
        window.__wsExplicitId = workspace || '';
        if (workspace) {
            // 同时劫持 XMLHttpRequest，覆盖 jQuery $.get/$.ajax 等所有请求通道，
            // 避免依赖 $ 就绪时机的 ajaxSetup 方案失效；并统一处理失效工作区 404 引导回 home
            var redirectToHome = (function () {
                // 防抖：3 秒内多次 404 只跳转一次，避免页面加载期多个并发请求同时触发闪跳
                var lastRedirect = 0;
                return function () {
                    var now = Date.now();
                    if (now - lastRedirect < 3000) return;
                    lastRedirect = now;
                    try { window.location.href = '/'; } catch (e) {}
                };
            })();
            var originalFetch = window.fetch; // 必须先捕获，否则下面包装器内引用 originalFetch 会抛 ReferenceError，导致页面所有 fetch 全部失败（"跳回 home"的根因之一）
            var lastAuthRedirect = 0;
            var redirectToLogin = function () {
                var now = Date.now();
                if (now - lastAuthRedirect < 3000) return;
                lastAuthRedirect = now;
                try { window.location.replace('/login'); } catch (e) {}
            };
            var originalOpen = XMLHttpRequest.prototype.open;
            XMLHttpRequest.prototype.open = function() {
                var result = originalOpen.apply(this, arguments);
                try { this.setRequestHeader('X-Workspace-Id', workspace); } catch (e) {}
                this.addEventListener('load', function () {
                    try {
                        if (this.status === 401) {
                            redirectToLogin();
                        } else if (this.status === 404 && String(this.responseText || '').indexOf('WORKSPACE_NOT_FOUND') >= 0) {
                            redirectToHome();
                        }
                    } catch (e) {}
                });
                return result;
            };
            window.fetch = function(input, init) {
                init = init || {};
                init.headers = init.headers || {};
                if (init.headers instanceof Headers) {
                    init.headers.set('X-Workspace-Id', workspace);
                } else if (Array.isArray(init.headers)) {
                    init.headers.push(['X-Workspace-Id', workspace]);
                } else {
                    init.headers['X-Workspace-Id'] = workspace;
                }
                return originalFetch(input, init).then(function (resp) {
                    if (resp && resp.status === 401) {
                        redirectToLogin();
                    } else if (resp && resp.status === 404) {
                        resp.clone().text().then(function (body) {
                            if (String(body).indexOf('WORKSPACE_NOT_FOUND') >= 0) {
                                redirectToHome();
                            }
                        }).catch(function () {});
                    }
                    return resp;
                });
            };
        }
    })();

    var SSE_ENDPOINT = "/web/chat/input";
    // 启动护罩：在获知是否已配置模型前，隐藏主界面，确保无模型时用户首帧看到的就是欢迎面板
    var bootRevealed = false;
    function revealApp() {
        if (bootRevealed) return;
        bootRevealed = true;
        document.body.classList.remove('app-boot');
    }
    setTimeout(revealApp, 2500); // 兠底：接口异常时也正常展示主界面
    // 启动时拉取页面元信息（appTitle / appVersion / workspace / workname），回填标题/侧栏
    fetch('/web/chat/meta').then(function (r) { return r.json(); }).then(function (res) {
        var meta = (res && res.data) ? res.data : res;
        if (!meta) return;
        // 首帧快速判定：未配置过模型时，尽早展示全屏引导面板（无 localStorage 跳过标记，每次启动都展示）
        if (meta.modelConfigured === false) {
            if (window.updateModelOnboarding) {
                // 借助既有函数展示（模型列表为空时会保持显示）
                window.updateModelOnboarding();
            }
        }
        // 在用户主目录下裸启动（无 ?workspaceId= 参数）：锁定为「只有工作区面板」，
        // 不放行到对话界面——必须先选一个工作区（或显式点“启动目录”新窗口打开）。
        // 带了参数（含 workspaceId=launch）即视为用户已知情选择，正常进入对话。
        // 注意：必须在 revealApp() 之前置锁，避免主界面先闪一帧再被盖住。
        if (meta.isHomeWorkspace === true && !window.__wsExplicitId) {
            window.__wsHomeLocked = true;
            document.body.classList.add('ws-home-locked');
            if (typeof window.openWorkspaceHome === 'function') {
                window.openWorkspaceHome();
            } else {
                // 面板初始化脚本尚未执行：置标记，由其自行补开
                window.__wsHomeAutoOpen = true;
            }
        }
        revealApp();
        if (meta.workname || meta.workspace) {
            // 标题：工作区名称 - 完整路径（如 solon-wm - /Users/x/solon-wm）
            var wsPath = meta.workspace ? String(meta.workspace) : '';
            if (wsPath) {
                document.title = (meta.workname || wsPath) + ' - ' + wsPath;
            } else {
                document.title = meta.workname || '';
            }
        }
        var verEl = document.getElementById('appVersionLabel');
        if (verEl && meta.appVersion) verEl.textContent = meta.appVersion;
        // 更新提示：顶部横幅 + 设置面板版本号红点（关闭仅本次会话记忆）
        if (meta.updateAvailable && meta.latestVersion) {
            window._latestVersion = meta.latestVersion;
            var t_ = function (k, d) { return (window.I18n && typeof window.I18n.t === 'function') ? window.I18n.t(k, d) : null; };
            // 版本号红点
            if (verEl) {
                verEl.style.cursor = 'pointer';
                verEl.title = t_('update.newVersion', { version: meta.latestVersion }) || ('新版本 ' + meta.latestVersion);
                if (!document.getElementById('appVersionDot')) {
                    var dot = document.createElement('span');
                    dot.id = 'appVersionDot';
                    dot.textContent = '●';
                    dot.style.cssText = 'color:#f59e0b;font-size:8px;margin-left:4px;vertical-align:middle;';
                    verEl.appendChild(dot);
                }
                verEl.onclick = function () { showUpdateDialog(meta.latestVersion, meta.appVersion); };
            }
            // 顶部横幅
            var dismissedKey = 'updateBannerDismissed:' + meta.latestVersion;
            try { if (sessionStorage.getItem(dismissedKey) !== '1') showUpdateBanner(meta.latestVersion, meta.appVersion, dismissedKey); } catch (e) { showUpdateBanner(meta.latestVersion, meta.appVersion, dismissedKey); }
        }
        if (meta.appTitle) {
            window._cachedAppTitle = meta.appTitle;
            window._renderGreeting = function () {
                if (!window._cachedAppTitle) return;
                var el = document.getElementById('newChatTitle');
                if (!el) return;
                var title = window._cachedAppTitle;
                if (window.I18n && window.I18n.messages && window.I18n.messages[window.I18n.locale]) {
                    el.textContent = window.I18n.t('newchat.greeting', { appTitle: title });
                } else {
                    // 语言包尚未加载，使用默认中文
                    el.textContent = '\u4f60\u597d\uff0c\u6211\u662f ' + title + '\uff01';
                }
            };
            window._renderGreeting();
            document.addEventListener('i18n:switched', window._renderGreeting);
            document.addEventListener('i18n:loaded', window._renderGreeting);
        }
    }).catch(function () { /* ignore */ });

    // ============ 更新提示（横幅 + 升级命令弹层） ============
    function showUpdateBanner(latest, current, dismissedKey) {
        var banner = document.getElementById('updateBanner');
        var textEl = document.getElementById('updateBannerText');
        var linkEl = document.getElementById('updateBannerLink');
        var closeEl = document.getElementById('updateBannerClose');
        if (!banner) return;
        var t_ = function (k, d) { return (window.I18n && typeof window.I18n.t === 'function') ? window.I18n.t(k, d) : null; };
        textEl.textContent = t_('update.bannerText', { version: latest, current: current }) || ('发现新版本 ' + latest + '（当前 ' + current + '）');
        linkEl.textContent = t_('update.viewHow') || '查看升级方式';
        linkEl.onclick = function () { showUpdateDialog(latest, current); };
        closeEl.onclick = function () {
            banner.style.display = 'none';
            try { sessionStorage.setItem(dismissedKey, '1'); } catch (e) { /* ignore */ }
        };
        banner.style.display = 'flex';
        // 语言切换时刷新文案
        function refresh() {
            if (banner.style.display === 'none') return;
            textEl.textContent = t_('update.bannerText', { version: latest, current: current }) || ('发现新版本 ' + latest + '（当前 ' + current + '）');
            linkEl.textContent = t_('update.viewHow') || '查看升级方式';
        }
        document.addEventListener('i18n:loaded', refresh);
        document.addEventListener('i18n:switched', refresh);
    }

    function buildCmdBlock(id, label, cmd, t_) {
        return '<div style="margin-bottom:14px;">'
            + '<div style="font-weight:600;margin-bottom:6px;">' + label + '</div>'
            + '<code style="display:block;background:rgba(127,127,127,.12);padding:8px 10px;border-radius:6px;font-family:monospace;word-break:break-all;">' + cmd + '</code>'
            + '<div style="text-align:center;margin-top:12px;"><button type="button" id="' + id + '" class="layui-btn layui-btn-sm layui-btn-primary" style="white-space:nowrap;" data-cmd="' + cmd.replace(/"/g, '&quot;') + '">' + (t_('update.copy') || '复制') + '</button></div>'
            + '</div>';
    }

    function showUpdateDialog(latest, current) {
        var t_ = function (k, d) { return (window.I18n && typeof window.I18n.t === 'function') ? window.I18n.t(k, d) : null; };
        var cmdMac = 'curl -fsSL https://solon.noear.org/soloncode/setup.sh | bash';
        var cmdWin = 'irm https://solon.noear.org/soloncode/setup.ps1 | iex';
        var html = '<div style="padding:16px;font-size:13px;line-height:1.8;">'
            + '<div style="margin-bottom:12px;">' + (t_('update.dialogDesc', { version: latest, current: current }) || ('当前版本 ' + current + '，最新版本 ' + latest + '。在终端执行以下命令即可升级：')) + '</div>'
            + buildCmdBlock('updateCmdCopyMac', 'Mac / Linux / Harmony PC:', cmdMac, t_)
            + buildCmdBlock('updateCmdCopyWin', 'Windows (PowerShell):', cmdWin, t_)
            + '</div>';
        if (window.layer && layer.open) {
            layer.open({
                type: 1,
                title: t_('update.dialogTitle', { version: latest }) || ('升级到 ' + latest),
                area: ['560px', 'auto'],
                content: html,
                success: function () {
                    ['updateCmdCopyMac', 'updateCmdCopyWin'].forEach(function (bid) {
                        var btn = document.getElementById(bid);
                        if (!btn) return;
                        btn.onclick = function () {
                            var cmd = btn.getAttribute('data-cmd');
                            try {
                                if (navigator.clipboard) { navigator.clipboard.writeText(cmd); }
                                else {
                                    var ta = document.createElement('textarea');
                                    ta.value = cmd; document.body.appendChild(ta); ta.select();
                                    document.execCommand('copy'); document.body.removeChild(ta);
                                }
                                layer.msg(t_('update.copied') || '已复制', { icon: 1, time: 2200, offset: '120px' });
                            } catch (e) { /* ignore */ }
                        };
                    });
                }
            });
        }
    }
    window._showUpdateDialog = showUpdateDialog;
    fetch('/web/settings/general').then(function (r) { return r.json(); }).then(function (resp) {
        if (resp && resp.code === 200 && resp.data) {
            window.cliPrintSimplified = resp.data.cliPrintSimplified !== false;
            // 技能自动发现：关闭时输入框技能选择器的「不限制」改为「清空选择」
            window.skillDiscoveryEnabled = resp.data.skillDiscoveryEnabled !== false;
            document.dispatchEvent(new Event('soloncode:skill-auto-discovery'));
        }
    }).catch(function () { /* ignore */ });
