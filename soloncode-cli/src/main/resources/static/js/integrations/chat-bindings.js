/* Chat platform bindings: WeChat, Feishu and DingTalk. */
/* Depends on chat session/message APIs and is loaded after chat-streaming.js. */
var wechatHeaderBtn = $('#wechatHeaderBtn');
var wechatHeaderLabel = $('#wechatHeaderLabel');
var wechatModalOverlay = null;
var wechatPollTimer = null;

function updateWechatUI() {
    if (!activeSessionId) return;
    $.get('/web/chat/wechat/status?sessionId=' + encodeURIComponent(activeSessionId), function(resp) {
        try {
            var data = resp.data || {};
            var bound = !!data.bound;
            var elsewhere = !!data.boundElsewhere && !bound;
            wechatHeaderBtn.toggleClass('bound', bound).toggleClass('elsewhere', elsewhere);
            wechatHeaderLabel.text(bound ? I18n.t('im.connected') : '');
            wechatHeaderBtn.attr('title',
                bound ? I18n.t('im.wechatBoundUnbind')
                      : (elsewhere ? I18n.t('im.boundElsewhereTitle', {workspaceId: data.boundWorkspaceId || ''})
                                   : I18n.t('im.wechatBind')));
        } catch(e) {}
    }, 'json');
}

// 首屏：IM 状态属于次要请求，延后到空闲时再拉，避免与 sessions/meta/ws 抢带宽
function scheduleIdle(fn, timeoutMs) {
    if (window.requestIdleCallback) {
        requestIdleCallback(function() { fn(); }, { timeout: timeoutMs || 2000 });
    } else {
        setTimeout(fn, timeoutMs || 800);
    }
}
scheduleIdle(function() {
    updateWechatUI();
    updateFeishuUI();
    updateDingTalkUI();
}, 1500);

var origSetActiveSession = setActiveSession;
var _sessionSwitchTimer = null;
setActiveSession = function(sid) {
    origSetActiveSession(sid);
    if (_sessionSwitchTimer) {
        clearTimeout(_sessionSwitchTimer);
    }
    // 将非关键请求延迟执行，让 UI 先完成切换
    _sessionSwitchTimer = setTimeout(function() {
        _sessionSwitchTimer = null;
        updateWechatUI();
        updateFeishuUI();
        updateDingTalkUI();
        // 切换会话时刷新任务面板
        if (window.loadTodos) window.loadTodos();
        // 切换会话时恢复任务排队（queue-tasks.json，冷恢复不自动发送）
        var qSess = sessionMap[sid];
        if (qSess && typeof window.loadMessageQueue === 'function') {
            window.loadMessageQueue(qSess);
        }
        // 切换会话时重置上下文指示器
        if (typeof resetContextIndicator === 'function') resetContextIndicator();
    }, 50);
};

wechatHeaderBtn.on('click', function() {
    if (!activeSessionId) return;
    // If already bound, unbind
    if (wechatHeaderBtn.hasClass('bound')) {
        layer.confirm(I18n.t('im.wechatUnbindConfirm'), { title: I18n.t('im.confirmUnbind'), btn: [I18n.t('im.unbind'), I18n.t('common.cancel')], icon: 3, offset: '120px' }, function(index) {
            layer.close(index);
            $.post('/web/chat/wechat/unbind?sessionId=' + encodeURIComponent(activeSessionId)).always(function() {
                updateWechatUI();
            });
        });
        return;
    }
    // Not bound: show QR modal
    showWechatModal();
});

function showWechatModal() {
    if (wechatModalOverlay) return;

    wechatModalOverlay = $('<div>').addClass('wechat-modal-overlay').html(
        '<div class="wechat-modal">'
        + '<div class="wechat-modal-title">' + I18n.t('im.wechatScanBind') + '</div>'
        + '<div class="wechat-modal-subtitle">' + I18n.t('im.wechatScanSubtitle') + '</div>'
        + '<div class="wechat-qr-wrap" id="wechatQrWrap"><span style="color:#999;font-size:13px">' + I18n.t('common.loading') + '...</span></div>'
        + '<div class="wechat-status" id="wechatQrStatus">' + I18n.t('im.waitingScan') + '...</div>'
        + '<div class="im-bind-hint">' + I18n.t('im.wechatBindHint') + '</div>'
        + '<button class="wechat-modal-close" id="wechatModalClose">' + I18n.t('common.cancel') + '</button>'
        + '</div>'
    );
    $('body').append(wechatModalOverlay);

    $('#wechatModalClose').on('click', closeWechatModal);
    wechatModalOverlay.on('click', function(e) {
        if ($(e.target).is(wechatModalOverlay)) closeWechatModal();
    });

    // Fetch QR code
    $.get('/web/chat/wechat/qrcode?sessionId=' + encodeURIComponent(activeSessionId), function(resp) {
        try {
            if (resp.code !== 200 || !resp.data) {
                $('#wechatQrStatus').text(resp.message || I18n.t('im.qrcodeFailed')).addClass('error');
                return;
            }
            var $qrWrap = $('#wechatQrWrap');
            var qrContent = resp.data.qrcode_img_content || resp.data.qrcode;
            renderQrcodeInto($qrWrap, qrContent, function(reason) {
                if (reason === 'lib') {
                    $('#wechatQrStatus').text(I18n.t('im.qrcodeLibFailed')).addClass('error');
                }
            });
            // Start polling
            startWechatPoll(resp.data.qrcode, activeSessionId);
        } catch(e) {
            $('#wechatQrStatus').text(I18n.t('im.parseFailed')).addClass('error');
        }
    }, 'json');
}

function startWechatPoll(qrcode, sessionId) {
    if (wechatPollTimer) clearInterval(wechatPollTimer);
    // 在途请求去重 + 终态闭锁：
    // get_qrcode_status 服务端会 hold 较长时间，而这里 2s 一跳，确认瞬间往往有多个
    // 请求同时在途；该接口对 confirmed 又是幂等的，于是后端会被重复触发绑定。
    // clearInterval 只能阻止后续调度，取消不了已发出的请求，必须在这里自行闭锁。
    var inFlight = false;
    var settled = false;
    wechatPollTimer = setInterval(function() {
        if (inFlight || settled) return;
        inFlight = true;
        $.get('/web/chat/wechat/qrcode/status?qrcode=' + encodeURIComponent(qrcode) + '&sessionId=' + encodeURIComponent(sessionId), function(resp) {
            try {
                var data = resp.data || {};
                var $statusEl = $('#wechatQrStatus');
                if (!$statusEl.length) return;

                var status = data.status;
                if (status === 'wait') {
                    $statusEl.text(I18n.t('im.waitingScan') + '...').removeClass('error scanned');
                } else if (status === 'scaned') {
                    $statusEl.text(I18n.t('im.scannedConfirm')).removeClass('error').addClass('scanned');
                } else if (status === 'confirmed') {
                    settled = true;
                    $statusEl.text(I18n.t('im.connectSuccess')).removeClass('error').addClass('scanned');
                    clearInterval(wechatPollTimer);
                    wechatPollTimer = null;
                    setTimeout(function() {
                        closeWechatModal();
                        updateWechatUI();
                        switchToChatMode();
                        var initSess = getOrCreateSession(SESSION_ID);
                        if (!initSess._wechatInited) {
                            initSess._wechatInited = true;
                            appendSystemNotice(initSess, I18n.t('im.wechatConnectedNotice'));
                        }
                    }, 1200);
                } else if (status === 'expired') {
                    settled = true;
                    $statusEl.text(I18n.t('im.qrcodeExpired')).removeClass('scanned').addClass('error');
                    clearInterval(wechatPollTimer);
                    wechatPollTimer = null;
                } else {
                    // 临时错误或未知状态：继续轮询，扫码过程中的API短暂波动不应打断流程
                    if (wechatPollTimer) {
                        $statusEl.text(I18n.t('im.scanProcessing') + '...').removeClass('error scanned');
                    }
                }
            } catch(e) {}
        }, 'json').always(function() {
            inFlight = false;
        });
    }, 2000);
}

function closeWechatModal() {
    if (wechatPollTimer) { clearInterval(wechatPollTimer); wechatPollTimer = null; }
    if (wechatModalOverlay) {
        wechatModalOverlay.remove();
        wechatModalOverlay = null;
    }
}

/* ===== Feishu Channel ===== */
var feishuHeaderBtn = $('#feishuHeaderBtn');
var feishuHeaderLabel = $('#feishuHeaderLabel');
var feishuModalOverlay = null;
var feishuPollTimer = null;

function updateFeishuUI() {
    if (!activeSessionId) return;
    $.get('/web/chat/feishu/status?sessionId=' + encodeURIComponent(activeSessionId), function(resp) {
        try {
            var data = resp.data || {};
            var bound = !!data.bound;
            var elsewhere = !!data.boundElsewhere && !bound;
            feishuHeaderBtn.toggleClass('bound', bound).toggleClass('elsewhere', elsewhere);
            feishuHeaderLabel.text(bound ? I18n.t('im.connected') : '');
            feishuHeaderBtn.attr('title', bound ? I18n.t('im.feishuBoundUnbind')
                : (elsewhere ? I18n.t('im.feishuBoundElsewhere', {workspaceId: data.boundWorkspaceId || ''}) : I18n.t('im.feishuBind')));
        } catch(e) {}
    }, 'json');
}

// Page load: refresh status
updateFeishuUI();

feishuHeaderBtn.on('click', function() {
    if (!activeSessionId) return;
    // If already bound, unbind
    if (feishuHeaderBtn.hasClass('bound')) {
        layer.confirm(I18n.t('im.feishuUnbindConfirm'), { title: I18n.t('im.confirmUnbind'), btn: [I18n.t('im.unbind'), I18n.t('common.cancel')], icon: 3, offset: '120px' }, function(index) {
            layer.close(index);
            $.post('/web/chat/feishu/unbind?sessionId=' + encodeURIComponent(activeSessionId)).always(function() {
                updateFeishuUI();
            });
        });
        return;
    }
    if (feishuHeaderBtn.hasClass('elsewhere')) {
        layer.confirm(I18n.t('im.feishuMigrateConfirm'), { title: I18n.t('im.feishuMigrateTitle'), btn: [I18n.t('common.confirm'), I18n.t('common.cancel')], icon: 3, offset: '120px' }, function(index) {
            layer.close(index);
            showFeishuModal(true);
        });
        return;
    }
    // Not bound: show bind modal
    showFeishuModal(false);
});

function showFeishuModal(migrate) {
    var forceBind = !!migrate;

    feishuModalOverlay = $('<div>').addClass('im-bind-modal-overlay').html(
        '<div class="im-bind-modal" style="min-width:360px">'
        + '<div class="im-bind-modal-title" style="color:#3370ff">' + I18n.t('im.feishuBind') + '</div>'
        + '<div class="im-bind-tabs">'
        + '  <button class="im-bind-tab active" data-tab="qrcode">' + I18n.t('im.scanBind') + '</button>'
        + '  <button class="im-bind-tab" data-tab="credential">' + I18n.t('im.manualInput') + '</button>'
        + '</div>'
        /* === 手动输入 Tab === */
        + '<div class="im-bind-tab-content" id="feishuTabCredential" style="display:none">'
        + '<div class="im-bind-modal-subtitle">' + I18n.t('im.feishuCredentialSubtitle') + '</div>'
        + '<div class="im-bind-input-group">'
        + '  <label class="im-bind-input-label">App ID</label>'
        + '  <input class="im-bind-input" id="feishuAppIdInput" placeholder="' + I18n.t('im.feishuAppIdPlaceholder') + '" />'
        + '</div>'
        + '<div class="im-bind-input-group">'
        + '  <label class="im-bind-input-label">App Secret</label>'
        + '  <input class="im-bind-input" id="feishuAppSecretInput" type="password" placeholder="' + I18n.t('im.feishuAppSecretPlaceholder') + '" />'
        + '</div>'
        + '<div class="im-bind-status" id="feishuBindStatus">&nbsp;</div>'
        + '<button class="im-bind-confirm-btn feishu" id="feishuBindConfirmBtn">' + I18n.t('im.connect') + '</button>'
        + '<div class="im-bind-hint">' + I18n.t('im.feishuBindHint') + '</div>'
        + '</div>'
        /* === 扫码绑定 Tab === */
        + '<div class="im-bind-tab-content" id="feishuTabQrcode">'
        + '<div class="im-bind-modal-subtitle">' + I18n.t('im.feishuScanSubtitle') + '</div>'
        + '<div class="feishu-qr-wrap" id="feishuQrWrap"><span class="feishu-qr-loading">' + I18n.t('im.fetchingQrcode') + '...</span></div>'
        + '<div class="im-bind-status" id="feishuQrStatus">&nbsp;</div>'
        + '<button class="im-bind-confirm-btn feishu" id="feishuQrRefreshBtn" style="display:none">' + I18n.t('im.refreshQrcode') + '</button>'
        + '<div class="im-bind-hint">' + I18n.t('im.feishuChatHint') + '</div>'
        + '</div>'
        + '<button class="im-bind-modal-close" id="feishuModalClose">' + I18n.t('common.cancel') + '</button>'
        + '</div>'
    );
    $('body').append(feishuModalOverlay);

    // Tab切换
    feishuModalOverlay.find('.im-bind-tab').on('click', function() {
        var tab = $(this).data('tab');
        feishuModalOverlay.find('.im-bind-tab').removeClass('active');
        $(this).addClass('active');
        feishuModalOverlay.find('.im-bind-tab-content').hide();
        $('#feishuTab' + tab.charAt(0).toUpperCase() + tab.slice(1)).show();
        if (tab === 'qrcode') {
            startFeishuQrBinding();
        }
    });

    $('#feishuModalClose').on('click', closeFeishuModal);
    feishuModalOverlay.on('click', function(e) {
        if ($(e.target).is(feishuModalOverlay)) closeFeishuModal();
    });

    // 默认扫码 tab，自动获取二维码
    startFeishuQrBinding();

    /* ---- 手动输入 Tab 逻辑 ---- */
    var $appIdInput = $('#feishuAppIdInput');
    var $appSecretInput = $('#feishuAppSecretInput');
    var $statusEl = $('#feishuBindStatus');
    var $confirmBtn = $('#feishuBindConfirmBtn');

    $appIdInput.focus();

    $confirmBtn.on('click', function() {
        var appId = $appIdInput.val().trim();
        var appSecret = $appSecretInput.val().trim();
        if (!appId) {
            $statusEl.text(I18n.t('im.inputAppId')).addClass('error');
            return;
        }
        if (!appSecret) {
            $statusEl.text(I18n.t('im.inputAppSecret')).addClass('error');
            return;
        }
        $statusEl.text(I18n.t('im.startingWsConnection') + '...').removeClass('error scanned');
        $confirmBtn.prop('disabled', true);
        $appIdInput.prop('disabled', true);
        $appSecretInput.prop('disabled', true);

        function submitFeishuBind(force) {
            var params = 'sessionId=' + encodeURIComponent(activeSessionId)
                + '&appId=' + encodeURIComponent(appId)
                + '&appSecret=' + encodeURIComponent(appSecret)
                + (force ? '&force=true' : '');
            $.ajax({ url: '/web/chat/feishu/bind?' + params, method: 'POST', dataType: 'json' })
                .done(function(resp) {
                    if (resp.code === 200) {
                        $statusEl.text(I18n.t('im.feishuConnectSuccessHint') + '...').removeClass('error');
                        $confirmBtn.hide();
                        startFeishuPoll();
                    } else if (!force && (resp.code === 409 || String(resp.message || '').indexOf('FEISHU_BIND_CONFLICT') >= 0)) {
                        layer.confirm(I18n.t('im.feishuConflictConfirm'), { title: I18n.t('im.feishuMigrateTitle'), btn: [I18n.t('common.confirm'), I18n.t('common.cancel')], icon: 3, offset: '120px' }, function(index) {
                            layer.close(index);
                            submitFeishuBind(true);
                        });
                        $confirmBtn.prop('disabled', false); $appIdInput.prop('disabled', false); $appSecretInput.prop('disabled', false);
                    } else {
                        $statusEl.text(resp.message || I18n.t('im.connectFailed')).addClass('error');
                        $confirmBtn.prop('disabled', false); $appIdInput.prop('disabled', false); $appSecretInput.prop('disabled', false);
                    }
                }).fail(function(jqXhr) {
                    $statusEl.text(jqXhr.status ? I18n.t('im.requestFailed', {status: jqXhr.status}) : I18n.t('im.connectFailed')).addClass('error');
                    $confirmBtn.prop('disabled', false); $appIdInput.prop('disabled', false); $appSecretInput.prop('disabled', false);
                });
        }

        submitFeishuBind(forceBind);
    });

    // Enter key to confirm
    $appIdInput.add($appSecretInput).on('keydown', function(e) {
        if (e.key === 'Enter' && !isInputComposing(e)) {
            e.preventDefault();
            $confirmBtn.click();
        }
    });

    /* ---- 手动输入绑定轮询逻辑 ---- */
    function startFeishuPoll() {
        if (feishuPollTimer) clearInterval(feishuPollTimer);
        var dotCount = 0;
        feishuPollTimer = setInterval(function() {
            dotCount = (dotCount + 1) % 4;
            var dots = '.'.repeat(dotCount);
            $statusEl.text(I18n.t('im.waitingFeishuMsg') + dots);

            $.get('/web/chat/feishu/status?sessionId=' + encodeURIComponent(activeSessionId), function(resp) {
                try {
                    var data = resp.data || {};
                    if (data.bound) {
                        clearInterval(feishuPollTimer);
                        feishuPollTimer = null;
                        $statusEl.text(I18n.t('im.bindSuccess')).removeClass('error').addClass('scanned');
                        setTimeout(function() {
                            closeFeishuModal();
                            updateFeishuUI();
                            switchToChatMode();
                            notifyFeishuConnected();
                        }, 1000);
                    }
                } catch(e) {}
            }, 'json');
        }, 2000);
    }

    /* ---- 扫码绑定 Tab 逻辑 ---- */
    function startFeishuQrBinding() {
        var $qrWrap = $('#feishuQrWrap');
        var $qrStatus = $('#feishuQrStatus');
        var $refreshBtn = $('#feishuQrRefreshBtn');

        $qrStatus.text('').removeClass('error scanned');
        $refreshBtn.hide();

        $.ajax({
            url: '/web/chat/feishu/qrcode?sessionId=' + encodeURIComponent(activeSessionId),
            method: 'POST',
            dataType: 'json'
        }).done(function(resp) {
            if (resp.code !== 200 || !resp.data) {
                var errMsg = resp.message || I18n.t('im.qrcodeFailed');
                $qrWrap.html('<span style="font-size:13px;color:#666">' + escapeHtml(errMsg) + '</span>');
                $qrStatus.text(errMsg).addClass('error');
                $refreshBtn.show();
                return;
            }
            var qrUrl = resp.data.qrUrl;
            if (qrUrl) {
                // 先给出扫码提示，失败回调再覆盖，避免同步失败时提示被反向覆盖
                $qrStatus.text(I18n.t('im.feishuScanQr')).removeClass('error scanned');
                renderQrcodeInto($qrWrap, qrUrl, function(reason) {
                    if (reason === 'lib') {
                        $qrStatus.text(I18n.t('im.qrcodeLibFailed')).addClass('error');
                    }
                });
            }
            // 开始轮询扫码状态
            startFeishuQrPoll();
        }).fail(function(jqXhr) {
            $qrWrap.html('<span style="font-size:13px;color:#666">' + I18n.t('im.networkFailed') + '</span>');
            $qrStatus.text(I18n.t('im.networkFailed')).addClass('error');
            $refreshBtn.show();
        });
    }

    function startFeishuQrPoll(force) {
        if (feishuPollTimer) clearInterval(feishuPollTimer);
        var dotCount = 0;
        feishuPollTimer = setInterval(function() {
            $.get('/web/chat/feishu/qrcode/status?sessionId=' + encodeURIComponent(activeSessionId) + (force ? '&force=true' : ''), function(resp) {
                try {
                    var data = resp.data || {};
                    var $qrStatus = $('#feishuQrStatus');
                    if (!$qrStatus.length) return;

                    var status = data.status;
                    if (status === 'waiting') {
                        dotCount = (dotCount + 1) % 4;
                        var dots = '.'.repeat(dotCount);
                        $qrStatus.text(I18n.t('im.waitingScan') + dots).removeClass('error scanned');
                    } else if (status === 'success') {
                        $qrStatus.text(I18n.t('im.bindSuccess')).removeClass('error').addClass('scanned');
                        clearInterval(feishuPollTimer);
                        feishuPollTimer = null;
                        setTimeout(function() {
                            closeFeishuModal();
                            updateFeishuUI();
                            switchToChatMode();
                            notifyFeishuConnected();
                        }, 1200);
                    } else if (status === 'conflict') {
                        clearInterval(feishuPollTimer);
                        feishuPollTimer = null;
                        layer.confirm(I18n.t('im.feishuConflictConfirm'), { title: I18n.t('im.feishuMigrateTitle'), btn: [I18n.t('common.confirm'), I18n.t('common.cancel')], icon: 3, offset: '120px' }, function(index) {
                            layer.close(index);
                            startFeishuQrPoll(true);
                        });
                    } else if (status === 'failed') {
                        $qrStatus.text(data.message || I18n.t('im.bindFailed')).addClass('error');
                        clearInterval(feishuPollTimer);
                        feishuPollTimer = null;
                        $('#feishuQrRefreshBtn').show();
                    } else if (status === 'error') {
                        $qrStatus.text(data.message || I18n.t('im.queryStatusFailed')).addClass('error');
                        clearInterval(feishuPollTimer);
                        feishuPollTimer = null;
                        $('#feishuQrRefreshBtn').show();
                    }
                } catch(e) {}
            }, 'json').fail(function(jqXhr) {
                // 4xx 说明请求本身不合法（如可选参数缺失），重试无意义：立即停轮询并提示，
                // 避免接口报错时静默空转、把问题掩盖掉。
                if (jqXhr && jqXhr.status >= 400 && jqXhr.status < 500) {
                    clearInterval(feishuPollTimer);
                    feishuPollTimer = null;
                    $('#feishuQrStatus').text(I18n.t('im.queryStatusFailed')).addClass('error');
                    $('#feishuQrRefreshBtn').show();
                }
            });
        }, 2000);
    }

    // 刷新二维码
    $('#feishuQrRefreshBtn').on('click', function() {
        if (feishuPollTimer) {
            clearInterval(feishuPollTimer);
            feishuPollTimer = null;
        }
        startFeishuQrBinding();
    });
}

function closeFeishuModal() {
    if (feishuPollTimer) {
        clearInterval(feishuPollTimer);
        feishuPollTimer = null;
    }
    if (feishuModalOverlay) {
        feishuModalOverlay.remove();
        feishuModalOverlay = null;
    }
}

// 飞书连接成功后，在会话中追加一次系统提示（与微信一致，只提示一次）
function notifyFeishuConnected() {
    var initSess = getOrCreateSession(SESSION_ID);
    if (!initSess._feishuInited) {
        initSess._feishuInited = true;
        appendSystemNotice(initSess, I18n.t('im.feishuConnectedNotice'));
    }
}

/* ===== DingTalk Channel ===== */
var dingtalkHeaderBtn = $('#dingtalkHeaderBtn');
var dingtalkHeaderLabel = $('#dingtalkHeaderLabel');
var dingtalkModalOverlay = null;
var dingtalkPollTimer = null;
var dingtalkStatusTimer = null;
var dingtalkBindCheckTimer = null;

function updateDingTalkUI() {
    if (!activeSessionId) return;
    $.get('/web/chat/dingtalk/status?sessionId=' + encodeURIComponent(activeSessionId), function(resp) {
        try {
            var data = resp.data || {};
            var bound = !!data.bound;
            var pending = !!data.pending;
            if (bound && !pending) {
                // 完全绑定（用户已在钉上发过消息）
                dingtalkHeaderBtn.toggleClass('bound', true).removeClass('pending elsewhere');
                dingtalkHeaderLabel.text(I18n.t('im.connected'));
                dingtalkHeaderBtn.attr('title', I18n.t('im.dingtalkBoundUnbind'));
            } else if (!bound && !!data.boundElsewhere) {
                // 已绑定到其它工作区会话（第三态）
                dingtalkHeaderBtn.removeClass('bound pending').addClass('elsewhere');
                dingtalkHeaderLabel.text('');
                dingtalkHeaderBtn.attr('title', I18n.t('im.boundElsewhereTitle', {workspaceId: data.boundWorkspaceId || ''}));
            } else if (bound && pending) {
                // 半绑定（扫码成功，等待用户发第一条消息）
                dingtalkHeaderBtn.toggleClass('pending', true).removeClass('bound elsewhere');
                dingtalkHeaderLabel.text(I18n.t('im.connecting') + '...');
                dingtalkHeaderBtn.attr('title', I18n.t('im.dingtalkWaitingMsg'));
            } else {
                dingtalkHeaderBtn.removeClass('bound pending elsewhere');
                dingtalkHeaderLabel.text('');
                dingtalkHeaderBtn.attr('title', I18n.t('im.dingtalkBind'));
            }
        } catch(e) {}
    }, 'json');
}

/**
 * 后台轮询钉钉绑定状态。
 * 扫码绑定成功后，等待用户给钉钉机器人发消息完成真正绑定，
 * 一旦检测到 bound=true 自动更新按钮为"已连接"（无需刷新页面）。
 */
function startDingtalkStatusPoll() {
    if (dingtalkStatusTimer) return;
    dingtalkStatusTimer = setInterval(function() {
        if (!activeSessionId) {
            clearInterval(dingtalkStatusTimer);
            dingtalkStatusTimer = null;
            return;
        }
        $.get('/web/chat/dingtalk/status?sessionId=' + encodeURIComponent(activeSessionId), function(resp) {
            try {
                var data = resp.data || {};
                // 只在完全绑定（pending=false）时才停止轮询
                if (data.bound && !data.pending) {
                    clearInterval(dingtalkStatusTimer);
                    dingtalkStatusTimer = null;
                    dingtalkHeaderBtn.toggleClass('bound', true).removeClass('pending');
                    dingtalkHeaderLabel.text(I18n.t('im.connected'));
                    dingtalkHeaderBtn.attr('title', I18n.t('im.dingtalkBoundUnbind'));
                }
            } catch(e) {}
        }, 'json');
    }, 3000);
}

// Page load: refresh status
updateDingTalkUI();

dingtalkHeaderBtn.on('click', function() {
    if (!activeSessionId) return;
    // If already bound, unbind
    if (dingtalkHeaderBtn.hasClass('bound')) {
        layer.confirm(I18n.t('im.dingtalkUnbindConfirm'), { title: I18n.t('im.confirmUnbind'), btn: [I18n.t('im.unbind'), I18n.t('common.cancel')], icon: 3, offset: '120px' }, function(index) {
            layer.close(index);
            $.post('/web/chat/dingtalk/unbind?sessionId=' + encodeURIComponent(activeSessionId)).always(function() {
                updateDingTalkUI();
            });
        });
        return;
    }
    // Not bound: show bind modal
    showDingTalkModal();
});

function showDingTalkModal() {
    if (dingtalkModalOverlay) return;

    dingtalkModalOverlay = $('<div>').addClass('im-bind-modal-overlay').html(
        '<div class="im-bind-modal" style="min-width:360px">'
        + '<div class="im-bind-modal-title" style="color:#0089FF">' + I18n.t('im.dingtalkBind') + '</div>'
        + '<div class="im-bind-tabs">'
        + '  <button class="im-bind-tab active" data-tab="qrcode">' + I18n.t('im.scanBind') + '</button>'
        + '  <button class="im-bind-tab" data-tab="credential">' + I18n.t('im.manualInput') + '</button>'
        + '</div>'
        /* === 手动输入 Tab === */
        + '<div class="im-bind-tab-content" id="dingtalkTabCredential" style="display:none">'
        + '<div class="im-bind-modal-subtitle">' + I18n.t('im.dingtalkCredentialSubtitle') + '</div>'
        + '<div class="im-bind-input-group">'
        + '  <label class="im-bind-input-label">' + I18n.t('im.appKeyLabel') + '</label>'
        + '  <input class="im-bind-input" id="dingtalkAppKeyInput" placeholder="' + I18n.t('im.dingtalkAppKeyPlaceholder') + '" />'
        + '</div>'
        + '<div class="im-bind-input-group">'
        + '  <label class="im-bind-input-label">' + I18n.t('im.appSecretLabel') + '</label>'
        + '  <input class="im-bind-input" id="dingtalkAppSecretInput" type="password" placeholder="' + I18n.t('im.dingtalkAppSecretPlaceholder') + '" />'
        + '</div>'
        + '<div class="im-bind-status" id="dingtalkBindStatus">&nbsp;</div>'
        + '<button class="im-bind-confirm-btn dingtalk" id="dingtalkBindConfirmBtn">' + I18n.t('im.connect') + '</button>'
        + '<div class="im-bind-hint">' + I18n.t('im.dingtalkBindHint') + '</div>'
        + '</div>'
        /* === 扫码绑定 Tab === */
        + '<div class="im-bind-tab-content" id="dingtalkTabQrcode">'
        + '<div class="im-bind-modal-subtitle">' + I18n.t('im.dingtalkScanSubtitle') + '</div>'
        + '<div class="feishu-qr-wrap" id="dingtalkQrWrap"><span class="feishu-qr-loading">' + I18n.t('im.fetchingQrcode') + '...</span></div>'
        + '<div class="im-bind-status" id="dingtalkQrStatus">&nbsp;</div>'
        + '<button class="im-bind-confirm-btn dingtalk" id="dingtalkQrRefreshBtn" style="display:none">' + I18n.t('im.refreshQrcode') + '</button>'
        + '<div class="im-bind-hint">' + I18n.t('im.dingtalkChatHint') + '</div>'
        + '</div>'
        + '<button class="im-bind-modal-close" id="dingtalkModalClose">' + I18n.t('common.cancel') + '</button>'
        + '</div>'
    );
    $('body').append(dingtalkModalOverlay);

    // Tab切换
    dingtalkModalOverlay.find('.im-bind-tab').on('click', function() {
        var tab = $(this).data('tab');
        dingtalkModalOverlay.find('.im-bind-tab').removeClass('active');
        $(this).addClass('active');
        dingtalkModalOverlay.find('.im-bind-tab-content').hide();
        $('#dingtalkTab' + tab.charAt(0).toUpperCase() + tab.slice(1)).show();
        if (tab === 'qrcode') {
            startDingtalkQrBinding();
        }
    });

    $('#dingtalkModalClose').on('click', closeDingTalkModal);
    dingtalkModalOverlay.on('click', function(e) {
        if ($(e.target).is(dingtalkModalOverlay)) closeDingTalkModal();
    });

    // 默认扫码 tab，自动获取二维码
    startDingtalkQrBinding();

    /* ---- 手动输入 Tab 逻辑 ---- */
    var $appKeyInput = $('#dingtalkAppKeyInput');
    var $appSecretInput = $('#dingtalkAppSecretInput');
    var $statusEl = $('#dingtalkBindStatus');
    var $confirmBtn = $('#dingtalkBindConfirmBtn');

    $appKeyInput.focus();

    $confirmBtn.on('click', function() {
        var appKey = $appKeyInput.val().trim();
        var appSecret = $appSecretInput.val().trim();
        if (!appKey) {
            $statusEl.text(I18n.t('im.inputAppKey')).addClass('error');
            return;
        }
        if (!appSecret) {
            $statusEl.text(I18n.t('im.inputAppSecret')).addClass('error');
            return;
        }
        $statusEl.text(I18n.t('im.startingStreamConnection') + '...').removeClass('error scanned');
        $confirmBtn.prop('disabled', true);
        $appKeyInput.prop('disabled', true);
        $appSecretInput.prop('disabled', true);

        var params = 'sessionId=' + encodeURIComponent(activeSessionId)
            + '&appKey=' + encodeURIComponent(appKey)
            + '&appSecret=' + encodeURIComponent(appSecret);

        $.ajax({
            url: '/web/chat/dingtalk/bind?' + params,
            method: 'POST',
            dataType: 'json'
        }).done(function(resp) {
            if (resp.code === 200) {
                // Stream 启动成功，进入等待钉钉消息状态
                $statusEl.text(I18n.t('im.dingtalkConnectSuccessHint') + '...').removeClass('error');
                $confirmBtn.hide();
                // 开始轮询绑定状态
                startDingTalkPoll();
            } else {
                $statusEl.text(resp.message || I18n.t('im.connectFailed')).addClass('error');
                $confirmBtn.prop('disabled', false);
                $appKeyInput.prop('disabled', false);
                $appSecretInput.prop('disabled', false);
            }
        }).fail(function(jqXhr) {
            if (jqXhr.status) {
                $statusEl.text(I18n.t('im.requestFailed', {status: jqXhr.status})).addClass('error');
            } else {
                $statusEl.text(I18n.t('im.connectFailed')).addClass('error');
            }
            $confirmBtn.prop('disabled', false);
            $appKeyInput.prop('disabled', false);
            $appSecretInput.prop('disabled', false);
        });
    });

    function startDingTalkPoll() {
        if (dingtalkPollTimer) clearInterval(dingtalkPollTimer);
        var dotCount = 0;
        dingtalkPollTimer = setInterval(function() {
            dotCount = (dotCount + 1) % 4;
            var dots = '.'.repeat(dotCount);
            $statusEl.text(I18n.t('im.waitingDingtalkMsg') + dots);

            $.get('/web/chat/dingtalk/status?sessionId=' + encodeURIComponent(activeSessionId), function(resp) {
                try {
                    var data = resp.data || {};
                    if (data.bound) {
                        // 绑定成功！
                        clearInterval(dingtalkPollTimer);
                        dingtalkPollTimer = null;
                        $statusEl.text(I18n.t('im.bindSuccess')).removeClass('error').addClass('scanned');
                        setTimeout(function() {
                            closeDingTalkModal();
                            updateDingTalkUI();
                            switchToChatMode();
                            notifyDingtalkConnected();
                        }, 1000);
                    }
                } catch(e) {}
            }, 'json');
        }, 2000);
    }

    // Enter key to confirm
    $appKeyInput.add($appSecretInput).on('keydown', function(e) {
        if (e.key === 'Enter' && !isInputComposing(e)) {
            e.preventDefault();
            $confirmBtn.click();
        }
    });

    /* ---- 扫码绑定 Tab 逻辑 ---- */
    function startDingtalkQrBinding() {
        var $qrWrap = $('#dingtalkQrWrap');
        var $qrStatus = $('#dingtalkQrStatus');
        var $refreshBtn = $('#dingtalkQrRefreshBtn');

        // 防止已在轮询中再次触发
        if ($qrWrap.find('canvas').length > 0) return;

        $qrStatus.text('').removeClass('error scanned');
        $refreshBtn.hide();

        $.ajax({
            url: '/web/chat/dingtalk/qrcode?sessionId=' + encodeURIComponent(activeSessionId),
            method: 'POST',
            dataType: 'json'
        }).done(function(resp) {
            if (resp.code !== 200 || !resp.data) {
                var errMsg = resp.message || I18n.t('im.qrcodeFailed');
                $qrWrap.html('<span style="font-size:13px;color:#666">' + escapeHtml(errMsg) + '</span>');
                $qrStatus.text(errMsg).addClass('error');
                $refreshBtn.show();
                return;
            }
            var qrUrl = resp.data.qrUrl;
            if (qrUrl) {
                // 先给出扫码提示，失败回调再覆盖，避免同步失败时提示被反向覆盖
                $qrStatus.text(I18n.t('im.dingtalkScanQr')).removeClass('error scanned');
                renderQrcodeInto($qrWrap, qrUrl, function(reason) {
                    if (reason === 'lib') {
                        $qrStatus.text(I18n.t('im.qrcodeLibFailed')).addClass('error');
                    }
                });
            }
            // 开始轮询扫码状态
            startDingtalkQrPoll();
        }).fail(function(jqXhr) {
            $qrWrap.html('<span style="font-size:13px;color:#666">' + I18n.t('im.networkFailed') + '</span>');
            $qrStatus.text(I18n.t('im.networkFailed')).addClass('error');
            $refreshBtn.show();
        });
    }

    function startDingtalkQrPoll() {
        if (dingtalkPollTimer) clearInterval(dingtalkPollTimer);
        var dotCount = 0;
        dingtalkPollTimer = setInterval(function() {
            $.get('/web/chat/dingtalk/qrcode/status?sessionId=' + encodeURIComponent(activeSessionId), function(resp) {
                try {
                    var data = resp.data || {};
                    var $qrStatus = $('#dingtalkQrStatus');
                    if (!$qrStatus.length) return;

                    var status = data.status;
                    if (status === 'waiting') {
                        dotCount = (dotCount + 1) % 4;
                        var dots = '.'.repeat(dotCount);
                        $qrStatus.text(I18n.t('im.waitingScan') + dots).removeClass('error scanned');
                    } else if (status === 'success') {
                        clearInterval(dingtalkPollTimer);
                        dingtalkPollTimer = null;
                        $qrStatus.text(I18n.t('im.dingtalkScanSuccess')).removeClass('error').addClass('scanned');
                        $('#dingtalkQrRefreshBtn').hide();
                        // 遮罩层变透明、不阻断页面交互，弹窗保持可见等待真正绑定
                        dingtalkModalOverlay.css({ pointerEvents: 'none', background: 'transparent' });
                        dingtalkModalOverlay.find('.im-bind-modal').css('pointerEvents', 'auto');
                        // 开始轮询真正绑定状态
                        dingtalkBindCheckTimer = setInterval(function() {
                            $.get('/web/chat/dingtalk/status?sessionId=' + encodeURIComponent(activeSessionId), function(resp) {
                                try {
                                    var data = resp.data || {};
                                    // bound=true + pending=false 表示用户已在钉钉上发消息完成了绑定
                                    if (data.bound && !data.pending) {
                                        clearInterval(dingtalkBindCheckTimer);
                                        dingtalkBindCheckTimer = null;
                                        $qrStatus.text(I18n.t('im.bindSuccess')).removeClass('error').addClass('scanned');
                                        setTimeout(function() {
                                            closeDingTalkModal();
                                            updateDingTalkUI();
                                            switchToChatMode();
                                            startDingtalkStatusPoll();
                                            notifyDingtalkConnected();
                                        }, 800);
                                    }
                                } catch(e) {}
                            }, 'json');
                        }, 2000);
                    } else if (status === 'failed') {
                        $qrStatus.text(data.message || I18n.t('im.bindFailed')).addClass('error');
                        clearInterval(dingtalkPollTimer);
                        dingtalkPollTimer = null;
                        $('#dingtalkQrRefreshBtn').show();
                    } else if (status === 'error') {
                        $qrStatus.text(data.message || I18n.t('im.queryStatusFailed')).addClass('error');
                        clearInterval(dingtalkPollTimer);
                        dingtalkPollTimer = null;
                        $('#dingtalkQrRefreshBtn').show();
                    }
                } catch(e) {}
            }, 'json');
        }, 2000);
    }

    // 刷新二维码
    $('#dingtalkQrRefreshBtn').on('click', function() {
        if (dingtalkPollTimer) {
            clearInterval(dingtalkPollTimer);
            dingtalkPollTimer = null;
        }
        startDingtalkQrBinding();
    });
}

function closeDingTalkModal() {
    if (dingtalkPollTimer) {
        clearInterval(dingtalkPollTimer);
        dingtalkPollTimer = null;
    }
    if (dingtalkBindCheckTimer) {
        clearInterval(dingtalkBindCheckTimer);
        dingtalkBindCheckTimer = null;
    }
    if (dingtalkModalOverlay) {
        dingtalkModalOverlay.remove();
        dingtalkModalOverlay = null;
    }
}

// 钉钉连接成功后，在会话中追加一次系统提示（与微信一致，只提示一次）
function notifyDingtalkConnected() {
    var initSess = getOrCreateSession(SESSION_ID);
    if (!initSess._dingtalkInited) {
        initSess._dingtalkInited = true;
        appendSystemNotice(initSess, I18n.t('im.dingtalkConnectedNotice'));
    }
}

/* ===== 初始化：注册回调 + 激活默认会话 ===== */
onFinishStream = finishStream;
setActiveSession(SESSION_ID);
