    // ===== 侧边栏工作区全屏 Home（点击展开，盖在当前工作区之上，ESC/关闭退回） =====
    (function () {
        var openBtn = document.getElementById('wsOpenBtn');
        var overlay = document.getElementById('wsHomeOverlay');
        var closeBtn = document.getElementById('wsHomeCloseBtn');
        var searchInput = document.getElementById('wsHomeSearch');
        var recentGrid = document.getElementById('wsHomeRecentGrid');
        var recentSection = document.getElementById('wsHomeRecentSection');
        var launchGrid = document.getElementById('wsHomeLaunchGrid');
        var launchSection = document.getElementById('wsHomeLaunchSection');
        var mountGrid = document.getElementById('wsHomeMountGrid');
        var mountSection = document.getElementById('wsHomeMountSection');
        var goBtn = document.getElementById('wsHomeGoBtn');
        var pickBtn = document.getElementById('wsHomePickBtn');
        var mountSectionEl = document.getElementById('wsHomeMountSection');
        var omni = overlay ? overlay.querySelector('.ws-home-omni') : null;

        // 内存缓存，供搜索过滤复用
        var cache = { launch: null, workspaces: [], mounts: [] };

        function t(key, def) {
            if (!window.I18n || typeof I18n.t !== 'function') return def;
            var v = I18n.t(key);
            return (v && v !== key) ? v : def;
        }

        function esc(s) { return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) { return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]; }); }

        function segOf(p) { return String(p || '').replace(/[\\/]+$/, '').split(/[\\/]/).pop() || p; }

        function matches(kw, text) { return !kw || String(text || '').toLowerCase().indexOf(kw) >= 0; }

        // 兼容点击 SVG/path 等子节点以及缺少 Element.closest() 的浏览器。
        // stopAt 自身也参与匹配，但不会越过当前事件委托容器。
        function closestWithin(node, selector, stopAt) {
            while (node) {
                if (node.nodeType === 1) {
                    var matchesSelector = node.matches || node.msMatchesSelector || node.webkitMatchesSelector;
                    if (matchesSelector && matchesSelector.call(node, selector)) return node;
                }
                if (node === stopAt) break;
                node = node.parentNode;
            }
            return null;
        }

        // 判断输入是否疑似绝对路径（用于跳过列表过滤）
        function looksLikePath(s) { return s.charAt(0) === '/' || /^[A-Za-z]:[\\/]/.test(s); }

        // 根据缓存 + 当前搜索词渲染三段卡片
        function render() {
            var raw = (searchInput.value || '').trim();
            // 输入疑似绝对路径时视为「新建」意图，不拿它过滤列表，保持列表原样
            var kw = looksLikePath(raw) ? '' : raw.toLowerCase();

            // 1. 最近工作区
            var ws = cache.workspaces.filter(function (item) { return matches(kw, item.name) || matches(kw, item.path); });
            var html = '';
            ws.forEach(function (item) {
                var removeLabel = t('sidebar.wsRemove', '移除');
                html += '<div class="ws-home-card" data-id="' + esc(item.id) + '">' +
                    '<div class="ws-home-card-name">' + esc(item.name || item.path) + '</div>' +
                    '<div class="ws-home-card-path" title="' + esc(item.path) + '">' + esc(item.path) + '</div>' +
                    '<button type="button" class="ws-home-card-remove" data-remove="' + esc(item.id) + '" aria-label="' + esc(removeLabel) + '" title="' + esc(removeLabel) + '">' + SVG_TRASH + '</button></div>';
            });
            recentGrid.innerHTML = html || '<div class="ws-home-empty">' + t('sidebar.wsEmpty', '暂无其他工作区') + '</div>';

            // 2. 启动目录。主目录裸启动时只用于说明当前路径，不允许把整个 ~ 再次选为工作区。
            var lp = (cache.launch && cache.launch.path) ? cache.launch.path : '';
            if (lp && (matches(kw, segOf(lp)) || matches(kw, lp))) {
                var launchSelectable = !cache.launch || cache.launch.selectable !== false;
                launchGrid.innerHTML = launchSelectable
                    ? '<a class="ws-home-card" href="/?workspaceId=launch" target="_blank" rel="noopener">' +
                        '<div class="ws-home-card-name">' + esc(segOf(lp)) + '</div>' +
                        '<div class="ws-home-card-path" title="' + esc(lp) + '">' + esc(lp) + '</div></a>'
                    : '<div class="ws-home-card ws-home-card-disabled" aria-disabled="true" title="' + esc(lp) + '">' +
                        '<div class="ws-home-card-name">' + esc(segOf(lp)) + '</div>' +
                        '<div class="ws-home-card-path" title="' + esc(lp) + '">' + esc(lp) + '</div></div>';
                launchSection.style.display = '';
            } else {
                launchGrid.innerHTML = '';
                launchSection.style.display = 'none';
            }

            // 3. 文件挂载（点击传 alias 走 open 接口）
            var mounts = cache.mounts.filter(function (m) { return matches(kw, m.alias) || matches(kw, m.path); });
            if (mounts.length > 0) {
                var mhtml = '';
                mounts.forEach(function (m) {
                    mhtml += '<div class="ws-home-card" data-alias="' + esc(m.alias) + '">' +
                        '<div class="ws-home-card-name">' + esc(m.alias) + '</div>' +
                        '<div class="ws-home-card-path" title="' + esc(m.path) + '">' + esc(m.path) + '</div></div>';
                });
                mountGrid.innerHTML = mhtml;
                mountSection.style.display = '';
            } else {
                mountGrid.innerHTML = '';
                mountSection.style.display = 'none';
            }
        }

        function load() {
            fetch('/web/workspace/list').then(function (r) {
                return r.json().then(function (res) { return { status: r.status, res: res }; });
            }).then(function (o) {
                var res = o.res || {};
                // 401：认证已开启但会话已过期，直接跳登录页（首次未登录已由服务端在首页拦截重定向）
                if (o.status === 401 || res.code === 401) {
                    window.location.href = '/login';
                    return;
                }
                if (res.code !== 200 || !res.data) {
                    recentGrid.innerHTML = '<div class="ws-home-empty">' + t('sidebar.wsEmpty', '暂无其他工作区') + '</div>';
                    return;
                }
                cache.launch = res.data.launch || null;
                cache.workspaces = res.data.workspaces || [];
                cache.mounts = res.data.mounts || [];
                render();
            }).catch(function () { recentGrid.innerHTML = '<div class="ws-home-empty">' + t('sidebar.wsLoadFailed', '加载失败') + '</div>'; });
        }

        function openHome() {
            // 主目录裸启动：锁定为「只有工作区面板」，隐藏关闭入口（ESC 也不生效）
            if (closeBtn) closeBtn.style.display = window.__wsHomeLocked ? 'none' : '';
            overlay.style.display = 'flex';
            load();
            setTimeout(function () { searchInput.focus(); }, 50);
        }

        function closeHome() {
            // 锁定模式下不允许退回对话界面：必须先选定一个工作区
            if (window.__wsHomeLocked) return;
            overlay.style.display = 'none';
            if (openBtn && typeof openBtn.focus === 'function') openBtn.focus();
        }

        // 点击最近工作区卡片：新 tab 打开；点击移除按钮：从列表移除
        recentGrid.addEventListener('click', function (e) {
            var rmBtn = closestWithin(e.target, '[data-remove]', recentGrid);
            if (rmBtn) {
                var rm = rmBtn.getAttribute('data-remove');
                e.preventDefault();
                e.stopPropagation();
                var doRemove = function () {
                    if (rmBtn.disabled) return;
                    rmBtn.disabled = true;
                    fetch('/web/workspace/remove', { method: 'POST', headers: {'Content-Type': 'application/x-www-form-urlencoded'}, body: 'id=' + encodeURIComponent(rm) })
                        .then(function (r) {
                            return r.json().catch(function () { throw new Error('Invalid server response'); }).then(function (res) {
                                if (!r.ok || !res || res.code !== 200) {
                                    throw new Error((res && (res.description || res.message)) || ('HTTP ' + r.status));
                                }
                                return res;
                            });
                        })
                        .then(function () {
                            // 删除当前页面所属工作区后，旧 workspaceId 已失效；直接回首页，
                            // 不再发起一个必然 404 的列表请求，也避免页面表现为突然断线。
                            if (rm === window.__wsExplicitId) {
                                window.location.replace('/');
                                return;
                            }
                            load();
                        })
                        .catch(function (err) {
                            rmBtn.disabled = false;
                            showToast((err && err.message) || 'remove failed', 'error');
                        });
                };
                if (typeof layer !== 'undefined' && layer.confirm) {
                    layer.confirm(t('sidebar.wsRemoveConfirm', '确定从列表移除该工作区？（不会删除目录）'), { btn: [t('common.delete', '删除'), t('common.cancel', '取消')], icon: 3, offset: '120px' }, function (index) {
                        // 必须先启动删除请求，再关闭确认层；即使第三方弹层关闭异常也不能吞掉提交。
                        doRemove();
                        layer.close(index);
                    });
                } else if (window.confirm(t('sidebar.wsRemoveConfirm', '确定从列表移除该工作区？（不会删除目录）'))) {
                    doRemove();
                }
                return;
            }
            var item = closestWithin(e.target, '.ws-home-card', recentGrid);
            if (item && item.getAttribute('data-id')) {
                window.open('/?workspaceId=' + encodeURIComponent(item.getAttribute('data-id')), '_blank');
                closeHome();
            }
        });

        // 文件挂载点击：传 alias 走 open 接口（后端 @ 解析→落历史→跳转）
        mountGrid.addEventListener('click', function (e) {
            var item = e.target.closest ? e.target.closest('.ws-home-card') : null;
            if (!item) return;
            var alias = item.getAttribute('data-alias');
            if (!alias) return;
            fetch('/web/workspace/open', { method: 'POST', headers: {'Content-Type': 'application/x-www-form-urlencoded'}, body: 'path=' + encodeURIComponent(alias) })
                .then(function (r) { return r.json(); })
                .then(function (res) {
                    if (res.code === 200 && res.data && res.data.id) { window.open('/?workspaceId=' + encodeURIComponent(res.data.id), '_blank'); closeHome(); }
                    else showToast(res.description || res.message || 'open failed', 'error');
                })
                .catch(function () { showToast('open failed', 'error'); });
        });

        function openNew() {
            var path = (searchInput.value || '').trim();
            if (!path) return;
            var isAbs = looksLikePath(path);
            if (!isAbs || path.indexOf('..') >= 0) { showToast(t('sidebar.wsPathInvalid', '请输入合法的本地绝对路径（以 / 或盘符开头，且不含 ..）'), 'error'); return; }
            goBtn.disabled = true;
            fetch('/web/workspace/open', { method: 'POST', headers: {'Content-Type': 'application/x-www-form-urlencoded'}, body: 'path=' + encodeURIComponent(path) })
                .then(function (r) { return r.json(); })
                .then(function (res) {
                    goBtn.disabled = false;
                    if (res.code === 200 && res.data && res.data.id) { window.open('/?workspaceId=' + encodeURIComponent(res.data.id), '_blank'); closeHome(); }
                    else showToast(res.description || res.message || 'open failed', 'error');
                })
                .catch(function () { goBtn.disabled = false; showToast('open failed', 'error'); });
        }

        // 点系统目录选择按钮：后端弹原生对话框，选中后只回填输入框；统一由“打开”按钮提交
        function pickFolder() {
            if (pickBtn.disabled) return;
            pickBtn.disabled = true;
            pickBtn.classList.add('spin');
            // 超时兑底：服务端默认 300s 销毁对话框，前端略放寬20s，保证按钮永不死转
            var abortCtl = (typeof AbortController !== 'undefined') ? new AbortController() : null;
            var abortTimer = abortCtl ? setTimeout(function () { abortCtl.abort(); }, 320000) : null;
            var opts = { method: 'POST' };
            if (abortCtl) opts.signal = abortCtl.signal;
            function done() { pickBtn.disabled = false; pickBtn.classList.remove('spin'); if (abortTimer) clearTimeout(abortTimer); }
            fetch('/web/workspace/pick-directory', opts)
                .then(function (r) { return r.json(); })
                .then(function (res) {
                    done();
                    if (res.code !== 200) { showToast(res.description || res.message || 'pick failed', 'error'); return; }
                    if (res.data && res.data.headless) {
                        // 桌面会话可能在页面加载后消失；静默降级为手工输入，不暴露系统错误。
                        pickBtn.style.display = 'none';
                        return;
                    }
                    var p = res.data && res.data.path;
                    if (!p) return; // 用户取消，静默返回
                    searchInput.value = p;
                    render();
                    searchInput.focus();
                })
                .catch(function () { done(); showToast(t('sidebar.wsPickTimeout', '目录选择超时或失败，请重试'), 'error'); });
        }

        openBtn.addEventListener('click', openHome);
        closeBtn.addEventListener('click', closeHome);
        searchInput.addEventListener('input', render);
        goBtn.addEventListener('click', openNew);
        pickBtn.addEventListener('click', pickFolder);
        // 初始化时探测一次能力（GET 无副作用）：仅在明确支持本机 GUI 时显示按钮。
        // 探测失败保持隐藏，Linux 无桌面服务器不会出现一个注定失败的入口。
        fetch('/web/workspace/pick-directory').then(function (r) { return r.json(); }).then(function (res) {
            if (res.code === 200 && res.data && res.data.available) {
                pickBtn.style.display = '';
                pickBtn.disabled = false;
            }
        }).catch(function () { });
        searchInput.addEventListener('keydown', function (e) { if (e.key === 'Enter') openNew(); });

        // ESC 退回：仅当 Home 可见时处理，且不影响更上层弹层
        document.addEventListener('keydown', function (e) {
            if (e.key !== 'Escape' && e.keyCode !== 27) return;
            if (overlay.style.display === 'none' || overlay.style.display === '') return;
            e.stopPropagation();
            closeHome();
        });

        // 对外暴露：供 /web/chat/meta 回调在「~ 下裸启动」时主动弹面板
        window.openWorkspaceHome = openHome;
        if (window.__wsHomeAutoOpen) {
            // meta 回调先于本脚本执行完成时的补偿路径
            window.__wsHomeAutoOpen = false;
            openHome();
        }
    })();
