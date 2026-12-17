    (function() {
        window._notifyPerm = Notification.permission;
        function _requestNotifyPerm() {
            if (window._notifyPerm === 'granted') return true;
            if (window._notifyPerm === 'denied') return false;
            Notification.requestPermission().then(function(p) {
                window._notifyPerm = p;
            });
            return false;
        }
        // 通知函数（仅桌面通知，不播放声音）
        window._notifyTaskComplete = function() {
            if (document.hasFocus && document.hasFocus()) return;
            if (window._notifyPerm === 'granted') {
                try {
                    var n = new Notification('SolonCode', {
                        body: (window.I18n ? window.I18n.t('toast.taskComplete') : 'AI \u4efb\u52a1\u5df2\u5b8c\u6210'),
                        icon: '/img/favicon.png',
                        tag: 'soloncode-task-done',
                        requireInteraction: false
                    });
                    n.onclick = function() { window.focus(); this.close(); };
                    setTimeout(function() { n.close(); }, 5000);
                } catch(e) {}
            }
        };
    })();
