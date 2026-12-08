/**
 * 心智记忆管理面板
 * 复用 centerViewer 容器在中间大面板展示：左侧条目列表 + 右侧编辑区。
 * 后端接口：/web/chat/memory/{list,get,save,remove,clear}
 * 记忆是 md 文件（每条一个文件 + MEMORY.md 索引）；条目标识为 <scope>:<path>，scope 为 workspace（本项目）或 user（跨项目）。
 */
(function () {
    'use strict';

    var centerViewer = document.getElementById('centerViewer');
    var centerViewerContent = document.getElementById('centerViewerContent');
    var centerViewerLabel = document.getElementById('centerViewerLabel');
    var centerViewerFile = document.getElementById('centerViewerFile');
    var newChatView = document.getElementById('newChatView');
    var chatView = document.getElementById('chatView');
    var memoryNavBtn = document.getElementById('memoryNavBtn');
    var memoryBadge = document.getElementById('memoryBadge');

    // 当前展开的 key（null 表示无展开；'__new__' 表示新建态）
    var expandedKey = null;
    var memoryList = [];
    // 已加载的详情缓存：key -> {content, scope}
    var detailCache = {};
    var NEW_KEY = '__new__';
    // 新建时预填的文件模板（与模型写入的格式一致）
    var NEW_TEMPLATE = '---\nname: \ndescription: \nmetadata:\n  type: user\n---\n\n';

    function escapeHtml(s) {
        if (s == null) return '';
        return String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;')
            .replace(/>/g, '&gt;').replace(/"/g, '&quot;');
    }

    var sidebar = document.querySelector('.sidebar');

    // ---- 中间面板显隐（参与 flex 布局：占据左侧边栏之后的整个区域，随边栏收起响应式变宽）----
    function showViewer() {
        if (!centerViewer) return;
        if (newChatView) newChatView.style.display = 'none';
        if (chatView) chatView.style.display = 'none';
        document.body.classList.add('memory-active');
        centerViewer.classList.add('mem-overlay');
        centerViewer.style.display = 'flex';

        if (centerViewerLabel) centerViewerLabel.textContent = I18n.t('memory.title');
        if (centerViewerFile) centerViewerFile.textContent = '记下重要信息，便于后续对话使用';

        // 记忆面板 header 保留「新建」「全屏」「关闭」：显式复位 header 按钮，
        // 避免看过审查/文件详情后 MD 切换、复制按钮的显隐状态残留过来
        var _mdToggle = document.getElementById('centerViewerMdToggle');
        var _copyBtn = document.getElementById('centerViewerCopyBtn');
        var _fullscreenBtn = document.getElementById('centerViewerFullscreen');
        var _memNewBtn = document.getElementById('centerViewerMemNew');
        var _autoNewBtn = document.getElementById('centerViewerAutoNew');
        var _memClearBtn = document.getElementById('centerViewerMemClear');
        var _memOrganizeBtn = document.getElementById('centerViewerMemOrganize');
        if (_mdToggle) _mdToggle.style.display = 'none';
        if (_copyBtn) _copyBtn.style.display = 'none';
        if (_fullscreenBtn) _fullscreenBtn.style.display = '';
        if (_memNewBtn) _memNewBtn.style.display = '';
        if (_autoNewBtn) _autoNewBtn.style.display = 'none';
        if (_memClearBtn) _memClearBtn.style.display = '';
        if (_memOrganizeBtn) _memOrganizeBtn.style.display = '';

        // 清理 git 模块可能残留的操作栏
        var oldActions = centerViewer.querySelector('.center-viewer-actions');
        if (oldActions) oldActions.remove();
    }

    // ---- 关闭：完整隐藏共享 Viewer，并恢复打开前的主视图 ----
    function closeOverlay() {
        if (!centerViewer) return;

        // 「整理记忆」和 Esc 不会触发 app-git.js 绑定在关闭按钮上的处理，
        // 因此这里不能只移除状态类，否则 centerViewer 仍以 display:flex 占据主区。
        if (document.fullscreenElement === centerViewer && document.exitFullscreen) {
            document.exitFullscreen().catch(function () {});
        }
        centerViewer.style.display = 'none';
        document.body.classList.remove('memory-active');
        centerViewer.classList.remove('mem-overlay');

        // showViewer() 写入了内联 display:none；关闭时必须清除，交还给原有 CSS 状态控制。
        if (chatView) chatView.style.display = '';
        if (newChatView) newChatView.style.display = '';
        if (chatView && chatView.classList.contains('active') && newChatView) {
            newChatView.style.display = 'none';
        }
    }

    // ---- 打开面板 ----
    function openMemoryViewer() {
        showViewer();
        expandedKey = null;
        renderShell();
        loadMemoryList();
    }

    // ---- 注入面板骨架 ----
    function renderShell() {
        if (!centerViewerContent) return;
        centerViewerContent.innerHTML =
            '<div class="memory-panel">' +
            '  <div class="memory-list" id="memoryList"></div>' +
            '</div>';
    }

    // ---- 加载列表 ----
    function loadMemoryList() {
        fetch('/web/chat/memory/list')
            .then(function (r) { return r.json(); })
            .then(function (res) {
                // 后端已排序：索引文件在前，其余按修改时间倒序
                memoryList = (res && res.code === 200 && Array.isArray(res.data)) ? res.data : [];
                renderList('');
                updateBadge();
            })
            .catch(function () {
                memoryList = [];
                renderList('');
            });
    }

    function updateBadge() {
        if (!memoryBadge) return;
        var count = memoryList.filter(function (it) { return it.type !== 'index'; }).length;
        if (count > 0) {
            memoryBadge.textContent = count;
            memoryBadge.style.display = '';
        } else {
            memoryBadge.style.display = 'none';
        }
    }

    // ---- 渲染列表（手风琴，单栏全宽）----
    function renderList(filter) {
        var listEl = document.getElementById('memoryList');
        if (!listEl) return;

        var items = memoryList;
        if (filter) {
            var f = filter.toLowerCase();
            items = memoryList.filter(function (it) {
                return String(it.name || '').toLowerCase().indexOf(f) >= 0
                    || String(it.description || '').toLowerCase().indexOf(f) >= 0;
            });
        }

        var html = '';

        // 新建态：置顶展开一个空白编辑行
        if (expandedKey === NEW_KEY) {
            html += rowHtml({ key: '', time: '' }, true, true);
        }

        if (items.length === 0 && expandedKey !== NEW_KEY) {
            listEl.innerHTML = '<div class="panel-list-empty">' +
                '<div class="panel-list-empty-title">' + escapeHtml(I18n.t('memory.empty.title')) + '</div>' +
                '<div class="panel-list-empty-desc">' + escapeHtml(I18n.t('memory.empty.desc')) + '</div></div>';
            return;
        }

        items.forEach(function (it) {
            var isOpen = (it.key === expandedKey);
            html += rowHtml(it, isOpen, false);
        });
        listEl.innerHTML = html;

        bindRows(listEl);
    }

    // ---- 单行 HTML（收起头 + 可选展开体）----
    function rowHtml(it, isOpen, isNew) {
        var keyText = isNew ? I18n.t('memory.newMemory') : escapeHtml(it.name || it.path || it.key);
        var typeText = isNew ? '' : escapeHtml(it.type || '');
        var caret = '<svg viewBox="0 0 16 16" width="12" height="12" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polyline points="6 4 10 8 6 12"></polyline></svg>';
        var openCls = isOpen ? ' open' : '';
        var dataKey = isNew ? NEW_KEY : escapeHtml(it.key);

        var scopeLabel = isNew ? '' : (it.scope === 'user' ? I18n.t('memory.scopeGlobal') : I18n.t('memory.scopeWorkspace'));
        var scopeCls = it.scope === 'user' ? '' : 'mem-scope-workspace';
        var desc = (!isNew && it.description) ? '<span class="mem-row-desc">' + escapeHtml(it.description) + '</span>' : '';

        var head =
            '<div class="mem-row-head" data-key="' + dataKey + '">' +
            '  <span class="mem-caret">' + caret + '</span>' +
            (typeText ? '  <span class="mem-row-star">' + typeText + '</span>' : '') +
            '  <span class="mem-row-key">' + keyText + '</span>' + desc +
            '  <span class="mem-scope-badge ' + scopeCls + '">' + scopeLabel + '</span>' +
            '  <span class="mem-row-time">' + escapeHtml(it.time || '') + '</span>' +
            '</div>';

        var body = '';
        if (isOpen) {
            body = editorHtml(dataKey, isNew);
        }

        return '<div class="mem-row' + openCls + '" data-key="' + dataKey + '">' + head + body + '</div>';
    }

    // ---- 展开体：编辑表单 ----
    function editorHtml(dataKey, isNew) {
        // 内容从缓存取（loadDetail 已异步填充），未命中先留空占位
        var cached = detailCache[dataKey] || {};
        var content = isNew ? NEW_TEMPLATE : (cached.content != null ? cached.content : '');
        var item = isNew ? null : findItem(dataKey);
        var keyVal = isNew ? '' : (item ? item.path : dataKey);
        var keyReadonly = isNew ? '' : 'readonly';

        // scope：新建时可选（默认本项目），已有条目所在目录固定
        var currentScope = isNew ? 'workspace' : ((item && item.scope) || cached.scope || 'workspace');
        var userActive = currentScope === 'user' ? ' active' : '';
        var wsActive = currentScope !== 'user' ? ' active' : '';
        var scopeDisabled = isNew ? '' : ' disabled';
        var scopeField = '' +
            '      <label class="mem-field mem-field-scope"><span>' + I18n.t('memory.scope') + '</span>' +
            '        <div class="mem-scope-toggle">' +
            '          <button class="mem-scope-btn' + userActive + '" data-scope="user" type="button"' + scopeDisabled + '>' + I18n.t('memory.scopeGlobal') + '</button>' +
            '          <button class="mem-scope-btn' + wsActive + '" data-scope="workspace" type="button"' + scopeDisabled + '>' + I18n.t('memory.scopeWorkspace') + '</button>' +
            '        </div></label>';

        return '<div class="mem-row-body">' +
            '  <div class="mem-form">' +
            '    <div class="mem-form-row">' +
            '      <label class="mem-field mem-field-key"><span>Key</span>' +
            '        <input type="text" class="mem-key" value="' + escapeHtml(keyVal) + '" ' + keyReadonly + ' placeholder="' + I18n.t('memory.keyPlaceholder') + '" /></label>' +
            scopeField +
            '    </div>' +
            '    <label class="mem-field"><span>' + I18n.t('memory.content') + '</span>' +
            '      <textarea class="mem-content" placeholder="' + I18n.t('memory.contentPlaceholder') + '">' + escapeHtml(content) + '</textarea></label>' +
            '    <div class="mem-actions">' +
            '      <button class="memory-btn memory-btn-primary memory-save">' + I18n.t('common.save') + '</button>' +
            (isNew ? '      <button class="memory-btn memory-cancel">' + I18n.t('common.cancel') + '</button>' : '      <button class="memory-btn memory-btn-danger memory-del">' + SVG_TRASH + ' ' + I18n.t('common.delete') + '</button>') +
            '' +
            '    </div>' +
            '  </div>' +
            '</div>';
    }

    // ---- 绑定行事件 ----
    function bindRows(listEl) {
        Array.prototype.forEach.call(listEl.querySelectorAll('.mem-row-head'), function (head) {
            head.addEventListener('click', function () {
                toggleRow(head.getAttribute('data-key'));
            });
        });
        Array.prototype.forEach.call(listEl.querySelectorAll('.mem-row.open'), function (row) {
            var saveBtn = row.querySelector('.memory-save');
            if (saveBtn) saveBtn.addEventListener('click', function (e) { e.stopPropagation(); saveMemory(row); });
            var scopeBtns = row.querySelectorAll('.mem-scope-btn');
            Array.prototype.forEach.call(scopeBtns, function (btn) {
                btn.addEventListener('click', function (e) {
                    e.stopPropagation();
                    var parent = btn.parentElement;
                    parent.querySelectorAll('.mem-scope-btn').forEach(function (b) { b.classList.remove('active'); });
                    if (btn.disabled) return;
                    btn.classList.add('active');
                });
            });
            var cancelBtn = row.querySelector('.memory-cancel');
            if (cancelBtn) cancelBtn.addEventListener('click', function (e) { e.stopPropagation(); expandedKey = null; renderList(currentFilter()); });
            var delBtn = row.querySelector('.memory-del');
            if (delBtn) delBtn.addEventListener('click', function (e) { e.stopPropagation(); removeMemory(row.getAttribute('data-key')); });
            // 阻止点 body 冒泡到 head 触发收起
            var body = row.querySelector('.mem-row-body');
            if (body) body.addEventListener('click', function (e) { e.stopPropagation(); });
        });
    }

    // ---- 展开/收起 ----
    function toggleRow(key) {
        if (expandedKey === key) {
            expandedKey = null;
            renderList(currentFilter());
            return;
        }
        expandedKey = key;
        renderList(currentFilter());
        if (key !== NEW_KEY) loadDetail(key);
    }

    // ---- 新建态 ----
    function startCreate() {
        expandedKey = NEW_KEY;
        renderList(currentFilter());
    }

    // ---- 加载详情并回填展开体 ----
    function loadDetail(key) {
        if (detailCache[key] != null) return; // 已缓存则跳过
        fetch('/web/chat/memory/get?key=' + encodeURIComponent(key))
            .then(function (r) { return r.json(); })
            .then(function (res) {
                if (res && res.code === 200 && res.data) {
                    detailCache[key] = {
                        content: res.data.content,
                        scope: res.data.scope || 'workspace'
                    };
                    // 若仍处于展开态，回填内容
                    if (expandedKey === key) fillOpenRow(key);
                }
            })
            .catch(function () {});
    }

    function fillOpenRow(key) {
        var listEl = document.getElementById('memoryList');
        if (!listEl) return;
        var row = listEl.querySelector('.mem-row.open[data-key="' + cssEscape(key) + '"]');
        if (!row) return;
        var d = detailCache[key] || {};
        var ta = row.querySelector('.mem-content');
        if (ta && d.content != null) ta.value = d.content;
        // 异步回填 scope 按钮状态（后端返回后修正默认显示）
        if (d.scope) {
            var scopeBtns = row.querySelectorAll('.mem-scope-btn');
            Array.prototype.forEach.call(scopeBtns, function (b) {
                b.classList.toggle('active', b.getAttribute('data-scope') === d.scope);
            });
        }
    }

    function findItem(key) {
        for (var i = 0; i < memoryList.length; i++) {
            if (memoryList[i].key === key) return memoryList[i];
        }
        return null;
    }

    function cssEscape(s) {
        return String(s).replace(/["\\]/g, '\\$&');
    }

    function currentFilter() {
        return '';
    }

    function memToast(msg, isError) {
        if (typeof window.showToast === 'function') { window.showToast(msg, isError ? 'error' : 'success'); return; }
        if (typeof layer !== 'undefined' && layer.msg) {
            layer.msg(msg, { icon: isError ? 2 : 1, time: 2500, offset: '120px' });
        } else {
            alert(msg);
        }
    }

    // ---- 保存 ----
    function saveMemory(row) {
        var rowKey = row.getAttribute('data-key');
        var isNew = rowKey === NEW_KEY;
        var name = (row.querySelector('.mem-key').value || '').trim();
        var content = (row.querySelector('.mem-content').value || '').trim();
        var scopeBtn = row.querySelector('.mem-scope-btn.active');
        var scope = scopeBtn ? scopeBtn.getAttribute('data-scope') : null;

        if (!name) { memToast(I18n.t('memory.keyRequired'), true); return; }
        if (!content) { memToast(I18n.t('memory.contentRequired'), true); return; }

        var form = new URLSearchParams();
        if (isNew) {
            form.append('name', name);
            if (scope) form.append('scope', scope);
        } else {
            form.append('key', rowKey);
        }
        form.append('content', content);

        fetch('/web/chat/memory/save', {
            method: 'POST',
            headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
            body: form.toString()
        })
            .then(function (r) { return r.json(); })
            .then(function (res) {
                if (res && res.code === 200) {
                    var savedKey = (res.data && res.data.key) || rowKey;
                    detailCache[savedKey] = { content: content, scope: scope || 'workspace' };
                    expandedKey = savedKey;
                    loadMemoryList();
                    memToast(I18n.t('toast.saveSuccess'), false);
                } else {
                    memToast((res && res.description) || I18n.t('toast.saveFailed'), true);
                }
            })
            .catch(function (e) { memToast(I18n.t('toast.saveFailed') + ': ' + e.message, true); });
    }

    // ---- 删除 ----
    function removeMemory(key) {
        if (!key || key === NEW_KEY) return;

        var doRemove = function () {
            var form = new URLSearchParams();
            form.append('key', key);

            fetch('/web/chat/memory/remove', {
                method: 'POST',
                headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
                body: form.toString()
            })
                .then(function (r) { return r.json(); })
                .then(function (res) {
                    if (res && res.code === 200) {
                        delete detailCache[key];
                        expandedKey = null;
                        loadMemoryList();
                    }
                })
                .catch(function () {});
        };

        if (typeof layer !== 'undefined' && layer.confirm) {
            layer.confirm(I18n.t('memory.confirmDelete', {key: (findItem(key) || {}).path || key}), { title: I18n.t('memory.confirmDeleteTitle'), btn: [I18n.t('common.delete'), I18n.t('common.cancel')], icon: 3, offset: '120px' }, function (index) {
                layer.close(index);
                doRemove();
            });
        } else if (window.confirm(I18n.t('memory.confirmDelete', {key: (findItem(key) || {}).path || key}))) {
            doRemove();
        }
    }

    // ---- 绑定导航按钮 ----
    if (memoryNavBtn) {
        memoryNavBtn.addEventListener('click', openMemoryViewer);
    }

    // 关闭按钮（与 git 模块共享）：隐藏的同时清理覆盖层状态
    var centerViewerClose = document.getElementById('centerViewerClose');
    if (centerViewerClose) {
        centerViewerClose.addEventListener('click', closeOverlay);
    }

    // header 「新建」按钮（与 git 模块共享容器，仅记忆面板时显示）
    var centerViewerMemNew = document.getElementById('centerViewerMemNew');
    if (centerViewerMemNew) {
        centerViewerMemNew.addEventListener('click', function () { startCreate(); });
    }

    // header 「整理记忆」按钮：关闭面板并填入 /memory clean 命令，交由 Agent 执行整理
    var centerViewerMemOrganize = document.getElementById('centerViewerMemOrganize');
    if (centerViewerMemOrganize) {
        centerViewerMemOrganize.addEventListener('click', function () {
            closeOverlay();
            if (typeof window.fillMemoryText === 'function') {
                window.fillMemoryText();
            } else {
                var input = (typeof inChatMode !== 'undefined' && inChatMode) ? chatInput : newChatInput;
                if (input) { input.value = '/memory clean'; input.focus(); }
            }
        });
    }

    // header 「清空记忆」按钮：确认后调用后端 clear 接口
    var centerViewerMemClear = document.getElementById('centerViewerMemClear');
    if (centerViewerMemClear) {
        centerViewerMemClear.addEventListener('click', function () {
            if (!memoryList.length) { memToast(I18n.t('memory.empty'), false); return; }

            var doClear = function () {
                fetch('/web/chat/memory/clear', { method: 'POST' })
                    .then(function (r) { return r.json(); })
                    .then(function (res) {
                        if (res && res.code === 200) {
                            detailCache = {};
                            expandedKey = null;
                            loadMemoryList();
                            memToast(I18n.t('memory.confirmClearTitle') + ' ✓', false);
                        } else {
                            memToast((res && res.description) || I18n.t('toast.operateFailed'), true);
                        }
                    })
                    .catch(function (e) { memToast(I18n.t('toast.saveFailed') + ': ' + e.message, true); });
            };

            if (typeof layer !== 'undefined' && layer.confirm) {
                layer.confirm(I18n.t('memory.confirmClear'), { title: I18n.t('memory.confirmClearTitle'), btn: [I18n.t('common.delete'), I18n.t('common.cancel')], icon: 3, offset: '120px' }, function (index) {
                    layer.close(index);
                    doClear();
                });
            } else if (window.confirm(I18n.t('memory.confirmClear'))) {
                doClear();
            }
        });
    }
    // Esc 关闭时一并清理
    document.addEventListener('keydown', function (e) {
        if (e.key === 'Escape') closeOverlay();
    });

    // 首次进入时刷新一次徽标
    loadMemoryList();

    // 暴露给外部
    window.openMemoryViewer = openMemoryViewer;
})();
