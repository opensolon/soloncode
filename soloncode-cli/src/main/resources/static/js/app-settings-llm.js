/**
 * app-settings-llm.js — 设置面板子模块：「大模型 → 模型」页
 *
 * 列表按供应商分组（参考 DeepSeek Harness 的模型设置页）：每个供应商一张卡片，下面是它已选的模型；
 * 不属于任何供应商的模型归入「直连模型」。连接信息（地址、密钥、请求头）在供应商里统一维护，
 * 供应商生成的模型在编辑表单里只读这些字段。密钥只写：接口不返回明文，编辑时留空即沿用原密钥。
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

    // 模型总数超过该值时显示搜索框（同 pi-agent：模型少时搜索框只是干扰）
    var SEARCH_FROM = 12;

    var SVG_EDIT = '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7"/><path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z"/></svg>';

    // 列表 ⇄ 表单：整屏横向推屏（页签与列表作为一个整体一起滑走，表单从右侧推入）
    // 具体进/出由 core.llmPagerShow 切 class，这里只管两屏内部元素的显示
    function showLlmListView() { core.llmPagerShow('list'); $llmListView.show(); }
    function showLlmFormView(title, isEdit) { $('#providersFormView').hide(); $llmFormTitle.text(title || I18n.t('llm.formTitle.add')); $llmFormView.show(); $('#llmFormDeleteBtn').toggle(!!isEdit); core.llmPagerShow('form'); }

    // ==================== 模型页：按供应商分组的总览 ====================

    /**
     * 加载总览并渲染。opts.highlight 为供应商名或模型名：渲染后高亮并滚动到该处（保存后让用户立刻看到结果）。
     */
    function loadLlmList(opts) {
        if (opts && opts.highlight) pendingHighlight = opts.highlight;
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

    function renderModelRow(item, inProvider) {
        var name = item.name || '';
        var enabled = item.enabled !== false;
        // 供应商下的模型名是「供应商名-模型 id」，组内只显示模型 id；完整名放 title
        var display = inProvider ? (item.model || name) : name;
        var meta = [];
        var ctx = formatContextLength(item.contextLength);
        if (ctx) meta.push(ctx);
        if (!inProvider) {
            var host = hostOf(item.apiUrl);
            if (host) meta.push(host + (item.model ? ' / ' + item.model : ''));
            else if (item.model) meta.push(item.model);
            if (item.provider) meta.push(I18n.t('llm.group.orphan', { name: item.provider }));
        }
        if (Array.isArray(item.inputModalities) && item.inputModalities.indexOf('image') >= 0) {
            meta.push(I18n.t('provider.visionTag'));
        }
        var actions = '';
        if (item.isDefault) {
            actions += '<span class="llm-default-badge">' + escapeHtml(I18n.t('llm.defaultBadge')) + '</span>';
        } else if (enabled) {
            actions += '<button type="button" class="provider-model-text-btn llm-set-default">' + escapeHtml(I18n.t('llm.setDefault')) + '</button>';
        }
        actions += '<button type="button" class="settings-action-btn edit llm-edit-btn" title="' + escapeAttr(I18n.t('llm.edit')) + '">' + SVG_EDIT + '</button>'
            + '<label class="toggle-switch" title="' + escapeAttr(enabled ? I18n.t('llm.toggle.disable') : I18n.t('llm.toggle.enable')) + '">'
            + '<input type="checkbox" ' + (enabled ? 'checked' : '') + ' data-name="' + escapeAttr(name) + '" class="llm-toggle"/>'
            + '<span class="toggle-slider"></span></label>';
        var search = (name + ' ' + (item.model || '')).toLowerCase();
        return '<div class="llm-row' + (!enabled ? ' disabled' : '') + '" data-model="' + escapeAttr(name) + '" data-search="' + escapeAttr(search) + '" title="' + escapeAttr(name) + '">'
            + '<div class="llm-row-main"><span class="llm-row-name">' + escapeHtml(display) + '</span>'
            + (meta.length ? '<span class="llm-row-meta">' + escapeHtml(meta.join(' · ')) + '</span>' : '')
            + '</div><div class="llm-row-actions">' + actions + '</div></div>';
    }

    function renderProviderGroup(p) {
        var enabled = p.enabled !== false;
        var models = p.models || [];
        var metaParts = [];
        if (p.standard) metaParts.push(p.standard);
        var host = hostOf(p.apiUrl);
        if (host) metaParts.push(host);

        // 状态全用文字（不只靠颜色）：密钥是否配置、是否停用
        var status = '';
        if (!enabled) {
            status += '<span class="llm-group-state">' + escapeHtml(I18n.t('llm.group.disabled')) + '</span>';
        }
        status += p.keyConfigured
            ? '<span class="llm-group-state">' + escapeHtml(I18n.t('llm.group.keySet')) + '</span>'
            : '<span class="llm-group-state is-warn">' + escapeHtml(I18n.t('llm.group.keyMissing')) + '</span>';

        var body;
        if (!enabled) {
            body = '<div class="llm-group-hint">' + escapeHtml(I18n.t('llm.group.disabledHint', { n: models.length })) + '</div>';
        } else if (models.length === 0) {
            body = '<div class="llm-group-hint">' + escapeHtml(I18n.t('llm.group.noModels'))
                + ' <button type="button" class="provider-model-text-btn llm-group-edit">' + escapeHtml(I18n.t('llm.group.manageModels')) + '</button></div>';
        } else {
            body = models.map(function (m) { return renderModelRow(m, true); }).join('')
                + '<div class="llm-group-foot">' + escapeHtml(I18n.t('llm.group.selectedCount', { m: p.selectedCount || models.length, n: p.catalogCount || models.length }))
                + ' <button type="button" class="provider-model-text-btn llm-group-edit">' + escapeHtml(I18n.t('llm.group.manageModels')) + '</button></div>';
        }

        return '<section class="llm-group' + (enabled ? '' : ' is-disabled') + '" data-provider="' + escapeAttr(p.name) + '">'
            + '<div class="llm-group-head">'
            + '<div class="llm-group-title"><span class="llm-group-name">' + escapeHtml(p.name) + '</span>'
            + '<span class="llm-group-tag">' + escapeHtml(I18n.t('provider.title')) + '</span>'
            + (metaParts.length ? '<span class="llm-group-meta">' + escapeHtml(metaParts.join(' · ')) + '</span>' : '')
            + '</div>'
            + '<div class="llm-group-status">' + status + '</div>'
            + '<div class="llm-group-actions">'
            + '<button type="button" class="settings-action-btn edit llm-group-edit" title="' + escapeAttr(I18n.t('provider.editTitle')) + '">' + SVG_EDIT + '</button>'
            + '<label class="toggle-switch" title="' + escapeAttr(enabled ? I18n.t('provider.toggle.disable') : I18n.t('provider.toggle.enable')) + '">'
            + '<input type="checkbox" ' + (enabled ? 'checked' : '') + ' class="llm-provider-toggle"/>'
            + '<span class="toggle-slider"></span></label>'
            + '</div></div>'
            + '<div class="llm-group-body">' + body + '</div>'
            + '</section>';
    }

    function renderOverview(data) {
        var providers = data.providers || [];
        var direct = data.direct || [];
        var total = direct.length;
        providers.forEach(function (p) { total += (p.models || []).length; });

        var html;
        if (providers.length === 0 && direct.length === 0) {
            html = renderEmpty();
        } else {
            html = providers.map(renderProviderGroup).join('');
            if (direct.length) {
                html += '<section class="llm-group is-direct" data-provider="">'
                    + '<div class="llm-group-head"><div class="llm-group-title"><span class="llm-group-name">' + escapeHtml(I18n.t('llm.group.direct')) + '</span>'
                    + '<span class="llm-group-meta">' + escapeHtml(I18n.t('llm.group.directDesc')) + '</span></div></div>'
                    + '<div class="llm-group-body">' + direct.map(function (m) { return renderModelRow(m, false); }).join('') + '</div>'
                    + '</section>';
            }
            if (!data.defaultModel) {
                html = '<div class="llm-overview-tip">' + escapeHtml(I18n.t('llm.noDefaultTip')) + '</div>' + html;
            }
        }
        $llmModelList.html(html);
        $('#llmSearchWrap').toggle(total > SEARCH_FROM);
        applySearch();
        applyHighlight();
    }

    function applySearch() {
        var q = String($('#llmModelSearch').val() || '').trim().toLowerCase();
        var $groups = $llmModelList.find('.llm-group');
        if (!q || !$('#llmSearchWrap').is(':visible')) {
            $groups.show().find('.llm-row').show();
            return;
        }
        $groups.each(function () {
            var $g = $(this);
            var groupHit = String($g.attr('data-provider') || '').toLowerCase().indexOf(q) >= 0;
            var any = false;
            $g.find('.llm-row').each(function () {
                var hit = groupHit || String($(this).attr('data-search') || '').indexOf(q) >= 0;
                $(this).toggle(hit);
                if (hit) any = true;
            });
            $g.toggle(any || groupHit);
        });
    }

    function applyHighlight() {
        if (!pendingHighlight) return;
        var key = pendingHighlight;
        pendingHighlight = null;
        var $target = $llmModelList.find('.llm-group').filter(function () { return $(this).attr('data-provider') === key; });
        if (!$target.length) $target = $llmModelList.find('.llm-row').filter(function () { return $(this).attr('data-model') === key; });
        if (!$target.length) return;
        $target.addClass('is-highlight');
        if ($target[0].scrollIntoView) $target[0].scrollIntoView({ block: 'nearest' });
        setTimeout(function () { $target.removeClass('is-highlight'); }, 2000);
    }

    function setDefaultModel(name) {
        postJson('/web/settings/llm/models/default', { name: name }, function (resp) {
            if (resp.code === 200) {
                showToast(I18n.t('llm.defaultSet', { name: name }));
                syncChatModelList();
                loadLlmList();
            } else {
                showToast(I18n.t('toast.operateFailed') + ': ' + (resp.description || resp.message || I18n.t('toast.unknownError')), 'error');
            }
        });
    }

    function providers() { return window.settingsProviders; }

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

    // 总览事件委托（一次绑定，无需每次 render 后重绑）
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
            llmToggleModel(name, this.checked);
        })
        .on('click', '.llm-group-edit', function (e) {
            e.stopPropagation();
            var name = $(this).closest('.llm-group').attr('data-provider');
            if (name && providers()) providers().edit(name);
        })
        .on('change', '.llm-provider-toggle', function () {
            var name = $(this).closest('.llm-group').attr('data-provider');
            if (name && providers()) providers().toggle(name, this.checked, this);
        })
        .on('click', '.llm-start-card', function () {
            startAdd($(this).attr('data-add'));
        });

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
    $('#llmModelSearch').on('input', applySearch);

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
        $('#llmIsDefaultModel').prop('checked', false);
        $('#llmApiKey').attr('placeholder', 'sk-...');
        $('#llmAdvanced').prop('open', false);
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
        // 回显“设为默认模型”勾选状态
        $("#llmIsDefaultModel").prop("checked", !!item.isDefault);
        // 回显 provider（隐藏表单，编辑时保持关联）
        $('#llmProvider').val(item.provider || '');
        // 多模态：输入类型（逗号分隔）
        $('#llmInputModalities').val($.isArray(item.inputModalities) ? item.inputModalities.join(',') : '');
        setInherited(item.providerManaged ? item.provider : null);
        // 高级设置里已有值时展开，避免已配置的请求头等被藏起来（120s 是框架缺省超时，不算用户设置）
        var customTimeout = item.timeout && item.timeout !== '120s';
        var hasAdvanced = (item.headers && Object.keys(item.headers).length) || customTimeout || item.concurrency > 0 || item.defaultOptions;
        $('#llmAdvanced').prop('open', !!hasAdvanced);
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
            if (resp.code !== 200) { showToast(I18n.t('toast.operateFailed') + ': ' + (resp.message || I18n.t('toast.unknownError')), 'error'); loadLlmList(); }
            else { syncChatModelList(); loadLlmList(); }
        });
    }

    function llmRemoveModel(name) {
        $.post('/web/settings/llm/models/remove?name=' + encodeURIComponent(name), function (resp) {
            if (resp.code === 200) {
                syncChatModelList();
                showLlmListView();
                loadLlmList();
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
        var isDefaultModel = $('#llmIsDefaultModel').is(':checked');
        var url = isEdit ? '/web/settings/llm/models/update' : '/web/settings/llm/models/add';
        if (isDefaultModel) {
            url += (url.indexOf('?') === -1 ? '?' : '&') + 'isDefaultModel=true';
        }
        if (isEdit) bodyObj.originalName = llmEditName;

        $llmSaveBtn.prop('disabled', true);
        $.ajax({ url: url, method: 'POST', data: JSON.stringify(bodyObj), contentType: 'application/json', dataType: 'json' })
            .done(function (resp) {
                if (resp.code === 200) {
                    syncChatModelList();
                    showToast(isEdit ? I18n.t('llm.updated') : I18n.t('llm.added'));
                    loadLlmList({ highlight: bodyObj.name });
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
        reset: resetLlmForm,
        showList: showLlmListView,
        editModel: llmEditNameFunc,
        // 供应商表单据此预选「设为默认模型」（当前无默认模型时）
        defaultModel: function () { return lastOverview ? (lastOverview.defaultModel || '') : null; }
    };
})();
