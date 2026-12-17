/* Tool result formatting registry and specialized renderers. */
/* Depends on chat runtime helpers (escapeHtml, task lookup, Markdown/highlight helpers). */
/* ===== Tool Body Renderer Registry =====
   工具结果渲染注册表：按 toolName 注册专用渲染器，解耦硬编码的 if-else。
   renderer(bodyEl, text, args) 渲染成功返回 true；返回 falsy 则由调用方做纯文本兜底。
   新增工具的专用展示只需 window._toolRenderers[name] = fn，无需改动主流程。 */
window._toolRenderers = window._toolRenderers || {};

/* edit：git-diff 风格逐行着色 + 行号 */
window._toolRenderers.edit = function(bodyEl, text, args, meta) {
    var isError = !!(meta && meta.isError);
    var diff = (args && typeof args.diff === 'string') ? args.diff : null;
    var result = (typeof text === 'string') ? text : null;
    if (!diff && result && result.startsWith('---')) { diff = result; result = null; }
    if (!diff && !result) return false;
    bodyEl.classList.add('tool-body-diff');

    var lines = (diff || '').split('\n');
    var html = '';
    var oldLineNo = 0, newLineNo = 0;
    var hunkRe = /^@@\s+-(\d+)(?:,\d+)?\s+\+(\d+)(?:,\d+)?\s+@@/;

    for (var i = 0; diff && i < lines.length; i++) {
        var rawLine = lines[i];
        var line = escapeHtml(rawLine);

        if (rawLine.startsWith('+++') || rawLine.startsWith('---')) {
            html += '<div class="git-diff-line git-line-head">'
                + '<span class="git-line-num"></span>'
                + '<span class="git-line-num"></span>'
                + '<span class="git-line-text">' + line + '</span></div>';
        } else if (rawLine.startsWith('@@')) {
            var m = rawLine.match(hunkRe);
            if (m) {
                oldLineNo = parseInt(m[1], 10);
                newLineNo = parseInt(m[2], 10);
            }
            html += '<div class="git-diff-line git-line-hunk">'
                + '<span class="git-line-num"></span>'
                + '<span class="git-line-num"></span>'
                + '<span class="git-line-text">' + line + '</span></div>';
        } else if (rawLine.startsWith('+')) {
            html += '<div class="git-diff-line git-line-add">'
                + '<span class="git-line-num"></span>'
                + '<span class="git-line-num">' + (newLineNo++) + '</span>'
                + '<span class="git-line-text">' + line + '</span></div>';
        } else if (rawLine.startsWith('-')) {
            html += '<div class="git-diff-line git-line-del">'
                + '<span class="git-line-num">' + (oldLineNo++) + '</span>'
                + '<span class="git-line-num"></span>'
                + '<span class="git-line-text">' + line + '</span></div>';
        } else {
            html += '<div class="git-diff-line git-line-ctx">'
                + '<span class="git-line-num">' + (oldLineNo++) + '</span>'
                + '<span class="git-line-num">' + (newLineNo++) + '</span>'
                + '<span class="git-line-text">' + line + '</span></div>';
        }
    }
    // 输出段：成功时仅展示 diff（结果提示与改动重复，显示冗余，已隐藏）；
    // 仅在出错时渲染错误信息，避免编辑失败时卡片体空白。
    // 成败取 payload.isError（工具返回 ToolResult.error），不解析提示文案。
    if (result && result !== diff) {
        if (isError) {
            html += '<div class="edit-result is-error">'
                + '<span class="edit-result-label"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M10.29 3.86L1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"></path><line x1="12" y1="9" x2="12" y2="13"></line><line x1="12" y1="17" x2="12.01" y2="17"></line></svg> ' + I18n.t('msg.failed') + '</span>'
                + '<span class="edit-result-text">' + escapeHtml(result) + '</span></div>';
        }
    }
    bodyEl.innerHTML = html;
    return true;
};

/* write / read：按 file_path 推断语言，hljs 语法高亮（hljs 按需加载） */
function renderHighlightedFile(bodyEl, text, args) {
    if (!text) return false;
    var filePath = (args && args.file_path) || '';
    var lang = (typeof window.guessLang === 'function') ? window.guessLang(filePath) : '';
    bodyEl.classList.add('tool-body-code');
    function applyHighlight() {
        if (!(lang && typeof hljs !== 'undefined')) {
            bodyEl.textContent = text;
            return;
        }
        try {
            var highlighted = hljs.highlight(text, { language: lang, ignoreIllegals: true });
            bodyEl.innerHTML = '<pre class="tool-code-pre"><code class="hljs">' + highlighted.value + '</code></pre>';
        } catch (e) {
            bodyEl.textContent = text;
        }
    }
    if (lang && typeof hljs === 'undefined' && typeof ensureHljs === 'function') {
        // 先纯文本占位，库就绪后升级高亮（不阻塞工具卡展示）
        bodyEl.textContent = text;
        ensureHljs(function(err) {
            if (!err) applyHighlight();
        });
        return true;
    }
    if (lang && typeof hljs !== 'undefined') {
        applyHighlight();
        return true;
    }
    return false;
}
window._toolRenderers.write = renderHighlightedFile;
window._toolRenderers.read = renderHighlightedFile;

/* grep：按 '路径:行号: 内容' 逐行解析，同一文件归组，行号高亮、内容等宽。
   命中"未找到结果。"等非结果文本则交还兜底。 */
window._toolRenderers.grep = function(bodyEl, text, args) {
    if (!text) return false;
    var lineRe = /^(.*?):(\d+):\s?(.*)$/;
    var lines = text.split('\n');
    var groups = [];
    var index = {};
    var matched = 0;
    for (var i = 0; i < lines.length; i++) {
        var raw = lines[i];
        if (!raw) continue;
        var m = raw.match(lineRe);
        if (!m) {
            if (groups.length && (raw.indexOf('\u672a\u5b8c') >= 0 || raw.indexOf('\u8b66\u544a') >= 0 || raw.indexOf('\u622a\u65ad') >= 0)) {
                groups[groups.length - 1].note = (groups[groups.length - 1].note || '') + raw + ' ';
            }
            continue;
        }
        matched++;
        var p = m[1];
        if (!(p in index)) { index[p] = groups.length; groups.push({ path: p, hits: [] }); }
        groups[index[p]].hits.push({ ln: m[2], content: m[3] });
    }
    if (matched === 0) return false;
    var html = '<div class="grep-result">';
    var totalHits = 0;
    groups.forEach(function(g) { totalHits += g.hits.length; });
    html += '<div class="tool-summary">' + I18n.t('msg.grepSummary', {files: groups.length, hits: totalHits}) + '</div>';
    groups.forEach(function(g) {
        html += '<div class="grep-file"><span class="grep-file-icon"><svg width="14" height="14" viewBox="0 0 16 16" fill="none"><path d="M4 1.5h4.75L12.5 5.75V13.5a1 1 0 01-1 1H4a1 1 0 01-1-1V2.5a1 1 0 011-1z" stroke="currentColor" stroke-width="1" stroke-linejoin="round"/><path d="M8.75 1.5v4.25H12.5" stroke="currentColor" stroke-width="1" stroke-linejoin="round"/></svg></span>' + escapeHtml(g.path) + '</div>';
        g.hits.forEach(function(h) {
            html += '<div class="grep-hit"><span class="grep-ln">' + escapeHtml(h.ln) + '</span>'
                + '<span class="grep-code">' + escapeHtml(h.content) + '</span></div>';
        });
        if (g.note) html += '<div class="grep-note">' + escapeHtml(g.note.trim()) + '</div>';
    });
    html += '</div>';
    bodyEl.innerHTML = html;
    return true;
};

/* glob / ls：按 '[FILE] path' / '[DIR] path/' 解析为带图标的文件列表；
   ls 递归 tree（缩进 + 树形字符）走兜底等宽展示，避免破坏对齐。 */
function renderFileListing(bodyEl, text, args) {
    if (!text) return false;
    if (text.indexOf('\u672a\u627e\u5230') >= 0 && text.indexOf('[') < 0) return false;
    var lines = text.split('\n');
    var entryRe = /^\[(FILE|DIR)\]\s+(.*)$/;
    var items = [];
    var hasTree = false;
    for (var i = 0; i < lines.length; i++) {
        var raw = lines[i];
        if (!raw) continue;
        var m = raw.match(entryRe);
        if (m) { items.push({ dir: m[1] === 'DIR', path: m[2] }); }
        else if (/[\u2502\u251c\u2514]/.test(raw)) { hasTree = true; break; }
    }
    if (hasTree || items.length === 0) return false;
    var html = '<div class="file-listing"><div class="tool-summary">' + I18n.t('msg.itemCount', {count: items.length}) + '</div>';
    items.forEach(function(it) {
        var icon = it.dir
            ? '<svg width="14" height="14" viewBox="0 0 16 16" fill="none"><path d="M2 4a1 1 0 011-1h3.5l1.5 1.5H13a1 1 0 011 1V12a1 1 0 01-1 1H3a1 1 0 01-1-1V4z" stroke="currentColor" stroke-width="1" stroke-linejoin="round"/></svg>'
            : '<svg width="14" height="14" viewBox="0 0 16 16" fill="none"><path d="M4 1.5h4.75L12.5 5.75V13.5a1 1 0 01-1 1H4a1 1 0 01-1-1V2.5a1 1 0 011-1z" stroke="currentColor" stroke-width="1" stroke-linejoin="round"/><path d="M8.75 1.5v4.25H12.5" stroke="currentColor" stroke-width="1" stroke-linejoin="round"/></svg>';
        html += '<div class="file-entry' + (it.dir ? ' is-dir' : '') + '">'
            + '<span class="file-entry-icon">' + icon + '</span>'
            + '<span class="file-entry-path">' + escapeHtml(it.path) + '</span></div>';
    });
    html += '</div>';
    bodyEl.innerHTML = html;
    return true;
}
window._toolRenderers.glob = renderFileListing;
window._toolRenderers.ls = renderFileListing;

/* ===== bash 系列工具（bash / bash_start / bash_wait / bash_stdin / bash_stop）=====
   全部按同一套终端风格展示入参：头部摘要、tool.start 执行中占位、tool.end 结果体三处共用
   formatBashInvoke 的解析结果，保证同一次调用在各阶段呈现一致。 */
function isBashTool(toolName) {
    var name = String(toolName || '').toLowerCase();
    return name === 'bash' || name.indexOf('bash_') === 0;
}

function formatBashMillis(v) {
    if (v == null || v === '' || !(Number(v) > 0)) return '';
    var n = Number(v);
    return n >= 60000 ? (n / 60000) + 'm' : (n / 1000) + 's';
}

/* 解析 bash 系列入参为 { text, notes[] }：text 为主命令行内容（保留换行），
   notes 为附注（超时 / 会话 / 工作目录等）。无可展示入参时返回 null，交调用方兜底。 */
function formatBashInvoke(toolName, args) {
    if (!args || typeof args !== 'object') return null;
    var name = String(toolName || '').toLowerCase();
    var notes = [];
    function pushNote(label, v) { if (v != null && v !== '') notes.push(label + ' ' + v); }
    var text = '';
    if (name === 'bash' || name === 'bash_start') {
        if (!args.command) return null;
        text = String(args.command);
        pushNote('cwd', args.workdir);
        pushNote('timeout', formatBashMillis(args.timeout));
        pushNote('yield', formatBashMillis(args.yield_time_ms));
        pushNote('hard timeout', formatBashMillis(args.hard_timeout_ms));
    } else if (name === 'bash_stdin') {
        text = 'stdin' + (args.chars != null && args.chars !== '' ? ' ' + String(args.chars) : '');
        pushNote('session', args.session_id);
        pushNote('yield', formatBashMillis(args.yield_time_ms));
    } else if (name === 'bash_wait') {
        text = 'wait' + (args.session_id ? ' ' + args.session_id : '');
        pushNote('yield', formatBashMillis(args.yield_time_ms));
    } else if (name === 'bash_stop') {
        text = 'stop' + (args.session_id ? ' ' + args.session_id : '');
        pushNote('reason', args.reason);
    } else if (name.indexOf('bash_') === 0) {
        // 未知的 bash_ 系列工具：优先 command，否则退化为通用参数串
        text = args.command ? String(args.command) : formatToolArgsStr(args);
        pushNote('session', args.session_id);
    } else {
        return null;
    }
    if (!text) return null;
    return { text: text, notes: notes };
}

/* 紧凑终端风格输出块：命令行 + 附注 + 输出，保留换行但不增加命令/输出分隔线 */
function buildBashOutputHtml(toolName, args, outputText) {
    var invoke = formatBashInvoke(toolName, args);
    var html = '<div class="bash-output">';
    if (invoke) {
        html += '<div class="bash-cmd"><span class="bash-prompt">$</span> ' + escapeHtml(invoke.text);
        if (invoke.notes.length) {
            html += ' <span class="bash-timeout"># ' + escapeHtml(invoke.notes.join(' · ')) + '</span>';
        }
        html += '</div>';
    }
    html += '<pre class="bash-stdout">' + escapeHtml(outputText) + '</pre>';
    html += '</div>';
    return html;
}

function makeBashToolRenderer(toolName) {
    return function(bodyEl, text, args) {
        bodyEl.classList.add('tool-body-terminal');
        bodyEl.innerHTML = buildBashOutputHtml(toolName, args, text || '(' + I18n.t('msg.noOutput') + ')');
        return true;
    };
}
['bash', 'bash_start', 'bash_wait', 'bash_stdin', 'bash_stop'].forEach(function(bashToolName) {
    window._toolRenderers[bashToolName] = makeBashToolRenderer(bashToolName);
});

/* todowrite / todoread：内容为 markdown 任务清单，按 markdown 语法高亮展示原文（不做 HTML 渲染，保留 #、-、[ ] 等原始符号）。
   todowrite 优先取入参 todos（提交的清单原文），todoread 取返回值 text。 */
function renderTodoMarkdown(bodyEl, text, args) {
    var md = (args && typeof args.todos === 'string' && args.todos.trim()) ? args.todos : text;
    if (!md || typeof md !== 'string' || !md.trim()) return false;
    var inner;
    if (typeof hljs !== 'undefined') {
        try { inner = hljs.highlight(md, { language: 'markdown' }).value; } catch(e) {}
    }
    if (!inner) inner = md.replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');
    bodyEl.classList.add('tool-body-todo');
    bodyEl.innerHTML = '<pre class="tool-code-pre"><code class="hljs language-markdown">' + inner + '</code></pre>';
    return true;
}
window._toolRenderers.todowrite = renderTodoMarkdown;
window._toolRenderers.todoread = renderTodoMarkdown;

/* ===== 计划工具（create_plan / update_plan_progress / revise_plan）=====
   参数来自 solon-ai-agent PlanTalent：create_plan(steps)、update_plan_progress(next_plan_index)、
   revise_plan(new_steps, from_index)。返回文本是写给模型的（「请开始执行第一步」等），
   展开后改为展示步骤本身；头部只放计数与步号，固定词用英文，不走 i18n、不用符号字符。 */

/* 步骤清洗：与后端 PlanTalent.cleanPlans 一致（去序号前缀、** 与 `、末尾标点，丢空行），
   保证头部计数与后端实际采用的步数相同。文本协议下 steps 可能是 JSON 字符串，先解析一次。 */
function cleanPlanSteps(steps) {
    if (typeof steps === 'string') {
        try { steps = JSON.parse(steps); } catch (e) { return []; }
    }
    if (!Array.isArray(steps)) return [];
    var out = [];
    steps.forEach(function(s) {
        var t = String(s == null ? '' : s)
            .replace(/^[\d.\-\s*]+/, '')
            .replace(/\*\*/g, '')
            .replace(/`/g, '')
            .trim()
            .replace(/[.。,，]$/, '');
        if (t) out.push(t);
    });
    return out;
}

function formatPlanStepCount(n) {
    return n + (n === 1 ? ' step' : ' steps');
}

/* 步号参数：缺失或非法按 1（后端缺失按 0 再收敛到不小于 1） */
function planStepIndexOf(v) {
    var n = parseInt(v, 10);
    return (isNaN(n) || n < 1) ? 1 : n;
}

/* 编号步骤列表；start 为首项编号（revise_plan 从 from_index 起） */
function renderPlanStepList(bodyEl, steps, start) {
    var ol = document.createElement('ol');
    ol.className = 'plan-step-list';
    if (start > 1) ol.setAttribute('start', String(start));
    steps.forEach(function(s) {
        var li = document.createElement('li');
        li.textContent = s;
        ol.appendChild(li);
    });
    bodyEl.innerHTML = '';
    bodyEl.appendChild(ol);
}

/* create_plan：清洗后不足 2 步时后端会忽略计划模式，此时照原文显示，不冒充一个计划 */
window._toolRenderers.create_plan = function(bodyEl, text, args, meta) {
    if (meta && meta.isError) return false;
    var steps = cleanPlanSteps(args && args.steps);
    if (steps.length < 2) return false;
    renderPlanStepList(bodyEl, steps, 1);
    return true;
};

/* revise_plan：展示替换进来的新步骤，编号从 from_index 起；没有有效步骤（计划不变）时照原文显示 */
window._toolRenderers.revise_plan = function(bodyEl, text, args, meta) {
    if (meta && meta.isError) return false;
    var steps = cleanPlanSteps(args && args.new_steps);
    if (!steps.length) return false;
    renderPlanStepList(bodyEl, steps, planStepIndexOf(args.from_index));
    return true;
};

/* task_wait / task_stop 的结果：按任务报告（meta.taskReport）每个任务一行「状态词 + 代理名 + 描述」。
   纯文字，样式沿用卡片正文：不用彩色文字、图标字体或符号字符。
   点一行滚到对应的任务卡片（跨轮任务的卡片可能在很靠上的旧消息里）。
   没有报告（没有可等的任务、找不到任务等）时返回 false，由调用方照原文显示。 */
var TASK_REPORT_STATUS_KEYS = { done: 'msg.taskReportDone', error: 'msg.taskReportFailed', interrupted: 'msg.taskReportStopped', background: 'msg.taskReportPending' };

function renderTaskReport(bodyEl, text, args, meta) {
    var report = meta && meta.taskReport;
    if (!Array.isArray(report) || !report.length) return false;
    var list = document.createElement('ul');
    list.className = 'task-report-list';
    report.forEach(function(item) {
        if (!item) return;
        var status = taskStatusOfReportItem(item);
        var li = document.createElement('li');
        li.className = 'task-report-item is-' + status;
        li.innerHTML = '<span class="task-report-status">' + escapeHtml(I18n.t(TASK_REPORT_STATUS_KEYS[status])) + '</span>'
            + (item.agentName ? '<span class="task-report-agent">' + escapeHtml(item.agentName) + '</span>' : '')
            + '<span class="task-report-desc">' + escapeHtml(item.description || '') + '</span>';
        if (item.taskId) {
            li.setAttribute('role', 'link');
            li.setAttribute('tabindex', '0');
            var jump = function(e) {
                e.stopPropagation();
                var group = findTaskGroupElById(item.taskId);
                var header = group && $(group).find('.task-group-header')[0];
                if (!header) return;
                group.scrollIntoView({ block: 'center', behavior: 'smooth' });
                header.focus({ preventScroll: true });
            };
            $(li).on('click', jump).on('keydown', function(e) {
                if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); jump(e); }
            });
        }
        list.appendChild(li);
    });
    if (!list.childNodes.length) return false;
    bodyEl.innerHTML = '';
    bodyEl.appendChild(list);
    return true;
}
window._toolRenderers.task_wait = renderTaskReport;
window._toolRenderers.task_stop = renderTaskReport;

/* 分发：命中专用 renderer 且渲染成功返回 true，否则交由调用方做纯文本兜底 */
function renderToolBody(bodyEl, toolName, text, args, meta) {
    var renderer = window._toolRenderers[toolName];
    // 未登记的 bash_ 系列工具（后续新增的）同样按终端风格渲染
    if (typeof renderer !== 'function' && isBashTool(toolName)) renderer = makeBashToolRenderer(toolName);
    if (typeof renderer === 'function') {
        try {
            if (renderer(bodyEl, text, args, meta)) return true;
        } catch(e) {
            console.warn('[toolRenderer] renderer "' + toolName + '" threw:', e);
        }
    }
    return false;
}
