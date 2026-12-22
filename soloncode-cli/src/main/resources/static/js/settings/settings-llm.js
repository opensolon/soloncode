/**
 * app-settings-llm.js — 设置面板子模块：「大模型」页
 *
 * 一个列表同时管理供应商与模型（参考 DeepSeek Harness 的模型设置页）：每个供应商一个分组，下面是加入的模型；
 * 不属于任何供应商的模型归入「直连模型」。连接信息（地址、密钥、请求头）在供应商里统一维护，
 * 供应商生成的模型在编辑表单里只读这些字段。密钥只写：接口不返回明文，编辑时留空即沿用原密钥。
 *
 * 筛选「已启用 / 未启用 / 全部」按「最终是否可用」（active：模型开关开且所属供应商启用）划分，
 * 即是否出现在对话的模型选择器里；未勾选的目录模型不在列表里，经「管理模型」进供应商表单勾选。
 * 状态只由开关表达，不另挂「已停用」文字。
 */
(function () {
    'use strict';

    var core = window._settingsCore;
    var escapeHtml = core.escapeHtml;
    var escapeAttr = core.escapeAttr;
    var parseKvLines = core.parseKvLines;
    var postJson = core.postJson;
    var showToast = core.showToast;

    var $llmModelList = $('#llmModelList');
    var $llmCheckResult = $('#llmCheckResult');
    var $llmSaveBtn = $('#llmSaveBtn');
    var $llmFormTitle = $('#llmFormTitle');
    var $llmListView = $('#llmListView');
    var $llmFormView = $('#llmFormView');
    var llmEditName = null;
    var llmEditProvider = null; // 正在编辑的模型所属供应商（连接字段由它管理时非空）
    var lastOverview = null;
    var pendingHighlight = null;

    // 当前筛选（记在 UiState，下次打开沿用）
    var FILTER_KEY = 'llm-filter';
    var FILTERS = ['enabled', 'disabled', 'all'];
    var currentFilter = readFilter();

    // 列表视图：模型展开（默认）/ 模型收起（只显示供应商），记在 UiState，下次打开沿用
    var VIEW_KEY = 'llm-view';
    var VIEWS = ['expand', 'collapse'];
    var currentView = readView();
    // 单个分组被点过头部、与当前视图相反的展开状态（按供应商名，直连分组为空串）；
    // 只在本次进入页面内有效，切换视图或重新进入时清掉
    var flipped = {};

    // 本次在列表里刚切换过开关的行/分组：在当前筛选下暂时保留原位（变灰），切换筛选或重新进入页面时才移出，
    // 避免一点开关行就从眼前消失
    var keep = { models: {}, providers: {} };

    var SVG_EDIT = '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7"/><path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z"/></svg>';

    function readFilter() {
        var v = window.UiState ? window.UiState.get(FILTER_KEY, 'enabled') : 'enabled';
        return FILTERS.indexOf(v) >= 0 ? v : 'enabled';
    }

    function readView() {
        var v = window.UiState ? window.UiState.get(VIEW_KEY, 'expand') : 'expand';
        return VIEWS.indexOf(v) >= 0 ? v : 'expand';
    }

    function isFolded(key) {
        return (currentView === 'collapse') !== !!flipped[key];
    }

    function applyView() {
        $llmModelList.find('.llm-group').each(function () {
            var folded = isFolded($(this).attr('data-provider') || '');
            $(this).toggleClass('is-folded', folded)
                .children('.llm-group-head').addClass('is-foldable').attr('aria-expanded', folded ? 'false' : 'true');
        });
        $('#llmViewSwitch [data-view]').each(function () {
            var on = $(this).attr('data-view') === currentView;
            $(this).toggleClass('active', on).attr('aria-pressed', on ? 'true' : 'false');
        });
    }

    function setView(v) {
        if (VIEWS.indexOf(v) < 0 || v === currentView) return;
        currentView = v;
        flipped = {};
        if (window.UiState) window.UiState.set(VIEW_KEY, v);
        applyView();
    }

    function clearKeep() { keep = { models: {}, providers: {} }; }

    // 列表 ⇄ 表单：整屏横向推屏（列表整体滑走，表单从右侧推入）
    // 具体进/出由 core.llmPagerShow 切 class，这里只管两屏内部元素的显示
    function showLlmListView() { core.llmPagerShow('list'); $llmListView.show(); }
    function showLlmFormView(title, isEdit) { $('#providersFormView').hide(); $llmFormTitle.text(title || I18n.t('llm.formTitle.add')); $llmFormView.show(); $('#llmFormDeleteBtn').toggle(!!isEdit); core.llmPagerShow('form'); }

    // ==================== 列表：按供应商分组 ====================

    /**
     * 进入页面时加载：清掉暂留的行。opts.filter 指定筛选（深链用），opts.highlight 见 refresh。
     */
    function loadLlmList(opts) {
        clearKeep();
        // 服务端状态可能晚于脚本初始化到达：每次进入页面重新读一次
        currentView = readView();
        flipped = {};
        applyView();
        if (opts && opts.filter && FILTERS.indexOf(opts.filter) >= 0) currentFilter = opts.filter;
        refreshLlmList(opts);
    }

    /**
     * 页内操作后刷新（保留暂留的行）。opts.highlight 为供应商名或模型名：渲染后高亮并滚动到该处。
     */
    function refreshLlmList(opts) {
        if (opts && opts.highlight) {
            pendingHighlight = opts.highlight;
            // 新加/刚改的项在任何筛选下都先留在眼前
            keep.providers[opts.highlight] = true;
            keep.models[opts.highlight] = true;
        }
        $.get('/web/settings/llm/overview', function (resp) {
            if (resp.code === 200 && resp.data) {
                lastOverview = resp.data;
                renderOverview(resp.data);
            }
        }).fail(function () { console.error('[Settings] Failed to load models'); });
    }

    function syncChatModelList() {
        if (typeof window.reloadModels === 'function') {
            window.reloadModels();
        } else if (typeof modelsLoaded !== 'undefined') {
            modelsLoaded = false;
        }
        // Also reload the global default model so new sessions pick it up
        if (typeof window.loadModels === 'function') {
            window.loadModels(null);
        }
    }

    function formatContextLength(cl) {
        if (!cl) return '';
        if (cl >= 1000000 && cl % 1000000 === 0) return (cl / 1000000) + 'm';
        if (cl >= 1000) return cl % 1000 === 0 ? (cl / 1000) + 'k' : (cl / 1000).toFixed(1).replace(/\.0$/, '') + 'k';
        return String(cl);
    }

    function isLocalUrl(apiUrl) {
        return /^https?:\/\/(localhost|127\.0\.0\.1|\[::1\])(:|\/|$)/i.test(apiUrl || '');
    }

    function hostOf(apiUrl) {
        return apiUrl ? apiUrl.replace(/^https?:\/\//, '').split('/')[0] : '';
    }

    function renderEmpty() {
        // 首次使用：不给空列表，直接给两种添加方式（推荐供应商连接）
        return '<div class="llm-empty-state">'
            + '<div class="llm-empty-title">' + escapeHtml(I18n.t('llm.empty')) + '</div>'
            + '<div class="llm-empty-desc">' + escapeHtml(I18n.t('llm.emptyDesc')) + '</div>'
            + '<div class="llm-start-cards">'
            + '<button type="button" class="llm-start-card is-primary" data-add="provider">'
            + '<span class="llm-start-card-title">' + escapeHtml(I18n.t('llm.start.provider')) + '<span class="llm-start-card-tag">' + escapeHtml(I18n.t('llm.start.recommended')) + '</span></span>'
            + '<span class="llm-start-card-desc">' + escapeHtml(I18n.t('llm.start.providerDesc')) + '</span>'
            + '</button>'
            + '<button type="button" class="llm-start-card" data-add="model">'
            + '<span class="llm-start-card-title">' + escapeHtml(I18n.t('llm.start.model')) + '</span>'
            + '<span class="llm-start-card-desc">' + escapeHtml(I18n.t('llm.start.modelDesc')) + '</span>'
            + '</button>'
            + '</div></div>';
    }

    // 模型行是否落在筛选内（按最终是否可用）
    function rowMatches(m, filter) {
        if (filter === 'all' || keep.models[m.name]) return true;
        return filter === 'enabled' ? !!m.active : !m.active;
    }

    function renderModelRow(item, inProvider) {
        var name = item.name || '';
        var switchOn = item.enabled !== false;
        var active = !!item.active;
        var providerOff = item.providerEnabled === false;
        // 供应商下的模型名是「供应商名-模型 id」，组内只显示模型 id；完整名放 title
        var display = inProvider ? (item.model || name) : name;
        var meta = [];
        var ctx = formatContextLength(item.contextLength);
        if (ctx) meta.push(ctx);
        if (!inProvider) {
            var host = hostOf(item.apiUrl);
            if (host) meta.push(host + (item.model && item.model !== name ? ' / ' + item.model : ''));
            if (item.provider) meta.push(I18n.t('llm.group.orphan', { name: item.provider }));
        }
        if (Array.isArray(item.inputModalities) && item.inputModalities.indexOf('image') >= 0) {
            meta.push(I18n.t('provider.visionTag'));
        }
        // 常驻：默认标记 + 开关；「设为默认」与编辑只在悬停 / 键盘聚焦时出现（点整行同样进入编辑）
        var actions = '';
        if (item.isDefault) {
            actions += '<span class="llm-default-badge">' + escapeHtml(I18n.t('llm.defaultBadge')) + '</span>';
        } else if (active) {
            actions += '<button type="button" class="provider-model-text-btn llm-set-default llm-hover-action">' + escapeHtml(I18n.t('llm.setDefault')) + '</button>';
        }
        // 所属供应商停用时，模型开关不可操作（打开也不会生效），提示原因
        var toggleTitle = providerOff ? I18n.t('llm.row.providerOff') : (switchOn ? I18n.t('llm.toggle.disable') : I18n.t('llm.toggle.enable'));
        actions += '<button type="button" class="settings-action-btn edit llm-edit-btn llm-hover-action" title="' + escapeAttr(I18n.t('llm.edit')) + '">' + SVG_EDIT + '</button>'
            + '<label class="toggle-switch' + (providerOff ? ' is-locked' : '') + '" title="' + escapeAttr(toggleTitle) + '">'
            + '<input type="checkbox" ' + (switchOn ? 'checked' : '') + (providerOff ? ' disabled' : '') + ' data-name="' + escapeAttr(name) + '" class="llm-toggle" aria-label="' + escapeAttr(display) + '"/>'
            + '<span class="toggle-slider"></span></label>';
        return '<div class="llm-row' + (!active ? ' disabled' : '') + '" data-model="' + escapeAttr(name) + '" title="' + escapeAttr(name) + '">'
            + '<div class="llm-row-main"><span class="llm-row-name">' + escapeHtml(display) + '</span>'
            + (meta.length ? '<span class="llm-row-meta">' + escapeHtml(meta.join(' · ')) + '</span>' : '')
            + '</div><div class="llm-row-actions">' + actions + '</div></div>';
    }


    /**
     * 渲染一个供应商分组；当前筛选下不该出现时返回空串。
     */
    function renderProviderGroup(p, filter) {
        var enabled = p.enabled !== false;
        var models = p.models || [];
        var rows = models.filter(function (m) { return rowMatches(m, filter); });

        var show;
        if (filter === 'all' || keep.providers[p.name]) {
            show = true;
        } else if (rows.length) {
            show = true;
        } else if (models.length === 0) {
            // 还没加入模型的供应商需要用户处理：启用的放「已启用」，停用的放「未启用」
            show = filter === 'enabled' ? enabled : !enabled;
        } else {
            show = false;
        }
        if (!show) return '';

        var metaParts = [];
        if (p.standard) metaParts.push(p.standard);
        var host = hostOf(p.apiUrl);
        if (host) metaParts.push(host);
        // 已添加数量放在标题说明里，不再单独占一行（增减模型走编辑：供应商名或编辑图标）
        if (models.length) metaParts.push(I18n.t('llm.group.addedShort', { m: models.length, n: Math.max(p.catalogCount || 0, models.length) }));

        // 只提示需要处理的状态（缺密钥），正常状态不占位；本机地址（如 Ollama）通常不需要密钥，不提示
        var warn = (p.keyConfigured || isLocalUrl(p.apiUrl)) ? '' : '<span class="llm-group-state is-warn">' + escapeHtml(I18n.t('llm.group.keyMissing')) + '</span>';

        // 还没有模型：给出明确的下一步「添加模型」，直接定位到表单的模型区（有模型后不再出现）
        var body = models.length === 0
            ? '<div class="llm-group-hint">' + escapeHtml(I18n.t('llm.group.noModels'))
                + ' <button type="button" class="provider-model-text-btn llm-group-add-models">' + escapeHtml(I18n.t('llm.group.addModels')) + '</button></div>'
            : rows.map(function (m) { return renderModelRow(m, true); }).join('');

        return '<section class="llm-group' + (enabled ? '' : ' is-disabled') + '" data-provider="' + escapeAttr(p.name) + '">'
            + '<div class="llm-group-head">'
            + '<div class="llm-group-title"><button type="button" class="llm-group-name llm-group-edit" title="' + escapeAttr(I18n.t('llm.group.editTitle')) + '">' + escapeHtml(p.name) + '</button>'
            + (metaParts.length ? '<span class="llm-group-meta">' + escapeHtml(metaParts.join(' · ')) + '</span>' : '')
            + warn
            + '</div>'
            + '<div class="llm-group-actions">'
            + '<button type="button" class="settings-action-btn edit llm-group-edit" title="' + escapeAttr(I18n.t('llm.group.editTitle')) + '">' + SVG_EDIT + '</button>'
            + '<label class="toggle-switch" title="' + escapeAttr(enabled ? I18n.t('provider.toggle.disable') : I18n.t('provider.toggle.enable')) + '">'
            + '<input type="checkbox" ' + (enabled ? 'checked' : '') + ' class="llm-provider-toggle" aria-label="' + escapeAttr(p.name) + '"/>'
            + '<span class="toggle-slider"></span></label>'
            + '</div></div>'
            + '<div class="llm-group-body">' + body + '</div>'
            + '</section>';
    }

    function renderDirectGroup(direct, filter) {
        var rows = direct.filter(function (m) { return rowMatches(m, filter); });
        if (!rows.length) return '';
        return '<section class="llm-group is-direct" data-provider="">'
            + '<div class="llm-group-head"><div class="llm-group-title"><span class="llm-group-name">' + escapeHtml(I18n.t('llm.group.direct')) + '</span>'
            + '<span class="llm-group-meta">' + escapeHtml(I18n.t('llm.group.directDesc')) + '</span></div></div>'
            + '<div class="llm-group-body">' + rows.map(function (m) { return renderModelRow(m, false); }).join('') + '</div>'
            + '</section>';
    }

    function renderOverview(data) {
        var providers = data.providers || [];
        var direct = data.direct || [];
        var counts = data.counts || { enabled: 0, disabled: 0, all: 0 };
        var nothing = providers.length === 0 && direct.length === 0;

        // 筛选一直显示（只有首次引导的空状态不显示）
        var showFilter = !nothing;
        var filter = currentFilter;

        // 工具栏：筛选标签与计数
        var $filters = $('#llmFilters');
        $filters.toggle(showFilter);
        $filters.find('[data-filter]').each(function () {
            var f = $(this).attr('data-filter');
            $(this).toggleClass('active', f === filter).attr('aria-selected', f === filter ? 'true' : 'false');
            $(this).find('.llm-filter-count').text(counts[f] != null ? counts[f] : '');
        });
        $('#llmToolbar').toggle(showFilter);

        var html;
        if (nothing) {
            html = renderEmpty();
        } else {
            html = providers.map(function (p) { return renderProviderGroup(p, filter); }).join('')
                + renderDirectGroup(direct, filter);
            if (!html) {
                html = '<div class="llm-filter-empty">' + escapeHtml(I18n.t(filter === 'disabled' ? 'llm.filter.emptyDisabled' : 'llm.filter.emptyEnabled')) + '</div>';
            }
            // 默认模型的问题放在最上面，并说清楚怎么处理
            if (data.defaultModel && data.defaultActive === false) {
                html = '<div class="llm-overview-tip is-warn">' + escapeHtml(I18n.t('llm.defaultUnavailableTip', { name: data.defaultModel })) + '</div>' + html;
            } else if (!data.defaultModel && counts.enabled > 0) {
                html = '<div class="llm-overview-tip">' + escapeHtml(I18n.t('llm.noDefaultTip')) + '</div>' + html;
            }
        }
        $llmModelList.html(html);
        applyView();
        applyHighlight();
    }

    function applyHighlight() {
        if (!pendingHighlight) return;
        var key = pendingHighlight;
        pendingHighlight = null;
        var $target = $llmModelList.find('.llm-group').filter(function () { return $(this).attr('data-provider') === key; });
        if (!$target.length) $target = $llmModelList.find('.llm-row').filter(function () { return $(this).attr('data-model') === key; });
        // 收起视图里模型行不可见，改为高亮其所在分组
        if ($target.length && $target.hasClass('llm-row') && $target.closest('.llm-group').hasClass('is-folded')) $target = $target.closest('.llm-group');
        if (!$target.length) return;
        $target.addClass('is-highlight');
        if ($target[0].scrollIntoView) $target[0].scrollIntoView({ block: 'nearest' });
        setTimeout(function () { $target.removeClass('is-highlight'); }, 2000);
    }

    function setFilter(f) {
        if (FILTERS.indexOf(f) < 0) return;
        currentFilter = f;
        if (window.UiState) window.UiState.set(FILTER_KEY, f);
        // 换筛选时把暂留的行归位
        clearKeep();
        if (lastOverview) renderOverview(lastOverview);
    }

    // 在「已启用 / 未启用」筛选里切换后，行暂留原位并提示去哪儿找
    function hintMoved(nowActive) {
        if (!$('#llmFilters').is(':visible') || currentFilter === 'all') return;
        var moved = (currentFilter === 'enabled') !== nowActive;
        if (moved) showToast(I18n.t(nowActive ? 'llm.movedToEnabled' : 'llm.movedToDisabled'));
    }

    function setDefaultModel(name) {
        postJson('/web/settings/llm/models/default', { name: name }, function (resp) {
            if (resp.code === 200) {
                showToast(I18n.t('llm.defaultSet', { name: name }));
                syncChatModelList();
                refreshLlmList();
            } else {
                showToast(I18n.t('toast.operateFailed') + ': ' + (resp.description || resp.message || I18n.t('toast.unknownError')), 'error');
            }
        });
    }

    function providers() { return window.settingsProviders; }

    function findProvider(name) {
        var list = (lastOverview && lastOverview.providers) || [];
        for (var i = 0; i < list.length; i++) if (list[i].name === name) return list[i];
        return null;
    }

    // 添加入口：「+ 添加」菜单与空状态的两张卡片共用
    function startAdd(kind) {
        $('#llmAddMenu').removeClass('open');
        if (kind === 'provider') {
            if (providers()) providers().add();
        } else {
            llmEditName = null;
            resetLlmForm();
            showLlmFormView(I18n.t('llm.formTitle.add'), false);
        }
    }

    // 列表事件委托（一次绑定，无需每次 render 后重绑）
    $llmModelList
        .on('click', '.llm-edit-btn', function (e) {
            e.stopPropagation();
            var model = $(this).closest('.llm-row').attr('data-model');
            if (model) llmEditNameFunc(model);
        })
        .on('click', '.llm-row', function (e) {
            if ($(e.target).closest('button, label, input').length) return;
            var model = $(this).attr('data-model');
            if (model) llmEditNameFunc(model);
        })
        .on('click', '.llm-set-default', function (e) {
            e.stopPropagation();
            var model = $(this).closest('.llm-row').attr('data-model');
            if (model) setDefaultModel(model);
        })
        .on('change', '.llm-toggle', function () {
            var name = $(this).attr('data-name');
            if (!name) name = $(this).closest('.llm-row').attr('data-model');
            keep.models[name] = true;
            var group = $(this).closest('.llm-group').attr('data-provider');
            if (group) keep.providers[group] = true;
            llmToggleModel(name, this.checked);
        })
        .on('click', '.llm-group-edit', function (e) {
            e.stopPropagation();
            var name = $(this).closest('.llm-group').attr('data-provider');
            if (name && providers()) providers().edit(name);
        })
        .on('click', '.llm-group-add-models', function (e) {
            e.stopPropagation();
            var name = $(this).closest('.llm-group').attr('data-provider');
            if (name && providers()) providers().edit(name, { focus: 'models' });
        })
        .on('change', '.llm-provider-toggle', function () {
            var name = $(this).closest('.llm-group').attr('data-provider');
            if (!name || !providers()) return;
            // 分组与其下模型都暂留原位
            keep.providers[name] = true;
            var p = findProvider(name);
            if (p) (p.models || []).forEach(function (m) { keep.models[m.name] = true; });
            var hasActive = p && (p.models || []).some(function (m) { return m.enabled !== false; });
            var turnOn = this.checked;
            providers().toggle(name, turnOn, this, function () { if (hasActive) hintMoved(turnOn); });
        })
        .on('click', '.llm-group-head', function (e) {
            // 供应商名（编辑）、编辑图标、开关保持原有行为
            if ($(e.target).closest('button, label, input, a').length) return;
            var key = $(this).closest('.llm-group').attr('data-provider') || '';
            flipped[key] = !flipped[key];
            applyView();
        })
        .on('click', '.llm-start-card', function () {
            startAdd($(this).attr('data-add'));
        });

    $('#llmFilters').on('click', '[data-filter]', function () {
        setFilter($(this).attr('data-filter'));
    });

    $('#llmViewSwitch').on('click', '[data-view]', function () {
        setView($(this).attr('data-view'));
    });
    applyView();
    if (window.UiState && window.UiState.ready) {
        window.UiState.ready(function () { currentView = readView(); applyView(); });
    }

    $('#llmAddBtn').on('click', function (e) {
        e.stopPropagation();
        $('#llmAddMenu').toggleClass('open');
    });
    $('#llmAddMenu').on('click', '[data-add]', function (e) {
        e.stopPropagation();
        startAdd($(this).attr('data-add'));
    });
    $(document).on('click', function (e) {
        if (!$(e.target).closest('#llmAddMenu, #llmAddBtn').length) $('#llmAddMenu').removeClass('open');
    });

    // ==================== LLM 表单 ====================

    // 连接字段：供应商生成的模型由供应商统一管理，表单只读
    var CONNECTION_FIELDS = '#llmStandard, #llmApiUrl, #llmApiKey, #llmHeaders';

    function setInherited(providerName) {
        llmEditProvider = providerName || null;
        $(CONNECTION_FIELDS).prop('disabled', !!providerName);
        $('#llmApiKeyToggle').prop('disabled', !!providerName);
        if (providerName) {
            $('#llmInheritText').text(I18n.t('llm.inherit.note', { name: providerName }));
            $('#llmInheritNote').show();
        } else {
            $('#llmInheritNote').hide();
        }
    }

    function resetLlmForm() {
        llmEditName = null;
        $llmSaveBtn.text(I18n.t('common.save'));
        $('#llmStandard, #llmApiUrl, #llmApiKey, #llmHeaders, #llmModel, #llmName, #llmTimeout, #llmContextLength, #llmConcurrency, #llmDefaultOptions, #llmInputModalities').val('');
        $('#llmProvider').val('');
        $('#llmApiKey').attr('placeholder', 'sk-...');
        setInherited(null);
        $llmCheckResult.hide();
    }

    function fillLlmForm(item) {
        if (item.standard) $('#llmStandard').val(item.standard);
        if (item.apiUrl) $('#llmApiUrl').val(item.apiUrl);
        // 密钥只写：不回显明文，留空保存即沿用原密钥
        $('#llmApiKey').val('');
        $('#llmApiKey').attr('placeholder', item.keyConfigured ? I18n.t('llm.apiKeyKept', { preview: item.keyPreview || '' }) : 'sk-...');
        $('#llmHeaders').val(headersToText(item.headers));
        if (item.model) $('#llmModel').val(item.model);
        if (item.name) $('#llmName').val(item.name);
        if (item.timeout) $('#llmTimeout').val(item.timeout);
        if (item.contextLength) $('#llmContextLength').val(formatContextLength(Number(item.contextLength)));
        if (item.defaultOptions) $('#llmDefaultOptions').val(JSON.stringify(item.defaultOptions, null, 2));
        // 子代理并发数（0/未设置则不回显，保住“留空 = 跟随通用设置”的语义）
        $('#llmConcurrency').val(item.concurrency > 0 ? String(item.concurrency) : '');
        // 回显 provider（隐藏表单，编辑时保持关联）
        $('#llmProvider').val(item.provider || '');
        // 多模态：输入类型（逗号分隔）
        $('#llmInputModalities').val($.isArray(item.inputModalities) ? item.inputModalities.join(',') : '');
        setInherited(item.providerManaged ? item.provider : null);
    }

    // 自定义请求头：每行一个 "名称=值"，与供应商编辑页一致
    function headersToText(headers) {
        if (!headers) return '';
        return Object.keys(headers).map(function (k) { return k + '=' + headers[k]; }).join('\n');
    }

    function readLlmHeaders() {
        var parsed = parseKvLines($('#llmHeaders').val());
        var headers = {};
        Object.keys(parsed).forEach(function (k) {
            if (k && parsed[k]) headers[k] = parsed[k];
        });
        return headers;
    }

    function buildLlmBodyObj() {
        var apiUrl = $('#llmApiUrl').val().trim();
        var apiKey = $('#llmApiKey').val().trim();
        var model = $('#llmModel').val().trim();
        var alias = $('#llmName').val().trim();
        var standard = $('#llmStandard').val();
        var timeout = $('#llmTimeout').val().trim();
        if (!apiUrl || !model || !alias) { showToast(I18n.t('llm.requiredFields'), 'error'); return null; }
        var bodyObj = { apiUrl: apiUrl, model: model, name: alias, standard: standard, scope: 'user' };
        // 留空不提交：编辑时后端沿用原密钥
        if (apiKey) bodyObj.apiKey = apiKey;
        // 自定义请求头总是提交：空对象表示清掉
        bodyObj.headers = readLlmHeaders();
        if (timeout) bodyObj.timeout = timeout;
        var contextLengthRaw = $('#llmContextLength').val().trim().replace(/[, _]/g, '');
        var contextLength = contextLengthRaw;
        if (contextLengthRaw) {
            var matchK = contextLengthRaw.match(/^(\d+\.?\d*)k$/i);
            var matchM = contextLengthRaw.match(/^(\d+\.?\d*)m$/i);
            contextLength = matchK ? Math.round(parseFloat(matchK[1]) * 1000) : matchM ? Math.round(parseFloat(matchM[1]) * 1000000) : parseInt(contextLengthRaw, 10);
        }
        if (contextLength) bodyObj.contextLength = contextLength;
        var concurrencyRaw = $('#llmConcurrency').val().trim();
        if (concurrencyRaw) {
            if (!/^\d+$/.test(concurrencyRaw)) { showToast(I18n.t('llm.concurrencyInvalid'), 'error'); return null; }
            var concurrency = parseInt(concurrencyRaw, 10);
            if (concurrency > 0) bodyObj.concurrency = concurrency;
        }
        var optionsText = $('#llmDefaultOptions').val().trim();
        if (optionsText) {
            try { bodyObj.defaultOptions = JSON.parse(optionsText); } catch (e) { showToast(I18n.t('llm.defaultOptionsInvalid'), 'error'); return null; }
        }
        // 输入类型总是提交：空列表表示清掉、改回不限制，后端不会继承旧值
        var modalitiesRaw = $('#llmInputModalities').val().trim();
        bodyObj.inputModalities = modalitiesRaw ? modalitiesRaw.split(/[,，\s]+/).filter(function (m) { return m; }) : [];
        // 编辑时保持 provider 关联（隐藏表单）
        var providerVal = $('#llmProvider').val();
        if (providerVal) {
            bodyObj.provider = providerVal;
        }
        return bodyObj;
    }

    function llmEditNameFunc(name) {
        showLlmFormView(I18n.t('llm.formTitle.edit'), true);
        $llmSaveBtn.text(I18n.t('llm.update'));
        resetLlmForm();
        llmEditName = name;

        $.get('/web/settings/llm/models/get?name=' + encodeURIComponent(name), function (resp) {
            if (resp.code === 200 && resp.data) {
                fillLlmForm(resp.data);
            } else {
                showToast(I18n.t('llm.fetchDetailFailed') + ': ' + (resp.message || I18n.t('toast.unknownError')), 'error');
            }
        }).fail(function () { showToast(I18n.t('toast.networkError'), 'error'); });
    }

    function llmToggleModel(name, enabled) {
        postJson('/web/settings/llm/models/toggle', { name: name, enabled: enabled }, function (resp) {
            if (resp.code !== 200) { showToast(I18n.t('toast.operateFailed') + ': ' + (resp.message || I18n.t('toast.unknownError')), 'error'); refreshLlmList(); }
            else { syncChatModelList(); refreshLlmList(); hintMoved(enabled); }
        });
    }

    function llmRemoveModel(name) {
        $.post('/web/settings/llm/models/remove?name=' + encodeURIComponent(name), function (resp) {
            if (resp.code === 200) {
                syncChatModelList();
                showLlmListView();
                refreshLlmList();
            } else { showToast(I18n.t('llm.deleteFailed') + ': ' + (resp.message || I18n.t('toast.unknownError')), 'error'); }
        }, 'json').fail(function () { showToast(I18n.t('llm.networkDeleteFailed'), 'error'); });
    }

    // LLM 按钮事件
    // 新建模型不再预填「通用 - 模型默认」：那三项是引擎级兜底值（未设置时由引擎下发），
    // 回写进模型配置会让「改通用默认」对已有模型不生效，且模型一旦落盘就永久固化。
    $('#llmBackBtn').on('click', function () { showLlmListView(); resetLlmForm(); });

    // 「到供应商修改」：连接字段由供应商管理
    $('#llmInheritEditBtn').on('click', function () {
        var name = llmEditProvider;
        if (!name || !providers()) return;
        resetLlmForm();
        providers().edit(name);
    });

    $llmSaveBtn.on('click', function () {
        var bodyObj = buildLlmBodyObj();
        if (!bodyObj) return;
        var isEdit = !!llmEditName;
        // 默认模型统一在「大模型」列表中设置
        var url = isEdit ? '/web/settings/llm/models/update' : '/web/settings/llm/models/add';
        if (isEdit) bodyObj.originalName = llmEditName;

        $llmSaveBtn.prop('disabled', true);
        $.ajax({ url: url, method: 'POST', data: JSON.stringify(bodyObj), contentType: 'application/json', dataType: 'json' })
            .done(function (resp) {
                if (resp.code === 200) {
                    syncChatModelList();
                    showToast(isEdit ? I18n.t('llm.updated') : I18n.t('llm.added'));
                    refreshLlmList({ highlight: bodyObj.name });
                    showLlmListView();
                    resetLlmForm();
                } else { showToast((isEdit ? I18n.t('llm.updateFailed') : I18n.t('llm.addFailed')) + ': ' + (resp.message || I18n.t('toast.unknownError')), 'error'); }
            })
            .fail(function () { showToast(I18n.t('toast.networkError'), 'error'); })
            .always(function () { $llmSaveBtn.prop('disabled', false); });
    });

    // LLM 表单 - 删除按钮
    $('#llmFormDeleteBtn').on('click', function () {
        var currentName = llmEditName;
        if (!currentName) return;
        layer.confirm(I18n.t('llm.deleteConfirm', { name: currentName }), { title: I18n.t('common.confirm'), btn: [I18n.t('common.delete'), I18n.t('common.cancel')], icon: 3, offset: '120px' }, function(index) {
            layer.close(index);
            llmRemoveModel(currentName);
        });
    });


    // LLM 测试连接：发一次真实对话请求（与「拉取模型列表」不同，它验证的是这个模型真的能用）
    $('#llmTestBtn').on('click', function () {
        var apiUrl = $('#llmApiUrl').val().trim();
        var model = $('#llmModel').val().trim();
        if (!apiUrl || !model) { showToast(I18n.t('llm.testRequired'), 'error'); return; }
        var optionsText = $('#llmDefaultOptions').val().trim();
        if (optionsText) {
            try { JSON.parse(optionsText); } catch (e) { showToast(I18n.t('llm.defaultOptionsInvalid'), 'error'); return; }
        }
        var $btn = $(this);
        var btnOriginal = $btn.html();
        $btn.prop('disabled', true).html('<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" style="animation:spin 1s linear infinite"><path d="M21 12a9 9 0 1 1-6.219-8.56"/></svg> ' + I18n.t('llm.testing'));
        $llmCheckResult.hide();

        // 编辑已有模型时密钥未回显：带上 originalName，后端用已存密钥
        var payload = { apiUrl: apiUrl, apiKey: $('#llmApiKey').val().trim(), standard: $('#llmStandard').val(), model: model, headers: JSON.stringify(readLlmHeaders()) };
        if (llmEditName) payload.originalName = llmEditName;
        $.ajax({ url: '/web/settings/llm/models/fetch', type: 'POST', contentType: 'application/json', data: JSON.stringify(payload), timeout: 30000, dataType: 'json' })
            .done(function (resp) {
                var ok = resp.code === 200;
                var msg = ok ? resp.data : (I18n.t('llm.testFailed') + ': ' + (resp.description || I18n.t('toast.unknownError')));
                showToast(msg, ok ? 'success' : 'error');
            })
                        .fail(function (jqXHR, textStatus) {
                var msg = textStatus === 'timeout' ? I18n.t('llm.testTimeout') : I18n.t('llm.testNetworkError');
                showToast(msg, 'error');
            })
            .always(function () { $btn.prop('disabled', false).html(btnOriginal); });
    });


    $('#llmFormatJsonBtn').on('click', function () {
        var $input = $('#llmDefaultOptions');
        var text = $input.val().trim();
        if (!text) { showToast(I18n.t('llm.jsonEmpty'), 'error'); return; }
        try {
            $input.val(JSON.stringify(JSON.parse(text), null, 2));
            showToast(I18n.t('llm.jsonFormatted'));
        } catch (e) {
            showToast(I18n.t('llm.defaultOptionsInvalid'), 'error');
        }
    });

    $('#llmDefaultOptions').on('blur', function () {
        var text = $(this).val().trim();
        if (!text) return;
        try { JSON.parse(text); }
        catch (e) { showToast(I18n.t('llm.defaultOptionsInvalid'), 'error'); }
    });

    // LLM Provider 切换时更新 API 地址 placeholder
    $('#llmStandard').on('change', function () {
        var selectedValue = $(this).val();
        var $ApiUrl = $('#llmApiUrl');
        switch (selectedValue) {
            case 'openai':
                $ApiUrl.attr('placeholder', 'https://api.openai.com');
                break;
            case 'openai-responses':
                $ApiUrl.attr('placeholder', 'https://api.openai.com');
                break;
            case 'anthropic':
                $ApiUrl.attr('placeholder', 'https://api.anthropic.com');
                break;
            case 'gemini':
            case 'google':
                $ApiUrl.attr('placeholder', 'https://generativelanguage.googleapis.com/v1beta/models/gemini-3-flash-preview:generateContent');
                break;
            case 'ollama':
                $ApiUrl.attr('placeholder', 'http://127.0.0.1:11434/api/chat');
                break;
            default:
                $ApiUrl.attr('placeholder', 'https://api.deepseek.com/v1/chat/completions');
        }
    });

    // LLM API Key 显示切换
    $('#llmApiKeyToggle').on('click', function () {
        var $input = $('#llmApiKey');
        if ($input.attr('type') === 'password') {
            $input.attr('type', 'text');
            $(this).html('<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19m-6.72-1.07a3 3 0 1 1-4.24-4.24"/><line x1="1" y1="1" x2="23" y2="23"/></svg>');
        } else {
            $input.attr('type', 'password');
            $(this).html('<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z"/><circle cx="12" cy="12" r="3"/></svg>');
        }
    });

    window._settingsLlm = {
        load: loadLlmList,
        // 页内操作后刷新（保留暂留的行）；供应商表单保存/删除/启停后调用
        refresh: refreshLlmList,
        reset: resetLlmForm,
        showList: showLlmListView,
        editModel: llmEditNameFunc
    };
})();
