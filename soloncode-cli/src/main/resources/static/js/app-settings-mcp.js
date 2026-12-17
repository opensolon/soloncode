/**
 * app-settings-mcp.js — 设置面板子模块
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

    // 列表图标：表达“查看工具列表”，与编辑铅笔图标风格统一（仅图标，title/aria-label 承载文案）。
    var SVG_LIST = '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><line x1="8" y1="6" x2="21" y2="6"/><line x1="8" y1="12" x2="21" y2="12"/><line x1="8" y1="18" x2="21" y2="18"/><line x1="3" y1="6" x2="3.01" y2="6"/><line x1="3" y1="12" x2="3.01" y2="12"/><line x1="3" y1="18" x2="3.01" y2="18"/></svg>';

    var $mcpServerList = $('#mcpServerList');
    var $mcpSaveBtn = $('#mcpSaveBtn');
    var $mcpFormTitle = $('#mcpFormTitle');
    var $mcpListView = $('#mcpListView');
    var $mcpFormView = $('#mcpFormView');
    var $mcpTypeBtns = $('#mcpAddForm .mcp-type-btn');
    var $mcpCheckResult = $('#mcpCheckResult');
    var $mcpToolsView = $('#mcpToolsView');
    var $mcpToolsList = $('#mcpToolsList');
    var $mcpToolsTitle = $('#mcpToolsTitle');
    var mcpEditName = null;
    var mcpCachedList = [];
    var mcpFormReturnToMarket = false;
    var mcpMarketOrigin = null;
    var mcpPreparationBusy = false;
    // 本表单里已确认就绪的启动配置（类型+命令+参数）：刚检测/安装过，再点「保存」不再重复检查
    var mcpPreparedKey = null;

    function showMcpListView() { if (window.EditFormPanel && window.EditFormPanel.active()) window.EditFormPanel.hide(true); $mcpToolsView.hide(); $mcpFormView.hide(); $('#mcpMarketView').hide(); $mcpListView.show(); }
    function showMcpFormView(title, isEdit, returnToMarket) {
        mcpFormReturnToMarket = !!returnToMarket;
        $mcpCheckResult.hide().empty().removeClass('success error');
        mcpPreparedKey = null;
        $mcpToolsView.hide(); $('#mcpMarketView').hide(); $mcpFormTitle.text(title || I18n.t('mcp.formTitle')); $mcpListView.hide(); $mcpFormView.show(); $('#mcpFormActions').toggle(!!isEdit); $('#mcpFormDeleteBtn').toggle(!!isEdit);
        if (window.EditFormPanel) window.EditFormPanel.show($mcpFormView[0], function () { showMcpListView(); resetMcpForm(); }, {hideBack: !mcpFormReturnToMarket, hideCancel: true});
    }
    function setMcpType(type) {
        $mcpTypeBtns.removeClass('active');
        $mcpTypeBtns.filter('[data-type="' + type + '"]').addClass('active');
        $('#mcpConfigStdio').toggle(type === 'stdio');
        $('#mcpConfigRemote').toggle(type === 'sse' || type === 'streamable');
        // sse 只支持旧协议：不给选择
        $('#mcpProtocolGroup').toggle(type !== 'sse');
    }

    // ==================== MCP 管理 ====================

    function loadMcpList() {
        $mcpToolsView.hide();
        $mcpFormView.hide();
        $('#mcpMarketView').hide();
        $mcpListView.show();
        fetchMcpList();
    }

    // 仅拉取并渲染，不动视图：后台连接期间轮询复用，避免把用户从其它页面踢回列表
    function fetchMcpList() {
        $.get('/web/settings/mcp/servers', function (resp) {
            if (resp.code === 200 && resp.data) {
                mcpCachedList = resp.data;
                renderMcpList(resp.data);
                scheduleMcpStatusPoll(resp.data);
            }
        }).fail(function () { console.error('[Settings] Failed to load MCP servers'); });
    }

    // ==================== 后台连接状态轮询 ====================
    // 保存/启用后连接在后台串行执行（npx 冷启动可能数十秒），仅在该期间短轮询，全部落定即停
    var mcpPollTimer = null;
    var mcpPollCount = 0;
    var MCP_POLL_INTERVAL = 1500;
    var MCP_POLL_MAX = 80;

    function mcpIsPending(item) {
        return !!item && (item.state === 'pending' || item.state === 'connecting');
    }

    function scheduleMcpStatusPoll(list) {
        var busy = (list || []).some(mcpIsPending);
        if (!busy) {
            mcpPollCount = 0;
            return;
        }
        if (mcpPollTimer) return;
        if (mcpPollCount >= MCP_POLL_MAX) {
            mcpPollCount = 0;
            return;
        }
        mcpPollTimer = setTimeout(function () {
            mcpPollTimer = null;
            mcpPollCount++;
            fetchMcpList();
        }, MCP_POLL_INTERVAL);
    }

    function renderMcpList(list) {
        var html = '';
        if (!list || list.length === 0) {
            html = '<div class="mcp-empty-state">'
                + '<div class="mcp-empty-icon"><svg width="48" height="48" viewBox="0 0 24 24" fill="none" stroke="var(--text-secondary)" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"><rect x="2" y="2" width="20" height="8" rx="2" ry="2"/><rect x="2" y="14" width="20" height="8" rx="2" ry="2"/><line x1="6" y1="6" x2="6.01" y2="6"/><line x1="6" y1="18" x2="6.01" y2="18"/></svg></div>'
                + '<div class="mcp-empty-title">' + I18n.t('mcp.empty') + '</div>'
                + '<div class="mcp-empty-desc">' + I18n.t('mcp.emptyDesc') + '</div>'
                + '</div>';
        } else {
            var iconMap = { stdio: 'S', sse: 'R', streamable: 'H' };
            list.forEach(function (item) {
                var name = item.name || '';
                var type = item.type || 'stdio';
                // 有描述时优先展示描述（比命令或地址更能说明用途）；
                // 没有时展示命令或地址，并用灰色提示引导补填（描述会进入模型看到的服务目录）
                var description = (item.description || '').trim();
                var detail = description || (type === 'stdio' ? (item.command || '') : (item.url || ''));
                var detailHtml = escapeHtml(detail);
                if (!description) {
                    var hint = '<span class="settings-muted-text">' + escapeHtml(I18n.t('mcp.noDescription')) + '</span>';
                    detailHtml = detailHtml ? detailHtml + ' · ' + hint : hint;
                }
                var icon = iconMap[type] || 'M';

                // 后台连接状态徽标（无 state 时不展示：启动时已连上或未纳管）
                var state = item.state || '';
                var stateHtml = '';
                if (state === 'pending' || state === 'connecting') {
                    stateHtml = ' <span class="mcp-state-badge is-pending">' + escapeHtml(I18n.t('mcp.state.connecting')) + '</span>';
                } else if (state === 'connected') {
                    stateHtml = ' <span class="mcp-state-badge is-ok">' + escapeHtml(I18n.t('mcp.state.connected', { n: item.toolCount || 0 })) + '</span>';
                } else if (state === 'failed') {
                    stateHtml = ' <span class="mcp-state-badge is-fail">' + escapeHtml(I18n.t('mcp.state.failed')) + '</span>';
                }

                var stateErrorHtml = (state === 'failed' && item.statusMessage)
                    ? '<div class="mcp-state-error">' + escapeHtml(item.statusMessage) + '</div>'
                    : '';

                var toggleTitle = item.enabled !== false ? I18n.t('mcp.toggleDisable') : I18n.t('mcp.toggleEnable');
                var viewTitle = I18n.t('mcp.toolListTitle').replace(/^\s*[-–—·:]\s*/, '').trim();
                html += '<div class="settings-list-item management-card' + (item.enabled === false ? ' disabled' : '') + '" data-name="' + escapeAttr(name) + '">'
                    + '<div class="management-card-body">'
                    + '<div class="settings-list-icon">' + escapeHtml(icon) + '</div>'
                    + '<div class="settings-list-info">'
                    + '<div class="management-card-title-row"><div class="settings-list-title">' + escapeHtml(name) + '</div><div class="management-card-title-badges">'
                    + stateHtml + '<span class="settings-inline-tag">[' + escapeHtml(type) + (item.negotiatedProtocol ? ' · ' + escapeHtml(item.negotiatedProtocol) : '') + ']</span>'
                    + '<span class="mounts-scope-badge ' + (item.scope === 'workspace' ? 'scope-workspace' : 'scope-global') + '">' + I18n.t(item.scope === 'workspace' ? 'scope.workspace' : 'scope.user') + '</span>'
                    + '</div></div><div class="settings-list-desc">' + detailHtml + stateErrorHtml + '</div>'
                    + '</div></div><div class="management-card-footer"><div class="management-card-meta"></div><div class="settings-list-actions management-card-actions">'
                    + '<button type="button" class="settings-action-btn mcp-view-btn" data-name="' + escapeAttr(name) + '" title="' + escapeAttr(viewTitle) + '" aria-label="' + escapeAttr(viewTitle) + '">' + SVG_LIST + '</button>'
                    + '<button type="button" class="settings-action-btn edit mcp-edit-btn" data-name="' + escapeAttr(name) + '" title="' + escapeAttr(I18n.t('mcp.edit')) + '" aria-label="' + escapeAttr(I18n.t('mcp.edit')) + '"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7"/><path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z"/></svg></button>'
                    + '<label class="toggle-switch" title="' + escapeAttr(toggleTitle) + '">'
                    + '<input type="checkbox" aria-label="' + escapeAttr(toggleTitle) + '" ' + (item.enabled !== false ? 'checked' : '') + ' data-name="' + escapeAttr(name) + '" class="mcp-toggle"/>'
                    + '<span class="toggle-slider"></span>'
                    + '</label>'
                    + '</div></div></div>';
            });
        }
        $mcpServerList.html(html);
    }

    // MCP 列表事件委托
    $mcpServerList
        .on('click', '.settings-action-btn.edit.mcp-edit-btn', function (e) {
            e.stopPropagation();
            var name = $(this).attr('data-name');
            if (name) mcpEditServer(name);
        })
        .on('click', '.mcp-view-btn', function (e) {
            e.stopPropagation();
            var name = $(this).attr('data-name');
            if (name) showMcpTools(name);
        })
        .on('change', '.mcp-toggle', function () {
            mcpToggleServer($(this).attr('data-name'), this.checked);
        });

    // MCP 工具列表查看
    function showMcpTools(name) {
        $mcpListView.hide();
        $mcpFormView.hide();
        $mcpToolsView.show();
        $mcpToolsTitle.text(name + I18n.t('mcp.toolListTitle'));
        $mcpToolsList.html('<div class="mcp-empty-state"><div class="skills-loading" style="display:block"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" style="animation:spin 1s linear infinite"><path d="M21 12a9 9 0 1 1-6.219-8.56"/></svg><span>' + I18n.t('common.loading') + '</span></div></div>');
        $.get('/web/settings/mcp/servers/tools?name=' + encodeURIComponent(name), function (resp) {
            if (resp.code === 200 && resp.data) {
                renderMcpTools(resp.data, name);
            } else {
                $mcpToolsList.html('<div class="mcp-empty-state"><div class="mcp-empty-title">' + escapeHtml(resp.message || I18n.t('mcp.loadToolsFailed')) + '</div></div>');
            }
        }).fail(function () {
            $mcpToolsList.html('<div class="mcp-empty-state"><div class="mcp-empty-title">' + I18n.t('mcp.loadToolsFailed') + '</div></div>');
        });
    }

    // 当前工具列表所在的 serverName
    var mcpToolsServerName = '';

    /** 更新工具栏计数和全选状态 */
    function updateMcpToolsToolbar() {
        var $toggles = $mcpToolsList.find('.mcp-tool-toggle');
        var total = $toggles.length;
        var checked = $toggles.filter(':checked').length;
        $('#mcpToolsCount').text(I18n.t('mcp.toolsEnabledPart', { n: checked, m: total }));
        $('#mcpToolsSelectAll').prop('checked', total > 0 && checked === total);
    }

    function renderMcpTools(data, name) {
        mcpToolsServerName = name;
        var connected = data.connected !== false;
        var $toolbar = $('#mcpToolsToolbar');

        if (!connected) {
            $toolbar.hide();
            $mcpToolsList.html('<div class="mcp-empty-state">'
                + '<div class="mcp-empty-icon"><svg width="48" height="48" viewBox="0 0 24 24" fill="none" stroke="var(--text-secondary)" stroke-width="1.5"><circle cx="12" cy="12" r="10"/><line x1="4.93" y1="4.93" x2="19.07" y2="19.07"/></svg></div>'
                + '<div class="mcp-empty-title">' + I18n.t('mcp.serverOffline') + '</div>'
                + '<div class="mcp-empty-desc">' + I18n.t('mcp.serverOfflineHint') + '</div></div>');
            return;
        }
        var tools = data.tools || [];
        if (tools.length === 0) {
            $toolbar.hide();
            $mcpToolsList.html('<div class="mcp-empty-state">'
                + '<div class="mcp-empty-icon"><svg width="48" height="48" viewBox="0 0 24 24" fill="none" stroke="var(--text-secondary)" stroke-width="1.5"><rect x="2" y="2" width="20" height="20" rx="3"/><path d="M7 8h10M7 12h6M7 16h8"/></svg></div>'
                + '<div class="mcp-empty-title">' + I18n.t('mcp.noTools') + '</div>'
                + '<div class="mcp-empty-desc">' + I18n.t('mcp.noToolsDesc') + '</div></div>');
            return;
        }

        // 获取已禁用的工具列表
        var disallowedTools = data.disallowedTools || [];
        var disallowedMap = {};
        disallowedTools.forEach(function (t) { disallowedMap[t] = true; });

        // 显示工具栏
        $toolbar.show();
        var checkedCount = tools.filter(function (t) { return !disallowedMap[t.name]; }).length;
        $('#mcpToolsCount').text(I18n.t('mcp.toolsEnabledPart', { n: checkedCount, m: tools.length }));
        $('#mcpToolsSelectAll').prop('checked', checkedCount === tools.length);

        var html = '';
        tools.forEach(function (tool) {
            var toolName = tool.name || '';
            var isEnabled = !disallowedMap[toolName];
            html += '<div class="settings-list-item mcp-tool-item" data-tool="' + escapeAttr(toolName) + '">'
                + '<label class="mcp-tool-checkbox" title="' + (isEnabled ? I18n.t('mcp.toolDisable') : I18n.t('mcp.toolEnable')) + '">'
                + '<input type="checkbox" ' + (isEnabled ? 'checked' : '') + ' data-tool="' + escapeAttr(toolName) + '" class="mcp-tool-toggle"/>'
                + '<span class="mcp-tool-checkmark"></span>'
                + '</label>'
                + '<div class="settings-list-icon">T</div>'
                + '<div class="settings-list-info">'
                + '<div class="settings-list-title">' + escapeHtml(toolName) + '</div>'
                + (tool.description ? '<div class="settings-list-desc">' + escapeHtml(tool.description) + '</div>' : '')
                + '</div></div>';
        });
        $mcpToolsList.html(html);
    }

    $('#mcpToolsBackBtn').on('click', function () {
        $mcpToolsView.hide();
        $('#mcpToolsToolbar').hide();
        $mcpListView.addClass('slide-back').show();
        setTimeout(function(){ $mcpListView.removeClass('slide-back'); }, 260);
    });

    // 工具开关变化 → 实时更新计数和全选状态
    $mcpToolsList.on('change', '.mcp-tool-toggle', function () {
        updateMcpToolsToolbar();
    });

    // 全选/取消全选
    $('#mcpToolsSelectAll').on('change', function () {
        var checked = this.checked;
        $mcpToolsList.find('.mcp-tool-toggle').prop('checked', checked);
        updateMcpToolsToolbar();
    });

    // 保存工具权限（提交未勾选的作为 disallowedTools）
    $('#mcpToolsSaveBtn').on('click', function () {
        if (!mcpToolsServerName) return;
        var disallowedTools = [];
        $mcpToolsList.find('.mcp-tool-toggle:not(:checked)').each(function () {
            disallowedTools.push($(this).attr('data-tool'));
        });
        var $btn = $(this);
        $btn.prop('disabled', true);
        postJson('/web/settings/mcp/servers/tools/save',
            { serverName: mcpToolsServerName, disallowedTools: disallowedTools },
            function (resp) {
                if (resp.code === 200) showToast(I18n.t('mcp.toolsSaved'));
                else showToast(I18n.t('toast.saveFailed') + ': ' + (resp.message || I18n.t('toast.unknownError')), 'error');
            },
            function () { $btn.prop('disabled', false); }
        );
    });

    // ==================== MCP 表单 ====================

    function resetMcpForm() {
        mcpEditName = null;
        mcpMarketOrigin = null;
        mcpPreparationBusy = false;
        mcpPreparedKey = null;
        $mcpSaveBtn.text(I18n.t('mcp.saveBtn'));
        $('#mcpName').val('').prop('readOnly', false).removeClass('readonly-gray');
        $('#mcpDescription, #mcpCommand, #mcpArgs, #mcpEnv, #mcpRemoteUrl, #mcpHeaders, #mcpTimeout').val('');
        $('#mcpMarketHint').hide().empty();
        setScopeValue('mcpScope', 'user');
        setScopeReadonly('mcpScope', false);
        $('#mcpProtocol').val('auto');
        setMcpType('stdio');
    }

    function fillMcpForm(server) {
        var type = server.type || 'stdio';
        setMcpType(type);
        setScopeValue('mcpScope', server.scope || 'user');
        $('#mcpDescription').val(server.description || '');
        $('#mcpProtocol').val(server.protocol || 'auto');

        if (type === 'stdio') {
            $('#mcpCommand').val(server.command || '');
            $('#mcpArgs').val((server.args || []).join('\n'));
            var envLines = [];
            if (server.env) Object.keys(server.env).forEach(function (k) { envLines.push(k + '=' + server.env[k]); });
            $('#mcpEnv').val(envLines.join('\n'));
        } else {
            $('#mcpRemoteUrl').val(server.url || '');
            var headerLines = [];
            if (server.headers) Object.keys(server.headers).forEach(function (k) { headerLines.push(k + '=' + server.headers[k]); });
            $('#mcpHeaders').val(headerLines.join('\n'));
            $('#mcpTimeout').val(server.timeout || '');
        }
    }

    /**
     * 判断行列表中是否已存在某 key 的赋值行（按 key 前缀匹配，
     * 避免已有 “Authorization=Bearer ” 这类预填值时重复追加一行）
     */
    function hasKvLine(lines, key) {
        var prefix = key + '=';
        return lines.some(function (line) { return line.indexOf(prefix) === 0; });
    }

    /**
     * 用市场草稿填充表单（连接器市场的「安装」入口：只预填，不落库）
     */
    function fillMarketDraft(draft) {
        mcpEditName = null;
        resetMcpForm();
        showMcpFormView(I18n.t('mcp.marketFormTitle'), false, true);
        $mcpSaveBtn.text(I18n.t('mcp.saveBtn'));

        // 与已配置项重名时自动追加后缀，避免保存时被重名校验拒绝
        var name = draft.name || '';
        if (name) {
            var base = name;
            var seq = 2;
            while (mcpCachedList.some(function (s) { return s.name === name; })) {
                name = base + '-' + seq;
                seq++;
            }
        }
        $('#mcpName').val(name).prop('readOnly', false).removeClass('readonly-gray');
        mcpMarketOrigin = {
            source: draft.source || '', sourceId: draft.sourceId || '', configId: draft.configId || '', name: name
        };

        var type = draft.type || 'stdio';
        if (type !== 'stdio' && type !== 'sse' && type !== 'streamable') {
            type = 'streamable';
        }
        setMcpType(type);
        setScopeValue('mcpScope', 'user');
        // 市场条目的描述转为连接器描述（用户可改）
        $('#mcpDescription').val(draft.description || '');

        var pending = draft.pendingParams || [];

        if (type === 'stdio') {
            $('#mcpCommand').val(draft.command || '');
            $('#mcpArgs').val((draft.args || []).join('\n'));

            var envLines = [];
            if (draft.env) {
                Object.keys(draft.env).forEach(function (k) { envLines.push(k + '=' + draft.env[k]); });
            }
            // 待填参数给出 KEY= 占位，用户直接补值即可（已有同名行则跳过）
            pending.forEach(function (p) {
                if (p.in === 'env' && !hasKvLine(envLines, p.name)) {
                    envLines.push(p.name + '=' + (p.valuePrefix || ''));
                }
            });
            $('#mcpEnv').val(envLines.join('\n'));
        } else {
            $('#mcpRemoteUrl').val(draft.url || '');

            var headerLines = [];
            if (draft.headers) {
                Object.keys(draft.headers).forEach(function (k) { headerLines.push(k + '=' + draft.headers[k]); });
            }
            pending.forEach(function (p) {
                if (p.in === 'header' && !hasKvLine(headerLines, p.name)) {
                    headerLines.push(p.name + '=' + (p.valuePrefix || ''));
                }
            });
            $('#mcpHeaders').val(headerLines.join('\n'));
        }

        renderMarketHint(draft);
    }

    /**
     * 渲染后端交来的可本地化提示（{key, args}），返回已转义的 HTML 文本。
     * 兼容纯字符串（老字段）与空值。
     */
    function hintText(hint) {
        if (!hint) return '';
        if (typeof hint === 'string') return escapeHtml(hint);
        if (!hint.key) return '';
        return escapeHtml(I18n.t(hint.key, hint.args || {}));
    }

    /**
     * 表单顶部来源提示：来源市场 + 需填写/可选参数 + 取值出处（可点开）
     */
    function renderMarketHint(draft) {
        var $hint = $('#mcpMarketHint');
        var parts = [];
        var sep = I18n.t('mcp.marketParamSep');

        if (draft.source) {
            parts.push('<span>' + I18n.t('mcp.marketSource', { name: escapeHtml(draft.source) }) + '</span>');
        }

        var pending = draft.pendingParams || [];

        // 必填与可选分开：广场里像 SESSIONTOKEN「用临时密钥才需要传」这类项也是空值，
        // 混进「需填写」会让人误以为是非填不可的。
        var requiredNames = [];
        var optionalNames = [];
        pending.forEach(function (p) {
            var label = escapeHtml(p.name) + (p.secret ? I18n.t('mcp.marketSecretMark') : '');
            (p.required ? requiredNames : optionalNames).push(label);
        });
        if (requiredNames.length) {
            parts.push('<span class="mcp-market-hint-req">'
                + I18n.t('mcp.marketPending', { names: requiredNames.join(sep) }) + '</span>');
        }
        if (optionalNames.length) {
            parts.push('<span class="mcp-market-hint-opt">'
                + I18n.t('mcp.marketOptional', { names: optionalNames.join(sep) }) + '</span>');
        }

        // 市场草稿的接入说明（如「另有某参数需在平台端配置」），末尾跟一个可点开的出处链接。
        // 后端只给语言包键 + 参数，文案在这里按当前语言渲染（界面上是二十多种语言，
        // 而适配器里的中文写死会让非中文用户看到中文）。
        var noteText = hintText(draft.note);
        if (noteText || draft.docUrl) {
            var noteHtml = noteText;
            if (draft.docUrl) {
                noteHtml += '<button type="button" class="mcp-market-hint-link" data-url="'
                    + escapeAttr(draft.docUrl) + '">' + escapeHtml(I18n.t('mcp.marketDocLink')) + '</button>';
            }
            parts.push('<span class="mcp-market-hint-note">' + noteHtml + '</span>');
        }

        // 每个待填参数的取值说明（去哪里取密钥、是否可留空走 OAuth、值的格式等）
        pending.forEach(function (p) {
            var desc = hintText(p.descriptionHint) || (p.description ? escapeHtml(p.description) : '');
            // 已预填了取值前缀（如 "Bearer "）的参数，补一句「直接在后面粘值」：
            // 否则用户可能把前缀删掉重填，得到一个必然 401 的裸值。
            if (p.valuePrefix) {
                var prefixTip = escapeHtml(I18n.t('mcp.marketParamPrefixed', { prefix: p.valuePrefix.trim() }));
                desc = desc ? desc + ' ' + prefixTip : prefixTip;
            }
            if (!desc) return;
            parts.push('<span class="mcp-market-hint-param"><b>' + escapeHtml(p.name) + '</b> ' + desc + '</span>');
        });

        if (parts.length) {
            $hint.html(parts.join('')).show();
        } else {
            $hint.hide().empty();
        }
    }

    /**
     * 取出大小写不敏感的同名请求头（返回用户实际写的那个 key，找不到返回 null）
     */
    function findHeaderKey(headers, name) {
        var found = null;
        Object.keys(headers || {}).forEach(function (k) {
            if (!found && k.toLowerCase() === name) found = k;
        });
        return found;
    }

    /**
     * 只填了 scheme、没有填密钥的授权头，如 "Bearer"、"Basic"（前端 trim 后丢掉了尾部空格）。
     * 这种值发出去必然 401，保存前直接拦下，避免留下一条连不上的配置。
     */
    var AUTH_SCHEME_ONLY = /^(bearer|basic|token|digest|apikey)$/i;

    /**
     * 校验 Authorization 请求头，返回错误文案（通过时返回 null）
     */
    function validateAuthHeader(headers) {
        var key = findHeaderKey(headers, 'authorization');
        if (!key) return null;
        var value = (headers[key] || '').trim();
        if (!value) return I18n.t('mcp.authHeaderEmpty', { key: key });
        if (AUTH_SCHEME_ONLY.test(value)) return I18n.t('mcp.authHeaderMissingKey', { key: key, scheme: value });
        return null;
    }

    function buildMcpBodyObj() {
        var name = $('#mcpName').val().trim();
        var type = $('#mcpAddForm .mcp-type-btn.active').attr('data-type') || 'stdio';
        if (!name) { showToast(I18n.t('mcp.nameRequired'), 'error'); return null; }
        if (!/^[a-zA-Z0-9_-]+$/.test(name)) { showToast(I18n.t('mcp.nameInvalid'), 'error'); return null; }

        // 编辑时保留原启用状态（启停由列表开关管理，编辑连接信息不应顺手把停用的服务重新打开）
        var editing = mcpEditName ? mcpCachedList.find(function (s) { return s.name === mcpEditName; }) : null;
        var enabled = editing ? editing.enabled !== false : true;
        // 描述总是发送：空串表示清除
        var bodyObj = { name: name, type: type, enabled: enabled, scope: $('#mcpScope').val() || 'user',
            description: $('#mcpDescription').val().trim(),
            // sse 只支持旧协议，按 auto 提交即可（服务端对 sse 直接用旧协议）；其它类型不选即自动协商
            protocol: type === 'sse' ? 'auto' : ($('#mcpProtocol').val() || 'auto') };

        if (type === 'stdio') {
            var command = $('#mcpCommand').val().trim();
            if (!command) { showToast(I18n.t('mcp.commandRequired'), 'error'); return null; }
            bodyObj.command = command;
            var argsText = $('#mcpArgs').val().trim();
            if (argsText) bodyObj.args = argsText.split('\n').filter(function (l) { return l.trim() !== ''; });
            var env = parseKvLines($('#mcpEnv').val().trim());
            if (Object.keys(env).length > 0) bodyObj.env = env;
        } else if (type === 'sse' || type === 'streamable') {
            var url = $('#mcpRemoteUrl').val().trim();
            if (!url) { showToast(I18n.t('mcp.urlRequired'), 'error'); return null; }
            if (!/^https?:\/\/.+/.test(url)) { showToast(I18n.t('mcp.urlInvalid'), 'error'); return null; }
            bodyObj.url = url;
            var headers = parseKvLines($('#mcpHeaders').val().trim());
            // 市场草稿会预填 "Authorization=Bearer "，用户若没补密钥，trim 后只剩 "Bearer"
            var authErr = validateAuthHeader(headers);
            if (authErr) { showToast(authErr, 'error'); return null; }
            if (Object.keys(headers).length > 0) bodyObj.headers = headers;
            var timeout = $('#mcpTimeout').val().trim();
            if (timeout) bodyObj.timeout = parseTimeout(timeout) || timeout;
        }
        return bodyObj;
    }

    function mcpEditServer(name) {
        var server = mcpCachedList.find(function (s) { return s.name === name; });
        if (!server) return;
        mcpEditName = name;
        showMcpFormView(I18n.t('mcp.editTitle'), true);
        $mcpSaveBtn.text(I18n.t('common.save'));
        $('#mcpName').val(server.name).prop('readOnly', true).addClass('readonly-gray');
        fillMcpForm(server);
    }

    function mcpCopyServer(name) {
        var server = mcpCachedList.find(function (s) { return s.name === name; });
        if (!server) return;
        mcpEditName = null;
        showMcpFormView(I18n.t('mcp.formTitle'), false);
        $mcpSaveBtn.text(I18n.t('mcp.saveBtn'));
        $('#mcpName').val(server.name + '-copy').prop('readOnly', false).removeClass('readonly-gray');
        fillMcpForm(server);
    }

    function mcpRemoveServer(name) {
        postJson('/web/settings/mcp/servers/remove', { name: name }, function (resp) {
            if (resp.code === 200) { showMcpListView(); loadMcpList(); }
            else showToast(I18n.t('mcp.deleteFailed') + ': ' + (resp.message || I18n.t('toast.unknownError')), 'error');
        });
    }

    function mcpToggleServer(name, enabled) {
        postJson('/web/settings/mcp/servers/toggle', { name: name, enabled: enabled }, function (resp) {
            if (resp.code !== 200) { showToast(I18n.t('toast.operateFailed') + ': ' + (resp.message || I18n.t('toast.unknownError')), 'error'); loadMcpList(); }
            else { loadMcpList(); }
        });
    }

    // MCP 按钮事件
    // 「添加连接器」统一进「连接器市场」二级页（入口绑定在 app-settings-mcp-market.js），
    // 空表单由市场页右上角「手动添加」调用 showAddForm() 打开。
    $('#mcpBackBtn').on('click', function () {
        if (mcpFormReturnToMarket && window.EditFormPanel) {
            window.EditFormPanel.hide(true);
            showMcpListView();
            if (window._settingsMcpMarket) window._settingsMcpMarket.show();
            return;
        }
        showMcpListView();
        resetMcpForm();
    });

    $mcpTypeBtns.on('click', function () { setMcpType($(this).attr('data-type')); });

    function withMcpPreparation(bodyObj, next) {
        if (mcpPreparationBusy) return;
        var key = JSON.stringify([bodyObj.type, bodyObj.command || '', bodyObj.args || []]);
        if (key === mcpPreparedKey) { next(); return; }
        mcpPreparationBusy = true;
        var $buttons = $('#mcpSaveBtn, #mcpCheckBtn').prop('disabled', true);
        var finish = function (ready) {
            mcpPreparationBusy = false;
            $buttons.prop('disabled', false);
            if (ready) { mcpPreparedKey = key; next(); }
        };
        if (window._settingsMcpMarket && window._settingsMcpMarket.prepareBeforeAction) {
            // 检查当前表单配置；手动添加/编辑同样可能需要本地 npm 包或 Docker 镜像。
            window._settingsMcpMarket.prepareBeforeAction(mcpMarketOrigin, bodyObj, finish);
        } else {
            finish(true);
        }
    }

    $mcpSaveBtn.on('click', function () {
        var bodyObj = buildMcpBodyObj();
        if (!bodyObj) return;
        withMcpPreparation(bodyObj, function () {
            var isEdit = !!mcpEditName;
            var url = isEdit ? '/web/settings/mcp/servers/update' : '/web/settings/mcp/servers/add';
            $mcpSaveBtn.prop('disabled', true).text(I18n.t('mcp.saving'));
            $.ajax({ url: url, method: 'POST', data: JSON.stringify(bodyObj), contentType: 'application/json', dataType: 'json' })
                .done(function (resp) {
                    if (resp.code === 200) { showToast(isEdit ? I18n.t('mcp.updated') : I18n.t('mcp.added')); loadMcpList(); showMcpListView(); resetMcpForm(); }
                    else showToast((isEdit ? I18n.t('mcp.updateFailed') : I18n.t('mcp.addFailed')) + ': ' + (resp.message || I18n.t('toast.unknownError')), 'error');
                })
                .fail(function () { showToast(I18n.t('toast.networkError'), 'error'); })
                .always(function () { $mcpSaveBtn.prop('disabled', false).text(I18n.t('common.save')); });
        });
    });

    // MCP 表单 - 删除按钮
    $('#mcpFormDeleteBtn').on('click', function () {
        var name = mcpEditName;
        if (!name) return;
        layer.confirm(I18n.t('mcp.deleteConfirm', { name: name }), { title: I18n.t('mcp.deleteConfirmTitle'), btn: [I18n.t('common.delete'), I18n.t('common.cancel')], icon: 3, offset: '120px' }, function(index) {
            layer.close(index);
            mcpRemoveServer(name);
        });
    });


    // MCP 检测连接：市场草稿先检查本地依赖，缺失时确认下载，再继续检测。
    $('#mcpCheckBtn').on('click', function () {
        var bodyObj = buildMcpBodyObj();
        if (!bodyObj) return;
        withMcpPreparation(bodyObj, function () {
            var $btn = $('#mcpCheckBtn');
            var btnOriginal = $btn.html();
            $btn.prop('disabled', true).html('<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" style="animation:spin 1s linear infinite"><path d="M21 12a9 9 0 1 1-6.219-8.56"/></svg> ' + I18n.t('mcp.testing'));
            $mcpCheckResult.hide();

            $.ajax({ url: '/web/settings/mcp/servers/check', method: 'POST', data: JSON.stringify(bodyObj), contentType: 'application/json', dataType: 'json', timeout: 90000 })
                .done(function (resp) {
                    var ok = resp.code === 200;
                    var svg = ok
                        ? '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="#22c55e" stroke-width="2"><path d="M22 11.08V12a10 10 0 1 1-5.93-9.14"/><polyline points="22 4 12 14.01 9 11.01"/></svg> '
                        : '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="#ef4444" stroke-width="2"><circle cx="12" cy="12" r="10"/><line x1="15" y1="9" x2="9" y2="15"/><line x1="9" y1="9" x2="15" y2="15"/></svg> ';
                    $mcpCheckResult.attr('class', 'mcp-check-result ' + (ok ? 'success' : 'error'))
                        .html(svg + escapeHtml(resp.message || (ok ? I18n.t('mcp.testOk') : I18n.t('mcp.testFail')))).css('display', 'flex');
                })
                .fail(function (jqXHR, textStatus) {
                    var msg = textStatus === 'timeout' ? I18n.t('mcp.testTimeout') : I18n.t('toast.networkErrorRetry');
                    $mcpCheckResult.attr('class', 'mcp-check-result error').html(msg).css('display', 'flex');
                })
                .always(function () { $btn.prop('disabled', false).html(btnOriginal); });
        });
    });

    // ==================== MCP 导入（增强版） ====================
    
    // 导入状态跟踪，用于回滚
    var lastImportSession = null;
    var importPreviewDialog = null;
    
    /**
     * 统一解析 timeout 值，兼容多种格式
     * 支持: 30, "30", "30s", "30S", "PT30S" (ISO-8601)
     * @param {*} val - timeout 原始值
     * @returns {string|null} ISO-8601 格式的 duration 字符串，如 "PT30S"
     */
    function parseTimeout(val) {
        if (val === undefined || val === null || val === '') return null;
        if (typeof val === 'number') {
            return 'PT' + val + 'S';
        }
        var str = String(val).trim().toUpperCase();
        // 已经是 ISO-8601 格式
        if (/^PT\d+(\.\d+)?[SMHD]$/.test(str)) {
            return str;
        }
        // 纯数字字符串
        if (/^\d+$/.test(str)) {
            return 'PT' + str + 'S';
        }
        // 数字 + s/m/h/d 后缀
        var match = str.match(/^(\d+(\.\d+)?)\s*([SMHD])?$/);
        if (match) {
            var num = match[1];
            var unit = match[3] || 'S';
            return 'PT' + num + unit;
        }
        // 无法识别，原样返回（后端可能会报错）
        return str;
    }
    
    /**
     * 创建导入预览对话框（适配后端返回的结构化数据）
     * @param {{format:string, servers:Array}} data - 后端返回的解析结果
     * @param {Function} onConfirm - 确认回调，接收选中的服务器名列表
     */
    function showImportPreview(data, onConfirm) {
        var servers = data.servers || [];
        if (servers.length === 0) {
            showToast(I18n.t('mcp.noValidConfig'), 'error');
            return;
        }
        
        // 构建各服务器的预览信息
        var previewItems = '';
        servers.forEach(function(srv) {
            var name = srv.name || '';
            var typeLabel = srv.type || 'stdio';
            var detail = srv.detail || '';
            
            var exists = mcpCachedList.some(function(s) { return s.name === name; });
            var statusBadge = exists
                ? '<span class="import-preview-badge badge-exists" title="' + I18n.t('mcp.existsSameNameTitle') + '">' + I18n.t('mcp.reasonExists') + '</span>'
                : '<span class="import-preview-badge badge-new">' + I18n.t('mcp.newImport') + '</span>';
            var disabled = exists ? ' disabled' : '';
            
            var errorBadge = srv.error
                ? '<span class="import-preview-badge badge-error" title="' + escapeAttr(srv.error) + '">' + I18n.t('mcp.formatError') + '</span>'
                : '';
            
            previewItems += '<div class="import-preview-item">'
                + '<label class="import-preview-checkbox' + disabled + '">'
                + '<input type="checkbox" class="import-server-checkbox" value="' + escapeAttr(name) + '"'
                + (exists || srv.error ? '' : ' checked') + disabled + '/>'
                + '<span class="mcp-tool-checkmark"></span>'
                + '</label>'
                + '<div class="import-preview-info">'
                + '<div class="import-preview-name">' + escapeHtml(name) + ' <span class="settings-inline-tag">[' + escapeHtml(typeLabel) + ']</span>' + statusBadge + errorBadge + '</div>'
                + '<div class="import-preview-detail">' + escapeHtml(detail || srv.error || '') + '</div>'
                + '</div></div>';
        });
        
        // 检测来源格式标签
        var formatLabel = data.format || I18n.t('mcp.autoDetect');
        var formatTag = '<span class="import-format-tag">' + escapeHtml(formatLabel) + '</span>';
        
        var dialogHtml = '<div class="import-overlay" id="importPreviewOverlay">'
            + '<div class="import-dialog">'
            + '<div class="import-dialog-header">'
            + '<span class="import-dialog-title">' + I18n.t('mcp.importDialogTitle') + '</span>'
            + '<button class="import-dialog-close" id="importPreviewClose">&times;</button>'
            + '</div>'
            + '<div class="import-dialog-body">'
            + '<div class="import-summary">'
            + I18n.t('mcp.importDetected', { n: servers.length }) + ' ' + formatTag
            + '</div>'
            + '<div class="import-preview-list">' + previewItems + '</div>'
            + '</div>'
            + '<div class="import-dialog-footer">'
            + '<button class="btn-secondary" id="importPreviewCancel">' + I18n.t('common.cancel') + '</button>'
            + '<button class="btn-primary" id="importPreviewConfirm">' + I18n.t('mcp.importSelected', { n: '<span id="importSelectedCount">' + servers.filter(function(s){return !mcpCachedList.some(function(c){return c.name===s.name;}) && !s.error;}).length + '</span>' }) + '</button>'
            + '</div>'
            + '</div>'
            + '</div>';
        
        // 添加对话框到页面
        $('body').append(dialogHtml);
        
        var $overlay = $('#importPreviewOverlay');
        var $checks = $overlay.find('.import-server-checkbox');
        
        function updateCount() {
            var count = $checks.filter(':checked').length;
            $('#importSelectedCount').text(count);
        }
        
        $checks.on('change', updateCount);
        
        $('#importPreviewConfirm').on('click', function() {
            var selected = [];
            $checks.filter(':checked').each(function() {
                selected.push($(this).val());
            });
            $overlay.remove();
            if (selected.length > 0) {
                onConfirm(selected);
            } else {
                showToast(I18n.t('mcp.noneSelected'), 'info');
            }
        });
        
        $('#importPreviewCancel, #importPreviewClose').on('click', function() {
            $overlay.remove();
        });
        
        // 点击遮罩层关闭
        $overlay.on('click', function(e) {
            if (e.target === this) $overlay.remove();
        });
    }
    
    /**
     * 创建导入进度对话框
     */
    function createProgressDialog() {
        var html = '<div class="import-overlay" id="importProgressOverlay">'
            + '<div class="import-dialog import-dialog-progress">'
            + '<div class="import-dialog-header">'
            + '<span class="import-dialog-title">' + I18n.t('mcp.importing') + '</span>'
            + '</div>'
            + '<div class="import-dialog-body">'
            + '<div class="import-progress-bar-wrap">'
            + '<div class="import-progress-fill" id="importProgressFill" style="width:0%"></div>'
            + '</div>'
            + '<div class="import-progress-status" id="importProgressStatus">' + I18n.t('mcp.preparing') + '</div>'
            + '<div class="import-progress-log" id="importProgressLog"></div>'
            + '</div>'
            + '</div>'
            + '</div>';
        $('body').append(html);
    }
    
    function updateProgress(current, total, statusText) {
        var pct = Math.round((current / total) * 100);
        $('#importProgressFill').css('width', pct + '%');
        $('#importProgressStatus').text(pct + '% - ' + statusText);
    }
    
    function appendProgressLog(text, isError) {
        var $log = $('#importProgressLog');
        var cls = isError ? ' class="import-log-error"' : '';
        $log.append('<div' + cls + '>' + escapeHtml(text) + '</div>');
        $log.scrollTop($log[0].scrollHeight);
    }
    
    /**
     * 导入完成后创建结果对话框（含回滚支持）
     */
    function showImportResult(result) {
        $('#importProgressOverlay').remove();
        
        var hasImported = result.imported.length > 0;
        var hasSkipped = result.skipped.length > 0;
        var hasErrors = result.errors.length > 0;
        
        var importedHtml = '';
        if (hasImported) {
            importedHtml = '<div class="import-result-section">'
                + '<div class="import-result-title success">✓ ' + I18n.t('mcp.importSuccess', { n: result.imported.length }) + '</div>'
                + '<div class="import-result-items">';
            result.imported.forEach(function(name) {
                importedHtml += '<div class="import-result-item imported-item" data-name="' + escapeAttr(name) + '">'
                    + '<span class="import-result-name">' + escapeHtml(name) + '</span>'
                    + '</div>';
            });
            importedHtml += '</div></div>';
        }
        
        var skippedHtml = '';
        if (hasSkipped) {
            skippedHtml = '<div class="import-result-section">'
                + '<div class="import-result-title skipped">→ ' + I18n.t('mcp.importSkipped', { n: result.skipped.length }) + '</div>'
                + '<div class="import-result-items">';
            result.skipped.forEach(function(item) {
                skippedHtml += '<div class="import-result-item skipped-item">'
                    + '<span class="import-result-name">' + escapeHtml(item.name) + '</span>'
                    + '<span class="import-result-reason">' + escapeHtml(item.reason || I18n.t('mcp.reasonExists')) + '</span>'
                    + '</div>';
            });
            skippedHtml += '</div></div>';
        }
        
        var errorsHtml = '';
        if (hasErrors) {
            errorsHtml = '<div class="import-result-section">'
                + '<div class="import-result-title error">✗ ' + I18n.t('mcp.importFailedCount', { n: result.errors.length }) + '</div>'
                + '<div class="import-result-items">';
            result.errors.forEach(function(item) {
                errorsHtml += '<div class="import-result-item error-item">'
                    + '<span class="import-result-name">' + escapeHtml(item.name) + '</span>'
                    + '<span class="import-result-reason">' + escapeHtml(item.reason || I18n.t('mcp.reasonUnknown')) + '</span>'
                    + '</div>';
            });
            errorsHtml += '</div></div>';
        }
        
        var rollbackBtn = hasImported
            ? '<button class="btn-secondary" id="importRollbackBtn">' + I18n.t('mcp.undoImport') + '</button>'
            : '';
        
        var dialogHtml = '<div class="import-overlay" id="importResultOverlay">'
            + '<div class="import-dialog import-dialog-result">'
            + '<div class="import-dialog-header">'
            + '<span class="import-dialog-title">' + I18n.t('mcp.importDone') + '</span>'
            + '<button class="import-dialog-close" id="importResultClose">&times;</button>'
            + '</div>'
            + '<div class="import-dialog-body">'
            + importedHtml + skippedHtml + errorsHtml
            + '<div class="import-result-summary">' + I18n.t('mcp.importSummary', { total: result.total, ok: result.imported.length, skip: result.skipped.length, fail: result.errors.length }) + '</div>'
            + '</div>'
            + '<div class="import-dialog-footer">'
            + rollbackBtn
            + '<button class="btn-primary" id="importResultDone">' + I18n.t('mcp.doneBtn') + '</button>'
            + '</div>'
            + '</div>'
            + '</div>';
        
        $('body').append(dialogHtml);
        
        var $overlay = $('#importResultOverlay');
        
        $('#importResultClose, #importResultDone').on('click', function() {
            $overlay.remove();
            loadMcpList();
        });
        
        // 回滚逻辑
        if (hasImported) {
            $('#importRollbackBtn').on('click', function() {
                var $btn = $(this);
                layer.confirm(I18n.t('mcp.undoConfirm', { n: result.imported.length }), { title: I18n.t('mcp.undoConfirmTitle'), btn: [I18n.t('mcp.undoBtn'), I18n.t('common.cancel')], icon: 3, offset: '120px' }, function(index) {
                    layer.close(index);
                    $btn.prop('disabled', true).text(I18n.t('mcp.undoing'));
                    rollbackImport(result.imported, function(successCount) {
                        $overlay.remove();
                        loadMcpList();
                        showToast(I18n.t('mcp.undoDone', { n: successCount }), 'info');
                    });
                });
            });
        }
        
        $overlay.on('click', function(e) {
            if (e.target === this) {
                $overlay.remove();
                loadMcpList();
            }
        });
    }
    
    /**
     * 回滚导入：逐个删除刚导入的服务器
     */
    function rollbackImport(names, callback) {
        var completed = 0;
        var successCount = 0;
        
        function delNext(idx) {
            if (idx >= names.length) {
                callback(successCount);
                return;
            }
            $.ajax({
                url: '/web/settings/mcp/servers/remove',
                method: 'POST',
                data: JSON.stringify({ name: names[idx] }),
                contentType: 'application/json',
                dataType: 'json',
                success: function(resp) {
                    if (resp.code === 200) successCount++;
                },
                complete: function() {
                    delNext(idx + 1);
                }
            });
        }
        delNext(0);
    }
    
    // ==================== 入口事件绑定 ====================
    
    // 导入按钮 - 切换下拉菜单
    $('#mcpImportBtn').on('click', function (e) {
        e.stopPropagation();
        $('#mcpImportMenu').toggleClass('show');
    });
    
    // 点击页面其他区域关闭下拉菜单
    $(document).on('click', function () {
        $('#mcpImportMenu').removeClass('show');
    });

    // 市场提示里的出处链接（详情页/项目文档）：交给系统浏览器打开
    $(document).on('click', '.mcp-market-hint-link', function (e) {
        e.stopPropagation();
        var url = $(this).attr('data-url');
        // 链接来自外部市场数据，只打开 http(s)
        if (url && /^https?:\/\//i.test(url)) window.open(url, '_blank', 'noopener');
    });
    
    // 下拉菜单项点击事件
    $('#mcpImportMenu').on('click', '.mcp-import-menu-item', function (e) {
        e.stopPropagation();
        $('#mcpImportMenu').removeClass('show');
        var action = $(this).attr('data-action');
        if (action === 'file') {
            $('#mcpImportFileInput').trigger('click');
        } else if (action === 'string') {
            showImportStringDialog();
        }
    });
    
    /**
     * 显示导入 JSON 字符串对话框
     */
    function showImportStringDialog() {
        var dialogHtml = '<div class="import-overlay" id="importStringOverlay">'
            + '<div class="import-dialog">'
            + '<div class="import-dialog-header">'
            + '<span class="import-dialog-title">' + I18n.t('mcp.jsonDialogTitle') + '</span>'
            + '<button class="import-dialog-close" id="importStringClose">&times;</button>'
            + '</div>'
            + '<div class="import-dialog-body">'
            + '<div class="import-summary">' + I18n.t('mcp.jsonHint') + '</div>'
            + '<div style="font-size:12px;color:var(--text-tertiary);margin-bottom:12px;line-height:1.8;">'
            + I18n.t('mcp.jsonFormatHint')
            + '</div>'
            + '<textarea class="import-string-textarea" id="importStringInput" placeholder="' + I18n.t('mcp.jsonPlaceholder') + '" spellcheck="false"></textarea>'
            + '<div class="import-string-hint">' + I18n.t('mcp.jsonParseHint') + '</div>'
            + '</div>'
            + '<div class="import-dialog-footer">'
            + '<button class="btn-secondary" id="importStringCancel">' + I18n.t('common.cancel') + '</button>'
            + '<button class="btn-primary" id="importStringConfirm">' + I18n.t('mcp.parseBtn') + '</button>'
            + '</div>'
            + '</div>'
            + '</div>';
        
        $('body').append(dialogHtml);
        
        var $overlay = $('#importStringOverlay');
        
        // 关闭事件
        $('#importStringClose, #importStringCancel').on('click', function () {
            $overlay.remove();
        });
        
        // 确认 - 直接 POST JSON 字符串到后端解析接口
        $('#importStringConfirm').on('click', function () {
            var jsonStr = $('#importStringInput').val().trim();
            if (!jsonStr) {
                showToast(I18n.t('mcp.jsonEmpty'), 'error');
                return;
            }
            
            // 基本验证
            try {
                JSON.parse(jsonStr);
            } catch (e) {
                showToast(I18n.t('mcp.jsonInvalid'), 'error');
                return;
            }
            
            // 关闭字符串对话框
            $overlay.remove();
            
            // 直接 POST JSON 字符串到后端解析接口（复用文件导入的同一套解析逻辑）
            $('#mcpImportBtn').prop('disabled', true).html('<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" style="animation:spin 1s linear infinite"><path d="M21 12a9 9 0 1 1-6.219-8.56"/></svg> ' + I18n.t('mcp.parsing'));
            
            $.ajax({
                url: '/web/settings/mcp/import/parse/string',
                method: 'POST',
                data: jsonStr,
                contentType: 'application/json',
                dataType: 'json',
                success: function(resp) {
                    if (resp.code === 200 && resp.data && resp.data.servers) {
                        showImportPreview(resp.data, function(selectedNames) {
                            executeImport(selectedNames, resp.data.servers);
                        });
                    } else {
                        showToast(I18n.t('mcp.parseFailed') + ': ' + (resp.message || I18n.t('toast.unknownError')), 'error');
                    }
                },
                error: function() {
                    showToast(I18n.t('mcp.parseFailedRetry'), 'error');
                },
                complete: function() {
                    $('#mcpImportBtn').prop('disabled', false).html('<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><polyline points="17 8 12 3 7 8"/><line x1="12" y1="3" x2="12" y2="15"/></svg> ' + I18n.t('mcp.importBtn'));
                }
            });
        });
        
        // 点击遮罩关闭
        $overlay.on('click', function (e) {
            if (e.target === this) $overlay.remove();
        });
        
        // 自动聚焦
        setTimeout(function () { $('#importStringInput').focus(); }, 100);
    }
    
    /**
     * 文件选择变化事件 — 将文件上传到后端解析
     * 后端使用 ONode 解析，检测格式后返回结构化数据
     */
    $('#mcpImportFileInput').on('change', function (e) {
        var file = e.target.files[0];
        if (!file) return;
        
        var formData = new FormData();
        formData.append('file', file);
        
        // 上传到后端解析
        $('#mcpImportBtn').prop('disabled', true).html('<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" style="animation:spin 1s linear infinite"><path d="M21 12a9 9 0 1 1-6.219-8.56"/></svg> ' + I18n.t('mcp.parsing'));
        
        $.ajax({
            url: '/web/settings/mcp/import/parse',
            method: 'POST',
            data: formData,
            contentType: false,
            processData: false,
            dataType: 'json',
            success: function(resp) {
                if (resp.code === 200 && resp.data && resp.data.servers) {
                    // 显示预览对话框，传入后端返回的结构化数据
                    showImportPreview(resp.data, function(selectedNames) {
                        executeImport(selectedNames, resp.data.servers);
                    });
                } else {
                    showToast(I18n.t('mcp.parseFailed') + ': ' + (resp.message || I18n.t('toast.unknownError')), 'error');
                }
            },
            error: function() {
                showToast(I18n.t('mcp.uploadParseFailed'), 'error');
            },
            complete: function() {
                $('#mcpImportBtn').prop('disabled', false).html('<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><polyline points="17 8 12 3 7 8"/><line x1="12" y1="3" x2="12" y2="15"/></svg> ' + I18n.t('mcp.importBtn'));
            }
        });
        
        // 重置文件输入，允许再次选择同一文件
        e.target.value = '';
    });
    
    
    /**
     * 执行导入（含进度反馈）
     * @param {string[]} names - 要导入的服务器名称列表
     * @param {Array} servers - 后端返回的结构化服务器数据数组
     */
    function executeImport(names, servers) {
        var result = {
            total: names.length,
            imported: [],
            skipped: [],
            errors: []
        };
        
        // 构建名称 -> 服务器配置的快速查找表
        var serverMap = {};
        servers.forEach(function(s) {
            serverMap[s.name] = s;
        });
        
        createProgressDialog();
        appendProgressLog(I18n.t('mcp.startImport', { n: names.length }));
        
        function processNext(index) {
            if (index >= names.length) {
                // 完成
                appendProgressLog(I18n.t('mcp.importCompleted'));
                lastImportSession = result;
                showImportResult(result);
                return;
            }
            
            var name = names[index];
            var serverConfig = serverMap[name];
            
            updateProgress(index + 1, names.length, I18n.t('mcp.importProgress', { i: index + 1, n: names.length, name: name }));
            
            // 检查是否已存在同名服务器
            var exists = mcpCachedList.some(function(s) { return s.name === name; });
            if (exists) {
                result.skipped.push({ name: name, reason: I18n.t('mcp.existsSameName') });
                appendProgressLog('✖ ' + name + ': ' + I18n.t('mcp.skippedExists'), false);
                processNext(index + 1);
                return;
            }
            
            // 检查是否有格式错误
            if (serverConfig.error) {
                result.errors.push({ name: name, reason: serverConfig.error });
                appendProgressLog('✗ ' + name + ': ' + serverConfig.error, true);
                processNext(index + 1);
                return;
            }
            
            // 后端返回的数据已包含 add 所需的全部字段（name/type/enabled/scope + 类型相关参数），
            // 直接作为请求体使用，仅需将 timeout 转为 ISO-8601 格式并排除仅用于展示的字段
            var mcpBody = Object.assign({}, serverConfig);
            delete mcpBody.detail;
            delete mcpBody.error;
            if (mcpBody.timeout !== undefined && mcpBody.timeout !== null && mcpBody.timeout !== '') {
                mcpBody.timeout = parseTimeout(mcpBody.timeout);
            } else {
                delete mcpBody.timeout;
            }
            if (!mcpBody.name || !mcpBody.type) {
                result.errors.push({ name: name, reason: I18n.t('mcp.configIncomplete') });
                appendProgressLog('✗ ' + name + ': ' + I18n.t('mcp.configIncomplete'), true);
                processNext(index + 1);
                return;
            }

            // 导入的配置里 Authorization 若只有 scheme（如 "Bearer"）同样拦下，与表单保存同口径
            if (mcpBody.type === 'sse' || mcpBody.type === 'streamable') {
                var importAuthErr = validateAuthHeader(mcpBody.headers || {});
                if (importAuthErr) {
                    result.errors.push({ name: name, reason: importAuthErr });
                    appendProgressLog('✗ ' + name + ': ' + importAuthErr, true);
                    processNext(index + 1);
                    return;
                }
            }
            
            // 调用保存 API
            appendProgressLog('→ ' + name + ': ' + I18n.t('mcp.importing'));
            $.ajax({
                url: '/web/settings/mcp/servers/add',
                method: 'POST',
                data: JSON.stringify(mcpBody),
                contentType: 'application/json',
                dataType: 'json',
                success: function(resp) {
                    if (resp.code === 200) {
                        result.imported.push(name);
                        appendProgressLog('✓ ' + name + ': ' + I18n.t('mcp.importedOne'));
                    } else {
                        result.errors.push({ name: name, reason: resp.message || I18n.t('mcp.importFailedOne') });
                        appendProgressLog('✗ ' + name + ': ' + (resp.message || I18n.t('mcp.importFailedOne')), true);
                    }
                    processNext(index + 1);
                },
                error: function(jqXHR, textStatus) {
                    result.errors.push({ name: name, reason: I18n.t('toast.networkError') + ': ' + textStatus });
                    appendProgressLog('✗ ' + name + ': ' + I18n.t('toast.networkError'), true);
                    processNext(index + 1);
                }
            });
        }
        
        processNext(0);
    }
    
    
    window._settingsMcp = {
        load: loadMcpList,
        reset: resetMcpForm,
        showList: showMcpListView,
        /** 打开空白的「添加连接器」表单（市场页「手动添加」调用） */
        showAddForm: function () { resetMcpForm(); showMcpFormView(I18n.t('mcp.formTitle'), false, true); },
        /** 用市场草稿打开添加表单（由 app-settings-mcp-market.js 调用） */
        showDraft: fillMarketDraft
    };
})();
