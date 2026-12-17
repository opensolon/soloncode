/**
 * 供应商设置管理模块
 *
 * 负责供应商的增删改查、模型列表拉取等功能
 */
;(function () {
    'use strict';

    var core = window._settingsCore;
    var postJson = core.postJson;
    var escapeHtml = core.escapeHtml;
    var escapeAttr = core.escapeAttr;

    // ==================== 自定义请求头 ====================
    // 每行一个 "名称=值"，与 openapi 的自定义头部编辑方式保持一致
    function headersToText(headers) {
        if (!headers) {
            return '';
        }
        var lines = [];
        Object.keys(headers).forEach(function (k) {
            lines.push(k + '=' + headers[k]);
        });
        return lines.join('\n');
    }

    function textToHeaders(text) {
        var headers = {};
        (text || '').split('\n').forEach(function (line) {
            var trimmed = line.trim();
            if (!trimmed) {
                return;
            }
            var idx = trimmed.indexOf('=');
            if (idx <= 0) {
                return;
            }
            var key = trimmed.substring(0, idx).trim();
            var value = trimmed.substring(idx + 1).trim();
            if (key && value) {
                headers[key] = value;
            }
        });
        return headers;
    }

    // ==================== 状态管理 ====================
    var providers = [];
    var currentProvider = null; // 当前编辑的供应商（null 表示新增）
    var fetchedModels = []; // 已拉取的模型列表
    var ctxEdited = {}; // 本次在表单里显式改过上下文长度的模型 id -> token 数（保存时下发，只有这些会覆盖已有模型的值）
    var presets = null; // 常用供应商预设（首次打开添加表单时加载）
    var lastPresetName = ''; // 上次由预设填入的名称：用户没改过名称时，换预设跟着换
    var SEARCH_FROM = 12; // 模型数超过该值时显示搜索框

    // ==================== DOM 元素 ====================
    var $listView = $('#providersListView');
    var $formView = $('#providersFormView');
    var $providerList = $('#providerList');
    var $formTitle = $('#providerFormTitle');
    var $modelsList = $('#providerModelsList');
    var $modelsEmpty = $('#providerModelsEmpty');

    // ==================== 初始化 ====================
    function init() {
        bindEvents();
        loadProvidersList();
    }

    function bindEvents() {
        // 添加供应商按钮
        $('#providerAddBtn').on('click', function () {
            showForm(null);
        });

        // 返回按钮
        $('#providerBackBtn').on('click', function () {
            showList();
        });

        // 拉取模型列表
        $('#providerFetchModelsBtn').on('click', function () {
            fetchModels();
        });

        // 清空模型列表
        $('#providerClearModelsBtn').on('click', function () {
            if (fetchedModels.length === 0) return;
            layui.layer.confirm(I18n.t('provider.clearConfirm'), {
                btn: [I18n.t('provider.clearBtn'), I18n.t('common.cancel')],
                icon: 3
            }, function (index) {
                layui.layer.close(index);
                fetchedModels = [];
                renderModelsList();
            });
        });

        // 手动添加模型
        $('#providerAddModelBtn').on('click', function () {
            addManualModel();
        });

        // 模型列表 - 删除手动模型（阻止冒泡触发 label 勾选）
        $modelsList.on('click', '.provider-model-remove-btn', function (e) {
            e.preventDefault();
            e.stopPropagation();
            var modelId = $(this).closest('.provider-model-item').data('model-id');
            removeManualModel(modelId);
        });

        // 模型列表 - 点击编辑按钮就地编辑上下文长度（阻止冒泡触发 label 勾选）
        $modelsList.on('click', '.provider-model-ctx-btn', function (e) {
            e.preventDefault();
            e.stopPropagation();
            var modelId = $(this).closest('.provider-model-item').data('model-id');
            editModelContextLength(modelId);
        });

        // 保存按钮
        $('#providerSaveBtn').on('click', function () {
            saveProvider();
        });

        // 删除按钮
        $('#providerFormDeleteBtn').on('click', function () {
            deleteProvider();
        });

        // 编辑按钮（供应商列表项）
        $providerList.on('click', '.provider-edit-btn', function (e) {
            e.stopPropagation();
            var name = $(this).closest('.settings-list-item').data('name');
            editProvider(name);
        });

        // 点击列表项整行进入编辑
        $providerList.on('click', '.settings-list-item', function (e) {
            if ($(e.target).closest('.toggle-switch, .settings-action-btn, input').length) {
                return;
            }
            var name = $(this).data('name');
            editProvider(name);
        });

        // 启用/禁用开关
        $providerList.on('change', '.provider-toggle', function () {
            var name = $(this).closest('.settings-list-item').data('name');
            var enabled = $(this).prop('checked');
            toggleProvider(name, enabled, this);
        });

        // 模型列表 - 选中/取消复选框（纯前端状态，保存供应商时统一提交）
        $modelsList.on('change', '.provider-model-check', function () {
            var modelId = $(this).closest('.provider-model-item').data('model-id');
            var selected = $(this).prop('checked');
            setModelSelected(modelId, selected);
            $(this).closest('.provider-model-item').toggleClass('unselected', !selected);
            refreshDefaultModelOptions(false);
        });

        // 模型列表搜索（模型多时显示）
        $('#providerModelsSearch').on('input', function () { renderModelsList(); });

        // 常用供应商预设：预填名称、接口规范与地址
        $('#providerPreset').on('change', function () { applyPreset($(this).val()); });

        // 测试：用当前表单（草稿）的连接对一个模型发真实对话请求
        $('#providerTestBtn').on('click', function () { testProvider(); });

        // 批量选择：全选 / 反选（纯前端操作，保存时统一提交；有搜索词时只作用于筛出的模型）
        $('#providerModelsSelectAll, #providerModelsInvert').on('click', function () {
            var action = this.id;
            visibleModels().forEach(function (m) {
                var cur = m.selected !== false;
                if (action === 'providerModelsSelectAll') {
                    m.selected = true;
                } else if (action === 'providerModelsInvert') {
                    m.selected = !cur;
                }
            });
            renderModelsList();
        });
    }

    // ==================== 列表视图 ====================

    function getStandardAbbr(standard) {
        if (!standard) return '';
        return standard.split('-').map(function(p) { return p.charAt(0).toUpperCase(); }).join('');
    }

    function loadProvidersList() {
        $.ajax({
            url: '/web/settings/llm/providers',
            method: 'GET',
            success: function (res) {
                if (res.code === 200) {
                    providers = res.data || [];
                    renderProvidersList();
                }
            },
            error: function () {
                layui.layer.msg(I18n.t('provider.loadFailed'), { icon: 2, time: 3000, offset: '120px' });
            }
        });
    }

    function renderProvidersList() {
        var html = '';
        if (providers.length === 0) {
            html = '<div class="mcp-empty-state"><div class="mcp-empty-icon"><svg width="48" height="48" viewBox="0 0 24 24" fill="none" stroke="var(--text-secondary)" stroke-width="1.5"><circle cx="12" cy="12" r="3"/><path d="M12 1v6M12 17v6M4.22 4.22l4.24 4.24M15.54 15.54l4.24 4.24M1 12h6M17 12h6M4.22 19.78l4.24-4.24M15.54 8.46l4.24-4.24"/></svg></div><div class="mcp-empty-title">' + I18n.t('provider.empty') + '</div><div class="mcp-empty-desc">' + I18n.t('provider.emptyDesc') + '</div></div>';
        } else {
            providers.forEach(function (provider) {
                html += renderProviderItem(provider);
            });
        }
        $providerList.html(html);
    }

    function renderProviderItem(provider) {
        var models = provider.models || [];
        var n = models.length;
        var m = 0;
        // m 表示已勾选（selected）的模型数，直接读 provider 数据自带的 selected 字段
        models.forEach(function (model) {
            if (model.selected !== false) {
                m++;
            }
        });

        var countClass = 'provider-models-count';
        if (m === 0 && n > 0) {
            countClass += ' muted';
        }

        var modelsCountHtml = '<span class="' + countClass + '">' + I18n.t('provider.modelCount', {m: m, n: n}) + '</span>';

        return '<div class="settings-list-item' + (provider.enabled === false ? ' disabled' : '') + '" data-name="' + escapeAttr(provider.name) + '">' +
            '<div class="settings-list-icon">' + escapeHtml(getStandardAbbr(provider.standard) || 'F') + '</div>' +
            '<div class="settings-list-info">' +
                '<div class="settings-list-title">' +
                    '<span class="provider-title-name">' + escapeHtml(provider.name) + '</span>' +
                    '<span class="settings-inline-tag">[' + escapeHtml(provider.standard || 'openai') + ']</span>' +
                    modelsCountHtml +
                '</div>' +
                '<div class="settings-list-desc">' + escapeHtml(provider.apiUrl || I18n.t('provider.notConfigured')) + '</div>' +
            '</div>' +
            '<div class="settings-list-actions">' +
                '<button class="settings-action-btn edit provider-edit-btn" title="' + I18n.t('provider.edit') + '"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7"/><path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z"/></svg></button>' +
                '<label class="toggle-switch" title="' + (provider.enabled ? I18n.t('provider.toggle.disable') : I18n.t('provider.toggle.enable')) + '">' +
                    '<input type="checkbox" ' + (provider.enabled ? 'checked' : '') + ' data-name="' + escapeAttr(provider.name) + '" class="provider-toggle"/>' +
                    '<span class="toggle-slider"></span>' +
                '</label>' +
            '</div>' +
        '</div>';
    }

    // ==================== 表单视图 ====================
    function showForm(provider) {
        currentProvider = provider;
        fetchedModels = (provider && provider.models) ? provider.models.slice() : [];

        // 整屏推屏：表单从右侧推入，页签与列表一起滑走（列表保持可见，等动画结束由非当前屏隐藏）
        $('#llmFormView').hide();
        $formView.show();
        window._settingsCore.llmPagerShow('form');

        // 设置标题
        $formTitle.text(I18n.t(provider ? 'provider.editTitle' : 'provider.addTitle'));
        $('#providerFormDeleteBtn').toggle(!!provider);

        // 填充表单
        $('#providerName').val(provider ? provider.name : '').prop('readonly', !!provider);
        $('#providerStandard').val(provider ? provider.standard : 'openai');
        $('#providerApiUrl').val(provider ? provider.apiUrl : '');
        // 密钥只写：不回显明文，留空保存即沿用原密钥
        $('#providerApiKey').val('').attr('placeholder', provider && provider.keyConfigured
            ? I18n.t('llm.apiKeyKept', { preview: provider.keyPreview || '' }) : 'sk-xxx');
        $('#providerHeaders').val(headersToText(provider ? provider.headers : null));
        // 高级设置里已有值时展开
        $('#providerAdvanced').prop('open', !!(provider && provider.headers && Object.keys(provider.headers).length));
        $('#providerModelsSearch').val('');
        $('#providerTestResult').hide().text('');
        ctxEdited = {};
        lastPresetName = '';

        // 预设只在添加时出现
        $('#providerPresetRow').toggle(!provider);
        $('#providerPreset').val('');
        if (!provider) loadPresets();

        // 渲染模型列表（同步状态基于 currentProvider.models，无需额外拉取）
        renderModelsList();
        refreshDefaultModelOptions(true);
    }

    // ==================== 预设 ====================
    function loadPresets() {
        if (presets) return;
        $.get('/web/settings/llm/presets', function (res) {
            if (res.code !== 200 || !Array.isArray(res.data)) return;
            presets = res.data;
            var $sel = $('#providerPreset');
            $sel.find('option[data-preset]').remove();
            presets.forEach(function (p) {
                $sel.append('<option data-preset="1" value="' + escapeAttr(p.id) + '">' + escapeHtml(p.label) + '</option>');
            });
        });
    }

    function applyPreset(id) {
        var p = null;
        (presets || []).forEach(function (x) { if (x.id === id) p = x; });
        if (!p) return;
        var $name = $('#providerName');
        var curName = String($name.val() || '').trim();
        if (!curName || curName === lastPresetName) {
            $name.val(p.name);
            lastPresetName = p.name;
        }
        $('#providerStandard').val(p.standard || 'openai');
        $('#providerApiUrl').val(p.apiUrl || '');
        $('#providerApiKey').attr('placeholder', p.keyRequired === false ? I18n.t('provider.keyOptional') : 'sk-xxx');
        $('#providerApiKey').trigger('focus');
    }

    // ==================== 默认模型 ====================
    function selectedModelIds() {
        return fetchedModels.filter(function (m) { return m.selected !== false; }).map(function (m) { return m.id; });
    }

    /**
     * 刷新「设为默认模型」下拉：选项为已勾选模型。
     * initial=true（打开表单）时：当前默认模型属于本供应商就预选它；当前没有默认模型就预选第一个已勾选模型。
     */
    function refreshDefaultModelOptions(initial) {
        var $sel = $('#providerDefaultModel');
        var prev = $sel.val();
        var ids = selectedModelIds();
        $sel.find('option[data-model]').remove();
        ids.forEach(function (id) {
            $sel.append('<option data-model="1" value="' + escapeAttr(id) + '">' + escapeHtml(id) + '</option>');
        });

        var want = prev;
        if (initial) {
            want = '';
            var llm = window._settingsLlm;
            var cur = llm && typeof llm.defaultModel === 'function' ? llm.defaultModel() : null;
            var prefix = currentProvider ? currentProvider.name + '-' : null;
            if (cur && prefix && cur.indexOf(prefix) === 0 && ids.indexOf(cur.substring(prefix.length)) >= 0) {
                want = cur.substring(prefix.length);
            } else if (cur === '' && ids.length) {
                want = ids[0];
            }
            $sel.data('autoPick', cur === '');
        } else if ((!want || ids.indexOf(want) < 0) && $sel.data('autoPick') && ids.length) {
            // 没有默认模型时，跟着勾选结果保持「第一个已勾选模型」
            want = ids[0];
        }
        $sel.val(ids.indexOf(want) >= 0 ? want : '');
    }

    // ==================== 测试 ====================
    function testProvider() {
        var apiUrl = String($('#providerApiUrl').val() || '').trim();
        if (!apiUrl) {
            layui.layer.msg(I18n.t('provider.apiUrlRequired'), { icon: 0, time: 2200, offset: '120px' });
            return;
        }
        var model = $('#providerDefaultModel').val() || selectedModelIds()[0];
        if (!model) {
            layui.layer.msg(I18n.t('provider.testNeedModel'), { icon: 0, time: 3000, offset: '120px' });
            return;
        }
        var $btn = $('#providerTestBtn');
        var $result = $('#providerTestResult');
        $btn.prop('disabled', true);
        $result.removeClass('is-ok is-fail').text(I18n.t('provider.testing', { model: model })).show();
        var body = {
            apiUrl: apiUrl,
            apiKey: $('#providerApiKey').val(),
            standard: $('#providerStandard').val(),
            headers: textToHeaders($('#providerHeaders').val()),
            model: model
        };
        if (currentProvider) body.name = currentProvider.name;
        $.ajax({
            url: '/web/settings/llm/providers/test',
            method: 'POST',
            contentType: 'application/json',
            data: JSON.stringify(body),
            timeout: 60000,
            success: function (res) {
                if (res.code === 200) {
                    $result.addClass('is-ok').text(I18n.t('provider.testOk', { model: model, ms: (res.data && res.data.latencyMs) || 0 }));
                } else {
                    $result.addClass('is-fail').text(I18n.t('provider.testFail', { model: model, message: res.description || res.msg || I18n.t('toast.unknownError') }));
                }
            },
            error: function (xhr, textStatus) {
                $result.addClass('is-fail').text(textStatus === 'timeout' ? I18n.t('llm.testTimeout') : I18n.t('llm.testNetworkError'));
            },
            complete: function () { $btn.prop('disabled', false); }
        });
    }

    function showList() {
        $listView.show();
        window._settingsCore.llmPagerShow('list');
        currentProvider = null;
        fetchedModels = [];
        ctxEdited = {};
        loadProvidersList();
    }

    // ==================== 模型列表 ====================
    function addManualModel() {
        var dialogHtml = '<div class="model-add-overlay" id="modelAddOverlay">'
            + '<div class="model-add-dialog">'
            + '<div class="model-add-header">'
            + '<span class="model-add-title">' + I18n.t('provider.models.addTitle') + '</span>'
            + '<button class="model-add-close" id="modelAddClose">&times;</button>'
            + '</div>'
            + '<div class="model-add-body">'
            + '<div class="form-group">'
            + '<label>' + I18n.t('provider.modelName') + ' <span class="required">*</span></label>'
            + '<input type="text" id="manualModelName" placeholder="' + I18n.t('provider.modelNamePlaceholder') + '">'
            + '</div>'
            + '<div class="form-group">'
            + '<label>' + I18n.t('provider.contextLength') + '</label>'
            + '<input type="text" id="manualModelTokens" inputmode="numeric" placeholder="' + I18n.t('provider.contextLengthPlaceholder') + '" list="manualContextLengthList" autocomplete="off">'
            + '<datalist id="manualContextLengthList">'
            + '<option value="128k">'
            + '<option value="256k">'
            + '<option value="512k">'
+ '<option value="1m">'
            + '</datalist>'
            + '</div>'
            + '</div>'
            + '<div class="model-add-footer">'
            + '<button class="btn-secondary" id="modelAddCancel">' + I18n.t('common.cancel') + '</button>'
            + '<button class="btn-primary" id="modelAddConfirm">' + I18n.t('provider.confirmAdd') + '</button>'
            + '</div>'
            + '</div>'
            + '</div>';

        $('body').append(dialogHtml);

        var $overlay = $('#modelAddOverlay');

        function doAdd() {
            // 模型名原样保留（含 [1m]/[256k] 后缀），后缀解析统一由服务端处理
            var modelId = $overlay.find('#manualModelName').val().trim();
            var maxTokens = $overlay.find('#manualModelTokens').val().trim();

            if (!modelId) {
                layui.layer.msg(I18n.t('provider.modelNameRequired'), { icon: 0, time: 2200, offset: '120px' });
                return;
            }

            var exists = fetchedModels.some(function (m) {
                return m.id === modelId;
            });
            if (exists) {
                layui.layer.msg(I18n.t('provider.modelExists', {name: modelId}), { icon: 0, time: 2200, offset: '120px' });
                return;
            }

            var newModel = { id: modelId, manual: true };
            // 解析用户单独填写的上下文长度（模型名后缀由服务端解析，优先级更高）
            if (maxTokens) {
                var trimmed = maxTokens.replace(/[, _]/g, '');
                var matchK = trimmed.match(/^(\d+\.?\d*)k$/i);
                var matchM = trimmed.match(/^(\d+\.?\d*)m$/i);
                if (matchK) {
                    newModel.maxInputTokens = Math.round(parseFloat(matchK[1]) * 1000);
                } else if (matchM) {
                    newModel.maxInputTokens = Math.round(parseFloat(matchM[1]) * 1000000);
                } else if (parseInt(trimmed) > 0) {
                    newModel.maxInputTokens = parseInt(trimmed);
                }
            }
            fetchedModels.push(newModel);
            renderModelsList();
            $overlay.remove();
        }

        $('#modelAddConfirm').on('click', doAdd);
        $('#modelAddCancel, #modelAddClose').on('click', function() {
            $overlay.remove();
        });
        $overlay.on('click', function(e) {
            if (e.target === this) $overlay.remove();
        });
        $overlay.on('keydown', 'input', function(e) {
            if (e.key === 'Enter' && !isInputComposing(e)) {
                e.preventDefault();
                doAdd();
            }
        });
        setTimeout(function() {
            $overlay.find('#manualModelName').focus();
        }, 100);
    }

    function removeManualModel(modelId) {
        fetchedModels = fetchedModels.filter(function (m) {
            return m.id !== modelId;
        });
        renderModelsList();
    }

    function setFetchModelsLoading(loading) {
        var $btn = $('#providerFetchModelsBtn');
        if (loading) {
            $btn.prop('disabled', true).attr('aria-busy', 'true').html('<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" style="animation:spin 1s linear infinite"><path d="M21 12a9 9 0 1 1-6.219-8.56"/></svg>');
        } else {
            $btn.prop('disabled', false).attr('aria-busy', 'false').html('<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><polyline points="23 4 23 10 17 10"/><path d="M20.49 15a9 9 0 1 1-2.12-9.36L23 10"/></svg>');
        }
    }

    // 后端拉取失败原因 -> 提示文案：404 类“不支持列表接口”与“拉取失败”处置方式不同，不能共用一句提示
    // 地址填错的表现有多种（域名不存在、端口无监听、连得上不响应、协议写反），处置动作不同，需分开提示
    var FETCH_REASON_TIPS = {
        INVALID_URL: { key: 'provider.fetchInvalidUrl', icon: 0, time: 5000 },
        NOT_SUPPORTED: { key: 'provider.fetchNotSupported', icon: 0, time: 5000 },
        AUTH_FAILED: { key: 'provider.fetchAuthFailed', icon: 2, time: 4000 },
        RATE_LIMITED: { key: 'provider.fetchRateLimited', icon: 0, time: 4000 },
        UPSTREAM_ERROR: { key: 'provider.fetchUpstreamError', icon: 2, time: 4000 },
        BAD_STATUS: { key: 'provider.fetchBadStatus', icon: 2, time: 4500 },
        CONNECT_TIMEOUT: { key: 'provider.fetchConnectTimeout', icon: 2, time: 5000 },
        READ_TIMEOUT: { key: 'provider.fetchReadTimeout', icon: 2, time: 4500 },
        TIMEOUT: { key: 'provider.fetchTimeout', icon: 2, time: 4000 },
        DNS_FAILED: { key: 'provider.fetchDnsFailed', icon: 2, time: 5000 },
        CONNECT_REFUSED: { key: 'provider.fetchConnectRefused', icon: 2, time: 5000 },
        TLS_ERROR: { key: 'provider.fetchTlsError', icon: 2, time: 5000 },
        NETWORK_ERROR: { key: 'provider.fetchNetworkError', icon: 2, time: 4500 },
        INVALID_RESPONSE: { key: 'provider.fetchInvalidResponse', icon: 2, time: 4500 },
        UNKNOWN: { key: 'provider.fetchListFailedKeepExisting', icon: 2, time: 4000 }
    };

    // 从业务失败响应中取出失败原因（后端不输出面向用户的文案，文案统一由前端 i18n 提供）
    function getFetchFailureTip(res) {
        var data = res && res.data;
        if (typeof data === 'string') {
            try { data = JSON.parse(data); } catch (e) { data = null; }
        }

        var reason = data && data.reason;
        var tip = reason && FETCH_REASON_TIPS[reason];
        if (!tip) {
            // Result 序列化字段为 description，兼容 msg 以防接口差异
            var raw = res && (res.description || res.msg);
            return {
                text: raw || I18n.t('provider.fetchListFailedKeepExisting'),
                icon: 2,
                time: 4000
            };
        }

        var status = (data && data.status) || 0;
        return {
            text: I18n.t(tip.key, { status: status }),
            icon: tip.icon,
            time: tip.time
        };
    }

    function getFetchErrorMessage(xhr, textStatus) {
        if (textStatus === 'timeout' || xhr.status === 408 || xhr.status === 504) return I18n.t('provider.fetchTimeout');
        if (xhr.status === 401 || xhr.status === 403) return I18n.t('provider.fetchAuthFailed');
        if (xhr.status === 404) return I18n.t('provider.fetchEndpointNotFound');
        if (xhr.responseJSON && (xhr.responseJSON.description || xhr.responseJSON.msg)) {
            return xhr.responseJSON.description || xhr.responseJSON.msg;
        }
        return I18n.t('provider.fetchListFailedKeepExisting');
    }


    // 地址明显非法时不用发请求：缺协议、协议拼错、粘贴带空白或全角字符都属于可即时判定的情况
    function isHttpUrl(value) {
        if (!/^https?:\/\//i.test(value)) return false;
        if (/[\s\u3000\uFF1A\uFF0F]/.test(value)) return false;
        var host = value.replace(/^https?:\/\//i, '').split(/[\/?#]/)[0];
        return host.length > 0;
    }

    function fetchModels() {
        var apiUrl = String($('#providerApiUrl').val() || '').trim();
        var apiKey = $('#providerApiKey').val();
        var standard = $('#providerStandard').val();
        var headers = textToHeaders($('#providerHeaders').val());

        if (!apiUrl) {
            layui.layer.msg(I18n.t('provider.apiUrlRequired'), { icon: 0, time: 2200, offset: '120px' });
            return;
        }
        if (!isHttpUrl(apiUrl)) {
            layui.layer.msg(I18n.t('provider.fetchInvalidUrl'), { icon: 0, time: 4000, offset: '120px' });
            return;
        }

        setFetchModelsLoading(true);

        $.ajax({
            url: '/web/settings/llm/providers/fetch',
            method: 'POST',
            timeout: 20000,
            data: {
                apiUrl: apiUrl,
                apiKey: apiKey,
                standard: standard,
                headers: JSON.stringify(headers),
                // 编辑已有供应商时密钥未回显：带上名称，后端用已存密钥
                name: currentProvider ? currentProvider.name : ''
            },
            success: function (res) {
                if (res.code === 200) {
                    try {
                        var data = typeof res.data === 'string' ? JSON.parse(res.data) : res.data;
                        var models = Array.isArray(data) ? data : (data && (data.data || data.models));
                        if (!Array.isArray(models)) throw new Error('model list is not an array');
                        var previousModels = fetchedModels.slice();
                        var previousRemoteCount = previousModels.filter(function (m) { return m.manual !== true; }).length;
                        var manualModels = previousModels.filter(function (m) { return m.manual === true; });
                        // 旧模型索引：拉取时继承用户已设置的值（上下文长度手填值、勾选状态）
                        var prevById = Object.create(null);
                        fetchedModels.forEach(function (m) { prevById[m.id] = m; });
                        var seenIds = Object.create(null);
                        var fetchedMapped = [];
                        models.forEach(function (m) {
                            var id = String((m && (m.id || m.name)) || (typeof m === 'string' ? m : '')).trim();
                            if (!id || seenIds[id]) return;
                            seenIds[id] = true;
                            var incomingMax = m.maxInputTokens || m.max_input_tokens || m.contextLength || m.context_length || 0;
                            var incomingMaxOut = m.maxTokens || m.max_tokens || 0;
                            var prev = prevById[id];
                            fetchedMapped.push({
                                id: id,
                                displayName: m && (m.displayName || m.display_name) || '',
                                ownedBy: m && (m.ownedBy || m.owned_by) || '',
                                type: m && m.type || '',
                                // 拉来的值为空则保留用户此前设置的值，避免手填的上下文长度被清空
                                maxInputTokens: incomingMax || (prev ? prev.maxInputTokens : 0) || 0,
                                maxTokens: incomingMaxOut || (prev ? prev.maxTokens : 0) || 0,
                                // 可输入类型：本次拉到的优先（接口或 models.dev），没有则保留此前的
                                inputModalities: (m && Array.isArray(m.inputModalities) && m.inputModalities.length) ? m.inputModalities : (prev ? prev.inputModalities : undefined),
                                selected: prev ? prev.selected : undefined,
                                manual: false
                            });
                        });
                        // 有效远程模型数：以过滤去重后的结果为准，响应条数不能代表可用模型数
                        var fetchedRemoteCount = fetchedMapped.length;
                        // 返回了数据但没有一条可识别（如 id 全为空），按格式不兼容提示
                        var invalidResponse = fetchedRemoteCount === 0 && models.length > 0;
                        // 空响应不覆盖已有远程模型，避免临时异常导致模型配置消失。
                        if (fetchedRemoteCount === 0 && previousRemoteCount > 0) {
                            fetchedModels = previousModels;
                            renderModelsList();
                            layui.layer.msg(I18n.t(invalidResponse ? 'provider.fetchInvalidModels' : 'provider.fetchEmptyKeepExisting'), { icon: 0, time: 4000, offset: '120px' });
                            return;
                        }

                        var fetchedIds = Object.create(null);
                        fetchedMapped.forEach(function (m) { fetchedIds[m.id] = m; });
                        manualModels.forEach(function (mm) {
                            if (fetchedIds[mm.id]) {
                                fetchedIds[mm.id].manual = true;
                                if (mm.displayName) {
                                    fetchedIds[mm.id].displayName = mm.displayName;
                                }
                                if (mm.ownedBy) {
                                    fetchedIds[mm.id].ownedBy = mm.ownedBy;
                                }
                                if (mm.maxInputTokens) {
                                    fetchedIds[mm.id].maxInputTokens = mm.maxInputTokens;
                                }
                                if (mm.maxTokens) {
                                    fetchedIds[mm.id].maxTokens = mm.maxTokens;
                                }
                            } else {
                                fetchedMapped.push(mm);
                            }
                        });
                        fetchedModels = fetchedMapped;
                        renderModelsList();
                        if (fetchedRemoteCount === 0) {
                            layui.layer.msg(I18n.t(invalidResponse ? 'provider.fetchInvalidModels' : 'provider.fetchEmpty'), { icon: 0, time: 3500, offset: '120px' });
                        } else {
                            layui.layer.msg(I18n.t('provider.fetchOk', {n: fetchedRemoteCount}), { icon: 1, time: 2200, offset: '120px' });
                        }
                    } catch (e) {
                        layui.layer.msg(I18n.t('provider.fetchParseFailed'), { icon: 2, time: 3000, offset: '120px' });
                    }
                } else {
                    var tip = getFetchFailureTip(res);
                    layui.layer.msg(tip.text, { icon: tip.icon, time: tip.time, offset: '120px' });
                }
            },
            error: function (xhr, textStatus) {
                layui.layer.msg(getFetchErrorMessage(xhr, textStatus), { icon: 2, time: 3500, offset: '120px' });
            },
            complete: function () { setFetchModelsLoading(false); }
        });
    }


    // 有搜索词时只显示匹配的模型
    function visibleModels() {
        var q = String($('#providerModelsSearch').val() || '').trim().toLowerCase();
        if (!q || fetchedModels.length <= SEARCH_FROM) return fetchedModels;
        return fetchedModels.filter(function (m) { return String(m.id).toLowerCase().indexOf(q) >= 0; });
    }

    function renderModelsList() {
        $('#providerModelsSearchWrap').toggle(fetchedModels.length > SEARCH_FROM);
        refreshDefaultModelOptions(false);
        if (fetchedModels.length === 0) {
            $modelsEmpty.show();
            $modelsList.hide();
            return;
        }

        $modelsEmpty.hide();
        $modelsList.show();

        var html = '';
        visibleModels().forEach(function (model) {
            // 选中状态为前端内存状态（model.selected），默认选中
            var selected = model.selected !== false;

            var manualTag = model.manual ? '<span class="provider-model-manual-tag">' + I18n.t('provider.manualTag') + '</span>' : '';
            var removeBtn = model.manual
                ? '<button class="provider-model-remove-btn icon-btn-delete" title="' + I18n.t('provider.remove') + '">' + SVG_TRASH + '</button>'
                : '';
            // 上下文长度：只读显示（info 区的模型属性字段），有值显示如 1m/256k，无值显示占位
            var contextView = (model.maxInputTokens && model.maxInputTokens > 0)
                ? '<span class="provider-model-ctx-view">' + escapeHtml(formatContextLength(model.maxInputTokens)) + '</span>'
                : '<span class="provider-model-ctx-view provider-model-ctx-empty">—</span>';
            // 上下文长度：编辑按钮（actions 区的纯操作动作）
            var ctxEditBtn = '<button class="provider-model-ctx-btn" title="' + escapeAttr(I18n.t('provider.contextEditTip')) + '"><svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7"/><path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z"/></svg></button>';
            // actions 区回归纯按钮：编辑长度 + 删除
            var actionsHtml = '<div class="provider-model-actions">' + ctxEditBtn + removeBtn + '</div>';
            // 可看图标记：可输入类型含 image 时显示，title 列出全部类型
            var modalities = Array.isArray(model.inputModalities) ? model.inputModalities : [];
            var visionTag = modalities.indexOf('image') >= 0
                ? '<span class="provider-model-vision-tag" title="' + escapeAttr(modalities.join(', ')) + '">' + escapeHtml(I18n.t('provider.visionTag')) + '</span>'
                : '';
            html += '<label class="provider-model-item' + (!selected ? ' unselected' : '') + '" data-model-id="' + escapeAttr(model.id) + '">' +
                '<input type="checkbox" ' + (selected ? 'checked' : '') + ' class="provider-model-check"/>' +
                '<div class="provider-model-info">' +
                    '<span class="provider-model-name">' + escapeHtml(model.id) + '</span>' +
                    manualTag +
                    visionTag +
                    contextView +
                '</div>' +
                actionsHtml +
            '</label>';
        });
        $modelsList.html(html);
    }

    // 更新指定模型的选中状态（仅内存，保存供应商时随模型列表一并提交）
    function setModelSelected(modelId, selected) {
        for (var i = 0; i < fetchedModels.length; i++) {
            if (fetchedModels[i].id === modelId) {
                fetchedModels[i].selected = selected;
                break;
            }
        }
    }

    // 将 token 数格式化为紧凑显示（如 1000000 -> 1m，256000 -> 256k）
    function formatContextLength(cl) {
        if (cl >= 1000000 && cl % 1000000 === 0) {
            return (cl / 1000000) + 'm';
        } else if (cl >= 1000) {
            return (cl % 1000 === 0 ? (cl / 1000) + 'k' : (cl / 1000).toFixed(1).replace(/\.0$/, '') + 'k');
        }
        return String(cl);
    }

    // 解析用户输入的上下文长度，支持 128k / 1m / 1M / 32000 等写法，返回 token 数（非法返回 null）
    function parseContextLength(input) {
        if (input == null) return null;
        var s = String(input).trim().toLowerCase().replace(/[,_\s]/g, '');
        if (s === '') return 0; // 空 = 清除
        var m = s.match(/^(\d+(?:\.\d+)?)(k|m)?$/);
        if (!m) return null;
        var num = parseFloat(m[1]);
        if (isNaN(num)) return null;
        if (m[2] === 'k') num *= 1000;
        else if (m[2] === 'm') num *= 1000000;
        num = Math.round(num);
        return num < 0 ? null : num;
    }

    // 更新指定模型的上下文长度（0 或 null 视为清除）
    function setModelContextLength(modelId, tokens) {
        for (var i = 0; i < fetchedModels.length; i++) {
            if (fetchedModels[i].id === modelId) {
                if (tokens && tokens > 0) {
                    fetchedModels[i].maxInputTokens = tokens;
                } else {
                    delete fetchedModels[i].maxInputTokens;
                }
                break;
            }
        }
    }

    // 弹出上下文长度编辑框（支持 128k / 1m 等简写，空值清除，内置常用预设）
    function editModelContextLength(modelId) {
        var cur = null;
        for (var i = 0; i < fetchedModels.length; i++) {
            if (fetchedModels[i].id === modelId) {
                cur = fetchedModels[i].maxInputTokens || null;
                break;
            }
        }
        var curStr = cur ? formatContextLength(cur) : '';
        var presets = ['128k', '256k', '512k', '1m'];
        var presetHtml = presets.map(function (p) {
            return '<button type="button" class="provider-ctx-preset" data-val="' + p + '">' + p + '</button>';
        }).join('');
        var content = '<div class="provider-ctx-editor">' +
            '<input type="text" id="providerCtxInput" class="provider-ctx-input" value="' + escapeAttr(curStr) + '" placeholder="' + escapeAttr(I18n.t('provider.contextPlaceholder')) + '" autocomplete="off"/>' +
            '<div class="provider-ctx-presets">' + presetHtml + '</div>' +
            '<div class="provider-ctx-hint">' + escapeHtml(I18n.t('provider.contextHint')) + '</div>' +
        '</div>';
        layui.layer.open({
            type: 1,
            title: I18n.t('provider.contextEditTitle'),
            content: content,
            area: ['320px', 'auto'],
            btn: [I18n.t('common.confirm'), I18n.t('common.cancel')],
            success: function (layero) {
                var $input = layero.find('#providerCtxInput');
                $input.focus();
                layero.find('.provider-ctx-preset').on('click', function () {
                    $input.val($(this).data('val'));
                });
                $input.on('keydown', function (e) {
                    if (e.keyCode === 13) {
                        layero.find('.layui-layer-btn0').trigger('click');
                    }
                });
            },
            yes: function (index, layero) {
                var raw = layero.find('#providerCtxInput').val();
                var tokens = parseContextLength(raw);
                if (tokens === null) {
                    layui.layer.msg(I18n.t('provider.contextInvalid'), { icon: 2, time: 3000, offset: '120px' });
                    return;
                }
                setModelContextLength(modelId, tokens);
                // 显式改过的值在保存时下发，覆盖已有模型的上下文长度（其它情况同步不覆盖用户在模型页设的值）
                if (tokens > 0) ctxEdited[modelId] = tokens; else delete ctxEdited[modelId];
                layui.layer.close(index);
                renderModelsList();
            }
        });
    }

    // ==================== CRUD 操作 ====================
    function editProvider(name) {
        $.ajax({
            url: '/web/settings/llm/providers/get',
            method: 'GET',
            data: { name: name },
            success: function (res) {
                if (res.code === 200) {
                    showForm(res.data);
                } else {
                    layui.layer.msg((res.description || res.msg) || I18n.t('provider.loadDetailFailed'), { icon: 2, time: 3000, offset: '120px' });
                }
            },
            error: function () {
                layui.layer.msg(I18n.t('provider.loadDetailFailed'), { icon: 2, time: 3000, offset: '120px' });
            }
        });
    }

    function saveProvider() {
        var name = $('#providerName').val();
        var standard = $('#providerStandard').val();
        var apiUrl = $('#providerApiUrl').val();
        var apiKey = $('#providerApiKey').val();
        var headers = textToHeaders($('#providerHeaders').val());
        var models = fetchedModels.map(function (m) {
            var model = { id: m.id, manual: m.manual || false };
            if (m.displayName) {
                model.displayName = m.displayName;
            }
            if (m.ownedBy) {
                model.ownedBy = m.ownedBy;
            }
            if (m.type) {
                model.type = m.type;
            }
            if (m.maxInputTokens) {
                model.maxInputTokens = m.maxInputTokens;
            }
            if (m.maxTokens) {
                model.maxTokens = m.maxTokens;
            }
            if (Array.isArray(m.inputModalities) && m.inputModalities.length) {
                model.inputModalities = m.inputModalities;
            }
            model.selected = m.selected !== false;
            return model;
        });

        if (!name) {
            layui.layer.msg(I18n.t('provider.nameRequired'), { icon: 0, time: 2200, offset: '120px' });
            return;
        }
        if (!apiUrl) {
            layui.layer.msg(I18n.t('provider.apiUrlRequired'), { icon: 0, time: 2200, offset: '120px' });
            return;
        }

        var data = {
            name: name,
            standard: standard,
            apiUrl: apiUrl,
            // 编辑时留空 = 沿用原密钥（后端处理）
            apiKey: apiKey,
            headers: headers,
            scope: 'user',
            models: models,
            enabled: true
        };

        // 如果是编辑模式，添加 originalName
        if (currentProvider) {
            data.originalName = currentProvider.name;
            data.enabled = currentProvider.enabled !== false;
        }

        var isEdit = !!currentProvider;
        var url = isEdit ? '/web/settings/llm/providers/update' : '/web/settings/llm/providers/add';
        var syncOpts = { ctxOverrides: $.extend({}, ctxEdited), defaultModelId: $('#providerDefaultModel').val() || '' };
        var $saveBtn = $('#providerSaveBtn').prop('disabled', true);

        $.ajax({
            url: url,
            method: 'POST',
            contentType: 'application/json',
            data: JSON.stringify(data),
            success: function (res) {
                if (res.code === 200) {
                    // 供应商落盘后同步到模型列表；同步结果决定提示与去向，失败要明确告诉用户
                    syncModelsToLlm(name, syncOpts, function (ok, message) {
                        $saveBtn.prop('disabled', false);
                        if (ok) {
                            layui.layer.msg(I18n.t(isEdit ? 'provider.updated' : 'provider.added'), { icon: 1, time: 2200, offset: '120px' });
                        } else {
                            layui.layer.msg(I18n.t('provider.syncFailed', { message: message || I18n.t('toast.unknownError') }), { icon: 2, time: 5000, offset: '120px' });
                        }
                        showList();
                        refreshAfterChange(name);
                    });
                } else {
                    $saveBtn.prop('disabled', false);
                    layui.layer.msg((res.description || res.msg) || I18n.t('toast.saveFailed'), { icon: 2, time: 3000, offset: '120px' });
                }
            },
            error: function () {
                $saveBtn.prop('disabled', false);
                layui.layer.msg(I18n.t('toast.saveFailed'), { icon: 2, time: 3000, offset: '120px' });
            }
        });
    }

    // 模型页与对话模型选择器刷新（highlight：模型页高亮该供应商卡片）
    function refreshAfterChange(highlight) {
        if (window._settingsLlm) {
            window._settingsLlm.load(highlight ? { highlight: highlight } : undefined);
        }
        if (typeof window.reloadModels === 'function') {
            window.reloadModels();
        }
        if (typeof window.loadModels === 'function') {
            window.loadModels(null);
        }
    }

    function syncModelsToLlm(providerName, opts, done) {
        // 后端从已落库的 provider.getModels() 重新读取模型（含 selected），此处无需重复传 models
        $.ajax({
            url: '/web/settings/llm/providers/sync-models',
            method: 'POST',
            contentType: 'application/json',
            data: JSON.stringify({
                providerName: providerName,
                ctxOverrides: (opts && opts.ctxOverrides) || {},
                defaultModelId: (opts && opts.defaultModelId) || ''
            }),
            success: function (res) {
                if (res.code === 200) done(true);
                else done(false, res.description || res.msg);
            },
            error: function (xhr) {
                done(false, (xhr.responseJSON && (xhr.responseJSON.description || xhr.responseJSON.msg)) || ('HTTP ' + xhr.status));
            }
        });
    }

    // 删除 / 停用前先取影响范围（关联模型数、是否含默认模型），写进确认文案
    function loadImpact(name, cb) {
        $.ajax({
            url: '/web/settings/llm/providers/impact',
            method: 'GET',
            data: { name: name },
            success: function (res) { cb(res.code === 200 ? res.data : null); },
            error: function () { cb(null); }
        });
    }

    function deleteProvider() {
        if (!currentProvider) return;
        var name = currentProvider.name;

        loadImpact(name, function (impact) {
            var text = I18n.t('provider.deleteConfirm', {name: name});
            if (impact && impact.models > 0) {
                text += '\n' + I18n.t('provider.deleteImpact', { n: impact.models });
            }
            if (impact && impact.defaultModel) {
                text += '\n' + I18n.t('provider.deleteImpactDefault', { name: impact.defaultModel });
            }
            layui.layer.confirm(escapeHtml(text).replace(/\n/g, '<br>'), {
                btn: [I18n.t('common.delete'), I18n.t('common.cancel')],
                icon: 3
            }, function (index) {
                layui.layer.close(index);
                $.ajax({
                    url: '/web/settings/llm/providers/remove',
                    method: 'POST',
                    data: { name: name },
                    success: function (res) {
                        if (res.code === 200) {
                            var tip = impact && impact.defaultModel ? I18n.t('provider.deletedNoDefault') : I18n.t('provider.deleted');
                            layui.layer.msg(tip, { icon: 1, time: impact && impact.defaultModel ? 4000 : 2200, offset: '120px' });
                            showList();
                            // 刷新模型页（供应商删除时关联模型也会删除）与对话模型列表
                            refreshAfterChange();
                        } else {
                            layui.layer.msg((res.description || res.msg) || I18n.t('provider.deleteFailed'), { icon: 2, time: 3000, offset: '120px' });
                        }
                    },
                    error: function () {
                        layui.layer.msg(I18n.t('provider.deleteFailed'), { icon: 2, time: 3000, offset: '120px' });
                    }
                });
            });
        });
    }

    /**
     * 启用 / 停用供应商。停用前确认影响范围（其下已选模型不会再出现在对话的模型选择器里）；
     * 取消时把开关拨回原位。checkbox 为触发的开关元素（模型页卡片或供应商列表行）。
     */
    function toggleProvider(name, enabled, checkbox) {
        if (enabled) {
            doToggleProvider(name, true);
            return;
        }
        loadImpact(name, function (impact) {
            var text = I18n.t('provider.disableConfirm', { name: name, n: impact ? impact.selected : 0 });
            if (impact && impact.defaultModel) {
                text += '\n' + I18n.t('provider.disableImpactDefault', { name: impact.defaultModel });
            }
            var confirmed = false;
            layui.layer.confirm(escapeHtml(text).replace(/\n/g, '<br>'), {
                btn: [I18n.t('provider.toggle.disable'), I18n.t('common.cancel')],
                icon: 3,
                end: function () {
                    if (!confirmed && checkbox) $(checkbox).prop('checked', true);
                }
            }, function (index) {
                confirmed = true;
                layui.layer.close(index);
                doToggleProvider(name, false);
            });
        });
    }

    function doToggleProvider(name, enabled) {
        $.ajax({
            url: '/web/settings/llm/providers/toggle',
            method: 'POST',
            data: { name: name, enabled: enabled },
            success: function (res) {
                if (res.code === 200) {
                    layui.layer.msg(I18n.t(enabled ? 'provider.enableOk' : 'provider.disableOk'), { icon: 1, time: 2200, offset: '120px' });
                    // 刷新供应商列表 UI（更新 disabled 样式）
                    loadProvidersList();
                    // 刷新模型页（供应商停用时卡片折叠）与对话模型列表
                    refreshAfterChange();
                } else {
                    layui.layer.msg((res.description || res.msg) || I18n.t('toast.operateFailed'), { icon: 2, time: 3000, offset: '120px' });
                    loadProvidersList();
                    refreshAfterChange();
                }
            },
            error: function () {
                layui.layer.msg(I18n.t('toast.operateFailed'), { icon: 2, time: 3000, offset: '120px' });
                loadProvidersList();
                refreshAfterChange();
            }
        });
    }

    // ==================== 暴露全局接口 ====================
    window.settingsProviders = {
        init: init,
        loadList: loadProvidersList,
        showList: showList,
        // 模型页的供应商卡片与「添加」入口共用
        edit: editProvider,
        add: function () { showForm(null); },
        toggle: toggleProvider
    };

    // Provider API Key 显示切换
    $(document).on('click', '#providerApiKeyToggle', function () {
        var $input = $('#providerApiKey');
        if ($input.attr('type') === 'password') {
            $input.attr('type', 'text');
            $(this).html('<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19m-6.72-1.07a3 3 0 1 1-4.24-4.24"/><line x1="1" y1="1" x2="23" y2="23"/></svg>');
        } else {
            $input.attr('type', 'password');
            $(this).html('<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z"/><circle cx="12" cy="12" r="3"/></svg>');
        }
    });

    // 自动初始化
    $(document).ready(function () {
        init();
    });
})();
