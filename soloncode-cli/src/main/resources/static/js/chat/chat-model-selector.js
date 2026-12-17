/* Chat model and agent selectors, including thinking/reasoning options. */
/* Depends on chat history/command APIs and settings capability metadata. */
/* ===== Model Selector ===== */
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
    $('#chatModelCurrent').attr('title', title);
    $('#newChatModelCurrent').attr('title', title);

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
}

function selectAgent(agentName) {
    var sid = getSessionKey();
    sessionAgentMap[sid] = agentName || '';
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
