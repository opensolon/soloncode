    (function() {
        // 非安全上下文（如局域网 http 访问）或旧浏览器没有 Notification：整套静默降级，不能抛错影响后续脚本
        var supported = typeof window.Notification === 'function';
        window._notifyPerm = supported ? Notification.permission : 'denied';
        var requested = false;

        // 浏览器只允许在用户手势里弹授权框：由发送消息时调用，每页最多请求一次；用户拒绝后浏览器不会再弹
        window._requestNotifyPerm = function() {
            if (!supported || requested || window._notifyPerm !== 'default') return;
            requested = true;
            try {
                var r = Notification.requestPermission(function(p) { window._notifyPerm = p; });
                if (r && typeof r.then === 'function') r.then(function(p) { window._notifyPerm = p; });
            } catch (e) {}
        };

        function t(key, def) {
            if (!window.I18n) return def;
            var v = window.I18n.t(key);
            return (v && v !== key) ? v : def;
        }

        function sessionLabel(sessionId) {
            var list = typeof chatHistory !== 'undefined' ? chatHistory : null;
            if (list) {
                for (var i = 0; i < list.length; i++) {
                    if (list[i].sessionId === sessionId) return { label: list[i].label, idx: i };
                }
            }
            return { label: null, idx: -1 };
        }

        /**
         * 一轮结束的桌面通知（不播放声音）。
         * info: { sessionId, failed, stopped }
         * 用户主动停止不通知；页面在前台且结束的就是当前会话时不通知。
         */
        window._notifyTaskComplete = function(info) {
            info = info || {};
            if (!supported || window._notifyPerm !== 'granted') return;
            if (info.stopped) return;
            var sid = info.sessionId || null;
            var visible = !document.hidden && (!document.hasFocus || document.hasFocus());
            var isActive = !sid || (typeof activeSessionId !== 'undefined' && sid === activeSessionId);
            if (visible && isActive) return;

            var found = sid ? sessionLabel(sid) : { label: null, idx: -1 };
            var title = found.label ? String(found.label) : 'SolonCode';
            if (title.length > 40) title = title.substring(0, 40) + '...';
            var body = info.failed
                ? t('toast.taskFailed', 'AI task failed')
                : t('toast.taskComplete', 'AI task completed');
            try {
                var n = new Notification(title, {
                    body: body,
                    icon: '/img/favicon.png',
                    // 同一会话只保留最新一条
                    tag: 'soloncode-task-' + (sid || 'done'),
                    requireInteraction: false
                });
                n.onclick = function() {
                    window.focus();
                    // 切到对应会话（自动任务会话不在侧边栏，只聚焦窗口）
                    var cur = sid ? sessionLabel(sid) : found;
                    if (cur.idx >= 0 && typeof selectSession === 'function') {
                        try { selectSession(cur.idx); } catch (e) {}
                    }
                    this.close();
                };
                setTimeout(function() { n.close(); }, 8000);
            } catch (e) {}
        };
    })();
