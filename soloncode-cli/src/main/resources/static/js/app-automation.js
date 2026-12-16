/* 工作区自动任务：模块内二级编辑；查看对话直接复用聊天消息列表（含流式）。 */
(function () {
    'use strict';
    var nav = document.getElementById('automationNavBtn');
    var badge = document.getElementById('automationBadge');
    var manager = window.ManagementViewer;
    var viewer = document.getElementById('managementViewer');
    var content = document.getElementById('managementViewerContent');
    var label = document.getElementById('moduleViewTitle');
    var newView = document.getElementById('newChatView');
    var chatView = document.getElementById('chatView');
    var tasks = [];
    var detailId = null;
    var viewVersion = 0;
    var detailVersion = 0;
    var NEW_ID = '__new__';

    function esc(v) {
        return v == null ? '' : String(v).replace(/&/g, '&amp;').replace(/</g, '&lt;')
            .replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }
    function toast(msg, type) {
        if (window.showToast) window.showToast(msg, type || 'info');
        else if (window.layer && layer.msg) layer.msg(msg);
    }
    function fail(e) { toast(e.message || I18n.t('toast.operateFailed'), 'error'); }
    function api(method, path, data) {
        var options = {method: method, headers: {'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8'}};
        if (data) options.body = new URLSearchParams(data).toString();
        return fetch(path, options).then(function (r) { return r.json(); }).then(function (res) {
            if (!res || res.code !== 200) throw new Error((res && res.description) || I18n.t('toast.operateFailed'));
            return res.data;
        });
    }
    function show() {
        if (!viewer || !manager) return;
        manager.open('automation', I18n.t('loop.title'), function () {
            viewVersion++;
            detailVersion++;
            detailId = null;
            if (newView) newView.style.display = 'none';
            if (chatView) chatView.style.display = 'none';
            render();
            load();
        });
    }
    function hide() {
        if (!viewer || !content.querySelector('.automation-page')) return;
        viewVersion++;
        detailVersion++;
        if (manager) manager.close('automation');
    }
    function cronToText(cron) {
        var v = cronToVisual(cron);
        if (v) return visualToText(v);
        return 'cron: ' + cron;
    }
    function scheduleText(t) {
        if (t.cron) return cronToText(t.cron);
        return I18n.t('loop.every', {n: t.intervalMinutes || 5});
    }
    // Fullscreen/close belong to the independent header; add belongs to the list toolbar.
    function render() {
        if (!content) return;
        content.innerHTML = '<div class="module-surface"><div class="automation-page module-page" data-od-id="automation-module"><div class="module-list-toolbar"><div class="module-list-description" data-i18n="automation.subtitle">' + esc(I18n.t('automation.subtitle')) + '</div><div class="module-list-actions"><button type="button" class="settings-add-btn has-icon" id="automationAddBtn" title="' + esc(I18n.t('centerViewer.newAutomation')) + '" data-i18n-title="centerViewer.newAutomation"><svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M12 5v14M5 12h14"/></svg><span data-i18n="centerViewer.newAutomation">' + esc(I18n.t('centerViewer.newAutomation')) + '</span></button></div></div><div id="autoList" class="automation-list"></div><div id="automationDetail" class="automation-detail module-detail-host" style="display:none"></div></div></div>';
        document.getElementById('automationAddBtn').onclick = function () { openDetail(NEW_ID); };
        renderList();
    }
    function displayTitle(t) {
        // 有标题时始终展示用户填写的标题；旧任务缺标题时回退提示词。
        return t.name && t.name.trim() ? t.name : (t.prompt || I18n.t('automation.defaultName'));
    }
    function formHtml(t) {
        var cronVal = t.cron || '';
        var intervalVal = t.intervalMinutes || 5;
        return '<div class="mem-row-body"><div class="automation-form mem-form">' +
            '<div class="automation-title-field"><label for="autoTaskTitle">' + esc(I18n.t('automation.titleLabel')) + '</label>' +
            '<input id="autoTaskTitle" class="auto-title" type="text" maxlength="80" required autocomplete="off" value="' + esc(t.name || '') + '" placeholder="' + esc(I18n.t('automation.titlePlaceholder')) + '"></div>' +
            '<div class="automation-prompt-field"><label for="autoTaskPrompt">' + esc(I18n.t('loop.taskDesc')) + '</label>' +
            '<div class="auto-input-box">' +
            '<textarea id="autoTaskPrompt" class="auto-prompt" rows="5" aria-label="' + esc(I18n.t('loop.taskDesc')) + '" placeholder="' + I18n.t('automation.promptPlaceholder') + '">' + esc(t.prompt || '') + '</textarea>' +
            // / @ $ 补全框：与输入面板同一套实现（app-history.js 的 CmdComplete），打开时改 fixed 定位避免被列表裁掉
            '<div class="cmd-complete auto-cmd-complete"></div>' +
            '<div class="input-toolbar"><div class="toolbar-left">' +
            selHtml('agent', t.agentName || '', I18n.t('automation.agentPlaceholder')) +
            selHtml('model', t.modelName || '', I18n.t('automation.modelPlaceholder')) +
            selHtml('skills', (t.skills || []).join(','), I18n.t('chatcap.skills')) +
            selHtml('mcps', (t.mcps || []).join(','), I18n.t('chatcap.mcp')) +
            scheduleSelHtml(cronVal, intervalVal) +
            '</div></div></div>' +
            '<div class="form-actions form-actions-end">' +
            (t.id ? '<button class="settings-form-action-btn danger auto-delete" type="button"><svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polyline points="3 6 5 6 21 6"/><path d="M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6m3 0V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2"/><line x1="10" y1="11" x2="10" y2="17"/><line x1="14" y1="11" x2="14" y2="17"/></svg> ' + I18n.t('common.delete') + '</button>' : '') +
            '<button class="btn-primary auto-save" type="button">' + I18n.t('common.save') + '</button>' +
            '<button class="btn-secondary auto-cancel" type="button">' + I18n.t('common.cancel') + '</button>' +
            '</div></div></div></div>';
    }
    // 输入面板式内联选择器（复用 toolbar-selector-group / model-dropdown 样式：图标 + 名称 + 箭头，hover 显背景）
    // getModelItem/getAgentItem：row 私有数据（存 data-* 属性，行重建不丢失）；setXxx 同步回写
    var SVG_AGENT_ICON = '<svg class="toolbar-setting-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="8" r="4"/><path d="M4 21a8 8 0 0 1 16 0"/><path d="M19 3v4M17 5h4"/></svg>';
    var SVG_MODEL_ICON = '<svg class="toolbar-setting-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 2a2 2 0 0 1 2 2c0 .74-.4 1.39-1 1.73V7h1a7 7 0 0 1 7 7h1a1 1 0 0 1 1 1v3a1 1 0 0 1-1 1h-1.27a7 7 0 0 1-12.46 0H6a1 1 0 0 1-1-1v-3a1 1 0 0 1 1-1h1a7 7 0 0 1 7-7h1V5.73A2 2 0 0 1 12 2z"/><circle cx="8" cy="14" r="1"/><circle cx="16" cy="14" r="1"/></svg>';
    var SVG_SKILL_ICON = '<svg class="toolbar-setting-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 3l2.1 5.1L19 10l-4.9 1.9L12 17l-2.1-5.1L5 10l4.9-1.9z"/><path d="M18 16l.9 2.1L21 19l-2.1.9L18 22l-.9-2.1L15 19l2.1-.9z"/></svg>';
    var SVG_MCP_ICON = '<svg class="toolbar-setting-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M9 7V3M15 7V3"/><rect x="5" y="7" width="14" height="8" rx="2"/><path d="M12 15v3a3 3 0 0 0 6 0v-2"/></svg>';
    var SVG_SCHEDULE_ICON = '<svg class="toolbar-setting-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="13" r="8"/><path d="M12 9v4l2.5 1.5M7 3 5 5M17 3l2 2M9 21h6"/></svg>';
    // ===== 定时定点（可视化 cron）=====
    // 后端 java-cron 为 Quartz 语义：周几 1=周日 … 7=周六（SUN=1, MON=2, ... SAT=7）
    var DOW_KEYS = ['sun', 'mon', 'tue', 'wed', 'thu', 'fri', 'sat'];
    var DOW_CRON = {sun: 1, mon: 2, tue: 3, wed: 4, thu: 5, fri: 6, sat: 7};
    // 可视化状态 → cron（7 位：秒 分 时 日 月 周 年）；周几至少保留一个由 UI 防呆保证
    function visualToCron(v) {
        var parts = String(v.time || '09:00').split(':');
        var hh = parseInt(parts[0], 10); var mm = parseInt(parts[1] || '0', 10);
        if (!(hh >= 0 && hh <= 23) || !(mm >= 0 && mm <= 59)) return '';
        var sec = '0', hour = String(hh), minute = String(mm);
        if (v.freq === 'monthly') {
            var day = parseInt(v.dom, 10);
            if (!(day >= 1 && day <= 31)) return '';
            return [sec, minute, hour, String(day), '*', '?', '*'].join(' ');
        }
        if (v.freq === 'weekly') {
            var dows = (v.days || []).map(function (d) { return DOW_CRON[d]; }).filter(function (n) { return !!n; }).sort(function (a, b) { return a - b; });
            if (!dows.length) return '';
            return [sec, minute, hour, '?', '*', dows.join(','), '*'].join(' ');
        }
        return [sec, minute, hour, '*', '*', '?', '*'].join(' ');
    }
    // cron → 可视化状态（仅识别可视化可生成的三种形态；步进、区间、L 等高级表达式返回 null → 停在 Cron Tab）
    function cronToVisual(cron) {
        var f = String(cron || '').trim().split(/\s+/);
        if (f.length !== 7 || f[0] !== '0' || f[6] !== '*') return null;
        var hour = parseInt(f[2], 10), minute = parseInt(f[1], 10);
        if (!(hour >= 0 && hour <= 23) || !(minute >= 0 && minute <= 59)) return null;
        var time = (hour < 10 ? '0' : '') + hour + ':' + (minute < 10 ? '0' : '') + minute;
        if (f[3] === '*' && f[4] === '*' && f[5] === '?' ) {
            return {freq: 'daily', time: time};
        }
        if (f[3] === '?' && f[4] === '*' && f[5] !== '*' && f[5] !== '?') {
            var days = [];
            var toks = f[5].split(',');
            for (var i = 0; i < toks.length; i++) {
                var n = parseInt(toks[i], 10);
                if (!(n >= 1 && n <= 7)) return null;
                var hit = false;
                for (var k in DOW_CRON) if (DOW_CRON[k] === n) { days.push(k); hit = true; break; }
                if (!hit) return null;
            }
            if (!days.length) return null;
            return {freq: 'weekly', time: time, days: days};
        }
        if (f[3] !== '*' && f[3] !== '?' && f[4] === '*' && f[5] === '?') {
            var dom = parseInt(f[3], 10);
            if (!(dom >= 1 && dom <= 31)) return null;
            return {freq: 'monthly', time: time, dom: dom};
        }
        return null;
    }
    // 可视化状态 → 摘要文案（触发器与行头共用）
    function visualToText(v) {
        if (v.freq === 'weekly') {
            var names = (v.days || []).slice().sort(function (a, b) { return DOW_KEYS.indexOf(a) - DOW_KEYS.indexOf(b); })
                .map(function (d) { return I18n.t('loop.dow.' + d); });
            return I18n.t('loop.scheduleSummary.weekly', {days: names.join(I18n.t('loop.dayJoinSep')), time: v.time});
        }
        if (v.freq === 'monthly') return I18n.t('loop.scheduleSummary.monthly', {day: v.dom, time: v.time});
        return I18n.t('loop.scheduleSummary.daily', {time: v.time});
    }
    function scheduleSummary(cron, interval) {
        if (cron) {
            var v = cronToVisual(cron);
            if (v) return visualToText(v);
            return 'cron: ' + cron;
        }
        return I18n.t('loop.every', {n: interval || 5});
    }
    // 拆 loop.everyRunOnce 模板（如 "每隔{n}分钟执行一次"）的前后缀，供浮层行内句式 "每隔 [5] 分钟执行一次" 使用；
    // 哨兵字符避免与真实内容冲突，ja 等语言前缀可能为空字符串。
    function everyParts() {
        var parts = String(I18n.t('loop.everyRunOnce', {n: '\u0000'})).split('\u0000');
        return { pre: parts[0] || '', post: parts[1] || '' };
    }
    // Cron 快捷模板：单行 3 个即可（间隔/天/周各一，够示意且不换行）；全部保留在可视化解析集内无意义——
    // 点击行为只填充表达式、不跳 Tab，日常类频率由“定时定点”面板承担
    var CRON_TEMPLATES = [
        {key: 'loop.cronEvery2h', cron: '0 0 */2 * * ? *'},
        {key: 'loop.cronDaily22', cron: '0 0 22 * * ? *'},
        {key: 'loop.cronWeeklyMon', cron: '0 0 0 ? * 2 *'}
    ];
    function scheduleSelHtml(cron, interval) {
        var isCron = !!cron;
        var visual = cron ? cronToVisual(cron) : null;
        var isVisual = !!visual;
        var summary = scheduleSummary(cron, interval);
        var ev = everyParts();
        var v = visual || {freq: 'daily', time: '09:00', days: ['mon'], dom: 1};
        var dowBtns = DOW_KEYS.map(function (d) {
            var on = (v.days || []).indexOf(d) !== -1;
            return '<button type="button" class="' + (on ? 'active' : '') + '" data-dow="' + d + '" aria-label="' + esc(I18n.t('loop.dow.' + d)) + '">' + esc(I18n.t('loop.dow.' + d)) + '</button>';
        }).join('');
        return '<div class="toolbar-selector-group auto-schedule-group">' + SVG_SCHEDULE_ICON +
            '<div class="model-selector auto-select auto-schedule-select" data-kind="schedule">' +
            '<div class="model-selector-current auto-select-current" tabindex="0" role="button" aria-label="' + esc(I18n.t('loop.scheduleMethod')) + '">' +
            '<span class="model-name auto-schedule-summary">' + esc(summary) + '</span><i class="layui-icon layui-icon-down model-arrow"></i></div>' +
            '<div class="model-dropdown auto-schedule-pop">' +
            '<div class="auto-schedule-title">' + I18n.t('loop.scheduleMethod') + '</div>' +
            '<div class="auto-schedule-tabs"><button type="button" class="auto-schedule-tab' + (!isCron ? ' active' : '') + '" data-schedule="interval">' + I18n.t('loop.fixedInterval') + '</button><button type="button" class="auto-schedule-tab' + (isVisual ? ' active' : '') + '" data-schedule="visual">' + I18n.t('loop.visual') + '</button><button type="button" class="auto-schedule-tab' + (isCron && !isVisual ? ' active' : '') + '" data-schedule="cron">' + I18n.t('loop.cronExpression') + '</button></div>' +
            '<div class="auto-schedule-panel auto-schedule-interval' + (!isCron ? '' : ' hidden') + '"><div class="auto-schedule-line"><span class="auto-interval-pre">' + esc(ev.pre) + '</span><input type="number" class="auto-interval" min="1" value="' + esc(interval) + '"/><span>' + esc(ev.post) + '</span></div><div class="model-option-pills auto-interval-pills"><button type="button" data-minutes="1">1</button><button type="button" data-minutes="5">5</button><button type="button" data-minutes="15">15</button><button type="button" data-minutes="30">30</button><button type="button" data-minutes="60">60</button></div></div>' +
            '<div class="auto-schedule-panel auto-schedule-visual' + (isVisual ? '' : ' hidden') + '">' +
            '<div class="auto-visual-row"><span class="auto-visual-label">' + I18n.t('loop.repeat') + '</span><div class="model-option-pills auto-repeat-pills">' +
            ['daily', 'weekly', 'monthly'].map(function (fq) {
                return '<button type="button" class="' + (v.freq === fq ? 'active' : '') + '" data-freq="' + fq + '">' + I18n.t('loop.' + fq) + '</button>';
            }).join('') + '</div></div>' +
            '<div class="auto-visual-row"><span class="auto-visual-label">' + I18n.t('loop.time') + '</span><input type="time" class="auto-visual-time" value="' + esc(v.time) + '"/></div>' +
            '<div class="auto-visual-row auto-visual-weekly' + (v.freq === 'weekly' ? '' : ' hidden') + '"><span class="auto-visual-label">' + I18n.t('loop.weekly') + '</span><div class="model-option-pills auto-dow-pills">' + dowBtns + '</div></div>' +
            '<div class="auto-visual-row auto-visual-monthly' + (v.freq === 'monthly' ? '' : ' hidden') + '"><span class="auto-visual-label">' + I18n.t('loop.monthly') + '</span><input type="number" class="auto-dom" min="1" max="31" value="' + esc(v.dom || 1) + '"/><span class="auto-dom-suffix">' + I18n.t('loop.dayOfMonthSuffix') + '</span></div></div>' +
            '<div class="auto-schedule-panel auto-schedule-cron' + (isCron && !isVisual ? '' : ' hidden') + '"><input type="text" class="auto-cron" value="' + esc(cron) + '" placeholder="0 */5 * * * ? *" title="' + esc(I18n.t('loop.cronExpression')) + '"/><div class="auto-cron-links"><span class="loop-cron-hint">' + I18n.t('loop.cronExamples') + '</span>' + CRON_TEMPLATES.map(function (tpl) { return '<a class="loop-cron-link" data-cron="' + tpl.cron + '">' + I18n.t(tpl.key) + '</a>'; }).join('') + '</div></div>' +
            '</div></div></div>';
    }
    // 从面板 DOM 读当前可视化状态（预览刷新与保存共用单一数据源）
    function readVisualState(box) {
        var freqBtn = box.querySelector('.auto-repeat-pills button.active');
        var freq = (freqBtn && freqBtn.getAttribute('data-freq')) || 'daily';
        var time = box.querySelector('.auto-visual-time').value || '09:00';
        var days = [];
        box.querySelectorAll('.auto-dow-pills button.active').forEach(function (b) { days.push(b.getAttribute('data-dow')); });
        var dom = parseInt(box.querySelector('.auto-dom').value, 10) || 1;
        return {freq: freq, time: time, days: days.length ? days : ['mon'], dom: dom};
    }
    function selHtml(kind, value, placeholder) {
        var shown = value ? esc(value) : esc(placeholder);
        var icon = kind === 'agent' ? SVG_AGENT_ICON
            : kind === 'skills' ? SVG_SKILL_ICON
            : kind === 'mcps' ? SVG_MCP_ICON : SVG_MODEL_ICON;
        // 技能 / MCP 是多选，与输入面板用同一套条目样式、搜索文案和「不限制」按钮
        var multi = kind === 'skills' || kind === 'mcps';
        var searchPh = multi && window.Capabilities ? window.Capabilities.searchPlaceholder(kind) : I18n.t('automation.search');
        // 技能 / MCP 的底部与输入面板同源（左「添加」、右「不限制」），不再自己拼一份
        var footer = multi
            ? window.Capabilities.footerHtml(kind)
            // 模型选择器底部与输入面板同一份标记（思考模式 + 推理强度），不再各写一套
            : kind === 'model'
                ? '<div class="model-dropdown-footer model-options-footer">' + window.ModelOptions.footerHtml() + '</div>'
                : '';
        return '<div class="toolbar-selector-group auto-select-group">' + icon +
            '<div class="model-selector auto-select' + (multi ? ' cap-multi' : '') + '" data-kind="' + kind + '">' +
            '<div class="model-selector-current auto-select-current" tabindex="0" role="button" aria-label="' + esc(kind === 'agent' ? I18n.t('automation.agent') : kind === 'skills' ? I18n.t('chatcap.skills') : kind === 'mcps' ? I18n.t('chatcap.mcp') : I18n.t('automation.model')) + '">' +
            '<span class="model-name">' + shown + '</span>' +
            '<i class="layui-icon layui-icon-down model-arrow"></i></div>' +
            '<div class="model-dropdown' + (multi ? ' cap-dropdown' : (kind === 'model' ? ' model-options-dropdown' : '')) + '">' +
            '<div class="model-search-wrap"><input type="text" class="model-search-input" placeholder="' + esc(searchPh) + '"/></div>' +
            '<div class="model-dropdown-items"></div>' + footer + '</div></div></div>';
    }
    function setSel(row, kind, value, placeholder) {
        row.setAttribute('data-' + kind, value || '');
        var box = row.querySelector('.auto-select[data-kind=' + kind + ']');
        // 选中值与显示名分开：data-* 存完整值，触发器显示短名，title 保留完整值
        if (box) syncSelTrigger(box, value, placeholder, box.__labelMap);
    }
    function getSel(row, kind) {
        return row.getAttribute('data-' + kind) || '';
    }
    // ===== 技能 / MCP 多选：渲染与标签统一走 app-capabilities.js 的共享实现 =====
    function capLabel(kind, count, placeholder) {
        return window.Capabilities ? window.Capabilities.label(kind, count) : placeholder + (count ? ' ' + count : '');
    }
    function capNormalize(kind, opts) {
        return window.Capabilities ? window.Capabilities.normalize(kind, opts) : [];
    }
    function capItemsHtml(items, selected, query) {
        return window.Capabilities ? window.Capabilities.itemsHtml(items, selected, query) : '';
    }
    function capFilterAvailable(kind, values, items) {
        return window.Capabilities ? window.Capabilities.filterAvailable(kind, values, items) : values;
    }
    // 渲染下拉项：items=[{value,label,desc,html?,title?}]，空值项始终在首位；html 为现成的条目内容（模型项用）
    function renderSelItems(box, items, selected, emptyLabel, emptyDesc) {
        var html = '<div class="model-dropdown-item' + (selected ? '' : ' active') + '" data-value="">' +
            '<span class="model-item-name">' + esc(emptyLabel) + '</span>' +
            (emptyDesc ? '<span class="model-item-desc">' + esc(emptyDesc) + '</span>' : '') + '</div>';
        // value->label 映射：触发器显示短名，但 data-* 里仍存完整值
        var labelMap = {};
        items.forEach(function (it) {
            var cls = it.value === selected ? ' active' : '';
            labelMap[it.value] = it.label;
            html += '<div class="model-dropdown-item' + cls + '" data-value="' + esc(it.value) + '"' +
                (it.search ? ' data-search="' + esc(it.search.toLowerCase()) + '"' : '') +
                (it.title ? ' title="' + esc(it.title) + '"' : '') + '>' +
                (it.html ? it.html :
                    '<span class="model-item-name">' + esc(it.value) + '</span>' +
                    (it.desc ? '<span class="model-item-desc">' + esc(it.desc) + '</span>' : '')) + '</div>';
        });
        if (selected && !items.some(function (x) { return x.value === selected; })) {
            html += '<div class="model-dropdown-item active" data-value="' + esc(selected) + '">' +
                '<span class="model-item-name">' + esc(selected) + '</span></div>';
        }
        box.querySelector('.model-dropdown-items').innerHTML = html;
        box.__labelMap = labelMap;
        box.__emptyLabel = emptyLabel;
        // 回显修正：初始 HTML 用完整 value 打底（编辑既有任务时如此），选项到达后必须
        // 按 labelMap 换成短名，否则触发器一直停在带供应商前缀的完整名上
        syncSelTrigger(box, selected, emptyLabel, labelMap);
        var search = box.querySelector('.model-search-input');
        if (search) search.value = '';
    }
    // 触发器文案/悬停文案：短名上屏、完整值进 title 供溯源
    // 模型选择器额外拼上「思考模式 / 推理强度」（与输入面板 buildTriggerLabel 逐字一致）
    function syncSelTrigger(box, value, emptyLabel, labelMap) {
        var nameEl = box.querySelector('.model-name');
        var displayName = (value && labelMap && labelMap[value]) || value || emptyLabel || '';
        var current = box.querySelector('.auto-select-current');
        var isModel = box.getAttribute('data-kind') === 'model' && !!window.ModelOptions;
        if (!isModel) {
            if (nameEl) nameEl.textContent = displayName;
            if (!current) return;
            if (value) current.setAttribute('title', value);
            else current.removeAttribute('title');
            return;
        }
        var row = box.closest('.automation-row');
        var eff = effectiveOptions(box, row);
        var showDepth = window.ModelOptions.supports(eff.meta);
        if (nameEl) nameEl.textContent = window.ModelOptions.triggerLabel(displayName, eff.effort, eff.thinking, showDepth);
        if (current) current.setAttribute('title', window.ModelOptions.triggerTitle(value || '', eff.effort, eff.thinking, showDepth));
    }
    // 实际生效的思考模式 / 推理强度：
    // 任务未表态（属性为空串）时实际执行走全局默认，界面就显示默认值（与输入面板首屏一致）；
    // 显式 'auto' 保留原样（auto 不高亮具体档位），两者不可合并，否则“点了 auto 又跳回 max”。
    function effectiveOptions(box, row) {
        if (!window.ModelOptions) return {thinking: '', effort: '', meta: null};
        var meta = modelMetaOf(box, row ? getSel(row, 'model') : '');
        var thinking = row ? (row.getAttribute('data-thinking') || '') : '';
        var effort = row ? (row.getAttribute('data-effort') || '') : '';
        if (thinking === '' && box) thinking = box.__defaultThinking || '';
        if (effort === '' && box) effort = window.ModelOptions.clampEffort(box.__defaultEffort || '', meta);
        return {thinking: thinking, effort: effort, meta: meta};
    }
    // ===== 思考模式 / 推理强度：与输入面板同一套标记与绘制，状态存在任务行上 =====
    // 值域与接口一致：'' = 未表态（回退全局默认）、'auto' = 显式跟随默认、其余为具体档位
    function modelMetaOf(box, modelName) {
        var list = box.__models || [];
        // 任务未指定模型时跟随默认模型：用接口返回的 selected 取能力，与输入面板“显示默认模型能力”一致
        var target = modelName || box.__defaultModel || '';
        for (var i = 0; i < list.length; i++) {
            if (list[i].name === target) return list[i];
        }
        return null;
    }
    function paintModelOptions(row) {
        var box = row.querySelector('.auto-select[data-kind=model]');
        if (!box || !window.ModelOptions) return;
        var eff = effectiveOptions(box, row);
        window.ModelOptions.paint(box, {thinking: eff.thinking, effort: eff.effort}, eff.meta);
        // 药丸变化后触发器上的「· off · 高」也要跟着变
        syncSelTrigger(box, getSel(row, 'model'), box.__emptyLabel || '', box.__labelMap);
    }
    // 点击药丸：只改本任务行的状态，不关闭浮层（与输入面板一致）
    function applyModelOptionPill(row, box, pill) {
        var meta = modelMetaOf(box, getSel(row, 'model'));
        var mode = pill.getAttribute('data-mode');
        if (mode) {
            row.setAttribute('data-thinking', mode);
            paintModelOptions(row);
            return;
        }
        var effort = pill.getAttribute('data-effort');
        if (!effort) return;
        // auto 原样记住（显式 auto 不吃全局默认）；具体档位按目标模型能力收敛
        row.setAttribute('data-effort', effort === 'auto' ? 'auto' : window.ModelOptions.clampEffort(effort, meta));
        paintModelOptions(row);
    }
    // 换模型时档位跟着收敛（与输入面板 selectModel 同规则）：不支持推理则清空
    function clampModelOptionsFor(row) {
        var box = row.querySelector('.auto-select[data-kind=model]');
        if (!box || !window.ModelOptions) return;
        var meta = modelMetaOf(box, getSel(row, 'model'));
        var effort = row.getAttribute('data-effort') || '';
        if (effort && effort !== 'auto') {
            row.setAttribute('data-effort', window.ModelOptions.clampEffort(effort, meta));
        } else if (!effort && !window.ModelOptions.supports(meta)) {
            row.setAttribute('data-effort', '');
        }
        paintModelOptions(row);
    }
    // ===== 下拉浮层定位：列表与查看器都是滚动/裁剪容器，绝对定位会被裁，统一改 fixed =====
    function clearPopBox(box) {
        if (!box) return;
        box.classList.remove('open');
        var dd = box.querySelector('.model-dropdown');
        if (dd) { dd.classList.remove('is-fixed'); dd.style.left = ''; dd.style.top = ''; dd.style.maxHeight = ''; }
    }
    function placePopBox(box) {
        var dd = box.querySelector('.model-dropdown');
        var trig = box.querySelector('.auto-select-current');
        if (!dd || !trig) return;
        var anchor = trig.getBoundingClientRect();
        var gap = 6, margin = 10;
        var width = dd.offsetWidth || 320;
        var height = dd.offsetHeight || 300;
        // 左边界对齐触发器所在的整组（图标在左侧），再夹进视口
        var left = Math.min(Math.max(margin, anchor.left - 26), window.innerWidth - width - margin);
        var below = window.innerHeight - anchor.bottom - gap - margin;
        var above = anchor.top - gap - margin;
        // 下方放不下且上方更宽敞时向上翻，避免列表底部行被视口裁掉
        var up = height > below && above > below;
        var maxHeight = Math.max(140, up ? above : below);
        var shown = Math.min(height, maxHeight);
        dd.classList.add('is-fixed');
        dd.style.left = Math.round(left) + 'px';
        dd.style.maxHeight = Math.round(shown) + 'px';
        dd.style.top = Math.round(up ? anchor.top - gap - shown : anchor.bottom + gap) + 'px';
    }
    function placeAllPops() {
        document.querySelectorAll('.auto-select.open:not(.auto-schedule-select)').forEach(placePopBox);
    }
    // 绑定触发器/搜索/选择；onChange 在选择后回调（row 内数据由 setSel 维护）
    function bindSel(row, kind, placeholder, onChange) {
        var box = row.querySelector('.auto-select[data-kind=' + kind + ']');
        if (!box) return;
        var current = box.querySelector('.auto-select-current');
        function closeOthers() { row.querySelectorAll('.auto-select.open').forEach(function (o) { if (o !== box) clearPopBox(o); }); }
        current.onclick = function (e) {
            e.stopPropagation();
            var opening = !box.classList.contains('open');
            closeOthers();
            if (!opening) { clearPopBox(box); return; }
            box.classList.add('open');
            if (kind === 'model') paintModelOptions(row);
            requestAnimationFrame(function () {
                var active = box.querySelector('.model-dropdown-item.active');
                if (active) active.scrollIntoView({ block: 'nearest' });
                var input = box.querySelector('.model-search-input');
                if (input) { input.value = ''; filterSelItems(box, ''); input.focus(); }
                placePopBox(box);
            });
        };
        current.onkeydown = function (e) { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); current.onclick(e); } };
        var search = box.querySelector('.model-search-input');
        if (search) search.oninput = function () { filterSelItems(box, this.value); placePopBox(box); };
        box.querySelector('.model-dropdown').onclick = function (e) {
            var pill = e.target.closest ? e.target.closest('.model-option-pills button') : null;
            if (pill) {
                e.stopPropagation();
                e.preventDefault();
                applyModelOptionPill(row, box, pill);
                placePopBox(box);
                return;
            }
            var item = e.target.closest('.model-dropdown-item');
            if (!item) return;
            e.stopPropagation();
            setSel(row, kind, item.getAttribute('data-value') || '', placeholder);
            if (kind === 'model') clampModelOptionsFor(row);
            // 单选：选中即关闭（原来只关其他行，自己的浮层会一直留在屏幕上）
            clearPopBox(box);
            if (onChange) onChange(getSel(row, kind));
        };
    }
    // ===== 多选（技能 / MCP）：值以逗号分隔存 data-* 属性，条目渲染与输入面板同源 =====
    function multiValues(row, kind) {
        var raw = getSel(row, kind);
        return raw ? raw.split(',').filter(function (x) { return !!x; }) : [];
    }
    function bindMulti(row, kind, placeholder) {
        var box = row.querySelector('.auto-select[data-kind=' + kind + ']');
        if (!box) return function () {};
        var current = box.querySelector('.auto-select-current');
        var nameEl = current.querySelector('.model-name');
        var itemsEl = box.querySelector('.model-dropdown-items');
        var clearBtn = box.querySelector('.cap-clear');
        var addBtn = box.querySelector('.cap-add');
        var search = box.querySelector('.model-search-input');
        var items = [];
        var query = '';

        function paint() {
            // 已禁用 / 未启用的项不出现在列表，也不计入数量（与输入面板同口径）
            var values = capFilterAvailable(kind, multiValues(row, kind), items);
            // 与输入面板同一口径：空态只显名称，有选择时追加数量
            nameEl.textContent = capLabel(kind, values.length, placeholder);
            box.classList.toggle('has-selection', values.length > 0);
            itemsEl.innerHTML = capItemsHtml(items, values, query);
            if (clearBtn) {
                // 文案与输入面板同源：共享 footer 只产出空按钮，文字每次重绘时同步（语言包是异步到的）
                clearBtn.textContent = window.Capabilities ? window.Capabilities.clearText(kind) : I18n.t('chatcap.unrestricted');
                clearBtn.disabled = values.length === 0;
            }
            if (addBtn) addBtn.textContent = window.Capabilities ? window.Capabilities.addText() : I18n.t('chatcap.add');
        }

        current.onclick = function (e) {
            e.stopPropagation();
            var opening = !box.classList.contains('open');
            closeAllSels(row);
            if (!opening) return;
            box.classList.add('open');
            query = '';
            if (search) search.value = '';
            paint();
            requestAnimationFrame(function () {
                if (search) search.focus();
                placePopBox(box);
            });
        };
        current.onkeydown = function (e) { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); current.onclick(e); } };
        if (search) search.oninput = function () { query = this.value; paint(); placePopBox(box); };
        box.querySelector('.model-dropdown').onclick = function (e) {
            var item = e.target.closest ? e.target.closest('.cap-item') : null;
            if (!item || item.getAttribute('data-disabled')) return;
            e.stopPropagation();
            var value = item.getAttribute('data-value');
            if (!value) return;
            var values = multiValues(row, kind);
            var index = values.indexOf(value);
            if (index >= 0) values.splice(index, 1); else values.push(value);
            setSel(row, kind, values.join(','), placeholder);
            paint();
            // 多选不关闭，但行数/高度会变，重新夹一次位置
            placePopBox(box);
        };
        if (clearBtn) clearBtn.onclick = function (e) {
            e.stopPropagation();
            if (!multiValues(row, kind).length) return;
            setSel(row, kind, '', placeholder);
            paint();
            placePopBox(box);
        };
        if (addBtn) addBtn.onclick = function (e) {
            // 先收起浮层，再唤起设置面板（与输入面板同一行为）
            e.stopPropagation();
            clearPopBox(box);
            if (window.Capabilities) window.Capabilities.openAdd(kind);
        };
        return function (opts) {
            items = capNormalize(kind, opts);
            paint();
        };
    }
    function filterSelItems(box, query) {
        var q = (query || '').toLowerCase().trim();
        box.querySelectorAll('.model-dropdown-item').forEach(function (item) {
            // 优先用 data-search（汇总 name/model/provider），便于按供应商或完整名检索
            var key = (item.getAttribute('data-search') || item.textContent || '').toLowerCase();
            item.style.display = !q || key.indexOf(q) !== -1 ? '' : 'none';
        });
    }
    // 点击行内其它区域关闭所有下拉
    function closeAllSels(row) { row.querySelectorAll('.auto-select.open').forEach(clearPopBox); }
    // 底部操作栏：可见文案与无障碍名称均复用现有翻译。
    var SVG_PAUSE = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="6" y="4" width="4" height="16"/><rect x="14" y="4" width="4" height="16"/></svg>';
    var SVG_PLAY = '<svg width="14" height="14" viewBox="0 0 24 24" fill="currentColor"><polygon points="5,3 19,12 5,21"/></svg>';
    var SVG_RUN = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><polyline points="23 4 23 10 17 10"/><path d="M20.49 15a9 9 0 1 1-2.12-9.36L23 10"/></svg>';
    var SVG_CHAT = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z"/></svg>';
    function actionBtn(cls, title, svg) {
        return '<button class="' + cls + '" type="button" title="' + esc(title) + '" aria-label="' + esc(title) + '">' + svg + '<span>' + esc(title) + '</span></button>';
    }
    function isAutomationTask(t) { return t && t.automation !== false; }
    function taskRef(t) {
        return isAutomationTask(t)
            ? {type: 'AUTOMATION', id: t.id}
            : {type: 'SESSION_LOOP', id: t.taskId || t.id, sessionId: t.sessionId};
    }
    function rowHtml(t) {
        var state = t.running ? I18n.t('automation.status.running') : (t.enabled ? I18n.t('automation.status.enabled') : I18n.t('automation.status.paused'));
        var stateClass = t.running ? 'running' : (t.enabled ? 'enabled' : 'paused');
        // 会话任务（会话内 /loop 或循环表单创建）与自动任务同页展示，用来源徽标区分
        var isAuto = t.automation !== false;
        var badgeHtml = '<span class="automation-source' + (isAuto ? '' : ' session') + '">' + (isAuto ? I18n.t('automation.source.auto') : I18n.t('automation.source.session')) + '</span>';
        var title = displayTitle(t);
        var description = t.name && t.prompt ? '<div class="automation-row-description">' + esc(t.prompt) + '</div>' : '';
        var actions = '<div class="automation-row-actions management-card-actions">' +
            actionBtn('auto-session', I18n.t('automation.viewSession'), SVG_CHAT) +
            actionBtn('auto-trigger', I18n.t('automation.trigger'), SVG_RUN) +
            actionBtn('auto-toggle', t.enabled ? I18n.t('automation.pause') : I18n.t('automation.resume'), t.enabled ? SVG_PAUSE : SVG_PLAY) +
            '</div>';
        return '<div class="mem-row automation-row management-card" data-id="' + esc(t.id) + '" data-session="' + esc(t.sessionId || '') + '">' +
            '<div class="mem-row-head automation-row-head management-card-body" role="button" tabindex="0" aria-label="' + esc(I18n.t('automation.editTitle') + ': ' + title) + '">' +
            '<div class="management-card-title-row"><span class="mem-row-key automation-row-title" title="' + esc(t.prompt || title) + '">' + esc(title) + '</span>' +
            '<div class="management-card-title-badges"><span class="automation-status-dot ' + stateClass + '"></span><span class="automation-state ' + stateClass + '">' + state + '</span>' + badgeHtml + '</div></div>' + description +
            '</div><div class="automation-card-footer management-card-footer"><div class="management-card-meta automation-card-meta"><span class="automation-card-schedule-icon" aria-hidden="true"><svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="9"></circle><path d="M12 7v5l3 2"></path></svg></span><span class="automation-row-schedule">' + esc(scheduleText(t)) + '</span></div>' + actions + '</div></div>';
    }
    function renderList() {
        var box = document.getElementById('autoList'); if (!box) return;
        var html = tasks.map(rowHtml).join('');
        box.innerHTML = html || '<div class="panel-list-empty">' +
            '<div class="panel-list-empty-title">' + esc(I18n.t('automation.empty.title')) + '</div>' +
            '<div class="panel-list-empty-desc">' + esc(I18n.t('automation.empty.desc')) + '</div></div>';
        box.querySelectorAll('.automation-row').forEach(function (row) {
            var id = row.getAttribute('data-id');
            var task = tasks.find(function (x) { return String(x.id) === id; }) || {};
            var head = row.querySelector('.automation-row-head');
            head.onclick = function () { openDetail(id); };
            head.onkeydown = function (e) { if (e.target === e.currentTarget && (e.key === 'Enter' || e.key === ' ')) { e.preventDefault(); openDetail(id); } };
            var ref = taskRef(task);
            row.querySelector('.auto-toggle').onclick = function (e) { e.stopPropagation(); api('POST', '/web/tasks/toggle', ref).then(load).catch(fail); };
            row.querySelector('.auto-trigger').onclick = function (e) { e.stopPropagation(); api('POST', '/web/tasks/trigger', ref).then(function () { toast(I18n.t('automation.triggered')); load(); }).catch(fail); };
            row.querySelector('.auto-session').onclick = function (e) { e.stopPropagation(); showSession(row.getAttribute('data-session') || ''); };
        });
        if (detailId == null) box.style.display = '';
    }
    function openDetail(id) {
        var task = id === NEW_ID ? {} : tasks.find(function (x) { return String(x.id) === String(id); });
        if (id !== NEW_ID && !task) return;
        detailId = id;
        var generation = ++detailVersion;
        var list = document.getElementById('autoList');
        var page = document.getElementById('automationDetail');
        if (!list || !page) return;
        list.style.display = 'none';
        page.style.display = '';
        page.parentElement.classList.add('is-detail-view');
        var toolbar = page.parentElement.querySelector('.module-list-toolbar');
        if (toolbar) toolbar.style.display = 'none';
        var title = id === NEW_ID ? I18n.t('automation.new') : I18n.t('automation.editTitle');
        page.innerHTML = '<div class="settings-view settings-view-form module-detail-page"><div class="settings-section-header"><div class="settings-title-row"><button type="button" class="settings-back-btn" data-automation-back title="' + esc(I18n.t('common.back')) + '" aria-label="' + esc(I18n.t('common.back')) + '"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polyline points="15 18 9 12 15 6"/></svg></button><h2 class="settings-section-title">' + esc(title) + '</h2></div></div><div class="module-detail-body"><div class="automation-row open" data-id="' + esc(id) + '" data-session="' + esc(task.sessionId || '') + '">' + formHtml(task) + '</div></div></div>';
        var formPanel = page.querySelector('.settings-view-form');
        window.EditFormPanel.show(formPanel, backToList, {hideBack: true, hideCancel: true});
        var row = formPanel.querySelector('.automation-row');
        formPanel.querySelector('[data-automation-back]').onclick = backToList;
        var taskTitle = row.querySelector('.auto-title');
        if (id === NEW_ID && taskTitle) taskTitle.focus();
        populateSelectors(row, task, generation);
        bindSchedule(row, task);
        bindPromptComplete(row);
        row.querySelector('.auto-save').onclick = function () { save(row, id, generation); };
        row.querySelector('.auto-cancel').onclick = backToList;
        var del = row.querySelector('.auto-delete');
        if (del) del.onclick = function () { removeTask(task, generation); };
    }
    function backToList() {
        if (window.EditFormPanel && window.EditFormPanel.active()) window.EditFormPanel.hide(true);
        detailVersion++;
        detailId = null;
        var page = document.getElementById('automationDetail');
        var list = document.getElementById('autoList');
        if (page) {
            page.innerHTML = '';
            page.style.display = 'none';
            page.parentElement.classList.remove('is-detail-view');
            var toolbar = page.parentElement.querySelector('.module-list-toolbar');
            if (toolbar) toolbar.style.display = '';
        }
        if (list) list.style.display = '';
    }
    // ===== 提示词补全：/ 命令、@ 子代理、$ 技能，规则与候选完全复用输入面板 =====
    function placeCmdComplete(el, input) {
        var anchor = (input.closest('.auto-input-box') || input).getBoundingClientRect();
        var area = input.getBoundingClientRect();
        var gap = 4, margin = 10;
        el.classList.add('is-fixed');
        el.style.left = Math.round(anchor.left) + 'px';
        el.style.width = Math.round(anchor.width) + 'px';
        el.style.maxHeight = '';
        var height = el.offsetHeight;
        var below = window.innerHeight - area.bottom - gap - margin;
        var above = area.top - gap - margin;
        // 下方放不下且上方更宽敞时向上翻（新建行在列表顶部，多数情况向下展开）
        var up = height > below && above > below;
        var shown = Math.min(height, Math.max(120, up ? above : below));
        el.style.maxHeight = Math.round(shown) + 'px';
        el.style.top = Math.round(up ? area.top - gap - shown : area.bottom + gap) + 'px';
    }
    function bindPromptComplete(row) {
        var input = row.querySelector('.auto-prompt');
        var el = row.querySelector('.auto-cmd-complete');
        if (!input || !el || !window.CmdComplete) return;
        window.CmdComplete.attach(input, el, {
            place: function (box, inputEl) {
                // 补全框与行内下拉互斥
                closeAllSels(row);
                placeCmdComplete(box, inputEl);
            }
        });
    }
    function placeOpenCmdComplete() {
        var el = document.querySelector('.auto-cmd-complete.show');
        if (!el) return;
        var input = el.parentNode && el.parentNode.querySelector('.auto-prompt');
        if (input && input.isConnected) placeCmdComplete(el, input);
    }
    function bindSchedule(row, t) {
        var box = row.querySelector('.auto-schedule-select');
        if (!box) return;
        // 三模式：interval 固定间隔 / visual 定时定点（生成 cron）/ cron 手写表达式
        var mode = 'interval';
        var origCron = (t && t.cron) || '';
        var parsed = origCron ? cronToVisual(origCron) : null;
        if (parsed) mode = 'visual'; else if (origCron) mode = 'cron';
        var current = box.querySelector('.auto-select-current');
        function closeOthers() { row.querySelectorAll('.auto-select.open').forEach(function (o) { if (o !== box) { clearPopBox(o); var p = o.querySelector('.auto-schedule-pop'); if (p) { p.classList.remove('is-fixed'); p.style.left = ''; p.style.top = ''; p.style.maxHeight = ''; } } }); }
        // 展开方向在打开瞬间一次性锁定（按三种模式中最高面板判断），切换 tab / 重复粒度时不再上下翻转
        var placeDir = null, openMaxHeight = 0;
        function captureOpenHeight() {
            var pop = box.querySelector('.auto-schedule-pop');
            if (!pop) return;
            var panels = pop.querySelectorAll('.auto-schedule-panel');
            var savedPanels = [];
            panels.forEach(function (p) { savedPanels.push(p.classList.contains('hidden')); });
            var weekly = pop.querySelector('.auto-visual-weekly');
            var monthly = pop.querySelector('.auto-visual-monthly');
            var savedWeekly = weekly ? weekly.classList.contains('hidden') : true;
            var savedMonthly = monthly ? monthly.classList.contains('hidden') : true;
            var max = 0;
            panels.forEach(function (p, i) {
                panels.forEach(function (q, j) { q.classList.toggle('hidden', j !== i); });
                if (p.classList.contains('auto-schedule-visual')) {
                    // 周几行与几号行互斥，分别测各自最高状态
                    if (weekly && monthly) {
                        weekly.classList.remove('hidden'); monthly.classList.add('hidden');
                        max = Math.max(max, pop.offsetHeight);
                        monthly.classList.remove('hidden'); weekly.classList.add('hidden');
                        max = Math.max(max, pop.offsetHeight);
                    } else if (weekly) {
                        weekly.classList.remove('hidden');
                    } else if (monthly) {
                        monthly.classList.remove('hidden');
                    }
                }
                var h = pop.offsetHeight;
                if (h > max) max = h;
            });
            panels.forEach(function (p, i) { p.classList.toggle('hidden', savedPanels[i]); });
            if (weekly) weekly.classList.toggle('hidden', savedWeekly);
            if (monthly) monthly.classList.toggle('hidden', savedMonthly);
            openMaxHeight = max;
        }
        function placePopover() {
            var pop = box.querySelector('.auto-schedule-pop');
            if (!pop || !box.classList.contains('open')) return;
            var anchor = current.getBoundingClientRect();
            var gap = 6, margin = 10;
            var width = pop.offsetWidth || 286;
            var height = pop.offsetHeight || 260;
            if (!placeDir) placeDir = (anchor.top - (openMaxHeight || height) - gap >= margin) ? 'up' : 'down';
            var left = Math.min(Math.max(margin, anchor.right - width), window.innerWidth - width - margin);
            var top, maxHeight;
            if (placeDir === 'up') {
                // 向上：底边锚定触发器，高度变化只向上生长
                top = anchor.top - height - gap;
                maxHeight = Math.max(160, anchor.top - gap - margin);
            } else {
                top = anchor.bottom + gap;
                maxHeight = Math.max(160, window.innerHeight - top - margin);
            }
            pop.style.left = Math.round(left) + 'px';
            pop.style.top = Math.round(Math.max(margin, top)) + 'px';
            pop.style.maxHeight = Math.round(maxHeight) + 'px';
            pop.classList.add('is-fixed');
        }
        function clearPopoverPosition() {
            var pop = box.querySelector('.auto-schedule-pop');
            if (pop) { pop.classList.remove('is-fixed'); pop.style.left = ''; pop.style.top = ''; pop.style.maxHeight = ''; }
            placeDir = null;
            openMaxHeight = 0;
        }
        // 可视化面板 → 触发器摘要同步；非法中间态时摘要回退原始 cron
        function refreshVisual() {
            var v = readVisualState(box);
            var cron = visualToCron(v);
            return {v: v, cron: cron};
        }
        function update() {
            var minutes = box.querySelector('.auto-interval').value || 5;
            var summary;
            if (mode === 'interval') summary = scheduleSummary('', minutes);
            else if (mode === 'visual') {
                var r = refreshVisual();
                summary = r.cron ? visualToText(r.v) : (origCron ? 'cron: ' + origCron : '');
            } else {
                var raw = box.querySelector('.auto-cron').value.trim() || origCron;
                summary = raw ? scheduleSummary(raw, minutes) : I18n.t('loop.cronExpression');
            }
            box.querySelector('.auto-schedule-summary').textContent = summary;
            row.setAttribute('data-schedule-type', mode === 'interval' ? 'interval' : 'cron');
        }
        function setFreq(freq) {
            box.querySelectorAll('.auto-repeat-pills button').forEach(function (b) { b.classList.toggle('active', b.getAttribute('data-freq') === freq); });
            box.querySelector('.auto-visual-weekly').classList.toggle('hidden', freq !== 'weekly');
            box.querySelector('.auto-visual-monthly').classList.toggle('hidden', freq !== 'monthly');
            update();
            if (box.classList.contains('open')) requestAnimationFrame(placePopover);
        }
        function setMode(next) {
            mode = next;
            box.querySelectorAll('.auto-schedule-tab').forEach(function (tab) { tab.classList.toggle('active', tab.getAttribute('data-schedule') === next); });
            box.querySelector('.auto-schedule-interval').classList.toggle('hidden', next !== 'interval');
            box.querySelector('.auto-schedule-visual').classList.toggle('hidden', next !== 'visual');
            box.querySelector('.auto-schedule-cron').classList.toggle('hidden', next !== 'cron');
            update();
            if (box.classList.contains('open')) requestAnimationFrame(placePopover);
        }
        current.onclick = function (e) {
            e.stopPropagation();
            var opening = !box.classList.contains('open');
            closeOthers();
            box.classList.toggle('open', opening);
            if (opening) { placeDir = null; captureOpenHeight(); requestAnimationFrame(placePopover); } else clearPopoverPosition();
        };
        current.onkeydown = function (e) { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); current.onclick(e); } };
        window.addEventListener('resize', function () { if (row.isConnected && box.classList.contains('open')) placePopover(); });
        window.addEventListener('scroll', function () { if (row.isConnected && box.classList.contains('open')) placePopover(); }, true);
        box.querySelectorAll('.auto-schedule-tab').forEach(function (tab) { tab.onclick = function () { setMode(tab.getAttribute('data-schedule')); }; });
        box.querySelector('.auto-interval').oninput = update;
        box.querySelector('.auto-cron').oninput = update;
        box.querySelector('.auto-visual-time').oninput = update;
        box.querySelector('.auto-dom').oninput = update;
        box.querySelectorAll('.auto-interval-pills button').forEach(function (button) { button.onclick = function () { box.querySelector('.auto-interval').value = button.getAttribute('data-minutes'); setMode('interval'); }; });
        box.querySelectorAll('.auto-repeat-pills button').forEach(function (button) { button.onclick = function () { setFreq(button.getAttribute('data-freq')); }; });
        // 周几多选，防呆：至少保留一个（最后一个不可取消）
        box.querySelectorAll('.auto-dow-pills button').forEach(function (button) { button.onclick = function () {
            if (button.classList.contains('active') && box.querySelectorAll('.auto-dow-pills button.active').length <= 1) return;
            button.classList.toggle('active');
            update();
        }; });
        box.querySelectorAll('.loop-cron-link').forEach(function (link) { link.onclick = function (e) { e.preventDefault();
            var c = link.getAttribute('data-cron');
            box.querySelector('.auto-cron').value = c;
            update();
        }; });
        box.querySelector('.auto-schedule-pop').onclick = function (e) { e.stopPropagation(); if (!e.target.closest('input')) placePopover(); };
        setMode(mode);
    }
    function save(row, id, generation) {
        // 调度方式与后端契约一致：cron 或 intervalMinutes 必须提供一个（后端 validate：另一个可为空）。
        // 三模式统一归约：visual 在提交时实时生成 cron；row 上 data-schedule-type 仅存 cron/interval。
        var schedBox = row.querySelector('.auto-schedule-select');
        var activeTab = schedBox.querySelector('.auto-schedule-tab.active');
        var mode = (activeTab && activeTab.getAttribute('data-schedule')) || 'interval';
        var isCron = mode !== 'interval';
        var cron = '';
        if (mode === 'visual') {
            cron = visualToCron(readVisualState(schedBox));
            if (!cron) { toast(I18n.t('automation.cronRequired'), 'error'); return; }
        } else if (mode === 'cron') {
            cron = schedBox.querySelector('.auto-cron').value.trim();
        }
        var data = {type: 'AUTOMATION', name: row.querySelector('.auto-title').value.trim(), prompt: row.querySelector('.auto-prompt').value.trim(),
            intervalMinutes: isCron ? '' : row.querySelector('.auto-interval').value,
            cron: isCron ? cron : '',
            // 自动任务统一按定时任务创建；不传 taskType，创建走默认、更新时保留旧任务的底层类型。
            runNow: 'false',
            modelName: getSel(row, 'model'), agentName: getSel(row, 'agent'),
            // 与模型/智能体同级的任务级选择：定时轮次靠它落到任务专用会话上
            reasoningEffort: row.getAttribute('data-effort') || '',
            thinkingMode: row.getAttribute('data-thinking') || '',
            // 只提交当前可用项：已停用的技能 / MCP 存着也不会生效，不如不写进任务
            skills: capFilterAvailable('skills', multiValues(row, 'skills')).join(','),
            mcps: capFilterAvailable('mcps', multiValues(row, 'mcps')).join(',')};
        if (!data.name) { toast(I18n.t('automation.titleRequired'), 'error'); row.querySelector('.auto-title').focus(); return; }
        if (!data.prompt) { toast(I18n.t('automation.promptRequired'), 'error'); return; }
        if (isCron && !data.cron) { toast(I18n.t('automation.cronRequired'), 'error'); return; }
        if (!isCron && !(parseInt(data.intervalMinutes, 10) > 0)) { toast(I18n.t('automation.intervalInvalid'), 'error'); return; }
        var button = row.querySelector('.auto-save');
        button.disabled = true;
        var current = id === NEW_ID ? null : (tasks.find(function (x) { return String(x.id) === String(id); }) || null);
        if (id !== NEW_ID) {
            var ref = taskRef(current);
            Object.keys(ref).forEach(function (key) { data[key] = ref[key]; });
        }
        if (window.I18n && typeof I18n.getLocale === 'function' && I18n.getLocale()) {
            // 新建 / 编辑：任务记下当前界面语言，之后的定时轮次都用它
            data.locale = I18n.getLocale();
        }
        api('POST', id === NEW_ID ? '/web/tasks/create' : '/web/tasks/update', data)
            .then(function () {
                if (!row.isConnected || generation !== detailVersion || detailId !== id) return;
                toast(I18n.t('toast.saveSuccess'), 'success');
                backToList();
                load();
            })
            .catch(function (e) { if (row.isConnected && generation === detailVersion) fail(e); })
            .finally(function () { if (row.isConnected) button.disabled = false; });
    }
    function removeTask(t, generation) {
        if (!confirm(I18n.t('automation.confirmDelete'))) return;
        var row = document.querySelector('#automationDetail .automation-row');
        api('POST', '/web/tasks/delete', taskRef(t)).then(function () {
            if (!row || !row.isConnected || generation !== detailVersion || String(detailId) !== String(t.id)) return;
            backToList();
            load();
        }).catch(function (e) { if (row && row.isConnected && generation === detailVersion) fail(e); });
    }
    function populateSelectors(row, t, generation) {
        // 输入面板风格选择器：选中值存 row 的 data-agent/data-model 属性，避免 DOM 重建丢失
        var agentBox = row.querySelector('.auto-select[data-kind=agent]');
        var modelBox = row.querySelector('.auto-select[data-kind=model]');
        if (!agentBox || !modelBox) return;
        row.setAttribute('data-agent', t.agentName || '');
        row.setAttribute('data-model', t.modelName || '');
        row.setAttribute('data-skills', (t.skills || []).join(','));
        row.setAttribute('data-mcps', (t.mcps || []).join(','));
        // 思考模式 / 推理强度：空串 = 任务未表态（回退全局默认），与接口返回值同义
        row.setAttribute('data-thinking', t.thinkingMode || '');
        row.setAttribute('data-effort', t.reasoningEffort || '');
        bindSel(row, 'agent', I18n.t('automation.agentPlaceholder'));
        bindSel(row, 'model', I18n.t('automation.modelPlaceholder'));
        var applySkillOptions = bindMulti(row, 'skills', I18n.t('chatcap.skills'));
        var applyMcpOptions = bindMulti(row, 'mcps', I18n.t('chatcap.mcp'));
        // 选项与输入面板同源（会话级选择器用的就是这份清单）
        function current() { return row.isConnected && (generation == null || generation === detailVersion); }
        api('GET', '/web/chat/skills/options').then(function (data) {
            if (!current()) return;
            var opts = (data && data.data) || data || {};
            applySkillOptions(opts);
            applyMcpOptions(opts);
        }).catch(function (e) { if (current()) fail(e); });
        api('GET', '/web/chat/models').then(function (data) {
            if (!current() || !modelBox.isConnected) return;
            var list = (data && data.list) || [];
            // 能力元数据（supportsReasoning / reasoningEfforts）存一份，供两行药丸的显隐与收敛使用
            modelBox.__models = list.map(function (x) { return window.modelCapabilityOf ? window.modelCapabilityOf(x) : x; });
            modelBox.__defaultModel = (data && data.selected) || '';
            // 全局默认的两个维度：任务未表态时界面显示它们（与实际执行一致），保存时仍写空串不变更语义
            modelBox.__defaultThinking = (data && data.thinkingMode) || '';
            modelBox.__defaultEffort = (data && data.reasoningEffort) || '';
            var items = list.map(function (x) {
                var v = x.name || x.model;
                var desc = x.description || '';
                return {
                    value: v,
                    // 显示短名（不带供应商前缀），完整值仍作选中键
                    label: window.modelDisplayName(x) || v,
                    provider: window.modelProviderLabel(x),
                    desc: desc,
                    // 条目与输入面板同一份实现：model / provider [standard]；完整 name 与描述进 title
                    html: window.modelItemHtml(x),
                    title: v + (desc && desc !== x.model && desc !== v ? '\n' + desc : ''),
                    search: [x.name || '', x.model || '', window.modelProviderLabel(x)].join(' ')
                };
            }).filter(function (x) { return x.value; });
            renderSelItems(modelBox, items, getSel(row, 'model'), I18n.t('automation.modelPlaceholder'), I18n.t('automation.modelDefaultDesc'));
            paintModelOptions(row);
        }).catch(function (e) { if (current()) fail(e); });
        // 内置智能体的描述按当前界面语言取（不传则后端用引擎语言）
        var agentsLocale = typeof currentUiLocale === 'function' ? currentUiLocale() : '';
        api('GET', '/web/settings/agents' + (agentsLocale ? '?locale=' + encodeURIComponent(agentsLocale) : '')).then(function (data) {
            if (!current() || !agentBox.isConnected) return;
            var list = data && (data.list || data) || [];
            if (!Array.isArray(list)) list = [];
            var items = list.map(function (x) {
                var v = x.name || x.id || x;
                return {value: v, label: v, desc: (x && x.description) || ''};
            }).filter(function (x) { return x.value; });
            renderSelItems(agentBox, items, getSel(row, 'agent'), I18n.t('automation.agentPlaceholder'), I18n.t('automation.agentDefaultDesc'));
        }).catch(function (e) { if (current()) fail(e); });
    }
    function showSession(sessionId) {
        // 完全复用现有聊天消息列表：列表数据直接携带 sessionId，关闭面板后把该会话激活为当前聊天会话。
        // 历史与流式均走原有管线（loadMessages / WebSocket 按 sessionId 路由），不另建渲染逻辑。
        if (!sessionId) { toast(I18n.t('automation.sessionNotFound'), 'error'); return; }
        hide();
        var sess = getOrCreateSession(sessionId);
        // 任务会话可能不在左侧历史栏：进入时清空历史高亮，
        // 避免"主区显示任务会话、侧栏却亮着旧会话"的误导
        currentChatIndex = -1;
        updateHistoryUI();
        setActiveSession(sessionId);
        if (!inChatMode) switchToChatMode();
        if (!sess.isStreaming && sess.container.children.length === 0) {
            loadMessages(sess);
        } else {
            scrollToBottom(true);
            if (typeof scheduleMsgNavRebuild === 'function') scheduleMsgNavRebuild();
        }
    }
    function load(silent) {
        var version = viewVersion;
        api('GET', '/web/tasks/list?type=AUTOMATION').then(function (data) {
            if (version !== viewVersion) return;
            tasks = Array.isArray(data) ? data : [];
            renderList();
            updateBadge();
        }).catch(silent ? function () {} : fail);
    }
    // 任务数徽标（对齐 memoryBadge 模式：列表条数，0 个隐藏）
    function updateBadge() {
        if (!badge) return;
        if (tasks.length > 0) {
            badge.textContent = tasks.length;
            badge.style.display = '';
        } else {
            badge.style.display = 'none';
        }
    }
    if (nav) nav.addEventListener('click', show);

    if (manager) manager.setCloseHook('automation', function () { viewVersion++; detailVersion++; });
    // 语言切换时若面板正打开，重渲染以应用新文案（列表数据已在内存，无需重新拉取）
    document.addEventListener('i18n:switched', function () {
        if (!viewer || viewer.style.display === 'none' || !content.querySelector('.automation-page')) return;
        if (label) label.textContent = I18n.t('loop.title');
        renderList();
    });
    // 点击选择器外部时关闭下拉（全局仅注册一次，避免 renderList 重复挂监听）
    document.addEventListener('click', function (e) {
        if (e.target.closest && !e.target.closest('.auto-select')) {
            document.querySelectorAll('.auto-select.open').forEach(clearPopBox);
        }
    });
    // 浮层改 fixed 定位后脱离行，滚动/缩放时需重算坐标，否则会与触发器错位
    window.addEventListener('resize', function () { placeAllPops(); placeOpenCmdComplete(); });
    window.addEventListener('scroll', function (e) {
        placeAllPops();
        // 补全框自身内部滚动不重算（否则 maxHeight 重置会把滚动位置打回顶部）
        if (!(e.target && e.target.classList && e.target.classList.contains('auto-cmd-complete'))) placeOpenCmdComplete();
    }, true);
    window.openAutomationViewer = show;
    window.closeAutomationViewer = hide;
    // 页面加载即静默拉取任务列表，徽标初始化对齐心智记忆（无需先打开面板；失败不打扰）
    load(true);
})();
