/* Chat send, stream transport/lifecycle and event replay. */
/* Queue/steer handling is in chat-queue.js; platform binding flows are in integrations/chat-bindings.js. */

/* ===== Send from both inputs ===== */
$(newChatSendBtn).on('click', function() { sendMessage(); });
$(chatSendBtn).on('click', function() {
    if (btnMode === 'stop' && activeSessionId && sessionMap[activeSessionId]) {
        var sess = sessionMap[activeSessionId];
        // 已在等待服务端 done，避免重复 interrupt
        if (sess.stopRequested) return;
        sess.stopRequested = true;
        // 标记本轮因 Stop 结束：finish 时不再 drain 排队
        sess._stoppedTurn = true;
        // 尚在提交中的插话也必须进入放弃态；HTTP 迟到后只允许撤销，不能回落重发。
        markSubmittingSteersDiscarded(sess);
        // Stop = 中断当前 + 取消 session 队列中的待执行项
        clearMessageQueue(sess, true);
        if (typeof updateStreamingPlaceholder === 'function') updateStreamingPlaceholder();
        // 提交 interrupt；不在本地立即 finishStream
        // 等服务端 error(取消) + trace + done 到齐后再收尾，避免迟到 chunk 被当成新流
        try {
            $.post('/web/chat/interrupt?sessionId=' + encodeURIComponent(activeSessionId))
                .fail(function(err) {
                    console.warn('[stop] interrupt request failed:', err);
                    // HTTP 请求失败时用短兜底快速恢复按鈕，无需等待 4s
                    if (sess._stopFallbackTimer) clearTimeout(sess._stopFallbackTimer);
                    sess._stopFallbackTimer = setTimeout(function() {
                        sess._stopFallbackTimer = null;
                        if (sess.isStreaming && sess.stopRequested) {
                            finishStream(sess);
                        }
                    }, 1500);
                });
        } catch (e) {
            console.warn('[stop] interrupt failed:', e);
        }
        // 兜底：服务端异常未回 done 时，避免按钮永久卡在 stop
        if (sess._stopFallbackTimer) clearTimeout(sess._stopFallbackTimer);
        sess._stopFallbackTimer = setTimeout(function() {
            sess._stopFallbackTimer = null;
            if (sess.isStreaming && sess.stopRequested) {
                finishStream(sess);
            }
        }, 4000);
    } else {
        sendMessage();
    }
});

/* ===== Click to focus ===== */
$('.newchat-input-box').on('click', function(e) {
    if (!$(e.target).closest('button').length && !$(e.target).closest('.loop-panel').length && !$(e.target).closest('.model-dropdown').length) newChatInput.focus();
});
$('.input-box').on('click', function(e) {
    if (!$(e.target).closest('button').length && !$(e.target).closest('.history-panel').length && !$(e.target).closest('.loop-panel').length && !$(e.target).closest('.model-dropdown').length) chatInput.focus();
});

/* ===== New Chat ===== */
$(newChatBtn).on('click', function() {
    if (typeof closeCenterViewer === 'function') closeCenterViewer();
    currentChatIndex = -1;
    switchToWelcomeMode();
    updateHistoryUI();
});

/* ===== Message Queue (运行中 follow-up 排队) ===== */
function sendMessage() {
    var text = getInputText();
    var streamSess = activeSessionId && sessionMap[activeSessionId];
    var draftFiles = getActiveDraftFiles();

    /* 无可用模型：拦截发送并引导配置 */
    if (typeof modelList !== 'undefined' && modelList && modelList.length === 0) {
        showToast(I18n.t('newchat.noModelHint'), 'error', 2500);
        return;
    }


    if (!isChatInputWithinLimit(text, true)) {
        if (inChatMode) chatInput.focus();
        else newChatInput.focus();
        return;
    }

    // 完成通知需要浏览器授权，而授权框只能在用户手势里弹：首次发送时请求一次
    if (typeof window._requestNotifyPerm === 'function') window._requestNotifyPerm();

    /* 空闲 + 有排队：允许空 Enter 续发队头；有内容则入队尾再 drain */
    if (streamSess && !streamSess.isStreaming
        && !streamSess.stopRequested && !streamSess._stoppedTurn
        && getPendingQueueItems(streamSess).length) {
        if (!text && draftFiles.length === 0) {
            drainMessageQueue(streamSess);
            chatInput.focus();
            return;
        }
        if (text && text.charAt(0) === '/') {
            showToast(I18n.t('streaming.clearQueueBeforeCommand'), 'error', 2000);
            return;
        }
        // 入队失败（如超限）时仍尝试 drain 已有队列，避免卡住
        enqueueMessage(streamSess, text, draftFiles.slice());
        drainMessageQueue(streamSess);
        chatInput.focus();
        return;
    }

    if (!text && draftFiles.length === 0) return;

    /* 活动会话 streaming：Enter=立即插话（steer）；附件降级排队（附件语义属“新任务”） */
    if (streamSess && streamSess.isStreaming) {
        if (streamSess.stopRequested) {
            showToast(I18n.t('streaming.stoppingWaitSend'), 'info', 1500);
            return;
        }
        // 斜杠命令不进排队也不插入，避免语义错乱
        if (text && text.charAt(0) === '/') {
            showToast(I18n.t('streaming.stopBeforeCommand'), 'error', 2000);
            return;
        }
        if (draftFiles.length > 0) {
            showToast(I18n.t('streaming.steerAttachDemote'), 'info', 1800);
            enqueueMessage(streamSess, text, draftFiles.slice());
            chatInput.focus();
            return;
        }
        if (!text) return;
        steerMessage(streamSess, text);
        chatInput.focus();
        return;
    }

    /* /clear 命令：先发送到服务端清后端数据，流结束后再清前端 UI */
    if (text === '/clear') {
        clearInput(streamSess);
        clearAttachmentPreview(streamSess);
        if (!inChatMode) switchToChatMode();
        setActiveSession(SESSION_ID);
        var clearSess = sessionMap[SESSION_ID];
        if (clearSess) {
            clearSess._pendingClear = true;
            // /clear 会清会话，同步清掉普通排队并撤销待生效插话
            if (getPendingQueueItems(clearSess).length
                || (clearSess.steerPending && clearSess.steerPending.length)) {
                clearMessageQueue(clearSess, true);
            }
            sendCommandSilent('/clear', null);
        }
        chatInput.focus();
        return;
    }

    var filesToSend = draftFiles.slice(); // snapshot
    var displayText = buildDisplayText(text, filesToSend);

    // 统一由 sendMessageCore 负责 setActiveSession / 开流，避免重复调度 drain
    var sess = streamSess || getOrCreateSession(SESSION_ID);
    clearInput(sess);
    clearAttachmentPreview(sess);
    sendMessageCore(sess, text, filesToSend, { displayText: displayText });
}

function sendWithFormData(sess, text, filesToSend) {
    sendWithFormDataGrouped(sess, text, filesToSend);
}

/* ===== 静默发送斜杠命令 =====
   与 sendMessage 不同：不渲染用户气泡（避免出现 "/rerun" 这样的丑斜杠文本），
   只进入流式等待态并发起命令。供最后一条 AI 消息的“重新运行/继续运行”按钮使用。
   onBeforeSend：发起前的同步回调（如清理旧 DOM）。 */
function sendCommandSilent(cmdText, onBeforeSend) {
    if (!activeSessionId || !sessionMap[activeSessionId]) return;
    var sess = sessionMap[activeSessionId];
    /* 流式进行中禁止重复触发 */
    if (sess.isStreaming) return;
    // 有排队时禁止静默命令插队（/clear 由 sendMessage 先清队列再调用）
    if (getPendingQueueItems(sess).length) {
        if (typeof showToast === 'function') {
            showToast(I18n.t('streaming.clearQueueBeforeCommand'), 'error', 2000);
        }
        return;
    }
    if (sess.stopRequested || sess._stoppedTurn) {
        if (typeof showToast === 'function') {
            showToast(I18n.t('streaming.stoppingWaitRetry'), 'info', 1500);
        }
        return;
    }

    if (typeof onBeforeSend === 'function') {
        try { onBeforeSend(sess); } catch (e) {}
    }

    if (!inChatMode) switchToChatMode();

    // 先标记 streaming，再 setActiveSession，避免会话切换时误触发 drain
    sess.isStreaming = true;
    sess.stopRequested = false;
    sess._stoppedTurn = false;
    sess.acceptingStream = true;
    sess._streamClosed = false;
    sess._closedRunId = null;
    sess.currentRunId = null;
    isStreaming = true;
    sess.messageStartTime = Date.now();
    setActiveSession(sess.sessionId);
    setBtnStopMode();
    resetStreamState(sess);
    showThinking(sess);
    if (typeof startRoundElapsed === 'function') startRoundElapsed(sess);
    if (typeof updateStreamingPlaceholder === 'function') updateStreamingPlaceholder();

    sendWithFormDataGrouped(sess, cmdText, []);
}
window.sendCommandSilent = sendCommandSilent;

function sendWithFormDataGrouped(sess, text, filesToSend, options) {
    options = options || {};
    if (sess.eventSource) { sess.eventSource.close(); sess.eventSource = null; }
    var model = (options.model !== undefined && options.model !== null)
        ? options.model
        : getSelectedModel();
    var formData = new FormData();
    // 文本按文件 part 发送：feathttp 的 multipart 普通字段受 readBuffer 大小约束，
    // 大段文本可能在尚未达到 maxBodySize 时就被判为 400；文件 part 则支持流式解码。
    formData.append('inputPayload', new Blob([text], { type: 'text/plain;charset=UTF-8' }), 'input.txt');
    formData.append('sessionId', sess.sessionId);
    if (model) formData.append('model', model);
    var effort = (options.reasoningEffort !== undefined && options.reasoningEffort !== null)
        ? options.reasoningEffort
        : (typeof getSelectedReasoning === 'function' ? getSelectedReasoning() : '');
    if (effort) formData.append('reasoningEffort', effort);
    // 思考模式独立参数：仅显式 on/off 时携带（'' 不干预，跟随模型/effort 默认）
    var thinking = (options.thinkingMode !== undefined && options.thinkingMode !== null)
        ? options.thinkingMode
        : (typeof getSelectedThinking === 'function' ? getSelectedThinking() : '');
    if (thinking) formData.append('thinkingMode', thinking);
    var selectedAgent = options.selectedAgent;
    if (selectedAgent === undefined && typeof getSelectedAgent === 'function') {
        selectedAgent = getSelectedAgent();
    }
    if (selectedAgent) formData.append('selectedAgent', selectedAgent);
    // 当前界面语言：作为新一轮对话的语言（审批/续流由后端忽略，沿用原来那一轮）
    var locale = options.locale || currentUiLocale();
    if (locale) formData.append('locale', locale);
    for (var i = 0; i < filesToSend.length; i++) {
        formData.append('attachments', filesToSend[i].file, filesToSend[i].name);
        formData.append('attachmentTypes', filesToSend[i].attachmentsType || 'file');
    }

    // 标记流式状态，WebSocket onmessage 会处理数据
    sess.isStreaming = true;
    sess.stopRequested = false;
    sess.acceptingStream = true;
    sess._streamClosed = false;
    sess._closedRunId = null;
    if (!sess.messageStartTime) sess.messageStartTime = Date.now();
    if (sess.sessionId === activeSessionId) {
        isStreaming = true;
        setBtnStopMode();
        if (typeof updateStreamingPlaceholder === 'function') updateStreamingPlaceholder();
    }
    resetStreamState(sess);
    showThinking(sess);
    // 兜底起表（外部推送 / 未走 sendMessage 的入口）；已 start 则不重置
    if (typeof startRoundElapsed === 'function') startRoundElapsed(sess);

    $.ajax({
        url: SSE_ENDPOINT,
        method: 'POST',
        data: formData,
        processData: false,
        contentType: false
    }).done(function() {
        // HTTP 响应只有 {"status":"ok"}，实际数据通过 WebSocket 推送
    }).fail(function(err) {
        console.error('Send error:', err);
        var status = err && err.status;
        var errorText;
        if (status === 413) {
            // 后端 LimitedInputStream 超限，给出可行动的提示而非裸状态码
            errorText = I18n.t('streaming.inputTooLarge', {max: Math.floor(MAX_CHAT_INPUT_BYTES / 1000)});
        } else if (status) {
            errorText = I18n.t('im.requestFailed', {status: 'HTTP ' + status});
        } else {
            errorText = I18n.t('toast.networkErrorRetry');
        }
        // toast 负责即时反馈，系统通知保留在消息流中，避免用户错过短暂提示。
        if (typeof showToast === 'function') showToast(errorText, 'error', 3500);
        if (typeof appendSystemNotice === 'function') appendSystemNotice(sess, errorText);
        sess._turnFailed = true;
        finishStream(sess);
    });
}
window.sendWithFormDataGrouped = sendWithFormDataGrouped;

/* ===== WebEvent / SAEP 2.0 Native Dispatcher (Session-Aware) =====
 * 基于 SAEP 2.0 规范的原生事件分发架构，直接解构 event + payload
 */
var AgentEventDispatcher = {
    // 统一将输入归一化为 SAEP 2.0 WebEvent 结构
    toWebEvent(raw) {
        if (!raw || !raw.event) return null;
        return {
            event: raw.event,
            sessionId: raw.sessionId,
            runId: raw.runId,
            taskId: raw.taskId,
            // 同一 taskId 续跑时靠它区分各次调用（每次调用一个 task 组）；漏掉它会退回按 taskId 合组
            parentCallId: raw.parentCallId,
            reasonId: raw.reasonId,
            agentName: raw.agentName,
            taskDescription: raw.taskDescription,
            timestamp: raw.timestamp || Date.now(),
            payload: raw.payload || {}
        };
    }
};

var _STREAM_BATCH_EVENTS = {
    'message.delta': 1,
    'thought.delta': 1
};

/* ===== UI 扩展块渲染（SAEP 2.0 ui.render / ui.patch） ===== */
var _uiBlockStylesInjected = false;
function ensureUiBlockStyles() {
    if (_uiBlockStylesInjected) return;
    _uiBlockStylesInjected = true;
    var css = ''
        + '.ui-block{border:1px solid var(--border-color,#e3e3e8);border-radius:10px;margin:10px 0;overflow:hidden;background:var(--panel-bg,#fff);}'
        + '.ui-block-head{display:flex;align-items:center;justify-content:space-between;padding:8px 12px;background:var(--panel-bg-2,#f6f7f9);border-bottom:1px solid var(--border-color,#e3e3e8);font-weight:600;}'
        + '.ui-block-body{padding:10px 12px;overflow:auto;max-height:360px;}'
        + '.ui-block table{border-collapse:collapse;width:100%;font-size:13px;}'
        + '.ui-block th,.ui-block td{border:1px solid var(--border-color,#e3e3e8);padding:4px 8px;text-align:left;}'
        + '.ui-block-actions{padding:8px 12px;display:flex;gap:8px;flex-wrap:wrap;border-top:1px solid var(--border-color,#e3e3e8);}'
        + '.ui-block-actions button{cursor:pointer;}';
    var style = document.createElement('style');
    style.textContent = css;
    document.head.appendChild(style);
}

function findUiBubble(sess) {
    if (sess.currentBubbleEl) {
        var b = $(sess.currentBubbleEl).closest('.msg-bubble')[0];
        if (b) return b;
    }
    if (typeof ensureAssistantBubble === 'function') ensureAssistantBubble(sess);
    if (sess.currentBubbleEl) return $(sess.currentBubbleEl).closest('.msg-bubble')[0];
    return null;
}

function _uiBlockCells(val) {
    if (val == null) return [];
    if (Array.isArray(val)) return val.map(function (v) { return v == null ? '' : String(v); });
    var s = String(val);
    if (s.indexOf('|') >= 0) return s.split('|').map(function (x) { return x.trim(); });
    return [s];
}

function renderUiBlockBody(body, payload) {
    var type = payload.type || 'card';
    var props = payload.props || {};
    if (type === 'table') {
        var columns = _uiBlockCells(props.columns);
        var rowsSrc = props.rows;
        var rowList = Array.isArray(rowsSrc) ? rowsSrc : (rowsSrc == null ? [] : [rowsSrc]);
        var table = document.createElement('table');
        if (columns.length) {
            var thead = document.createElement('thead');
            var trh = document.createElement('tr');
            for (var c = 0; c < columns.length; c++) {
                var th = document.createElement('th');
                th.textContent = columns[c];
                trh.appendChild(th);
            }
            thead.appendChild(trh);
            table.appendChild(thead);
        }
        var tbody = document.createElement('tbody');
        for (var r = 0; r < rowList.length; r++) {
            var tr = document.createElement('tr');
            var row = _uiBlockCells(rowList[r]);
            for (var c2 = 0; c2 < row.length; c2++) {
                var td = document.createElement('td');
                td.textContent = row[c2];
                tr.appendChild(td);
            }
            tbody.appendChild(tr);
        }
        table.appendChild(tbody);
        body.appendChild(table);
    } else {
        var pre = document.createElement('pre');
        pre.style.whiteSpace = 'pre-wrap';
        pre.textContent = JSON.stringify(props, null, 2);
        body.appendChild(pre);
    }
}

function renderUiBlock(sess, payload) {
    if (!sess || !payload) return;
    ensureUiBlockStyles();
    if (!sess.uiBlocks) sess.uiBlocks = {};
    var blockId = payload.blockId || ('blk-' + Math.random().toString(36).slice(2));
    var bubble = findUiBubble(sess);
    if (!bubble) return;

    var block = document.createElement('div');
    block.className = 'ui-block';
    block.setAttribute('data-block-id', blockId);

    var head = document.createElement('div');
    head.className = 'ui-block-head';
    var titleEl = document.createElement('span');
    titleEl.className = 'ui-block-title';
    titleEl.textContent = payload.title || '';
    head.appendChild(titleEl);
    if (payload.schemaVersion) {
        var ver = document.createElement('span');
        ver.style.opacity = '0.6';
        ver.style.fontSize = '12px';
        ver.textContent = 'v' + payload.schemaVersion;
        head.appendChild(ver);
    }
    block.appendChild(head);

    var body = document.createElement('div');
    body.className = 'ui-block-body';
    renderUiBlockBody(body, payload);
    block.appendChild(body);

    var actions = payload.actions || [];
    if (actions.length) {
        var actBar = document.createElement('div');
        actBar.className = 'ui-block-actions';
        for (var i = 0; i < actions.length; i++) {
            (function(a) {
                var btn = document.createElement('button');
                var kind = a.kind || 'default';
                btn.className = 'btn btn-' + (kind === 'danger' ? 'danger' : (kind === 'primary' ? 'primary' : 'default'));
                btn.textContent = a.label || a.id || 'Action';
                btn.setAttribute('data-action-id', a.id || '');
                btn.addEventListener('click', function() {
                    postUiAction(sess, blockId, a.id, {});
                    btn.disabled = true;
                });
                actBar.appendChild(btn);
            })(actions[i]);
        }
        block.appendChild(actBar);
    }

    // 插入 .msg-bubble 内（.msg-actions 之前），保持稳定不被流式清理移除
    var actionsEl = bubble.querySelector('.msg-actions');
    if (actionsEl) bubble.insertBefore(block, actionsEl);
    else bubble.appendChild(block);

    sess.uiBlocks[blockId] = { el: block, titleEl: titleEl, bodyEl: body };
}

function patchUiBlock(sess, payload) {
    if (!sess || !payload || !sess.uiBlocks) return;
    var ref = sess.uiBlocks[payload.blockId];
    if (!ref) return;
    var op = payload.op || 'replace';
    var path = payload.path || '';
    var value = payload.value;
    if (path === '/title') {
        if (ref.titleEl) ref.titleEl.textContent = (value == null ? '' : String(value));
    } else if (path === '/props') {
        if (ref.bodyEl) {
            ref.bodyEl.innerHTML = '';
            renderUiBlockBody(ref.bodyEl, { type: payload.type || 'card', props: value || {} });
        }
    } else if (op === 'replace') {
        if (ref.bodyEl) {
            ref.bodyEl.innerHTML = '';
            renderUiBlockBody(ref.bodyEl, { type: payload.type || 'card', props: value || {} });
        }
    }
}

function postUiAction(sess, blockId, actionId, formData) {
    if (!sess) return;
    $.post('/web/chat/ui_action', {
        sessionId: sess.sessionId,
        blockId: blockId,
        actionId: actionId,
        formData: JSON.stringify(formData || {}),
        locale: currentUiLocale()
    }).fail(function(err) {
        console.warn('[ui_action] post failed:', err);
    });
}
window.postUiAction = postUiAction;

function processWebEventNow(sess, webEvt) {
    if (!webEvt || !webEvt.event) return;
    try {
        if (sess.silenceTimer) {
            clearTimeout(sess.silenceTimer);
        }

        removeInlineThinking(sess);

        var event = webEvt.event;
        var p = webEvt.payload || {};
        var taskId = webEvt.taskId;
        // 发起本次子任务调用的父工具调用：同一 taskId 续跑时靠它区分各次调用（每次调用一个 task 组）
        var parentCallId = webEvt.parentCallId || null;
        var reasonId = webEvt.reasonId;
        var agentName = webEvt.agentName;
        // 子任务描述来自信封层（每个子代理事件都带），流式首个事件即可确定 task 组标题
        var taskDescription = webEvt.taskDescription;

        // 存储当前 runId
        if (webEvt.runId) {
            sess.currentRunId = webEvt.runId;
            /* 「重新运行」清屏时摘掉了 user 行上的陈旧 runId（旧轮消息已被后端 /rerun 删除）。
             * 新一轮 runId 一到就补回锚点，否则该行的删除/重跑会退化成按 DOM 行数猜条数。 */
            if (sess.pendingRunIdRow) {
                if (sess.pendingRunIdRow.parentNode && !sess.pendingRunIdRow.getAttribute('data-run-id')) {
                    sess.pendingRunIdRow.setAttribute('data-run-id', webEvt.runId);
                }
                sess.pendingRunIdRow = null;
            }
        }

        // 捕获消息来源标识
        if (p.sourceLabel && !sess.currentSourceLabel) {
            sess.currentSourceLabel = p.sourceLabel;
        }

        // 确定是否需要创建或定位 streamSegment
        var isVisualEvent = (event === 'message.delta' || event === 'thought.delta' || event === 'tool.start');
        var isActionEndWithoutPending = (event === 'tool.end' && !findPendingToolCard(sess, p.callId, null).pending);
        var segment = null;

        if (isVisualEvent || isActionEndWithoutPending) {
            // 注意：不能用 p.title —— tool.start/tool.end 的 title 是工具标题，会污染 task 组标题
            segment = ensureStreamSegment(sess, taskId, taskDescription, agentName, false, parentCallId);
        } else if (event === 'tool.end' && taskId && sess.taskSegments[taskId]) {
            segment = sess.taskSegments[taskId];
            sess.currentStreamSegment = segment;
        }

        var sourceEl = null;

        switch (event) {
            case 'message.delta':
                sourceEl = appendContentChunk(sess, segment, p.delta || p.content || '', true, reasonId);
                break;

            case 'thought.delta':
                sourceEl = appendReasonChunk(sess, segment, p.delta || '', reasonId, agentName);
                break;

            case 'thought.done':
                /* 思考流闭合：立即结束该 reasonId 的思考块（停转转）。
                 * 兼容尾部残余 delta（END 帧可能携带最后一段文本，正常为空）。
                 * 此前只能靠后续 message.delta / tool.start（换 reasonId 或同组追内容）或
                 * system.done 兕底才停，若思考后同轮再无事件（steer 截断、仅思考轮次），
                 * spinner 会空转到整轮结束。
                 * 注：本事件非 isVisualEvent，segment 需从 taskSegments/currentStreamSegment 解析；
                 * 只定位已有分组，不新建（纯收尾信号，不该产生空段）。 */
                var doneSeg = segment || (taskId && sess.taskSegments[taskId]) || sess.currentStreamSegment;
                if (p && p.delta) appendReasonChunk(sess, doneSeg, p.delta, reasonId, agentName);
                finishThinkingForReason(sess, doneSeg, reasonId);
                break;

            case 'tool.start':
                sourceEl = appendActionStartChunk(sess, segment, p.name, p.args, p.title || p.name, reasonId, agentName, p.callId);
                break;

            case 'tool.end':
                var toolArgs = p.args || (p.diff ? { diff: p.diff } : {});
                if (p.diff && !toolArgs.diff) toolArgs.diff = p.diff;
                sourceEl = appendActionEndChunk(sess, segment, p.name, p.result || '', toolArgs, p.title || p.name, reasonId, agentName, p.callId, { isError: !!p.isError, taskReport: p.taskReport || null });
                // todowrite 已在 handleWebGateChunk 入口统一派发过（会话不存在/未开流时也要更新左侧进度），
                // 此处只补派其它工具，避免同一事件重复触发 todo 面板刷新
                if (window._todoChunkHandlers && p.name !== 'todowrite') {
                    var todoEvent = { toolName: p.name, text: p.result, args: toolArgs, sessionId: sess.sessionId };
                    window._todoChunkHandlers.forEach(function(h) { h(todoEvent); });
                }
                break;

            case 'hitl.pending':
                finishThinkingBlock(sess);
                finishPendingTool(sess);
                sourceEl = appendHitlCard(sess, p.toolName || p.name, p.command, p.callId, p.args, p.toolTitle || p.title || p.toolName, p.comment);
                break;

            case 'task.start':
                // 子代理 ReAct 一启动就建组占位：早于首个 thought.delta，
                // 补上「子代理构建 + 首次模型调用」这段界面空白；后续事件按 taskId 复用同一组。
                if (taskId) {
                    /* 同一 taskId 再次 task.start = 子任务续跑（模型带 task_id 接着做）。每次调用一个组：
                     *  - 发起调用变了（parentCallId 不同）：ensureStreamSegment 把上一次的组移出索引（保留它的终态），
                     *    在当前位置（模型「接着做」那句话之下）新建一组；
                     *  - 后端没给 parentCallId（旧版本）：接在本轮原组后面，并从终态拨回 running；
                     *  - 只有更早消息里有同 ID 的组（跨轮续跑）：在本轮气泡里新建，不回头往旧消息里追加。 */
                    var resumedSeg = sess.taskSegments[taskId];
                    segment = ensureStreamSegment(sess, taskId, taskDescription || p.title, agentName || p.agentName,
                        !resumedSeg, parentCallId);
                    if (resumedSeg && segment === resumedSeg) reopenTaskGroup(segment);
                    // 本次调用的任务指令：只在 task.start 里下发，用作标题的悬停说明
                    if (p.prompt && typeof setTaskGroupPrompt === 'function') setTaskGroupPrompt(segment, p.prompt);
                    sourceEl = segment && segment.groupEl;
                }
                break;

            case 'task.done':
                if (typeof applyTaskDoneChunk === 'function') {
                    applyTaskDoneChunk(sess, {
                        taskId: p.taskId || taskId,
                        parentCallId: parentCallId,
                        parentTaskId: p.parentTaskId,
                        status: p.status,
                        taskDescription: taskDescription || p.title || p.taskDescription
                    });
                }
                sourceEl = segment && segment.groupEl;
                break;

            case 'system.trace':
                finishThinkingBlock(sess);
                finishPendingTool(sess);
                sourceEl = appendTraceBadge(sess, { model: p.model, totalTokens: p.totalTokens, elapsedSeconds: p.elapsedSeconds, text: p.finalAnswer });
                break;

            case 'system.context':
                if (typeof updateContextIndicator === 'function') {
                    // updateContextIndicator 读取 totalTokens 与 args.contextLength/args.cacheRate，
                    // 必须按该结构透传，否则上下文条恒显 "/ 0 (0%)" 且 Cache% 丢失。
                    updateContextIndicator({
                        totalTokens: p.tokens,
                        args: {
                            contextLength: p.contextLimit,
                            cacheRate: p.cacheRate
                        }
                    }, sess);
                }
                break;

            case 'system.command':
                finishThinkingBlock(sess);
                finishPendingTool(sess);
                sourceEl = appendCommandOutput(sess, p.command);
                break;

            case 'system.rewind':
                finishThinkingBlock(sess);
                finishPendingTool(sess);
                handleRewind(sess, p.count || 1);
                break;

            case 'system.error':
                // 主智能体本轮出错（子任务的错误带 taskId，不算本轮失败）：供结束通知区分完成/失败
                if (!taskId) sess._turnFailed = true;
                finishThinkingBlock(sess);
                sourceEl = appendErrorChunk(sess, p.message || '未知错误', taskId, taskDescription || p.title, agentName, p.code);
                break;

            case 'ui.render':
                renderUiBlock(sess, p);
                break;

            case 'ui.patch':
                patchUiBlock(sess, p);
                break;
        }

        if (window.ProcessView) ProcessView.schedule(sess);

        // task-group 展开状态更新
        if (segment && segment.taskId && event !== 'task.done') {
            markTaskGroupUpdated(sess, segment);
        }

        if (event !== 'system.rewind' && event !== 'system.context') {
            scrollForStreamEvent(sess, { type: event }, sourceEl, false);
        }

        sess.silenceTimer = setTimeout(function() {
            if (sess.isStreaming && !sess.thinkingBlockEl) showInlineThinking(sess);
        }, 1000);
    } catch (e) {
        console.warn('[processWebEventNow]', e);
    }
}

/* 合并同类型连续 message.delta / thought.delta：减少 DOM 调度次数，保持事件保序 */
function coalesceQueuedEvents(queue) {
    if (!queue || queue.length <= 1) return queue || [];
    var out = [];
    for (var i = 0; i < queue.length; i++) {
        var e = queue[i];
        var prev = out.length ? out[out.length - 1] : null;
        var isMergeable = prev && prev.event === e.event && (e.event === 'message.delta' || e.event === 'thought.delta')
            && prev.reasonId === e.reasonId
            && prev.taskId === e.taskId
            && prev.agentName === e.agentName
            && prev.runId === e.runId;

        if (isMergeable) {
            prev.payload.delta = (prev.payload.delta || '') + (e.payload.delta || '');
            if (!prev.payload.sourceLabel && e.payload.sourceLabel) prev.payload.sourceLabel = e.payload.sourceLabel;
            if (!prev.runId && e.runId) prev.runId = e.runId;
            if (!prev.agentName && e.agentName) prev.agentName = e.agentName;
        } else {
            out.push(e);
        }
    }
    return out;
}

function drainWebEventQueue(sess, flushAll) {
    if (!sess || !sess._chunkQueue || !sess._chunkQueue.length) {
        if (sess) sess._chunkDrainScheduled = false;
        return;
    }
    sess._chunkDrainScheduled = false;
    var batch = coalesceQueuedEvents(sess._chunkQueue);
    sess._chunkQueue = [];
    // 非 flush 时每帧最多处理一定数量，避免超长队列堵主线程
    var limit = flushAll ? batch.length : Math.min(batch.length, 40);
    for (var i = 0; i < limit; i++) {
        processWebEventNow(sess, batch[i]);
    }
    if (limit < batch.length) {
        sess._chunkQueue = batch.slice(limit).concat(sess._chunkQueue || []);
        scheduleWebEventDrain(sess);
    }
}
window.drainWebEventQueue = drainWebEventQueue;

function scheduleWebEventDrain(sess) {
    if (!sess || sess._chunkDrainScheduled) return;
    sess._chunkDrainScheduled = true;
    requestAnimationFrame(function() {
        drainWebEventQueue(sess, false);
    });
}

function onWebEvent(sess, raw) {
    if (!sess || !raw) return;
    var webEvt = AgentEventDispatcher.toWebEvent(raw);
    if (!webEvt) return;

    // 高频流式文本走队列批处理；控制类消息立即处理（先排空队列保序）
    if (_STREAM_BATCH_EVENTS[webEvt.event]) {
        if (!sess._chunkQueue) sess._chunkQueue = [];
        sess._chunkQueue.push(webEvt);
        scheduleWebEventDrain(sess);
        return;
    }
    if (sess._chunkQueue && sess._chunkQueue.length) {
        drainWebEventQueue(sess, true);
    }
    processWebEventNow(sess, webEvt);
}

function finishStream(sess) {
    var wasStreaming = sess.isStreaming;
    // 必须在复位 stopRequested 前读取：Stop 窗口期入队/结束后误 drain 的防护
    var wasStopped = !!sess.stopRequested || !!sess._stoppedTurn;
    var wasFailed = !!sess._turnFailed;
    sess._turnFailed = false;
    sess.isStreaming = false;
    sess.stopRequested = false;
    // 关闭流接收：done 之后的迟到 chunk 不得再把 UI 拉起
    sess.acceptingStream = false;
    // 仅标记“本页本轮已收尾”，刷新后不会带上该标记
    sess._streamClosed = true;
    sess._pendingStreamChunks = null;
    if (sess._stopFallbackTimer) {
        clearTimeout(sess._stopFallbackTimer);
        sess._stopFallbackTimer = null;
    }
    if (sess.silenceTimer) { clearTimeout(sess.silenceTimer); sess.silenceTimer = null; }

    // 先排空该会话尚未处理的 chunk 队列，避免丢尾部文本
    if (typeof drainWebEventQueue === 'function') drainWebEventQueue(sess, true);

    // 记录收尾时所属的 runId：用于区分“本轮的迟到尾包”与“后端新开的一轮流”（见 canReopenClosedStream）。
    // 必须在排空队列之后取：runId 由 processWebEventNow 写入 currentRunId，若队列里还压着本轮的
    // delta（短轮次可能一帧都没来得及 drain），提前取会拿到 null/上一轮的值，导致本轮迟到尾包被
    // 误判成“新一轮”而把已收尾的 UI 重新拉起。
    sess._closedRunId = sess.currentRunId || null;

    // --- 强刷逻辑：必须在 resetStreamState 之前执行 ---
    // 1. 取消还没跑的动画帧
    if (sess.contentRafId) { cancelAnimationFrame(sess.contentRafId); sess.contentRafId = null; }
    if (sess.reasonRafId) { cancelAnimationFrame(sess.reasonRafId); sess.reasonRafId = null; }
    // Cancel per-reasonId RAF IDs
    for (var _rid in sess.reasonGroups) {
        if (sess.reasonGroups[_rid].reasonRafId) {
            cancelAnimationFrame(sess.reasonGroups[_rid].reasonRafId);
            sess.reasonGroups[_rid].reasonRafId = null;
        }
        if (sess.reasonGroups[_rid].groupRafId) {
            cancelAnimationFrame(sess.reasonGroups[_rid].groupRafId);
            sess.reasonGroups[_rid].groupRafId = null;
        }
    }

    // 2. 取消文本 run 的待执行 RAF（真正的 Markdown 升级交给 finishThinkingBlock / 下方统一 finalize）
    if (sess.reasonBuffer) {
        // 旧路径：无 reasonGroups 时可能直接写在 bubble 上
        var el = ensureAssistantBubble(sess);
        if (typeof finalizeMdElement === 'function') finalizeMdElement(el, sess.reasonBuffer);
        else {
            el.setAttribute('data-md-raw', sess.reasonBuffer);
            el.innerHTML = renderMd(sess.reasonBuffer);
        }
    }
    for (var _rid in sess.reasonGroups) {
        var group = sess.reasonGroups[_rid];
        if (group.textRuns && group.textRuns.length) {
            for (var ri = 0; ri < group.textRuns.length; ri++) {
                var run = group.textRuns[ri];
                if (run.rafId) { cancelAnimationFrame(run.rafId); run.rafId = null; }
                // 仅升级文本 run；思考块留给 finishThinkingBlock，避免双重 marked
                if (run.el && run.buffer) {
                    if (typeof finalizeMdElement === 'function') finalizeMdElement(run.el, run.buffer);
                    else {
                        run.el.setAttribute('data-md-raw', run.buffer);
                        run.el.innerHTML = renderMd(run.buffer);
                    }
                }
            }
        } else if (group.groupContentEl && group.groupBuffer) {
            if (typeof finalizeMdElement === 'function') finalizeMdElement(group.groupContentEl, group.groupBuffer);
            else {
                group.groupContentEl.setAttribute('data-md-raw', group.groupBuffer);
                group.groupContentEl.innerHTML = renderMd(group.groupBuffer);
            }
        }
    }
    // ---------------------------------------------------

    removeThinking(sess);
    purgeInlineThinking(sess);
    // 关闭所有未完成的 reasonId 分组思考块（内部会 finalize 一次思考内容）
    for (var _rid in sess.reasonGroups) {
        if (sess.reasonGroups[_rid].thinkingBlockEl) {
            finishThinkingBlock(sess, _rid);
        }
    }
    finishThinkingBlock(sess);
    // 用户停止的一轮：未跑完的工具标「已中断」，不能假称完成
    finishPendingTool(sess, wasStopped);
    sess.hitlApprovedCards = {};

    // 结算全部 task-group：error 保留红叉；运行中的组 Stop → 已中断（父流已取消，被打断的子任务收不到 task.done），否则 → done
    if (typeof finalizeTaskGroups === 'function') finalizeTaskGroups(sess, wasStopped);
    // 本轮总计时定格（Context 条）
    if (typeof stopRoundElapsed === 'function') stopRoundElapsed(sess);

    if (sess.eventSource) { sess.eventSource.close(); sess.eventSource = null; }

    // 保存行引用（currentBubbleEl 可能在后续清理中被移除）
    var doneRow = sess.currentBubbleEl ? $(sess.currentBubbleEl).closest('.msg-row')[0] : null;

    // 条件显示助手消息时间戳：仅当有实际文本输出时才显示
    var hasTextOutput = !!(sess.reasonBuffer && sess.reasonBuffer.trim());
    if (!hasTextOutput && doneRow) {
        $(doneRow).find('.msg-bubble .md-content').each(function() {
            if (this.getAttribute('data-md-raw') || (this.innerText && this.innerText.trim())) {
                hasTextOutput = true;
                return false;
            }
        });
    }
    if (hasTextOutput) {
        setAssistantTime(sess, sess._lastCreatedAt || Date.now());
    }
    sess._lastCreatedAt = null;

    // 流式结束：切换 class 并显示操作按钮
    if (doneRow) {
        $(doneRow).removeClass('streaming').addClass('done');
        $(doneRow).find('.msg-actions').show();
    }

    // 清理未落到任何实际内容块的前置空白缓存：这些空白没有对应的服务端正文，
    // 不应创建 DOM；已关联到正文的空白此前会原样拼回 buffer，绝不 trim。
    sess.pendingReasonWhitespace = {};
    sess.pendingGroupWhitespace = {};
    sess.pendingThinkingWhitespace = '';

    // 清理空的 md-content 节点（无 data-md-raw、无实际文本、无子元素）。
    // trim 仅用于判断 DOM 是否可回收，不会回写或修改服务端流式内容。
    if (doneRow) {
        $(doneRow).find('.msg-bubble .md-content').each(function() {
            if (!this.getAttribute('data-md-raw') && (!this.innerText || !this.innerText.trim()) && !$(this).children().length) {
                $(this).remove();
            }
        });
        // 先移除没有实际内容的思考块外壳。仅按 reason-group 的直接子节点数判断，
        // 会把包含空 reason-group-think 的分组误判为非空而残留。
        $(doneRow).find('.reason-group > .reason-group-think').each(function() {
            var body = $(this).find('.reason-group-think-body')[0];
            var hasContent = body && ((body.textContent && /\S/.test(body.textContent)) || $(body).children().length);
            if (!hasContent) {
                $(this).remove();
            }
        });
        // 回收没有任何实际子内容的 reason-group，避免留下空白边框。
        $(doneRow).find('.reason-group').each(function() {
            if (!$(this).children().length) {
                $(this).remove();
            }
        });
        // 空 task-group 仅可能由上一步移除最后一个 reason-group 产生，随即一并回收。
        // 转入后台的组例外：子任务还没产生过程就随本轮结束，删掉它界面上就看不出曾启动过后台任务。
        $(doneRow).find('.task-group').each(function() {
            if (!$(this).hasClass('is-background') && !$(this).find('.task-group-body').children().length) {
                $(this).remove();
            }
        });
    }

    if (window.ProcessView) ProcessView.finish(doneRow, wasStopped);

    // 清除客户端计时（已由 trace 类型的服务端耗时替代）
    if (sess.messageStartTime) {
        sess.messageStartTime = null;
    }

    // 清除消息来源标识，避免污染下一条流式响应
    sess.currentSourceLabel = null;

    // /clear 命令处理完毕：清空前端对话 UI
    if (sess._pendingClear) {
        sess._pendingClear = false;
        // /clear 语义为清空会话上下文与界面，同时通过后端取消统一队列。
        clearMessageQueue(sess, true);
        discardPendingSteers(sess);
        if (sess.sessionId === activeSessionId && typeof renderQueueDock === 'function') {
            renderQueueDock();
        }
        $(sess.container).empty();
        sess.currentBubbleEl = null;
        sess.reasonBuffer = '';
        sess.thinkingBuffer = '';
        sess.thinkingBlockEl = null;
        sess.thinkingBodyMdEl = null;
        sess.thinkingBodyWrapEl = null;
        sess.pendingToolCard = null;
        sess.pendingToolStarted = false;
        sess.hitlApprovedCards = {};
        sess.userMsgCounter = 0;
        // 清空后不再展示上轮 Context / 总计时
        sess.roundStartedAt = null;
        sess.roundEndedAt = null;
        sess.contextTokens = null;
        sess.contextLength = null;
        if (sess.sessionId === activeSessionId && typeof resetContextIndicator === 'function') {
            resetContextIndicator();
        }
    }

    // resetStreamState 会清空 buffer，所以必须在上面强刷完后再调
    resetStreamState(sess);

    if (sess.sessionId === activeSessionId) {
        isStreaming = false;
        setBtnSendMode();
        // 只有在活动会话才滚动
        if (shouldScheduleSessionScroll(sess)) {
            scrollToBottom(true);
        }
        chatInput.focus();
        if (typeof updateStreamingPlaceholder === 'function') updateStreamingPlaceholder();
    }

    // 刷新任务面板
    if (window.loadTodos) window.loadTodos();

    // 任务结束通知（仅桌面通知，不播放声音）：只对真正在跑的一轮发，用户主动停止的不发
    if (wasStreaming && typeof window._notifyTaskComplete === 'function') {
        var _notifyInfo = { sessionId: sess.sessionId, failed: wasFailed, stopped: wasStopped };
        setTimeout(function() { window._notifyTaskComplete(_notifyInfo); }, 500);
    }

    // 当前轮结束后按 FIFO 自动发送排队消息（仅 active 会话）
    // setTimeout(0) 让本轮 UI 先收尾，避免与 setBtnSendMode 竞态
    if (wasStopped) {
        // Stop 收尾：后端队列已在 Stop 时逐项取消，刷新视图避免残留。
        clearMessageQueue(sess, true);
        discardPendingSteers(sess);
    }
    sess._stoppedTurn = false;

    // 本轮已收尾：若末尾仍是用户消息（无 AI 回复），显示「继续运行」入口
    if (typeof updateUserRerunButtons === 'function' && sess.container) {
        updateUserRerunButtons(sess.container);
    }
}
window.finishStream = finishStream;

/* ===== WebSocket 单连接 ===== */
var webGateSocket = null;
var webGateReconnectAttempts = 0;
var webGateHeartbeatTimer = null;
var webGateReconnectTimer = null;
/* 快速退避（1s→30s 指数）次数；超过后不再放弃，转为固定慢频率长期重试 */
var WEBGATE_MAX_RECONNECT = 10;
var WEBGATE_SLOW_RECONNECT_DELAY = 30000;
var WEBGATE_PENDING_CHUNK_MAX = 300;

/* 历史消息加载期间先缓存流式 chunk，加载完再回放，避免被 DOM 重建冲掉 */
function bufferPendingStreamChunk(sess, chunk) {
    if (!sess || !chunk) return;
    if (!sess._pendingStreamChunks) sess._pendingStreamChunks = [];
    var buf = sess._pendingStreamChunks;

    /* 高频 delta 就地合并再计数：任务运行中刷新页面时，正文/思考的 delta 可能在
     * 历史加载的这一小段窗口里瞬间打满上限，若按条数 shift 会从最早的包开始丢，
     * 于是「历史补上了、实时开头却缺了一截」，反而制造出新的空洞。 */
    var ev = chunk.event;
    if (ev === 'message.delta' || ev === 'thought.delta') {
        var last = buf.length ? buf[buf.length - 1] : null;
        if (last && last.event === ev && last.payload && chunk.payload &&
            last.reasonId === chunk.reasonId && last.taskId === chunk.taskId) {
            var prev = (last.payload.delta != null) ? last.payload.delta : (last.payload.content || '');
            var cur = (chunk.payload.delta != null) ? chunk.payload.delta : (chunk.payload.content || '');
            last.payload.delta = prev + cur;
            if (last.payload.content != null) last.payload.content = last.payload.delta;
            return;
        }
    }

    if (buf.length >= WEBGATE_PENDING_CHUNK_MAX) {
        buf.shift();
    }
    buf.push(chunk);
}

function flushPendingStreamChunks(sess) {
    var buf = sess && sess._pendingStreamChunks;
    if (!sess) return;
    sess._pendingStreamChunks = null;
    if (!buf || !buf.length) return;
    for (var i = 0; i < buf.length; i++) {
        handleWebGateChunk(buf[i]);
    }
}
window.flushPendingStreamChunks = flushPendingStreamChunks;

/* ===== 最后一轮执行过程回放 =====
 *
 * ndjson 只落用户输入与最终回答，中间的思考、插话与工具调用只存在于后端 ReActTrace 的
 * WorkingMemory 里。刷新页面 / 切换会话后，/web/chat/messages/last-trace 把最近一轮的过程取回
 * ——一条线性事件序列（steer / thinking / note / tool，严格保持 WorkingMemory 原序）——
 * 这里逐条合成与实时流同构的 thought.delta / message.delta / tool.start / tool.end 事件，
 * 交给同一套渲染管线（processWebEventNow）铺开，使最后一条 AI 消息也能像流式那样展开执行过程。
 *
 * 为什么必须逐段回放而不是每轮一份「思考 + 正文」：
 *   流式聚合会在一条 AssistantMessage 里注入多对 <think> 标记（推理与正文交替就反复开合）。
 *   把它压成两个字符串，第二段思考就会被当成答案铺进气泡、段间也没有边界，表现就是
 *   「几个思考消息和答案消息合到了一起」。后端已按段拆好，这里只负责保序转发。
 *
 * 与实时流的冲突处理（任务运行中刷新是常态）：
 *  - 时序：必须在 _loadingHistory 置 false 之后、flushPendingStreamChunks 之前回放，
 *    保证「历史文本 → 回放过程 → 实时增量」三段顺序不乱；
 *  - 去重：WS 连接通常早于 last-trace 返回，[连上, 快照] 区间的事件两边都有。
 *    以 callId 为锚按「组」去重（见 collectReplayedGroups）；
 *  - 幂等：同一 runId 只回放一次，防止重复 loadMessages 叠加。
 *
 * DOM 形态必须与流式一致：实时流的一整轮只有一个 .msg-row.assistant，正文块、思考块、工具卡
 * 全在它的 .msg-content 内，行尾仅一套 .msg-actions。因此本轮已结束时，回放内容要并入历史那条
 * AI 气泡行（插在最终回答之前），而不是另起一行 —— 否则会多出一套复制/重跑/删除按钮，且
 * calcServerCount 按 .msg-row 计数换算 rewind 条数，会让删除多删一条真实消息。
 */
function replayLastTrace(sess, data, anchorRow) {
    if (!sess || !data || !data.aligned) return false;

    var events = data.events || [];
    if (!events.length) return false;

    // 同一轮只回放一次
    var runId = data.runId || '';
    if (sess._traceReplayedRunId && sess._traceReplayedRunId === runId) return false;
    sess._traceReplayedRunId = runId;

    /* 任务仍在跑时不并行：此刻 ndjson 里那条末尾 AI 气泡属于上一轮，本轮的过程连同随后的实时
     * 增量必须待在自己的行里 —— 那一行就是本轮的 AI 行，收尾时由 finishStream 正常显示操作按钮。 */
    var running = !!data.running;
    var canMerge = !running && anchorRow && anchorRow.parentNode === sess.container;

    // 回放前清干净流状态，让卡片直接落在会话容器上而不是残留的 task-group 里
    resetStreamState(sess);
    // 回放期间让 currentRunId 生效：steer note / 工具卡都靠 data-run-id 被 /clear 与 rewind 成批清除
    sess.currentRunId = runId || sess.currentRunId;

    /* 插话去重表：插话没有 callId，只能按原文比对。实时路径（steer_applied）与回放都可能
     * 渲染同一条，取 DOM 里已有的 .steer-note-text 建计数表，命中即消耗一个名额。
     * 用计数而非布尔，避免用户连发两条相同文本时被同一个 DOM 节点抵消掉两次。 */
    var steerSeen = collectRenderedSteers(sess);
    var skipGroups = collectReplayedGroups(sess, events);
    var replayed = 0;

    for (var i = 0; i < events.length; i++) {
        var e = events[i];
        if (!e || !e.kind) continue;

        /* 插话按原位回放，且不参与分组去重：某张工具卡已由实时路径渲染过，
         * 不代表这条插话也渲染过（它可能发生在 WS 连上之前）。 */
        if (e.kind === 'steer') {
            replayed += replaySteers(sess, [e.text], steerSeen);
            continue;
        }

        // 该组的工具卡已全部由实时流渲染 ⇒ 同组的思考/正文当时也已上屏，整组跳过
        if (skipGroups[e.group]) continue;

        /* 同一条 AssistantMessage 的思考、正文与工具卡共享 reasonId 才能聚成一组；
         * 跨消息必须换 reasonId，否则后一条的思考会挤进已收尾的思考块里。
         * 组内多段交替是安全的：正文到来时 finishThinkingBlock 会把思考块收尾并置空，
         * 下一段思考于是新建一个块，按 DOM 顺序追加在正文之后。 */
        /* 子代理过程：后端从子会话取回了子 trace，就像实时流那样还原成 task-group，
         * 并同样隐藏 task / task_start 主卡。取不到子会话（过期 / 未落盘）时不带 subtasks，退回普通工具卡。 */
        if (e.kind === 'tool' && e.subtasks && e.subtasks.length) {
            /* 任务指令取自 task / task_start 的调用参数；只有一项时才属于它（旧版本数据一次多项时参数里没有 prompt） */
            var subPrompt = (e.subtasks.length === 1 && e.args && typeof e.args.prompt === 'string') ? e.args.prompt : null;
            replayed += replaySubtasks(sess, runId, e.subtasks, running, e.callId, !!data.backgroundRunning, subPrompt);
            continue;
        }

        var reasonId = 'replay-' + (runId || 'last') + '-g' + (e.group || 1);
        if (replayTraceEvent(sess, runId, reasonId, e, running, null)) replayed++;
    }

    if (!replayed) return false;

    // 思考块的 spinner 需要显式收尾（回放以思考结尾时，没有后续事件帮它停转）
    finishReplayThinkingBlocks(sess);

    var replayRow = sess.currentBubbleEl ? $(sess.currentBubbleEl).closest('.msg-row')[0] : null;

    if (window.ProcessView && !running) ProcessView.finish(replayRow, false);
    if (canMerge && replayRow && replayRow !== anchorRow) {
        mergeReplayRowInto(sess, replayRow, anchorRow);
        // 内容已搬走，流状态指向的节点已失效
        resetStreamState(sess);
    } else if (replayRow && !running) {
        markOrphanReplayRow(replayRow);
    }

    return true;
}
window.replayLastTrace = replayLastTrace;

/* 回放一条思考 / 正文 / 工具事件（主过程与子代理过程共用）。
 * task 非空时事件归入该子任务的 task-group。@return 是否产出了内容 */
function replayTraceEvent(sess, runId, reasonId, e, running, task) {
    if (e.kind === 'thinking' || e.kind === 'note') {
        if (!e.text) return false;
        processWebEventNow(sess, makeReplayEvent(sess, runId, reasonId,
            e.kind === 'thinking' ? 'thought.delta' : 'message.delta', { delta: e.text }, task));
        return true;
    }

    if (e.kind !== 'tool' || !e.callId) return false;

    processWebEventNow(sess, makeReplayEvent(sess, runId, reasonId, 'tool.start', {
        name: e.name,
        title: e.title || e.name,
        args: e.args || {},
        callId: e.callId
    }, task));

    if (e.done) {
        var result = e.result || '';
        if (e.resultTruncated) {
            result += '\n\n… 内容过长已截断（共 ' + (e.resultChars || 0) + ' 字符）';
        } else if (e.omitted) {
            result = '… 本轮结果体积过大，已省略';
        }
        /* args 必须用后端加工过的 endArgs：实时流的 tool.end 走 ToolPresentationFilter，
         * edit 的 edits 已换成 diff、write/todowrite 的正文已提到 result 并从 args 摘除。
         * 若这里仍传 tool.start 的原始 args，diff 视图会是空的、正文会重复铺一遍。 */
        processWebEventNow(sess, makeReplayEvent(sess, runId, reasonId, 'tool.end', {
            name: e.name,
            title: e.title || e.name,
            args: e.endArgs || e.args || {},
            diff: e.diff || null,
            isError: !!e.isError,
            taskReport: e.taskReport || null,
            result: result,
            callId: e.callId
        }, task));
    } else if (!running) {
        /* 无结果且任务已不在跑 = 被中断。回放没有后续事件来收尾这张卡，
         * 放着会永久转圈；也不能标成绿勾假称成功，故落到 warn 态。
         * 任务仍在跑时保持 pending，等实时的 tool.end 来精确配对完成。 */
        markReplayUnfinishedTool(sess, e.callId);
    }
    return true;
}

/* 回放子代理过程：task.start → 子事件（带 taskId）→ task.done，复用实时流的 task-group 渲染。
 *  - 组键 parentCallId + taskId（parentCallId = 所属 task / task_start 调用的 callId）：同一子任务续跑过多次时，
 *    每次调用一组，后端已按调用切好各自那段过程与成败；
 *  - 实时流已建过该组（运行中刷新、WS 早于快照）：交给实时流继续，不重复回放；
 *  - 终态：success → 绿勾；failure → 红叉；仍是 running 而整轮已结束（进程中途退出）或因用户停止而失败
 *    （failureKind=cancelled/interrupted）= 被中断，落 warn，与主过程未完成的工具卡一致；
 *  - 仍在跑：不发 task.done，任务组保持运行中，之后的实时事件按 taskId 接在同一组后面；
 *  - 整轮已结束但本会话还有后台子任务在跑（backgroundLive）：仍是 running 的组按「转入后台」结算，不算被中断。 */
function replaySubtasks(sess, runId, subtasks, running, parentCallId, backgroundLive, taskPrompt) {
    // 先收尾主过程里当前组的思考块：后续内容进入 task-group，没有事件会再帮它停转
    finishReplayThinkingBlocks(sess);

    var n = 0;
    for (var i = 0; i < subtasks.length; i++) {
        var st = subtasks[i];
        if (!st || !st.taskId) continue;
        if (findTaskGroupEl(sess, st.taskId, parentCallId)) continue;

        var task = { taskId: st.taskId, parentCallId: parentCallId || null,
            agentName: st.agentName || null, taskDescription: st.description || null };
        processWebEventNow(sess, makeReplayEvent(sess, runId, null, 'task.start',
            { taskId: st.taskId, title: st.description, agentName: st.agentName, prompt: taskPrompt || null }, task));

        var evs = st.events || [];
        for (var j = 0; j < evs.length; j++) {
            var e = evs[j];
            if (!e || !e.kind || e.kind === 'steer') continue;
            var reasonId = 'replay-' + (runId || 'last') + '-t' + st.taskId + (parentCallId ? '-c' + parentCallId : '') + '-g' + (e.group || 1);
            replayTraceEvent(sess, runId, reasonId, e, running, task);
        }
        finishReplayThinkingBlocks(sess);

        var stillRunning = st.status === 'running' && running;
        if (!stillRunning) {
            var doneStatus = (st.status === 'running' && backgroundLive) ? 'background' : replayTaskDoneStatus(st);
            processWebEventNow(sess, makeReplayEvent(sess, runId, null, 'task.done',
                { taskId: st.taskId, title: st.description, status: doneStatus }, task));
        }
        n++;
    }
    return n;
}

/* 回放子任务的终态（调用方已排除「仍在跑」） */
function replayTaskDoneStatus(st) {
    if (st.status === 'success') return 'done';
    if (st.status === 'running') return 'interrupted';
    if (st.failureKind === 'cancelled' || st.failureKind === 'interrupted') return 'interrupted';
    return 'error';
}

/* 按「组」判定哪些事件已由实时流渲染过。
 *
 * 一组 = 同一条 AssistantMessage 产出的思考、正文与工具卡。去重只能靠 callId（思考与正文
 * 没有任何可比对的标识），但不能逐卡跳过：那会把同一组的思考/正文一并呑掉。
 * 故以组为单位：组内有工具且全部已在 DOM 里 ⇒ 当时实时流已把这一组铺完，整组跳过；
 * 只要有一张缺失（或本组完全无工具 —— 纯思考消息就是这种）就整组回放。
 *
 * 残留缺口：运行中刷新且某个纯思考消息恰好落在 [WS 连上, 快照] 区间时，会重复一份。
 * 宁可重复也不能丢：这类消息正是推理模型把答案写进 reasoning 通道的产物，丢了就是一大段空白。 */
function collectReplayedGroups(sess, events) {
    var skip = {};
    if (!sess || !sess.container) return skip;

    var stat = {};
    for (var i = 0; i < events.length; i++) {
        var e = events[i];
        if (!e || e.kind !== 'tool' || !e.callId) continue;
        var g = e.group || 1;
        if (!stat[g]) stat[g] = { total: 0, seen: 0 };
        stat[g].total++;
        // 带子代理过程的 task / task_start 不出主卡：以它的 task-group 是否都已在 DOM 为准
        if (e.subtasks && e.subtasks.length) {
            var allSeen = true;
            for (var k = 0; k < e.subtasks.length; k++) {
                if (!e.subtasks[k] || !findTaskGroupEl(sess, e.subtasks[k].taskId, e.callId)) { allSeen = false; break; }
            }
            if (allSeen) stat[g].seen++;
        } else if (sess.container.querySelector('[data-call-id="' + e.callId + '"]')) {
            stat[g].seen++;
        }
    }

    for (var g2 in stat) {
        if (!Object.prototype.hasOwnProperty.call(stat, g2)) continue;
        if (stat[g2].total > 0 && stat[g2].total === stat[g2].seen) skip[g2] = true;
    }
    return skip;
}

/* 收尾回放产生的所有思考块。
 *
 * 回放每条消息自己一个 reasonId，无参的 finishThinkingBlock(sess) 只走旧式
 * sess.thinkingBlockEl 分支，构不到分组内的块 —— 以思考结尾的组会永久转圈。
 * 只收 replay- 开头的：任务仍在跑时，实时流那些组还要继续追加，不能替它们收尾。 */
function finishReplayThinkingBlocks(sess) {
    if (typeof finishThinkingBlock !== 'function') return;

    var segment = sess.currentStreamSegment;
    if (segment && segment.reasonEntries && typeof streamReasonKey === 'function') {
        for (var rid in segment.reasonEntries) {
            if (!Object.prototype.hasOwnProperty.call(segment.reasonEntries, rid)) continue;
            if (rid.indexOf('replay-') !== 0) continue;
            if (segment.reasonEntries[rid].thinkingBlockEl) {
                finishThinkingBlock(sess, streamReasonKey(segment, rid));
            }
        }
    }

    // 无分组的旧式思考块（reasonId 缺失时的降级路径）同样要收
    finishThinkingBlock(sess);
}

/* 把回放行的内容并入历史 AI 气泡行：过程在前、最终回答在后，合成流式那样的单行结构。
 * 复制按钮逆序扫 .md-content 取首个非空 data-md-raw，过程插在前面才不会被复制成「最终答案」。 */
function mergeReplayRowInto(sess, replayRow, anchorRow) {
    var from = $(replayRow).find('.msg-bubble > .msg-content')[0];
    var to = $(anchorRow).find('.msg-bubble > .msg-content')[0];
    if (!from || !to) return false;

    var frag = document.createDocumentFragment();
    while (from.firstChild) {
        var node = from.firstChild;
        from.removeChild(node);
        // 流式中预建的内联等待指示器属于运行态装饰，历史里不该出现
        if (node.nodeType === 1 && $(node).hasClass('inline-thinking')) continue;
        frag.appendChild(node);
    }
    to.insertBefore(frag, to.firstChild);

    /* runId 要补到锚行上：历史行由 loadMessages 建成时 sess.currentRunId 还是空的
     * （回放才把它填上），行上就没有 data-run-id。缺了它，「重新运行」只能走兼容分支
     * 删掉这一行本身，同一轮里其它带 data-run-id 的行（被中断的孤立回放行、
     * 流重开后新起的气泡行）会留在屏上，与后端回退不一致。 */
    var runId = replayRow.getAttribute('data-run-id');
    if (runId && !anchorRow.getAttribute('data-run-id')) {
        anchorRow.setAttribute('data-run-id', runId);
    }

    $(replayRow).remove();
    if (window.ProcessView) ProcessView.finish(anchorRow, !!replayRow._processStopped);
    if (sess) sess.inlineThinkingEl = null;
    return true;
}

/* 独立成行的回放过程（本轮被中断、无最终回答）：这一行在 ndjson 里没有对应记录，
 * 既不能给它复制/重跑/删除按钮（删除按 .msg-row 计数换算 rewind，会多删一条真实消息），
 * 也不能显示编造的时间戳。打 data-replay 标记供 calcServerCount 与末行判定跳过。 */
function markOrphanReplayRow(row) {
    row.setAttribute('data-replay', '1');
    $(row).find('.msg-actions').remove();
    $(row).find('.msg-time').remove();
    $(row).find('.inline-thinking').remove();
    if (typeof updateUserRerunButtons === 'function') {
        updateUserRerunButtons(row.parentNode);
    }
}

/* 把回放出来的未完成工具卡标为 warn（中断），并从 pending 中摘除 */
function markReplayUnfinishedTool(sess, callId) {
    var match = findPendingToolCard(sess, callId, null);
    var card = (match && match.pending) ? match.pending.card : null;
    if (!card) return;
    var icon = $(card).find('.tool-status-icon')[0];
    if (icon) {
        icon.className = 'tool-status-icon warn';
        icon.innerHTML = '<i class="layui-icon layui-icon-tips"></i>';
    }
    card.setAttribute('title', window.I18n ? I18n.t('msg.toolInterrupted') : '');
    if (typeof settleToolBatchCard === 'function') settleToolBatchCard(card, false, true);
    if (match.key && sess.pendingToolCards) delete sess.pendingToolCards[match.key];
}

/* 扫 DOM 里已渲染的插话原文，建「文本 → 份数」计数表供回放去重。
 * 不用属性选择器匹配文本（插话含引号/换行会把选择器打碎），改为逐个节点比 textContent。 */
function collectRenderedSteers(sess) {
    var seen = {};
    if (!sess || !sess.container) return seen;
    var nodes = sess.container.querySelectorAll('.steer-note .steer-note-text');
    for (var i = 0; i < nodes.length; i++) {
        var key = nodes[i].textContent || '';
        seen[key] = (seen[key] || 0) + 1;
    }
    return seen;
}

/* 回放一批插话（运行中的用户纠偏）。
 *
 * 插话是零持久化的：不写 ndjson，只存在于后端 WorkingMemory。不回放它，刷新后用户会
 * 看到 AI 忽然改了方向却找不到自己那句话。渲染走与实时路径同一个 appendSteerNote，
 * 保证它落在 AI 气泡内部而不是变成独立的 .msg-row（后者会多出一套操作按钮，
 * 并让 calcServerCount 按 .msg-row 换算的 rewind 条数多删一条真实消息）。
 *
 * @return 实际上屏条数（计入 replayed，否则全量去重时会把刚建的气泡当空行丢下） */
function replaySteers(sess, texts, seen) {
    if (!texts || !texts.length) return 0;
    if (typeof appendSteerNote !== 'function') return 0;

    var n = 0;
    for (var i = 0; i < texts.length; i++) {
        var text = texts[i];
        if (!text) continue;

        // 实时路径已渲染过同文本：消耗一个名额并跳过
        if (seen && seen[text] > 0) {
            seen[text]--;
            continue;
        }

        if (appendSteerNote(sess, text)) n++;
    }
    return n;
}

/* 合成一个与实时流同构的 webEvent；replay 标记供渲染层区分「回放」与「实时」。
 * task（可选）= { taskId, parentCallId, agentName, taskDescription }：子代理事件的信封字段，决定归入哪个 task-group */
function makeReplayEvent(sess, runId, reasonId, event, payload, task) {
    return {
        event: event,
        payload: payload,
        sessionId: sess.sessionId,
        runId: runId || null,
        taskId: task ? task.taskId : null,
        parentCallId: task ? (task.parentCallId || null) : null,
        reasonId: reasonId,
        agentName: task ? task.agentName : null,
        taskDescription: task ? task.taskDescription : null,
        replay: true
    };
}


/**
 * 已收尾（_streamClosed）的会话能否因新到的 chunk 重新开流。
 *
 * <p>判据是事件语义而非时间：后端每次任务运行都有独立的 runId（AgentEvent.runId），
 * 因此“新一轮”= 到达的事件带着与收尾那一轮不同的 runId。同一 runId 的后续事件是
 * 本轮 done 之后的迟到尾包，无论隔多久都应丢弃；不同 runId 则说明后端已为本会话新开了
 * 一轮流（HITL 恢复、命令触发任务、Loop 续跑等）而 reset 信号丢失或未覆盖，必须自愈，
 * 否则会话永久哑掉：后端一直在推，前端全部静默丢弃。</p>
 * <p>无 runId 的事件不足以判定新一轮，保持丢弃。用户显式 Stop 的轮次（_stoppedTurn）
 * 也不自愈，避免被中断流的尾包反弹回 UI。</p>
 */
function canReopenClosedStream(sess, webEvt) {
    if (!sess || sess._stoppedTurn || sess.stopRequested) return false;
    var runId = webEvt && webEvt.runId;
    if (!runId) return false;
    return runId !== sess._closedRunId;
}

/** 有流式消息到来时，打开本会话的接收/展示状态 */
function openStreamFromIncoming(sess) {
    if (!sess || sess.stopRequested) return false;
    sess._streamClosed = false;
    sess._closedRunId = null;
    sess.acceptingStream = true;
    if (sess.isStreaming) return true;
    sess.isStreaming = true;
    sess.stopRequested = false;
    if (!sess.messageStartTime) sess.messageStartTime = Date.now();
    if (sess.sessionId === activeSessionId) {
        isStreaming = true;
        setBtnStopMode();
        if (!inChatMode) switchToChatMode();
        if (typeof updateStreamingPlaceholder === 'function') updateStreamingPlaceholder();
    }
    resetStreamState(sess);
    showThinking(sess);
    if (typeof startRoundElapsed === 'function') startRoundElapsed(sess);
    if (typeof updateHistoryUI === 'function') updateHistoryUI();
    return true;
}

function handleWebGateChunk(raw) {
    if (!raw) return;

    var webEvt = AgentEventDispatcher.toWebEvent(raw);
    if (!webEvt) return;

    var sid = webEvt.sessionId;
    var event = webEvt.event;
    var p = webEvt.payload || {};

    // WebSocket 流结束信号
    if (event === 'system.done') {
        if (!sid) return;
        // 一轮结束：通知其它面板（Git 面板据此刷新；文件监听是按需的，收起目录里的改动不会推送）
        $(document).trigger('soloncode:run-done', [sid]);
        if (typeof clearServerRunning === 'function') clearServerRunning(sid);
        var sess = sessionMap[sid] || getOrCreateSession(sid);
        if (p.createdAt) sess._lastCreatedAt = p.createdAt;
        // 已知当前任务后，迟到的旧 run done 只能被忽略，不能结束新任务。
        // 先校验再写 currentRunId，避免旧事件反向覆盖当前归属。
        if (webEvt.runId && sess.currentRunId && webEvt.runId !== sess.currentRunId) return;
        // done 自己也带 runId；短任务可能没有更早事件可用于更新 currentRunId。
        if (webEvt.runId) sess.currentRunId = webEvt.runId;
        // 历史还在加载：先缓存，加载完再收尾
        if (sess._loadingHistory) {
            bufferPendingStreamChunk(sess, webEvt);
            return;
        }
        if (!sess.isStreaming) return;
        finishStream(sess);
        return;
    }

    // 文件变更通知（无 sessionId，系统级广播）
    if (event === 'system.filer_change') {
        if (typeof onFilerChange === 'function') {
            onFilerChange(p);
        }
        return;
    }

    if (!sid) return;

    // 即使 sess 不存在，也优先处理 todowrite（更新左侧 todo 进度）
    if (event === 'tool.end' && p.name === 'todowrite') {
        if (window._todoChunkHandlers) {
            var todoEvent = { toolName: p.name, text: p.result, args: p.args, sessionId: sid };
            window._todoChunkHandlers.forEach(function(h) { h(todoEvent); });
        }
    }

    // Loop/Goal 等后端新开流信号：重置流关闭状态，使后续文本能够正常开新气泡
    if (event === 'system.reset') {
        var sess = getOrCreateSession(sid);
        sess._streamClosed = false;
        sess._closedRunId = null;
        sess.acceptingStream = true;
        sess.stopRequested = false;
        sess.currentRunId = null;
        return;
    }

    // 后台任务已完成但达到连续自动唤醒上限：结算任务组，并提示结果留到下次发消息（不开流、不动流式态）
    if (event === 'task.held') {
        var heldSess = getOrCreateSession(sid);
        if (heldSess._loadingHistory) bufferPendingStreamChunk(heldSess, webEvt);
        else showTaskHeldNotice(heldSess, p.taskReport);
        return;
    }

    // 后台任务结果在本轮推理前送达：按任务报告结算上一轮「后台运行中」的任务组（不上屏、不开流）
    if (event === 'task.notice') {
        var noticeSess = getOrCreateSession(sid);
        if (noticeSess._loadingHistory) bufferPendingStreamChunk(noticeSess, webEvt);
        else settleNoticedTaskGroups(noticeSess, p.taskReport);
        return;
    }

    // 运行中插话状态：已注入生效（落气泡）/ 任务结束未消费（转排队）
    if (event === 'system.steer_applied' || event === 'system.steer_dropped') {
        var steerSess = getOrCreateSession(sid);
        handleSteerEvent(steerSess, event, p);
        return;
    }

    // Loop/微信 等后端推送的用户提示词
    if (event === 'system.user_input') {
        var userSess = getOrCreateSession(sid);
        userSess._streamClosed = false;
        userSess._closedRunId = null;
        userSess.acceptingStream = true;
        userSess.stopRequested = false;
        if (p.id && userSess.messageQueue) {
            for (var qi = userSess.messageQueue.length - 1; qi >= 0; qi--) {
                if (userSess.messageQueue[qi] && userSess.messageQueue[qi].id === p.id) {
                    userSess.messageQueue.splice(qi, 1);
                    break;
                }
            }
            if (typeof renderQueueDock === 'function' && userSess.sessionId === activeSessionId) renderQueueDock();
        }
        if (typeof ensureChatInHistory === 'function') {
            ensureChatInHistory(sid, p.text, true);
        }
        appendUserMessage(userSess, p.text, null, null, p.createdAt, p.sourceLabel || p.source);
        // 后台子任务完成通知：按任务报告结算上一轮「后台运行中」的任务组
        if (p.taskReport) settleNoticedTaskGroups(userSess, p.taskReport);
        if (userSess.sessionId === activeSessionId) {
            if (!inChatMode) switchToChatMode();
            scrollToBottom(true);
        }
        return;
    }

    var sess2 = getOrCreateSession(sid);

    // 历史加载中：先缓存，避免 loadMessages 重建 DOM 时丢内容
    if (sess2._loadingHistory) {
        bufferPendingStreamChunk(sess2, webEvt);
        return;
    }

    if (!sess2.isStreaming) {
        if (sess2.stopRequested) return;
        // 本页已正常 finishStream 的迟到包丢弃；刷新后 _streamClosed 未设置，有流就显示
        if (!sess2.acceptingStream) {
            if (sess2._streamClosed && !canReopenClosedStream(sess2, webEvt)) return;
            if (!openStreamFromIncoming(sess2)) return;
        } else if (!openStreamFromIncoming(sess2)) {
            return;
        }
    }
    onWebEvent(sess2, webEvt);
}

function connectWebGate() {
    // CONNECTING 也要挡住，否则可见性/网络恢复触发时会并发建多条连接
    if (webGateSocket &&
        (webGateSocket.readyState === WebSocket.OPEN || webGateSocket.readyState === WebSocket.CONNECTING)) {
        return;
    }
    // 残留的旧连接（CLOSING/CLOSED）先解绑，避免它的 onclose 再排一次重连造成风暴
    if (webGateSocket) {
        try {
            webGateSocket.onopen = null;
            webGateSocket.onmessage = null;
            webGateSocket.onclose = null;
            webGateSocket.onerror = null;
            webGateSocket.close();
        } catch (e) {}
        webGateSocket = null;
    }
    if (webGateReconnectTimer) {
        clearTimeout(webGateReconnectTimer);
        webGateReconnectTimer = null;
    }
    try {
        var protocol = (window.location.protocol === 'https:') ? 'wss:' : 'ws:';
        var wsUrl = protocol + '//' + window.location.host + '/web/gate?_t=1' + window.wsAndSuffix();
        // 用户认证启用时，将 user_token 传递给 WebSocket 握手验证
        var utk = window.getCookie ? window.getCookie('user_token') : null;
        if (utk) { wsUrl += '&user_token=' + encodeURIComponent(utk); }
        webGateSocket = new WebSocket(wsUrl);
    } catch(e) {
        console.error('[WebGate] create failed:', e);
        scheduleWebGateReconnect();
        return;
    }

    webGateSocket.onopen = function() {
        console.log('[WebGate] connected');
        webGateReconnectAttempts = 0;
        startWebGateHeartbeat();
        hideNetworkBar();
        // 重连后刷新文件树
        if (typeof loadTree === 'function') {
            loadTree();
        }
    };

    webGateSocket.onmessage = function(event) {
        var raw = event.data;
        if (raw === 'pong') return; // 心跳回复
        try {
            handleWebGateChunk(JSON.parse(raw));
        } catch(e) {
            // 非 JSON 消息忽略
        }
    };

    webGateSocket.onclose = function() {
        console.log('[WebGate] closed');
        stopWebGateHeartbeat();
        showNetworkBar('disconnected', I18n.t('streaming.wsDisconnected'));
        scheduleWebGateReconnect();
    };

    webGateSocket.onerror = function(err) {
        console.error('[WebGate] error:', err);
    };
}

function startWebGateHeartbeat() {
    stopWebGateHeartbeat();
    webGateHeartbeatTimer = setInterval(function() {
        if (webGateSocket && webGateSocket.readyState === WebSocket.OPEN) {
            webGateSocket.send('ping');
        }
    }, 15000);
}

function stopWebGateHeartbeat() {
    if (webGateHeartbeatTimer) {
        clearInterval(webGateHeartbeatTimer);
        webGateHeartbeatTimer = null;
    }
}

function scheduleWebGateReconnect() {
    if (webGateReconnectTimer) return; // 已排队，避免多个 onclose 叠加出连接风暴

    var fastPhase = webGateReconnectAttempts < WEBGATE_MAX_RECONNECT;
    // 快速退避次数用尽后不再放弃：转固定慢频率长期重试。
    // 否则休眠/切网/后台节流一旦烧完配额，本页 WS 将永久死亡——文件树、审查徽标、
    // 流式消息全部静默，用户只能刷新浏览器才能恢复。
    var delay = fastPhase
        ? Math.min(1000 * Math.pow(2, webGateReconnectAttempts), 30000)
        : WEBGATE_SLOW_RECONNECT_DELAY;
    webGateReconnectAttempts++;
    console.log('[WebGate] reconnecting in ' + delay + 'ms (attempt ' + webGateReconnectAttempts + ')');
    if (fastPhase) {
        showNetworkBar('reconnecting', I18n.t('streaming.wsReconnecting', {attempt: webGateReconnectAttempts, max: WEBGATE_MAX_RECONNECT}));
    } else {
        showNetworkBar('disconnected', I18n.t('streaming.wsDisconnected'));
    }
    webGateReconnectTimer = setTimeout(function() {
        webGateReconnectTimer = null;
        connectWebGate();
    }, delay);
}

/** 连接不可用时立即重连（用户回到页面 / 网络恢复，属于明确的重试信号，不必等退避） */
function reconnectWebGateNow() {
    if (webGateSocket &&
        (webGateSocket.readyState === WebSocket.OPEN || webGateSocket.readyState === WebSocket.CONNECTING)) {
        return false;
    }
    webGateReconnectAttempts = 0;
    connectWebGate();
    return true;
}

// 页面可见性：控制心跳，并在回到前台时补做连接与数据对账
$(document).on('visibilitychange', function() {
    if (document.hidden) {
        stopWebGateHeartbeat();
        return;
    }
    startWebGateHeartbeat();
    // 后台期间连接可能已被系统掐断（休眠、切网、标签页节流），
    // 且推送在断开窗口内是丢失的，故：断了就立刻重连（onopen 会刷新文件树），
    // 没断也对一次账，避免面板停在旧状态。
    if (!reconnectWebGateNow() && typeof window.reconcileFilerTree === 'function') {
        // 对账已在 filer 侧节流，并且仅在面板真正可见时拉取（不可见先标脏）：
        // 否则每次切回标签页都是 1 + 展开目录数 个请求，而用户可能正在聊天页。
        window.reconcileFilerTree();
    }
});

// 网络恢复：立即重连，不等退避计时
window.addEventListener('online', function() {
    reconnectWebGateNow();
});

// 页面加载后自动建立 WebSocket 连接
connectWebGate();

/* ===== WeChat ClawBot Channel ===== */
