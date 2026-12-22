/* ===== app-git.js ===== */
/* Filer Panel Git Diff 面板：三态检测、文件列表（带勾选）、Diff Viewer 内联查看、精确提交 */

(function() {
    // ---- DOM 元素 ----
    var tabs = document.querySelectorAll('.workspace-tab');
    var tabContents = document.querySelectorAll('.workspace-tab-content');
    var gitUnavailable = document.getElementById('gitUnavailable');
    var gitUninitialized = document.getElementById('gitUninitialized');
    var gitDiffPanel = document.getElementById('gitDiffPanel');
    var gitBadge = document.getElementById('gitBadge');
    var gitBranch = document.getElementById('gitBranch');
    var gitDiffFileList = document.getElementById('gitDiffFileList');
    var gitDiffEmpty = document.getElementById('gitDiffEmpty');
    var gitInitBtn = document.getElementById('gitInitBtn');
    var gitInitCommit = document.getElementById('gitInitCommit');
    var gitCommitBtn = document.getElementById('gitCommitBtn');
    var gitCommitMsg = document.getElementById('gitCommitMsg');
    var gitCommitBar = document.getElementById('gitCommitBar');
    var gitSelectAll = document.getElementById('gitSelectAll');
    var gitRefreshBtn = document.getElementById('gitRefreshBtn');

    // Diff Viewer / File Viewer 元素（内联在 main-area 内）
    var centerViewer = document.getElementById('centerViewer');
    var centerViewerLabel = document.getElementById('centerViewerLabel');
    var centerViewerFile = document.getElementById('centerViewerFile');
    var centerViewerContent = document.getElementById('centerViewerContent');
    var centerViewerClose = document.getElementById('centerViewerClose');
    // main-area 子视图引用
    var newChatView = document.getElementById('newChatView');

    // ---- 多工作区状态 ----
    var gitWorkspace = 'workspace';
    var gitWritableWorkspaces = [];

    function gitUrl(basePath, params) {
        var query = params || '';
        if (gitWorkspace !== 'workspace') {
            query += (query ? '&' : '') + 'mount=' + encodeURIComponent(gitWorkspace);
        }
        return basePath + (query ? '?' + query : '');
    }

    function loadGitWorkspaces() {
        fetch('/web/chat/filer/workspaces')
            .then(function(r) { return r.json(); })
            .then(function(res) {
                var all = (res && res.data) ? res.data : [];
                // 只保留可写的
                gitWritableWorkspaces = all.filter(function(ws) { return ws.writeable; });
                renderGitWorkspaceBar(gitWritableWorkspaces);
                var exists = gitWritableWorkspaces.some(function(ws) { return ws.id === gitWorkspace; });
                if (!exists) {
                    gitWorkspace = 'workspace';
                }
                loadGitStatus();
            });
    }

    function renderGitWorkspaceBar(list) {
        var $selector = document.getElementById('gitWorkspaceSelector');
        var $name = document.getElementById('gitWorkspaceName');
        var $items = document.getElementById('gitWorkspaceDropdownItems');
        if (!$selector || !$name || !$items) return;
        var currentLabel = '';
        var html = '';
        list.forEach(function(ws) {
        var label = ws.name === '__current_workspace__' ? I18n.t('gitdiff.currentWorkspace') : (ws.name || ws.id);
            if (ws.id === gitWorkspace) currentLabel = label;
            html += '<div class="git-workspace-dropdown-item" data-workspace-id="' + ws.id + '">' + escapeHtml(label) + '</div>';
        });
        $items.innerHTML = html;
        $name.textContent = currentLabel || I18n.t('gitdiff.workspace');
        $name.removeAttribute('data-i18n');
    }
    var chatView = document.getElementById('chatView');

    // ---- 状态 ----
    var gitStatus = null;
    var isInitializing = false;
    var viewerMode = null; // 'diff' | 'file' | null
    // 丢弃过期的文件读取/CM 异步回调，避免旧文件回调覆盖当前视图
    var fileViewRequestSerial = 0;
    var fileRenderSerial = 0;

    // 文件查看上下文（供编辑功能消费：openFileViewer 异步 read 成功后写入）
    var fileViewerCtx = null; // { workspace, apiPath, path, name, status, content, isText }
    // 文件编辑态（非 null 表示当前处于编辑模式）
    var fileEditorState = null; // { workspace, apiPath, path, name, status, originalContent, dirty, saving }

    // ---- 刷新按钮 ----
    if (gitRefreshBtn) {
        gitRefreshBtn.addEventListener('click', function() {
            loadGitStatus();
        });
    }

    // ---- Tab 切换 ----
    tabs.forEach(function(tab) {
        tab.addEventListener('click', function() {
            var targetTab = this.getAttribute('data-tab');
            tabs.forEach(function(t) { t.classList.remove('active'); });
            tabContents.forEach(function(tc) { tc.classList.remove('active'); });
            this.classList.add('active');

            var contentId = 'tabContent' + targetTab.charAt(0).toUpperCase() + targetTab.slice(1);
            var contentEl = document.getElementById(contentId);
            if (contentEl) contentEl.classList.add('active');

            // 切到 Git tab 时刷新
            if (targetTab === 'gitDiff') loadGitStatus();
            // 切到任务 tab 时刷新
            if (targetTab === 'tasks' && window.loadTodos) window.loadTodos();
            // 持久化（后端记忆：localStorage 按 origin 隔离，重启后本地缓存会空）
            UiState.set('workspace-active-tab', targetTab);
        });
    });

    // 恢复 Tab 状态（本地缓存先应用，服务端状态就绪后再校准）
    function restoreActiveTab() {
        var savedTab = UiState.get('workspace-active-tab', null) || UiState.get('filer-active-tab', null);
        if (savedTab === 'gitdiff') savedTab = 'gitDiff';
        if (UiState.get('filer-active-tab', null) !== null) {
            UiState.remove('filer-active-tab'); // 迁移后清理旧 key，避免遗留 filer 前缀
        }
        if (!savedTab || savedTab === 'files') return;

        var savedContentId = 'tabContent' + savedTab.charAt(0).toUpperCase() + savedTab.slice(1);
        var savedTabEl = document.querySelector('.workspace-tab[data-tab="' + savedTab + '"]');
        var savedContentEl = document.getElementById(savedContentId);
        if (!savedTabEl || !savedContentEl || savedTabEl.classList.contains('active')) return;

        tabs.forEach(function(t) { t.classList.remove('active'); });
        tabContents.forEach(function(tc) { tc.classList.remove('active'); });
        savedTabEl.classList.add('active');
        savedContentEl.classList.add('active');
        if (savedTab === 'gitDiff') loadGitStatus();
        if (savedTab === 'tasks' && window.loadTodos) window.loadTodos();
    }

    restoreActiveTab();
    //门面已水合时会立即执行，避免事件早于监听器注册（见 js/ui-state.js）
    UiState.ready(restoreActiveTab);

    // ---- 显示/隐藏状态区 ----
    function showState(state) {
        if (gitUnavailable) gitUnavailable.style.display = 'none';
        if (gitUninitialized) gitUninitialized.style.display = 'none';
        if (gitDiffPanel) gitDiffPanel.style.display = 'none';

        if (state === 'unavailable' && gitUnavailable) gitUnavailable.style.display = '';
        else if (state === 'uninitialized' && gitUninitialized) gitUninitialized.style.display = '';
        else if (state === 'ready' && gitDiffPanel) gitDiffPanel.style.display = '';
    }

    // ---- 加载 Git 状态 ----
    function loadGitStatus() {
        fetch(gitUrl('/web/chat/git/status'))
            .then(function(r) { return r.json(); })
            .then(function(res) {
                var data = (res && res.data) ? res.data : {};
                gitStatus = data;

                if (!data.gitAvailable) {
                    showState('unavailable');
                    return;
                }
                if (!data.initialized) {
                    showState('uninitialized');
                    updateBadge(0);
                    return;
                }

                showState('ready');
                renderBranch(data.branch);
                renderFileList(data);
                updateBadge(
                    (data.changed || []).length +
                    (data.staged || []).length +
                    (data.untracked || []).length
                );
            })
            .catch(function(e) {
                console.error('[gitdiff] status error', e);
                showState('unavailable');
            });
    }

    // ---- 渲染分支名 ----
    function renderBranch(branch) {
        if (gitBranch) gitBranch.textContent = branch || '--';
    }

    // ---- 双击加入对话（复用文件树的插入规则）----
    function insertGitPathToInput(rawPath) {
        if (!rawPath) return;
        var targetInput = (typeof inChatMode !== 'undefined' && inChatMode) ? chatInput : newChatInput;
        if (!targetInput) return;
        var relPath = rawPath.replace(/\/$/, '');
        var insertText = (gitWorkspace !== 'workspace')
            ? '[' + gitWorkspace + '/' + relPath + ']'
            : '[./' + relPath + ']';
        var currentVal = targetInput.value || '';
        var cursorPos = targetInput.selectionStart || currentVal.length;
        var before = currentVal.substring(0, cursorPos);
        var after = currentVal.substring(cursorPos);
        var prefix = (before.length > 0 && !before.endsWith(' ') && !before.endsWith('\n')) ? ' ' : '';
        targetInput.value = before + prefix + insertText + ' ' + after;
        targetInput.focus();
        var newPos = cursorPos + prefix.length + insertText.length + 1;
        targetInput.setSelectionRange(newPos, newPos);
        if (typeof autoResize === 'function') autoResize(targetInput);
    }

    /** 审查列表右键菜单（打开文件 / 打开文件夹），实现在 workspace-files.js */
    function bindGitContextMenu(el, rawPath, name, isDir) {
        el.addEventListener('contextmenu', function(e) {
            if (typeof window.showReviewFileContextMenu !== 'function') return;
            window.showReviewFileContextMenu(e, {
                wsId: gitWorkspace,
                relPath: rawPath,
                name: name || String(rawPath || '').replace(/\/+$/, '').replace(/.*\//, ''),
                isDirectory: !!isDir
            });
        });
    }

    /** 绑定单击/双击：延迟单击以规避双击时的两次 click 冲突 */
    function bindGitClickDblClick(el, onClick, onDblClick) {
        var timer = null;
        el.addEventListener('click', function(e) {
            if (timer) { clearTimeout(timer); timer = null; }
            timer = setTimeout(function() {
                timer = null;
                onClick(e);
            }, 250);
        });
        el.addEventListener('dblclick', function(e) {
            e.stopPropagation();
            e.preventDefault();
            if (timer) { clearTimeout(timer); timer = null; }
            onDblClick(e);
        });
    }

    // ---- 渲染文件列表（带 checkbox）----
    function renderFileList(data) {
        if (!gitDiffFileList) return;

        // 在清空列表前，记录当前已勾选的文件路径
        var prevChecked = {};
        var hasPrevState = false;
        gitDiffFileList.querySelectorAll('.git-file-checkbox').forEach(function(cb) {
            hasPrevState = true;
            if (cb.checked) prevChecked[cb.getAttribute('data-path')] = true;
        });

        // 记录当前已展开的目录路径，以便刷新后恢复
        var prevExpandedDirs = {};
        gitDiffFileList.querySelectorAll('.git-file-item-dir.expanded').forEach(function(item) {
            var p = item.getAttribute('data-path');
            if (p) prevExpandedDirs[p] = true;
        });

        gitDiffFileList.innerHTML = '';

        var files = [];

        // 已暂存
        (data.staged || []).forEach(function(p) {
            files.push({ path: p, status: 'S' });
        });
        // 已修改（未暂存）
        (data.changed || []).forEach(function(p) {
            files.push({ path: p, status: 'M' });
        });
        // 未跟踪
        (data.untracked || []).forEach(function(p) {
            files.push({ path: p, status: '?' });
        });

        if (files.length === 0) {
            if (gitDiffEmpty) gitDiffEmpty.style.display = '';
            gitDiffFileList.style.display = 'none';
            if (gitCommitBar) gitCommitBar.style.display = 'none';
            return;
        }
        if (gitDiffEmpty) gitDiffEmpty.style.display = 'none';
        gitDiffFileList.style.display = '';
        if (gitCommitBar) gitCommitBar.style.display = '';

        files.forEach(function(file) {
            // 判断是否为目录：untracked 目录路径以 / 结尾
            var isDir = file.path.endsWith('/');

            var item = document.createElement('div');
            item.className = 'git-file-item' + (isDir ? ' git-file-item-dir' : '');

            // checkbox：如果之前有选中状态则恢复，否则默认全选
            var cb = document.createElement('input');
            cb.type = 'checkbox';
            cb.className = 'git-file-checkbox';
            cb.checked = hasPrevState ? !!prevChecked[file.path] : true;
            cb.setAttribute('data-path', file.path);
            cb.addEventListener('click', function(e) {
                e.stopPropagation(); // 防止触发外层 click 打开 diff
                syncSelectAll();
            });

            // 状态字母
            var GIT_STATUS_CLASS = { S: 'staged', M: 'modified', A: 'added', D: 'deleted', '?': 'untracked', R: 'renamed', U: 'conflict', C: 'copied' };
            var statusSpan = document.createElement('span');
            statusSpan.className = 'git-status-letter ' + (GIT_STATUS_CLASS[file.status] || 'other');
            statusSpan.textContent = file.status;

            // 文件/文件夹图标 + 路径
            var pathSpan = document.createElement('span');
            pathSpan.className = 'git-file-path';
            var displayPath = isDir ? file.path.slice(0, -1) : file.path;
            pathSpan.title = file.path;
            if (isDir) {
                pathSpan.innerHTML = escapeHtml(displayPath);
            } else {
                pathSpan.textContent = displayPath;
            }

            item.appendChild(cb);
            item.appendChild(statusSpan);
            item.appendChild(pathSpan);

            item.setAttribute('data-status', file.status);
            item.setAttribute('data-path', file.path);

            // 点击文件行：目录展开/折叠，文件打开 diff viewer；双击加入对话
            bindGitClickDblClick(item,
                function(e) {
                    // 避免点 checkbox 时也触发
                    if (e.target === cb) return;
                    if (isDir) {
                        toggleDirExpand(item, file.path);
                    } else {
                        openDiffViewer(file.path, file.status);
                    }
                },
                function(e) {
                    if (e.target === cb) return;
                    insertGitPathToInput(file.path);
                }
            );
            bindGitContextMenu(item, file.path, null, isDir);

            gitDiffFileList.appendChild(item);
        });

        // 恢复之前已展开的目录状态
        Object.keys(prevExpandedDirs).forEach(function(dirPath) {
            gitDiffFileList.querySelectorAll('.git-file-item-dir').forEach(function(item) {
                if (item.getAttribute('data-path') === dirPath && !item.classList.contains('expanded')) {
                    toggleDirExpand(item, dirPath);
                }
            });
        });
    }

    // ---- 目录展开/折叠：列出目录下文件列表 ----
    function toggleDirExpand(item, dirPath, expandDepth) {
        var subList = item.nextElementSibling;
        if (subList && subList.classList.contains('git-dir-sublist')) {
            // 已展开，折叠
            subList.remove();
            item.classList.remove('expanded');
            return;
        }

        // 展开：调用 filer/tree API 获取目录内容
        item.classList.add('expanded');

        var subListEl = document.createElement('div');
        subListEl.className = 'git-dir-sublist';
        subListEl.innerHTML = '<div class="git-dir-loading" style="padding:6px 12px 6px 40px;color:var(--text-secondary);font-size:11px;">' + I18n.t('common.loading') + '...</div>';

        // 在 item 后面插入子列表
        item.parentNode.insertBefore(subListEl, item.nextSibling);

        var treeUrl = '/web/chat/filer/tree?path=' + encodeURIComponent(dirPath.replace(/\/$/, '')) + '&depth=1';
        if (gitWorkspace !== 'workspace') {
            treeUrl += '&mount=' + encodeURIComponent(gitWorkspace);
        }

        fetch(treeUrl)
            .then(function(r) { return r.json(); })
            .then(function(res) {
                var children = (res && res.data) ? res.data : [];
                if (children.length === 0) {
                    subListEl.innerHTML = '<div class="git-dir-empty" style="padding:6px 12px 6px 40px;color:var(--text-secondary);font-size:11px;">' + I18n.t('gitdiff.emptyDirectory') + '</div>';
                    return;
                }

                subListEl.innerHTML = '';
                children.forEach(function(child) {
                    var childItem = document.createElement('div');
                    childItem.className = 'git-file-item git-file-item-child' + (child.type === 'directory' ? ' git-file-item-dir' : '');
                    childItem.setAttribute('data-path', child.path);

                    // 子项图标
                    var childIconSpan = document.createElement('span');
                    childIconSpan.className = 'git-file-child-icon';
                    if (child.type === 'directory') {
                        childIconSpan.innerHTML = '<svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z"/></svg>';
                    } else {
                        childIconSpan.innerHTML = '<svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"/><polyline points="14 2 14 8 20 8"/></svg>';
                    }

                    // 子项路径
                    var childPathSpan = document.createElement('span');
                    childPathSpan.className = 'git-file-path';
                    childPathSpan.title = child.path;
                    childPathSpan.textContent = child.name;

                    childItem.appendChild(childIconSpan);
                    childItem.appendChild(childPathSpan);

                    // 子项点击：文件打开查看，目录递归展开；双击加入对话
                    (function(childNode, childEl) {
                        bindGitClickDblClick(childEl,
                            function() {
                                if (childNode.type === 'directory') {
                                    toggleDirExpand(childEl, childNode.path + '/');
                                } else {
                                    // 未跟踪目录下的文件：用 openFileViewer 打开（status='?' 未跟踪）
                                    openFileViewer(childNode.path, childNode.name, '?');
                                }
                            },
                            function() {
                                insertGitPathToInput(childNode.path);
                            }
                        );
                        bindGitContextMenu(childEl, childNode.path, childNode.name, childNode.type === 'directory');
                    })(child, childItem);

                    subListEl.appendChild(childItem);
                });

                // 借鉴文件树风格：若该层只有一个子节点且为目录，自动穿透展开
                autoExpandSingleGitDir(subListEl, children, (expandDepth || 0) + 1);
            })
            .catch(function(e) {
                subListEl.innerHTML = '<div class="git-dir-error" style="padding:6px 12px 6px 40px;color:var(--color-danger);font-size:11px;">' + I18n.t('gitdiff.loadFailed') + ': ' + escapeHtml(e.message) + '</div>';
            });
    }

    // ---- 自动穿透展开：目录下只有一个子节点且为目录时，继续展开 ----
    var GIT_AUTO_EXPAND_MAX_DEPTH = 20;

    function autoExpandSingleGitDir(subListEl, children, depth) {
        if (!subListEl) return;
        if ((depth || 0) >= GIT_AUTO_EXPAND_MAX_DEPTH) return;
        if (!children || children.length !== 1) return;

        var only = children[0];
        if (!only || only.type !== 'directory') return;

        var onlyEl = null;
        subListEl.querySelectorAll('.git-file-item-dir').forEach(function(el) {
            if (!onlyEl && el.getAttribute('data-path') === only.path) onlyEl = el;
        });
        if (!onlyEl) return;
        // 已展开则跳过
        var next = onlyEl.nextElementSibling;
        if (next && next.classList.contains('git-dir-sublist')) return;

        toggleDirExpand(onlyEl, only.path + '/', depth);
    }

    // ---- 同步全选 checkbox 状态 ----
    function syncSelectAll() {
        if (!gitSelectAll || !gitDiffFileList) return;
        var all = gitDiffFileList.querySelectorAll('.git-file-checkbox');
        var checked = gitDiffFileList.querySelectorAll('.git-file-checkbox:checked');
        gitSelectAll.checked = (all.length > 0 && all.length === checked.length);
    }

    // ---- 全选/取消全选 ----
    if (gitSelectAll) {
        gitSelectAll.addEventListener('change', function() {
            if (!gitDiffFileList) return;
            var cbs = gitDiffFileList.querySelectorAll('.git-file-checkbox');
            var val = this.checked;
            cbs.forEach(function(cb) { cb.checked = val; });
        });
    }

    // ---- 获取选中的文件路径列表 ----
    function getSelectedFiles() {
        if (!gitDiffFileList) return [];
        var checked = gitDiffFileList.querySelectorAll('.git-file-checkbox:checked');
        var paths = [];
        checked.forEach(function(cb) {
            var p = cb.getAttribute('data-path');
            if (p) paths.push(p);
        });
        return paths;
    }

    // ---- 根据文件扩展名推测语言（用于 hljs）----
    function guessLang(path) {
        var ext = (path || '').replace(/.*\./, '').toLowerCase();
        var map = {
            js: 'javascript', jsx: 'javascript', ts: 'typescript', tsx: 'typescript',
            java: 'java', kt: 'kotlin', kts: 'kotlin',
            py: 'python', rb: 'ruby', go: 'go', rs: 'rust',
            c: 'c', h: 'c', cpp: 'cpp', cc: 'cpp', cxx: 'cpp', hpp: 'cpp',
            cs: 'csharp', fs: 'fsharp',
            scala: 'scala', clj: 'clojure', ex: 'elixir', exs: 'elixir',
            html: 'xml', htm: 'xml', xml: 'xml', svg: 'xml',
            css: 'css', scss: 'scss', less: 'less', sass: 'scss',
            json: 'json', yaml: 'yaml', yml: 'yaml', toml: 'ini',
            md: 'markdown', markdown: 'markdown',
            sql: 'sql', sh: 'bash', bash: 'bash', zsh: 'bash',
            dockerfile: 'dockerfile', makefile: 'makefile',
            gradle: 'groovy', groovy: 'groovy',
            lua: 'lua', r: 'r', pl: 'perl', pm: 'perl',
            swift: 'swift', dart: 'dart',
            vue: 'xml', svelte: 'xml',
            properties: 'properties', conf: 'nginx', nginx: 'nginx',
            ini: 'ini', cfg: 'ini',
            txt: 'plaintext'
        };
        // 特殊文件名
        var name = (path || '').replace(/.*\//, '').toLowerCase();
        if (name === 'makefile' || name === 'gnumakefile') return 'makefile';
        if (name === 'dockerfile') return 'dockerfile';
        if (name === '.gitignore' || name === '.gitattributes') return 'bash';
        if (name === 'jenkinsfile') return 'groovy';
        if (name === 'vagrantfile') return 'ruby';
        return map[ext] || '';
    }

    // ---- 格式化文件大小 ----
    function formatSize(bytes) {
        if (bytes < 1024) return bytes + ' B';
        if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + ' KB';
        return (bytes / (1024 * 1024)).toFixed(1) + ' MB';
    }

    // ---- File Viewer：打开文件内容（在 main-area 内）----
    var diffViewerActive = false;

    function openFileViewer(path, name, status, options) {
        if (!centerViewer) return;

        // 编辑态保护：有未保存修改时先确认，确认丢弃后重试打开新文件
        if (fileEditorState) {
            confirmDiscardFileEdit(function() { openFileViewer(path, name, status, options); });
            return; // 同步路径已通过回调重入；异步路径等待确认
        }

        if (typeof window.closeManagementViewer === 'function') window.closeManagementViewer();
        document.body.classList.remove('other-active');
        viewerMode = 'file';
        var requestSerial = ++fileViewRequestSerial;
        fileViewerCtx = null;

        // 隐藏欢迎页和聊天视图
        if (newChatView) newChatView.style.display = 'none';
        if (chatView) chatView.style.display = 'none';

        // 显示 viewer：占据整个中间主区（隐藏顶部条），清理浮层动画类
        document.body.classList.add('memory-active');
        centerViewer.classList.remove('mem-overlay');
        centerViewer.style.display = 'flex';
        diffViewerActive = true;

        // 从路径中解析工作区前缀：@xxx/xxx
        var fileWorkspace = 'workspace';
        var apiPath = path;
        var displayPath = path;
        if (path && path.charAt(0) === '@') {
            var slashIdx = path.indexOf('/');
            if (slashIdx > 1) {
                fileWorkspace = path.substring(0, slashIdx);
                apiPath = path.substring(slashIdx + 1);
                // displayPath 保持原样（含 @xxx/ 前缀）
            }
        } else {
            // 聊天链接显式指定 workspace；旧的文件树入口仍沿用面板选择。
            fileWorkspace = (options && options.mount) || window.activeFilerWorkspace || 'workspace';
            // 如果全局状态是挂载工作区，displayPath 也要补上 @xxx/ 前缀
            if (fileWorkspace !== 'workspace') {
                displayPath = fileWorkspace + '/' + displayPath;
            }
        }

        // 更新 header（显示带工作区前缀的路径）
        if (centerViewerLabel) centerViewerLabel.textContent = I18n.t('centerViewer.fileContent');
        if (centerViewerFile) centerViewerFile.textContent = displayPath;

        // 清理操作栏
        var oldActions = centerViewer.querySelector('.center-viewer-actions');
        if (oldActions) oldActions.remove();

        if (centerViewerContent) centerViewerContent.innerHTML = '<div class="center-viewer-scroll" style="padding:20px;color:var(--text-secondary)">' + I18n.t('common.loading') + '...</div>';

        // 构造原始二进制读取 URL（用于图片/视频/下载）
        var rawUrl = '/web/chat/filer/read-raw?path=' + encodeURIComponent(apiPath);
        if (fileWorkspace !== 'workspace') {
            rawUrl += '&mount=' + encodeURIComponent(fileWorkspace);
        }
        // 多工作区隔离：<img>/<video> 的 src 由浏览器直发，绕过了 fetch/XHR 劫持层，
        // 必须显式在 URL 携带 workspaceId（统一入口 window.wsAndSuffix）
        rawUrl += window.wsAndSuffix();

        // 图片/视频/已知二进制不走文本读取：/read 有 2MB 上限且按 UTF-8 解码，
        // 先读会让超过 2MB 的图片、PDF 直接报错，连「打开文件/下载」都用不了
        if (isImageFile(path) || isVideoFile(path) || isBinaryFile(path)) {
            fileViewerCtx = {
                workspace: fileWorkspace,
                apiPath: apiPath,
                path: path,
                displayPath: displayPath,
                name: name,
                status: status || lookupGitStatus(path),
                content: '',
                isText: false
            };
            renderFileContent('', name, undefined, path, rawUrl);
            renderViewerActions(path, status || lookupGitStatus(path) || null);
            return;
        }

        var readUrl = '/web/chat/filer/read?path=' + encodeURIComponent(apiPath);
        if (fileWorkspace !== 'workspace') {
            readUrl += '&mount=' + encodeURIComponent(fileWorkspace);
        }
        fetch(readUrl)
            .then(function(r) { return r.json(); })
            .then(function(res) {
                // 用户在读取期间切换了文件：旧请求只能结束，不能再改写当前 viewer
                if (requestSerial !== fileViewRequestSerial) return;
                var d = (res && res.data) ? res.data : {};
                if (res && res.code !== 200) {
                    centerViewerContent.innerHTML = '<div class="center-viewer-scroll" style="padding:20px;color:var(--color-danger)">'
                        + escapeHtml((res && res.data && res.data.message) || res.description || I18n.t('gitdiff.cannotReadFile'))
                        + '</div>';
                    return;
                }
                // 保存查看上下文（编辑功能需要：工作区、相对路径、内容、文本判定）
                var isTextFile = true;
                fileViewerCtx = {
                    workspace: fileWorkspace,
                    apiPath: apiPath,
                    path: path,
                    displayPath: displayPath,
                    name: d.name || name,
                    status: status || lookupGitStatus(path),
                    content: d.content || '',
                    isText: isTextFile
                };
                renderFileContent(d.content, d.name || name, d.size, path, rawUrl);
            })
            .catch(function(e) {
                if (centerViewerContent) centerViewerContent.innerHTML = '<div class="center-viewer-scroll" style="padding:20px;color:var(--color-danger)">' + I18n.t('gitdiff.loadFailed') + ': ' + escapeHtml(e.message) + '</div>';
            })
            .finally(function() {
                if (requestSerial !== fileViewRequestSerial) return;
                // 渲染操作按钮：优先用调用方传入的 status（git 面板入口）；
                // 文件树等无 status 入口时查 gitStatus 缓存，查不到（干净文件）则不渲染 git 按钮，
                // 只渲染「编辑」——避免干净文件误显示「加到 Git/回滚」
                renderViewerActions(path, status || lookupGitStatus(path) || null);
            });
    }

    // ---- 文件类型检测（根据扩展名）----
    var MEDIA_IMAGE_EXTS = ['.png', '.jpg', '.jpeg', '.gif', '.webp', '.svg', '.ico', '.bmp'];
    var MEDIA_VIDEO_EXTS = ['.mp4', '.webm', '.ogg', '.mov', '.avi', '.mkv'];
    var BINARY_EXTS = [
        '.pdf', '.zip', '.rar', '.7z', '.tar', '.gz', '.tgz', '.bz2', '.tbz', '.tbz2', '.xz', '.txz', '.cab', '.arj', '.z',
        '.doc', '.docx', '.docm', '.dot', '.dotx', '.dotm',
        '.xls', '.xlsx', '.xlsm', '.xlsb', '.xlt', '.xltx', '.xltm',
        '.ppt', '.pptx', '.pptm', '.pot', '.potx', '.potm', '.pps', '.ppsx', '.ppsm',
        '.odt', '.ods', '.odp', '.wps', '.et', '.dps',
        '.exe', '.dll', '.bin', '.o', '.so', '.dylib'
    ];

    /**
     * 检测文件是否为图片类型。
     */
    function isImageFile(filePath) {
        var lower = (filePath || '').toLowerCase();
        return MEDIA_IMAGE_EXTS.some(function(ext) { return lower.endsWith(ext); });
    }

    /**
     * 检测文件是否为视频类型。
     */
    function isVideoFile(filePath) {
        var lower = (filePath || '').toLowerCase();
        return MEDIA_VIDEO_EXTS.some(function(ext) { return lower.endsWith(ext); });
    }

    /**
     * 检测文件是否为已知的二进制类型（无法以文本预览）。
     */
    function isBinaryFile(filePath) {
        var lower = (filePath || '').toLowerCase();
        return BINARY_EXTS.some(function(ext) { return lower.endsWith(ext); });
    }

    /**
     * 渲染媒体文件（图片/视频）。
     */
    function renderMediaContent(rawUrl, fileName, isImage) {
        if (!centerViewerContent) return;

        // 隐藏不适用的 Header 按钮（防止从文本/MD 文件切换过来时残留）
        var _mdToggle = document.getElementById('centerViewerMdToggle');
        if (_mdToggle) _mdToggle.style.display = 'none';
        var _copyBtn = document.getElementById('centerViewerCopyBtn');
        if (_copyBtn) _copyBtn.style.display = 'none';
        var _fullscreen = document.getElementById('centerViewerFullscreen');
        if (_fullscreen) _fullscreen.style.display = 'none';
        var _addToChatMedia = document.getElementById('centerViewerAddToChat');
        if (_addToChatMedia) _addToChatMedia.style.display = 'none';

        var displayName = escapeHtml(fileName || '');
        var html = '<div class="file-view-media">';
        html += '<div class="file-view-media-preview">';
        if (isImage) {
            html += '<img src="' + escapeHtml(rawUrl) + '" alt="' + displayName + '" class="file-view-media-img" />';
        } else {
            html += '<video src="' + escapeHtml(rawUrl) + '" controls class="file-view-media-video" autoplay>';
            html += I18n.t('gitdiff.videoNotSupported') + '</video>';
        }
        html += '</div></div>';
        centerViewerContent.innerHTML = html;
        // 原始读取失败（文件不存在、超过 read-raw 上限、无权访问）时给出文字说明，不留一张破图
        var mediaEl = centerViewerContent.querySelector('.file-view-media-img, .file-view-media-video');
        if (mediaEl) {
            mediaEl.addEventListener('error', function() {
                var box = centerViewerContent.querySelector('.file-view-media-preview');
                if (box && box.contains(mediaEl)) {
                    box.innerHTML = '<div style="padding:20px;color:var(--color-danger)">' + escapeHtml(I18n.t('gitdiff.cannotReadFile')) + '</div>';
                }
            });
        }
    }

    /**
     * 渲染二进制文件不可预览提示。
     */
    function renderBinaryUnreadable(fileName) {
        if (!centerViewerContent) return;

        // 隐藏不适用的 Header 按钮（防止从文本/MD 文件切换过来时残留）
        var _mdToggle = document.getElementById('centerViewerMdToggle');
        if (_mdToggle) _mdToggle.style.display = 'none';
        var _copyBtn = document.getElementById('centerViewerCopyBtn');
        if (_copyBtn) _copyBtn.style.display = 'none';
        var _fullscreen = document.getElementById('centerViewerFullscreen');
        if (_fullscreen) _fullscreen.style.display = 'none';
        var _addToChatBin = document.getElementById('centerViewerAddToChat');
        if (_addToChatBin) _addToChatBin.style.display = 'none';

        centerViewerContent.innerHTML = '<div class="center-viewer-scroll" style="padding:40px 20px;text-align:center;color:var(--text-secondary)">'
            + '<svg width="48" height="48" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" style="opacity:0.4;margin-bottom:16px">'
            + '<path d="M14.5 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7.5L14.5 2z"/>'
            + '<polyline points="14 2 14 8 20 8"/>'
            + '<line x1="9" y1="13" x2="15" y2="13"/>'
            + '</svg>'
            + '<div style="font-size:14px;font-weight:500;margin-bottom:6px">' + I18n.t('gitdiff.binaryFile') + '</div>'
            + '<div style="font-size:12px;opacity:0.6">' + escapeHtml(fileName || '') + ' ' + I18n.t('gitdiff.binaryFileHint') + '</div>'
            + '</div>';
    }

    // ---- File Viewer：渲染文件内容（语法高亮 + 行号 / 媒体预览 / 二进制提示）----
    function renderFileContent(content, fileName, fileSize, filePath, rawUrl) {
        if (!centerViewerContent) return;
        var renderSerial = ++fileRenderSerial;

        // ---- 媒体文件类型检测（优先于文本渲染）----
        if (rawUrl && isImageFile(filePath || fileName)) {
            renderMediaContent(rawUrl, fileName || filePath, true);
            return;
        }
        if (rawUrl && isVideoFile(filePath || fileName)) {
            renderMediaContent(rawUrl, fileName || filePath, false);
            return;
        }
        // 已知的二进制文件类型（非图片/视频）—— 显示不可预览提示
        if (isBinaryFile(filePath || fileName)) {
            renderBinaryUnreadable(fileName || filePath);
            return;
        }

        // 重置 MD 切换按钮为初始状态（源码态），应对切换文件时图标未复位的问题
        var _mdToggleReset = document.getElementById('centerViewerMdToggle');
        if (_mdToggleReset) {
            _mdToggleReset.innerHTML = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z"/><circle cx="12" cy="12" r="3"/></svg>';
            _mdToggleReset.title = I18n.t('centerViewer.previewMd');
        }
        // 显示复制按钮（可能在审查详情中被隐藏）
        var _copyBtnReset = document.getElementById('centerViewerCopyBtn');
        if (_copyBtnReset) _copyBtnReset.style.display = '';

        // 显示全屏按钮（可能在审查详情中被隐藏）
        var _fullscreenReset = document.getElementById('centerViewerFullscreen');
        if (_fullscreenReset) _fullscreenReset.style.display = '';

        // 显示「加入对话内容」按钮（文件视图可用）
        var _addToChat = document.getElementById('centerViewerAddToChat');
        if (_addToChat) _addToChat.style.display = '';

        var lang = guessLang(filePath || fileName);

        // 检测是否为 .md 文件
        var isMdFile = /\.md$/i.test(filePath || fileName || "");

        // ---- 骨架先行：先落 .file-view-code 容器，再发起 CM 异步渲染 ----
        // CM 资产已缓存时 ensureCmAssets/loadCmMode 的回调链是同步执行的，
        // 若骨架尚未就位，renderCmView/renderHljsView 会因找不到容器而静默跳过，出现一片白。
        var baseHtml = '<div class="file-view-code' + (lang ? ' hljs-language-' + lang : '') + '"></div>'
            + (isMdFile ? '<div class="file-view-md-frame-wrap" style="display:none;"><iframe class="file-view-md-frame" sandbox="allow-scripts"></iframe></div>' : '');
        centerViewerContent.innerHTML = baseHtml;

        // ---- 统一控件：CodeMirror 只读渲染（与编辑态同一实例类型），hljs 降级 ----
        var cmEntry = CM_MODE_MAP[lang];
        ensureCmAssets(function(cmErr) {
            if (renderSerial !== fileRenderSerial || !fileViewerCtx || viewerMode !== 'file' || fileEditorState) return; // 已切走或已进编辑
            if (cmErr || !window.CodeMirror || !cmEntry) { renderHljsView(); return; }
            loadCmMode(cmEntry.file, function(modeErr) {
                if (renderSerial !== fileRenderSerial || !fileViewerCtx || viewerMode !== 'file' || fileEditorState) return;
                if (modeErr) { renderHljsView(); return; }
                try { renderCmView(cmEntry.mime); } catch (e) {
                    console.warn('[fileView] CodeMirror init failed, fallback to hljs', e);
                    renderHljsView();
                }
            });
        });

        // 只读 CodeMirror 渲染（与编辑态同实例：点「编辑」时同实例 setOption，无重建）
        function renderCmView(mime) {
            var codeBlock = centerViewerContent.querySelector('.file-view-code');
            if (!codeBlock) return renderHljsView();
            // 模式状态只属于文件内层，CodeMirror 独立负责滚动。
            codeBlock.classList.add('file-view-cm-active');
            var host = document.createElement('div');
            host.className = 'file-view-host';
            codeBlock.innerHTML = '';
            codeBlock.appendChild(host);
            fileViewerCtx.cm = CodeMirror(host, {
                value: content,
                mode: mime,
                theme: fileEditTheme || 'idea',
                lineNumbers: true,
                lineWrapping: false,
                readOnly: true,
                styleActiveLine: true,
                extraKeys: {
                    'Ctrl-S': function() {}, 'Cmd-S': function() {}, // 只读态拦截，防误触保存
                    'Ctrl-F': function(cmInst) { cmExecFind(cmInst); },
                    'Cmd-F': function(cmInst) { cmExecFind(cmInst); }
                }
            });
            fileViewerCtx.cm.setSize('100%', '100%');

            // 只让 CodeMirror 内部滚动。此前把宿主强行撑到全文高度，会同时激活
            // 外层 viewer 和 .CodeMirror-scroll 两个纵向滚动容器，长文件尤其明显。
            var refreshReadOnlyCm = function() {
                if (renderSerial !== fileRenderSerial || !fileViewerCtx || fileViewerCtx.cm !== cm || fileEditorState) return;
                cm.refresh();
            };
            var cm = fileViewerCtx.cm;
            refreshReadOnlyCm();
            if (window.requestAnimationFrame) {
                window.requestAnimationFrame(refreshReadOnlyCm);
            } else {
                setTimeout(refreshReadOnlyCm, 0);
            }
        }

        // hljs 降级渲染（CM 资产不可用时；结构与旧显示态一致）
        function renderHljsView() {
            fileViewerCtx && (fileViewerCtx.cm = null);

            var lines = (content || '').split('\n');
            var totalLines = lines.length;
            var codeBlock = centerViewerContent.querySelector('.file-view-code');
            if (!codeBlock) return;
            codeBlock.classList.remove('file-view-cm-active');
            var codeHtml = '';
            for (var i = 0; i < totalLines; i++) {
                var escapedLine = escapeHtml(lines[i]);
                if (escapedLine === '') escapedLine = ' ';
                codeHtml += '<div class="file-view-line">'
                    + '<span class="file-view-num">' + (i + 1) + '</span>'
                    + '<span class="file-view-text">' + escapedLine + '</span>'
                    + '</div>';
            }
            codeBlock.innerHTML = codeHtml;
            if (!lang) return;
            var applyHl = function() {
                if (typeof hljs === 'undefined') return;
                try {
                    var highlighted = hljs.highlight(content, { language: lang, ignoreIllegals: true });
                    var hlLines = highlighted.value.split('\n');
                    var hlHtml = '';
                    for (var j = 0; j < hlLines.length; j++) {
                        hlHtml += '<div class="file-view-line">'
                            + '<span class="file-view-num">' + (j + 1) + '</span>'
                            + '<span class="file-view-text">' + (hlLines[j] || ' ') + '</span>'
                            + '</div>';
                    }
                    codeBlock.innerHTML = hlHtml;
                } catch (e) { /* highlight 失败时保留纯文本 */ }
            };
            if (typeof hljs !== 'undefined') { applyHl(); }
            else if (typeof loadScriptOnce === 'function') {
                loadScriptOnce('/highlight/highlight.min.js', function(err) { if (!err) applyHl(); });
            }
        }

        // （骨架已在上方 CM 渲染链之前就位）

        // ---- 操作 header 中的按钮 ----
        var mdToggleBtn = document.getElementById('centerViewerMdToggle');
        var copyBtn = document.getElementById('centerViewerCopyBtn');

        // 显示/隐藏 MD 切换按钮
        if (mdToggleBtn) {
            mdToggleBtn.style.display = isMdFile ? '' : 'none';
        }

        // 复制按钮事件
        if (copyBtn) {
            (function(rawContent, btn) {
                // 移除旧事件监听（通过克隆替换方式）
                var newBtn = btn.cloneNode(true);
                btn.parentNode.replaceChild(newBtn, btn);

                newBtn.addEventListener('click', function() {
                    if (navigator.clipboard && navigator.clipboard.writeText) {
                        navigator.clipboard.writeText(rawContent).then(function() {
                            showCopyFeedback(newBtn);
                        }).catch(function() {
                            fallbackCopy(rawContent, newBtn);
                        });
                    } else {
                        fallbackCopy(rawContent, newBtn);
                    }
                });

                // 更新全局引用
                copyBtn = newBtn;
            })(content, copyBtn);
        }

        // MD 切换按钮事件
        if (isMdFile && mdToggleBtn) {
            var mdFrameWrap = centerViewerContent.querySelector('.file-view-md-frame-wrap');
            var codeBlock = centerViewerContent.querySelector('.file-view-code');
            var mdRenderedFlag = false;

            if (mdFrameWrap && codeBlock) {
                // 移除旧事件监听
                var newToggle = mdToggleBtn.cloneNode(true);
                mdToggleBtn.parentNode.replaceChild(newToggle, mdToggleBtn);
                mdToggleBtn = newToggle;

                (function(content, toggle, wrap, code) {
                    toggle.addEventListener('click', function() {
                        if (wrap.style.display === 'none') {
                            // 切换到预览模式
                            code.style.display = 'none';
                            wrap.style.display = 'block';
                            // 预览尺寸由内层布局约束，iframe 文档自行滚动。
                            var iframe = wrap.querySelector('iframe');

                            if (!mdRenderedFlag && iframe) {
                                var mdHtml = renderMdForPreview(content);
                                // 应用语法高亮到代码块
                                if (typeof hljs !== 'undefined') {
                                    mdHtml = applyMdHighlight(mdHtml);
                                }
                                var frameDoc = buildMdPreviewDocument(mdHtml);
                                iframe.srcdoc = frameDoc;
                                mdRenderedFlag = true;
                            }

                            // 切换 SVG 图标为"代码"图标
                            toggle.innerHTML = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><polyline points="16 18 22 12 16 6"/><polyline points="8 6 2 12 8 18"/></svg>';
                            toggle.title = I18n.t('centerViewer.changeDetails');
                        } else {
                            // 切换回"源码"模式
                            code.style.display = 'block';
                            wrap.style.display = 'none';

                            // CM 实例经 display:none 后需重算尺寸
                            if (fileViewerCtx && fileViewerCtx.cm) {
                                try { fileViewerCtx.cm.refresh(); } catch (e) { /* 忽略 */ }
                            }

                            // 切换 SVG 图标为"眼睛"图标
                            toggle.innerHTML = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z"/><circle cx="12" cy="12" r="3"/></svg>';
                            toggle.title = I18n.t('centerViewer.previewMd');
                        }
                    });
                })(content, mdToggleBtn, mdFrameWrap, codeBlock);
            }
        }
    }

    // ---- 将选中行/选中内容加入对话输入框 ----
    function addSelectedLinesToChat() {
        var filePath = centerViewerFile ? centerViewerFile.textContent : '';
        if (!filePath) {
            if (typeof showToast === 'function') showToast('No file open', 'error');
            return;
        }

        // 统一控件：查看态为 CM 时，直接从实例取选区行号（DOM 选中不可靠）
        var activeCm = (fileEditorState && fileEditorState.cm) || (fileViewerCtx && fileViewerCtx.cm);
        if (activeCm && !activeCm.getSelection()) {
            insertGitPathToInput(filePath); // 无选中：仅插路径
            return;
        }
        if (activeCm) {
            var from = activeCm.getCursor('from');
            var to = activeCm.getCursor('to');
            var startNum = Math.min(from.line, to.line) + 1; // CM 行 0 起
            var endNum = Math.max(from.line, to.line) + 1;
            insertLineRefToChat(filePath, startNum, endNum);
            return;
        }

        var selection = window.getSelection();
        if (!selection || selection.isCollapsed || !selection.rangeCount) {
            // 没有选中内容，直接插入文件路径引用
            insertGitPathToInput(filePath);
            return;
        }

        var range = selection.getRangeAt(0);
        var startContainer = range.startContainer;
        var endContainer = range.endContainer;

        // 查找选中的起始和结束 .file-view-line 元素
        var startLine = findLineElement(startContainer);
        var endLine = findLineElement(endContainer);

        if (!startLine || !endLine) {
            // 无法确定行号，直接插入文件路径
            if (viewerMode === 'diff') {
                return;
            }
            insertGitPathToInput(filePath);
            return;
        }

        var startNum = getLineNumber(startLine);
        var endNum = getLineNumber(endLine);

        if (startNum === null || endNum === null) {
            // diff 视图中行号可能为 null（如选中 @@ 头或 ---/+++ 元信息行），此时不加入对话避免重复
            if (viewerMode === 'diff') {
                return;
            }
            insertGitPathToInput(filePath);
            return;
        }

        // 确保 start <= end
        if (startNum > endNum) {
            var tmp = startNum;
            startNum = endNum;
            endNum = tmp;
        }

        insertLineRefToChat(filePath, startNum, endNum);
    }

    /** 按行号区间插入文件引用到对话输入框（[path]Lx / [path]Lx-Ly），并清选与反馈 */
    function insertLineRefToChat(filePath, startNum, endNum) {
        var pathRef = (gitWorkspace !== 'workspace')
            ? gitWorkspace + '/' + filePath
            : './' + filePath;
        var insertText;
        if (startNum === endNum) {
            insertText = '[' + pathRef + ']L' + startNum;
        } else {
            insertText = '[' + pathRef + ']L' + startNum + '-L' + endNum;
        }

        // 插入到输入框（复用 insertGitPathToInput 的模式）
        var targetInput = (typeof inChatMode !== 'undefined' && inChatMode) ? chatInput : newChatInput;
        if (!targetInput) return;

        var currentVal = targetInput.value || '';
        var cursorPos = targetInput.selectionStart || currentVal.length;
        var before = currentVal.substring(0, cursorPos);
        var after = currentVal.substring(cursorPos);
        var prefix = (before.length > 0 && !before.endsWith(' ') && !before.endsWith('\n')) ? ' ' : '';
        targetInput.value = before + prefix + insertText + ' ' + after;
        targetInput.focus();
        var newPos = cursorPos + prefix.length + insertText.length + 1;
        targetInput.setSelectionRange(newPos, newPos);
        if (typeof autoResize === 'function') autoResize(targetInput);

        // 清除选中状态（DOM 选区与 CM 选区均清）
        var sel = window.getSelection();
        if (sel) sel.removeAllRanges();
        var _cmSel = (fileEditorState && fileEditorState.cm) || (fileViewerCtx && fileViewerCtx.cm);
        if (_cmSel) { try { _cmSel.setCursor(_cmSel.getCursor()); } catch (e) { /* 忽略 */ } }

        // 反馈提示
        if (typeof showToast === 'function') {
            showToast(I18n.t('centerViewer.addedToChat', { text: insertText }), 'success', 1500);
        }
    }

    /** 从 DOM 节点向上查找最近的行元素（file-view-line 或 git-diff-line） */
    function findLineElement(node) {
        while (node && node !== centerViewerContent) {
            if (node.classList && (node.classList.contains('file-view-line') || node.classList.contains('git-diff-line'))) {
                return node;
            }
            node = node.parentNode;
        }
        return null;
    }

    /** 从行元素中提取行号（支持 file-view-line 和 git-diff-line） */
    function getLineNumber(lineEl) {
        // diff 行：取第二个 .git-line-num（新行号），没有则取第一个
        if (lineEl.classList.contains('git-diff-line')) {
            var numEls = lineEl.querySelectorAll('.git-line-num');
            if (numEls.length >= 2) {
                var newNum = parseInt(numEls[1].textContent, 10);
                if (!isNaN(newNum)) return newNum;
                var oldNum = parseInt(numEls[0].textContent, 10);
                return isNaN(oldNum) ? null : oldNum;
            }
            if (numEls.length === 1) {
                var num = parseInt(numEls[0].textContent, 10);
                return isNaN(num) ? null : num;
            }
            return null;
        }
        // 普通文件行
        var numEl = lineEl.querySelector('.file-view-num');
        if (!numEl) return null;
        var num = parseInt(numEl.textContent, 10);
        return isNaN(num) ? null : num;
    }

    // 绑定「加入对话内容」按钮
    var centerViewerAddToChat = document.getElementById('centerViewerAddToChat');
    if (centerViewerAddToChat) {
        centerViewerAddToChat.addEventListener('click', addSelectedLinesToChat);
    }

    // 复制兜底方法
    function fallbackCopy(text, btn) {
        var ta = document.createElement('textarea');
        ta.value = text;
        ta.style.position = 'fixed';
        ta.style.left = '-9999px';
        document.body.appendChild(ta);
        ta.select();
        try { document.execCommand('copy'); } catch(e) {}
        document.body.removeChild(ta);
        showCopyFeedback(btn);
    }

    // 复制成功反馈（SVG 图标切换为勾选再恢复）
    function showCopyFeedback(btn) {
        var origHtml = btn.innerHTML;
        btn.innerHTML = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="#22c55e" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><polyline points="20 6 9 17 4 12"/></svg>';
        setTimeout(function() {
            btn.innerHTML = origHtml;
        }, 1500);
    }

    // Markdown 辅助函数（用于 iframe 视图预览）
    function renderMdForPreview(text) {
        if (typeof marked === 'undefined') return escapeHtml(text || '');
        try {
            var savedOpts = {};
            // 尝试保存当前全局配置
            if (marked.defaults) {
                savedOpts.breaks = marked.defaults.breaks;
                savedOpts.gfm = marked.defaults.gfm;
                savedOpts.renderer = marked.defaults.renderer;
            }
            // 设置为预览模式
            marked.setOptions({ breaks: true, gfm: true, renderer: null });
            var html = marked.parse(text || '');
            // 多工作区隔离：iframe 内嵌图 src 不走 fetch/XHR 劫持层，重写为 read-raw + workspaceId
            html = html.replace(/<img\s+src="([^"]*)"/gi, function(m, src) {
                if (/^(https?:|data:|\/\/)/i.test(src)) return m;
                var u = '/web/chat/filer/read-raw?path=' + encodeURIComponent(src) + window.wsAndSuffix();
                return '<img src="' + u + '"';
            });
            // 恢复全局配置
            if (marked.defaults) {
                marked.setOptions(savedOpts);
            }
            return html;
        } catch(e) {
            return escapeHtml(text || '');
        }
    }

    function applyMdHighlight(mdHtml) {
        return mdHtml.replace(/<pre><code class="language-(\w+)">([\s\S]*?)<\/code><\/pre>/g, function(match, lang, code) {
            try {
                // 解码 HTML 实体
                var decoded = code.replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&amp;/g, '&').replace(/&quot;/g, '"').replace(/&#39;/g, "'");
                var result = hljs.highlight(decoded, { language: lang, ignoreIllegals: true });
                return '<pre><code class="language-' + lang + ' hljs">' + result.value + '</code></pre>';
            } catch(e) {
                return match;
            }
        });
    }

    function buildMdPreviewDocument(mdHtml) {
        return '<!DOCTYPE html>\n<html lang="zh-CN">\n<head>\n'
            + '<meta charset="utf-8">\n'
            + '<meta name="viewport" content="width=device-width,initial-scale=1">\n'
            + '<style>\n'
            + '  * { margin: 0; padding: 0; box-sizing: border-box; }\n'
            + '  body {\n'
            + '    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif;\n'
            + '    font-size: 15px;\n'
            + '    line-height: 1.7;\n'
            + '    color: #24292e;\n'
            + '    padding: 24px 32px;\n'
            + '    max-width: 960px;\n'
            + '    margin: 0 auto;\n'
            + '    background: #ffffff;\n'
            + '  }\n'
            + '  h1, h2, h3, h4 { margin-top: 24px; margin-bottom: 16px; font-weight: 600; line-height: 1.25; }\n'
            + '  h1 { font-size: 2em; border-bottom: 1px solid #eaecef; padding-bottom: 0.3em; }\n'
            + '  h2 { font-size: 1.5em; border-bottom: 1px solid #eaecef; padding-bottom: 0.3em; }\n'
            + '  h3 { font-size: 1.25em; }\n'
            + '  p, ul, ol, blockquote, table, pre { margin-bottom: 16px; }\n'
            + '  ul, ol { padding-left: 2em; }\n'
            + '  li { margin: 0.25em 0; }\n'
            + '  a { color: #0366d6; text-decoration: none; }\n'
            + '  a:hover { text-decoration: underline; }\n'
            + '  code {\n'
            + '    font-family: "SFMono-Regular", Consolas, "Liberation Mono", Menlo, monospace;\n'
            + '    font-size: 13px;\n'
            + '    background: #f6f8fa;\n'
            + '    padding: 2px 6px;\n'
            + '    border-radius: 3px;\n'
            + '  }\n'
            + '  pre {\n'
            + '    background: #f6f8fa;\n'
            + '    padding: 16px;\n'
            + '    border-radius: 6px;\n'
            + '    overflow-x: auto;\n'
            + '  }\n'
            + '  pre code {\n'
            + '    background: none;\n'
            + '    padding: 0;\n'
            + '    font-size: 13px;\n'
            + '    line-height: 1.5;\n'
            + '  }\n'
            // highlight.js 高亮样式（GitHub Light 主题）
            + '  pre code.hljs{display:block;overflow-x:auto;padding:1em}code.hljs{padding:3px 5px}\n'
            + '  .hljs{color:#24292e;background:#fff}\n'
            + '  .hljs-doctag,.hljs-keyword,.hljs-meta .hljs-keyword,.hljs-template-tag,.hljs-template-variable,.hljs-type,.hljs-variable.language_{color:#d73a49}\n'
            + '  .hljs-title,.hljs-title.class_,.hljs-title.class_.inherited__,.hljs-title.function_{color:#6f42c1}\n'
            + '  .hljs-attr,.hljs-attribute,.hljs-literal,.hljs-meta,.hljs-number,.hljs-operator,.hljs-selector-attr,.hljs-selector-class,.hljs-selector-id,.hljs-variable{color:#005cc5}\n'
            + '  .hljs-meta .hljs-string,.hljs-regexp,.hljs-string{color:#032f62}\n'
            + '  .hljs-built_in,.hljs-symbol{color:#e36209}\n'
            + '  .hljs-code,.hljs-comment,.hljs-formula{color:#6a737d}\n'
            + '  .hljs-name,.hljs-quote,.hljs-selector-pseudo,.hljs-selector-tag{color:#22863a}\n'
            + '  .hljs-subst{color:#24292e}\n'
            + '  .hljs-section{color:#005cc5;font-weight:700}\n'
            + '  .hljs-bullet{color:#735c0f}\n'
            + '  .hljs-emphasis{color:#24292e;font-style:italic}\n'
            + '  .hljs-strong{color:#24292e;font-weight:700}\n'
            + '  .hljs-addition{color:#22863a;background-color:#f0fff4}\n'
            + '  .hljs-deletion{color:#b31d28;background-color:#ffeef0}\n'
            + '  '
            + '  blockquote {\n'
            + '    border-left: 4px solid #dfe2e5;\n'
            + '    padding: 0 16px;\n'
            + '    color: #6a737d;\n'
            + '  }\n'
            + '  img { max-width: 100%; }\n'
            + '  table { border-collapse: collapse; width: 100%; }\n'
            + '  th, td { border: 1px solid #dfe2e5; padding: 6px 13px; }\n'
            + '  th { background: #f6f8fa; font-weight: 600; }\n'
            + '  hr { border: none; border-top: 1px solid #eaecef; margin: 24px 0; }\n'
            + '  ::-webkit-scrollbar { width: 6px; height: 6px; }\n'
            + '  ::-webkit-scrollbar-thumb { background: #c1c1c1; border-radius: 3px; }\n'
            + '</style>\n</head>\n<body>\n'
            + mdHtml + '\n'
            + '</body>\n</html>';
    }

    // ---- Diff Viewer：打开内联 diff（在 main-area 内）----

    function openDiffViewer(path, status) {
        if (!centerViewer) return;
        if (fileEditorState) {
            confirmDiscardFileEdit(function () { openDiffViewer(path, status); });
            return;
        }

        if (typeof window.closeManagementViewer === 'function') window.closeManagementViewer();
        document.body.classList.remove('other-active');
        var requestSerial = ++fileViewRequestSerial;
        fileRenderSerial++;
        viewerMode = 'diff';

        // 隐藏欢迎页和聊天视图
        if (newChatView) newChatView.style.display = 'none';
        if (chatView) chatView.style.display = 'none';

        // 显示 diff viewer：占据整个中间主区（隐藏顶部条），清理浮层动画类
        document.body.classList.add('memory-active');
        centerViewer.classList.remove('mem-overlay');
        centerViewer.style.display = 'flex';
        diffViewerActive = true;

        // 审查详情模式：隐藏"视图"和"复制"按钮（全屏按钮保留）
        var _mdToggle = document.getElementById('centerViewerMdToggle');
        var _copyBtn = document.getElementById('centerViewerCopyBtn');
        var _fullscreenBtn = document.getElementById('centerViewerFullscreen');
        if (_mdToggle) _mdToggle.style.display = 'none';
        if (_copyBtn) _copyBtn.style.display = 'none';
        if (_fullscreenBtn) _fullscreenBtn.style.display = '';
        // Diff 视图显示「加入对话内容」按钮（支持行号选择）
        var _addToChatDiff = document.getElementById('centerViewerAddToChat');
        if (_addToChatDiff) _addToChatDiff.style.display = '';

        if (centerViewerLabel) centerViewerLabel.textContent = I18n.t('centerViewer.changeDetails');
        // 如果是挂载工作区，显示路径时带上 @xxx/ 前缀
        var displayDiffPath = path;
        if (gitWorkspace !== 'workspace') {
            displayDiffPath = gitWorkspace + '/' + displayDiffPath;
        }
        if (centerViewerFile) centerViewerFile.textContent = displayDiffPath;

        // 判断是否是目录（以 / 结尾）
        var isDir = path.endsWith('/');

        if (isDir) {
            // 目录：列出目录下文件列表
            if (centerViewerContent) {
                centerViewerContent.innerHTML = '<div class="center-viewer-scroll" style="padding:20px;color:var(--text-secondary)">'
                    + '<div style="margin-bottom:8px"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z"></path></svg> ' + escapeHtml(displayDiffPath) + '</div>'
                    + '<div id="gitDirFileList" style="margin-top:12px">' + I18n.t('common.loading') + '...</div>'
                    + '</div>';
            }
            renderViewerActions(path, status);

            // 加载目录内容
            var dirTreeUrl = '/web/chat/filer/tree?path=' + encodeURIComponent(path.replace(/\/$/, '')) + '&depth=1';
            if (gitWorkspace !== 'workspace') {
                dirTreeUrl += '&mount=' + encodeURIComponent(gitWorkspace);
            }
            fetch(dirTreeUrl)
                .then(function(r) { return r.json(); })
                .then(function(res) {
                    if (requestSerial !== fileViewRequestSerial) return;
                    var dirListEl = document.getElementById('gitDirFileList');
                    if (!dirListEl) return;
                    var children = (res && res.data) ? res.data : [];
                    if (children.length === 0) {
                        dirListEl.innerHTML = '<div style="color:var(--text-secondary);font-size:12px;padding:8px 0">' + I18n.t('gitdiff.emptyDirectory') + '</div>';
                        return;
                    }
                    var html = '<div style="font-size:12px;">';
                    children.forEach(function(child) {
                        var icon = child.type === 'directory'
                            ? '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z"/></svg>'
                            : '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"/><polyline points="14 2 14 8 20 8"/></svg>';
                        html += '<div class="git-dir-viewer-child" data-path="' + escapeHtml(child.path) + '" data-type="' + child.type + '" style="display:flex;align-items:center;gap:6px;padding:5px 8px;cursor:pointer;border-radius:4px;transition:background 0.15s">'
                            + icon + '<span style="font-family:var(--font-mono);font-size:var(--fs-xs)">' + escapeHtml(child.name) + '</span></div>';
                    });
                    html += '</div>';
                    dirListEl.innerHTML = html;

                    // 绑定点击事件
                    dirListEl.querySelectorAll('.git-dir-viewer-child').forEach(function(childEl) {
                        childEl.addEventListener('mouseenter', function() { this.style.background = 'var(--bg-hover)'; });
                        childEl.addEventListener('mouseleave', function() { this.style.background = ''; });
                        childEl.addEventListener('click', function() {
                            var cp = this.getAttribute('data-path');
                            var ct = this.getAttribute('data-type');
                            if (ct === 'directory') {
                                openDiffViewer(cp + '/', '?');
                            } else {
                                openFileViewer(cp, cp.replace(/.*\//, ''), '?');
                            }
                        });
                    });
                })
                .catch(function(e) {
                    if (requestSerial !== fileViewRequestSerial) return;
                    var dirListEl = document.getElementById('gitDirFileList');
                    if (dirListEl) dirListEl.innerHTML = '<div style="color:var(--color-danger);font-size:12px">' + I18n.t('gitdiff.loadFailed') + ': ' + escapeHtml(e.message) + '</div>';
                });
            return;
        }

        if (centerViewerContent) centerViewerContent.innerHTML = '<div class="center-viewer-scroll" style="padding:20px;color:var(--text-secondary)">' + I18n.t('common.loading') + '...</div>';

        fetch(gitUrl('/web/chat/git/diff', 'path=' + encodeURIComponent(path)))
            .then(function(r) { return r.json(); })
            .then(function(res) {
                if (requestSerial !== fileViewRequestSerial) return;
                var d = (res && res.data) ? res.data : {};
                var diffText = d.diff || '';
                if (!diffText.trim()) {
                    // 后端已对未跟踪文件生成整文件新增 diff；此处仅作兜底空态
                    centerViewerContent.innerHTML = '<div class="center-viewer-scroll" style="padding:20px;color:var(--text-secondary)">'
                        + (status === '?'
                            ? I18n.t('gitdiff.newFileHint')
                            : I18n.t('gitdiff.noChanges'))
                        + '</div>';
                } else {
                    renderViewerDiff(diffText);
                }
            })
            .catch(function(e) {
                if (requestSerial !== fileViewRequestSerial) return;
                if (centerViewerContent) centerViewerContent.innerHTML = '<div class="center-viewer-scroll" style="padding:20px;color:#cb2431">' + I18n.t('gitdiff.loadFailed') + ': ' + escapeHtml(e.message) + '</div>';
            })
            .finally(function() {
                if (requestSerial !== fileViewRequestSerial) return;
                renderViewerActions(path, status);
            });
    }

    // 从 gitStatus 缓存中查文件的当前状态：staged->S / changed->M / untracked->?；查不到返回 null（干净文件）
    function lookupGitStatus(path) {
        if (!gitStatus || !path) return null;
        var normalized = String(path).replace(/^\.\//, '');
        function statusOf(arr, letter) {
            for (var i = 0; i < (arr || []).length; i++) {
                if (String(arr[i]).replace(/^\.\//, '') === normalized) return letter;
            }
            return null;
        }
        return statusOf(gitStatus.staged, 'S')
            || statusOf(gitStatus.changed, 'M')
            || statusOf(gitStatus.untracked, '?')
            || null;
    }

    // Ctrl+F 搜索：addon 就绪则打开 CM 搜索，未就绪静默（浏览器默认 Ctrl+F 仍可用）
    function cmExecFind(cmInst) {
        try {
            if (cmInst.getOption('readOnly')) return; // 只读态不抢浏览器原生 Ctrl+F
            cmInst.execCommand('find');
        } catch (e) { /* addon 未加载，浏览器默认行为 */ }
    }

    // ---- Diff Viewer：渲染操作按钮（添加到Git / 移出暂存 / 回滚）----
    function renderViewerActions(path, status) {
        // 移除旧的操作栏（如有）
        var oldActions = centerViewer.querySelector('.center-viewer-actions');
        if (oldActions) oldActions.remove();

        var actionBar = document.createElement('div');
        actionBar.className = 'center-viewer-actions';
        var hasAction = false;

        if (status === '?') {
            // 未跟踪 -> 提供 "添加到 Git" 按钮
            var addBtn = document.createElement('button');
            addBtn.className = 'git-action-btn git-action-add';
            addBtn.innerHTML = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><line x1="12" y1="5" x2="12" y2="19"/><line x1="5" y1="12" x2="19" y2="12"/></svg> ' + I18n.t('gitdiff.addToGit');
            addBtn.addEventListener('click', function() {
                addBtn.disabled = true;
                addBtn.textContent = I18n.t('gitdiff.adding') + '...';
                fetch(gitUrl('/web/chat/git/stage'), {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({ path: path })
                })
                .then(function(r) { return r.json(); })
                .then(function(res) {
                    if (res && res.code === 200) {
                        loadGitStatus();
                        closeCenterViewer();
                    } else {
                        showToast(I18n.t('toast.operateFailed') + '：' + gitActionError(res), 'error');
                        addBtn.disabled = false;
                        addBtn.innerHTML = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><line x1="12" y1="5" x2="12" y2="19"/><line x1="5" y1="12" x2="19" y2="12"/></svg> ' + I18n.t('gitdiff.addToGit');
                    }
                })
                .catch(function(e) {
                    showToast(I18n.t('toast.operateFailed') + '：' + e.message, 'error');
                    addBtn.disabled = false;
                    addBtn.innerHTML = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><line x1="12" y1="5" x2="12" y2="19"/><line x1="5" y1="12" x2="19" y2="12"/></svg> ' + I18n.t('gitdiff.addToGit');
                });
            });
            actionBar.appendChild(addBtn);
            hasAction = true;
        }

        if (status === 'S') {
            // 已暂存 -> 提供 "移出暂存" 按钮
            var unstageBtn = document.createElement('button');
            unstageBtn.className = 'git-action-btn git-action-unstage';
            unstageBtn.innerHTML = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><line x1="5" y1="12" x2="19" y2="12"/></svg> ' + I18n.t('gitdiff.unstage');
            unstageBtn.addEventListener('click', function() {
                unstageBtn.disabled = true;
                unstageBtn.textContent = I18n.t('gitdiff.unstaging') + '...';
                fetch(gitUrl('/web/chat/git/unstage'), {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({ path: path })
                })
                .then(function(r) { return r.json(); })
                .then(function(res) {
                    if (res && res.code === 200) {
                        loadGitStatus();
                        closeCenterViewer();
                    } else {
                        showToast(I18n.t('toast.operateFailed') + '：' + gitActionError(res), 'error');
                        unstageBtn.disabled = false;
                        unstageBtn.innerHTML = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><line x1="5" y1="12" x2="19" y2="12"/></svg> ' + I18n.t('gitdiff.unstage');
                    }
                })
                .catch(function(e) {
                    showToast(I18n.t('toast.operateFailed') + '：' + e.message, 'error');
                    unstageBtn.disabled = false;
                    unstageBtn.innerHTML = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><line x1="5" y1="12" x2="19" y2="12"/></svg> ' + I18n.t('gitdiff.unstage');
                });
            });
            actionBar.appendChild(unstageBtn);
            hasAction = true;
        }

        // 所有变更状态均可回滚：已修改 / 已暂存 / 未跟踪
        if (status === 'M' || status === 'S' || status === '?') {
            var discardBtn = document.createElement('button');
            discardBtn.className = 'git-action-btn git-action-discard';
            discardBtn.title = status === '?'
                ? I18n.t('gitdiff.discardUntrackedHint')
                : I18n.t('gitdiff.discardHint');
            discardBtn.innerHTML = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><polyline points="1 4 1 10 7 10"/><path d="M3.51 15a9 9 0 1 0 2.13-9.36L1 10"/></svg> ' + I18n.t('gitdiff.discard');
            discardBtn.addEventListener('click', function() {
                var confirmMsg = status === '?'
                    ? I18n.t('gitdiff.confirmDeleteUntracked', { path: path })
                    : I18n.t('gitdiff.confirmDiscard', { path: path });
                var confirmTitle = status === '?' ? I18n.t('history.confirmDelete') : I18n.t('gitdiff.confirmDiscardTitle');
                var confirmBtn = status === '?' ? I18n.t('common.delete') : I18n.t('gitdiff.discard');
                var discardIconHtml = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><polyline points="1 4 1 10 7 10"/><path d="M3.51 15a9 9 0 1 0 2.13-9.36L1 10"/></svg> ' + I18n.t('gitdiff.discard');

                function doDiscard() {
                    discardBtn.disabled = true;
                    discardBtn.textContent = I18n.t('gitdiff.discarding') + '...';
                    fetch(gitUrl('/web/chat/git/discard'), {
                        method: 'POST',
                        headers: { 'Content-Type': 'application/json' },
                        body: JSON.stringify({ path: path })
                    })
                    .then(function(r) { return r.json(); })
                    .then(function(res) {
                        if (res && res.code === 200) {
                            if (typeof showToast === 'function') {
                                showToast(I18n.t('gitdiff.discarded', { path: path }), 'success', 2200);
                            }
                            loadGitStatus();
                            closeCenterViewer();
                        } else {
                            showToast(I18n.t('gitdiff.discardFailed', { error: gitActionError(res) }), 'error');
                            discardBtn.disabled = false;
                            discardBtn.innerHTML = discardIconHtml;
                        }
                    })
                    .catch(function(e) {
                        showToast(I18n.t('gitdiff.discardFailed', { error: e.message }), 'error');
                        discardBtn.disabled = false;
                        discardBtn.innerHTML = discardIconHtml;
                    });
                }

                if (typeof layer !== 'undefined' && layer.confirm) {
                    layer.confirm(confirmMsg, {
                        title: confirmTitle,
                        btn: [confirmBtn, I18n.t('common.cancel')],
                        icon: 3,
                        offset: '120px'
                    }, function(index) {
                        layer.close(index);
                        doDiscard();
                    });
                } else if (window.confirm(confirmMsg)) {
                    doDiscard();
                }
            });
            actionBar.insertBefore(discardBtn, actionBar.firstChild);
            hasAction = true;
        }

        // 文件视图且可编辑时：提供「编辑」按钮（置于最后）
        if (viewerMode === 'file' && isFileEditable()) {
            var editBtn = document.createElement('button');
            editBtn.className = 'git-action-btn git-action-edit';
            editBtn.innerHTML = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M17 3a2.828 2.828 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5L17 3z"/></svg> ' + I18n.t('centerViewer.edit');
            editBtn.addEventListener('click', enterFileEditMode);
            actionBar.appendChild(editBtn);
            hasAction = true;
        }

        // Office/PDF/压缩包等文件：放在操作栏最右侧，显式交给系统默认程序打开。
        // 文件详情与变更详情共用；普通源码、配置文件和目录不显示。
        var openTarget = null;
        if (viewerMode === 'file' && fileViewerCtx) {
            openTarget = { path: fileViewerCtx.apiPath, name: fileViewerCtx.name, ws: fileViewerCtx.workspace };
        } else if (viewerMode === 'diff' && path && !/\/$/.test(path)) {
            openTarget = { path: path, name: path.replace(/.*\//, ''), ws: gitWorkspace };
        }
        if (openTarget
                && typeof window.isSystemOpenableFile === 'function'
                && window.isSystemOpenableFile(openTarget.name || openTarget.path)
                && typeof window.openFileWithSystem === 'function') {
            var systemOpenBtn = document.createElement('button');
            systemOpenBtn.className = 'git-action-btn git-action-open-system';
            systemOpenBtn.innerHTML = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M14 3h7v7"/><path d="M10 14 21 3"/><path d="M21 14v5a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5"/></svg> ' + I18n.t('centerViewer.openFile', '打开文件');
            systemOpenBtn.addEventListener('click', function() {
                window.openFileWithSystem(openTarget.path, openTarget.name, openTarget.ws);
            });
            actionBar.appendChild(systemOpenBtn);
            hasAction = true;
        }

        // 打开文件夹：用系统文件管理器打开文件所在目录；文件详情与变更详情共用，所有文件都提供。
        if (openTarget && openTarget.path && typeof window.openFileFolderWithSystem === 'function') {
            var openFolderBtn = document.createElement('button');
            openFolderBtn.className = 'git-action-btn git-action-open-folder';
            openFolderBtn.innerHTML = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z"/></svg> ' + I18n.t('centerViewer.openFolder', '打开文件夹');
            openFolderBtn.addEventListener('click', function() {
                window.openFileFolderWithSystem(openTarget.path, openTarget.ws);
            });
            actionBar.appendChild(openFolderBtn);
            hasAction = true;
        }

        // 下载：「打开文件」发生在服务端所在的机器上，远程访问或团队模式下只能靠下载拿到文件。
        // 所有文件都提供；变更详情里已删除的文件不提供。
        if (openTarget && openTarget.path && status !== 'D') {
            var downloadBtn = document.createElement('button');
            downloadBtn.className = 'git-action-btn git-action-download';
            downloadBtn.innerHTML = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><polyline points="7 10 12 15 17 10"/><line x1="12" y1="15" x2="12" y2="3"/></svg> ' + I18n.t('centerViewer.download');
            downloadBtn.addEventListener('click', function() {
                var url = '/web/chat/filer/download?path=' + encodeURIComponent(openTarget.path);
                if (openTarget.ws && openTarget.ws !== 'workspace') url += '&mount=' + encodeURIComponent(openTarget.ws);
                // 浏览器直发的 URL 不经过 fetch/XHR 劫持层，必须显式带上 workspaceId
                url += window.wsAndSuffix();
                var a = document.createElement('a');
                a.href = url;
                a.setAttribute('download', openTarget.name || '');
                a.style.display = 'none';
                document.body.appendChild(a);
                a.click();
                setTimeout(function() { a.remove(); }, 0);
            });
            actionBar.appendChild(downloadBtn);
            hasAction = true;
        }

        if (!hasAction) return;

        // 插入到 header 后面、content 前面
        var content = centerViewer.querySelector('.center-viewer-content');
        if (content) {
            centerViewer.insertBefore(actionBar, content);
        }
    }

    // ==================== 文件编辑功能 ====================

    // ---- CodeMirror 编辑器（按需加载，失败回退 textarea）----
    // 资源全部自托管于 /codemirror/，与 highlight/ 平级；仅用户点「编辑」时才拉取，不拖累首屏
    var _cmState = { cssLoaded: false, mode: {} };
    var fileEditTheme = null; // 'idea' | 'darcula'，进入编辑时按当前主题决定

    // guessLang 结果 -> CodeMirror mode 映射（mime + 自托管资源文件名）
    var CM_MODE_MAP = {
        javascript: { mime: 'text/javascript', file: 'javascript' },
        typescript: { mime: 'text/typescript', file: 'javascript' },
        json: { mime: 'application/json', file: 'javascript' },
        java: { mime: 'text/x-java', file: 'clike' },
        kotlin: { mime: 'text/x-kotlin', file: 'clike' },
        c: { mime: 'text/x-csrc', file: 'clike' },
        cpp: { mime: 'text/x-c++src', file: 'clike' },
        csharp: { mime: 'text/x-csharp', file: 'clike' },
        scala: { mime: 'text/x-scala', file: 'clike' },
        dart: { mime: 'application/dart', file: 'dart' },
        swift: { mime: 'text/x-swift', file: 'swift' },
        python: { mime: 'text/x-python', file: 'python' },
        ruby: { mime: 'text/x-ruby', file: 'ruby' },
        go: { mime: 'text/x-go', file: 'go' },
        rust: { mime: 'text/x-rustsrc', file: 'rust' },
        xml: { mime: 'text/html', file: 'htmlmixed' },
        css: { mime: 'text/css', file: 'css' },
        scss: { mime: 'text/x-scss', file: 'css' },
        less: { mime: 'text/x-less', file: 'css' },
        sass: { mime: 'text/x-sass', file: 'sass' },
        yaml: { mime: 'text/x-yaml', file: 'yaml' },
        toml: { mime: 'text/x-toml', file: 'toml' },
        ini: { mime: 'text/x-ini', file: 'properties' },
        properties: { mime: 'text/x-properties', file: 'properties' },
        nginx: { mime: 'text/x-nginx-conf', file: 'nginx' },
        markdown: { mime: 'text/x-markdown', file: 'markdown' },
        sql: { mime: 'text/x-sql', file: 'sql' },
        bash: { mime: 'text/x-sh', file: 'shell' },
        dockerfile: { mime: 'text/x-dockerfile', file: 'dockerfile' },
        makefile: { mime: 'text/x-sh', file: 'shell' },
        groovy: { mime: 'text/x-groovy', file: 'groovy' },
        lua: { mime: 'text/x-lua', file: 'lua' },
        r: { mime: 'text/x-rsrc', file: 'r' },
        perl: { mime: 'text/x-perl', file: 'perl' },
        clojure: { mime: 'text/x-clojure', file: 'clojure' },
        php: { mime: 'text/x-php', file: 'php' },
        haskell: { mime: 'text/x-haskell', file: 'haskell' }
    };

    // mode 文件依赖（htmlmixed 依赖 xml+javascript+css；markdown 依赖 xml；php 依赖 htmlmixed）
    var CM_MODE_DEPS = {
        htmlmixed: ['xml', 'javascript', 'css'],
        markdown: ['xml'],
        php: ['htmlmixed', 'xml', 'json', 'javascript', 'css']
    };

    function cmModePath(modeFile) {
        return '/codemirror/mode/' + modeFile + '/' + modeFile + '.min.js';
    }

    /**
     * 按需加载 CodeMirror 核心 + 当前主题 CSS。cb(err)
     */
    function ensureCmAssets(cb) {
        var dark = document.body.getAttribute('data-theme') === 'dark';
        fileEditTheme = dark ? 'darcula' : 'idea';
        loadScriptOnce('/codemirror/codemirror.min.js', function(coreErr) {
            if (coreErr) { cb(coreErr); return; }
            // 基础样式 + 主题样式（均已自托管，主题按当前明暗态选择）
            loadCmCss('/codemirror/codemirror.min.css', 'cm-base', function(baseErr) {
                loadCmCss('/codemirror/theme/' + fileEditTheme + '.min.css', 'cm-theme-' + fileEditTheme, function() {
                    cb(baseErr || null); // 主题失败不阻断：默认样式可用
                });
            });
        });
    }

    // 搜索三件套（search 依赖 searchcursor + dialog），按需加载；失败仅降级 Ctrl+F（不影响编辑）
    var _cmSearchReady = false;
    function ensureCmSearchAddons(cb) {
        if (_cmSearchReady) { cb(null); return; }
        var pending = 2;
        var firstErr = null;
        function finish(err) {
            if (err && !firstErr) firstErr = err;
            if (--pending > 0) return;
            if (!firstErr) _cmSearchReady = true;
            cb(firstErr);
        }
        loadScriptOnce('/codemirror/addon/search/searchcursor.min.js', finish);
        loadScriptOnce('/codemirror/addon/dialog/dialog.min.js', function() {
            loadCmCss('/codemirror/addon/dialog/dialog.min.css', 'cm-dialog', function() {
                loadScriptOnce('/codemirror/addon/search/search.min.js', finish);
            });
        });
    }

    function loadCmCss(href, marker, cb) {
        var existing = document.querySelector('link[data-cm-asset="' + marker + '"]');
        if (existing) { cb(null); return; }
        var link = document.createElement('link');
        link.rel = 'stylesheet';
        link.href = href;
        link.setAttribute('data-cm-asset', marker);
        var settled = false;
        link.onload = function() { settled = true; cb(null); };
        link.onerror = function() { settled = true; cb(new Error('css load failed: ' + href)); };
        (document.head || document.documentElement).appendChild(link);
        // 兑底：CSS 无 onerror 语义的环境下 4s 后放行，不阻断编辑
        setTimeout(function() { if (!settled) cb(null); }, 4000);
    }

    /**
     * 按需加载语言 mode（含依赖链）。cb(err)
     */
    function loadCmMode(modeFile, cb) {
        if (_cmState.mode[modeFile]) { cb(null); return; }
        var chain = (CM_MODE_DEPS[modeFile] || []).concat([modeFile]);
        var index = 0;
        function loadNext(err) {
            if (err) {
                cb(err);
                return;
            }
            if (index >= chain.length) {
                _cmState.mode[modeFile] = true;
                cb(null);
                return;
            }
            var current = chain[index++];
            loadScriptOnce(cmModePath(current), function(loadErr) {
                loadNext(loadErr ? new Error('mode load failed: ' + current) : null);
            });
        }
        loadNext(null);
    }

    /**
     * 判定当前查看的文件是否可编辑：
     * 文本类型 + 所在工作区可写（gitWritableWorkspaces 已按 writeable 过滤，见 loadGitWorkspaces）。
     */
    function isFileEditable() {
        if (!fileViewerCtx || !fileViewerCtx.isText) return false;
        var ws = fileViewerCtx.workspace || 'workspace';
        return gitWritableWorkspaces.some(function(w) { return w.id === ws; });
    }

    /**
     * dirty 编辑态下弹确认；确认后清理编辑态并执行 afterConfirm。
     * 返回 true=同步路径已清理（afterConfirm 已执行）；false=用户取消或异步确认中。
     */
    function confirmDiscardFileEdit(afterConfirm) {
        var cleanup = function() {
            exitFileEditMode();
            if (typeof afterConfirm === 'function') afterConfirm();
        };
        if (!fileEditorState) {
            if (typeof afterConfirm === 'function') afterConfirm();
            return true;
        }
        if (!fileEditorState.dirty) {
            cleanup();
            return true;
        }
        if (typeof layer !== 'undefined' && layer.confirm) {
            layer.confirm(I18n.t('centerViewer.confirmDiscardEdit'), {
                title: I18n.t('centerViewer.unsavedTitle'),
                btn: [I18n.t('centerViewer.discardEdit'), I18n.t('common.cancel')],
                icon: 3,
                offset: '120px'
            }, function(index) {
                layer.close(index);
                cleanup();
            });
            return false; // 异步确认：本次操作中止，确认后由 afterConfirm 继续
        }
        if (window.confirm(I18n.t('centerViewer.confirmDiscardEdit'))) {
            cleanup();
            return true;
        }
        return false;
    }

    /**
     * 进入编辑模式：统一控件方案——若查看态已是 CodeMirror，同实例收编（搬入编辑宿主 + setOption 可写），
 * 不重建、保留滚动位置；否则回退旧路径（重建编辑区 + CodeMirror/textarea）。
     */
    function enterFileEditMode() {
        if (!fileViewerCtx || !centerViewerContent) return;

        fileEditorState = {
            workspace: fileViewerCtx.workspace,
            apiPath: fileViewerCtx.apiPath,
            path: fileViewerCtx.path,
            displayPath: fileViewerCtx.displayPath,
            name: fileViewerCtx.name,
            status: fileViewerCtx.status,
            originalContent: fileViewerCtx.content,
            dirty: false,
            saving: false
        };

        // 编辑期间隐藏与只读视图相关的 header 按钮（复制/MD切换/加入对话/全屏保留）
        ['centerViewerMdToggle', 'centerViewerCopyBtn', 'centerViewerAddToChat'].forEach(function(id) {
            var el = document.getElementById(id);
            if (el) el.style.display = 'none';
        });
        // 编辑期间移除 git 操作栏（防止保存后状态错位）
        var oldActions = centerViewer.querySelector('.center-viewer-actions');
        if (oldActions) oldActions.remove();

        // 保持 header 标题为「文件内容」；编辑状态通过下方保存/取消按钮区分。
        if (centerViewerFile && fileEditorState.displayPath) {
            centerViewerFile.textContent = fileEditorState.displayPath;
        }

        // 渲染编辑区（工具栏 + 编辑器宿主，CodeMirror 优先，失败回退 textarea）
        var wrap = document.createElement('div');
        wrap.className = 'file-edit-wrap';
        var bar = document.createElement('div');
        bar.className = 'file-edit-toolbar';
        var saveBtn = document.createElement('button');
        saveBtn.className = 'git-action-btn git-action-add';
        saveBtn.id = 'fileEditSaveBtn';
        saveBtn.innerHTML = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M19 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h11l5 5v11a2 2 0 0 1-2 2z"/><polyline points="17 21 17 13 7 13 7 21"/><polyline points="7 3 7 8 15 8"/></svg> ' + I18n.t('centerViewer.save');
        var cancelBtn = document.createElement('button');
        cancelBtn.className = 'git-action-btn';
        cancelBtn.id = 'fileEditCancelBtn';
        cancelBtn.textContent = I18n.t('centerViewer.cancelEdit');
        bar.appendChild(saveBtn);
        bar.appendChild(cancelBtn);
        var host = document.createElement('div');
        host.className = 'file-edit-host';
        host.id = 'fileEditHost';
        wrap.appendChild(bar);
        wrap.appendChild(host);
        centerViewerContent.innerHTML = '';
        centerViewerContent.appendChild(wrap);

        // dirty 标记同步（CodeMirror/textarea 共用）
        var markDirty = function(current) {
            if (!fileEditorState) return;
            var dirty = current !== fileEditorState.originalContent;
            if (dirty !== fileEditorState.dirty) {
                fileEditorState.dirty = dirty;
                if (centerViewerFile) {
                    centerViewerFile.textContent = (dirty ? '* ' : '') + (fileEditorState.displayPath || fileEditorState.path || '');
                }
            }
        };

        // Ctrl/Cmd+S 保存（事件冒泡到 wrap，CodeMirror/textarea 均覆盖）
        wrap.addEventListener('keydown', function(e) {
            if ((e.ctrlKey || e.metaKey) && (e.key === 's' || e.key === 'S')) {
                e.preventDefault();
                saveFileEdit();
            }
        });
        saveBtn.addEventListener('click', saveFileEdit);
        cancelBtn.addEventListener('click', function() {
            confirmDiscardFileEdit(); // dirty 时弹确认，非 dirty 直接退出（afterConfirm 为空=仅回只读）
        });

        // ---- 统一控件快路径：查看态已是 CM，把实例从只读宿主搬入编辑宿主（保留滚动/undo 栈） ----
        var adoptCm = fileViewerCtx && fileViewerCtx.cm;
        if (adoptCm) {
            try {
                var scrollInfo = adoptCm.getScrollInfo();
                centerViewerContent.innerHTML = '';
                centerViewerContent.appendChild(wrap);
                host.appendChild(adoptCm.getWrapperElement());
                fileEditorState.cm = adoptCm;
                fileViewerCtx.cm = null; // 编辑期归属转移到 fileEditorState
                // 切可写 + 编辑专属配置
                adoptCm.setOption('readOnly', false);
                adoptCm.setOption('indentUnit', 2);
                adoptCm.setOption('tabSize', 2);
                adoptCm.setOption('indentWithTabs', false);
                adoptCm.setOption('cursorBlinkRate', 530);
                adoptCm.setOption('extraKeys', {
                    'Ctrl-S': function() { saveFileEdit(); },
                    'Cmd-S': function() { saveFileEdit(); },
                    'Ctrl-F': function(cmInst) { cmExecFind(cmInst); },
                    'Cmd-F': function(cmInst) { cmExecFind(cmInst); }
                });
                adoptCm.on('change', function(cmInst) { markDirty(cmInst.getValue()); });
                adoptCm.setSize('100%', '100%');
                adoptCm.scrollTo(scrollInfo.left, scrollInfo.top);
                setTimeout(function() { adoptCm.focus(); }, 50);
                ensureCmSearchAddons(function() {}); // 后台预拉搜索三件套（不阻断）
                return;
            } catch (e) {
                console.warn('[fileEdit] adopt existing CM failed, fallback to rebuild', e);
                fileViewerCtx.cm = null;
                fileEditorState.cm = null;
            }
        }

        // ---- 旧路径：重建编辑区（查看态为 hljs 降级或 CM 不可收编时） ----
        centerViewerContent.innerHTML = '';
        centerViewerContent.appendChild(wrap);

        // 尝试 CodeMirror（按需加载核心/主题/mode），任何一步失败回退 textarea
        var cmEntry = CM_MODE_MAP[guessLang(fileEditorState.path || fileEditorState.name || '')];
        ensureCmAssets(function(cmErr) {
            if (!fileEditorState || fileEditorState.saving) return; // 已退出/保存中不重建
            if (cmErr || !window.CodeMirror) { renderFallbackTextarea(); return; }
            if (!cmEntry) { initCmEditor(null); return; } // 无映射语言：纯文本仍用 CM（行号/搜索体验更好）
            loadCmMode(cmEntry.file, function(modeErr) {
                if (!fileEditorState || fileEditorState.saving) return;
                if (modeErr) { renderFallbackTextarea(); return; }
                initCmEditor(cmEntry.mime);
            });
        });

        function initCmEditor(mime) {
            try {
                var cm = CodeMirror(host, {
                    value: fileEditorState.originalContent,
                    mode: mime || 'text/plain',
                    theme: fileEditTheme || 'idea',
                    lineNumbers: true,
                    lineWrapping: false,
                    indentUnit: 2,
                    tabSize: 2,
                    indentWithTabs: false,
                    autofocus: true,
                    styleActiveLine: true,
                    extraKeys: {
                        'Ctrl-S': function() { saveFileEdit(); },
                        'Cmd-S': function() { saveFileEdit(); },
                        'Ctrl-F': function(cmInst) { cmExecFind(cmInst); },
                        'Cmd-F': function(cmInst) { cmExecFind(cmInst); }
                    }
                });
                fileEditorState.cm = cm;
                cm.on('change', function() { markDirty(cm.getValue()); });
                cm.setSize('100%', '100%');
                setTimeout(function() { cm.focus(); }, 50);
                ensureCmSearchAddons(function() {});
            } catch (e) {
                console.warn('[fileEdit] CodeMirror init failed, fallback to textarea', e);
                renderFallbackTextarea();
            }
        }

        function renderFallbackTextarea() {
            if (!fileEditorState) return;
            host.innerHTML = '';
            var ta = document.createElement('textarea');
            ta.className = 'file-edit-area';
            ta.id = 'fileEditArea';
            ta.spellcheck = false;
            ta.value = fileEditorState.originalContent;
            host.appendChild(ta);
            setTimeout(function() { ta.focus(); }, 50);
            // 事件：输入 → dirty 标记
            ta.addEventListener('input', function() { markDirty(ta.value); });
            // Tab 键插入两个空格（不跳焦点）
            ta.addEventListener('keydown', function(e) {
                if (e.key === 'Tab' && !e.shiftKey) {
                    e.preventDefault();
                    var s = ta.selectionStart, epos = ta.selectionEnd;
                    ta.value = ta.value.substring(0, s) + '  ' + ta.value.substring(epos);
                    ta.selectionStart = ta.selectionEnd = s + 2;
                }
            });
        }
    }

    /**
     * 退出编辑模式并恢复只读视图（不调接口，纯前端恢复）。
     * savedContent 为新内容字符串时（保存成功），同步查看上下文后以新内容渲染。
     */
    function exitFileEditMode(savedContent) {
        // 销毁 CodeMirror 实例（避免事件残留与内存泄漏）
        if (fileEditorState && fileEditorState.cm) {
            try { fileEditorState.cm.getInputField().blur(); } catch (e) { /* 忽略 */ }
            fileEditorState.cm = null; // DOM 随 innerHTML 清空一并移除
        }
        fileEditorState = null;
        if (!centerViewerContent) return;
        if (typeof savedContent === 'string' && fileViewerCtx) {
            // 保存成功：同步查看上下文，保持只读视图为新内容
            fileViewerCtx.content = savedContent;
        }
        if (!fileViewerCtx) return;
        // 复位 header（enterFileEditMode 改过 label 与文件名/dirty 星号）
        if (centerViewerLabel) centerViewerLabel.textContent = I18n.t('centerViewer.fileContent');
        if (centerViewerFile) centerViewerFile.textContent = fileViewerCtx.displayPath || fileViewerCtx.path;
        renderFileContent(fileViewerCtx.content, fileViewerCtx.name, null, fileViewerCtx.path, null);
        renderViewerActions(fileViewerCtx.path, fileViewerCtx.status);
    }

    /**
     * 保存编辑：POST /web/chat/filer/write，成功后恢复只读视图并刷新 git 状态。
     */
    function saveFileEdit() {
        if (!fileEditorState || fileEditorState.saving) return;
        var content;
        if (fileEditorState.cm && typeof fileEditorState.cm.getValue === 'function') {
            content = fileEditorState.cm.getValue();
        } else {
            var ta = document.getElementById('fileEditArea');
            if (!ta) return;
            content = ta.value;
        }

        var st = fileEditorState;
        var saveBtn = document.getElementById('fileEditSaveBtn');
        st.saving = true;
        if (saveBtn) {
            saveBtn.disabled = true;
            saveBtn.textContent = I18n.t('centerViewer.saving') + '...';
        }

        var url = '/web/chat/filer/write';
        var query = 'path=' + encodeURIComponent(st.apiPath);
        if (st.workspace && st.workspace !== 'workspace') {
            query += '&mount=' + encodeURIComponent(st.workspace);
        }
        fetch(url + '?' + query, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ path: st.apiPath, content: content })
        })
        .then(function(r) { return r.json(); })
        .then(function(res) {
            if (res && res.code === 200) {
                showToast(I18n.t('centerViewer.saved', { path: st.name || st.path }), 'success', 2000);
                exitFileEditMode(content);
                loadGitStatus();
            } else {
                showToast(I18n.t('centerViewer.saveFailed', { error: gitActionError(res) }), 'error');
                st.saving = false;
                if (saveBtn) {
                    saveBtn.disabled = false;
                    saveBtn.textContent = I18n.t('centerViewer.save');
                }
            }
        })
        .catch(function(e) {
            showToast(I18n.t('centerViewer.saveFailed', { error: e.message }), 'error');
            st.saving = false;
            if (saveBtn) {
                saveBtn.disabled = false;
                saveBtn.textContent = I18n.t('centerViewer.save');
            }
        });
    }

    function gitActionError(res) {
        if (!res) return I18n.t('toast.unknownError');
        if (res.message) return res.message;
        if (res.description) return res.description;
        if (res.data && res.data.message) return res.data.message;
        return I18n.t('toast.unknownError');
    }

    // ---- Diff Viewer：渲染 diff 文本（带行号）----
    function renderViewerDiff(raw) {
        if (!centerViewerContent) return;
        var lines = (raw || '').split('\n');
        var html = '';
        var oldLineNo = 0, newLineNo = 0;
        var hunkRe = /^@@\s+-(\d+)(?:,\d+)?\s+\+(\d+)(?:,\d+)?\s+@@/;

        for (var i = 0; i < lines.length; i++) {
            var rawLine = lines[i];
            var line = escapeHtml(rawLine);

            if (rawLine.startsWith('+++') || rawLine.startsWith('---')) {
                // 元信息行：无行号
                html += '<div class="git-diff-line git-line-head">'
                    + '<span class="git-line-num"></span>'
                    + '<span class="git-line-num"></span>'
                    + '<span class="git-line-text">' + line + '</span>'
                    + '</div>';
            } else if (rawLine.startsWith('@@')) {
                // Hunk header：解析行号并重置计数器
                var m = rawLine.match(hunkRe);
                if (m) {
                    oldLineNo = parseInt(m[1], 10);
                    newLineNo = parseInt(m[2], 10);
                }
                html += '<div class="git-diff-line git-line-hunk">'
                    + '<span class="git-line-num"></span>'
                    + '<span class="git-line-num"></span>'
                    + '<span class="git-line-text">' + line + '</span>'
                    + '</div>';
            } else if (rawLine.startsWith('+')) {
                // 新增行：new 行号递增，old 留空
                html += '<div class="git-diff-line git-line-add">'
                    + '<span class="git-line-num"></span>'
                    + '<span class="git-line-num">' + (newLineNo++) + '</span>'
                    + '<span class="git-line-text">' + line + '</span>'
                    + '</div>';
            } else if (rawLine.startsWith('-')) {
                // 删除行：old 行号递增，new 留空
                html += '<div class="git-diff-line git-line-del">'
                    + '<span class="git-line-num">' + (oldLineNo++) + '</span>'
                    + '<span class="git-line-num"></span>'
                    + '<span class="git-line-text">' + line + '</span>'
                    + '</div>';
            } else {
                // 上下文行：两个行号同时递增
                html += '<div class="git-diff-line git-line-ctx">'
                    + '<span class="git-line-num">' + (oldLineNo++) + '</span>'
                    + '<span class="git-line-num">' + (newLineNo++) + '</span>'
                    + '<span class="git-line-text">' + line + '</span>'
                    + '</div>';
            }
        }
        centerViewerContent.innerHTML = '<div class="git-diff-view">' + html + '</div>';
        centerViewerContent.querySelector('.git-diff-view').scrollTop = 0;
    }

    // ---- Diff Viewer：关闭，恢复原始视图 ----
    function closeCenterViewer() {
        if (!centerViewer) return;
        if (typeof window.ManagementViewer !== 'undefined' && window.ManagementViewer.active()) {
            window.closeManagementViewer();
            return;
        }

        // 编辑态保护：确认丢弃后自动重入完成关闭；取消则本次不关闭
        if (fileEditorState) {
            confirmDiscardFileEdit(closeCenterViewer);
            return;
        }

        // 如果当前在全屏状态，退出全屏
        if (document.fullscreenElement === centerViewer && document.exitFullscreen) {
            document.exitFullscreen().catch(function(e){});
        }

        centerViewer.style.display = 'none';
        diffViewerActive = false;
        fileViewRequestSerial++;
        fileRenderSerial++;

        // 恢复主区顶部条（审查/文件详情/记忆面板均在打开时将其隐藏）
        document.body.classList.remove('memory-active', 'memory-view-wide', 'other-active');
        centerViewer.classList.remove('mem-overlay');

        // 清理操作栏
        var oldActions = centerViewer.querySelector('.center-viewer-actions');
        if (oldActions) oldActions.remove();

        // 关键：必须先清除两个视图的内联 display 样式
        // 因为 chatView 的可见性由 CSS .active 类控制（.chat-view.active { display: flex }）
        // 如果残留 style="display:none"，会覆盖 CSS 类规则，导致视图空白
        if (chatView) chatView.style.display = '';
        if (newChatView) newChatView.style.display = '';

        // 根据当前模式恢复正确的可见性
        // chatView 可见性由 .active 类控制（CSS 规则），无需额外操作
        // newChatView 仅在非聊天模式下可见
        if (chatView && chatView.classList.contains('active')) {
            newChatView.style.display = 'none';
        }
    }

    if (centerViewerClose) {
        centerViewerClose.addEventListener('click', closeCenterViewer);
    }

    // ---- 全屏功能 ----
    var centerViewerFullscreen = document.getElementById('centerViewerFullscreen');
    if (centerViewerFullscreen) {
        centerViewerFullscreen.addEventListener('click', function() {
            if (!document.fullscreenElement) {
                if (centerViewer.requestFullscreen) {
                    centerViewer.requestFullscreen().catch(function(e) {
                        console.warn('[gitdiff] fullscreen error', e);
                    });
                }
            } else {
                if (document.exitFullscreen) {
                    document.exitFullscreen().catch(function(e) {
                        console.warn('[gitdiff] exit fullscreen error', e);
                    });
                }
            }
        });

        // 监听全屏状态变化，更新图标
        document.addEventListener('fullscreenchange', function() {
            if (document.fullscreenElement === centerViewer) {
                centerViewerFullscreen.innerHTML = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M4 14h6v6m10-10h-6V4M4 10h6V4m10 10h-6v6"/></svg>';
                centerViewerFullscreen.title = I18n.t('gitdiff.exitFullscreen');
            } else {
                centerViewerFullscreen.innerHTML = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M8 3H5a2 2 0 0 0-2 2v3m18 0V5a2 2 0 0 0-2-2h-3m0 18h3a2 2 0 0 0 2-2v-3M3 16v3a2 2 0 0 0 2 2h3"/></svg>';
                centerViewerFullscreen.title = I18n.t('gitdiff.fullscreen');
            }
        });
    }

    // ESC 关闭 diff viewer（编辑态下：Esc 仅退出编辑模式回只读，再按一次才关闭）
    document.addEventListener('keydown', function(e) {
        if (e.key === 'Escape' && diffViewerActive) {
            if (fileEditorState) {
                confirmDiscardFileEdit();
                return;
            }
            closeCenterViewer();
        }
    });

    // ---- AI 生成变更摘要（专用 HTTP 接口）----
    var gitSummaryBtn = document.getElementById('gitSummaryBtn');
    var gitCommitHistory = document.getElementById('gitCommitHistory');
    var gitCommitHistoryItems = [];
    var gitCommitHistoryIndex = -1;
    var gitCommitHistoryLoaded = false;
    var gitCommitHistoryLoading = false;
    var isGeneratingSummary = false;

    function hideGitCommitHistory() {
        if (gitCommitHistory) gitCommitHistory.style.display = 'none';
        gitCommitHistoryIndex = -1;
    }

    function resizeGitCommitMsg() {
        if (!gitCommitMsg) return;
        gitCommitMsg.style.height = 'auto';
        gitCommitMsg.style.height = Math.min(gitCommitMsg.scrollHeight, 80) + 'px';
    }

    function renderGitCommitHistory() {
        if (!gitCommitHistory) return;
        if (!gitCommitHistoryItems.length) {
            gitCommitHistory.innerHTML = '<div class="git-commit-history-empty">' + escapeHtml(I18n.t('git.commitHistoryEmpty')) + '</div>';
        } else {
            gitCommitHistory.innerHTML = gitCommitHistoryItems.map(function(message, index) {
                return '<button type="button" class="git-commit-history-item' + (index === gitCommitHistoryIndex ? ' active' : '')
                    + '" role="option" aria-selected="' + (index === gitCommitHistoryIndex) + '" data-history-index="' + index + '">' + escapeHtml(message) + '</button>';
            }).join('');
        }
        gitCommitHistory.style.display = '';
    }

    function loadGitCommitHistory() {
        if (gitCommitHistoryLoaded || gitCommitHistoryLoading) {
            renderGitCommitHistory();
            return;
        }
        gitCommitHistoryLoading = true;
        if (gitCommitHistory) {
            gitCommitHistory.innerHTML = '<div class="git-commit-history-loading">' + escapeHtml(I18n.t('git.commitHistoryLoading')) + '</div>';
            gitCommitHistory.style.display = '';
        }
        fetch(gitUrl('/web/chat/git/history', 'limit=20'))
            .then(function(r) { return r.json(); })
            .then(function(res) {
                gitCommitHistoryItems = (res && res.data && res.data.commits) || [];
                gitCommitHistoryLoaded = true;
                renderGitCommitHistory();
            })
            .catch(function() {
                gitCommitHistoryItems = [];
                gitCommitHistoryLoaded = true;
                hideGitCommitHistory();
            })
            .finally(function() { gitCommitHistoryLoading = false; });
    }

    if (gitCommitHistory) {
        gitCommitHistory.addEventListener('mousedown', function(e) {
            var item = e.target.closest('.git-commit-history-item');
            if (!item) return;
            e.preventDefault();
            gitCommitHistoryIndex = parseInt(item.getAttribute('data-history-index'), 10);
            gitCommitMsg.value = gitCommitHistoryItems[gitCommitHistoryIndex] || '';
            resizeGitCommitMsg();
            hideGitCommitHistory();
        });
    }

    if (gitCommitMsg) {
        gitCommitMsg.addEventListener('keydown', function(e) {
            if ((e.key === 'ArrowUp' || e.key === 'ArrowDown') && !gitCommitMsg.value.trim()) {
                e.preventDefault();
                loadGitCommitHistory();
                if (!gitCommitHistoryItems.length) return;
                if (e.key === 'ArrowUp') {
                    gitCommitHistoryIndex = gitCommitHistoryIndex <= 0 ? gitCommitHistoryItems.length - 1 : gitCommitHistoryIndex - 1;
                } else {
                    gitCommitHistoryIndex = gitCommitHistoryIndex >= gitCommitHistoryItems.length - 1 ? 0 : gitCommitHistoryIndex + 1;
                }
                renderGitCommitHistory();
            }
            if (e.key === 'Escape') hideGitCommitHistory();
        });
        gitCommitMsg.addEventListener('input', function() {
            if (this.value.trim()) hideGitCommitHistory();
        });
        gitCommitMsg.addEventListener('blur', function() {
            setTimeout(hideGitCommitHistory, 120);
        });
    }

    if (gitSummaryBtn) {
        gitSummaryBtn.addEventListener('click', function() {
            if (isGeneratingSummary) return;

            var files = getSelectedFiles();
            if (files.length === 0) {
                showToast(I18n.t('gitdiff.selectAtLeastOneFile'), 'error');
                return;
            }

            isGeneratingSummary = true;
            gitSummaryBtn.disabled = true;
            gitSummaryBtn.classList.add('loading');
            gitSummaryBtn.innerHTML = I18n.t('gitdiff.generating') + '...';
            if (gitCommitMsg) gitCommitMsg.value = '';

            // 获取当前会话的 sessionId
            var currentSessionId = (typeof activeSessionId !== 'undefined') ? activeSessionId : '';

        fetch(gitUrl('/web/chat/git/summary'), {
                method: 'POST',
                headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
                body: 'sessionId=' + encodeURIComponent(currentSessionId)
                    + '&paths=' + encodeURIComponent(JSON.stringify(files))
                    // 界面语言作为本轮语言：摘要、子代理提示词与协议指令同一语言（与发消息同一口径）
                    + '&locale=' + encodeURIComponent(typeof currentUiLocale === 'function' ? currentUiLocale() : '')
            })
            .then(function(r) { return r.json(); })
            .then(function(res) {
                if (res && res.code === 200 && res.data) {
                    var summary = res.data.summary || '';
                    if (gitCommitMsg) {
                        gitCommitMsg.value = summary;
                        gitCommitMsg.style.height = 'auto';
                        gitCommitMsg.style.height = Math.min(gitCommitMsg.scrollHeight, 80) + 'px';
                    }
                } else {
                    var errMsg = (res && res.description) || I18n.t('toast.unknownError');
                    showToast(I18n.t('gitdiff.generateSummaryFailed', { error: errMsg }), 'error');
                }
            })
            .catch(function(e) {
                showToast(I18n.t('gitdiff.generateSummaryFailed', { error: e.message }), 'error');
            })
            .finally(function() {
                isGeneratingSummary = false;
                if (gitSummaryBtn) {
                    gitSummaryBtn.disabled = false;
                    gitSummaryBtn.classList.remove('loading');
                    gitSummaryBtn.innerHTML = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M15 4V2"/><path d="M15 16v-2"/><path d="M8 9h2"/><path d="M20 9h2"/><path d="M17.8 11.8L19 13"/><path d="M15 9h.01"/><path d="M17.8 6.2L19 5"/><path d="m3 21 9-9"/><path d="M12.2 6.2L11 5"/></svg> ' + I18n.t('git.generateSummaryBtn');
                }
            });
        });
    }

    // ---- Git 提交（精确文件列表）----
    var isCommitting = false;
    if (gitCommitBtn) {
        gitCommitBtn.addEventListener('click', function() {
            if (isCommitting) return;
            var msg = (gitCommitMsg && gitCommitMsg.value.trim()) || '';
            if (!msg) {
                gitCommitMsg && gitCommitMsg.focus();
                gitCommitMsg && gitCommitMsg.classList.add('shake');
                var origPH = gitCommitMsg.placeholder;
                gitCommitMsg.placeholder = I18n.t('gitdiff.pleaseEnterCommitMsg');
                setTimeout(function() {
                    gitCommitMsg && gitCommitMsg.classList.remove('shake');
                    gitCommitMsg.placeholder = origPH;
                }, 1200);
                return;
            }
            var files = getSelectedFiles();
            if (files.length === 0) {
                if (typeof showToast === 'function') showToast(I18n.t('gitdiff.selectAtLeastOneFile'), 'error');
                return;
            }

            isCommitting = true;
            gitCommitBtn.disabled = true;
            gitCommitBtn.innerHTML = '<span style="opacity:0.7">' + I18n.t('gitdiff.committing') + '...</span>';

        fetch(gitUrl('/web/chat/git/commit'), {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ message: msg, files: files })
            })
                .then(function(r) { return r.json(); })
                .then(function(res) {
                    if (res && res.code === 200) {
                        if (gitCommitMsg) {
                            gitCommitMsg.value = '';
                            gitCommitMsg.style.height = '30px';
                        }
                        loadGitStatus();
                        // 提交成功，不显示提示
                    } else {
                        showToast(I18n.t('gitdiff.commitFailed', { error: ((res && res.data && res.data.message) || I18n.t('toast.unknownError')) }), 'error');
                    }
                })
                .catch(function(e) {
                    showToast(I18n.t('gitdiff.commitFailed', { error: e.message }), 'error');
                })
                .finally(function() {
                    isCommitting = false;
                    gitCommitBtn.disabled = false;
                    gitCommitBtn.innerHTML = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><polyline points="20 6 9 17 4 12"/></svg> ' + I18n.t('git.commitBtn');
                });
        });

        // Enter 键提交
        if (gitCommitMsg) {
            gitCommitMsg.addEventListener('keydown', function(e) {
                if (e.key === 'Enter' && !e.shiftKey && !isInputComposing(e)) {
                    e.preventDefault();
                    gitCommitBtn.click();
                }
            });
            // textarea 自动增高（最多4行）
            gitCommitMsg.addEventListener('input', function() {
                this.style.height = 'auto';
                this.style.height = Math.min(this.scrollHeight, 80) + 'px';
            });
        }
    }

    // ---- 初始化 Git 仓库 ----
    if (gitInitBtn) {
        gitInitBtn.addEventListener('click', function() {
            if (isInitializing) return;
            isInitializing = true;
            gitInitBtn.disabled = true;
            gitInitBtn.textContent = I18n.t('gitdiff.initializing') + '...';

            var doCommit = gitInitCommit && gitInitCommit.checked;
        fetch(gitUrl('/web/chat/git/init', 'initialCommit=' + (doCommit ? 'true' : 'false')), { method: 'POST' })
                .then(function(r) { return r.json(); })
                .then(function(res) {
                    if (res && res.code === 200) {
                        loadGitStatus();
                    } else {
                        showToast(I18n.t('gitdiff.initFailed', { error: ((res && res.data && res.data.message) || I18n.t('toast.unknownError')) }), 'error');
                        gitInitBtn.disabled = false;
                        gitInitBtn.innerHTML =
                            '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><line x1="12" y1="5" x2="12" y2="19"/><line x1="5" y1="12" x2="19" y2="12"/></svg> ' + I18n.t('git.initBtn');
                    }
                })
                .catch(function(e) {
                    showToast(I18n.t('gitdiff.initFailed', { error: e.message }), 'error');
                    gitInitBtn.disabled = false;
                    gitInitBtn.innerHTML =
                        '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><line x1="12" y1="5" x2="12" y2="19"/><line x1="5" y1="12" x2="19" y2="12"/></svg> ' + I18n.t('git.initBtn');
                })
                .finally(function() {
                    isInitializing = false;
                });
        });
    }

    // ---- Badge 更新 ----
    function updateBadge(count) {
        if (!gitBadge) return;
        if (count > 0) {
            gitBadge.textContent = count > 99 ? '99+' : count;
            gitBadge.style.display = 'inline';
        } else {
            gitBadge.style.display = 'none';
        }
    }

    // ---- 刷新 git status 的触发点 ----
    // 文件监听是按需的（只监听展开过的目录），收起目录里的改动不会推送，所以另外补三个触发：
    // git HEAD/index 变化（后端推 kind=vcs）、AI 每轮结束、窗口重新获得焦点。
    function scheduleGitRefresh() {
        // 如果当前在 Git tab 上且面板可见，debounce 后刷新
        var gitTab = document.querySelector('.workspace-tab[data-tab="gitDiff"]');
        if (gitTab && gitTab.classList.contains('active') && gitDiffPanel && gitDiffPanel.style.display !== 'none') {
            clearTimeout(window._gitDiffRefreshTimer);
            window._gitDiffRefreshTimer = setTimeout(loadGitStatus, 1500);
        } else {
            // 不在 Git tab 上，后台静默刷新 badge
            clearTimeout(window._gitBadgeRefreshTimer);
            window._gitBadgeRefreshTimer = setTimeout(loadGitStatus, 2000);
        }
    }

    var origOnFilerChange = window.onFilerChange;
    window.onFilerChange = function(chunk) {
        if (origOnFilerChange) origOnFilerChange(chunk);
        scheduleGitRefresh();
    };
    $(document).on('soloncode:run-done', scheduleGitRefresh);
    $(window).on('focus', scheduleGitRefresh);

    // ---- 工具函数 ----
    function escapeHtml(str) {
        var div = document.createElement('div');
        div.appendChild(document.createTextNode(str));
        return div.innerHTML;
    }

    // ---- 工作区切换事件（自定义下拉）----
    document.addEventListener('click', function(e) {
        var $selector = document.getElementById('gitWorkspaceSelector');
        if (!$selector) return;
        var $current = document.getElementById('gitWorkspaceCurrent');
        var $dropdown = document.getElementById('gitWorkspaceDropdown');

        // 点击 current 切换打开/关闭
        if ($current && $current.contains(e.target)) {
            e.stopPropagation();
            $selector.classList.toggle('open');
            return;
        }

        // 点击 dropdown item 选择工作区
        var $item = $(e.target).closest('.git-workspace-dropdown-item');
        if ($item.length) {
            e.stopPropagation();
            var ws = $item.attr('data-workspace-id');
            if (ws && ws !== gitWorkspace) {
                gitWorkspace = ws;
                // 更新显示名称
                var $name = document.getElementById('gitWorkspaceName');
                if ($name) $name.textContent = $item.text();
                loadGitStatus();
            }
            $selector.classList.remove('open');
            return;
        }

        // 点击外部关闭
        if ($selector.classList.contains('open') && !$selector.contains(e.target)) {
            $selector.classList.remove('open');
        }
    });

    // ---- 初始化 ----
    loadGitWorkspaces();
    // 每60秒兜底刷新
    setInterval(loadGitStatus, 60000);

    // 语言包首次加载完成后重渲染（修复启动竞态：fetch 先于 zh-CN.json 返回时显示 key 名）
    document.addEventListener('i18n:loaded', function() {
        if (gitWritableWorkspaces.length > 0) {
            renderGitWorkspaceBar(gitWritableWorkspaces);
        }
    });
    // 语言切换后重渲染 git 工作区名
    document.addEventListener('i18n:switched', function() {
        if (typeof gitWritableWorkspaces !== 'undefined' && gitWritableWorkspaces.length > 0) {
            renderGitWorkspaceBar(gitWritableWorkspaces);
        }
    });

    // ---- Git Viewer 右键菜单（复制 + 加入对话）----
    if (centerViewerContent) {
        $(centerViewerContent).on('contextmenu', function(e) {
            // 忽略工具栏按钮区域
            if ($(e.target).closest('.center-viewer-header-actions').length > 0) return;
            var sel = window.getSelection ? window.getSelection() : null;
            var text = sel ? String(sel.toString()) : '';
            if (!text || !text.trim()) return; // 未选中文字：保持原生菜单
            var range = sel.getRangeAt ? sel.getRangeAt(0) : null;
            if (range && centerViewerContent.contains(range.commonAncestorContainer)) {
                e.preventDefault();
                showSelectionMenu(e.clientX, e.clientY, text);
            }
        });
        $(document).on('mousedown', function(e) {
            if (!selectionMenuEl) return;
            if (e.target === selectionMenuEl || $(e.target).closest(selectionMenuEl).length > 0) return;
            closeSelectionMenu();
        });
        $(document).on('keydown', function(e) {
            if (!selectionMenuEl) return;
            if (e.key === 'Escape') closeSelectionMenu();
        });
        $(window).on('resize scroll blur', closeSelectionMenu);
    }

    // 暴露全局（供 app-filer.js / app-message.js 调用）
    window.loadGitStatus = loadGitStatus;
    window.loadGitWorkspaces = loadGitWorkspaces;
    window.openFileViewer = openFileViewer;
    window.closeCenterViewer = closeCenterViewer;
    window.prepareCenterViewerForManagement = function (afterClose) {
        if (fileEditorState) {
            confirmDiscardFileEdit(function () {
                closeCenterViewer();
                if (typeof afterClose === 'function') afterClose();
            });
            return false;
        }
        closeCenterViewer();
        if (typeof afterClose === 'function') afterClose();
        return true;
    };
    window.guessLang = guessLang;
})();
