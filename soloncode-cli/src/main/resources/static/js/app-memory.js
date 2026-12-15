/**
 * 心智记忆管理面板
 * 复用 centerViewer 容器在中间大面板展示：单栏列表 + 独立二级新建/编辑页，顶部搜索 + 刷新。
 * 后端接口：/web/chat/memory/{list,get,save,remove,clear,reindex}
 * 记忆是 md 文件（每条一个文件 + MEMORY.md 索引）；条目标识为 <scope>:<path>，scope 为 workspace（本项目）或 user（跨项目）。
 * 索引 MEMORY.md 由模型维护，不作为条目显示、不在面板里编辑：增删改记忆时后端跟着改对应那一行；
 * 索引与文件对不上时，列表上方出现一行提示，可「同步索引」增量修复。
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
    var memoryContent = centerViewerContent;
    var memoryBadge = document.getElementById('memoryBadge');

    // 当前二级页编辑目标（null 表示一级列表；'__new__' 表示新建态）
    var expandedKey = null;
    var activeEditKey = null;
    var detailRequestId = 0;
    // 全部记忆条目（各作用域合并，按修改时间倒序）
    var memoryList = [];
    var memoryListRequestId = 0;
    // 各作用域的索引状态（来自列表接口的 groups[].index）
    var indexGroups = [];
    var memoryEnabled = true;
    // 已加载的详情缓存：key -> content
    var detailCache = {};
    var NEW_KEY = '__new__';
    // 搜索词（文件名、名字、描述）
    var filterText = '';

    var SVG_REFRESH = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polyline points="23 4 23 10 17 10"/><polyline points="1 20 1 14 7 14"/><path d="M3.51 9a9 9 0 0 1 14.85-3.36L23 10M1 14l4.64 4.36A9 9 0 0 0 20.49 15"/></svg>';
    var SVG_WARN = '<svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"/><line x1="12" y1="9" x2="12" y2="13"/><line x1="12" y1="17" x2="12.01" y2="17"/></svg>';

    function escapeHtml(s) {
        if (s == null) return '';
        return String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;')
            .replace(/>/g, '&gt;').replace(/"/g, '&quot;');
    }

    // ---- 中间面板显隐（参与 flex 布局：占据左侧边栏之后的整个区域，随边栏收起响应式变宽）----
    function showViewer() {
        if (!centerViewer) return;
        if (newChatView) newChatView.style.display = 'none';
        if (chatView) chatView.style.display = 'none';
        if (!document.body.classList.contains('other-active')) document.body.classList.add('memory-active', 'memory-view-wide');
        centerViewer.classList.add('mem-overlay');
        centerViewer.style.display = 'flex';

        if (document.body.classList.contains('other-active')) {
            if (centerViewerLabel) centerViewerLabel.textContent = I18n.t('sidebar.other');
            if (centerViewerFile) centerViewerFile.textContent = '';
        } else {
            if (centerViewerLabel) centerViewerLabel.textContent = I18n.t('memory.title');
            if (centerViewerFile) centerViewerFile.textContent = I18n.t('memory.subtitle');
        }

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
        activeEditKey = null;
        expandedKey = null;
        detailRequestId++;

        // 「整理记忆」和 Esc 不会触发 app-git.js 绑定在关闭按钮上的处理，
        // 因此这里不能只移除状态类，否则 centerViewer 仍以 display:flex 占据主区。
        if (document.fullscreenElement === centerViewer && document.exitFullscreen) {
            document.exitFullscreen().catch(function () {});
        }
        centerViewer.style.display = 'none';
        if (document.body.classList.contains('other-active')) {
            if (typeof window.closeOtherView === 'function') window.closeOtherView();
        } else {
            document.body.classList.remove('memory-active', 'memory-view-wide');
        }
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
        if (typeof window.selectOtherTab === 'function') { window.selectOtherTab('memory'); return; }
        renderMemoryInOther();
    }

    function renderMemoryInOther() {
        memoryContent = document.getElementById('otherPanel') || centerViewerContent;
        if (!memoryContent) return;
        showViewer();
        activeEditKey = null;
        detailRequestId++;
        expandedKey = null;
        filterText = '';
        ensureShell();
        showListView();
        loadMemoryList();
    }
    window.renderMemoryInOther = renderMemoryInOther;

    // ---- 一级列表与二级详情共用常驻壳，避免替换 otherPanel 时销毁共享工具栏按钮 ----
    function ensureShell() {
        if (!memoryContent) return;
        var shellExists = !!memoryContent.querySelector('#memoryModuleShell');
        if (!shellExists) memoryContent.innerHTML =
            '<div class="memory-panel module-page" id="memoryModuleShell">' +
            '  <div class="module-list-toolbar"><div class="module-list-description" data-i18n="memory.subtitle">' + escapeHtml(I18n.t('memory.subtitle')) + '</div><div class="module-list-actions mem-page-actions" id="memoryPageActions">' +
            '    <button type="button" class="settings-add-btn has-icon" id="memoryRefresh" title="' + escapeHtml(I18n.t('memory.refresh')) + '" data-i18n-title="memory.refresh">' + SVG_REFRESH + '<span data-i18n="common.refresh">' + escapeHtml(I18n.t('common.refresh')) + '</span></button>' +
            '  </div></div>' +
            '  <div class="memory-list-view" id="memoryListView">' +
            '    <div class="mem-toolbar"><input type="text" class="mem-search" id="memorySearch" placeholder="' + escapeHtml(I18n.t('memory.searchPlaceholder')) + '" data-i18n-placeholder="memory.searchPlaceholder" /></div>' +
            '    <div id="memoryIndexNotice"></div><div class="memory-list" id="memoryList"></div>' +
            '  </div><div id="memoryDetailContainer" class="module-detail-host" style="display:none"></div>' +
            '</div>';
        if (document.body.classList.contains('other-active')) {
            var actions = document.getElementById('memoryPageActions');
            ['centerViewerMemNew', 'centerViewerMemOrganize', 'centerViewerMemClear'].forEach(function (id) {
                var button = document.getElementById(id);
                if (actions && button) actions.appendChild(button);
            });
        }
        if (!shellExists) {
            var search = document.getElementById('memorySearch');
            if (search) search.addEventListener('input', function () {
                filterText = (search.value || '').trim().toLowerCase();
                renderList(currentFilter());
            });
            var refresh = document.getElementById('memoryRefresh');
            if (refresh) refresh.addEventListener('click', function () { detailCache = {}; loadMemoryList(); });
        }
    }

    function showListView() {
        var listView = document.getElementById('memoryListView');
        var detail = document.getElementById('memoryDetailContainer');
        if (listView) listView.style.display = '';
        var shell = document.getElementById('memoryModuleShell');
        if (shell) shell.classList.remove('is-detail-view');
        if (detail) { detail.style.display = 'none'; detail.innerHTML = ''; }
        var toolbar = document.querySelector('#memoryModuleShell .module-list-toolbar');
        if (toolbar) toolbar.style.display = '';
        activeEditKey = null;
        expandedKey = null;
        detailRequestId++;
    }

    function showDetailView(key) {
        var listView = document.getElementById('memoryListView');
        var detail = document.getElementById('memoryDetailContainer');
        if (!detail || !listView) return;
        activeEditKey = key;
        expandedKey = key;
        var isNew = key === NEW_KEY;
        var item = isNew ? { key: NEW_KEY, path: '', scope: 'workspace' } : findItem(key);
        if (!item) return;
        listView.style.display = 'none';
        var shell = document.getElementById('memoryModuleShell');
        if (shell) shell.classList.add('is-detail-view');
        var toolbar = document.querySelector('#memoryModuleShell .module-list-toolbar');
        if (toolbar) toolbar.style.display = 'none';
        detail.style.display = '';
        detail.innerHTML = detailHtml(item, isNew);
        bindRows(detail);
        if (window.I18n && typeof window.I18n.apply === 'function') {
            try { window.I18n.apply(detail); } catch (e) {}
        }
    }

    function detailHtml(it, isNew) {
        var title = escapeHtml(I18n.t(isNew ? 'memory.newMemory' : 'memory.editTitle'));
        return '<div class="module-detail-page settings-view settings-view-form">' +
            '<div class="settings-section"><div class="settings-section-header"><div class="settings-title-row">' +
            '<button type="button" class="settings-back-btn memory-detail-back" title="' + escapeHtml(I18n.t("common.back")) + '" data-i18n-title="common.back"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polyline points="15 18 9 12 15 6"></polyline></svg></button>' +
            '<span class="settings-section-title">' + title + '</span></div></div>' +
            '<div class="module-detail-body"><div class="mem-row open" data-key="' + escapeHtml(it.key || NEW_KEY) + '">' + editorHtml(it, isNew) + '</div></div></div></div>';
    }

    // ---- 加载列表（各作用域合并，按修改时间倒序）----
    function loadMemoryList() {
        var requestId = ++memoryListRequestId;
        fetch('/web/chat/memory/list')
            .then(function (r) { return r.json(); })
            .then(function (res) {
                if (requestId !== memoryListRequestId) return;
                var data = (res && res.code === 200 && res.data) ? res.data : null;
                var groups = (data && Array.isArray(data.groups)) ? data.groups : [];
                memoryEnabled = !!(data && data.enabled);
                memoryList = [];
                indexGroups = [];
                groups.forEach(function (g) {
                    (g.items || []).forEach(function (it) { memoryList.push(it); });
                    if (g.index) indexGroups.push({ scope: g.scope, index: g.index });
                });
                memoryList.sort(function (a, b) {
                    return String(b.time || '').localeCompare(String(a.time || ''));
                });
                renderList(currentFilter());
                renderIndexNotice();
                updateBadge();
            })
            .catch(function () {
                if (requestId !== memoryListRequestId) return;
                memoryList = [];
                indexGroups = [];
                renderList(currentFilter());
                renderIndexNotice();
            });
    }

    function updateBadge() {
        if (!memoryBadge) return;
        if (memoryList.length > 0) {
            memoryBadge.textContent = memoryList.length;
            memoryBadge.style.display = '';
        } else {
            memoryBadge.style.display = 'none';
        }
    }

    function scopeName(scope) {
        return scope === 'user' ? I18n.t('memory.scopeGlobal') : I18n.t('memory.scopeWorkspace');
    }

    // ---- 索引提示：只在索引与文件对不上时出现（每个作用域一行），可「同步索引」----
    function renderIndexNotice() {
        var el = document.getElementById('memoryIndexNotice');
        if (!el) return;
        var html = '';
        indexGroups.forEach(function (g) {
            var idx = g.index;
            var parts = [];
            if (idx.orphanTotal > 0) parts.push(I18n.t('memory.index.orphans', { n: idx.orphanTotal }));
            if (idx.missing && idx.missing.length > 0) parts.push(I18n.t('memory.index.missing', { n: idx.missing.length }));
            if (idx.truncated) parts.push(I18n.t('memory.index.truncated', { lines: idx.maxLines, chars: idx.maxChars }));
            if (!parts.length) return;

            var detail = [];
            (idx.orphans || []).forEach(function (o) { detail.push('+ ' + o.path); });
            if (idx.orphanTotal > (idx.orphans || []).length) detail.push('+ ...');
            (idx.missing || []).forEach(function (p) { detail.push('- ' + p); });
            var tip = I18n.t('memory.index.tip') + (detail.length ? '\n\n' + detail.join('\n') : '');
            var fixable = idx.orphanTotal > 0 || (idx.missing && idx.missing.length > 0);

            html += '<div class="mem-index-notice">' + SVG_WARN +
                '<span title="' + escapeHtml(tip) + '">' + escapeHtml(I18n.t('memory.index.notice', { scope: scopeName(g.scope), issues: parts.join(' · ') })) + '</span>' +
                (fixable ? '<button type="button" class="mem-link-btn mem-index-sync" data-scope="' + escapeHtml(g.scope) + '">' + escapeHtml(I18n.t('memory.index.sync')) + '</button>' : '') +
                '</div>';
        });
        el.innerHTML = html;
        Array.prototype.forEach.call(el.querySelectorAll('.mem-index-sync'), function (btn) {
            btn.addEventListener('click', function () { syncIndex(btn.getAttribute('data-scope')); });
        });
    }

    // ---- 渲染列表（手风琴，单栏全宽）----
    function renderList(filter) {
        var listEl = document.getElementById('memoryList');
        if (!listEl) return;

        if (!memoryEnabled) {
            listEl.innerHTML = '<div class="panel-list-empty">' +
                '<div class="panel-list-empty-title">' + escapeHtml(I18n.t('memory.disabled.title')) + '</div>' +
                '<div class="panel-list-empty-desc">' + escapeHtml(I18n.t('memory.disabled.desc')) + '</div></div>';
            return;
        }

        var items = memoryList;
        if (filter) {
            items = memoryList.filter(function (it) {
                return [it.path, it.name, it.description].some(function (v) {
                    return String(v || '').toLowerCase().indexOf(filter) >= 0;
                });
            });
        }

        var html = '';

        if (items.length === 0) {
            listEl.innerHTML = '<div class="panel-list-empty">' +
                '<div class="panel-list-empty-title">' + escapeHtml(I18n.t(filter ? 'memory.noMatch' : 'memory.empty.title')) + '</div>' +
                (filter ? '' : '<div class="panel-list-empty-desc">' + escapeHtml(I18n.t('memory.empty.desc')) + '</div>') + '</div>';
            return;
        }

        items.forEach(function (it) {
            html += rowHtml(it);
        });
        listEl.innerHTML = html;

        bindRows(listEl);
    }

    function displayName(path) {
        return path && path.slice(-3) === '.md' ? path.slice(0, -3) : (path || '');
    }

    // ---- 列表单行；点击始终进入独立详情页 ----
    function rowHtml(it) {
        var keyText = escapeHtml(displayName(it.path));
        var caret = '<svg viewBox="0 0 16 16" width="12" height="12" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polyline points="6 4 10 8 6 12"></polyline></svg>';
        var dataKey = escapeHtml(it.key);
        var scopeLabel = it.scope === 'user' ? '' : I18n.t('memory.scopeWorkspace');
        var scopeCls = it.scope === 'user' ? '' : 'mem-scope-workspace';
        return '<div class="mem-row" data-key="' + dataKey + '"><div class="mem-row-head" data-key="' + dataKey + '" role="button" tabindex="0">' +
            '<span class="mem-caret">' + caret + '</span><span class="mem-row-key" title="' + escapeHtml(it.path) + '">' + keyText + '</span>' +
            '<span class="mem-scope-badge ' + scopeCls + '">' + scopeLabel + '</span><span class="mem-row-time">' + escapeHtml(it.time || '') + '</span></div></div>';
    }

    // ---- 二级页编辑表单（文件名 + 作用域 + 正文；frontmatter 元信息不显示，由后端保留或生成）----
    function editorHtml(it, isNew) {
        var content = isNew ? '' : (detailCache[it.key] != null ? detailCache[it.key] : '');
        var keyVal = isNew ? '' : (it.path || '');
        var keyReadonly = isNew ? '' : 'readonly';

        // scope：新建时可选（默认工作区），已有条目所在目录固定
        var currentScope = isNew ? 'workspace' : (it.scope || 'workspace');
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
            '      <label class="mem-field mem-field-key"><span>' + I18n.t('memory.fileName') + '</span>' +
            '        <input type="text" class="mem-key" value="' + escapeHtml(keyVal) + '" ' + keyReadonly + ' placeholder="' + I18n.t('memory.keyPlaceholder') + '" /></label>' +
            scopeField +
            '    </div>' +
            '    <label class="mem-field"><span>' + I18n.t('memory.content') + '</span>' +
            '      <textarea class="mem-content" placeholder="' + I18n.t('memory.contentPlaceholder') + '">' + escapeHtml(content) + '</textarea></label>' +
            '    <div class="form-actions form-actions-end">' +
            '      <button class="btn-primary memory-save">' + I18n.t('common.save') + '</button>' +
            '      <button class="btn-secondary memory-cancel">' + I18n.t('common.cancel') + '</button>' +
            (isNew ? '' : '      <button class="settings-form-action-btn danger memory-del">' + SVG_TRASH + ' ' + I18n.t('common.delete') + '</button>') +
            '    </div>' +
            '  </div>' +
            '</div>';
    }

    // ---- 绑定列表导航与详情表单事件 ----
    function bindRows(root) {
        Array.prototype.forEach.call(root.querySelectorAll('.mem-row-head'), function (head) {
            function open() { openEditor(head.getAttribute('data-key')); }
            head.addEventListener('click', open);
            head.addEventListener('keydown', function (e) { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); open(); } });
        });
        Array.prototype.forEach.call(root.querySelectorAll('.mem-row.open'), function (row) {
            var saveBtn = row.querySelector('.memory-save');
            if (saveBtn) saveBtn.addEventListener('click', function (e) { e.preventDefault(); saveMemory(row); });
            Array.prototype.forEach.call(row.querySelectorAll('.mem-scope-btn'), function (btn) {
                btn.addEventListener('click', function () {
                    if (btn.disabled) return;
                    var parent = btn.parentElement;
                    parent.querySelectorAll('.mem-scope-btn').forEach(function (b) { b.classList.remove('active'); });
                    btn.classList.add('active');
                });
            });
            var cancelBtn = row.querySelector('.memory-cancel');
            if (cancelBtn) cancelBtn.addEventListener('click', function (e) { e.preventDefault(); showListView(); });
            var backBtn = root.querySelector('.memory-detail-back');
            if (backBtn) backBtn.addEventListener('click', showListView);
            var delBtn = row.querySelector('.memory-del');
            if (delBtn) delBtn.addEventListener('click', function (e) { e.preventDefault(); removeMemory(row.getAttribute('data-key')); });
        });
    }

    function openEditor(key) {
        showDetailView(key);
        if (key !== NEW_KEY) loadDetail(key);
    }

    // ---- 新建态 ----
    function startCreate() {
        openEditor(NEW_KEY);
    }

    // ---- 加载详情；仅允许仍然有效的编辑目标接收异步结果 ----
    function loadDetail(key) {
        if (detailCache[key] != null) { fillOpenRow(key); return; }
        var requestId = ++detailRequestId;
        fetch('/web/chat/memory/get?key=' + encodeURIComponent(key))
            .then(function (r) { return r.json(); })
            .then(function (res) {
                if (!res || res.code !== 200 || !res.data) return;
                if (activeEditKey !== key || expandedKey !== key || requestId !== detailRequestId) return;
                detailCache[key] = res.data.content;
                fillOpenRow(key);
            })
            .catch(function () {});
    }

    function fillOpenRow(key) {
        if (activeEditKey !== key || expandedKey !== key) return;
        var detail = document.getElementById('memoryDetailContainer');
        if (!detail || !detail.querySelector('.module-detail-page')) return;
        var row = detail.querySelector('.mem-row.open[data-key="' + cssEscape(key) + '"]');
        if (!row) return;
        var ta = row.querySelector('.mem-content');
        if (ta && detailCache[key] != null) ta.value = detailCache[key];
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
        return filterText;
    }

    function memToast(msg, isError) {
        if (typeof window.showToast === 'function') { window.showToast(msg, isError ? 'error' : 'success'); return; }
        if (typeof layer !== 'undefined' && layer.msg) {
            layer.msg(msg, { icon: isError ? 2 : 1, time: 2500, offset: '120px' });
        } else {
            alert(msg);
        }
    }

    function confirmThen(message, title, action) {
        if (typeof layer !== 'undefined' && layer.confirm) {
            layer.confirm(message, { title: title, btn: [I18n.t('common.delete'), I18n.t('common.cancel')], icon: 3, offset: '120px' }, function (index) {
                layer.close(index);
                action();
            });
        } else if (window.confirm(message)) {
            action();
        }
    }

    function post(url, params) {
        var form = new URLSearchParams();
        Object.keys(params).forEach(function (k) { form.append(k, params[k]); });
        return fetch(url, {
            method: 'POST',
            headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
            body: form.toString()
        }).then(function (r) { return r.json(); });
    }

    // ---- 保存 ----
    function saveMemory(row) {
        var rowKey = row.getAttribute('data-key');
        var isNew = rowKey === NEW_KEY;
        var name = (row.querySelector('.mem-key').value || '').trim();
        var content = (row.querySelector('.mem-content').value || '').trim();
        var scopeBtn = row.querySelector('.mem-scope-btn.active');
        var scope = scopeBtn ? scopeBtn.getAttribute('data-scope') : 'workspace';

        if (isNew && !name) { memToast(I18n.t('memory.fileNameRequired'), true); return; }
        if (!content) { memToast(I18n.t('memory.contentRequired'), true); return; }

        var params = isNew ? { name: name, scope: scope, content: content } : { key: rowKey, content: content };
        var saveTarget = activeEditKey;
        post('/web/chat/memory/save', params)
            .then(function (res) {
                if (res && res.code === 200) {
                    var savedKey = (res.data && res.data.key) || rowKey;
                    delete detailCache[savedKey];
                    loadMemoryList();
                    if (activeEditKey === saveTarget && expandedKey === saveTarget) showListView();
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
        var path = (findItem(key) || {}).path || key;
        confirmThen(I18n.t('memory.confirmDelete', { key: path }), I18n.t('memory.confirmDeleteTitle'), function () {
            post('/web/chat/memory/remove', { key: key })
                .then(function (res) {
                    if (res && res.code === 200) {
                        delete detailCache[key];
                        if (activeEditKey === key) showListView();
                        loadMemoryList();
                    } else {
                        memToast((res && res.description) || I18n.t('toast.operateFailed'), true);
                    }
                })
                .catch(function () {});
        });
    }

    // ---- 同步索引：增量修复（补上漏写的文件、去掉指向已删文件的行；模型写的行原样保留）----
    function syncIndex(scope) {
        post('/web/chat/memory/reindex', { scope: scope })
            .then(function (res) {
                if (res && res.code === 200) {
                    var d = res.data || {};
                    memToast(I18n.t('memory.index.synced', { added: d.added || 0, removed: d.removed || 0 }), false);
                    loadMemoryList();
                } else {
                    memToast((res && res.description) || I18n.t('toast.operateFailed'), true);
                }
            })
            .catch(function (e) { memToast(I18n.t('toast.operateFailed') + ': ' + e.message, true); });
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

    // header 「整理记忆」按钮：关闭面板并填入 /memory 命令，交由 Agent 执行整理
    var centerViewerMemOrganize = document.getElementById('centerViewerMemOrganize');
    if (centerViewerMemOrganize) {
        centerViewerMemOrganize.addEventListener('click', function () {
            closeOverlay();
            if (typeof window.fillMemoryText === 'function') {
                window.fillMemoryText();
            } else {
                var input = (typeof inChatMode !== 'undefined' && inChatMode) ? chatInput : newChatInput;
                if (input) { input.value = '/memory'; input.focus(); }
            }
        });
    }

    // header 「清空记忆」按钮：确认后逐个作用域清空（含跨项目记忆，确认框里写明）
    var centerViewerMemClear = document.getElementById('centerViewerMemClear');
    if (centerViewerMemClear) {
        centerViewerMemClear.addEventListener('click', function () {
            if (!memoryList.length && !indexGroups.some(function (g) { return g.index && g.index.exists; })) {
                memToast(I18n.t('memory.empty.title'), false);
                return;
            }
            confirmThen(I18n.t('memory.confirmClear'), I18n.t('memory.confirmClearTitle'), function () {
                var scopes = indexGroups.map(function (g) { return g.scope; });
                var chain = Promise.resolve();
                var failed = null;
                scopes.forEach(function (scope) {
                    chain = chain.then(function () {
                        return post('/web/chat/memory/clear', { scope: scope }).then(function (res) {
                            if (!res || res.code !== 200) failed = (res && res.description) || I18n.t('toast.operateFailed');
                        });
                    });
                });
                chain.then(function () {
                    detailCache = {};
                    expandedKey = null;
                    loadMemoryList();
                    if (failed) memToast(failed, true); else memToast(I18n.t('memory.cleared'), false);
                }).catch(function (e) { memToast(I18n.t('toast.operateFailed') + ': ' + e.message, true); });
            });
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
