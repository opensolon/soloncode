/* Chat queue: queued follow-ups, steer messages and queue dock rendering. */
/* Loaded with chat-streaming.js; classic-script globals preserve existing ChatSession APIs. */
var QUEUE_PERSIST_DEBOUNCE_MS = 250;
// 与 WebController.chat_input 的 LimitedInputStream 上限保持一致（UTF-8 字节）。
var MAX_CHAT_INPUT_BYTES = 100000;

function isChatInputWithinLimit(text, notifyUser) {
    var bytes = new Blob([text || ''], { type: 'text/plain;charset=UTF-8' }).size;
    if (bytes <= MAX_CHAT_INPUT_BYTES) return true;
    if (notifyUser !== false && typeof showToast === 'function') {
        showToast(I18n.t('streaming.inputTooLarge', {
            max: Math.floor(MAX_CHAT_INPUT_BYTES / 1000)
        }), 'error', 3500);
    }
    return false;
}
window.isChatInputWithinLimit = isChatInputWithinLimit;

/** 从会话目录 queue-tasks.json 恢复排队（仅文本；附件需重新添加）。冷恢复只展示，不自动发送。 */
function loadMessageQueue(sess, force) {
    if (!sess || !sess.sessionId) return;
    if (!force && (sess._queueLoaded || sess._queueLoading)) return;
    sess._queueLoading = true;
    var sid = sess.sessionId;
    fetch('/web/chat/queue?sessionId=' + encodeURIComponent(sid))
        .then(function(r) { return r.json(); })
        .then(function(res) {
            if (!sessionMap[sid]) return;
            var target = sessionMap[sid];
            target._queueLoading = false;
            target._queueLoaded = true;
            // 服务端队列是唯一事实来源；浏览器只维护视图，不再消费副本。
            target._serverQueueAuthoritative = true;

            // 服务端是唯一事实来源；每次刷新都用服务端快照替换本地视图，避免本地临时 ID 或旧任务残留。
            if (res && res.code && res.code !== 200) {
                console.warn('[queue] load rejected:', res.description || res.message || res.code);
                return;
            }

            var items = (res && res.data && res.data.items) ? res.data.items : [];
            var restored = [];
            for (var i = 0; i < items.length; i++) {
                var it = items[i];
                if (!it) continue;
                restored.push({
                    id: it.id || ('q_' + Date.now().toString(36) + '_' + i),
                    text: it.text || '',
                    displayText: it.displayText || it.text || '',
                    files: [],
                    hasFiles: !!it.hasFiles,
                    model: it.model || null,
                    reasoningEffort: it.reasoningEffort || null,
                    selectedAgent: it.selectedAgent || '',
                    createdAt: it.createdAt || Date.now(),
                    source: it.source || 'WEB',
                    status: it.status || 'PENDING'
                });
            }
            target.messageQueue = restored;

            if (sid === activeSessionId) {
                if (typeof renderQueueDock === 'function') renderQueueDock();
                if (typeof updateStreamingPlaceholder === 'function') updateStreamingPlaceholder();
                // 后端是唯一消费者；页面刷新只同步视图，不自动发送或复制任务。
                if (!force && getPendingQueueItems(target).length && typeof showToast === 'function') {
                    showToast(I18n.t('streaming.queueRestored', {n: getPendingQueueItems(target).length}), 'info', 2800);
                    if (typeof expandFilerPanel === 'function') {
                        try { expandFilerPanel(); } catch (e) {}
                    }
                }
            }
        })
        .catch(function(err) {
            if (sessionMap[sid]) {
                sessionMap[sid]._queueLoading = false;
                // 失败不得伪装成已加载；保留可重试状态，且绝不回退到浏览器消费副本。
                sessionMap[sid]._queueLoaded = false;
                sessionMap[sid]._serverQueueAuthoritative = true;
            }
            console.warn('[queue] load failed:', err);
        });
}
window.loadMessageQueue = loadMessageQueue;

function buildDisplayText(text, filesToSend) {
    var displayText = text || '';
    if (!displayText && filesToSend && filesToSend.length > 0) {
        var first = filesToSend[0];
        if (first.attachmentsType === 'image') {
            displayText = I18n.t('streaming.describeImages');
        } else {
            displayText = I18n.t('streaming.processFiles');
        }
    }
    return displayText;
}

function truncateQueueText(text, maxLen) {
    var s = String(text || '').replace(/\s+/g, ' ').trim();
    if (!s) return I18n.t('streaming.attachment');
    maxLen = maxLen || 60;
    if (s.length <= maxLen) return s;
    return s.slice(0, maxLen) + '…';
}

function hasDraftInput() {
    return !!(chatInput && chatInput.value.trim()) || getActiveDraftFiles().length > 0;
}

/* 判定名称是否为已知子代理（commandList 由 app-history.js 加载） */
function isKnownSubagent(name) {
    if (!name) return false;
    if (typeof commandList === 'undefined' || !commandList) return false;
    for (var i = 0; i < commandList.length; i++) {
        if (commandList[i].type === 'subagent' && commandList[i].name === name) return true;
    }
    return false;
}

/* 解析本条消息最终生效的子代理（规则与后端 WebGate.onChatInput 一致）：
   输入开头的有效 "@agent " 优先，其次选择器值，都无效时返回空（主 Agent） */
function resolveEffectiveAgent(text, selectedAgent) {
    if (text && text.charAt(0) === '@') {
        var sp = text.indexOf(' ');
        if (sp > 0 && isKnownSubagent(text.substring(1, sp))) return text.substring(1, sp);
    }
    return isKnownSubagent(selectedAgent) ? selectedAgent : '';
}

function applyQueuedItemToInput(item) {
    if (!item) return;
    if (!inChatMode) switchToChatMode();
    var sess = getActiveSessionDraft();
    chatInput.value = item.text || '';
    syncActiveSessionDraft(chatInput);
    autoResize(chatInput);
    if (item.files && item.files.length) {
        setSessionDraftFiles(sess, item.files);
    } else {
        clearAttachmentPreview(sess);
    }
    chatInput.focus();
}

function enqueueMessage(sess, text, files) {
    if (!sess) return false;
    if (files && files.length) {
        showToast('带附件的消息暂不支持排队，请待当前任务结束后发送', 'info', 2500);
        return false;
    }
    if (!isChatInputWithinLimit(text, true)) return false;
    // Stop 窗口期：禁止再入队，避免结束后误续发
    if (sess.stopRequested) {
        showToast(I18n.t('streaming.stoppingWaitSend'), 'info', 1500);
        return false;
    }
    if (!sess.messageQueue) sess.messageQueue = [];
    if (getPendingQueueItems(sess).length >= MAX_QUEUED_MESSAGES) {
        showToast(I18n.t('streaming.queueMaxLimit', {n: MAX_QUEUED_MESSAGES}), 'info', 2000);
        return false;
    }
    var filesSnap = (files || []).slice();
    var displayText = buildDisplayText(text, filesSnap);
    var queuedItem = {
        id: 'q_' + Date.now().toString(36) + '_' + Math.random().toString(36).slice(2, 6),
        text: text || '',
        displayText: displayText,
        files: filesSnap,
        hasFiles: filesSnap.length > 0,
        model: typeof getSelectedModel === 'function' ? getSelectedModel() : null,
        reasoningEffort: typeof getSelectedReasoning === 'function' ? getSelectedReasoning() : null,
        thinkingMode: typeof getSelectedThinking === 'function' ? getSelectedThinking() : '',
        selectedAgent: typeof getSelectedAgent === 'function' ? getSelectedAgent() : '',
        locale: currentUiLocale(),
        createdAt: Date.now()
    };
    sess.messageQueue.push(queuedItem);
    // 新任务通过任务级 API 入队，避免浏览器快照覆盖同一 session 的 IM 任务。
    fetch('/web/chat/queue/item', {
        method: 'POST', headers: {'Content-Type': 'application/json'},
        body: JSON.stringify({
            sessionId: sess.sessionId,
            id: queuedItem.id,
            text: queuedItem.text,
            model: queuedItem.model,
            reasoningEffort: queuedItem.reasoningEffort,
            thinkingMode: queuedItem.thinkingMode,
            selectedAgent: queuedItem.selectedAgent,
            locale: queuedItem.locale,
            hasFiles: queuedItem.hasFiles
        })
    }).then(function(response) {
        if (!response.ok) throw new Error('HTTP ' + response.status);
        return response.json();
    }).then(function(result) {
        if (!result || result.code !== 200) throw new Error(result && result.message || 'Queue rejected');
        if (typeof loadMessageQueue === 'function') loadMessageQueue(sess, true);
    }).catch(function(err) {
        console.warn('[queue] enqueue failed:', err);
        sess.messageQueue = (sess.messageQueue || []).filter(function(item) { return item.id !== queuedItem.id; });
        if (typeof loadMessageQueue === 'function') loadMessageQueue(sess, true);
        if (chatInput && !chatInput.value) chatInput.value = text;
        showToast('排队失败，请重试', 'error', 2500);
        if (typeof renderQueueDock === 'function') renderQueueDock();
    });
    clearInput(sess);
    clearAttachmentPreview(sess);
    if (typeof renderQueueDock === 'function') renderQueueDock();
    if (typeof updateStreamingPlaceholder === 'function') updateStreamingPlaceholder();
    // 队列状态直接常驻在输入区上方，不改变用户正在使用的右侧工作区布局
    return true;
}

function sendMessageCore(sess, text, filesToSend, options) {
    options = options || {};
    filesToSend = filesToSend || [];
    if (!isChatInputWithinLimit(text, true)) return false;
    var displayText = options.displayText || buildDisplayText(text, filesToSend);

    if (currentChatIndex === -1) {
        saveChatToHistory(displayText);
    }

    // 先标记 streaming，再 setActiveSession，避免会话切换时误触发 drain 连发
    sess.isStreaming = true;
    sess.stopRequested = false;
    // 新一轮开始：清除上一轮 Stop 标记
    sess._stoppedTurn = false;
    sess.acceptingStream = true;
    sess._streamClosed = false;
    sess._closedRunId = null;
    // 新任务首个事件到达前不能沿用上一任务的 runId。
    sess.currentRunId = null;
    sess.messageStartTime = Date.now();

    if (!inChatMode) switchToChatMode();
    setActiveSession(sess.sessionId);

    // 用户主动发消息：作废此前上滑状态，后续 AI 输出必须重新粘底
    if (typeof scrollToBottom === 'function') scrollToBottom(true);

    var imageDataUrls = [];
    var fileAttachments = [];
    for (var i = 0; i < filesToSend.length; i++) {
        if (filesToSend[i].type === 'image') imageDataUrls.push(filesToSend[i]);
        else fileAttachments.push(filesToSend[i]);
    }
    var effectiveAgent = resolveEffectiveAgent(text,
        options.selectedAgent !== undefined ? options.selectedAgent
            : (typeof getSelectedAgent === 'function' ? getSelectedAgent() : ''));
    // 文本开头的 "@agent " 会被后端剔除后才入库，此处同步剔除，
    // 避免刷新前后同一条消息文本不一致（子代理信息改由徽标展示）
    if (effectiveAgent && displayText && displayText.indexOf('@' + effectiveAgent + ' ') === 0) {
        displayText = displayText.substring(effectiveAgent.length + 2);
    }
    appendUserMessage(sess, displayText, imageDataUrls, fileAttachments, null, null, effectiveAgent);

    isStreaming = true;
    setBtnStopMode();
    resetStreamState(sess);
    showThinking(sess);
    if (typeof startRoundElapsed === 'function') startRoundElapsed(sess);
    if (typeof updateStreamingPlaceholder === 'function') updateStreamingPlaceholder();

    sendWithFormDataGrouped(sess, text || '', filesToSend, options);
}

/** 当前界面语言（跟随系统时为解析后的实际语言），随对话请求传给后端作为本轮语言 */
function currentUiLocale() {
    return (window.I18n && typeof I18n.getLocale === 'function') ? (I18n.getLocale() || '') : '';
}

function sendQueuedItem(sess, item) {
    if (!sess || !item) return;
    sendMessageCore(sess, item.text || '', item.files || [], {
        displayText: item.displayText,
        model: item.model,
        reasoningEffort: item.reasoningEffort,
        thinkingMode: item.thinkingMode || '',
        selectedAgent: item.selectedAgent,
        locale: item.locale
    });
}

/* ===== 运行中插话（steer） =====
 * 参考方案：docs/steering-inject-plan.md（对齐 Codex steering）。
 * 请求发出即进入 submitting，确保 Stop/清空不会漏掉尚未返回的请求；后端接受后转 pending，
 * 注入真正发生在下一个推理回合（插话拦截器 onReasonStart）。 */
function steerMessage(sess, text) {
    if (!sess || !text) return;
    if (!isChatInputWithinLimit(text, true)) return;
    var steerId = 's_' + Date.now().toString(36) + '_' + Math.random().toString(36).slice(2, 8);
    var submittedRunId = sess.currentRunId || null;
    var item = {
        id: steerId,
        text: text,
        runId: submittedRunId,
        status: 'submitting',
        discardRequested: false,
        createdAt: Date.now()
    };
    if (!sess.steerPending) sess.steerPending = [];
    sess.steerPending.push(item);
    // 发送动作立即消费当前输入，避免 HTTP 回执前重复按 Enter 提交相同文本；
    // 后续回执不得再无条件清空输入框，否则会擦掉用户新输入的草稿。
    clearInput(sess);
    clearAttachmentPreview(sess);
    if (typeof renderQueueDock === 'function') renderQueueDock();

    var body = new URLSearchParams();
    body.append('sessionId', sess.sessionId);
    body.append('steerId', steerId);
    body.append('text', text);
    if (submittedRunId) body.append('runId', submittedRunId);

    fetch('/web/chat/steer', {
        method: 'POST',
        headers: {'Content-Type': 'application/x-www-form-urlencoded'},
        body: body.toString()
    }).then(function (r) {
        return r.json();
    }).then(function (res) {
        if (res && res.code === 200) {
            // applied/dropped 可能经 WebSocket 抢先到达；终态已处理时不可重新挂回待生效列表
            if (!isSteerResolved(sess, steerId)) {
                item.id = (res.data && res.data.steerId) || steerId;
                item.status = 'pending';
                if (item.discardRequested) cancelSteerMessage(sess, item.id, true);
                else if (typeof renderQueueDock === 'function') renderQueueDock();
            }
            chatInput.focus();
            return;
        }
        // 若终态事件先于 HTTP 回执到达，说明插话实际已被接收，禁止再回落造成重复执行
        if (isSteerResolved(sess, steerId)) {
            return;
        }
        removePendingSteer(sess, steerId, null);
        if (typeof renderQueueDock === 'function') renderQueueDock();
        // Stop、/clear 或用户在 submitting 阶段取消后，迟到响应只负责收尾，绝不重新发送。
        if (item.discardRequested) {
            markSteerResolved(sess, steerId);
            return;
        }
        var msg = (res && res.description) || '';
        if (msg === 'NOT_RUNNING') {
            // 会话自然结束：回落为普通发送（保持“不丢消息”优先）
            showToast(I18n.t('streaming.steerNotRunning'), 'info', 1800);
            sendMessageCore(sess, text, [], {displayText: text});
            return;
        }
        if (msg === 'RUN_CHANGED' || msg === 'BOX_FULL') {
            // 任务已切换/邮箱满：转排队，本轮结束后发送
            var demoted = msg === 'BOX_FULL'
                ? I18n.t('streaming.steerBoxFull') : I18n.t('streaming.steerTurnChanged');
            showToast(demoted, 'info', 2000);
            enqueueMessage(sess, text, []);
            return;
        }
        showToast(I18n.t('streaming.steerFailed'), 'error', 2000);
    }).catch(function () {
        if (isSteerResolved(sess, steerId)) return;
        // 网络错误无法证明服务端未接收：保留可取消的未知项，不自动重发。
        item.status = 'unknown';
        if (typeof renderQueueDock === 'function') renderQueueDock();
        showToast(I18n.t('streaming.steerFailed'), 'error', 2000);
    });
}

function isSteerResolved(sess, id) {
    return !!(sess && id && sess._steerResolved && sess._steerResolved[id]);
}

function markSteerResolved(sess, id) {
    if (!sess || !id) return;
    if (!sess._steerResolved) sess._steerResolved = {};
    sess._steerResolved[id] = true;
}

function removePendingSteer(sess, id, text) {
    if (!sess || !sess.steerPending) return null;
    for (var i = 0; i < sess.steerPending.length; i++) {
        var item = sess.steerPending[i];
        if ((id && item.id === id) || (!id && item.text === text)) {
            return sess.steerPending.splice(i, 1)[0];
        }
    }
    return null;
}

/** 将尚未收到提交回执的插话标记为放弃，防止 Stop 后的迟到响应重新发起任务。 */
function markSubmittingSteersDiscarded(sess) {
    if (!sess || !sess.steerPending) return;
    for (var i = 0; i < sess.steerPending.length; i++) {
        var item = sess.steerPending[i];
        if (item.status === 'submitting') {
            // 仍保持 submitting：只有提交成功回调把它转成 pending 后，才能真正发 cancel 请求。
            item.discardRequested = true;
        }
    }
    if (typeof renderQueueDock === 'function') renderQueueDock();
}

/** 撤销仍在后端邮箱中的插话；discard=true 用于 Stop、/clear 等明确放弃整轮的路径。 */
function cancelSteerMessage(sess, steerId, discard) {
    if (!sess || !steerId) return Promise.resolve(false);
    var item = null;
    for (var i = 0; i < (sess.steerPending || []).length; i++) {
        if (sess.steerPending[i].id === steerId) {
            item = sess.steerPending[i];
            break;
        }
    }
    if (!item) return Promise.resolve(false);
    // 无论单条取消还是批量放弃，若后端随后确认 dropped，都不能再转成普通排队任务。
    item.discardRequested = true;
    // 提交请求尚未确认时不能抢先调用 cancel（可能先于入队到达）；提交成功回调会继续撤销。
    if (item.status === 'submitting') {
        // 仅登记“提交成功后取消”，不能先进入 canceling；否则成功回调再次调用本函数时
        // 会被下面的防重复分支拦住，实际永远不会向后端发送取消请求。
        if (typeof renderQueueDock === 'function') renderQueueDock();
        return Promise.resolve(true);
    }
    if (item.status === 'canceling') return Promise.resolve(false);

    item.status = 'canceling';
    if (typeof renderQueueDock === 'function') renderQueueDock();

    var body = new URLSearchParams();
    body.append('sessionId', sess.sessionId);
    body.append('steerId', steerId);
    if (item.runId) body.append('runId', item.runId);
    return fetch('/web/chat/steer/cancel', {
        method: 'POST',
        headers: {'Content-Type': 'application/x-www-form-urlencoded'},
        body: body.toString()
    }).then(function(r) { return r.json(); }).then(function(res) {
        if (res && res.code === 200) {
            markSteerResolved(sess, steerId);
            removePendingSteer(sess, steerId, null);
            if (typeof renderQueueDock === 'function') renderQueueDock();
            if (typeof updateStreamingPlaceholder === 'function') updateStreamingPlaceholder();
            return true;
        }
        // NOT_PENDING 可能表示已被采样；保留真实状态，等待 applied/dropped，不能伪装成已删除。
        item.status = 'unknown';
        if (typeof renderQueueDock === 'function') renderQueueDock();
        if (!discard && typeof showToast === 'function') {
            showToast(I18n.t('history.operateFailedRetry'), 'error', 2000);
        }
        return false;
    }).catch(function() {
        item.status = 'unknown';
        if (typeof renderQueueDock === 'function') renderQueueDock();
        if (!discard && typeof showToast === 'function') {
            showToast(I18n.t('toast.networkErrorRetry'), 'error', 2000);
        }
        return false;
    });
}

function discardPendingSteers(sess) {
    if (!sess || !sess.steerPending || !sess.steerPending.length) return;
    var ids = sess.steerPending.map(function(item) { return item.id; });
    // 一次收口：逐条 /web/chat/steer/cancel 会留下半截状态（部分已取消、部分仍在邮箱），
    // 且 N 条插话要 N 轮往返。批量端点返回实际取消条数，未取消的保留为 unknown 状态等终态事件。
    var body = new URLSearchParams();
    body.append('sessionId', sess.sessionId);
    body.append('steerIds', ids.join(','));
    fetch('/web/chat/steer/cancelAll', {
        method: 'POST',
        headers: {'Content-Type': 'application/x-www-form-urlencoded'},
        body: body.toString()
    }).then(function(r) {
        return r.json();
    }).then(function() {
        // 不猜测哪些成功：统一进入 unknown，由 applied/dropped 终态事件收口
        for (var i = 0; i < sess.steerPending.length; i++) {
            sess.steerPending[i].status = 'unknown';
        }
        if (typeof renderQueueDock === 'function') renderQueueDock();
    }).catch(function() {
        for (var i = 0; i < sess.steerPending.length; i++) {
            sess.steerPending[i].status = 'unknown';
        }
        if (typeof renderQueueDock === 'function') renderQueueDock();
    });
}

/** 在运行中插话落到时间线前，结束当前流片段的思考块。
 *
 * steer_applied 可能紧跟 thought.delta 到达，后面既没有正文也没有工具事件，
 * 因而常规的 appendContentChunk / appendActionStartChunk 无机会调用
 * finishThinkingBlock，思考 header 会一直保留 streaming/spinner 状态。
 * 只收尾当前 segment，不能遍历全局 reasonGroups，否则多个后台子任务并行时会截断
 * 其它子代理仍在输出的思考流。
 */
function finishThinkingBeforeSteer(sess) {
    if (!sess) return;
    var segment = sess.currentStreamSegment;
    if (segment && segment.reasonEntries) {
        var reasonIds = Object.keys(segment.reasonEntries);
        for (var i = 0; i < reasonIds.length; i++) {
            var reasonId = reasonIds[i];
            var entry = segment.reasonEntries[reasonId];
            if (entry && entry.thinkingBlockEl) {
                finishThinkingBlock(sess, streamReasonKey(segment, reasonId));
            }
        }
        return;
    }
    // 兼容没有 streamSegment 的旧式思考块。
    if (sess.thinkingBlockEl) finishThinkingBlock(sess);
}

/** thought.done 专用：结束指定 segment 内某个 reasonId 的思考块（停转转）。
 *
 * 后端 THINKING_END 帧（思考流闭合）转发为 thought.done，事件本身携带 reasonId。
 * 只收尾匹配的那一组，不能遍历 segment.reasonEntries 全量：多个后台子任务并行时多个
 * task-group 的思考流交错到达，全量收尾会截断其它子任务仍在流式输出的思考块。
 * 匹配不到（该轮无思考块，如纯文本轮）时静默跳过；segment 缺失时兑底旧式单槽。
 */
function finishThinkingForReason(sess, segment, reasonId) {
    if (!sess) return;
    if (segment && segment.reasonEntries) {
        var entry = segment.reasonEntries[reasonId || '__default__'];
        if (entry && entry.thinkingBlockEl) {
            finishThinkingBlock(sess, streamReasonKey(segment, reasonId));
        }
        return;
    }
    // 兼容没有 streamSegment 的旧式思考块。
    if (sess.thinkingBlockEl) finishThinkingBlock(sess);
}

/** 后端 steer_applied / steer_dropped 事件处理 */
function handleSteerEvent(sess, event, p) {
    if (!sess) return;
    var items = (p && p.items) || [];
    var texts = (p && p.texts) || [];
    if (!items.length) {
        for (var t = 0; t < texts.length; t++) items.push({id: null, text: texts[t]});
    }
    if (!items.length) return;

    var accepted = [];
    for (var i = 0; i < items.length; i++) {
        var incoming = items[i] || {};
        if (!incoming.text || (incoming.id && isSteerResolved(sess, incoming.id))) continue;
        var pendingItem = removePendingSteer(sess, incoming.id, incoming.text);
        if (pendingItem && pendingItem.discardRequested) incoming.discardRequested = true;
        if (incoming.id) markSteerResolved(sess, incoming.id);
        accepted.push(incoming);
    }

    if (event === 'system.steer_applied') {
        if (accepted.length) finishThinkingBeforeSteer(sess);
        // 插话渲染进当前 AI 流式气泡内部（流片段的一部分），不再占用独立 .msg-row。
        for (var k = 0; k < accepted.length; k++) {
            var appliedText = accepted[k].text;
            if (typeof appendSteerNote !== 'function' || !appendSteerNote(sess, appliedText)) {
                appendUserMessage(sess, appliedText, null, null, null, null, null, true);
            }
        }
    } else if (accepted.length) {
        // 后端已经将未消费插话写入 SessionQueue；这里仅刷新视图，禁止再次创建队列项。
        var droppedQueued = 0;
        for (var d = 0; d < accepted.length; d++) {
            if (!accepted[d].discardRequested) droppedQueued++;
        }
        if (droppedQueued && typeof loadMessageQueue === 'function') loadMessageQueue(sess, true);
        if (droppedQueued && typeof showToast === 'function') {
            showToast(I18n.t('streaming.steerDropped'), 'info', 2500);
        }
    }

    if (accepted.length && sess.sessionId === activeSessionId) {
        if (!inChatMode) switchToChatMode();
        scrollToBottom(true);
    }
    if (typeof renderQueueDock === 'function') renderQueueDock();
    if (typeof updateStreamingPlaceholder === 'function') updateStreamingPlaceholder();
}
window.steerMessage = steerMessage;

function drainMessageQueue(sess) {
    // queue-tasks.json 由后端消费；Enter 只请求后端执行队首，不在浏览器 shift/send。
    var pending = getPendingQueueItems(sess);
    if (pending.length) runQueueItemRemote(sess, pending[0].id);

}
window.drainMessageQueue = drainMessageQueue;

function getPendingQueueItems(sess) {
    return ((sess && sess.messageQueue) || []).filter(function(item) {
        return item && item.status !== 'RUNNING';
    });
}

function queueItemRequest(sess, id, action) {
    if (!sess || !sess.sessionId || !id || !getPendingQueueItems(sess).some(function(item) { return item.id === id; })) {
        return Promise.resolve(false);
    }
    return fetch('/web/chat/queue/item/' + action, {
        method: 'POST', headers: {'Content-Type': 'application/json'},
        body: JSON.stringify({sessionId: sess.sessionId, itemId: id})
    }).then(function(response) {
        if (!response.ok) throw new Error('HTTP ' + response.status);
        return response.json();
    }).then(function(result) {
        if (!result || result.code !== 200) throw new Error((result && (result.description || result.message)) || 'Queue rejected');
        loadMessageQueue(sess, true);
        return true;
    }).catch(function(err) {
        console.warn('[queue] ' + action + ' failed:', err);
        showToast(I18n.t('history.operateFailedRetry'), 'error', 2500);
        loadMessageQueue(sess, true);
        return false;
    });
}

function runQueueItemRemote(sess, id) {
    return queueItemRequest(sess, id, 'run');
}

function cancelQueueItemRemote(sess, id) {
    return queueItemRequest(sess, id, 'cancel');
}

function removeQueuedMessage(sess, id) {
    var item = getPendingQueueItems(sess).filter(function(row) { return row.id === id; })[0];
    if (!item) return Promise.resolve(null);
    return cancelQueueItemRemote(sess, id).then(function(ok) { return ok ? item : null; });
}

function editQueuedMessageToInput(sess, id) {
    if (!sess || !id) return;
    // 先检查草稿，确认后再出队，避免取消时丢队列项
    if (hasDraftInput()) {
        if (!window.confirm(I18n.t('streaming.overwriteDraftConfirm'))) return;
    }
    removeQueuedMessage(sess, id).then(function(item) {
        if (!item) return;
        sess.queueDockExpanded = false;
        applyQueuedItemToInput(item);
    });
}

function cancelLastQueuedToInput(sess) {
    var pending = getPendingQueueItems(sess);
    if (!pending.length) return false;
    removeQueuedMessage(sess, pending[pending.length - 1].id).then(function(item) {
        if (item) applyQueuedItemToInput(item);
    });
    return true;
}

function clearMessageQueue(sess, discardSteers) {
    if (!sess) return;
    var queued = getPendingQueueItems(sess);
    for (var q = 0; q < queued.length; q++) cancelQueueItemRemote(sess, queued[q].id);
    sess.messageQueue = [];
    if (sess._queuePersistTimer) { clearTimeout(sess._queuePersistTimer); sess._queuePersistTimer = null; }
    var ids = (sess.steerPending || []).map(function(item) { return item.id; });
    for (var i = 0; i < ids.length; i++) cancelSteerMessage(sess, ids[i], !!discardSteers);
    if (typeof renderQueueDock === 'function') renderQueueDock();
    if (typeof updateStreamingPlaceholder === 'function') updateStreamingPlaceholder();
}

function isQueueDockExpanded() {
    var sess = activeSessionId && sessionMap[activeSessionId];
    return !!(sess && sess.queueDockExpanded);
}

function collapseQueueDock() {
    var sess = activeSessionId && sessionMap[activeSessionId];
    if (!sess || !sess.queueDockExpanded) return false;
    sess.queueDockExpanded = false;
    renderQueueDock();
    return true;
}

function toggleQueueDock() {
    var sess = activeSessionId && sessionMap[activeSessionId];
    if (!sess) return;
    var opening = !sess.queueDockExpanded;
    if (opening && typeof window.closeAllToolbarPanels === 'function') {
        window.closeAllToolbarPanels();
    }
    sess.queueDockExpanded = opening;
    renderQueueDock();
}

window.isQueueDockExpanded = isQueueDockExpanded;
window.collapseQueueDock = collapseQueueDock;

function renderQueueDock() {
    var dock = document.getElementById('chatQueueDock');
    if (!dock) return;
    var sess = activeSessionId && sessionMap[activeSessionId];
    var q = getPendingQueueItems(sess);
    var steers = (sess && sess.steerPending) || [];
    if (!q.length && !steers.length) {
        if (sess) sess.queueDockExpanded = false;
        dock.style.display = 'none';
        return;
    }
    var expanded = !!(sess && sess.queueDockExpanded);
    dock.style.display = 'flex';
    if (expanded) $(dock).removeClass('collapsed');
    else $(dock).addClass('collapsed');

    var total = q.length + steers.length;
    var titleEl = document.getElementById('chatQueueTitle');
    if (titleEl) titleEl.textContent = String(total);

    var previewEl = document.getElementById('chatQueuePreview');
    if (previewEl) {
        var first = steers.length ? steers[0].text : (q[0].displayText || q[0].text);
        previewEl.textContent = I18n.t('streaming.nextMessage') + truncateQueueText(first, 48);
    }

    var hintEl = document.getElementById('chatQueueHint');
    if (hintEl) {
        // 待审批时后端受理层会拦住队列派发（queue 用 isOccupied，不只看 isBusy），
        // 队列里的任务一条也发不出去。必须显式告知，否则用户看到「N 条排队」却永远不动。
        if (sess.pendingHitlCount > 0) {
            hintEl.textContent = I18n.t('streaming.queuePausedHitl');
        } else if (sess.isStreaming) {
            hintEl.textContent = I18n.t('workspace.queueAutoSendHint');
        } else if (q.length) {
            hintEl.textContent = I18n.t('streaming.queueWaiting', {n: q.length});
        } else {
            hintEl.textContent = I18n.t('streaming.steerBadgePending');
        }
    }

    var toggleEl = document.getElementById('chatQueueToggle');
    if (toggleEl) {
        toggleEl.title = expanded ? I18n.t('streaming.collapse') : I18n.t('streaming.expand');
        toggleEl.setAttribute('aria-label', expanded ? I18n.t('streaming.collapse') : I18n.t('streaming.expand'));
        toggleEl.setAttribute('aria-expanded', expanded ? 'true' : 'false');
        if (expanded) toggleEl.classList.add('expanded');
        else toggleEl.classList.remove('expanded');
    }

    var listEl = document.getElementById('chatQueueList');
    if (!listEl) return;
    var html = '';
    // 待生效插话项置顶（比排队更“热”），后端按稳定 ID 精确撤销
    for (var s = 0; s < steers.length; s++) {
        var steerCanceling = steers[s].status === 'canceling' || !!steers[s].discardRequested;
        html += '<div class="queue-item queue-item-steer" role="listitem" data-qid="' + escapeHtml(steers[s].id) + '">' +
            '<span class="queue-item-steer-badge">' + I18n.t('streaming.steerBadgePending') + '</span>' +
            '<span class="queue-item-text" title="' + escapeHtml(steers[s].text) + '">' +
            escapeHtml(truncateQueueText(steers[s].text, 48)) +
            '</span><span class="queue-item-actions">' +
            '<button type="button" data-act="cancel-steer"' + (steerCanceling ? ' disabled' : '') + '>' +
            I18n.t('common.cancel') + '</button></span></div>';
    }
    for (var i = 0; i < q.length; i++) {
        var item = q[i];
        var fileCount = (item.files && item.files.length) ? item.files.length : 0;
        var attachBadge = (fileCount > 0 || item.hasFiles)
            ? '<span class="queue-item-attach" title="' +
            (fileCount > 0 ? I18n.t('streaming.attachCount', {n: fileCount}) : I18n.t('streaming.attachNotPersisted')) +
            '">📎' + (fileCount > 0 ? fileCount : '!') + '</span>'
            : '';
        var sourceBadge = item.source && item.source !== 'WEB'
            ? '<span class="queue-item-source">' + escapeHtml(item.source) + '</span>' : '';
        html += '<div class="queue-item" role="listitem" data-qid="' + escapeHtml(item.id) + '">' +
            '<span class="queue-item-idx">' + (i + 1) + '.</span>' + sourceBadge +
            '<span class="queue-item-text" title="' + escapeHtml(item.displayText || item.text || '') + '">' +
            escapeHtml(truncateQueueText(item.displayText || item.text, 48)) +
            '</span>' + attachBadge +
            '<span class="queue-item-actions">' +
            '<button type="button" data-act="run">执行</button>' +
            '<button type="button" data-act="edit">' + I18n.t('streaming.edit') + '</button>' +
            '<button type="button" data-act="cancel">' + I18n.t('common.delete') + '</button>' +
            '</span></div>';
    }
    listEl.innerHTML = html;
}
window.renderQueueDock = renderQueueDock;

function updateStreamingPlaceholder() {
    if (!chatInput) return;
    var sess = activeSessionId && sessionMap[activeSessionId];
    if (!sess) {
        chatInput.placeholder = I18n.t('newchat.inputPlaceholder');
        return;
    }
    if (sess.isStreaming) {
        if (sess.stopRequested) {
            chatInput.placeholder = I18n.t('streaming.stoppingPlaceholder');
            return;
        }
        // 常显按键提示：排队条数已由 queue dock 标题与折叠角标表达，
        // placeholder 专职提示“现在按什么键”（易失知识，比条数更需要常驻）
        chatInput.placeholder = I18n.t('streaming.steerPlaceholder');
        return;
    }
    // 空闲但有任务排队：提示 Enter 续发（冷恢复后不自动发）
    var qn = getPendingQueueItems(sess).length;
    if (qn > 0 && !sess.stopRequested && !sess._stoppedTurn) {
        chatInput.placeholder = I18n.t('streaming.queueWaiting', {n: qn});
        return;
    }
    chatInput.placeholder = I18n.t('newchat.inputPlaceholder');
}
window.updateStreamingPlaceholder = updateStreamingPlaceholder;

// 任务排队卡片事件（聊天输入区上方）—— DOM 就绪后绑定一次
(function bindQueueDockEvents() {
    function bind() {
        var dock = document.getElementById('chatQueueDock');
        if (!dock || dock._queueBound) return;
        dock._queueBound = true;

        $(dock).on('click', '#chatQueueHeader', function(e) {
            if ($(e.target).closest('#chatQueueClear, #chatQueueToggle').length) return;
            toggleQueueDock();
        });
        $(dock).on('click', '#chatQueueToggle', function(e) {
            e.stopPropagation();
            toggleQueueDock();
        });
        $(dock).on('click', '#chatQueueClear', function(e) {
            e.stopPropagation();
            var sess = activeSessionId && sessionMap[activeSessionId];
            var total = sess ? (getPendingQueueItems(sess).length + (sess.steerPending || []).length) : 0;
            if (!sess || !total) return;
            var doClear = function () { clearMessageQueue(sess, false); };
            if (total >= 3) {
                var confirmMsg = I18n.t('streaming.clearQueueConfirm', {n: total});
                if (typeof layer !== 'undefined' && layer.confirm) {
                    layer.confirm(confirmMsg, {
                        title: I18n.t('common.confirm'),
                        btn: [I18n.t('common.confirm'), I18n.t('common.cancel')],
                        icon: 3,
                        offset: '120px'
                    }, function (index) {
                        layer.close(index);
                        doClear();
                    });
                    return;
                }
                if (!window.confirm(String(confirmMsg).replace(/<br>/g, '\n'))) return;
            }
            doClear();
        });
        $(dock).on('click', '.queue-item-actions button', function(e) {
            e.stopPropagation();
            var act = $(this).attr('data-act');
            var qid = $(this).closest('.queue-item').attr('data-qid');
            var sess = activeSessionId && sessionMap[activeSessionId];
            if (!sess || !qid) return;
            if (act === 'edit') editQueuedMessageToInput(sess, qid);
            else if (act === 'run') runQueueItemRemote(sess, qid);
            else if (act === 'cancel') removeQueuedMessage(sess, qid);
            else if (act === 'cancel-steer') cancelSteerMessage(sess, qid, false);
        });

        // mousedown 早于侧栏会话切换的 click，保证折叠的是当前可见会话
        $(document).on('mousedown.queuedock', function(e) {
            if (!isQueueDockExpanded()) return;
            if (!$(e.target).closest('#chatQueueDock').length) collapseQueueDock();
        });
    }
    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', bind);
    } else {
        bind();
    }
})();

/* ===== Send ===== */
