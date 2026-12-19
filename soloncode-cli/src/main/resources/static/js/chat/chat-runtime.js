/* Chat runtime: chat DOM references, per-session state, switching and scroll policy. */

/* ===== DOM ===== */
var newChatView = document.getElementById('newChatView');
var chatView = document.getElementById('chatView');
var msgWrap = document.getElementById('msgWrap');
var msgCollapseAllBtn = document.getElementById('msgCollapseAllBtn');
var msgScrollBottomBtn = document.getElementById('msgScrollBottomBtn');
var newChatInput = document.getElementById('newChatInput');
var newChatSendBtn = document.getElementById('newChatSendBtn');
var chatInput = document.getElementById('chatInput');
var chatSendBtn = document.getElementById('chatSendBtn');
var themeBtn = document.getElementById('themeBtn');
var themeIcon = document.getElementById('themeIcon');
var newChatBtn = document.getElementById('newChatBtn');
var historyList = document.getElementById('historyList');
var feishuHeaderBtn = document.getElementById('feishuHeaderBtn');
var dingtalkHeaderBtn = document.getElementById('dingtalkHeaderBtn');

/* ===== Constants ===== */
var DOTS_HTML = '<span class="thinking-dots"><span></span><span></span><span></span></span>';

/* ===== 统一删除图标规约 ===== */
/* 全站删除类按钮只允许两种语义、两种图标，禁止再各处内联 SVG 副本：
 * SVG_TRASH      —— 单个删除（Delete）：带两条内竖线的垃圾桶，14px，识别度最高；
 * SVG_TRASH_PLAIN —— 批量清空（Clear）：无内线的垃圾桶，16px，与单删拉开视觉层级。
 * 清除输入/过滤（× 字符类）不属于删除数据，不在此列。 */
var SVG_TRASH = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polyline points="3 6 5 6 21 6"/><path d="M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6m3 0V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2"/><line x1="10" y1="11" x2="10" y2="17"/><line x1="14" y1="11" x2="14" y2="17"/></svg>';
var SVG_TRASH_PLAIN = '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polyline points="3 6 5 6 21 6"/><path d="M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6m3 0V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2"/></svg>';

/* ===== Per-Session State ===== */
function SessionState(sessionId) {
    this.sessionId = sessionId;
    this.container = $('<div>')[0];
    $(this.container).addClass('msg-inner');
    $(this.container).hide();
    $(msgWrap).append(this.container);
    // 监听会话容器高度变化，异步内容增高时保持贴底
    if (typeof observeMessagesHeight === 'function') {
        observeMessagesHeight(this.container);
    }
    this.eventSource = null;
    this.isStreaming = false;
    // 用户点 Stop 后等待服务端 error/trace/done；期间禁止迟到 chunk 再拉起新流
    this.stopRequested = false;
    // 是否接受 agent 流 chunk。finishStream 后关闭，仅 send / user_input / 主动开流时打开，
    // 防止 done 之后的迟到 error/trace/text 把 UI 再次拉起。
    this.acceptingStream = false;
    this.currentBubbleEl = null;
    this.nextContentBlock = false;
    this.reasonBuffer = '';
    this.thinkingBlockEl = null;
    this.thinkingBodyMdEl = null;
    this.thinkingBodyWrapEl = null;
    this.thinkingBuffer = '';
    this.pendingToolCard = null;
    this.pendingToolStarted = false;
    this.hitlApprovedCards = {};
    this.thinkingEl = null;
    this.inlineThinkingEl = null;
    this.silenceTimer = null;
    this.contentRafId = null;
    this.reasonRafId = null;
    this.thinkingTimerId = null;
    this.thinkingStartTime = null;
    this.inlineThinkingTimerId = null;
    this.inlineThinkingStartTime = null;
    this.messageStartTime = null;
    // Context 条本轮总计时：发送起算，finishStream 定格
    this.roundStartedAt = null;
    this.roundEndedAt = null;
    this.contextTokens = null;
    this.contextLength = null;
    this.userMsgCounter = 0;
    this.reasonGroups = {};  // streamSegmentId::reasonId → { groupEl, thinkingBlockEl }
    /* 同一轮内 reasonId → 首次建组的 entry。
     * 后台子任务事件会把 currentStreamSegment 切到 task 段，主代理下一条 thought.delta 因此
     * 落到新主段、按 segmentId::reasonId 另建一组，同一轮思考被撕成多块。
     * 凭它把「同一轮的同一 reasonId」接回原来的组；换轮（reasonId 变）自然失效。 */
    this.reasonEntryByReasonId = {};
    this.thinkingGroupEl = null;
    this.taskGroups = {};  // taskId → task-group DOM
    this.taskSegments = {}; // taskId → 聚合输出段；同一任务始终复用同一个 task-group
    // 流事件的主代理展示段。taskId/reasonId 用于归属，主代理段用于保留连续主输出的顺序。
    this.streamSegments = [];
    this.currentStreamSegment = null;
    this.streamSegmentSeq = 0;
    // 未发送草稿只保存在当前页面内，并严格归属于本会话
    this.draftText = '';
    this.draftFiles = [];
    this.draftGeneration = 0;
    this.draftFileSeq = 0;
    // 运行中 follow-up 消息排队（FIFO）；会话目录 queue-tasks.json 可恢复文本项（冷恢复不自动发）
    this.messageQueue = [];
    // 输入区队列卡片的展开状态只属于当前会话，刷新后默认折叠
    this.queueDockExpanded = false;
    // 已被后端接受、等待下一采样边界生效的插话；resolved 表用于处理 HTTP 与 WS 乱序
    this.steerPending = [];
    this._steerResolved = {};
    this._queueDraining = false;
    this._queueLoaded = false;   // 是否已从服务端 hydrate
    this._queueLoading = false;
    this._queuePersistTimer = null;
    // 本轮是否因 Stop 结束；finishStream 读取后复位，避免停止后误 drain
    this._stoppedTurn = false;
}

var sessionMap = {};
var activeSessionId = null;

/* ===== Global State ===== */
var SESSION_ID = 'web-' + Date.now().toString(36);
var isStreaming = false;
var btnMode = 'send'; // 'send' | 'stop' —— 与按钮视觉态严格同步，消除 DOM 切换延迟窗口
var inChatMode = false;
var chatHistory = [];
var currentChatIndex = -1;
var MAX_ATTACHMENTS = 10;
var MAX_QUEUED_MESSAGES = 10;
var userScrolledUp = false;
var _scrollActive = false;   // 用户正在主动滚动（手指/惯性中），防程序化贴底抢焦
var _scrollActiveTimer = null;

var onFinishStream = null;

/* 控制台打印简化开关（与后端 cliPrintSimplified 对齐）。
   true：流式工具卡默认收起；false：默认展开。启动时由 /web/settings/general 回填。 */
var cliPrintSimplified = true;

/* ===== Session Helpers ===== */
function getOrCreateSession(sessionId) {
    if (!sessionMap[sessionId]) {
        sessionMap[sessionId] = new SessionState(sessionId);
    }
    return sessionMap[sessionId];
}

function getActiveSessionDraft() {
    return activeSessionId && sessionMap[activeSessionId] ? sessionMap[activeSessionId] : null;
}

function getActiveDraftFiles() {
    var sess = getActiveSessionDraft();
    return sess && sess.draftFiles ? sess.draftFiles : [];
}

function syncActiveSessionDraft(inputEl) {
    var sess = getActiveSessionDraft();
    if (sess && inputEl) sess.draftText = inputEl.value || '';
}

function restoreSessionDraft(sess) {
    if (!sess) return;
    var text = sess.draftText || '';
    newChatInput.value = text;
    chatInput.value = text;
    if (typeof autoResize === 'function') {
        autoResize(newChatInput);
        autoResize(chatInput);
    }
    if (typeof renderAttachments === 'function') renderAttachments();
}

function setSessionDraftFiles(sess, files) {
    if (!sess) return;
    // 替换整份附件草稿时，使此前尚未完成的 FileReader 回调失效
    sess.draftGeneration++;
    sess.draftFiles = (files || []).slice();
    if (sess.sessionId === activeSessionId && typeof renderAttachments === 'function') {
        renderAttachments();
    }
}

function setActiveSession(sessionId) {
    if (activeSessionId && sessionMap[activeSessionId]) {
        var previous = sessionMap[activeSessionId];
        syncActiveSessionDraft(inChatMode ? chatInput : newChatInput);
        $(previous.container).hide();
    }
    var sess = getOrCreateSession(sessionId);
    $(sess.container).show();
    activeSessionId = sessionId;
    SESSION_ID = sessionId;
    restoreSessionDraft(sess);
    isStreaming = sess.isStreaming;
    userScrolledUp = false;
    refreshMsgQuickActions();
    if (isStreaming) setBtnStopMode();
    else setBtnSendMode();
    if (typeof modelsLoaded !== 'undefined' && modelsLoaded) refreshSessionModel(sessionId);
    // 技能 / 连接器的选中同样是会话级状态，必须随会话切换同步（否则会把上一个对话的勾选带过来）
    if (window.Capabilities && typeof window.Capabilities.syncSession === 'function') window.Capabilities.syncSession();
    if (typeof resetContextIndicator === 'function') resetContextIndicator();
    if (typeof renderQueueDock === 'function') renderQueueDock();
    if (typeof updateStreamingPlaceholder === 'function') updateStreamingPlaceholder();
    // 切回空闲且内存中已有排队：仅提示，不自动 drain。
    // 冷恢复（loadMessageQueue）与同页切换统一：用户 Enter（可空发）再续发，避免刷新后误发。
    if (!sess.isStreaming && !sess.stopRequested && !sess._stoppedTurn
        && sess.messageQueue && sess.messageQueue.length) {
        var qn = sess.messageQueue.length;
        if (typeof showToast === 'function') {
            showToast((window.I18n ? window.I18n.t('toast.queueItems', { count: qn }) : ('\u67093' + qn + '\u6761\u4efb\u52a1\u6392\u961f\uff0cEnter \u53d1\u9001\u4e0b\u4e00\u6761')), 'info', 2200);
        }
    }
            }

function deactivateSession() {
    if (activeSessionId && sessionMap[activeSessionId]) {
        $(sessionMap[activeSessionId].container).hide();
    }
    activeSessionId = null;
    refreshMsgQuickActions();
    isStreaming = false;
    setBtnSendMode();
}

/* ===== Helpers ===== */
/* 程序化贴底期间忽略被动 scroll 事件，避免布局未稳时把 userScrolledUp 误判为 true。
   典型场景：思考组同时追加多张 tool-card、流式 MD 节流晚一帧增高。
   用户真实上滑用 wheel/touch/pointer 识别，不被程序化窗口吞掉。 */
var _programmaticScrollUntil = 0;
var _scrollStickUntil = 0;
var scrollRafPending = false;
var scrollFollowTimer = null;
/* force 贴底默认窗口：覆盖首条切页布局、图片解码、hljs/mermaid 异步增高 */
var SCROLL_FORCE_STICK_MS = 1200;
var SCROLL_STREAM_STICK_MS = 280;
/* 图片 onload / mermaid / hljs / ResizeObserver 等异步增高：单次信号也要跟够一会儿 */
var SCROLL_ASYNC_STICK_MS = 600;
var SCROLL_PROGRAMMATIC_MS = 160;
// 用户主动展开/收起消息详情时，短暂阻止布局回流触发的自动贴底。
var _manualDisclosureScrollUntil = 0;

function suppressScrollForManualDisclosure() {
    _manualDisclosureScrollUntil = Date.now() + 300;
}
var STREAM_SCROLL_SUPPRESS_MS = 360;

function isSessionContainerVisible(sess) {
    if (!sess || !sess.container || !document.contains(sess.container)) return false;
    if (!sess.container.getClientRects || !sess.container.getClientRects().length) return false;
    if (typeof window.getComputedStyle === 'function') {
        var style = window.getComputedStyle(sess.container);
        if (style.display === 'none' || style.visibility === 'hidden') return false;
    }
    return true;
}

function getStreamTaskGroup(sess, chunk, sourceEl) {
    var group = sourceEl ? $(sourceEl).closest('.task-group')[0] : null;
    if (!group && chunk && chunk.taskId && sess && sess.taskSegments && sess.taskSegments[chunk.taskId]) {
        group = sess.taskSegments[chunk.taskId].groupEl;
    }
    return group;
}

/* 流式事件专用滚动入口：后台会话和收起的任务组只更新内容，不抢用户视线。 */
function scrollForStreamEvent(sess, chunk, sourceEl, force) {
    if (!sess || sess.sessionId !== activeSessionId || !isSessionContainerVisible(sess)) return false;
    var group = getStreamTaskGroup(sess, chunk, sourceEl);
    // 已存在的折叠 task group：无论 force 都不滚动（用户折叠意味着不想被打扰）
    if (group && chunk && chunk.taskId && sess.taskSegments && sess.taskSegments[chunk.taskId] && !$(group).hasClass('expanded')) {
        return false;
    }
    if (!force && group && !$(group).hasClass('expanded')) {
        sess._streamScrollSuppressedUntil = Date.now() + STREAM_SCROLL_SUPPRESS_MS;
        return false;
    }
    if (force) sess._streamScrollSuppressedUntil = 0;
    scrollToBottom(!!force);
    return true;
}

function shouldScheduleSessionScroll(sess) {
    if (Date.now() < _manualDisclosureScrollUntil) return false;
    if (!sess || sess.sessionId !== activeSessionId || !isSessionContainerVisible(sess)) return false;
    if (sess._streamScrollSuppressedUntil && Date.now() < sess._streamScrollSuppressedUntil) return false;
    return true;
}

function _markUserScrolledUp() {
    // 程序化贴底窗口内忽略：覆盖 force 后的布局回流，以及发送前上滑的惯性 wheel
    if (Date.now() < _programmaticScrollUntil) return;
    userScrolledUp = true;
    _scrollStickUntil = 0;
    if (scrollFollowTimer) {
        clearTimeout(scrollFollowTimer);
        scrollFollowTimer = null;
    }
}

function _syncUserScrollFromGap() {
    if (!msgWrap) return;
    if (Date.now() < _programmaticScrollUntil) return;
    var gap = msgWrap.scrollHeight - msgWrap.scrollTop - msgWrap.clientHeight;
    if (gap > 80) {
        _markUserScrolledUp();
    } else {
        userScrolledUp = false;
    }
    refreshMsgQuickActions();
}

// 滚轮 / 触控：立即识别用户意图（程序化贴底窗口内不抢状态）
function _onScrollActivity() {
    if (Date.now() < _programmaticScrollUntil) return;
    _scrollActive = true;
    if (_scrollActiveTimer) clearTimeout(_scrollActiveTimer);
    _scrollActiveTimer = setTimeout(function() { _scrollActive = false; }, 150);
}
$(msgWrap).on('wheel', function(e) {
    if (Date.now() < _programmaticScrollUntil) return;
    var dy = (e.originalEvent && e.originalEvent.deltaY) || 0;
    if (dy < 0) {
        _markUserScrolledUp();
    } else if (dy > 0) {
        // 向下滚时按实际 gap 同步；到了底部则恢复粘底
        requestAnimationFrame(_syncUserScrollFromGap);
    }
    _onScrollActivity();
});
$(msgWrap).on('touchstart', function() {
    // 触控开始后的 scroll 视为用户操作，短暂关闭程序化忽略
    _programmaticScrollUntil = 0;
});
$(msgWrap).on('scroll', function() {
    if (Date.now() < _programmaticScrollUntil) return;
    _onScrollActivity();
    _syncUserScrollFromGap();
});
if (msgWrap) {
    msgWrap.addEventListener('click', function(e) {
        if (e.target.closest('.process-summary, .task-group-header, .tool-card-header, .reason-group-think-header, .tool-batch-header')) {
            requestAnimationFrame(refreshMsgQuickActions);
        }
    });
    msgWrap.addEventListener('keydown', function(e) {
        if ((e.key === 'Enter' || e.key === ' ') && e.target.closest('.process-summary, .task-group-header, .tool-card-header, .reason-group-think-header, .tool-batch-header')) {
            requestAnimationFrame(refreshMsgQuickActions);
        }
    });
}
if (msgCollapseAllBtn) msgCollapseAllBtn.addEventListener('click', collapseActiveSessionGroups);
if (msgScrollBottomBtn) msgScrollBottomBtn.addEventListener('click', function() {
    var sess = activeSessionId && sessionMap[activeSessionId];
    if (!sess || !isSessionContainerVisible(sess)) return;
    scrollToBottom(true);
    requestAnimationFrame(refreshMsgQuickActions);
});

function _applyScrollBottom() {
    if (!msgWrap || userScrolledUp) return;
    // 已经贴底时赋值不会产生 scroll 事件，无需刷新程序化窗口；
    // 否则密集流式下 followTick(48ms) 会让窗口永不关闭，wheel 上滑被一直吞掉（滚轮锁死）。
    var gap = msgWrap.scrollHeight - msgWrap.scrollTop - msgWrap.clientHeight;
    if (gap < 1) return;
    _programmaticScrollUntil = Date.now() + SCROLL_PROGRAMMATIC_MS;
    msgWrap.scrollTop = msgWrap.scrollHeight;
}

/**
 * 内容异步增高时补贴底（图片 onload / mermaid / hljs / ResizeObserver）。
 * 仅在用户未主动上滑时生效，不 force 清掉 userScrolledUp。
 */
function scheduleScrollToBottom(sess) {
    if (sess && !shouldScheduleSessionScroll(sess)) return;
    if (!sess && activeSessionId && sessionMap[activeSessionId] && !shouldScheduleSessionScroll(sessionMap[activeSessionId])) return;
    if (userScrolledUp) return;
    // 异步增高可能只触发一次信号（如图片 load），用更长窗口让 followTick 跟上
    _scrollStickUntil = Math.max(_scrollStickUntil, Date.now() + SCROLL_ASYNC_STICK_MS);
    scrollToBottom(false);
}

/**
 * 监听消息容器高度变化：图片解码、异步图表、字体回流后自动贴底。
 * 用户上滑后不打扰；回到底部后由 scroll 逻辑恢复粘底。
 */
var _messagesResizeObserver = null;
function observeMessagesHeight(el) {
    if (!el || typeof ResizeObserver === 'undefined') return;
    if (!_messagesResizeObserver) {
        _messagesResizeObserver = new ResizeObserver(function(entries) {
            if (userScrolledUp) return;
            var activeSess = activeSessionId && sessionMap[activeSessionId];
            if (!shouldScheduleSessionScroll(activeSess)) return;
            var relevant = false;
            for (var i = 0; i < entries.length; i++) {
                var target = entries[i].target;
                if (target === msgWrap || (activeSess && (target === activeSess.container || $(target).closest('.msg-inner')[0] === activeSess.container))) {
                    relevant = true;
                    break;
                }
            }
            if (!relevant) return;
            refreshMsgQuickActions();
            // 只延长粘底窗口并请求贴底；scrollToBottom 内部合并 RAF
            scheduleScrollToBottom(activeSess);
        });
    }
    try {
        _messagesResizeObserver.observe(el);
    } catch (e) {}
}
// 列表根容器：会话增高、滚动条出现导致 clientHeight 变化时也补贴底
if (msgWrap) observeMessagesHeight(msgWrap);
 
 /**
 * 贴底滚动（流式粘底）。
 * - force：强制贴底并清除 userScrolledUp（用户新发消息后应走 force，作废旧上滑状态）
 * - 同一帧多次调用合并为一次 RAF
 * - 粘底窗口内会在高度继续变化时再补滚（多 tool-call / 思考收起 / 节流 MD 增高）
 */
function scrollToBottom(force) {
    if (!force && (userScrolledUp || _scrollActive || Date.now() < _manualDisclosureScrollUntil)) return;
    if (force) {
        userScrolledUp = false;
        // force：同步立即贴底，避免 RAF 前被残留惯性 wheel / 回流 scroll 重新标成上滑
        // 同时拉长程序化窗口，吞掉发送前上滑的 momentum
        _programmaticScrollUntil = Date.now() + Math.max(SCROLL_PROGRAMMATIC_MS, 420);
        if (msgWrap) {
            msgWrap.scrollTop = msgWrap.scrollHeight;
        }
        // force 时给更长粘底窗口，覆盖首条切页、图片解码、finishThinking + 多 tool 连续插入
        _scrollStickUntil = Math.max(_scrollStickUntil, Date.now() + SCROLL_FORCE_STICK_MS);
    } else if (!userScrolledUp) {
        // 普通流式输出：短粘底，覆盖同帧后到的布局增高
        _scrollStickUntil = Math.max(_scrollStickUntil, Date.now() + SCROLL_STREAM_STICK_MS);
    }
    if (scrollRafPending) return;
    scrollRafPending = true;
    requestAnimationFrame(function() {
        scrollRafPending = false;
        if (userScrolledUp) return;
        _applyScrollBottom();
        // 双 RAF：等本帧布局（多 DOM 插入）完成后再贴一次
        requestAnimationFrame(function() {
            if (userScrolledUp) return;
            _applyScrollBottom();
        });
        // 短窗口跟随：处理节流 MD / 多 tool 连续增高 / 异步渲染
        // 每次 tick 读最新 _scrollStickUntil，便于图片/ResizeObserver 延长窗口后继续跟
        if (scrollFollowTimer) clearTimeout(scrollFollowTimer);
        function followTick() {
            scrollFollowTimer = null;
            if (userScrolledUp) return;
            if (Date.now() > _scrollStickUntil) return;
            _applyScrollBottom();
            if (Date.now() < _scrollStickUntil && !userScrolledUp) {
                scrollFollowTimer = setTimeout(followTick, 48);
            }
        }
        scrollFollowTimer = setTimeout(followTick, 48);
    });
}

function refreshMsgQuickActions() {
    var sess = activeSessionId && sessionMap[activeSessionId];
    var container = sess && sess.container;
    var hasExpanded = !!(container && container.querySelector(
        '.process-summary[aria-expanded="true"], .task-group.expanded, .tool-card.expanded, .reason-group-think.expanded, .tool-batch.expanded'));
    if (msgCollapseAllBtn) {
        msgCollapseAllBtn.hidden = !hasExpanded;
        msgCollapseAllBtn.disabled = !hasExpanded;
    }
    if (msgScrollBottomBtn) {
        var gap = msgWrap ? msgWrap.scrollHeight - msgWrap.scrollTop - msgWrap.clientHeight : 0;
        msgScrollBottomBtn.hidden = !sess || !isSessionContainerVisible(sess) || gap <= 120;
    }
}

function collapseActiveSessionGroups() {
    var sess = activeSessionId && sessionMap[activeSessionId];
    var container = sess && sess.container;
    if (!container || sess.sessionId !== activeSessionId) return;
    // Collapse inner details first, including details inside currently hidden task/process groups.
    var selectors = [
        ['.tool-card.expanded .tool-card-header', function(el) { return el.closest('.tool-card').classList.contains('expanded'); }],
        ['.reason-group-think.expanded .reason-group-think-header', function(el) { return el.closest('.reason-group-think').classList.contains('expanded'); }],
        ['.tool-batch.expanded .tool-batch-header', function(el) { return el.closest('.tool-batch').classList.contains('expanded'); }],
        ['.process-summary[aria-expanded="true"]', function(el) { return el.getAttribute('aria-expanded') === 'true'; }],
        ['.task-group.expanded .task-group-header', function(el) { return el.closest('.task-group').classList.contains('expanded'); }]
    ];
    selectors.forEach(function(entry) {
        Array.prototype.slice.call(container.querySelectorAll(entry[0])).forEach(function(header) {
            if (!entry[1](header)) return;
            var taskGroup = header.classList.contains('task-group-header') ? header.closest('.task-group') : null;
            if (taskGroup) taskGroup._suppressCollapseScroll = true;
            header.click();
            if (taskGroup) delete taskGroup._suppressCollapseScroll;
        });
    });
    if (window.ProcessView) {
        container.querySelectorAll('.msg-row.assistant').forEach(function(row) { ProcessView.refreshRow(row); });
    }
    requestAnimationFrame(refreshMsgQuickActions);
}

if (msgWrap) refreshMsgQuickActions();

function resetStreamState(sess) {
    sess.currentBubbleEl = null;
    sess.nextContentBlock = false;
    sess.pendingToolStarted = false;
    sess.pendingToolCards = {};
    sess.reasonBuffer = '';
    sess.thinkingBlockEl = null;
    sess.thinkingBodyMdEl = null;
    sess.thinkingBodyWrapEl = null;
    sess.thinkingBuffer = '';
    sess.thinkingGroupEl = null;
    sess.taskGroups = {};
    sess.taskSegments = {};
    sess.streamSegments = [];
    sess.currentStreamSegment = null;
    sess.streamSegmentSeq = 0;
    // 清空流式 chunk 批处理队列
    sess._chunkQueue = [];
    sess._chunkDrainScheduled = false;
    // Cancel per-reasonId RAF IDs before clearing
    for (var _rid in sess.reasonGroups) {
        if (sess.reasonGroups[_rid].reasonRafId) {
            cancelAnimationFrame(sess.reasonGroups[_rid].reasonRafId);
        }
    }
    sess.reasonGroups = {};
    sess.reasonEntryByReasonId = {};
    sess.pendingReasonWhitespace = {};
    sess.pendingGroupWhitespace = {};
    sess.pendingThinkingWhitespace = '';
    if (sess.contentRafId) { cancelAnimationFrame(sess.contentRafId); sess.contentRafId = null; }
    if (sess.reasonRafId) { cancelAnimationFrame(sess.reasonRafId); sess.reasonRafId = null; }
}

function setBtnStopMode() {
    btnMode = 'stop';
    chatSendBtn.disabled = false;
    $(chatSendBtn).addClass('stop-mode');
    $(chatSendBtn).html('<div class="stop-icon"></div>');
    chatSendBtn.title = (window.I18n ? window.I18n.t('btn.stopGeneration') : '\u505c\u6b62\u751f\u6210');
}
function setBtnSendMode() {
    btnMode = 'send';
    $(chatSendBtn).removeClass('stop-mode');
    $(chatSendBtn).html('<i class="layui-icon layui-icon-release"></i>');
    chatSendBtn.title = (window.I18n ? window.I18n.t('btn.send') : '\u53d1\u9001');
    chatSendBtn.disabled = false;
}

function autoResize(el) {
    el.style.height = 'auto';
    // 上限随 --font-scale 联动，与 CSS 中 textarea 的 max-height: calc(140px * var(--font-scale)) 保持一致
    // --font-scale 由 applyFont 设在 <html> 上，这里直接读源头，避免依赖继承链
    var scale = parseFloat(getComputedStyle(document.documentElement).getPropertyValue('--font-scale')) || 1;
    el.style.height = Math.min(el.scrollHeight, 140 * scale) + 'px';
}

function getInputText() {
    if (inChatMode) return chatInput.value.trim();
    return newChatInput.value.trim();
}
function clearInput(sess) {
    var target = sess || getActiveSessionDraft();
    if (target) target.draftText = '';
    if (!target || target.sessionId === activeSessionId) {
        newChatInput.value = '';
        newChatInput.style.height = 'auto';
        chatInput.value = '';
        chatInput.style.height = 'auto';
    }
}
