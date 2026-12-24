/* Markdown and rich-content rendering: Markdown, syntax highlighting, Mermaid and QR. */
/* Depends on Core utilities and exposes renderMd/renderMdStreaming/ensure* helpers. */
function escapeHtmlAttr(value) {
    return String(value == null ? '' : value)
        .replace(/&/g, '&amp;')
        .replace(/"/g, '&quot;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;');
}

// 聊天中的相对路径以当前页面所属工作区为根，不跟随文件面板的挂载选择。
function classifyMarkdownLink(href) {
    var value = String(href || '').trim();
    if (!value || /[\u0000-\u001f\u007f]/.test(value)) return { type: 'blocked' };
    if (/^(https?:\/\/|mailto:|tel:)/i.test(value) || /^\/\//.test(value)) return { type: 'external', href: value };
    if (value.charAt(0) === '#') return { type: 'anchor', href: value };
    // 不把站点路由、绝对路径或其它协议当作本地文件。
    if (/^(?:[a-z][a-z0-9+.-]*:|[\/\\?])/i.test(value)) return { type: 'blocked' };
    var path;
    try { path = decodeURIComponent(value.split(/[?#]/)[0]); } catch (e) { return { type: 'blocked' }; }
    if (!path || /[\u0000-\u001f\u007f\\:]/.test(path) || path.charAt(0) === '/') return { type: 'blocked' };
    var parts = path.split('/').filter(function(part) { return part && part !== '.'; });
    if (!parts.length || parts.indexOf('..') !== -1) return { type: 'blocked' };
    if (parts[0].charAt(0) === '@' && (parts[0].length === 1 || parts.length < 2)) return { type: 'blocked' };
    return { type: 'local', path: parts.join('/') };
}

function handleMarkdownFileClick(event) {
    if (event.type === 'auxclick' && event.button !== 1) return;
    if (event.type === 'keydown' && (event.key !== 'Enter' || event.repeat)) return;
    var link = event.target.closest && event.target.closest('a[data-local-file]');
    if (!link) return;
    event.preventDefault();
    var result = classifyMarkdownLink(link.getAttribute('data-local-file'));
    if (result.type !== 'local') return;
    if (typeof window.openFileViewer === 'function') {
        window.openFileViewer(result.path, result.path.substring(result.path.lastIndexOf('/') + 1), null, { mount: 'workspace' });
    }
}
// 委托覆盖流式内容、历史消息及后续动态生成的 Markdown。
document.addEventListener('click', handleMarkdownFileClick);
document.addEventListener('auxclick', handleMarkdownFileClick);
// 无 href 的本地链接仍可通过 Tab 聚焦、Enter 打开。
document.addEventListener('keydown', handleMarkdownFileClick);

function createMarkdownRenderer() {
    var renderer = new marked.Renderer();

    renderer.link = function (token) {
        var href = token && typeof token === 'object' ? token.href : token;
        var title = token && typeof token === 'object' ? token.title : '';
        var text = token && typeof token === 'object' ? token.text : '';
        var link = classifyMarkdownLink(href);
        var safeTitle = title ? ' title="' + escapeHtmlAttr(title) + '"' : '';
        var safeText = token && token.tokens && this.parser ? this.parser.parseInline(token.tokens) : escapeHtmlAttr(text || '');
        if (link.type === 'blocked') return '<span' + safeTitle + '>' + safeText + '</span>';
        if (link.type === 'local') {
            // 不设置 href（包括占位 #），避免浏览器悬停时显示当前页面地址。
            return '<a role="link" tabindex="0" style="cursor:pointer" data-local-file="' + escapeHtmlAttr(href) + '" title="' + escapeHtmlAttr(link.path) + '">' + safeText + '</a>';
        }
        return '<a href="' + escapeHtmlAttr(link.href) + '"'
            + (link.type === 'external' ? ' target="_blank" rel="noopener noreferrer"' : '') + safeTitle + '>' + safeText + '</a>';
    };

    // 多工作区隔离：Markdown 内嵌图片 ![](path) 的 <img src> 由浏览器直发，
    // 绕过 fetch/XHR 劫持层，必须重写为 read-raw 接口并显式携带 workspaceId。
    renderer.image = function (token) {
        var href = token && typeof token === 'object' ? token.href : token;
        var title = (token && typeof token === 'object' ? token.title : '') || '';
        var text = (token && typeof token === 'object' ? token.text : '') || '';
        var src = String(href || '');
        // 已是完整 URL（http/https/data）则不重写
        if (!/^(https?:|data:)/i.test(src)) {
            src = '/web/chat/filer/read-raw?path=' + encodeURIComponent(src) + window.wsAndSuffix();
        }
        return '<img src="' + escapeHtmlAttr(src) + '" alt="' + escapeHtmlAttr(text) + '"'
            + (title ? ' title="' + escapeHtmlAttr(title) + '"' : '') + ' style="max-width:100%">';
    };

    // 防止原始 HTML 标签破坏页面布局：转义 < 和 >，避免被浏览器解析为 DOM 元素
    // marked v15 中 renderer 方法接收 token 对象，需通过 .text 获取原始内容
    renderer.html = function (token) {
        var text = (token && typeof token === 'object' ? (token.text || token.raw || '') : (token || ''));
        return text.replace(/</g, '&lt;').replace(/>/g, '&gt;');
    };

    return renderer;
}

if (typeof marked !== 'undefined') { marked.setOptions({ breaks: true, gfm: true, renderer: createMarkdownRenderer() }); }

/* ===== Lazy script loader (mermaid / highlight / qrcode / settings) ===== */
var _scriptLoaders = {};
var _loadedScripts = window.__loadedScripts || (window.__loadedScripts = {});
/**
 * 按需加载脚本（全局去重）。
 * cb(err)：成功 err 为 null；失败也会回调，便于上层提示/重试。
 * 失败不写入成功标记，允许后续 loadScriptOnce 重试。
 */
function loadScriptOnce(src, cb) {
    if (_loadedScripts[src] === true) {
        if (cb) cb(null);
        return;
    }
    if (_scriptLoaders[src]) {
        if (cb) _scriptLoaders[src].push(cb);
        return;
    }
    _scriptLoaders[src] = cb ? [cb] : [];
    var s = document.createElement('script');
    s.src = src;
    s.async = true;
    s.onload = function() {
        _loadedScripts[src] = true;
        var cbs = _scriptLoaders[src] || [];
        delete _scriptLoaders[src];
        for (var i = 0; i < cbs.length; i++) {
            if (cbs[i]) {
                try { cbs[i](null); } catch (e) { console.warn('[loadScriptOnce]', src, e); }
            }
        }
    };
    s.onerror = function() {
        console.warn('[loadScriptOnce] failed:', src);
        var cbs = _scriptLoaders[src] || [];
        delete _scriptLoaders[src];
        // 不标记成功，允许下次重试
        delete _loadedScripts[src];
        var err = new Error('Failed to load ' + src);
        for (var i = 0; i < cbs.length; i++) {
            if (cbs[i]) {
                try { cbs[i](err); } catch (e) { console.warn('[loadScriptOnce]', src, e); }
            }
        }
    };
    (document.head || document.documentElement).appendChild(s);
}

var _mdCache = new Map();
var _MD_CACHE_MAX = 80;
var _MD_CACHE_MAX_LEN = 12000; // 仅缓存完成态中等长度消息，避免流式碎片污染
function renderMd(text) {
    if (!text) return '';
    if (typeof marked === 'undefined') {
        return String(text).replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/\n/g, '<br>');
    }
    // 完成态缓存：流式路径已改走轻量渲染，这里只服务历史/结束态稳定文本
    if (text.length <= _MD_CACHE_MAX_LEN) {
        var cached = _mdCache.get(text);
        if (cached) return cached;
        var html = marked.parse(text);
        _mdCache.set(text, html);
        if (_mdCache.size > _MD_CACHE_MAX) {
            var firstKey = _mdCache.keys().next().value;
            _mdCache.delete(firstKey);
        }
        return html;
    }
    return marked.parse(text);
}

/* 流式降级 HTML：仅当 marked 不可用时作 fallback */
function lightStreamHtml(text) {
    var s = String(text == null ? '' : text)
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;');
    s = s.replace(/`([^`\n]+)`/g, '<code>$1</code>');
    s = s.replace(/\*\*([^\*\n]+)\*\*/g, '<strong>$1</strong>');
    s = s.replace(/\n/g, '<br>');
    return s;
}

/**
 * 补全流式中尚未闭合的 Markdown 结构，使 marked 能产出与主流 coding agent
 * 一致的结构化预览（代码块/标题/列表等边出边排）。
 * 仅用于预览，不会写回 buffer。
 */
function prepareStreamMarkdown(text) {
    var s = String(text == null ? '' : text);
    if (!s) return s;

    // 未闭合栅栏代码块：补一个闭合栅栏，便于渲成 <pre><code>
    // 支持 ``` 与 ~~~ ；按行首统计，避免误伤行内反引号
    var fenceLines = s.match(/^(?:```|~~~)/gm);
    if (fenceLines && fenceLines.length % 2 === 1) {
        var lastFence = fenceLines[fenceLines.length - 1];
        var fenceMark = lastFence.indexOf('~') === 0 ? '~~~' : '```';
        if (!/\n$/.test(s)) s += '\n';
        s += fenceMark;
    }

    return s;
}

/* 流式渲染节流状态：各元素独立节流，避免每 token 全量 parse */
var _streamMdState = typeof WeakMap !== 'undefined' ? new WeakMap() : null;
var _streamMdStateFallback = _streamMdState ? null : [];
var _streamMdPaintSeq = 0;
function getStreamMdState(el) {
    if (_streamMdState) {
        var st = _streamMdState.get(el);
        if (!st) {
            st = { lastAt: 0, timer: null, paintRaf: 0, pending: null, lastLen: 0, lastPainted: null };
            _streamMdState.set(el, st);
        }
        return st;
    }
    for (var i = 0; i < _streamMdStateFallback.length; i++) {
        if (_streamMdStateFallback[i].el === el) return _streamMdStateFallback[i].st;
    }
    var created = { lastAt: 0, timer: null, paintRaf: 0, pending: null, lastLen: 0, lastPainted: null };
    _streamMdStateFallback.push({ el: el, st: created });
    return created;
}
function clearStreamMdState(el) {
    if (!el) return;
    var st = null;
    if (_streamMdState) {
        st = _streamMdState.get(el);
        if (st) _streamMdState.delete(el);
    } else if (_streamMdStateFallback) {
        for (var i = _streamMdStateFallback.length - 1; i >= 0; i--) {
            if (_streamMdStateFallback[i].el === el) {
                st = _streamMdStateFallback[i].st;
                _streamMdStateFallback.splice(i, 1);
                break;
            }
        }
    }
    if (st && st.timer) {
        clearTimeout(st.timer);
        st.timer = null;
    }
    if (st && st.paintRaf) {
        cancelAnimationFrame(st.paintRaf);
        st.paintRaf = 0;
    }
}

/** 根据文本长度动态调节流间隔：短文更跟手，长文降低 parse 频率 */
function streamMdIntervalMs(len) {
    if (len > 12000) return 160;
    if (len > 6000) return 120;
    if (len > 2500) return 90;
    return 50; // 短回复更贴近主流 agent 的“边出边排”
}

/*
 * innerHTML 重建前记录“是否正在自动跟随底部”。
 *
 * 不能无条件改 scrollTop：用户上滑阅读时，流式消息继续增长不应抢回视线。
 * 但在贴底状态下，如果等到下一帧才滚动，浏览器可能先绘制一次重建后的中间布局，
 * 用户会看到消息列表向上/向下闪一下。因此在同一次 DOM 更新后同步补一次贴底，
 * chat-runtime 的 RAF/followTick 仍作为图片、字体等异步布局变化的兜底。
 */
function captureStreamFollowState(el) {
    if (!el || typeof msgWrap === 'undefined' || !msgWrap
        || typeof activeSessionId === 'undefined' || !activeSessionId
        || typeof sessionMap === 'undefined' || !sessionMap[activeSessionId]) return null;
    var sess = sessionMap[activeSessionId];
    if (!sess.container || !sess.container.contains(el)) return null;
    if (typeof isSessionContainerVisible === 'function' && !isSessionContainerVisible(sess)) return null;
    if (typeof userScrolledUp !== 'undefined' && userScrolledUp) return null;
    if (typeof _scrollActive !== 'undefined' && _scrollActive) return null;
    var gap = msgWrap.scrollHeight - msgWrap.scrollTop - msgWrap.clientHeight;
    return gap <= 120 ? { scroller: msgWrap } : null;
}

function restoreStreamFollowState(state) {
    if (!state || !state.scroller) return;
    var scroller = state.scroller;
    if (typeof _programmaticScrollUntil !== 'undefined') {
        _programmaticScrollUntil = Date.now() + 120;
    }
    scroller.scrollTop = scroller.scrollHeight;
}

function paintStreamMarkdown(el, text) {
    var raw = text == null ? '' : String(text);
    var followState = captureStreamFollowState(el);
    if (typeof marked === 'undefined') {
        el.innerHTML = lightStreamHtml(raw);
        restoreStreamFollowState(followState);
        return;
    }
    try {
        // 流式不走 renderMd 缓存，避免不完整文本污染完成态缓存
        el.innerHTML = marked.parse(prepareStreamMarkdown(raw));
    } catch (e) {
        el.innerHTML = lightStreamHtml(raw);
    }
    restoreStreamFollowState(followState);
}

/**
 * 流式阶段：节流后的完整 GFM Markdown（与 Cursor / Claude / ChatGPT 一致）。
 * - 有：标题、列表、代码块外框、链接、表格等结构
 * - 无：语法高亮、mermaid、代码块按钮（结束态 finalize 再补）
 */
function renderMdStreaming(el, text) {
    if (!el) return;
    el.classList.add('md-streaming');
    var raw = text == null ? '' : String(text);
    el.setAttribute('data-md-stream-raw', raw);

    var st = getStreamMdState(el);
    st.pending = raw;
    st.lastLen = raw.length;

    var now = Date.now();
    var interval = streamMdIntervalMs(raw.length);
    var elapsed = now - (st.lastAt || 0);

    function flush() {
        st.timer = null;
        st.lastAt = Date.now();
        if (st.pending == null) return;
        // 把 Markdown 重绘放到下一帧：先合并同一事件循环内的流事件，再与布局/滚动统一提交。
        // 这样不会出现 innerHTML 重建、滚动贴底、ProcessView 重排交错造成的中间状态闪动。
        if (st.paintRaf) return;
        st.paintRaf = requestAnimationFrame(function() {
            st.paintRaf = 0;
            // finalize 后可能已离开流式，避免覆盖完成态 DOM
            if (!el.classList.contains('md-streaming')) return;
            var next = st.pending;
            if (next == null || next === st.lastPainted) return;
            st.lastPainted = next;
            paintStreamMarkdown(el, next);
            // 重绘后再请求贴底，确保使用最新布局；用户上滑时 scroll policy 会拒绝此次请求。
            if (typeof scrollToBottom === 'function' && typeof activeSessionId !== 'undefined') {
                try { scrollToBottom(); } catch (e) {}
            }
        });
    }

    // 首帧或间隔已到：立即刷
    if (!st.lastAt || elapsed >= interval) {
        if (st.timer) {
            clearTimeout(st.timer);
            st.timer = null;
        }
        flush();
        return;
    }
    // 否则合并到下一个节流窗口（保留最新 pending）
    if (!st.timer) {
        st.timer = setTimeout(flush, Math.max(0, interval - elapsed));
    }
}

/* 流结束/历史消息：升级为完整 Markdown + 高亮 + mermaid（同文案可幂等跳过） */
function finalizeMdElement(el, text) {
    if (!el) return;
    // 取消流式节流，防止迟迟到来的 paint 覆盖完成态
    clearStreamMdState(el);

    var raw = text == null ? '' : String(text);
    var alreadyDone = !el.classList.contains('md-streaming')
        && el.getAttribute('data-md-raw') === raw
        && el.innerHTML
        && raw !== '';
    if (alreadyDone) return;

    el.classList.remove('md-streaming');
    el.removeAttribute('data-md-stream-raw');
    if (text != null) {
        el.setAttribute('data-md-raw', raw);
        el.innerHTML = renderMd(raw);
    }
    if (typeof addCodeBlockButtons === 'function') addCodeBlockButtons(el);
    if (typeof highlightCodeBlocks === 'function') highlightCodeBlocks(el);
    if (typeof processMermaidBlocks === 'function') processMermaidBlocks(el);
    // 完成态 MD 替换后高度常变；hljs/mermaid 内部还会再 schedule，这里先补一次
    if (typeof scheduleScrollToBottom === 'function') scheduleScrollToBottom();
}
window.renderMdStreaming = renderMdStreaming;
window.finalizeMdElement = finalizeMdElement;
window.loadScriptOnce = loadScriptOnce;
window.prepareStreamMarkdown = prepareStreamMarkdown;

/* ===== Highlight.js（按需加载） ===== */
function ensureHljs(cb) {
    if (typeof hljs !== 'undefined') {
        if (cb) cb(null);
        return;
    }
    loadScriptOnce('/highlight/highlight.min.js', function(err) {
        if (cb) cb(err || null);
    });
}
window.ensureHljs = ensureHljs;

function highlightCodeBlocks(container) {
    if (!container) return;
    var hasBlocks = container.querySelectorAll
        ? container.querySelectorAll('pre code:not([data-hljs-collected])').length > 0
        : $(container).find('pre code:not([data-hljs-collected])').length > 0;
    if (!hasBlocks) return;

    ensureHljs(function(err) {
        if (err || typeof hljs === 'undefined') return;
        var blocks = $(container).find('pre code:not([data-hljs-collected])');
        if (blocks.length === 0) return;
        blocks.each(function() { this.dataset.hljsCollected = 'true'; });
        function doHighlight() {
            blocks.each(function() {
                if (!this.dataset.hljsHighlighted) {
                    this.dataset.hljsHighlighted = 'true';
                    try { hljs.highlightElement(this); } catch (e) {}
                }
            });
            // 高亮可能改变 pre 高度，补贴底
            if (typeof scheduleScrollToBottom === 'function') scheduleScrollToBottom();
        }
        if (window.requestIdleCallback) {
            requestIdleCallback(doHighlight, { timeout: 300 });
        } else {
            setTimeout(doHighlight, 50);
        }
    });
}

/* ===== Mermaid（按需加载；仅当存在 mermaid 代码块时才下载 3MB 库） ===== */
var __mermaidInited = false;
function initMermaidIfNeeded() {
    if (typeof mermaid === 'undefined' || __mermaidInited) return;
    mermaid.initialize({
        startOnLoad: false,
        theme: (typeof currentTheme !== 'undefined' && currentTheme === 'dark') ? 'dark' : 'default',
        securityLevel: 'loose',
        fontFamily: 'var(--font-sans)',
    });
    __mermaidInited = true;
}
function ensureMermaid(cb) {
    if (typeof mermaid !== 'undefined') {
        initMermaidIfNeeded();
        if (cb) cb(null);
        return;
    }
    loadScriptOnce('/js/vendor/mermaid.min.js', function(err) {
        if (err) {
            if (cb) cb(err);
            return;
        }
        initMermaidIfNeeded();
        if (cb) cb(null);
    });
}
window.ensureMermaid = ensureMermaid;

function processMermaidBlocks(container) {
    if (!container) return;
    var blocks = container.querySelectorAll
        ? container.querySelectorAll('pre code.language-mermaid:not([data-mermaid-processed])')
        : [];
    if (!blocks || blocks.length === 0) return;

    ensureMermaid(function(err) {
        if (err || typeof mermaid === 'undefined') return;
        var fresh = container.querySelectorAll('pre code.language-mermaid:not([data-mermaid-processed])');
        if (!fresh.length) return;

        var nodes = [];
        for (var i = 0; i < fresh.length; i++) {
            var codeEl = fresh[i];
            codeEl.setAttribute('data-mermaid-processed', 'true');
            var preEl = codeEl.parentNode;
            var txt = codeEl.textContent.trim();
            if (!txt) continue;

            var div = document.createElement('div');
            div.id = 'm-' + Date.now().toString(36) + '-' + Math.random().toString(36).substr(2, 8);
            div.className = 'mermaid-svg';
            div.style.cssText = 'text-align:center;padding:10px 0;overflow-x:auto;';
            div.textContent = txt;
            preEl.parentNode.replaceChild(div, preEl);
            nodes.push(div);
        }

        if (nodes.length > 0 && mermaid.run) {
            mermaid.run({ nodes: nodes, suppressErrors: true })
                .then(function() {
                    if (typeof scheduleScrollToBottom === 'function') scheduleScrollToBottom();
                })
                .catch(function() {
                    if (typeof scheduleScrollToBottom === 'function') scheduleScrollToBottom();
                });
        } else if (nodes.length > 0) {
            if (typeof scheduleScrollToBottom === 'function') scheduleScrollToBottom();
        }
    });
}

/* ===== QRCode（仅扫码绑定时加载） ===== */
/**
 * 修正 qrcode.min.js 的呈现方式。
 *
 * 库画完 canvas 后，会用 toDataURL() 生成一张 <img> 顶替、并把 canvas 设为
 * display:none。一旦 data: 协议被 CSP、企业网关或浏览器策略拦截，页面上就只
 * 剩一张破图——而 canvas 里其实已经画好了。这里把 makeImage 置空，始终以
 * canvas 作为最终呈现，绕开 data: 依赖。
 */
function patchQrcodeLib() {
    if (typeof QRCode === 'undefined' || !QRCode.prototype) return;
    if (QRCode.prototype.__scKeepCanvas) return;
    QRCode.prototype.makeImage = function() {};
    QRCode.prototype.__scKeepCanvas = true;
}

function ensureQrcode(cb) {
    if (typeof QRCode !== 'undefined') {
        patchQrcodeLib();
        if (cb) cb(null);
        return;
    }
    loadScriptOnce('/js/vendor/qrcode.min.js', function(err) {
        if (err) {
            // 懒加载在弱网/代理环境下容易偶发失败，重试一次再判定
            loadScriptOnce('/js/vendor/qrcode.min.js', function(err2) {
                if (!err2) patchQrcodeLib();
                if (cb) cb(err2 || null);
            });
            return;
        }
        patchQrcodeLib();
        if (cb) cb(null);
    });
}
window.ensureQrcode = ensureQrcode;

var QR_DATA_IMAGE_RE = /^data:image\//i;
var QR_IMAGE_URL_RE = /\.(png|jpe?g|gif|webp|svg)(\?|#|$)/i;

/**
 * 把二维码内容渲染进容器，自动适配内容形态：
 *
 * <ul>
 *   <li>data:image/... 或图片直链：服务端已给出成品图，直接展示，不做二次编码；</li>
 *   <li>普通 URL / 文本：由 qrcode.min.js 在本地编码成图；</li>
 *   <li>库加载失败或编码失败：退化成可点击链接，用户仍可手动打开完成绑定。</li>
 * </ul>
 *
 * @param $wrap   jQuery 容器
 * @param content 二维码内容
 * @param onFail  失败回调 onFail(reason)，reason 取 'lib'（库加载失败）
 *                / 'encode'（编码失败）/ 'image'（图片加载失败）
 * @return 容器存在且内容非空时返回 true
 */
function renderQrcodeInto($wrap, content, onFail) {
    if (!$wrap || !$wrap.length || !content) return false;

    var fallback = function(reason) {
        if (!$wrap.length) return;
        var style = 'font-size:12px;padding:10px;word-break:break-all;line-height:1.6';
        var html = /^https?:\/\//i.test(content)
            ? '<a href="' + escapeHtmlAttr(content) + '" target="_blank" rel="noopener noreferrer" style="' + style + '">'
              + escapeHtml(content) + '</a>'
            : '<span style="' + style + ';color:#666">' + escapeHtml(content) + '</span>';
        $wrap.html(html);
        if (onFail) onFail(reason);
    };

    // 服务端直接给图：二次编码必然失败（图片数据远超二维码容量），直接展示
    if (QR_DATA_IMAGE_RE.test(content) || QR_IMAGE_URL_RE.test(content)) {
        var $img = $('<img>').attr('alt', 'QR Code')
            .css({ width: '180px', height: '180px', display: 'block' })
            .on('error', function() { fallback('image'); });
        $wrap.html('').append($img);
        $img.attr('src', content);
        return true;
    }

    $wrap.html('');
    ensureQrcode(function(err) {
        if (!$wrap.length) return;
        if (err || typeof QRCode === 'undefined') {
            fallback('lib');
            return;
        }
        try {
            new QRCode($wrap[0], { text: content, width: 180, height: 180 });
        } catch (e) {
            console.warn('[qrcode] encode failed:', e && e.message);
            fallback('encode');
        }
    });
    return true;
}
window.renderQrcodeInto = renderQrcodeInto;
