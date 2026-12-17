/* Shared browser utilities, notifications, workspace URL context and resolved UI locale. */
function currentUiLocale() {
    return (window.I18n && typeof I18n.getLocale === 'function') ? (I18n.getLocale() || '') : '';
}
window.currentUiLocale = currentUiLocale;

function escapeHtml(str) {
    // 字符串替换，避免热路径反复 createElement
    return String(str == null ? '' : str)
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;');
}

function formatFileSize(bytes) {
    if (bytes < 1024) return bytes + ' B';
    if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + ' KB';
    return (bytes / (1024 * 1024)).toFixed(1) + ' MB';
}

function formatMsgTime(ts) {
    if (!ts) return '';
    var d = new Date(typeof ts === 'number' ? ts : parseInt(ts));
    if (isNaN(d.getTime())) return '';
    var hh = String(d.getHours()).padStart(2, '0');
    var mm = String(d.getMinutes()).padStart(2, '0');
    var now = new Date();
    var sameDay = d.getFullYear() === now.getFullYear()
        && d.getMonth() === now.getMonth()
        && d.getDate() === now.getDate();
    if (sameDay) return hh + ':' + mm;
    var yyyy = d.getFullYear();
    var MM = String(d.getMonth() + 1).padStart(2, '0');
    var dd = String(d.getDate()).padStart(2, '0');
    return yyyy + '-' + MM + '-' + dd + ' ' + hh + ':' + mm;
}

/* ===== Toast Notification ===== */
var toastContainer = null;
/**
 * 全局统一提示入口（标准 = layer.msg：顶部 120px、语义图标、自动消失）。
 * @param {string} message 提示文案
 * @param {string} [type] 'error' | 'success' | 'info'，缺省为 info
 * @param {number} [duration] 展示毫秒数；缺省时 error=3000，其余=2200
 * layer 未加载时降级为自绘 DOM toast，保证功能不缺失。
 */
function showToast(message, type, duration) {
    type = type || 'info';
    if (typeof layer !== 'undefined' && layer.msg) {
        var icon = type === 'error' ? 2 : (type === 'success' ? 1 : 0);
        layer.msg(String(message == null ? '' : message), {
            icon: icon,
            time: duration || (type === 'error' ? 3000 : 2200),
            offset: '120px'
        });
        return;
    }
    if (!toastContainer) {
        toastContainer = $('<div>')[0];
        $(toastContainer).addClass('toast-container');
        $('body').append(toastContainer);
    }
    var item = $('<div>')[0];
    $(item).addClass('toast-item ' + type);
    var icons = { success: '\u2714', error: '\u2716', info: '\u2139' };
    $(item).html('<span>' + (icons[type] || icons.info) + '</span><span>' + escapeHtml(message) + '</span>');
    $(toastContainer).append(item);
    setTimeout(function() {
        $(item).addClass('leaving');
        setTimeout(function() {
            if (item.parentNode) $(item).remove();
        }, 250);
    }, duration || 3000);
}
/* notify 为 showToast 的语义别名；显式挂到 window，供按需引用的模块使用 */
window.showToast = showToast;
window.notify = showToast;

/* ===== Network Status Bar ===== */
var networkBar = null;
function showNetworkBar(type, message) {
    if (!networkBar) {
        networkBar = $('<div>')[0];
        $(networkBar).addClass('network-bar');
        $('body').append(networkBar);
    }
    $(networkBar).attr('class', 'network-bar show ' + type);
    $(networkBar).text(message);
}
function hideNetworkBar() {
    if (networkBar) {
        $(networkBar).attr('class', 'network-bar');
    }
}

/* ===== Workspace URL helpers（多工作区） ===== */
/** 当前工作区 ID（来自页面 URL query；默认工作区/未开启多工作区时为空串） */
window.wsId = function () {
    return new URLSearchParams(window.location.search).get('workspaceId') || '';
};
/**
 * 浏览器直发 URL（<img src>/<link>/下载/iframe srcdoc）绕过 fetch/XHR 劫持层，
 * 必须显式在 URL 携带 workspaceId，否则多工作区下会取错工作区。
 * 返回 '&workspaceId=xxx' 或 ''（请拼在已含 '?' 的 URL 之后）。
 * 统一入口：禁止在业务代码内联拼参（历史多次漏拼均源于内联重复）。
 */
window.wsAndSuffix = function () {
    var w = window.wsId();
    return (w && w !== 'workspace') ? '&workspaceId=' + encodeURIComponent(w) : '';
};

/**
 * 读取指定名称的 Cookie 值。
 * @param {string} name Cookie 名称
 * @returns {string|null} Cookie 值，不存在时返回 null
 */
window.getCookie = function (name) {
    var match = document.cookie.match(new RegExp('(^| )' + name + '=([^;]+)'));
    return match ? decodeURIComponent(match[2]) : null;
};
