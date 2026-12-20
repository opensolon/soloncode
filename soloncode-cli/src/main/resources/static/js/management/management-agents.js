/**
 * management-agents.js — 智能体定义管理
 */
(function () {
    'use strict';

    var core = window._settingsCore;
    var escapeHtml = core.escapeHtml;
    var escapeAttr = core.escapeAttr;
    var postJson = core.postJson;
    var showToast = core.showToast;
    var setScopeValue = core.setScopeValue;
    var setScopeReadonly = core.setScopeReadonly;

    // 与“设置 / 工具权限”基本一致，但有意不含 task：
    // 子代理不能再委派（只允许一层），给智能体可选 task 会误导。
    // task 只能在全局「设置 / 工具权限」里关掉整个子代理委派。
    var TOOLS_COLUMNS = [
        [
            { id: 'bash', name: 'bash', get desc() { return I18n.t('agents.tool.bash'); } },
            { id: 'read', name: 'read', get desc() { return I18n.t('agents.tool.read'); } },
            { id: 'write', name: 'write', get desc() { return I18n.t('agents.tool.write'); } },
            { id: 'edit', name: 'edit', get desc() { return I18n.t('agents.tool.edit'); } },
            { id: 'rm', name: 'rm', get desc() { return I18n.t('agents.tool.rm'); } },
            { id: 'grep', name: 'grep', get desc() { return I18n.t('agents.tool.grep'); } },
            { id: 'glob', name: 'glob', get desc() { return I18n.t('agents.tool.glob'); } },
            { id: 'ls', name: 'ls', get desc() { return I18n.t('agents.tool.ls'); } }
        ],
        [
            { id: 'codesearch', name: 'codesearch', get desc() { return I18n.t('agents.tool.codesearch'); } },
            { id: 'websearch', name: 'websearch', get desc() { return I18n.t('agents.tool.websearch'); } },
            { id: 'webfetch', name: 'webfetch', get desc() { return I18n.t('agents.tool.webfetch'); } },
            { id: 'mcp', name: 'mcp', get desc() { return I18n.t('agents.tool.mcp'); } }
        ],
        [
            { id: 'todo', name: 'todo', get desc() { return I18n.t('agents.tool.todo'); } },
            // 这里没有 task：子代理不能再委派（只允许一层），给智能体可选 task 会误导。
            // 整个子代理委派只能在全局「设置 / 工具权限」里关。
            { id: 'skill', name: 'skill', get desc() { return I18n.t('agents.tool.skill'); } }
        ]
    ];

    var $list = $('#agentsList');
    var $listView = $('#agentsListView');
    var $formView = $('#agentsFormView');
    var $saveBtn = $('#agentsSaveBtn');
    var editName = null;
    var editScope = null;
    var builtinSource = false;
    var sourceName = null;
    var sourceScope = null;
    var selectedTools = [];
    var modelOptions = null;
    var currentModelValue = '';

    // ---- 声明的技能 / 连接器（front matter 的 skills / mcpServers）----
    // field 对齐 chat-capabilities.js 的口径：skills / mcps；保存时 mcps 对应接口字段 mcpServers。
    // known=false：详情没带回该字段（如无法解析的定义），用户也没动过——保存时不传，后端保留原值。
    var CAP_FIELDS = {
        skills: { selector: '#agentsSkillsSelector', chips: '#agentsSkillsChips', bodyKey: 'skills', tool: 'skill' },
        mcps: { selector: '#agentsMcpsSelector', chips: '#agentsMcpsChips', bodyKey: 'mcpServers', tool: 'mcp' }
    };
    var capState = { skills: { values: [], known: true }, mcps: { values: [], known: true } };
    var capOptions = null;

    function capItems(field) {
        if (!capOptions || !window.Capabilities) return null;
        return window.Capabilities.normalize(field, capOptions);
    }

    function capAvailableMap(field) {
        var items = capItems(field);
        if (!items) return null;
        var map = {};
        items.forEach(function (it) { map[it.value] = it; });
        return map;
    }

    function renderCap(field) {
        var cfg = CAP_FIELDS[field];
        var $root = $(cfg.selector);
        if (!$root.length) return;
        var values = capState[field].values;
        var available = capAvailableMap(field);

        // 触发器：空 = 不限制；有选择 = 「技能 3」（与输入框工具栏同口径）
        var $name = $root.find('.model-selector-current .model-name');
        if (values.length) {
            $name.removeAttr('data-i18n').text(window.Capabilities ? window.Capabilities.label(field, values.length) : String(values.length));
            $root.find('.model-selector-current').attr('title', values.join('\n'));
        } else {
            $name.attr('data-i18n', 'agents.selectionNone').text(I18n.t('agents.selectionNone'));
            $root.find('.model-selector-current').removeAttr('title');
        }
        $root.toggleClass('has-selection', values.length > 0);

        // 下拉：条目标记与工具栏、自动任务共用 Capabilities.itemsHtml
        var $search = $root.find('.model-search-input');
        if (window.Capabilities) $search.attr('placeholder', window.Capabilities.searchPlaceholder(field));
        var items = capItems(field);
        if (items && window.Capabilities) {
            $root.find('.model-dropdown-items').html(window.Capabilities.itemsHtml(items, values, $search.val()));
        } else {
            $root.find('.model-dropdown-items').html('<div class="model-empty-state"><div class="model-empty-desc">' + escapeHtml(I18n.t('common.loading')) + '</div></div>');
        }
        $root.find('.cap-clear').text(I18n.t('agents.selectionNone')).prop('disabled', values.length === 0);

        // 已选标签：失效项保留并划线，只有用户主动移除才删，避免一打开表单就悄悄丢配置
        var chips = '';
        values.forEach(function (value) {
            var invalid = available && !available[value];
            var label = field === 'skills' && window.Capabilities ? window.Capabilities.shortName(value) : value;
            var title = invalid ? value + '\n' + I18n.t('agents.selectionInvalidTitle') : value;
            chips += '<span class="agents-cap-chip' + (invalid ? ' invalid' : '') + '" title="' + escapeAttr(title) + '">'
                + '<span class="agents-cap-chip-text">' + escapeHtml(label) + '</span>'
                + (invalid ? '<span class="agents-cap-chip-flag">' + escapeHtml(I18n.t('agents.selectionInvalid')) + '</span>' : '')
                + '<button type="button" class="agents-cap-chip-remove" data-value="' + escapeAttr(value) + '" title="' + escapeAttr(I18n.t('agents.removeSelection')) + '" aria-label="' + escapeAttr(I18n.t('agents.removeSelection')) + '">'
                + '<svg width="10" height="10" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round"><line x1="18" y1="6" x2="6" y2="18"/><line x1="6" y1="6" x2="18" y2="18"/></svg>'
                + '</button></span>';
        });
        $(cfg.chips).html(chips);
    }

    function renderCaps() {
        renderCap('skills');
        renderCap('mcps');
    }

    function setCapValues(field, values, known) {
        var list = [];
        (values || []).forEach(function (v) {
            var s = String(v == null ? '' : v).trim();
            if (s && list.indexOf(s) < 0) list.push(s);
        });
        capState[field] = { values: list, known: known !== false };
        renderCap(field);
    }

    /** @param refresh 打开表单时重新拉取：技能 / 连接器可能刚在别的页签装好或停用 */
    function loadCapOptions(refresh) {
        if (refresh) capOptions = null;
        if (capOptions) { renderCaps(); return; }
        $.get('/web/chat/skills/options', function (resp) {
            capOptions = (resp && resp.data) || {};
            renderCaps();
        }).fail(function () {
            capOptions = {};
            renderCaps();
        });
    }

    function toggleCapValue(field, value) {
        var values = capState[field].values.slice();
        var index = values.indexOf(value);
        if (index >= 0) values.splice(index, 1);
        else values.push(value);
        setCapValues(field, values, true);
    }

    function initCapSelectors() {
        Object.keys(CAP_FIELDS).forEach(function (field) {
            var $root = $(CAP_FIELDS[field].selector);
            if (!$root.length) return;
            var $current = $root.find('.model-selector-current');

            $current.on('click keydown', function (e) {
                if (e.type === 'keydown' && e.key !== 'Enter' && e.key !== ' ') return;
                e.preventDefault();
                e.stopPropagation();
                var opening = !$root.hasClass('open');
                $('.model-selector.open').removeClass('open');
                $root.toggleClass('open', opening);
                if (opening) {
                    $root.find('.model-search-input').val('');
                    loadCapOptions();
                    requestAnimationFrame(function () { $root.find('.model-search-input').focus(); });
                }
            });
            $root.on('click', '.model-dropdown', function (e) { e.stopPropagation(); });
            $root.on('click', '.cap-item', function () {
                toggleCapValue(field, $(this).attr('data-value'));
            });
            $root.on('click', '.cap-clear', function () {
                setCapValues(field, [], true);
            });
            $root.on('input', '.model-search-input', function () { renderCap(field); });
            $(CAP_FIELDS[field].chips).on('click', '.agents-cap-chip-remove', function (e) {
                e.stopPropagation();
                var value = $(this).attr('data-value');
                setCapValues(field, capState[field].values.filter(function (v) { return v !== value; }), true);
            });
        });
        $(document).on('click', function (e) {
            if ($(e.target).closest('.agents-cap-selector').length) return;
            $('.agents-cap-selector').removeClass('open');
        });
        document.addEventListener('i18n:switched', renderCaps);
    }

    /**
     * 声明生效前提是工具权限里有 skill / mcp（引擎 AgentSelections.hasTool）。
     * 用户选了技能却没勾 skill 时意图明确：自动补上并提示，而不是报错让人再点一次。
     */
    function ensureCapTools() {
        var added = [];
        Object.keys(CAP_FIELDS).forEach(function (field) {
            var tool = CAP_FIELDS[field].tool;
            if (capState[field].values.length && selectedTools.indexOf(tool) < 0) {
                selectedTools.push(tool);
                added.push(tool);
            }
        });
        if (added.length) {
            renderToolsSelector();
            updateToolsSummary();
        }
        return added;
    }

    // 同步触发器文案：留空显示“跟随对话”，否则显示模型短名（不带供应商前缀）。
    function modelDisplayOf(value) {
        if (!value) return '';
        var list = modelOptions || [];
        for (var i = 0; i < list.length; i++) {
            var it = list[i] || {};
            if ((it.name || it.model) === value) return window.modelDisplayName(it) || value;
        }
        return value;
    }

    function renderModelTrigger() {
        var $name = $('#agentsModelName');
        if (currentModelValue) {
            $name.text(modelDisplayOf(currentModelValue)).removeAttr('data-i18n');
            $('#agentsModelCurrent').attr('title', currentModelValue);
        } else {
            $name.text(I18n.t('agents.modelFollowDefault')).attr('data-i18n', 'agents.modelFollowDefault');
            $('#agentsModelCurrent').removeAttr('title');
        }
    }

    // 渲染下拉项：首项“跟随对话”（空值）+ 已配置模型列表；保留当前选中值即使不在列表内。
    // 条目与输入面板、自动任务统一：model / provider [standard]，按 model 排序。
    // 数据源 /web/settings/llm/models 同时供设置页模型列表使用（按 name 排），故在此处前端重排。
    function renderModelDropdown(list) {
        var seen = {};
        var html = '<div class="model-dropdown-item' + (currentModelValue ? '' : ' active') + '" data-model="">'
            + '<span class="model-item-name">' + escapeHtml(I18n.t('agents.modelFollowDefault')) + '</span>'
            + '<span class="model-item-desc">' + escapeHtml(I18n.t('agents.modelHint')) + '</span>'
            + '</div>';
        (list || []).filter(function (item) { return !!item; }).slice().sort(window.compareModelItem).forEach(function (item) {
            var name = item.name || item.model || '';
            if (!name || seen[name]) return;
            // 去重键必须是完整 name：两个供应商可能有同名 short model
            seen[name] = true;
            var cls = name === currentModelValue ? ' active' : '';
            // 完整 name 与描述进 title 供溯源（与输入面板、自动任务一致）
            var desc = item.description || '';
            var itemTitle = name + (desc && desc !== item.model && desc !== name ? '\n' + desc : '');
            html += '<div class="model-dropdown-item' + cls + '" data-model="' + escapeAttr(name) + '" title="' + escapeAttr(itemTitle) + '">'
                + window.modelItemHtml(item)
                + '</div>';
        });
        if (currentModelValue && !seen[currentModelValue]) {
            html += '<div class="model-dropdown-item active" data-model="' + escapeAttr(currentModelValue) + '">'
                + '<span class="model-item-name">' + escapeHtml(currentModelValue) + '</span>'
                + '<span class="model-item-desc"><span class="model-item-standard">[?]</span></span>'
                + '</div>';
        }
        var $dropdown = $('#agentsModelDropdown');
        $dropdown.find('.model-dropdown-items').html(html);
        $dropdown.find('.model-search-input').val('');
        $dropdown.find('.model-dropdown-items').children().show();
    }

    // 填充“运行模型”选择器；保留当前选中值即使不在列表内。
    function populateModelOptions(current) {
        currentModelValue = current || '';
        $('#agentsModel').val(currentModelValue);
        renderModelTrigger();
        function render(list) {
            renderModelDropdown(list);
            // 列表到达后重刷触发器：首帧 modelOptions 还是空，modelDisplayOf 只能回退完整 name
            renderModelTrigger();
        }
        if (modelOptions) { render(modelOptions); return; }
        $.get('/web/settings/llm/models', function (resp) {
            var list = [];
            if (resp.code === 200 && resp.data) {
                var data = resp.data;
                list = data.list || (Array.isArray(data) ? data : []);
            }
            modelOptions = list;
            render(list);
        }).fail(function () { render([]); });
    }

    // ---- 推理强度（front matter effort）----
    // 空串 = auto（不写）。effortKnown=false：详情没带回该字段（如配置无法解析），保存时不接管，由后端保留原值
    var effortKnown = true;

    /** 所选模型的能力（来自输入面板已加载的模型列表）；跟随对话或未知模型时为 null（不限制档位） */
    function selectedModelMeta() {
        if (!currentModelValue || !Array.isArray(window.modelList)) return null;
        for (var i = 0; i < window.modelList.length; i++) {
            if (window.modelList[i].name === currentModelValue) return window.modelList[i];
        }
        return null;
    }

    function setEffortValue(value, known) {
        effortKnown = known !== false;
        $('#agentsEffort').val(value || '');
        renderEffortPills();
    }

    // 按所选模型的能力显示档位：不支持推理的模型只留 auto；不在模型档位列表里的隐藏并就近收敛
    function renderEffortPills() {
        var meta = selectedModelMeta();
        var value = $('#agentsEffort').val() || '';
        var unsupported = !!meta && !window.ModelOptions.supports(meta);
        var allowed = meta && !unsupported ? window.ModelOptions.allowedEfforts(meta) : null;
        if (value && meta) {
            var clamped = unsupported ? '' : window.ModelOptions.clampEffort(value, meta);
            if (clamped !== value) {
                value = clamped || '';
                $('#agentsEffort').val(value);
            }
        }
        $('#agentsEffortPills button[data-effort]').each(function () {
            var effort = $(this).attr('data-effort') || '';
            var visible = !effort || (!unsupported && (!allowed || allowed.indexOf(effort) >= 0));
            $(this).toggle(visible).toggleClass('active', effort === value);
        });
        var hintKey = unsupported ? 'agents.effortUnsupported' : 'agents.effortHint';
        $('#agentsEffortHint').attr('data-i18n', hintKey).text(I18n.t(hintKey));
    }

    function selectModelValue(name) {
        currentModelValue = name || '';
        $('#agentsModel').val(currentModelValue);
        renderModelTrigger();
        renderEffortPills();
        // 重置 active 样式
        var $items = $('#agentsModelDropdown').find('.model-dropdown-item');
        $items.removeClass('active');
        $items.filter(function () { return ($(this).attr('data-model') || '') === currentModelValue; }).addClass('active');
    }

    // 初始化模型选择器交互（自包含，不依赖会话状态）
    function initModelSelector() {
        var $selector = $('#agentsModelSelector');
        var $current = $('#agentsModelCurrent');
        var $dropdown = $('#agentsModelDropdown');
        if (!$selector.length) return;

        $current.on('click keydown', function (e) {
            if (e.type === 'keydown' && e.key !== 'Enter' && e.key !== ' ') return;
            e.preventDefault();
            e.stopPropagation();
            var opening = !$selector.hasClass('open');
            $('.model-selector.open').removeClass('open');
            $selector.toggleClass('open', opening);
            if (opening) {
                requestAnimationFrame(function () {
                    var active = $dropdown.find('.model-dropdown-item.active').get(0);
                    if (active) active.scrollIntoView({ block: 'nearest' });
                    $dropdown.find('.model-search-input').val('').trigger('input').focus();
                });
            }
        });

        $dropdown.on('click', function (e) {
            var $item = $(e.target).closest('.model-dropdown-item');
            if (!$item.length) return;
            e.stopPropagation();
            selectModelValue($item.attr('data-model') || '');
            $selector.removeClass('open');
        });

        $dropdown.find('.model-search-input').on('input', function () {
            var query = ($(this).val() || '').toLowerCase().trim();
            var $items = $dropdown.find('.model-dropdown-items').children();
            $items.each(function () {
                if (!query) { $(this).show(); return; }
                var name = ($(this).attr('data-model') || '').toLowerCase();
                var text = ($(this).text() || '').toLowerCase();
                $(this).toggle(name.indexOf(query) !== -1 || text.indexOf(query) !== -1);
            });
        });

        $(document).on('click', function (e) {
            if ($(e.target).closest('#agentsModelSelector').length) return;
            $selector.removeClass('open');
        });
    }

    function showListView() {
        if (window.EditFormPanel && window.EditFormPanel.active()) window.EditFormPanel.hide(true);
        $('#agentsToolsSelector').hide();
        $formView.hide();
        $listView.show();
    }

    function showFormView(title, editing) {
        $('#agentsFormTitle').text(title || I18n.t('agents.formTitle.add'));
        $listView.hide();
        $formView.show();
        $('#agentsFormActions').toggle(!!editing);
        if (window.EditFormPanel) window.EditFormPanel.show($formView[0], function () { showListView(); resetForm(); }, {hideBack: true, hideCancel: true});
    }

    function loadList() {
        // 内置智能体的描述按当前界面语言取（不传则后端用引擎语言）
        var locale = typeof currentUiLocale === 'function' ? currentUiLocale() : '';
        $.get('/web/settings/agents', locale ? { includeHidden: true, locale: locale } : { includeHidden: true }, function (resp) {
            if (resp.code === 200) renderList(resp.data || []);
            else showToast(resp.message || I18n.t('toast.agentLoadFailed'), 'error');
        }).fail(function () { showToast(I18n.t('toast.agentLoadFailed'), 'error'); });
    }

    function renderList(items) {
        if (!items.length) {
            $list.html('<div class="mcp-empty-state"><div class="mcp-empty-title">' + I18n.t('agents.empty') + '</div><div class="mcp-empty-desc">' + I18n.t('agents.emptyDesc') + '</div></div>');
            return;
        }
        var html = '';
        items.forEach(function (item) {
            var scope = item.scope || 'user';
            var sourceScope = item.sourceScope || scope;
            var badge = '<span class="mounts-scope-badge ' + (scope === 'workspace' ? 'scope-workspace' : 'scope-global') + '">' + I18n.t(scope === 'workspace' ? 'scope.workspace' : 'scope.user') + '</span>';
            if (item.valid === false) badge += '<span class="agent-status-badge invalid">' + I18n.t('agents.statusBadge.invalid') + '</span>';
            if (item.hidden === true) badge += '<span class="agent-status-badge muted">' + I18n.t('agents.statusBadge.hidden') + '</span>';
            var tools = item.tools && item.tools.length ? item.tools.join(', ') : I18n.t('agents.noTools');
            // 声明了技能 / 连接器的智能体在卡片上留个计数，一眼看出哪个是「办公智能体」这类成套配置
            var capMeta = [];
            if (item.skills && item.skills.length) capMeta.push(I18n.t('agents.cardSkills', { n: item.skills.length }));
            if (item.mcpServers && item.mcpServers.length) capMeta.push(I18n.t('agents.cardMcps', { n: item.mcpServers.length }));
            if (capMeta.length) tools += ' · ' + capMeta.join(' · ');
            var hideTitle = item.hidden === true ? I18n.t('agents.toggle.unhide') : I18n.t('agents.toggle.hide');
            var eyeIcon = item.hidden === true
                ? '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19m-6.72-1.07a3 3 0 1 1-4.24-4.24"/><line x1="1" y1="1" x2="23" y2="23"/></svg>'
                : '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z"/><circle cx="12" cy="12" r="3"/></svg>';
            var toggleTitle = item.enabled !== false ? I18n.t('agents.toggle.disable') : I18n.t('agents.toggle.enable');
            html += '<div class="settings-list-item agent-item management-card' + (item.enabled === false ? ' disabled' : '') + (item.hidden === true ? ' dimmed' : '') + '" data-name="' + escapeAttr(item.name) + '" data-scope="' + escapeAttr(sourceScope) + '">'
                + '<div class="management-card-body"><div class="settings-list-icon">A</div><div class="settings-list-info">'
                + '<div class="management-card-title-row"><div class="settings-list-title">' + escapeHtml(item.name) + '</div><div class="management-card-title-badges">' + badge + '</div></div>'
                + '<div class="settings-list-desc">' + escapeHtml(item.description || '') + '</div>'
                + '</div></div><div class="management-card-footer">'
                + '<div class="management-card-meta settings-accent-text">' + escapeHtml(tools) + '</div>'
                + '<div class="settings-list-actions management-card-actions">'
                + '<button type="button" class="settings-action-btn agents-hide-btn' + (item.hidden === true ? ' active' : '') + '" title="' + escapeAttr(hideTitle) + '" aria-label="' + escapeAttr(hideTitle) + '">' + eyeIcon + '</button>'
                + '<button type="button" class="settings-action-btn edit" title="' + escapeAttr(I18n.t('agents.edit')) + '" aria-label="' + escapeAttr(I18n.t('agents.edit')) + '">'
                + '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7"/><path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z"/></svg></button>'
                + '<label class="toggle-switch" title="' + escapeAttr(toggleTitle) + '">'
                + '<input type="checkbox" aria-label="' + escapeAttr(toggleTitle) + '" ' + (item.enabled !== false ? 'checked' : '') + ' data-name="' + escapeAttr(item.name) + '" data-scope="' + escapeAttr(sourceScope) + '" class="agents-toggle"/>'
                + '<span class="toggle-slider"></span></label></div></div></div>';
        });
        $list.html(html);
    }

    function allToolIds() {
        var ids = [];
        TOOLS_COLUMNS.forEach(function (column) {
            column.forEach(function (tool) { ids.push(tool.id); });
        });
        return ids;
    }

    function setSelectedTools(tools) {
        selectedTools = [];
        (tools || []).forEach(function (tool) {
            if (tool && selectedTools.indexOf(tool) < 0) selectedTools.push(tool);
        });
        renderToolsSelector();
        updateToolsSummary();
    }

    function renderToolsSelector() {
        var selectedMap = {};
        selectedTools.forEach(function (tool) { selectedMap[tool] = true; });
        var html = '';
        TOOLS_COLUMNS.forEach(function (column) {
            html += '<div class="permission-tools-column">';
            column.forEach(function (tool) {
                html += '<label class="permission-tool-item agent-tool-option">'
                    + '<span class="permission-tool-checkbox">'
                    + '<input type="checkbox" class="agent-tool-toggle" data-tool="' + escapeAttr(tool.id) + '" ' + (selectedMap[tool.id] ? 'checked' : '') + '/>'
                    + '<span class="permission-tool-checkmark"></span></span><span class="permission-tool-info">'
                    + '<span class="permission-tool-name">' + escapeHtml(tool.name) + '</span>'
                    + '<span class="permission-tool-desc">' + escapeHtml(tool.desc) + '</span></span></label>';
            });
            html += '</div>';
        });
        $('#agentsToolsList').html(html);
    }

    function updateToolsSummary() {
        var total = allToolIds().length;
        var text;
        if (!selectedTools.length) text = I18n.t('agents.noTools');
        else if (selectedTools.length === total) text = I18n.t('agents.toolAuthorizedAll', { n: total });
        else text = I18n.t('agents.toolAuthorizedPart', { n: selectedTools.length, m: total });
        $('#agentsToolsSummary').text(text);
    }

    function resetForm() {
        editName = null;
        editScope = null;
        builtinSource = false;
        sourceName = null;
        sourceScope = null;
        $('#agentsName').val('').prop('readOnly', false).removeClass('readonly-gray');
        $('#agentsDescription').val('').prop('readOnly', false).removeClass('readonly-gray');
        $('#agentsSystemPrompt').val('').prop('readOnly', false).removeClass('readonly-gray');
        $('#agentsToolsBtn').prop('disabled', false);
        $('#agentsToolsBtn').removeClass('is-open');
        $('#agentsToolsSelector').hide().removeClass('is-open');
        setSelectedTools([]);
        populateModelOptions('');
        setEffortValue('', true);
        $('.agents-cap-selector').removeClass('open');
        setCapValues('skills', [], true);
        setCapValues('mcps', [], true);
        setScopeValue('agentsScope', 'user');
        setScopeReadonly('agentsScope', false);
        $('#agentsFormActions, #agentsFormDeleteBtn').hide();
        $saveBtn.show().text(I18n.t('agents.saveBtn'));
    }

    function openAgent(name, scope) {
        $.get('/web/settings/agents/get', { name: name, scope: scope }, function (resp) {
            if (resp.code !== 200 || !resp.data) {
                showToast(resp.message || I18n.t('agents.readFailed'), 'error');
                return;
            }
            var data = resp.data;
            editName = name;
            editScope = scope;
            builtinSource = data.builtin === true;
            sourceName = name;
            sourceScope = scope;
            showFormView(data.valid === false ? I18n.t('agents.repairConfig') : I18n.t('agents.formTitle.edit'), true);
            $('#agentsName').val(name).prop('readOnly', true).addClass('readonly-gray');
            $('#agentsDescription').val(data.description || '').prop('readOnly', false).removeClass('readonly-gray');
            $('#agentsSystemPrompt').val(data.systemPrompt || '').prop('readOnly', false).removeClass('readonly-gray');
            $('#agentsToolsBtn').prop('disabled', false);
            $('#agentsToolsBtn').removeClass('is-open');
            $('#agentsToolsSelector').hide().removeClass('is-open');
            setSelectedTools(data.tools || []);
            populateModelOptions(data.model || '');
            setEffortValue(data.effort || '', typeof data.effort === 'string');
            // 详情没带回 skills / mcpServers（如配置无法解析）：标记未知，保存时不接管，由后端保留原值
            setCapValues('skills', data.skills || [], Array.isArray(data.skills));
            setCapValues('mcps', data.mcpServers || [], Array.isArray(data.mcpServers));
            loadCapOptions(true);
            if (data.valid === false) showToast(I18n.t('agents.configParseError') + (data.parseError || ''), 'error');
            setScopeValue('agentsScope', scope);
            setScopeReadonly('agentsScope', false);
            $('#agentsFormDeleteBtn').toggle(!builtinSource);
            $saveBtn.show().text(I18n.t('common.save'));
        });
    }

    function prepareCopy() {
        editName = null;
        editScope = null;
        builtinSource = false;
        showFormView(I18n.t('agents.copyAgent'), false);
        $('#agentsFormActions').hide();
        $('#agentsName').prop('readOnly', false).removeClass('readonly-gray').focus().select();
        $('#agentsDescription, #agentsSystemPrompt').prop('readOnly', false).removeClass('readonly-gray');
        $('#agentsToolsBtn').prop('disabled', false);
        $('#agentsToolsBtn').removeClass('is-open');
        $('#agentsToolsSelector').hide().removeClass('is-open');
        setScopeReadonly('agentsScope', false);
        $saveBtn.show().text(I18n.t('agents.saveCopy'));
    }

    $list.on('click', '.settings-action-btn.edit', function (e) {
        e.stopPropagation();
        var $item = $(this).closest('.agent-item');
        openAgent($item.attr('data-name'), $item.attr('data-scope'));
    });

    $list.on('change', '.agents-toggle', function () {
        var $toggle = $(this);
        var enabled = this.checked;
        $toggle.prop('disabled', true);
        postJson('/web/settings/agents/toggle', {
            name: $toggle.attr('data-name'),
            scope: $toggle.attr('data-scope'),
            enabled: enabled
        }, function (resp) {
            if (resp.code === 200) {
                showToast(enabled ? I18n.t('agents.enabled') : I18n.t('agents.disabled'));
                loadList();
                if (typeof window.reloadCommandHints === 'function') window.reloadCommandHints();
            } else {
                $toggle.prop('checked', !enabled).prop('disabled', false);
                showToast(resp.message || I18n.t('agents.operateFailed'), 'error');
            }
        }, function () {
            $toggle.prop('disabled', false);
        });
    });

    $list.on('click', '.agents-hide-btn', function (e) {
        e.stopPropagation();
        var $btn = $(this);
        var $item = $btn.closest('.agent-item');
        var hidden = $item.hasClass('dimmed');
        $btn.prop('disabled', true);
        postJson('/web/settings/agents/hide', {
            name: $item.attr('data-name'),
            scope: $item.attr('data-scope'),
            hidden: !hidden
        }, function (resp) {
            $btn.prop('disabled', false);
            if (resp.code === 200) {
                showToast(!hidden ? I18n.t('agents.hidden') : I18n.t('agents.unhidden'));
                loadList();
                if (typeof window.reloadCommandHints === 'function') window.reloadCommandHints();
            } else {
                showToast(resp.message || I18n.t('agents.operateFailed'), 'error');
            }
        }, function () {
            $btn.prop('disabled', false);
        });
    });

    $('#agentsAddBtn').on('click', function () {
        resetForm();
        setSelectedTools(allToolIds());
        loadCapOptions(true);
        showFormView(I18n.t('agents.formTitle.add'), false);
        $('#agentsName').focus();
    });
    $('#agentsBackBtn').on('click', function () { showListView(); resetForm(); });

    $('#agentsToolsBtn').on('click', function () {
        if ($(this).prop('disabled')) return;
        var $selector = $('#agentsToolsSelector');
        var opening = !$selector.is(':visible');
        $(this).toggleClass('is-open', opening);
        $selector.toggleClass('is-open', opening);
        $selector.stop(true, true).slideToggle(140);
    });
    $('#agentsToolsList').on('change', '.agent-tool-toggle', function () {
        var tool = $(this).attr('data-tool');
        if ($(this).prop('checked')) {
            if (selectedTools.indexOf(tool) < 0) selectedTools.push(tool);
        } else {
            selectedTools = selectedTools.filter(function (item) { return item !== tool; });
        }
        updateToolsSummary();
    });

    $('#agentsRefreshBtn').on('click', function () {
        var $btn = $(this);
        if ($btn.prop('disabled')) return;
        $btn.prop('disabled', true).addClass('is-loading');
        postJson('/web/settings/agents/refresh', {}, function (resp) {
            if (resp.code === 200) { showToast(I18n.t('agents.refreshSuccess')); loadList(); if (typeof window.reloadCommandHints === 'function') window.reloadCommandHints(); }
            else showToast(resp.message || I18n.t('agents.refreshFailed'), 'error');
        }, function () { $btn.prop('disabled', false).removeClass('is-loading'); });
    });

    $('#agentsFormDeleteBtn').on('click', function () {
        if (!editName || !editScope) return;
        layer.confirm(I18n.t('agents.deleteConfirm', { name: editName, scope: editScope === 'workspace' ? I18n.t('agents.scope.workspace') : I18n.t('agents.scope.user') }),
            { title: I18n.t('agents.deleteConfirmTitle'), btn: [I18n.t('common.delete'), I18n.t('common.cancel')], icon: 3, offset: '120px' }, function (index) {
                layer.close(index);
                postJson('/web/settings/agents/remove', { name: editName, scope: editScope }, function (resp) {
                    if (resp.code === 200) { showToast(I18n.t('agents.deleteSuccess')); showListView(); resetForm(); loadList(); if (typeof window.reloadCommandHints === 'function') window.reloadCommandHints(); }
                    else showToast(resp.message || I18n.t('agents.deleteFailed'), 'error');
                });
            });
    });

    $saveBtn.on('click', function () {
        var name = $('#agentsName').val().trim();
        var scope = $('#agentsScope').val() || 'user';
        var description = $('#agentsDescription').val().trim();
        var systemPrompt = $('#agentsSystemPrompt').val().trim();
        if (!/^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$/.test(name)) { showToast(I18n.t('agents.nameInvalid'), 'error'); return; }
        if (!description) { showToast(I18n.t('agents.descriptionRequired'), 'error'); return; }
        if (!systemPrompt) { showToast(I18n.t('agents.systemPromptRequired'), 'error'); return; }
        var model = ($('#agentsModel').val() || '').trim();
        var autoAddedTools = ensureCapTools();
        var body = { name: name, scope: scope, description: description, tools: selectedTools, model: model, systemPrompt: systemPrompt };
        Object.keys(CAP_FIELDS).forEach(function (field) {
            if (capState[field].known) body[CAP_FIELDS[field].bodyKey] = capState[field].values.slice();
        });
        if (effortKnown) body.effort = $('#agentsEffort').val() || '';
        if (sourceName && sourceScope) { body.sourceName = sourceName; body.sourceScope = sourceScope; body.sourceBuiltin = builtinSource; }
        var isEdit = !!editName && !builtinSource;
        if (isEdit) { body.originalName = editName; body.originalScope = editScope; }
        $saveBtn.prop('disabled', true);
        postJson(isEdit ? '/web/settings/agents/update' : '/web/settings/agents/add', body, function (resp) {
            if (resp.code === 200) {
                var savedText = builtinSource ? I18n.t('agents.savedToUser') : (isEdit ? I18n.t('agents.updateSuccess') : I18n.t('agents.addSuccess'));
                if (autoAddedTools.length) savedText += ' ' + I18n.t('agents.toolAutoAdded', { tools: autoAddedTools.join(', ') });
                showToast(savedText);
                showListView(); resetForm(); loadList();
                if (typeof window.reloadCommandHints === 'function') window.reloadCommandHints();
            } else showToast(resp.message || I18n.t('toast.saveFailed'), 'error');
        }, function () { $saveBtn.prop('disabled', false); });
    });

    initModelSelector();
    initCapSelectors();
    $('#agentsEffortPills').on('click', 'button[data-effort]', function () {
        $('#agentsEffort').val($(this).attr('data-effort') || '');
        effortKnown = true;
        renderEffortPills();
    });

    window._settingsAgents = { load: loadList, reset: resetForm, showList: showListView };
})();
