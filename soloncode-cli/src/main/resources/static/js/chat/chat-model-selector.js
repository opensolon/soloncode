/* Chat model/agent selection and shared model presentation/capability rules. */
/* Depends on chat runtime, browser support and settings capability metadata. */
/* ===== Shared model display, ordering and option rules ===== */
/**
 * 模型显示名：优先用不带供应商前缀的 model 字段（如 mimo-v2-omni），
 * 缺失时回退到 name（带前缀的唯一键 / 用户自定义命名）。
 * 仅用于“展示”，选中值、去重键、状态比较一律仍用 name。
 * @param {Object} m 模型项 {name, model, provider}
 * @returns {string} 展示用名称
 */
window.modelDisplayName = function (m) {
    if (!m) return '';
    var display = (m.model || '').trim();
    return display !== '' ? display : (m.name || '').trim();
};

/**
 * 模型来源标签：优先用 provider 字段；缺失时从 name 里剥掉 model 部分推导前缀
 * （如 joker-gpt-6.1-sol + model=gpt-6.1-sol → joker）。
 * 用途：短名撞车时在副标题区分，避免用户选错。
 * @param {Object} m 模型项 {name, model, provider}
 * @returns {string} 来源标签，无法推导时返回空串
 */
window.modelProviderLabel = function (m) {
    if (!m) return '';
    var provider = (m.provider || '').trim();
    if (provider) return provider;
    var name = (m.name || '').trim();
    var model = (m.model || '').trim();
    if (!name || !model || name === model) return '';
    var idx = name.lastIndexOf(model);
    if (idx <= 0) return '';
    return name.substring(0, idx).replace(/[-_/:.\\s]+$/, '');
};

/**
 * 模型下拉排序（与后端 ChatWebController#compareModelItem 同规则）：
 * model（为空时用 name）→ provider → name，均忽略大小写。
 * 供数据源不是 /web/chat/models 的下拉（如智能体「运行模型」）在前端排序。
 */
window.compareModelItem = function (a, b) {
    function key(m) { return window.modelDisplayName(m).toLowerCase(); }
    function text(m, k) { return String((m && m[k]) || '').trim().toLowerCase(); }
    function cmp(x, y) { return x < y ? -1 : (x > y ? 1 : 0); }
    return cmp(key(a), key(b)) || cmp(text(a, 'provider'), text(b, 'provider')) || cmp(text(a, 'name'), text(b, 'name'));
};

/**
 * 模型下拉项的两行内容（输入面板与自动任务共用，保证长得一样）：
 * <pre>
 * model                 [128k]
 * provider [standard]
 * </pre>
 * 列表按 model 排序（ChatWebController#models / window.compareModelItem），同一 model 的不同供应商排在一起，
 * 一个出错时可就近换到另一个供应商。输入面板、自动任务、智能体「运行模型」三处共用。
 * 外层 .model-dropdown-item 与 data-* 由调用方负责。
 * @param {Object} m 模型项 {name, model, provider, standard, contextLength}
 * @returns {string} HTML 片段
 */
window.modelItemHtml = function (m) {
    m = m || {};
    var len = m.contextLength || 0;
    var ctx = !len ? ''
        : (len >= 1000000 && len % 1000000 === 0) ? (len / 1000000) + 'm'
        : (len >= 1000 ? (len / 1000) + 'k' : '' + len);
    var provider = window.modelProviderLabel(m);
    var standard = m.standard || 'openai';
    return '<span class="model-item-name">' + escapeHtml(window.modelDisplayName(m))
        + (ctx ? '<span class="model-item-ctx">' + ctx + '</span>' : '') + '</span>'
        + '<span class="model-item-desc">'
        // 空格在 flex 容器（输入面板，靠 gap）里会被忽略，在自动任务的 -webkit-box 里充当间隔
        + (provider ? '<span class="model-item-provider">' + escapeHtml(provider) + '</span> ' : '')
        + '<span class="model-item-standard">[' + escapeHtml(standard) + ']</span></span>';
};

/** 归一：只取推理相关的能力字段，供不加载 app-history.js 的页面（自动任务 / 智能体编辑）使用 */
window.modelCapabilityOf = function (raw) {
    raw = raw || {};
    return {
        name: raw.name || '',
        model: raw.model || '',
        provider: raw.provider || '',
        supportsReasoning: !!raw.supportsReasoning,
        reasoningEfforts: raw.reasoningEfforts || [],
        defaultReasoningEffort: raw.defaultReasoningEffort || ''
    };
};

/**
 * 模型选项（思考模式 / 推理强度）共享层。
 *
 * <p>输入面板（app-history.js）与自动任务、智能体编辑（app-automation.js / management-agents.js）
 * 之前各写一套：标记结构、按钮文案、命中判定分散在三处，改一处另一处就长得不一样。
 * 这里收敛为唯一实现，三处只负责“状态存哪里、开关时怎么持久化”：
 * <ul>
 *   <li>{ I18n key } 文案：label / thinking / effort / hints 全部集中在此；</li>
 *   <li>A11y 标记：footerHtml() 产出的结构与 web.html 里的静态结构逐字一致；</li>
 *   <li>能力约束：clampEffort() 与后端 ReasoningSupportUtil.clampEffort 同序（max→low 就近降级）。</li>
 * </ul>
 * 状态本身仍由调用方持有（输入面板按会话、任务按任务行），本层不存任何状态。
 */
window.ModelOptions = (function () {
    var EFFORT_ORDER = ['max', 'high', 'medium', 'low'];
    var EFFORT_ALL = ['low', 'medium', 'high', 'max'];

    function t(key, fallback) {
        return (window.I18n && I18n.t) ? (I18n.t(key) || fallback) : fallback;
    }

    /** 触发器上的档位短名（auto / 低 / 中 / 高 / 最大） */
    function effortLabels() {
        return {
            auto: t('history.effortLabelAuto', 'auto'),
            low: t('history.effortLabelLow', 'low'),
            medium: t('history.effortLabelMedium', 'medium'),
            high: t('history.effortLabelHigh', 'high'),
            max: t('history.effortLabelMax', 'max')
        };
    }

    function effortHints() {
        return {
            auto: t('history.effortHintAuto', ''),
            low: t('history.effortHintLow', ''),
            medium: t('history.effortHintMedium', ''),
            high: t('history.effortHintHigh', ''),
            max: t('history.effortHintMax', '')
        };
    }

    /** 模型是否支持推理维度（false 时两行都不显示，与输入面板一致） */
    function supports(meta) {
        return !!(meta && meta.supportsReasoning);
    }

    /** 该模型允许的档位；模型未声明具体档位时按全档位处理（与后端一致） */
    function allowedEfforts(meta) {
        return (meta && meta.reasoningEfforts && meta.reasoningEfforts.length)
            ? meta.reasoningEfforts : EFFORT_ALL;
    }

    /**
     * 把档位收敛到模型能力范围内：命中则原样，否则按 max→high→medium→low 就近降级，再不行升级。
     * @param {string} effort 目标档位（'' / auto 表示自动）
     * @param {Object} meta 模型元数据
     * @returns {string} 收敛后的档位，空串表示自动/不支持
     */
    function clampEffort(effort, meta) {
        if (!effort) return '';
        if (!supports(meta)) return '';
        var list = allowedEfforts(meta);
        if (!list.length) return effort;
        if (list.indexOf(effort) >= 0) return effort;
        var start = EFFORT_ORDER.indexOf(effort);
        if (start < 0) start = 0;
        for (var i = start; i < EFFORT_ORDER.length; i++) {
            if (list.indexOf(EFFORT_ORDER[i]) >= 0) return EFFORT_ORDER[i];
        }
        for (var j = start - 1; j >= 0; j--) {
            if (list.indexOf(EFFORT_ORDER[j]) >= 0) return EFFORT_ORDER[j];
        }
        return '';
    }

    /**
     * 思考模式 + 推理强度两行标记。
     * <p>结构与 web.html 输入面板里的静态标记完全一致（同一套 class / data 属性 / i18n key），
     * 改这里等于同时改输入面板与任务编辑器，不要再往别处抄一份。</p>
     */
    function footerHtml() {
        var thinking = ['auto', 'on', 'off'].map(function (mode) {
            return '<button type="button" data-mode="' + mode + '" title="' + t('toolbar.thinking.' + mode, mode) + '" data-i18n-title="toolbar.thinking.' + mode + '">' + mode + '</button>';
        }).join('');
        var reasoning = ['auto', 'low', 'medium', 'high', 'max'].map(function (effort) {
            return '<button type="button" data-effort="' + effort + '" title="' + t('toolbar.effort.' + effort, effort) + '" data-i18n-title="toolbar.effort.' + effort + '">' + effort + '</button>';
        }).join('');
        return '<div class="model-option-row model-thinking-row" style="display:none">'
            + '<div class="model-option-main">'
            + '<span class="model-option-label" data-i18n="toolbar.thinkingMode">' + t('toolbar.thinkingMode', '思考模式') + '</span>'
            + '<div class="model-option-pills" data-kind="thinking">' + thinking + '</div>'
            + '</div></div>'
            + '<div class="model-option-row model-reasoning-row" style="display:none">'
            + '<div class="model-option-main">'
            + '<span class="model-option-label" data-i18n="toolbar.reasoningStrength">' + t('toolbar.reasoningStrength', '推理强度') + '</span>'
            + '<div class="model-option-pills" data-kind="reasoning">' + reasoning + '</div>'
            + '</div></div>';
    }

    function toDom(root) {
        if (!root) return null;
        if (root.jquery) return root.get(0);
        return root;
    }

    /**
     * 按状态绘制两行：不支持推理的模型整块隐藏（避免出现无效按钮）。
     * @param {Element|jQuery} root 下拉容器（内部按 class 找两行）
     * @param {Object} state {thinking: 'on'|'off'|'', effort: 'low'|...|''}
     * @param {Object} meta 当前模型的元数据
     */
    function paint(root, state, meta) {
        var el = toDom(root);
        if (!el) return;
        var thinkingRow = el.querySelector('.model-thinking-row');
        var reasoningRow = el.querySelector('.model-reasoning-row');
        var supported = supports(meta);
        if (thinkingRow) thinkingRow.style.display = supported ? '' : 'none';
        if (reasoningRow) reasoningRow.style.display = supported ? '' : 'none';
        if (!supported) return;

        var mode = (state && state.thinking) || 'auto';
        if (thinkingRow) {
            thinkingRow.querySelectorAll('button[data-mode]').forEach(function (btn) {
                btn.classList.toggle('active', btn.getAttribute('data-mode') === mode);
            });
        }
        if (!reasoningRow) return;
        var allowed = allowedEfforts(meta);
        // 'auto' 是“显式跟随默认”，视觉上与未设置同义（与输入面板一致：auto 时不高亮具体档位）
        var effort = (state && state.effort) || '';
        if (effort === 'auto') effort = '';
        reasoningRow.querySelectorAll('button[data-effort]').forEach(function (btn) {
            var value = btn.getAttribute('data-effort');
            if (value === 'auto') {
                btn.style.display = '';
                btn.classList.toggle('active', !effort);
                return;
            }
            var ok = allowed.indexOf(value) >= 0;
            btn.style.display = ok ? '' : 'none';
            btn.classList.toggle('active', ok && value === effort);
        });
    }

    /**
     * 触发器文案：`短名 · 状态 · 档位`（与输入面板逐字一致）。
     * @param {string} displayName 已解析好的展示名
     * @param {string} effort 档位
     * @param {string} thinkingMode on / off / ''
     * @param {boolean} showDepth 模型是否支持推理
     */
    function triggerLabel(displayName, effort, thinkingMode, showDepth) {
        var parts = [displayName];
        if (showDepth) {
            if (thinkingMode === 'off') parts.push(t('history.effortLabelOff', 'off'));
            else if (thinkingMode === 'on') parts.push('on');
            var labels = effortLabels();
            // auto 不出现在触发器上（输入面板同口径：只显示明确档位）
            if (effort && effort !== 'auto' && labels[effort]) parts.push(labels[effort]);
        }
        return parts.join(' · ');
    }

    /** 触发器悬停文案：完整模型名 + 两个维度，供溯源 */
    function triggerTitle(fullName, effort, thinkingMode, showDepth) {
        var bits = [t('history.modelLabel', '') + (fullName || t('history.defaultShort', ''))];
        if (showDepth) {
            if (thinkingMode === 'off') bits.push(t('toolbar.thinkingMode', '') + ': ' + t('history.effortLabelOff', 'off'));
            else if (thinkingMode === 'on') bits.push(t('toolbar.thinkingMode', '') + ': on');
            var labels = effortLabels();
            if (effort && effort !== 'auto' && labels[effort]) {
                bits.push(t('history.reasoningEffortLabel', '') + labels[effort]);
                var hints = effortHints();
                if (hints[effort]) bits.push(hints[effort]);
            } else {
                bits.push(t('history.reasoningEffortAutoHint', ''));
            }
        }
        return bits.join(' · ');
    }

    /** 从下拉容器读取当前选中的两个维度（点击后回写状态用） */
    function read(root) {
        var el = toDom(root);
        if (!el) return {thinking: '', effort: ''};
        var modeBtn = el.querySelector('.model-thinking-row button.active');
        var effortBtn = el.querySelector('.model-reasoning-row button.active');
        return {
            thinking: (modeBtn && modeBtn.getAttribute('data-mode') === 'auto') ? '' : (modeBtn ? modeBtn.getAttribute('data-mode') : ''),
            effort: (effortBtn && effortBtn.getAttribute('data-effort') === 'auto') ? '' : (effortBtn ? effortBtn.getAttribute('data-effort') : '')
        };
    }

    return {
        effortLabels: effortLabels,
        effortHints: effortHints,
        supports: supports,
        allowedEfforts: allowedEfforts,
        clampEffort: clampEffort,
        footerHtml: footerHtml,
        paint: paint,
        read: read,
        triggerLabel: triggerLabel,
        triggerTitle: triggerTitle
    };
})();

var modelList = [];        // [{name, desc, supportsReasoning, reasoningEfforts, ...}]
    var modelsLoaded = false;  // whether model list has been fetched
    var sessionModelMap = {};  // { sessionId: selectedModelName } — 仅会话，无全局
    var sessionReasoningMap = {}; // { sessionId: effort|'' } — 与 model 相同，仅会话
    var sessionThinkingMap = {}; // { sessionId: 'on'|'off'|'' } — 思考模式开关，独立于推理强度

function getEffortLabels() {
    return window.ModelOptions.effortLabels();
}
function getEffortHints() {
    return window.ModelOptions.effortHints();
}

// Get the effective selected model for current context
function getSelectedModel() {
    var sid = getSessionKey();
    if (sessionModelMap[sid]) {
        return sessionModelMap[sid];
    }
    return sessionModelMap['_default'] || '';
}

function getSessionKey() {
    return activeSessionId || SESSION_ID || '_default';
}

function getSelectedReasoning() {
    var sid = getSessionKey();
    if (sessionReasoningMap[sid] !== undefined) return sessionReasoningMap[sid] || '';
    return sessionReasoningMap['_default'] || '';
}

function getSelectedThinking() {
    var sid = getSessionKey();
    var v = (sessionThinkingMap[sid] !== undefined) ? sessionThinkingMap[sid] : (sessionThinkingMap['_default'] || '');
    // '' 表示未显式设置 → UI 显示开（不干预，跟随模型/effort 默认）；发送时为空则不携带参数
    return v === 'on' || v === 'off' ? v : '';
    }

function getCurrentModelMeta() {
    var name = getSelectedModel();
    for (var i = 0; i < modelList.length; i++) {
        if (modelList[i].name === name) return modelList[i];
    }
    // 防御：selected 不在列表（如默认模型被禁用导致 getModelOrDef 返回禁用模型）时，
    // 回退到第一个可用模型，保证思考模式/推理强度面板不因 meta=null 被隐藏。
    // 仅影响展示，不改变 sessionModelMap 中的实际选择。
    return modelList.length ? modelList[0] : null;
}

    // 档位收敛与后端 ReasoningSupportUtil.clampEffort 同序；实现在 app-base.js 的共享层
    function clampEffortForModel(effort, meta) {
        return window.ModelOptions.clampEffort(effort, meta);
    }

    function parseModelItem(raw) {
    return {
        name: raw.name || raw.model,
        model: raw.model,
        provider: raw.provider || '',
        desc: raw.description,
        contextLength: raw.contextLength || 0,
        standard: raw.standard || '',
        supportsReasoning: !!raw.supportsReasoning,
        reasoningEfforts: raw.reasoningEfforts || [],
        defaultReasoningEffort: raw.defaultReasoningEffort || ''
    };
        }

        // Load model list (once) + selected model for given session
        function loadModels(sessionId, callback) {
    var url = '/web/chat/models';
    if (sessionId) url += '?sessionId=' + encodeURIComponent(sessionId);

    $.get(url, function(resp) {
        try {
            var data = resp.data || {};
            var selected = data.selected || '';
            var effort = data.reasoningEffort || '';
            var thinking = data.thinkingMode || '';

            // Store selected model / effort / thinking per session only (no global sticky)
            if (sessionId) {
                sessionModelMap[sessionId] = selected;
                sessionReasoningMap[sessionId] = effort;
                sessionThinkingMap[sessionId] = thinking;
            } else {
                sessionModelMap['_default'] = selected;
                sessionReasoningMap['_default'] = effort;
                sessionThinkingMap['_default'] = thinking;
            }

            // 加载子代理选择状态（与模型相同的会话绑定机制）
            var selectedAgent = data.selectedAgent || '';
            if (sessionId) {
                sessionAgentMap[sessionId] = selectedAgent;
            } else {
                sessionAgentMap['_default'] = selectedAgent;
            }

            // Only parse list once (it's the same for all sessions)
            if (!modelsLoaded) {
                modelList = [];
                var list = data.list || [];
                for (var i = 0; i < list.length; i++) {
                    modelList.push(parseModelItem(list[i]));
                }
                modelsLoaded = true;
            }

            // 初始加载（sessionId 为空）完成后：刷新恢复路径可能先于 models 返回执行了
            // setActiveSession，而当时 modelsLoaded=false 会跳过 refreshSessionModel，
            // 导致输入框模型面板停留在 _default（失真）。此处补拉活动会话的模型/子代理。
            if (!sessionId && activeSessionId && sessionModelMap[activeSessionId] === undefined) {
                refreshSessionModel(activeSessionId);
            }

            renderModelUI();
            renderAgentUI();
            if (callback) callback();
        } catch (e) {
            console.error('Failed to parse models:', e);
        }
    });
                    }

                function reloadModels(callback) {
    modelsLoaded = false;
    loadModels(activeSessionId || null, callback);
            }

        // Refresh model & agent UI for a specific session using local cache (no network request)
            function refreshSessionModel(sessionId) {
    if (!sessionId) return;
    // model 用 !== undefined 判断（空串表示“会话未显式选择、走默认”，也是有效缓存值）；
    // agent 空串表示 main，同样是有效缓存值。避免对默认模型会话反复发请求。
    var modelCached = sessionModelMap[sessionId] !== undefined;
    var agentCached = sessionAgentMap[sessionId] !== undefined;
    if (!modelCached || !agentCached) {
        var url = '/web/chat/models?sessionId=' + encodeURIComponent(sessionId);
        $.get(url, function(resp) {
            try {
                var data = resp.data || {};
                if (!modelCached) {
                    sessionModelMap[sessionId] = data.selected || '';
                    sessionReasoningMap[sessionId] = data.reasoningEffort || '';
                    sessionThinkingMap[sessionId] = data.thinkingMode || '';
                }
                if (!agentCached) {
                    sessionAgentMap[sessionId] = data.selectedAgent || '';
                }
                renderModelUI();
                renderAgentUI();
            } catch (e) {}
        });
    } else {
        // Already cached — just re-render UI
        renderModelUI();
        renderAgentUI();
    }
                }

// 触发器/列表里展示短名（不带供应商前缀），完整 name 只进 title 供溯源
function modelDisplayOf(modelName) {
    if (!modelName) return '';
    for (var i = 0; i < modelList.length; i++) {
        if (modelList[i].name === modelName) {
            return window.modelDisplayName(modelList[i]) || modelName;
        }
    }
    return modelName;
}

function buildTriggerLabel(modelName, effort, showDepth, thinkingMode) {
    var displayName = modelName ? modelDisplayOf(modelName) : I18n.t('history.defaultModel');
    return window.ModelOptions.triggerLabel(displayName, effort, thinkingMode, showDepth);
}

function buildTriggerTitle(modelName, effort, showDepth, thinkingMode) {
    var fullName = modelName || I18n.t('history.defaultShort');
    return window.ModelOptions.triggerTitle(fullName, effort, thinkingMode, showDepth);
}

function renderModelUI() {
    // 语言包未加载时推迟渲染，避免 getEffortLabels()/I18n.t() 返回 key 名后 removeAttr('data-i18n') 永久固化
    if (window.I18n && window.I18n.messages && !window.I18n.messages[window.I18n.locale || 'zh-CN']) {
        document.addEventListener('i18n:loaded', function _rl() {
            document.removeEventListener('i18n:loaded', _rl);
            renderModelUI();
        });
        return;
    }
    var $chatName = $('#chatModelName');
    var $newChatName = $('#newChatModelName');
    var $chatDropdown = $('#chatModelDropdown');
    var $newChatDropdown = $('#newChatModelDropdown');

    var currentModel = getSelectedModel();
    var userEffort = getSelectedReasoning(); // session user only ('' = auto)
    var meta = getCurrentModelMeta();
    // 与后端 ReasoningEffortSupport.resolveForUi 对齐：user > auto
    var displayEffort = '';

    if (meta && meta.supportsReasoning) {
        if (userEffort) {
            displayEffort = clampEffortForModel(userEffort, meta);
        } else {
            displayEffort = ''; // auto — do not paint default as selected
        }
    } else {
        displayEffort = '';
    }

    var showDepth = !!(meta && meta.supportsReasoning);
    var thinkingMode = showDepth ? getSelectedThinking() : '';
    var label = buildTriggerLabel(currentModel, displayEffort, showDepth, thinkingMode);
    var title = buildTriggerTitle(currentModel, displayEffort, showDepth, thinkingMode);
    if (modelList.length === 0) {
        label = I18n.t('llm.empty');
        title = I18n.t('llm.emptyDesc');
    }
    $chatName.text(label).removeAttr('data-i18n');
    $newChatName.text(label).removeAttr('data-i18n');
    // 基础 title 单独记下：智能体模型的说明由 renderAgentModelMarks 在它后面追加，重绘时不会叠加
    $('#chatModelCurrent, #newChatModelCurrent').attr('title', title).attr('data-base-title', title);

    var html = '';
    var isEmpty = modelList.length === 0;
    for (var i = 0; i < modelList.length; i++) {
        var m = modelList[i];
        var cls = m.name === currentModel ? ' active' : '';
        // data-model 保持完整 name（选中与回填的锚点）；data-search 汇总三种可检索文本
        var searchKey = (m.name + ' ' + (m.model || '') + ' ' + window.modelProviderLabel(m)).toLowerCase();
        // 两行：model / provider [standard]（与自动任务同一份实现）；完整 name 与描述进 title 供溯源
        var itemTitle = m.name + (m.desc && m.desc !== m.model && m.desc !== m.name ? '\n' + m.desc : '');
        html += '<div class="model-dropdown-item' + cls + '" data-model="' + escapeHtml(m.name) + '" data-search="' + escapeHtml(searchKey) + '" title="' + escapeHtml(itemTitle) + '">'
            + window.modelItemHtml(m)
            + '</div>';
    }
    if (isEmpty) {
        html = '<div class="model-empty-state">'
            + '<div class="model-empty-title">' + escapeHtml(I18n.t('llm.empty')) + '</div>'
            + '<div class="model-empty-desc">' + escapeHtml(I18n.t('llm.emptyDesc')) + '</div>'
            + '<button type="button" class="model-empty-add-btn">' + escapeHtml(I18n.t('newchat.onboardingAdd')) + '</button>'
            + '</div>';
    }
    $('#chatModelCurrent, #newChatModelCurrent').toggleClass('is-empty', isEmpty);
    $('#chatModelSelector, #newChatModelSelector').closest('.model-selector-group').toggleClass('is-empty', isEmpty);
    $chatDropdown.find('.model-search-input').toggle(!isEmpty);
    $newChatDropdown.find('.model-search-input').toggle(!isEmpty);
    $chatDropdown.find('.model-dropdown-items').html(html);
    $newChatDropdown.find('.model-dropdown-items').html(html);
    // Reset search when models re-render
    $chatDropdown.find('.model-search-input').val('');
    $newChatDropdown.find('.model-search-input').val('');
    $chatDropdown.find('.model-dropdown-items').children().show();
    $newChatDropdown.find('.model-dropdown-items').children().show();

    renderModelOptionRows($chatDropdown, meta, userEffort);
    renderModelOptionRows($newChatDropdown, meta, userEffort);
    renderAgentModelMarks();
    updateModelOnboarding();
    }

var onboardingDismissed = false; // 用户主动处理（添加/跳过）后，本次会话不再自动弹出；不做 localStorage 持久化，只要从未配置过模型，每次启动都展示

function updateModelOnboarding() {    var $mask = $('#onboardingMask');
    if (!$mask.length) return;
    if (onboardingDismissed || modelList.length > 0) { $mask.hide(); return; }
    $mask.show();
}

window.updateModelOnboarding = updateModelOnboarding;

$(document)
    .on('click', '#onboardingAddBtn', function() {
        onboardingDismissed = true;
        $('#onboardingMask').hide();
        if (window.openSettingsTab) window.openSettingsTab('llm');
    })
    .on('click', '#onboardingSkipBtn', function() {
        onboardingDismissed = true;
        $('#onboardingMask').hide();
    })
    .on('keydown', function(e) {
        if (e.key === 'Escape' && $('#onboardingMask').is(':visible')) {
            onboardingDismissed = true;
            $('#onboardingMask').hide();
        }
    })
    .on('click', '.model-empty-add-btn', function() {
        var $sel = $(this).closest('.model-selector');
        if ($sel.length) $sel.removeClass('open'); // 用类控制显隐，避免内联 display:none 锁死下拉
        if (window.openSettingsTab) window.openSettingsTab('llm');
    });

function renderModelOptionRows($dropdown, meta, userEffort) {
    // 两行的显隐、按钮显示与高亮统一由共享层绘制（与自动任务、智能体编辑同一份实现）
    window.ModelOptions.paint($dropdown, {thinking: getSelectedThinking(), effort: userEffort}, meta);
}

function postModelSelect(payload) {
    return $.post('/web/chat/models/select', payload).fail(function(err) {
        console.error('Failed to select model options on server:', err);
    });
    }

function postAgentSelect(payload) {
    return $.post('/web/chat/agents/select', payload).fail(function(err) {
        console.error('Failed to select agent on server:', err);
    });
}

        function selectModel(modelName) {
    var sid = getSessionKey();
    // 与 model selected 一致：effort 只跟当前会话，不跨会话/全局 sticky
    // 切换模型时：若目标支持推理，则保留本会话当前档（含 auto）；否则清空
    var prevEffort = getSelectedReasoning();

    sessionModelMap[sid] = modelName;

    var meta = null;
    for (var i = 0; i < modelList.length; i++) {
        if (modelList[i].name === modelName) { meta = modelList[i]; break; }
    }

    var effort = '';
    if (meta && meta.supportsReasoning) {
        effort = clampEffortForModel(prevEffort || '', meta);
    } else {
        effort = '';
    }
    sessionReasoningMap[sid] = effort;

    renderModelUI();

    var data = { sessionId: sid, modelName: modelName };
    data.reasoningEffort = effort || '';
    postModelSelect(data);
}

function selectReasoning(effort) {
    var sid = getSessionKey();
    var meta = getCurrentModelMeta();
    var normalized = (effort === 'auto' || !effort || effort === 'none') ? '' : effort;
    var clamped = normalized ? clampEffortForModel(normalized, meta) : '';
    // 仅写会话，无全局 sticky（与 model selected 相同机制）
    sessionReasoningMap[sid] = clamped || '';
    renderModelUI();
    postModelSelect({
        sessionId: sid,
        modelName: getSelectedModel(),
        reasoningEffort: clamped || ''
    });
}

function selectThinking(mode) {
    var sid = getSessionKey();
    // 思考模式三态：auto（默认，空值）/ on / off
    var normalized = (mode === 'on' || mode === 'off') ? mode : '';
    sessionThinkingMap[sid] = normalized;
    renderModelUI();
    postModelSelect({
        sessionId: sid,
        modelName: getSelectedModel(),
        thinkingMode: normalized
    });
}

        // Toggle dropdown open/close
        function initModelSelector(selectorId, currentId, dropdownId) {
    var $selector = $('#' + selectorId);
    var $current = $('#' + currentId);
    var $dropdown = $('#' + dropdownId);
    if (!$selector.length || !$current.length || !$dropdown.length) return;

    $current.on('click', function(e) {
        e.stopPropagation();
        var opening = !$selector.hasClass('open');
        closeAllToolbarPanels();
        $selector.toggleClass('open', opening);
        if (opening) {
            requestAnimationFrame(function() {
                var activeItem = $dropdown.find('.model-dropdown-items .model-dropdown-item.active').get(0);
                if (activeItem) {
                    activeItem.scrollIntoView({ block: 'nearest', inline: 'nearest' });
                }
            });
        }
    });

    $dropdown.on('click', function(e) {
        var $thinkingPill = $(e.target).closest('.model-option-pills[data-kind="thinking"] button');
        if ($thinkingPill.length) {
            e.stopPropagation();
            e.preventDefault();
            var mode = $thinkingPill.attr('data-mode');
            if (mode) selectThinking(mode);
            return;
        }

        var $reasoningPill = $(e.target).closest('.model-option-pills[data-kind="reasoning"] button, .model-option-pills:not([data-kind]) button');
        if ($reasoningPill.length) {
            e.stopPropagation();
            e.preventDefault();
            var effort = $reasoningPill.attr('data-effort');
            if (effort) selectReasoning(effort);
            return;
        }

        var $item = $(e.target).closest('.model-dropdown-item');
        if (!$item.length) return;
        e.stopPropagation();
        var modelName = $item.attr('data-model');
        if (modelName && modelName !== getSelectedModel()) {
            selectModel(modelName);
        }
        $selector.removeClass('open');
    });
    }

    // Close all dropdowns on outside click
    $(document).on('click', function(e) {
    // Don't close if clicking inside model search area or option footer
    if ($(e.target).closest('.model-search-input, .model-search-wrap, .model-dropdown-footer').length) return;
    $('.model-selector.open').removeClass('open');
        });

    // Model search filtering
function initModelSearch(dropdownId) {
    var $dropdown = $('#' + dropdownId);
    var $searchInput = $dropdown.find('.model-search-input');
    if (!$searchInput.length) return;

    $searchInput.on('input', function() {
        var query = $(this).val().toLowerCase().trim();
        var $items = $dropdown.find('.model-dropdown-items').children();
        if (query === '') {
            $items.show();
            return;
        }
        $items.each(function() {
            var key = ($(this).attr('data-search') || $(this).attr('data-model') || '').toLowerCase();
            $(this).toggle(key.indexOf(query) !== -1);
        });
    });
}

        initModelSelector('chatModelSelector', 'chatModelCurrent', 'chatModelDropdown');
        initModelSelector('newChatModelSelector', 'newChatModelCurrent', 'newChatModelDropdown');
            initModelSearch('chatModelDropdown');
            initModelSearch('newChatModelDropdown');

            window.reloadModels = reloadModels;
            window.loadModels = loadModels;
            window.getSelectedReasoning = getSelectedReasoning;
            window.getSelectedThinking = getSelectedThinking;

        // Initial load (no specific session, get default selected)
loadModels(null);

/* ===== Agent Selector ===== */
var sessionAgentMap = {}; // { sessionId: selectedAgentName }, 空值表示 main

function getSelectedAgent() {
    var sid = getSessionKey();
    if (sessionAgentMap[sid] !== undefined) return sessionAgentMap[sid] || '';
    return sessionAgentMap['_default'] || '';
}
window.getSelectedAgent = getSelectedAgent;

function renderAgentUI() {
    var selected = getSelectedAgent();
    var label = selected || 'main';
    $('#chatAgentName, #newChatAgentName').text(label);
    $('#chatAgentCurrent, #newChatAgentCurrent').attr('title', selected ? (I18n.t('history.subagentLabel') + selected) : I18n.t('history.useMainAgent'));
    var html = '<button type="button" class="agent-dropdown-item' + (!selected ? ' active' : '') + '" data-agent=""><span class="agent-item-name">main</span><span class="agent-item-desc">' + I18n.t('history.mainAgentDesc') + '</span></button>';
    for (var i = 0; i < commandList.length; i++) {
        var item = commandList[i];
        if (item.type !== 'subagent') continue;
        html += '<button type="button" class="agent-dropdown-item' + (item.name === selected ? ' active' : '') + '" data-agent="' + escapeHtml(item.name) + '"><span class="agent-item-name">' + escapeHtml(item.name) + '</span><span class="agent-item-desc">' + escapeHtml(item.description || '') + '</span></button>';
    }
    $('#chatAgentDropdown, #newChatAgentDropdown').html(html);
    // 技能 / 连接器选择器把当前智能体的声明累加显示：切换智能体或列表刷新后跟着重绘
    if (window.Capabilities && typeof window.Capabilities.refresh === 'function') window.Capabilities.refresh();
    // 模型选择器上的「智能体」标识也跟着当前智能体变
    renderAgentModelMarks();
}

/* ===== 智能体指定的模型 =====
 * Web 每次发送都带工具栏的模型，引擎里本轮选择优先于智能体配置：不把工具栏切过去，智能体配的模型就永远用不上。
 * 所以选中配了模型的智能体时自动切换并加标识；不锁定，用户可以再换（比如配置的模型被限流）。
 * 切回没配模型的智能体时，用户没手动换过就恢复切换前的模型。恢复点只在内存里，刷新页面后不再恢复。
 * 模型已删除或停用时不切换，只提示。委派（task）不走这里：仍由引擎按智能体配置优先。
 */
var agentModelRestoreMap = {}; // { sessionKey: { restore: 切换前的模型, applied: 自动切到的模型 } }

function agentHintOf(agentName) {
    if (!agentName || typeof commandList === 'undefined' || !commandList) return null;
    for (var i = 0; i < commandList.length; i++) {
        var item = commandList[i];
        if (item && item.type === 'subagent' && item.name === agentName) return item;
    }
    return null;
}

function modelInList(modelName) {
    for (var i = 0; i < modelList.length; i++) {
        if (modelList[i].name === modelName) return true;
    }
    return false;
}

/** 智能体指定的模型；没配时返回 null。available=false 表示已删除或停用 */
function agentModelInfo(agentName) {
    var hint = agentHintOf(agentName);
    if (!hint || !hint.model) return null;
    return { agent: agentName, model: hint.model, available: hint.modelAvailable !== false && modelInList(hint.model) };
}

function applyAgentModel(sid, agentName) {
    var info = agentModelInfo(agentName);
    var pending = agentModelRestoreMap[sid];
    var current = getSelectedModel();
    if (info && info.available) {
        if (current !== info.model) {
            // 连续切换多个配了模型的智能体时，保留最初那个模型作为恢复点
            var restore = (pending && current === pending.applied) ? pending.restore : current;
            agentModelRestoreMap[sid] = { restore: restore, applied: info.model };
            selectModel(info.model);
        }
        return;
    }
    // 切到没配模型或模型不可用的智能体：用户没手动换过才恢复，手动选的以用户为准
    if (pending) {
        delete agentModelRestoreMap[sid];
        if (pending.restore && current === pending.applied && modelInList(pending.restore)) {
            selectModel(pending.restore);
        }
    }
}

/* ===== 智能体指定的推理强度（定义里的 effort）=====
 * 与模型同一套做法：Web 发送带上工具栏选的档位，本轮显式选择优先于智能体定义；所以选中该智能体时把工具栏切过去，
 * 不锁定；切回没配档位的智能体且用户没手动换过时恢复。须在 applyAgentModel 之后调用：档位按切换后的模型收敛。
 */
var agentEffortRestoreMap = {}; // { sessionKey: { restore: 切换前的档位（'' = auto）, applied: 自动切到的档位 } }

function applyAgentEffort(sid, agentName) {
    var hint = agentHintOf(agentName);
    var effort = hint && hint.effort ? hint.effort : '';
    var pending = agentEffortRestoreMap[sid];
    var current = getSelectedReasoning();
    var meta = getCurrentModelMeta();
    if (effort && window.ModelOptions.supports(meta)) {
        var target = clampEffortForModel(effort, meta);
        if (target && current !== target) {
            var restore = (pending && current === pending.applied) ? pending.restore : current;
            selectReasoning(target);
            agentEffortRestoreMap[sid] = { restore: restore, applied: getSelectedReasoning() };
        }
        return;
    }
    if (pending) {
        delete agentEffortRestoreMap[sid];
        if (current === pending.applied) {
            selectReasoning(pending.restore || 'auto');
        }
    }
}

/**
 * 模型选择器上与智能体模型相关的提示：触发器悬停说明 + 下拉里标出智能体的模型。
 * 触发器上不加「智能体」徽标（用户 2026-12-20 要求去掉），只在模型已删除或停用时显示告警徽标。
 */
function renderAgentModelMarks() {
    if (typeof modelList === 'undefined') return;
    var info = agentModelInfo(getSelectedAgent());
    var current = getSelectedModel();
    var badge = '';
    var warn = false;
    var tip = '';
    if (info && modelList.length) {
        var vars = { agent: info.agent, model: modelDisplayOf(info.model) };
        if (!info.available) {
            badge = I18n.t('toolbar.agentModelUnavailable');
            warn = true;
            tip = I18n.t('toolbar.agentModelUnavailableTitle', vars);
        } else if (info.model === current) {
            tip = I18n.t('toolbar.agentModelTitle', vars);
        } else {
            tip = I18n.t('toolbar.agentModelReplaced', vars);
        }
    }
    // 智能体定义的推理强度：当前模型支持推理时才提示（不支持时档位不生效）
    var agentName = getSelectedAgent();
    var hint = agentHintOf(agentName);
    var meta = getCurrentModelMeta();
    if (hint && hint.effort && modelList.length && window.ModelOptions.supports(meta)) {
        var effortVars = { agent: agentName, effort: clampEffortForModel(hint.effort, meta) || hint.effort };
        var effortTip = getSelectedReasoning() === effortVars.effort
            ? I18n.t('toolbar.agentEffortTitle', effortVars)
            : I18n.t('toolbar.agentEffortReplaced', effortVars);
        tip = tip ? tip + '\n' + effortTip : effortTip;
    }
    $('#chatModelCurrent, #newChatModelCurrent').each(function () {
        var $current = $(this);
        var $badge = $current.find('.model-agent-badge');
        if (badge) {
            if (!$badge.length) {
                $badge = $('<span class="model-agent-badge"></span>');
                $current.find('.model-name').after($badge);
            }
            $badge.text(badge).toggleClass('is-warn', warn);
        } else {
            $badge.remove();
        }
        var base = $current.attr('data-base-title') || '';
        $current.attr('title', tip ? (base ? base + '\n' : '') + tip : base);
    });
    var $items = $('#chatModelDropdown, #newChatModelDropdown').find('.model-dropdown-item');
    $items.find('.model-agent-mark').remove();
    if (info && info.available) {
        $items.filter(function () { return $(this).attr('data-model') === info.model; })
            .find('.model-item-desc')
            .append('<span class="cap-item-badge cap-item-agent model-agent-mark">' + escapeHtml(I18n.t('chatcap.fromAgent')) + '</span>');
    }
}

function selectAgent(agentName) {
    var sid = getSessionKey();
    sessionAgentMap[sid] = agentName || '';
    // 先切模型再重绘：配了模型的智能体把工具栏切过去，切回来时恢复；推理强度按切换后的模型收敛
    applyAgentModel(sid, agentName || '');
    applyAgentEffort(sid, agentName || '');
    renderAgentUI();
    // 选择时调后端记住（与模型选择器保持一致）
    postAgentSelect({ sessionId: sid, agentName: agentName || '' });
}

function initAgentSelector(selectorId, currentId, dropdownId) {
    var $selector = $('#' + selectorId);
    var $current = $('#' + currentId);
    var $dropdown = $('#' + dropdownId);
    $current.on('click', function(e) {
        e.stopPropagation();
        var opening = !$selector.hasClass('open');
        closeAllToolbarPanels();
        $selector.toggleClass('open', opening);
        $current.attr('aria-expanded', opening ? 'true' : 'false');
    });
    $dropdown.on('click', '.agent-dropdown-item', function(e) {
        e.stopPropagation();
        selectAgent($(this).attr('data-agent') || '');
        $selector.removeClass('open');
        $current.attr('aria-expanded', 'false');
    });
}
initAgentSelector('chatAgentSelector', 'chatAgentCurrent', 'chatAgentDropdown');
initAgentSelector('newChatAgentSelector', 'newChatAgentCurrent', 'newChatAgentDropdown');
