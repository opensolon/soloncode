/**
 * app-settings-mounts.js — 设置面板子模块
 */
(function () {
    'use strict';

    var core = window._settingsCore;
    var escapeHtml = core.escapeHtml;
    var escapeAttr = core.escapeAttr;
    var parseKvLines = core.parseKvLines;
    var postJson = core.postJson;
    var showToast = core.showToast;
    var setScopeValue = core.setScopeValue;
    var setScopeReadonly = core.setScopeReadonly;

    var $mountsList = $('#mountsList');
    var $mountsListView = $('#mountsListView');
    var $mountsFormView = $('#mountsFormView');
    var $mountsSkillsView = $('#mountsSkillsView');
    var $mountsSkillsList = $('#mountsSkillsList');
    var $mountsFormTitle = $('#mountsFormTitle');
    var $mountsSkillsTitle = $('#mountsSkillsTitle');
    var $mountsSaveBtn = $('#mountsSaveBtn');
    var mountsCachedList = [];
    var mountsCurrentAlias = null;
    var mountsCurrentType = null;
    var mountsCurrentRealPath = null;
    var mountsEditAlias = null;
    var $mountsTypeBtns = $('#mountsTypeToggle .mcp-type-btn');
    var $mountsPickBtn = $('#mountsPickBtn');
    var mountsPickAvailable = false;

    // 「浏览本地目录」按钮：只在本机支持原生目录框且处于添加模式时显示（编辑时路径只读）
    function syncMountsPickBtn() {
        var show = mountsPickAvailable && !mountsEditAlias;
        $mountsPickBtn.toggle(show).prop('disabled', !show);
    }

    // 打开本机原生目录框，选中后只回填「映射路径」，仍由「保存」提交
    function pickMountsFolder() {
        if ($mountsPickBtn.prop('disabled')) return;
        $mountsPickBtn.prop('disabled', true).addClass('spin');
        // 超时兜底：服务端默认 300s 销毁对话框，前端略放宽 20s，保证按钮不会一直转
        var abortCtl = (typeof AbortController !== 'undefined') ? new AbortController() : null;
        var abortTimer = abortCtl ? setTimeout(function () { abortCtl.abort(); }, 320000) : null;
        var opts = { method: 'POST', headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, body: 'purpose=mount' };
        if (abortCtl) opts.signal = abortCtl.signal;
        function done() {
            $mountsPickBtn.removeClass('spin');
            if (abortTimer) clearTimeout(abortTimer);
            syncMountsPickBtn();
        }
        fetch('/web/workspace/pick-directory', opts)
            .then(function (r) { return r.json(); })
            .then(function (res) {
                if (res.code !== 200) { done(); showToast(res.description || res.message || 'pick failed', 'error'); return; }
                if (res.data && res.data.headless) {
                    // 桌面会话可能在页面加载后消失：静默降级为手工输入
                    mountsPickAvailable = false;
                    done();
                    return;
                }
                done();
                var p = res.data && res.data.path;
                if (!p) return; // 用户取消，静默返回
                $('#mountsPath').val(p).trigger('focus');
            })
            .catch(function () { done(); showToast(I18n.t('sidebar.wsPickTimeout'), 'error'); });
    }

    $mountsPickBtn.on('click', pickMountsFolder);
    // 初始化时探测一次能力（GET 无副作用）：非本机访问或无桌面时保持隐藏
    fetch('/web/workspace/pick-directory').then(function (r) { return r.json(); }).then(function (res) {
        mountsPickAvailable = !!(res && res.code === 200 && res.data && res.data.available);
        syncMountsPickBtn();
    }).catch(function () { });

    function showMountsListView() { if (window.EditFormPanel && window.EditFormPanel.active()) window.EditFormPanel.hide(true); $mountsFormView.hide(); $mountsSkillsView.hide(); $mountsListView.show(); }
    function showMountsFormView(title) { $mountsFormTitle.text(title || I18n.t('mounts.addTitle')); $mountsListView.hide(); $mountsSkillsView.hide(); $mountsFormView.show(); if (window.EditFormPanel) window.EditFormPanel.show($mountsFormView[0], function () { showMountsListView(); }, {hideBack: true, hideCancel: true}); }
    function showMountsSkillsView() { $mountsListView.hide(); $mountsFormView.hide(); $mountsSkillsView.show(); }
    function setMountsType(type) {
        $mountsTypeBtns.removeClass('active');
        $mountsTypeBtns.filter('[data-type="' + type + '"]').addClass('active');
    }
    function getMountsType() {
        return $mountsTypeBtns.filter('.active').attr('data-type') || 'SKILLS';
    }

    // ==================== 挂载管理 ====================

    function loadMountsList() {
        $.get('/web/settings/mounts', function (resp) {
            if (resp.code === 200 && resp.data) {
                mountsCachedList = resp.data;
                renderMountsList(resp.data);
            }
        });
    }

    function refreshPanels() {
        if (typeof window.loadTree === 'function') window.loadTree();
        if (typeof window.loadGitWorkspaces === 'function') window.loadGitWorkspaces();
        if (typeof window.loadGitStatus === 'function') window.loadGitStatus();
    }

    function renderMountsList(list) {
        var html = '';
        if (!list || list.length === 0) {
            html = '<div class="mcp-empty-state">'
                + '<div class="mcp-empty-icon"><svg width="48" height="48" viewBox="0 0 24 24" fill="none" stroke="var(--text-secondary)" stroke-width="1.5"><path d="M21 16V8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73l7 4a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16z"/></svg></div>'
                + '<div class="mcp-empty-title">' + I18n.t('mounts.empty') + '</div>'
                + '<div class="mcp-empty-desc">' + I18n.t('mounts.emptyDesc') + '</div></div>';
        } else {
            // 系统挂载排前面
            var sorted = list.slice().sort(function (a, b) {
                var as = a.system === true ? 0 : 1;
                var bs = b.system === true ? 0 : 1;
                return as - bs;
            });
            sorted.forEach(function (item) {
                var alias = item.alias || '';
                var path = item.displayLocation || item.path || '';
                var scheme = item.scheme || '';
                var isSystem = item.system === true;
                var typeMap = { SKILLS: 'S', FILES: 'F', AGENTS: 'A' };
                var iconText = typeMap[item.type] || (item.type ? item.type.charAt(0).toUpperCase() : 'M');
                var toggleTitle = item.enabled !== false ? I18n.t('mounts.toggle.disable') : I18n.t('mounts.toggle.enable');
                var viewTitle = I18n.t('mounts.contentListTitle');
                html += '<div class="settings-list-item mounts-pool-item management-card' + (isSystem ? ' mounts-system' : '') + (item.enabled === false ? ' disabled' : '') + '" data-alias="' + escapeAttr(alias) + '">'
                    + '<div class="management-card-body" role="button" tabindex="0" aria-label="' + escapeAttr(viewTitle + ': ' + alias) + '">'
                    + '<div class="settings-list-icon">' + escapeHtml(iconText) + '</div>'
                    + '<div class="settings-list-info">'
                    + '<div class="management-card-title-row"><div class="settings-list-title">' + escapeHtml(alias) + '</div><div class="management-card-title-badges">'
                    + (isSystem ? '<span class="mounts-system-badge">' + I18n.t('mounts.systemBadge') + '</span>' : '')
                    + '<span class="mounts-scope-badge ' + (item.scope === 'workspace' ? 'scope-workspace' : 'scope-global') + '">' + I18n.t(item.scope === 'workspace' ? 'scope.workspace' : 'scope.user') + '</span>'
                    + (item.writeable ? '<span class="mounts-writeable-badge">' + I18n.t('mounts.writeableBadge') + '</span>' : '')
                    + '</div></div>'
                    + (item.description ? '<div class="settings-list-desc settings-muted-text">' + escapeHtml(item.description) + '</div>' : '')
                    + '<div class="settings-list-desc">' + escapeHtml(scheme ? scheme + ' · ' : '') + escapeHtml(path) + '</div>'
                    + '</div></div><div class="management-card-footer"><div class="management-card-meta">'
                    + '<span>' + escapeHtml(item.type || 'SKILLS') + '</span>'
                    + '</div><div class="settings-list-actions management-card-actions">'
                    + '<button type="button" class="settings-action-btn management-card-view mounts-view-btn" data-alias="' + escapeAttr(alias) + '" title="' + escapeAttr(viewTitle) + '" aria-label="' + escapeAttr(viewTitle) + '">' + escapeHtml(viewTitle) + '</button>'
                    + (isSystem ? '' : '<button type="button" class="settings-action-btn edit mounts-edit-btn" data-alias="' + escapeAttr(alias) + '" title="' + escapeAttr(I18n.t('mounts.edit')) + '" aria-label="' + escapeAttr(I18n.t('mounts.edit')) + '"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14v-7"/><path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z"/></svg></button>')
                    + '<label class="toggle-switch" title="' + escapeAttr(toggleTitle) + '">'
                    + '<input type="checkbox" aria-label="' + escapeAttr(toggleTitle) + '" ' + (item.enabled !== false ? 'checked' : '') + ' data-alias="' + escapeAttr(alias) + '" class="mounts-toggle"/> '
                    + '<span class="toggle-slider"></span>'
                    + '</label>'
                    + '</div></div></div>';
            });
        }
        $mountsList.html(html);
    }

    // 从缓存查找挂载类型
    function getMountType(alias) {
        var item = mountsCachedList.find(function (m) { return m.alias === alias; });
        return item ? (item.type || 'SKILLS') : 'SKILLS';
    }

    // 编辑挂载（只允许编辑描述和可写）
    function mountsEditPool(alias) {
        var item = mountsCachedList.find(function (m) { return m.alias === alias; });
        if (!item) return;
        mountsEditAlias = alias;
        var isSystem = item.system === true;

        // 填充表单（别名和路径只读）
        $('#mountsAlias').val(item.alias || '').prop('readOnly', true);
        $('#mountsPath').val(item.path || '').prop('readOnly', true);
        var isSystemScope = isSystem;
        setMountsType(item.type || 'SKILLS');
        $mountsTypeBtns.prop('disabled', true).addClass('disabled');
        setScopeValue('mountsScope', item.scope || 'user');
        setScopeReadonly('mountsScope', isSystemScope);
        $('#mountsWriteable').prop('checked', !!item.writeable).prop('disabled', isSystem);
        $('#mountsDescription').val(item.description || '').prop('readOnly', isSystem);

        // 编辑模式：隐藏保存按钮（系统挂载）、预设区；非系统：显示删除按钮
        $mountsSaveBtn.toggle(!isSystem);
        $('#mountsFormActions').toggle(!isSystem);
        $('#mountsFormDeleteBtn').toggle(!isSystem);
        $('#mountsPresetsDivider, .mounts-presets').hide(); // 编辑时始终隐藏预设区

        // 只读输入控件浅灰底色
        $('#mountsAlias, #mountsPath').addClass('readonly-gray');
        if (isSystem) { $('#mountsDescription').addClass('readonly-gray'); }
        else { $('#mountsDescription').removeClass('readonly-gray'); }

        $mountsSaveBtn.text(I18n.t('common.save'));
        syncMountsPickBtn();
        showMountsFormView(I18n.t('mounts.editTitle'));
    }

    // 池列表事件委托
    $mountsList
        .on('click', '.settings-action-btn.edit.mounts-edit-btn', function (e) {
            e.stopPropagation();
            var alias = $(this).attr('data-alias');
            mountsEditPool(alias);
        })
        .on('click', '.mounts-view-btn', function (e) {
            e.stopPropagation();
            var alias = $(this).attr('data-alias');
            loadMountsContent(alias, getMountType(alias));
        })
        .on('keydown', '.management-card-body', function (e) {
            if (e.target !== this || (e.key !== 'Enter' && e.key !== ' ')) return;
            e.preventDefault();
            var alias = $(this).closest('.mounts-pool-item').attr('data-alias');
            loadMountsContent(alias, getMountType(alias));
        })
        .on('click', '.mounts-pool-item', function (e) {
            if ($(e.target).closest('.management-card-footer').length) return;
            if ($(e.target).closest('.toggle-switch').length) return;
            if ($(e.target).closest('.settings-action-btn').length) return;
            var alias = $(this).attr('data-alias');
            loadMountsContent(alias, getMountType(alias));
        })
        .on('change', '.mounts-toggle', function () {
            var alias = $(this).attr('data-alias');
            var enabled = this.checked;
            $.ajax({
                url: '/web/settings/mounts/toggle',
                method: 'POST',
                contentType: 'application/json',
                data: JSON.stringify({ alias: alias, enabled: enabled }),
                success: function (resp) {
                    if (resp.code === 200) {
                        layer.msg(enabled ? I18n.t('mounts.enabled') : I18n.t('mounts.disabled'), { icon: 1, time: 2200, offset: '120px' });
                        refreshPanels();
                        loadMountsList();
                    } else {
                        layer.msg(resp.message || I18n.t('toast.operateFailed'), { icon: 2, time: 3000, offset: '120px' });
                    }
                },
                error: function () {
                    layer.msg(I18n.t('toast.operateFailedNetwork'), { icon: 2, time: 3000, offset: '120px' });
                }
            });
        });

    // 池内容加载与渲染（按类型分发）
    function loadMountsContent(alias, type) {
        mountsCurrentAlias = alias;
        mountsCurrentType = type || 'SKILLS';

        // 从缓存列表中查找 realPath
        var mountItem = mountsCachedList.find(function (m) { return m.alias === alias; });
        mountsCurrentRealPath = mountItem && mountItem.actions && mountItem.actions.openLocal
            ? (mountItem.realPath || '') : '';
        $('#mountsOpenDirBtn').toggle(!!(mountItem && mountItem.actions && mountItem.actions.openLocal));

        var titleMap = { SKILLS: I18n.t('mounts.skillsListTitle'), AGENTS: I18n.t('mounts.agentsListTitle'), FILES: I18n.t('mounts.filesListTitle') };
        $mountsSkillsTitle.text(alias + ' - ' + (titleMap[mountsCurrentType] || I18n.t('mounts.contentListTitle')));
        showMountsSkillsView();
        $mountsSkillsList.html('<div class="mcp-empty-state"><div class="skills-loading" style="display:block"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" style="animation:spin 1s linear infinite"><path d="M21 12a9 9 0 1 1-6.219-8.56"/></svg><span>' + I18n.t('common.loading') + '</span></div></div>');

        $.get('/web/settings/mounts/content', { alias: alias, type: mountsCurrentType }, function (resp) {
            if (resp.code === 200 && resp.data) renderMountsContent(resp.data, mountsCurrentType);
            else {
                $mountsSkillsList.html('<div class="mcp-empty-state"><div class="mcp-empty-title">' + escapeHtml(resp.message || I18n.t('mounts.loadFailed')) + '</div></div>');
                layer.msg(resp.message || I18n.t('mounts.loadFailed'), { icon: 2, time: 3000, offset: '120px' });
            }
        }).fail(function () {
            $mountsSkillsList.html('<div class="mcp-empty-state"><div class="mcp-empty-title">' + I18n.t('mounts.loadFailed') + '</div></div>');
            layer.msg(I18n.t('mounts.loadFailedNetwork'), { icon: 2, time: 3000, offset: '120px' });
        });
    }

    function renderMountsContent(data, type) {
        if (type === 'AGENTS') { renderAgentsList(data); return; }
        if (type === 'FILES') { renderFilesList(data); return; }
        renderSkillsList(data);
    }

    function formatFileSize(size) {
        if (size === null || size === undefined || size < 0) return '';
        if (size < 1024) return size + ' B';
        if (size < 1024 * 1024) return (size / 1024).toFixed(1) + ' KB';
        if (size < 1024 * 1024 * 1024) return (size / (1024 * 1024)).toFixed(1) + ' MB';
        return (size / (1024 * 1024 * 1024)).toFixed(1) + ' GB';
    }

    function renderFilesList(data) {
        var items = data && Array.isArray(data.items) ? data.items : [];
        if (items.length === 0) {
            $mountsSkillsList.html('<div class="mcp-empty-state">'
                + '<div class="mcp-empty-icon"><svg width="48" height="48" viewBox="0 0 24 24" fill="none" stroke="var(--text-secondary)" stroke-width="1.5"><path d="M13 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9z"/><polyline points="13 2 13 9 20 9"/></svg></div>'
                + '<div class="mcp-empty-title">' + I18n.t('mounts.filesNotShown') + '</div>'
                + '<div class="mcp-empty-desc">' + I18n.t('mounts.filesNotShownDesc') + '</div></div>');
            return;
        }

        var html = '<div class="mounts-skills-count">' + escapeHtml(I18n.t('mounts.filesListTitle'))
            + ' (' + items.length + ')</div>';
        items.forEach(function (item) {
            var name = item.name || item.path || '';
            var size = item.directory ? '' : formatFileSize(item.size);
            var icon = item.directory
                ? '<svg width="14" height="14" viewBox="0 0 16 16" fill="none"><path d="M2 4a1 1 0 011-1h3.5l1.5 1.5H13a1 1 0 011 1V12a1 1 0 01-1 1H3a1 1 0 01-1-1V4z" stroke="currentColor" stroke-width="1" stroke-linejoin="round"/></svg>'
                : '<svg width="14" height="14" viewBox="0 0 16 16" fill="none"><path d="M4 1.5h4.75L12.5 5.75V13.5a1 1 0 01-1 1H4a1 1 0 01-1-1V2.5a1 1 0 011-1z" stroke="currentColor" stroke-width="1" stroke-linejoin="round"/><path d="M8.75 1.5v4.25H12.5" stroke="currentColor" stroke-width="1" stroke-linejoin="round"/></svg>';
            html += '<div class="settings-list-item mounts-skill-item mounts-file-item">'
                + '<div class="mounts-file-icon">' + icon + '</div>'
                + '<div class="settings-list-info">'
                + '<div class="settings-list-title">' + escapeHtml(name) + '</div>'
                + (item.path && item.path !== name ? '<div class="settings-list-desc">' + escapeHtml(item.path) + '</div>' : '')
                + (size ? '<div class="settings-list-desc">' + escapeHtml(size) + '</div>' : '')
                + '</div></div>';
        });
        if (data && data.truncated) {
            var limit = data.limit || 50;
            var truncatedText = I18n.t('mounts.filesTruncated', { n: limit });
            // 旧语言包尚未包含新 key 时，至少显示可理解的降级文案。
            if (truncatedText === 'mounts.filesTruncated') truncatedText = 'Showing the first ' + limit + ' items';
            html += '<div class="settings-list-desc mounts-files-truncated">'
                + escapeHtml(truncatedText) + '</div>';
        }
        $mountsSkillsList.html(html);
    }

    function renderSkillsList(list) {
        var html = '';
        if (!list || list.length === 0) {
            html = '<div class="mcp-empty-state">'
                + '<div class="mcp-empty-icon"><svg width="48" height="48" viewBox="0 0 24 24" fill="none" stroke="var(--text-secondary)" stroke-width="1.5"><path d="M14.7 6.3a1 1 0 0 0 0 1.4l1.6 1.6a1 1 0 0 0 1.4 0l3.77-3.77a6 6 0 0 1-7.94 7.94l-6.91 6.91a2.12 2.12 0 0 1-3-3l6.91-6.91a6 6 0 0 1 7.94-7.94l-3.76 3.76z"/></svg></div>'
                + '<div class="mcp-empty-title">' + I18n.t('mounts.noSkills') + '</div>'
                + '<div class="mcp-empty-desc">' + I18n.t('mounts.noSkillsDesc') + '</div></div>';
        } else {
            html += '<div class="mounts-skills-count">' + I18n.t('mounts.skillCount', { n: list.length }) + '</div>';
            list.forEach(function (skill) {
                html += '<div class="settings-list-item mounts-skill-item" data-real-path="' + escapeAttr(skill.realPath || '') + '" data-open-local="' + ((skill.actions && skill.actions.openLocal) ? 'true' : 'false') + '">'
                    + '<div class="settings-list-info">'
                    + '<div class="settings-list-title">' + escapeHtml(skill.name) + '</div>'
                    + (skill.realPath ? '<div class="settings-list-desc">' + escapeHtml(skill.realPath) + '</div>' : '')
                    + (skill.description ? '<div class="settings-list-desc">' + escapeHtml(skill.description) + '</div>' : '')
                    + '</div><div class="settings-list-actions">'
                    + ((skill.actions && skill.actions.delete) ? '<button class="settings-action-btn delete" data-skill="' + escapeAttr(skill.name) + '" title="' + I18n.t('mounts.deleteSkillTitle') + '">'+ SVG_TRASH + '</button>' : '')
                    + '</div></div>';
            });
        }
        $mountsSkillsList.html(html);
    }

    function renderAgentsList(list) {
        var html = '';
        if (!list || list.length === 0) {
            html = '<div class="mcp-empty-state">'
                + '<div class="mcp-empty-icon"><svg width="48" height="48" viewBox="0 0 24 24" fill="none" stroke="var(--text-secondary)" stroke-width="1.5"><rect x="3" y="11" width="18" height="11" rx="2" ry="2"/><path d="M7 11V7a5 5 0 0 1 10 0v4"/></svg></div>'
                + '<div class="mcp-empty-title">' + I18n.t('mounts.noAgents') + '</div>'
                + '<div class="mcp-empty-desc">' + I18n.t('mounts.noAgentsDesc') + '</div></div>';
        } else {
            html += '<div class="mounts-skills-count">' + I18n.t('mounts.agentCount', { n: list.length }) + '</div>';
            list.forEach(function (agent) {
                var name = agent.name || '';
                var filePath = agent.filePath || '';
                html += '<div class="settings-list-item mounts-skill-item" data-real-path="' + escapeAttr(filePath) + '" data-open-local="' + ((agent.actions && agent.actions.openLocal) ? 'true' : 'false') + '">'
                    + '<div class="settings-list-info">'
                    + '<div class="settings-list-title">' + escapeHtml(name) + '</div>'
                    + (filePath ? '<div class="settings-list-desc">' + escapeHtml(filePath) + '</div>' : '')
                    + (agent.description ? '<div class="settings-list-desc">' + escapeHtml(agent.description) + '</div>' : '')
                    + '</div></div>';
            });
        }
        $mountsSkillsList.html(html);
    }

    // 技能包删除事件
    $mountsSkillsList.on('click', '.settings-action-btn.delete', function (e) {
        e.stopPropagation();
        var skillName = $(this).attr('data-skill');
        layer.confirm(I18n.t('mounts.deleteSkillConfirm', { name: skillName }), { title: I18n.t('mounts.deleteConfirmTitle'), btn: [I18n.t('common.delete'), I18n.t('common.cancel')], icon: 3, offset: '120px' }, function(index) {
            layer.close(index);
            postJson('/web/settings/mounts/skills/remove', { alias: mountsCurrentAlias, skillName: skillName }, function (resp) {
                if (resp.code === 200) { showToast(I18n.t('mounts.deleteSkillSuccess')); loadMountsContent(mountsCurrentAlias, mountsCurrentType); }
                else showToast(I18n.t('mounts.deleteSkillFailed') + ': ' + (resp.message || ''), 'error');
            });
        });
    });

    // 点击技能/子代理条目 → 打开其所在目录
    $mountsSkillsList.on('click', '.mounts-skill-item', function (e) {
        if ($(e.target).closest('.settings-action-btn').length) return;
        var realPath = $(this).data('real-path') || '';
        if (realPath && $(this).attr('data-open-local') === 'true') {
            $.get('/web/settings/mounts/open', { alias: mountsCurrentAlias }, function (resp) {
                if (resp && resp.code !== 200) {
                    layer.msg(resp.message || I18n.t('mounts.openDirFailed'), { icon: 2, time: 3000, offset: '120px' });
                }
            }).fail(function () {
                layer.msg(I18n.t('mounts.openDirFailed'), { icon: 2, time: 3000, offset: '120px' });
            });
        }
    });

    // 打开挂载根目录按钮
    $('#mountsOpenDirBtn').on('click', function () {
        if (mountsCurrentRealPath) {
            $.get('/web/settings/mounts/open', { alias: mountsCurrentAlias }, function (resp) {
                if (resp && resp.code !== 200) {
                    layer.msg(resp.message || I18n.t('mounts.openDirFailed'), { icon: 2, time: 3000, offset: '120px' });
                }
            }).fail(function () {
                layer.msg(I18n.t('mounts.openDirFailed'), { icon: 2, time: 3000, offset: '120px' });
            });
        }
    });

    // 刷新挂载内容按钮
    $('#mountsRefreshBtn').on('click', function () {
        if (mountsCurrentAlias) {
            var alias = mountsCurrentAlias;
            var type = mountsCurrentType;
            mountsCurrentAlias = null; // 强制重新加载
            loadMountsContent(alias, type);
        }
    });

    // 删除按钮（在二次编辑页）
    $('#mountsFormDeleteBtn').on('click', function () {
        var alias = mountsEditAlias;
        if (!alias) return;
        layer.confirm(I18n.t('mounts.removeConfirm', { name: alias }), { title: I18n.t('mounts.removeConfirmTitle'), btn: [I18n.t('mounts.removeBtn'), I18n.t('common.cancel')], icon: 3, offset: '120px' }, function(index) {
            layer.close(index);
            $.post('/web/settings/mounts/remove', { alias: alias }, function (resp) {
                if (resp && resp.code === 200) { showToast(I18n.t('mounts.removed')); mountsEditAlias = null; showMountsListView(); loadMountsList(); refreshPanels(); }
                else showToast(I18n.t('mounts.removeFailed') + ': ' + ((resp && resp.message) || I18n.t('toast.unknownError')), 'error');
            }, 'json').fail(function () { showToast(I18n.t('toast.networkError'), 'error'); });
        });
    });

    // 添加/返回/保存按钮
    $('#mountsAddBtn').on('click', function () {
        mountsEditAlias = null;
        $('#mountsAlias').val('').prop('readOnly', false).removeClass('readonly-gray');
        $('#mountsPath').val('').prop('readOnly', false).removeClass('readonly-gray');
        setMountsType('SKILLS');
        $mountsTypeBtns.prop('disabled', false).removeClass('disabled');
        $('#mountsWriteable').prop('checked', false).prop('disabled', false);
        $('#mountsDescription').val('').prop('readOnly', false).removeClass('readonly-gray');
        setScopeValue('mountsScope', 'user');
        setScopeReadonly('mountsScope', false);
        $('#mountsFormActions').hide();
        $('#mountsFormDeleteBtn').hide();
        $('#mountsPresetsDivider, .mounts-presets').show();
        $mountsSaveBtn.text(I18n.t('mounts.saveBtn')).show();
        syncMountsPickBtn();
        showMountsFormView(I18n.t('mounts.addTitle'));
    });
    $('#mountsBackBtn').on('click', function () { mountsEditAlias = null; showMountsListView(); });
    $('#mountsSkillsBackBtn').on('click', function () { showMountsListView(); loadMountsList(); });

    $mountsSaveBtn.on('click', function () {
        var alias = $('#mountsAlias').val().trim();
        var path = $('#mountsPath').val().trim();
        if (!alias) { showToast(I18n.t('mounts.aliasRequired'), 'error'); return; }
        if (!/^@/.test(alias)) { showToast(I18n.t('mounts.aliasAtPrefix'), 'error'); return; }
        if (!path) { showToast(I18n.t('mounts.pathRequired'), 'error'); return; }

        var type = getMountsType();
        var writeable = $('#mountsWriteable').is(':checked');
        var description = $('#mountsDescription').val().trim();

        var isEdit = !!mountsEditAlias;
        var url = isEdit ? '/web/settings/mounts/update' : '/web/settings/mounts/add';

        var bodyObj = { alias: alias, path: path, type: type, writeable: writeable, description: description, scope: $('#mountsScope').val() || 'user' };

        $mountsSaveBtn.prop('disabled', true);
        $.ajax({ url: url, method: 'POST', data: JSON.stringify(bodyObj), contentType: 'application/json', dataType: 'json' })
            .done(function (resp) {
                if (resp.code === 200) { showToast(isEdit ? I18n.t('mounts.updateSuccess') : I18n.t('mounts.addSuccess')); mountsEditAlias = null; loadMountsList(); showMountsListView(); refreshPanels(); }
                else showToast((isEdit ? I18n.t('mounts.updateFailed') : I18n.t('mounts.addFailed')) + ': ' + (resp.message || ''), 'error');
            })
            .fail(function () { showToast(I18n.t('toast.networkError'), 'error'); })
            .always(function () { $mountsSaveBtn.prop('disabled', false); });
    });

    // 常见挂载预设按钮 - 仅在添加模式下可用，编辑模式下禁止点击
    $(document).on('click', '.mounts-preset-btn', function (e) {
        if (mountsEditAlias) { e.preventDefault(); return; }
        var alias = $(this).data('alias');
        var path = $(this).data('path');
        $('#mountsAlias').val(alias);
        $('#mountsPath').val(path);
        setMountsType('SKILLS');
        $('#mountsWriteable').prop('checked', false);
        $('#mountsDescription').val('');
    });

    // 类型联动
    $('#mountsTypeToggle').on('click', '.mcp-type-btn', function () {
        if ($(this).prop('disabled')) return;
        $mountsTypeBtns.removeClass('active');
        $(this).addClass('active');
    });


    window._settingsMounts = { load: loadMountsList, reset: function(){ mountsEditAlias = null; }, showList: showMountsListView };
})();
