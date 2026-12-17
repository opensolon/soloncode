/* Chat slash-command completion, command execution and input-history panel. */
/* Depends on chat session, input and history globals. */
/* ===== Command System ===== */
var commandList = []; // [{name, description, type}, ...]
var commandsLoaded = false;
var cmdTrigger = null; // '/' for commands, '@' for subagents, '$' for skills

function loadCommands() {
    // 命令描述按当前界面语言取（不传则后端用引擎语言）
    var locale = typeof currentUiLocale === 'function' ? currentUiLocale() : '';
    $.get('/web/chat/hints', locale ? {locale: locale} : {}, function(resp) {
        try {
            commandList = resp.data || [];
            commandsLoaded = true;
            if (typeof renderAgentUI === 'function') renderAgentUI();
        } catch (e) {}
    });
}
window.reloadCommandHints = loadCommands;
// 切换界面语言后重取：命令描述跟着换语言
document.addEventListener('i18n:switched', function() { loadCommands(); });

// hints 非首屏必需，空闲时再拉，减少启动并发
if (window.requestIdleCallback) {
    requestIdleCallback(function() { loadCommands(); }, { timeout: 2500 });
} else {
    setTimeout(loadCommands, 600);
}

var $newChatCmdComplete = $('#newChatCmdComplete');
var $chatCmdComplete = $('#chatCmdComplete');
var cmdActiveIndex = -1;
var cmdVisibleItems = [];
var cmdTokenContext = null;

function getActiveCmdComplete() {
    return inChatMode ? $chatCmdComplete[0] : $newChatCmdComplete[0];
}

function isCompletionNameChar(ch) {
    return !!ch && /[A-Za-z0-9._-]/.test(ch);
}

/**
 * 定位光标所在的补全 token。
 * / 只允许位于整条输入开头；@agent 与 $skill 可在正文 token 边界重复出现。
 */
function findCompletionToken(value, cursorPos) {
    var val = value || '';
    var cursor = (typeof cursorPos === 'number') ? cursorPos : val.length;
    cursor = Math.max(0, Math.min(cursor, val.length));
    var beforeCursor = val.substring(0, cursor);
    var trigger = '';
    var start = -1;

    if (val.charAt(0) === '/' && beforeCursor.charAt(0) === '/' && !/\s/.test(beforeCursor)) {
        trigger = '/';
        start = 0;
    } else {
        // 空白及常见中英文标点均可作为行内提及边界；邮箱、变量名等不会误触发。
        var match = beforeCursor.match(/(^|[\s,，。；;:：、(\[{'"“‘])([@$])([A-Za-z0-9._-]*)$/);
        if (!match) return null;
        trigger = match[2];
        start = cursor - match[2].length - match[3].length;
    }

    var end = cursor;
    while (end < val.length && isCompletionNameChar(val.charAt(end))) end++;
    return {
        trigger: trigger,
        start: start,
        end: end,
        prefix: val.substring(start, cursor)
    };
}

/** 补全要插入的名字：技能用 ref（与技能清单同口径，短名重名时是完整标识），其余用 name */
function completionName(cmd) {
    return (cmd && cmd.type === 'skill' && cmd.ref) ? cmd.ref : cmd.name;
}

function replaceCompletionToken(value, context, name) {
    if (!context || context.start < 0 || context.end < context.start) return null;
    var val = value || '';
    var replacement = context.trigger + name;
    var before = val.substring(0, context.start);
    var after = val.substring(context.end);
    // 末尾补全后留一个空格便于继续输入；已有空白或结束标点时不制造双空格。
    var separator = (!after || !/^[\s,，。；;:：、!?！？)\]}”’]/.test(after)) ? ' ' : '';
    return {
        value: before + replacement + separator + after,
        cursor: before.length + replacement.length + separator.length
    };
}

/**
 * 关闭所有输入区弹出面板（互斥核心）
 * 包括：命令补全、输入历史、循环任务、任务排队、模型与子代理下拉
 */
function closeAllToolbarPanels() {
    hideCmdComplete();
    if (typeof $chatHistoryPanel !== 'undefined' && $chatHistoryPanel) $chatHistoryPanel.removeClass('show');
    if (typeof window.hideLoopPanel === 'function') window.hideLoopPanel();
    else $('#chatLoopPanel, #newChatLoopPanel').hide();
    if (typeof window.collapseQueueDock === 'function') window.collapseQueueDock();
    $('#chatModelSelector, #newChatModelSelector').removeClass('open');
    // 技能 / MCP 选择器与模型、子代理、更多菜单同属输入面板，彼此互斥
    $('.model-selector.cap-selector').removeClass('open');
    $('#chatAgentSelector, #newChatAgentSelector').removeClass('open');
    $('#chatMoreMenu, #newChatMoreMenu').removeClass('open');
    $('#chatModelCurrent, #newChatModelCurrent, #chatAgentCurrent, #newChatAgentCurrent, #chatMoreBtn, #newChatMoreBtn')
        .attr('aria-expanded', 'false');
}
window.closeAllToolbarPanels = closeAllToolbarPanels;

function hasOpenToolbarPanel() {
    return $('.cmd-complete.show, .history-panel.show, #chatLoopPanel:visible, #newChatLoopPanel:visible, .model-selector.open, .agent-selector.open, .more-menu.open').length > 0
        || (typeof window.isQueueDockExpanded === 'function' && window.isQueueDockExpanded());
}
window.hasOpenToolbarPanel = hasOpenToolbarPanel;

function showCmdComplete(inputEl, completeEl, tokenContext) {
    if (!commandsLoaded || commandList.length === 0 || !tokenContext) return;
    closeAllToolbarPanels();
    cmdTokenContext = tokenContext;
    var prefix = tokenContext.prefix;
    var trigger = tokenContext.trigger;
    var query = prefix.substring(1).toLowerCase();
    var filterType = (trigger === '@') ? 'subagent' : (trigger === '$') ? 'skill' : 'command';
    cmdVisibleItems = [];
    var html = '';

    // Add search bar for skills
    if (filterType === 'skill') {
        html += '<div class="cmd-complete-search">'
            + '<input type="text" class="cmd-search-input" placeholder="' + I18n.t('history.searchSkills') + '" autocomplete="off" />'
            + '</div>';
    }

    for (var i = 0; i < commandList.length; i++) {
        var cmd = commandList[i];
        // Filter by type based on trigger
        if (cmd.type !== filterType) continue;
        // 技能：已禁用的不出现；显示与插入用 ref（与技能清单同口径，重名时是完整标识）
        if (filterType === 'skill' && cmd.enabled === false) continue;
        var label = completionName(cmd);
        if (label.toLowerCase().indexOf(query) === 0 || cmd.name.toLowerCase().indexOf(query) === 0 || query.length === 0) {
            cmdVisibleItems.push(cmd);
            var nameClass = (trigger === '@') ? 'cmd-name subagent' : (trigger === '$') ? 'cmd-name skill' : 'cmd-name';
            html += '<div class="cmd-complete-item" data-index="' + (cmdVisibleItems.length - 1) + '" data-base-index="' + (cmdVisibleItems.length - 1) + '">'
                + '<span class="' + nameClass + '">' + escapeHtml(trigger + label) + '</span>'
                + '<span class="cmd-desc">' + escapeHtml(cmd.description || '') + '</span>'
                + '</div>';
        }
    }

    if (cmdVisibleItems.length === 0) {
        hideCmdComplete();
        return;
    }

    cmdTrigger = trigger;
    cmdActiveIndex = -1;
    $(completeEl).html(html).addClass('show');

    // Bind search for skills
    if (filterType === 'skill') {
        var allSkillItems = cmdVisibleItems.slice();
        var $searchInput = $(completeEl).find('.cmd-search-input');
        if ($searchInput.length) {
            $searchInput.on('input', function() {
                var q = this.value.trim().toLowerCase();
                var $items = $(completeEl).find('.cmd-complete-item');
                var newVisible = [];
                $items.each(function() {
                    var $item = $(this);
                    var name = $item.find('.cmd-name').text().toLowerCase().replace(/^\$/, '');
                    if (!q || name.indexOf(q) >= 0) {
                        $item.show();
                        newVisible.push(allSkillItems[parseInt($item.attr('data-base-index'))]);
                    } else {
                        $item.hide();
                    }
                });
                cmdVisibleItems = newVisible;
                $items.filter(':visible').each(function(i) {
                    $(this).attr('data-index', i);
                });
                cmdActiveIndex = -1;
                $items.removeClass('active');
            });
            $searchInput.on('mousedown', function(e) {
                e.stopPropagation();
            });
            $searchInput.on('click', function(e) {
                e.stopPropagation();
            });
            $searchInput.on('keydown', function(e) {
                if (e.key === 'Escape') {
                    hideCmdComplete();
                    inputEl.focus();
                    e.stopPropagation();
                    e.preventDefault();
                    return;
                }
                e.stopPropagation();
            });
        }
    }
}

function hideCmdComplete() {
    // 包含输入面板两处与外部挂接的补全框（如自动化任务编辑器），同一时刻只会有一个可见
    $('.cmd-complete.show').removeClass('show');
    cmdActiveIndex = -1;
    cmdVisibleItems = [];
    cmdTrigger = null;
    cmdTokenContext = null;
}

function applyCmdSelection(inputEl, completeEl) {
    if (cmdActiveIndex >= 0 && cmdActiveIndex < cmdVisibleItems.length && cmdTokenContext) {
        // 鼠标/方向键移动光标不会触发 input 事件，选择时必须重新定位 token，避免使用旧上下文。
        var currentContext = findCompletionToken(inputEl.value, inputEl.selectionStart);
        if (!currentContext || currentContext.trigger !== cmdTokenContext.trigger
                || currentContext.start !== cmdTokenContext.start) {
            hideCmdComplete();
            return;
        }

        var cmd = cmdVisibleItems[cmdActiveIndex];
        var result = replaceCompletionToken(inputEl.value, currentContext, completionName(cmd));
        if (result) {
            inputEl.value = result.value;
            inputEl.setSelectionRange(result.cursor, result.cursor);
            // 外部挂接的输入框可能允许用户手动拖拽高度，由挂接方决定是否自动伸缩
            var attachOpts = inputEl.__cmdCompleteOpts;
            if (!attachOpts || attachOpts.autoResize) autoResize(inputEl);
        }
    }
    hideCmdComplete();
}

function navigateCmdComplete(e, inputEl, completeEl) {
    var $completeEl = $(completeEl);
    if (!$completeEl.hasClass('show')) return false;
    // 输入法组合中，不处理命令补全的回车
    if (composing) return false;

    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
        e.preventDefault();
        var $items = $completeEl.find('.cmd-complete-item:visible');
        if ($items.length === 0) return true;

        // Remove old active
        if (cmdActiveIndex >= 0 && $items[cmdActiveIndex]) {
            $items.eq(cmdActiveIndex).removeClass('active');
        }

        if (e.key === 'ArrowDown') {
            cmdActiveIndex = (cmdActiveIndex + 1) % $items.length;
        } else {
            cmdActiveIndex = cmdActiveIndex <= 0 ? $items.length - 1 : cmdActiveIndex - 1;
        }

        $items.eq(cmdActiveIndex).addClass('active');
        $items[cmdActiveIndex].scrollIntoView({ block: 'nearest' });
        return true;
    }

    if (e.key === 'Tab' || (e.key === 'Enter' && cmdActiveIndex >= 0)) {
        e.preventDefault();
        applyCmdSelection(inputEl, completeEl);
        return true;
    }

    if (e.key === 'Escape') {
        hideCmdComplete();
        return true;
    }

    return false;
}

function handleInputForCommands(e) {
    var inputEl = e.target;
    var completeEl = (inputEl === newChatInput) ? $newChatCmdComplete[0] : $chatCmdComplete[0];
    var tokenContext = findCompletionToken(inputEl.value, inputEl.selectionStart);

    if (tokenContext) {
        showCmdComplete(inputEl, completeEl, tokenContext);
    } else {
        hideCmdComplete();
        if ($chatHistoryPanel.hasClass('show')) {
            hideHistoryPanel();
        }
    }
}

// History button handler (toolbar / more menu)
$('#chatHistoryBtn').on('click', function(e) {
    e.stopPropagation();
    if ($chatHistoryPanel.hasClass('show')) {
        hideHistoryPanel();
    } else {
        showHistoryPanel();
    }
});

// Command, Agent & Skill button handlers
function triggerCmdComplete(inputEl, completeEl, prefix) {
    var val = inputEl.value || '';
    var selectionStart = (typeof inputEl.selectionStart === 'number') ? inputEl.selectionStart : val.length;
    var selectionEnd = (typeof inputEl.selectionEnd === 'number') ? inputEl.selectionEnd : selectionStart;

    if (prefix === '/') {
        // 斜杠命令只在空输入中成立，避免把正文改造成不可执行的“行内命令”。
        if (val.trim()) {
            inputEl.focus();
            return;
        }
        inputEl.value = '/';
        inputEl.setSelectionRange(1, 1);
    } else {
        var before = val.substring(0, selectionStart);
        var after = val.substring(selectionEnd);
        var boundary = before && !/[\s,，。；;:：、(\[{'"“‘]$/.test(before) ? ' ' : '';
        inputEl.value = before + boundary + prefix + after;
        var cursorPos = before.length + boundary.length + prefix.length;
        inputEl.setSelectionRange(cursorPos, cursorPos);
    }

    inputEl.focus();
    var tokenContext = findCompletionToken(inputEl.value, inputEl.selectionStart);
    showCmdComplete(inputEl, completeEl, tokenContext);
}
$('#newChatCmdBtn, #chatCmdBtn').on('click', function() {
    var isWelcome = this.id.indexOf('newChat') === 0;
    triggerCmdComplete(isWelcome ? newChatInput : chatInput, isWelcome ? $newChatCmdComplete[0] : $chatCmdComplete[0], '/');
});
$('#newChatAgentBtn, #chatAgentBtn').on('click', function() {
    var isWelcome = this.id.indexOf('newChat') === 0;
    triggerCmdComplete(isWelcome ? newChatInput : chatInput, isWelcome ? $newChatCmdComplete[0] : $chatCmdComplete[0], '@');
});
$('#newChatSkillBtn, #chatSkillBtn').on('click', function() {
    var isWelcome = this.id.indexOf('newChat') === 0;
    triggerCmdComplete(isWelcome ? newChatInput : chatInput, isWelcome ? $newChatCmdComplete[0] : $chatCmdComplete[0], '$');
});

$(newChatInput).on('input', handleInputForCommands);
$(chatInput).on('input', handleInputForCommands);

// composition 状态追踪（使用自定义标志解决 macOS 输入法选词 Enter 时序问题）
$(document).on('compositionstart', function() { composing = true; });
$(document).on('compositionend', function() { composing = false; });

// 在 textarea 光标处插入文本的辅助函数
function insertAtCursor(textarea, text) {
    var start = textarea.selectionStart;
    var end = textarea.selectionEnd;
    textarea.value = textarea.value.substring(0, start) + text + textarea.value.substring(end);
    textarea.selectionStart = textarea.selectionEnd = start + text.length;
    $(textarea).trigger('input');
}

// Keyboard navigation for command completion
$(newChatInput).on('keydown', function(e) {
    // 输入法正在组合中（如拼音选词），不触发发送
    if (isInputComposing(e)) return;
    var handled = navigateCmdComplete(e, newChatInput, $newChatCmdComplete[0]);
    if (handled) return;
    // 输入框为空 + 左/右键 → 切换循环任务面板
    if (!newChatInput.value.trim() && (e.key === 'ArrowLeft' || e.key === 'ArrowRight')) {
        e.preventDefault();
        if (typeof window.toggleLoopPanel === 'function') window.toggleLoopPanel();
        return;
    }
    if (e.key === 'Enter' && !e.shiftKey && !e.altKey) { e.preventDefault(); sendMessage(); return; }
    // Alt+Enter (macOS: Option+Enter) 换行
    if (e.key === 'Enter' && e.altKey) { e.preventDefault(); insertAtCursor(newChatInput, '\n'); }
});
$(chatInput).on('keydown', function(e) {
    // 输入法正在组合中（如拼音选词），不触发发送
    if (isInputComposing(e)) return;
    // Esc 优先关闭当前可见面板，避免误删队尾消息
    if (e.key === 'Escape' && hasOpenToolbarPanel()) {
        e.preventDefault();
        closeAllToolbarPanels();
        return;
    }
    // 没有浮层时，空输入 Esc 才取消队尾并回填
    if (e.key === 'Escape') {
        var escSess = activeSessionId && sessionMap[activeSessionId];
        if (escSess && escSess.messageQueue && escSess.messageQueue.length
            && !chatInput.value.trim() && getActiveDraftFiles().length === 0) {
            e.preventDefault();
            if (typeof cancelLastQueuedToInput === 'function') cancelLastQueuedToInput(escSess);
            return;
        }
    }
    // 优先级1：命令补全导航
    var handled = navigateCmdComplete(e, chatInput, $chatCmdComplete[0]);
    if (handled) return;
    // 优先级2：历史面板导航（面板已打开时）
    handled = navigateHistory(e);
    if (handled) return;
    // 优先级3：任务运行中 Tab=加入排队（补全/历史面板均未激活；修饰键排除，Shift+Tab 保留原生反向焦点）。
    // 与 Enter=立即插话（steer）互补：排队在本轮结束后作为新任务发送（对齐 Codex v0.98 起的默认键位）
    if (e.key === 'Tab' && !e.shiftKey && !e.altKey && !e.ctrlKey && !e.metaKey) {
        var tabSess = activeSessionId && sessionMap[activeSessionId];
        if (tabSess && tabSess.isStreaming && !tabSess.stopRequested) {
            e.preventDefault();
            var draftFiles = getActiveDraftFiles();
            if (chatInput.value.trim() || draftFiles.length) {
                enqueueMessage(tabSess, getInputText(), draftFiles.slice());
                chatInput.focus();
            }
            return;
        }
    }
    // 触发条件：输入框为空 + 上/下键 → 打开历史面板
    if (!chatInput.value.trim() && (e.key === 'ArrowUp' || e.key === 'ArrowDown')) {
        e.preventDefault();
        showHistoryPanel();
        return;
    }
    // 输入框为空 + 左/右键 → 切换循环任务面板
    if (!chatInput.value.trim() && (e.key === 'ArrowLeft' || e.key === 'ArrowRight')) {
        e.preventDefault();
        if (typeof window.toggleLoopPanel === 'function') window.toggleLoopPanel();
        return;
    }
    if (e.key === 'Enter' && !e.shiftKey && !e.altKey) { e.preventDefault(); sendMessage(); return; }
    // Alt+Enter (macOS: Option+Enter) 换行
    if (e.key === 'Enter' && e.altKey) { e.preventDefault(); insertAtCursor(chatInput, '\n'); }
});

// Click on completion item
$newChatCmdComplete.on('click', function(e) {
    var $item = $(e.target).closest('.cmd-complete-item');
    if ($item.length) {
        cmdActiveIndex = parseInt($item.attr('data-index'));
        applyCmdSelection(newChatInput, $newChatCmdComplete[0]);
        newChatInput.focus();
    }
});
$chatCmdComplete.on('click', function(e) {
    var $item = $(e.target).closest('.cmd-complete-item');
    if ($item.length) {
        cmdActiveIndex = parseInt($item.attr('data-index'));
        applyCmdSelection(chatInput, $chatCmdComplete[0]);
        chatInput.focus();
    }
});

/**
 * 把输入面板的 / @ $ 补全挂到任意 textarea 上（触发规则、候选清单、键盘导航与替换全部复用）。
 * opts.place(completeEl, inputEl)：补全框打开后的定位回调（滚动容器内可改 fixed 定位）；
 * opts.autoResize：选中后是否按内容自动伸缩高度（缺省不伸缩）。
 * 挂接方自己的 Enter 等按键逻辑在补全框未处理时照常生效。
 */
function attachCmdComplete(inputEl, completeEl, opts) {
    if (!inputEl || !completeEl) return;
    opts = opts || {};
    inputEl.__cmdCompleteOpts = opts;
    function show(tokenContext) {
        showCmdComplete(inputEl, completeEl, tokenContext);
        if ($(completeEl).hasClass('show') && typeof opts.place === 'function') opts.place(completeEl, inputEl);
    }
    $(inputEl).on('input', function() {
        var tokenContext = findCompletionToken(inputEl.value, inputEl.selectionStart);
        if (tokenContext) show(tokenContext);
        else if ($(completeEl).hasClass('show')) hideCmdComplete();
    });
    $(inputEl).on('keydown', function(e) {
        if (isInputComposing(e)) return;
        if (navigateCmdComplete(e, inputEl, completeEl)) e.stopPropagation();
    });
    // 失焦到补全框以外时收起（点到补全框内的搜索框不算）
    $(inputEl).on('blur', function() {
        setTimeout(function() {
            if (!completeEl.contains(document.activeElement) && document.activeElement !== inputEl) {
                $(completeEl).removeClass('show');
            }
        }, 150);
    });
    $(completeEl).on('mousedown', function(e) {
        // 点击候选项时保持输入框焦点，避免 blur 先于 click 收起补全框
        if (!$(e.target).closest('.cmd-search-input').length) e.preventDefault();
    });
    $(completeEl).on('click', function(e) {
        e.stopPropagation();
        var $item = $(e.target).closest('.cmd-complete-item');
        if ($item.length) {
            cmdActiveIndex = parseInt($item.attr('data-index'));
            applyCmdSelection(inputEl, completeEl);
            inputEl.focus();
        }
    });
    return {
        trigger: function(prefix) {
            triggerCmdComplete(inputEl, completeEl, prefix);
            if ($(completeEl).hasClass('show') && typeof opts.place === 'function') opts.place(completeEl, inputEl);
        }
    };
}
window.CmdComplete = {
    attach: attachCmdComplete,
    hide: hideCmdComplete,
    isOpen: function(completeEl) { return $(completeEl).hasClass('show'); }
};

// Hide on outside click
$(document).on('click', function(e) {
    var $target = $(e.target);
    if (!$target.closest('.cmd-complete, .history-panel, textarea, .more-menu, .more-menu-btn').length) {
        hideCmdComplete();
        hideHistoryPanel();
    }
});

/* ===== Input History Panel (chatInput only) ===== */
var $chatHistoryPanel = $('#chatHistoryPanel');
var historyActiveIndex = -1;

/**
 * 从当前会话 DOM 中提取用户发送过的文本，倒序返回（最新在前）
 * 返回 [{text, idx, time}]
 */
function extractUserMessages() {
    var sess = activeSessionId ? sessionMap[activeSessionId] : null;
    if (!sess) return [];
    var $rows = $(sess.container).find('.msg-row.user');
    var items = [];
    for (var i = $rows.length - 1; i >= 0; i--) {
        var $row = $($rows[i]);
        var $bubble = $row.find('.msg-bubble');
        if (!$bubble.length) continue;
        var $lastSpan = $bubble.find('.user-msg-text');
        var rawMd = $lastSpan.length ? ($lastSpan.attr('data-md-raw') || '').trim() : '';
        var text = rawMd || ($lastSpan.length ? $lastSpan.text().trim() : '');
        if (!text) continue;
        // 去重
        var dup = false;
        for (var j = 0; j < items.length; j++) {
            if (items[j].text === text) { dup = true; break; }
        }
        if (dup) continue;
        var idx = parseInt($row.attr('data-user-msg-idx'));
        var time = $bubble.find('.msg-time').text() || '';
        items.push({ text: text, idx: isNaN(idx) ? -1 : idx, time: time });
    }
    return items;
}

function showHistoryPanel() {
    closeAllToolbarPanels();
    var messages = extractUserMessages();
    if (messages.length === 0) {
        $chatHistoryPanel.html('<div class="history-panel-empty">' + I18n.t('history.emptyHistory') + '</div>');
    } else {
        var html = '<div class="history-panel-search">'
            + '<input type="text" class="history-search-input" placeholder="' + I18n.t('history.searchHistoryMessages') + '" />'
            + '</div>';
        html += '<div class="history-panel-list">';
        for (var i = 0; i < messages.length; i++) {
            var display = messages[i].text.length > 80
                ? messages[i].text.substring(0, 80) + '...'
                : messages[i].text;
            var timeStr = messages[i].time ? '<span class="history-item-time">' + escapeHtml(messages[i].time) + '</span>' : '';
            html += '<div class="history-panel-item" data-index="' + i + '" data-msg-idx="' + messages[i].idx + '">'
                + '<span class="history-item-text">' + escapeHtml(display) + '</span>'
                + '<span class="history-item-actions">'
                + timeStr
                + '<button class="history-locate-btn" title="' + I18n.t('history.locateMessage') + '">◎</button>'
                + '</span>'
                + '</div>';
        }
        html += '</div>';
        $chatHistoryPanel.html(html);

        // 绑定搜索过滤
        var $searchInput = $chatHistoryPanel.find('.history-search-input');
        $searchInput.on('input', function() {
            var query = this.value.trim().toLowerCase();
            var $items = $chatHistoryPanel.find('.history-panel-item');
            for (var k = 0; k < $items.length; k++) {
                var txt = $($items[k]).find('.history-item-text').text().toLowerCase();
                if (!query || txt.indexOf(query) >= 0) {
                    $($items[k]).show();
                } else {
                    $($items[k]).hide();
                }
            }
        });

        // 阻止搜索框按键冒泡，避免干扰历史面板导航
        $searchInput.on('keydown', function(e) {
            if (e.key === 'Escape') {
                hideHistoryPanel();
                chatInput.focus();
                e.stopPropagation();
                return;
            }
            e.stopPropagation();
        });
    }
    historyActiveIndex = -1;
    $chatHistoryPanel.addClass('show');
}

function hideHistoryPanel() {
    $chatHistoryPanel.removeClass('show');
    historyActiveIndex = -1;
}

function applyHistorySelection() {
    var messages = extractUserMessages();
    if (historyActiveIndex >= 0 && historyActiveIndex < messages.length) {
        chatInput.value = messages[historyActiveIndex].text;
        autoResize(chatInput);
    }
    hideHistoryPanel();
}

/**
 * 定位到指定 idx 的用户消息，平滑滚动并高亮闪烁
 */
function locateUserMessage(msgIdx) {
    if (isNaN(msgIdx) || msgIdx < 0) return;
    var sess = activeSessionId ? sessionMap[activeSessionId] : null;
    if (!sess) return;
    var $target = $(sess.container).find('.msg-row.user[data-user-msg-idx="' + msgIdx + '"]');
    if (!$target.length) return;

    // 先关闭历史面板
    hideHistoryPanel();

    // 滚动到目标消息
    $target[0].scrollIntoView({ behavior: 'smooth', block: 'center' });

    // 高亮闪烁
    $target.addClass('msg-highlight');
    setTimeout(function() {
        $target.removeClass('msg-highlight');
    }, 1800);
}

/**
 * 处理历史面板内的键盘导航，返回 true 表示已消费事件
 */
function navigateHistory(e) {
    if (!$chatHistoryPanel.hasClass('show')) return false;
    if (composing) return false;

    var $items = $chatHistoryPanel.find('.history-panel-item');

    if (e.key === 'ArrowUp' || e.key === 'ArrowDown') {
        e.preventDefault();
        if ($items.length === 0) return true;
        if (historyActiveIndex >= 0 && $items[historyActiveIndex]) {
            $items.eq(historyActiveIndex).removeClass('active');
        }
        if (e.key === 'ArrowDown') {
            historyActiveIndex = (historyActiveIndex + 1) % $items.length;
        } else {
            historyActiveIndex = historyActiveIndex <= 0
                ? $items.length - 1
                : historyActiveIndex - 1;
        }
        $items.eq(historyActiveIndex).addClass('active');
        $items[historyActiveIndex].scrollIntoView({ block: 'nearest' });
        return true;
    }

    if (e.key === 'Enter' || e.key === 'Tab') {
        e.preventDefault();
        applyHistorySelection();
        chatInput.focus();
        return true;
    }

    if (e.key === 'Escape') {
        hideHistoryPanel();
        return true;
    }

    return false;
}

// Click on history item — text area fills input, locate button jumps to message
$chatHistoryPanel.on('click', function(e) {
    var $locateBtn = $(e.target).closest('.history-locate-btn');
    if ($locateBtn.length) {
        var $item = $locateBtn.closest('.history-panel-item');
        var msgIdx = parseInt($item.attr('data-msg-idx'));
        if (!isNaN(msgIdx)) locateUserMessage(msgIdx);
        return;
    }
    var $item = $(e.target).closest('.history-panel-item');
    if ($item.length) {
        historyActiveIndex = parseInt($item.attr('data-index'));
        applyHistorySelection();
        chatInput.focus();
    }
});
