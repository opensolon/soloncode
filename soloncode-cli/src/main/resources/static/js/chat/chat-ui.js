/* Chat UI: attachments, chat/welcome view, voice input and sidebar interaction. */
/* Dependencies: chat/chat-runtime.js; rich-content and appearance modules are core/*.js. */

/* ===== Attachment Helpers ===== */
var newChatAttachmentsWrap = $('#newChatAttachmentsWrap');
var chatAttachmentsWrap = $('#chatAttachmentsWrap');

function handlePaste(e) {
    var clipboard = e.clipboardData || e.originalEvent.clipboardData;
    if (!clipboard) return;

    var items = clipboard.items;
    for (var i = 0; i < items.length; i++) {
        if (items[i].type.indexOf('image') !== -1) {
            e.preventDefault();
            var file = items[i].getAsFile();
            processSelectedFile(file, 'image');
            return;
        }
    }

    // Handle HTML paste: convert to text preserving formatting
    var htmlData = clipboard.getData('text/html');
    if (htmlData) {
        e.preventDefault();
        var text = clipboard.getData('text/plain') || '';
        // If plain text has content, use it directly (preserves newlines/indentation)
        // textarea.value = text already preserves formatting
        var textarea = e.target;
        var start = textarea.selectionStart;
        var end = textarea.selectionEnd;
        var before = textarea.value.substring(0, start);
        var after = textarea.value.substring(end);
        textarea.value = before + text + after;
        textarea.selectionStart = textarea.selectionEnd = start + text.length;
        autoResize(textarea);
        // Trigger input event for command completion
        $(textarea).trigger('input');
    }
}

function getAttachmentsWrap() {
    return inChatMode ? chatAttachmentsWrap : newChatAttachmentsWrap;
}

function renderAttachments() {
    // 两套输入视图展示同一个活动会话草稿，但不会与其它会话共享
    renderAttachmentsWrap(newChatAttachmentsWrap);
    renderAttachmentsWrap(chatAttachmentsWrap);
}

function renderAttachmentsWrap(wrap) {
    var draftFiles = getActiveDraftFiles();
    wrap.html('');
    if (draftFiles.length === 0) {
        wrap.removeClass('has-items');
        return;
    }
    wrap.addClass('has-items');
    for (var i = 0; i < draftFiles.length; i++) {
        var item = draftFiles[i];
        var el = document.createElement('div');
        el.className = 'attachment-item';
        var typeTag = '<span class="attachment-type-tag ' + (item.attachmentsType || 'file') + '">' + (item.attachmentsType === 'image' ? I18n.t('attach.typeMultimodal') : I18n.t('attach.typeFile')) + '</span>';
        if (item.type === 'image' && item.dataUrl) {
            $(el).html('<img src="' + item.dataUrl + '"/>'
                + typeTag
                + '<button class="attachment-item-remove" data-idx="' + i + '">&times;</button>');
        } else {
            $(el).html('<div class="attachment-item-file">'
                + '<span class="file-icon">📎</span>'
                + '<span class="file-name">' + escapeHtml(item.name) + '</span>'
                + '</div>'
                + typeTag
                + '<button class="attachment-item-remove" data-idx="' + i + '">&times;</button>');
        }
        wrap.append(el);
    }
}

function clearAttachmentPreview(sess) {
    var target = sess || getActiveSessionDraft();
    if (!target) return;
    // 发送、排队或 /clear 后，迟到的 FileReader 不得修改已消费附件
    target.draftGeneration++;
    target.draftFiles = [];
    if (target.sessionId === activeSessionId) renderAttachments();
}

function removeAttachment(idx) {
    var draftFiles = getActiveDraftFiles();
    draftFiles.splice(idx, 1);
    renderAttachments();
}

function draftAttachmentCount(sess) {
    // 图片在 FileReader 开始前即加入草稿，既预占名额，也可立即随消息发送
    return sess ? sess.draftFiles.length : 0;
}

function appendDraftFile(target, item) {
    // 同 ID 会话删除后可能被推送重建，必须同时校验原 SessionState 对象身份
    if (!target || sessionMap[target.sessionId] !== target || target.draftFiles.length >= MAX_ATTACHMENTS) return false;
    target.draftFiles.push(item);
    target.draftFiles.sort(function(a, b) { return (a._draftOrder || 0) - (b._draftOrder || 0); });
    if (target.sessionId === activeSessionId) renderAttachments();
    return true;
}

function finishDraftFileRead(target, generation, item, dataUrl) {
    if (!target || sessionMap[target.sessionId] !== target || target.draftGeneration !== generation) return;
    if (target.draftFiles.indexOf(item) < 0) return;
    item.dataUrl = dataUrl;
    if (target.sessionId === activeSessionId) renderAttachments();
}

function processSelectedFile(file, attachmentsType, targetSessionId) {
    if (!file) return;
    var sessionId = targetSessionId || activeSessionId || SESSION_ID;
    var target = sessionMap[sessionId] || getOrCreateSession(sessionId);
    if (draftAttachmentCount(target) >= MAX_ATTACHMENTS) return;
    var order = ++target.draftFileSeq;

    if (attachmentsType === 'image' || file.type.indexOf('image') !== -1) {
        var generation = target.draftGeneration;
        var item = {
            type: 'image', name: file.name, size: file.size, file: file,
            dataUrl: null, attachmentsType: attachmentsType === 'image' ? 'image' : 'file',
            _draftOrder: order
        };
        // 先加入草稿再异步生成预览，避免用户立即发送时漏掉刚选择的图片
        if (!appendDraftFile(target, item)) return;
        var reader = new FileReader();
        reader.onload = function(evt) {
            finishDraftFileRead(target, generation, item, evt.target.result);
        };
        reader.readAsDataURL(file);
    } else {
        appendDraftFile(target, { type: 'file', name: file.name, size: file.size, file: file, attachmentsType: 'file', _draftOrder: order });
    }
}

function processSelectedFiles(fileList, attachmentsType) {
    var sessionId = activeSessionId || SESSION_ID;
    for (var i = 0; i < fileList.length; i++) {
        var target = sessionMap[sessionId];
        if (!target || draftAttachmentCount(target) >= MAX_ATTACHMENTS) break;
        processSelectedFile(fileList[i], attachmentsType, sessionId);
    }
}

$(newChatInput).on('paste', handlePaste);
$(chatInput).on('paste', handlePaste);

/* ===== Drag & Drop File Upload ===== */
(function() {
    var newChatDropZone = $('#newChatDropZone');
    var chatDropZone = $('#chatDropZone');
    var newChatDropOverlay = $('#newChatDropOverlay');
    var chatDropOverlay = $('#chatDropOverlay');

    // Counter to track nested enter/leave events (child elements fire their own events)
    var newChatDragCounter = 0;
    var chatDragCounter = 0;

    function showOverlay(overlay) {
        overlay.addClass('active');
    }

    function hideOverlay(overlay) {
        overlay.removeClass('active');
    }

    function handleDrop(e, overlay, counterReset) {
        e.preventDefault();
        e.stopPropagation();
        counterReset.val = 0;
        hideOverlay(overlay);

        var dt = e.dataTransfer || (e.originalEvent && e.originalEvent.dataTransfer);
        var files = dt && dt.files;
        if (!files || files.length === 0) return;

        if (draftAttachmentCount(getActiveSessionDraft()) >= MAX_ATTACHMENTS) {
            showToast((window.I18n ? window.I18n.t('toast.attachLimit', { max: MAX_ATTACHMENTS }) : ('\u9644\u4ef6\u6570\u91cf\u5df2\u8fbe\u4e0a\u9650\uff08' + MAX_ATTACHMENTS + '\u4e2a\uff09')), 'error');
            return;
        }

        // Separate files into images and non-images for proper processing
        for (var i = 0; i < files.length; i++) {
            if (draftAttachmentCount(getActiveSessionDraft()) >= MAX_ATTACHMENTS) {
            showToast((window.I18n ? window.I18n.t('toast.attachLimitPartial', { max: MAX_ATTACHMENTS }) : ('\u90e8\u5206\u6587\u4ef6\u672a\u6dfb\u52a0\uff0c\u9644\u4ef6\u6570\u91cf\u5df2\u8fbe\u4e0a\u9650\uff08' + MAX_ATTACHMENTS + '\u4e2a\uff09')), 'error');
                break;
            }
            var file = files[i];
            var isImage = file.type.indexOf('image/') === 0;
            processSelectedFile(file, isImage ? 'image' : 'file');
        }
    }

    function bindDropZone(zone, overlay, counter) {
        // Prevent default browser behavior (opening the file)
        zone.on('dragenter', function(e) {
            e.preventDefault();
            e.stopPropagation();
            counter.val++;
            showOverlay(overlay);
        });

        zone.on('dragover', function(e) {
            e.preventDefault();
            e.stopPropagation();
            // Keep overlay visible during drag over
        });

        zone.on('dragleave', function(e) {
            e.preventDefault();
            e.stopPropagation();
            counter.val--;
            if (counter.val <= 0) {
                counter.val = 0;
                hideOverlay(overlay);
            }
        });

        zone.on('drop', function(e) {
            handleDrop(e, overlay, counter);
        });
    }

    bindDropZone(newChatDropZone, newChatDropOverlay, { val: newChatDragCounter });
    bindDropZone(chatDropZone, chatDropOverlay, { val: chatDragCounter });
})();

// Attachment remove buttons - use event delegation on both wraps
newChatAttachmentsWrap.on('click', function(e) {
    var btn = e.target.closest('.attachment-item-remove');
    if (btn) removeAttachment(parseInt(btn.getAttribute('data-idx')));
});
chatAttachmentsWrap.on('click', function(e) {
    var btn = e.target.closest('.attachment-item-remove');
    if (btn) removeAttachment(parseInt(btn.getAttribute('data-idx')));
});

// Attach button handlers
$('#newChatAttachBtn').on('click', function(e) {
    e.stopPropagation();
    $('#newChatAttachInput')[0].click();
});
$('#chatAttachBtn').on('click', function(e) {
    e.stopPropagation();
    $('#chatAttachInput')[0].click();
});
$('#newChatAttachInput').on('change', function(e) {
    if (e.target.files && e.target.files.length > 0) processSelectedFiles(e.target.files, 'file');
    e.target.value = '';
});
$('#chatAttachInput').on('change', function(e) {
    if (e.target.files && e.target.files.length > 0) processSelectedFiles(e.target.files, 'file');
    e.target.value = '';
});

// Image button handlers
$('#newChatImageBtn').on('click', function(e) {
    e.stopPropagation();
    $('#newChatImageInput')[0].click();
});
$('#chatImageBtn').on('click', function(e) {
    e.stopPropagation();
    $('#chatImageInput')[0].click();
});
$('#newChatImageInput').on('change', function(e) {
    if (e.target.files && e.target.files.length > 0) processSelectedFiles(e.target.files, 'image');
    e.target.value = '';
});
$('#chatImageInput').on('change', function(e) {
    if (e.target.files && e.target.files.length > 0) processSelectedFiles(e.target.files, 'image');
    e.target.value = '';
});

/* ===== Marked ===== */
function switchToChatMode() {
    if (inChatMode) return;
    syncActiveSessionDraft(newChatInput);
    inChatMode = true;
    restoreSessionDraft(getActiveSessionDraft());
    $(newChatView).hide();
    $(chatView).addClass('active');
    chatInput.focus();
    // 欢迎页 → 聊天页后布局/clientHeight 可能晚几帧才稳定，双 rAF + 多次短延时强制贴底
    if (typeof scrollToBottom === 'function') {
        requestAnimationFrame(function() {
            scrollToBottom(true);
            requestAnimationFrame(function() {
                scrollToBottom(true);
            });
        });
        setTimeout(function() {
            if (typeof scrollToBottom === 'function') scrollToBottom(true);
        }, 80);
        // 慢设备/首条带图：再补一次，仍尊重后续用户上滑（force 仅在未上滑意图时由调用方保证）
        setTimeout(function() {
            if (typeof scrollToBottom === 'function' && !userScrolledUp) scrollToBottom(true);
        }, 320);
    }
}
function switchToWelcomeMode() {
    // 先收掉可能开着的查看器/管理视图（文件审查、自动化任务、记忆、更多）：清空或删除当前会话也会走到这里，
    // 它们不像「新对话」按钮那样单独关过，不关的话管理视图会和欢迎页同时可见，把主区上下平分。
    if (typeof closeCenterViewer === 'function') closeCenterViewer();
    if (typeof forgetActiveSession === 'function') forgetActiveSession();
    var newSessionId = 'web-' + Date.now().toString(36);
    // 在视图模式改变前切会话，确保旧聊天输入被保存到旧会话
    setActiveSession(newSessionId);
    inChatMode = false;
    $(newChatView).show();
    $(chatView).removeClass('active');
    newChatInput.focus();
    // 新对话时禁用“历史消息”按钮（循环任务按钮保持可用）
    $('#newChatLoopBtn').prop('disabled', false);
    // Reset model UI to new session
    if (typeof modelsLoaded !== 'undefined' && modelsLoaded) renderModelUI();
    // 重新渲染欢迎标题
    if (typeof window._renderGreeting === 'function') window._renderGreeting();
}

/* ===== Auto-resize + per-session draft sync ===== */
$(newChatInput).on('input', function() { syncActiveSessionDraft(this); autoResize(this); });
$(chatInput).on('input', function() { syncActiveSessionDraft(this); autoResize(this); });

/* ===== Voice Input (Web Speech API) - 按住说话（类似微信） ===== */
var SpeechRecognition = window.SpeechRecognition || window.webkitSpeechRecognition;
var recognition = null;
var voiceRecording = false;
var voiceTargetInput = null; // 当前语音目标 textarea
var voiceBaseText = '';      // 开始录音时 textarea 已有文本
var voiceFinalTranscript = ''; // 累计的最终识别文本

var newChatVoiceBtn = $('#newChatVoiceBtn');
var chatVoiceBtn = $('#chatVoiceBtn');

var voiceRafPending = false; // 限制 DOM 更新频率

function initVoice() {
    if (!SpeechRecognition) return; // 浏览器不支持
    recognition = new SpeechRecognition();
    recognition.lang = 'zh-CN';
    recognition.continuous = true; // 按住期间持续识别
    recognition.interimResults = true;
    recognition.maxAlternatives = 1;

    recognition.onresult = function(event) {
        var interimTranscript = '';
        var finalTranscript = '';
        for (var i = event.resultIndex; i < event.results.length; i++) {
            var transcript = event.results[i][0].transcript;
            if (event.results[i].isFinal) {
                finalTranscript += transcript;
            } else {
                interimTranscript += transcript;
            }
        }
        // 累积最终结果
        if (finalTranscript) {
            voiceFinalTranscript += finalTranscript;
        }
        // 用 RAF 节流 DOM 更新，避免频繁重绘拖慢感知
        if (!voiceRafPending && voiceTargetInput) {
            voiceRafPending = true;
            requestAnimationFrame(function() {
                voiceRafPending = false;
                if (voiceTargetInput) {
                    voiceTargetInput.value = voiceBaseText + voiceFinalTranscript + interimTranscript;
                    autoResize(voiceTargetInput);
                }
            });
        }
    };

    recognition.onerror = function(event) {
        console.warn('Speech recognition error:', event.error);
        stopVoiceRecording();
    };

    recognition.onend = function() {
        // 如果还在按住状态（voiceRecording），自动重启继续识别
        if (voiceRecording) {
            try { recognition.start(); } catch(e) {}
        } else {
            stopVoiceRecording();
        }
    };

    // 显示语音按钮
    newChatVoiceBtn.removeClass('hidden');
    chatVoiceBtn.removeClass('hidden');
}

function startVoiceRecording(inputEl) {
    if (!recognition) return;
    if (voiceRecording) return;

    voiceTargetInput = inputEl;
    voiceBaseText = inputEl.value;
    voiceFinalTranscript = '';
    voiceRecording = true;

    try { recognition.start(); } catch(e) {}

    // 更新按钮状态
    var btn = (inputEl === newChatInput) ? newChatVoiceBtn : chatVoiceBtn;
    btn.addClass('recording');
        btn.prop('title', (window.I18n ? window.I18n.t('voice.releaseToStop') : '\u677e\u5f00\u7ed3\u675f'));
}

function stopVoiceRecording() {
    if (!voiceRecording && !recognition) return;
    voiceRecording = false;
    try { if (recognition) recognition.stop(); } catch(e) {}

    // 更新按钮状态
    newChatVoiceBtn.removeClass('recording');
    chatVoiceBtn.removeClass('recording');
        newChatVoiceBtn.prop('title', (window.I18n ? window.I18n.t('voice.holdToSpeak') : '\u6309\u4f4f\u8bf4\u8bdd'));
        chatVoiceBtn.prop('title', (window.I18n ? window.I18n.t('voice.holdToSpeak') : '\u6309\u4f4f\u8bf4\u8bdd'));

    // 保留识别到的文本，重置基线以便下次追加
    if (voiceTargetInput) {
        voiceBaseText = voiceTargetInput.value;
    }
    voiceFinalTranscript = '';
    voiceTargetInput = null;
}

// --- 按住说话：按下开始录音，松开结束（类似微信） ---
function bindVoiceHold(btn, inputEl) {
    // 鼠标：按下开始，松开结束
    btn.on('mousedown', function(e) {
        e.preventDefault();
        startVoiceRecording(inputEl);
    });
    btn.on('mouseup', function(e) {
        e.preventDefault();
        stopVoiceRecording();
    });
    btn.on('mouseleave', function() {
        if (voiceRecording) stopVoiceRecording();
    });

    // 触摸：按下开始，松开结束
    btn.on('touchstart', function(e) {
        e.preventDefault();
        startVoiceRecording(inputEl);
    });
    btn.on('touchend', function(e) {
        e.preventDefault();
        stopVoiceRecording();
    });
    btn.on('touchcancel', function() {
        if (voiceRecording) stopVoiceRecording();
    });
}

bindVoiceHold(newChatVoiceBtn, newChatInput);
bindVoiceHold(chatVoiceBtn, chatInput);

initVoice();

/* ===== Sidebar Collapse Toggle ===== */
(function() {
    var btn = $('#sidebarToggleBtn');
    if (!btn.length) return;
    btn.on('click', function() {
        var sidebar = $('.sidebar');
        sidebar.toggleClass('collapsed');
        var collapsed = sidebar.hasClass('collapsed');
        btn.toggleClass('collapsed', collapsed);
        var svgPath = btn.find('path');
        if (svgPath.length) {
            svgPath.attr('d', collapsed ? 'm9 18 6-6-6-6' : 'm15 18-6-6 6-6');
        }
        btn.prop('title', collapsed ? (window.I18n ? window.I18n.t('sidebar.expand') : '\u5c55\u5f00\u4fa7\u8fb9\u680f') : (window.I18n ? window.I18n.t('sidebar.collapse') : '\u6536\u8d77\u4fa7\u8fb9\u680f'));
        UiState.set('sidebar-collapsed', collapsed ? '1' : '0');
    });
    // Restore state（本地缓存先应用，服务端状态就绪后再校准）
    if (UiState.get('sidebar-collapsed', '0') === '1') {
        $('.sidebar').addClass('collapsed');
        btn.addClass('collapsed');
        var svgPath = btn.find('path');
        if (svgPath.length) {
            svgPath.attr('d', 'm9 18 6-6-6-6');
        }
        btn.prop('title', (window.I18n ? window.I18n.t('sidebar.expand') : '\u5c55\u5f00\u4fa7\u8fb9\u680f'));
    }
})();

/* ===== Sidebar Resize ===== */
(function() {
    var $sidebar = $('.sidebar');
    var $handle = $('#sidebarResizeHandle');
    var $toggleBtn = $('#sidebarToggleBtn');

    if (!$handle.length || !$sidebar.length) return;

    var SIDEBAR_MIN_WIDTH = 180;
    var SIDEBAR_MAX_WIDTH = 600;

    function syncTogglePosition() {
        if (!$toggleBtn.length) return;
        if ($sidebar.hasClass('collapsed')) {
            $toggleBtn.css('left', '4px');
        } else {
            var w = $sidebar[0].offsetWidth;
            $toggleBtn.css('left', (w - 14) + 'px');
        }
    }

    // Init resize dragging
    (function initResize() {
        var isDragging = false;
        var startX = 0;
        var startWidth = 0;

        $handle.on('mousedown', function(e) {
            if ($sidebar.hasClass('collapsed')) return;
            isDragging = true;
            startX = e.clientX;
            startWidth = $sidebar[0].offsetWidth;
            $handle.addClass('dragging');
            $(document.body).css({ cursor: 'col-resize', userSelect: 'none' });
            e.preventDefault();
        });

        $(document).on('mousemove', function(e) {
            if (!isDragging) return;
            var dx = e.clientX - startX;
            var newWidth = Math.max(SIDEBAR_MIN_WIDTH, Math.min(SIDEBAR_MAX_WIDTH, startWidth + dx));
            $sidebar.css('width', newWidth + 'px');
            UiState.set('sidebar-width', newWidth);
            syncTogglePosition();
        });

        $(document).on('mouseup', function() {
            if (!isDragging) return;
            isDragging = false;
            $handle.removeClass('dragging');
            $(document.body).css({ cursor: '', userSelect: '' });
        });
    })();

    // Restore saved width
    function restoreSidebarWidth() {
        var savedWidth = UiState.get('sidebar-width', null);
        if (savedWidth) {
            var w = parseInt(savedWidth, 10);
            if (w >= SIDEBAR_MIN_WIDTH && w <= SIDEBAR_MAX_WIDTH) {
                $sidebar.css('width', w + 'px');
            }
        }
        syncTogglePosition();
    }
    restoreSidebarWidth();

    // 服务端状态就绪：按服务端值校准（本地缓存丢失时靠这一步恢复）
    UiState.ready(restoreSidebarWidth);

    // Patch toggle button: replace original click handler to include position sync
    if ($toggleBtn.length) {
        $toggleBtn.off('click').on('click', function() {
            $sidebar.toggleClass('collapsed');
            var collapsed = $sidebar.hasClass('collapsed');
            $toggleBtn.toggleClass('collapsed', collapsed);
            var $svgPath = $toggleBtn.find('path');
            if ($svgPath.length) {
                $svgPath.attr('d', collapsed ? 'm9 18 6-6-6-6' : 'm15 18-6-6 6-6');
            }
            $toggleBtn.prop('title', collapsed ? (window.I18n ? window.I18n.t('sidebar.expand') : '\u5c55\u5f00\u4fa7\u8fb9\u680f') : (window.I18n ? window.I18n.t('sidebar.collapse') : '\u6536\u8d77\u4fa7\u8fb9\u680f'));
            UiState.set('sidebar-collapsed', collapsed ? '1' : '0');
            syncTogglePosition();
        });

        // Re-apply collapsed state with sync
        function restoreSidebarCollapsed() {
            var collapsed = UiState.get('sidebar-collapsed', '0') === '1';
            $sidebar.toggleClass('collapsed', collapsed);
            $toggleBtn.toggleClass('collapsed', collapsed);
            var $svgPath = $toggleBtn.find('path');
            if ($svgPath.length) {
                $svgPath.attr('d', collapsed ? 'm9 18 6-6-6-6' : 'm15 18-6-6 6-6');
            }
            $toggleBtn.prop('title', collapsed ? (window.I18n ? window.I18n.t('sidebar.expand') : '\u5c55\u5f00\u4fa7\u8fb9\u680f') : (window.I18n ? window.I18n.t('sidebar.collapse') : '\u6536\u8d77\u4fa7\u8fb9\u680f'));
            syncTogglePosition();
        }
        if (UiState.get('sidebar-collapsed', '0') === '1') {
            restoreSidebarCollapsed();
        }
        UiState.ready(restoreSidebarCollapsed);
    }
})();

/* ===== Mobile Sidebar Drawer ===== */
(function() {
    var mobileMenuBtn = $('#mobileMenuBtn');
    var mobileOverlay = $('#mobileOverlay');
    var sidebar = $('.sidebar');
    if (!mobileMenuBtn.length || !sidebar.length) return;

    mobileMenuBtn.on('click', function() {
        sidebar.toggleClass('mobile-open');
        if (mobileOverlay.length) mobileOverlay.toggleClass('show');
    });

    if (mobileOverlay.length) {
        mobileOverlay.on('click', function() {
            sidebar.removeClass('mobile-open');
            mobileOverlay.removeClass('show');
        });
    }

    // Close sidebar when selecting a chat on mobile
    var sidebarList = $('.sidebar-list');
    if (sidebarList.length) {
        sidebarList.on('click', function(e) {
            var item = e.target.closest('.sidebar-item');
            if (item && window.innerWidth <= 768) {
                sidebar.removeClass('mobile-open');
                if (mobileOverlay.length) mobileOverlay.removeClass('show');
            }
        });
    }
})();

/* ===== Keyboard Shortcuts ===== */
$(document).on('keydown', function(e) {
    // Ctrl/Cmd + N: New chat
    if ((e.ctrlKey || e.metaKey) && e.key === 'n') {
        e.preventDefault();
        if (typeof newChatBtn !== 'undefined') newChatBtn.click();
    }
    // Escape: close modals, lightbox
    if (e.key === 'Escape') {
        var $lightbox = $('.lightbox-overlay');
        if ($lightbox.length) $lightbox.remove();
    }
});
